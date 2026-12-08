package io.github.tux4us.miriquidicoin.core

import io.github.tux4us.miriquidicoin.core.backup.BackupCrypto
import io.github.tux4us.miriquidicoin.core.cloud.CloudSync
import io.github.tux4us.miriquidicoin.core.cloud.Hlc
import io.github.tux4us.miriquidicoin.core.cloud.InMemorySyncStore
import io.github.tux4us.miriquidicoin.core.cloud.InMemoryWebDav
import io.github.tux4us.miriquidicoin.core.cloud.NextcloudWebDav
import io.github.tux4us.miriquidicoin.core.cloud.RowRef
import io.github.tux4us.miriquidicoin.core.cloud.StateFile
import io.github.tux4us.miriquidicoin.core.cloud.SyncCheckpoint
import io.github.tux4us.miriquidicoin.core.cloud.SyncCrypto
import io.github.tux4us.miriquidicoin.core.cloud.SyncMerge
import io.github.tux4us.miriquidicoin.core.cloud.SyncRow
import io.github.tux4us.miriquidicoin.core.cloud.VaultInfo
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CloudSyncTest {
    private val fast = BackupCrypto.KdfParams(memoryKiB = 1024, iterations = 1, parallelism = 1)
    private fun id() = UUID.randomUUID().toString()
    private fun row(v: String) = buildJsonObject { put("value", v) }
    private fun ev(id: String) = RowRef("tx_event", id)

    /** Simuliertes Gerät mit eigener Uhr und eigenen lokalen Datenbanken je Profil. */
    private inner class Device(val dav: InMemoryWebDav, var time: Long) {
        val deviceId = id()
        val sync = CloudSync(dav, deviceId, schemaVersion = 2, appVersion = "0.2.0", now = { time }, kdf = fast)
        val stores = mutableMapOf<String, InMemorySyncStore>()
        val checkpoints = mutableMapOf<String, SyncCheckpoint>()
        val keys = mutableMapOf<String, ByteArray>()
        /** Gerätelokal: welches Profil hier "Ich" ist. Wird nie synchronisiert. */
        var me: String? = null

        fun create(name: String, pw: String): String {
            val v = sync.createProfile(name, pw.toCharArray())
            keys[v.info.syncId] = v.masterKey; stores[v.info.syncId] = InMemorySyncStore(); checkpoints[v.info.syncId] = SyncCheckpoint()
            return v.info.syncId
        }
        fun join(syncId: String, pw: String, existing: InMemorySyncStore? = null): VaultInfo {
            val v = sync.unlock(syncId, pw.toCharArray())
            keys[syncId] = v.masterKey; stores[syncId] = existing ?: InMemorySyncStore()
            checkpoints[syncId] = SyncCheckpoint(initialPending = existing != null)
            return v.info
        }
        fun sync(syncId: String) = sync.sync(syncId, keys[syncId]!!, stores[syncId]!!, checkpoints[syncId]!!).also { checkpoints[syncId] = it.checkpoint; time += 1000 }
        fun db(syncId: String) = stores[syncId]!!.rows
    }

    @Test
    fun `HLC ist monoton und lexikografisch vergleichbar`() {
        var t = 1000L
        val c = Hlc("dev", { t })
        val a = c.next(); val b = c.next(); t = 500; val d = c.next()
        assertTrue(a < b && b < d, "Uhr darf nicht rückwärts laufen")
        c.observe(Hlc.format(9_000_000, 3, "x"))
        assertTrue(c.next() > Hlc.format(9_000_000, 3, "x"))
        assertTrue(Hlc.format(10_000, 0, "a") > Hlc.format(9_999, 999_999, "z"))
    }

    @Test
    fun `Merge ist reihenfolgeunabhaengig und Tombstones gewinnen bei neuerem Stempel`() {
        val r1 = SyncRow("t", "k", Hlc.format(1, 0, "a"), j = JsonPrimitive("alt"))
        val r2 = SyncRow("t", "k", Hlc.format(2, 0, "b"), j = JsonPrimitive("neu"))
        val del = SyncRow("t", "k", Hlc.format(3, 0, "a"), d = true)
        val orders = listOf(listOf(r1, r2, del), listOf(del, r2, r1), listOf(r2, del, r1))
        val results = orders.map { o -> mutableMapOf<RowRef, SyncRow>().also { SyncMerge.mergeInto(it, o, Hlc("x")) }[RowRef("t", "k")] }
        assertTrue(results.all { it == del })
    }

    @Test
    fun `Tresor - falsches Passwort und Chiffrat ohne Klartext`() {
        val (bytes, opened) = SyncCrypto.createVault(VaultInfo(id(), "Anna", 0, id()), "richtig-langes-pw".toCharArray(), fast)
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("Anna"))
        assertThrows<SyncCrypto.WrongPasswordException> { SyncCrypto.openVault(bytes, "falsch".toCharArray()) }
        assertEquals("Anna", SyncCrypto.openVault(bytes, "richtig-langes-pw".toCharArray()).info.displayName)
        assertEquals(32, opened.masterKey.size)
    }

    @Test
    fun `Statusdatei ist an Profil und Geraet gebunden`() {
        val key = ByteArray(32) { it.toByte() }
        val s = id(); val d = id()
        val file = StateFile(syncId = s, deviceId = d, schemaVersion = 2, appVersion = "t", writtenAtMs = 0,
            rows = listOf(SyncRow("tx_event", "geheim-123", Hlc.format(1, 0, d), j = JsonPrimitive("Kauf 0,1 BTC"))))
        val enc = SyncCrypto.encryptState(file, key)
        assertFalse(String(enc, Charsets.ISO_8859_1).contains("geheim-123"))
        assertEquals(file, SyncCrypto.decryptState(enc, key, s, d))
        assertThrows<SyncCrypto.CorruptedException> { SyncCrypto.decryptState(enc, key, s, id()) } // anderes Gerät
        assertThrows<SyncCrypto.CorruptedException> { SyncCrypto.decryptState(enc, key, id(), d) } // anderes Profil
        assertThrows<SyncCrypto.CorruptedException> { SyncCrypto.decryptState(enc, ByteArray(32), s, d) } // falscher Schlüssel
    }

    /**
     * Haushalt: Gerät 1 gehört Anna (A), Gerät 2 gehört Ben (B). Auf beiden Geräten gibt es beide Profile,
     * aber "Ich" ist jeweils ein anderes. Beide Personen pflegen ihr Profil auf dem eigenen Telefon,
     * gelegentlich auch das der anderen Person.
     */
    @Test
    fun `Haushalt mit zwei Personen und zwei Geraeten`() {
        val dav = InMemoryWebDav()
        val g1 = Device(dav, 1_000_000)
        val g2 = Device(dav, 1_000_500)

        // Gerät 1: Anna legt ihr Profil an; Gerät 2: Ben legt seins an
        val anna = g1.create("Anna", "anna-sync-passwort"); g1.me = anna
        val ben = g2.create("Ben", "ben-sync-passwort"); g2.me = ben
        g1.db(anna)[ev("a1")] = row("Kauf Anna 1")
        g2.db(ben)[ev("b1")] = row("Kauf Ben 1")
        g1.sync(anna); g2.sync(ben)

        // Jeweils das Profil der anderen Person verbinden (eigenes Passwort je Profil)
        assertEquals(2, g1.sync.findProfiles().size)
        assertThrows<SyncCrypto.WrongPasswordException> { g1.join(ben, "anna-sync-passwort") }
        assertEquals("Ben", g1.join(ben, "ben-sync-passwort").displayName)
        assertEquals("Anna", g2.join(anna, "anna-sync-passwort").displayName)
        g1.sync(ben); g2.sync(anna)
        assertEquals(row("Kauf Ben 1"), g1.db(ben)[ev("b1")])
        assertEquals(row("Kauf Anna 1"), g2.db(anna)[ev("a1")])

        // "Ich" bleibt gerätelokal und unterschiedlich – kein Konflikt
        assertEquals(anna, g1.me); assertEquals(ben, g2.me)

        // Gleichzeitige Änderungen offline am Profil Anna auf beiden Geräten
        g1.db(anna)[ev("a2")] = row("Kauf Anna 2 (Gerät 1)")
        g1.db(anna)[ev("a1")] = row("Kauf Anna 1 korrigiert auf Gerät 1")
        g2.time += 5_000
        g2.db(anna)[ev("a3")] = row("Lightning Anna (Gerät 2)")
        g2.db(anna)[ev("a1")] = row("Kauf Anna 1 korrigiert auf Gerät 2, später")
        g1.sync(anna); g2.sync(anna); g1.sync(anna)

        assertEquals(g1.db(anna), g2.db(anna), "beide Geräte haben denselben Stand")
        assertEquals(3, g1.db(anna).size, "keine Zeile geht verloren")
        assertEquals(row("Kauf Anna 1 korrigiert auf Gerät 2, später"), g1.db(anna)[ev("a1")], "spätere Änderung gewinnt")

        // Löschen auf Gerät 2 wird übertragen und nicht durch den alten Stand von Gerät 1 wiederbelebt
        g2.db(anna).remove(ev("a2"))
        g2.sync(anna); g1.sync(anna); g2.sync(anna)
        assertNull(g1.db(anna)[ev("a2")])
        assertEquals(g1.db(anna), g2.db(anna))

        // Profil Ben bleibt davon unberührt
        assertEquals(setOf(ev("b1")), g1.db(ben).keys)

        // Nextcloud sieht nur zufällige IDs und Chiffrat
        assertTrue(dav.fileNames().none { it.contains("Anna") || it.contains("Ben") })
        assertTrue(dav.fileNames().all { n -> dav.raw(n)!!.let { !String(it, Charsets.ISO_8859_1).contains("Kauf") } })
    }

    @Test
    fun `Vorhandenes lokales Profil verbinden - Nextcloud-Stand hat bei gleichen Zeilen Vorrang`() {
        val dav = InMemoryWebDav()
        val g1 = Device(dav, 1_000_000)
        val g2 = Device(dav, 9_000_000)
        val ben = g1.create("Ben", "pw-pw-pw-pw-pw")
        g1.db(ben)[ev("x")] = row("aktuell")
        g1.sync(ben)

        // Gerät 2 hatte Ben schon als lokales Profil mit älterer Kopie und einer zusätzlichen Zeile
        val existing = InMemorySyncStore().apply { rows[ev("x")] = row("veraltet"); rows[ev("y")] = row("nur lokal") }
        g2.join(ben, "pw-pw-pw-pw-pw", existing)
        g2.sync(ben); g1.sync(ben)
        assertEquals(row("aktuell"), g2.db(ben)[ev("x")])
        assertEquals(row("nur lokal"), g1.db(ben)[ev("y")])
        assertEquals(g1.db(ben), g2.db(ben))
    }

    @Test
    fun `Unveraenderte Dateien werden nicht erneut geladen und nichts wird unnoetig hochgeladen`() {
        val dav = InMemoryWebDav()
        val g1 = Device(dav, 1_000_000)
        val s = g1.create("Anna", "pw-pw-pw-pw-pw")
        g1.db(s)[ev("a")] = row("1")
        assertTrue(g1.sync(s).uploaded)
        val second = g1.sync(s)
        assertFalse(second.uploaded)
        assertEquals(0, second.localChanges)
    }

    @Test
    fun `PROPFIND-Antwort von Nextcloud wird gelesen`() {
        val xml = """<?xml version="1.0"?>
<d:multistatus xmlns:d="DAV:" xmlns:s="http://sabredav.org/ns" xmlns:oc="http://owncloud.org/ns">
 <d:response><d:href>/remote.php/dav/files/anna/MiriquidiCoin/abc/</d:href>
  <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype><d:getetag>"111"</d:getetag></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
 <d:response><d:href>/remote.php/dav/files/anna/MiriquidiCoin/abc/state-x%20y.mqcs</d:href>
  <d:propstat><d:prop><d:resourcetype/><d:getetag>"6571d3a1"</d:getetag><d:getlastmodified>Tue, 08 Dec 2026 16:40:00 GMT</d:getlastmodified><d:getcontentlength>1234</d:getcontentlength></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
</d:multistatus>"""
        val entries = NextcloudWebDav.parseMultistatus(xml).map { it.second }
        assertEquals(2, entries.size)
        assertTrue(entries[0].isDirectory)
        assertEquals("state-x y.mqcs", entries[1].name)
        assertEquals("6571d3a1", entries[1].etag)
        assertEquals(1234L, entries[1].size)
        assertEquals(java.time.Instant.parse("2026-12-08T16:40:00Z").toEpochMilli(), entries[1].lastModifiedMs)
    }

    @Test
    fun `XML mit externen Entitaeten wird abgelehnt`() {
        val evil = """<?xml version="1.0"?><!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]><d:multistatus xmlns:d="DAV:"><d:response><d:href>&e;</d:href></d:response></d:multistatus>"""
        assertThrows<Exception> { NextcloudWebDav.parseMultistatus(evil) }
    }
}
