package io.github.tux4us.miriquidicoin.data.settings

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Gerätweite Einstellungen (nicht je Profil). Keine Finanzdaten, daher in SharedPreferences. */
data class Settings(
    val lockEnabled: Boolean = false,
    val secureScreen: Boolean = false,
    val bgSyncEnabled: Boolean = false,
    val bgSyncWifiOnly: Boolean = true,
    val bgSyncIntervalHours: Int = 24,
    val autoBackupEnabled: Boolean = false,
    val autoBackupTreeUri: String? = null,
    val autoBackupIntervalDays: Int = 7,
    val autoBackupKeep: Int = 5,
    val torEnabled: Boolean = false,
    val torSocksPort: Int = 9050,
    val lastBgSyncMs: Long = 0,
    val lastBgSyncResult: String? = null,
    val lastAutoBackupMs: Long = 0,
    val lastAutoBackupResult: String? = null,
)

class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("mq_settings", Context.MODE_PRIVATE)
    private val _flow = MutableStateFlow(read())
    val flow: StateFlow<Settings> = _flow.asStateFlow()
    val current: Settings get() = _flow.value

    private fun read() = Settings(
        lockEnabled = prefs.getBoolean("lock", false),
        secureScreen = prefs.getBoolean("secure", false),
        bgSyncEnabled = prefs.getBoolean("bgSync", false),
        bgSyncWifiOnly = prefs.getBoolean("bgSyncWifi", true),
        bgSyncIntervalHours = prefs.getInt("bgSyncHours", 24),
        autoBackupEnabled = prefs.getBoolean("autoBackup", false),
        autoBackupTreeUri = prefs.getString("autoBackupUri", null),
        autoBackupIntervalDays = prefs.getInt("autoBackupDays", 7),
        autoBackupKeep = prefs.getInt("autoBackupKeep", 5),
        torEnabled = prefs.getBoolean("tor", false),
        torSocksPort = prefs.getInt("torPort", 9050),
        lastBgSyncMs = prefs.getLong("lastSyncMs", 0),
        lastBgSyncResult = prefs.getString("lastSyncResult", null),
        lastAutoBackupMs = prefs.getLong("lastBackupMs", 0),
        lastAutoBackupResult = prefs.getString("lastBackupResult", null),
    )

    fun update(change: (Settings) -> Settings) {
        val s = change(current)
        prefs.edit()
            .putBoolean("lock", s.lockEnabled)
            .putBoolean("secure", s.secureScreen)
            .putBoolean("bgSync", s.bgSyncEnabled)
            .putBoolean("bgSyncWifi", s.bgSyncWifiOnly)
            .putInt("bgSyncHours", s.bgSyncIntervalHours)
            .putBoolean("autoBackup", s.autoBackupEnabled)
            .putString("autoBackupUri", s.autoBackupTreeUri)
            .putInt("autoBackupDays", s.autoBackupIntervalDays)
            .putInt("autoBackupKeep", s.autoBackupKeep)
            .putBoolean("tor", s.torEnabled)
            .putInt("torPort", s.torSocksPort)
            .putLong("lastSyncMs", s.lastBgSyncMs)
            .putString("lastSyncResult", s.lastBgSyncResult)
            .putLong("lastBackupMs", s.lastAutoBackupMs)
            .putString("lastBackupResult", s.lastAutoBackupResult)
            .apply()
        _flow.value = s
    }

    /** Für Worker in einem anderen Prozesszustand: Werte neu einlesen. */
    fun refresh() { _flow.value = read() }
}
