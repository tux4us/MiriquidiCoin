package io.github.tux4us.miriquidicoin.core.sync

import io.github.tux4us.miriquidicoin.core.bitcoin.ExtendedPublicKey
import io.github.tux4us.miriquidicoin.core.bitcoin.ScriptType
import io.github.tux4us.miriquidicoin.core.model.EventType
import io.github.tux4us.miriquidicoin.core.model.Network
import io.github.tux4us.miriquidicoin.core.model.TxEvent
import io.github.tux4us.miriquidicoin.core.net.Http
import io.github.tux4us.miriquidicoin.core.net.isNetworkProblem
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.time.Instant

@Serializable data class EsploraPrevout(val scriptpubkey_address: String? = null, val value: Long = 0)
@Serializable data class EsploraVin(val txid: String = "", val vout: Int = 0, val prevout: EsploraPrevout? = null, val is_coinbase: Boolean = false)
@Serializable data class EsploraVout(val scriptpubkey_address: String? = null, val value: Long = 0)
@Serializable data class EsploraStatus(val confirmed: Boolean = false, val block_height: Long? = null, val block_time: Long? = null)
@Serializable data class EsploraTx(val txid: String, val vin: List<EsploraVin> = emptyList(), val vout: List<EsploraVout> = emptyList(), val fee: Long = 0, val status: EsploraStatus = EsploraStatus())
@Serializable data class EsploraStats(val tx_count: Int = 0)
@Serializable data class EsploraAddress(val address: String = "", val chain_stats: EsploraStats = EsploraStats(), val mempool_stats: EsploraStats = EsploraStats())

data class WalletSyncResult(
    val events: List<TxEvent>,
    /** Rohdaten je Ereignis (Tx-JSON) als Beleg. */
    val rawRecords: Map<String, String>,
    val usedAddresses: Int,
    val unconfirmedSkipped: Int,
    val issues: List<String>,
    /** Adresse → Anzahl Transaktionen (bestätigt) laut Server; beim nächsten Sync als [EsploraWalletSync.sync] knownTxCounts übergeben. */
    val txCounts: Map<String, Int> = emptyMap(),
    /** Anzahl der Adressen, deren Transaktionen neu geladen wurden. */
    val fetchedAddresses: Int = 0,
)

/**
 * Watch-only-Sync einer Wallet per xpub/ypub/zpub über eine Esplora-API (mempool.space, Blockstream oder eigener Server).
 *
 * - Adressen werden lokal abgeleitet (Empfang m/0/i, Wechselgeld m/1/i) bis [gapLimit] ungenutzte Adressen in Folge.
 * - Die xpub selbst verlässt das Gerät nie; der Server sieht nur einzelne Adressen.
 * - Unbestätigte Transaktionen werden übersprungen und beim nächsten Sync erfasst.
 * - Schonend für öffentliche Server: Anfragen nacheinander mit Pause, bei HTTP 429/5xx Wiederholung mit wachsender
 *   Pause (Retry-After wird beachtet). Transaktionslisten werden nur für Adressen geladen, deren Anzahl sich seit dem
 *   letzten erfolgreichen Sync geändert hat (knownTxCounts); bereits gespeicherte Ereignisse bleiben erhalten.
 *
 * Normalisierung je Transaktion (Wechselgeld ist kein Abgang):
 *  - keine eigenen Inputs → TRANSFER_IN über die Summe der eigenen Outputs
 *  - eigene Inputs, fremde Outputs → TRANSFER_OUT über die fremden Outputs, Gebühr = Tx-Gebühr
 *  - eigene Inputs, nur eigene Outputs → FEE (Umschichtung innerhalb der Wallet)
 * Ein- und Ausgänge ohne Gegenstück landen in der Prüfliste (Transfer-Abgleich oder Umklassifizieren).
 */
class EsploraWalletSync(
    private val http: Http,
    private val baseUrl: String = DEFAULT_ESPLORA,
    private val gapLimit: Int = 20,
    private val requestDelayMs: Long = 400,
    private val maxRetries: Int = 4,
    private val retryBaseMs: Long = 2_000,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun sync(
        accountId: String, xpub: String, scriptType: ScriptType? = null, onProgress: (String) -> Unit = {},
        knownTxCounts: Map<String, Int> = emptyMap(),
    ): WalletSyncResult {
        val key = ExtendedPublicKey.parse(xpub)
        val type = scriptType ?: key.defaultScriptType
        val base = baseUrl.trimEnd('/')
        val own = mutableSetOf<String>()
        val txs = linkedMapOf<String, EsploraTx>()
        val issues = mutableListOf<String>()
        var used = 0
        var fetched = 0
        val counts = mutableMapOf<String, Int>()

        for (chain in 0..1) {
            val chainKey = key.child(chain)
            var index = 0
            var unusedInRow = 0
            while (unusedInRow < gapLimit) {
                val addr = chainKey.child(index).toAddress(type)
                own += addr
                onProgress("${if (chain == 0) "Empfang" else "Wechselgeld"} #$index prüfen")
                val info = json.decodeFromString(EsploraAddress.serializer(), get("$base/address/$addr"))
                val confirmed = info.chain_stats.tx_count
                if (confirmed + info.mempool_stats.tx_count == 0) {
                    unusedInRow++
                } else {
                    unusedInRow = 0; used++
                    counts[addr] = confirmed
                    if (confirmed > 0 && knownTxCounts[addr] != confirmed) {
                        onProgress("${if (chain == 0) "Empfang" else "Wechselgeld"} #$index: $confirmed Tx laden")
                        fetchAllTxs(base, addr).forEach { txs[it.txid] = it }
                        fetched++
                    }
                }
                index++
            }
        }

        val events = mutableListOf<TxEvent>()
        val raw = mutableMapOf<String, String>()
        var unconfirmed = 0
        for (tx in txs.values) {
            if (!tx.status.confirmed || tx.status.block_time == null) { unconfirmed++; continue }
            val ev = normalize(accountId, tx, own) ?: continue
            if (tx.vin.any { it.prevout?.scriptpubkey_address in own } && tx.vin.any { it.prevout?.scriptpubkey_address !in own && !it.is_coinbase }) {
                issues += "Tx ${tx.txid.take(12)}…: gemischte Inputs (z. B. CoinJoin/PayJoin), bitte prüfen"
            }
            events += ev
            raw[ev.id] = json.encodeToString(EsploraTx.serializer(), tx)
        }
        return WalletSyncResult(events.sortedBy { it.timestamp }, raw, used, unconfirmed, issues, counts, fetched)
    }

    private fun fetchAllTxs(base: String, addr: String): List<EsploraTx> {
        val all = mutableListOf<EsploraTx>()
        var url = "$base/address/$addr/txs/chain"
        while (true) {
            val page = json.decodeFromString(ListSerializer(EsploraTx.serializer()), get(url))
            all += page
            if (page.size < 25) break
            url = "$base/address/$addr/txs/chain/${page.last().txid}"
        }
        return all
    }

    /**
     * GET mit Wiederholung: Öffentliche Server wie mempool.space begrenzen die Abfragen je IP (HTTP 429) und antworten
     * gelegentlich mit 5xx oder brechen ab. Dann bis zu [maxRetries]-mal mit wachsender Pause erneut versuchen.
     */
    private fun get(url: String): String {
        var attempt = 0
        while (true) {
            if (requestDelayMs > 0) Thread.sleep(requestDelayMs)
            try {
                return http.get(url, emptyMap())
            } catch (e: java.io.IOException) {
                // DNS-Fehler: Wiederholen hilft nicht sofort, also gleich abbrechen (der Worker versucht es später erneut)
                if (generateSequence<Throwable>(e) { it.cause }.any { it is java.net.UnknownHostException }) {
                    val host = runCatching { java.net.URI(url).host }.getOrNull() ?: "Server"
                    throw io.github.tux4us.miriquidicoin.core.net.NetworkUnavailableException(host, io.github.tux4us.miriquidicoin.core.net.networkProblemMessage(host, e), e)
                }
                val he = e as? io.github.tux4us.miriquidicoin.core.net.HttpException
                val code = he?.code
                val retryable = code == null || code == 429 || code >= 500
                if (!retryable || attempt >= maxRetries) {
                    if (code == null && e.isNetworkProblem()) {
                        val host = runCatching { java.net.URI(url).host }.getOrNull() ?: "Server"
                        throw io.github.tux4us.miriquidicoin.core.net.NetworkUnavailableException(host, io.github.tux4us.miriquidicoin.core.net.networkProblemMessage(host, e), e)
                    }
                    throw if (code == 429) java.io.IOException("Der Server begrenzt die Abfragen (HTTP 429). In einigen Minuten erneut versuchen; bereits Geladenes bleibt erhalten. Dauerhaft hilft ein eigener Esplora-Server.", e) else e
                }
                // Retry-After beachten (höchstens 2 Minuten), sonst 2 s, 4 s, 8 s, 16 s
                val wait = he?.retryAfterSec?.let { minOf(it, 120) * 1000 } ?: (retryBaseMs shl attempt)
                Thread.sleep(wait)
                attempt++
            }
        }
    }

    companion object {
        /** Ausweichserver mit Esplora-API (Blockstream). Nur genutzt, wenn in den Quellen eingetragen. */
        const val FALLBACK_ESPLORA = "https://blockstream.info/api"
        const val DEFAULT_ESPLORA = "https://mempool.space/api"

        fun normalize(accountId: String, tx: EsploraTx, own: Set<String>): TxEvent? {
            val inOwn = tx.vin.sumOf { if (it.prevout?.scriptpubkey_address in own) it.prevout!!.value else 0L }
            val outOwn = tx.vout.sumOf { if (it.scriptpubkey_address in own) it.value else 0L }
            val outForeign = tx.vout.sumOf { if (it.scriptpubkey_address !in own) it.value else 0L }
            val ts = Instant.ofEpochSecond(tx.status.block_time ?: return null)
            val id = "btc:${tx.txid}:$accountId"
            return when {
                inOwn == 0L && outOwn > 0 -> TxEvent(id, accountId, ts, EventType.TRANSFER_IN, outOwn, network = Network.ONCHAIN, txHash = tx.txid, externalId = id)
                inOwn > 0 && outForeign > 0 -> TxEvent(id, accountId, ts, EventType.TRANSFER_OUT, outForeign, feeSats = tx.fee, network = Network.ONCHAIN, txHash = tx.txid, externalId = id)
                inOwn > 0 -> TxEvent(id, accountId, ts, EventType.FEE, tx.fee, network = Network.ONCHAIN, txHash = tx.txid, externalId = id, note = "Umschichtung innerhalb der Wallet")
                else -> null
            }
        }
    }
}
