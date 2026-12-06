package com.delamain.ops.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** One tool call Claude asked for. */
data class ToolCall(val id: String, val name: String, val input: JsonObject)

/** Parsed response from the Messages API. */
data class ClaudeTurn(
    val text: String,
    val toolCalls: List<ToolCall>,
    val stopReason: String,
    /** The assistant message exactly as returned, to append to the running conversation. */
    val rawAssistantContent: JsonArray
)

/** The outcome of one tool call, sent back to Claude. */
data class ToolResult(val id: String, val output: String, val isError: Boolean, val image: ImageAttachment?)

/** A remote MCP server to attach to a request (token may be blank for open servers). */
data class McpServer(val name: String, val url: String, val token: String)

/** A base64 image to send to Claude. */
data class ImageAttachment(val mediaType: String, val base64Data: String)

/**
 * Minimal Anthropic Messages API client with tool use, vision and prompt caching.
 * Messages are kept as raw JSON so tool_use / tool_result / image blocks pass through untouched.
 */
class ClaudeClient {

    private val json = Json { ignoreUnknownKeys = true }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun send(
        apiKey: String,
        model: String,
        system: String,
        messages: List<JsonObject>,
        tools: JsonArray,
        maxTokens: Int = 8000,
        mcpServers: List<McpServer> = emptyList(),
        /** When set, the reply streams in and each text piece is passed here as it arrives. */
        onText: ((String) -> Unit)? = null
    ): Result<ClaudeTurn> = withContext(Dispatchers.IO) {
        runCatching {
            require(apiKey.isNotBlank()) { "No Anthropic API key saved. Open Brain → paste your key." }

            val body = buildJsonObject {
                put("model", model)
                put("max_tokens", maxTokens)
                // Thinking can't be switched off on Sonnet/Opus 5.5. On Sonnet, "between_tools" skips the
                // up-front thinking so each phone step starts faster; other models use their default.
                if (model.contains("sonnet")) put("thinking", buildJsonObject { put("type", "between_tools") })
                // Cache the long, stable system prompt + tool list between steps to cut cost.
                put("system", buildJsonArray {
                    add(buildJsonObject {
                        put("type", "text")
                        put("text", system)
                        put("cache_control", buildJsonObject { put("type", "ephemeral") })
                    })
                })
                if (tools.isNotEmpty() || mcpServers.isNotEmpty()) put("tools", if (mcpServers.isEmpty()) tools else JsonArray(tools + mcpServers.map { s ->
                    buildJsonObject {
                        put("type", "mcp_toolset")
                        put("mcp_server_name", s.name)
                    }
                }))
                if (mcpServers.isNotEmpty()) put("mcp_servers", buildJsonArray {
                    mcpServers.forEach { s ->
                        add(buildJsonObject {
                            put("type", "url")
                            put("url", s.url)
                            put("name", s.name)
                            if (s.token.isNotBlank()) put("authorization_token", s.token)
                        })
                    }
                })
                put("messages", JsonArray(withRollingCache(messages)))
                if (onText != null) put("stream", true)
            }

            val request = Request.Builder()
                .url("https://api.anthropic.com/v1/messages")
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2023-06-01")
                .header("content-type", "application/json")
                .apply { if (mcpServers.isNotEmpty()) header("anthropic-beta", "mcp-client-2025-11-20") }
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()

            if (onText != null) {
                return@runCatching httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        val raw = response.body?.string().orEmpty()
                        val apiMsg = runCatching {
                            json.parseToJsonElement(raw).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                        }.getOrNull()
                        error("Claude API ${response.code}: ${apiMsg ?: raw.take(300)}")
                    }
                    readStream(response.body ?: error("Empty response."), onText)
                }
            }

            httpClient.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                val parsed = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
                if (!response.isSuccessful || parsed == null) {
                    val apiMsg = parsed?.get("error")?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                    error("Claude API ${response.code}: ${apiMsg ?: raw.take(300)}")
                }
                val content = parsed["content"]?.jsonArray ?: JsonArray(emptyList())
                val texts = mutableListOf<String>()
                val calls = mutableListOf<ToolCall>()
                content.forEach { block ->
                    val obj = block.jsonObject
                    when (obj["type"]?.jsonPrimitive?.contentOrNull) {
                        "text" -> obj["text"]?.jsonPrimitive?.contentOrNull?.let { texts.add(it) }
                        "tool_use" -> calls.add(
                            ToolCall(
                                id = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                                name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                                input = obj["input"] as? JsonObject ?: JsonObject(emptyMap())
                            )
                        )
                    }
                }
                ClaudeTurn(
                    text = texts.joinToString("\n").trim(),
                    toolCalls = calls,
                    stopReason = parsed["stop_reason"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    rawAssistantContent = content
                )
            }
        }
    }

    /**
     * Rebuilds the assistant message from server-sent events. Every block (text, thinking with its signature,
     * tool calls, connector blocks) is reassembled exactly so it can be sent back unchanged.
     */
    private fun readStream(body: okhttp3.ResponseBody, onText: (String) -> Unit): ClaudeTurn {
        val blocks = sortedMapOf<Int, MutableMap<String, JsonElement>>()
        val partialJson = mutableMapOf<Int, StringBuilder>()
        var stopReason = ""
        val source = body.source()
        while (!source.exhausted()) {
            val line = source.readUtf8Line() ?: break
            if (!line.startsWith("data:")) continue
            val data = line.removePrefix("data:").trim()
            if (data.isEmpty()) continue
            val ev = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
            when (ev["type"]?.jsonPrimitive?.contentOrNull) {
                "content_block_start" -> {
                    val idx = ev["index"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: continue
                    blocks[idx] = (ev["content_block"]?.jsonObject ?: JsonObject(emptyMap())).toMutableMap()
                }
                "content_block_delta" -> {
                    val idx = ev["index"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: continue
                    val block = blocks[idx] ?: continue
                    val delta = ev["delta"]?.jsonObject ?: continue
                    fun append(key: String, piece: String) {
                        block[key] = JsonPrimitive((block[key]?.jsonPrimitive?.contentOrNull.orEmpty()) + piece)
                    }
                    when (delta["type"]?.jsonPrimitive?.contentOrNull) {
                        "text_delta" -> delta["text"]?.jsonPrimitive?.contentOrNull?.let { append("text", it); onText(it) }
                        "thinking_delta" -> delta["thinking"]?.jsonPrimitive?.contentOrNull?.let { append("thinking", it) }
                        "signature_delta" -> delta["signature"]?.jsonPrimitive?.contentOrNull?.let { block["signature"] = JsonPrimitive(it) }
                        "input_json_delta" -> delta["partial_json"]?.jsonPrimitive?.contentOrNull?.let {
                            partialJson.getOrPut(idx) { StringBuilder() }.append(it)
                        }
                    }
                }
                "content_block_stop" -> {
                    val idx = ev["index"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: continue
                    partialJson.remove(idx)?.toString()?.takeIf { it.isNotBlank() }?.let { raw ->
                        blocks[idx]?.set("input", json.parseToJsonElement(raw))
                    }
                }
                "message_delta" -> ev["delta"]?.jsonObject?.get("stop_reason")?.jsonPrimitive?.contentOrNull?.let { stopReason = it }
                "error" -> error("Claude API: ${ev["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull ?: data.take(200)}")
            }
        }
        val content = JsonArray(blocks.values.map { b ->
            // Streaming leaves "citations" as an empty list on text blocks; drop it so the block is accepted back.
            JsonObject(b.filterKeys { k -> !(k == "citations" && (b[k] as? JsonArray)?.isEmpty() == true) })
        })
        val texts = mutableListOf<String>()
        val calls = mutableListOf<ToolCall>()
        content.forEach { el ->
            val obj = el.jsonObject
            when (obj["type"]?.jsonPrimitive?.contentOrNull) {
                "text" -> obj["text"]?.jsonPrimitive?.contentOrNull?.let { texts.add(it) }
                "tool_use" -> calls.add(
                    ToolCall(
                        id = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        input = obj["input"] as? JsonObject ?: JsonObject(emptyMap())
                    )
                )
            }
        }
        check(stopReason.isNotBlank()) { "The reply was cut off. Try again." }
        return ClaudeTurn(texts.joinToString("\n").trim(), calls, stopReason, content)
    }

    /**
     * Marks the newest message's last block as a cache breakpoint, so each step of a long task re-reads
     * the earlier screenshots from cache instead of paying for them again. History itself is never edited.
     */
    private fun withRollingCache(messages: List<JsonObject>): List<JsonObject> {
        if (messages.isEmpty()) return messages
        val last = messages.last()
        val content = last["content"] as? JsonArray ?: return messages
        if (content.isEmpty()) return messages
        val lastBlock = content.last() as? JsonObject ?: return messages
        val marked = buildJsonObject {
            lastBlock.forEach { (k, v) -> put(k, v) }
            put("cache_control", buildJsonObject { put("type", "ephemeral") })
        }
        val newLast = buildJsonObject {
            last.forEach { (k, v) -> if (k != "content") put(k, v) }
            put("content", JsonArray(content.dropLast(1) + marked))
        }
        return messages.dropLast(1) + newLast
    }

    companion object {
        fun userMessage(text: String, images: List<ImageAttachment> = emptyList()): JsonObject =
            buildJsonObject {
                put("role", "user")
                put("content", buildJsonArray {
                    images.forEach { img ->
                        add(buildJsonObject {
                            put("type", "image")
                            put("source", buildJsonObject {
                                put("type", "base64")
                                put("media_type", img.mediaType)
                                put("data", img.base64Data)
                            })
                        })
                    }
                    add(buildJsonObject {
                        put("type", "text")
                        put("text", text.ifBlank { "(see attached image)" })
                    })
                })
            }

        fun assistantMessage(content: JsonArray): JsonObject = buildJsonObject {
            put("role", "assistant")
            put("content", content)
        }

        fun assistantText(text: String): JsonObject = buildJsonObject {
            put("role", "assistant")
            put("content", text)
        }

        fun toolResults(results: List<ToolResult>, userNotes: List<String> = emptyList()): JsonObject = buildJsonObject {
            put("role", "user")
            put("content", buildJsonArray {
                results.forEach { r ->
                    // The API only allows text in a result flagged is_error, so a failed action that still
                    // carries a fresh screenshot is sent as a normal result whose text starts with "FAILED:".
                    val sendImage = r.image != null
                    val flagError = r.isError && !sendImage
                    val text = if (r.isError && sendImage) "FAILED: ${r.output}" else r.output
                    add(buildJsonObject {
                        put("type", "tool_result")
                        put("tool_use_id", r.id)
                        put("content", buildJsonArray {
                            add(buildJsonObject {
                                put("type", "text")
                                put("text", text.ifBlank { "Done." })
                            })
                            r.image?.let { img ->
                                add(buildJsonObject {
                                    put("type", "image")
                                    put("source", buildJsonObject {
                                        put("type", "base64")
                                        put("media_type", img.mediaType)
                                        put("data", img.base64Data)
                                    })
                                })
                            }
                        })
                        if (flagError) put("is_error", true)
                    })
                }
                if (userNotes.isNotEmpty()) {
                    add(buildJsonObject {
                        put("type", "text")
                        put("text", "The user just added, while you were working: " + userNotes.joinToString(" / ") +
                            "\nTake this into account from your next step on.")
                    })
                }
            })
        }

        fun JsonObject.str(key: String): String =
            (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

        @Suppress("unused")
        fun JsonElement?.asObjectOrEmpty(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())
    }
}
