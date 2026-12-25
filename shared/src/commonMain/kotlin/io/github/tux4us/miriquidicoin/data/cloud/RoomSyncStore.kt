package io.github.tux4us.miriquidicoin.data.cloud

import io.github.tux4us.miriquidicoin.core.cloud.LocalSyncStore
import io.github.tux4us.miriquidicoin.core.cloud.MetaEntry
import io.github.tux4us.miriquidicoin.core.cloud.RowRef
import io.github.tux4us.miriquidicoin.core.cloud.SyncMerge
import io.github.tux4us.miriquidicoin.core.cloud.SyncRow
import io.github.tux4us.miriquidicoin.data.db.AccountEntity
import io.github.tux4us.miriquidicoin.data.db.AppDatabase
import io.github.tux4us.miriquidicoin.data.db.PricePointEntity
import io.github.tux4us.miriquidicoin.data.db.RawRecordEntity
import io.github.tux4us.miriquidicoin.data.db.SettingEntity
import io.github.tux4us.miriquidicoin.data.db.SyncMetaEntity
import io.github.tux4us.miriquidicoin.data.db.TrackerDao
import io.github.tux4us.miriquidicoin.data.db.TransferLinkEntity
import io.github.tux4us.miriquidicoin.data.db.TxEventEntity
import io.github.tux4us.miriquidicoin.data.db.UserOverrideEntity
import io.github.tux4us.miriquidicoin.data.db.inTransaction
import io.github.tux4us.miriquidicoin.data.repo.TrackerRepository
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * Verbindet die Room-Datenbank eines Profils mit der Synchronisation aus :core.
 * Synchronisiert werden alle Tabellen, die auch im Backup stehen. Nicht synchronisiert: Geheimnisse (Coinbase-Schlüssel,
 * liegen im SecretStore) und die Markierung "Beispieldaten".
 * Die Schnittstelle von :core ist blockierend, daher runBlocking: nur im Hintergrund-Thread aufrufen.
 */
class RoomSyncStore(private val db: AppDatabase) : LocalSyncStore {
    private val dao: TrackerDao = db.dao()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private inner class Table<T>(
        val name: String,
        val serializer: KSerializer<T>,
        val key: (T) -> String,
        val all: suspend () -> List<T>,
        val upsert: suspend (T) -> Unit,
        val delete: suspend (String) -> Unit,
        val include: (T) -> Boolean = { true },
        /** false = Zeile nicht übernehmen (z. B. Konflikt mit eindeutigem Index). */
        val canApply: suspend (T) -> Boolean = { true },
    ) {
        suspend fun rows(): Map<RowRef, JsonElement> =
            all().filter(include).associate { RowRef(name, key(it)) to json.encodeToJsonElement(serializer, it) }

        /** Übernimmt eine fremde Zeile und liefert den Fingerabdruck des gespeicherten Inhalts, oder null wenn übersprungen. */
        suspend fun apply(content: JsonElement): String? {
            val item = json.decodeFromJsonElement(serializer, content)
            if (!include(item) || !canApply(item)) return null
            upsert(item)
            return SyncMerge.hash(json.encodeToJsonElement(serializer, item))
        }
    }

    private val tables: Map<String, Table<*>> = listOf(
        Table("account", AccountEntity.serializer(), { it.id }, dao::accounts, dao::upsertAccountRow, dao::deleteAccount),
        Table(
            "tx_event", TxEventEntity.serializer(), { it.id }, dao::events, dao::upsertEventRow, dao::deleteEvent,
            canApply = { e -> e.externalId == null || dao.eventIdByExternalId(e.externalId).let { it == null || it == e.id } },
        ),
        Table(
            "transfer_link", TransferLinkEntity.serializer(), { linkKey(it.outEventId, it.inEventId) }, dao::links, dao::upsertLinkRow,
            { k -> val (o, i) = splitLinkKey(k); dao.deleteLink(o, i) },
        ),
        Table("price_point", PricePointEntity.serializer(), { it.date }, dao::prices, dao::upsertPriceRow, dao::deletePrice),
        Table("raw_record", RawRecordEntity.serializer(), { it.id }, dao::rawRecords, dao::upsertRawRow, dao::deleteRaw),
        Table("user_override", UserOverrideEntity.serializer(), { it.id }, dao::overrides, dao::upsertOverrideRow, dao::deleteOverride),
        Table(
            "setting", SettingEntity.serializer(), { it.key }, dao::settings, dao::upsertSettingRow, dao::deleteSetting,
            include = { it.key !in LOCAL_SETTINGS && !it.key.startsWith(TrackerRepository.KEY_ESPLORA_COUNTS_PREFIX) },
        ),
    ).associateBy { it.name }

    override fun currentRows(): Map<RowRef, JsonElement> =
        runBlocking { tables.values.flatMap { it.rows().entries }.associate { it.key to it.value } }

    override fun meta(): Map<RowRef, MetaEntry> =
        runBlocking { dao.syncMeta() }.filter { it.tbl in tables }.associate { RowRef(it.tbl, it.rowKey) to MetaEntry(it.hlc, it.deleted, it.hash) }

    override fun commit(localMeta: Map<RowRef, MetaEntry>, winners: List<SyncRow>): Set<RowRef> {
        val skipped = mutableSetOf<RowRef>()
        runBlocking { db.inTransaction {
            dao.upsertSyncMeta(localMeta.map { (r, m) -> SyncMetaEntity(r.table, r.key, m.hlc, m.deleted, m.hash) })
            val applied = mutableListOf<SyncMetaEntity>()
            for (w in winners) {
                val table = tables[w.t]
                if (table == null) { skipped += w.ref; continue } // unbekannte Tabelle (neuere App) – ignorieren
                if (w.d) {
                    table.delete(w.k)
                    applied += SyncMetaEntity(w.t, w.k, w.v, true, "")
                } else {
                    val hash = runCatching { table.apply(w.j!!) }.getOrNull()
                    if (hash == null) skipped += w.ref else applied += SyncMetaEntity(w.t, w.k, w.v, false, hash)
                }
            }
            dao.upsertSyncMeta(applied)
        } }
        return skipped
    }

    /** Nach dem Einspielen eines Backups: Meta-Stand verwerfen, damit nichts als "gelöscht" an andere Geräte geht. */
    fun resetMeta() = runBlocking { dao.clearSyncMeta() }

    companion object {
        /** Gerätelokale Einträge der Tabelle setting, die nie synchronisiert werden. */
        val LOCAL_SETTINGS = setOf(TrackerRepository.KEY_SAMPLE)
        private const val SEP = '\n'
        fun linkKey(outId: String, inId: String) = "$outId$SEP$inId"
        fun splitLinkKey(k: String): Pair<String, String> = k.substringBefore(SEP) to k.substringAfter(SEP)
    }
}
