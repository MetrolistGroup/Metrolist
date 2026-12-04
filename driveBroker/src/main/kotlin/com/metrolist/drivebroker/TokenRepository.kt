package com.metrolist.drivebroker

import kotlinx.coroutines.CancellationException
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.Connection
import java.sql.Timestamp
import java.time.Instant
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.sql.DataSource

enum class ClientPlatform(
    val wireValue: String,
) {
    ANDROID("ANDROID"),
    DESKTOP("DESKTOP"),
    ;

    companion object {
        fun parse(value: String): ClientPlatform? = entries.firstOrNull { it.wireValue == value }
    }
}

data class DriveAccount(
    val subject: String,
    val clientId: String,
    val email: String?,
    val refreshToken: String,
)

sealed interface SessionCreationResult {
    data class Created(
        val token: String,
    ) : SessionCreationResult

    data object StaleCredentials : SessionCreationResult
}

private data class BrokerSession(
    val subject: String,
    val clientId: String,
    val grantHash: ByteArray?,
    val refreshTokenIv: ByteArray?,
    val refreshTokenCiphertext: ByteArray?,
    val remotelyRevoked: Boolean,
)

private class RevocationOperationInProgressException : Exception("Google account revocation is in progress")

private data class RevocationOperation(
    val id: UUID,
    val resumed: Boolean,
)

class TokenRepository(
    private val dataSource: DataSource,
    private val encryptionKey: ByteArray,
    private val random: SecureRandom = SecureRandom(),
) {
    fun currentDatabaseTime(): Instant =
        dataSource.connection.use { connection ->
            connection.prepareStatement("SELECT CURRENT_TIMESTAMP").use { statement ->
                statement.executeQuery().use { result ->
                    check(result.next()) { "Database did not return a timestamp" }
                    result.getTimestamp(1).toInstant()
                }
            }
        }

    fun createSession(
        account: DriveAccount,
        platform: ClientPlatform,
        tokenIssuedAt: Instant,
    ): SessionCreationResult {
        val iv = ByteArray(12).also(random::nextBytes)
        val ciphertext = encrypt(account.refreshToken, iv, account.subject, account.clientId)
        val accountIv = ByteArray(12).also(random::nextBytes)
        val accountCiphertext = encrypt(account.refreshToken, accountIv, account.subject, account.clientId)
        val sessionToken = ByteArray(32).also(random::nextBytes)
        dataSource.connection.use { connection ->
            connection.autoCommit = false
            try {
                lockSubject(connection, account.subject)
                cleanupStaleRevocations(connection)
                rejectPendingRevocation(connection, account.subject)
                if (isRejectedGrant(connection, account.subject, account.clientId, grantHash(account.refreshToken))) {
                    connection.rollback()
                    return SessionCreationResult.StaleCredentials
                }
                if (hasRevocationSince(connection, account.subject, tokenIssuedAt)) {
                    connection.rollback()
                    return SessionCreationResult.StaleCredentials
                }
                lockAccount(connection, account.subject, account.clientId)
                deleteExpiredSessions(connection, account.subject, account.clientId)
                connection
                    .prepareStatement(
                        """INSERT INTO google_drive_accounts (google_subject, oauth_client_id, refresh_token_iv, refresh_token_ciphertext)
                       VALUES (?, ?, ?, ?) ON CONFLICT (google_subject, oauth_client_id)
                       DO UPDATE SET refresh_token_iv = EXCLUDED.refresh_token_iv,
                       refresh_token_ciphertext = EXCLUDED.refresh_token_ciphertext, updated_at = CURRENT_TIMESTAMP""",
                    ).use { statement ->
                        statement.setString(1, account.subject)
                        statement.setString(2, account.clientId)
                        statement.setBytes(3, accountIv)
                        statement.setBytes(4, accountCiphertext)
                        statement.executeUpdate()
                    }
                connection
                    .prepareStatement(
                        """INSERT INTO google_drive_sessions
                           (token_hash, google_subject, oauth_client_id, platform, refresh_token_hash,
                            refresh_token_iv, refresh_token_ciphertext)
                           VALUES (?, ?, ?, ?, ?, ?, ?)""",
                    ).use { statement ->
                        statement.setBytes(1, hash(sessionToken))
                        statement.setString(2, account.subject)
                        statement.setString(3, account.clientId)
                        statement.setString(4, platform.wireValue)
                        statement.setBytes(5, grantHash(account.refreshToken))
                        statement.setBytes(6, iv)
                        statement.setBytes(7, ciphertext)
                        statement.executeUpdate()
                    }
                connection.commit()
            } catch (error: Exception) {
                connection.rollback()
                throw error
            }
        }
        return SessionCreationResult.Created(Base64.getUrlEncoder().withoutPadding().encodeToString(sessionToken))
    }

    /** Assigns legacy sessions to the grant currently stored for their account. */
    fun backfillSessionGrantHashes() {
        dataSource.connection.use { connection ->
            connection.autoCommit = false
            try {
                data class EncryptedGrant(
                    val hash: ByteArray,
                    val iv: ByteArray,
                    val ciphertext: ByteArray,
                )

                val grants = mutableMapOf<Pair<String, String>, EncryptedGrant>()
                connection
                    .prepareStatement(
                        """SELECT a.google_subject, a.oauth_client_id, a.refresh_token_iv, a.refresh_token_ciphertext
                           FROM google_drive_accounts a
                           WHERE EXISTS (
                               SELECT 1 FROM google_drive_sessions s
                               WHERE s.google_subject = a.google_subject
                                 AND s.oauth_client_id = a.oauth_client_id
                                 AND s.google_revoked_at IS NULL
                                 AND (s.refresh_token_hash IS NULL OR s.refresh_token_ciphertext IS NULL)
                           )""",
                    ).use { statement ->
                        statement.executeQuery().use { result ->
                            while (result.next()) {
                                val subject = result.getString("google_subject")
                                val clientId = result.getString("oauth_client_id")
                                val iv = result.getBytes("refresh_token_iv")
                                val ciphertext = result.getBytes("refresh_token_ciphertext")
                                val refreshToken = decrypt(ciphertext, iv, subject, clientId)
                                grants[subject to clientId] = EncryptedGrant(grantHash(refreshToken), iv, ciphertext)
                            }
                        }
                    }
                connection
                    .prepareStatement(
                        """UPDATE google_drive_sessions
                           SET refresh_token_hash = COALESCE(refresh_token_hash, ?),
                               refresh_token_iv = ?, refresh_token_ciphertext = ?
                           WHERE google_subject = ? AND oauth_client_id = ?
                             AND google_revoked_at IS NULL
                             AND (refresh_token_hash IS NULL OR refresh_token_hash = ?)
                             AND refresh_token_ciphertext IS NULL""",
                    ).use { statement ->
                        grants.forEach { (account, grant) ->
                            statement.setBytes(1, grant.hash)
                            statement.setBytes(2, grant.iv)
                            statement.setBytes(3, grant.ciphertext)
                            statement.setString(4, account.first)
                            statement.setString(5, account.second)
                            statement.setBytes(6, grant.hash)
                            statement.addBatch()
                        }
                        if (grants.isNotEmpty()) statement.executeBatch()
                    }
                connection
                    .prepareStatement(
                        """DELETE FROM google_drive_sessions
                           WHERE google_subject = ? AND oauth_client_id = ?
                             AND google_revoked_at IS NULL
                             AND refresh_token_hash IS NOT NULL
                             AND refresh_token_hash <> ?
                             AND refresh_token_ciphertext IS NULL""",
                    ).use { statement ->
                        grants.forEach { (account, grant) ->
                            statement.setString(1, account.first)
                            statement.setString(2, account.second)
                            statement.setBytes(3, grant.hash)
                            statement.addBatch()
                        }
                        if (grants.isNotEmpty()) statement.executeBatch()
                    }
                connection.commit()
            } catch (error: Exception) {
                connection.rollback()
                throw error
            }
        }
    }

    fun accountForSession(sessionToken: String): DriveAccount? {
        val tokenBytes = decodeToken(sessionToken) ?: return null
        dataSource.connection.use { connection ->
            connection
                .prepareStatement(
                    """UPDATE google_drive_sessions SET last_used_at = CURRENT_TIMESTAMP
                       WHERE token_hash = ? AND google_revoked_at IS NULL
                         AND NOT EXISTS (
                           SELECT 1 FROM google_drive_revocations r
                           WHERE r.google_subject = google_drive_sessions.google_subject AND r.finished_at IS NULL
                         )
                         AND ((last_used_at IS NULL AND created_at >= statement_timestamp() - INTERVAL '90 days')
                           OR last_used_at >= statement_timestamp() - INTERVAL '365 days')""",
                ).use { statement ->
                    statement.setBytes(1, hash(tokenBytes))
                    if (statement.executeUpdate() == 0) return null
                }
            connection
                .prepareStatement(
                    """SELECT a.google_subject, a.oauth_client_id, a.refresh_token_iv, a.refresh_token_ciphertext,
                              s.refresh_token_hash, s.refresh_token_iv AS session_refresh_token_iv,
                              s.refresh_token_ciphertext AS session_refresh_token_ciphertext
                   FROM google_drive_sessions s JOIN google_drive_accounts a USING (google_subject, oauth_client_id)
                   WHERE s.token_hash = ? AND s.google_revoked_at IS NULL
                     AND NOT EXISTS (
                       SELECT 1 FROM google_drive_revocations r
                       WHERE r.google_subject = s.google_subject AND r.finished_at IS NULL
                     )""",
                ).use { statement ->
                    statement.setBytes(1, hash(tokenBytes))
                    statement.executeQuery().use { result ->
                        if (!result.next()) return null
                        val subject = result.getString("google_subject")
                        val clientId = result.getString("oauth_client_id")
                        val sessionGrantHash = result.getBytes("refresh_token_hash") ?: return null
                        val sessionCiphertext = result.getBytes("session_refresh_token_ciphertext")
                        val refreshToken =
                            if (sessionCiphertext != null) {
                                decrypt(
                                    sessionCiphertext,
                                    result.getBytes("session_refresh_token_iv"),
                                    subject,
                                    clientId,
                                )
                            } else {
                                decrypt(
                                    result.getBytes("refresh_token_ciphertext"),
                                    result.getBytes("refresh_token_iv"),
                                    subject,
                                    clientId,
                                )
                            }
                        if (!sessionGrantHash.contentEquals(grantHash(refreshToken))) return null
                        return DriveAccount(subject, clientId, null, refreshToken)
                    }
                }
        }
    }

    /** A committed pending marker protects exchanges while Google revocation runs without a DB lock. */
    suspend fun revokeSession(
        sessionToken: String,
        revoke: suspend (DriveAccount?) -> Unit,
    ): Boolean {
        val tokenHash = decodeToken(sessionToken)?.let(::hash) ?: return false

        data class RevocationPlan(
            val subject: String,
            val clientId: String,
            val account: DriveAccount?,
            val operation: RevocationOperation?,
        )
        val plan =
            dataSource.connection.use { connection ->
                connection.autoCommit = false
                try {
                    val session =
                        findSession(connection, tokenHash, includeExpired = true) ?: run {
                            connection.rollback()
                            return false
                        }
                    val subject = session.subject
                    val clientId = session.clientId
                    lockSubject(connection, subject)
                    val currentSession = findSession(connection, tokenHash, includeExpired = true)
                    if (currentSession == null) {
                        connection.rollback()
                        return false
                    }
                    deleteExpiredSessions(connection, subject, clientId, exceptTokenHash = tokenHash)
                    lockAccount(connection, subject, clientId)
                    val refreshToken = readRefreshToken(connection, currentSession)
                    // Google revocation invalidates every client in the project, not just this account's OAuth client.
                    val pendingRevocation = hasPendingRevocation(connection, subject)
                    val accountToRevoke =
                        if (refreshToken == null ||
                            currentSession.grantHash?.contentEquals(grantHash(refreshToken)) != true ||
                            (currentSession.remotelyRevoked && !pendingRevocation) ||
                            (!pendingRevocation && hasSession(connection, subject, excludedTokenHash = tokenHash))
                        ) {
                            null
                        } else {
                            DriveAccount(subject, clientId, null, refreshToken)
                        }
                    val operation = accountToRevoke?.let { beginRevocation(connection, subject) }
                    if (accountToRevoke == null) {
                        connection.prepareStatement("DELETE FROM google_drive_sessions WHERE token_hash = ?").use { statement ->
                            statement.setBytes(1, tokenHash)
                            statement.executeUpdate()
                        }
                        if (!hasSession(connection, subject, clientId)) deleteAccount(connection, subject, clientId)
                    }
                    connection.commit()
                    RevocationPlan(subject, clientId, accountToRevoke, operation)
                } catch (error: Exception) {
                    connection.rollback()
                    throw error
                }
            }
        if (plan.account == null) return true

        try {
            revoke(plan.account)
        } catch (error: Exception) {
            if (error !is GoogleRevocationAmbiguousException && error !is CancellationException && plan.operation?.resumed != true) {
                runCatching { clearPendingRevocation(plan.subject, checkNotNull(plan.operation).id) }
                    .exceptionOrNull()
                    ?.let(error::addSuppressed)
            }
            throw error
        }

        dataSource.connection.use { connection ->
            connection.autoCommit = false
            try {
                lockSubject(connection, plan.subject)
                markRemoteRevocation(connection, plan.subject)
                connection.prepareStatement("DELETE FROM google_drive_accounts WHERE google_subject = ?").use { statement ->
                    statement.setString(1, plan.subject)
                    statement.executeUpdate()
                }
                finishRevocation(connection, plan.subject, checkNotNull(plan.operation).id)
                connection.commit()
                return true
            } catch (error: Exception) {
                connection.rollback()
                throw error
            }
        }
    }

    fun invalidateAccount(account: DriveAccount) {
        val rejectedGrantHash = grantHash(account.refreshToken)
        var revocationPending = false
        dataSource.connection.use { connection ->
            connection.autoCommit = false
            try {
                lockSubject(connection, account.subject)
                revocationPending = hasPendingRevocation(connection, account.subject)
                recordRejectedGrant(connection, account.subject, account.clientId, rejectedGrantHash)
                retireSessionsFromRejectedGrant(connection, account.subject, account.clientId, rejectedGrantHash)
                connection.commit()
            } catch (error: Exception) {
                connection.rollback()
                throw error
            }
        }
        if (revocationPending) return

        dataSource.connection.use { connection ->
            connection.autoCommit = false
            try {
                lockSubject(connection, account.subject)
                if (hasPendingRevocation(connection, account.subject)) {
                    connection.commit()
                    return
                }
                connection
                    .prepareStatement(
                        "DELETE FROM google_drive_sessions WHERE google_subject = ? AND oauth_client_id = ? AND refresh_token_hash = ?",
                    ).use { statement ->
                        statement.setString(1, account.subject)
                        statement.setString(2, account.clientId)
                        statement.setBytes(3, rejectedGrantHash)
                        statement.executeUpdate()
                    }
                if (readRefreshToken(connection, account.subject, account.clientId) == account.refreshToken &&
                    !hasSession(connection, account.subject, account.clientId)
                ) {
                    deleteAccount(connection, account.subject, account.clientId)
                }
                connection.commit()
            } catch (error: Exception) {
                connection.rollback()
                throw error
            }
        }
    }

    private fun retireSessionsFromRejectedGrant(
        connection: Connection,
        subject: String,
        clientId: String,
        rejectedGrantHash: ByteArray,
    ) {
        val staleGrant = "google_subject = ? AND oauth_client_id = ? AND refresh_token_hash = ?"
        connection
            .prepareStatement("UPDATE google_drive_sessions SET google_revoked_at = clock_timestamp() WHERE $staleGrant")
            .use { statement ->
                statement.setString(1, subject)
                statement.setString(2, clientId)
                statement.setBytes(3, rejectedGrantHash)
                statement.executeUpdate()
            }
    }

    private fun isRejectedGrant(
        connection: Connection,
        subject: String,
        clientId: String,
        rejectedGrantHash: ByteArray,
    ): Boolean =
        connection
            .prepareStatement(
                """SELECT 1 FROM google_drive_rejected_grants
                   WHERE google_subject = ? AND oauth_client_id = ? AND refresh_token_hash = ?""",
            ).use { statement ->
                statement.setString(1, subject)
                statement.setString(2, clientId)
                statement.setBytes(3, rejectedGrantHash)
                statement.executeQuery().use { it.next() }
            }

    private fun recordRejectedGrant(
        connection: Connection,
        subject: String,
        clientId: String,
        rejectedGrantHash: ByteArray,
    ) {
        connection
            .prepareStatement(
                """INSERT INTO google_drive_rejected_grants (google_subject, oauth_client_id, refresh_token_hash)
                   VALUES (?, ?, ?) ON CONFLICT DO NOTHING""",
            ).use { statement ->
                statement.setString(1, subject)
                statement.setString(2, clientId)
                statement.setBytes(3, rejectedGrantHash)
                statement.executeUpdate()
            }
    }

    private fun findSession(
        connection: Connection,
        tokenHash: ByteArray,
        includeExpired: Boolean = false,
    ): BrokerSession? =
        connection
            .prepareStatement(
                """SELECT google_subject, oauth_client_id, refresh_token_hash, refresh_token_iv,
                   refresh_token_ciphertext, google_revoked_at FROM google_drive_sessions WHERE token_hash = ?""" +
                    if (includeExpired) {
                        ""
                    } else {
                        """ AND ((last_used_at IS NULL AND created_at >= statement_timestamp() - INTERVAL '90 days')
                            OR last_used_at >= statement_timestamp() - INTERVAL '365 days')"""
                    },
            ).use { statement ->
                statement.setBytes(1, tokenHash)
                statement.executeQuery().use { result ->
                    if (!result.next()) {
                        null
                    } else {
                        BrokerSession(
                            result.getString("google_subject"),
                            result.getString("oauth_client_id"),
                            result.getBytes("refresh_token_hash"),
                            result.getBytes("refresh_token_iv"),
                            result.getBytes("refresh_token_ciphertext"),
                            result.getTimestamp("google_revoked_at") != null,
                        )
                    }
                }
            }

    private fun readRefreshToken(
        connection: Connection,
        session: BrokerSession,
    ): String? {
        val sessionCiphertext = session.refreshTokenCiphertext
        if (sessionCiphertext != null) {
            val refreshToken =
                decrypt(
                    sessionCiphertext,
                    checkNotNull(session.refreshTokenIv),
                    session.subject,
                    session.clientId,
                )
            return refreshToken.takeIf { session.grantHash?.contentEquals(grantHash(it)) == true }
        }
        return readRefreshToken(connection, session.subject, session.clientId)
            ?.takeIf { session.grantHash?.contentEquals(grantHash(it)) == true }
    }

    private fun readRefreshToken(
        connection: Connection,
        subject: String,
        clientId: String,
    ): String? =
        connection
            .prepareStatement(
                "SELECT refresh_token_iv, refresh_token_ciphertext FROM google_drive_accounts WHERE google_subject = ? AND oauth_client_id = ?",
            ).use { statement ->
                statement.setString(1, subject)
                statement.setString(2, clientId)
                statement.executeQuery().use { result ->
                    if (!result.next()) {
                        null
                    } else {
                        decrypt(
                            result.getBytes("refresh_token_ciphertext"),
                            result.getBytes("refresh_token_iv"),
                            subject,
                            clientId,
                        )
                    }
                }
            }

    private fun cleanupStaleRevocations(connection: Connection) {
        // A pending marker is durable revocation intent. Expired leases may be claimed by a retry,
        // but elapsed time alone cannot establish Google's revocation outcome.
        connection
            .prepareStatement(
                "DELETE FROM google_drive_revocations WHERE finished_at < clock_timestamp() - INTERVAL '10 minutes'",
            ).use { statement -> statement.executeUpdate() }
    }

    private fun hasPendingRevocation(
        connection: Connection,
        subject: String,
    ): Boolean =
        connection
            .prepareStatement("SELECT 1 FROM google_drive_revocations WHERE google_subject = ? AND finished_at IS NULL")
            .use { statement ->
                statement.setString(1, subject)
                statement.executeQuery().use { it.next() }
            }

    private fun rejectPendingRevocation(
        connection: Connection,
        subject: String,
    ) {
        connection
            .prepareStatement("SELECT 1 FROM google_drive_revocations WHERE google_subject = ? AND finished_at IS NULL FOR UPDATE")
            .use { statement ->
                statement.setString(1, subject)
                statement.executeQuery().use { result ->
                    check(!result.next()) { "Google account revocation is in progress" }
                }
            }
    }

    private fun hasRevocationSince(
        connection: Connection,
        subject: String,
        tokenIssuedAt: Instant,
    ): Boolean =
        connection
            .prepareStatement(
                """SELECT 1 FROM google_drive_revocations
                   WHERE google_subject = ? AND (finished_at IS NULL OR finished_at >= ?)""",
            ).use { statement ->
                statement.setString(1, subject)
                statement.setTimestamp(2, Timestamp.from(tokenIssuedAt))
                statement.executeQuery().use { it.next() }
            }

    private fun beginRevocation(
        connection: Connection,
        subject: String,
    ): RevocationOperation {
        cleanupStaleRevocations(connection)
        val operationId = UUID.randomUUID()
        val marker =
            connection
                .prepareStatement(
                    """SELECT finished_at, lease_expires_at > clock_timestamp() AS lease_active
                       FROM google_drive_revocations WHERE google_subject = ? FOR UPDATE""",
                ).use { statement ->
                    statement.setString(1, subject)
                    statement.executeQuery().use { result ->
                        if (!result.next()) null else result.getTimestamp("finished_at") to result.getBoolean("lease_active")
                    }
                }
        if (marker == null) {
            connection
                .prepareStatement(
                    """INSERT INTO google_drive_revocations
                       (google_subject, started_at, finished_at, operation_id, lease_expires_at)
                       VALUES (?, clock_timestamp(), NULL, ?, clock_timestamp() + INTERVAL '30 seconds')""",
                ).use { statement ->
                    statement.setString(1, subject)
                    statement.setObject(2, operationId)
                    statement.executeUpdate()
                }
            return RevocationOperation(operationId, resumed = false)
        }
        if (marker.first == null && marker.second) throw RevocationOperationInProgressException()
        connection
            .prepareStatement(
                """UPDATE google_drive_revocations
                   SET started_at = clock_timestamp(), finished_at = NULL, operation_id = ?,
                       lease_expires_at = clock_timestamp() + INTERVAL '30 seconds'
                   WHERE google_subject = ?""",
            ).use { statement ->
                statement.setObject(1, operationId)
                statement.setString(2, subject)
                check(statement.executeUpdate() == 1) { "Google account revocation marker disappeared" }
            }
        return RevocationOperation(operationId, resumed = marker.first == null)
    }

    private fun finishRevocation(
        connection: Connection,
        subject: String,
        operationId: UUID,
    ) {
        connection
            .prepareStatement(
                """UPDATE google_drive_revocations SET finished_at = clock_timestamp(), lease_expires_at = NULL
                   WHERE google_subject = ? AND operation_id = ? AND finished_at IS NULL""",
            ).use { statement ->
                statement.setString(1, subject)
                statement.setObject(2, operationId)
                check(statement.executeUpdate() == 1) { "Google account revocation operation is no longer owned" }
            }
    }

    private fun clearPendingRevocation(
        subject: String,
        operationId: UUID,
    ) {
        dataSource.connection.use { connection ->
            connection.autoCommit = false
            try {
                lockSubject(connection, subject)
                connection
                    .prepareStatement(
                        "DELETE FROM google_drive_revocations WHERE google_subject = ? AND operation_id = ? AND finished_at IS NULL",
                    )
                    .use { statement ->
                        statement.setString(1, subject)
                        statement.setObject(2, operationId)
                        statement.executeUpdate()
                    }
                connection.commit()
            } catch (error: Exception) {
                connection.rollback()
                throw error
            }
        }
    }

    private fun markRemoteRevocation(
        connection: Connection,
        subject: String,
        clientId: String? = null,
    ) {
        connection
            .prepareStatement(
                buildString {
                    append("UPDATE google_drive_sessions SET google_revoked_at = clock_timestamp()")
                    append(" WHERE google_subject = ? AND google_revoked_at IS NULL")
                    if (clientId != null) append(" AND oauth_client_id = ?")
                },
            ).use { statement ->
                statement.setString(1, subject)
                clientId?.let { statement.setString(2, it) }
                statement.executeUpdate()
            }
    }

    private fun hasSession(
        connection: Connection,
        subject: String,
        clientId: String? = null,
        excludedTokenHash: ByteArray? = null,
    ): Boolean =
        connection
            .prepareStatement(
                buildString {
                    append("SELECT 1 FROM google_drive_sessions WHERE google_subject = ? AND google_revoked_at IS NULL")
                    append(" AND refresh_token_hash IS NOT NULL AND refresh_token_ciphertext IS NOT NULL")
                    append(" AND ((last_used_at IS NULL AND created_at >= statement_timestamp() - INTERVAL '90 days')")
                    append(" OR last_used_at >= statement_timestamp() - INTERVAL '365 days')")
                    if (clientId != null) append(" AND oauth_client_id = ?")
                    if (excludedTokenHash != null) append(" AND token_hash <> ?")
                    append(" LIMIT 1")
                },
            ).use { statement ->
                var index = 1
                statement.setString(index++, subject)
                clientId?.let { statement.setString(index++, it) }
                excludedTokenHash?.let { statement.setBytes(index++, it) }
                statement.executeQuery().use { it.next() }
            }

    private fun deleteAccount(
        connection: Connection,
        subject: String,
        clientId: String,
    ) {
        connection
            .prepareStatement("DELETE FROM google_drive_accounts WHERE google_subject = ? AND oauth_client_id = ?")
            .use { statement ->
                statement.setString(1, subject)
                statement.setString(2, clientId)
                statement.executeUpdate()
            }
    }

    private fun deleteExpiredSessions(
        connection: Connection,
        subject: String,
        clientId: String,
        exceptTokenHash: ByteArray? = null,
    ) {
        connection
            .prepareStatement(
                """DELETE FROM google_drive_sessions
                   WHERE google_subject = ? AND oauth_client_id = ?
                     ${if (exceptTokenHash != null) "AND token_hash <> ?" else ""}
                     AND ((last_used_at IS NULL AND created_at < statement_timestamp() - INTERVAL '90 days')
                       OR last_used_at < statement_timestamp() - INTERVAL '365 days')""",
            ).use { statement ->
                statement.setString(1, subject)
                statement.setString(2, clientId)
                exceptTokenHash?.let { statement.setBytes(3, it) }
                statement.executeUpdate()
            }
    }

    private fun lockSubject(
        connection: Connection,
        subject: String,
    ) {
        connection
            .prepareStatement("SELECT pg_advisory_xact_lock(hashtext(?)::bigint)")
            .use { statement ->
                statement.setString(1, subject)
                statement.executeQuery().use { it.next() }
            }
    }

    private fun lockAccount(
        connection: Connection,
        subject: String,
        clientId: String,
    ) {
        connection
            .prepareStatement(
                "SELECT 1 FROM google_drive_accounts WHERE google_subject = ? AND oauth_client_id = ? FOR UPDATE",
            ).use { statement ->
                statement.setString(1, subject)
                statement.setString(2, clientId)
                statement.executeQuery().use { it.next() }
            }
    }

    private fun encrypt(
        value: String,
        iv: ByteArray,
        subject: String,
        clientId: String,
    ): ByteArray = cipher(Cipher.ENCRYPT_MODE, iv, subject, clientId).doFinal(value.toByteArray(Charsets.UTF_8))

    private fun decrypt(
        value: ByteArray,
        iv: ByteArray,
        subject: String,
        clientId: String,
    ): String = cipher(Cipher.DECRYPT_MODE, iv, subject, clientId).doFinal(value).toString(Charsets.UTF_8)

    private fun cipher(
        mode: Int,
        iv: ByteArray,
        subject: String,
        clientId: String,
    ): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(encryptionKey, "AES"), GCMParameterSpec(128, iv))
            updateAAD("$subject\n$clientId".toByteArray(Charsets.UTF_8))
        }

    private fun decodeToken(value: String): ByteArray? =
        runCatching { Base64.getUrlDecoder().decode(value) }.getOrNull()?.takeIf { it.size == 32 }

    private fun hash(value: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(value)

    private fun grantHash(refreshToken: String): ByteArray = hash(refreshToken.toByteArray(Charsets.UTF_8))
}
