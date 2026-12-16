package com.jyhklam.voi2tx.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** How captures are sorted. OFF by default: nothing is sorted (or sent anywhere) until the person chooses. */
enum class AiMode { OFF, LOCAL, PROVIDER }

/** Small user preferences. Kept out of the database because nothing else refers to them. */
class AppPreferences(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("preferences", Context.MODE_PRIVATE)

    private val _sttLanguage = MutableStateFlow(prefs.getString(KEY_STT_LANGUAGE, null))
    /** ISO 639-1 code the user speaks most, or null to let the engine detect it per recording. */
    val sttLanguage: StateFlow<String?> = _sttLanguage

    private val _wifiOnly = MutableStateFlow(prefs.getBoolean(KEY_WIFI_ONLY, true))
    /** Model downloads wait for an unmetered network. On by default: models are large. */
    val wifiOnly: StateFlow<Boolean> = _wifiOnly

    private val _aiMode = MutableStateFlow(
        prefs.getString(KEY_AI_MODE, null)?.let { runCatching { AiMode.valueOf(it) }.getOrNull() } ?: AiMode.OFF,
    )
    val aiMode: StateFlow<AiMode> = _aiMode

    private val _provider = MutableStateFlow(readProvider())
    /** The remote provider set up by the person, or null. Its API key is kept in [SecretStore]. */
    val provider: StateFlow<com.jyhklam.voi2tx.ai.RemoteConfig?> = _provider

    fun setAiMode(mode: AiMode) {
        prefs.edit().putString(KEY_AI_MODE, mode.name).apply()
        _aiMode.value = mode
    }

    fun setProvider(config: com.jyhklam.voi2tx.ai.RemoteConfig?) {
        prefs.edit().apply {
            if (config == null) {
                remove(KEY_PROVIDER_KIND); remove(KEY_PROVIDER_URL); remove(KEY_PROVIDER_MODEL); remove(KEY_PROVIDER_SELF)
            } else {
                putString(KEY_PROVIDER_KIND, config.kind.name)
                putString(KEY_PROVIDER_URL, config.baseUrl)
                putString(KEY_PROVIDER_MODEL, config.model)
                putBoolean(KEY_PROVIDER_SELF, config.selfHosted)
            }
        }.apply()
        _provider.value = config
    }

    private fun readProvider(): com.jyhklam.voi2tx.ai.RemoteConfig? {
        val kind = prefs.getString(KEY_PROVIDER_KIND, null)
            ?.let { runCatching { com.jyhklam.voi2tx.ai.ProviderKind.valueOf(it) }.getOrNull() } ?: return null
        val model = prefs.getString(KEY_PROVIDER_MODEL, null) ?: return null
        return com.jyhklam.voi2tx.ai.RemoteConfig(kind, prefs.getString(KEY_PROVIDER_URL, "").orEmpty(), model, prefs.getBoolean(KEY_PROVIDER_SELF, false))
    }

    fun setSttLanguage(code: String?) {
        prefs.edit().putString(KEY_STT_LANGUAGE, code).apply()
        _sttLanguage.value = code
    }

    fun setWifiOnly(on: Boolean) {
        prefs.edit().putBoolean(KEY_WIFI_ONLY, on).apply()
        _wifiOnly.value = on
    }

    private companion object {
        const val KEY_STT_LANGUAGE = "stt.language"
        const val KEY_WIFI_ONLY = "models.wifiOnly"
        const val KEY_AI_MODE = "ai.mode"
        const val KEY_PROVIDER_KIND = "ai.provider.kind"
        const val KEY_PROVIDER_URL = "ai.provider.url"
        const val KEY_PROVIDER_MODEL = "ai.provider.model"
        const val KEY_PROVIDER_SELF = "ai.provider.selfHosted"
    }
}
