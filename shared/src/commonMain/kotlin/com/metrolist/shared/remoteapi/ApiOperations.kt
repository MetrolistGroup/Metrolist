/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.remoteapi

import com.metrolist.shared.utils.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What an operation does, so that a client can ask its user before it runs one. */
enum class ApiEffect {
    READS,

    /** Adds something, or changes something that another call can change back. */
    CHANGES,

    /** Removes data that the API cannot restore. */
    DELETES,
}

/** One operation of the remote API. Both the JSON endpoints and the MCP adapter run these handlers. */
class ApiOperation(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
    val effect: ApiEffect,
    val handler: suspend (arguments: JsonObject) -> JsonElement,
)

/** Thrown by operations for invalid input or unavailable state; the message and details are shown to the client. */
class ApiException(
    message: String,
    val details: JsonObject? = null,
) : Exception(message)

/** Fixed text for unexpected failures; the cause is logged locally and never sent to the client. */
internal const val API_INTERNAL_ERROR_MESSAGE = "The operation failed."

internal fun errorJson(
    message: String,
    details: JsonObject?,
): JsonObject =
    buildJsonObject {
        put("error", message)
        details?.forEach { (key, value) -> put(key, value) }
    }

/** The operations a transport can run, looked up by name. */
class ApiOperations(
    val list: List<ApiOperation>,
) {
    private val byName = list.associateBy { it.name }

    suspend fun call(
        name: String,
        arguments: JsonObject,
    ): ApiCallResult {
        val operation = byName[name] ?: return ApiCallResult.UnknownOperation
        return try {
            ApiCallResult.Success(operation.handler(arguments))
        } catch (_: CancellationException) {
            // The request itself is still active when an account change cancels the YouTube Music calls of an operation.
            currentCoroutineContext().ensureActive()
            ApiCallResult.Rejected("The YouTube Music account changed during the operation. Check the result before retrying.", null)
        } catch (error: ApiException) {
            ApiCallResult.Rejected(error.message.orEmpty(), error.details)
        } catch (error: Exception) {
            Logger.e(REMOTE_API_LOG_TAG, "Operation $name failed", error)
            ApiCallResult.Failed
        }
    }
}

internal const val REMOTE_API_LOG_TAG = "RemoteApi"

/** The outcome of running an operation, shared by every transport. */
sealed interface ApiCallResult {
    data class Success(
        val value: JsonElement,
    ) : ApiCallResult

    /** An error the operation reported on purpose, safe to show to the client. */
    data class Rejected(
        val message: String,
        val details: JsonObject?,
    ) : ApiCallResult

    data object UnknownOperation : ApiCallResult

    /** An unexpected failure; the client only learns that it happened. */
    data object Failed : ApiCallResult
}
