package com.pajero.sound.ui

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pajero.sound.R
import com.pajero.sound.data.AMP_EQ_NAMES
import com.pajero.sound.data.Amp
import com.pajero.sound.data.HiworldClient
import com.pajero.sound.data.AMP_STATE_NAMES
import com.pajero.sound.data.AmpState
import com.pajero.sound.data.FIELD_NAMES
import com.pajero.sound.data.Items
import com.pajero.sound.data.MsClient
import com.pajero.sound.data.LogFormat
import com.pajero.sound.data.LogcatTap
import com.pajero.sound.data.TrafficLog
import com.pajero.sound.data.POS_NAMES
import com.pajero.sound.data.SPEAKERS
import com.pajero.sound.data.Tone
import com.pajero.sound.data.Snd
import com.pajero.sound.data.speakerLevels
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ampState(): AmpState = Amp.state()

private fun signed(v: Int) = if (v > 0) "+$v" else "$v"
private fun fadeText(f: Int) = (f - 11).let { if (it > 0) "Front $it" else if (it < 0) "Rear ${-it}" else "Centre" }
private fun balText(b: Int) = (b - 11).let { if (it > 0) "Left $it" else if (it < 0) "Right ${-it}" else "Centre" }

/** Status line for the title bar. */
@Composable
fun AmpStatus(a: AmpState) {
    when {
        !MsClient.connected -> StateText(stringResource(R.string.st_no_ms), false)
        Amp.hiworld -> HiworldClient.boxStatus.let { st ->
            when {
                st == null -> StateText(stringResource(R.string.st_hiworld), null)
                !HiworldClient.boxStatusFresh -> StateText(stringResource(R.string.st_hiworld_stale), false)
                !st.alive -> StateText(stringResource(R.string.st_hiworld_silent), false)
                st.rejected > 0 || st.flashError -> StateText(stringResource(R.string.st_hiworld_warn), false)
                !st.stateValid -> StateText(stringResource(R.string.st_hiworld_alive), true)
                else -> StateText(stringResource(R.string.st_hiworld_ok, st.vol), true)
            }
        }
        !a.valid -> StateText(stringResource(R.string.st_no_amp), false)
        !a.pjb -> StateText(stringResource(R.string.st_no_pjb), false)
        a.ampState == 5 -> StateText(stringResource(R.string.st_running), true)
        else -> StateText(stringResource(R.string.st_state, AMP_STATE_NAMES.getOrElse(a.ampState) { "?" }), false)
    }
}

private val pad = Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, bottom = 24.dp)
private val gap = Arrangement.spacedBy(16.dp)

// ================================================================== Amplifier
@Composable
fun AmpScreen() {
    val a = ampState()
    val c = MsClient
    val ext = a.pjb
    Row(pad, horizontalArrangement = gap) {
        // ONE combined fader / balance control: schematic cabin (front = up) + dot + ▲▼◀▶ + both readouts
        Row(Modifier.weight(1.75f).fillMaxHeight().card().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            CabinPad(Modifier.weight(1f).fillMaxHeight(), speakerLevels(a, if (a.testActive) -1 else null), a.fader, a.balance, enabled = a.valid) { f, b ->
                if (f != a.fader) Amp.fader(f)
                if (b != a.balance) Amp.balance(b)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.width(188.dp).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Readout(stringResource(R.string.fader), fadeText(a.fader))
                    Readout(stringResource(R.string.balance), balText(a.balance))
                }
                FaderDpad(a.valid, a.fader, a.balance, onChange = { f, b ->
                    if (f != a.fader) Amp.fader(f)
                    if (b != a.balance) Amp.balance(b)
                }, onCentre = { Amp.fader(11); Amp.balance(11) })
                Action(stringResource(R.string.driver), Modifier.fillMaxWidth(), enabled = a.valid) { Amp.fader(13); Amp.balance(13) }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = gap) {
            Panel(null) {
                val vol = c.s1(Snd.U_VOLUME, 0).coerceIn(0, 36)
                StepScale(stringResource(R.string.volume), vol, 0, 36) { v -> c.soundCmd(Snd.C_VOLUME, intArrayOf(v), c.key(Snd.U_VOLUME)) }
                StepScale(stringResource(R.string.subwoofer), a.sub, 0, 5, enabled = ext) { Amp.sub(it) }
                Spacer(Modifier.height(4.dp))
                val note = when {
                    Amp.hiworld && HiworldClient.ampVolumeMode -> stringResource(R.string.amp_volume_hw, a.vol, HiworldClient.volCap)
                    Amp.hiworld -> stringResource(R.string.amp_volume_fixed, a.vol)
                    ext -> stringResource(R.string.amp_volume, a.vol)
                    else -> stringResource(R.string.sub_needs_pjb, a.punch)
                }
                Note(note, warn = !ext)
            }
            Panel(stringResource(R.string.sound_field), Modifier.weight(1f)) {
                Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.SpaceEvenly) {
                    Selector(FIELD_NAMES.take(3), if (a.field < 3) a.field else -1, ext) { Amp.field(it) }
                    Selector(FIELD_NAMES.drop(3), if (a.field >= 3) a.field - 3 else -1, ext) { Amp.field(it + 3) }
                    Column {
                        Text(stringResource(R.string.pl2_position).uppercase(), style = Type.Section)
                        Spacer(Modifier.height(8.dp))
                        Selector(POS_NAMES, a.pos, ext && a.field >= 4) { Amp.pos(it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Readout(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label.uppercase(), style = Type.Section)
        Text(value, style = Type.Value.copy(fontSize = 28.sp), maxLines = 1)
    }
}

// ================================================================== Tone
@Composable
fun ToneScreen() {
    val a = ampState()
    val c = MsClient
    fun db(v: Int) = signed(v - 6)
    val tr = if (Amp.hiworld) 0..12 else Tone.range(a.pjb)
    Row(pad, horizontalArrangement = gap) {
        Panel(stringResource(R.string.amp_tone), Modifier.weight(1.5f).fillMaxHeight()) {
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.SpaceEvenly) {
                VerticalSlider(stringResource(R.string.bass), a.bass, tr.first, tr.last, Modifier.fillMaxHeight(), ::db, centre = 6, enabled = a.valid) { Amp.bass(it, a.pjb) }
                VerticalSlider(stringResource(R.string.mid), a.mid, tr.first, tr.last, Modifier.fillMaxHeight(), ::db, centre = 6, enabled = a.valid) { Amp.mid(it, a.pjb) }
                VerticalSlider(stringResource(R.string.treble), a.treble, tr.first, tr.last, Modifier.fillMaxHeight(), ::db, centre = 6, enabled = a.valid) { Amp.treble(it, a.pjb) }
                Box(Modifier.width(1.dp).fillMaxHeight().padding(vertical = 40.dp).background(Pal.Separator))
                VerticalSlider(stringResource(R.string.subwoofer), a.sub, 0, 5, Modifier.fillMaxHeight(), enabled = a.pjb) { Amp.sub(it) }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = gap) {
            Panel(stringResource(R.string.amp_eq)) {
                Selector(AMP_EQ_NAMES.take(3), if (a.ampEq < 3) a.ampEq else -1, a.pjb) { Amp.ampEq(it) }
                Spacer(Modifier.height(10.dp))
                Selector(AMP_EQ_NAMES.drop(3), if (a.ampEq >= 3) a.ampEq - 3 else -1, a.pjb) { Amp.ampEq(it + 3) }
                Spacer(Modifier.height(12.dp))
                Note(stringResource(R.string.amp_eq_note))
            }
            Spacer(Modifier.weight(1f))
            Action(stringResource(R.string.reset_tone), Modifier.fillMaxWidth(), enabled = a.valid) { Amp.bass(6, a.pjb); Amp.mid(6, a.pjb); Amp.treble(6, a.pjb) }
        }
    }
}

// ================================================================== Speaker test
@Composable
fun TestScreen() {
    val a = ampState()
    var sel by remember { mutableIntStateOf(-1) }
    val c = MsClient
    val ok = a.pjb && !Amp.hiworld   // Hiworld MT08 patch has no speaker-test item yet
    fun play(i: Int) { if (ok) { sel = i; c.amp(Items.PJB_TEST, i) } }
    Row(pad, horizontalArrangement = gap) {
        Column(Modifier.weight(1f).fillMaxHeight().card().padding(20.dp)) {
            CabinSpeakers(Modifier.fillMaxWidth().weight(1f), if (a.testActive) sel else -1, ok) { play(it) }
            Spacer(Modifier.height(10.dp))
            Text(
                if (Amp.hiworld) stringResource(R.string.test_hiworld)
                else if (!a.pjb) stringResource(R.string.test_needs_pjb)
                else stringResource(R.string.tap_speaker) + (if (a.testActive && sel >= 0) " · " + stringResource(R.string.playing, SPEAKERS[sel]) else ""),
                style = Type.Callout.copy(color = if (ok) Pal.Secondary else Pal.Orange),
            )
        }
        val cells = SPEAKERS.indices.toList() + listOf(-1, -2)
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            val rowH = ((maxHeight - 10.dp * 5) / 6).coerceIn(64.dp, 120.dp)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                cells.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { i ->
                            when (i) {
                                -1 -> Action(stringResource(R.string.stop), Modifier.weight(1f), primary = a.testActive, enabled = ok, height = rowH) { sel = -1; c.amp(Items.PJB_TEST, Items.TEST_STOP) }
                                -2 -> Action(stringResource(R.string.beep), Modifier.weight(1f), enabled = ok, height = rowH) { c.amp(Items.PJB_BEEP, 1) }
                                else -> Action(SPEAKERS[i], Modifier.weight(1f), primary = sel == i && a.testActive, enabled = ok, height = rowH) { play(i) }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ================================================================== Diagnostics
@Composable
fun DiagScreen() {
    val ctx = LocalContext.current
    val a = ampState()
    val c = MsClient
    val pid = c.canbus[1000] ?: -1
    val rev = TrafficLog.revision                         // recomposes on new lines (throttled to 10/s)
    val logsGranted = LogcatTap.isGranted(ctx)
    LaunchedEffect(logsGranted) { LogcatTap.start(ctx) }  // picks up a grant without leaving the screen
    val rows = listOf(
        c.connected to stringResource(R.string.d_service, c.msVersion),
        (c.msVersionCode > 0) to stringResource(R.string.d_slots, c.ampSlotBase, c.ampSlotBase + 12),
        if (Amp.hiworld) ((pid and 0xFFFF) == 443) to (stringResource(R.string.d_profile, pid, pid and 0xFFFF) + if ((pid and 0xFFFF) == 443) " = HIWORLD Pajero" else ", " + stringResource(R.string.d_profile_hint_hw))
        else ((pid and 0xFFFF) == 354) to (stringResource(R.string.d_profile, pid, pid and 0xFFFF) + if (pid == 131426) " = XP(H)2014" else ", " + stringResource(R.string.d_profile_hint)),
        (c.liveCanbus > 0 || a.valid || c.canbusVer.isNotEmpty()) to stringResource(R.string.d_link, c.liveCanbus, if (c.canbusVer.isNotEmpty()) ", ${c.canbusVer}" else ""),
    ) + (if (Amp.hiworld) listOf(
        (HiworldClient.sentCount > 0) to stringResource(R.string.d_hw_sent, HiworldClient.sentCount, HiworldClient.lastSent),
    ) else listOf(
        a.valid to stringResource(R.string.d_state, stringResource(if (a.valid) R.string.yes else R.string.no)),
        a.pjb to stringResource(R.string.d_pjb, if (a.pjb) AMP_STATE_NAMES.getOrElse(a.ampState) { "?" } else stringResource(R.string.no)),
    )) + listOf(
        (c.upgradeType in listOf(3, 9) || c.upgradeType in 11..18 || c.upgradeType in 20..23) to stringResource(R.string.d_upgrade, c.upgradeType),
        (Snd.bandsFor(c.s1(Snd.U_MODULE_ID)) > 0) to stringResource(R.string.d_dsp, Snd.driverName(c.s1(Snd.U_MODULE_ID))),
        (c.failedEchoes == 0) to stringResource(R.string.d_echo, c.failedEchoes),
        (TrafficLog.canboxRxCount.also { rev } > 0) to stringResource(R.string.d_canbox_rx, TrafficLog.canboxRxCount),
        logsGranted to (if (logsGranted) stringResource(R.string.d_logcat_on, LogcatTap.copied.also { rev }) else stringResource(R.string.d_logcat_off)),
    )
    Row(pad, horizontalArrangement = gap) {
        Column(Modifier.width(440.dp).fillMaxHeight(), verticalArrangement = gap) {
            Group(stringResource(R.string.checks), Modifier.weight(1f).verticalScroll(rememberScrollState()), rows.map { (ok, t) ->
                @Composable {
                    Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        StatusGlyph(ok, 22.dp)
                        Spacer(Modifier.width(14.dp))
                        Text(t, style = Type.Body.copy(fontSize = 16.sp, color = if (ok) Pal.Label else Pal.Orange), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            })
            Column(Modifier.fillMaxWidth().card().padding(horizontal = 20.dp, vertical = 4.dp)) {
                Toggle(stringResource(R.string.mcu_overlay), c.mcuOverlay, c.connected) { c.switchMcuOverlay(it) }
                Text(stringResource(R.string.mcu_overlay_note), style = Type.Callout.copy(fontSize = 13.sp), modifier = Modifier.padding(bottom = 10.dp))
            }
            if (!logsGranted) Text(
                stringResource(R.string.logcat_grant, LogcatTap.GRANT_CMD, LogcatTap.RESTART_CMD),
                style = Type.Log.copy(fontSize = 12.sp, color = Pal.Orange),
            )
            Text(stringResource(R.string.mcu_debug, LogcatTap.MCU_DEBUG_CMD), style = Type.Log.copy(fontSize = 12.sp))
            Action(stringResource(R.string.save_log), Modifier.fillMaxWidth()) { saveLog(ctx) }
        }
        LogPanel(rev, Modifier.weight(1f).fillMaxHeight())
    }
}

/** Live view of the [TrafficLog] ring: newest at the bottom, auto-scroll, pause / clear view / share. */
@Composable
private fun LogPanel(rev: Long, modifier: Modifier) {
    val ctx = LocalContext.current
    var paused by remember { mutableStateOf(false) }
    var frozen by remember { mutableStateOf<List<String>>(emptyList()) }
    val live = remember(rev, TrafficLog.viewStart) { TrafficLog.snapshot(TrafficLog.viewStart).second }
    val lines = if (paused) frozen else live
    val list = rememberLazyListState()
    LaunchedEffect(lines.size, rev, paused) {
        if (!paused && lines.isNotEmpty()) list.scrollToItem(lines.lastIndex)
    }
    Panel(stringResource(R.string.log_title, lines.size), modifier, trailing = {
        Text(stringResource(if (paused) R.string.log_paused else R.string.log_live), style = Type.Callout.copy(color = if (paused) Pal.Orange else Pal.Green))
    }) {
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(10.dp)).background(Pal.Black).padding(horizontal = 10.dp, vertical = 6.dp),
            state = list,
        ) {
            items(lines) { Text(it, style = Type.Log.copy(fontSize = 11.sp, lineHeight = 14.sp, color = logColor(it))) }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            TrafficLog.currentFile?.absolutePath ?: TrafficLog.folder?.absolutePath ?: "-",
            style = Type.Log.copy(fontSize = 11.sp), maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Action(stringResource(if (paused) R.string.log_resume else R.string.log_pause), Modifier.weight(1f), primary = paused) {
                if (!paused) frozen = live
                paused = !paused
            }
            Action(stringResource(R.string.log_clear), Modifier.weight(1f)) {
                TrafficLog.viewStart = TrafficLog.snapshot().first
                frozen = emptyList()
            }
            Action(stringResource(R.string.log_share), Modifier.weight(1f)) { shareLog(ctx) }
        }
    }
}

private fun logColor(line: String): androidx.compose.ui.graphics.Color {
    val dir = line.substringAfter(' ', "").substringBefore(' ')
    return when {
        line.contains(" ERROR ") -> Pal.Orange
        dir == LogFormat.OUT || dir == LogFormat.UART_OUT -> Pal.Accent
        dir == LogFormat.IN || dir == LogFormat.UART_IN -> if (line.contains(" LOGCAT ")) Pal.Tertiary else Pal.Label
        else -> Pal.Secondary
    }
}

/** Share the log files (one file as is, several zipped) through the FileProvider. */
fun shareLog(ctx: Context) {
    val main = android.os.Handler(android.os.Looper.getMainLooper())
    // snapshot of the Teyes state that matters for the stereo image + every SOUND value, so one shared log is enough
    TrafficLog.note("APP", stereoSummary())
    TrafficLog.note("APP", "SOUND state: " + MsClient.sound.entries.sortedBy { it.key }.joinToString(" ") { (k, v) -> "u${k shr 32}=${v.joinToString(",")}" })
    TrafficLog.note("APP", "Hiworld amp state: " + com.pajero.sound.data.HiworldClient.state.encode() + " vol " + com.pajero.sound.data.HiworldClient.ampVol)
    Thread {
        val r = runCatching {
            TrafficLog.note("APP", "share log requested")
            TrafficLog.flushNow()
            val files = TrafficLog.files()
            require(files.isNotEmpty()) { "no log files yet" }
            val f = if (files.size == 1) files[0] else {
                val dir = java.io.File(ctx.cacheDir, "share").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
                val zip = java.io.File(dir, "pajero-logs-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".zip")
                java.util.zip.ZipOutputStream(java.io.FileOutputStream(zip)).use { zs ->
                    for (lf in files) {
                        zs.putNextEntry(java.util.zip.ZipEntry(lf.name).apply { time = lf.lastModified() })
                        lf.inputStream().use { it.copyTo(zs) }
                        zs.closeEntry()
                    }
                }
                zip
            }
            f
        }
        main.post {
            r.onSuccess { f ->
                runCatching {
                    val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".logs", f)
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                        .setType(if (f.name.endsWith(".zip")) "application/zip" else "text/plain")
                        .putExtra(android.content.Intent.EXTRA_STREAM, uri)
                        .putExtra(android.content.Intent.EXTRA_SUBJECT, "Pajero Sound log ${f.name}")
                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    ctx.startActivity(android.content.Intent.createChooser(send, ctx.getString(R.string.log_share)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure {
                    TrafficLog.error("APP", "share log failed", it)
                    Toast.makeText(ctx, "Could not share the log: ${it.message}", Toast.LENGTH_LONG).show()
                }
            }.onFailure {
                TrafficLog.error("APP", "share log failed", it)
                Toast.makeText(ctx, "Could not share the log: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }.start()
}

fun saveLog(ctx: Context) {
    val name = "pajero-sound-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"
    val c = MsClient
    val report = buildString {
        append("canbus slots:\n")
        c.canbus.toSortedMap().forEach { (k, v) -> append("  $k = $v\n") }
        append("sound:\n")
        c.sound.entries.sortedBy { it.key }.forEach { (k, v) -> append("  u${k shr 32} = ${v.joinToString(",")}\n") }
        append("\n===== LOG (last ${TrafficLog.RING} lines; full files in ${TrafficLog.folder?.absolutePath}) =====\n").append(TrafficLog.ringText())
    }
    // targetSdk 25 = legacy storage: the MediaStore Downloads insert may be refused -> app-specific folder instead
    val toDownloads = Build.VERSION.SDK_INT >= 29 && runCatching {
        val cv = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)!!
        ctx.contentResolver.openOutputStream(uri)!!.use { it.write(report.toByteArray()) }
    }.isSuccess
    if (toDownloads) Toast.makeText(ctx, "Saved to Download/$name", Toast.LENGTH_LONG).show()
    else runCatching {
        val f = java.io.File(ctx.getExternalFilesDir(null), name).apply { writeText(report) }
        Toast.makeText(ctx, "Saved to ${f.absolutePath}", Toast.LENGTH_LONG).show()
    }.onFailure { Toast.makeText(ctx, "Could not save the log: ${it.message}", Toast.LENGTH_LONG).show() }
}
