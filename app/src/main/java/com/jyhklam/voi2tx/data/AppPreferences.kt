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

    private val _playbackSpeed = MutableStateFlow(
        com.jyhklam.voi2tx.playback.PlaybackRules.nearestSpeed(prefs.getFloat(KEY_PLAYBACK_SPEED, 1.0f)),
    )

    /** The last meeting playback speed chosen. */
    val playbackSpeed: StateFlow<Float> = _playbackSpeed

    fun setPlaybackSpeed(speed: Float) {
        val s = com.jyhklam.voi2tx.playback.PlaybackRules.nearestSpeed(speed)
        prefs.edit().putFloat(KEY_PLAYBACK_SPEED, s).apply()
        _playbackSpeed.value = s
    }

    private val _movingPictureTipSeen = MutableStateFlow(prefs.getBoolean(KEY_MOVING_PICTURE_TIP, false))

    /** The "turn off Moving picture" tip on the meeting recording screen is shown until dismissed once. */
    val movingPictureTipSeen: StateFlow<Boolean> = _movingPictureTipSeen

    private val _backgroundTipSeen = MutableStateFlow(prefs.getBoolean(KEY_BACKGROUND_TIP, false))

    /** The "keep transcribing in the background" card on Meetings is shown until dismissed once. */
    val backgroundTipSeen: StateFlow<Boolean> = _backgroundTipSeen

    fun setBackgroundTipSeen() {
        prefs.edit().putBoolean(KEY_BACKGROUND_TIP, true).apply()
        _backgroundTipSeen.value = true
    }

    fun setMovingPictureTipSeen() {
        prefs.edit().putBoolean(KEY_MOVING_PICTURE_TIP, true).apply()
        _movingPictureTipSeen.value = true
    }

    private val _retentionDays = MutableStateFlow(prefs.getInt(KEY_RETENTION_DAYS, com.jyhklam.voi2tx.maintenance.RetentionChoices.DEFAULT_DAYS))

    /** Days processed audio is kept; -1 keeps it until deleted by hand. */
    val retentionDays: StateFlow<Int> = _retentionDays

    fun setRetentionDays(days: Int) {
        prefs.edit().putInt(KEY_RETENTION_DAYS, days).apply()
        _retentionDays.value = days
    }

    private val _diagnostics = MutableStateFlow(readDiagnostics())

    /** Optional local diagnostics (R16). Never in backups: a restored phone starts with everything off. */
    val diagnostics: StateFlow<com.jyhklam.voi2tx.diagnostics.DiagSettings> = _diagnostics

    fun setDiagnostics(value: com.jyhklam.voi2tx.diagnostics.DiagSettings) {
        prefs.edit()
            .putBoolean(KEY_DIAG_MASTER, value.master)
            .putStringSet(KEY_DIAG_CATEGORIES, value.categories.map { it.name }.toSet())
            .putString(KEY_DIAG_LEVEL, value.level.name)
            .apply()
        _diagnostics.value = value
    }

    private fun readDiagnostics() = com.jyhklam.voi2tx.diagnostics.DiagSettings(
        master = prefs.getBoolean(KEY_DIAG_MASTER, false),
        categories = prefs.getStringSet(KEY_DIAG_CATEGORIES, emptySet()).orEmpty()
            .mapNotNull { n -> com.jyhklam.voi2tx.diagnostics.DiagCategory.entries.firstOrNull { it.name == n } }.toSet(),
        level = prefs.getString(KEY_DIAG_LEVEL, null)
            ?.let { n -> com.jyhklam.voi2tx.diagnostics.LogLevel.entries.firstOrNull { it.name == n } }
            ?: com.jyhklam.voi2tx.diagnostics.LogLevel.WARN,
    )

    private val _appLock = MutableStateFlow(prefs.getBoolean(KEY_LOCK, false))

    /** Optional app lock (R15). Device-specific, so never in backups. */
    val appLock: StateFlow<Boolean> = _appLock

    private val _lockAfterSeconds = MutableStateFlow(prefs.getInt(KEY_LOCK_AFTER, 60))

    /** How long the app may be in the background before it locks again. */
    val lockAfterSeconds: StateFlow<Int> = _lockAfterSeconds

    private val _tellSpeakersApart = MutableStateFlow(prefs.getBoolean(KEY_SPEAKERS, true))

    /** v1.2: find who spoke when a meeting is transcribed (needs the speaker models). */
    val tellSpeakersApart: StateFlow<Boolean> = _tellSpeakersApart

    private val _speakerOfferDismissed = MutableStateFlow(prefs.getBoolean(KEY_SPEAKER_OFFER, false))

    /** "Download speaker voices" was dismissed on a meeting: not offered again there. */
    val speakerOfferDismissed: StateFlow<Boolean> = _speakerOfferDismissed

    fun dismissSpeakerOffer() {
        prefs.edit().putBoolean(KEY_SPEAKER_OFFER, true).apply()
        _speakerOfferDismissed.value = true
    }

    fun setTellSpeakersApart(on: Boolean) {
        prefs.edit().putBoolean(KEY_SPEAKERS, on).apply()
        _tellSpeakersApart.value = on
    }

    fun setAppLock(on: Boolean) {
        prefs.edit().putBoolean(KEY_LOCK, on).apply()
        _appLock.value = on
    }

    fun setLockAfterSeconds(seconds: Int) {
        prefs.edit().putInt(KEY_LOCK_AFTER, seconds).apply()
        _lockAfterSeconds.value = seconds
    }

    /** Non-secret settings for a backup. The provider key lives in the secret store and is never included. */
    fun snapshot(): org.json.JSONObject = org.json.JSONObject().apply {
        prefs.all.forEach { (k, v) -> if (k in BACKED_UP && v != null) put(k, v) }
    }

    /** Applies settings from a restored backup; unknown keys and wrong types are ignored. Written at once, as part of the restore. */
    @android.annotation.SuppressLint("ApplySharedPref")
    fun restore(json: org.json.JSONObject) {
        val edit = prefs.edit()
        BACKED_UP.forEach { k ->
            when (val v = json.opt(k)) {
                is String -> edit.putString(k, v)
                is Boolean -> edit.putBoolean(k, v)
                is Int -> edit.putInt(k, v)
                else -> Unit
            }
        }
        edit.commit()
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
        const val KEY_RETENTION_DAYS = "storage.retentionDays"
        const val KEY_PLAYBACK_SPEED = "playback.speed"
        const val KEY_MOVING_PICTURE_TIP = "meetings.movingPictureTipSeen"
        const val KEY_BACKGROUND_TIP = "meetings.backgroundTipSeen"
        const val KEY_DIAG_MASTER = "diagnostics.master"
        const val KEY_DIAG_CATEGORIES = "diagnostics.categories"
        const val KEY_DIAG_LEVEL = "diagnostics.level"
        const val KEY_LOCK = "security.appLock"
        const val KEY_SPEAKERS = "meetings.tellSpeakersApart"
        const val KEY_SPEAKER_OFFER = "meetings.speakerOfferDismissed"
        const val KEY_LOCK_AFTER = "security.lockAfterSeconds"
        private val BACKED_UP = setOf(
            KEY_STT_LANGUAGE, KEY_WIFI_ONLY, KEY_AI_MODE, KEY_PROVIDER_KIND, KEY_PROVIDER_URL, KEY_PROVIDER_MODEL, KEY_PROVIDER_SELF, KEY_RETENTION_DAYS, KEY_SPEAKERS,
        )
    }
}
