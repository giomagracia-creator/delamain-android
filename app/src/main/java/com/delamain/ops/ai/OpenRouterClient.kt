package com.delamain.ops.ai

import com.delamain.ops.data.SecureVault
import com.delamain.ops.data.SubCore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

@Serializable
data class LlmMessage(
    val role: String,
    val content: String
)

@Serializable
private data class OpenAiCompatRequest(
    val model: String,
    val messages: List<LlmMessage>,
    val temperature: Double = 0.5,
    val max_tokens: Int = 1200
)

@Serializable
private data class OpenAiCompatResponse(
    val choices: List<Choice> = emptyList(),
    val error: ApiError? = null
) {
    @Serializable
    data class Choice(val message: LlmMessage? = null)

    @Serializable
    data class ApiError(val message: String = "Unknown API error")
}

@Serializable
private data class AnthropicRequest(
    val model: String,
    val max_tokens: Int = 1200,
    val system: String = "",
    val messages: List<LlmMessage>
)

@Serializable
private data class AnthropicResponse(
    val content: List<ContentBlock> = emptyList(),
    val error: AnthropicError? = null
) {
    @Serializable
    data class ContentBlock(val type: String = "", val text: String = "")

    @Serializable
    data class AnthropicError(val message: String = "Unknown Anthropic error")
}

@Serializable
private data class GeminiPart(val text: String)

@Serializable
private data class GeminiContent(
    val role: String? = null,
    val parts: List<GeminiPart> = emptyList()
)

@Serializable
private data class GeminiGenerationConfig(
    val temperature: Double = 0.5,
    val maxOutputTokens: Int = 1200
)

@Serializable
private data class GeminiRequest(
    val systemInstruction: GeminiContent? = null,
    val contents: List<GeminiContent>,
    val generationConfig: GeminiGenerationConfig = GeminiGenerationConfig()
)

@Serializable
private data class GeminiResponse(
    val candidates: List<Candidate> = emptyList(),
    val error: GeminiError? = null
) {
    @Serializable
    data class Candidate(val content: GeminiContent? = null)

    @Serializable
    data class GeminiError(val message: String = "Unknown Gemini API error")
}

@Serializable
private data class WebhookPayload(
    val source: String = "delamain-ops",
    val prompt: String,
    val context: String
)

/**
 * Multi-provider direct HTTP client supporting native Google Gemini, DeepSeek,
 * xAI (Grok), Anthropic (Claude), and OpenAI (ChatGPT) endpoints with zero
 * middleman fees, plus optional OpenRouter fallback.
 */
class OpenRouterClient {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun callSubCore(
        vault: SecureVault,
        core: SubCore,
        messages: List<LlmMessage>,
        temperature: Double = 0.5,
        maxTokens: Int = 1200
    ): Result<String> {
        val directKey = vault.getDirectKeyFor(core)
        val modelId = vault.getModelId(core)

        if (directKey.isNotBlank()) {
            return when (core) {
                SubCore.GEMINI -> callGeminiDirect(
                    apiKey = directKey,
                    modelId = modelId.removePrefix("google/"),
                    messages = messages,
                    temperature = temperature,
                    maxTokens = maxTokens
                )
                SubCore.DEEPSEEK -> callOpenAiCompatible(
                    url = "https://api.deepseek.com/v1/chat/completions",
                    apiKey = directKey,
                    modelId = modelId.removePrefix("deepseek/"),
                    messages = messages,
                    temperature = temperature,
                    maxTokens = maxTokens
                )
                SubCore.GROK, SubCore.GROK_BOT -> callOpenAiCompatible(
                    url = "https://api.x.ai/v1/chat/completions",
                    apiKey = directKey,
                    modelId = modelId.removePrefix("x-ai/"),
                    messages = messages,
                    temperature = temperature,
                    maxTokens = maxTokens
                )
                SubCore.CLAUDE -> callAnthropicDirect(
                    apiKey = directKey,
                    modelId = modelId.removePrefix("anthropic/"),
                    messages = messages,
                    maxTokens = maxTokens
                )
                SubCore.CHATGPT -> callOpenAiCompatible(
                    url = "https://api.openai.com/v1/chat/completions",
                    apiKey = directKey,
                    modelId = modelId.removePrefix("openai/"),
                    messages = messages,
                    temperature = temperature,
                    maxTokens = maxTokens
                )
            }
        }

        val fallbackKey = vault.openRouterApiKey
        if (fallbackKey.isNotBlank()) {
            val openRouterModel = if (modelId.contains("/")) modelId else core.openRouterModelId
            return callOpenAiCompatible(
                url = "https://openrouter.ai/api/v1/chat/completions",
                apiKey = fallbackKey,
                modelId = openRouterModel,
                messages = messages,
                temperature = temperature,
                maxTokens = maxTokens,
                extraHeaders = mapOf(
                    "HTTP-Referer" to "https://delamain-ops-portal.vercel.app",
                    "X-Title" to "Delamain Head of Operations"
                )
            )
        }

        return Result.failure(
            IllegalStateException("No API key configured for ${core.displayName}. Open Setup to add your direct key.")
        )
    }

    private suspend fun callGeminiDirect(
        apiKey: String,
        modelId: String,
        messages: List<LlmMessage>,
        temperature: Double,
        maxTokens: Int
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val systemText = messages
                .filter { it.role == "system" }
                .joinToString("\n\n") { it.content }

            val contents = messages
                .filter { it.role != "system" }
                .map { msg ->
                    GeminiContent(
                        role = if (msg.role == "user") "user" else "model",
                        parts = listOf(GeminiPart(msg.content))
                    )
                }
                .ifEmpty { listOf(GeminiContent(role = "user", parts = listOf(GeminiPart("Hello")))) }

            val payload = GeminiRequest(
                systemInstruction = systemText.takeIf { it.isNotBlank() }?.let {
                    GeminiContent(parts = listOf(GeminiPart(it)))
                },
                contents = contents,
                generationConfig = GeminiGenerationConfig(
                    temperature = temperature,
                    maxOutputTokens = maxTokens
                )
            )

            val cleanModel = modelId.trim().removePrefix("models/")
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent"

            val request = Request.Builder()
                .url(url)
                .addHeader("x-goog-api-key", apiKey)
                .addHeader("Content-Type", "application/json")
                .post(json.encodeToString(payload).toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val parsedErr = runCatching {
                        json.decodeFromString<GeminiResponse>(raw).error?.message
                    }.getOrNull()
                    error("Gemini HTTP ${response.code}: ${parsedErr ?: raw.take(240)}")
                }
                val parsed = json.decodeFromString<GeminiResponse>(raw)
                parsed.error?.let { error(it.message) }
                parsed.candidates.firstOrNull()?.content?.parts
                    ?.joinToString("\n") { it.text }
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: error("Empty response returned by Gemini ($cleanModel)")
            }
        }
    }

    private suspend fun callAnthropicDirect(
        apiKey: String,
        modelId: String,
        messages: List<LlmMessage>,
        maxTokens: Int
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val systemPrompt = messages
                .filter { it.role == "system" }
                .joinToString("\n\n") { it.content }

            val nonSystem = messages
                .filter { it.role != "system" }
                .map { msg ->
                    LlmMessage(
                        role = if (msg.role == "user") "user" else "assistant",
                        content = msg.content
                    )
                }

            val payload = AnthropicRequest(
                model = modelId,
                max_tokens = maxTokens,
                system = systemPrompt,
                messages = nonSystem.ifEmpty { listOf(LlmMessage("user", "Hello")) }
            )

            val request = Request.Builder()
                .url("https://api.anthropic.com/v1/messages")
                .addHeader("x-api-key", apiKey)
                .addHeader("anthropic-version", "2023-06-01")
                .addHeader("Content-Type", "application/json")
                .post(json.encodeToString(payload).toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val parsedErr = runCatching {
                        json.decodeFromString<AnthropicResponse>(raw).error?.message
                    }.getOrNull()
                    error("Anthropic HTTP ${response.code}: ${parsedErr ?: raw.take(240)}")
                }
                val parsed = json.decodeFromString<AnthropicResponse>(raw)
                parsed.error?.let { error(it.message) }
                parsed.content
                    .filter { it.type == "text" || it.text.isNotBlank() }
                    .joinToString("\n") { it.text }
                    .trim()
                    .ifBlank { error("Empty response returned by Claude ($modelId)") }
            }
        }
    }

    private suspend fun callOpenAiCompatible(
        url: String,
        apiKey: String,
        modelId: String,
        messages: List<LlmMessage>,
        temperature: Double,
        maxTokens: Int,
        extraHeaders: Map<String, String> = emptyMap()
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = OpenAiCompatRequest(
                model = modelId,
                messages = messages,
                temperature = temperature,
                max_tokens = maxTokens
            )
            val builder = Request.Builder()
                .url(url)
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Content-Type", "application/json")
                .post(json.encodeToString(payload).toRequestBody("application/json".toMediaType()))

            extraHeaders.forEach { (k, v) -> builder.addHeader(k, v) }

            httpClient.newCall(builder.build()).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val parsedErr = runCatching {
                        json.decodeFromString<OpenAiCompatResponse>(raw).error?.message
                    }.getOrNull()
                    error("HTTP ${response.code}: ${parsedErr ?: raw.take(240)}")
                }
                val parsed = json.decodeFromString<OpenAiCompatResponse>(raw)
                parsed.error?.let { error(it.message) }
                parsed.choices.firstOrNull()?.message?.content?.trim()
                    ?: error("Empty response returned by $modelId")
            }
        }
    }

    suspend fun callGrokBotWebhook(
        webhookUrl: String,
        prompt: String,
        contextSummary: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val bodyString = json.encodeToString(
                WebhookPayload(prompt = prompt, context = contextSummary)
            )
            val request = Request.Builder()
                .url(webhookUrl)
                .addHeader("Content-Type", "application/json")
                .post(bodyString.toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    error("Grok Bot Webhook HTTP ${response.code}: ${raw.take(200)}")
                }
                raw.ifBlank { "Grok Bot webhook accepted request (HTTP ${response.code})." }
            }
        }
    }
}
