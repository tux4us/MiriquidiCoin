package io.github.tux4us.miriquidicoin.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tux4us.miriquidicoin.core.model.Account
import io.github.tux4us.miriquidicoin.core.report.HistoryMarker
import io.github.tux4us.miriquidicoin.core.report.HistoryPoint
import io.github.tux4us.miriquidicoin.core.report.MarkerKind
import io.github.tux4us.miriquidicoin.core.report.PortfolioHistories
import io.github.tux4us.miriquidicoin.core.report.PortfolioHistory
import io.github.tux4us.miriquidicoin.ui.IntradayState
import io.github.tux4us.miriquidicoin.ui.theme.MqColors
import io.github.tux4us.miriquidicoin.ui.theme.NumberStyle
import java.math.BigDecimal
import java.math.RoundingMode

enum class ChartRange(val label: String, val days: Long?) {
    D1("1T", 1), W1("1W", 7), M1("1M", 30), M3("3M", 90), Y1("1J", 365), ALL("Alles", null),
}

enum class ChartMode(val label: String) {
    /** Marktwert (Linie + Fläche) und Einstandswert (gestrichelt) in EUR. */
    VALUE("Wert"),
    /** Unrealisierter Gewinn/Verlust in EUR, über/unter null eingefärbt. */
    PNL("G/V"),
    /** Bestand in BTC. */
    BTC("BTC"),
}

private val CostColor = MqColors.OtherIncome
private val ChartHeight = 190.dp

private fun markerColor(k: MarkerKind) = when (k) {
    MarkerKind.BUY -> MqColors.Gain
    MarkerKind.SELL -> MqColors.Taxable
    MarkerKind.IN -> MqColors.Accent
    MarkerKind.OUT -> MqColors.Loss
}

private fun markerLabel(k: MarkerKind) = when (k) {
    MarkerKind.BUY -> "Kauf"
    MarkerKind.SELL -> "Verkauf/Zahlung"
    MarkerKind.IN -> "Eingang"
    MarkerKind.OUT -> "Ausgang"
}

/**
 * Portfolio-Chart der Startseite (Compose Canvas, ohne Fremdbibliothek).
 * Gesamt oder je Wallet, Zeiträume 1T (Stundenkurse) bis Alles, Modi Wert/G/V/BTC,
 * Kauf-/Verkaufspunkte, Scrubbing per Wischen oder Tippen.
 * Bestand und Einstand aus der FIFO-Engine, Marktwert mit gespeicherten Tageskursen bzw. Bitstamp-Stundenkursen (1T).
 */
@Composable
fun PortfolioChartCard(
    history: PortfolioHistories,
    accounts: List<Account>,
    intraday: IntradayState,
    onNeedIntraday: (force: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    GlassCard(modifier, contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 14.dp)) {
        if (history.total.isEmpty) {
            Text("Verlauf", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                "Noch kein Verlauf: Quelle hinzufügen und Kurse laden, dann erscheint hier der Wertverlauf.",
                style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary,
            )
        } else {
            ChartBody(history, accounts, intraday, onNeedIntraday)
        }
    }
}

@Composable
private fun ChartBody(
    history: PortfolioHistories,
    accounts: List<Account>,
    intraday: IntradayState,
    onNeedIntraday: (force: Boolean) -> Unit,
) {
    var range by rememberSaveable { mutableStateOf(ChartRange.Y1) }
    var mode by rememberSaveable { mutableStateOf(ChartMode.VALUE) }
    var showMarkers by rememberSaveable { mutableStateOf(true) }
    var selectedAccount by rememberSaveable { mutableStateOf<String?>(null) }
    var scrub by remember { mutableStateOf<Int?>(null) }
    // Konto gelöscht oder Profil gewechselt: zurück auf "Alle"
    val accountId = selectedAccount?.takeIf { id -> accounts.any { it.id == id } }

    // 1T: Stundenkurse bei Bedarf laden
    // (bei bereits geladenen Daten drosselt das ViewModel auf einen Abruf je 5 Minuten; nach Fehler nur per Knopf)
    val intradayIdle = intraday is IntradayState.Idle
    LaunchedEffect(range, intradayIdle) {
        if (range == ChartRange.D1 && (intradayIdle || intraday is IntradayState.Ready)) onNeedIntraday(false)
    }

    // Wallet-Auswahl (nur wenn es mehr als ein Konto gibt)
    if (accounts.size > 1) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("Alle", accountId == null) { selectedAccount = null; scrub = null }
            for (acc in accounts) Chip(acc.label, accountId == acc.id) { selectedAccount = acc.id; scrub = null }
        }
        Spacer(Modifier.height(12.dp))
    }

    val source: PortfolioHistory? = when (range) {
        ChartRange.D1 -> (intraday as? IntradayState.Ready)?.history?.of(accountId)
        else -> {
            val all = history.of(accountId)
            val today = history.total.points.last().date
            remember(all, range) { range.days?.let { all.since(today.minusDays(it)) } ?: all }
        }
    }

    if (source == null || source.isEmpty) {
        val text = when {
            range == ChartRange.D1 && intraday is IntradayState.Error -> intraday.message
            range == ChartRange.D1 && source == null -> "Lade Stundenkurse von Bitstamp …"
            else -> "Für diese Auswahl gibt es noch keinen Verlauf."
        }
        Box(Modifier.fillMaxWidth().height(ChartHeight), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(text, style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary)
                if (range == ChartRange.D1 && intraday is IntradayState.Error) {
                    Spacer(Modifier.height(8.dp))
                    Chip("Erneut versuchen", false) { onNeedIntraday(true) }
                }
            }
        }
    } else {
        val pts = source.points
        val markers = source.markers
        val sel = scrub?.coerceIn(0, pts.lastIndex)
        val p = pts[sel ?: pts.lastIndex]

        ChartHeader(p, pts.first(), mode, isScrubbing = sel != null, intraday = source.intraday)
        Spacer(Modifier.height(12.dp))

        ChartCanvas(
            points = pts, markers = if (showMarkers) markers else emptyList(), mode = mode,
            selected = sel, onSelect = { scrub = it },
            animationKey = Triple(range, mode, accountId),
            intraday = source.intraday,
        )

        // Ereignisse am gewählten Punkt
        val dayMarkers = if (sel != null) markers.filter { it.index == sel } else emptyList()
        if (dayMarkers.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            for (m in dayMarkers) MarkerLine(m)
        }
    }

    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        Chips(ChartRange.entries, range, { it.label }) { range = it; scrub = null }
    }
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Chips(ChartMode.entries, mode, { it.label }) { mode = it; scrub = null }
        Spacer(Modifier.weight(1f))
        Chip("Käufe/Verk.", showMarkers, dot = MqColors.Gain) { showMarkers = !showMarkers }
    }
    if (mode == ChartMode.VALUE) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Legend(MqColors.Accent, "Marktwert", dashed = false)
            Spacer(Modifier.width(14.dp))
            Legend(CostColor, "Einstand (FIFO)", dashed = true)
        }
    }
}

@Composable
private fun ChartHeader(p: HistoryPoint, start: HistoryPoint, mode: ChartMode, isScrubbing: Boolean, intraday: Boolean) {
    val label = when (mode) {
        ChartMode.VALUE -> "Marktwert"
        ChartMode.PNL -> "Unrealisierter G/V"
        ChartMode.BTC -> "Bestand"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MqColors.TextSecondary, modifier = Modifier.weight(1f))
        Text(
            when {
                !isScrubbing -> "Jetzt"
                intraday -> Fmt.dateTime(p.time)
                else -> Fmt.date(p.date)
            },
            style = MaterialTheme.typography.labelMedium, color = if (isScrubbing) MqColors.Accent else MqColors.TextTertiary,
        )
    }
    when (mode) {
        ChartMode.VALUE -> {
            Text(Fmt.eur(p.valueEur), style = MaterialTheme.typography.titleLarge.merge(NumberStyle), color = MqColors.TextPrimary)
            Text(
                "Einstand ${Fmt.eur(p.costEur)} · ${Fmt.eurSigned(p.unrealizedEur)} (${Fmt.percent(p.unrealizedEur, p.costEur)})",
                style = MaterialTheme.typography.bodySmall.merge(NumberStyle), color = Fmt.gainColor(p.unrealizedEur),
            )
        }
        ChartMode.PNL -> {
            Text(Fmt.eurSigned(p.unrealizedEur), style = MaterialTheme.typography.titleLarge.merge(NumberStyle), color = Fmt.gainColor(p.unrealizedEur))
            Text(
                "${Fmt.percent(p.unrealizedEur, p.costEur)} auf ${Fmt.eur(p.costEur)} Einstand",
                style = MaterialTheme.typography.bodySmall.merge(NumberStyle), color = MqColors.TextSecondary,
            )
        }
        ChartMode.BTC -> {
            Text(Fmt.btc(p.sats), style = MaterialTheme.typography.titleLarge.merge(NumberStyle), color = MqColors.TextPrimary)
            Text("≙ ${Fmt.eur(p.valueEur)}", style = MaterialTheme.typography.bodySmall.merge(NumberStyle), color = MqColors.TextSecondary)
        }
    }
    val priceChange = if (start.priceEur.signum() == 0) null else p.priceEur - start.priceEur
    Text(
        buildString {
            append("Kurs ${Fmt.eur(p.priceEur)}")
            if (priceChange != null && p.time != start.time) {
                val pct = Fmt.percent(priceChange, start.priceEur).let { if (priceChange.signum() > 0) "+$it" else it }
                append(" · $pct seit ${if (intraday) Fmt.dateTime(start.time) else Fmt.date(start.date)}")
            }
        },
        style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary,
    )
}

@Composable
private fun ChartCanvas(
    points: List<HistoryPoint>,
    markers: List<HistoryMarker>,
    mode: ChartMode,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    animationKey: Any,
    intraday: Boolean,
) {
    val haptics = LocalHapticFeedback.current
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontFamily = NumberStyle.fontFamily, fontSize = 10.sp, color = MqColors.TextTertiary)
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(animationKey) {
        reveal.snapTo(0f)
        reveal.animateTo(1f, tween(650, easing = FastOutSlowInEasing))
    }

    // Werte als Float für die Zeichnung
    val primary = remember(points, mode) {
        FloatArray(points.size) { i ->
            val p = points[i]
            when (mode) {
                ChartMode.VALUE -> p.valueEur.toFloat()
                ChartMode.PNL -> p.unrealizedEur.toFloat()
                ChartMode.BTC -> p.sats / 1e8f
            }
        }
    }
    val cost = remember(points, mode) { if (mode == ChartMode.VALUE) FloatArray(points.size) { points[it].costEur.toFloat() } else null }
    val start = points.first()
    val markerIdx = remember(markers) { markers.map { it.index to it } }
    val markerDays = remember(markerIdx) { markerIdx.map { it.first }.toSet() }

    var lo = primary.min(); var hi = primary.max()
    cost?.let { lo = minOf(lo, it.min()); hi = maxOf(hi, it.max()) }
    if (mode == ChartMode.PNL) { lo = minOf(lo, 0f); hi = maxOf(hi, 0f) }
    if (hi - lo < 1e-6f) { hi += 1f; lo -= 1f }

    val currentSelected by rememberUpdatedState(selected)
    val n = points.size
    fun indexAt(x: Float, width: Float) = if (n < 2) 0 else (x / width * (n - 1)).toInt().coerceIn(0, n - 1)
    fun select(i: Int) {
        if (i != currentSelected && i in markerDays) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onSelect(i)
    }

    val lineColor = when (mode) {
        ChartMode.VALUE -> MqColors.Accent
        ChartMode.BTC -> Color(0xFFF7B955) // Bitcoin-Orange, gedämpft
        ChartMode.PNL -> MqColors.Gain
    }
    val description = if (intraday) "Portfolio-Verlauf der letzten 24 Stunden"
    else "Portfolio-Verlauf von ${Fmt.date(start.date)} bis ${Fmt.date(points.last().date)}"

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(ChartHeight)
            .semantics { contentDescription = description }
            .pointerInput(n, markerDays) {
                detectTapGestures { o ->
                    if (currentSelected != null) onSelect(null) else select(indexAt(o.x, size.width.toFloat()))
                }
            }
            .pointerInput(n, markerDays) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> select(indexAt(o.x, size.width.toFloat())) },
                    onDragEnd = { onSelect(null) },
                    onDragCancel = { onSelect(null) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        select(indexAt(change.position.x, size.width.toFloat()))
                    },
                )
            },
    ) {
        val w = size.width
        val top = 14.dp.toPx()
        val bottom = size.height - 6.dp.toPx()
        fun x(i: Int) = if (n < 2) 0f else i * w / (n - 1)
        fun y(v: Float) = bottom - (v - lo) / (hi - lo) * (bottom - top)

        // Hilfslinien und Achsenwerte
        val grid = Color.White.copy(alpha = 0.06f)
        for (k in 0..2) {
            val gy = top + (bottom - top) * k / 2f
            drawLine(grid, Offset(0f, gy), Offset(w, gy), strokeWidth = 1.dp.toPx())
        }
        drawAxisLabel(measurer, axisText(hi, mode), labelStyle, Offset(0f, top - 13.dp.toPx()))
        drawAxisLabel(measurer, axisText(lo, mode), labelStyle, Offset(0f, bottom - 13.dp.toPx()))

        val line = Path().apply {
            moveTo(x(0), y(primary[0]))
            for (i in 1 until n) lineTo(x(i), y(primary[i]))
        }
        val baseY = if (mode == ChartMode.PNL) y(0f) else bottom
        val fill = Path().apply {
            addPath(line)
            lineTo(x(n - 1), baseY); lineTo(x(0), baseY); close()
        }
        val stroke = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)

        clipRect(right = w * reveal.value) {
            if (mode == ChartMode.PNL) {
                val zero = y(0f)
                drawLine(Color.White.copy(alpha = 0.25f), Offset(0f, zero), Offset(w, zero), strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
                clipRect(bottom = zero) {
                    drawPath(fill, Brush.verticalGradient(listOf(MqColors.Gain.copy(alpha = 0.30f), Color.Transparent), startY = top, endY = zero))
                    drawPath(line, MqColors.Gain, style = stroke)
                }
                clipRect(top = zero) {
                    drawPath(fill, Brush.verticalGradient(listOf(Color.Transparent, MqColors.Loss.copy(alpha = 0.30f)), startY = zero, endY = bottom))
                    drawPath(line, MqColors.Loss, style = stroke)
                }
            } else {
                drawPath(fill, Brush.verticalGradient(listOf(lineColor.copy(alpha = 0.30f), lineColor.copy(alpha = 0.02f)), startY = top, endY = bottom))
                cost?.let { c ->
                    val costPath = Path().apply {
                        moveTo(x(0), y(c[0]))
                        for (i in 1 until n) lineTo(x(i), y(c[i]))
                    }
                    drawPath(costPath, CostColor, style = Stroke(1.6.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))))
                }
                drawPath(line, lineColor, style = stroke)
            }

            // Kauf-/Verkaufspunkte
            for ((i, m) in markerIdx) {
                if (i !in 0 until n) continue
                val c = Offset(x(i), y(primary[i]))
                drawCircle(MqColors.Background, radius = 4.5.dp.toPx(), center = c)
                drawCircle(markerColor(m.kind), radius = 4.5.dp.toPx(), center = c, style = Stroke(2.dp.toPx()))
            }
        }

        // Scrubbing
        if (selected != null && selected in 0 until n) {
            val sx = x(selected)
            drawLine(Color.White.copy(alpha = 0.35f), Offset(sx, top), Offset(sx, bottom), strokeWidth = 1.dp.toPx())
            cost?.let { drawDot(Offset(sx, y(it[selected])), CostColor) }
            val c = if (mode == ChartMode.PNL && primary[selected] < 0f) MqColors.Loss else lineColor
            drawDot(Offset(sx, y(primary[selected])), c)
        } else {
            // aktueller Endpunkt leicht hervorgehoben
            if (reveal.value >= 1f) drawDot(Offset(x(n - 1), y(primary[n - 1])), if (mode == ChartMode.PNL && primary[n - 1] < 0f) MqColors.Loss else lineColor)
        }
    }
}

private fun DrawScope.drawDot(c: Offset, color: Color) {
    drawCircle(color.copy(alpha = 0.25f), radius = 9.dp.toPx(), center = c)
    drawCircle(color, radius = 4.dp.toPx(), center = c)
    drawCircle(MqColors.Background, radius = 1.6.dp.toPx(), center = c)
}

private fun DrawScope.drawAxisLabel(measurer: TextMeasurer, text: String, style: TextStyle, at: Offset) {
    drawText(measurer, text, topLeft = at, style = style)
}

private fun axisText(v: Float, mode: ChartMode): String = when (mode) {
    ChartMode.BTC -> Fmt.btc((v * 1e8f).toLong())
    ChartMode.PNL -> Fmt.eurSigned(BigDecimal(v.toDouble()).setScale(0, RoundingMode.HALF_EVEN))
    ChartMode.VALUE -> Fmt.eur(BigDecimal(v.toDouble()).setScale(0, RoundingMode.HALF_EVEN))
}

@Composable
private fun MarkerLine(m: HistoryMarker) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(markerColor(m.kind)))
        Spacer(Modifier.width(8.dp))
        Text(
            markerLabel(m.kind) + if (m.count > 1) " (${m.count}×)" else "",
            style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary, modifier = Modifier.weight(1f),
        )
        Text(
            Fmt.btc(m.sats) + (m.eur?.let { " · ${Fmt.eur(it)}" } ?: ""),
            style = MaterialTheme.typography.bodySmall.merge(NumberStyle), color = MqColors.TextPrimary,
        )
    }
}

@Composable
private fun Legend(color: Color, text: String, dashed: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.width(16.dp).height(8.dp)) {
            drawLine(
                color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = 2.dp.toPx(),
                pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null,
            )
        }
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelSmall, color = MqColors.TextSecondary)
    }
}

@Composable
private fun <T> Chips(items: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (item in items) Chip(label(item), item == selected) { onSelect(item) }
    }
}

@Composable
private fun Chip(text: String, active: Boolean, dot: Color? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        Modifier
            .clip(shape)
            .background(if (active) MqColors.Accent.copy(alpha = 0.18f) else MqColors.GlassFill)
            .border(1.dp, if (active) MqColors.Accent.copy(alpha = 0.6f) else MqColors.GlassBorder, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot != null) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(if (active) dot else dot.copy(alpha = 0.35f)))
            Spacer(Modifier.width(5.dp))
        }
        Text(text, style = MaterialTheme.typography.labelMedium, color = if (active) MqColors.Accent else MqColors.TextSecondary)
    }
}
