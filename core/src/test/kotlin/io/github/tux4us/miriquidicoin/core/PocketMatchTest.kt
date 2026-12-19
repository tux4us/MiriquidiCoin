package io.github.tux4us.miriquidicoin.core

import io.github.tux4us.miriquidicoin.core.engine.WarningCode
import io.github.tux4us.miriquidicoin.core.importer.PocketCsvImporter
import io.github.tux4us.miriquidicoin.core.importer.TransferMatcher
import io.github.tux4us.miriquidicoin.core.importer.isActive
import io.github.tux4us.miriquidicoin.core.model.EventType
import io.github.tux4us.miriquidicoin.core.model.Network
import io.github.tux4us.miriquidicoin.core.model.TransferLink
import io.github.tux4us.miriquidicoin.core.model.TxEvent
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PocketMatchTest {
    // Echtes Pocket-Format (Dez. 2026), Werte vom Nutzer
    private val header = listOf("type", "date", "reference", "price.currency", "price.amount", "cost.currency", "cost.amount", "fee.currency", "fee.amount", "value.currency", "value.amount")
    private val rows = listOf(
        listOf("withdrawal", "2026-12-07T21:25:36.000Z", "", "", "", "", "", "BTC", "0.00000031", "BTC", "0.00114569"),
        listOf("exchange", "2026-12-07T13:20:16.000Z", "RF84CYXYU8", "EUR", "42975.10000000", "EUR", "49.25000000", "EUR", "0.75000000", "BTC", "0.00114600"),
        listOf("deposit", "2026-12-07T13:20:16.000Z", "RF84CYXYU8", "", "", "", "", "EUR", "0.00000000", "EUR", "50.00000000"),
    )
    private fun csv(sep: String) = (listOf(header) + rows).joinToString("\n") { it.joinToString(sep) }

    private fun bitboxIn(sats: Long = 114_569, time: String = "2026-12-07T21:40:00Z", id: String = "bb:1") =
        TxEvent(id, "bitbox", Instant.parse(time), EventType.TRANSFER_IN, sats, network = Network.ONCHAIN, txHash = "a".repeat(64))

    @Test
    fun `Pocket-Format mit Komma, Semikolon und Tab`() {
        for (sep in listOf(",", ";", "\t")) {
            val r = PocketCsvImporter("pocket").import(csv(sep))
            assertEquals(2, r.events.size, "Trenner '$sep': ${r.issues}")
            assertTrue(r.issues.isEmpty(), r.issues.toString())
            val buy = r.events.single { it.type == EventType.BUY }
            assertEquals(114_600, buy.amountSats)
            assertEur("49.25", buy.eurValue!!); assertEur("0.75", buy.feeEur)
            assertEquals(Instant.parse("2026-12-07T13:20:16Z"), buy.timestamp)
            val out = r.events.single { it.type == EventType.TRANSFER_OUT }
            assertEquals(114_569, out.amountSats); assertEquals(31, out.feeSats)
            assertNull(out.txHash)
        }
    }

    @Test
    fun `Sparplan mit gleicher Referenz ergibt je Kauf ein eigenes Ereignis`() {
        val more = listOf(
            listOf("withdrawal", "2026-11-30T21:00:00.000Z", "", "", "", "", "", "BTC", "0.00000040", "BTC", "0.00100000"),
            listOf("exchange", "2026-11-30T12:00:00.000Z", "RF84CYXYU8", "EUR", "45000", "EUR", "49.25", "EUR", "0.75", "BTC", "0.00100040"),
        )
        val text = (listOf(header) + rows + more).joinToString("\n") { it.joinToString(",") }
        val r = PocketCsvImporter("pocket").import(text)
        assertEquals(4, r.events.map { it.id }.toSet().size)
        val ins = r.events.filter { it.type == EventType.TRANSFER_OUT }.mapIndexed { i, o ->
            TxEvent("bb:$i", "bitbox", o.timestamp.plusSeconds(1800), EventType.TRANSFER_IN, o.amountSats, txHash = "%064x".format(i))
        }
        val links = TransferMatcher().suggest(r.events + ins)
        assertEquals(2, links.count { it.isActive })
        val res = engine().run(r.events + ins, links)
        assertTrue(res.warnings.isEmpty(), res.warnings.toString())
    }

    @Test
    fun `Unbekanntes Format meldet Spalten`() {
        val r = PocketCsvImporter("pocket").import("foo;bar\n1;2\n")
        assertTrue(r.events.isEmpty())
        assertTrue(r.issues.first().message.contains("Spalten: foo | bar"), r.issues.first().message)
    }

    @Test
    fun `Zahlen und Datumsformate`() {
        assertEur("1234.56", PocketCsvImporter.parseNumber("1.234,56")!!)
        assertEur("1234.56", PocketCsvImporter.parseNumber("1,234.56")!!)
        assertEur("0.0012", PocketCsvImporter.parseNumber("0,0012")!!)
        assertEur("12", PocketCsvImporter.parseNumber("12 €")!!)
        assertEquals(Instant.parse("2026-12-07T12:20:16Z"), PocketCsvImporter.parseDate("07.12.2026 13:20:16"))
        assertEquals(Instant.parse("2026-12-07T13:20:16Z"), PocketCsvImporter.parseDate("2026-12-07 13:20:16", assumeUtc = true))
        assertEquals(Instant.parse("2026-12-07T13:20:16Z"), PocketCsvImporter.parseDate("1796649616"))
    }

    @Test
    fun `Pocket-Auszahlung wird eindeutig und automatisch mit BitBox verknuepft`() {
        val pocket = PocketCsvImporter("pocket").import(csv("\t")).events
        val events = pocket + bitboxIn()
        val links = TransferMatcher().suggest(events)
        val link = links.single()
        assertEquals(TransferMatcher.AUTO_CONFIDENCE, link.confidence)
        assertTrue(link.isActive)

        val res = engine(flatPrices("43000")).run(events, links.filter { it.isActive })
        assertTrue(res.warnings.none { it.code == WarningCode.UNMATCHED_TRANSFER_IN || it.code == WarningCode.UNMATCHED_TRANSFER_OUT }, res.warnings.toString())
        val lot = res.lotsOf("bitbox").single()
        assertEquals(114_569, lot.remainingSats)
        // Kaufdatum und Kaufpreis von Pocket: 50,00 € anteilig für 114.569 von 114.600 sats
        assertEquals(Instant.parse("2026-12-07T13:20:16Z"), lot.acquiredAt)
        assertEur("49.99", lot.costEur)
        assertEquals(0, res.holdingSats("pocket"))
    }

    @Test
    fun `Mehrdeutige Treffer bleiben Vorschlag, abgelehnte Paare kommen nicht wieder`() {
        val out1 = TxEvent("p:1", "pocket", Instant.parse("2026-12-07T10:00:00Z"), EventType.TRANSFER_OUT, 100_000)
        val out2 = TxEvent("p:2", "pocket", Instant.parse("2026-12-07T11:00:00Z"), EventType.TRANSFER_OUT, 100_000)
        val inn = bitboxIn(100_000, "2026-12-07T12:00:00Z")
        val links = TransferMatcher().suggest(listOf(out1, out2, inn))
        assertEquals(1, links.size)
        assertTrue(!links.single().isActive)
        val rejected = TransferLink(links.single().outEventId, inn.id, TransferMatcher.REJECTED)
        val again = TransferMatcher().suggest(listOf(out1, out2, inn), listOf(rejected))
        assertEquals(1, again.size)
        assertTrue(again.single().outEventId != rejected.outEventId)
    }

    @Test
    fun `Coinbase-Auszahlung mit gleicher TxID wird sicher verknuepft`() {
        val cb = TxEvent("cb:1", "coinbase", Instant.parse("2026-12-07T10:00:00Z"), EventType.TRANSFER_OUT, 200_000, feeSats = 1_500, txHash = "A".repeat(64))
        val inn = bitboxIn(200_000, "2026-12-07T10:30:00Z")
        val link = TransferMatcher().suggest(listOf(cb, inn)).single()
        assertEquals(1.0, link.confidence)
    }

    @Test
    fun `Gebuehr wird bei Betrag inkl Gebuehr nicht doppelt abgezogen`() {
        val buy = TxEvent("cb:b", "coinbase", Instant.parse("2026-01-01T10:00:00Z"), EventType.BUY, 300_000, eurValue = eur("150"))
        // Altdaten: Ausgang 300.000 inkl. 1.000 Gebühr, Eingang 299.000
        val out = TxEvent("cb:o", "coinbase", Instant.parse("2026-02-01T10:00:00Z"), EventType.TRANSFER_OUT, 300_000, feeSats = 1_000, txHash = "b".repeat(64))
        val inn = TxEvent("bb:i", "bitbox", Instant.parse("2026-02-01T10:30:00Z"), EventType.TRANSFER_IN, 299_000, txHash = "b".repeat(64))
        val res = engine().run(listOf(buy, out, inn), listOf(TransferLink(out.id, inn.id)))
        assertEquals(0, res.holdingSats("coinbase"))
        assertEquals(299_000, res.holdingSats("bitbox"))
        assertEquals(1_000, res.disposals.filter { it.isFee }.sumOf { it.sats })
    }
}
