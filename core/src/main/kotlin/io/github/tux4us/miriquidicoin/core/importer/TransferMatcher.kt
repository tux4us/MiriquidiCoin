package io.github.tux4us.miriquidicoin.core.importer

import io.github.tux4us.miriquidicoin.core.model.EventType
import io.github.tux4us.miriquidicoin.core.model.TransferLink
import io.github.tux4us.miriquidicoin.core.model.TxEvent
import java.time.Duration

/**
 * Schlägt Transfer-Links zwischen eigenen Konten vor (z. B. Pocket → BitBox, WoS on-chain → BitBox).
 * Regeln:
 *  1. Gleicher Tx-Hash in Ausgang und Eingang → sicherer Treffer (confidence 1.0).
 *  2. Sonst: Eingang in anderem Konto, Betrag <= Ausgang und Differenz <= [maxFeeSats],
 *     Eingang zwischen 10 min vor und [maxDelay] nach dem Ausgang. Je kleiner Differenz und Abstand, desto höher die Konfidenz.
 * Vorschläge müssen vom Nutzer bestätigt werden (confirmedByUser = false).
 */
class TransferMatcher(
    private val maxFeeSats: Long = 50_000,
    private val maxDelay: Duration = Duration.ofHours(72),
) {
    fun suggest(events: List<TxEvent>, existing: List<TransferLink> = emptyList()): List<TransferLink> {
        val usedOut = existing.map { it.outEventId }.toMutableSet()
        val usedIn = existing.map { it.inEventId }.toMutableSet()
        val outs = events.filter { it.type == EventType.TRANSFER_OUT && it.id !in usedOut }
        val ins = events.filter { it.type == EventType.TRANSFER_IN && it.id !in usedIn }

        data class Candidate(val out: TxEvent, val inn: TxEvent, val score: Double)

        val candidates = buildList {
            for (o in outs) for (i in ins) {
                if (o.accountId == i.accountId) continue
                if (o.txHash != null && o.txHash == i.txHash) { add(Candidate(o, i, 1.0)); continue }
                val diff = o.amountSats - i.amountSats
                if (diff < 0 || diff > maxFeeSats) continue
                val delay = Duration.between(o.timestamp, i.timestamp)
                if (delay < Duration.ofMinutes(-10) || delay > maxDelay) continue
                val feeScore = 1.0 - diff.toDouble() / (maxFeeSats + 1)
                val timeScore = 1.0 - delay.abs().toMinutes().toDouble() / maxDelay.toMinutes()
                add(Candidate(o, i, (0.5 * feeScore + 0.4 * timeScore).coerceIn(0.0, 0.9)))
            }
        }.sortedByDescending { it.score }

        val result = mutableListOf<TransferLink>()
        for (c in candidates) {
            if (c.out.id in usedOut || c.inn.id in usedIn) continue
            usedOut += c.out.id; usedIn += c.inn.id
            result += TransferLink(c.out.id, c.inn.id, confidence = c.score, confirmedByUser = false)
        }
        return result
    }
}
