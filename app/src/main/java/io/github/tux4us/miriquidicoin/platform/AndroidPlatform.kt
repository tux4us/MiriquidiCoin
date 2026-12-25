package io.github.tux4us.miriquidicoin.platform

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.room.Room
import io.github.tux4us.miriquidicoin.core.backup.BackupArchive
import io.github.tux4us.miriquidicoin.data.db.AppDatabase
import io.github.tux4us.miriquidicoin.data.security.KeyManager
import io.github.tux4us.miriquidicoin.data.settings.Settings
import io.github.tux4us.miriquidicoin.ownPackageInfo
import io.github.tux4us.miriquidicoin.security.AppLock
import io.github.tux4us.miriquidicoin.work.Scheduler
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.OutputStream

class AndroidPlatform(private val app: Context) : Platform {
    override val secrets: SecretStore = KeyManager(app)

    override val scheduler = object : JobScheduler {
        override fun apply(settings: Settings) = Scheduler.apply(app, settings)
        override fun syncNow() { Scheduler.syncNow(app) }
        override fun backupNow() { Scheduler.backupNow(app) }
        override fun cloudSyncNow() { Scheduler.cloudSyncNow(app) }
    }

    override val lock = object : UiLock {
        override fun unavailableReason() = if (AppLock.isAvailable(app)) null else "Keine Displaysperre/Biometrie am Gerät eingerichtet"
        override val needsPassword = false
        override val mandatory = false
        override fun setPassword(password: CharArray?) = Unit
    }

    override fun prefs(name: String): KeyValueStore = SharedPrefsStore(app.getSharedPreferences(name, Context.MODE_PRIVATE))

    /** Verschlüsselte Datenbank eines Profils (eine Datei je Profil, eigener Schlüssel). */
    override fun openDatabase(profileId: String, passphrase: ByteArray): AppDatabase {
        sqlcipherLibrary
        return Room.databaseBuilder(app, AppDatabase::class.java, AppDatabase.fileName(profileId))
            .openHelperFactory(SupportOpenHelperFactory(passphrase.copyOf()))
            .build()
    }

    override fun deleteDatabase(profileId: String) { app.deleteDatabase(AppDatabase.fileName(profileId)) }

    override fun read(file: FileRef): ByteArray =
        app.contentResolver.openInputStream(Uri.parse(file.value))?.use { it.readBytes() } ?: error("Datei konnte nicht gelesen werden")

    override fun write(file: FileRef, block: (OutputStream) -> Unit) {
        app.contentResolver.openOutputStream(Uri.parse(file.value), "wt")?.use(block) ?: error("Zieldatei konnte nicht geöffnet werden")
    }

    override fun keepFolderAccess(folder: FileRef) = app.contentResolver.takePersistableUriPermission(
        Uri.parse(folder.value), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
    )

    override fun backupFolder(folder: FileRef): BackupFolder? {
        val tree = DocumentFile.fromTreeUri(app, Uri.parse(folder.value))?.takeIf { it.canWrite() } ?: return null
        return object : BackupFolder {
            override fun create(fileName: String) =
                FileRef((tree.createFile(BackupArchive.MIME_TYPE, fileName) ?: error("Datei konnte nicht angelegt werden")).uri.toString())
            override fun list() = tree.listFiles().map { f -> BackupFolder.Entry(f.name.orEmpty(), f.lastModified()) { f.delete() } }
        }
    }

    override fun folderLabel(folder: FileRef) = Uri.decode(folder.value).substringAfterLast(':').ifBlank { "gewählt" }

    override fun isFirstInstall() = app.ownPackageInfo().let { it.firstInstallTime == it.lastUpdateTime }

    private companion object {
        val sqlcipherLibrary by lazy { System.loadLibrary("sqlcipher") }
    }
}

private class SharedPrefsStore(private val p: SharedPreferences) : KeyValueStore {
    override fun contains(key: String) = p.contains(key)
    override fun getString(key: String, default: String?) = p.getString(key, default)
    override fun getBoolean(key: String, default: Boolean) = p.getBoolean(key, default)
    override fun getInt(key: String, default: Int) = p.getInt(key, default)
    override fun getLong(key: String, default: Long) = p.getLong(key, default)
    override fun edit() = object : KeyValueStore.Editor {
        private val e = p.edit()
        override fun putString(key: String, value: String?) = also { e.putString(key, value) }
        override fun putBoolean(key: String, value: Boolean) = also { e.putBoolean(key, value) }
        override fun putInt(key: String, value: Int) = also { e.putInt(key, value) }
        override fun putLong(key: String, value: Long) = also { e.putLong(key, value) }
        override fun remove(key: String) = also { e.remove(key) }
        override fun apply() = e.apply()
    }
}
