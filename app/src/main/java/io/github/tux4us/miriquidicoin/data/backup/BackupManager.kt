package io.github.tux4us.miriquidicoin.data.backup

import android.content.Context
import android.net.Uri
import io.github.tux4us.miriquidicoin.core.backup.BackupArchive
import io.github.tux4us.miriquidicoin.core.backup.BackupCrypto
import io.github.tux4us.miriquidicoin.data.db.AccountEntity
import io.github.tux4us.miriquidicoin.data.db.AppDatabase
import io.github.tux4us.miriquidicoin.data.db.DbSnapshot
import io.github.tux4us.miriquidicoin.data.db.PricePointEntity
import io.github.tux4us.miriquidicoin.data.db.RawRecordEntity
import io.github.tux4us.miriquidicoin.data.db.SettingEntity
import io.github.tux4us.miriquidicoin.data.db.TrackerDao
import io.github.tux4us.miriquidicoin.data.db.TransferLinkEntity
import io.github.tux4us.miriquidicoin.data.db.TxEventEntity
import io.github.tux4us.miriquidicoin.data.db.UserOverrideEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

enum class ImportMode { REPLACE, MERGE }

/**
 * Export/Import der passwortverschlüsselten Backup-Datei (.mqcbak) über das Storage Access Framework.
 * Der Nutzer wählt den Ort selbst, z. B. einen Ordner, den die Nextcloud-App synchronisiert.
 * Die App lädt nichts hoch; die Datei ist bereits verschlüsselt, Nextcloud sieht keine Inhalte.
 *
 * TODO Optional: automatisches Backup (WorkManager) in einen gewählten Ordner (persistente URI-Berechtigung).
 */
class BackupManager(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun <T> enc(s: KSerializer<T>, list: List<T>) = json.encodeToString(ListSerializer(s), list).toByteArray()
    private fun <T> dec(s: KSerializer<T>, files: Map<String, ByteArray>, name: String): List<T> =
        files[name]?.let { json.decodeFromString(ListSerializer(s), it.decodeToString()) } ?: emptyList()

    suspend fun export(dao: TrackerDao, profileName: String, appVersion: String, target: Uri, password: CharArray) =
        withContext(Dispatchers.Default) {
            val snap = dao.snapshot()
            val files = mapOf(
                "account.json" to enc(AccountEntity.serializer(), snap.accounts),
                "tx_event.json" to enc(TxEventEntity.serializer(), snap.events),
                "transfer_link.json" to enc(TransferLinkEntity.serializer(), snap.links),
                "price_point.json" to enc(PricePointEntity.serializer(), snap.prices),
                "raw_record.json" to enc(RawRecordEntity.serializer(), snap.rawRecords),
                "user_override.json" to enc(UserOverrideEntity.serializer(), snap.overrides),
                "setting.json" to enc(SettingEntity.serializer(), snap.settings),
            )
            val zip = BackupArchive.pack(files, AppDatabase.SCHEMA_VERSION, appVersion, profileName)
            val encrypted = BackupCrypto.encrypt(zip, password)
            withContext(Dispatchers.IO) {
                context.contentResolver.openOutputStream(target, "wt")?.use { it.write(encrypted) }
                    ?: error("Zieldatei konnte nicht geöffnet werden")
            }
        }

    /** @return Name des Profils aus dem Manifest. */
    suspend fun import(dao: TrackerDao, source: Uri, password: CharArray, mode: ImportMode): String =
        withContext(Dispatchers.Default) {
            val bytes = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(source)?.use { it.readBytes() } ?: error("Datei konnte nicht gelesen werden")
            }
            val unpacked = BackupArchive.unpack(BackupCrypto.decrypt(bytes, password))
            check(unpacked.manifest.schemaVersion <= AppDatabase.SCHEMA_VERSION) {
                "Backup stammt aus einer neueren App-Version (Schema ${unpacked.manifest.schemaVersion}). Bitte App aktualisieren."
            }
            // TODO Migrationen älterer Backup-Schemata, sobald SCHEMA_VERSION > 1
            val f = unpacked.files
            val snap = DbSnapshot(
                accounts = dec(AccountEntity.serializer(), f, "account.json"),
                events = dec(TxEventEntity.serializer(), f, "tx_event.json"),
                links = dec(TransferLinkEntity.serializer(), f, "transfer_link.json"),
                prices = dec(PricePointEntity.serializer(), f, "price_point.json"),
                rawRecords = dec(RawRecordEntity.serializer(), f, "raw_record.json"),
                overrides = dec(UserOverrideEntity.serializer(), f, "user_override.json"),
                settings = dec(SettingEntity.serializer(), f, "setting.json"),
            )
            when (mode) {
                ImportMode.REPLACE -> dao.replaceAll(snap)
                ImportMode.MERGE -> dao.mergeAll(snap)
            }
            unpacked.manifest.profileName
        }
}
