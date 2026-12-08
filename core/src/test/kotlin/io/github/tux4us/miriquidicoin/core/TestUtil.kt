package io.github.tux4us.miriquidicoin.core

import io.github.tux4us.miriquidicoin.core.engine.FifoEngine
import io.github.tux4us.miriquidicoin.core.model.EventType
import io.github.tux4us.miriquidicoin.core.model.Network
import io.github.tux4us.miriquidicoin.core.model.TxEvent
import io.github.tux4us.miriquidicoin.core.price.InMemoryPriceProvider
import io.github.tux4us.miriquidicoin.core.tax.TaxRuleSetResolver
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

val berlin: ZoneId = ZoneId.of("Europe/Berlin")

/** Zeitpunkt in Berliner Ortszeit, z. B. at("2024-03-10T12:00"). */
fun at(s: String): Instant = LocalDateTime.parse(s).atZone(berlin).toInstant()

fun eur(s: String) = BigDecimal(s)

fun ev(
    id: String, account: String, time: String, type: EventType, sats: Long,
    eurValue: String? = null, feeSats: Long = 0, feeEur: String = "0", txHash: String? = null,
) = TxEvent(id, account, at(time), type, sats, eurValue?.let(::BigDecimal), feeSats, BigDecimal(feeEur), Network.ONCHAIN, txHash)

/** Konstanter Kurs: 50.000 €/BTC → 1 sat = 0,0005 €. */
fun flatPrices(eurPerBtc: String = "50000") = InMemoryPriceProvider(mapOf(LocalDate.of(2000, 1, 1) to BigDecimal(eurPerBtc)))

fun engine(prices: InMemoryPriceProvider = flatPrices(), reform: Boolean = false) =
    FifoEngine(TaxRuleSetResolver.germany(reform), prices)

fun assertEur(expected: String, actual: BigDecimal, msg: String? = null) =
    kotlin.test.assertEquals(0, BigDecimal(expected).compareTo(actual), (msg ?: "") + " erwartet $expected, war $actual")
