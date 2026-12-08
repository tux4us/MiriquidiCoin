package io.github.tux4us.miriquidicoin.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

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

        @Volatile private var libraryLoaded = false

        /**
         * Öffnet die verschlüsselte Datenbank eines Profils (eine Datei je Profil, eigener Schlüssel).
         * Wichtig für spätere Versionen: Jede Migration muss von JEDER älteren Version aus funktionieren,
         * weil Nutzer ohne Store Updates überspringen.
         */
        fun open(context: Context, profileId: String, passphrase: ByteArray): AppDatabase {
            if (!libraryLoaded) {
                System.loadLibrary("sqlcipher")
                libraryLoaded = true
            }
            val factory = SupportOpenHelperFactory(passphrase.copyOf())
            return Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, fileName(profileId))
                .openHelperFactory(factory)
                .build()
        }

        fun fileName(profileId: String) = "profile_$profileId.db"
    }
}
