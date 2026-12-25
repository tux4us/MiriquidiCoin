package io.github.tux4us.miriquidicoin.report

import java.io.OutputStream

enum class PdfStyle(val size: Float) { TITLE(18f), H2(12f), BODY(9.5f), SMALL(8f), MONO(7.5f) }

/** Kleine Zeichenfläche für den Steuerreport (Punkte, Ursprung oben links). Android: PdfDocument, Desktop: PDFBox. */
interface PdfCanvas {
    fun newPage(width: Int, height: Int)
    /** [y] ist die Grundlinie. */
    fun text(s: String, x: Float, y: Float, style: PdfStyle)
    fun textWidth(s: String, style: PdfStyle): Float
    fun line(x1: Float, y1: Float, x2: Float, y2: Float)
    /** Schließt das Dokument ab. */
    fun save(out: OutputStream)
}
