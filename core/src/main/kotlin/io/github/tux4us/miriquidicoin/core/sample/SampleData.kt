package io.github.tux4us.miriquidicoin.core.sample

import io.github.tux4us.miriquidicoin.core.model.Account
import io.github.tux4us.miriquidicoin.core.model.AccountType
import io.github.tux4us.miriquidicoin.core.model.EventType
import io.github.tux4us.miriquidicoin.core.model.Network
import io.github.tux4us.miriquidicoin.core.model.TransferLink
import io.github.tux4us.miriquidicoin.core.model.TxEvent
import io.github.tux4us.miriquidicoin.core.price.InMemoryPriceProvider
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * BEISPIELDATEN für UI und Tests. Kurse sind grobe Monatswerte zur Veranschaulichung, KEINE echten Tageskurse.
 * Szenario: Sparplan über Pocket → BitBox seit 2023, ein Coinbase-Kauf/-Verkauf, Wallet of Satoshi mit Lightning-Zahlungen.
 */
object SampleData {
    val accounts = listOf(
        Account("bitbox", "BitBox02", AccountType.WALLET, "bitbox-zpub", xpub = "zpub6r…(Beispiel)"),
        Account("pocket", "Pocket", AccountType.EXCHANGE, "pocket-csv"),
        Account("coinbase", "Coinbase", AccountType.EXCHANGE, "coinbase-api"),
        Account("wos", "Wallet of Satoshi", AccountType.WALLET, "wos-csv"),
    )

    val prices = InMemoryPriceProvider(
        listOf(
            "2023-01-01" to "15500", "2023-03-01" to "22000", "2023-06-01" to "25000", "2023-09-01" to "24000",
            "2023-12-01" to "35000", "2024-03-01" to "57000", "2024-06-01" to "63000", "2024-09-01" to "53000",
            "2024-12-01" to "90000", "2025-03-01" to "80000", "2025-06-01" to "92000", "2025-09-01" to "95000",
            "2025-12-01" to "78000", "2026-03-01" to "72000", "2026-06-01" to "81000", "2026-09-01" to "88000",
            "2026-12-01" to "85000",
        ).associate { LocalDate.parse(it.first) to BigDecimal(it.second) },
    )

    val currentPriceEur = BigDecimal("85000")

    private fun t(s: String) = LocalDateTime.parse(s).toInstant(ZoneOffset.UTC)

    private fun pocketBuy(n: Int, date: String, sats: Long, eur: String, fee: String = "1.50"): List<TxEvent> = listOf(
        TxEvent("pocket-$n-buy", "pocket", t("${date}T09:00:00"), EventType.BUY, sats, BigDecimal(eur), feeEur = BigDecimal(fee), network = Network.INTERNAL),
        TxEvent("pocket-$n-out", "pocket", t("${date}T09:00:01"), EventType.TRANSFER_OUT, sats, network = Network.ONCHAIN, txHash = "tx-pocket-$n"),
        TxEvent("bitbox-in-$n", "bitbox", t("${date}T09:40:00"), EventType.TRANSFER_IN, sats, network = Network.ONCHAIN, txHash = "tx-pocket-$n"),
    )

    val events: List<TxEvent> = buildList {
        addAll(pocketBuy(1, "2023-03-15", 1_100_000, "245.00"))
        addAll(pocketBuy(2, "2023-09-15", 1_000_000, "240.00"))
        addAll(pocketBuy(3, "2024-03-15", 430_000, "245.00"))
        addAll(pocketBuy(4, "2024-12-15", 270_000, "245.00"))
        addAll(pocketBuy(5, "2025-06-15", 265_000, "245.00"))
        addAll(pocketBuy(6, "2026-03-15", 340_000, "245.00"))
        // Coinbase: Kauf 2024, Teilverkauf 2025 (innerhalb eines Jahres → steuerpflichtig)
        add(TxEvent("cb-1", "coinbase", t("2024-06-10T12:00:00"), EventType.BUY, 800_000, BigDecimal("504.00"), feeEur = BigDecimal("7.50")))
        add(TxEvent("cb-2", "coinbase", t("2025-03-05T16:30:00"), EventType.SELL, 500_000, BigDecimal("400.00"), feeEur = BigDecimal("6.00")))
        // BitBox → Wallet of Satoshi (on-chain), dann Lightning-Zahlungen
        add(TxEvent("bitbox-out-1", "bitbox", t("2025-09-20T18:00:00"), EventType.TRANSFER_OUT, 300_000, feeSats = 1_200, txHash = "tx-wos-1"))
        add(TxEvent("wos-in-1", "wos", t("2025-09-20T18:25:00"), EventType.TRANSFER_IN, 300_000, txHash = "tx-wos-1"))
        add(TxEvent("wos-pay-1", "wos", t("2025-10-04T19:12:00"), EventType.PAYMENT_OUT, 45_000, network = Network.LIGHTNING, note = "Restaurant"))
        add(TxEvent("wos-pay-2", "wos", t("2026-02-11T08:05:00"), EventType.PAYMENT_OUT, 12_500, network = Network.LIGHTNING, note = "Kaffee"))
        add(TxEvent("wos-dep-1", "wos", t("2026-05-02T14:00:00"), EventType.TRANSFER_IN, 21_000, network = Network.LIGHTNING, note = "Eingang unbekannter Herkunft"))
        add(TxEvent("wos-pay-3", "wos", t("2026-11-22T20:30:00"), EventType.PAYMENT_OUT, 60_000, network = Network.LIGHTNING, note = "Geschenk-Gutschein"))
    }

    val links: List<TransferLink> = (1..6).map { TransferLink("pocket-$it-out", "bitbox-in-$it", 1.0, true) } +
        TransferLink("bitbox-out-1", "wos-in-1", 1.0, true)
}
