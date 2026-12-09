package io.github.tux4us.miriquidicoin.core.report

import io.github.tux4us.miriquidicoin.core.engine.FifoEngine
import io.github.tux4us.miriquidicoin.core.model.EventType
import io.github.tux4us.miriquidicoin.core.model.SATS_PER_BTC
import io.github.tux4us.miriquidicoin.core.model.TransferLink
import io.github.tux4us.miriquidicoin.core.model.TxEvent
import io.github.tux4us.miriquidicoin.core.price.BERLIN
import io.github.tux4us.miriquidicoin.core.price.berlinDate
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.TreeMap

/** Stand des Portfolios (oder eines Kontos) zu einem Zeitpunkt: Tagesende bzw. volle Stunde. */
data class HistoryPoint(
    val time: Instant,
    val date: LocalDate,
    val sats: Long,
    /** Einstandswert (Anschaffungskosten der offenen FIFO-Lots). */
    val costEur: BigDecimal,
    /** Kurs zum Zeitpunkt; bei Tageswerten interpoliert, wenn für den Tag kein Kurs gespeichert ist. */
    val priceEur: BigDecimal,
    /** Marktwert = Bestand × Kurs. */
    val valueEur: BigDecimal,
) {
    val unrealizedEur: BigDecimal get() = valueEur - costEur
}

enum class MarkerKind { BUY, SELL, IN, OUT }

/** Ereignisse eines Abschnitts (Tag bzw. Stunde), zusammengefasst nach Art. [index] = Punkt im Verlauf. */
data class HistoryMarker(val index: Int, val time: Instant, val kind: MarkerKind, val sats: Long, val eur: BigDecimal?, val count: Int)

data class PortfolioHistory(val points: List<HistoryPoint>, val markers: List<HistoryMarker>, val intraday: Boolean = false) {
    val isEmpty: Boolean get() = points.size < 2

    /** Ausschnitt ab [from] (inklusive); Marker-Indizes werden angepasst. */
    fun since(from: LocalDate): PortfolioHistory {
        val start = points.indexOfFirst { !it.date.isBefore(from) }.let { if (it < 0) maxOf(0, points.size - 2) else it }
        val s = if (points.size - start < 2) maxOf(0, points.size - 2) else start
        return PortfolioHistory(points.drop(s), markers.filter { it.index >= s }.map { it.copy(index = it.index - s) }, intraday)
    }

    companion object {
        val EMPTY = PortfolioHistory(emptyList(), emptyList())
    }
}

/** Verlauf gesamt und je Konto (Wallet/Exchange). */
data class PortfolioHistories(val total: PortfolioHistory, val byAccount: Map<String, PortfolioHistory>) {
    fun of(accountId: String?): PortfolioHistory = if (accountId == null) total else byAccount[accountId] ?: PortfolioHistory.EMPTY

    companion object {
        val EMPTY = PortfolioHistories(PortfolioHistory.EMPTY, emptyMap())

        /**
         * Tageswerte vom ersten Ereignis bis [today].
         * Bestand und Einstandswert stammen aus derselben FIFO-Engine wie Portfolio und Steuerreport:
         * Für jeden Tag mit Ereignissen läuft die Engine über alle Ereignisse bis Tagesende, dazwischen bleibt der Stand gleich.
         */
        fun daily(
            events: List<TxEvent>,
            links: List<TransferLink>,
            engine: FifoEngine,
            prices: Map<LocalDate, BigDecimal>,
            today: LocalDate,
        ): PortfolioHistories {
            if (events.isEmpty()) return EMPTY
            val first = events.minOf { it.timestamp }.berlinDate()
            if (first.isAfter(today)) return EMPTY
            val days = generateSequence(first) { it.plusDays(1) }.takeWhile { !it.isAfter(today) }.toList()
            val eventDays = events.map { it.timestamp.berlinDate() }.filter { !it.isAfter(today) }.toSortedSet()
            val states = StateSeries(events, links, engine, eventDays.map { endOfDay(it) })
            val priceAt = PriceCurve(prices)
            val times = days.map { endOfDay(it) }
            return assemble(events, links, states, times, days, { i -> priceAt(days[i]) }, intraday = false) { t -> dayIndex(first, t) }
        }

        /**
         * Stundenwerte der letzten 24 Stunden bis [now] (für die 1T-Ansicht).
         * [hourlyCloses]: Schlusskurs je Zeitpunkt (Ende der Stundenkerze).
         */
        fun intraday(
            events: List<TxEvent>,
            links: List<TransferLink>,
            engine: FifoEngine,
            hourlyCloses: Map<Instant, BigDecimal>,
            now: Instant,
        ): PortfolioHistories {
            if (events.isEmpty() || hourlyCloses.isEmpty()) return EMPTY
            val startHour = now.truncatedTo(ChronoUnit.HOURS).minus(24, ChronoUnit.HOURS)
            val times = (0..24).map { startHour.plus(it.toLong(), ChronoUnit.HOURS) }.filter { it.isBefore(now) } + now
            val states = StateSeries(events, links, engine, times)
            val closes = TreeMap(hourlyCloses)
            fun price(t: Instant) = (closes.floorEntry(t) ?: closes.ceilingEntry(t)).value
            return assemble(events, links, states, times, times.map { it.berlinDate() }, { i -> price(times[i]) }, intraday = true) { t ->
                if (t.isBefore(times.first().minus(1, ChronoUnit.HOURS)) || t.isAfter(now)) -1
                else times.indexOfFirst { !it.isBefore(t) }
            }
        }

        private fun assemble(
            events: List<TxEvent>,
            links: List<TransferLink>,
            states: StateSeries,
            times: List<Instant>,
            dates: List<LocalDate>,
            priceAt: (Int) -> BigDecimal,
            intraday: Boolean,
            indexOf: (Instant) -> Int,
        ): PortfolioHistories {
            val accountIds = events.map { it.accountId }.distinct()
            val prices = times.indices.map(priceAt)
            fun series(accountId: String?): List<HistoryPoint> = times.mapIndexed { i, t ->
                val (sats, cost) = states.at(t, accountId)
                val value = prices[i].multiply(BigDecimal(sats)).divide(BigDecimal(SATS_PER_BTC), 2, RoundingMode.HALF_EVEN)
                HistoryPoint(t, dates[i], sats, cost.setScale(2, RoundingMode.HALF_EVEN), prices[i], value)
            }
            val linkedIds = links.flatMap { listOf(it.outEventId, it.inEventId) }.toSet()
            fun markers(accountId: String?): List<HistoryMarker> = events
                .filter { it.type != EventType.FEE && (accountId == null || it.accountId == accountId) }
                // Gesamtansicht: Transfers zwischen eigenen Konten ohne Punkt; Kontoansicht: als Ein-/Ausgang
                .filter { accountId != null || it.id !in linkedIds }
                .mapNotNull { e -> indexOf(e.timestamp).takeIf { it in times.indices }?.let { it to e } }
                .groupBy { (i, e) -> i to kindOf(e.type) }
                .map { (key, list) ->
                    val es = list.map { it.second }
                    val eurs = es.map { it.eurValue }
                    HistoryMarker(
                        index = key.first, time = es.minOf { it.timestamp }, kind = key.second, sats = es.sumOf { it.amountSats },
                        eur = if (eurs.any { it == null }) null else eurs.fold(BigDecimal.ZERO) { a, v -> a + v!! },
                        count = es.size,
                    )
                }
                .sortedBy { it.index }
            return PortfolioHistories(
                PortfolioHistory(series(null), markers(null), intraday),
                accountIds.associateWith { PortfolioHistory(series(it), markers(it), intraday) },
            )
        }

        private fun endOfDay(d: LocalDate): Instant = d.plusDays(1).atStartOfDay(BERLIN).toInstant().minusNanos(1)
        private fun dayIndex(first: LocalDate, t: Instant) = ChronoUnit.DAYS.between(first, t.berlinDate()).toInt()

        private fun kindOf(t: EventType) = when (t) {
            EventType.BUY -> MarkerKind.BUY
            EventType.SELL, EventType.PAYMENT_OUT -> MarkerKind.SELL
            else -> if (t.isInflow) MarkerKind.IN else MarkerKind.OUT
        }
    }
}

/**
 * FIFO-Stand (Bestand, Einstand) je Konto zu Stichzeitpunkten. Zwischen Stichzeitpunkten bleibt der letzte Stand gültig.
 * Ein verknüpfter Transfer-Eingang wird mit seinem Ausgang aufgenommen, weil die Engine Lots beim Ausgang umbucht.
 */
private class StateSeries(events: List<TxEvent>, links: List<TransferLink>, engine: FifoEngine, cutoffs: List<Instant>) {
    private val states = TreeMap<Instant, Map<String, Pair<Long, BigDecimal>>>()

    init {
        val sorted = events.sortedBy { it.timestamp }
        val linkedInFor = links.associate { it.outEventId to it.inEventId }
        val byId = events.associateBy { it.id }
        val included = LinkedHashMap<String, TxEvent>()
        var next = 0
        var lastSize = -1
        for (cut in cutoffs.sorted()) {
            while (next < sorted.size && !sorted[next].timestamp.isAfter(cut)) {
                val e = sorted[next++]
                included[e.id] = e
                linkedInFor[e.id]?.let { inId -> byId[inId]?.let { included[it.id] = it } }
            }
            if (included.size == lastSize) continue // nichts Neues seit dem letzten Stichzeitpunkt
            lastSize = included.size
            val r = engine.run(included.values.toList(), links)
            states[cut] = r.openLots.groupBy { it.accountId }
                .mapValues { (_, lots) -> lots.sumOf { it.remainingSats } to lots.fold(BigDecimal.ZERO) { a, l -> a + l.costEur } }
        }
    }

    fun at(t: Instant, accountId: String?): Pair<Long, BigDecimal> {
        val s = states.floorEntry(t)?.value ?: return 0L to BigDecimal.ZERO
        return if (accountId != null) s[accountId] ?: (0L to BigDecimal.ZERO)
        else s.values.fold(0L to BigDecimal.ZERO) { a, v -> (a.first + v.first) to (a.second + v.second) }
    }
}

/** Tageskurs mit linearer Interpolation zwischen gespeicherten Kursen (z. B. monatliche Beispielkurse). */
internal class PriceCurve(prices: Map<LocalDate, BigDecimal>) {
    private val map = TreeMap(prices)

    operator fun invoke(d: LocalDate): BigDecimal {
        map[d]?.let { return it }
        val lo = map.floorEntry(d)
        val hi = map.ceilingEntry(d)
        return when {
            lo == null && hi == null -> BigDecimal.ZERO
            lo == null -> hi.value
            hi == null -> lo.value
            else -> {
                val span = ChronoUnit.DAYS.between(lo.key, hi.key).toBigDecimal()
                val pos = ChronoUnit.DAYS.between(lo.key, d).toBigDecimal()
                (lo.value + (hi.value - lo.value).multiply(pos).divide(span, MathContext.DECIMAL64)).setScale(2, RoundingMode.HALF_EVEN)
            }
        }
    }
}
