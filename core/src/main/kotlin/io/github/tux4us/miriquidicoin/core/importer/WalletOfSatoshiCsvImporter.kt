package io.github.tux4us.miriquidicoin.core.importer

import io.github.tux4us.miriquidicoin.core.model.EventType
import io.github.tux4us.miriquidicoin.core.model.Network
import io.github.tux4us.miriquidicoin.core.model.TxEvent
import java.time.Instant

/**
 * Wallet of Satoshi, CSV-Export (Self-Custody), Format vom Nutzer bereitgestellt:
 * Timestamp,Type,Currency,Amount,Fee,Fee Currency,status,Address,Description,transactionId,pointOfSale,Location
 *
 * - Timestamp: Unix-Zeit in Millisekunden (UTC)
 * - Type: Deposit | Spend
 * - Currency: BTC (on-chain) | LIGHTNING. Asset ist immer BTC.
 * - Nur status = PAID wird importiert.
 * - Kein EUR-Wert: Die Engine bewertet mit dem Tageskurs.
 *
 * Abbildung:
 * - Deposit → TRANSFER_IN. Ohne Gegenstück in einem eigenen Konto meldet die Engine es in der Prüfliste.
 * - Spend BTC (on-chain) → TRANSFER_OUT (kann zur BitBox gehen; TransferMatcher prüft per Tx-Hash/Betrag).
 * - Spend LIGHTNING → PAYMENT_OUT (Zahlung = Veräußerung). Der Nutzer kann es in der Prüfliste umklassifizieren.
 */
class WalletOfSatoshiCsvImporter(private val accountId: String) {

    fun import(csv: String): ImportResult {
        val events = mutableListOf<TxEvent>()
        val issues = mutableListOf<ImportIssue>()
        val raw = mutableMapOf<String, String>()
        val lines = csv.removePrefix("﻿").lines()
        val rows = Csv.parseWithHeader(csv)
        if (rows.isNotEmpty() && "timestamp" !in rows.first()) {
            return ImportResult(emptyList(), listOf(ImportIssue(1, "Keine Wallet-of-Satoshi-CSV: Spalte Timestamp fehlt")))
        }
        rows.forEachIndexed { idx, r ->
            val lineNo = idx + 2
            val status = r["status"].orEmpty()
            if (!status.equals("PAID", ignoreCase = true)) {
                issues += ImportIssue(lineNo, "Übersprungen: status=$status")
                return@forEachIndexed
            }
            val ts = r["timestamp"]?.toLongOrNull()
            if (ts == null) {
                issues += ImportIssue(lineNo, "Ungültiger Timestamp"); return@forEachIndexed
            }
            val amount = r["amount"].orEmpty()
            if (amount.isBlank()) {
                issues += ImportIssue(lineNo, "Betrag fehlt, Zeile übersprungen"); return@forEachIndexed
            }
            val sats = runCatching { btcToSats(amount) }.getOrElse {
                issues += ImportIssue(lineNo, "Ungültiger Betrag '$amount'"); return@forEachIndexed
            }
            val feeSats = r["fee"].orEmpty().takeIf { it.isNotBlank() }?.let { runCatching { btcToSats(it) }.getOrNull() } ?: 0L
            val network = if (r["currency"].equals("LIGHTNING", ignoreCase = true)) Network.LIGHTNING else Network.ONCHAIN
            val txId = r["transactionid"].orEmpty().ifBlank { null }
            // Ohne transactionId dient (Zeit, Betrag) als Duplikatschlüssel
            val externalId = "wos:" + (txId ?: "$ts:$sats:${r["type"]}")
            val type = when {
                r["type"].equals("Deposit", true) -> EventType.TRANSFER_IN
                r["type"].equals("Spend", true) && network == Network.LIGHTNING -> EventType.PAYMENT_OUT
                r["type"].equals("Spend", true) -> EventType.TRANSFER_OUT
                else -> { issues += ImportIssue(lineNo, "Unbekannter Typ '${r["type"]}'"); return@forEachIndexed }
            }
            events += TxEvent(
                id = externalId,
                accountId = accountId,
                timestamp = Instant.ofEpochMilli(ts),
                type = type,
                amountSats = sats,
                feeSats = feeSats,
                network = network,
                txHash = if (network == Network.ONCHAIN) txId else null,
                externalId = externalId,
                note = r["description"].orEmpty().ifBlank { null },
            )
            raw[externalId] = lines.getOrElse(idx + 1) { "" }
        }
        return ImportResult(events.distinctBy { it.externalId }, issues, raw)
    }
}
