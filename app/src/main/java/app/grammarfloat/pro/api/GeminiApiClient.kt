package app.grammarfloat.pro.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class GeminiApiClient(private val reasoningEffort: String? = null) : ApiClient {

    private companion object {
        const val GRAMMAR_TEMPERATURE = 0.0
    }

    // ── Response models ──────────────────────────────────────────────────────

    @Serializable
    private data class GeminiResponse(
        val candidates: List<Candidate>? = null
    )

    @Serializable
    private data class Candidate(
        val content: Content
    )

    @Serializable
    private data class Content(
        val parts: List<Part>
    )

    @Serializable
    private data class Part(
        val text: String? = null,
        // Thinking models may return thought parts alongside the answer.
        val thought: Boolean? = null
    )

    // ── Routing helper ───────────────────────────────────────────────────────

    /**
     * Returns true for models that use the newer /v1beta/interactions endpoint
     * (e.g. gemini-3.5-flash). Older gemini-1.x / gemini-2.x models continue
     * to use the /v1beta/models/{model}:generateContent endpoint.
     *
     * NOTE: This assumes all gemini-3.x models use the interactions API. If Google
     * releases a gemini-3.x model that uses generateContent, this routing will break
     * and should be made user-configurable or explicitly mapped.
     */
    private fun usesInteractionsApi(modelId: String): Boolean {
        val normalized = modelId.substringAfterLast("/") // strip "models/" prefix if present
        val major = normalized.removePrefix("gemini-")
            .split("-", ".").firstOrNull()?.toIntOrNull() ?: return false
        return major >= 3
    }

    private fun extractInteractionsText(json: JsonObject): String? {
        // Interactions API response shape:
        // { "steps": [ { "type": "thought", ... }, { "type": "model_output", "content": [{ "type": "text", "text": "..." }] } ] }
        json["steps"]?.jsonArray?.forEach { step ->
            val stepObj = step.jsonObject
            if (stepObj["type"]?.jsonPrimitive?.content == "model_output") {
                stepObj["content"]?.jsonArray?.forEach { contentItem ->
                    val contentObj = contentItem.jsonObject
                    if (contentObj["type"]?.jsonPrimitive?.content == "text") {
                        contentObj["text"]?.jsonPrimitive?.content?.let { return it }
                    }
                }
            }
        }
        return null
    }

    /**
     * Maps an effort level to a Gemini 2.5 `thinkingBudget`. Gemini 3.x uses the
     * Interactions API and takes `thinking_level` directly. Gemini 1.x / 2.0
     * do not support thinking, so no budget is sent for them.
     */
    private fun thinkingBudget(modelId: String): Int? {
        if (reasoningEffort.isNullOrBlank()) return null

        val normalized = modelId.substringAfterLast("/").removePrefix("gemini-")
        val parts = normalized.split("-", ".")
        val major = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
        if (major < 2 || (major == 2 && minor < 5)) return null

        return when (reasoningEffort) {
            // 128 is the minimum accepted by Gemini 2.5 Pro; 0 (fully off) is
            // only valid on Flash, so use the safe floor for both.
            "minimal" -> 128
            "low" -> 1024
            "medium" -> 8192
            "high" -> 24576
            "xhigh" -> 32768
            else -> null
        }
    }

    // ── Request builders ─────────────────────────────────────────────────────

    private fun buildInteractionsPayload(
        model: String,
        systemInstruction: String,
        input: String,
        temperature: Double?
    ): String = buildJsonObject {
        put("model", model)
        put("system_instruction", systemInstruction)
        put("input", input)
        // Interactions are stored server-side by default (55 days on paid
        // tiers). Grammar text is user content, so opt out.
        put("store", false)
        if (temperature != null || !reasoningEffort.isNullOrBlank()) {
            putJsonObject("generation_config") {
                if (temperature != null) {
                    put("temperature", temperature)
                }
                if (!reasoningEffort.isNullOrBlank()) {
                    put("thinking_level", reasoningEffort)
                }
            }
        }
    }.toString()

    private fun buildGenerateContentPayload(
        modelId: String,
        systemInstruction: String,
        userText: String,
        temperature: Double?
    ): String = buildJsonObject {
        putJsonObject("systemInstruction") {
            putJsonArray("parts") {
                addJsonObject { put("text", systemInstruction) }
            }
        }
        putJsonArray("contents") {
            addJsonObject {
                putJsonArray("parts") {
                    addJsonObject { put("text", userText) }
                }
            }
        }
        val budget = thinkingBudget(modelId)
        if (temperature != null || budget != null) {
            putJsonObject("generationConfig") {
                if (temperature != null) {
                    put("temperature", temperature)
                }
                if (budget != null) {
                    putJsonObject("thinkingConfig") {
                        put("thinkingBudget", budget)
                    }
                }
            }
        }
    }.toString()

    // ── ApiClient implementation ─────────────────────────────────────────────

    override suspend fun checkGrammar(text: String, apiKey: String, modelId: String): String =
        withContext(Dispatchers.IO) {
            safeApiCall("Gemini") {
                if (usesInteractionsApi(modelId)) {
                    callInteractionsApi(
                        apiKey = apiKey,
                        modelId = modelId,
                        systemInstruction = Prompts.GRAMMAR_CORRECTION,
                        input = text,
                        temperature = GRAMMAR_TEMPERATURE
                    )
                } else {
                    callGenerateContentApi(
                        apiKey = apiKey,
                        modelId = modelId,
                        systemInstruction = Prompts.GRAMMAR_CORRECTION,
                        userText = text,
                        temperature = GRAMMAR_TEMPERATURE
                    )
                }
            }
        }

    override suspend fun explainCorrection(
        original: String,
        corrected: String,
        apiKey: String,
        modelId: String
    ): String = withContext(Dispatchers.IO) {
        safeApiCall("Gemini") {
            val prompt = "Original: $original\nCorrected: $corrected"
            if (usesInteractionsApi(modelId)) {
                callInteractionsApi(
                    apiKey = apiKey,
                    modelId = modelId,
                    systemInstruction = Prompts.EXPLAIN_CORRECTION,
                    input = prompt
                )
            } else {
                callGenerateContentApi(
                    apiKey = apiKey,
                    modelId = modelId,
                    systemInstruction = Prompts.EXPLAIN_CORRECTION,
                    userText = prompt
                )
            }
        }
    }

    override suspend fun adjustTone(
        text: String,
        tone: String,
        apiKey: String,
        modelId: String
    ): String = withContext(Dispatchers.IO) {
        safeApiCall("Gemini") {
            val instruction = Prompts.getActionInstruction(tone)
            if (usesInteractionsApi(modelId)) {
                callInteractionsApi(
                    apiKey = apiKey,
                    modelId = modelId,
                    systemInstruction = instruction,
                    input = text
                )
            } else {
                callGenerateContentApi(
                    apiKey = apiKey,
                    modelId = modelId,
                    systemInstruction = instruction,
                    userText = text
                )
            }
        }
    }

    // ── Private call helpers ─────────────────────────────────────────────────

    /** POST /v1beta/interactions — used by gemini-3.x+ models */
    private suspend fun callInteractionsApi(
        apiKey: String,
        modelId: String,
        systemInstruction: String,
        input: String,
        temperature: Double? = null
    ): String {
        val modelResourceName = if (modelId.startsWith("models/")) modelId else "models/$modelId"

        val jsonBody = buildInteractionsPayload(modelResourceName, systemInstruction, input, temperature)
        val requestBody = jsonBody.toRequestBody("application/json".toMediaType())

        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/interactions")
            .addHeader("x-goog-api-key", apiKey.trim())
            .post(requestBody)
            .build()

        return NetworkModule.okHttpClient.newCall(request).await().use { response ->
            response.checkStatus("Gemini")

            val responseBodyString = response.body.string()

            val jsonObject = try {
                NetworkModule.json.decodeFromString<JsonObject>(responseBodyString)
            } catch (e: Exception) {
                throw ApiException.ParseError("Non-JSON response: ${responseBodyString.take(200)}")
            }

            extractInteractionsText(jsonObject)?.trim()
                ?: throw ApiException.ParseError("Could not find text in Gemini interactions response")
        }
    }

    /** POST /v1beta/models/{model}:generateContent — used by gemini-1.x / gemini-2.x */
    private suspend fun callGenerateContentApi(
        apiKey: String,
        modelId: String,
        systemInstruction: String,
        userText: String,
        temperature: Double? = null
    ): String {
        val jsonBody = buildGenerateContentPayload(modelId, systemInstruction, userText, temperature)
        val requestBody = jsonBody.toRequestBody("application/json".toMediaType())

        val normalizedModelId = modelId.substringAfterLast("/")
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$normalizedModelId:generateContent")
            .addHeader("x-goog-api-key", apiKey.trim())
            .post(requestBody)
            .build()

        return NetworkModule.okHttpClient.newCall(request).await().use { response ->
            response.checkStatus("Gemini")

            val responseBodyString = response.body.string()
            val geminiResponse = try {
                NetworkModule.json.decodeFromString<GeminiResponse>(responseBodyString)
            } catch (e: Exception) {
                throw ApiException.ParseError()
            }

            geminiResponse.candidates?.firstOrNull()?.content?.parts
                ?.firstOrNull { it.thought != true && !it.text.isNullOrBlank() }
                ?.text?.trim()
                ?: throw ApiException.ParseError()
        }
    }
}
