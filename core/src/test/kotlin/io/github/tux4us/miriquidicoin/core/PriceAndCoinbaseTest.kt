package io.github.tux4us.miriquidicoin.core

import io.github.tux4us.miriquidicoin.core.importer.CoinbaseCsvImporter
import io.github.tux4us.miriquidicoin.core.model.EventType
import io.github.tux4us.miriquidicoin.core.model.withTypeOverrides
import io.github.tux4us.miriquidicoin.core.net.Http
import io.github.tux4us.miriquidicoin.core.sync.BitstampPriceSource
import io.github.tux4us.miriquidicoin.core.sync.CbMoney
import io.github.tux4us.miriquidicoin.core.sync.CbNetwork
import io.github.tux4us.miriquidicoin.core.sync.CbTransaction
import io.github.tux4us.miriquidicoin.core.sync.CoinbaseClient
import org.junit.jupiter.api.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.LocalDate
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PriceAndCoinbaseTest {

    @Test
    fun `Bitstamp-Tageskurse werden geblaettert und je UTC-Tag gespeichert`() {
        val day = 86400L
        val start = LocalDate.of(2023, 1, 1).toEpochDay() * day
        val http = Http { url, _ ->
            val s = url.substringAfter("start=").toLong()
            val n = if (s == start) 3 else 0
            val candles = (0 until n).joinToString(",") { """{"timestamp":"${s + it * day}","open":"1","high":"1","low":"1","close":"${16000 + it}.5","volume":"1"}""" }
            """{"data":{"pair":"BTC/EUR","ohlc":[$candles]}}"""
        }
        val prices = BitstampPriceSource(http).dailyClose(LocalDate.of(2023, 1, 1), LocalDate.of(2023, 1, 10))
        assertEquals(3, prices.size)
        assertEur("16002.5", prices.getValue(LocalDate.of(2023, 1, 3)))
    }

    @Test
    fun `Coinbase-Transaktionen werden abgebildet`() {
        val buy = CbTransaction("t1", "buy", "completed", CbMoney("0.01000000", "BTC"), CbMoney("-410.50", "EUR"), "2024-06-10T12:00:00Z")
        val send = CbTransaction("t2", "send", "completed", CbMoney("-0.00500000", "BTC"), CbMoney("-300", "EUR"), "2024-07-01T08:00:00Z", CbNetwork("abc", CbMoney("0.00001000", "BTC")))
        val pending = buy.copy(id = "t3", status = "pending")
        val b = CoinbaseClient.normalize("cb", buy)!!
        assertEquals(EventType.BUY, b.type); assertEquals(1_000_000, b.amountSats); assertEur("410.50", b.eurValue!!)
        val s = CoinbaseClient.normalize("cb", send)!!
        // amount enthält die Netzwerkgebühr: 0.005 = 0.00499 gesendet + 0.00001 Gebühr
        assertEquals(EventType.TRANSFER_OUT, s.type); assertEquals(499_000, s.amountSats); assertEquals(1_000, s.feeSats); assertEquals("abc", s.txHash)
        val send2 = send.copy(id = "t4", network = CbNetwork("def", CbMoney("0.00033", "BTC"), CbMoney("0.001", "BTC")), amount = CbMoney("-0.00133", "BTC"))
        val s2 = CoinbaseClient.normalize("cb", send2)!!
        assertEquals(100_000, s2.amountSats); assertEquals(33_000, s2.feeSats)
        assertNull(CoinbaseClient.normalize("cb", pending))
    }

    @Test
    fun `Coinbase-JWT ist ES256-signiert und enthaelt uri-Claim`() {
        val kp = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val pem = "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder().encodeToString(kp.private.encoded) + "\n-----END PRIVATE KEY-----"
        val client = CoinbaseClient({ _, _ -> "" }, "organizations/o/apiKeys/k", pem)
        val jwt = client.jwt("GET", "/v2/accounts", now = 1_700_000_000)
        val (h, p, sig) = jwt.split(".")
        val payload = String(Base64.getUrlDecoder().decode(p))
        assertTrue(payload.contains(""""uri":"GET api.coinbase.com/v2/accounts""""))
        assertTrue(payload.contains(""""exp":1700000120"""))
        assertTrue(String(Base64.getUrlDecoder().decode(h)).contains(""""alg":"ES256""""))
        val raw = Base64.getUrlDecoder().decode(sig)
        assertEquals(64, raw.size)
        // r||s zurück in DER und verifizieren
        fun derInt(b: ByteArray): ByteArray { val v = java.math.BigInteger(1, b).toByteArray(); return byteArrayOf(0x02, v.size.toByte()) + v }
        val body = derInt(raw.copyOfRange(0, 32)) + derInt(raw.copyOfRange(32, 64))
        val der = byteArrayOf(0x30, body.size.toByte()) + body
        val ok = Signature.getInstance("SHA256withECDSA").run { initVerify(kp.public); update("$h.$p".toByteArray()); verify(der) }
        assertTrue(ok)
    }

    @Test
    fun `Coinbase-CSV mit Vorspann und Waehrungszeichen`() {
        val csv = """
            Transactions
            User,someone,abc
            ID,Timestamp,Transaction Type,Asset,Quantity Transacted,Price Currency,Price at Transaction,Subtotal,Total (inclusive of fees and/or spread),Fees and/or Spread,Notes
            x1,2024-06-10 12:00:00 UTC,Buy,BTC,0.01,EUR,€41000.00,€410.00,€417.50,€7.50,Bought
            x2,2024-06-11 12:00:00 UTC,Buy,ETH,1,EUR,€3000,€3000,€3010,€10,
            x3,2025-03-05 16:30:00 UTC,Sell,BTC,-0.005,EUR,€80000,€400.00,€394.00,€6.00,
        """.trimIndent()
        val r = CoinbaseCsvImporter("cb").import(csv)
        assertEquals(2, r.events.size)
        assertEur("410.00", r.events[0].eurValue!!); assertEur("7.50", r.events[0].feeEur)
        assertEquals(EventType.SELL, r.events[1].type); assertEquals(500_000, r.events[1].amountSats)
    }

    @Test
    fun `Umklassifizieren behaelt die Richtung`() {
        val e = listOf(ev("a", "w", "2024-01-01T10:00", EventType.TRANSFER_IN, 1000))
        assertEquals(EventType.INCOME, e.withTypeOverrides(mapOf("a" to EventType.INCOME)).single().type)
        assertEquals(EventType.TRANSFER_IN, e.withTypeOverrides(mapOf("a" to EventType.SELL)).single().type)
    }
}
