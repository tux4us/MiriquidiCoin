package io.github.tux4us.miriquidicoin.platform

import io.github.tux4us.miriquidicoin.data.db.AppDatabase
import io.github.tux4us.miriquidicoin.data.settings.Settings
import java.io.OutputStream

/*
 * Alles, was Android und der Desktop unterschiedlich lösen. Der übrige Code (Oberfläche, Datenbankzugriffe,
 * Repository, Nextcloud-Sync, Backup) kennt nur diese Schnittstellen und ist auf beiden Systemen identisch.
 * Umsetzung: AndroidPlatform in :app, DesktopPlatform in :desktop.
 */

/** Verweis auf eine Datei oder einen Ordner: Android = content://-URI, Desktop = Pfad. */
@JvmInline
value class FileRef(val value: String)

/** Einfacher Schlüssel-Wert-Speicher für Einstellungen (Android: SharedPreferences, Desktop: Datei). */
interface KeyValueStore {
    fun contains(key: String): Boolean
    fun getString(key: String, default: String?): String?
    fun getBoolean(key: String, default: Boolean): Boolean
    fun getInt(key: String, default: Int): Int
    fun getLong(key: String, default: Long): Long
    fun edit(): Editor

    interface Editor {
        fun putString(key: String, value: String?): Editor
        fun putBoolean(key: String, value: Boolean): Editor
        fun putInt(key: String, value: Int): Editor
        fun putLong(key: String, value: Long): Editor
        fun remove(key: String): Editor
        fun apply()
    }
}

/** Geheimnisse, verschlüsselt mit einem Schlüssel aus dem Android Keystore bzw. aus KWallet/App-Passwort. Nie im Backup, nie im Sync. */
interface SecretStore {
    fun databasePassphrase(profileId: String): ByteArray
    fun deletePassphrase(profileId: String)
    fun putSecret(name: String, value: String?)
    fun getSecret(name: String): String?
}

/** Vom Nutzer gewählter Ordner für automatische Backups. */
interface BackupFolder {
    class Entry(val name: String, val lastModifiedMs: Long, val delete: () -> Unit)

    fun create(fileName: String): FileRef
    fun list(): List<Entry>
}

interface JobScheduler {
    /** Periodische Aufgaben entsprechend den Einstellungen planen oder entfernen. */
    fun apply(settings: Settings)
    fun syncNow()
    fun backupNow()
    fun cloudSyncNow()
}

/** Sperre der Oberfläche. Android: Biometrie/Geräte-PIN, Desktop: App-Passwort. */
interface UiLock {
    /** Grund, warum die Sperre nicht eingeschaltet werden kann, oder null. */
    fun unavailableReason(): String?
    /** true = beim Einschalten muss ein App-Passwort festgelegt werden. */
    val needsPassword: Boolean
    /** true = Sperre lässt sich nicht ausschalten (Desktop ohne KWallet: das Passwort schützt den Datenbankschlüssel). */
    val mandatory: Boolean
    /** App-Passwort setzen (null = entfernen). Rechnet Argon2, daher im Hintergrund aufrufen. */
    fun setPassword(password: CharArray?)
}

interface Platform {
    val secrets: SecretStore
    val scheduler: JobScheduler
    val lock: UiLock
    fun prefs(name: String): KeyValueStore
    fun openDatabase(profileId: String, passphrase: ByteArray): AppDatabase
    fun deleteDatabase(profileId: String)
    fun read(file: FileRef): ByteArray
    fun write(file: FileRef, block: (OutputStream) -> Unit)
    /** Dauerhaften Zugriff auf einen gewählten Ordner sichern (Android: persistente URI-Berechtigung). */
    fun keepFolderAccess(folder: FileRef)
    /** null = Ordner fehlt oder ist nicht beschreibbar. */
    fun backupFolder(folder: FileRef): BackupFolder?
    fun folderLabel(folder: FileRef): String
    /** true, wenn die App noch nie aktualisiert wurde (für den Hinweis nach Updates). */
    fun isFirstInstall(): Boolean
}
