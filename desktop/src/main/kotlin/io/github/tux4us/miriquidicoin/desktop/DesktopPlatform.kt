package io.github.tux4us.miriquidicoin.desktop

import io.github.tux4us.miriquidicoin.data.db.AppDatabase
import io.github.tux4us.miriquidicoin.data.db.openDesktopDatabase
import io.github.tux4us.miriquidicoin.platform.BackupFolder
import io.github.tux4us.miriquidicoin.platform.FileRef
import io.github.tux4us.miriquidicoin.platform.JobScheduler
import io.github.tux4us.miriquidicoin.platform.KeyValueStore
import io.github.tux4us.miriquidicoin.platform.Platform
import java.io.File
import java.io.OutputStream

class DesktopPlatform(private val dir: File, val vault: KeyVault, override val scheduler: JobScheduler) : Platform {
    private val stores = mutableMapOf<String, PropertiesStore>()

    override val secrets get() = vault
    override val lock get() = vault

    override fun prefs(name: String): KeyValueStore =
        synchronized(stores) { stores.getOrPut(name) { PropertiesStore(File(privateDir(dir), "$name.properties")) } }

    private fun databaseFile(profileId: String) = File(privateDir(dir), AppDatabase.fileName(profileId))
    override fun openDatabase(profileId: String, passphrase: ByteArray) = openDesktopDatabase(databaseFile(profileId), passphrase)
    override fun deleteDatabase(profileId: String) {
        val f = databaseFile(profileId)
        for (suffix in listOf("", "-wal", "-shm", "-journal", ".lck")) File(f.path + suffix).delete()
    }

    override fun read(file: FileRef): ByteArray = File(file.value).readBytes()
    override fun write(file: FileRef, block: (OutputStream) -> Unit) = File(file.value).outputStream().buffered().use(block)
    override fun keepFolderAccess(folder: FileRef) = check(File(folder.value).canWrite()) { "Ordner ist nicht beschreibbar" }

    override fun backupFolder(folder: FileRef): BackupFolder? {
        val d = File(folder.value).takeIf { it.isDirectory && it.canWrite() } ?: return null
        return object : BackupFolder {
            override fun create(fileName: String) = FileRef(File(d, fileName).path)
            override fun list() = d.listFiles().orEmpty().filter { it.isFile }.map { f -> BackupFolder.Entry(f.name, f.lastModified()) { f.delete() } }
        }
    }

    override fun folderLabel(folder: FileRef) = folder.value.replaceFirst(System.getProperty("user.home"), "~")

    /** Eine neue Installation hat noch keine gemerkte Version, ein Update schon: Das unterscheidet SupportPrompt selbst. */
    override fun isFirstInstall() = true
}
