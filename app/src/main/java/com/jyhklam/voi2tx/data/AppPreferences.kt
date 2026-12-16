package com.jyhklam.voi2tx.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Small user preferences. Kept out of the database because nothing else refers to them. */
class AppPreferences(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("preferences", Context.MODE_PRIVATE)

    private val _sttLanguage = MutableStateFlow(prefs.getString(KEY_STT_LANGUAGE, null))
    /** ISO 639-1 code the user speaks most, or null to let the engine detect it per recording. */
    val sttLanguage: StateFlow<String?> = _sttLanguage

    private val _wifiOnly = MutableStateFlow(prefs.getBoolean(KEY_WIFI_ONLY, true))
    /** Model downloads wait for an unmetered network. On by default: models are large. */
    val wifiOnly: StateFlow<Boolean> = _wifiOnly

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
    }
}
