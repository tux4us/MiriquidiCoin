package io.github.tux4us.miriquidicoin.core.sync

import io.github.tux4us.miriquidicoin.core.importer.btcToSats
import io.github.tux4us.miriquidicoin.core.model.EventType
import io.github.tux4us.miriquidicoin.core.model.Network
import io.github.tux4us.miriquidicoin.core.model.TxEvent
import io.github.tux4us.miriquidicoin.core.net.Http
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.sec.ECPrivateKey as SecEcPrivateKey
import java.math.BigDecimal
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPrivateKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Base64

@Serializable data class CbMoney(val amount: String = "0", val currency: String = "")
@Serializable data class CbNetwork(val hash: String? = null, val transaction_fee: CbMoney? = null, val transaction_amount: CbMoney? = null)
@Serializable data class CbTransaction(
    val id: String,
    val type: String = "",
    val status: String = "",
    val amount: CbMoney = CbMoney(),
    val native_amount: CbMoney? = null,
    val created_at: String = "",
    val network: CbNetwork? = null,
    val description: String? = null,
)
@Serializable data class CbAccount(val id: String, val name: String = "", val currency: JsonElement? = null)
@Serializable data class CbPagination(val next_uri: String? = null)
@Serializable data class CbAccountsPage(val data: List<CbAccount> = emptyList(), val pagination: CbPagination? = null)
@Serializable data class CbTxPage(val data: List<CbTransaction> = emptyList(), val pagination: CbPagination? = null)

data class CoinbaseSyncResult(val events: List<TxEvent>, val rawRecords: Map<String, String>, val issues: List<String>)

/**
 * Coinbase App API v2 mit CDP-API-Schlüssel (nur Leserechte!).
 * Authentifizierung: JWT ES256 je Request (Header kid/nonce, Claims sub/iss=cdp/nbf/exp=+120 s/uri "GET host/pfad").
 * Schlüssel im Coinbase-Portal als ECDSA anlegen (Ed25519 wird von der App-API nicht unterstützt).
 *
 * ANNAHME: Die Abbildung der Transaktionstypen ist nach Doku/Erfahrung erstellt und muss mit echten Daten geprüft werden.
 */
class CoinbaseClient(
    private val http: Http,
    private val keyName: String,
    privateKeyPem: String,
    private val host: String = "api.coinbase.com",
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val key: PrivateKey = parseEcPrivateKey(privateKeyPem)
    private val random = SecureRandom()

    fun syncBtc(accountId: String): CoinbaseSyncResult {
        val accounts = paginate("/v2/accounts") { json.decodeFromString(CbAccountsPage.serializer(), it).let { p -> p.data to p.pagination?.next_uri } }
        val btc = accounts.filter { currencyCode(it) == "BTC" }
        val events = mutableListOf<TxEvent>()
        val raw = mutableMapOf<String, String>()
        val issues = mutableListOf<String>()
        for (acc in btc) {
            val txs = paginate("/v2/accounts/${acc.id}/transactions") { json.decodeFromString(CbTxPage.serializer(), it).let { p -> p.data to p.pagination?.next_uri } }
            for (tx in txs) {
                val ev = normalize(accountId, tx)
                if (ev == null) {
                    if (tx.status == "completed") issues += "Coinbase-Typ '${tx.type}' (${tx.created_at.take(10)}) nicht übernommen"
                    continue
                }
                events += ev
                raw[ev.id] = json.encodeToString(CbTransaction.serializer(), tx)
            }
        }
        if (btc.isEmpty()) issues += "Kein BTC-Konto bei Coinbase gefunden"
        return CoinbaseSyncResult(events.sortedBy { it.timestamp }, raw, issues)
    }

    private fun <T> paginate(firstPath: String, parse: (String) -> Pair<List<T>, String?>): List<T> {
        val all = mutableListOf<T>()
        var path: String? = "$firstPath?limit=100"
        while (path != null) {
            val (items, next) = parse(request(path))
            all += items
            path = next?.takeIf { it.isNotBlank() }
        }
        return all
    }

    private fun request(pathWithQuery: String): String {
        val path = pathWithQuery.substringBefore('?')
        return http.get("https://$host$pathWithQuery", mapOf("Authorization" to "Bearer ${jwt("GET", path)}"))
    }

    fun jwt(method: String, path: String, now: Long = Instant.now().epochSecond): String {
        val nonce = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        val header = """{"alg":"ES256","kid":${str(keyName)},"nonce":"$nonce","typ":"JWT"}"""
        val payload = """{"sub":${str(keyName)},"iss":"cdp","nbf":$now,"exp":${now + 120},"uri":${str("$method $host$path")}}"""
        val signingInput = b64(header.toByteArray()) + "." + b64(payload.toByteArray())
        val der = Signature.getInstance("SHA256withECDSA").run { initSign(key); update(signingInput.toByteArray()); sign() }
        return signingInput + "." + b64(derToJose(der))
    }

    private fun str(s: String) = JsonPrimitive(s).toString()

    companion object {
        private fun b64(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

        fun currencyCode(acc: CbAccount): String? = when (val c = acc.currency) {
            is JsonPrimitive -> c.contentOrNull
            is JsonObject -> c["code"]?.jsonPrimitive?.contentOrNull
            else -> null
        }

        /** Coinbase-Transaktion → Ereignis. null = nicht übernommen. */
        fun normalize(accountId: String, tx: CbTransaction): TxEvent? {
            if (tx.status != "completed" || tx.amount.currency != "BTC") return null
            val amount = BigDecimal(tx.amount.amount)
            val incoming = amount.signum() > 0
            val fee = tx.network?.transaction_fee?.takeIf { it.currency == "BTC" && !incoming }?.let { btcToSats(BigDecimal(it.amount).abs().toPlainString()) } ?: 0L
            val gross = btcToSats(amount.abs().toPlainString())
            // Bei Auszahlungen enthält "amount" die Netzwerkgebühr (Doku-Beispiel: -0.00133 = 0.001 + 0.00033).
            // Gesendet wird network.transaction_amount; fehlt es, amount minus Gebühr.
            val sats = when {
                incoming || fee == 0L -> gross
                tx.network?.transaction_amount?.currency == "BTC" -> btcToSats(BigDecimal(tx.network.transaction_amount.amount).abs().toPlainString())
                gross > fee -> gross - fee
                else -> gross
            }
            if (sats == 0L) return null
            val eur = tx.native_amount?.takeIf { it.currency == "EUR" }?.let { BigDecimal(it.amount).abs() }
            val ts = OffsetDateTime.parse(tx.created_at).toInstant()
            val id = "coinbase:${tx.id}"
            val type = when (tx.type) {
                "buy" -> EventType.BUY
                "sell" -> EventType.SELL
                "trade", "advanced_trade_fill" -> if (incoming) EventType.BUY else EventType.SELL
                "send" -> if (incoming) EventType.TRANSFER_IN else EventType.TRANSFER_OUT
                "staking_reward", "inflation_reward", "interest", "earn_payout", "reward", "incentives_rewards_payout" -> EventType.INCOME
                "pro_deposit", "exchange_deposit" -> if (incoming) EventType.TRANSFER_IN else EventType.TRANSFER_OUT
                "pro_withdrawal", "exchange_withdrawal" -> if (incoming) EventType.TRANSFER_IN else EventType.TRANSFER_OUT
                else -> return null
            }
            val onchain = type == EventType.TRANSFER_IN || type == EventType.TRANSFER_OUT
            return TxEvent(
                id = id, accountId = accountId, timestamp = ts, type = type, amountSats = sats,
                eurValue = if (onchain) null else eur,
                feeSats = if (onchain) fee else 0,
                network = if (onchain && tx.network?.hash != null) Network.ONCHAIN else Network.INTERNAL,
                txHash = tx.network?.hash, externalId = id, note = tx.description,
            )
        }

        /** Liest "-----BEGIN EC PRIVATE KEY-----" (SEC1) oder "-----BEGIN PRIVATE KEY-----" (PKCS#8), auch mit \n-Escapes. */
        fun parseEcPrivateKey(pem: String): PrivateKey {
            val normalized = pem.replace("\\n", "\n").trim()
            val body = normalized.lines().filter { !it.startsWith("-----") }.joinToString("").replace(Regex("\\s"), "")
            val der = Base64.getDecoder().decode(body)
            val kf = KeyFactory.getInstance("EC")
            return if (normalized.contains("BEGIN EC PRIVATE KEY")) {
                val d = SecEcPrivateKey.getInstance(ASN1Sequence.getInstance(der)).key
                val params = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }
                kf.generatePrivate(ECPrivateKeySpec(d, params.getParameterSpec(ECParameterSpec::class.java)))
            } else {
                kf.generatePrivate(PKCS8EncodedKeySpec(der))
            }
        }

        /** DER-ECDSA-Signatur → 64 Byte r||s (JWS). */
        fun derToJose(der: ByteArray): ByteArray {
            val seq = ASN1Sequence.getInstance(der)
            fun fixed(i: Int): ByteArray {
                val v = (seq.getObjectAt(i) as org.bouncycastle.asn1.ASN1Integer).positiveValue.toByteArray()
                val trimmed = if (v.size > 32) v.copyOfRange(v.size - 32, v.size) else v
                return ByteArray(32 - trimmed.size) + trimmed
            }
            return fixed(0) + fixed(1)
        }
    }
}
