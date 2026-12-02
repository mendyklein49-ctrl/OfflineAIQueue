package com.offlineai.queue

enum class AiProvider(
    val displayName: String,
    val requiresKey: Boolean,
    val supportsText: Boolean,
    val supportsVision: Boolean,
    val supportsImageGen: Boolean,
    val keyHintUrl: String
) {
    GEMINI(
        displayName = "Gemini",
        requiresKey = true,
        supportsText = true,
        supportsVision = true,
        supportsImageGen = true,
        keyHintUrl = "http://aistudio.google.com - Free tier"
    ),
    GROQ(
        displayName = "Groq",
        requiresKey = true,
        supportsText = true,
        supportsVision = true,
        supportsImageGen = false,
        keyHintUrl = "http://console.groq.com - 100% Free, no credit card"
    ),
    OPENROUTER(
        displayName = "OpenRouter",
        requiresKey = true,
        supportsText = true,
        supportsVision = false,
        supportsImageGen = false,
        keyHintUrl = "http://openrouter.ai - Free models available"
    ),
    POLLINATIONS(
        displayName = "Pollinations",
        requiresKey = false,
        supportsText = false,
        supportsVision = false,
        supportsImageGen = true,
        keyHintUrl = "No key needed - 100% Free"
    ),
    HUGGING_FACE(
        displayName = "Hugging Face",
        requiresKey = true,
        supportsText = true,
        supportsVision = false,
        supportsImageGen = true,
        keyHintUrl = "http://huggingface.co/settings/tokens - Free tier"
    )
}

data class AiProfile(
    val id: String,
    val name: String,
    val provider: AiProvider,
    val apiKey: String,
    val model: String,
    val visionModel: String = "",
    val imageModel: String = "",
    val baseUrl: String,
    val isEnabled: Boolean,
    val colorHex: Long,
    val avatarLetter: String
) {
    fun isImagePrompt(prompt: String): Boolean {
        val lower = prompt.trim().lowercase()
        return lower.startsWith("/image ") ||
            lower.startsWith("generate image") ||
            lower.startsWith("generate an image") ||
            lower.startsWith("create image") ||
            lower.startsWith("create an image") ||
            lower.startsWith("draw ") ||
            lower.contains("generate image of")
    }

    fun cleanImagePrompt(prompt: String): String {
        return prompt.trim()
            .removePrefix("/image ")
            .removePrefix("/image")
            .trim()
    }
}
