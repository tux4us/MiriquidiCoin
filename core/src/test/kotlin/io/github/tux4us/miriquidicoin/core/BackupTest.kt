package io.github.tux4us.miriquidicoin.core

import io.github.tux4us.miriquidicoin.core.backup.BackupArchive
import io.github.tux4us.miriquidicoin.core.backup.BackupCrypto
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class BackupTest {
    private val fast = BackupCrypto.KdfParams(memoryKiB = 1024, iterations = 1, parallelism = 1)

    @Test
    fun `Backup Roundtrip mit Manifest und Pruefsummen`() {
        val files = mapOf("tx_event.json" to """[{"id":"a"}]""".toByteArray(), "account.json" to "[]".toByteArray())
        val zip = BackupArchive.pack(files, schemaVersion = 1, appVersion = "0.1.0", profileName = "Ich", now = 0)
        val enc = BackupCrypto.encrypt(zip, "geheim".toCharArray(), fast)
        val un = BackupArchive.unpack(BackupCrypto.decrypt(enc, "geheim".toCharArray()))
        assertEquals("Ich", un.manifest.profileName)
        assertContentEquals(files["tx_event.json"], un.files["tx_event.json"])
    }

    @Test
    fun `Falsches Passwort und manipulierte Datei werden erkannt`() {
        val enc = BackupCrypto.encrypt("hallo".toByteArray(), "richtig".toCharArray(), fast)
        assertThrows<BackupCrypto.WrongPasswordOrCorruptedException> { BackupCrypto.decrypt(enc, "falsch".toCharArray()) }
        val tampered = enc.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertThrows<BackupCrypto.WrongPasswordOrCorruptedException> { BackupCrypto.decrypt(tampered, "richtig".toCharArray()) }
        val headerTampered = enc.copyOf().also { it[20] = (it[20] + 1).toByte() } // Salt verändert
        assertThrows<BackupCrypto.WrongPasswordOrCorruptedException> { BackupCrypto.decrypt(headerTampered, "richtig".toCharArray()) }
    }
}
