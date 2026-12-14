package com.pajero.sound.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

val CardShape = RoundedCornerShape(24.dp)
private val CtrlShape = RoundedCornerShape(18.dp)
private val Bouncy = spring<Float>(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow)

/** Solid elevated surface (iOS dark grouped background #1C1C1E); `strong` = one level up (#2C2C2E). */
fun Modifier.card(shape: androidx.compose.ui.graphics.Shape = CardShape, strong: Boolean = false): Modifier =
    this.clip(shape).background(if (strong) Pal.Raised else Pal.Card)

/** Haptics through the View (works on API 24+, no VIBRATE permission needed). */
@Composable
fun rememberHaptic(): (Int) -> Unit {
    val v = LocalView.current
    return remember(v) { { t: Int -> v.performHapticFeedback(t) } }
}

object Haptic {
    const val TICK = HapticFeedbackConstants.CLOCK_TICK
    const val KEY = HapticFeedbackConstants.VIRTUAL_KEY
}

// ------------------------------------------------------------------ containers

/** Elevated card (iOS widget / Control Center module): systemGray6 fill, 24 dp continuous corners. */
@Composable
fun Panel(title: String?, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.card().padding(20.dp)) {
        if (title != null) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(28.dp)) {
                Text(title, style = Type.Headline, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                trailing?.invoke()
            }
            Spacer(Modifier.height(14.dp))
        }
        content()
    }
}

/** iOS grouped-list section: header above, rows inside one rounded card with inset separators. */
@Composable
fun Group(header: String?, modifier: Modifier = Modifier, rows: List<@Composable () -> Unit>) {
    Column(modifier) {
        if (header != null) {
            Text(header.uppercase(), style = Type.Section, modifier = Modifier.padding(start = 20.dp, bottom = 8.dp))
        }
        Column(Modifier.fillMaxWidth().card()) {
            rows.forEachIndexed { i, r ->
                if (i > 0) Box(Modifier.padding(start = 20.dp).fillMaxWidth().height(1.dp).background(Pal.Separator))
                r()
            }
        }
    }
}

/** Grouped section with a single free-form body. */
@Composable
fun Group(header: String?, modifier: Modifier = Modifier, single: @Composable ColumnScope.() -> Unit) {
    Column(modifier) {
        if (header != null) Text(header.uppercase(), style = Type.Section, modifier = Modifier.padding(start = 20.dp, bottom = 8.dp))
        Column(Modifier.fillMaxWidth().card(), content = single)
    }
}

/** One row of a grouped list: title, optional detail, trailing control. Min 64 dp tall. */
@Composable
fun GroupRow(title: String, detail: String? = null, titleColor: Color = Pal.Label, onClick: (() -> Unit)? = null, trailing: @Composable (() -> Unit)? = null) {
    val hap = rememberHaptic()
    Row(
        Modifier.fillMaxWidth().height(64.dp)
            .let { if (onClick != null) it.clickable { hap(Haptic.KEY); onClick() } else it }
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.Body.copy(color = titleColor), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
    }
}

// ------------------------------------------------------------------ buttons

/** Big pressable button: 64 dp, 18 dp corners, spring scale + haptic on press. */
@Composable
fun Action(text: String, modifier: Modifier = Modifier, primary: Boolean = false, enabled: Boolean = true, height: Dp = 64.dp, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val hap = rememberHaptic()
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, Bouncy, label = "press")
    val bg by animateColorAsState(
        when {
            !enabled -> Pal.Card
            primary -> if (pressed) Pal.Accent.copy(alpha = 0.75f) else Pal.Accent
            else -> if (pressed) Pal.Raised2 else Pal.Raised
        }, label = "bg",
    )
    Box(
        modifier.widthIn(min = 64.dp).height(height).scale(scale).clip(CtrlShape).background(bg)
            .clickable(src, indication = null, enabled = enabled) { hap(Haptic.KEY); onClick() }
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            style = Type.Headline.copy(color = when { !enabled -> Pal.Tertiary; primary -> Pal.Label; else -> Pal.Label }),
        )
    }
}

/** Round stepper key (− / +) drawn with lines, 64 dp. */
@Composable
fun Key(text: String, enabled: Boolean = true, width: Dp = 64.dp, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val hap = rememberHaptic()
    val scale by animateFloatAsState(if (pressed) 0.9f else 1f, Bouncy, label = "key")
    val glyph = text.trim()
    val isSign = glyph == "−" || glyph == "-" || glyph == "+"
    val arrow = when (glyph) { "▲" -> 0f; "▶" -> 90f; "▼" -> 180f; "◀" -> 270f; else -> null }
    Box(
        Modifier.size(width, 64.dp).scale(scale).clip(if (width == 64.dp) CircleShape else CtrlShape)
            .background(if (pressed) Pal.Raised2 else Pal.Raised)
            .clickable(src, indication = null, enabled = enabled) { hap(Haptic.KEY); onClick() },
        contentAlignment = Alignment.Center,
    ) {
        if (arrow != null) {
            val col = if (enabled) Pal.Label else Pal.Tertiary
            Canvas(Modifier.size(22.dp)) {
                rotate(arrow) {
                    val t = Path().apply {
                        moveTo(size.width / 2, size.height * 0.18f)
                        lineTo(size.width * 0.86f, size.height * 0.78f)
                        lineTo(size.width * 0.14f, size.height * 0.78f)
                        close()
                    }
                    drawPath(t, col, style = Stroke(2.4.dp.toPx(), join = androidx.compose.ui.graphics.StrokeJoin.Round))
                }
            }
        } else if (glyph == "●") {
            val col = if (enabled) Pal.Accent else Pal.Tertiary
            Canvas(Modifier.size(22.dp)) {
                drawCircle(col, size.minDimension * 0.42f, style = Stroke(2.2.dp.toPx()))
                drawCircle(col, size.minDimension * 0.14f)
            }
        } else if (isSign) {
            val col = if (enabled) Pal.Label else Pal.Tertiary
            Canvas(Modifier.size(22.dp)) {
                val w = 2.6.dp.toPx()
                drawLine(col, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), w, StrokeCap.Round)
                if (glyph == "+") drawLine(col, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), w, StrokeCap.Round)
            }
        } else {
            Text(glyph, style = Type.Headline.copy(color = if (enabled) Pal.Label else Pal.Tertiary))
        }
    }
}

// ------------------------------------------------------------------ sliders

/**
 * Control-Center style fill slider: a large rounded track; the fill grows from the left (or from `centre`
 * for bipolar values). Drag or tap anywhere. Each step gives a haptic tick.
 */
@Composable
fun FillSlider(
    value: Int, min: Int, max: Int,
    modifier: Modifier = Modifier,
    label: String? = null,
    display: (Int) -> String = { "$it" },
    centre: Int? = null,
    enabled: Boolean = true,
    height: Dp = 64.dp,
    showSteps: Boolean = (max - min) <= 12,
    onChange: (Int) -> Unit,
) {
    val cur by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val hap = rememberHaptic()
    val span = (max - min).coerceAtLeast(1)
    val frac by animateFloatAsState(((value - min).toFloat() / span).coerceIn(0f, 1f), spring(stiffness = Spring.StiffnessMediumLow), label = "f")
    val cFrac = centre?.let { (it - min).toFloat() / span }
    fun at(x: Float, w: Float) = (min + (x / w) * span).roundToInt().coerceIn(min, max)
    Box(
        modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(height / 3.2f)).background(Pal.Raised)
            .pointerInput(enabled, min, max) {
                if (!enabled) return@pointerInput
                detectTapGestures { p -> at(p.x, size.width.toFloat()).let { if (it != cur) { hap(Haptic.TICK); change(it) } } }
            }
            .pointerInput(enabled, min, max) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures { ch, _ ->
                    val v = at(ch.position.x, size.width.toFloat())
                    if (v != cur) { hap(Haptic.TICK); change(v) }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val col = if (enabled) Pal.Accent else Pal.Tertiary
            if (cFrac == null) {
                if (frac > 0f) drawRect(col, Offset.Zero, Size(size.width * frac, size.height))
            } else {
                val a = size.width * minOf(cFrac, frac)
                val b = size.width * maxOf(cFrac, frac)
                if (b - a > 0.5f) drawRect(col, Offset(a, 0f), Size(b - a, size.height))
                drawLine(Pal.Label.copy(alpha = 0.35f), Offset(size.width * cFrac, size.height * 0.28f), Offset(size.width * cFrac, size.height * 0.72f), 2.dp.toPx(), StrokeCap.Round)
            }
            if (showSteps) {
                for (i in 1 until span) {
                    val x = size.width * i / span
                    drawLine(Color.Black.copy(alpha = 0.28f), Offset(x, size.height * 0.40f), Offset(x, size.height * 0.60f), 1.5.dp.toPx(), StrokeCap.Round)
                }
            }
        }
        Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            if (label != null) Text(label, style = Type.Headline.copy(color = if (enabled) Pal.Label else Pal.Tertiary), modifier = Modifier.weight(1f), maxLines = 1)
            else Spacer(Modifier.weight(1f))
            Text(display(value), style = Type.Headline.copy(color = if (enabled) Pal.Label else Pal.Tertiary, fontFeatureSettings = "tnum"))
        }
    }
}

/** Tall vertical fill slider (Control Center brightness/volume style) with label below and value on top. */
@Composable
fun VerticalSlider(
    label: String, value: Int, min: Int, max: Int,
    modifier: Modifier = Modifier,
    display: (Int) -> String = { "$it" },
    centre: Int? = null,
    enabled: Boolean = true,
    onChange: (Int) -> Unit,
) {
    val cur by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val hap = rememberHaptic()
    val span = (max - min).coerceAtLeast(1)
    val frac by animateFloatAsState(((value - min).toFloat() / span).coerceIn(0f, 1f), spring(stiffness = Spring.StiffnessMediumLow), label = "vf")
    val cFrac = centre?.let { (it - min).toFloat() / span }
    fun at(y: Float, h: Float) = (min + (1f - y / h) * span).roundToInt().coerceIn(min, max)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(display(value), style = Type.Value.copy(color = if (enabled) Pal.Label else Pal.Tertiary))
        Box(
            Modifier.width(96.dp).weight(1f).clip(RoundedCornerShape(28.dp)).background(Pal.Raised)
                .pointerInput(enabled, min, max) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { p -> at(p.y, size.height.toFloat()).let { if (it != cur) { hap(Haptic.TICK); change(it) } } }
                }
                .pointerInput(enabled, min, max) {
                    if (!enabled) return@pointerInput
                    detectVerticalDragGestures { ch, _ ->
                        val v = at(ch.position.y, size.height.toFloat())
                        if (v != cur) { hap(Haptic.TICK); change(v) }
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val col = if (enabled) Pal.Accent else Pal.Tertiary
                val yv = size.height * (1f - frac)
                if (cFrac == null) {
                    drawRect(col, Offset(0f, yv), Size(size.width, size.height - yv))
                } else {
                    val yc = size.height * (1f - cFrac)
                    val top = minOf(yv, yc); val h = kotlin.math.abs(yv - yc)
                    if (h > 0.5f) drawRect(col, Offset(0f, top), Size(size.width, h))
                    drawLine(Pal.Label.copy(alpha = 0.35f), Offset(size.width * 0.25f, yc), Offset(size.width * 0.75f, yc), 2.dp.toPx(), StrokeCap.Round)
                }
                for (i in 1 until span) {
                    val y = size.height * i / span
                    drawLine(Color.Black.copy(alpha = 0.25f), Offset(size.width * 0.40f, y), Offset(size.width * 0.60f, y), 1.5.dp.toPx(), StrokeCap.Round)
                }
            }
        }
        Text(label, style = Type.Headline.copy(color = if (enabled) Pal.Label else Pal.Tertiary))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Key("−", enabled, width = 52.dp) { if (value > min) onChange(value - 1) }
            Key("+", enabled, width = 52.dp) { if (value < max) onChange(value + 1) }
        }
    }
}

/** Slider row with round − / + keys either side (for use while parked or with gloves). */
@Composable
fun StepScale(label: String, value: Int, min: Int, max: Int, display: (Int) -> String = { "$it" }, centre: Int? = null, enabled: Boolean = true, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Key("−", enabled) { if (value > min) onChange(value - 1) }
        FillSlider(value, min, max, Modifier.weight(1f), label, display, centre, enabled, onChange = onChange)
        Key("+", enabled) { if (value < max) onChange(value + 1) }
    }
}

// ------------------------------------------------------------------ segmented control

/** iOS segmented control, 64 dp; the selection thumb slides with a spring. selected = -1 → no thumb. */
@Composable
fun Selector(options: List<String>, selected: Int, enabled: Boolean = true, modifier: Modifier = Modifier, height: Dp = 64.dp, onSelect: (Int) -> Unit) {
    val hap = rememberHaptic()
    BoxWithConstraints(modifier.fillMaxWidth().height(height).clip(CtrlShape).background(Pal.Raised).padding(4.dp)) {
        val n = options.size.coerceAtLeast(1)
        val segW = maxWidth / n
        val x by animateDpAsState(segW * selected.coerceAtLeast(0), spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMedium), label = "thumb")
        if (selected in options.indices) {
            Box(
                Modifier.offset(x = x).width(segW).fillMaxHeight().clip(RoundedCornerShape(14.dp))
                    .background(if (enabled) Pal.Accent else Pal.Raised2),
            )
        }
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { i, o ->
                val on = i == selected
                if (i > 0) {
                    val hide = on || i - 1 == selected
                    Box(Modifier.width(1.dp).fillMaxHeight().padding(vertical = 14.dp).background(if (hide) Color.Transparent else Pal.Separator))
                }
                Box(
                    Modifier.weight(1f).fillMaxHeight().clickable(remember { MutableInteractionSource() }, null, enabled = enabled) { hap(Haptic.TICK); onSelect(i) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        o, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                        style = Type.Headline.copy(fontSize = 16.sp, color = when { !enabled -> Pal.Tertiary; on -> Pal.Label; else -> Pal.Label.copy(alpha = 0.85f) }),
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------ switch

/** iOS-style switch (scaled up: 64 × 38 dp). */
@Composable
fun IosSwitch(checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val hap = rememberHaptic()
    val pos by animateFloatAsState(if (checked) 1f else 0f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium), label = "sw")
    val track by animateColorAsState(if (checked && enabled) Pal.Accent else Pal.Raised2, label = "track")
    Box(
        Modifier.size(64.dp, 38.dp).clip(CircleShape).background(track)
            .clickable(remember { MutableInteractionSource() }, null, enabled = enabled) { hap(Haptic.KEY); onChange(!checked) }
            .padding(3.dp),
    ) {
        Box(Modifier.offset(x = 26.dp * pos).size(32.dp).clip(CircleShape).background(if (enabled) Color.White else Pal.Secondary))
    }
}

@Composable
fun Toggle(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(64.dp)) {
        Text(label, style = Type.Body.copy(color = if (enabled) Pal.Label else Pal.Tertiary), modifier = Modifier.weight(1f))
        IosSwitch(checked, enabled, onChange)
    }
}

// ------------------------------------------------------------------ text helpers

/** Status text with a small drawn glyph (check / exclamation), coloured by severity. */
@Composable
fun StateText(text: String, ok: Boolean?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (ok != null) StatusGlyph(ok, 18.dp)
        Text(text, style = Type.Callout.copy(color = when (ok) { true -> Pal.Label; false -> Pal.Orange; null -> Pal.Secondary }), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun StatusGlyph(ok: Boolean, size: Dp) {
    Canvas(Modifier.size(size)) {
        val col = if (ok) Pal.Green else Pal.Orange
        drawCircle(col)
        val w = size.toPx() * 0.12f
        if (ok) {
            val p = Path().apply {
                moveTo(this@Canvas.size.width * 0.28f, this@Canvas.size.height * 0.52f)
                lineTo(this@Canvas.size.width * 0.44f, this@Canvas.size.height * 0.67f)
                lineTo(this@Canvas.size.width * 0.73f, this@Canvas.size.height * 0.35f)
            }
            drawPath(p, Color.Black, style = Stroke(w, cap = StrokeCap.Round))
        } else {
            drawLine(Color.Black, Offset(center.x, this.size.height * 0.24f), Offset(center.x, this.size.height * 0.58f), w, StrokeCap.Round)
            drawCircle(Color.Black, w * 0.6f, Offset(center.x, this.size.height * 0.75f))
        }
    }
}

@Composable
fun Note(text: String, warn: Boolean = false) =
    Text(text, style = Type.Callout.copy(fontSize = 14.sp, color = if (warn) Pal.Orange else Pal.Secondary))

// ------------------------------------------------------------------ icons (SF-style line icons, drawn)

enum class Glyph { Amp, Tone, Presets, Test, Dsp, Diag, Settings }

@Composable
fun NavIcon(g: Glyph, color: Color, size: Dp = 24.dp) {
    Canvas(Modifier.size(size)) { drawGlyph(g, color) }
}

private fun DrawScope.drawGlyph(g: Glyph, c: Color) {
    val w = size.width
    val s = Stroke(w * 0.085f, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
    fun p(x: Float, y: Float) = Offset(x * w, y * w)
    when (g) {
        Glyph.Amp -> { // speaker cone + waves
            val body = Path().apply {
                moveTo(p(0.12f, 0.38f).x, p(0.12f, 0.38f).y); lineTo(p(0.30f, 0.38f).x, p(0.30f, 0.38f).y)
                lineTo(p(0.52f, 0.18f).x, p(0.52f, 0.18f).y); lineTo(p(0.52f, 0.82f).x, p(0.52f, 0.82f).y)
                lineTo(p(0.30f, 0.62f).x, p(0.30f, 0.62f).y); lineTo(p(0.12f, 0.62f).x, p(0.12f, 0.62f).y); close()
            }
            drawPath(body, c, style = s)
            drawArc(c, -45f, 90f, false, p(0.50f, 0.32f), Size(w * 0.24f, w * 0.36f), style = s)
            drawArc(c, -50f, 100f, false, p(0.48f, 0.16f), Size(w * 0.42f, w * 0.68f), style = s)
        }
        Glyph.Tone -> { // three vertical sliders
            for ((i, k) in listOf(0.62f, 0.32f, 0.52f).withIndex()) {
                val x = 0.22f + i * 0.28f
                drawLine(c, p(x, 0.14f), p(x, 0.86f), s.width, StrokeCap.Round)
                drawRoundRect(c, p(x - 0.10f, k - 0.06f), Size(w * 0.20f, w * 0.12f), CornerRadius(w * 0.05f))
            }
        }
        Glyph.Presets -> { // stacked rounded squares
            drawRoundRect(c, p(0.14f, 0.30f), Size(w * 0.56f, w * 0.56f), CornerRadius(w * 0.12f), style = s)
            drawRoundRect(c, p(0.30f, 0.14f), Size(w * 0.56f, w * 0.56f), CornerRadius(w * 0.12f), style = s)
        }
        Glyph.Test -> { // speaker box with woofer and tweeter
            drawRoundRect(c, p(0.20f, 0.08f), Size(w * 0.60f, w * 0.84f), CornerRadius(w * 0.12f), style = s)
            drawCircle(c, w * 0.08f, p(0.50f, 0.28f), style = s)
            drawCircle(c, w * 0.17f, p(0.50f, 0.62f), style = s)
        }
        Glyph.Dsp -> { // EQ bars
            val hs = listOf(0.45f, 0.75f, 0.30f, 0.60f)
            hs.forEachIndexed { i, h ->
                val x = 0.17f + i * 0.22f
                drawLine(c, p(x, 0.86f), p(x, 0.86f - h * 0.8f), s.width * 1.15f, StrokeCap.Round)
            }
        }
        Glyph.Settings -> { // gear: ring + 8 teeth
            drawCircle(c, w * 0.15f, p(0.5f, 0.5f), style = s)
            for (k in 0 until 8) {
                val ang = Math.toRadians(k * 45.0)
                val cx = kotlin.math.cos(ang).toFloat(); val cy = kotlin.math.sin(ang).toFloat()
                drawLine(c, p(0.5f + cx * 0.27f, 0.5f + cy * 0.27f), p(0.5f + cx * 0.40f, 0.5f + cy * 0.40f), s.width * 1.3f, StrokeCap.Round)
            }
            drawCircle(c, w * 0.29f, p(0.5f, 0.5f), style = s)
        }
        Glyph.Diag -> { // info circle
            drawCircle(c, w * 0.40f, p(0.5f, 0.5f), style = s)
            drawLine(c, p(0.5f, 0.45f), p(0.5f, 0.72f), s.width, StrokeCap.Round)
            drawCircle(c, w * 0.055f, p(0.5f, 0.30f))
        }
    }
}
