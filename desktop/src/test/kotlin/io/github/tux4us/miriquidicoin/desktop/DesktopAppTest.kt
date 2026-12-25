package io.github.tux4us.miriquidicoin.desktop

import io.github.tux4us.miriquidicoin.core.report.TaxReportBuilder
import io.github.tux4us.miriquidicoin.core.sample.SampleData
import io.github.tux4us.miriquidicoin.core.engine.FifoEngine
import io.github.tux4us.miriquidicoin.core.tax.TaxRuleSetResolver
import io.github.tux4us.miriquidicoin.data.backup.ImportMode
import io.github.tux4us.miriquidicoin.data.db.TxEventEntity
import io.github.tux4us.miriquidicoin.data.repo.toEntity
import io.github.tux4us.miriquidicoin.platform.FileRef
import io.github.tux4us.miriquidicoin.report.PdfReport
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.Loader
import org.apache.pdfbox.text.PDFTextStripper
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DesktopAppTest {
    @TempDir lateinit var tmp: File

    private fun session(name: String): Session {
        val dir = File(tmp, name)
        val vault = KeyVault(dir, FakeWallet()).also { assertEquals(KeyVault.State.Ready, it.open()) }
        return Session(dir, vault, null)
    }

    private suspend fun Session.fill(profile: io.github.tux4us.miriquidicoin.data.profile.Profile, n: Int) {
        val db = container.openStandalone(profile)
        db.dao().upsertAccounts(SampleData.accounts.map { it.toEntity() })
        db.dao().insertEvents((1..n).map { TxEventEntity("e$it", "wos", 1_700_000_000_000 + it, "BUY", it * 10L, "1.23", network = "LIGHTNING", externalId = "e$it") })
        db.close()
    }

    private suspend fun Session.events(id: String) = container.openStandalone(container.profiles.byId(id)!!).let { db -> db.dao().events().also { db.close() } }

    @Test
    fun `Datenbank ist verschluesselt und Upsert, Backup und Wiederherstellen funktionieren`() = runBlocking {
        val s = session("a")
        val p = s.container.profiles.add("Anna")
        s.fill(p, 300); s.fill(p, 300) // zweimal: IGNORE und Upsert auf vorhandene Zeilen
        assertEquals(300, s.events(p.id).size)
        val raw = File(File(tmp, "a"), "profile_${p.id}.db").readBytes()
        assertFalse(raw.copyOf(16).decodeToString().startsWith("SQLite format"))

        val file = FileRef(File(tmp, "b.mqcbak").path)
        val db = s.container.openStandalone(p)
        s.container.backup.export(db.dao(), p.name, "test", file, "backup-passwort".toCharArray())
        db.dao().clearEvents()
        assertEquals("Anna", s.container.backup.import(db.dao(), file, "backup-passwort".toCharArray(), ImportMode.REPLACE))
        assertEquals(300, db.dao().events().size)
        db.close()
    }

    @Test
    fun `Automatisches Backup behaelt nur die letzten Dateien`() = runBlocking {
        val s = session("a")
        val folder = File(tmp, "backups").apply { mkdirs() }
        s.container.keys.putSecret("auto_backup_password", "backup-passwort")
        s.container.settings.update { it.copy(autoBackupEnabled = true, autoBackupTreeUri = folder.path, autoBackupKeep = 2) }
        repeat(4) { assertTrue(s.container.jobs.backup()); Thread.sleep(15) }
        assertEquals(2, folder.listFiles()!!.size)
    }

    @Test
    fun `PDF-Report enthaelt Umlaute, Euro und bricht bei Emojis nicht ab`() {
        val engine = FifoEngine(TaxRuleSetResolver.germany(false), SampleData.prices)
        val report = TaxReportBuilder.build(engine.run(SampleData.events, SampleData.links), 2025)
        val out = File(System.getProperty("mq.pdfOut") ?: File(tmp, "r.pdf").path)
        out.outputStream().use { PdfReport.write(it, report, "Änne 🚀", SampleData.accounts) }
        val text = Loader.loadPDF(out).use { PDFTextStripper().getText(it) }
        for (s in listOf("Steuerreport Bitcoin 2025", "Private Veräußerungsgeschäfte", "bis 1 Jahr", "€", "Profil: Änne ?", "Anhang")) assertTrue(s in text, s)
    }

    @Test
    fun `Faelligkeit und systemd-Timer`() {
        var now = 100 * 3_600_000L
        val calls = mutableListOf<String>()
        val units = File(tmp, "units")
        val timer = SystemdTimer("/opt/miriquidicoin/bin/MiriquidiCoin", units) { calls += it.joinToString(" ") }
        val sch = DesktopScheduler(timer) { now }
        val off = io.github.tux4us.miriquidicoin.data.settings.Settings()
        assertTrue(DesktopScheduler.Task.entries.none { sch.isDue(it, off) })
        val on = off.copy(bgSyncEnabled = true, bgSyncIntervalHours = 6, lastBgSyncMs = now)
        assertFalse(sch.isDue(DesktopScheduler.Task.SYNC, on))
        now += 6 * 3_600_000L
        assertTrue(sch.isDue(DesktopScheduler.Task.SYNC, on))
        timer.set(false); assertTrue(calls.isEmpty())
        timer.set(true); timer.set(true)
        assertEquals(listOf("daemon-reload", "enable --now miriquidicoin.timer"), calls)
        assertTrue("--background" in File(units, "miriquidicoin.service").readText())
        timer.set(false)
        assertTrue(units.listFiles()!!.isEmpty())
    }

    /** Gegen eine echte Nextcloud: MQ_NC_URL (http://127.0.0.1:…), MQ_NC_USER, MQ_NC_PASSWORD setzen. */
    @Test
    fun `Zwei Installationen gleichen sich ueber eine echte Nextcloud ab`() = runBlocking {
        val url = System.getenv("MQ_NC_URL"); assumeTrue(url != null)
        val a = session("a"); val b = session("b")
        for (s in listOf(a, b)) println(s.container.cloud.configure("$url", System.getenv("MQ_NC_USER"), System.getenv("MQ_NC_PASSWORD"), "MiriquidiCoin-Test"))
        val pw = "sync-passwort-1"
        val pa = a.container.profiles.add("Anna"); a.fill(pa, 500)
        println(a.container.cloud.enable(pa, "Anna", pw.toCharArray()).summary())
        val found = b.container.cloud.discover(pw.toCharArray()).first
        val mine = assertNotNull(found.firstOrNull { it.syncId == a.container.profiles.byId(pa.id)!!.syncId })
        assertTrue(b.container.cloud.discover("falsches-passwort".toCharArray()).first.isEmpty())
        val (pb, r) = b.container.cloud.join(mine.syncId, pw.toCharArray(), null)
        println(r.summary())
        assertEquals(a.events(pa.id), b.events(pb.id))
        // Änderung und Löschung am zweiten Gerät kommen am ersten an
        b.container.openStandalone(pb).let { db ->
            db.dao().deleteEventsByIds(listOf("e7"))
            db.dao().upsertEvents(listOf(db.dao().events().first { it.id == "e8" }.copy(note = "geändert am Desktop")))
            db.close()
        }
        assertTrue(b.container.jobs.cloudSync()); assertTrue(a.container.jobs.cloudSync())
        val ea = a.events(pa.id)
        assertEquals(499, ea.size)
        assertEquals("geändert am Desktop", ea.first { it.id == "e8" }.note)
        assertEquals(ea, b.events(pb.id))
        for (s in listOf(a, b)) s.container.cloud.disconnect(s.container.profiles.all().first { it.syncId != null })
    }

    /** Gegen eine laufende Brieftasche (KWallet, GNOME Keyring): MQ_SECRET_SERVICE=1 setzen. */
    @Test
    fun `Echte Brieftasche speichert und liest den Hauptschluessel`() {
        assumeTrue(System.getenv("MQ_SECRET_SERVICE") != null)
        val w = SecretServiceWallet("test-" + System.nanoTime())
        assertEquals(null, w.load())
        w.store("wert-eins"); assertEquals("wert-eins", w.load())
        w.store("wert-zwei"); assertEquals("wert-zwei", w.load())
    }
}
