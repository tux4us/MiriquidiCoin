package io.github.tux4us.miriquidicoin.data.cloud

import io.github.tux4us.miriquidicoin.AppContainer
import io.github.tux4us.miriquidicoin.core.cloud.CloudSync
import io.github.tux4us.miriquidicoin.core.cloud.NextcloudConfig
import io.github.tux4us.miriquidicoin.core.cloud.NextcloudWebDav
import io.github.tux4us.miriquidicoin.core.cloud.SyncCheckpoint
import io.github.tux4us.miriquidicoin.core.cloud.SyncReport
import io.github.tux4us.miriquidicoin.core.net.torSocksProxy
import io.github.tux4us.miriquidicoin.data.db.AppDatabase
import io.github.tux4us.miriquidicoin.data.profile.Profile
import io.github.tux4us.miriquidicoin.data.repo.TrackerRepository
import io.github.tux4us.miriquidicoin.platform.Platform
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.util.Base64
import java.util.UUID

/** Ein Nextcloud-Profil, das sich mit dem eingegebenen Passwort öffnen ließ. */
data class DiscoveredProfile(val syncId: String, val displayName: String, val createdAtMs: Long)

/**
 * Nextcloud-Synchronisation der Profile. Alle Methoden blockieren (Netz, Argon2, Datenbank): nur im Hintergrund aufrufen.
 *
 * Gerätelokal (nie synchronisiert): Geräte-ID, Zugangsdaten, App-Passwort, Hauptschlüssel je Profil, Checkpoints
 * und welches Profil "Ich" ist.
 */
class CloudSyncManager(platform: Platform, private val c: AppContainer) {
    private val prefs = platform.prefs("mq_cloud")
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    /** Zufällige ID dieser Installation. Nextcloud sieht sie im Dateinamen; sie verrät nichts über Person oder Gerät. */
    val deviceId: String
        get() = prefs.getString(KEY_DEVICE, null) ?: UUID.randomUUID().toString().also { prefs.edit().putString(KEY_DEVICE, it).apply() }

    fun isConfigured(): Boolean = c.settings.current.cloudServer != null && c.keys.getSecret(SECRET_APP_PASSWORD) != null

    fun isConnected(profile: Profile) = profile.syncId != null && c.keys.getSecret(keyName(profile.id)) != null

    private fun config(): NextcloudConfig {
        val s = c.settings.current
        return NextcloudConfig(
            serverUrl = s.cloudServer ?: error("Nextcloud ist nicht eingerichtet"),
            loginName = s.cloudLogin ?: error("Nextcloud ist nicht eingerichtet"),
            appPassword = c.keys.getSecret(SECRET_APP_PASSWORD) ?: error("App-Passwort fehlt"),
            userId = s.cloudUserId ?: s.cloudLogin,
            folder = s.cloudFolder,
        )
    }

    private fun dav(cfg: NextcloudConfig = config()): NextcloudWebDav {
        val s = c.settings.current
        return NextcloudWebDav(cfg, if (s.torEnabled) torSocksProxy(s.torSocksPort) else null)
    }

    private fun engine() = CloudSync(dav(), deviceId, AppDatabase.SCHEMA_VERSION, c.appVersion)

    /** Prüft die Zugangsdaten, ermittelt die Benutzer-ID, legt den Ordner an und speichert alles. */
    fun configure(server: String, login: String, appPassword: String, folder: String): String {
        val url = server.trim().trimEnd('/').let { if (it.startsWith("http")) it else "https://$it" }
            .removeSuffix("/remote.php/webdav").removeSuffix("/index.php")
        val cleanFolder = folder.trim().trim('/').ifBlank { "MiriquidiCoin" }
        val probe = NextcloudConfig(url, login.trim(), appPassword.trim(), folder = cleanFolder)
        val userId = dav(probe).resolveUserId()
        val cfg = probe.copy(userId = userId)
        dav(cfg).mkdir("")
        c.keys.putSecret(SECRET_APP_PASSWORD, cfg.appPassword)
        c.settings.update { it.copy(cloudServer = cfg.serverUrl, cloudLogin = cfg.loginName, cloudUserId = userId, cloudFolder = cleanFolder) }
        return "Verbunden als $userId, Ordner „$cleanFolder“"
    }

    /** Zugangsdaten und alle Profilverbindungen auf diesem Gerät entfernen. Daten auf der Nextcloud bleiben. */
    fun forget() = synchronized(lock) {
        c.profiles.all().filter { it.syncId != null }.forEach { disconnectLocal(it) }
        c.keys.putSecret(SECRET_APP_PASSWORD, null)
        c.settings.update { it.copy(cloudServer = null, cloudLogin = null, cloudUserId = null, cloudAutoEnabled = false) }
    }

    /** Profil zum ersten Mal hochladen. [displayName] ist der Name der Person im Haushalt (nicht "Ich"). */
    fun enable(profile: Profile, displayName: String, password: CharArray): SyncReport = synchronized(lock) {
        check(profile.syncId == null) { "Profil ist schon verbunden" }
        check(!containsSampleData(profile)) { "Profil enthält Beispieldaten. Bitte ein neues Profil anlegen und dort synchronisieren." }
        val vault = engine().createProfile(displayName, password)
        try {
            c.keys.putSecret(keyName(profile.id), Base64.getEncoder().encodeToString(vault.masterKey))
            c.profiles.setSyncId(profile.id, vault.info.syncId)
            saveCheckpoint(profile.id, SyncCheckpoint())
        } finally {
            vault.masterKey.fill(0)
        }
        syncLocked(c.profiles.byId(profile.id)!!)
    }

    /** Profile auf der Nextcloud suchen, die sich mit [password] öffnen lassen und hier noch nicht verbunden sind. */
    fun discover(password: CharArray): Pair<List<DiscoveredProfile>, Int> {
        val known = c.profiles.all().mapNotNull { it.syncId }.toSet()
        val e = engine()
        val remote = e.findProfiles().filter { it.syncId !in known }
        val found = remote.mapNotNull { r ->
            runCatching { e.unlock(r.syncId, password) }.getOrNull()?.let { v ->
                v.masterKey.fill(0)
                DiscoveredProfile(r.syncId, v.info.displayName, v.info.createdAtMs)
            }
        }
        return found to remote.size
    }

    /**
     * Nextcloud-Profil auf diesem Gerät verbinden: als neues Profil ([targetProfileId] = null) oder mit einem vorhandenen
     * lokalen Profil zusammenführen (dann haben gleiche Zeilen von der Nextcloud Vorrang, zusätzliche lokale bleiben).
     */
    fun join(syncId: String, password: CharArray, targetProfileId: String?): Pair<Profile, SyncReport> = synchronized(lock) {
        val vault = engine().unlock(syncId, password)
        try {
            val profile = if (targetProfileId == null) {
                c.profiles.add(vault.info.displayName, syncId)
            } else {
                val t = c.profiles.byId(targetProfileId) ?: error("Profil nicht gefunden")
                check(t.syncId == null) { "Profil ist schon verbunden" }
                check(!containsSampleData(t)) { "Profil enthält Beispieldaten. Bitte als neues Profil verbinden." }
                c.profiles.setSyncId(t.id, syncId)
                c.profiles.byId(t.id)!!
            }
            c.keys.putSecret(keyName(profile.id), Base64.getEncoder().encodeToString(vault.masterKey))
            saveCheckpoint(profile.id, SyncCheckpoint(initialPending = targetProfileId != null))
            profile to syncLocked(profile)
        } finally {
            vault.masterKey.fill(0)
        }
    }

    /** Verbindung eines Profils auf diesem Gerät trennen. Lokale Daten und die Daten auf der Nextcloud bleiben erhalten. */
    fun disconnect(profile: Profile) = synchronized(lock) {
        runCatching { if (profile.syncId != null) engine().removeOwnState(profile.syncId) }
        disconnectLocal(profile)
    }

    /** Beim Löschen eines Profils: Sync-Schlüssel und Checkpoint entfernen, optional die eigene Datei auf der Nextcloud. */
    fun forgetProfile(profile: Profile, removeRemoteState: Boolean): String? = synchronized(lock) {
        var issue: String? = null
        if (removeRemoteState && profile.syncId != null && isConfigured()) {
            runCatching { engine().removeOwnState(profile.syncId) }.onFailure { issue = "Datei auf der Nextcloud nicht gelöscht: ${it.message}" }
        }
        c.keys.putSecret(keyName(profile.id), null)
        prefs.edit().remove(cpName(profile.id)).apply()
        issue
    }

    private fun disconnectLocal(profile: Profile) {
        c.keys.putSecret(keyName(profile.id), null)
        prefs.edit().remove(cpName(profile.id)).apply()
        c.profiles.setSyncId(profile.id, null)
        withDb(profile) { RoomSyncStore(it).resetMeta() }
    }

    fun sync(profile: Profile): SyncReport = synchronized(lock) { syncLocked(profile) }

    /** Alle verbundenen Profile synchronisieren. @return Protokollzeilen und ob ein Fehler auftrat. */
    fun syncAll(): Pair<List<String>, Boolean> = synchronized(lock) {
        val log = mutableListOf<String>()
        var failed = false
        for (p in c.profiles.all().filter(::isConnected)) {
            runCatching { syncLocked(p) }
                .onSuccess { log += "${p.name}: ${it.summary()}" }
                .onFailure { failed = true; log += "${p.name}: ${it.message}" }
        }
        log to failed
    }

    /** Nach dem Einspielen eines Backups in ein verbundenes Profil: nichts als "gelöscht" weitergeben, Nextcloud hat Vorrang. */
    fun resetAfterRestore(profile: Profile) {
        if (profile.syncId == null) return
        withDb(profile) { RoomSyncStore(it).resetMeta() }
        saveCheckpoint(profile.id, SyncCheckpoint(initialPending = true))
    }

    private fun syncLocked(profile: Profile): SyncReport {
        val syncId = profile.syncId ?: error("Profil ist nicht mit der Nextcloud verbunden")
        val key = c.keys.getSecret(keyName(profile.id))?.let { Base64.getDecoder().decode(it) } ?: error("Sync-Schlüssel fehlt. Profil bitte neu verbinden.")
        try {
            val report = withDb(profile) { db -> engine().sync(syncId, key, RoomSyncStore(db), loadCheckpoint(profile.id)) }
            saveCheckpoint(profile.id, report.checkpoint)
            return report
        } finally {
            key.fill(0)
        }
    }

    private fun containsSampleData(profile: Profile): Boolean =
        withDb(profile) { db -> runBlocking { db.dao().setting(TrackerRepository.KEY_SAMPLE) == "true" } }

    private fun <T> withDb(profile: Profile, block: (AppDatabase) -> T): T {
        val db = c.openStandalone(profile)
        try { return block(db) } finally { db.close() }
    }

    private fun loadCheckpoint(profileId: String): SyncCheckpoint =
        prefs.getString(cpName(profileId), null)?.let { runCatching { json.decodeFromString(SyncCheckpoint.serializer(), it) }.getOrNull() } ?: SyncCheckpoint()

    private fun saveCheckpoint(profileId: String, cp: SyncCheckpoint) =
        prefs.edit().putString(cpName(profileId), json.encodeToString(SyncCheckpoint.serializer(), cp)).apply()

    private fun keyName(profileId: String) = "sync_key_$profileId"
    private fun cpName(profileId: String) = "cp_$profileId"

    private companion object {
        const val KEY_DEVICE = "deviceId"
        const val SECRET_APP_PASSWORD = "nextcloud_app_password"
    }
}
