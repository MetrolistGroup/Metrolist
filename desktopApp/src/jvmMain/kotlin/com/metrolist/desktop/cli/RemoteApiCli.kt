/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.cli

import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.remote_api_cli_api_usage
import com.metrolist.shared.generated.resources.remote_api_cli_app_usage
import com.metrolist.shared.generated.resources.remote_api_cli_confirm
import com.metrolist.shared.generated.resources.remote_api_cli_confirm_help
import com.metrolist.shared.generated.resources.remote_api_cli_invalid_setting
import com.metrolist.shared.generated.resources.remote_api_cli_json_help
import com.metrolist.shared.generated.resources.remote_api_cli_needs_json
import com.metrolist.shared.generated.resources.remote_api_cli_needs_number
import com.metrolist.shared.generated.resources.remote_api_cli_needs_object
import com.metrolist.shared.generated.resources.remote_api_cli_needs_value
import com.metrolist.shared.generated.resources.remote_api_cli_no_answer
import com.metrolist.shared.generated.resources.remote_api_cli_no_token
import com.metrolist.shared.generated.resources.remote_api_cli_operations
import com.metrolist.shared.generated.resources.remote_api_cli_rejected_token
import com.metrolist.shared.generated.resources.remote_api_cli_required
import com.metrolist.shared.generated.resources.remote_api_cli_status
import com.metrolist.shared.generated.resources.remote_api_cli_unknown_operation
import com.metrolist.shared.generated.resources.remote_api_cli_unknown_option
import com.metrolist.shared.generated.resources.remote_api_cli_unprotected
import com.metrolist.shared.generated.resources.remote_api_cli_unreachable
import com.metrolist.shared.generated.resources.remote_api_cli_wrong_server
import com.metrolist.shared.remoteapi.ApiClientStore
import com.metrolist.shared.remoteapi.DEFAULT_REMOTE_API_PORT
import com.metrolist.shared.remoteapi.REMOTE_API_BASE_PATH
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.io.PrintStream
import java.net.ConnectException
import java.net.Proxy
import java.util.concurrent.TimeUnit

private const val TOKEN_VARIABLE = "METROLIST_API_TOKEN"
private const val URL_VARIABLE = "METROLIST_API_URL"
private const val ALLOW_HTTP_VARIABLE = "METROLIST_API_ALLOW_HTTP"
private const val DEFAULT_URL = "http://127.0.0.1:$DEFAULT_REMOTE_API_PORT"

private const val EXIT_OK = 0
private const val EXIT_FAILED = 1
private const val EXIT_USAGE = 2

private class CliException(
    message: String,
    val exitCode: Int = EXIT_USAGE,
) : Exception(message)

/**
 * `metrolist api`, a client for the remote API of a running Metrolist. Operations and their options come from the
 * server, so new ones need no change here.
 */
internal object RemoteApiCli {
    private const val COMMAND = "api"

    // System.out uses the console encoding, which would replace titles in other scripts when the output is piped.
    private val output = PrintStream(FileOutputStream(FileDescriptor.out), true, Charsets.UTF_8)
    private val errors = PrintStream(FileOutputStream(FileDescriptor.err), true, Charsets.UTF_8)

    /** Whether the arguments ask for terminal output instead of the app. */
    fun handles(arguments: Array<String>): Boolean = arguments.firstOrNull().let { it == COMMAND || it in HELP_OPTIONS }

    /** Runs the command and returns the exit code. Results go to stdout, errors to stderr. */
    fun run(arguments: List<String>): Int =
        try {
            if (arguments.first() == COMMAND) {
                execute(arguments.drop(1))
            } else {
                output.println(message(Res.string.remote_api_cli_app_usage))
                EXIT_OK
            }
        } catch (error: CliException) {
            errors.println(error.message)
            error.exitCode
        } catch (_: IOException) {
            errors.println(message(Res.string.remote_api_cli_unreachable, baseUrl()))
            EXIT_FAILED
        }

    private fun execute(arguments: List<String>): Int {
        val name = arguments.firstOrNull()?.takeUnless { it in HELP_OPTIONS }
        // Printed first, because listing the operations needs the running app and a token, which this explains.
        if (name == null) output.println(apiUsage())
        val operations = operations()
        if (name == null) {
            output.println("\n" + message(Res.string.remote_api_cli_operations))
            operations.forEach { output.println("  ${it.text("name")}\n      ${it.text("description")}") }
            return EXIT_OK
        }
        val operation =
            operations.firstOrNull { it.text("name") == name }
                ?: throw usageError(Res.string.remote_api_cli_unknown_operation, name)
        val options = parseOptions(arguments.drop(1), operation.properties())
        if (options.help) {
            output.println(operationHelp(operation))
            return EXIT_OK
        }
        if (operation.isDestructive() && !options.confirmed) {
            throw usageError(Res.string.remote_api_cli_confirm, name, CONFIRM_OPTION)
        }
        val answer =
            try {
                request(name, options.body)
            } catch (error: ConnectException) {
                throw error
            } catch (_: IOException) {
                // The request may have arrived, so "unreachable" would invite the caller to repeat it.
                throw CliException(message(Res.string.remote_api_cli_no_answer, name), EXIT_FAILED)
            }
        output.println(answer)
        return EXIT_OK
    }

    private fun operations(): List<JsonObject> {
        val answer = request("operations", body = null)
        val operations = runCatching { Json.parseToJsonElement(answer) }.getOrNull() as? JsonArray
        return operations?.filterIsInstance<JsonObject>()
            ?: throw CliException(message(Res.string.remote_api_cli_wrong_server, URL_VARIABLE), EXIT_FAILED)
    }

    private fun request(
        path: String,
        body: JsonObject?,
    ): String {
        val token =
            System.getenv(TOKEN_VARIABLE)?.trim()?.takeIf(String::isNotEmpty)
                ?: throw usageError(Res.string.remote_api_cli_no_token, TOKEN_VARIABLE)
        requireProtectedConnection()
        val request =
            try {
                Request
                    .Builder()
                    .url("${baseUrl()}$REMOTE_API_BASE_PATH/$path")
                    .header("Authorization", ApiClientStore.BEARER_PREFIX + token)
                    .apply { if (body != null) post(OneShotBody(body.toString().toRequestBody(JSON_MEDIA_TYPE))) }
                    .build()
            } catch (_: IllegalArgumentException) {
                // The cause can quote the header value, which holds the token.
                throw usageError(Res.string.remote_api_cli_invalid_setting, URL_VARIABLE, TOKEN_VARIABLE)
            }
        client.newCall(request).execute().use { response ->
            val text = response.body.string()
            if (response.isSuccessful) return text
            throw CliException(
                when {
                    response.code == UNAUTHORIZED -> message(Res.string.remote_api_cli_rejected_token, TOKEN_VARIABLE)
                    text.startsWith("{") -> text
                    else -> message(Res.string.remote_api_cli_status, response.code)
                },
                EXIT_FAILED,
            )
        }
    }

    /** HTTP shows the token to everyone on the way, so it needs the user's consent unless it stays on this device. */
    private fun requireProtectedConnection() {
        val url = baseUrl().toHttpUrlOrNull() ?: throw usageError(Res.string.remote_api_cli_invalid_setting, URL_VARIABLE, TOKEN_VARIABLE)
        val staysOnDevice = url.host == "localhost" || url.host == "::1" || url.host.matches(LOOPBACK_ADDRESS)
        if (url.isHttps || staysOnDevice || System.getenv(ALLOW_HTTP_VARIABLE) == "1") return
        throw usageError(Res.string.remote_api_cli_unprotected, baseUrl(), ALLOW_HTTP_VARIABLE)
    }

    private fun baseUrl(): String =
        System
            .getenv(URL_VARIABLE)
            ?.trim()
            ?.trimEnd('/')
            ?.takeIf(String::isNotEmpty)
            ?: DEFAULT_URL

    private val client by lazy {
        OkHttpClient
            .Builder()
            // The token must not pass through a proxy set for other traffic.
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            // A repeated request could create a playlist twice.
            .retryOnConnectionFailure(false)
            // An import can look up thousands of songs before it answers.
            .readTimeout(0, TimeUnit.SECONDS)
            .build()
    }

    private fun operationHelp(operation: JsonObject): String =
        buildString {
            appendLine(operation.text("description"))
            val required = (operation.schema()["required"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            operation.properties().forEach { (name, schema) ->
                append("  --${name.replace('_', '-')} <${schema.text("type")}>")
                if (name in required) append(" (${message(Res.string.remote_api_cli_required)})")
                schema.text("description").takeIf(String::isNotEmpty)?.let { append("  $it") }
                appendLine()
            }
            append("  $JSON_OPTION <object>  " + message(Res.string.remote_api_cli_json_help))
            if (operation.isDestructive()) append("\n  $CONFIRM_OPTION  " + message(Res.string.remote_api_cli_confirm_help))
        }

    private const val JSON_OPTION = "--json"
    private const val CONFIRM_OPTION = "--yes"
    private const val UNAUTHORIZED = 401
    private val LOOPBACK_ADDRESS = Regex("""127(\.\d{1,3}){3}""")

    private fun apiUsage(): String = message(Res.string.remote_api_cli_api_usage, TOKEN_VARIABLE, URL_VARIABLE, DEFAULT_URL)

    private fun usageError(
        resource: StringResource,
        vararg arguments: Any,
    ) = CliException(message(resource, *arguments))

    private fun message(
        resource: StringResource,
        vararg arguments: Any,
    ): String = runBlocking { getString(resource, *arguments) }

    private val HELP_OPTIONS = setOf("--help", "-h")
    private val JSON_MEDIA_TYPE = "application/json".toMediaType()

    /** OkHttp repeats a request on its own, for example after a 503 with "Retry-After: 0", unless its body can be sent only once. */
    private class OneShotBody(
        private val body: RequestBody,
    ) : RequestBody() {
        override fun contentType() = body.contentType()

        override fun contentLength() = body.contentLength()

        override fun isOneShot() = true

        override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
    }

    private class Options(
        val body: JsonObject,
        val confirmed: Boolean,
        val help: Boolean = false,
    )

    // Reads the flags in the same pass as the values, so a value such as "--help" stays text.
    private fun parseOptions(
        options: List<String>,
        properties: Map<String, JsonObject>,
    ): Options {
        val result = mutableMapOf<String, JsonElement>()
        var confirmed = false
        var index = 0

        fun value(option: String): String = options.getOrNull(index++) ?: throw usageError(Res.string.remote_api_cli_needs_value, option)

        while (index < options.size) {
            val option = options[index++]
            if (option in HELP_OPTIONS) return Options(JsonObject(result), confirmed, help = true)
            if (option == CONFIRM_OPTION) {
                confirmed = true
                continue
            }
            if (option == JSON_OPTION) {
                val text = value(option).let { if (it == "-") System.`in`.readBytes().decodeToString() else it }
                result += parseJson(option, text) as? JsonObject ?: throw usageError(Res.string.remote_api_cli_needs_object, option)
                continue
            }
            val name = option.removePrefix("--").replace('-', '_')
            val schema =
                properties[name]?.takeIf { option.startsWith("--") }
                    ?: throw usageError(Res.string.remote_api_cli_unknown_option, option)
            when (schema.text("type")) {
                "boolean" -> {
                    val explicit = options.getOrNull(index)?.toBooleanStrictOrNull()
                    if (explicit != null) index++
                    result[name] = JsonPrimitive(explicit ?: true)
                }

                "integer" -> {
                    val number = value(option).toLongOrNull() ?: throw usageError(Res.string.remote_api_cli_needs_number, option)
                    result[name] = JsonPrimitive(number)
                }

                "array" -> {
                    // Repeating the option adds an item. Items that are not text are written as JSON.
                    val text = value(option)
                    val isText = (schema["items"] as? JsonObject)?.text("type") == "string"
                    val item = if (isText) JsonPrimitive(text) else parseJson(option, text)
                    result[name] = JsonArray((result[name] as? JsonArray).orEmpty() + item)
                }

                "string" -> {
                    result[name] = JsonPrimitive(value(option))
                }

                else -> {
                    result[name] = parseJson(option, value(option))
                }
            }
        }
        return Options(JsonObject(result), confirmed)
    }

    private fun parseJson(
        option: String,
        text: String,
    ): JsonElement =
        try {
            Json.parseToJsonElement(text)
        } catch (_: IllegalArgumentException) {
            throw usageError(Res.string.remote_api_cli_needs_json, option)
        }

    private fun JsonObject.isDestructive(): Boolean = (this["destructive"] as? JsonPrimitive)?.booleanOrNull == true

    private fun JsonObject.schema(): JsonObject = this["input_schema"] as? JsonObject ?: JsonObject(emptyMap())

    private fun JsonObject.properties(): Map<String, JsonObject> =
        (schema()["properties"] as? JsonObject)
            .orEmpty()
            .mapNotNull { (name, value) -> (value as? JsonObject)?.let { name to it } }
            .toMap()

    private fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
}
