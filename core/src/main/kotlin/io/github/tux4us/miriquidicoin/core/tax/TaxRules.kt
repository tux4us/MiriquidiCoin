package io.github.tux4us.miriquidicoin.core.tax

import io.github.tux4us.miriquidicoin.core.price.BERLIN
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** Steuerlicher "Topf", in den ein Gewinn/Verlust fällt. */
enum class TaxBucket {
    /** § 23 EStG, Haltedauer <= 1 Jahr: steuerpflichtig (Freigrenze beachten). */
    PRIVATE_SALE_TAXABLE,
    /** § 23 EStG, Haltedauer > 1 Jahr: steuerfrei. */
    PRIVATE_SALE_EXEMPT,
    /** Mögliches Abgeltungsteuer-Regime für Anschaffungen ab 2027 (Referentenentwurf, nicht beschlossen). */
    CAPITAL_INCOME,
}

/**
 * Ein Regelwerk gilt für Lots, die in einem bestimmten Zeitraum angeschafft wurden.
 * So kann die Engine Altbestände nach altem Recht und Neubestände nach neuem Recht behandeln.
 */
interface TaxRuleSet {
    val id: String
    /** Erster Anschaffungstag (inklusive), für den das Regelwerk gilt. */
    val acquiredFrom: LocalDate
    fun classify(acquiredAt: Instant, disposedAt: Instant): TaxBucket
}

/**
 * § 23 Abs. 1 Nr. 2 EStG: steuerfrei, wenn zwischen Anschaffung und Veräußerung mehr als ein Jahr liegt.
 * Fristberechnung nach §§ 187, 188 BGB kalendertäglich in Europe/Berlin (Annahme A8):
 * Kauf am 10.03.2023 → Verkauf ab 11.03.2024 steuerfrei, am 10.03.2024 noch steuerpflichtig.
 */
class Paragraph23RuleSet(
    override val acquiredFrom: LocalDate = LocalDate.MIN,
) : TaxRuleSet {
    override val id = "DE-§23-HALTEFRIST-1J"

    override fun classify(acquiredAt: Instant, disposedAt: Instant): TaxBucket {
        val acquired = acquiredAt.atZone(BERLIN).toLocalDate()
        val disposed = disposedAt.atZone(BERLIN).toLocalDate()
        return if (disposed.isAfter(acquired.plusYears(1))) TaxBucket.PRIVATE_SALE_EXEMPT
        else TaxBucket.PRIVATE_SALE_TAXABLE
    }
}

/**
 * ANNAHME/ENTWURF: Referentenentwurf BMF vom 30.09.2026. Für ab 01.01.2027 angeschaffte Kryptowerte
 * entfällt die Haltefrist, Gewinne wären Kapitalerträge (25 % + Soli). Nicht beschlossen,
 * daher standardmäßig deaktiviert (siehe [TaxRuleSetResolver.germany]).
 */
class Abgeltung2027RuleSet(
    override val acquiredFrom: LocalDate = LocalDate.of(2027, 1, 1),
) : TaxRuleSet {
    override val id = "DE-ABGELTUNG-2027-ENTWURF"
    override fun classify(acquiredAt: Instant, disposedAt: Instant) = TaxBucket.CAPITAL_INCOME
}

/** Wählt das Regelwerk anhand des Anschaffungsdatums eines Lots. */
class TaxRuleSetResolver(ruleSets: List<TaxRuleSet>) {
    private val sorted = ruleSets.sortedByDescending { it.acquiredFrom }

    init {
        require(ruleSets.isNotEmpty()) { "Mindestens ein Regelwerk nötig" }
    }

    fun forAcquisition(acquiredAt: Instant): TaxRuleSet {
        val date = acquiredAt.atZone(BERLIN).toLocalDate()
        return sorted.firstOrNull { !date.isBefore(it.acquiredFrom) } ?: sorted.last()
    }

    companion object {
        fun germany(reform2027Enabled: Boolean = false): TaxRuleSetResolver =
            TaxRuleSetResolver(
                buildList {
                    add(Paragraph23RuleSet())
                    if (reform2027Enabled) add(Abgeltung2027RuleSet())
                },
            )
    }
}

/** Freigrenzen (keine Freibeträge: bei Überschreiten ist der gesamte Betrag steuerpflichtig). */
object Freigrenzen {
    /** § 23 Abs. 3 S. 5 EStG: 600 € bis VZ 2023, 1.000 € ab VZ 2024. Steuerfrei, wenn Summe < Grenze. */
    fun privateSale(year: Int): BigDecimal = if (year <= 2023) BigDecimal("600") else BigDecimal("1000")

    /** § 22 Nr. 3 S. 2 EStG: 256 €. Steuerfrei, wenn Summe < 256 €. */
    fun otherIncome(@Suppress("UNUSED_PARAMETER") year: Int): BigDecimal = BigDecimal("256")
}
