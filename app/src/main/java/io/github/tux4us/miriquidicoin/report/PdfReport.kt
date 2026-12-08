package io.github.tux4us.miriquidicoin.report

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import io.github.tux4us.miriquidicoin.BuildInfo
import io.github.tux4us.miriquidicoin.core.model.Account
import io.github.tux4us.miriquidicoin.core.price.berlinDate
import io.github.tux4us.miriquidicoin.core.report.TaxYearReport
import io.github.tux4us.miriquidicoin.core.tax.TaxBucket
import io.github.tux4us.miriquidicoin.ui.components.Fmt
import java.io.OutputStream
import java.math.BigDecimal
import java.time.LocalDate

/**
 * PDF-Steuerreport (A4, druckfreundlich schwarz auf weiß) mit Android PdfDocument, ohne externe Bibliothek.
 * Seite 1: Zusammenfassung für Anlage SO, Methode, Konten, offene Punkte. Danach: Anhang je Veräußerung.
 */
object PdfReport {
    private const val W = 595 // A4 in Punkt
    private const val H = 842
    private const val M = 40f

    private val title = Paint().apply { color = Color.BLACK; textSize = 18f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); isAntiAlias = true }
    private val h2 = Paint().apply { color = Color.BLACK; textSize = 12f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); isAntiAlias = true }
    private val body = Paint().apply { color = Color.BLACK; textSize = 9.5f; isAntiAlias = true }
    private val small = Paint().apply { color = Color.DKGRAY; textSize = 8f; isAntiAlias = true }
    private val mono = Paint().apply { color = Color.BLACK; textSize = 7.5f; typeface = Typeface.MONOSPACE; isAntiAlias = true }
    private val line = Paint().apply { color = Color.LTGRAY; strokeWidth = 0.6f }

    fun write(out: OutputStream, r: TaxYearReport, profileName: String, accounts: List<Account>) {
        val doc = PdfDocument()
        var pageNo = 0
        lateinit var page: PdfDocument.Page
        lateinit var c: Canvas
        var y = 0f

        fun newPage() {
            pageNo++
            page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, pageNo).create())
            c = page.canvas
            y = M
            c.drawText("MiriquidiCoin · Steuerreport ${r.year} · $profileName", M, H - 22f, small)
            c.drawText("Seite $pageNo", W - M - 40f, H - 22f, small)
        }
        fun ensure(space: Float) { if (y + space > H - 50f) { doc.finishPage(page); newPage() } }
        fun text(s: String, p: Paint = body, dy: Float = 14f) { ensure(dy); c.drawText(s, M, y, p); y += dy }
        fun row(label: String, value: String) {
            ensure(14f); c.drawText(label, M, y, body)
            c.drawText(value, W - M - body.measureText(value), y, body); y += 14f
        }
        fun eur(v: BigDecimal) = Fmt.eur(v)

        newPage()
        y += 6f
        text("Steuerreport Bitcoin ${r.year}", title, 24f)
        text("Profil: $profileName · erstellt ${Fmt.date(LocalDate.now())} · MiriquidiCoin ${BuildInfo.VERSION_NAME}", small, 14f)
        if (r.isDraft) text("ENTWURF: ${r.warnings.size} offene Punkte in der Prüfliste (siehe unten).", h2, 20f) else y += 6f

        text("Private Veräußerungsgeschäfte (§ 23 EStG, Anlage SO)", h2, 18f)
        val ps = r.privateSales
        row("Veräußerungspreis", eur(ps.proceedsEur))
        row("Anschaffungskosten (inkl. Nebenkosten)", eur(ps.costEur))
        row("Saldo Haltedauer ≤ 1 Jahr (steuerpflichtig)", eur(ps.taxableNetEur))
        row("Saldo Haltedauer > 1 Jahr (steuerfrei)", eur(ps.exemptNetEur))
        row("Freigrenze ${r.year}", eur(ps.freigrenzeEur))
        row("Anzusetzender Betrag", eur(ps.taxableAfterFreigrenzeEur))
        if (ps.lossCarryForwardEur.signum() > 0) row("Verlust (Verlustvortrag nach § 23 Abs. 3 EStG prüfen)", eur(ps.lossCarryForwardEur))
        y += 8f
        text("Sonstige Leistungen (§ 22 Nr. 3 EStG)", h2, 18f)
        row("Einkünfte", eur(r.otherIncome.totalEur))
        row("Freigrenze", eur(r.otherIncome.freigrenzeEur))
        row("Anzusetzender Betrag", eur(r.otherIncome.taxableEur))
        if (r.capitalIncomeNetEur.signum() != 0) {
            y += 8f
            text("Kapitalerträge nach Regelwerk 2027 (Entwurf, nicht beschlossen)", h2, 18f)
            row("Saldo", eur(r.capitalIncomeNetEur))
        }
        y += 8f
        text("Methode", h2, 18f)
        listOf(
            "Verbrauchsfolge FIFO getrennt je Wallet/Konto; Transfers zwischen eigenen Konten steuerneutral (Anschaffungsdatum bleibt).",
            "Bewertung: tatsächliche EUR-Beträge der Quelle, sonst BTC/EUR-Tageskurs (Schlusskurs).",
            "Haltefrist kalendertäglich (Europe/Berlin). In BTC gezahlte Gebühren als eigener Abgang zum Marktwert.",
        ).forEach { text("• $it", small, 12f) }
        y += 6f
        text("Konten", h2, 18f)
        accounts.forEach { text("• ${it.label} (${it.source})", small, 12f) }
        if (r.warnings.isNotEmpty()) {
            y += 6f
            text("Offene Punkte", h2, 18f)
            r.warnings.take(40).forEach { w -> text("• ${w.timestamp?.let { Fmt.date(it) } ?: ""} ${w.message}".take(140), small, 12f) }
            if (r.warnings.size > 40) text("… und ${r.warnings.size - 40} weitere", small, 12f)
        }
        y += 6f
        r.notes.forEach { text(it, small, 12f) }

        // Anhang
        doc.finishPage(page); newPage()
        text("Anhang: Veräußerungen ${r.year} (${r.disposals.size})", h2, 20f)
        val header = String.format("%-10s %-10s %13s %11s %11s %11s %5s %-9s", "Anschaff.", "Veräuß.", "BTC", "Erlös €", "Kosten €", "G/V €", "Tage", "Topf")
        text(header, mono, 11f)
        ensure(4f); c.drawLine(M, y - 7f, W - M, y - 7f, line)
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
                mono, 11f,
            )
        }
        y += 6f
        text("G = in BTC gezahlte Gebühr · * Entwurf 2027 · Details je Ereignis im CSV-Export", small, 12f)
        if (r.incomes.isNotEmpty()) {
            y += 8f
            text("Einkünfte § 22 Nr. 3 (${r.incomes.size})", h2, 18f)
            r.incomes.forEach { i -> text(String.format(java.util.Locale.GERMANY, "%-10s %13.8f BTC %11.2f €", Fmt.date(i.timestamp), BigDecimal(i.sats).movePointLeft(8), i.valueEur), mono, 11f) }
        }
        doc.finishPage(page)
        doc.writeTo(out)
        doc.close()
    }
}
