package io.github.tux4us.miriquidicoin.ui.components

import androidx.compose.ui.graphics.Color
import io.github.tux4us.miriquidicoin.ui.theme.MqColors
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object Fmt {
    private val de = Locale.GERMANY
    private val zone = ZoneId.of("Europe/Berlin")
    private val dateFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy", de)
    private val dateTimeFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", de)

    fun eur(v: BigDecimal): String = NumberFormat.getCurrencyInstance(de).format(v)

    /** Mit Vorzeichen, damit G/V nicht nur über Farbe erkennbar ist (Barrierefreiheit). */
    fun eurSigned(v: BigDecimal): String = (if (v.signum() > 0) "+" else if (v.signum() < 0) "−" else "±") + eur(v.abs())

    fun btc(sats: Long, signed: Boolean = false): String {
        val v = BigDecimal(sats).movePointLeft(8).setScale(8, RoundingMode.UNNECESSARY)
        val nf = NumberFormat.getNumberInstance(de).apply { minimumFractionDigits = 8; maximumFractionDigits = 8 }
        val prefix = if (!signed) "" else if (sats > 0) "+" else if (sats < 0) "−" else ""
        return prefix + nf.format(v.abs()) + " BTC"
    }

    fun percent(part: BigDecimal, whole: BigDecimal): String =
        if (whole.signum() == 0) "–"
        else NumberFormat.getPercentInstance(de).apply { maximumFractionDigits = 1 }.format(part.divide(whole, 6, RoundingMode.HALF_EVEN))

    fun date(i: Instant): String = dateFmt.format(i.atZone(zone))
    fun date(d: LocalDate): String = dateFmt.format(d)
    fun dateTime(i: Instant): String = dateTimeFmt.format(i.atZone(zone))

    fun gainColor(v: BigDecimal): Color = when {
        v.signum() > 0 -> MqColors.Gain
        v.signum() < 0 -> MqColors.Loss
        else -> MqColors.TextSecondary
    }
}
