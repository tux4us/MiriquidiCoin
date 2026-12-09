package io.github.tux4us.miriquidicoin.core.sync

import io.github.tux4us.miriquidicoin.core.net.Http
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@Serializable data class BitstampCandle(val timestamp: String, val close: String)
@Serializable data class BitstampOhlcData(val pair: String = "", val ohlc: List<BitstampCandle> = emptyList())
@Serializable data class BitstampOhlc(val data: BitstampOhlcData)
@Serializable data class BitstampTicker(val last: String)

/**
 * BTC/EUR-Tageskurse von Bitstamp (öffentliche API, kein Schlüssel, kein Adressbezug).
 * Kurs je Tag = Schlusskurs der Tageskerze (UTC). Laut BMF sind Tageskurse zulässig, wenn die Methode stetig angewendet wird;
 * die Quelle wird je Kurs gespeichert ("bitstamp-close").
 */
class BitstampPriceSource(private val http: Http, private val baseUrl: String = "https://www.bitstamp.net/api/v2") {
    private val json = Json { ignoreUnknownKeys = true }

    fun dailyClose(from: LocalDate, to: LocalDate): Map<LocalDate, BigDecimal> {
        val result = sortedMapOf<LocalDate, BigDecimal>()
        var start = from
        while (!start.isAfter(to)) {
            val startSec = start.atStartOfDay().toEpochSecond(ZoneOffset.UTC)
            val body = http.get("$baseUrl/ohlc/btceur/?step=86400&limit=1000&start=$startSec", emptyMap())
            val candles = json.decodeFromString(BitstampOhlc.serializer(), body).data.ohlc
            if (candles.isEmpty()) break
            for (c in candles) {
                val day = Instant.ofEpochSecond(c.timestamp.toLong()).atOffset(ZoneOffset.UTC).toLocalDate()
                if (!day.isBefore(from) && !day.isAfter(to)) result[day] = BigDecimal(c.close)
            }
            val last = Instant.ofEpochSecond(candles.maxOf { it.timestamp.toLong() }).atOffset(ZoneOffset.UTC).toLocalDate()
            if (!last.isAfter(start)) break
            start = last.plusDays(1)
        }
        return result
    }

    /**
     * Stundenkurse der letzten [hours] Stunden für die 1T-Ansicht (nicht steuerrelevant, nicht gespeichert).
     * Schlüssel = Ende der Stundenkerze; die laufende Kerze zählt mit ihrem aktuellen Kurs zum Zeitpunkt [now].
     */
    fun hourlyClose(hours: Int = 26, now: Instant = Instant.now()): Map<Instant, BigDecimal> {
        val body = http.get("$baseUrl/ohlc/btceur/?step=3600&limit=$hours", emptyMap())
        return json.decodeFromString(BitstampOhlc.serializer(), body).data.ohlc.associate { c ->
            val end = Instant.ofEpochSecond(c.timestamp.toLong() + 3600)
            (if (end.isAfter(now)) now else end) to BigDecimal(c.close)
        }.toSortedMap()
    }

    fun currentPrice(): BigDecimal =
        BigDecimal(json.decodeFromString(BitstampTicker.serializer(), http.get("$baseUrl/ticker/btceur/", emptyMap())).last)
}
