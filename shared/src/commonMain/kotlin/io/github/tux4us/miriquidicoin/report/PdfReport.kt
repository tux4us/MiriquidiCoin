package io.github.tux4us.miriquidicoin.report

import io.github.tux4us.miriquidicoin.BuildInfo
import io.github.tux4us.miriquidicoin.core.model.Account
import io.github.tux4us.miriquidicoin.core.price.berlinDate
import io.github.tux4us.miriquidicoin.core.report.TaxYearReport
import io.github.tux4us.miriquidicoin.core.tax.TaxBucket
import io.github.tux4us.miriquidicoin.ui.components.Fmt
import io.github.tux4us.miriquidicoin.platform.createPdfCanvas
import java.io.OutputStream
import java.math.BigDecimal
import java.time.LocalDate

/**
 * PDF-Steuerreport (A4, druckfreundlich schwarz auf weiß) auf einer PdfCanvas (je Plattform).
 * Seite 1: Zusammenfassung für Anlage SO, Methode, Konten, offene Punkte. Danach: Anhang je Veräußerung.
 */
object PdfReport {
    private const val W = 595 // A4 in Punkt
    private const val H = 842
    private const val M = 40f

    fun write(out: OutputStream, r: TaxYearReport, profileName: String, accounts: List<Account>) {
        val c = createPdfCanvas()
        var pageNo = 0
        var y = 0f

        fun newPage() {
            pageNo++
            c.newPage(W, H)
            y = M
            c.text("MiriquidiCoin · Steuerreport ${r.year} · $profileName", M, H - 22f, PdfStyle.SMALL)
            c.text("Seite $pageNo", W - M - 40f, H - 22f, PdfStyle.SMALL)
        }
        fun ensure(space: Float) { if (y + space > H - 50f) { newPage() } }
        fun text(s: String, p: PdfStyle = PdfStyle.BODY, dy: Float = 14f) { ensure(dy); c.text(s, M, y, p); y += dy }
        fun row(label: String, value: String) {
            ensure(14f); c.text(label, M, y, PdfStyle.BODY)
            c.text(value, W - M - c.textWidth(value, PdfStyle.BODY), y, PdfStyle.BODY); y += 14f
        }
        fun eur(v: BigDecimal) = Fmt.eur(v)

        newPage()
        y += 6f
        text("Steuerreport Bitcoin ${r.year}", PdfStyle.TITLE, 24f)
        text("Profil: $profileName · erstellt ${Fmt.date(LocalDate.now())} · MiriquidiCoin ${BuildInfo.VERSION_NAME}", PdfStyle.SMALL, 14f)
        if (r.isDraft) text("ENTWURF: ${r.warnings.size} offene Punkte in der Prüfliste (siehe unten).", PdfStyle.H2, 20f) else y += 6f

        text("Private Veräußerungsgeschäfte (§ 23 EStG, Anlage SO)", PdfStyle.H2, 18f)
        val ps = r.privateSales
        row("Veräußerungspreis", eur(ps.proceedsEur))
        row("Anschaffungskosten (inkl. Nebenkosten)", eur(ps.costEur))
        row("Saldo Haltedauer bis 1 Jahr (steuerpflichtig)", eur(ps.taxableNetEur))
        row("Saldo Haltedauer über 1 Jahr (steuerfrei)", eur(ps.exemptNetEur))
        row("Freigrenze ${r.year}", eur(ps.freigrenzeEur))
        row("Anzusetzender Betrag", eur(ps.taxableAfterFreigrenzeEur))
        if (ps.lossCarryForwardEur.signum() > 0) row("Verlust (Verlustvortrag nach § 23 Abs. 3 EStG prüfen)", eur(ps.lossCarryForwardEur))
        y += 8f
        text("Sonstige Leistungen (§ 22 Nr. 3 EStG)", PdfStyle.H2, 18f)
        row("Einkünfte", eur(r.otherIncome.totalEur))
        row("Freigrenze", eur(r.otherIncome.freigrenzeEur))
        row("Anzusetzender Betrag", eur(r.otherIncome.taxableEur))
        if (r.capitalIncomeNetEur.signum() != 0) {
            y += 8f
            text("Kapitalerträge nach Regelwerk 2027 (Entwurf, nicht beschlossen)", PdfStyle.H2, 18f)
            row("Saldo", eur(r.capitalIncomeNetEur))
        }
        y += 8f
        text("Methode", PdfStyle.H2, 18f)
        listOf(
            "Verbrauchsfolge FIFO getrennt je Wallet/Konto; Transfers zwischen eigenen Konten steuerneutral (Anschaffungsdatum bleibt).",
            "Bewertung: tatsächliche EUR-Beträge der Quelle, sonst BTC/EUR-Tageskurs (Schlusskurs).",
            "Haltefrist kalendertäglich (Europe/Berlin). In BTC gezahlte Gebühren als eigener Abgang zum Marktwert.",
        ).forEach { text("• $it", PdfStyle.SMALL, 12f) }
        y += 6f
        text("Konten", PdfStyle.H2, 18f)
        accounts.forEach { text("• ${it.label} (${it.source})", PdfStyle.SMALL, 12f) }
        if (r.warnings.isNotEmpty()) {
            y += 6f
            text("Offene Punkte", PdfStyle.H2, 18f)
            r.warnings.take(40).forEach { w -> text("• ${w.timestamp?.let { Fmt.date(it) } ?: ""} ${w.message}".take(140), PdfStyle.SMALL, 12f) }
            if (r.warnings.size > 40) text("… und ${r.warnings.size - 40} weitere", PdfStyle.SMALL, 12f)
        }
        y += 6f
        r.notes.forEach { text(it, PdfStyle.SMALL, 12f) }

        // Anhang
        newPage()
        text("Anhang: Veräußerungen ${r.year} (${r.disposals.size})", PdfStyle.H2, 20f)
        val header = String.format("%-10s %-10s %13s %11s %11s %11s %5s %-9s", "Anschaff.", "Veräuß.", "BTC", "Erlös €", "Kosten €", "G/V €", "Tage", "Topf")
        text(header, PdfStyle.MONO, 11f)
        ensure(4f); c.line(M, y - 7f, W - M, y - 7f)
        for (d in r.disposals.sortedBy { it.disposedAt }) {
            val bucket = when (d.bucket) {
                TaxBucket.PRIVATE_SALE_TAXABLE -> "§23 pfl."
                TaxBucket.PRIVATE_SALE_EXEMPT -> "§23 frei"
                TaxBucket.CAPITAL_INCOME -> "KapESt*"
            } + (if (d.isFee) " G" else "")
            text(
                String.format(
                    java.util.Locale.GERMANY, "%-10s %-10s %13.8f %11.2f %11.2f %11.2f %5d %-9s",
                    Fmt.date(d.acquiredAt.berlinDate()), Fmt.date(d.disposedAt.berlinDate()),
                    BigDecimal(d.sats).movePointLeft(8), d.proceedsEur, d.costEur, d.gainEur, d.holdingDays, bucket,
                ),
                PdfStyle.MONO, 11f,
            )
        }
        y += 6f
        text("G = in BTC gezahlte Gebühr · * Entwurf 2027 · Details je Ereignis im CSV-Export", PdfStyle.SMALL, 12f)
        if (r.incomes.isNotEmpty()) {
            y += 8f
            text("Einkünfte § 22 Nr. 3 (${r.incomes.size})", PdfStyle.H2, 18f)
            r.incomes.forEach { i -> text(String.format(java.util.Locale.GERMANY, "%-10s %13.8f BTC %11.2f €", Fmt.date(i.timestamp), BigDecimal(i.sats).movePointLeft(8), i.valueEur), PdfStyle.MONO, 11f) }
        }
        c.save(out)
    }
}
