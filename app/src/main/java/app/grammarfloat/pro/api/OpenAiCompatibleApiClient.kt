package app.grammarfloat.pro.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Client for third-party services that expose an OpenAI-compatible Chat
 * Completions endpoint (OpenRouter, Groq, Together, DeepSeek, Mistral, xAI,
 * Ollama, LM Studio, vLLM, ...).
 *
 * [OpenAiApiClient] targets OpenAI's Responses API, which is OpenAI-specific.
 * Almost every "OpenAI-compatible" service instead implements the older
 * `/chat/completions` shape, so this client speaks that.
 *
 * The base URL is user supplied and may be either a base such as
 * `https://openrouter.ai/api/v1` or a full endpoint ending in
 * `/chat/completions`.
 */
class OpenAiCompatibleApiClient(
    private val baseUrl: String,
    private val reasoningEffort: String? = null
) : ApiClient {

    private companion object {
        const val GRAMMAR_TEMPERATURE = 0.0
        const val PROVIDER_LABEL = "Custom provider"

        /** Private/loopback hosts are usually local model servers without TLS. */
        val LOCAL_HOST = Regex("""^(127\.|10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)""")
    }

    override suspend fun checkGrammar(text: String, apiKey: String, modelId: String): String =
        request(apiKey, modelId, Prompts.GRAMMAR_CORRECTION, text, GRAMMAR_TEMPERATURE)

    override suspend fun explainCorrection(original: String, corrected: String, apiKey: String, modelId: String): String =
        request(
            apiKey,
            modelId,
            Prompts.EXPLAIN_CORRECTION,
            "Original: $original\nCorrected: $corrected",
            temperature = null
        )

    override suspend fun adjustTone(text: String, tone: String, apiKey: String, modelId: String): String =
        request(apiKey, modelId, Prompts.getActionInstruction(tone), text, temperature = null)

    private suspend fun request(
        apiKey: String,
        modelId: String,
        instructions: String,
        input: String,
        temperature: Double?
    ): String = withContext(Dispatchers.IO) {
        safeApiCall(PROVIDER_LABEL) {
            if (modelId.isBlank()) {
                throw ApiException.GeneralError("Model ID is required for custom providers.")
            }

            val requestBody = buildRequestJson(modelId, instructions, input, temperature)
                .toRequestBody("application/json".toMediaType())

            val requestBuilder = Request.Builder()
                .url(resolveEndpoint())
                .post(requestBody)

            // Local servers (Ollama, LM Studio, llama.cpp) often run without auth.
            if (apiKey.isNotBlank()) {
                requestBuilder.addHeader("Authorization", "Bearer ${apiKey.trim()}")
            }

            NetworkModule.okHttpClient.newCall(requestBuilder.build()).await().use { response ->
                response.checkStatus(PROVIDER_LABEL)

                val responseBodyString = response.body.string()
                val jsonObject = try {
                    NetworkModule.json.decodeFromString<JsonObject>(responseBodyString)
                } catch (e: Exception) {
                    throw ApiException.ParseError()
                }

                // Some gateways return HTTP 200 with an error payload.
                jsonObject["error"]?.let { errorElement ->
                    val message = when (errorElement) {
                        is JsonObject -> errorElement["message"]?.jsonPrimitive?.content
                        is JsonPrimitive -> errorElement.content
                        else -> null
                    }
                    throw ApiException.GeneralError(
                        "$PROVIDER_LABEL error: ${message ?: "unknown error"}"
                    )
                }

                // A truncated correction is worse than an error: it would
                // replace the user's text with an incomplete sentence.
                val finishReason = jsonObject["choices"]?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("finish_reason")?.jsonPrimitive?.content
                if (finishReason == "length") {
                    throw ApiException.GeneralError(
                        "The model hit its output limit before finishing. Try a shorter selection or a model with a larger output limit."
                    )
                }

                extractContent(jsonObject)?.trim()
                    ?: throw ApiException.ParseError("Could not find text in response")
            }
        }
    }

    private fun buildRequestJson(
        modelId: String,
        instructions: String,
        input: String,
        temperature: Double?
    ): String = buildJsonObject {
        put("model", modelId)
        putJsonArray("messages") {
            addJsonObject {
                put("role", "system")
                put("content", instructions)
            }
            addJsonObject {
                put("role", "user")
                put("content", input)
            }
        }
        if (temperature != null) {
            put("temperature", temperature)
        }
        // Omitted entirely when unset so providers that reject the field keep
        // working; only sent when the user explicitly picks an effort.
        if (!reasoningEffort.isNullOrBlank()) {
            put("reasoning_effort", reasoningEffort)
        }
    }.toString()

    /**
     * Accepts a base URL (`https://openrouter.ai/api/v1`) or a full endpoint
     * (`.../chat/completions`) and returns a usable Chat Completions URL.
     */
    private fun resolveEndpoint(): String {
        val raw = baseUrl.trim()
        if (raw.isEmpty()) {
            throw ApiException.GeneralError("Base URL is not configured. Add it in Settings.")
        }

        val withScheme = if (raw.contains("://")) {
            raw
        } else {
            val host = raw.substringBefore('/')
            val scheme = if (isLocalHost(host)) "http" else "https"
            "$scheme://$raw"
        }

        val base = withScheme.trimEnd('/')
        return when {
            base.endsWith("/chat/completions") -> base
            base.substringAfter("://").contains('/') -> "$base/chat/completions"
            else -> "$base/v1/chat/completions"
        }
    }

    private fun isLocalHost(hostWithPort: String): Boolean {
        val host = hostWithPort.substringBefore(':').lowercase()
        return host == "localhost" ||
            host == "0.0.0.0" ||
            host.endsWith(".local") ||
            LOCAL_HOST.containsMatchIn(host)
    }

    /**
     * Chat Completions responses put the answer at
     * `choices[0].message.content`. Most providers return a plain string, but
     * some return an array of content parts.
     */
    private fun extractContent(json: JsonObject): String? {
        val message = json["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("message")?.jsonObject
            ?: return null

        val content = message["content"] ?: return null
        if (content is JsonPrimitive && content.isString) {
            return content.content
        }
        if (content is JsonArray) {
            content.forEach { part ->
                val partObj = part.jsonObject
                if (partObj["type"]?.jsonPrimitive?.content == "text") {
                    partObj["text"]?.jsonPrimitive?.content?.let { return it }
                }
            }
        }
        return null
    }
}
