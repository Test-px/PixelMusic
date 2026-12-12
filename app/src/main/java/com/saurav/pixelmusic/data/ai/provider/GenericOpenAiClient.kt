package com.saurav.pixelmusic.data.ai.provider

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * A generic AI client for OpenAI-compatible APIs (NVIDIA, Kimi, GLM, etc.)
 */
class GenericOpenAiClient(
    private val apiKey: String,
    private val baseUrl: String,
    private val defaultModelId: String,
    private val providerName: String = "OpenAI"
) : AiClient {
    
    @Serializable
    private data class ChatMessage(val role: String, val content: String)
    
    @Serializable
    private data class ChatRequest(
        val model: String,
        val messages: List<ChatMessage>,
        val temperature: Double = 0.7
    )
    
    @Serializable
    private data class ChatChoice(val message: ChatMessage)
    
    @Serializable
    private data class ChatResponse(val choices: List<ChatChoice>)
    
    @Serializable
    private data class ModelItem(val id: String)
    
    @Serializable
    private data class ModelsResponse(val data: List<ModelItem>)
    
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
    
    private val json = Json { 
        ignoreUnknownKeys = true
        isLenient = true
    }
    
    override suspend fun generateContent(
        model: String, 
        systemPrompt: String, 
        prompt: String,
        temperature: Float
    ): String {
        return withContext(Dispatchers.IO) {
            val resolvedModel = model.ifBlank { defaultModelId }
            val messagesList = mutableListOf<ChatMessage>()
            if (systemPrompt.isNotBlank()) {
                messagesList.add(ChatMessage(role = "system", content = systemPrompt))
            }
            messagesList.add(ChatMessage(role = "user", content = prompt))

            val requestBody = ChatRequest(
                model = resolvedModel,
                messages = messagesList,
                temperature = temperature.toDouble()
            )
            
            val jsonBody = json.encodeToString(ChatRequest.serializer(), requestBody)
            val body = jsonBody.toRequestBody("application/json".toMediaType())
            
            val requestBuilder = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/chat/completions")
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Content-Type", "application/json")
            
            if (providerName.equals("OpenRouter", ignoreCase = true)) {
                requestBuilder.addHeader("HTTP-Referer", "https://github.com/Saurav-02/PixelMusic")
                requestBuilder.addHeader("X-Title", "PixelMusic")
            }

            val request = requestBuilder.post(body).build()

            try {
                client.newCall(request).execute().use { response ->
                    val responseBody = response.body.string()

                    if (!response.isSuccessful) {
                        throw AiProviderSupport.createException(
                            providerName = providerName,
                            statusCode = response.code,
                            transportMessage = response.message,
                            responseBody = responseBody,
                            requestedModel = resolvedModel
                        )
                    }

                    val chatResponse = json.decodeFromString<ChatResponse>(responseBody)
                    chatResponse.choices.firstOrNull()?.message?.content
                        ?: throw AiProviderSupport.createException(
                            providerName = providerName,
                            statusCode = response.code,
                            transportMessage = "Response had no content",
                            responseBody = responseBody,
                            requestedModel = resolvedModel
                        )
                }
            } catch (e: Exception) {
                throw AiProviderSupport.wrapThrowable(providerName, e, resolvedModel)
            }
        }
    }
    
    override suspend fun countTokens(model: String, systemPrompt: String, prompt: String): Int {
        // Estimation for generic providers
        return (systemPrompt.length + prompt.length) / 4
    }
    
    override suspend fun getAvailableModels(apiKey: String): List<String> {
        return withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/models")
                .addHeader("Authorization", "Bearer ${apiKey.trim()}")
                .get()
                .build()

            try {
                client.newCall(request).execute().use { response ->
                    val responseBody = response.body.string()
                    if (!response.isSuccessful) {
                        throw AiProviderSupport.createException(
                            providerName = providerName,
                            statusCode = response.code,
                            transportMessage = response.message,
                            responseBody = responseBody,
                            requestedModel = null
                        )
                    }

                    val modelsResponse = json.decodeFromString<ModelsResponse>(responseBody)
                    val allIds = modelsResponse.data.map { it.id.trim() }.filter { it.isNotBlank() }.distinct()
                    val excludedKeywords = listOf(
                        "whisper", "embed", "tts", "dall-e", "gpt-image", "sora",
                        "moderation", "realtime", "audio", "transcribe",
                        "babbage", "davinci", "curie", "text-similarity", "code-search",
                        "rerank", "flux", "stable-diffusion", "sdxl", "imagen",
                        "veo", "music", "speech"
                    )
                    val filtered = allIds.filter { id ->
                        val lower = id.lowercase()
                        excludedKeywords.none { lower.contains(it) } &&
                            !lower.startsWith("ada") &&
                            !lower.contains("-ada")
                    }
                    val result = (filtered.ifEmpty { allIds }).sorted()
                    if (result.isEmpty()) {
                        throw AiProviderSupport.createException(
                            providerName = providerName,
                            statusCode = response.code,
                            transportMessage = "No models accessible for this API key",
                            responseBody = responseBody,
                            requestedModel = null
                        )
                    }
                    result
                }
            } catch (e: Exception) {
                throw AiProviderSupport.wrapThrowable(providerName, e)
            }
        }
    }
    
    override suspend fun validateApiKey(apiKey: String): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                // Try a simple models list check as validation
                val request = Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/models")
                    .addHeader("Authorization", "Bearer ${apiKey.trim()}")
                    .get()
                    .build()
                
                client.newCall(request).execute().use { it.isSuccessful }
            } catch (e: Exception) {
                false
            }
        }
    }
    
    override fun getDefaultModel(): String = defaultModelId
}
