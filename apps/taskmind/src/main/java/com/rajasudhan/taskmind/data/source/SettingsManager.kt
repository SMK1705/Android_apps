package com.rajasudhan.taskmind.data.source

import android.content.SharedPreferences
import com.rajasudhan.taskmind.ui.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsManager @Inject constructor(
    private val encryptedPrefs: SharedPreferences
) {
    companion object {
        private const val KEY_LLM_API_KEY = "llm_api_key"
        private const val KEY_WHISPER_SECOND_PASS = "whisper_second_pass"
        private const val KEY_USE_ON_DEVICE_LLM = "use_on_device_llm"
        private const val KEY_USE_NEURAL_EMBEDDER = "use_neural_embedder"
        private const val KEY_ASK_ANSWERS = "ask_answers_enabled"
        private const val KEY_EVENT_DURATION_MINUTES = "event_duration_minutes"
        private const val KEY_CALENDAR_ID = "calendar_id"
        private const val KEY_ON_DEVICE_MODEL_PATH = "on_device_model_path"
        private const val KEY_ON_DEVICE_ENGINE = "on_device_engine"
        private const val KEY_GMAIL_ACCOUNT = "gmail_account" // legacy single account (migrated below)
        private const val KEY_GMAIL_ACCOUNTS = "gmail_accounts"
        private const val KEY_RETENTION_DAYS = "retention_days"
        private const val KEY_SCAN_FREQUENCY_MINUTES = "scan_frequency_minutes"
        private const val KEY_LAST_SCAN_AT = "last_scan_at"
        private const val KEY_LAST_PROCESSED_SMS_ID = "last_processed_sms_id"
        private const val KEY_APP_LOCK_ENABLED = "app_lock_enabled"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_DAILY_BRIEF_ENABLED = "daily_brief_enabled"
        private const val KEY_DAILY_BRIEF_HOUR = "daily_brief_hour"
        private const val KEY_DAILY_BRIEF_MINUTE = "daily_brief_minute"
        private const val KEY_WEEKLY_WINS_ENABLED = "weekly_wins_enabled"
        private const val KEY_WEEKLY_WINS_HOUR = "weekly_wins_hour"

        const val CALENDAR_ID_AUTO = -1L
        const val DEFAULT_EVENT_DURATION_MINUTES = 60
        const val DEFAULT_SCAN_FREQUENCY_MINUTES = 30
        const val DEFAULT_DAILY_BRIEF_HOUR = 8
        const val DEFAULT_WEEKLY_WINS_HOUR = 18
    }

    var llmApiKey: String
        get() = encryptedPrefs.getString(KEY_LLM_API_KEY, "") ?: ""
        set(value) = encryptedPrefs.edit().putString(KEY_LLM_API_KEY, value).apply()

    /**
     * Whether the Whisper second pass (#126) runs on saved recordings after the Vosk first pass. Off by
     * default — an opt-in enhancement that also needs a ggml model pushed to the device and the native
     * engine linked (#207); until then it's a no-op even when on.
     */
    var whisperSecondPassEnabled: Boolean
        get() = encryptedPrefs.getBoolean(KEY_WHISPER_SECOND_PASS, false)
        set(value) = encryptedPrefs.edit().putBoolean(KEY_WHISPER_SECOND_PASS, value).apply()

    var useOnDeviceLlm: Boolean
        // On-device is the privacy-preserving default.
        get() = encryptedPrefs.getBoolean(KEY_USE_ON_DEVICE_LLM, true)
        set(value) = encryptedPrefs.edit().putBoolean(KEY_USE_ON_DEVICE_LLM, value).apply()

    /**
     * Opt-in neural embedder (#316): use the downloaded on-device model for semantic search/dedup instead
     * of the built-in lexical one. Off by default — it needs a model download and only helps meaning-based
     * recall, so the user turns it on deliberately. Search still works either way (the lexical embedder is
     * always there); this only chooses which vector space backs the "related, no shared words" matching.
     */
    var useNeuralEmbedder: Boolean
        get() = encryptedPrefs.getBoolean(KEY_USE_NEURAL_EMBEDDER, false)
        set(value) = encryptedPrefs.edit().putBoolean(KEY_USE_NEURAL_EMBEDDER, value).apply()

    /**
     * Ask's answer layer: when on, a content question ("what did the electrician quote?") is answered
     * in prose FROM the matched notes instead of only listing their cards.
     *
     * OFF by default, and deliberately so. Everywhere else the model is handed a single incoming
     * message; this is the one path that hands it your SAVED note content — trading Ask's structural
     * no-hallucination guarantee (today the model literally never sees a note) for a real answer. It
     * is cloud-only: the 1B on-device model is not reliable enough for grounded synthesis.
     */
    var askAnswersEnabled: Boolean
        get() = encryptedPrefs.getBoolean(KEY_ASK_ANSWERS, false)
        set(value) = encryptedPrefs.edit().putBoolean(KEY_ASK_ANSWERS, value).apply()

    /** Length (in minutes) of timed calendar events created on approve. */
    var eventDurationMinutes: Int
        get() = encryptedPrefs.getInt(KEY_EVENT_DURATION_MINUTES, DEFAULT_EVENT_DURATION_MINUTES)
        set(value) = encryptedPrefs.edit().putInt(KEY_EVENT_DURATION_MINUTES, value).apply()

    /** Target calendar id for new events, or [CALENDAR_ID_AUTO] to auto-pick the primary calendar. */
    var calendarId: Long
        get() = encryptedPrefs.getLong(KEY_CALENDAR_ID, CALENDAR_ID_AUTO)
        set(value) = encryptedPrefs.edit().putLong(KEY_CALENDAR_ID, value).apply()

    /** Custom path to the on-device LLM .task file; blank = use the app's default location. */
    var onDeviceModelPath: String
        get() = encryptedPrefs.getString(KEY_ON_DEVICE_MODEL_PATH, "") ?: ""
        set(value) = encryptedPrefs.edit().putString(KEY_ON_DEVICE_MODEL_PATH, value).apply()

    /**
     * Which on-device inference engine to run — an [OnDeviceEngineOption] id: "mediapipe" (default, the
     * working Gemma engine) or "litertlm" (the Gemma 3n / LiteRT-LM migration target, #212). LiteRT-LM is
     * a seam only until its runtime is linked on-device, so selecting it currently falls back to MediaPipe.
     * Stored as the raw id so this class needn't depend on the understanding package.
     */
    var onDeviceEngine: String
        get() = encryptedPrefs.getString(KEY_ON_DEVICE_ENGINE, "mediapipe") ?: "mediapipe"
        set(value) = encryptedPrefs.edit().putString(KEY_ON_DEVICE_ENGINE, value).apply()

    /**
     * All connected Gmail account addresses. Reads the multi-account set, seeding it once from the
     * legacy single-account key so existing users keep their connection. (OAuth tokens are NOT stored.)
     */
    val gmailAccounts: Set<String>
        get() {
            encryptedPrefs.getStringSet(KEY_GMAIL_ACCOUNTS, null)?.let { return it.toSet() }
            val legacy = encryptedPrefs.getString(KEY_GMAIL_ACCOUNT, "") ?: ""
            return if (legacy.isBlank()) emptySet() else setOf(legacy)
        }

    fun addGmailAccount(email: String) {
        if (email.isBlank()) return
        val updated = gmailAccounts + email
        encryptedPrefs.edit().putStringSet(KEY_GMAIL_ACCOUNTS, updated).apply()
    }

    fun removeGmailAccount(email: String) {
        val updated = gmailAccounts - email
        encryptedPrefs.edit()
            .putStringSet(KEY_GMAIL_ACCOUNTS, updated)
            // Clear the legacy key too, so a removed account isn't resurrected by the migration above.
            .remove(KEY_GMAIL_ACCOUNT)
            .apply()
    }

    /** Auto-delete notes older than this many days; 0 = keep forever (default). */
    var retentionDays: Int
        get() = encryptedPrefs.getInt(KEY_RETENTION_DAYS, 0)
        set(value) = encryptedPrefs.edit().putInt(KEY_RETENTION_DAYS, value).apply()

    /** How often the background scan runs, in minutes (WorkManager floor is 15). */
    var scanFrequencyMinutes: Int
        get() = encryptedPrefs.getInt(KEY_SCAN_FREQUENCY_MINUTES, DEFAULT_SCAN_FREQUENCY_MINUTES)
        set(value) = encryptedPrefs.edit().putInt(KEY_SCAN_FREQUENCY_MINUTES, value).apply()

    /** Whether the once-a-day morning brief notification is enabled (default off). */
    var dailyBriefEnabled: Boolean
        get() = encryptedPrefs.getBoolean(KEY_DAILY_BRIEF_ENABLED, false)
        set(value) = encryptedPrefs.edit().putBoolean(KEY_DAILY_BRIEF_ENABLED, value).apply()

    /** Hour (0–23) the morning brief fires. */
    var dailyBriefHour: Int
        get() = encryptedPrefs.getInt(KEY_DAILY_BRIEF_HOUR, DEFAULT_DAILY_BRIEF_HOUR)
        set(value) = encryptedPrefs.edit().putInt(KEY_DAILY_BRIEF_HOUR, value).apply()

    /** Minute (0–59) the morning brief fires. */
    var dailyBriefMinute: Int
        get() = encryptedPrefs.getInt(KEY_DAILY_BRIEF_MINUTE, 0)
        set(value) = encryptedPrefs.edit().putInt(KEY_DAILY_BRIEF_MINUTE, value).apply()

    /** Whether the once-a-week Sunday "Weekly Wins" recap notification is enabled (default off). */
    var weeklyWinsEnabled: Boolean
        get() = encryptedPrefs.getBoolean(KEY_WEEKLY_WINS_ENABLED, false)
        set(value) = encryptedPrefs.edit().putBoolean(KEY_WEEKLY_WINS_ENABLED, value).apply()

    /** Hour (0–23) the Sunday recap fires. */
    var weeklyWinsHour: Int
        get() = encryptedPrefs.getInt(KEY_WEEKLY_WINS_HOUR, DEFAULT_WEEKLY_WINS_HOUR)
        set(value) = encryptedPrefs.edit().putInt(KEY_WEEKLY_WINS_HOUR, value).apply()

    /**
     * Watermark (epoch ms) of the last successful recent-data scan, so each scan only covers what
     * arrived since — nothing in the gap between refreshes is missed. 0 = never scanned.
     */
    var lastScanAt: Long
        get() = encryptedPrefs.getLong(KEY_LAST_SCAN_AT, 0L)
        set(value) = encryptedPrefs.edit().putLong(KEY_LAST_SCAN_AT, value).apply()

    /**
     * Highest SMS provider `_ID` the scan has accounted for (processed or intentionally skipped).
     * Advances contiguously, so a bounded id-recovery pass can catch messages that arrived while the
     * app was dead longer than the date window's 24h look-back (which the `DATE >= since` clamp misses).
     * 0 = not yet seeded (the first scan seeds it to the current newest id, so history isn't mined).
     */
    var lastProcessedSmsId: Long
        get() = encryptedPrefs.getLong(KEY_LAST_PROCESSED_SMS_ID, 0L)
        set(value) = encryptedPrefs.edit().putLong(KEY_LAST_PROCESSED_SMS_ID, value).apply()

    // ---- Theme (follow system / light / dark) ----
    // SYSTEM by default so we follow the OS day-night setting until the user chooses otherwise.
    // Exposed as a StateFlow so MainActivity re-themes live the moment the choice changes.
    private val _themeMode = MutableStateFlow(
        runCatching { ThemeMode.valueOf(encryptedPrefs.getString(KEY_THEME_MODE, null) ?: ThemeMode.SYSTEM.name) }
            .getOrDefault(ThemeMode.SYSTEM)
    )
    val themeModeFlow: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    var themeMode: ThemeMode
        get() = _themeMode.value
        set(value) {
            encryptedPrefs.edit().putString(KEY_THEME_MODE, value.name).apply()
            _themeMode.value = value
        }

    // ---- App lock (biometric) ----
    // ON by default — this is a private assistant, so the secure default is to require auth. Exposed
    // as a StateFlow so MainActivity reacts the moment the Settings toggle flips.
    private val _appLockEnabled = MutableStateFlow(encryptedPrefs.getBoolean(KEY_APP_LOCK_ENABLED, true))
    val appLockEnabledFlow: StateFlow<Boolean> = _appLockEnabled.asStateFlow()

    var appLockEnabled: Boolean
        get() = _appLockEnabled.value
        set(value) {
            encryptedPrefs.edit().putBoolean(KEY_APP_LOCK_ENABLED, value).apply()
            _appLockEnabled.value = value
        }

    /**
     * Clears all user-facing settings (API keys, provider choice, calendar prefs).
     * Deliberately leaves the DB encryption key intact so the (now-emptied) database stays readable.
     */
    fun clearSettings() {
        encryptedPrefs.edit()
            .remove(KEY_LLM_API_KEY)
            .remove(KEY_WHISPER_SECOND_PASS)
            .remove(KEY_USE_ON_DEVICE_LLM)
            .remove(KEY_EVENT_DURATION_MINUTES)
            .remove(KEY_CALENDAR_ID)
            .remove(KEY_ON_DEVICE_MODEL_PATH)
            .remove(KEY_ON_DEVICE_ENGINE)
            .remove(KEY_GMAIL_ACCOUNT)
            .remove(KEY_GMAIL_ACCOUNTS)
            .remove(KEY_RETENTION_DAYS)
            .remove(KEY_SCAN_FREQUENCY_MINUTES)
            .remove(KEY_APP_LOCK_ENABLED)
            .remove(KEY_THEME_MODE)
            .apply()
        // Wiping data re-asserts the secure default: the lock comes back on.
        _appLockEnabled.value = true
        _themeMode.value = ThemeMode.SYSTEM
    }
}
