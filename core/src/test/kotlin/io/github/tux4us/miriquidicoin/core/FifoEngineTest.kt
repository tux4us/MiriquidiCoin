package io.github.tux4us.miriquidicoin.core

import io.github.tux4us.miriquidicoin.core.engine.WarningCode
import io.github.tux4us.miriquidicoin.core.model.EventType.*
import io.github.tux4us.miriquidicoin.core.model.TransferLink
import io.github.tux4us.miriquidicoin.core.tax.TaxBucket
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FifoEngineTest {

    @Test
    fun `FIFO verbraucht das älteste Lot zuerst und teilt Kosten anteilig`() {
        val r = engine().run(
            listOf(
                ev("b1", "w", "2023-01-10T10:00", BUY, 1_000_000, "200"),   // 0,01 BTC für 200 €
                ev("b2", "w", "2023-02-10T10:00", BUY, 1_000_000, "300"),
                ev("s1", "w", "2023-06-01T10:00", SELL, 1_500_000, "600"),
            ),
        )
        assertEquals(2, r.disposals.size)
        val (d1, d2) = r.disposals
        assertEquals("b1#0", d1.lotId); assertEquals(1_000_000, d1.sats)
        assertEur("200", d1.costEur); assertEur("400", d1.proceedsEur)
        assertEquals("b2#1", d2.lotId); assertEquals(500_000, d2.sats)
        assertEur("150", d2.costEur); assertEur("200", d2.proceedsEur)
        assertEquals(500_000, r.holdingSats("w"))
        assertEur("150", r.openLots.single().costEur)
    }

    @Test
    fun `Kaufgebuehr erhoeht Anschaffungskosten, Verkaufsgebuehr mindert Erloes`() {
        val r = engine().run(
            listOf(
                ev("b", "x", "2024-01-10T10:00", BUY, 1_000_000, "500", feeEur = "5"),
                ev("s", "x", "2024-02-10T10:00", SELL, 1_000_000, "700", feeEur = "7"),
            ),
        )
        val d = r.disposals.single()
        assertEur("505", d.costEur); assertEur("693", d.proceedsEur); assertEur("188", d.gainEur)
    }

    @Test
    fun `Haltefrist - Verkauf am Jahrestag steuerpflichtig, am Tag danach steuerfrei`() {
        val buys = listOf(
            ev("b1", "w", "2023-03-10T10:00", BUY, 100_000, "20"),
            ev("b2", "w", "2023-03-10T11:00", BUY, 100_000, "20"),
        )
        val r = engine().run(
            buys + listOf(
                ev("s1", "w", "2024-03-10T23:30", SELL, 100_000, "60"),
                ev("s2", "w", "2024-03-11T00:30", SELL, 100_000, "60"),
            ),
        )
        assertEquals(TaxBucket.PRIVATE_SALE_TAXABLE, r.disposals[0].bucket)
        assertEquals(TaxBucket.PRIVATE_SALE_EXEMPT, r.disposals[1].bucket)
        assertEquals(366, r.disposals[0].holdingDays) // 2024 ist Schaltjahr
    }

    @Test
    fun `Transfer mit Link verschiebt Lots mit Originaldatum und erzeugt nur Gebuehren-Disposal`() {
        val events = listOf(
            ev("buy", "pocket", "2023-01-05T09:00", BUY, 1_000_000, "170"),
            ev("out", "pocket", "2023-01-05T09:00:01", TRANSFER_OUT, 1_000_000),
            ev("in", "bitbox", "2023-01-05T09:30", TRANSFER_IN, 990_000),     // 10.000 sats Netzwerkgebühr
            ev("sell", "bitbox", "2024-02-01T10:00", SELL, 990_000, "400"),
        )
        val r = engine().run(events, listOf(TransferLink("out", "in")))
        val fee = r.disposals.single { it.isFee }
        assertEquals(10_000, fee.sats); assertEur("5", fee.proceedsEur); assertEur("1.70", fee.costEur)
        val sale = r.disposals.single { it.eventId == "sell" }
        assertEquals(at("2023-01-05T09:00"), sale.acquiredAt)
        assertEquals(TaxBucket.PRIVATE_SALE_EXEMPT, sale.bucket)
        assertEur("168.30", sale.costEur)
        assertEquals(0, r.holdingSats())
        assertTrue(r.warnings.isEmpty(), r.warnings.toString())
    }

    @Test
    fun `FIFO je Wallet - umgezogenes aelteres Lot wird im Zielkonto zuerst verbraucht`() {
        val r = engine().run(
            listOf(
                ev("a1", "A", "2023-01-01T10:00", BUY, 100_000, "10"),
                ev("b1", "B", "2023-06-01T10:00", BUY, 100_000, "30"),
                ev("out", "A", "2023-07-01T10:00", TRANSFER_OUT, 100_000),
                ev("in", "B", "2023-07-01T10:10", TRANSFER_IN, 100_000),
                ev("s", "B", "2023-08-01T10:00", SELL, 100_000, "50"),
            ),
            listOf(TransferLink("out", "in")),
        )
        val d = r.disposals.single()
        assertEquals(at("2023-01-01T10:00"), d.acquiredAt); assertEur("10", d.costEur)
    }

    @Test
    fun `Lightning-Zahlung ohne EUR-Wert wird mit Tageskurs bewertet und BTC-Gebuehr ist eigene Disposal`() {
        val r = engine().run(
            listOf(
                ev("b", "wos", "2025-01-01T10:00", BUY, 200_000, "60"),
                ev("p", "wos", "2025-02-01T10:00", PAYMENT_OUT, 100_000, feeSats = 1_000),
            ),
        )
        val main = r.disposals.single { !it.isFee }
        val fee = r.disposals.single { it.isFee }
        assertEur("49.50", main.proceedsEur) // 50 € Marktwert minus 0,50 € Gebühr (Werbungskosten, Annahme G1)
        assertEur("30", main.costEur)
        assertEur("0.50", fee.proceedsEur); assertEur("0.30", fee.costEur)
        assertEquals(99_000, r.holdingSats())
    }

    @Test
    fun `Ungedeckter Abgang erzeugt Warnung und Kosten 0`() {
        val r = engine().run(listOf(ev("s", "w", "2024-05-01T10:00", SELL, 100_000, "50")))
        val d = r.disposals.single()
        assertNull(d.lotId); assertEur("0", d.costEur)
        assertTrue(r.warnings.any { it.code == WarningCode.UNCOVERED_DISPOSAL })
    }

    @Test
    fun `Transfer ohne Link wird konservativ als Veraeusserung gewertet`() {
        val r = engine().run(
            listOf(
                ev("b", "w", "2024-01-01T10:00", BUY, 100_000, "40"),
                ev("o", "w", "2024-02-01T10:00", TRANSFER_OUT, 100_000),
            ),
        )
        assertEur("50", r.disposals.single().proceedsEur)
        assertTrue(r.warnings.any { it.code == WarningCode.UNMATCHED_TRANSFER_OUT })
    }

    @Test
    fun `Einkunft nach Paragraph 22 erzeugt Lot mit Zuflusswert`() {
        val r = engine().run(listOf(ev("i", "w", "2024-01-01T10:00", INCOME, 100_000)))
        assertEur("50", r.incomes.single().valueEur)
        assertEur("50", r.openLots.single().costEur)
    }

    @Test
    fun `Regelwerk 2027 Entwurf gilt nur fuer Anschaffungen ab 2027`() {
        val events = listOf(
            ev("alt", "w", "2026-12-30T10:00", BUY, 100_000, "40"),
            ev("neu", "w", "2027-01-02T10:00", BUY, 100_000, "40"),
            ev("s", "w", "2028-06-01T10:00", SELL, 200_000, "120"),
        )
        val off = engine(reform = false).run(events)
        assertTrue(off.disposals.all { it.bucket == TaxBucket.PRIVATE_SALE_EXEMPT })
        val on = engine(reform = true).run(events)
        assertEquals(listOf(TaxBucket.PRIVATE_SALE_EXEMPT, TaxBucket.CAPITAL_INCOME), on.disposals.map { it.bucket })
    }

    @Test
    fun `Engine ist deterministisch und unabhaengig von der Eingabereihenfolge`() {
        val events = listOf(
            ev("b1", "w", "2023-01-10T10:00", BUY, 300_000, "70"),
            ev("b2", "w", "2023-02-10T10:00", BUY, 300_000, "90"),
            ev("s1", "w", "2023-06-01T10:00", SELL, 400_000, "130"),
        )
        assertEquals(engine().run(events), engine().run(events.reversed()))
    }
}
