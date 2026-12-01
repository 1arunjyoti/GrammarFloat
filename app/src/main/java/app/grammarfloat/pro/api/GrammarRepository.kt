package app.grammarfloat.pro.api

import android.content.Context
import app.grammarfloat.pro.storage.ApiKeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class GrammarRepository(private val context: Context) {

    private val apiKeyStore = ApiKeyStore(context)

    companion object {
        private const val TAG = "GrammarRepository"
    }

    private data class ClientConfig(
        val apiClient: ApiClient,
        val apiKey: String,
        val modelId: String,
        val providerName: String
    )

    suspend fun checkGrammar(text: String): String = withContext(Dispatchers.IO) {
        val config = getClientConfig()
        android.util.Log.d(TAG, "checkGrammar → provider=${config.providerName}, model=${config.modelId}")
        config.apiClient.checkGrammar(text, config.apiKey, config.modelId)
    }

    suspend fun explainCorrection(original: String, corrected: String): String = withContext(Dispatchers.IO) {
        val config = getClientConfig()
        android.util.Log.d(TAG, "explainCorrection → provider=${config.providerName}, model=${config.modelId}")
        config.apiClient.explainCorrection(original, corrected, config.apiKey, config.modelId)
    }

    suspend fun adjustTone(text: String, tone: String): String = withContext(Dispatchers.IO) {
        val config = getClientConfig()
        android.util.Log.d(TAG, "adjustTone → provider=${config.providerName}, model=${config.modelId}")
        config.apiClient.adjustTone(text, tone, config.apiKey, config.modelId)
    }

    suspend fun generateSmartReplies(text: String): List<String> = withContext(Dispatchers.IO) {
        val config = getClientConfig()
        config.apiClient.generateSmartReplies(text, config.apiKey, config.modelId)
    }
    
    @Volatile
    private var cachedProvider: Provider? = null
    @Volatile
    private var cachedApiKey: String? = null
    @Volatile
    private var cachedModelId: String? = null
    @Volatile
    private var cachedBaseUrl: String? = null
    @Volatile
    private var cachedReasoningEffort: String? = null
    @Volatile
    private var cachedApiClient: ApiClient? = null

    @Synchronized
    private fun getClientConfig(): ClientConfig {
        val provider = apiKeyStore.getActiveProvider()
        val modelId = apiKeyStore.getModelId(provider) ?: ModelDefaults.forProvider(provider)
        val baseUrl = apiKeyStore.getBaseUrl(provider)
        val reasoningEffort = apiKeyStore.getReasoningEffort(provider)
        val apiKey = apiKeyStore.getApiKey(provider).orEmpty()

        // Return cached values if nothing that affects the request has changed.
        if (provider == cachedProvider
            && modelId == cachedModelId
            && baseUrl == cachedBaseUrl
            && reasoningEffort == cachedReasoningEffort
            && apiKey == cachedApiKey
            && cachedApiClient != null) {
            return ClientConfig(cachedApiClient!!, cachedApiKey!!, cachedModelId!!, cachedProvider!!.name)
        }

        // Custom OpenAI-compatible endpoints (local servers in particular) may
        // legitimately run without an API key.
        if (provider != Provider.OPENAI_COMPATIBLE && apiKey.isBlank()) {
            cachedProvider = null
            cachedApiKey = null
            cachedModelId = null
            cachedBaseUrl = null
            cachedReasoningEffort = null
            cachedApiClient = null
            throw MissingApiKeyException("API key missing. Please configure in settings.")
        }

        cachedProvider = provider
        cachedApiKey = apiKey
        cachedModelId = modelId
        cachedBaseUrl = baseUrl
        cachedReasoningEffort = reasoningEffort
        cachedApiClient = ApiClientFactory.get(provider, baseUrl, reasoningEffort)
        android.util.Log.i(TAG, "Config loaded → provider=${provider.name}, model=$modelId")
        return ClientConfig(cachedApiClient!!, apiKey, modelId, provider.name)
    }
}

class MissingApiKeyException(message: String) : Exception(message)
