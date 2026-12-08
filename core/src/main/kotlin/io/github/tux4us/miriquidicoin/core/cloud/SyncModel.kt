package io.github.tux4us.miriquidicoin.core.cloud

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import java.security.MessageDigest
import java.util.Base64

/** Eine Zeile einer synchronisierten Tabelle, z. B. ("tx_event", "<id>"). */
data class RowRef(val table: String, val key: String)

/**
 * Version einer Zeile in einer Statusdatei.
 * @property v HLC-Stempel der letzten Änderung
 * @property d true = gelöscht (Tombstone, Inhalt fehlt)
 * @property j Zeileninhalt als JSON (nur wenn nicht gelöscht)
 */
@Serializable
data class SyncRow(val t: String, val k: String, val v: String, val d: Boolean = false, val j: JsonElement? = null) {
    val ref get() = RowRef(t, k)

    /** Gewinnt diese Version gegen [other]? Größerer Stempel gewinnt; bei Gleichstand gewinnt das Löschen, dann der Inhalt. */
    fun beats(other: SyncRow?): Boolean {
        if (other == null) return true
        val c = v.compareTo(other.v)
        if (c != 0) return c > 0
        if (d != other.d) return d
        return (j?.toString() ?: "") > (other.j?.toString() ?: "")
    }
}

/**
 * Inhalt einer Statusdatei `state-<deviceId>.mqcs` (vor Verschlüsselung).
 * Jedes Gerät schreibt nur seine eigene Datei; sie enthält den kompletten Stand des Profils, wie das Gerät ihn kennt,
 * inklusive Tombstones. Weil das Zusammenführen je Zeile nach [SyncRow.beats] erfolgt, ist es kommutativ, assoziativ und
 * idempotent: Egal in welcher Reihenfolge Geräte synchronisieren, am Ende haben alle denselben Stand.
 */
@Serializable
data class StateFile(
    val format: String = FORMAT,
    val formatVersion: Int = 1,
    val syncId: String,
    val deviceId: String,
    /** Datenbankschema des schreibenden Geräts. Neuere Schemata werden abgelehnt (App aktualisieren). */
    val schemaVersion: Int,
    val appVersion: String,
    val writtenAtMs: Long,
    val rows: List<SyncRow>,
) {
    companion object { const val FORMAT = "miriquidicoin-sync-state" }
}

/** Was ein Gerät lokal über eine Zeile weiß (Tabelle sync_meta). */
data class MetaEntry(val hlc: String, val deleted: Boolean, val hash: String)

/** Merge-Logik ohne Netz und Datenbank, vollständig testbar. */
object SyncMerge {
    /** Kurzer Fingerabdruck eines Zeileninhalts, um lokale Änderungen zu erkennen. */
    fun hash(json: JsonElement): String =
        Base64.getEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(json.toString().toByteArray()).copyOf(16),
        )

    data class LocalResult(
        /** Lokaler Stand als Zeilen (inklusive Tombstones). */
        val state: Map<RowRef, SyncRow>,
        /** Neue/geänderte Meta-Einträge für lokal erkannte Änderungen. */
        val metaUpdates: Map<RowRef, MetaEntry>,
    )

    /**
     * Vergleicht die aktuellen Zeilen mit dem gespeicherten Meta-Stand: Neue oder geänderte Zeilen bekommen einen neuen
     * Stempel, verschwundene einen Tombstone. So muss kein Schreibzugriff der App angepasst werden.
     */
    fun detectLocalChanges(current: Map<RowRef, JsonElement>, meta: Map<RowRef, MetaEntry>, clock: Hlc): LocalResult {
        meta.values.forEach { clock.observe(it.hlc) }
        val state = HashMap<RowRef, SyncRow>(current.size + meta.size)
        val updates = HashMap<RowRef, MetaEntry>()
        for ((ref, json) in current) {
            val h = hash(json)
            val m = meta[ref]
            val stamp = if (m == null || m.deleted || m.hash != h) clock.next().also { updates[ref] = MetaEntry(it, false, h) } else m.hlc
            state[ref] = SyncRow(ref.table, ref.key, stamp, false, json)
        }
        for ((ref, m) in meta) {
            if (ref in current) continue
            val stamp = if (!m.deleted) clock.next().also { updates[ref] = MetaEntry(it, true, "") } else m.hlc
            state[ref] = SyncRow(ref.table, ref.key, stamp, true, null)
        }
        return LocalResult(state, updates)
    }

    /** Führt fremde Zeilen in [state] ein (verändert [state]) und liefert die Zeilen, die lokal übernommen werden müssen. */
    fun mergeInto(state: MutableMap<RowRef, SyncRow>, remote: List<SyncRow>, clock: Hlc): List<SyncRow> {
        val winners = LinkedHashMap<RowRef, SyncRow>()
        for (r in remote) {
            if (!Hlc.isValid(r.v) || (!r.d && r.j == null)) continue
            clock.observe(r.v)
            val ref = r.ref
            if (r.beats(state[ref])) {
                state[ref] = r
                winners[ref] = r
            }
        }
        return winners.values.toList()
    }
}
