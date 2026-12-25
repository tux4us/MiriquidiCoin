package io.github.tux4us.miriquidicoin.platform

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import io.github.tux4us.miriquidicoin.report.PdfCanvas
import io.github.tux4us.miriquidicoin.report.PdfStyle
import io.github.tux4us.miriquidicoin.shared.R
import java.io.OutputStream

actual val isDesktop = false

@Composable
actual fun appIcon(icon: AppIcon): Painter = painterResource(
    when (icon) {
        AppIcon.BACK -> R.drawable.ic_back
        AppIcon.BOLT -> R.drawable.ic_bolt
        AppIcon.LINK -> R.drawable.ic_link
        AppIcon.WARNING -> R.drawable.ic_warning
        AppIcon.NAV_PORTFOLIO -> R.drawable.ic_nav_portfolio
        AppIcon.NAV_TRANSACTIONS -> R.drawable.ic_nav_transactions
        AppIcon.NAV_GAINS -> R.drawable.ic_nav_gains
        AppIcon.NAV_TAX -> R.drawable.ic_nav_tax
        AppIcon.NAV_MORE -> R.drawable.ic_nav_more
    },
)

private fun ((FileRef) -> Unit).forUri(): (Uri?) -> Unit = { uri -> if (uri != null) this(FileRef(uri.toString())) }

@Composable
actual fun rememberOpenFile(mimeTypes: List<String>, onPicked: (FileRef) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), onPicked.forUri())
    return { launcher.launch(mimeTypes.toTypedArray()) }
}

@Composable
actual fun rememberSaveFile(mimeType: String, onPicked: (FileRef) -> Unit): (String) -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mimeType), onPicked.forUri())
    return { launcher.launch(it) }
}

@Composable
actual fun rememberPickFolder(onPicked: (FileRef) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree(), onPicked.forUri())
    return { launcher.launch(null) }
}

actual fun createPdfCanvas(): PdfCanvas = AndroidPdfCanvas()

private class AndroidPdfCanvas : PdfCanvas {
    private val doc = PdfDocument()
    private var page: PdfDocument.Page? = null
    private var pageNo = 0
    private val canvas: Canvas get() = page!!.canvas

    private val paints = PdfStyle.entries.associateWith { st ->
        Paint().apply {
            isAntiAlias = true
            textSize = st.size
            color = if (st == PdfStyle.SMALL) Color.DKGRAY else Color.BLACK
            typeface = when (st) {
                PdfStyle.TITLE, PdfStyle.H2 -> Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                PdfStyle.MONO -> Typeface.MONOSPACE
                else -> Typeface.DEFAULT
            }
        }
    }
    private val linePaint = Paint().apply { color = Color.LTGRAY; strokeWidth = 0.6f }

    override fun newPage(width: Int, height: Int) {
        page?.let(doc::finishPage)
        page = doc.startPage(PdfDocument.PageInfo.Builder(width, height, ++pageNo).create())
    }

    override fun text(s: String, x: Float, y: Float, style: PdfStyle) = canvas.drawText(s, x, y, paints.getValue(style))
    override fun textWidth(s: String, style: PdfStyle) = paints.getValue(style).measureText(s)
    override fun line(x1: Float, y1: Float, x2: Float, y2: Float) = canvas.drawLine(x1, y1, x2, y2, linePaint)

    override fun save(out: OutputStream) {
        page?.let(doc::finishPage)
        doc.writeTo(out)
        doc.close()
    }
}
