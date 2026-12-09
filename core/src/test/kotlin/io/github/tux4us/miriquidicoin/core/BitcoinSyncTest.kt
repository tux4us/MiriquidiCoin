package io.github.tux4us.miriquidicoin.core

import io.github.tux4us.miriquidicoin.core.bitcoin.ExtendedPublicKey
import io.github.tux4us.miriquidicoin.core.bitcoin.ScriptType
import io.github.tux4us.miriquidicoin.core.model.EventType
import io.github.tux4us.miriquidicoin.core.net.Http
import io.github.tux4us.miriquidicoin.core.sync.EsploraWalletSync
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Testvektoren aus BIP84/49/44/86 (Mnemonic "abandon … about"), gegengeprüft mit bip_utils. */
class BitcoinSyncTest {
    private val zpub = "zpub6rFR7y4Q2AijBEqTUquhVz398htDFrtymD9xYYfG1m4wAcvPhXNfE3EfH1r1ADqtfSdVCToUG868RvUUkgDKf31mGDtKsAYz2oz2AGutZYs"
    private val ypub = "ypub6Ww3ibxVfGzLrAH1PNcjyAWenMTbbAosGNB6VvmSEgytSER9azLDWCxoJwW7Ke7icmizBMXrzBx9979FfaHxHcrArf3zbeJJJUZPf663zsP"
    private val xpub44 = "xpub6BosfCnifzxcFwrSzQiqu2DBVTshkCXacvNsWGYJVVhhawA7d4R5WSWGFNbi8Aw6ZRc1brxMyWMzG3DSSSSoekkudhUd9yLb6qx39T9nMdj"
    private val xpub86 = "xpub6BgBgsespWvERF3LHQu6CnqdvfEvtMcQjYrcRzx53QJjSxarj2afYWcLteoGVky7D3UKDP9QyrLprQ3VCECoY49yfdDEHGCtMMj92pReUsQ"

    @Test
    fun `BIP84 zpub`() {
        val k = ExtendedPublicKey.parse(zpub)
        assertEquals("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", k.address(0, 0))
        assertEquals("bc1qnjg0jd8228aq7egyzacy8cys3knf9xvrerkf9g", k.address(0, 1))
        assertEquals("bc1q8c6fshw2dlwun7ekn9qwf37cu2rn755upcp6el", k.address(1, 0))
    }

    @Test
    fun `BIP49 ypub, BIP44 xpub, BIP86 Taproot`() {
        assertEquals("37VucYSaXLCAsxYyAPfbSi9eh4iEcbShgf", ExtendedPublicKey.parse(ypub).address(0, 0))
        assertEquals("1LqBGSKuX5yYUonjxT5qGfpUsXKYYWeabA", ExtendedPublicKey.parse(xpub44).address(0, 0))
        val tr = ExtendedPublicKey.parse(xpub86)
        assertEquals("bc1p5cyxnuxmeuwuvkwfem96lqzszd02n6xdcjrs20cac6yqjjwudpxqkedrcr", tr.address(0, 0, ScriptType.P2TR))
        assertEquals("bc1p3qkhfews2uk44qtvauqyr2ttdsw7svhkl9nkm9s9c3x4ax5h60wqwruhk7", tr.address(1, 0, ScriptType.P2TR))
    }

    @Test
    fun `Tippfehler im zpub wird erkannt`() {
        assertFalse(ExtendedPublicKey.isValid(zpub.replaceRange(20, 21, "X")))
        assertTrue(ExtendedPublicKey.isValid(zpub))
    }

    /** Fake-Esplora: Adresse 0/0 erhält 100.000 sats, zahlt dann 60.000 an Fremde (Wechselgeld an 1/0, Gebühr 500). */
    @Test
    fun `Esplora-Sync mit Gap-Limit und Wechselgeld`() {
        val k = ExtendedPublicKey.parse(zpub)
        val r0 = k.address(0, 0); val c0 = k.address(1, 0)
        val txIn = """{"txid":"aa","vin":[{"txid":"x","vout":0,"prevout":{"scriptpubkey_address":"bc1qfremd","value":200000}}],
            "vout":[{"scriptpubkey_address":"$r0","value":100000},{"scriptpubkey_address":"bc1qfremd","value":99000}],
            "fee":1000,"status":{"confirmed":true,"block_height":800000,"block_time":1700000000}}"""
        val txOut = """{"txid":"bb","vin":[{"txid":"aa","vout":0,"prevout":{"scriptpubkey_address":"$r0","value":100000}}],
            "vout":[{"scriptpubkey_address":"bc1qhaendler","value":60000},{"scriptpubkey_address":"$c0","value":39500}],
            "fee":500,"status":{"confirmed":true,"block_height":800100,"block_time":1700100000}}"""
        val txPending = """{"txid":"cc","vin":[],"vout":[{"scriptpubkey_address":"$r0","value":5}],"fee":0,"status":{"confirmed":false}}"""
        val history = mapOf(r0 to "[$txPending,$txOut,$txIn]", c0 to "[$txOut]")
        var calls = 0
        val http = Http { url, _ ->
            calls++
            val addr = url.substringAfter("/address/").substringBefore('/')
            if (url.endsWith("/txs/chain")) history[addr] ?: "[]"
            else """{"address":"$addr","chain_stats":{"tx_count":${if (addr in history) 1 else 0}},"mempool_stats":{"tx_count":0}}"""
        }
        val res = EsploraWalletSync(http, "https://esplora.test/api", gapLimit = 5, requestDelayMs = 0).sync("bitbox", zpub)
        assertEquals(2, res.events.size)
        val (inn, out) = res.events
        assertEquals(EventType.TRANSFER_IN, inn.type); assertEquals(100_000, inn.amountSats); assertEquals("aa", inn.txHash)
        assertEquals(EventType.TRANSFER_OUT, out.type); assertEquals(60_000, out.amountSats); assertEquals(500, out.feeSats)
        assertEquals(1, res.unconfirmedSkipped)
        assertEquals(2, res.usedAddresses)
        assertTrue(calls < 40)

        // Zweiter Sync mit bekannten Tx-Anzahlen: keine Transaktionslisten erneut laden
        calls = 0
        val again = EsploraWalletSync(http, "https://esplora.test/api", gapLimit = 5, requestDelayMs = 0).sync("bitbox", zpub, knownTxCounts = res.txCounts)
        assertEquals(0, again.fetchedAddresses)
        assertEquals(2, again.usedAddresses)
    }

    @Test
    fun `Esplora-Sync wiederholt nach HTTP 429 und meldet dauerhafte Sperre verstaendlich`() {
        var calls = 0
        val flaky = Http { url, _ ->
            calls++
            if (calls % 3 == 1) throw io.github.tux4us.miriquidicoin.core.net.HttpException(429, "HTTP 429")
            val addr = url.substringAfter("/address/").substringBefore('/')
            """{"address":"$addr","chain_stats":{"tx_count":0},"mempool_stats":{"tx_count":0}}"""
        }
        val res = EsploraWalletSync(flaky, "https://esplora.test/api", gapLimit = 3, requestDelayMs = 0, retryBaseMs = 1).sync("bitbox", zpub)
        assertEquals(0, res.events.size)

        val blocked = Http { _, _ -> throw io.github.tux4us.miriquidicoin.core.net.HttpException(429, "HTTP 429") }
        val e = org.junit.jupiter.api.assertThrows<java.io.IOException> {
            EsploraWalletSync(blocked, "https://esplora.test/api", gapLimit = 3, requestDelayMs = 0, retryBaseMs = 1).sync("bitbox", zpub)
        }
        assertTrue(e.message!!.contains("429"))
    }

    @Test
    fun `DNS-Fehler wird sofort und verstaendlich gemeldet`() {
        var calls = 0
        val dns = Http { _, _ -> calls++; throw java.net.UnknownHostException("Unable to resolve host \"mempool.space\": No address associated with hostname") }
        val e = org.junit.jupiter.api.assertThrows<io.github.tux4us.miriquidicoin.core.net.NetworkUnavailableException> {
            EsploraWalletSync(dns, "https://mempool.space/api", gapLimit = 3, requestDelayMs = 0, retryBaseMs = 1).sync("bitbox", zpub)
        }
        assertEquals(1, calls, "kein Wiederholen bei DNS-Fehler")
        assertTrue(e.message!!.contains("Pi-hole") && e.message!!.startsWith("mempool.space"))
    }
}
