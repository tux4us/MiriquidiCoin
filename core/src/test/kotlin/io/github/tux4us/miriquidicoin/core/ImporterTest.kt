package io.github.tux4us.miriquidicoin.core

import io.github.tux4us.miriquidicoin.core.importer.TransferMatcher
import io.github.tux4us.miriquidicoin.core.importer.WalletOfSatoshiCsvImporter
import io.github.tux4us.miriquidicoin.core.importer.btcToSats
import io.github.tux4us.miriquidicoin.core.model.EventType
import io.github.tux4us.miriquidicoin.core.model.Network
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ImporterTest {
    // Format wie im echten WoS-Export, Beträge ergänzt
    private val wosCsv = """
        Timestamp,Type,Currency,Amount,Fee,Fee Currency,status,Address,Description,transactionId,pointOfSale,Location
        1763846356230,Spend,BTC,0.00150000,0.00000865,BTC,PAID,bc1qexample,,abc123,false,external
        1762011728418,Deposit,LIGHTNING,0.00021000,0,,PAID,,"Danke, Kaffee",,false,external
        1762011671499,Spend,LIGHTNING,0.00005000,0,,PAID,,,,false,external
        1762011648256,Deposit,BTC,0.00300000,0,,FAILED,,,,false,external
        1760101697471,Deposit,LIGHTNING,,0,,PAID,,,,false,external
    """.trimIndent()

    @Test
    fun `WoS-CSV wird korrekt abgebildet`() {
        val res = WalletOfSatoshiCsvImporter("wos").import(wosCsv)
        assertEquals(3, res.events.size)
        val spendBtc = res.events[0]
        assertEquals(EventType.TRANSFER_OUT, spendBtc.type)
        assertEquals(150_000, spendBtc.amountSats); assertEquals(865, spendBtc.feeSats)
        assertEquals("abc123", spendBtc.txHash)
        assertEquals(Instant.ofEpochMilli(1763846356230), spendBtc.timestamp)
        val dep = res.events[1]
        assertEquals(EventType.TRANSFER_IN, dep.type); assertEquals(Network.LIGHTNING, dep.network)
        assertEquals("Danke, Kaffee", dep.note)
        assertEquals(EventType.PAYMENT_OUT, res.events[2].type)
        assertEquals(2, res.issues.size) // FAILED + fehlender Betrag
    }

    @Test
    fun `btcToSats rundet Lightning-msat`() {
        assertEquals(1, btcToSats("0.00000001"))
        assertEquals(12_345_678_901, btcToSats("123.45678901"))
        assertEquals(2, btcToSats("0.000000015"))
    }

    @Test
    fun `TransferMatcher findet Tx-Hash und Betrag-mit-Gebuehr`() {
        val events = listOf(
            ev("p-out", "pocket", "2024-01-01T10:00", EventType.TRANSFER_OUT, 500_000),
            ev("bb-in", "bitbox", "2024-01-01T10:30", EventType.TRANSFER_IN, 498_000),
            ev("w-out", "wos", "2024-02-01T10:00", EventType.TRANSFER_OUT, 100_000, txHash = "h1"),
            ev("bb-in2", "bitbox", "2024-02-03T10:00", EventType.TRANSFER_IN, 100_000, txHash = "h1"),
            ev("fremd", "bitbox", "2024-05-01T10:00", EventType.TRANSFER_IN, 777_000),
        )
        val links = TransferMatcher().suggest(events)
        assertEquals(setOf("p-out" to "bb-in", "w-out" to "bb-in2"), links.map { it.outEventId to it.inEventId }.toSet())
        assertTrue(links.single { it.outEventId == "w-out" }.confidence == 1.0)
        assertTrue(links.none { it.confirmedByUser })
    }
}
