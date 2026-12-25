package io.github.tux4us.miriquidicoin.desktop

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FakeWallet(var secret: String? = null, var available: Boolean = true) : WalletBackend {
    override fun load(): String? { check(available) { "KWallet aus" }; return secret }
    override fun store(secret: String) { check(available) { "KWallet aus" }; this.secret = secret }
}

class KeyVaultTest {
    @TempDir lateinit var dir: File
    private val ready = KeyVault.State.Ready

    @Test
    fun `Mit Brieftasche bleiben Geheimnisse nach Neustart lesbar und liegen nie im Klartext`() {
        val w = FakeWallet()
        val v = KeyVault(dir, w)
        assertEquals(ready, v.open())
        val pass = v.databasePassphrase("p1")
        v.putSecret("nextcloud_app_password", "geheim-123")
        val v2 = KeyVault(dir, w).also { assertEquals(ready, it.open()) }
        assertContentEquals(pass, v2.databasePassphrase("p1"))
        assertEquals("geheim-123", v2.getSecret("nextcloud_app_password"))
        v2.putSecret("nextcloud_app_password", null)
        assertNull(v2.getSecret("nextcloud_app_password"))
        for (f in dir.listFiles()!!) {
            assertFalse(f.readText().contains("geheim-123"))
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())), f.name)
        }
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.toPath())))
    }

    @Test
    fun `Fehlende oder falsche Brieftasche ueberschreibt nie den vorhandenen Tresor`() {
        val w = FakeWallet()
        val pass = KeyVault(dir, w).run { open(); databasePassphrase("p1") }
        val good = w.secret
        w.available = false
        assertIs<KeyVault.State.WalletUnavailable>(KeyVault(dir, w).open())
        w.available = true; w.secret = null
        assertIs<KeyVault.State.WalletUnavailable>(KeyVault(dir, w).open())
        assertNull(w.secret)
        w.secret = java.util.Base64.getEncoder().encodeToString(ByteArray(32))
        assertIs<KeyVault.State.WalletUnavailable>(KeyVault(dir, w).open())
        w.secret = good
        assertContentEquals(pass, KeyVault(dir, w).run { open(); databasePassphrase("p1") })
        // vault.properties verloren: ebenfalls nicht neu anlegen
        File(dir, "vault.properties").delete()
        assertIs<KeyVault.State.WalletUnavailable>(KeyVault(dir, w).open())
        assertEquals(good, w.secret)
    }

    @Test
    fun `Ohne Brieftasche schuetzt das App-Passwort den Schluessel`() {
        val w = FakeWallet(available = false)
        val v = KeyVault(dir, w)
        assertIs<KeyVault.State.NeedsNewPassword>(v.open())
        v.createWithPassword("erstes-pw".toCharArray())
        assertTrue(v.mandatory)
        val pass = v.databasePassphrase("p1")
        val v2 = KeyVault(dir, w)
        assertEquals(KeyVault.State.NeedsPassword, v2.open())
        assertThrows<IllegalStateException> { v2.getSecret("db_p1") }
        assertFalse(v2.unlock("falsch".toCharArray()))
        assertTrue(v2.unlock("erstes-pw".toCharArray()))
        assertContentEquals(pass, v2.databasePassphrase("p1"))
        assertThrows<IllegalArgumentException> { v2.setPassword(null) }
        v2.setPassword("zweites-pw".toCharArray())
        val v3 = KeyVault(dir, w).also { it.open() }
        assertFalse(v3.unlock("erstes-pw".toCharArray()))
        assertTrue(v3.unlock("zweites-pw".toCharArray()))
        assertContentEquals(pass, v3.databasePassphrase("p1"))
    }

    @Test
    fun `App-Sperre mit Brieftasche laesst sich setzen und entfernen`() {
        val v = KeyVault(dir, FakeWallet()).also { it.open() }
        v.setPassword("sperre-123".toCharArray())
        assertFalse(v.unlock("nein".toCharArray()))
        assertTrue(v.unlock("sperre-123".toCharArray()))
        v.setPassword(null)
        assertTrue(v.unlock("egal".toCharArray()))
    }

    @Test
    fun `Nur eine Instanz zur gleichen Zeit`() {
        val a = InstanceLock.tryAcquire(dir)!!
        assertNull(InstanceLock.tryAcquire(dir))
        a.close()
        InstanceLock.tryAcquire(dir)!!.close()
    }
}
