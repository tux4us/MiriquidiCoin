package io.github.tux4us.miriquidicoin.core.price

import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId
import java.time.Instant

/**
 * Liefert BTC/EUR-Kurse. Laut BMF-Schreiben (06.03.2025) sind Tageskurse zulässig, wenn die Methode
 * stetig angewendet wird. Die App speichert die Quelle pro Steuerjahr (Tabelle price_point).
 */
fun interface PriceProvider {
    /** EUR je 1 BTC am Tag [date] (Europe/Berlin) oder null, wenn kein Kurs vorliegt. */
    fun eurPerBtc(date: LocalDate): BigDecimal?
}

/** Einfache Implementierung für Tests, Beispieldaten und den lokalen Cache. */
class InMemoryPriceProvider(private val prices: Map<LocalDate, BigDecimal>) : PriceProvider {
    override fun eurPerBtc(date: LocalDate): BigDecimal? =
        prices[date] ?: prices.filterKeys { it <= date }.maxByOrNull { it.key }?.value // letzter bekannter Kurs
}

val BERLIN: ZoneId = ZoneId.of("Europe/Berlin")

fun Instant.berlinDate(): LocalDate = atZone(BERLIN).toLocalDate()
