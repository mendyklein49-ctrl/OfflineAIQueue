package com.offlineai.queue

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.StateFlow

class KeysViewModel(application: Application) : AndroidViewModel(application) {

    val settingsManager = SettingsManager(application)
    val profiles: StateFlow<List<AiProfile>> = settingsManager.profiles
    val downloadSettings: StateFlow<DownloadSettings> = settingsManager.downloadSettings
    val darkMode: StateFlow<Boolean> = settingsManager.darkMode

    fun updateProfile(profile: AiProfile) {
        settingsManager.updateProfile(profile)
    }

    fun toggleEnabled(profile: AiProfile, enabled: Boolean) {
        settingsManager.updateProfile(profile.copy(isEnabled = enabled))
    }

    fun updateDownloadSettings(settings: DownloadSettings) {
        settingsManager.updateDownloadSettings(settings)
    }

    fun toggleDarkMode(enabled: Boolean) {
        settingsManager.setDarkMode(enabled)
    }
}
