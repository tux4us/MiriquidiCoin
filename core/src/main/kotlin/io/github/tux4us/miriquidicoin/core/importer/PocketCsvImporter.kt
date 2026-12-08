package io.github.tux4us.miriquidicoin.core.importer

import io.github.tux4us.miriquidicoin.core.model.EventType
import io.github.tux4us.miriquidicoin.core.model.Network
import io.github.tux4us.miriquidicoin.core.model.TxEvent
import java.math.BigDecimal
import java.time.Instant
import java.time.OffsetDateTime

/**
 * STUB / ANNAHME: Pocket (pocketbitcoin.com) CSV-Export unter Account → Transactions.
 *
 * Das echte Spaltenformat liegt noch nicht vor. Die Spaltennamen unten sind angenommen und
 * über [Columns] austauschbar. Bitte eine anonymisierte Beispieldatei bereitstellen, dann wird
 * das Mapping angepasst und mit einem Test abgesichert.
 *
 * Fachlich (bestätigt): Pocket-Käufe werden direkt an die BitBox ausgezahlt. Pro Kauf entstehen daher
 * zwei Ereignisse im Pocket-Konto: BUY (Anschaffung, EUR-Kosten inkl. Gebühr) und TRANSFER_OUT
 * (Auszahlung). Der TransferMatcher verknüpft den Ausgang mit dem Eingang auf der BitBox,
 * dadurch zieht das Lot mit Originaldatum und Kosten auf die BitBox um.
 */
class PocketCsvImporter(
    private val accountId: String,
    private val columns: Columns = Columns(),
) {
    data class Columns(
        val type: String = "type",
        val date: String = "date",
        val reference: String = "reference",
        val btcAmount: String = "value.amount",
        val eurCost: String = "cost.amount",
        val eurFee: String = "fee.amount",
        val txHash: String = "txid",
        val buyTypes: Set<String> = setOf("exchange", "buy", "purchase"),
    )

    fun import(csv: String): ImportResult {
        val events = mutableListOf<TxEvent>()
        val issues = mutableListOf<ImportIssue>()
        Csv.parseWithHeader(csv).forEachIndexed { idx, r ->
            val lineNo = idx + 2
            val type = r[columns.type].orEmpty().lowercase()
            if (type !in columns.buyTypes) {
                issues += ImportIssue(lineNo, "Typ '$type' noch nicht unterstützt (Stub)"); return@forEachIndexed
            }
            val ts = runCatching { OffsetDateTime.parse(r[columns.date]).toInstant() }.getOrElse {
                issues += ImportIssue(lineNo, "Datum nicht lesbar: ${r[columns.date]}"); return@forEachIndexed
            }
            val sats = runCatching { btcToSats(r[columns.btcAmount].orEmpty()) }.getOrElse {
                issues += ImportIssue(lineNo, "BTC-Menge nicht lesbar"); return@forEachIndexed
            }
            val cost = r[columns.eurCost]?.toBigDecimalOrNull()
            val fee = r[columns.eurFee]?.toBigDecimalOrNull() ?: BigDecimal.ZERO
            val ref = r[columns.reference].orEmpty().ifBlank { "$ts:$sats" }
            events += TxEvent(
                id = "pocket:$ref:buy", accountId = accountId, timestamp = ts, type = EventType.BUY,
                amountSats = sats, eurValue = cost, feeEur = fee, network = Network.INTERNAL, externalId = "pocket:$ref:buy",
            )
            events += TxEvent(
                id = "pocket:$ref:out", accountId = accountId, timestamp = ts.plusSeconds(1), type = EventType.TRANSFER_OUT,
                amountSats = sats, network = Network.ONCHAIN, txHash = r[columns.txHash].orEmpty().ifBlank { null },
                externalId = "pocket:$ref:out", note = "Auszahlung an BitBox",
            )
        }
        return ImportResult(events, issues)
    }

    private fun String.toBigDecimalOrNull() = trim().replace(',', '.').takeIf { it.isNotEmpty() }?.let { runCatching { BigDecimal(it) }.getOrNull() }
}
