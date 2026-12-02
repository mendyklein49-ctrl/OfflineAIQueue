package com.offlineai.queue

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class DownloadFolderOption(val label: String) {
    GALLERY("Gallery (Pictures/OfflineAI)"),
    DOWNLOADS("Downloads Folder"),
    ASK("Ask Each Time")
}

enum class ImageQualityOption(val label: String, val jpegQuality: Int) {
    ORIGINAL("Original (100%)", 100),
    HD("HD (90%)", 90),
    COMPRESSED("Compressed (75%)", 75)
}

data class DownloadSettings(
    val defaultFolder: DownloadFolderOption = DownloadFolderOption.GALLERY,
    val imageQuality: ImageQualityOption = ImageQualityOption.ORIGINAL,
    val autoDownloadGenerated: Boolean = false,
    val showDownloadButtonOnImages: Boolean = true
)

class SettingsManager(context: Context) {

    private val gson = Gson()

    private val masterKey = MasterKey.Builder(context.applicationContext)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()

    private val encryptedPrefs: SharedPreferences = EncryptedSharedPreferences.create(
        context.applicationContext,
        "offline_ai_secure_prefs",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    private val _profiles = MutableStateFlow(loadProfiles())
    val profiles: StateFlow<List<AiProfile>> = _profiles.asStateFlow()

    private val _downloadSettings = MutableStateFlow(loadDownloadSettings())
    val downloadSettings: StateFlow<DownloadSettings> = _downloadSettings.asStateFlow()

    private val _darkMode = MutableStateFlow(encryptedPrefs.getBoolean(KEY_DARK_MODE, true))
    val darkMode: StateFlow<Boolean> = _darkMode.asStateFlow()

    private fun defaultPresets(): List<AiProfile> = listOf(
        AiProfile(
            id = "gemini",
            name = "Gemini",
            provider = AiProvider.GEMINI,
            apiKey = "",
            model = "gemini-2.0-flash",
            visionModel = "gemini-2.0-flash",
            imageModel = "gemini-2.0-flash-exp-image-generation",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai/",
            isEnabled = true,
            colorHex = 0xFF1A73E8,
            avatarLetter = "G"
        ),
        AiProfile(
            id = "groq",
            name = "Groq",
            provider = AiProvider.GROQ,
            apiKey = "",
            model = "llama-3.3-70b-versatile",
            visionModel = "llama-3.2-11b-vision-preview",
            imageModel = "",
            baseUrl = "https://api.groq.com/openai/v1/",
            isEnabled = true,
            colorHex = 0xFFF55036,
            avatarLetter = "Q"
        ),
        AiProfile(
            id = "openrouter",
            name = "OpenRouter",
            provider = AiProvider.OPENROUTER,
            apiKey = "",
            model = "deepseek/deepseek-chat-v3-0324:free",
            visionModel = "",
            imageModel = "",
            baseUrl = "https://openrouter.ai/api/v1/",
            isEnabled = true,
            colorHex = 0xFF6366F1,
            avatarLetter = "O"
        ),
        AiProfile(
            id = "pollinations",
            name = "Pollinations AI",
            provider = AiProvider.POLLINATIONS,
            apiKey = "",
            model = "flux",
            visionModel = "",
            imageModel = "flux",
            baseUrl = "https://image.pollinations.ai/prompt/",
            isEnabled = true,
            colorHex = 0xFF10B981,
            avatarLetter = "P"
        ),
        AiProfile(
            id = "huggingface",
            name = "Hugging Face",
            provider = AiProvider.HUGGING_FACE,
            apiKey = "",
            model = "meta-llama/Meta-Llama-3-8B-Instruct",
            visionModel = "",
            imageModel = "stabilityai/stable-diffusion-xl-base-1.0",
            baseUrl = "https://api-inference.huggingface.co/models/",
            isEnabled = true,
            colorHex = 0xFFFF9D00,
            avatarLetter = "H"
        )
    )

    private fun loadProfiles(): List<AiProfile> {
        val json = encryptedPrefs.getString(KEY_PROFILES, null) ?: return defaultPresets().also {
            saveProfilesInternal(it)
        }
        return try {
            val type = object : TypeToken<List<AiProfile>>() {}.type
            val loaded: List<AiProfile> = gson.fromJson(json, type)
            if (loaded.size == 5) loaded else defaultPresets()
        } catch (e: Exception) {
            defaultPresets()
        }
    }

    private fun saveProfilesInternal(list: List<AiProfile>) {
        encryptedPrefs.edit().putString(KEY_PROFILES, gson.toJson(list)).apply()
        _profiles.value = list
    }

    fun updateProfile(updated: AiProfile) {
        val list = _profiles.value.map { if (it.id == updated.id) updated else it }
        saveProfilesInternal(list)
    }

    fun getProfileById(id: String): AiProfile? = _profiles.value.find { it.id == id }

    fun getEnabledProfiles(): List<AiProfile> = _profiles.value.filter { it.isEnabled }

    private fun loadDownloadSettings(): DownloadSettings {
        val json = encryptedPrefs.getString(KEY_DOWNLOAD_SETTINGS, null) ?: return DownloadSettings()
        return try {
            gson.fromJson(json, DownloadSettings::class.java)
        } catch (e: Exception) {
            DownloadSettings()
        }
    }

    fun updateDownloadSettings(settings: DownloadSettings) {
        encryptedPrefs.edit().putString(KEY_DOWNLOAD_SETTINGS, gson.toJson(settings)).apply()
        _downloadSettings.value = settings
    }

    fun setDarkMode(enabled: Boolean) {
        encryptedPrefs.edit().putBoolean(KEY_DARK_MODE, enabled).apply()
        _darkMode.value = enabled
    }

    companion object {
        private const val KEY_PROFILES = "ai_profiles_v1"
        private const val KEY_DOWNLOAD_SETTINGS = "download_settings_v1"
        private const val KEY_DARK_MODE = "dark_mode_v1"
    }
}
