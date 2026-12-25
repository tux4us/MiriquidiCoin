package io.github.tux4us.miriquidicoin.data.db

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        AccountEntity::class, TxEventEntity::class, TransferLinkEntity::class, PricePointEntity::class,
        RawRecordEntity::class, UserOverrideEntity::class, SettingEntity::class, SyncMetaEntity::class,
    ],
    version = AppDatabase.SCHEMA_VERSION,
    exportSchema = true,
    // 1 → 2: Tabelle sync_meta für die Nextcloud-Synchronisation (nur neue Tabelle, daher automatisch)
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): TrackerDao

    companion object {
        const val SCHEMA_VERSION = 2

        fun fileName(profileId: String) = "profile_$profileId.db"
    }
}

/**
 * Mehrere DAO-Aufrufe in einer Schreibtransaktion.
 *
 * Geöffnet wird die Datenbank je Plattform (Platform.openDatabase): Android mit SQLCipher über den OpenHelper,
 * Desktop mit SQLCipher über JDBC. Wichtig für spätere Versionen: Jede Migration muss von JEDER älteren Version aus
 * funktionieren, weil Nutzer ohne Store Updates überspringen. DAO-Funktionen müssen suspend sein (Vorgabe von Room auf dem Desktop).
 */
expect suspend fun AppDatabase.inTransaction(block: suspend () -> Unit)
