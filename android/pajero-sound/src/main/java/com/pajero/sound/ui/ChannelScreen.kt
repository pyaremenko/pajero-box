package com.pajero.sound.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pajero.sound.data.Amp
import com.pajero.sound.data.HiworldClient
import com.pajero.sound.data.MsClient
import com.pajero.sound.data.Shift
import com.pajero.sound.data.Snd
import com.pajero.sound.data.Stereo
import com.pajero.sound.data.spkName

/** Original amp balance while the listen test is active (null = test off). Survives tab switches only via restore. */
private var listenSaved by mutableStateOf<Int?>(null)
private var listenNow by mutableStateOf<Int?>(null)

private fun listen(target: Int, current: Int) {
    if (listenSaved == null) listenSaved = current
    listenNow = target
    Amp.balance(target)
    MsClient.log("listen test: amp balance -> $target (yours: $listenSaved)")
}

private fun listenRestore() {
    val s = listenSaved ?: return
    Amp.balance(s)
    MsClient.log("listen test off: amp balance back to $s")
    listenSaved = null; listenNow = null
}

private fun shiftColor(s: Shift) = when {
    !s.known -> Pal.Tertiary
    s.centred -> Pal.Green
    else -> Pal.Orange
}

/**
 * Channels: everything between the source and the speakers that can move the stereo image, as centred bars
 * (left of centre = pulls left), the four Teyes outputs, and a full-left / full-right listen test on the amp.
 */
@Composable
fun ChannelScreen() {
    val a = ampState()
    DisposableEffect(Unit) { onDispose { listenRestore() } }

    fun lvl(k: Int) = MsClient.sIdx(Snd.U_SPK_LEVEL, k)?.getOrNull(1)
    fun dly(k: Int) = MsClient.sIdx(Snd.U_DELAY, k)?.getOrNull(1)
    val bf = MsClient.sound[MsClient.key(Snd.U_BALFAD)]
    val fl = 0x11000; val fr = 0x12000
    val st = HiworldClient.boxStatus?.takeIf { HiworldClient.boxStatusFresh && it.stateValid }
    val myBal = listenSaved ?: a.balance
    val shifts = listOf(
        Stereo.teyesBalance(bf?.getOrNull(0)),
        Stereo.teyesLevel(lvl(fl), lvl(fr)),
        Stereo.teyesDelay(dly(fl), dly(fr)),
        Stereo.ampBalance("Amp balance (app)", if (a.valid) myBal else null),
        Stereo.ampBalance("Amp balance (amp reports)", st?.balance),
    )
    // the listen test moves the amp on purpose: leave the reported value out of the verdict meanwhile
    val judged = if (listenSaved != null) shifts.dropLast(1) else shifts
    val net = Stereo.net(judged)

    Row(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1.35f).fillMaxHeight().card().padding(20.dp)) {
            Text("STEREO IMAGE", style = Type.Section)
            Spacer(Modifier.height(6.dp))
            val anyOff = judged.any { it.known && !it.centred }
            Text(Stereo.verdict(judged), style = Type.Headline.copy(color = if (anyOff) Pal.Orange else Pal.Green),
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(14.dp))
            ImageMeter(net, anyOff)
            Spacer(Modifier.height(18.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.SpaceEvenly) {
                shifts.forEach { ShiftRow(it) }
            }
            Note("Bars: left of the centre line pulls the sound left, right pulls right; grey = value not reported. " +
                "Only Teyes FRONT L/R reach the amplifier. The Teyes EQ is shared by L and R and cannot shift the image.")
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Panel("Teyes outputs") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutBox("FL", lvl(fl), dly(fl), true, Modifier.weight(1f))
                    OutBox("FR", lvl(fr), dly(fr), true, Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutBox(spkName(0x21000), lvl(0x21000), dly(0x21000), false, Modifier.weight(1f))
                    OutBox(spkName(0x22000), lvl(0x22000), dly(0x22000), false, Modifier.weight(1f))
                }
                val fad = bf?.getOrNull(1)
                if (fad != null && fad > Stereo.TEYES_MID) {
                    Spacer(Modifier.height(8.dp))
                    Note("Teyes fader is towards the rear ($fad of 16): the amplifier gets a weaker signal.", warn = true)
                }
            }
            Panel("Listen test", Modifier.weight(1f)) {
                val on = listenSaved != null
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Action("Full left", Modifier.weight(1f), primary = listenNow == 22, enabled = a.valid) { listen(22, a.balance) }
                    Action("Centre", Modifier.weight(1f), primary = listenNow == 11, enabled = a.valid) { listen(11, a.balance) }
                    Action("Full right", Modifier.weight(1f), primary = listenNow == 0, enabled = a.valid) { listen(0, a.balance) }
                }
                Spacer(Modifier.height(10.dp))
                Action(if (on) "Back to my balance (${Stereo.side(Stereo.AMP_MID - (listenSaved ?: 11))})" else "Back to my balance",
                    Modifier.fillMaxWidth(), enabled = on) { listenRestore() }
                Spacer(Modifier.height(10.dp))
                Note("Moves the amplifier balance all the way, then puts yours back (also when you leave this tab). " +
                    "If one side stays weaker at its own full setting while everything on the left is green, " +
                    "look at a speaker or the wiring, not the settings.")
            }
        }
    }
}

/** L ··· centre ··· R track with the rough overall direction. */
@Composable
private fun ImageMeter(net: Float, off: Boolean) {
    val x by animateFloatAsState(net, label = "net")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("L", style = Type.Value.copy(color = Pal.Secondary), modifier = Modifier.width(28.dp))
        Canvas(Modifier.weight(1f).height(44.dp)) {
            val cy = size.height / 2
            drawRoundRect(Pal.Raised, Offset(0f, cy - 6.dp.toPx()), Size(size.width, 12.dp.toPx()), CornerRadius(6.dp.toPx()))
            for (i in 1..9) {
                val tx = size.width * i / 10f
                val h = if (i == 5) 22.dp.toPx() else 8.dp.toPx()
                drawLine(if (i == 5) Pal.Label else Pal.Tertiary, Offset(tx, cy - h / 2), Offset(tx, cy + h / 2), 2.dp.toPx())
            }
            val px = size.width / 2 * (1 + x)
            val c = if (off) Pal.Orange else Pal.Green
            drawCircle(c.copy(alpha = 0.25f), 20.dp.toPx(), Offset(px, cy))
            drawCircle(c, 11.dp.toPx(), Offset(px, cy))
        }
        Text("R", style = Type.Value.copy(color = Pal.Secondary), modifier = Modifier.width(28.dp), textAlign = TextAlign.End)
    }
    Text("Overall: " + Stereo.direction(net) + " (rough: the stages use different units)", style = Type.Small,
        modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
}

@Composable
private fun ShiftRow(s: Shift) {
    val col = shiftColor(s)
    val f by animateFloatAsState(s.frac ?: 0f, label = "shift")
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(54.dp)) {
        Column(Modifier.width(230.dp)) {
            Text(s.label, style = Type.Headline.copy(fontSize = 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(s.detail, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Canvas(Modifier.weight(1f).height(26.dp)) {
            val r = CornerRadius(6.dp.toPx())
            drawRoundRect(Pal.Raised, Offset.Zero, size, r)
            val mid = size.width / 2
            if (s.known && !s.centred) {
                val w = (mid * kotlin.math.abs(f)).coerceAtLeast(6.dp.toPx())
                val left = if (f < 0) mid - w else mid
                drawRoundRect(col, Offset(left, 3.dp.toPx()), Size(w, size.height - 6.dp.toPx()), r)
            } else if (s.known) {
                drawCircle(col, 6.dp.toPx(), Offset(mid, size.height / 2))
            }
            drawLine(Pal.Label.copy(alpha = 0.6f), Offset(mid, 0f), Offset(mid, size.height), 2.dp.toPx())
        }
        Text(Stereo.side(s.value), style = Type.Headline.copy(color = col, fontSize = 16.sp),
            modifier = Modifier.width(86.dp), textAlign = TextAlign.End)
    }
}

/** One Teyes output: level and delay, green when neutral (level 8, delay 0). */
@Composable
private fun OutBox(name: String, level: Int?, delay: Int?, toAmp: Boolean, modifier: Modifier) {
    val neutral = (level ?: 8) == 8 && (delay ?: 0) == 0
    val unknown = neutral && (level == null || delay == null)   // nothing wrong seen, but not everything reported
    val edge: Color = when {
        !toAmp -> Pal.Separator
        unknown -> Pal.Tertiary
        neutral -> Pal.Green
        else -> Pal.Orange
    }
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.clip(shape).background(Pal.Raised).border(2.dp, edge, shape).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = Type.Value.copy(color = if (toAmp) Pal.Label else Pal.Secondary))
            Spacer(Modifier.width(8.dp))
            Text(if (toAmp) "→ amplifier" else "not used by the amp", style = Type.Small, maxLines = 1)
        }
        Text("Level ${level ?: "?"}${level?.let { "  (${dbText(it)})" } ?: ""} · Delay ${delay ?: "?"}",
            style = Type.Callout.copy(fontSize = 14.sp, color = if (toAmp) Pal.Label else Pal.Secondary), maxLines = 1)
    }
}

/** Teyes speaker level 0..16, 8 = 0 dB; the step size is not known, so show steps. */
private fun dbText(level: Int) = when {
    level == 8 -> "0"
    level > 8 -> "+${level - 8} step"
    else -> "${level - 8} step"
}
