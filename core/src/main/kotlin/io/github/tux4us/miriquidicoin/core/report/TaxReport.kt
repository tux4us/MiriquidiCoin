package io.github.tux4us.miriquidicoin.core.report

import io.github.tux4us.miriquidicoin.core.engine.Disposal
import io.github.tux4us.miriquidicoin.core.engine.EngineResult
import io.github.tux4us.miriquidicoin.core.engine.EngineWarning
import io.github.tux4us.miriquidicoin.core.engine.IncomeRecord
import io.github.tux4us.miriquidicoin.core.price.berlinDate
import io.github.tux4us.miriquidicoin.core.tax.Freigrenzen
import io.github.tux4us.miriquidicoin.core.tax.TaxBucket
import java.math.BigDecimal
import java.math.RoundingMode

data class PrivateSaleSummary(
    val proceedsEur: BigDecimal,
    val costEur: BigDecimal,
    /** Saldo steuerpflichtiger Gewinne/Verluste (Haltedauer <= 1 Jahr), Verluste innerhalb § 23 verrechnet. */
    val taxableNetEur: BigDecimal,
    /** Saldo steuerfreier Gewinne/Verluste (Haltedauer > 1 Jahr). */
    val exemptNetEur: BigDecimal,
    val freigrenzeEur: BigDecimal,
    /** Nach Freigrenze anzusetzender Betrag (0, wenn Saldo < Freigrenze oder negativ). */
    val taxableAfterFreigrenzeEur: BigDecimal,
    /** Negativer Saldo: Hinweis auf Verlustvortrag (§ 23 Abs. 3 S. 7, 8 EStG). */
    val lossCarryForwardEur: BigDecimal,
)

data class OtherIncomeSummary(val totalEur: BigDecimal, val freigrenzeEur: BigDecimal, val taxableEur: BigDecimal)

data class TaxYearReport(
    val year: Int,
    val disposals: List<Disposal>,
    val incomes: List<IncomeRecord>,
    val privateSales: PrivateSaleSummary,
    val otherIncome: OtherIncomeSummary,
    /** Nur relevant, wenn das Regelwerk 2027 (Entwurf) aktiviert ist. */
    val capitalIncomeNetEur: BigDecimal,
    val warnings: List<EngineWarning>,
) {
    /** Ein Report mit offenen Punkten ist nur ein Entwurf. */
    val isDraft: Boolean get() = warnings.isNotEmpty()

    /**
     * Hinweis: Die Freigrenzen gelten für ALLE privaten Veräußerungsgeschäfte bzw. § 22 Nr. 3-Einkünfte
     * des Jahres, nicht nur für Krypto. Andere Geschäfte (z. B. Gold) muss der Nutzer selbst berücksichtigen.
     */
    val notes: List<String> = listOf(
        "Freigrenzen gelten für alle privaten Veräußerungsgeschäfte bzw. sonstigen Leistungen des Jahres, nicht nur für Bitcoin.",
        "Keine Steuerberatung: Werte bitte vor Abgabe prüfen (lassen).",
    )
}

object TaxReportBuilder {
    private fun BigDecimal.eur() = setScale(2, RoundingMode.HALF_EVEN)

    fun build(result: EngineResult, year: Int): TaxYearReport {
        val disposals = result.disposals.filter { it.disposedAt.berlinDate().year == year }
        val incomes = result.incomes.filter { it.timestamp.berlinDate().year == year }

        val p23 = disposals.filter { it.bucket == TaxBucket.PRIVATE_SALE_TAXABLE || it.bucket == TaxBucket.PRIVATE_SALE_EXEMPT }
        val taxableNet = p23.filter { it.bucket == TaxBucket.PRIVATE_SALE_TAXABLE }.sumOf { it.gainEur }
        val exemptNet = p23.filter { it.bucket == TaxBucket.PRIVATE_SALE_EXEMPT }.sumOf { it.gainEur }
        val fg23 = Freigrenzen.privateSale(year)
        val taxable23 = when {
            taxableNet.signum() <= 0 -> BigDecimal.ZERO
            taxableNet < fg23 -> BigDecimal.ZERO
            else -> taxableNet
        }

        val incomeTotal = incomes.sumOf { it.valueEur }
        val fg22 = Freigrenzen.otherIncome(year)
        val taxable22 = if (incomeTotal < fg22) BigDecimal.ZERO else incomeTotal

        val capital = disposals.filter { it.bucket == TaxBucket.CAPITAL_INCOME }.sumOf { it.gainEur }

        return TaxYearReport(
            year = year,
            disposals = disposals,
            incomes = incomes,
            privateSales = PrivateSaleSummary(
                proceedsEur = p23.sumOf { it.proceedsEur }.eur(),
                costEur = p23.sumOf { it.costEur }.eur(),
                taxableNetEur = taxableNet.eur(),
                exemptNetEur = exemptNet.eur(),
                freigrenzeEur = fg23.eur(),
                taxableAfterFreigrenzeEur = taxable23.eur(),
                lossCarryForwardEur = (if (taxableNet.signum() < 0) taxableNet.negate() else BigDecimal.ZERO).eur(),
            ),
            otherIncome = OtherIncomeSummary(incomeTotal.eur(), fg22.eur(), taxable22.eur()),
            capitalIncomeNetEur = capital.eur(),
            warnings = result.warnings.filter { it.timestamp == null || it.timestamp.berlinDate().year == year },
        )
    }

    /** CSV-Anhang je Disposal (für Steuerberater / ELSTER-Hilfstabellen). Trennzeichen Semikolon, Dezimalkomma. */
    fun disposalsCsv(report: TaxYearReport): String = buildString {
        fun num(v: BigDecimal) = v.toPlainString().replace('.', ',')
        appendLine("Konto;Ereignis;Typ;Anschaffung;Veräußerung;Menge BTC;Erlös EUR;Kosten EUR;Gewinn EUR;Haltedauer Tage;Topf;Regelwerk;Gebühr")
        for (d in report.disposals) {
            appendLine(
                listOf(
                    d.accountId, d.eventId, d.eventType.name,
                    d.acquiredAt.berlinDate().toString(), d.disposedAt.berlinDate().toString(),
                    num(BigDecimal(d.sats).movePointLeft(8)),
                    num(d.proceedsEur.eur()), num(d.costEur.eur()), num(d.gainEur.eur()),
                    d.holdingDays.toString(), d.bucket.name, d.ruleSetId, if (d.isFee) "ja" else "nein",
                ).joinToString(";"),
            )
        }
    }
}
