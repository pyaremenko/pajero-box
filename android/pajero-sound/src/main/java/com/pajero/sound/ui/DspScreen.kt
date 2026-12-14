package com.pajero.sound.ui

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pajero.sound.R
import com.pajero.sound.data.MsClient
import com.pajero.sound.data.Snd
import com.pajero.sound.data.rockfordSafeItems
import com.pajero.sound.data.SafeItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val PREFS = "dsp"

object DspPrefs {
    fun safeTestPassed(ctx: Context) = ctx.getSharedPreferences(PREFS, 0).getBoolean("safe_ok", false)
    fun setSafeTest(ctx: Context, v: Boolean) = ctx.getSharedPreferences(PREFS, 0).edit().putBoolean("safe_ok", v).apply()
    fun watchdog(ctx: Context) = ctx.getSharedPreferences(PREFS, 0).getBoolean("watchdog", false)
    fun setWatchdog(ctx: Context, v: Boolean) = ctx.getSharedPreferences(PREFS, 0).edit().putBoolean("watchdog", v).apply()
}

fun bandGain(b: Int) = MsClient.sIdx(Snd.U_BAND, b)?.getOrNull(1) ?: 10
fun bandFreq(b: Int) = MsClient.sIdx(Snd.U_FREQ, b)?.getOrNull(1) ?: 0
fun bandQ(b: Int) = MsClient.sIdx(Snd.U_Q, b)?.getOrNull(1) ?: 24

fun setBand(b: Int, g: Int) = MsClient.soundCmd(Snd.C_BAND, intArrayOf(b, g.coerceIn(0, 20)), MsClient.key(Snd.U_BAND, b))

/** Current Teyes value of a Rockford-safe item, null = not reported by com.syu.ms (unknown, NOT "ok"). */
fun safeCur(s: SafeItem): IntArray? = if (s.key >= 0) MsClient.sIdx(s.update, s.key) else MsClient.sound[MsClient.key(s.update)]

/**
 * One line with everything in the Teyes DSP that can make the amp's L and R inputs differ (only FRONT L/R reach the
 * Rockford amp). "?" = Teyes has not reported the value.
 */
fun stereoSummary(): String {
    fun v(u: Int, k: Int) = MsClient.sIdx(u, k)?.getOrNull(1)?.toString() ?: "?"
    val bf = MsClient.sound[MsClient.key(Snd.U_BALFAD)]
    val pos = MsClient.sound[MsClient.key(Snd.U_POSITION)]
    val link = MsClient.sound[MsClient.key(Snd.U_SPK_LINK)]?.getOrNull(0)
    return "Teyes L/R → amp: balance ${bf?.getOrNull(0) ?: "?"}/16 (8 = centre), fader ${bf?.getOrNull(1) ?: "?"}" +
        " · delay FL ${v(Snd.U_DELAY, 0x11000)} / FR ${v(Snd.U_DELAY, 0x12000)}" +
        " · level FL ${v(Snd.U_SPK_LEVEL, 0x11000)} / FR ${v(Snd.U_SPK_LEVEL, 0x12000)}" +
        (if (link != null) " · speaker link $link" else "") +
        (if (pos != null) " · listening position ${pos.joinToString(",")}" else "")
}

/** Items of the Rockford-safe lock that currently differ from the wanted value. */
fun safeDrift() = rockfordSafeItems().filter { s ->
    val cur = if (s.key >= 0) MsClient.sIdx(s.update, s.key) else MsClient.sound[MsClient.key(s.update)]
    cur != null && !cur.contentEquals(s.want)
}

/** Values the last "Apply neutral" replaced, so it can be undone: (item, previous ints). */
var neutralUndo by mutableStateOf<List<Pair<SafeItem, IntArray>>>(emptyList())

fun applySafe() {
    val prev = mutableListOf<Pair<SafeItem, IntArray>>()
    for (s in safeDrift()) {
        val cur = if (s.key >= 0) MsClient.sIdx(s.update, s.key) else MsClient.sound[MsClient.key(s.update)]
        if (cur != null) prev += s to cur.copyOf()
        MsClient.soundCmd(s.cmd, s.ints, if (s.key >= 0) MsClient.key(s.update, s.key) else MsClient.key(s.update))
    }
    if (prev.isNotEmpty()) neutralUndo = prev
    MsClient.log("Neutral Teyes settings applied; previous: " + prev.joinToString { "${it.first.label}=${it.second.joinToString(",")}" })
}

/** Puts back what the last applySafe() changed (the stored update value is the cmd argument for these items). */
fun undoSafe() {
    for ((s, v) in neutralUndo) MsClient.soundCmd(s.cmd, v, if (s.key >= 0) MsClient.key(s.update, s.key) else MsClient.key(s.update))
    MsClient.log("Neutral undone: " + neutralUndo.joinToString { "${it.first.label}=${it.second.joinToString(",")}" })
    neutralUndo = emptyList()
}

/** Manual recovery: Teyes "surround" block back on (cmd 30 = 1), the stock value on this CC3. */
fun surroundOn() {
    MsClient.soundCmd(Snd.C_SURROUND, intArrayOf(1), MsClient.key(Snd.U_SURROUND))
    MsClient.log("Teyes surround block back on (cmd 30 [1])")
}

private fun fmtHz(hz: Int) = if (hz >= 1000) "${"%.1f".format(hz / 1000f).removeSuffix(".0")}k" else "$hz"

/**
 * Teyes DSP tab: the 27-band equalizer takes the whole screen. Everything else (Teyes presets, power
 * conditioning, the Rockford-safe lock, the write test) sits in a compact toolbar and a side sheet.
 */
@Composable
fun DspScreen() {
    val ctx = LocalContext.current
    val c = MsClient
    val driver = c.s1(Snd.U_MODULE_ID)
    val bands = Snd.bandsFor(driver)
    val known = bands > 0
    var safeOk by remember { mutableStateOf(DspPrefs.safeTestPassed(ctx)) }
    var sel by remember { mutableIntStateOf(-1) }
    var sheet by remember { mutableStateOf(false) }
    val writable = known && safeOk && c.connected
    val drift = safeDrift()

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // ---- toolbar
            Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val maxBoost = (0 until bands).maxOfOrNull { bandGain(it) - 10 } ?: 0
                Column(Modifier.weight(1f)) {
                    Text(Snd.driverName(driver), style = Type.Headline.copy(color = if (known) Pal.Label else Pal.Orange), maxLines = 1)
                    Text(
                        if (!known) stringResource(R.string.unknown_driver, driver) else stringResource(R.string.headroom, maxBoost),
                        style = Type.Small.copy(fontSize = 13.sp, color = if (!known || maxBoost > 6) Pal.Orange else Pal.Secondary), maxLines = 1,
                    )
                }
                if (!safeOk) Action(stringResource(R.string.run_test), primary = true, enabled = known && c.connected) { sheet = true }
                if (maxBoost > 3) Action(stringResource(R.string.auto_headroom), enabled = writable) {
                    val cut = maxBoost - 3; for (b in 0 until bands) setBand(b, bandGain(b) - cut)
                }
                Action(stringResource(R.string.flat), enabled = writable) { for (b in 0 until bands) if (bandGain(b) != 10) setBand(b, 10) }
                Row(
                    Modifier.height(64.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp)).background(Pal.Raised).padding(start = 18.dp, end = 13.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(R.string.loudness), style = Type.Headline)
                    IosSwitch(c.s1(Snd.U_LOUD, 0) == 1, writable) { v -> c.soundCmd(Snd.C_LOUD, intArrayOf(if (v) 1 else 0), c.key(Snd.U_LOUD)) }
                }
                Action(stringResource(R.string.dsp_settings) + if (drift.isNotEmpty()) " (${drift.size})" else "", primary = drift.isNotEmpty()) { sheet = true }
            }
            // ---- equalizer (full width / height)
            Column(Modifier.fillMaxWidth().weight(1f).card().padding(start = 12.dp, end = 20.dp, top = 20.dp, bottom = 14.dp)) {
                EqSliders(Modifier.fillMaxWidth().weight(1f), bands, sel, writable, onSelect = { sel = it })
            }
            // ---- selected band
            Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (sel in 0 until bands) {
                    Text(stringResource(R.string.band_n, sel + 1), style = Type.Headline, modifier = Modifier.width(90.dp))
                    Text("${fmtHz(bandFreq(sel))} Hz", style = Type.Value, modifier = Modifier.width(110.dp))
                    Text("%+d dB".format(bandGain(sel) - 10), style = Type.Value.copy(color = Pal.Accent), modifier = Modifier.width(90.dp))
                    Text("Q ${"%.1f".format((bandQ(sel) + 6) / 10f)}", style = Type.Value, modifier = Modifier.weight(1f))
                    LabeledPair(stringResource(R.string.gain), writable, { setBand(sel, bandGain(sel) - 1) }, { setBand(sel, bandGain(sel) + 1) })
                    LabeledPair("Q", writable,
                        { c.soundCmd(Snd.C_Q, intArrayOf(sel, (bandQ(sel) - 2).coerceAtLeast(0)), c.key(Snd.U_Q, sel)) },
                        { c.soundCmd(Snd.C_Q, intArrayOf(sel, (bandQ(sel) + 2).coerceAtMost(60)), c.key(Snd.U_Q, sel)) })
                    LabeledPair("Hz", writable,
                        { c.soundCmd(Snd.C_FREQ, intArrayOf(sel, (bandFreq(sel) * 0.94f).roundToInt().coerceAtLeast(20)), c.key(Snd.U_FREQ, sel)) },
                        { c.soundCmd(Snd.C_FREQ, intArrayOf(sel, (bandFreq(sel) * 1.06f).roundToInt().coerceAtMost(20000)), c.key(Snd.U_FREQ, sel)) })
                } else {
                    Text(stringResource(R.string.eq_hint), style = Type.Callout)
                }
            }
        }

        // ---- side sheet
        AnimatedVisibility(sheet, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(remember { MutableInteractionSource() }, null) { sheet = false })
        }
        AnimatedVisibility(sheet, Modifier.align(Alignment.CenterEnd), enter = slideInHorizontally { it }, exit = slideOutHorizontally { it }) {
            Column(
                Modifier.width(480.dp).fillMaxHeight().padding(8.dp).card(androidx.compose.foundation.shape.RoundedCornerShape(28.dp), strong = true).padding(start = 16.dp, end = 20.dp, bottom = 20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.dsp_settings), style = Type.Title, modifier = Modifier.weight(1f))
                    Action(stringResource(R.string.done), primary = true) { sheet = false }
                }
                if (!safeOk) WriteTest(known && c.connected) { safeOk = true }
                Group(stringResource(R.string.teyes_presets), single = {
                    LazyVerticalGrid(GridCells.Fixed(3), Modifier.heightIn(max = 240.dp).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(Snd.PRESET_NAMES) { i, n ->
                            Action(n, Modifier.fillMaxWidth(), primary = c.s1(Snd.U_PRESET) == i, enabled = writable, height = 56.dp) {
                                c.soundCmd(Snd.C_PRESET, intArrayOf(i), c.key(Snd.U_PRESET))
                            }
                        }
                    }
                })
                Group(stringResource(R.string.power_cond), single = {
                    Column(Modifier.padding(16.dp)) {
                        StepScale(stringResource(R.string.level), c.s1(Snd.U_POWER, 60).coerceIn(0, 100), 0, 100, enabled = writable) {
                            c.soundCmd(Snd.C_POWER, intArrayOf(it), c.key(Snd.U_POWER))
                        }
                        Note(stringResource(R.string.power_cond_note))
                    }
                })
                RockfordSafePanel(writable)
            }
        }
    }
}

@Composable
private fun LabeledPair(label: String, enabled: Boolean, minus: () -> Unit, plus: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Key("−", enabled, onClick = minus)
        Text(label, style = Type.Label, modifier = Modifier.width(38.dp), textAlign = TextAlign.Center)
        Key("+", enabled, onClick = plus)
    }
}

@Composable
private fun WriteTest(enabled: Boolean, onPassed: () -> Unit) {
    val ctx = LocalContext.current
    val c = MsClient
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf("") }
    var ok by remember { mutableStateOf(false) }
    Group(stringResource(R.string.safe_test), single = {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Note(stringResource(R.string.safe_test_note))
            Action(stringResource(R.string.run_test), Modifier.fillMaxWidth(), primary = true, enabled = enabled) {
                scope.launch {
                    val b = 1
                    val orig = bandGain(b)
                    val want = if (orig < 20) orig + 1 else orig - 1
                    msg = "Writing band ${b + 1}: $orig to $want"
                    setBand(b, want)
                    var good = false
                    repeat(30) { if (!good) { delay(100); good = bandGain(b) == want } }
                    setBand(b, orig)
                    delay(600)
                    ok = good && bandGain(b) == orig
                    if (ok) { DspPrefs.setSafeTest(ctx, true); msg = "Confirmed and restored"; onPassed() }
                    else msg = "The head unit did not confirm the change. Writing stays off."
                    c.log("DSP write test: $msg")
                }
            }
            if (msg.isNotEmpty()) StateText(msg, ok)
        }
    })
}

@Composable
fun RockfordSafePanel(writable: Boolean) {
    val ctx = LocalContext.current
    var watch by remember { mutableStateOf(DspPrefs.watchdog(ctx)) }
    val drift = safeDrift()
    val items = rockfordSafeItems()
    Group(stringResource(R.string.rf_safe), rows = items.map { s ->
        @Composable {
            val bad = drift.any { it.label == s.label }
            val cur = safeCur(s)
            Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(s.label, style = Type.Body.copy(fontSize = 16.sp, color = if (bad) Pal.Orange else Pal.Label), modifier = Modifier.weight(1f), maxLines = 1)
                if (cur == null) Text("?", style = Type.Body.copy(fontSize = 16.sp, color = Pal.Secondary))   // not reported: unknown, not "ok"
                else {
                    if (bad) Text(cur.last().toString() + "  ", style = Type.Body.copy(fontSize = 16.sp, color = Pal.Orange))
                    StatusGlyph(!bad, 20.dp)
                }
            }
        }
    } + listOf(
        @Composable {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stereoSummary(), style = Type.Small)
                Action(
                    if (drift.isEmpty() && items.any { safeCur(it) == null }) "Some Teyes values not reported (?)"
                    else if (drift.isEmpty()) stringResource(R.string.rf_safe_ok) else stringResource(R.string.apply_neutral) + " (${drift.size})",
                    Modifier.fillMaxWidth(), primary = drift.isNotEmpty(), enabled = writable && drift.isNotEmpty(),
                ) { applySafe() }
                if (neutralUndo.isNotEmpty()) Action("Undo neutral (${neutralUndo.size})", Modifier.fillMaxWidth(), enabled = writable) { undoSafe() }
                if (MsClient.s1(Snd.U_SURROUND) == 0) Action("Teyes surround is off — turn back on", Modifier.fillMaxWidth(), primary = true, enabled = writable) { surroundOn() }
            }
        },
        @Composable { Box(Modifier.padding(horizontal = 20.dp)) { Toggle(stringResource(R.string.watch), watch, writable) { watch = it; DspPrefs.setWatchdog(ctx, it) } } },
    ))
}

/** Watchdog: re-applies the Rockford-safe values if they drift (call from a long-lived scope). */
@Composable
fun SafeWatchdog() {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) {
        while (true) {
            delay(3000)
            val known = Snd.bandsFor(MsClient.s1(Snd.U_MODULE_ID)) > 0
            if (known && MsClient.connected && DspPrefs.watchdog(ctx) && DspPrefs.safeTestPassed(ctx) && safeDrift().isNotEmpty()) {
                MsClient.log("Teyes setting drifted, restoring neutral value")
                applySafe()
            }
        }
    }
}

/**
 * Full-size graphic equalizer: one tall rounded slider per band (fill grows from 0 dB), frequency under each,
 * the value over the selected band. Tap or drag anywhere: x picks the band, y sets the gain (paint across bands).
 */
@Composable
fun EqSliders(modifier: Modifier, bands: Int, selected: Int, enabled: Boolean, onSelect: (Int) -> Unit) {
    val n = if (bands > 0) bands else 27
    val sel by rememberUpdatedState(onSelect)
    val hap = rememberHaptic()
    val labelH = 22.dp
    val scaleW = 40.dp
    Row(modifier) {
        // dB scale
        Column(Modifier.width(scaleW).fillMaxHeight().padding(bottom = labelH + 8.dp), verticalArrangement = Arrangement.SpaceBetween) {
            for (db in listOf("+10", "+5", "0", "−5", "−10")) Text(db, style = Type.Small, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.End)
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Canvas(
                Modifier.fillMaxWidth().weight(1f)
                    .pointerInput(n, enabled) {
                        detectTapGestures { p ->
                            val b = (p.x / size.width * n).toInt().coerceIn(0, n - 1)
                            sel(b)
                            if (enabled) {
                                val g = (20 - (p.y / size.height * 20f)).roundToInt().coerceIn(0, 20)
                                if (bandGain(b) != g) { hap(Haptic.TICK); setBand(b, g) }
                            }
                        }
                    }
                    .pointerInput(n, enabled) {
                        if (!enabled) return@pointerInput
                        detectDragGestures { ch, _ ->
                            val b = (ch.position.x / size.width * n).toInt().coerceIn(0, n - 1)
                            val g = (20 - (ch.position.y / size.height * 20f)).roundToInt().coerceIn(0, 20)
                            sel(b)
                            if (bandGain(b) != g) { hap(Haptic.TICK); setBand(b, g) }
                        }
                    },
            ) {
                val w = size.width / n
                val mid = size.height / 2
                for (db in -10..10 step 5) {
                    val y = mid - db / 10f * mid
                    drawLine(if (db == 0) Pal.Tertiary else Pal.Separator, Offset(0f, y), Offset(size.width, y), if (db == 0) 1.5f else 1f)
                }
                val tw = minOf(w * 0.62f, 30.dp.toPx())
                for (b in 0 until n) {
                    val cx = b * w + w / 2
                    val g = (bandGain(b) - 10) / 10f
                    val y = mid - g * mid
                    val isSel = b == selected
                    drawRoundRect(if (isSel) Pal.Raised2 else Pal.Raised, Offset(cx - tw / 2, 0f), Size(tw, size.height), CornerRadius(tw / 2))
                    val col = if (enabled) Pal.Accent else Pal.Tertiary
                    val top = minOf(y, mid); val h = kotlin.math.abs(y - mid)
                    if (h > 0.5f) drawRoundRect(col, Offset(cx - tw / 2, top), Size(tw, h), CornerRadius(tw / 2))
                    val kh = 6.dp.toPx()
                    drawRoundRect(if (isSel) Color.White else Color.White.copy(alpha = 0.85f), Offset(cx - tw / 2 - 2f, y - kh / 2), Size(tw + 4f, kh), CornerRadius(kh / 2))
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().height(labelH)) {
                for (b in 0 until n) {
                    val f = bandFreq(b)
                    Text(
                        if (f > 0) fmtHz(f) else "", style = Type.Small.copy(fontSize = 11.sp, color = if (b == selected) Pal.Label else Pal.Secondary),
                        modifier = Modifier.weight(1f), textAlign = TextAlign.Center, maxLines = 1,
                    )
                }
            }
        }
    }
}
