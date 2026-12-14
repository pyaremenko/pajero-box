package com.pajero.sound.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pajero.sound.R
import kotlin.math.hypot
import kotlin.math.roundToInt

/*
 * Cabin view: top-down line drawing of the user's Pajero IV LWB (V98W, 7 seats), generated with Higgsfield and
 * prepared as res/drawable-nodpi/cabin_pajero.png (557x1200, white strokes on transparent, FRONT = UP; source
 * generated reference image, not in the repo). The bitmap is tinted light grey and fitted into the canvas; speaker
 * symbols, labels, seat highlight and the fader/balance dot are vector overlays in IMAGE-normalised coordinates
 * (x = px/557 left -> right, y = px/1200 front -> rear).
 * One speaker symbol per Rockford 8701A222 output (11 channels, see docs/HARDWARE.md).
 *
 * ASSUMPTION (not verified on the car): the exact mounting places of the reargate speakers and of the
 * subwoofer. The car has ONE subwoofer (user, 2026-12-13); the amp's two sub outputs (P002-7/17, P002-8/18) most
 * likely drive its two voice coils [I]. Drawn as a single sub box in the cargo area.
 */
private const val IMG_W = 557f
private const val IMG_H = 1200f
private const val ASPECT = IMG_W / IMG_H   // width / height of the drawing

private val Ink = Color.White.copy(alpha = 0.78f)   // overlay strokes
private val Faint = Color.White.copy(alpha = 0.22f) // grid
private val CabinTint = ColorFilter.tint(Color(0xFFC7C7CC).copy(alpha = 0.85f), BlendMode.SrcIn)

/** Listening area that the fader/balance dot moves in: front seats (top) .. 3rd row (bottom); centre = 2nd-row bench. */
private val PAD = Rect(0.22f, 0.42f, 0.78f, 0.725f)

/**
 * ch = speaker-test channel / level index (order of SPEAKERS). Both sub outputs share the single SUB test code
 * (fw/core rf_test_code: channel 10 -> 9) -> the sub is channel 9.
 * angle = direction the cone faces (0 = right, 90 = down). sub = draw as a subwoofer box.
 * side = where the label goes: -1 left of the body, +1 right of the body, 0 above (dy < 0) / below (dy > 0) the icon;
 * ly = fixed image-y of the label centre (CENTRE label sits on the empty bonnet, clear of the windscreen lines).
 */
private data class Spk(val x: Float, val y: Float, val angle: Float, val label: String, val ch: Int, val side: Int, val dy: Float = 0f, val ly: Float? = null, val sub: Boolean = false)

private val SPK = listOf(
    Spk(0.18f, 0.305f, 90f, "TW", 0, -1), Spk(0.82f, 0.305f, 90f, "TW", 1, +1),
    Spk(0.10f, 0.42f, 0f, "FRONT", 2, -1), Spk(0.90f, 0.42f, 180f, "FRONT", 3, +1),
    Spk(0.10f, 0.575f, 0f, "REAR", 4, -1), Spk(0.90f, 0.575f, 180f, "REAR", 5, +1),
    Spk(0.50f, 0.275f, 90f, "CENTRE", 6, 0, dy = -1f, ly = 0.20f),
    Spk(0.22f, 0.82f, 0f, "GATE", 7, -1), Spk(0.78f, 0.82f, 180f, "GATE", 8, +1),
    Spk(0.50f, 0.86f, 0f, "SUB-W", 9, 0, dy = +1f, sub = true),
)

/** Seat places in the drawing (image-normalised rects). Rows: 1st 0..1, 2nd-row bench 2..4, 3rd row 5..6. */
private val SEATS = listOf(
    Rect(0.197f, 0.362f, 0.440f, 0.485f), Rect(0.560f, 0.362f, 0.804f, 0.485f),
    Rect(0.197f, 0.515f, 0.380f, 0.640f), Rect(0.380f, 0.515f, 0.583f, 0.640f), Rect(0.583f, 0.515f, 0.802f, 0.640f),
    Rect(0.273f, 0.667f, 0.500f, 0.783f), Rect(0.500f, 0.667f, 0.736f, 0.783f),
)

/** Drawing rect: the image fitted into w x h, aspect preserved, centred. */
private fun box(w: Float, h: Float): Rect {
    val bh = minOf(h, w / ASPECT)
    val bw = bh * ASPECT
    return Rect((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2)
}

private fun Rect.at(x: Float, y: Float) = Offset(left + x * width, top + y * height)

private fun DrawScope.cabin(img: ImageBitmap, b: Rect, highlightSeat: Int) {
    drawImage(
        img, IntOffset.Zero, IntSize(img.width, img.height),
        IntOffset(b.left.roundToInt(), b.top.roundToInt()), IntSize(b.width.roundToInt(), b.height.roundToInt()),
        colorFilter = CabinTint, filterQuality = FilterQuality.High,
    )
    SEATS.getOrNull(highlightSeat)?.let { s ->
        val tl = b.at(s.left, s.top); val br = b.at(s.right, s.bottom)
        val inset = b.width * 0.01f
        val o = Offset(tl.x + inset, tl.y + inset); val sz = Size(br.x - tl.x - 2 * inset, br.y - tl.y - 2 * inset)
        drawRoundRect(Pal.AccentDim, o, sz, CornerRadius(b.width * 0.03f))
        drawRoundRect(Pal.Accent.copy(alpha = 0.7f), o, sz, CornerRadius(b.width * 0.03f), style = Stroke(1.5.dp.toPx()))
    }
}

/** Speaker symbol: magnet block + cone, pointing along `angle`. */
private fun DrawScope.speakerIcon(c: Offset, s: Float, angle: Float, color: Color, sw: Float) {
    rotate(angle, c) {
        val mag = Size(s * 0.42f, s * 0.62f)
        drawRect(color, Offset(c.x - s * 0.55f, c.y - mag.height / 2), mag, style = Stroke(sw))
        val cone = Path().apply {
            moveTo(c.x - s * 0.13f, c.y - s * 0.31f)
            lineTo(c.x + s * 0.40f, c.y - s * 0.62f)
            lineTo(c.x + s * 0.40f, c.y + s * 0.62f)
            lineTo(c.x - s * 0.13f, c.y + s * 0.31f)
            close()
        }
        drawPath(cone, color, style = Stroke(sw, join = StrokeJoin.Round))
    }
}

private fun DrawScope.subIcon(c: Offset, s: Float, color: Color, sw: Float) {
    drawRoundRect(color, Offset(c.x - s * 1.0f, c.y - s * 0.62f), Size(s * 2.0f, s * 1.24f), CornerRadius(s * 0.18f), style = Stroke(sw))
    drawCircle(color, s * 0.42f, c, style = Stroke(sw))
    drawCircle(color, s * 0.12f, c, style = Stroke(sw))
}

private fun DrawScope.speakers(b: Rect, tm: TextMeasurer, levels: List<Float>, selected: Int, showLabels: Boolean) {
    val s = maxOf(b.width * 0.058f, 9.dp.toPx())
    val sw = 1.8.dp.toPx()
    // 11 sp on the 720p screen, grows with the drawing on the 2K screen
    val fs = (b.height / 520.dp.toPx() * 11f).coerceIn(11f, 16f).sp
    SPK.forEach { k ->
        val c = b.at(k.x, k.y)
        val lv = levels.getOrElse(k.ch) { 0f }.coerceIn(0f, 1f)
        val sel = k.ch == selected
        val col = when {
            sel -> Pal.Accent
            lv > 0.02f -> Color(0xFF6FB6FF).copy(alpha = 0.35f + 0.65f * lv) // estimated level, subtle
            else -> Color.White
        }
        // opaque card-coloured backing so the symbol reads over the line drawing
        if (k.sub) drawRoundRect(Pal.Card, Offset(c.x - s * 1.15f, c.y - s * 0.78f), Size(s * 2.3f, s * 1.56f), CornerRadius(s * 0.25f))
        else drawCircle(Pal.Card, s * 0.8f, c)
        if (k.sub) subIcon(c, s, col, sw) else speakerIcon(c, s * 0.85f, k.angle, col, sw)
        if (!showLabels) return@forEach
        val lc = if (sel) Pal.Accent else Pal.Secondary
        val style = TextStyle(fontFamily = Fonts.text, fontWeight = FontWeight.SemiBold, fontSize = fs, letterSpacing = 0.6.sp, color = lc)
        val r = tm.measure(k.label, style)
        val gap = 6.dp.toPx()
        val tw = r.size.width.toFloat(); val th = r.size.height.toFloat()
        val room = if (k.side < 0) b.left else size.width - b.right   // free space beside the body
        if (k.side != 0 && room >= tw + gap * 2) {
            // label outside the car body, thin leader line from the symbol
            val lineEnd = if (k.side < 0) b.left - gap / 2 else b.right + gap / 2
            val from = Offset(c.x + k.side * s * 0.85f, c.y)
            drawLine(lc.copy(alpha = 0.45f), from, Offset(lineEnd, c.y), 1.dp.toPx(), StrokeCap.Round)
            val x = if (k.side < 0) lineEnd - gap / 2 - tw else lineEnd + gap / 2
            drawText(r, topLeft = Offset(x, c.y - th / 2))
        } else {
            val dy = if (k.side != 0) 1f else k.dy
            val y = k.ly?.let { b.at(0f, it).y } ?: c.y + dy * (s * (if (k.sub) 0.8f else 0.85f) + gap / 2 + th / 2)
            drawText(r, topLeft = Offset(c.x - tw / 2, y - th / 2))
        }
    }
}

/**
 * Fader / balance control: cabin drawing with a draggable listening-point dot.
 * fader 0..22 (22 = front = up), balance 0..22 (22 = left), 11 = centre.
 */
@Composable
fun CabinPad(modifier: Modifier, levels: List<Float>, fader: Int, balance: Int, enabled: Boolean, onChange: (fader: Int, balance: Int) -> Unit) {
    val change by rememberUpdatedState(onChange)
    val curF by rememberUpdatedState(fader)
    val curB by rememberUpdatedState(balance)
    val hap = rememberHaptic()
    val tm = rememberTextMeasurer()
    val img = ImageBitmap.imageResource(R.drawable.cabin_pajero)
    val fy by animateFloatAsState((22 - fader) / 22f, spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow), label = "fy")
    val bx by animateFloatAsState((22 - balance) / 22f, spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow), label = "bx")
    fun fromPoint(p: Offset, w: Float, h: Float) {
        val b = box(w, h)
        val px = (p.x - b.left) / b.width; val py = (p.y - b.top) / b.height
        val f = (22 - (py - PAD.top) / PAD.height * 22f).roundToInt().coerceIn(0, 22)
        val bl = (22 - (px - PAD.left) / PAD.width * 22f).roundToInt().coerceIn(0, 22)
        if (f != curF || bl != curB) { hap(Haptic.TICK); change(f, bl) }
    }
    Canvas(
        modifier
            .pointerInput(enabled) { if (enabled) detectTapGestures { fromPoint(it, size.width.toFloat(), size.height.toFloat()) } }
            .pointerInput(enabled) { if (enabled) detectDragGestures { ch, _ -> fromPoint(ch.position, size.width.toFloat(), size.height.toFloat()) } },
    ) {
        val b = box(size.width, size.height)
        val dot = b.at(PAD.left + PAD.width * bx, PAD.top + PAD.height * fy)
        val nearest = SEATS.indices.minByOrNull { val c = b.at(SEATS[it].center.x, SEATS[it].center.y); hypot(c.x - dot.x, c.y - dot.y) } ?: -1
        cabin(img, b, if (curF == 11 && curB == 11) -1 else nearest)
        speakers(b, tm, levels, -1, showLabels = true)
        // grid through the listening area + centre target ring
        val pc = b.at(PAD.left + PAD.width / 2, PAD.top + PAD.height / 2)
        drawLine(Faint, b.at(PAD.left, PAD.top + PAD.height / 2), b.at(PAD.right, PAD.top + PAD.height / 2), 1.dp.toPx())
        drawLine(Faint, b.at(PAD.left + PAD.width / 2, PAD.top), b.at(PAD.left + PAD.width / 2, PAD.bottom), 1.dp.toPx())
        drawCircle(Ink, 16.dp.toPx(), pc, style = Stroke(1.5.dp.toPx()))
        // listening point
        val acc = if (enabled) Pal.Accent else Pal.Secondary
        drawLine(acc.copy(alpha = 0.5f), Offset(dot.x, b.at(0f, PAD.top).y), Offset(dot.x, b.at(0f, PAD.bottom).y), 1.dp.toPx(), StrokeCap.Round)
        drawLine(acc.copy(alpha = 0.5f), Offset(b.at(PAD.left, 0f).x, dot.y), Offset(b.at(PAD.right, 0f).x, dot.y), 1.dp.toPx(), StrokeCap.Round)
        drawCircle(acc, 10.dp.toPx(), dot)
        drawCircle(Color.White, 10.dp.toPx(), dot, style = Stroke(2.dp.toPx()))
    }
}

/** D-pad: ▲ ▼ step the fader (front/rear), ◀ ▶ the balance (left/right); the middle key centres both. */
@Composable
fun FaderDpad(enabled: Boolean, fader: Int, balance: Int, onChange: (Int, Int) -> Unit, onCentre: () -> Unit) {
    val gap = 6.dp
    val k = 58.dp
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(gap)) {
        Key("▲", enabled, width = k) { onChange((fader + 1).coerceAtMost(22), balance) }
        Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
            Key("◀", enabled, width = k) { onChange(fader, (balance + 1).coerceAtMost(22)) }
            Key("●", enabled, width = k, onClick = onCentre)
            Key("▶", enabled, width = k) { onChange(fader, (balance - 1).coerceAtLeast(0)) }
        }
        Key("▼", enabled, width = k) { onChange((fader - 1).coerceAtLeast(0), balance) }
    }
}

/** Speaker picker for the test tab: tap a speaker symbol -> test channel (SPK.ch); the selected channel is drawn in the accent colour. */
@Composable
fun CabinSpeakers(modifier: Modifier, selected: Int, enabled: Boolean, onSpeaker: (Int) -> Unit) {
    val pick by rememberUpdatedState(onSpeaker)
    val hap = rememberHaptic()
    val tm = rememberTextMeasurer()
    val img = ImageBitmap.imageResource(R.drawable.cabin_pajero)
    Canvas(
        modifier.pointerInput(enabled) {
            if (!enabled) return@pointerInput
            detectTapGestures { p ->
                val b = box(size.width.toFloat(), size.height.toFloat())
                val i = SPK.indices.minByOrNull { val c = b.at(SPK[it].x, SPK[it].y); hypot(c.x - p.x, c.y - p.y) } ?: -1
                val c = if (i >= 0) b.at(SPK[i].x, SPK[i].y) else Offset.Zero
                if (i >= 0 && hypot(c.x - p.x, c.y - p.y) < maxOf(b.width * 0.12f, 36.dp.toPx())) { hap(Haptic.KEY); pick(SPK[i].ch) }
            }
        },
    ) {
        val b = box(size.width, size.height)
        cabin(img, b, -1)
        speakers(b, tm, emptyList(), selected, showLabels = true)
    }
}
