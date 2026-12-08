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
