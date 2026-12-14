package com.pajero.sound.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pajero.sound.AmpService

/** Which canbox sits between the head unit and the Rockford amp. */
enum class BoxType { XP_BRIDGE, HIWORLD }

/** Where the amp settings came from at this app start (the box is the master copy from PJ5 on). */
enum class SettingsSync { WAITING, FROM_BOX, FROM_APP }

/**
 * Hiworld MT08 (patched) link: keeps the amp state locally (no read-back from the box), persists it and pushes it to
 * the box through com.syu.ms CANBUS `cmd(1,{item,value})`, paced at >= 40 ms per call.
 *
 *  - full state (A1..A9 + volume) is re-sent on com.syu.ms (re)connect, on start and every 15 s,
 *    because the box resets to stock values after a power cycle;
 *  - amp-volume mode: `cmd(1015,{4,0,1})` after every connect / profile reload (and with every refresh), then the
 *    Teyes user volume (SOUND upd 2, 0..36) is forwarded as item 0xA0, scaled to 0..cap, where cap = min(app setting,
 *    the hard cap the patched firmware reports in its version string, e.g. `H1H2MT083A-PJ3-30`);
 *  - ACC ON (FYT broadcast `com.fyt.boot.ACCON`) and a fresh box version report (box restarted) trigger an immediate
 *    full resend plus two retries, so the amp does not sit at the stock fixed 35 until the next 15 s refresh.
 *
 * UNVERIFIED on the real CC3: that com.syu.ms 26.0109 accepts `cmd 1015` from a third-party IPC client, that the DSP
 * pin applies at once (we re-set the current volume to nudge it), and that `{4,0,0}` turns the mode off again.
 * Runs in [AmpService] too, so it keeps working with the UI closed.
 */
object HiworldClient {
    private const val PREFS = "hiworld"
    const val REFRESH_MS = 15_000L
    private const val TICK_MS = 20L
    private const val DEFAULT_TEYES_VOL = 10

    private val main = Handler(Looper.getMainLooper())
    private var prefs: SharedPreferences? = null
    private var appCtx: Context? = null
    val queue = SendQueue(40).apply { trace = { TrafficLog.note("HIWORLD", it) } }
    private var waitingLogged = false

    var boxType by mutableStateOf(BoxType.XP_BRIDGE); private set
    var ampVolumeMode by mutableStateOf(true); private set
    var volCap by mutableIntStateOf(Hw.VOL_CAP_DEFAULT); private set
    var state by mutableStateOf(HwState.STOCK); private set
    /** Last Teyes user volume 0..36 (persisted; [teyesVolKnown] = received from com.syu.ms in this session). */
    var teyesVol by mutableIntStateOf(DEFAULT_TEYES_VOL); private set
    private var teyesVolKnown = false
    var sentCount by mutableIntStateOf(0); private set
    var lastSent by mutableStateOf(""); private set
    private var lastProfile: Int? = null
    /** Last status frame from a PJ4+ box (null = none yet) and when it arrived (elapsedRealtime). */
    var boxStatus by mutableStateOf<BoxStatus?>(null); private set
    var boxStatusAt by mutableStateOf(0L); private set
    private val rxStream = HiworldStream()
    private var lastStatusLog = ""
    /** Amp level used when amp-volume mode is off (Teyes knob = Teyes DSP volume; the box keeps this level). */
    var fixedLevel by mutableIntStateOf(Hw.VOL_STOCK); private set
    /** Hard cap of the box firmware from its version string (null = stock/unknown). */
    var fwCap by mutableStateOf<Int?>(null); private set
    private var lastAccOn = 0L

    /**
     * Box first: after the app starts, A1..A9 are not sent until the box has told what it keeps (status v2, PJ5).
     * Box has settings -> the app takes them (its own copy may be stale or reset). Box empty, old firmware or no
     * report within [SYNC_WAIT_MS] -> the app's copy goes to the box (e.g. right after flashing). Volume (A0) follows
     * the Teyes knob and is sent at once either way.
     */
    var sync by mutableStateOf(SettingsSync.WAITING); private set
    private const val SYNC_WAIT_MS = 10_000L
    /** Items the user changed while [sync] was WAITING: these keep the app value. */
    private val touched = mutableSetOf<Int>()
    private val syncTimeout = Runnable {
        if (sync != SettingsSync.WAITING) return@Runnable
        sync = SettingsSync.FROM_APP
        log("settings sync: no settings from the box within ${SYNC_WAIT_MS / 1000} s (empty box, PJ4 or older firmware) -> the app's copy goes to the box")
        if (hiworld && MsClient.connected) resendAll()
    }

    private fun takeFromBox(st: BoxStatus) {
        if (sync != SettingsSync.WAITING) return
        main.removeCallbacks(syncTimeout)
        if (!st.hasStored) {
            sync = SettingsSync.FROM_APP
            log("settings sync: the box keeps no settings -> the app's copy ${state.encode()} goes to the box")
        } else {
            val ns = BoxStatus.adopt(state, st.stored!!, st.storedMask, touched)
            log("settings sync: taken from the box ${ns.encode()} (app had ${state.encode()}${if (touched.isEmpty()) "" else ", kept app values for ${touched.joinToString { "0x%02X".format(it) }}"})")
            sync = SettingsSync.FROM_BOX
            if (ns != state) { state = ns; prefs?.edit()?.putString("state", ns.encode())?.apply() }
        }
        if (hiworld && MsClient.connected) resendAll()
    }
    private val initialized: Boolean get() = appCtx != null

    val hiworld: Boolean get() = boxType == BoxType.HIWORLD

    /** Amp level the box should get right now. */
    val ampVol: Int get() = if (ampVolumeMode) Hw.ampVolume(teyesVol, effCap) else fixedLevel.coerceIn(0, effCap)

    /** Cap used for the volume curve: app setting limited by the firmware cap. */
    val effCap: Int get() = Hw.effectiveCap(volCap, fwCap)

    fun init(ctx: Context) {
        if (appCtx != null) return
        appCtx = ctx.applicationContext
        val p = ctx.applicationContext.getSharedPreferences(PREFS, 0)
        prefs = p
        // default Hiworld: the patched MT08 is the box in this car; after a data wipe the app must find it on its own
        boxType = if (p.getString("box", null) == BoxType.XP_BRIDGE.name) BoxType.XP_BRIDGE else BoxType.HIWORLD
        ampVolumeMode = p.getBoolean("amp_vol_mode", true)
        volCap = p.getInt("vol_cap", Hw.VOL_CAP_DEFAULT).coerceIn(0, Hw.VOL_HARD_MAX)
        state = HwState.decode(p.getString("state", null))
        teyesVol = p.getInt("teyes_vol", DEFAULT_TEYES_VOL).coerceIn(0, Hw.TEYES_VOL_MAX)
        fixedLevel = p.getInt("fixed_level", Hw.VOL_STOCK).coerceIn(0, Hw.VOL_HARD_MAX)
        log("init: box $boxType, amp-volume mode $ampVolumeMode, cap $volCap, state ${state.encode()}, saved Teyes vol $teyesVol")
        main.post(pump)
        main.postDelayed(refresh, REFRESH_MS)
        if (hiworld) {
            AmpService.start(ctx)
            if (MsClient.connected) onConnected()
        }
    }

    // ---------------------------------------------------------------- settings

    fun setBox(ctx: Context, t: BoxType) {
        if (t == boxType) return
        boxType = t
        prefs?.edit()?.putString("box", t.name)?.apply()
        log("box type -> $t")
        queue.clear()
        if (t == BoxType.HIWORLD) {
            log("Canbox: Hiworld MT08 (patched)")
            sync = SettingsSync.WAITING; touched.clear()
            AmpService.start(ctx)
            onConnected()
        } else {
            log("Canbox: PajeroBox bridge (XP 2014)")
            AmpService.stop(ctx)
        }
    }

    fun changeAmpVolumeMode(on: Boolean) {
        if (on == ampVolumeMode) return
        ampVolumeMode = on
        prefs?.edit()?.putBoolean("amp_vol_mode", on)?.apply()
        log("amp-volume mode -> $on${if (!hiworld) " (not sent: XP bridge selected)" else ""}")
        if (!hiworld) return
        if (on) sendAmpVolMode(nudge = true)
        // GUESS (unverified): {4,0,0} = j0.it.X(0) releases the DSP pin until the next profile load; otherwise the Teyes
        // knob would do nothing while the amp sits at a fixed 35.
        else queue.offer(SendQueue.KEY_AMP_VOL_MODE, Cmd(Hw.CMD_AMP_VOL_MODE, intArrayOf(4, 0, 0)))
        queue.offerItem(Hw.VOL, ampVol)
    }

    fun changeVolCap(cap: Int) {
        val c = cap.coerceIn(0, Hw.VOL_HARD_MAX)
        if (c == volCap) return
        volCap = c
        prefs?.edit()?.putInt("vol_cap", c)?.apply()
        log("volume cap -> $c (amp volume now $ampVol)")
        if (hiworld && ampVolumeMode) queue.offerItem(Hw.VOL, ampVol)
    }

    fun changeFixedLevel(v: Int) {
        val c = v.coerceIn(0, Hw.VOL_HARD_MAX)
        if (c == fixedLevel) return
        fixedLevel = c
        prefs?.edit()?.putInt("fixed_level", c)?.apply()
        log("fixed amp level -> $c (amp volume now $ampVol)")
        if (hiworld && !ampVolumeMode) queue.offerItem(Hw.VOL, ampVol)
    }

    /** Raw canbox -> HU UART chunk from the RX tap (binder thread): picks out the PJ4 status frame 0x7A. */
    fun onCanboxRx(ints: IntArray?) {
        if (ints == null || ints.isEmpty()) return
        val frames = synchronized(rxStream) { rxStream.feed(ints) }
        for (f in frames) if (f.cmd == BoxStatus.CMD) BoxStatus.parse(f.data)?.let { st ->
            main.post {
                takeFromBox(st)
                boxStatus = st
                boxStatusAt = SystemClock.elapsedRealtime()
                boxStatusFresh = true
                main.removeCallbacks(statusStale)
                main.postDelayed(statusStale, STALE_MS)
                val line = "box status: amp ${if (st.alive) "alive" else "SILENT"}, reports vol ${st.vol} fader ${st.fader} " +
                    "balance ${st.balance} src ${st.source}${if (st.stateValid) "" else " (no state yet)"}; acks ok ${st.ok} " +
                    "rejected ${st.rejected} not-init ${st.notInit}; tone ${st.tone} volume ${st.volume} query ${st.query}; " +
                    "flash ${if (st.flashError) "ERROR" else if (st.savePending) "save pending" else "saved"} (${st.saves} saves" +
                    "${if (st.loadedFromFlash) ", loaded at boot" else ""})"
                // log changes only (the frame comes every second)
                val key = line.replace(Regex("acks ok \\d+"), "")
                if (key != lastStatusLog) { log(line); lastStatusLog = key }
            }
        }
    }

    /** A PJ4 status frame arrived within the last STALE_MS (box sends one per second; 10 s tolerates a slow emulator stand). */
    private const val STALE_MS = 10_000L
    var boxStatusFresh by mutableStateOf(false); private set
    private val statusStale = Runnable {
        boxStatusFresh = false
        log("box status: no report for 10 s")
    }

    // ---------------------------------------------------------------- amp items

    /** Change one amp item (0xA1..0xA9): updates + persists local state, queues the command. */
    fun set(item: Int, value: Int) {
        log("set item 0x%02X = %d%s".format(item, value, if (Hw.clamp(item, value) != value) " (clamped to ${Hw.clamp(item, value)})" else ""))
        if (sync == SettingsSync.WAITING) touched += item
        val ns = state.with(item, value)
        if (ns != state) {
            state = ns
            prefs?.edit()?.putString("state", ns.encode())?.apply()
        }
        when (item) {
            // the stock head unit sends listening position 0 unless a Pro Logic II field (4/5) is on
            Hw.POS -> queue.offerItem(Hw.POS, Hw.effectivePos(state))
            Hw.FIELD -> { queue.offerItem(item, Hw.clamp(item, value)); queue.offerItem(Hw.POS, Hw.effectivePos(state)) }
            else -> queue.offerItem(item, Hw.clamp(item, value))
        }
    }

    /** 0xAF 0x5A: box restores the stock amp settings; local state goes back to the stock defaults. */
    fun restoreStock() {
        queue.clear()
        queue.offerItem(Hw.RESTORE, Hw.RESTORE_MAGIC)
        state = HwState.STOCK
        prefs?.edit()?.putString("state", state.encode())?.apply()
        log("restore stock amp settings (0xAF 0x5A)")
    }

    fun resendAll() {
        if (sync == SettingsSync.WAITING) {
            log("resend: volume $ampVol only, waiting for the box's settings")
            queue.offerItem(Hw.VOL, ampVol)
            return
        }
        log("resend full state ${state.encode()} + volume $ampVol")
        for ((i, v) in Hw.fullState(state, ampVol)) queue.offerItem(i, v)
    }

    // ---------------------------------------------------------------- hooks from MsClient (main thread)

    fun onConnected() {
        if (!hiworld) return
        lastProfile = MsClient.canbus[1000]
        if (sync == SettingsSync.WAITING) { main.removeCallbacks(syncTimeout); main.postDelayed(syncTimeout, SYNC_WAIT_MS) }
        sendAmpVolMode(nudge = true)
        resendAll()
        log("full state queued (connect)")
    }

    fun onTeyesVolume(v: Int) {
        val nv = v.coerceIn(0, Hw.TEYES_VOL_MAX)
        teyesVolKnown = true
        log("Teyes volume $v -> amp ${if (ampVolumeMode) Hw.ampVolume(nv, effCap).toString() else "fixed $ampVol"} (cap $effCap)" +
            if (!hiworld) " (not forwarded: XP bridge)" else if (!ampVolumeMode) " (not forwarded: amp-volume mode off)" else "")
        if (nv != teyesVol) {
            teyesVol = nv
            prefs?.edit()?.putInt("teyes_vol", nv)?.apply()
        }
        if (hiworld && ampVolumeMode) queue.offerItem(Hw.VOL, ampVol)
    }

    /**
     * canbus 1005: the box reported its version string. The box sends it when it boots, i.e. after every power cycle
     * (ACC), when its RAM is back to stock values -> resend. Also picks up the firmware volume cap.
     */
    fun onBoxVersion(ver: String) {
        val cap = Hw.firmwareCap(ver)
        if (cap != fwCap) {
            fwCap = cap
            log("box firmware \"$ver\": ${if (cap != null) "hard volume cap $cap" else "no PJ cap in version (stock?)"}, curve cap now $effCap")
            if (hiworld && ampVolumeMode) queue.offerItem(Hw.VOL, ampVol)
        }
        if (hiworld && MsClient.connected) wake("box version report")
    }

    /** ACC ON broadcast (from [com.pajero.sound.AccReceiver] / [AmpService]). */
    fun onAccOn(source: String) {
        if (!initialized) return   // fresh process: AmpService -> init() -> onConnected() does the resend
        wake("ACC ON ($source)")
    }

    /** The box (and maybe com.syu.ms' profile) just restarted: resend now and twice more while the box boots. */
    private fun wake(why: String) {
        if (!hiworld) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastAccOn < 1500) return
        lastAccOn = now
        log("$why: resend now, +2 s, +5 s")
        main.removeCallbacks(wakeResend)
        if (MsClient.connected) { sendAmpVolMode(nudge = true); resendAll() }
        main.postDelayed(wakeResend, 2000)
        main.postDelayed(wakeResend, 5000)
    }

    private val wakeResend = Runnable {
        if (hiworld && MsClient.connected) { log("wake retry"); sendAmpVolMode(nudge = false); resendAll() }
    }

    /** canbus code 1000 (profile id) changed: com.syu.ms reloaded the profile, which resets the amp-volume mode. */
    fun onProfile(id: Int) {
        if (lastProfile == id) return
        val first = lastProfile == null
        lastProfile = id
        if (!hiworld || first) return
        log("profile changed to $id, re-sending amp-volume mode")
        sendAmpVolMode(nudge = true)
        resendAll()
    }

    private fun sendAmpVolMode(nudge: Boolean) {
        if (!ampVolumeMode) { log("cmd 1015 not sent: amp-volume mode off"); return }
        log("send amp-volume mode cmd(1015,{4,0,1})${if (nudge && teyesVolKnown) ", volume nudge in 300 ms" else ""}")
        queue.offer(SendQueue.KEY_AMP_VOL_MODE, Cmd(Hw.CMD_AMP_VOL_MODE, Hw.AMP_VOL_MODE_ARGS))
        // UNVERIFIED: the pin may only apply at the next volume change -> re-set the current volume (±0) once.
        if (nudge && teyesVolKnown) main.postDelayed({
            log("volume nudge: re-set Teyes volume $teyesVol")
            MsClient.soundCmd(Snd.C_VOLUME, intArrayOf(teyesVol), MsClient.key(Snd.U_VOLUME))
        }, 300)
    }

    // ---------------------------------------------------------------- pump

    private val pump = object : Runnable {
        override fun run() {
            if (hiworld && !MsClient.connected && queue.size > 0) {
                if (!waitingLogged) { log("waiting for com.syu.ms, ${queue.size} queued"); waitingLogged = true }
            } else waitingLogged = false
            if (hiworld && MsClient.connected) {
                queue.poll(SystemClock.elapsedRealtime())?.let { c ->
                    MsClient.canbusCmd(c.code, c.ints)
                    sentCount++
                    lastSent = c.toString()
                }
            }
            main.postDelayed(this, TICK_MS)
        }
    }

    private val refresh = object : Runnable {
        override fun run() {
            if (hiworld) log("15 s refresh${if (MsClient.connected) "" else " skipped: com.syu.ms not connected"}")
            if (hiworld && MsClient.connected) {
                // the box loses its RAM state on power cycle; com.syu.ms may have reloaded the profile unnoticed
                sendAmpVolMode(nudge = false)
                resendAll()
            }
            main.postDelayed(this, REFRESH_MS)
        }
    }

    private fun log(msg: String) = TrafficLog.note("HIWORLD", msg)
}
