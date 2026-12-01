package com.metrolist.drivebroker

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.flywaydb.core.Flyway
import org.slf4j.LoggerFactory
import java.sql.SQLException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation as ClientContentNegotiation
import io.ktor.server.cio.CIO as ServerCIO

private val logger = LoggerFactory.getLogger("com.metrolist.drivebroker")
private const val DATABASE_POOL_SIZE = 10
private const val RESERVED_DATABASE_CONNECTIONS = 4
private const val MAX_DATABASE_OPERATIONS = DATABASE_POOL_SIZE - RESERVED_DATABASE_CONNECTIONS
private const val MAX_CONCURRENT_DISCONNECTS = 4

@Serializable
data class BrokerConfigResponse(
    val webClientId: String,
    val androidClientId: String,
    val desktopClientId: String,
)

@Serializable
data class ExchangeRequest(
    val platform: String,
    val code: String,
    val redirectUri: String? = null,
    val codeVerifier: String? = null,
)

@Serializable
data class SessionResponse(
    val sessionToken: String,
    val email: String? = null,
)

@Serializable
data class AccessTokenResponse(
    val accessToken: String,
    val expiresIn: Long,
)

@Serializable
data class ErrorResponse(
    val error: String,
)

fun main() {
    val configuration = BrokerConfiguration.fromEnvironment()
    val dataSource =
        HikariDataSource(
            HikariConfig().apply {
                jdbcUrl = configuration.databaseUrl
                username = configuration.databaseUser
                password = configuration.databasePassword
                maximumPoolSize = DATABASE_POOL_SIZE
                connectionTimeout = 5000
                validate()
            },
        )
    Flyway
        .configure()
        .dataSource(dataSource)
        .locations("classpath:db/migration")
        .load()
        .migrate()
    val repository = TokenRepository(dataSource, configuration.encryptionKey)
    repository.backfillSessionGrantHashes()
    val httpClient =
        HttpClient(CIO) {
            install(ClientContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
            install(HttpTimeout) {
                connectTimeoutMillis = 5000
                requestTimeoutMillis = 15000
                socketTimeoutMillis = 15000
            }
            expectSuccess = false
        }
    val googleOAuth = GoogleOAuth(httpClient, configuration)
    embeddedServer(ServerCIO, port = configuration.port) {
        monitor.subscribe(ApplicationStopped) {
            httpClient.close()
            dataSource.close()
        }
        driveBrokerModule(configuration, repository, googleOAuth)
    }.start(wait = true)
}

fun Application.driveBrokerModule(
    configuration: BrokerConfiguration,
    repository: TokenRepository,
    googleOAuth: GoogleOAuth,
) {
    install(CallLogging)
    install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    // Four active disconnects may hold slots while Google responds, leaving two for other requests
    // and four connections free in the pool.
    val databaseOperationLimit = Semaphore(MAX_DATABASE_OPERATIONS)
    val disconnectLimit = Semaphore(MAX_CONCURRENT_DISCONNECTS)
    routing {
        get("/healthz") { call.respond(HttpStatusCode.OK) }
        route("/v1") {
            get("/config") {
                call.respond(
                    BrokerConfigResponse(
                        configuration.webClientId,
                        configuration.androidClientId,
                        configuration.desktopClientId,
                    ),
                )
            }
            post("/auth/exchange") {
                call.response.header(HttpHeaders.CacheControl, "no-store")
                call.response.header(HttpHeaders.Pragma, "no-cache")
                val request =
                    try {
                        call.receive<ExchangeRequest>()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid_request"))
                        return@post
                    }
                val platform = ClientPlatform.parse(request.platform)
                if (platform == null) {
                    call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid_request"))
                    return@post
                }
                // Capture the database time before the Google exchange so a revocation that
                // overlaps it can be detected when the session is created.
                val initialIssuedAt =
                    safeOperation("read database time") {
                        withDatabaseSlot(databaseOperationLimit) { repository.currentDatabaseTime() }
                    }
                if (initialIssuedAt == null) {
                    call.respond(HttpStatusCode.InternalServerError, ErrorResponse("session_creation_failed"))
                    return@post
                }
                val exchangeResult =
                    safeOperation("exchange Google authorization code") {
                        googleOAuth.exchange(platform, request.code, request.redirectUri, request.codeVerifier)
                    }
                val account =
                    when (exchangeResult) {
                        is GoogleExchangeResult.Success -> {
                            exchangeResult.account
                        }

                        GoogleExchangeResult.Rejected -> {
                            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("authorization_failed"))
                            return@post
                        }

                        GoogleExchangeResult.Unavailable, null -> {
                            call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("authorization_unavailable"))
                            return@post
                        }
                    }
                when (
                    val creation =
                        safeOperation("create broker session") {
                            withDatabaseSlot(databaseOperationLimit) {
                                repository.createSession(account, platform, initialIssuedAt)
                            }
                        }
                ) {
                    is SessionCreationResult.Created -> {
                        call.respond(SessionResponse(creation.token, account.email))
                    }

                    // A revocation overlapped the code exchange; the client must obtain a new code.
                    SessionCreationResult.StaleCredentials -> {
                        call.respond(HttpStatusCode.Conflict, ErrorResponse("authorization_failed"))
                    }

                    null -> {
                        call.respond(HttpStatusCode.InternalServerError, ErrorResponse("session_creation_failed"))
                    }
                }
            }
            post("/auth/access-token") {
                call.response.header(HttpHeaders.CacheControl, "no-store")
                call.response.header(HttpHeaders.Pragma, "no-cache")
                val token = bearerToken(call.request.headers["Authorization"])
                if (token == null) {
                    call.respond(HttpStatusCode.Unauthorized, ErrorResponse("unauthorized"))
                    return@post
                }
                val account =
                    try {
                        withDatabaseSlot(databaseOperationLimit) { repository.accountForSession(token) }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        logFailure("look up broker session", error)
                        call.respond(HttpStatusCode.InternalServerError, ErrorResponse("session_lookup_failed"))
                        return@post
                    }
                if (account == null) {
                    // A well-formed token the broker no longer knows cannot recover by retrying.
                    call.respond(HttpStatusCode.Unauthorized, ErrorResponse("reauthorization_required"))
                    return@post
                }
                when (val accessToken = safeOperation("refresh Google access token") { googleOAuth.accessToken(account) }) {
                    is GoogleAccessTokenResult.Success -> {
                        call.respond(AccessTokenResponse(accessToken.accessToken, accessToken.expiresIn))
                    }

                    GoogleAccessTokenResult.ReauthorizationRequired -> {
                        // Google already rejected the grant, so retire its sessions before the client
                        // reconnects; otherwise a later code exchange would revive the old tokens.
                        val invalidated =
                            safeOperation("retire rejected Google grant") {
                                withDatabaseSlot(databaseOperationLimit) { repository.invalidateAccount(account) }
                            }
                        if (invalidated == null) {
                            call.respond(HttpStatusCode.InternalServerError, ErrorResponse("session_cleanup_failed"))
                        } else {
                            val replacementAccount =
                                try {
                                    withDatabaseSlot(databaseOperationLimit) { repository.accountForSession(token) }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (error: Exception) {
                                    logFailure("reload broker session after grant replacement", error)
                                    call.respond(HttpStatusCode.InternalServerError, ErrorResponse("session_lookup_failed"))
                                    return@post
                                }
                            if (replacementAccount == null) {
                                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("reauthorization_required"))
                                return@post
                            }
                            when (
                                val retry =
                                    safeOperation("retry Google access-token refresh") {
                                        googleOAuth.accessToken(replacementAccount)
                                    }
                            ) {
                                is GoogleAccessTokenResult.Success -> {
                                    call.respond(AccessTokenResponse(retry.accessToken, retry.expiresIn))
                                }

                                GoogleAccessTokenResult.ReauthorizationRequired -> {
                                    val retryCleanup =
                                        safeOperation("retire rejected replacement grant") {
                                            withDatabaseSlot(databaseOperationLimit) {
                                                repository.invalidateAccount(replacementAccount)
                                            }
                                        }
                                    if (retryCleanup == null) {
                                        call.respond(HttpStatusCode.InternalServerError, ErrorResponse("session_cleanup_failed"))
                                    } else {
                                        call.respond(HttpStatusCode.Unauthorized, ErrorResponse("reauthorization_required"))
                                    }
                                }

                                else -> {
                                    call.respond(HttpStatusCode.InternalServerError, ErrorResponse("token_refresh_failed"))
                                }
                            }
                        }
                    }

                    else -> {
                        call.respond(HttpStatusCode.InternalServerError, ErrorResponse("token_refresh_failed"))
                    }
                }
            }
            delete("/auth/session") {
                val token = bearerToken(call.request.headers["Authorization"])
                if (token == null) {
                    call.respond(HttpStatusCode.Unauthorized, ErrorResponse("unauthorized"))
                    return@delete
                }
                disconnectLimit.acquire()
                try {
                    try {
                        withDatabaseSlot(databaseOperationLimit) {
                            repository.revokeSession(token) { account ->
                                if (account != null) googleOAuth.revoke(account.refreshToken)
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        logFailure("revoke broker session", error)
                        call.respond(HttpStatusCode.InternalServerError, ErrorResponse("revocation_failed"))
                        return@delete
                    }
                    call.respond(HttpStatusCode.NoContent)
                } finally {
                    disconnectLimit.release()
                }
            }
        }
    }
}

private suspend fun <T> withDatabaseSlot(
    limit: Semaphore,
    operation: suspend () -> T,
): T {
    limit.acquire()
    return try {
        operation()
    } finally {
        limit.release()
    }
}

private val bearerHeaderPattern = Regex("^Bearer +([^\\s]+)$", RegexOption.IGNORE_CASE)

private fun bearerToken(header: String?): String? =
    header
        ?.let(bearerHeaderPattern::matchEntire)
        ?.groupValues
        ?.getOrNull(1)
        ?.takeIf { it.length in 40..64 }

private suspend fun <T> safeOperation(
    operationName: String,
    operation: suspend () -> T,
): T? =
    try {
        operation()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        logFailure(operationName, error)
        null
    }

private fun logFailure(
    operationName: String,
    error: Exception,
) {
    val exceptionTypes =
        generateSequence(error as Throwable?) { it.cause }
            .take(8)
            .joinToString(" -> ") { it.javaClass.name }
    val sqlState = (error as? SQLException)?.sqlState?.let { ", SQLSTATE $it" }.orEmpty()
    val safeError = RuntimeException("$exceptionTypes$sqlState").apply { stackTrace = error.stackTrace }
    logger.error("Drive broker operation '$operationName' failed", safeError)
}
