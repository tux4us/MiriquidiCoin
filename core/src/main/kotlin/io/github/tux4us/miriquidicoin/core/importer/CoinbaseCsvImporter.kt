package io.github.tux4us.miriquidicoin.core.importer

import io.github.tux4us.miriquidicoin.core.model.EventType
import io.github.tux4us.miriquidicoin.core.model.Network
import io.github.tux4us.miriquidicoin.core.model.TxEvent
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Coinbase "Transaktionsverlauf"-CSV (Berichte → Kontoauszug, CSV) als Ausweichweg zur API.
 * ANNAHME: Spalten "Timestamp, Transaction Type, Asset, Quantity Transacted, Price Currency, Subtotal,
 * Total (inclusive of fees and/or spread), Fees and/or Spread" (Format 2024/2025). Kopfzeilen vor der
 * Tabelle werden übersprungen; Beträge dürfen Währungszeichen enthalten. Bitte mit echter Datei prüfen.
 */
class CoinbaseCsvImporter(private val accountId: String) {

    fun import(csv: String): ImportResult {
        val lines = csv.removePrefix("﻿").lines()
        val headerIdx = lines.indexOfFirst { it.contains("Timestamp") && it.contains("Transaction Type") }
        if (headerIdx < 0) return ImportResult(emptyList(), listOf(ImportIssue(1, "Keine Coinbase-CSV: Kopfzeile mit Timestamp/Transaction Type fehlt")))
        val rows = Csv.parseWithHeader(lines.drop(headerIdx).joinToString("\n"))
        val events = mutableListOf<TxEvent>()
        val issues = mutableListOf<ImportIssue>()
        val raw = mutableMapOf<String, String>()
        rows.forEachIndexed { i, r ->
            val lineNo = headerIdx + i + 2
            if (!r["asset"].equals("BTC", true)) return@forEachIndexed
            val ts = parseTs(r["timestamp"].orEmpty()) ?: run { issues += ImportIssue(lineNo, "Zeitstempel nicht lesbar"); return@forEachIndexed }
            val qty = num(r["quantity transacted"]) ?: run { issues += ImportIssue(lineNo, "Menge fehlt"); return@forEachIndexed }
            val sats = btcToSats(qty.abs().toPlainString())
            val eurRow = r["price currency"].equals("EUR", true)
            val subtotal = if (eurRow) num(r["subtotal"])?.abs() else null
            val total = if (eurRow) num(r["total (inclusive of fees and/or spread)"])?.abs() else null
            val fee = if (eurRow) num(r["fees and/or spread"])?.abs() ?: BigDecimal.ZERO else BigDecimal.ZERO
            val t = r["transaction type"].orEmpty().lowercase()
            val (type, value, feeEur) = when {
                t == "buy" || t == "advanced trade buy" -> Triple(EventType.BUY, subtotal ?: total?.minus(fee), fee)
                t == "sell" || t == "advanced trade sell" -> Triple(EventType.SELL, subtotal ?: total?.plus(fee), fee)
                t == "send" || t == "withdrawal" -> Triple(EventType.TRANSFER_OUT, null, BigDecimal.ZERO)
                t == "receive" || t == "deposit" -> Triple(EventType.TRANSFER_IN, null, BigDecimal.ZERO)
                t.contains("reward") || t.contains("income") || t.contains("staking") || t.contains("learning") -> Triple(EventType.INCOME, subtotal, BigDecimal.ZERO)
                else -> { issues += ImportIssue(lineNo, "Typ '$t' nicht übernommen"); return@forEachIndexed }
            }
            val ext = r["id"].orEmpty().ifBlank { "$ts:$sats:$t" }
            val id = "coinbase-csv:$ext"
            events += TxEvent(
                id = id, accountId = accountId, timestamp = ts, type = type, amountSats = sats, eurValue = value, feeEur = feeEur,
                network = if (type == EventType.TRANSFER_IN || type == EventType.TRANSFER_OUT) Network.ONCHAIN else Network.INTERNAL,
                externalId = id, note = r["notes"].orEmpty().ifBlank { null },
            )
            raw[id] = lines.getOrElse(headerIdx + i + 1) { "" }
        }
        return ImportResult(events, issues, raw)
    }

    private fun num(s: String?): BigDecimal? =
        s?.replace(Regex("[^0-9.,-]"), "")?.replace(",", "")?.takeIf { it.isNotBlank() && it != "-" }?.let { runCatching { BigDecimal(it) }.getOrNull() }

    private fun parseTs(s: String): Instant? {
        val v = s.trim()
        return runCatching { OffsetDateTime.parse(v).toInstant() }.getOrNull()
            ?: runCatching { Instant.parse(v) }.getOrNull()
            ?: runCatching { LocalDateTime.parse(v.removeSuffix(" UTC"), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")).toInstant(ZoneOffset.UTC) }.getOrNull()
    }
}
