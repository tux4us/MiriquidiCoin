package io.github.tux4us.miriquidicoin.report

import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDFont
import org.apache.pdfbox.pdmodel.font.PDType0Font
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import java.io.OutputStream

class PdfBoxCanvas : PdfCanvas {
    private val doc = PDDocument()
    private var stream: PDPageContentStream? = null
    private var pageHeight = 0f

    private fun embedded(name: String): PDFont =
        PdfBoxCanvas::class.java.getResourceAsStream("/font/$name.ttf")!!.use { PDType0Font.load(doc, it, true) }

    private val regular = embedded("inter_400")
    private val bold = embedded("inter_600")
    private val mono = PDType1Font(Standard14Fonts.FontName.COURIER)

    private fun font(style: PdfStyle) = when (style) {
        PdfStyle.TITLE, PdfStyle.H2 -> bold
        PdfStyle.MONO -> mono
        else -> regular
    }

    /** Zeichen, die die Schrift nicht kennt (z. B. Emojis in Kontonamen), würden PDFBox abbrechen lassen. */
    private fun printable(s: String, font: PDFont): String = buildString {
        s.codePoints().forEach { cp ->
            val ch = String(Character.toChars(cp))
            append(if (runCatching { font.encode(ch) }.isSuccess) ch else "?")
        }
    }

    override fun newPage(width: Int, height: Int) {
        stream?.close()
        val page = PDPage(PDRectangle(width.toFloat(), height.toFloat()))
        doc.addPage(page)
        pageHeight = height.toFloat()
        stream = PDPageContentStream(doc, page)
    }

    override fun text(s: String, x: Float, y: Float, style: PdfStyle) = with(stream!!) {
        val f = font(style)
        beginText()
        setFont(f, style.size)
        setNonStrokingColor(if (style == PdfStyle.SMALL) 0.27f else 0f)
        newLineAtOffset(x, pageHeight - y)
        showText(printable(s, f))
        endText()
    }

    override fun textWidth(s: String, style: PdfStyle): Float = font(style).let { it.getStringWidth(printable(s, it)) / 1000f * style.size }

    override fun line(x1: Float, y1: Float, x2: Float, y2: Float) = with(stream!!) {
        setStrokingColor(0.8f)
        setLineWidth(0.6f)
        moveTo(x1, pageHeight - y1)
        lineTo(x2, pageHeight - y2)
        stroke()
    }

    override fun save(out: OutputStream) {
        stream?.close()
        doc.use { it.save(out) }
    }
}
