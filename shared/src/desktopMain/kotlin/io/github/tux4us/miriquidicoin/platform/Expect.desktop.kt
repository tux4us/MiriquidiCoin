package io.github.tux4us.miriquidicoin.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import io.github.tux4us.miriquidicoin.report.PdfCanvas
import io.github.tux4us.miriquidicoin.report.PdfBoxCanvas
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

actual val isDesktop = true

@Suppress("DEPRECATION") // Classpath-Ressource genügt; die Icons sind dieselben Dateien wie unter Android
@Composable
actual fun appIcon(icon: AppIcon): Painter = painterResource("drawable/${icon.resource}.xml")

actual fun createPdfCanvas(): PdfCanvas = PdfBoxCanvas()

@Composable
private fun <A> rememberPicker(onPicked: (FileRef) -> Unit, pick: suspend (A) -> String?): (A) -> Unit {
    val scope: CoroutineScope = rememberCoroutineScope()
    val callback = rememberUpdatedState(onPicked)
    return { arg -> scope.launch { pick(arg)?.let { callback.value(FileRef(it)) } } }
}

@Composable
actual fun rememberOpenFile(mimeTypes: List<String>, onPicked: (FileRef) -> Unit): () -> Unit {
    val open = rememberPicker<Unit>(onPicked) { FileDialogs.open() }
    return { open(Unit) }
}

@Composable
actual fun rememberSaveFile(mimeType: String, onPicked: (FileRef) -> Unit): (String) -> Unit =
    rememberPicker(onPicked) { name -> FileDialogs.save(name) }

@Composable
actual fun rememberPickFolder(onPicked: (FileRef) -> Unit): () -> Unit {
    val open = rememberPicker<Unit>(onPicked) { FileDialogs.folder() }
    return { open(Unit) }
}
