package com.sociallens.ai.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class AppSettings(
    /** Empty until the user connects a server. */
    val serverUrl: String = "",
    val apiKey: String = "",
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val similarThreshold: Float = DEFAULT_SIMILAR_THRESHOLD,
    val exactMaxDistance: Int = DEFAULT_EXACT_MAX_DISTANCE,
    val saveHistory: Boolean = true,
    /** The server the user agreed to send images to. Changing servers asks again. */
    val consentedServer: String = "",
    /** Whether outside AIs may see query images. Null until the user has answered. */
    val aiAssist: Boolean? = null,
) {
    val isConfigured get() = serverUrl.isNotEmpty()
    val hasUploadConsent get() = isConfigured && consentedServer == serverUrl

    companion object {
        // Measured defaults, the same as the server's.
        const val DEFAULT_SIMILAR_THRESHOLD = 0.65f
        const val DEFAULT_EXACT_MAX_DISTANCE = 10
    }
}

class SettingsStore(context: Context) {
    private val preferences: SharedPreferences =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    @Synchronized
    fun update(change: (AppSettings) -> AppSettings) {
        val new = change(_settings.value)
        preferences.edit()
            .putString("serverUrl", new.serverUrl)
            .putString("apiKey", new.apiKey)
            .putString("theme", new.theme.name)
            .putFloat("similarThreshold", new.similarThreshold)
            .putInt("exactMaxDistance", new.exactMaxDistance)
            .putBoolean("saveHistory", new.saveHistory)
            .putString("consentedServer", new.consentedServer)
            .apply { new.aiAssist?.let { putBoolean("aiAssist", it) } ?: remove("aiAssist") }
            .apply()
        _settings.value = new
    }

    private fun read(): AppSettings {
        val default = AppSettings()
        return AppSettings(
            serverUrl = preferences.getString("serverUrl", null) ?: default.serverUrl,
            apiKey = preferences.getString("apiKey", null) ?: default.apiKey,
            theme = ThemeMode.entries.find { it.name == preferences.getString("theme", null) }
                ?: default.theme,
            similarThreshold = preferences.getFloat("similarThreshold", default.similarThreshold),
            exactMaxDistance = preferences.getInt("exactMaxDistance", default.exactMaxDistance),
            saveHistory = preferences.getBoolean("saveHistory", default.saveHistory),
            consentedServer = preferences.getString("consentedServer", null)
                ?: default.consentedServer,
            aiAssist = if (preferences.contains("aiAssist")) {
                preferences.getBoolean("aiAssist", false)
            } else {
                null
            },
        )
    }
}
