package io.github.tux4us.miriquidicoin.core.sync

import io.github.tux4us.miriquidicoin.core.net.Http
import io.github.tux4us.miriquidicoin.core.net.HttpException
import io.github.tux4us.miriquidicoin.core.net.NetworkUnavailableException
import io.github.tux4us.miriquidicoin.core.net.isNetworkProblem
import io.github.tux4us.miriquidicoin.core.net.networkProblemMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate

/** Ergebnis eines Kursabrufs. Teilerfolge sind normal: Tageskurse und aktueller Kurs werden getrennt geholt. */
data class PriceUpdate(
    /** Neue oder korrigierte Tagesschlusskurse (immer Bitstamp, steuerlich stetige Methode). */
    val dailyCloses: Map<LocalDate, BigDecimal>,
    /** Aktueller Kurs und seine Quelle, null wenn keine Quelle erreichbar war. */
    val current: BigDecimal?,
    val currentSource: String?,
    /** Kurze Fehlermeldungen je Quelle (leer = alles geklappt). */
    val problems: List<String>,
) {
    val anySuccess: Boolean get() = dailyCloses.isNotEmpty() || current != null
}

/**
 * Robuster Kursabruf:
 * - Tageskurse nur ab der ersten Lücke bzw. die letzten Tage neu (statt jedes Mal ab 2023), dadurch eine statt mehrerer Anfragen.
 * - Wiederholung bei Zeitüberschreitung, HTTP 429 und 5xx (1 s, 3 s), DNS-Fehler sofort melden.
 * - Aktueller Kurs unabhängig von den Tageskursen; fällt Bitstamp aus, Ausweichquellen Kraken und Coinbase.
 *   Die Ausweichquellen liefern nur den aktuellen Anzeigekurs; Tageskurse für die Steuer bleiben bei Bitstamp (Stetigkeit, BMF).
 */
class PriceUpdater(
    private val http: Http,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val bitstampBase: String = "https://www.bitstamp.net/api/v2",
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Mit Wiederholung abrufen. */
    private val retryingHttp = Http { url, headers -> getWithRetry(url, headers) }

    private fun getWithRetry(url: String, headers: Map<String, String>): String {
        var attempt = 0
        while (true) {
            try {
                return http.get(url, headers)
            } catch (e: IOException) {
                val host = runCatching { java.net.URI(url).host }.getOrNull() ?: "Server"
                if (generateSequence<Throwable>(e) { it.cause }.any { it is java.net.UnknownHostException }) {
                    throw NetworkUnavailableException(host, networkProblemMessage(host, e), e)
                }
                val code = (e as? HttpException)?.code
                val retryable = code == null || code == 429 || code >= 500
                if (!retryable || attempt >= RETRY_WAITS_MS.size) {
                    if (code == null && e.isNetworkProblem()) throw NetworkUnavailableException(host, networkProblemMessage(host, e), e)
                    throw e
                }
                sleep(RETRY_WAITS_MS[attempt++])
            }
        }
    }

    /**
     * @param stored bereits gespeicherte Tagesdaten
     * @param earliest frühester benötigter Tag (erstes Ereignis, mindestens 2023-01-01)
     */
    fun update(stored: Set<LocalDate>, earliest: LocalDate, today: LocalDate): PriceUpdate {
        val problems = mutableListOf<String>()

        val from = fetchFrom(stored, earliest, today)
        val closes = runCatching { BitstampPriceSource(retryingHttp, bitstampBase).dailyClose(from, today) }
            .onFailure { problems += "Tageskurse (Bitstamp): ${short(it)}" }
            .getOrDefault(emptyMap())

        var current: BigDecimal? = null
        var source: String? = null
        for ((name, fetch) in currentSources()) {
            val r = runCatching { fetch() }
            val v = r.getOrNull()
            if (v != null && v.signum() > 0) { current = v; source = name; break }
            problems += "Aktueller Kurs ($name): ${r.exceptionOrNull()?.let(::short) ?: "keine Angabe"}"
        }
        // Hat eine Ausweichquelle geklappt, ist ein Bitstamp-Fehler beim aktuellen Kurs kein Problem mehr
        if (current != null) problems.removeAll { it.startsWith("Aktueller Kurs") }
        return PriceUpdate(closes, current, source, problems)
    }

    private fun currentSources(): List<Pair<String, () -> BigDecimal?>> = listOf(
        "bitstamp-ticker" to { BitstampPriceSource(retryingHttp, bitstampBase).currentPrice() },
        "kraken-ticker" to {
            val body = retryingHttp.get("https://api.kraken.com/0/public/Ticker?pair=XBTEUR", emptyMap())
            val result = json.parseToJsonElement(body).jsonObject["result"]?.jsonObject
            result?.values?.firstOrNull()?.jsonObject?.get("c")?.jsonArray?.get(0)?.jsonPrimitive?.content?.let(::BigDecimal)
        },
        "coinbase-spot" to {
            val body = retryingHttp.get("https://api.coinbase.com/v2/prices/BTC-EUR/spot", emptyMap())
            json.parseToJsonElement(body).jsonObject["data"]?.jsonObject?.get("amount")?.jsonPrimitive?.content?.let(::BigDecimal)
        },
    )

    private fun short(t: Throwable): String = (t.message ?: t.javaClass.simpleName).take(160)

    companion object {
        private val RETRY_WAITS_MS = longArrayOf(1_000, 3_000)

        /**
         * Ab wann Tageskurse geholt werden: erste Lücke seit [earliest], höchstens aber ab 3 Tagen vor heute,
         * damit der laufende Tag und kürzlich vorläufige Werte (Kerze noch offen) aktualisiert werden.
         */
        fun fetchFrom(stored: Set<LocalDate>, earliest: LocalDate, today: LocalDate): LocalDate {
            val recent = today.minusDays(3)
            if (stored.isEmpty()) return minOf(earliest, recent)
            var d = earliest
            while (d.isBefore(recent)) {
                if (d !in stored) return d
                d = d.plusDays(1)
            }
            return recent
        }
    }
}
