package io.github.tux4us.miriquidicoin.core

import io.github.tux4us.miriquidicoin.core.model.EventType.*
import io.github.tux4us.miriquidicoin.core.model.TransferLink
import io.github.tux4us.miriquidicoin.core.net.Http
import io.github.tux4us.miriquidicoin.core.report.MarkerKind
import io.github.tux4us.miriquidicoin.core.report.PortfolioHistories
import io.github.tux4us.miriquidicoin.core.sync.BitstampPriceSource
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PortfolioHistoryTest {
    private fun d(s: String) = LocalDate.parse(s)

    @Test
    fun `Bestand und Einstandswert folgen FIFO, Marktwert dem Tageskurs`() {
        val events = listOf(
            ev("b1", "w", "2024-01-10T10:00", BUY, 1_000_000, "200"),
            ev("b2", "w", "2024-01-12T10:00", BUY, 1_000_000, "300"),
            ev("s1", "w", "2024-01-14T10:00", SELL, 1_500_000, "600"),
        )
        val prices = mapOf(d("2024-01-10") to BigDecimal("20000"), d("2024-01-20") to BigDecimal("30000"))
        val h = PortfolioHistories.daily(events, emptyList(), engine(), prices, d("2024-01-20")).total
        assertEquals(11, h.points.size)
        val p11 = h.points.first { it.date == d("2024-01-11") }
        assertEquals(1_000_000, p11.sats); assertEur("200", p11.costEur)
        assertEur("21000", p11.priceEur) // interpoliert
        assertEur("210", p11.valueEur)
        val p14 = h.points.first { it.date == d("2024-01-14") }
        assertEquals(500_000, p14.sats); assertEur("150", p14.costEur)
        assertEur("30000", h.points.last().priceEur)
        assertEur("150", h.points.last().valueEur)
        assertEquals(listOf(MarkerKind.BUY, MarkerKind.BUY, MarkerKind.SELL), h.markers.map { it.kind })
        assertEquals(listOf(0, 2, 4), h.markers.map { it.index })
        val cut = h.since(d("2024-01-13"))
        assertEquals(8, cut.points.size)
        assertEquals(listOf(1), cut.markers.map { it.index })
    }

    @Test
    fun `verknuepfter Transfer ueber Mitternacht laesst Gesamtbestand unveraendert, Wallets wechseln`() {
        val events = listOf(
            ev("b", "exchange", "2024-03-01T10:00", BUY, 1_000_000, "500"),
            ev("o", "exchange", "2024-03-05T23:50", TRANSFER_OUT, 1_000_000),
            ev("i", "wallet", "2024-03-06T00:20", TRANSFER_IN, 1_000_000),
        )
        val links = listOf(TransferLink("o", "i", 1.0, true))
        val all = PortfolioHistories.daily(events, links, engine(), mapOf(d("2024-01-01") to BigDecimal("50000")), d("2024-03-08"))
        val h = all.total
        assertTrue(h.points.all { it.sats == 1_000_000L })
        h.points.forEach { assertEur("500", it.costEur) }
        assertEquals(1, h.markers.size) // Transfers zwischen eigenen Konten ohne Marker
        val ex = all.of("exchange"); val w = all.of("wallet")
        assertEquals(1_000_000, ex.points.first { it.date == d("2024-03-04") }.sats)
        assertEquals(0, ex.points.last().sats)
        assertEquals(1_000_000, w.points.last().sats); assertEur("500", w.points.last().costEur)
        assertEquals(listOf(MarkerKind.BUY, MarkerKind.OUT), ex.markers.map { it.kind })
        assertEquals(listOf(MarkerKind.IN), w.markers.map { it.kind })
    }

    @Test
    fun `1T mit Stundenkursen`() {
        val now = at("2024-05-02T12:30")
        val startHour = now.truncatedTo(ChronoUnit.HOURS).minus(24, ChronoUnit.HOURS)
        val closes = (0..24).associate { startHour.plus(it.toLong(), ChronoUnit.HOURS) to BigDecimal(60000 + it * 100) } + (now to BigDecimal("63000"))
        val events = listOf(
            ev("b1", "w", "2024-04-01T10:00", BUY, 1_000_000, "500"),
            ev("b2", "w", "2024-05-02T08:15", BUY, 1_000_000, "620"),
        )
        val h = PortfolioHistories.intraday(events, emptyList(), engine(), closes, now).total
        assertTrue(h.intraday)
        assertEquals(26, h.points.size) // 25 volle Stunden + jetzt
        assertEquals(1_000_000, h.points.first().sats)
        assertEquals(2_000_000, h.points.last().sats)
        assertEur("1260", h.points.last().valueEur)
        assertEur("1120", h.points.last().costEur)
        val m = h.markers.single()
        assertEquals(now.truncatedTo(ChronoUnit.HOURS).minus(3, ChronoUnit.HOURS), h.points[m.index].time) // 08:15 Berlin = 06:15 UTC → Punkt 07:00 UTC
    }

    @Test
    fun `Bitstamp-Stundenkurse mit Kerzenende als Schluessel`() {
        val now = Instant.ofEpochSecond(7200 + 1800)
        val http = Http { url, _ ->
            assertTrue("step=3600" in url)
            """{"data":{"pair":"BTC/EUR","ohlc":[{"timestamp":"3600","close":"100"},{"timestamp":"7200","close":"110"}]}}"""
        }
        val m = BitstampPriceSource(http).hourlyClose(now = now)
        assertEquals(listOf(Instant.ofEpochSecond(7200), now), m.keys.toList())
        assertEur("110", m[now]!!)
    }

    @Test
    fun `ohne Ereignisse leer`() {
        assertTrue(PortfolioHistories.daily(emptyList(), emptyList(), engine(), emptyMap(), d("2024-01-01")).total.isEmpty)
    }
}
