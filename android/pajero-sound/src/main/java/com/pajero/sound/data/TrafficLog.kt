package com.pajero.sound.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Pure line formatting for [TrafficLog] (no Android, unit-tested).
 *
 * Line format: `HH:mm:ss.SSS DIR module op code [ints] [flts] [strs]`
 *  - DIR `>>` app -> Teyes (com.syu.ms), `<<` Teyes -> app, `--` internal decision/event,
 *    `<<U` / `>>U` raw canbox UART frames (hex), `<<` with module `LOGCAT` for copied logcat lines.
 *  - op: `cmd`, `get`, `register`, `unregister` (outgoing), `upd` (incoming callback).
 *  - internal lines: `HH:mm:ss.SSS -- TAG text` (multi-line text is indented with 4 spaces).
 */
object LogFormat {
    const val OUT = ">>"
    const val IN = "<<"
    const val INTERNAL = "--"
    const val UART_IN = "<<U"
    const val UART_OUT = ">>U"

    fun time(epochMs: Long, tz: TimeZone = TimeZone.getDefault()): String {
        val day = Math.floorMod(epochMs + tz.getOffset(epochMs), 86_400_000L)
        val h = day / 3_600_000
        val m = day / 60_000 % 60
        val s = day / 1000 % 60
        val ms = day % 1000
        return buildString(12) {
            if (h < 10) append('0'); append(h); append(':')
            if (m < 10) append('0'); append(m); append(':')
            if (s < 10) append('0'); append(s); append('.')
            if (ms < 100) append('0'); if (ms < 10) append('0'); append(ms)
        }
    }

    fun moduleName(m: Int): String = when (m) {
        0 -> "MAIN"
        4 -> "SOUND"
        7 -> "CANBUS"
        14 -> "CAN_UP"
        else -> "M$m"
    }

    fun ints(a: IntArray?): String = a?.joinToString(",", "[", "]") ?: "[]"
    fun flts(a: FloatArray?): String = a?.joinToString(",", "[", "]") ?: "[]"
    fun strs(a: Array<String?>?): String = a?.joinToString(",", "[", "]") { quote(it) } ?: "[]"

    fun quote(s: String?): String {
        if (s == null) return "null"
        val b = StringBuilder(s.length + 2).append('"')
        for (c in s) when {
            c == '"' -> b.append("\\\"")
            c == '\\' -> b.append("\\\\")
            c == '\n' -> b.append("\\n")
            c == '\r' -> b.append("\\r")
            c == '\t' -> b.append("\\t")
            c < ' ' -> b.append("\\u%04x".format(c.code))
            else -> b.append(c)
        }
        return b.append('"').toString()
    }

    fun hex(b: ByteArray?, off: Int = 0, len: Int = b?.size ?: 0): String {
        if (b == null) return ""
        val digits = "0123456789ABCDEF"
        val sb = StringBuilder(len * 3)
        for (i in off until (off + len).coerceAtMost(b.size)) {
            if (sb.isNotEmpty()) sb.append(' ')
            val v = b[i].toInt() and 0xFF
            sb.append(digits[v shr 4]).append(digits[v and 15])
        }
        return sb.toString()
    }

    /** IPC line with arrays (`cmd`, `get`, `upd`). */
    fun ipc(t: String, dir: String, module: Int, op: String, code: Int, ints: IntArray?, flts: FloatArray?, strs: Array<String?>?) =
        "$t $dir ${moduleName(module)} $op $code ${ints(ints)} ${flts(flts)} ${strs(strs)}"

    /** IPC line without payload (`register`, `unregister`). */
    fun ipcBare(t: String, dir: String, module: Int, op: String, code: Int) = "$t $dir ${moduleName(module)} $op $code"

    fun internal(t: String, tag: String, msg: String) = "$t $INTERNAL $tag ${msg.replace("\n", "\n    ")}"

    /** `HH:mm:ss.SSS <<U UART 2E 17 0D ..  ; note` (+ `mono=<s.nnnnnnnnn>` = SystemClock.elapsedRealtimeNanos). */
    fun uart(t: String, rx: Boolean, bytes: ByteArray, off: Int = 0, len: Int = bytes.size, note: String? = null, monoNs: Long? = null): String {
        val extra = listOfNotNull(monoNs?.let { "mono=" + mono(it) }, note?.takeIf { it.isNotEmpty() }).joinToString(" ")
        return "$t ${if (rx) UART_IN else UART_OUT} UART ${hex(bytes, off, len)}" + (if (extra.isEmpty()) "" else "  ; $extra")
    }

    /** Nanoseconds as `seconds.nanoseconds` (9 digits). */
    fun mono(ns: Long): String = "${ns / 1_000_000_000}." + (ns % 1_000_000_000).toString().padStart(9, '0')

    fun logcat(t: String, raw: String) = "$t $IN LOGCAT $raw"
}

/**
 * com.syu.ms CANBUS (7) update 1019 / 1024 payloads = canbox -> HU traffic (pass-through switched on by registering
 * 1019, com.syu.ms 26.0109 j0.jt; static analysis, UNVERIFIED on the CC3). Two shapes:
 *  - FRAME: `[CMD, LEN, D0..]` with sync + checksum already stripped by the MCU (MCU type E3);
 *  - RAW: raw UART chunks still holding `5A A5 ..` (Hiworld) / `2E ..` (XP) with arbitrary chunk boundaries
 *    (E9 "ARM canbus" mode).
 * Pure (unit-tested).
 */
object CanboxRx {
    enum class Kind { FRAME, RAW_HIWORLD, RAW_XP, RAW_CONT, EMPTY }

    /** [rawMode] = raw chunks were already seen: anything without a sync byte is the continuation of a frame. */
    fun kind(ints: IntArray?, rawMode: Boolean = false): Kind {
        if (ints == null || ints.isEmpty()) return Kind.EMPTY
        val b0 = ints[0] and 0xFF
        return when {
            b0 == 0x5A && ints.size >= 2 && (ints[1] and 0xFF) == 0xA5 -> Kind.RAW_HIWORLD
            b0 == 0x2E -> Kind.RAW_XP
            rawMode -> Kind.RAW_CONT
            else -> Kind.FRAME
        }
    }

    fun bytes(ints: IntArray): ByteArray = ByteArray(ints.size) { ints[it].toByte() }

    /** Human note for the UART line. */
    fun describe(code: Int, ints: IntArray, rawMode: Boolean = false): String = when (kind(ints, rawMode)) {
        Kind.RAW_CONT -> "upd $code: raw chunk (continuation)"
        Kind.EMPTY -> "upd $code: empty"
        Kind.RAW_HIWORLD -> "upd $code: raw chunk (5A A5, Hiworld)"
        Kind.RAW_XP -> "upd $code: raw chunk (2E, XP)"
        Kind.FRAME -> {
            val cmd = ints[0] and 0xFF
            if (ints.size >= 2) {
                val len = ints[1] and 0xFF
                "upd $code: frame cmd 0x%02X len %d%s".format(cmd, len, if (len == ints.size - 2) "" else " (payload ${ints.size - 2}, mismatch)")
            } else "upd $code: frame cmd 0x%02X (1 byte; com.syu.ms de-duplicates 1-byte payloads)".format(cmd)
        }
    }

    /** XP 2E frame the canbox should see for an amp `cmd(2,{item,value})`: `2E 84 02 item val CS`, CS=(CMD+LEN+ΣD)^0xFF. */
    fun xpAmpFrame(item: Int, value: Int): ByteArray {
        val cmd = 0x84; val len = 2
        val cs = ((cmd + len + (item and 0xFF) + (value and 0xFF)) and 0xFF) xor 0xFF
        return byteArrayOf(0x2E, cmd.toByte(), len.toByte(), item.toByte(), value.toByte(), cs.toByte())
    }
}

/** Log file naming + retention (pure, unit-tested). */
object LogRotation {
    const val PREFIX = "pajero-"
    const val SUFFIX = ".log"

    data class F(val name: String, val size: Long)

    /** `pajero-20261213-101500.log` (+ `-N` if a file of that second already exists): names sort chronologically. */
    fun fileName(epochMs: Long, tz: TimeZone = TimeZone.getDefault(), seq: Int = 0): String {
        val f = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply { timeZone = tz }
        return PREFIX + f.format(Date(epochMs)) + (if (seq > 0) "-$seq" else "") + SUFFIX
    }

    fun dayKey(epochMs: Long, tz: TimeZone = TimeZone.getDefault()): String =
        SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = tz }.format(Date(epochMs))

    fun isLog(name: String) = name.startsWith(PREFIX) && name.endsWith(SUFFIX)

    /** Start a new file when the day changed or the current file reached [maxFileBytes]. */
    fun needsRoll(curSize: Long, curDay: String, nowDay: String, maxFileBytes: Long) = curDay != nowDay || curSize >= maxFileBytes

    /**
     * Files to delete so that at most [maxFiles] log files and at most [maxBytes] total remain. Newest are kept;
     * [current] (the file being written) is never deleted. Non-log names are ignored.
     */
    fun toDelete(files: List<F>, current: String?, maxFiles: Int, maxBytes: Long): List<String> {
        val logs = files.filter { isLog(it.name) }.sortedByDescending { it.name }
        val del = ArrayList<String>()
        var count = 0
        var total = 0L
        logs.find { it.name == current }?.let { count = 1; total = it.size }
        var full = false                 // once a file does not fit, everything older goes too (no gaps)
        for (f in logs) {
            if (f.name == current) continue
            if (full || count + 1 > maxFiles || total + f.size > maxBytes) { full = true; del += f.name; continue }
            count++; total += f.size
        }
        return del
    }
}

/** Logcat line filter for com.syu.* processes (pure, unit-tested). */
object LogcatFilter {
    // threadtime: "12-13 10:15:00.123  1234  1250 I Tag     : message"
    private val THREADTIME = Regex("""^\d\d-\d\d\s+\d\d:\d\d:\d\d\.\d+\s+(\d+)\s+(\d+)\s+([VDIWEFS])\s+(.*?)\s*:\s?(.*)$""")
    private val START_PROC = Regex("""Start proc (\d+):(com\.syu\.[\w.:]+)""")
    private val KEYWORDS = listOf("syu", "canbus", "canbox")
    private val MCU_DATA = Regex("""Data\s*:\s*([0-9A-Fa-f]{2}(?:[\s,]+[0-9A-Fa-f]{2})*)""")

    data class Line(val pid: Int, val tid: Int, val level: Char, val tag: String, val msg: String)

    fun parse(line: String): Line? = THREADTIME.find(line)?.let { m ->
        Line(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3][0], m.groupValues[4], m.groupValues[5])
    }

    /** pid of a com.syu.* process announced by ActivityManager ("Start proc 1234:com.syu.ms/u0a12 ..."). */
    fun startedPid(line: String): Int? = START_PROC.find(line)?.groupValues?.get(1)?.toIntOrNull()

    /** Keep lines of known com.syu.* pids, or with a syu/canbus/canbox tag; never our own pid (already logged). */
    fun keep(line: String, pids: Set<Int>, ownPid: Int): Boolean {
        val p = parse(line) ?: return false
        if (p.pid == ownPid) return false
        if (p.pid in pids) return true
        val tag = p.tag.lowercase(Locale.US)
        if (KEYWORDS.any { tag.contains(it) } || tag == "mcu") return true
        return startedPid(line) != null
    }

    /**
     * Bytes of a com.syu.ms MCU RX log line (`persist.lsec.debug_mcu=true`: Log.e tag "MCU", "MCU  Data : <hex>"),
     * else null.
     */
    fun mcuData(line: String): ByteArray? {
        val p = parse(line) ?: return null
        if (p.tag != "MCU") return null
        val hex = MCU_DATA.find(p.msg)?.groupValues?.get(1) ?: return null
        val parts = hex.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
        return ByteArray(parts.size) { parts[it].toInt(16).toByte() }
    }
}

/**
 * Central traffic + decision log: every com.syu.ms IPC call / callback, queue decisions, service and connection
 * events, errors, plus raw UART frames (hook, see [uart]) and copied logcat lines of com.syu.* ([LogcatTap]).
 *
 *  - in-memory ring of the last [RING] lines for the Diagnostics screen ([revision] changes at most every 100 ms);
 *  - persistent files in getExternalFilesDir("logs") (no permission needed), one per session, rolled per day and at
 *    [MAX_FILE] bytes, keeping at most [MAX_FILES] files / [MAX_TOTAL] bytes; written by a background thread,
 *    flushed + fsync'ed at least every 0.5 s and immediately after an error (car power can vanish at any moment).
 */
object TrafficLog {
    const val RING = 2000
    const val MAX_FILES = 10
    const val MAX_TOTAL = 20L * 1024 * 1024
    const val MAX_FILE = 4L * 1024 * 1024
    private const val FLUSH_MS = 500L

    private val main = Handler(Looper.getMainLooper())
    private val ring = ArrayDeque<String>(RING)
    private val seq = AtomicLong(0)          // lines ever added
    private val q = LinkedBlockingQueue<String>()
    @Volatile private var urgent = false
    private val ioLock = Object()

    /** Changes when new lines arrived (main thread, throttled): observe it in Compose, then read [snapshot]. */
    var revision by mutableLongStateOf(0L); private set
    @Volatile private var bumpPending = false
    /** "Clear view" marker for the Diagnostics panel: lines with seq <= viewStart are hidden (files keep them). */
    var viewStart by mutableLongStateOf(0L)

    /** CANBUS 1019/1024 payloads seen this session. */
    @Volatile var canboxRxCount = 0L; private set
    @Volatile private var rawRx = false
    var folder by mutableStateOf<File?>(null); private set
    var currentFile by mutableStateOf<File?>(null); private set
    @Volatile var writeError: String? = null; private set

    private var appCtx: Context? = null
    private var out: BufferedWriter? = null
    private var outStream: FileOutputStream? = null
    private var curSize = 0L
    private var curDay = ""
    private var dirty = false
    private var lastFlush = 0L

    // ---------------------------------------------------------------- init

    fun init(ctx: Context) {
        synchronized(this) {
            if (appCtx != null) return
            appCtx = ctx.applicationContext
        }
        val c = ctx.applicationContext
        val dir = (runCatching { c.getExternalFilesDir("logs") }.getOrNull() ?: File(c.filesDir, "logs")).apply { mkdirs() }
        folder = dir
        val pi = runCatching { c.packageManager.getPackageInfo(c.packageName, 0) }.getOrNull()
        @Suppress("DEPRECATION")
        val vc = pi?.let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong() } ?: -1
        val ms = runCatching { c.packageManager.getPackageInfo("com.syu.ms", 0) }.getOrNull()
        @Suppress("DEPRECATION")
        val msVc = ms?.let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong() }
        note("APP", "===== Pajero Sound ${pi?.versionName ?: "?"} (versionCode $vc) start, pid ${android.os.Process.myPid()}")
        note("APP", "device ${Build.MANUFACTURER} ${Build.MODEL} (${Build.HARDWARE}), Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}, " +
            "fingerprint ${Build.FINGERPRINT}")
        note("APP", "com.syu.ms ${ms?.versionName ?: "not installed"}${if (msVc != null) " (versionCode $msVc)" else ""}")
        note("APP", "log folder ${dir.absolutePath}")
        Thread(::writerLoop, "TrafficLog-writer").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }.start()
        LogcatTap.start(c)
    }

    // ---------------------------------------------------------------- API

    private fun now() = LogFormat.time(System.currentTimeMillis())
    fun moduleName(m: Int) = LogFormat.moduleName(m)
    fun hex(b: ByteArray?) = LogFormat.hex(b)

    /** app -> com.syu.ms call with payload (cmd/get). */
    fun out(module: Int, op: String, code: Int, ints: IntArray? = null, flts: FloatArray? = null, strs: Array<String?>? = null) =
        add(LogFormat.ipc(now(), LogFormat.OUT, module, op, code, ints, flts, strs))

    /** app -> com.syu.ms call without payload (register/unregister). */
    fun outBare(module: Int, op: String, code: Int) = add(LogFormat.ipcBare(now(), LogFormat.OUT, module, op, code))

    /** com.syu.ms -> app callback. */
    fun inp(module: Int, code: Int, ints: IntArray?, flts: FloatArray?, strs: Array<String?>?) =
        add(LogFormat.ipc(now(), LogFormat.IN, module, "upd", code, ints, flts, strs))

    /** Internal event/decision. */
    fun note(tag: String, msg: String) = add(LogFormat.internal(now(), tag, msg))

    /** Error: logged with stack trace, file flushed right away. */
    fun error(tag: String, msg: String, t: Throwable? = null) {
        val text = if (t == null) "ERROR $msg" else {
            val sw = StringWriter(); t.printStackTrace(PrintWriter(sw))
            "ERROR $msg: $t\n" + sw.toString().trimEnd()
        }
        urgent = true
        add(LogFormat.internal(now(), tag, text))
    }

    /**
     * Raw canbox UART frame (HU <-> canbox, `2E ...`). Hook for a future source (Protocol Print / logcat parsing /
     * a bridge mirror); nothing produces these yet.
     */
    fun uart(rx: Boolean, bytes: ByteArray, off: Int = 0, len: Int = bytes.size, note: String? = null) =
        add(LogFormat.uart(now(), rx, bytes, off, len, note, SystemClock.elapsedRealtimeNanos()))

    /** CANBUS update 1019/1024 payload (box -> HU frame or raw chunk), called on the binder thread for exact timing. */
    fun canboxRx(code: Int, ints: IntArray?) {
        val mono = SystemClock.elapsedRealtimeNanos()
        val a = ints ?: IntArray(0)
        canboxRxCount++
        val k = CanboxRx.kind(a, rawRx)
        if (k == CanboxRx.Kind.RAW_HIWORLD || k == CanboxRx.Kind.RAW_XP) {
            if (!rawRx) note("UART", "canbox RX arrives as raw UART chunks (E9 'ARM canbus' mode)")
            rawRx = true
        }
        add(LogFormat.uart(now(), true, CanboxRx.bytes(a), note = CanboxRx.describe(code, a, rawRx), monoNs = mono))
    }

    /** Copied logcat line of a com.syu.* process. */
    fun logcat(raw: String) = add(LogFormat.logcat(now(), raw))

    private fun add(line: String) {
        synchronized(ring) {
            if (ring.size >= RING) ring.removeFirst()
            ring.addLast(line)
            seq.incrementAndGet()
        }
        q.offer(line)
        if (!bumpPending) {
            bumpPending = true
            main.postDelayed({ bumpPending = false; revision = seq.get() }, 100)
        }
    }

    /** Lines in the ring with sequence number > [after] (oldest first) and the sequence number of the newest line. */
    fun snapshot(after: Long = 0): Pair<Long, List<String>> = synchronized(ring) {
        val total = seq.get()
        val first = total - ring.size       // seq number of the line before ring[0]
        val skip = (after - first).coerceIn(0, ring.size.toLong()).toInt()
        total to ring.drop(skip)
    }

    fun ringText(): String = snapshot().second.joinToString("\n")

    /** Log files, oldest first. */
    fun files(): List<File> = folder?.listFiles()?.filter { LogRotation.isLog(it.name) }?.sortedBy { it.name } ?: emptyList()

    /** Write everything queued and fsync, from the calling thread (crash handler, before sharing). */
    fun flushNow() {
        synchronized(ioLock) {
            drainLocked()
            flushLocked()
        }
    }

    // ---------------------------------------------------------------- writer

    private fun writerLoop() {
        while (true) {
            try {
                val first = q.poll(200, TimeUnit.MILLISECONDS)
                synchronized(ioLock) {
                    if (first != null) { writeLocked(first); drainLocked() }
                    val t = SystemClock.elapsedRealtime()
                    if (dirty && (urgent || t - lastFlush >= FLUSH_MS)) flushLocked()
                }
            } catch (_: InterruptedException) {
                return
            } catch (t: Throwable) {
                writeError = t.toString()
                runCatching { out?.close() }
                out = null; outStream = null
                Thread.sleep(1000)
            }
        }
    }

    private fun drainLocked() {
        while (true) writeLocked(q.poll() ?: return)
    }

    private fun writeLocked(line: String) {
        val dir = folder ?: return
        val nowMs = System.currentTimeMillis()
        val day = LogRotation.dayKey(nowMs)
        if (out == null || LogRotation.needsRoll(curSize, curDay, day, MAX_FILE)) openLocked(dir, nowMs, day)
        val w = out ?: return
        w.write(line); w.write('\n'.code)
        curSize += line.length + 1
        dirty = true
    }

    private fun openLocked(dir: File, nowMs: Long, day: String) {
        if (out != null) flushLocked()
        runCatching { out?.close() }
        var n = 0
        var f: File
        do { f = File(dir, LogRotation.fileName(nowMs, seq = n++)) } while (f.exists())
        dir.mkdirs()
        val fos = FileOutputStream(f, true)
        outStream = fos
        out = BufferedWriter(OutputStreamWriter(fos, Charsets.UTF_8), 16 * 1024)
        curSize = 0
        curDay = day
        main.post { currentFile = f }
        val all = dir.listFiles()?.map { LogRotation.F(it.name, it.length()) } ?: emptyList()
        for (name in LogRotation.toDelete(all, f.name, MAX_FILES, MAX_TOTAL)) File(dir, name).delete()
    }

    private fun flushLocked() {
        val w = out ?: return
        w.flush()
        runCatching { outStream?.fd?.sync() }
        dirty = false
        urgent = false
        lastFlush = SystemClock.elapsedRealtime()
    }
}

/**
 * Copies logcat lines of com.syu.ms / com.syu.canbus (and any syu/canbus/canbox tag) into [TrafficLog] as `LOGCAT`.
 * Needs READ_LOGS, granted once over adb (`pm grant com.pajero.sound android.permission.READ_LOGS`), then an app
 * restart (logd checks the "log" group, assigned at process start). Without it logcat only shows our own lines.
 *
 * pids: Android 10 hides other processes from apps (/proc hidepid), so `pidof` usually returns nothing; pids are
 * also learned from binder callbacks ([addPid], com.syu.ms calling us) and from ActivityManager "Start proc" lines.
 */
object LogcatTap {
    const val GRANT_CMD = "adb shell pm grant com.pajero.sound android.permission.READ_LOGS"
    const val RESTART_CMD = "adb shell am force-stop com.pajero.sound"
    /** Optional: com.syu.ms then logs every MCU RX frame (Log.e tag "MCU"), copied here as `<<U` lines. */
    const val MCU_DEBUG_CMD = "adb shell setprop persist.lsec.debug_mcu true"

    var granted by mutableStateOf(false); private set
    @Volatile var running = false; private set
    @Volatile var copied = 0L; private set
    private var deniedLogged = false
    private val pids: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    private val ownPid = android.os.Process.myPid()

    fun isGranted(ctx: Context) =
        ctx.checkCallingOrSelfPermission(Manifest.permission.READ_LOGS) == PackageManager.PERMISSION_GRANTED

    fun addPid(pid: Int) {
        if (pid > 0 && pid != ownPid && pids.add(pid)) TrafficLog.note("LOGCAT", "tracking pid $pid (binder caller)")
    }

    @Synchronized
    fun start(ctx: Context) {
        granted = isGranted(ctx)
        if (!granted) {
            if (!deniedLogged) TrafficLog.note("LOGCAT", "READ_LOGS not granted: logcat capture off. Grant once: $GRANT_CMD, then restart the app")
            deniedLogged = true
            return
        }
        if (running) return
        running = true
        TrafficLog.note("LOGCAT", "READ_LOGS granted: starting logcat reader (com.syu.* processes, syu/canbus/canbox tags)")
        Thread(::loop, "LogcatTap").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    private fun refreshPids() {
        for (pkg in listOf("com.syu.ms", "com.syu.canbus")) {
            runCatching {
                val p = ProcessBuilder("pidof", pkg).redirectErrorStream(true).start()
                val txt = p.inputStream.bufferedReader().readText().trim()
                p.waitFor()
                txt.split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }.forEach {
                    if (pids.add(it)) TrafficLog.note("LOGCAT", "tracking pid $it ($pkg, pidof)")
                }
            }
        }
    }

    private fun loop() {
        var first = true
        while (true) {
            refreshPids()
            try {
                // first start: include the recent backlog (what com.syu.ms did before we started); restarts: new lines only
                val p = ProcessBuilder("logcat", "-v", "threadtime", "-T", if (first) "500" else "1").redirectErrorStream(true).start()
                first = false
                p.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        LogcatFilter.startedPid(line)?.let { if (pids.add(it)) TrafficLog.note("LOGCAT", "tracking pid $it (Start proc)") }
                        if (LogcatFilter.keep(line, pids, ownPid)) {
                            TrafficLog.logcat(line); copied++
                            LogcatFilter.mcuData(line)?.let { TrafficLog.uart(true, it, note = "logcat MCU RX (persist.lsec.debug_mcu)") }
                        }
                    }
                }
                TrafficLog.note("LOGCAT", "logcat reader ended (exit ${runCatching { p.waitFor() }.getOrNull()}), restarting in 2 s")
            } catch (t: Throwable) {
                TrafficLog.error("LOGCAT", "logcat reader failed, retry in 5 s", t)
                Thread.sleep(3000)
            }
            Thread.sleep(2000)
        }
    }
}
