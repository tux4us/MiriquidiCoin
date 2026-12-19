package io.github.tux4us.miriquidicoin.core.importer

import io.github.tux4us.miriquidicoin.core.model.EventType
import io.github.tux4us.miriquidicoin.core.model.Network
import io.github.tux4us.miriquidicoin.core.model.TxEvent
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Pocket (pocketbitcoin.com) CSV-Export.
 *
 * Das genaue Spaltenformat ist noch nicht durch eine echte Datei bestätigt. Der Import ist deshalb tolerant:
 *  - Trennzeichen Komma, Semikolon oder Tab (automatisch erkannt)
 *  - Spaltennamen in vielen Schreibweisen (Groß/klein, Punkt, Leerzeichen, Unterstrich egal), z. B.
 *    `type`, `date`, `reference`, Paare wie `value.amount` + `value.currency`, `cost.amount`, `fee.amount`, `txid`
 *  - Datum ISO-8601 (mit/ohne Zone), `yyyy-MM-dd HH:mm[:ss]`, `dd.MM.yyyy HH:mm[:ss]`, Unix-Zeit (s/ms)
 *  - Zahlen mit Punkt oder Komma als Dezimaltrenner
 *
 * Fachlich (bestätigt): Pocket zahlt Käufe direkt an die BitBox aus. Pro Kauf entstehen daher im Pocket-Konto
 * ein BUY (Anschaffung, EUR-Kosten) und ein TRANSFER_OUT (Auszahlung). Enthält die Datei eigene Auszahlungszeilen,
 * werden diese verwendet (mit TxID, falls vorhanden); sonst wird je Kauf eine Auszahlung in gleicher Höhe angelegt.
 * Der TransferMatcher verknüpft die Auszahlung mit dem Eingang auf der BitBox, dadurch übernimmt die BitBox
 * Kaufdatum und Kaufpreis.
 *
 * ANNAHME (mit echter Datei prüfen): Die EUR-Kosten-Spalte enthält die Gebühr NICHT; eine eigene Gebührenspalte
 * wird als Anschaffungsnebenkosten hinzugerechnet.
 *
 * Erkennt der Import keine einzige Buchung, meldet er die gefundenen Spalten und Typen als Hinweis.
 */
class PocketCsvImporter(private val accountId: String) {

    private enum class Kind { BUY, OUT, IGNORE, UNKNOWN }

    private data class Amounts(val btc: BigDecimal?, val eur: BigDecimal?, val feeEur: BigDecimal?, val feeBtc: BigDecimal?, val price: BigDecimal?)

    fun import(csv: String): ImportResult {
        val text = csv.removePrefix("\uFEFF")
        val delimiter = detectDelimiter(text)
        val rows = Csv.parse(text, delimiter)
        if (rows.isEmpty()) return ImportResult(emptyList(), listOf(ImportIssue(1, "Datei ist leer")))
        val header = rows.first().map { it.trim() }
        val norm = header.map(::normalize)
        val data = rows.drop(1)

        fun col(vararg aliases: String): Int? = aliases.firstNotNullOfOrNull { a -> norm.indexOf(a).takeIf { it >= 0 } }

        val cType = col("type", "typ", "transactiontype", "art", "kind", "category", "kategorie", "side")
        val cDate = col("date", "datum", "timestamp", "time", "datetime", "createdat", "dateutc", "datetimeutc", "timeutc", "executedat", "zeit", "zeitpunkt")
        val cRef = col("reference", "referenz", "ref", "orderid", "order", "uuid", "id")
        val cTx = col("txid", "txhash", "transactionhash", "blockchaintxid", "blockchaintransactionid", "onchaintxid", "bitcointxid", "hash")
        val dateIsUtc = cDate != null && header[cDate].contains("utc", ignoreCase = true)

        // Paare "<präfix>.amount" + "<präfix>.currency"
        val pairs: Map<String, Pair<Int, Int>> = norm.withIndex()
            .filter { it.value.endsWith("amount") && it.value.length > "amount".length }
            .mapNotNull { (idx, n) ->
                val prefix = n.removeSuffix("amount")
                val cur = norm.indexOf(prefix + "currency")
                if (cur >= 0) prefix to (idx to cur) else null
            }.toMap()

        val cBtc = col("btc", "btcamount", "amountbtc", "bitcoin", "bitcoinamount", "menge", "mengebtc", "quantity", "received", "receivedbtc", "btcreceived")
        val cSats = col("sats", "satoshis", "satoshi", "amountsats")
        val cEur = col("eur", "euramount", "amounteur", "cost", "costeur", "kosten", "total", "totaleur", "gesamt", "betrag", "betrageur", "fiatamount", "spent", "spenteur", "invested")
        val cFee = col("fee", "feeeur", "gebuehr", "gebuehreur", "fees", "fiatfee")
        val cPrice = col("price", "preis", "rate", "kurs", "priceeur", "btcprice", "exchangerate")
        val cAmount = col("amount", "value") // nur mit Währungsspalte oder als letzte Rückfalloption
        val cCurrency = col("currency", "waehrung", "asset")

        val issues = mutableListOf<ImportIssue>()
        val raw = mutableMapOf<String, String>()
        val buys = mutableListOf<Pair<TxEvent, String?>>() // Kauf, TxID der Zeile
        val outs = mutableListOf<TxEvent>()
        val seenTypes = linkedMapOf<String, Int>()

        fun cell(r: List<String>, i: Int?) = i?.let { r.getOrNull(it)?.trim() }.orEmpty()

        fun amountsOf(r: List<String>): Amounts {
            var btc: BigDecimal? = null; var eur: BigDecimal? = null; var feeEur: BigDecimal? = null; var feeBtc: BigDecimal? = null; var price: BigDecimal? = null
            for ((prefix, ic) in pairs) {
                val v = parseNumber(cell(r, ic.first))?.abs() ?: continue
                val cur = cell(r, ic.second).uppercase()
                val isFee = prefix.startsWith("fee") || prefix.startsWith("geb")
                val isPrice = prefix.startsWith("price") || prefix.startsWith("rate") || prefix.startsWith("kurs") || prefix.startsWith("preis")
                when (cur) {
                    "BTC", "XBT" -> if (isFee) feeBtc = v else if (!isPrice && btc == null) btc = v
                    "SAT", "SATS" -> if (isFee) feeBtc = v.movePointLeft(8) else if (btc == null) btc = v.movePointLeft(8)
                    "EUR", "€" -> when {
                        isFee -> feeEur = v
                        isPrice -> price = v
                        eur == null -> eur = v
                    }
                }
            }
            if (btc == null) btc = parseNumber(cell(r, cBtc))?.abs() ?: parseNumber(cell(r, cSats))?.abs()?.movePointLeft(8)
            if (eur == null) eur = parseNumber(cell(r, cEur))?.abs()
            if (feeEur == null) feeEur = parseNumber(cell(r, cFee))?.abs()
            if (price == null) price = parseNumber(cell(r, cPrice))?.abs()
            if (btc == null && cAmount != null) {
                val cur = cell(r, cCurrency).uppercase()
                if (cur == "BTC" || cur.isEmpty()) btc = parseNumber(cell(r, cAmount))?.abs()
                else if (cur == "EUR" && eur == null) eur = parseNumber(cell(r, cAmount))?.abs()
            }
            return Amounts(btc, eur, feeEur, feeBtc, price)
        }

        data.forEachIndexed { idx, r ->
            val lineNo = idx + 2
            val rawType = cell(r, cType)
            val typeKey = rawType.ifEmpty { "(leer)" }
            seenTypes[typeKey] = (seenTypes[typeKey] ?: 0) + 1
            val kind = if (cType == null) Kind.BUY else classify(rawType)
            if (kind == Kind.IGNORE) return@forEachIndexed
            if (kind == Kind.UNKNOWN) { issues += ImportIssue(lineNo, "Typ '$rawType' nicht erkannt, übersprungen"); return@forEachIndexed }
            val ts = parseDate(cell(r, cDate), dateIsUtc) ?: run {
                issues += ImportIssue(lineNo, "Datum nicht lesbar: '${cell(r, cDate)}'"); return@forEachIndexed
            }
            val a = amountsOf(r)
            val btc = a.btc
            if (btc == null || btc.signum() == 0) {
                if (kind == Kind.BUY) issues += ImportIssue(lineNo, "Keine BTC-Menge gefunden")
                return@forEachIndexed
            }
            val sats = btc.movePointRight(8).setScale(0, RoundingMode.HALF_EVEN).longValueExact()
            // Die Referenz ist bei Sparplänen für alle Käufe gleich (z. B. RF95TN7V43): Zeitpunkt gehört deshalb immer zur ID
            val ref = cell(r, cRef).let { if (it.isBlank()) "${ts.epochSecond}:$sats" else "$it:${ts.epochSecond}" }
            val txid = cell(r, cTx).takeIf { it.matches(TXID) }?.lowercase()
            val rawLine = header.zip(r).joinToString(", ") { (h, v) -> "$h=$v" }
            when (kind) {
                Kind.BUY -> {
                    val cost = a.eur ?: a.price?.multiply(btc)?.setScale(2, RoundingMode.HALF_EVEN)
                    if (cost == null) issues += ImportIssue(lineNo, "Kein EUR-Betrag: Kauf wird mit dem Tageskurs bewertet")
                    val id = "pocket:$ref:buy"
                    buys += TxEvent(
                        id, accountId, ts, EventType.BUY, sats, eurValue = cost, feeEur = a.feeEur ?: BigDecimal.ZERO,
                        network = Network.INTERNAL, externalId = id, note = "Kauf bei Pocket",
                    ) to txid
                    raw[id] = rawLine
                }
                Kind.OUT -> {
                    val id = "pocket:$ref:out"
                    val feeSats = a.feeBtc?.movePointRight(8)?.setScale(0, RoundingMode.HALF_EVEN)?.longValueExact() ?: 0L
                    outs += TxEvent(
                        id, accountId, ts, EventType.TRANSFER_OUT, sats, feeSats = feeSats,
                        network = Network.ONCHAIN, txHash = txid, externalId = id, note = "Auszahlung von Pocket",
                    )
                    raw[id] = rawLine
                }
                else -> Unit
            }
        }

        val events = mutableListOf<TxEvent>()
        events += buys.map { it.first }
        if (outs.isNotEmpty()) {
            events += outs
        } else {
            // Keine eigenen Auszahlungszeilen: Pocket zahlt jeden Kauf direkt an die eigene Wallet aus
            for ((buy, txid) in buys) {
                val id = buy.id.removeSuffix(":buy") + ":out"
                events += TxEvent(
                    id, accountId, buy.timestamp.plusSeconds(1), EventType.TRANSFER_OUT, buy.amountSats,
                    network = Network.ONCHAIN, txHash = txid, externalId = id, note = "Auszahlung an eigene Wallet",
                )
            }
        }

        if (events.isEmpty() && data.isNotEmpty()) {
            issues.add(0, ImportIssue(1, buildString {
                append("Keine Pocket-Buchung erkannt. Spalten: ")
                append(header.joinToString(" | "))
                append(". Typen: ")
                append(seenTypes.entries.take(8).joinToString { "${it.key} (${it.value})" })
                if (cDate == null) append(". Keine Datumsspalte gefunden")
            }))
        }
        return ImportResult(events.sortedBy { it.timestamp }, issues, raw)
    }

    private fun classify(type: String): Kind {
        val t = type.lowercase()
        return when {
            t.isBlank() -> Kind.UNKNOWN
            listOf("withdraw", "payout", "auszahlung", "send", "sent", "versand", "outgoing", "transfer out", "transfer_out").any { it in t } -> Kind.OUT
            listOf("exchange", "buy", "purchase", "kauf", "order", "trade", "sparplan", "savings", "recurring", "swap", "dca").any { it in t } -> Kind.BUY
            listOf("deposit", "einzahlung", "bank", "sepa", "refund", "erstattung", "cancel", "storn", "fail", "pending").any { it in t } -> Kind.IGNORE
            else -> Kind.UNKNOWN
        }
    }

    companion object {
        private val TXID = Regex("[0-9a-fA-F]{64}")

        /** Spaltenname vereinheitlichen: klein, nur a-z/0-9 ("Value Amount", "value.amount", "value_amount" → "valueamount"). */
        fun normalize(h: String): String =
            h.trim().lowercase().replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
                .replace(Regex("[^a-z0-9]"), "")

        fun detectDelimiter(text: String): Char {
            val first = text.lineSequence().firstOrNull { it.isNotBlank() } ?: return ','
            var inQ = false
            val counts = mutableMapOf(',' to 0, ';' to 0, '\t' to 0)
            for (c in first) {
                if (c == '"') inQ = !inQ
                else if (!inQ && c in counts) counts[c] = counts.getValue(c) + 1
            }
            return counts.maxByOrNull { it.value }?.takeIf { it.value > 0 }?.key ?: ','
        }

        /** "1.234,56", "1,234.56", "0,0012", "-0.5 BTC", "12 €" → BigDecimal; leer/ungültig → null. */
        fun parseNumber(s: String): BigDecimal? {
            var t = s.trim().replace("\u00A0", "").replace(" ", "").replace("'", "")
                .replace(Regex("(?i)(eur|btc|chf|sats?|€)"), "")
            if (t.isEmpty() || t == "-") return null
            val lastDot = t.lastIndexOf('.'); val lastComma = t.lastIndexOf(',')
            t = when {
                lastDot >= 0 && lastComma >= 0 ->
                    if (lastComma > lastDot) t.replace(".", "").replace(',', '.') else t.replace(",", "")
                lastComma >= 0 -> if (t.count { it == ',' } > 1) t.replace(",", "") else t.replace(',', '.')
                else -> t
            }
            return runCatching { BigDecimal(t) }.getOrNull()
        }

        private val berlin: ZoneId = ZoneId.of("Europe/Berlin")
        private val localPatterns = listOf(
            "yyyy-MM-dd HH:mm:ss.SSS", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm",
            "dd.MM.yyyy HH:mm:ss", "dd.MM.yyyy HH:mm", "dd.MM.yyyy, HH:mm:ss", "dd.MM.yyyy, HH:mm",
            "yyyy/MM/dd HH:mm:ss", "MM/dd/yyyy HH:mm:ss",
        ).map { DateTimeFormatter.ofPattern(it) }
        private val zonedPatterns = listOf(
            "yyyy-MM-dd HH:mm:ss XXX", "yyyy-MM-dd HH:mm:ssXXX", "yyyy-MM-dd HH:mm:ss Z", "yyyy-MM-dd HH:mm:ss.SSS XXX",
            "yyyy-MM-dd HH:mm:ss z", "yyyy-MM-dd HH:mm z",
        ).map { DateTimeFormatter.ofPattern(it) }

        /** Datum lesen. Ohne Zonenangabe: UTC, wenn die Spalte "UTC" heißt, sonst Europe/Berlin. */
        fun parseDate(s: String, assumeUtc: Boolean = false): Instant? {
            val t = s.trim()
            if (t.isEmpty()) return null
            val zone: ZoneId = if (assumeUtc) ZoneOffset.UTC else berlin
            if (t.all { it.isDigit() }) {
                val n = t.toLongOrNull() ?: return null
                return if (n > 100_000_000_000L) Instant.ofEpochMilli(n) else Instant.ofEpochSecond(n)
            }
            runCatching { return OffsetDateTime.parse(t).toInstant() }
            runCatching { return Instant.parse(t) }
            runCatching { return ZonedDateTime.parse(t).toInstant() }
            runCatching { return LocalDateTime.parse(t).atZone(zone).toInstant() }
            for (f in zonedPatterns) runCatching { return ZonedDateTime.parse(t, f).toInstant() }
            val utcSuffix = t.endsWith("Z") || t.endsWith(" UTC")
            val bare = t.removeSuffix(" UTC").removeSuffix("Z").trim()
            val z = if (utcSuffix) ZoneOffset.UTC else zone
            for (f in localPatterns) runCatching { return LocalDateTime.parse(bare, f).atZone(z).toInstant() }
            runCatching { return LocalDate.parse(bare).atTime(12, 0).atZone(z).toInstant() }
            runCatching { return LocalDate.parse(bare, DateTimeFormatter.ofPattern("dd.MM.yyyy")).atTime(12, 0).atZone(z).toInstant() }
            return null
        }
    }
}
