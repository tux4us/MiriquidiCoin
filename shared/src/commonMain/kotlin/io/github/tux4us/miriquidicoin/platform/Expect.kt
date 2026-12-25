package io.github.tux4us.miriquidicoin.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import io.github.tux4us.miriquidicoin.report.PdfCanvas

/** Desktop: breites Fenster, Maus/Tastatur, kein WLAN-Schalter, keine Biometrie. */
expect val isDesktop: Boolean

enum class AppIcon(val resource: String) {
    BACK("ic_back"), BOLT("ic_bolt"), LINK("ic_link"), WARNING("ic_warning"),
    NAV_PORTFOLIO("ic_nav_portfolio"), NAV_TRANSACTIONS("ic_nav_transactions"), NAV_GAINS("ic_nav_gains"),
    NAV_TAX("ic_nav_tax"), NAV_MORE("ic_nav_more"),
}

/** Icons liegen einmal in shared/src/androidMain/res/drawable und werden auf beiden Systemen verwendet. */
@Composable
expect fun appIcon(icon: AppIcon): Painter

/** Öffnet einen Dateidialog; die Rückgabe startet die Auswahl. Der Rückruf kommt nur bei einer Auswahl. */
@Composable
expect fun rememberOpenFile(mimeTypes: List<String>, onPicked: (FileRef) -> Unit): () -> Unit

/** Dialog „Speichern unter“; der Parameter ist der vorgeschlagene Dateiname. */
@Composable
expect fun rememberSaveFile(mimeType: String, onPicked: (FileRef) -> Unit): (String) -> Unit

@Composable
expect fun rememberPickFolder(onPicked: (FileRef) -> Unit): () -> Unit

expect fun createPdfCanvas(): PdfCanvas
