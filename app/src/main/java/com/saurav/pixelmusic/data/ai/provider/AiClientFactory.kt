package com.saurav.pixelmusic.data.ai.provider

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Factory for creating AI client instances based on provider type
 */
@Singleton
class AiClientFactory @Inject constructor() {
    
    /**
     * Create an AI client for the specified provider
     * @param provider The AI provider type
     * @param apiKey The API key for the provider
     * @return AiClient instance
     */
    fun createClient(provider: AiProvider, apiKey: String): AiClient {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isBlank()) {
            throw IllegalArgumentException("API Key cannot be blank for ${provider.displayName}")
        }
        
        return when (provider) {
            AiProvider.GEMINI -> GeminiAiClient(trimmedKey)
            AiProvider.DEEPSEEK -> DeepSeekAiClient(trimmedKey)
            AiProvider.GROQ -> GroqAiClient(trimmedKey)
            AiProvider.MISTRAL -> MistralAiClient(trimmedKey)
            AiProvider.NVIDIA -> GenericOpenAiClient(
                apiKey = trimmedKey,
                baseUrl = "https://integrate.api.nvidia.com/v1",
                defaultModelId = "meta/llama-3.1-8b-instruct",
                providerName = "NVIDIA NIM"
            )
            AiProvider.KIMI -> GenericOpenAiClient(
                apiKey = trimmedKey,
                baseUrl = "https://api.moonshot.cn/v1",
                defaultModelId = "moonshot-v1-8k",
                providerName = "Moonshot Kimi"
            )
            AiProvider.GLM -> GenericOpenAiClient(
                apiKey = trimmedKey,
                baseUrl = "https://open.bigmodel.cn/api/paas/v4",
                defaultModelId = "glm-4",
                providerName = "Zhipu GLM"
            )
            AiProvider.OPENAI -> GenericOpenAiClient(
                apiKey = trimmedKey,
                baseUrl = "https://api.openai.com/v1",
                defaultModelId = "gpt-4o-mini",
                providerName = "OpenAI"
            )
            AiProvider.OPENROUTER -> GenericOpenAiClient(
                apiKey = trimmedKey,
                baseUrl = "https://openrouter.ai/api/v1",
                defaultModelId = "openrouter/auto",
                providerName = "OpenRouter"
            )
        }
    }
}
