package app.grammarfloat.pro.api

object ApiClientFactory {
    fun get(
        provider: Provider,
        baseUrl: String? = null,
        reasoningEffort: String? = null
    ): ApiClient {
        return when (provider) {
            Provider.ANTHROPIC -> AnthropicApiClient(reasoningEffort)
            Provider.OPENAI -> OpenAiApiClient(reasoningEffort)
            Provider.GEMINI -> GeminiApiClient(reasoningEffort)
            Provider.OPENAI_COMPATIBLE ->
                OpenAiCompatibleApiClient(baseUrl.orEmpty(), reasoningEffort)
        }
    }
}
