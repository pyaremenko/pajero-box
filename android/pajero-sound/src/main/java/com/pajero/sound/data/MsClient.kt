package com.pajero.sound.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pajero.sound.ipc.SyuIpc

/**
 * Connection to com.syu.ms + Compose-observable state + paced write queues.
 *  - module 7 (canbus): amp via the canbox/bridge, cmd(2,{item,value}) -> 2E 84 02 item value
 *  - module 4 (sound):  Teyes DSP, register-only reads, one parameter at a time
 *  - module 14 (can_up): canbox upgrade type
 */
object MsClient {
    private val ui = Handler(Looper.getMainLooper())

    var connected by mutableStateOf(false); private set
    var msVersion by mutableStateOf("?"); private set
    /** com.syu.ms versionCode (e.g. 2126010909 = 26.0109). */
    var msVersionCode by mutableStateOf(0L); private set
    /** First canbus slot of frame 0x17 (D0): 121 in com.syu.ms 24.x, 125 from 26.x. */
    val ampSlotBase: Int get() = ampSlotBaseFor(msVersionCode)
    val canbus = mutableStateMapOf<Int, Int>()          // slot -> value (first int)
    val sound = mutableStateMapOf<Long, IntArray>()     // (update<<32 | key) -> ints
    var canbusVer by mutableStateOf(""); private set
    var upgradeType by mutableIntStateOf(-1); private set
    var liveCanbus by mutableIntStateOf(0); private set

    private var toolkit: SyuIpc.Toolkit? = null
    private var mCanbus: SyuIpc.Module? = null
    private var mSound: SyuIpc.Module? = null
    private var mCanUp: SyuIpc.Module? = null
    private var mMain: SyuIpc.Module? = null
    /** Users of the connection (MainActivity, AmpService); the canbox RX tap (1019/1024) is dropped at 0. */
    private var users = 0
    private var uartTapOn = false
    /** com.syu.ms on-screen MCU protocol overlay (MAIN 0 cmd 201 {8,x}), debug only, not persisted. */
    var mcuOverlay by mutableStateOf(false); private set
    private var appCtx: Context? = null
    private var registeredAt = 0L

    private val canbusCb = SyuIpc.Callback(SyuIpc.MODULE_CANBUS, ::onUpdate)
    private val soundCb = SyuIpc.Callback(SyuIpc.MODULE_SOUND, ::onUpdate)
    private val canUpCb = SyuIpc.Callback(SyuIpc.MODULE_CAN_UP, ::onUpdate)

    // sound update codes that carry a key in ints[0]
    private val indexedSound = setOf(9, 12, 18, 20, 29, 30, 31, 34, 53, 68, 69)
    val soundCodes = listOf(1, 2, 3, 4, 8, 9, 10, 11, 12, 13, 18, 20, 26, 27, 29, 30, 31, 32, 33, 34, 38, 52, 53, 55, 56, 57, 70, 71, 72)

    fun key(update: Int, k: Int = -1): Long = (update.toLong() shl 32) or (k.toLong() and 0xffffffffL)
    fun s1(update: Int, def: Int = -1): Int = sound[key(update)]?.getOrNull(0) ?: def
    fun sIdx(update: Int, k: Int): IntArray? = sound[key(update, k)]

    fun start(ctx: Context) {
        users++
        if (appCtx != null) {
            log("MsClient user +1 ($users)")
            if (users == 1 && connected) setUartTap(true)
            return
        }
        appCtx = ctx.applicationContext
        msVersion = runCatching { ctx.packageManager.getPackageInfo("com.syu.ms", 0).versionName ?: "?" }.getOrDefault("not installed")
        msVersionCode = runCatching {
            val pi = ctx.packageManager.getPackageInfo("com.syu.ms", 0)
            @Suppress("DEPRECATION")
            if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
        }.getOrDefault(0L)
        log("MsClient start: com.syu.ms $msVersion (versionCode $msVersionCode), amp slot base $ampSlotBase")
        bind()
        ui.post(amp7Pump)
        ui.post(sound4Pump)
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder) {
            log("onServiceConnected ${name?.flattenToShortString()}, attaching")
            Thread { attach(service) }.start()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            connected = false
            toolkit = null; mCanbus = null; mSound = null; mCanUp = null; mMain = null
            uartTapOn = false
            TrafficLog.error("MS", "com.syu.ms disconnected (${name?.flattenToShortString()}), rebinding in 2 s")
            ui.postDelayed({ bind() }, 2000)
        }

        override fun onBindingDied(name: ComponentName?) {
            TrafficLog.error("MS", "binding to com.syu.ms died (${name?.flattenToShortString()})")
        }

        override fun onNullBinding(name: ComponentName?) {
            TrafficLog.error("MS", "com.syu.ms returned a null binding (${name?.flattenToShortString()})")
        }
    }

    private fun bind() {
        val ctx = appCtx ?: return
        val i = Intent("com.syu.ms.toolkit").setComponent(ComponentName("com.syu.ms", "app.ToolkitService"))
        val r = runCatching { ctx.bindService(i, conn, Context.BIND_AUTO_CREATE) }
        r.exceptionOrNull()?.let { TrafficLog.error("MS", "bindService threw", it) }
        val ok = r.getOrDefault(false)
        log("bindService com.syu.ms/app.ToolkitService action com.syu.ms.toolkit -> $ok")
        if (!ok) {
            TrafficLog.error("MS", "com.syu.ms not available (not an FYT/Teyes unit?), retrying in 5 s")
            ui.postDelayed({ bind() }, 5000)
        }
    }

    private fun attach(b: IBinder) {
        try {
            val t = SyuIpc.Toolkit(b)
            toolkit = t
            mCanbus = t.module(SyuIpc.MODULE_CANBUS)
            mSound = t.module(SyuIpc.MODULE_SOUND)
            mCanUp = t.module(SyuIpc.MODULE_CAN_UP)
            mMain = runCatching { t.module(SyuIpc.MODULE_MAIN) }.getOrNull()
            registeredAt = SystemClock.elapsedRealtime()
            mCanbus?.let { m ->
                for (c in 0..140) m.register(canbusCb, c)
                for (c in 1000..1036) if (c !in UART_CODES) m.register(canbusCb, c)   // 1019/1024: setUartTap
            }
            mSound?.let { m -> for (c in soundCodes) m.register(soundCb, c) }
            mCanUp?.register(canUpCb, 100)
            uartTapOn = false
            if (users > 0) setUartTap(true)
            log("modules: canbus=${mCanbus != null} sound=${mSound != null} can_up=${mCanUp != null}")
            ui.post { connected = true; HiworldClient.onConnected() }
            log("Connected to com.syu.ms $msVersion")
        } catch (e: Throwable) {
            TrafficLog.error("MS", "IPC attach failed", e)
        }
    }

    private fun onUpdate(module: Int, code: Int, ints: IntArray?, @Suppress("UNUSED_PARAMETER") flts: FloatArray?, strs: Array<String?>?) {
        // canbox -> HU traffic: logged right here on the binder thread (timing), not stored as canbus state
        if (module == SyuIpc.MODULE_CANBUS && code in UART_CODES) {
            TrafficLog.canboxRx(code, ints)
            if (code == UART_CODES[0]) HiworldClient.onCanboxRx(ints)   // PJ4 box status frame 0x7A
            return
        }
        ui.post {
            when (module) {
                SyuIpc.MODULE_CANBUS -> {
                    if (code == 1005 && !strs.isNullOrEmpty()) {
                        val ver = strs[0]?.trim().orEmpty()
                        if (ver != canbusVer) log("canbox version \"$ver\"")
                        canbusVer = ver
                        HiworldClient.onBoxVersion(ver)
                    }
                    val v = ints?.getOrNull(0) ?: return@post
                    val prev = canbus[code]
                    canbus[code] = v
                    if (code == 1000 && prev != v)
                        log("CAN profile ${prev ?: "?"} -> $v (protocol ${v and 0xFFFF})")
                    if (code == 1000) HiworldClient.onProfile(v)
                    if (prev != null && prev != v && code < 1000 &&
                        SystemClock.elapsedRealtime() - registeredAt > 3000) liveCanbus++
                }
                SyuIpc.MODULE_SOUND -> {
                    val arr = ints ?: IntArray(0)
                    val k = if (code in indexedSound && arr.isNotEmpty()) key(code, arr[0]) else key(code)
                    sound[k] = arr
                    pendingSound.remove(k)
                    if (code == Snd.U_VOLUME && arr.isNotEmpty()) HiworldClient.onTeyesVolume(arr[0])
                }
                SyuIpc.MODULE_CAN_UP -> if (code == 100) upgradeType = ints?.getOrNull(0) ?: -1
            }
        }
    }

    // ---------------------------------------------------------------- writes (paced, coalesced)

    private val ampQueue = LinkedHashMap<Int, Int>()          // item -> latest value
    private val soundQueue = LinkedHashMap<Long, Pair<Int, IntArray>>()
    val pendingSound = mutableStateMapOf<Long, Long>()        // expected update key -> sent time

    /** Amp setting through the canbox/bridge (module 7 cmd 2). Coalesces fast slider moves. */
    fun amp(item: Int, value: Int) {
        val old = synchronized(ampQueue) { ampQueue.remove(item).also { ampQueue[item] = value } }
        TrafficLog.note("AMP", if (old != null) "queue item $item = $value (coalesced, replaces $old)" else "queue item $item = $value")
    }

    /** Direct CANBUS (7) command, no queue (callers pace themselves, see [HiworldClient]). */
    fun canbusCmd(code: Int, ints: IntArray) {
        val m = mCanbus
        if (m == null) { TrafficLog.error("MS", "canbus cmd($code,{${ints.joinToString(",")}}) dropped: not connected"); return }
        // Hiworld item -> the box gets 5A A5 02 1B a b CS (MCU adds sync/len/CS; TX itself is not visible over IPC)
        if (code == Hw.CMD_ITEM && ints.size >= 2)
            TrafficLog.uart(false, byteArrayOf(0x1B, ints[0].toByte(), ints[1].toByte()), note = "derived from canbus cmd(1,{${ints[0]},${ints[1]}}); MCU wraps as 5A A5 02 1B a b CS")
        runCatching { m.cmd(code, ints) }.onFailure { TrafficLog.error("MS", "canbus cmd $code failed", it) }
    }

    /** Teyes DSP write (module 4). [expect] = update key that should echo the change. */
    fun soundCmd(code: Int, ints: IntArray, expect: Long) {
        val old = synchronized(soundQueue) { soundQueue.remove(expect).also { soundQueue[expect] = code to ints } }
        TrafficLog.note("DSP", "queue cmd $code [${ints.joinToString(",")}] expect u${expect shr 32}/${expect.toInt()}" +
            if (old != null) " (coalesced, replaces cmd ${old.first} [${old.second.joinToString(",")}])" else "")
    }

    private val amp7Pump = object : Runnable {
        override fun run() {
            val next = synchronized(ampQueue) {
                ampQueue.entries.firstOrNull()?.also { ampQueue.remove(it.key) }
            }
            if (next != null) {
                val m = mCanbus
                if (m == null) TrafficLog.error("AMP", "item ${next.key} = ${next.value} dropped: com.syu.ms not connected")
                else {
                    TrafficLog.uart(false, CanboxRx.xpAmpFrame(next.key, next.value), note = "expected XP frame for canbus cmd(2,{${next.key},${next.value}})")
                    runCatching { m.cmd(2, intArrayOf(next.key, next.value)) }.onFailure { TrafficLog.error("AMP", "amp cmd failed", it) }
                }
            }
            ui.postDelayed(this, 120) // bridge debounce is 80 ms; HU UART ~10 bytes/ms
        }
    }

    private val sound4Pump = object : Runnable {
        override fun run() {
            val next = synchronized(soundQueue) {
                soundQueue.entries.firstOrNull()?.also { soundQueue.remove(it.key) }
            }
            if (next != null) {
                val m = mSound
                if (m == null) TrafficLog.error("DSP", "cmd ${next.value.first} dropped: com.syu.ms not connected")
                else runCatching { m.cmd(next.value.first, next.value.second) }.onFailure { TrafficLog.error("DSP", "dsp cmd failed", it) }
                pendingSound[next.key] = SystemClock.elapsedRealtime()
            }
            // forget echoes that never came (> 2 s): UI shows them as unconfirmed
            val now = SystemClock.elapsedRealtime()
            val stale = pendingSound.filterValues { now - it > 2000 }.keys
            for (k in stale) {
                pendingSound.remove(k)
                failedEchoes++
                TrafficLog.note("DSP", "no echo for u${k shr 32}/${k.toInt()} within 2 s (unconfirmed write #$failedEchoes)")
            }
            ui.postDelayed(this, 60)
        }
    }
    var failedEchoes by mutableIntStateOf(0)

    // ---------------------------------------------------------------- canbox RX tap + MCU overlay

    /** CANBUS updates carrying canbox -> HU frames; registering 1019 switches the pass-through on in com.syu.ms. */
    val UART_CODES = intArrayOf(1019, 1024)

    @Synchronized
    private fun setUartTap(on: Boolean) {
        val m = mCanbus ?: return
        if (on == uartTapOn) return
        uartTapOn = on
        log(if (on) "canbox RX tap on: register CANBUS 1019 + 1024" else "canbox RX tap off: unregister CANBUS 1019 + 1024")
        for (c in UART_CODES) runCatching { if (on) m.register(canbusCb, c) else m.unregister(canbusCb, c) }
            .onFailure { TrafficLog.error("MS", "canbox RX tap ${if (on) "register" else "unregister"} $c failed", it) }
    }

    /** A user (activity / service) is gone; at 0 users the RX pass-through is switched off again. */
    fun release(who: String) {
        users = (users - 1).coerceAtLeast(0)
        log("MsClient user -1 ($who, $users left)")
        if (users == 0) setUartTap(false)
    }

    /**
     * com.syu.ms's own on-screen overlay of all MCU RX/TX (incl. canbox commands): MAIN (0) cmd 201 {8,1}.
     * {8,0} clears the flag, but the overlay view stays until reboot (com.syu.ms 26.0109, static analysis).
     */
    fun switchMcuOverlay(on: Boolean) {
        val m = mMain
        if (m == null) { TrafficLog.error("MS", "MCU overlay: MAIN module not available"); return }
        log("MCU protocol overlay -> $on (MAIN cmd 201 {8,${if (on) 1 else 0}})")
        runCatching { m.cmd(201, intArrayOf(8, if (on) 1 else 0)) }
            .onSuccess { mcuOverlay = on }
            .onFailure { TrafficLog.error("MS", "MCU overlay cmd failed", it) }
    }

    // ---------------------------------------------------------------- log

    /** Internal event line (see [TrafficLog]). */
    fun log(msg: String) = TrafficLog.note("MS", msg)
}
