/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** A tool the MCP server exposes. Failures are reported to the client as tool errors. */
class McpTool(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
    val handler: suspend (arguments: JsonObject) -> JsonElement,
)

/** Thrown by tool handlers for invalid input or unavailable state; the message is shown to the client. */
class McpToolException(
    message: String,
) : Exception(message)

/** JSON-RPC 2.0 handler for the MCP lifecycle, ping and tool methods. */
class McpProtocol(
    tools: List<McpTool>,
    private val serverVersion: String,
) {
    private val toolsByName = tools.associateBy { it.name }

    /** Returns the JSON response body, or null when the message is a notification or response that needs no reply. */
    suspend fun handle(body: String): String? {
        val message =
            try {
                json.parseToJsonElement(body)
            } catch (_: Exception) {
                return errorResponse(JsonNull, PARSE_ERROR, "Parse error").toString()
            }
        val request = message as? JsonObject ?: return errorResponse(JsonNull, INVALID_REQUEST, "Invalid request").toString()
        val id = request["id"]
        val method = (request["method"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (method == null) {
            // Responses to server requests are never expected because this server sends none.
            return if (id == null || "result" in request || "error" in request) {
                null
            } else {
                errorResponse(id, INVALID_REQUEST, "Invalid request").toString()
            }
        }
        if (id == null) return null
        val params = request["params"] as? JsonObject ?: JsonObject(emptyMap())
        val response =
            when (method) {
                "initialize" -> resultResponse(id, initializeResult(params))
                "ping" -> resultResponse(id, JsonObject(emptyMap()))
                "tools/list" -> resultResponse(id, toolsListResult())
                "tools/call" -> callTool(id, params)
                else -> errorResponse(id, METHOD_NOT_FOUND, "Method not found: $method")
            }
        return response.toString()
    }

    private fun initializeResult(params: JsonObject): JsonObject {
        val requested = (params["protocolVersion"] as? JsonPrimitive)?.contentOrNull
        return buildJsonObject {
            put("protocolVersion", requested?.takeIf { it in SUPPORTED_PROTOCOL_VERSIONS } ?: SUPPORTED_PROTOCOL_VERSIONS.first())
            put("capabilities", buildJsonObject { put("tools", buildJsonObject { put("listChanged", false) }) })
            put(
                "serverInfo",
                buildJsonObject {
                    put("name", SERVER_NAME)
                    put("version", serverVersion)
                },
            )
        }
    }

    private fun toolsListResult(): JsonObject =
        buildJsonObject {
            put(
                "tools",
                buildJsonArray {
                    toolsByName.values.forEach { tool ->
                        add(
                            buildJsonObject {
                                put("name", tool.name)
                                put("description", tool.description)
                                put("inputSchema", tool.inputSchema)
                            },
                        )
                    }
                },
            )
        }

    private suspend fun callTool(
        id: JsonElement,
        params: JsonObject,
    ): JsonObject {
        val name = (params["name"] as? JsonPrimitive)?.contentOrNull
        val tool = name?.let(toolsByName::get) ?: return errorResponse(id, INVALID_PARAMS, "Unknown tool: $name")
        val arguments = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        val result =
            try {
                toolResult(json.encodeToString(JsonElement.serializer(), tool.handler(arguments)), isError = false)
            } catch (error: CancellationException) {
                throw error
            } catch (error: McpToolException) {
                toolResult(error.message.orEmpty(), isError = true)
            } catch (error: Exception) {
                toolResult(error.message ?: error::class.simpleName.orEmpty(), isError = true)
            }
        return resultResponse(id, result)
    }

    private fun toolResult(
        text: String,
        isError: Boolean,
    ): JsonObject =
        buildJsonObject {
            put(
                "content",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("type", "text")
                            put("text", text)
                        },
                    )
                },
            )
            put("isError", isError)
        }

    private fun resultResponse(
        id: JsonElement,
        result: JsonObject,
    ): JsonObject =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("result", result)
        }

    private fun errorResponse(
        id: JsonElement,
        code: Int,
        message: String,
    ): JsonObject =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put(
                "error",
                buildJsonObject {
                    put("code", code)
                    put("message", message)
                },
            )
        }

    companion object {
        const val SERVER_NAME = "metrolist"

        // Newest first; an unknown requested version gets the newest one.
        val SUPPORTED_PROTOCOL_VERSIONS = listOf("2025-06-18", "2025-03-26", "2024-11-05")

        private const val PARSE_ERROR = -32700
        private const val INVALID_REQUEST = -32600
        private const val METHOD_NOT_FOUND = -32601
        private const val INVALID_PARAMS = -32602

        private val json = Json { ignoreUnknownKeys = true }
    }
}
