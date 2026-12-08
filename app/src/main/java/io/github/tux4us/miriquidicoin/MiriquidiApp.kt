package io.github.tux4us.miriquidicoin

import android.app.Application
import io.github.tux4us.miriquidicoin.data.backup.BackupManager
import io.github.tux4us.miriquidicoin.data.db.AppDatabase
import io.github.tux4us.miriquidicoin.data.profile.Profile
import io.github.tux4us.miriquidicoin.data.profile.ProfileStore
import io.github.tux4us.miriquidicoin.data.repo.TrackerRepository
import io.github.tux4us.miriquidicoin.data.security.KeyManager

class MiriquidiApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        io.github.tux4us.miriquidicoin.work.Scheduler.apply(this, container.settings.current)
    }
}

/** Einfache manuelle Abhängigkeitsverwaltung (Hilt kann später ergänzt werden). */
class AppContainer(private val app: Application) {
    val profiles = ProfileStore(app)
    val keys = KeyManager(app)
    val backup = BackupManager(app)
    val settings = io.github.tux4us.miriquidicoin.data.settings.AppSettings(app)
    /** Nextcloud-Synchronisation (Ende-zu-Ende-verschlüsselt, je Profil). */
    val cloud by lazy { io.github.tux4us.miriquidicoin.data.cloud.CloudSyncManager(app, this) }

    /** Einziger Weg ins Netz (Sync, Kurse). Mit Tor-Einstellung über den SOCKS-Proxy von Orbot. */
    val http: io.github.tux4us.miriquidicoin.core.net.Http
        get() {
            val s = settings.current
            return io.github.tux4us.miriquidicoin.core.net.UrlConnectionHttp(
                if (s.torEnabled) io.github.tux4us.miriquidicoin.core.net.torSocksProxy(s.torSocksPort) else null,
            )
        }

    /** Eigene DB-Instanz für Hintergrundarbeit (Worker), unabhängig von der geöffneten UI-Datenbank. Nach Gebrauch schließen. */
    fun openStandalone(profile: Profile): AppDatabase {
        val pass = keys.databasePassphrase(profile.id)
        return AppDatabase.open(app, profile.id, pass).also { pass.fill(0) }
    }

    private var openDb: AppDatabase? = null
    private var openProfileId: String? = null

    @Synchronized
    fun database(profile: Profile = profiles.current()): AppDatabase {
        if (openProfileId != profile.id || openDb == null) {
            openDb?.close()
            val pass = keys.databasePassphrase(profile.id)
            openDb = AppDatabase.open(app, profile.id, pass)
            pass.fill(0)
            openProfileId = profile.id
        }
        return openDb!!
    }

    /**
     * Profil endgültig löschen: Datenbankdatei, DB-Schlüssel, Coinbase-Schlüssel, Sync-Schlüssel und Checkpoint,
     * optional die Sync-Datei dieses Geräts auf der Nextcloud. Blockierend (Netz), im Hintergrund aufrufen.
     * @return Hinweis, falls die Nextcloud-Datei nicht gelöscht werden konnte
     */
    @Synchronized
    fun deleteProfile(profile: Profile, removeRemoteState: Boolean): String? {
        profiles.remove(profile.id) // wirft, wenn es das letzte Profil ist – dann bleibt alles unverändert
        if (openProfileId == profile.id) { openDb?.close(); openDb = null; openProfileId = null }
        val issue = cloud.forgetProfile(profile, removeRemoteState)
        app.deleteDatabase(AppDatabase.fileName(profile.id))
        keys.deletePassphrase(profile.id)
        keys.putSecret("coinbase_key_${profile.id}", null)
        keys.putSecret("coinbase_pem_${profile.id}", null)
        return issue
    }

    fun repository(): TrackerRepository = TrackerRepository(database().dao())

    val appVersion: String = BuildInfo.VERSION_NAME
}

object BuildInfo {
    // Bewusst ohne BuildConfig (in AGP 9 standardmäßig aus). Bei Release mit versionName abgleichen.
    const val VERSION_NAME = "0.2.0"
}
