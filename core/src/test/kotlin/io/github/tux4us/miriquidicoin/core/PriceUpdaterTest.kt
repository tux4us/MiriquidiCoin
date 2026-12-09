package io.github.tux4us.miriquidicoin.core

import io.github.tux4us.miriquidicoin.core.net.Http
import io.github.tux4us.miriquidicoin.core.net.HttpException
import io.github.tux4us.miriquidicoin.core.sync.PriceUpdater
import org.junit.jupiter.api.Test
import java.net.UnknownHostException
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PriceUpdaterTest {
    private val today = LocalDate.of(2026, 12, 9)
    private val day = 86400L

    private fun candles(fromDay: LocalDate, n: Int) = (0 until n).joinToString(",") {
        val ts = fromDay.plusDays(it.toLong()).toEpochDay() * day
        """{"timestamp":"$ts","close":"${80000 + it}"}"""
    }

    @Test
    fun `nur ab erster Luecke bzw letzten drei Tagen laden`() {
        val stored = generateSequence(LocalDate.of(2023, 1, 1)) { it.plusDays(1) }.takeWhile { it.isBefore(today) }.toSet()
        assertEquals(today.minusDays(3), PriceUpdater.fetchFrom(stored, LocalDate.of(2023, 1, 1), today))
        val gap = stored - LocalDate.of(2025, 5, 5)
        assertEquals(LocalDate.of(2025, 5, 5), PriceUpdater.fetchFrom(gap, LocalDate.of(2023, 1, 1), today))
        assertEquals(LocalDate.of(2023, 1, 1), PriceUpdater.fetchFrom(emptySet(), LocalDate.of(2023, 1, 1), today))
    }

    @Test
    fun `Wiederholung bei 503, dann Erfolg`() {
        var ohlcCalls = 0
        val waits = mutableListOf<Long>()
        val http = Http { url, _ ->
            when {
                "ohlc" in url -> { ohlcCalls++; if (ohlcCalls < 3) throw HttpException(503, "HTTP 503") else """{"data":{"ohlc":[${candles(today.minusDays(3), 4)}]}}""" }
                "ticker" in url -> """{"last":"81234.5"}"""
                else -> error(url)
            }
        }
        val u = PriceUpdater(http, sleep = { waits += it }).update(emptySet(), today.minusDays(3), today)
        assertEquals(4, u.dailyCloses.size)
        assertEquals(listOf(1_000L, 3_000L), waits)
        assertEur("81234.5", u.current!!); assertEquals("bitstamp-ticker", u.currentSource)
        assertTrue(u.problems.isEmpty())
    }

    @Test
    fun `Bitstamp gesperrt (DNS), aktueller Kurs von Kraken`() {
        val waits = mutableListOf<Long>()
        val http = Http { url, _ ->
            when {
                "bitstamp" in url -> throw UnknownHostException("www.bitstamp.net")
                "kraken" in url -> """{"error":[],"result":{"XXBTZEUR":{"c":["80500.1","0.01"]}}}"""
                else -> error(url)
            }
        }
        val u = PriceUpdater(http, sleep = { waits += it }).update(emptySet(), today.minusDays(3), today)
        assertTrue(u.dailyCloses.isEmpty())
        assertEur("80500.1", u.current!!); assertEquals("kraken-ticker", u.currentSource)
        assertTrue(waits.isEmpty()) // DNS-Fehler nicht wiederholen
        assertEquals(1, u.problems.size); assertTrue("Tageskurse" in u.problems.single())
        assertTrue(u.anySuccess)
    }

    @Test
    fun `alles aus, dann Coinbase oder Fehlerliste`() {
        val http = Http { url, _ ->
            when {
                "coinbase" in url -> """{"data":{"amount":"79999.99","base":"BTC","currency":"EUR"}}"""
                else -> throw HttpException(403, "HTTP 403")
            }
        }
        val u = PriceUpdater(http, sleep = {}).update(emptySet(), today, today)
        assertEquals("coinbase-spot", u.currentSource)
        val none = PriceUpdater(Http { _, _ -> throw HttpException(403, "HTTP 403") }, sleep = {}).update(emptySet(), today, today)
        assertNull(none.current)
        assertTrue(!none.anySuccess && none.problems.size == 4)
    }
}
