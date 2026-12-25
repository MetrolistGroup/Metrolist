/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.cli

import com.metrolist.shared.remoteapi.ApiClientStore
import com.metrolist.shared.remoteapi.DEFAULT_REMOTE_API_PORT
import com.metrolist.shared.remoteapi.REMOTE_API_BASE_PATH
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.io.PrintStream
import java.net.Proxy
import java.util.concurrent.TimeUnit

private const val TOKEN_VARIABLE = "METROLIST_API_TOKEN"
private const val URL_VARIABLE = "METROLIST_API_URL"

private const val EXIT_OK = 0
private const val EXIT_FAILED = 1
private const val EXIT_USAGE = 2

private class CliException(
    message: String,
    val exitCode: Int = EXIT_USAGE,
) : Exception(message)

/**
 * `metrolist api`, a client for the remote API of a running Metrolist. Operations and their options come from the
 * server, so new ones need no change here. Its text is protocol text like that of the API and is not localized.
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
                output.println(APP_USAGE)
                EXIT_OK
            }
        } catch (error: CliException) {
            errors.println(error.message)
            error.exitCode
        } catch (_: IOException) {
            errors.println("Cannot reach the remote API at ${baseUrl()}. Start Metrolist and turn on Integrations > Remote API.")
            EXIT_FAILED
        }

    private fun execute(arguments: List<String>): Int {
        val name = arguments.firstOrNull()?.takeUnless { it in HELP_OPTIONS }
        // Printed first, because listing the operations needs the running app and a token, which this explains.
        if (name == null) output.println(API_USAGE)
        val operations = operations()
        if (name == null) {
            output.println("\nOperations:")
            operations.forEach { output.println("  ${it.text("name")}\n      ${it.text("description")}") }
            return EXIT_OK
        }
        val operation =
            operations.firstOrNull { it.text("name") == name }
                ?: throw CliException("Unknown operation: $name. Run without an operation to list them.")
        val options = parseOptions(arguments.drop(1), operation.properties())
        if (options.help) {
            output.println(operationHelp(operation))
            return EXIT_OK
        }
        if (operation.isDestructive() && !options.confirmed) throw CliException("$name cannot be undone. Add $CONFIRM_OPTION to run it.")
        output.println(request(name, options.body))
        return EXIT_OK
    }

    private fun operations(): List<JsonObject> {
        val answer = request("operations", body = null)
        val operations = runCatching { Json.parseToJsonElement(answer) }.getOrNull() as? JsonArray
        return operations?.filterIsInstance<JsonObject>()
            ?: throw CliException("$URL_VARIABLE does not point to the remote API of Metrolist.", EXIT_FAILED)
    }

    private fun request(
        path: String,
        body: JsonObject?,
    ): String {
        val token =
            System.getenv(TOKEN_VARIABLE)?.trim()?.takeIf(String::isNotEmpty)
                ?: throw CliException("Set $TOKEN_VARIABLE to a client token from Integrations > Remote API.")
        val request =
            try {
                Request
                    .Builder()
                    .url("${baseUrl()}$REMOTE_API_BASE_PATH/$path")
                    .header("Authorization", ApiClientStore.BEARER_PREFIX + token)
                    .apply { if (body != null) post(body.toString().toRequestBody(JSON_MEDIA_TYPE)) }
                    .build()
            } catch (_: IllegalArgumentException) {
                // The cause can quote the header value, which holds the token.
                throw CliException("$URL_VARIABLE or $TOKEN_VARIABLE is not valid.")
            }
        client.newCall(request).execute().use { response ->
            val text = response.body.string()
            if (response.isSuccessful) return text
            throw CliException(
                when {
                    response.code == UNAUTHORIZED -> "The remote API rejected the token in $TOKEN_VARIABLE."
                    text.startsWith("{") -> text
                    else -> "The remote API answered with status ${response.code}."
                },
                EXIT_FAILED,
            )
        }
    }

    private fun baseUrl(): String =
        System
            .getenv(URL_VARIABLE)
            ?.trim()
            ?.trimEnd('/')
            ?.takeIf(String::isNotEmpty)
            ?: "http://127.0.0.1:$DEFAULT_REMOTE_API_PORT"

    private val client by lazy {
        OkHttpClient
            .Builder()
            // The token must not pass through a proxy set for other traffic.
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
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
                if (name in required) append(" (required)")
                schema.text("description").takeIf(String::isNotEmpty)?.let { append("  $it") }
                appendLine()
            }
            append("  $JSON_OPTION <object>  All arguments as one JSON object, or - to read it from standard input.")
            if (operation.isDestructive()) append("\n  $CONFIRM_OPTION  Required, because this cannot be undone.")
        }

    private const val JSON_OPTION = "--json"
    private const val CONFIRM_OPTION = "--yes"
    private const val UNAUTHORIZED = 401

    private const val APP_USAGE = """Usage:
  metrolist [--minimized]                Start Metrolist
  metrolist $COMMAND <operation> [options]    Control a running Metrolist, see metrolist $COMMAND --help"""

    private const val API_USAGE = """Usage: metrolist $COMMAND <operation> [--option value]...

Controls a running Metrolist through its remote API and prints JSON.
Add --help after an operation to see its options.

Turn on Integrations > Remote API in Metrolist and add a client to get a token.
  $TOKEN_VARIABLE  Client token (required)
  $URL_VARIABLE    Address of the API, http://127.0.0.1:$DEFAULT_REMOTE_API_PORT by default"""

    private val HELP_OPTIONS = setOf("--help", "-h")
    private val JSON_MEDIA_TYPE = "application/json".toMediaType()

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

        fun value(option: String): String = options.getOrNull(index++) ?: throw CliException("$option needs a value.")

        while (index < options.size) {
            val option = options[index++]
            if (option in HELP_OPTIONS) return Options(JsonObject(result), confirmed, help = true)
            if (option == CONFIRM_OPTION) {
                confirmed = true
                continue
            }
            if (option == JSON_OPTION) {
                val text = value(option).let { if (it == "-") System.`in`.readBytes().decodeToString() else it }
                result += parseJson(option, text) as? JsonObject ?: throw CliException("$option needs a JSON object.")
                continue
            }
            val name = option.removePrefix("--").replace('-', '_')
            val schema = properties[name]?.takeIf { option.startsWith("--") } ?: throw CliException("Unknown option: $option")
            when (schema.text("type")) {
                "boolean" -> {
                    val explicit = options.getOrNull(index)?.toBooleanStrictOrNull()
                    if (explicit != null) index++
                    result[name] = JsonPrimitive(explicit ?: true)
                }

                "integer" -> {
                    result[name] = JsonPrimitive(value(option).toLongOrNull() ?: throw CliException("$option needs a whole number."))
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
            throw CliException("$option needs valid JSON.")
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
