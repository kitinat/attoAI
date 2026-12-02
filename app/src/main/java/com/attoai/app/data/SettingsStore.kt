package com.attoai.app.data

import android.content.Context
import com.attoai.app.core.AppSettings
import com.attoai.app.core.DrivingMode
import com.attoai.app.core.VoiceOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class SettingsStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun load(): AppSettings = AppSettings(
        voice = VoiceOption.fromVoiceName(prefs.getString(K_VOICE, VoiceOption.LEDA.voiceName)),
        userCallname = prefs.getString(K_CALLNAME, "คุณพี่") ?: "คุณพี่",
        wakeWord = prefs.getString(K_WAKE, "Hey AI") ?: "Hey AI",
        wakeWordEnabled = prefs.getBoolean(K_WAKE_ON, false),
        autoSleepSec = prefs.getInt(K_AUTOSLEEP, 30).coerceIn(20, 90),
        nightAutoDim = prefs.getBoolean(K_NIGHT_DIM, true),
        duckMusic = prefs.getBoolean(K_DUCK, true),
        webSearchEnabled = prefs.getBoolean(K_WEB_SEARCH, false),
        onboardingCompleted = prefs.getBoolean(K_ONBOARDING, false),
        // Default = real car. The bridge still needs one manual "start via ADB" press per boot.
        useLiveBridge = prefs.getBoolean(K_LIVE_BRIDGE, true),
        autoStartBridge = prefs.getBoolean(K_AUTO_START_BRIDGE, true),
        bridgeTokenPath = prefs.getString(K_BRIDGE_TOKEN, null)?.takeIf { it.isNotBlank() }
            ?: AppSettings().bridgeTokenPath,
        drivingMode = if (prefs.getString(K_MODE, "DRIVER") == "PASSENGER") DrivingMode.PASSENGER else DrivingMode.DRIVER,
        compactMapsMode = prefs.getBoolean(K_COMPACT, false),
        overlayEnabled = prefs.getBoolean(K_OVERLAY, true)
    )

    fun setVoice(voice: VoiceOption) {
        prefs.edit().putString(K_VOICE, voice.voiceName).apply()
        _settings.update { it.copy(voice = voice) }
    }

    fun setUserCallname(callname: String) {
        val clean = callname.trim().ifEmpty { "คุณพี่" }
        prefs.edit().putString(K_CALLNAME, clean).apply()
        _settings.update { it.copy(userCallname = clean) }
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(K_WAKE_ON, enabled).apply()
        _settings.update { it.copy(wakeWordEnabled = enabled) }
    }

    fun setDrivingMode(mode: DrivingMode) {
        prefs.edit().putString(K_MODE, mode.name).apply()
        _settings.update { it.copy(drivingMode = mode) }
    }

    fun setAutoSleepSec(seconds: Int) {
        val clamped = seconds.coerceIn(20, 90)
        prefs.edit().putInt(K_AUTOSLEEP, clamped).apply()
        _settings.update { it.copy(autoSleepSec = clamped) }
    }

    fun setNightAutoDim(enabled: Boolean) {
        prefs.edit().putBoolean(K_NIGHT_DIM, enabled).apply()
        _settings.update { it.copy(nightAutoDim = enabled) }
    }

    fun setDuckMusic(enabled: Boolean) {
        prefs.edit().putBoolean(K_DUCK, enabled).apply()
        _settings.update { it.copy(duckMusic = enabled) }
    }

    fun setWebSearchEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(K_WEB_SEARCH, enabled).apply()
        _settings.update { it.copy(webSearchEnabled = enabled) }
    }

    fun setOnboardingCompleted(done: Boolean) {
        prefs.edit().putBoolean(K_ONBOARDING, done).apply()
        _settings.update { it.copy(onboardingCompleted = done) }
    }

    fun setUseLiveBridge(enabled: Boolean) {
        prefs.edit().putBoolean(K_LIVE_BRIDGE, enabled).apply()
        _settings.update { it.copy(useLiveBridge = enabled) }
    }

    fun setAutoStartBridge(enabled: Boolean) {
        prefs.edit().putBoolean(K_AUTO_START_BRIDGE, enabled).apply()
        _settings.update { it.copy(autoStartBridge = enabled) }
    }

    /** Path of the token file the bridge writes each run (e.g. /data/local/tmp/snowlite.token). */
    fun setBridgeTokenPath(path: String) {
        val clean = path.trim().ifEmpty { AppSettings().bridgeTokenPath }
        prefs.edit().putString(K_BRIDGE_TOKEN, clean).apply()
        _settings.update { it.copy(bridgeTokenPath = clean) }
    }

    fun setCompactMapsMode(enabled: Boolean) {
        prefs.edit().putBoolean(K_COMPACT, enabled).apply()
        _settings.update { it.copy(compactMapsMode = enabled) }
    }

    fun setOverlayEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(K_OVERLAY, enabled).apply()
        _settings.update { it.copy(overlayEnabled = enabled) }
    }

    /** True once we have sent the user to the system "display over other apps" screen. */
    var overlayPermissionAsked: Boolean
        get() = prefs.getBoolean(K_OVERLAY_ASKED, false)
        private set(value) {
            prefs.edit().putBoolean(K_OVERLAY_ASKED, value).apply()
        }

    fun markOverlayPermissionAsked() {
        overlayPermissionAsked = true
    }

    /**
     * Set when the user closes attoAI by dragging the orb down (or the notification action).
     * It keeps the STICKY service from coming back on its own, and is cleared the next time the
     * user opens the app, so the orb returns on a normal launch.
     */
    fun markOrbDismissed() {
        prefs.edit().putBoolean(K_ORB_DISMISSED, true).apply()
    }

    fun clearOrbDismissed() {
        prefs.edit().putBoolean(K_ORB_DISMISSED, false).apply()
    }

    val orbDismissed: Boolean
        get() = prefs.getBoolean(K_ORB_DISMISSED, false)

    fun loadResumptionHandle(): String? = prefs.getString(K_RESUMPTION, null)

    fun saveResumptionHandle(handle: String?) {
        if (handle.isNullOrBlank()) prefs.edit().remove(K_RESUMPTION).apply()
        else prefs.edit().putString(K_RESUMPTION, handle).apply()
    }

    companion object {
        private const val PREFS_NAME = "attoai_settings"
        private const val K_VOICE = "voice_name"
        private const val K_CALLNAME = "user_callname"
        private const val K_WAKE = "wake_word"
        private const val K_WAKE_ON = "wake_word_enabled"
        private const val K_AUTOSLEEP = "auto_sleep_sec"
        private const val K_NIGHT_DIM = "night_auto_dim"
        private const val K_DUCK = "duck_music"
        private const val K_WEB_SEARCH = "web_search_enabled"
        private const val K_ONBOARDING = "onboarding_completed"
        private const val K_LIVE_BRIDGE = "use_live_bridge"
        private const val K_AUTO_START_BRIDGE = "auto_start_bridge"
        private const val K_BRIDGE_TOKEN = "bridge_token_path"
        private const val K_MODE = "driving_mode"
        private const val K_COMPACT = "compact_maps_mode"
        private const val K_OVERLAY = "overlay_enabled"
        private const val K_OVERLAY_ASKED = "overlay_permission_asked"
        private const val K_ORB_DISMISSED = "orb_dismissed_by_user"
        private const val K_RESUMPTION = "session_resumption_handle"
    }
}
