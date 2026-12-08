package io.github.tux4us.miriquidicoin.core.importer

import io.github.tux4us.miriquidicoin.core.model.SATS_PER_BTC
import io.github.tux4us.miriquidicoin.core.model.TxEvent
import java.math.BigDecimal
import java.math.RoundingMode

/** Minimaler RFC-4180-CSV-Leser (Anführungszeichen, eingebettete Kommas und Zeilenumbrüche). */
object Csv {
    fun parse(text: String, delimiter: Char = ','): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        val s = text.removePrefix("﻿")
        while (i < s.length) {
            val c = s[i]
            when {
                inQuotes && c == '"' && i + 1 < s.length && s[i + 1] == '"' -> { cell.append('"'); i++ }
                c == '"' -> inQuotes = !inQuotes
                !inQuotes && c == delimiter -> { row += cell.toString(); cell.clear() }
                !inQuotes && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && i + 1 < s.length && s[i + 1] == '\n') i++
                    row += cell.toString(); cell.clear()
                    if (row.any { it.isNotBlank() }) rows += row.toList()
                    row.clear()
                }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row += cell.toString()
            if (row.any { it.isNotBlank() }) rows += row.toList()
        }
        return rows
    }

    /** Zeilen als Map Spaltenname → Wert (Spaltennamen ohne Groß-/Kleinschreibung). */
    fun parseWithHeader(text: String, delimiter: Char = ','): List<Map<String, String>> {
        val rows = parse(text, delimiter)
        if (rows.isEmpty()) return emptyList()
        val header = rows.first().map { it.trim().lowercase() }
        return rows.drop(1).map { r -> header.mapIndexed { idx, h -> h to (r.getOrNull(idx)?.trim() ?: "") }.toMap() }
    }
}

/** "0.00012345" BTC → 12345 sats. Mehr als 8 Nachkommastellen (z. B. msat bei Lightning) werden gerundet. */
fun btcToSats(btc: String): Long =
    BigDecimal(btc.trim().replace(',', '.')).movePointRight(8).setScale(0, RoundingMode.HALF_EVEN).longValueExact()

fun satsToBtc(sats: Long): BigDecimal = BigDecimal(sats).divide(BigDecimal(SATS_PER_BTC)).setScale(8)

data class ImportIssue(val line: Int, val message: String)

data class ImportResult(
    val events: List<TxEvent>,
    val issues: List<ImportIssue>,
    /** Unveränderte Rohzeilen als Beleg (Tabelle raw_record). Schlüssel = externalId. */
    val rawRecords: Map<String, String> = emptyMap(),
)
