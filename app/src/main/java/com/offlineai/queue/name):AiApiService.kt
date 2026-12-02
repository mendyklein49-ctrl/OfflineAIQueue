package com.offlineai.queue

import android.content.Context
import android.util.Base64
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Url
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

sealed class AiApiResult {
    data class TextSuccess(val text: String) : AiApiResult()
    data class ImageSuccess(val localPath: String, val caption: String = "") : AiApiResult()
    data class Error(val message: String, val shouldRetry: Boolean) : AiApiResult()
}

interface OpenAiRetrofitApi {
    @POST
    suspend fun chatCompletions(
        @Url url: String,
        @Header("Authorization") authHeader: String,
        @Body body: JsonObject
    ): Response<JsonObject>
}

class AiApiService(private val context: Context) {

    private val gson = Gson()

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val retrofitApi: OpenAiRetrofitApi = Retrofit.Builder()
        .baseUrl("https://api.openai.com/")
        .client(client)
        .addConverterFactory(GsonConverterFactory.create(gson))
        .build()
        .create(OpenAiRetrofitApi::class.java)

    suspend fun sendMessage(
        profile: AiProfile,
        prompt: String,
        imagePath: String? = null,
        forceImageGeneration: Boolean = false
    ): AiApiResult {
        val wantsImage = forceImageGeneration || profile.isImagePrompt(prompt)

        if (profile.provider == AiProvider.POLLINATIONS) {
            if (!wantsImage) {
                return AiApiResult.TextSuccess("I only generate images. Try: generate image of a cat")
            }
            return generatePollinationsImage(profile, profile.cleanImagePrompt(prompt))
        }

        if (profile.provider.requiresKey && profile.apiKey.isBlank()) {
            return AiApiResult.Error("Missing API Key for ${profile.name}", shouldRetry = false)
        }

        if (wantsImage && profile.provider.supportsImageGen) {
            return when (profile.provider) {
                AiProvider.GEMINI -> generateGeminiImage(profile, profile.cleanImagePrompt(prompt))
                AiProvider.HUGGING_FACE -> generateHuggingFaceImage(profile, profile.cleanImagePrompt(prompt))
                else -> sendOpenAiCompatibleChat(profile, prompt, imagePath)
            }
        }

        if (profile.provider == AiProvider.HUGGING_FACE) {
            return sendHuggingFaceText(profile, prompt)
        }

        return sendOpenAiCompatibleChat(profile, prompt, imagePath)
    }

    private suspend fun sendOpenAiCompatibleChat(
        profile: AiProfile,
        prompt: String,
        imagePath: String?
    ): AiApiResult {
        return try {
            val base = if (profile.baseUrl.endsWith("/")) profile.baseUrl else "${profile.baseUrl}/"
            val url = "${base}chat/completions"

            val useVision = !imagePath.isNullOrBlank() && profile.provider.supportsVision
            val selectedModel = if (useVision && profile.visionModel.isNotBlank()) {
                profile.visionModel
            } else {
                profile.model
            }

            val messageObj = JsonObject().apply {
                addProperty("role", "user")
                if (useVision && imagePath != null) {
                    val dataUrl = ImageHelper.compressAndEncodeBase64(imagePath)
                    if (dataUrl != null) {
                        val contentArray = JsonArray().apply {
                            add(JsonObject().apply {
                                addProperty("type", "text")
                                addProperty("text", prompt.ifBlank { "Describe this image." })
                            })
                            add(JsonObject().apply {
                                addProperty("type", "image_url")
                                add("image_url", JsonObject().apply {
                                    addProperty("url", dataUrl)
                                })
                            })
                        }
                        add("content", contentArray)
                    } else {
                        addProperty("content", prompt)
                    }
                } else {
                    addProperty("content", prompt)
                }
            }

            val body = JsonObject().apply {
                addProperty("model", selectedModel)
                add("messages", JsonArray().apply { add(messageObj) })
            }

            val response = retrofitApi.chatCompletions(
                url = url,
                authHeader = "Bearer ${profile.apiKey.trim()}",
                body = body
            )

            when (response.code()) {
                200 -> {
                    val text = response.body()
                        ?.getAsJsonArray("choices")
                        ?.get(0)?.asJsonObject
                        ?.getAsJsonObject("message")
                        ?.get("content")?.asString
                        ?: "Empty response from ${profile.name}"
                    AiApiResult.TextSuccess(text.trim())
                }
                401, 403 -> AiApiResult.Error("Invalid API Key for ${profile.name}", shouldRetry = false)
                429 -> AiApiResult.Error("Rate limit, will retry", shouldRetry = true)
                else -> AiApiResult.Error("Error ${response.code()} from ${profile.name}", shouldRetry = true)
            }
        } catch (e: Exception) {
            AiApiResult.Error("Network error: ${e.localizedMessage}", shouldRetry = true)
        }
    }

    private fun generatePollinationsImage(profile: AiProfile, cleanPrompt: String): AiApiResult {
        return try {
            val encoded = URLEncoder.encode(cleanPrompt, "UTF-8")
            val base = if (profile.baseUrl.endsWith("/")) profile.baseUrl else "${profile.baseUrl}/"
            val seed = (1..999999).random()
            val url = "$base$encoded?width=1024&height=1024&seed=$seed&model=${profile.model}"
            val request = Request.Builder().url(url).get().build()
            client.newCall(request).execute().use { resp ->
                if (resp.isSuccessful) {
                    val bytes = resp.body?.bytes()
                    if (bytes != null && bytes.isNotEmpty()) {
                        val path = ImageHelper.saveBytesToInternalStorage(context, bytes, "poll")
                        if (path != null) return AiApiResult.ImageSuccess(path)
                    }
                }
                if (resp.code == 429) {
                    AiApiResult.Error("Rate limit, will retry", shouldRetry = true)
                } else {
                    AiApiResult.Error("Pollinations error ${resp.code}", shouldRetry = true)
                }
            }
        } catch (e: Exception) {
            AiApiResult.Error("Network error: ${e.localizedMessage}", shouldRetry = true)
        }
    }

    private fun generateGeminiImage(profile: AiProfile, cleanPrompt: String): AiApiResult {
        return try {
            val model = profile.imageModel.ifBlank { "gemini-2.0-flash-exp-image-generation" }
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=${profile.apiKey.trim()}"
            val json = """
                {
                  "contents": [{"parts": [{"text": ${gson.toJson(cleanPrompt)}}]}],
                  "generationConfig": {"responseModalities": ["TEXT", "IMAGE"]}
                }
            """.trimIndent()
            val request = Request.Builder()
                .url(url)
                .post(json.toRequestBody("application/json".toMediaType()))
                .build()

            client.newCall(request).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    return AiApiResult.Error("Invalid API Key for ${profile.name}", shouldRetry = false)
                }
                if (resp.code == 429) {
                    return AiApiResult.Error("Rate limit, will retry", shouldRetry = true)
                }
                val bodyStr = resp.body?.string() ?: ""
                if (!resp.isSuccessful) {
                    return AiApiResult.Error("Gemini image error ${resp.code}", shouldRetry = true)
                }
                val root = gson.fromJson(bodyStr, JsonObject::class.java)
                val parts = root.getAsJsonArray("candidates")
                    ?.get(0)?.asJsonObject
                    ?.getAsJsonObject("content")
                    ?.getAsJsonArray("parts")
                if (parts != null) {
                    for (partEl in parts) {
                        val partObj = partEl.asJsonObject
                        if (partObj.has("inlineData")) {
                            val b64 = partObj.getAsJsonObject("inlineData").get("data").asString
                            val bytes = Base64.decode(b64, Base64.DEFAULT)
                            val path = ImageHelper.saveBytesToInternalStorage(context, bytes, "gemini")
                            if (path != null) return AiApiResult.ImageSuccess(path)
                        }
                    }
                }
                AiApiResult.Error("Gemini returned no image", shouldRetry = false)
            }
        } catch (e: Exception) {
            AiApiResult.Error("Network error: ${e.localizedMessage}", shouldRetry = true)
        }
    }

    private fun generateHuggingFaceImage(profile: AiProfile, cleanPrompt: String): AiApiResult {
        return try {
            val base = if (profile.baseUrl.endsWith("/")) profile.baseUrl else "${profile.baseUrl}/"
            val model = profile.imageModel.ifBlank { "stabilityai/stable-diffusion-xl-base-1.0" }
            val url = "$base$model"
            val body = JsonObject().apply { addProperty("inputs", cleanPrompt) }
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${profile.apiKey.trim()}")
                .post(gson.toJson(body).toRequestBody("application/json".toMediaType()))
                .build()

            client.newCall(request).execute().use { resp ->
                when (resp.code) {
                    200 -> {
                        val bytes = resp.body?.bytes()
                        if (bytes != null && bytes.isNotEmpty()) {
                            val path = ImageHelper.saveBytesToInternalStorage(context, bytes, "hf")
                            if (path != null) return AiApiResult.ImageSuccess(path)
                        }
                        AiApiResult.Error("Empty image from Hugging Face", shouldRetry = true)
                    }
                    401, 403 -> AiApiResult.Error("Invalid API Key for ${profile.name}", shouldRetry = false)
                    429, 503 -> AiApiResult.Error("Rate limit / Model loading, will retry", shouldRetry = true)
                    else -> AiApiResult.Error("HF error ${resp.code}", shouldRetry = true)
                }
            }
        } catch (e: Exception) {
            AiApiResult.Error("Network error: ${e.localizedMessage}", shouldRetry = true)
        }
    }

    private fun sendHuggingFaceText(profile: AiProfile, prompt: String): AiApiResult {
        return try {
            val base = if (profile.baseUrl.endsWith("/")) profile.baseUrl else "${profile.baseUrl}/"
            val url = "$base${profile.model}/v1/chat/completions"
            val body = JsonObject().apply {
                addProperty("model", profile.model)
                add("messages", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("role", "user")
                        addProperty("content", prompt)
                    })
                })
            }
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${profile.apiKey.trim()}")
                .post(gson.toJson(body).toRequestBody("application/json".toMediaType()))
                .build()

            client.newCall(request).execute().use { resp ->
                when (resp.code) {
                    200 -> {
                        val root = gson.fromJson(resp.body?.string() ?: "{}", JsonObject::class.java)
                        val text = root.getAsJsonArray("choices")
                            ?.get(0)?.asJsonObject
                            ?.getAsJsonObject("message")
                            ?.get("content")?.asString ?: "Empty response"
                        AiApiResult.TextSuccess(text.trim())
                    }
                    401, 403 -> AiApiResult.Error("Invalid API Key for ${profile.name}", shouldRetry = false)
                    429, 503 -> AiApiResult.Error("Rate limit, will retry", shouldRetry = true)
                    else -> AiApiResult.Error("HF error ${resp.code}", shouldRetry = true)
                }
            }
        } catch (e: Exception) {
            AiApiResult.Error("Network error: ${e.localizedMessage}", shouldRetry = true)
        }
    }
}
