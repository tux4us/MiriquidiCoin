package io.github.tux4us.miriquidicoin.core.importer

import io.github.tux4us.miriquidicoin.core.model.EventType
import io.github.tux4us.miriquidicoin.core.model.TransferLink
import io.github.tux4us.miriquidicoin.core.model.TxEvent
import java.time.Duration

/**
 * Verknüpft Ausgänge und Eingänge zwischen eigenen Konten (z. B. Pocket → BitBox, Coinbase → BitBox).
 *
 * Regeln:
 *  1. Gleicher Tx-Hash in Ausgang und Eingang → sicherer Treffer ([HASH_CONFIDENCE], sofort wirksam).
 *  2. Sonst: Eingang in anderem Konto, Betrag <= Ausgang, Differenz <= max([maxFeeSats], Gebühr des Ausgangs),
 *     Eingang zwischen 10 min vor und [maxDelay] nach dem Ausgang.
 *  3. Automatisch wirksam ([AUTO_CONFIDENCE]) wird ein Treffer nach Regel 2, wenn er eindeutig ist:
 *     Der Betrag passt exakt (Eingang = Ausgang, oder Eingang = Ausgang − bekannte Gebühr) und weder Ausgang
 *     noch Eingang haben einen zweiten exakten Kandidaten, und der Abstand ist höchstens [autoDelay].
 *     Typisch: Pocket-Auszahlung 114.569 sats → BitBox-Eingang 114.569 sats wenige Stunden später.
 *  4. Alle übrigen Treffer sind Vorschläge (< [AUTO_CONFIDENCE]), die der Nutzer bestätigt oder ablehnt.
 *
 * Abgelehnte Paare (confidence < 0 in [existing]) werden nie wieder vorgeschlagen; die beiden Ereignisse
 * bleiben aber für andere Paarungen frei.
 */
class TransferMatcher(
    private val maxFeeSats: Long = 50_000,
    private val maxDelay: Duration = Duration.ofHours(72),
    private val autoDelay: Duration = Duration.ofHours(72),
) {
    fun suggest(events: List<TxEvent>, existing: List<TransferLink> = emptyList()): List<TransferLink> {
        val rejected = existing.filter { it.isRejected }.map { it.outEventId to it.inEventId }.toSet()
        val usedOut = existing.filterNot { it.isRejected }.map { it.outEventId }.toMutableSet()
        val usedIn = existing.filterNot { it.isRejected }.map { it.inEventId }.toMutableSet()
        val outs = events.filter { it.type == EventType.TRANSFER_OUT && it.id !in usedOut }
        val ins = events.filter { it.type == EventType.TRANSFER_IN && it.id !in usedIn }

        data class Candidate(val out: TxEvent, val inn: TxEvent, val score: Double, val hash: Boolean, val exact: Boolean, val delay: Duration)

        val candidates = buildList {
            for (o in outs) for (i in ins) {
                if (o.accountId == i.accountId || (o.id to i.id) in rejected) continue
                val delay = Duration.between(o.timestamp, i.timestamp)
                if (o.txHash != null && i.txHash != null && o.txHash.equals(i.txHash, ignoreCase = true)) {
                    add(Candidate(o, i, HASH_CONFIDENCE, hash = true, exact = true, delay = delay)); continue
                }
                if (o.txHash != null && i.txHash != null) continue // beide Hashes bekannt, aber verschieden
                val diff = o.amountSats - i.amountSats
                if (diff < 0 || diff > maxOf(maxFeeSats, o.feeSats)) continue
                if (delay < Duration.ofMinutes(-10) || delay > maxDelay) continue
                val exact = diff == 0L || (o.feeSats > 0 && diff == o.feeSats)
                val feeScore = if (exact) 1.0 else 1.0 - diff.toDouble() / (maxFeeSats + 1)
                val timeScore = 1.0 - delay.abs().toMinutes().toDouble() / maxDelay.toMinutes().coerceAtLeast(1)
                add(Candidate(o, i, (0.5 * feeScore + 0.4 * timeScore).coerceIn(0.0, MAX_SUGGESTION), hash = false, exact = exact, delay = delay))
            }
        }.sortedWith(compareByDescending<Candidate> { it.hash }.thenByDescending { it.exact }.thenByDescending { it.score }.thenBy { it.delay.abs() })

        val exactPerOut = candidates.filter { it.exact && !it.hash }.groupingBy { it.out.id }.eachCount()
        val exactPerIn = candidates.filter { it.exact && !it.hash }.groupingBy { it.inn.id }.eachCount()

        val result = mutableListOf<TransferLink>()
        for (c in candidates) {
            if (c.out.id in usedOut || c.inn.id in usedIn) continue
            usedOut += c.out.id; usedIn += c.inn.id
            val auto = !c.hash && c.exact && exactPerOut[c.out.id] == 1 && exactPerIn[c.inn.id] == 1 &&
                !c.delay.isNegative && c.delay <= autoDelay
            val confidence = when {
                c.hash -> HASH_CONFIDENCE
                auto -> AUTO_CONFIDENCE
                else -> c.score
            }
            result += TransferLink(c.out.id, c.inn.id, confidence = confidence, confirmedByUser = false)
        }
        return result
    }

    companion object {
        const val HASH_CONFIDENCE = 1.0
        /** Ab dieser Konfidenz zählt ein Link ohne Bestätigung (eindeutiger, exakter Treffer). */
        const val AUTO_CONFIDENCE = 0.95
        const val MAX_SUGGESTION = 0.9
        /** Konfidenz eines vom Nutzer abgelehnten Paars. */
        const val REJECTED = -1.0
    }
}

/** Abgelehnter Vorschlag: wird nie wieder vorgeschlagen. */
val TransferLink.isRejected: Boolean get() = confidence < 0
/** Wirksam für die Steuerberechnung: bestätigt, gleicher Tx-Hash oder eindeutiger exakter Treffer. */
val TransferLink.isActive: Boolean get() = !isRejected && (confirmedByUser || confidence >= TransferMatcher.AUTO_CONFIDENCE)
