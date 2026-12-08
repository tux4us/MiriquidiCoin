package io.github.tux4us.miriquidicoin.core.sync

import io.github.tux4us.miriquidicoin.core.model.TxEvent
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Gemeinsames Interface aller Datenquellen. Ein Sync holt nur Rohdaten und normalisiert sie zu [TxEvent]s.
 * Netzwerkzugriffe passieren ausschließlich in Implementierungen dieses Interfaces.
 */
interface SyncSource {
    val id: String
    suspend fun fetch(cursor: String?): SyncBatch
}

data class SyncBatch(val events: List<TxEvent>, val nextCursor: String?, val rawRecords: Map<String, String> = emptyMap())

class NotImplementedYet(what: String) : UnsupportedOperationException("$what ist noch nicht implementiert (Stub)")

/**
 * STUB: BitBox watch-only per zpub (BIP84, Native SegWit).
 * Geplant: Adressen lokal ableiten (Empfang m/0/i und Wechselgeld m/1/i, Gap-Limit 20),
 * Abfrage per Esplora-API (mempool.space, Blockstream oder eigener Node), Wechselgeld ist kein Abgang.
 * Bibliothek: bitcoin-kmp (ACINQ) oder bitcoinj. Die zpub verlässt das Gerät nie.
 */
class BitBoxXpubSource(
    override val id: String,
    private val zpub: String,
    private val esploraBaseUrl: String = "https://mempool.space/api",
    private val gapLimit: Int = 20,
) : SyncSource {
    override suspend fun fetch(cursor: String?): SyncBatch = throw NotImplementedYet("BitBox-zpub-Sync")
}

/**
 * STUB: Coinbase, Read-only-API-Key (Advanced Trade / Sign-in-with-Coinbase API).
 * Geplant: Konten, Käufe, Verkäufe, Sends und Rewards abrufen. Beim Anlegen prüfen, dass der Key
 * KEINE Transfer-/Trade-Rechte hat, sonst ablehnen. Key liegt Keystore-verschlüsselt, nie im Backup ohne Zustimmung.
 */
class CoinbaseSource(override val id: String) : SyncSource {
    override suspend fun fetch(cursor: String?): SyncBatch = throw NotImplementedYet("Coinbase-API-Sync")
}

/**
 * STUB: BTC/EUR-Tageskurse seit 2023 (z. B. CoinGecko, Kraken OHLC als Fallback).
 * Ergebnis wird lokal in price_point gecacht; die Abfrage enthält keinen Adressbezug.
 */
interface DailyPriceSource {
    suspend fun dailyEurPrices(from: LocalDate, to: LocalDate): Map<LocalDate, BigDecimal>
}

class CoinGeckoPriceSource : DailyPriceSource {
    override suspend fun dailyEurPrices(from: LocalDate, to: LocalDate): Map<LocalDate, BigDecimal> =
        throw NotImplementedYet("Kursabruf")
}
