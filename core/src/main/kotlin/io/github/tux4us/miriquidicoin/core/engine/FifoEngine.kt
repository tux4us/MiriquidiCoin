package io.github.tux4us.miriquidicoin.core.engine

import io.github.tux4us.miriquidicoin.core.model.EventType
import io.github.tux4us.miriquidicoin.core.model.SATS_PER_BTC
import io.github.tux4us.miriquidicoin.core.model.TransferLink
import io.github.tux4us.miriquidicoin.core.model.TxEvent
import io.github.tux4us.miriquidicoin.core.price.PriceProvider
import io.github.tux4us.miriquidicoin.core.price.berlinDate
import io.github.tux4us.miriquidicoin.core.tax.TaxBucket
import io.github.tux4us.miriquidicoin.core.tax.TaxRuleSetResolver
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.temporal.ChronoUnit

/** Ein Anschaffungsposten (abgeleitete Tabelle lot). */
data class Lot(
    val id: String,
    val accountId: String,
    val acquiredAt: Instant,
    val originalSats: Long,
    val remainingSats: Long,
    /** Anschaffungskosten des Restbestands in EUR. */
    val costEur: BigDecimal,
    val origin: EventType,
    val sourceEventId: String,
) {
    /** Erster Tag, an dem eine Veräußerung nach § 23 steuerfrei wäre (Europe/Berlin). */
    val taxFreeFrom get() = acquiredAt.berlinDate().plusYears(1).plusDays(1)
}

/** Zuordnung einer Veräußerung zu einem Lot (abgeleitete Tabelle disposal). */
data class Disposal(
    val eventId: String,
    val eventType: EventType,
    val accountId: String,
    /** null = ungedeckter Abgang (kein Lot vorhanden, Anschaffungskosten 0 €). */
    val lotId: String?,
    val acquiredAt: Instant,
    val disposedAt: Instant,
    val sats: Long,
    val proceedsEur: BigDecimal,
    val costEur: BigDecimal,
    val holdingDays: Long,
    val bucket: TaxBucket,
    val ruleSetId: String,
    /** true, wenn diese Disposal eine in BTC bezahlte Gebühr ist. */
    val isFee: Boolean = false,
) {
    val gainEur: BigDecimal get() = proceedsEur - costEur
    val uncovered: Boolean get() = lotId == null
}

/** Zufluss nach § 22 Nr. 3 EStG. */
data class IncomeRecord(val eventId: String, val timestamp: Instant, val sats: Long, val valueEur: BigDecimal)

enum class WarningCode {
    MISSING_PRICE,
    UNCOVERED_DISPOSAL,
    UNMATCHED_TRANSFER_IN,
    UNMATCHED_TRANSFER_OUT,
    UNCLASSIFIED_INFLOW,
    GIFT_IN_CHECK,
    INVALID_LINK,
    TRANSFER_AMOUNT_MISMATCH,
}

data class EngineWarning(val code: WarningCode, val eventId: String?, val message: String, val timestamp: Instant? = null)

data class EngineResult(
    val openLots: List<Lot>,
    val disposals: List<Disposal>,
    val incomes: List<IncomeRecord>,
    val warnings: List<EngineWarning>,
) {
    fun lotsOf(accountId: String) = openLots.filter { it.accountId == accountId }
    fun holdingSats(accountId: String? = null) =
        openLots.filter { accountId == null || it.accountId == accountId }.sumOf { it.remainingSats }
}

/**
 * Reine Kotlin-Engine: spielt alle Ereignisse chronologisch ab, führt eine FIFO-Queue je Konto
 * (FIFO je Wallet, vom Nutzer bestätigt) und erzeugt Lots, Disposals und Einkünfte.
 *
 * Deterministisch: gleiche Eingaben ergeben immer dasselbe Ergebnis.
 *
 * Annahmen (im Code markiert, mit Steuerberater zu prüfen):
 *  - G1: In BTC bezahlte Gebühren sind ein eigener Abgang zum Marktwert (eigene Disposal, isFee = true).
 *        Bei Verkauf/Zahlung mindert ihr Marktwert zusätzlich den Erlös der Haupt-Tx (Werbungskosten).
 *  - G2: Ein Transfer-Ausgang ohne bestätigtes Gegenstück wird konservativ als Veräußerung zum Marktwert
 *        behandelt und landet in der Prüfliste.
 *  - G3: Wird bei einem verknüpften Transfer weniger empfangen als gesendet, ist die Differenz Gebühr (G1).
 *  - G4: Bei gleichem Zeitstempel werden Zugänge vor Abgängen verarbeitet.
 */
class FifoEngine(
    private val rules: TaxRuleSetResolver,
    private val prices: PriceProvider,
) {
    private class MutableLot(
        val id: String,
        val accountId: String,
        val acquiredAt: Instant,
        val originalSats: Long,
        var remainingSats: Long,
        var costEur: BigDecimal,
        val origin: EventType,
        val sourceEventId: String,
        val seq: Long,
    ) {
        fun snapshot() = Lot(id, accountId, acquiredAt, originalSats, remainingSats, costEur.setScale(2, RoundingMode.HALF_EVEN), origin, sourceEventId)
    }

    private data class Part(val lot: MutableLot?, val acquiredAt: Instant, val sats: Long, val cost: BigDecimal)

    fun run(events: List<TxEvent>, links: List<TransferLink> = emptyList()): EngineResult {
        val byId = events.associateBy { it.id }
        val warnings = mutableListOf<EngineWarning>()
        val disposals = mutableListOf<Disposal>()
        val incomes = mutableListOf<IncomeRecord>()
        val queues = mutableMapOf<String, MutableList<MutableLot>>()
        var seq = 0L

        // Gültige Links: Ausgang -> Eingang, jeweils höchstens einmal verwendet
        val outToIn = mutableMapOf<String, TxEvent>()
        val linkedIns = mutableSetOf<String>()
        for (link in links) {
            val out = byId[link.outEventId]
            val inn = byId[link.inEventId]
            val valid = out != null && inn != null &&
                out.type == EventType.TRANSFER_OUT && inn.type == EventType.TRANSFER_IN &&
                out.accountId != inn.accountId && out.id !in outToIn && inn.id !in linkedIns
            if (!valid) {
                warnings += EngineWarning(WarningCode.INVALID_LINK, link.outEventId, "Ungültiger Transfer-Link ${link.outEventId} -> ${link.inEventId}")
                continue
            }
            outToIn[out!!.id] = inn!!
            linkedIns += inn.id
        }

        fun queue(accountId: String) = queues.getOrPut(accountId) { mutableListOf() }

        fun insertLot(lot: MutableLot) {
            val q = queue(lot.accountId)
            // FIFO nach Anschaffungszeitpunkt; umgezogene Lots behalten ihr Originaldatum
            val idx = q.indexOfFirst { it.acquiredAt > lot.acquiredAt || (it.acquiredAt == lot.acquiredAt && it.seq > lot.seq) }
            if (idx < 0) q += lot else q.add(idx, lot)
        }

        fun marketValue(e: TxEvent, sats: Long): BigDecimal {
            val price = prices.eurPerBtc(e.timestamp.berlinDate())
            if (price == null) {
                warnings += EngineWarning(WarningCode.MISSING_PRICE, e.id, "Kein BTC/EUR-Kurs für ${e.timestamp.berlinDate()}", e.timestamp)
                return BigDecimal.ZERO
            }
            return price.multiply(BigDecimal(sats)).divide(BigDecimal(SATS_PER_BTC), 8, RoundingMode.HALF_EVEN)
        }

        /** Wert der Hauptbewegung: echter EUR-Betrag der Quelle, sonst Tageskurs. */
        fun eventValue(e: TxEvent): BigDecimal = e.eurValue ?: marketValue(e, e.amountSats)

        fun consume(accountId: String, sats: Long, e: TxEvent): List<Part> {
            val q = queue(accountId)
            val parts = mutableListOf<Part>()
            var left = sats
            while (left > 0 && q.isNotEmpty()) {
                val lot = q.first()
                val take = minOf(left, lot.remainingSats)
                val cost = if (take == lot.remainingSats) lot.costEur
                else lot.costEur.multiply(BigDecimal(take)).divide(BigDecimal(lot.remainingSats), 8, RoundingMode.HALF_EVEN)
                lot.remainingSats -= take
                lot.costEur -= cost
                parts += Part(lot, lot.acquiredAt, take, cost)
                if (lot.remainingSats == 0L) q.removeAt(0)
                left -= take
            }
            if (left > 0) {
                warnings += EngineWarning(
                    WarningCode.UNCOVERED_DISPOSAL, e.id,
                    "Abgang von $left sats ohne Bestand in Konto $accountId. Anschaffungskosten 0 € angesetzt. Fehlt ein Konto oder Transfer-Link?",
                    e.timestamp,
                )
                parts += Part(null, e.timestamp, left, BigDecimal.ZERO)
            }
            return parts
        }

        fun dispose(e: TxEvent, parts: List<Part>, totalProceeds: BigDecimal, isFee: Boolean) {
            val totalSats = parts.sumOf { it.sats }
            var allocated = BigDecimal.ZERO
            parts.forEachIndexed { i, p ->
                val proceeds = if (i == parts.lastIndex) totalProceeds - allocated
                else totalProceeds.multiply(BigDecimal(p.sats)).divide(BigDecimal(totalSats), 8, RoundingMode.HALF_EVEN)
                allocated += proceeds
                val rule = rules.forAcquisition(p.acquiredAt)
                disposals += Disposal(
                    eventId = e.id,
                    eventType = e.type,
                    accountId = e.accountId,
                    lotId = p.lot?.id,
                    acquiredAt = p.acquiredAt,
                    disposedAt = e.timestamp,
                    sats = p.sats,
                    proceedsEur = proceeds,
                    costEur = p.cost,
                    holdingDays = ChronoUnit.DAYS.between(p.acquiredAt.berlinDate(), e.timestamp.berlinDate()),
                    bucket = rule.classify(p.acquiredAt, e.timestamp),
                    ruleSetId = rule.id,
                    isFee = isFee,
                )
            }
        }

        /** G1: BTC-Gebühr als eigene Disposal zum Marktwert. Gibt den Marktwert zurück. */
        fun disposeFee(e: TxEvent, feeSats: Long): BigDecimal {
            if (feeSats <= 0) return BigDecimal.ZERO
            val value = marketValue(e, feeSats)
            dispose(e, consume(e.accountId, feeSats, e), value, isFee = true)
            return value
        }

        fun addLot(e: TxEvent, accountId: String, sats: Long, cost: BigDecimal, acquiredAt: Instant = e.timestamp) {
            if (sats <= 0) return
            insertLot(MutableLot("${e.id}#${seq}", accountId, acquiredAt, sats, sats, cost, e.type, e.id, seq++))
        }

        val ordered = events.sortedWith(
            compareBy<TxEvent> { it.timestamp }.thenBy { if (it.type.isInflow) 0 else 1 }.thenBy { it.id },
        )

        for (e in ordered) {
            when (e.type) {
                EventType.BUY -> addLot(e, e.accountId, e.amountSats, eventValue(e) + e.feeEur)

                EventType.INCOME -> {
                    val value = eventValue(e)
                    incomes += IncomeRecord(e.id, e.timestamp, e.amountSats, value)
                    addLot(e, e.accountId, e.amountSats, value)
                }

                EventType.UNKNOWN_IN -> {
                    warnings += EngineWarning(WarningCode.UNCLASSIFIED_INFLOW, e.id, "Eingang unbekannter Herkunft: bitte als Kauf, Einkunft, Schenkung oder Transfer einordnen", e.timestamp)
                    addLot(e, e.accountId, e.amountSats, eventValue(e))
                }

                EventType.GIFT_IN -> {
                    warnings += EngineWarning(WarningCode.GIFT_IN_CHECK, e.id, "Schenkung: Anschaffungsdatum und -kosten des Schenkers übernehmen (§ 23 Abs. 1 S. 3 EStG). Vorläufig Marktwert.", e.timestamp)
                    addLot(e, e.accountId, e.amountSats, eventValue(e))
                }

                EventType.TRANSFER_IN -> if (e.id !in linkedIns) {
                    warnings += EngineWarning(WarningCode.UNMATCHED_TRANSFER_IN, e.id, "Eingang ohne verknüpften Ausgang: vorläufig Anschaffung zum Marktwert", e.timestamp)
                    addLot(e, e.accountId, e.amountSats, marketValue(e, e.amountSats))
                } // verknüpfte Eingänge wurden beim Ausgang bereits verbucht

                EventType.SELL, EventType.PAYMENT_OUT -> {
                    val feeValue = disposeFeeLater(e)
                    val proceeds = eventValue(e) - e.feeEur - feeValue
                    dispose(e, consume(e.accountId, e.amountSats, e), proceeds, isFee = false)
                    disposeFee(e, e.feeSats)
                }

                EventType.FEE -> disposeFee(e, e.amountSats + e.feeSats)

                EventType.GIFT_OUT -> {
                    consume(e.accountId, e.amountSats, e) // Abgang ohne Veräußerung
                    disposeFee(e, e.feeSats)
                }

                EventType.TRANSFER_OUT -> {
                    val inn = outToIn[e.id]
                    if (inn == null) {
                        // G2: konservativ als Veräußerung
                        warnings += EngineWarning(WarningCode.UNMATCHED_TRANSFER_OUT, e.id, "Ausgang ohne Gegenstück in eigenem Konto: vorläufig als Veräußerung zum Marktwert gewertet", e.timestamp)
                        dispose(e, consume(e.accountId, e.amountSats, e), marketValue(e, e.amountSats), isFee = false)
                        disposeFee(e, e.feeSats)
                    } else {
                        val moved = minOf(e.amountSats, inn.amountSats)
                        val implicitFee = e.amountSats - moved // G3
                        if (inn.amountSats > e.amountSats) {
                            warnings += EngineWarning(WarningCode.TRANSFER_AMOUNT_MISMATCH, inn.id, "Eingang größer als Ausgang: Differenz wird als Zugang zum Marktwert gebucht", inn.timestamp)
                            addLot(inn, inn.accountId, inn.amountSats - e.amountSats, marketValue(inn, inn.amountSats - e.amountSats))
                        }
                        for (p in consume(e.accountId, moved, e)) {
                            // Lot zieht mit Originaldatum und anteiligen Kosten ins Zielkonto um
                            insertLot(MutableLot("${p.lot?.id ?: e.id}>${inn.accountId}#$seq", inn.accountId, p.acquiredAt, p.sats, p.sats, p.cost, p.lot?.origin ?: EventType.TRANSFER_IN, p.lot?.sourceEventId ?: e.id, seq++))
                        }
                        // Gebühr nur einmal: Manche Quellen melden den Betrag inkl. Gebühr (dann ist implicitFee == feeSats)
                        disposeFee(e, if (e.feeSats > 0 && implicitFee == e.feeSats) e.feeSats else implicitFee + e.feeSats)
                    }
                }
            }
        }

        return EngineResult(
            openLots = queues.values.flatten().filter { it.remainingSats > 0 }.sortedWith(compareBy({ it.accountId }, { it.acquiredAt }, { it.seq })).map { it.snapshot() },
            disposals = disposals.map { it.copy(proceedsEur = it.proceedsEur.setScale(2, RoundingMode.HALF_EVEN), costEur = it.costEur.setScale(2, RoundingMode.HALF_EVEN)) },
            incomes = incomes.map { it.copy(valueEur = it.valueEur.setScale(2, RoundingMode.HALF_EVEN)) },
            warnings = warnings,
        )
    }

    /** G1: Marktwert der BTC-Gebühr einer Verkaufs-/Zahlungs-Tx als Werbungskosten (ohne Kurswarnung doppelt zu erzeugen). */
    private fun disposeFeeLater(e: TxEvent): BigDecimal {
        if (e.feeSats <= 0) return BigDecimal.ZERO
        val price = prices.eurPerBtc(e.timestamp.berlinDate()) ?: return BigDecimal.ZERO
        return price.multiply(BigDecimal(e.feeSats)).divide(BigDecimal(SATS_PER_BTC), 8, RoundingMode.HALF_EVEN)
    }
}
