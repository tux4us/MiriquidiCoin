package io.github.tux4us.miriquidicoin.core.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable
data class BackupManifest(
    val format: String = "miriquidicoin-backup",
    val formatVersion: Int = 1,
    val schemaVersion: Int,
    val appVersion: String,
    val profileName: String,
    val createdAtEpochMs: Long,
    /** Dateiname → SHA-256 (hex). */
    val files: Map<String, String>,
)

/**
 * Inhalt eines Backups vor der Verschlüsselung: ZIP mit einer JSON-Datei je Tabelle plus manifest.json.
 * Gesichert werden Rohdaten und normalisierte Ereignisse; Lots und Disposals werden nach dem Import neu berechnet.
 */
object BackupArchive {
    private val json = Json { prettyPrint = false; ignoreUnknownKeys = true }
    const val MANIFEST = "manifest.json"
    const val FILE_EXTENSION = "mqcbak"
    const val MIME_TYPE = "application/octet-stream"

    fun pack(files: Map<String, ByteArray>, schemaVersion: Int, appVersion: String, profileName: String, now: Long = System.currentTimeMillis()): ByteArray {
        require(MANIFEST !in files)
        val manifest = BackupManifest(
            schemaVersion = schemaVersion, appVersion = appVersion, profileName = profileName,
            createdAtEpochMs = now, files = files.mapValues { sha256(it.value) }.toSortedMap(),
        )
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zip ->
            fun put(name: String, data: ByteArray) {
                zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry()
            }
            put(MANIFEST, json.encodeToString(BackupManifest.serializer(), manifest).toByteArray())
            files.toSortedMap().forEach { (n, d) -> put(n, d) }
        }
        return bos.toByteArray()
    }

    data class Unpacked(val manifest: BackupManifest, val files: Map<String, ByteArray>)

    fun unpack(zipBytes: ByteArray): Unpacked {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                require(!e.name.contains("..") && !e.name.startsWith("/")) { "Ungültiger Eintrag ${e.name}" }
                entries[e.name] = zip.readBytes()
            }
        }
        val manifestBytes = entries.remove(MANIFEST) ?: error("manifest.json fehlt")
        val manifest = json.decodeFromString(BackupManifest.serializer(), manifestBytes.decodeToString())
        check(manifest.files.keys == entries.keys) { "Dateiliste passt nicht zum Manifest" }
        for ((name, hash) in manifest.files) check(sha256(entries.getValue(name)) == hash) { "Prüfsumme falsch: $name" }
        return Unpacked(manifest, entries)
    }

    fun sha256(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
}
