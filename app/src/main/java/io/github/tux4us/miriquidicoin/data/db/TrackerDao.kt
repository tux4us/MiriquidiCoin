package io.github.tux4us.miriquidicoin.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert

@Dao
abstract class TrackerDao {
    @Query("SELECT * FROM account ORDER BY label") abstract suspend fun accounts(): List<AccountEntity>
    @Query("SELECT * FROM tx_event ORDER BY timestampMs") abstract suspend fun events(): List<TxEventEntity>
    @Query("SELECT * FROM transfer_link") abstract suspend fun links(): List<TransferLinkEntity>
    @Query("SELECT * FROM price_point ORDER BY date") abstract suspend fun prices(): List<PricePointEntity>
    @Query("SELECT * FROM raw_record") abstract suspend fun rawRecords(): List<RawRecordEntity>
    @Query("SELECT * FROM user_override") abstract suspend fun overrides(): List<UserOverrideEntity>
    @Query("SELECT * FROM setting") abstract suspend fun settings(): List<SettingEntity>
    @Query("SELECT value FROM setting WHERE `key` = :key") abstract suspend fun setting(key: String): String?
    @Query("SELECT COUNT(*) FROM account") abstract suspend fun accountCount(): Int

    @Upsert abstract suspend fun upsertAccounts(items: List<AccountEntity>)
    @Upsert abstract suspend fun upsertPrices(items: List<PricePointEntity>)
    @Upsert abstract suspend fun upsertSettings(items: List<SettingEntity>)
    @Upsert abstract suspend fun upsertLinks(items: List<TransferLinkEntity>)

    /** IGNORE: Duplikate (gleiche id/externalId) werden beim erneuten Import übersprungen. */
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun insertEvents(items: List<TxEventEntity>): List<Long>
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun insertRaw(items: List<RawRecordEntity>)
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun insertOverrides(items: List<UserOverrideEntity>)
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun insertLinks(items: List<TransferLinkEntity>)
    /** Für Quellen, deren Daten maßgeblich sind (Coinbase-API, Pocket-Export): Korrekturen am Format greifen beim nächsten Abgleich. */
    @Upsert abstract suspend fun upsertEvents(items: List<TxEventEntity>)

    /** Offene, unbestätigte Vorschläge und automatische Treffer (werden neu berechnet). Bestätigte, TxID-sichere und abgelehnte bleiben. */
    @Query("DELETE FROM transfer_link WHERE confirmedByUser = 0 AND confidence >= 0 AND confidence < 1.0") abstract suspend fun deleteOpenLinks()
    @Query("DELETE FROM transfer_link WHERE outEventId IN (:ids) OR inEventId IN (:ids)") abstract suspend fun deleteLinksOfEvents(ids: List<String>)
    @Query("DELETE FROM tx_event WHERE id IN (:ids)") abstract suspend fun deleteEventsByIds(ids: List<String>)
    @Query("DELETE FROM raw_record WHERE id IN (:ids)") abstract suspend fun deleteRawByIds(ids: List<String>)

    @Query("DELETE FROM user_override WHERE eventId = :eventId AND field = :field") abstract suspend fun deleteOverrides(eventId: String, field: String)
    @Query("DELETE FROM account") abstract suspend fun clearAccounts()
    @Query("DELETE FROM tx_event") abstract suspend fun clearEvents()
    @Query("DELETE FROM transfer_link") abstract suspend fun clearLinks()
    @Query("DELETE FROM price_point") abstract suspend fun clearPrices()
    @Query("DELETE FROM raw_record") abstract suspend fun clearRaw()
    @Query("DELETE FROM user_override") abstract suspend fun clearOverrides()
    @Query("DELETE FROM setting") abstract suspend fun clearSettings()

    @Transaction
    open suspend fun replaceAll(snapshot: DbSnapshot) {
        clearAccounts(); clearEvents(); clearLinks(); clearPrices(); clearRaw(); clearOverrides(); clearSettings()
        mergeAll(snapshot)
    }

    @Transaction
    open suspend fun mergeAll(snapshot: DbSnapshot) {
        upsertAccounts(snapshot.accounts)
        insertEvents(snapshot.events)
        insertLinks(snapshot.links)
        upsertPrices(snapshot.prices)
        insertRaw(snapshot.rawRecords)
        insertOverrides(snapshot.overrides)
        upsertSettings(snapshot.settings)
    }

    // ---- Quelle löschen ----
    @Query("DELETE FROM transfer_link WHERE outEventId IN (SELECT id FROM tx_event WHERE accountId = :accountId) OR inEventId IN (SELECT id FROM tx_event WHERE accountId = :accountId)")
    abstract suspend fun deleteLinksOfAccount(accountId: String)
    @Query("DELETE FROM user_override WHERE eventId IN (SELECT id FROM tx_event WHERE accountId = :accountId)") abstract suspend fun deleteOverridesOfAccount(accountId: String)
    @Query("DELETE FROM tx_event WHERE accountId = :accountId") abstract suspend fun deleteEventsOfAccount(accountId: String): Int
    @Query("DELETE FROM raw_record WHERE accountId = :accountId") abstract suspend fun deleteRawOfAccount(accountId: String)
    @Query("DELETE FROM setting WHERE `key` = :key") abstract suspend fun deleteSettingByKey(key: String)
    @Query("DELETE FROM account WHERE id = :accountId") abstract suspend fun deleteAccountRow(accountId: String)

    /** Löscht eine Quelle mit allen Transaktionen, Rohdaten, Korrekturen und Transfer-Verknüpfungen. @return Anzahl gelöschter Transaktionen */
    @Transaction
    open suspend fun deleteAccountCascade(accountId: String): Int {
        deleteLinksOfAccount(accountId)
        deleteOverridesOfAccount(accountId)
        val n = deleteEventsOfAccount(accountId)
        deleteRawOfAccount(accountId)
        deleteAccountRow(accountId)
        return n
    }

    // ---- Nextcloud-Synchronisation (blockierend, nur im Hintergrund-Thread aufrufen) ----

    @Query("SELECT * FROM account") abstract fun accountsBlocking(): List<AccountEntity>
    @Query("SELECT * FROM tx_event") abstract fun eventsBlocking(): List<TxEventEntity>
    @Query("SELECT * FROM transfer_link") abstract fun linksBlocking(): List<TransferLinkEntity>
    @Query("SELECT * FROM price_point") abstract fun pricesBlocking(): List<PricePointEntity>
    @Query("SELECT * FROM raw_record") abstract fun rawRecordsBlocking(): List<RawRecordEntity>
    @Query("SELECT * FROM user_override") abstract fun overridesBlocking(): List<UserOverrideEntity>
    @Query("SELECT * FROM setting") abstract fun settingsBlocking(): List<SettingEntity>
    @Query("SELECT * FROM sync_meta") abstract fun syncMeta(): List<SyncMetaEntity>
    @Query("SELECT id FROM tx_event WHERE externalId = :externalId") abstract fun eventIdByExternalId(externalId: String): String?

    @Upsert abstract fun upsertSyncMeta(items: List<SyncMetaEntity>)
    @Query("DELETE FROM sync_meta") abstract fun clearSyncMeta()
    @Upsert abstract fun upsertAccountBlocking(item: AccountEntity)
    @Upsert abstract fun upsertEventBlocking(item: TxEventEntity)
    @Upsert abstract fun upsertLinkBlocking(item: TransferLinkEntity)
    @Upsert abstract fun upsertPriceBlocking(item: PricePointEntity)
    @Upsert abstract fun upsertRawBlocking(item: RawRecordEntity)
    @Upsert abstract fun upsertOverrideBlocking(item: UserOverrideEntity)
    @Upsert abstract fun upsertSettingBlocking(item: SettingEntity)
    @Query("DELETE FROM account WHERE id = :id") abstract fun deleteAccount(id: String)
    @Query("DELETE FROM tx_event WHERE id = :id") abstract fun deleteEvent(id: String)
    @Query("DELETE FROM transfer_link WHERE outEventId = :outId AND inEventId = :inId") abstract fun deleteLink(outId: String, inId: String)
    @Query("DELETE FROM price_point WHERE date = :date") abstract fun deletePrice(date: String)
    @Query("DELETE FROM raw_record WHERE id = :id") abstract fun deleteRaw(id: String)
    @Query("DELETE FROM user_override WHERE id = :id") abstract fun deleteOverride(id: String)
    @Query("DELETE FROM setting WHERE `key` = :key") abstract fun deleteSetting(key: String)

    open suspend fun snapshot() = DbSnapshot(accounts(), events(), links(), prices(), rawRecords(), overrides(), settings())
}

/** Alle sicherungsrelevanten Tabellen eines Profils. */
data class DbSnapshot(
    val accounts: List<AccountEntity>,
    val events: List<TxEventEntity>,
    val links: List<TransferLinkEntity>,
    val prices: List<PricePointEntity>,
    val rawRecords: List<RawRecordEntity>,
    val overrides: List<UserOverrideEntity>,
    val settings: List<SettingEntity>,
)
