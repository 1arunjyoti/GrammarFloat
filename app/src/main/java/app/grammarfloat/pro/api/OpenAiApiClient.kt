package app.grammarfloat.pro.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class OpenAiApiClient(private val reasoningEffort: String? = null) : ApiClient {

    private companion object {
        const val GRAMMAR_TEMPERATURE = 0.0
    }

    /**
     * `gpt-6-luna` is a reasoning model that defaults to `medium` effort, which
     * is far too slow for a grammar check. Luna (unlike Astra/Sol) supports
     * "none", so reasoning is disabled for it by default. An explicit user
     * choice always wins; other/custom model IDs keep their own defaults.
     */
    private fun effectiveEffort(modelId: String): String? =
        reasoningEffort ?: if (modelId.startsWith("gpt-6-luna")) "none" else null

    /**
     * Grammar checking is a deterministic task: the same input should yield the
     * same correction, and sampling variance was causing errors to be fixed on
     * one attempt and missed on the next. temperature=0 is only sent for this
     * call; tone rewrites keep the provider defaults so they stay varied.
     */
    private fun buildRequestJson(
        modelId: String,
        instructions: String,
        input: String,
        temperature: Double?
    ): String = buildJsonObject {
        put("model", modelId)
        put("instructions", instructions)
        put("input", input)
        put("store", false)
        if (temperature != null) {
            put("temperature", temperature)
        }
        effectiveEffort(modelId)?.let { effort ->
            putJsonObject("reasoning") { put("effort", effort) }
        }
    }.toString()

    /**
     * Raw Responses API JSON has no top-level `output_text` (that is an SDK-only
     * helper). Text lives at output[] -> item type "message" -> content[] ->
     * item type "output_text" -> text. Reasoning items appear in output[] too,
     * so items must be selected by type rather than by position.
     */
    private fun extractOutputText(json: JsonObject): String? {
        json["output_text"]?.jsonPrimitive?.content?.let { return it }

        json["output"]?.jsonArray?.forEach { item ->
            val itemObj = item.jsonObject
            if (itemObj["type"]?.jsonPrimitive?.content == "message") {
                itemObj["content"]?.jsonArray?.forEach { part ->
                    val partObj = part.jsonObject
                    if (partObj["type"]?.jsonPrimitive?.content == "output_text") {
                        partObj["text"]?.jsonPrimitive?.content?.let { return it }
                    }
                }
            }
        }

        // Legacy Chat Completions fallback
        return json["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content
    }

    private suspend fun execute(
        apiKey: String,
        modelId: String,
        instructions: String,
        input: String,
        temperature: Double?
    ): String = withContext(Dispatchers.IO) {
        safeApiCall("OpenAI") {
            val jsonBody = buildRequestJson(modelId, instructions, input, temperature)
            val requestBody = jsonBody.toRequestBody("application/json".toMediaType())

            val request = Request.Builder()
                .url("https://api.openai.com/v1/responses")
                .addHeader("Authorization", "Bearer ${apiKey.trim()}")
                .post(requestBody)
                .build()

            NetworkModule.okHttpClient.newCall(request).await().use { response ->
                response.checkStatus("OpenAI")

                val responseBodyString = response.body.string()
                val jsonObject = try {
                    NetworkModule.json.decodeFromString<JsonObject>(responseBodyString)
                } catch (e: Exception) {
                    throw ApiException.ParseError()
                }

                extractOutputText(jsonObject)?.trim()
                    ?: throw ApiException.ParseError("Could not find text in response")
            }
        }
    }

    override suspend fun checkGrammar(text: String, apiKey: String, modelId: String): String =
        execute(apiKey, modelId, Prompts.GRAMMAR_CORRECTION, text, GRAMMAR_TEMPERATURE)

    override suspend fun explainCorrection(original: String, corrected: String, apiKey: String, modelId: String): String =
        execute(
            apiKey,
            modelId,
            Prompts.EXPLAIN_CORRECTION,
            "Original: $original\nCorrected: $corrected",
            temperature = null
        )

    override suspend fun adjustTone(text: String, tone: String, apiKey: String, modelId: String): String =
        execute(apiKey, modelId, Prompts.getActionInstruction(tone), text, temperature = null)
}
