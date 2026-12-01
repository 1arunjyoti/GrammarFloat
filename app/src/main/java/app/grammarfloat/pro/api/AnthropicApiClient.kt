package app.grammarfloat.pro.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class AnthropicApiClient(private val reasoningEffort: String? = null) : ApiClient {

    private companion object {
        // Date-based API version. The latest models (Claude 5.x) and
        // output_config.effort are documented against this version.
        const val ANTHROPIC_VERSION = "2026-10-21"
    }

    @Serializable
    private data class AnthropicResponse(
        val content: List<ContentBlock>? = null
    )

    @Serializable
    private data class ContentBlock(
        // Newer Claude models (Haiku 5.5+) have adaptive thinking on by default
        // and may return thinking blocks, which carry no `text` field. Both
        // fields must be optional so those blocks can be decoded and skipped.
        val type: String? = null,
        val text: String? = null
    )

    /**
     * temperature is intentionally NOT sent here. Current Claude models
     * (Sonnet 5, Opus 4.7+) run adaptive thinking by default and reject
     * sampling parameters with a 400, so deterministic sampling is applied
     * only on providers that still accept it (OpenAI, Gemini).
     *
     * Reasoning depth is controlled with `output_config.effort` (low / medium /
     * high / xhigh / max). Grammar correction is a simple task, so the app
     * defaults to `low` — Anthropic has no "none" level. An explicit user
     * choice always wins.
     */
    private val effectiveEffort: String
        get() = when (reasoningEffort) {
            null, "", "none", "minimal" -> "low"
            else -> reasoningEffort
        }

    private fun buildPayload(
        modelId: String,
        maxTokens: Int,
        system: String,
        userText: String
    ): String = buildJsonObject {
        put("model", modelId)
        put("max_tokens", maxTokens)
        put("system", system)
        putJsonArray("messages") {
            addJsonObject {
                put("role", "user")
                put("content", userText)
            }
        }
        putJsonObject("output_config") {
            put("effort", effectiveEffort)
        }
    }.toString()

    private suspend fun execute(
        apiKey: String,
        modelId: String,
        maxTokens: Int,
        system: String,
        userText: String
    ): String = withContext(Dispatchers.IO) {
        safeApiCall("Anthropic") {
            val requestBody = buildPayload(modelId, maxTokens, system, userText)
                .toRequestBody("application/json".toMediaType())

            val request = Request.Builder()
                .url("https://api.anthropic.com/v1/messages")
                .addHeader("x-api-key", apiKey.trim())
                .addHeader("anthropic-version", ANTHROPIC_VERSION)
                .post(requestBody)
                .build()

            NetworkModule.okHttpClient.newCall(request).await().use { response ->
                response.checkStatus("Anthropic")

                val responseBodyString = response.body.string()
                val anthropicResponse = try {
                    NetworkModule.json.decodeFromString<AnthropicResponse>(responseBodyString)
                } catch (e: Exception) {
                    throw ApiException.ParseError()
                }

                anthropicResponse.content?.firstOrNull { it.type == "text" }?.text?.trim()
                    ?: throw ApiException.ParseError()
            }
        }
    }

    override suspend fun checkGrammar(text: String, apiKey: String, modelId: String): String =
        execute(apiKey, modelId, 2048, Prompts.GRAMMAR_CORRECTION, text)

    override suspend fun explainCorrection(original: String, corrected: String, apiKey: String, modelId: String): String =
        execute(
            apiKey,
            modelId,
            1024,
            Prompts.EXPLAIN_CORRECTION,
            "Original: $original\nCorrected: $corrected"
        )

    override suspend fun adjustTone(text: String, tone: String, apiKey: String, modelId: String): String =
        execute(apiKey, modelId, 2048, Prompts.getActionInstruction(tone), text)
}
