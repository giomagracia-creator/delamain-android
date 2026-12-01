package com.delamain.ops.ai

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
private data class OpenRouterRequest(
    val model: String,
    val messages: List<LlmMessage>,
    val temperature: Double = 0.5,
    val max_tokens: Int = 1200
)

@Serializable
private data class OpenRouterResponse(
    val choices: List<Choice> = emptyList(),
    val error: ApiError? = null
) {
    @Serializable
    data class Choice(
        val message: LlmMessage? = null
    )

    @Serializable
    data class ApiError(
        val message: String = "Unknown OpenRouter API error"
    )
}

@Serializable
private data class WebhookPayload(
    val source: String = "delamain-ops",
    val prompt: String,
    val context: String
)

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

    suspend fun chatCompletion(
        apiKey: String,
        modelId: String,
        messages: List<LlmMessage>,
        temperature: Double = 0.5,
        maxTokens: Int = 1200
    ): Result<String> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("OpenRouter API key is not configured. Open Settings to add your key.")
            )
        }

        runCatching {
            val payload = OpenRouterRequest(
                model = modelId,
                messages = messages,
                temperature = temperature,
                max_tokens = maxTokens
            )
            val bodyString = json.encodeToString(payload)
            val request = Request.Builder()
                .url("https://openrouter.ai/api/v1/chat/completions")
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Content-Type", "application/json")
                .addHeader("HTTP-Referer", "https://delamain-ops.local")
                .addHeader("X-Title", "Delamain Head of Operations")
                .post(bodyString.toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val parsedErr = runCatching {
                        json.decodeFromString<OpenRouterResponse>(raw).error?.message
                    }.getOrNull()
                    error("HTTP ${response.code}: ${parsedErr ?: raw.take(240)}")
                }
                val parsed = json.decodeFromString<OpenRouterResponse>(raw)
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
