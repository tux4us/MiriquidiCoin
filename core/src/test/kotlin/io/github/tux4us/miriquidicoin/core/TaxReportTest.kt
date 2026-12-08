package io.github.tux4us.miriquidicoin.core

import io.github.tux4us.miriquidicoin.core.model.EventType.*
import io.github.tux4us.miriquidicoin.core.report.PortfolioSummary
import io.github.tux4us.miriquidicoin.core.report.TaxReportBuilder
import io.github.tux4us.miriquidicoin.core.sample.SampleData
import org.junit.jupiter.api.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TaxReportTest {

    private fun reportFor(gain: String, year: Int): io.github.tux4us.miriquidicoin.core.report.TaxYearReport {
        val r = engine().run(
            listOf(
                ev("b", "w", "$year-01-10T10:00", BUY, 1_000_000, "1000"),
                ev("s", "w", "$year-03-10T10:00", SELL, 1_000_000, (eur("1000") + eur(gain)).toPlainString()),
            ),
        )
        return TaxReportBuilder.build(r, year)
    }

    @Test
    fun `Freigrenze 2024 - 999,99 steuerfrei, 1000 voll steuerpflichtig`() {
        assertEur("0", reportFor("999.99", 2024).privateSales.taxableAfterFreigrenzeEur)
        assertEur("1000", reportFor("1000", 2024).privateSales.taxableAfterFreigrenzeEur)
    }

    @Test
    fun `Freigrenze 2023 betraegt 600`() {
        assertEur("0", reportFor("599", 2023).privateSales.taxableAfterFreigrenzeEur)
        assertEur("700", reportFor("700", 2023).privateSales.taxableAfterFreigrenzeEur)
    }

    @Test
    fun `Verluste werden innerhalb Paragraph 23 verrechnet`() {
        val r = engine().run(
            listOf(
                ev("b1", "w", "2024-01-10T10:00", BUY, 1_000_000, "1000"),
                ev("s1", "w", "2024-02-10T10:00", SELL, 1_000_000, "2500"), // +1500
                ev("b2", "x", "2024-03-10T10:00", BUY, 1_000_000, "2000"),
                ev("s2", "x", "2024-04-10T10:00", SELL, 1_000_000, "1200"), // -800
            ),
        )
        val rep = TaxReportBuilder.build(r, 2024)
        assertEur("700", rep.privateSales.taxableNetEur)
        assertEur("0", rep.privateSales.taxableAfterFreigrenzeEur)
    }

    @Test
    fun `Paragraph 22 Freigrenze 256`() {
        val r = engine().run(listOf(ev("i", "w", "2024-01-01T10:00", INCOME, 500_000))) // 250 €
        assertEur("0", TaxReportBuilder.build(r, 2024).otherIncome.taxableEur)
        val r2 = engine().run(listOf(ev("i", "w", "2024-01-01T10:00", INCOME, 520_000))) // 260 €
        assertEur("260", TaxReportBuilder.build(r2, 2024).otherIncome.taxableEur)
    }

    @Test
    fun `Beispieldaten laufen durch, Report 2025 und Portfolio sind plausibel`() {
        val r = engine(SampleData.prices).run(SampleData.events, SampleData.links)
        val rep = TaxReportBuilder.build(r, 2025)
        assertTrue(rep.disposals.any { it.eventId == "cb-2" })
        assertTrue(rep.warnings.isEmpty(), rep.warnings.toString())
        val rep26 = TaxReportBuilder.build(r, 2026)
        assertTrue(rep26.isDraft) // Eingang unbekannter Herkunft
        val p = PortfolioSummary.of(SampleData.accounts, r, SampleData.currentPriceEur, LocalDate.of(2026, 12, 7))
        assertEquals(r.holdingSats(), p.totalSats)
        assertTrue(p.taxFreeSats > 0)
        assertFalse(TaxReportBuilder.disposalsCsv(rep).isBlank())
    }
}
