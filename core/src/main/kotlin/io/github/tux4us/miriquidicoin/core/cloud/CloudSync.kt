package io.github.tux4us.miriquidicoin.core.cloud

import io.github.tux4us.miriquidicoin.core.backup.BackupCrypto
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import java.util.UUID

/**
 * Zugriff auf die lokale Datenbank eines Profils, aus Sicht der Synchronisation.
 * Die Implementierung in :app arbeitet mit Room; Tests verwenden eine In-Memory-Variante.
 */
interface LocalSyncStore {
    /** Alle synchronisierten Zeilen mit ihrem Inhalt als JSON (deterministisch serialisiert). */
    fun currentRows(): Map<RowRef, JsonElement>

    /** Gespeicherter Meta-Stand (Stempel, Tombstone, Inhalts-Fingerabdruck) je Zeile. */
    fun meta(): Map<RowRef, MetaEntry>

    /**
     * In EINER Transaktion: [localMeta] speichern, dann die fremden Gewinner-Zeilen übernehmen (einfügen/ersetzen bzw. löschen)
     * und ihren Meta-Eintrag mit dem Fingerabdruck des tatsächlich gespeicherten Inhalts setzen.
     * @return Zeilen, die nicht übernommen werden konnten (z. B. Konflikt mit eindeutigem Index), werden nicht weitergegeben.
     */
    fun commit(localMeta: Map<RowRef, MetaEntry>, winners: List<SyncRow>): Set<RowRef>
}

/** Was sich das Gerät je Profil zwischen zwei Syncs merkt (lokal, nicht synchronisiert). */
@Serializable
data class SyncCheckpoint(
    /** Dateiname → zuletzt verarbeitetes ETag. Unveränderte Dateien werden nicht erneut geladen. */
    val seenEtags: Map<String, String> = emptyMap(),
    /** Größter Stempel, der schon in der eigenen Statusdatei hochgeladen ist. */
    val uploadedMaxHlc: String = "",
    val lastSyncMs: Long = 0,
    /** Erster Sync nach dem Verbinden steht noch aus: Fremde Daten haben dann Vorrang vor gleichen lokalen Zeilen. */
    val initialPending: Boolean = false,
)

data class SyncReport(
    val checkpoint: SyncCheckpoint,
    val localChanges: Int,
    val received: Int,
    val uploaded: Boolean,
    val devicesSeen: Int,
    val issues: List<String>,
) {
    fun summary() = buildString {
        append("$localChanges lokal geändert, $received übernommen")
        append(if (uploaded) ", hochgeladen" else ", nichts hochzuladen")
        if (devicesSeen > 0) append(", $devicesSeen weitere Geräte")
        if (issues.isNotEmpty()) append(" · ${issues.size} Hinweise: ${issues.first()}")
    }
}

data class RemoteProfile(val syncId: String, val lastModifiedMs: Long?)

/**
 * Nextcloud-Synchronisation je Profil.
 *
 * Ordnerstruktur im Sync-Ordner (alles außer Ordnernamen verschlüsselt):
 * ```
 * <syncId>/vault.mqcv             Salz + KDF-Parameter + verschlüsselte Profilbeschreibung (Name der Person)
 * <syncId>/state-<deviceId>.mqcs  kompletter Stand des Profils aus Sicht eines Geräts (nur dieses Gerät schreibt sie)
 * ```
 * Weil jedes Gerät nur seine eigene Datei schreibt, gibt es auf der Nextcloud keine Schreibkonflikte. Gleichzeitige
 * Änderungen werden zeilenweise zusammengeführt (neuester Stempel gewinnt, Löschungen als Tombstones).
 *
 * "Ich" ist bewusst KEIN Teil davon: Welches Profil auf einem Gerät "Ich" ist, speichert nur das Gerät selbst.
 * Profil A heißt auf Gerät 1 "Ich" und auf Gerät 2 "Anna" – synchronisiert wird über die gemeinsame [VaultInfo.syncId].
 */
class CloudSync(
    private val dav: WebDav,
    private val deviceId: String,
    private val schemaVersion: Int,
    private val appVersion: String,
    private val now: () -> Long = System::currentTimeMillis,
    private val kdf: BackupCrypto.KdfParams = BackupCrypto.KdfParams(),
) {
    init { require(isValidId(deviceId)) { "Ungültige Geräte-ID" } }

    /** Legt ein neues Sync-Profil an. Liefert den geöffneten Tresor (Hauptschlüssel zum lokalen Speichern). */
    fun createProfile(displayName: String, password: CharArray, syncId: String = UUID.randomUUID().toString()): SyncCrypto.OpenedVault {
        require(isValidId(syncId))
        dav.mkdir(syncId)
        if (dav.get("$syncId/$VAULT") != null) error("Auf der Nextcloud gibt es dieses Profil schon")
        val (bytes, opened) = SyncCrypto.createVault(VaultInfo(syncId, displayName.trim(), now(), deviceId), password, kdf)
        dav.put("$syncId/$VAULT", bytes)
        return opened
    }

    /** Profile im Sync-Ordner. Namen sind verschlüsselt; sichtbar sind nur zufällige IDs. */
    fun findProfiles(): List<RemoteProfile> =
        (dav.list("") ?: emptyList()).filter { it.isDirectory && isValidId(it.name) }
            .filter { d -> dav.list(d.name)?.any { it.name == VAULT } == true }
            .map { RemoteProfile(it.name, it.lastModifiedMs) }

    /** Öffnet den Tresor eines Profils mit dem Sync-Passwort. */
    fun unlock(syncId: String, password: CharArray): SyncCrypto.OpenedVault {
        val bytes = dav.get("$syncId/$VAULT") ?: error("Profil nicht auf der Nextcloud gefunden")
        val opened = SyncCrypto.openVault(bytes, password)
        if (opened.info.syncId != syncId) throw SyncCrypto.CorruptedException("Tresor gehört zu einem anderen Profil")
        return opened
    }

    /** Ein Sync-Durchgang: lokale Änderungen erkennen, fremde Stände laden und zusammenführen, eigenen Stand hochladen. */
    fun sync(syncId: String, masterKey: ByteArray, store: LocalSyncStore, checkpoint: SyncCheckpoint): SyncReport {
        val entries = dav.list(syncId) ?: error("Profil-Ordner fehlt auf der Nextcloud (gelöscht oder anderer Ordner eingestellt?)")
        if (entries.none { it.name == VAULT }) error("Profil auf der Nextcloud ist unvollständig ($VAULT fehlt)")
        val clock = Hlc(deviceId, now)
        val issues = mutableListOf<String>()

        // 1. Lokale Änderungen seit dem letzten Sync erkennen
        val meta = store.meta()
        val local = if (checkpoint.initialPending && meta.isEmpty()) {
            // Erstes Verbinden eines vorhandenen lokalen Profils: lokale Zeilen bekommen sehr alte Stempel,
            // damit bei gleichen Zeilen der Stand von der Nextcloud gewinnt und nur zusätzliche Zeilen dazukommen.
            SyncMerge.detectLocalChanges(store.currentRows(), meta, Hlc(deviceId) { 0L })
        } else {
            SyncMerge.detectLocalChanges(store.currentRows(), meta, clock)
        }
        local.state.values.forEach { clock.observe(it.v) }
        val state = local.state.toMutableMap()

        // 2. Fremde Statusdateien laden und zusammenführen
        val touched = LinkedHashSet<RowRef>()
        val seen = HashMap<String, String>()
        var devices = 0
        val ownName = stateName(deviceId)
        for (e in entries) {
            val dev = deviceOf(e.name) ?: continue
            if (e.name == ownName) continue
            devices++
            if (e.etag != null && checkpoint.seenEtags[e.name] == e.etag) { seen[e.name] = e.etag; continue }
            try {
                val bytes = dav.get("$syncId/${e.name}") ?: continue
                val remote = SyncCrypto.decryptState(bytes, masterKey, syncId, dev)
                if (remote.schemaVersion > schemaVersion) {
                    issues += "Gerät ${dev.take(8)} nutzt eine neuere App-Version (${remote.appVersion}). Bitte App aktualisieren."
                    continue
                }
                SyncMerge.mergeInto(state, remote.rows, clock).forEach { touched += it.ref }
                if (e.etag != null) seen[e.name] = e.etag
            } catch (ex: Exception) {
                issues += "Gerät ${dev.take(8)}: ${ex.message}"
            }
        }
        val winners = touched.mapNotNull { ref -> state[ref]?.takeIf { it !== local.state[ref] } }

        // 3. Lokal übernehmen (eine Transaktion)
        val skipped = store.commit(local.metaUpdates, winners)
        if (skipped.isNotEmpty()) issues += "${skipped.size} Zeilen konnten nicht übernommen werden (doppelte externe ID)"

        // 4. Eigenen Stand hochladen, wenn es etwas Neues gibt
        val rows = state.values.filter { it.ref !in skipped }.sortedWith(compareBy({ it.t }, { it.k }))
        val maxHlc = rows.maxOfOrNull { it.v } ?: ""
        val ownMissing = entries.none { it.name == ownName }
        val upload = ownMissing || maxHlc > checkpoint.uploadedMaxHlc || winners.isNotEmpty() || checkpoint.initialPending
        if (upload) {
            val file = StateFile(syncId = syncId, deviceId = deviceId, schemaVersion = schemaVersion, appVersion = appVersion, writtenAtMs = now(), rows = rows)
            dav.put("$syncId/$ownName", SyncCrypto.encryptState(file, masterKey))
        }

        return SyncReport(
            checkpoint = SyncCheckpoint(seen, if (upload) maxHlc else checkpoint.uploadedMaxHlc, now(), initialPending = false),
            localChanges = local.metaUpdates.size,
            received = winners.size,
            uploaded = upload,
            devicesSeen = devices,
            issues = issues,
        )
    }

    /** Entfernt die Statusdatei dieses Geräts (z. B. beim Trennen). Die Daten bleiben in den Dateien der anderen Geräte. */
    fun removeOwnState(syncId: String) = dav.delete("$syncId/${stateName(deviceId)}")

    companion object {
        const val VAULT = "vault.mqcv"
        private const val STATE_PREFIX = "state-"
        private const val STATE_SUFFIX = ".mqcs"
        private val ID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

        fun isValidId(s: String) = ID.matches(s)
        fun stateName(deviceId: String) = "$STATE_PREFIX$deviceId$STATE_SUFFIX"
        fun deviceOf(fileName: String): String? =
            fileName.takeIf { it.startsWith(STATE_PREFIX) && it.endsWith(STATE_SUFFIX) }
                ?.removePrefix(STATE_PREFIX)?.removeSuffix(STATE_SUFFIX)?.takeIf(::isValidId)
    }
}

/** Einfacher Speicher für Tests: Tabellen als Map, Inhalte als JSON. */
class InMemorySyncStore : LocalSyncStore {
    val rows = linkedMapOf<RowRef, JsonElement>()
    private val metaMap = linkedMapOf<RowRef, MetaEntry>()

    override fun currentRows() = rows.toMap()
    override fun meta() = metaMap.toMap()
    override fun commit(localMeta: Map<RowRef, MetaEntry>, winners: List<SyncRow>): Set<RowRef> {
        metaMap.putAll(localMeta)
        for (w in winners) {
            if (w.d) { rows.remove(w.ref); metaMap[w.ref] = MetaEntry(w.v, true, "") }
            else { rows[w.ref] = w.j!!; metaMap[w.ref] = MetaEntry(w.v, false, SyncMerge.hash(w.j)) }
        }
        return emptySet()
    }
}
