package io.github.tux4us.miriquidicoin.ui.theme

import androidx.compose.ui.graphics.Color

/** Dark-Glass-Palette aus dem freigegebenen Design (Canvas v1). */
object MqColors {
    val Background = Color(0xFF080A11)
    val GlassFill = Color.White.copy(alpha = 0.06f)
    val GlassBorder = Color.White.copy(alpha = 0.11f)
    val GlassFillStrong = Color.White.copy(alpha = 0.10f)

    val Accent = Color(0xFF3DD6C4)      // Teal
    val Gain = Color(0xFF5EE6A8)
    val Loss = Color(0xFFFF8A7A)
    val Taxable = Color(0xFFFFB27A)     // steuerpflichtig
    val OtherIncome = Color(0xFFB7AEFF) // § 22 Einkünfte

    val BlobTeal = Color(0xFF3DD6C4)
    val BlobViolet = Color(0xFF7B5CFF)
    val BlobBlue = Color(0xFF2E6BFF)

    val TextPrimary = Color(0xFFF2F4F8)
    val TextSecondary = Color(0xFFDDE2EA) // hell, gut lesbar auf dunklem Glas
    val TextTertiary = Color(0xFFBFC6D2) // hell, nur leicht abgesetzt
}
