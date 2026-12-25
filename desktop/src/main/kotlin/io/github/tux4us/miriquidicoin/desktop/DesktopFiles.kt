package io.github.tux4us.miriquidicoin.desktop

import io.github.tux4us.miriquidicoin.platform.KeyValueStore
import java.io.File
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFilePermissions
import java.util.Properties

/** Datenordner, nur für den eigenen Benutzer lesbar: ~/.local/share/miriquidicoin */
fun defaultDataDir(): File {
    val base = System.getenv("XDG_DATA_HOME")?.takeIf { it.startsWith("/") } ?: "${System.getProperty("user.home")}/.local/share"
    return File(base, "miriquidicoin")
}

fun privateDir(dir: File): File = dir.apply {
    mkdirs()
    Files.setPosixFilePermissions(toPath(), PosixFilePermissions.fromString("rwx------"))
}

/** Schreibt erst in eine Nachbardatei und benennt dann um, damit ein Absturz nie eine halbe Datei hinterlässt. */
fun writePrivate(file: File, bytes: ByteArray) {
    val tmp: Path = Files.createTempFile(file.parentFile.toPath(), ".${file.name}", null) // Rechte 600
    try {
        FileChannel.open(tmp, WRITE).use { ch ->
            val buf = java.nio.ByteBuffer.wrap(bytes)
            while (buf.hasRemaining()) ch.write(buf)
            ch.force(true)
        }
        Files.move(tmp, file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(tmp)
    }
}

class PropertiesStore(private val file: File) : KeyValueStore {
    private val values = Properties().apply { if (file.exists()) file.inputStream().use(::load) }

    @Synchronized override fun contains(key: String) = values.containsKey(key)
    @Synchronized override fun getString(key: String, default: String?): String? = values.getProperty(key) ?: default
    override fun getBoolean(key: String, default: Boolean) = getString(key, null)?.toBooleanStrictOrNull() ?: default
    override fun getInt(key: String, default: Int) = getString(key, null)?.toIntOrNull() ?: default
    override fun getLong(key: String, default: Long) = getString(key, null)?.toLongOrNull() ?: default

    override fun edit() = object : KeyValueStore.Editor {
        private val changes = LinkedHashMap<String, String?>()
        override fun putString(key: String, value: String?) = also { changes[key] = value }
        override fun putBoolean(key: String, value: Boolean) = putString(key, value.toString())
        override fun putInt(key: String, value: Int) = putString(key, value.toString())
        override fun putLong(key: String, value: Long) = putString(key, value.toString())
        override fun remove(key: String) = putString(key, null)
        override fun apply() = commit(changes)
    }

    @Synchronized
    private fun commit(changes: Map<String, String?>) {
        for ((k, v) in changes) if (v == null) values.remove(k) else values.setProperty(k, v)
        writePrivate(file, java.io.ByteArrayOutputStream().also { values.store(it, null) }.toByteArray())
    }
}

/**
 * Nur ein Programm darf gleichzeitig mit den Daten arbeiten: das Fenster oder der Hintergrundlauf.
 * Die Sperre verschwindet mit dem Prozess, auch nach einem Absturz.
 */
class InstanceLock private constructor(private val channel: FileChannel, private val lock: FileLock) : AutoCloseable {
    override fun close() { lock.release(); channel.close() }

    companion object {
        fun tryAcquire(dir: File): InstanceLock? {
            val ch = FileChannel.open(File(privateDir(dir), "app.lock").toPath(), CREATE, WRITE)
            val lock = runCatching { ch.tryLock() }.getOrNull()
            if (lock == null) { ch.close(); return null }
            return InstanceLock(ch, lock)
        }
    }
}
