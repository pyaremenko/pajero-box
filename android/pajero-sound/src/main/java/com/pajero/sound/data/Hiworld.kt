package com.pajero.sound.data

import kotlin.math.roundToInt

/**
 * Patched Hiworld MT08 canbox (Teyes profile HIWORLD -> Mitsubishi Pajero 2011, com.syu.ms protocol 443).
 *
 * The app sends CANBUS module (7) `cmd(1, {item, value})`; com.syu.ms 26.0109 turns it into `{227,198,2,a,b}`
 * (com.syu.ms 26.0109, static analysis), i.e. the Hiworld frame `5A A5 02 1B item value CS` to the box. The patched box
 * firmware writes the value into its Rockford frame table (docs/PROTOCOLS.md).
 *
 * UNVERIFIED on the real CC3 / box: the whole path. The item numbers below are fixed by the firmware patch.
 * The app keeps the state and re-sends it; a PJ4+ box also stores it in flash and reports the amp replies (BoxStatus.kt).
 *
 * Pure Kotlin (no Android) so it can be unit-tested.
 */
object Hw {
    const val VOL = 0xA0
    const val FADER = 0xA1
    const val BALANCE = 0xA2
    const val BASS = 0xA3
    const val TREBLE = 0xA4
    const val MID = 0xA5
    const val SUB = 0xA6
    const val FIELD = 0xA7
    const val EQ = 0xA8
    const val POS = 0xA9
    const val RESTORE = 0xAF

    /** Magic value for [RESTORE]. */
    const val RESTORE_MAGIC = 0x5A

    /** com.syu.ms CANBUS (7) command that carries `0x1B a b` to the box. */
    const val CMD_ITEM = 1

    /** CANBUS (7) `cmd(1015, {4, 0, 1})`: amp-volume mode (Teyes pins its DSP volume at ro.fyt.caramp_hostic_vol). */
    const val CMD_AMP_VOL_MODE = 1015
    val AMP_VOL_MODE_ARGS = intArrayOf(4, 0, 1)

    /** Teyes user volume range (SOUND module 4, update 2). */
    const val TEYES_VOL_MAX = 36
    /** Highest amp level the app will ever request (Rockford scale 0..45). */
    const val VOL_HARD_MAX = 45
    /** Stock MT08 fixed amp level (used when amp-volume mode is off). */
    const val VOL_STOCK = 35
    /** Default cap = full original range (factory head unit / Teyes XP 2014 reach 45). */
    const val VOL_CAP_DEFAULT = 45

    /**
     * Teyes volume 0..36 -> amp 0..45, the table com.syu.ms 26.0109 itself uses for this amplifier in the XP(H)2014
     * profile (com.syu.ms 26.0109, static analysis): Teyes 7..36 = amp 16..45
     * one to one, coarser steps only at the quiet end. Teyes' own 0..36 scale is fixed in com.syu.ms (no root).
     */
    val VOL_TABLE = intArrayOf(0, 1, 3, 7, 10, 13, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31,
        32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45)

    /** Valid value range per item (the box clamps as well; we clamp first). */
    fun range(item: Int): IntRange = when (item) {
        VOL -> 0..VOL_HARD_MAX
        FADER, BALANCE -> 0..22
        BASS, TREBLE, MID -> 0..12
        SUB -> 0..5
        FIELD -> 0..5
        EQ -> 0..4
        POS -> 0..2
        RESTORE -> RESTORE_MAGIC..RESTORE_MAGIC
        else -> throw IllegalArgumentException("unknown Hiworld item 0x%02X".format(item))
    }

    fun clamp(item: Int, value: Int): Int = range(item).let { value.coerceIn(it.first, it.last) }

    /** The int[] for `cmd(1, ints)`. */
    fun encode(item: Int, value: Int): IntArray = intArrayOf(item, clamp(item, value))

    /**
     * Hard volume cap compiled into the patched box firmware, read from the version string the box reports at start
     * (com.syu.ms canbus 1005): `H1H2MT083A-PJ<ver>-<cap>`, e.g. `H1H2MT083A-PJ3-30` = patch v3, cap 30.
     * null = stock / unknown firmware (no cap known, the app uses its own setting only).
     */
    fun firmwareCap(version: String?): Int? =
        Regex("""-PJ\d+-(\d{1,2})$""").find(version?.trim().orEmpty())?.groupValues?.get(1)?.toIntOrNull()
            ?.takeIf { it in 1..VOL_HARD_MAX }

    /** Cap actually used for the curve: the app setting, never above what the box firmware lets through. */
    fun effectiveCap(appCap: Int, fwCap: Int?): Int = minOf(appCap.coerceIn(0, VOL_HARD_MAX), fwCap ?: VOL_HARD_MAX)

    /** Teyes volume 0..36 -> amp level via [VOL_TABLE]; a cap below 45 scales the curve (no dead zone at the top). */
    fun ampVolume(teyesVol: Int, cap: Int): Int {
        val c = cap.coerceIn(0, VOL_HARD_MAX)
        val a = VOL_TABLE[teyesVol.coerceIn(0, TEYES_VOL_MAX)]
        return if (c >= VOL_HARD_MAX) a else (a * c / VOL_HARD_MAX.toDouble()).roundToInt()
    }

    /**
     * Full-state resend list (box loses its RAM on power cycle and starts with stock values):
     * A1..A9 first, then volume, so tone/fader land before the level.
     */
    fun fullState(s: HwState, ampVol: Int): List<Pair<Int, Int>> = listOf(
        FADER to s.fader, BALANCE to s.balance, BASS to s.bass, TREBLE to s.treble, MID to s.mid,
        SUB to s.sub, FIELD to s.field, EQ to s.eq, POS to effectivePos(s), VOL to ampVol,
    ).map { (i, v) -> i to clamp(i, v) }

    /** Listening position actually sent: only meaningful for PL II Movie/Music (field 4/5), else 0 like the stock HU. */
    fun effectivePos(s: HwState): Int = if (s.field >= 4) clamp(POS, s.pos) else 0
}

/** Locally kept amp state for the Hiworld box. Defaults = what the stock MT08 sends with no commands. */
data class HwState(
    val fader: Int = 11, val balance: Int = 11,
    val bass: Int = 6, val treble: Int = 6, val mid: Int = 6,
    val sub: Int = 4, val field: Int = 0, val eq: Int = 0, val pos: Int = 0,
) {
    fun with(item: Int, value: Int): HwState {
        val v = Hw.clamp(item, value)
        return when (item) {
            Hw.FADER -> copy(fader = v); Hw.BALANCE -> copy(balance = v)
            Hw.BASS -> copy(bass = v); Hw.TREBLE -> copy(treble = v); Hw.MID -> copy(mid = v)
            Hw.SUB -> copy(sub = v); Hw.FIELD -> copy(field = v); Hw.EQ -> copy(eq = v); Hw.POS -> copy(pos = v)
            else -> this
        }
    }

    fun encode(): String = listOf(fader, balance, bass, treble, mid, sub, field, eq, pos).joinToString(",")

    companion object {
        val STOCK = HwState()

        fun decode(s: String?): HwState {
            val v = s?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: return STOCK
            if (v.size != 9) return STOCK
            return HwState().with(Hw.FADER, v[0]).with(Hw.BALANCE, v[1]).with(Hw.BASS, v[2]).with(Hw.TREBLE, v[3])
                .with(Hw.MID, v[4]).with(Hw.SUB, v[5]).with(Hw.FIELD, v[6]).with(Hw.EQ, v[7]).with(Hw.POS, v[8])
        }
    }
}

/** One com.syu.ms CANBUS command. */
class Cmd(val code: Int, val ints: IntArray) {
    override fun equals(other: Any?) = other is Cmd && other.code == code && other.ints.contentEquals(ints)
    override fun hashCode() = code * 31 + ints.contentHashCode()
    override fun toString() = "cmd($code,{${ints.joinToString(",")}})"
}

/**
 * Paced, coalescing send queue: one command per [poll] at most every [spacingMs]; a newer value for a key that is
 * still queued replaces the old one in place (latest value wins, keeps its position). Thread-safe.
 */
class SendQueue(private val spacingMs: Long = 40) {
    private val q = LinkedHashMap<Int, Cmd>()
    private var lastSent = Long.MIN_VALUE / 2
    /** Optional decision trace (queued / coalesced / dequeued / cleared), called outside the lock. */
    var trace: ((String) -> Unit)? = null

    fun offer(key: Int, cmd: Cmd) {
        val (old, n) = synchronized(q) { q.put(key, cmd) to q.size }
        trace?.invoke(
            if (old == null) "queue ${keyName(key)} $cmd ($n queued)"
            else if (old == cmd) "queue ${keyName(key)} $cmd (already queued, $n queued)"
            else "queue ${keyName(key)} $cmd (coalesced, replaces $old in place, $n queued)"
        )
    }

    fun offerItem(item: Int, value: Int) = offer(item, Cmd(Hw.CMD_ITEM, Hw.encode(item, value)))

    /** Next command if the spacing allows it, else null. */
    fun poll(nowMs: Long): Cmd? = synchronized(q) {
        if (q.isEmpty() || nowMs - lastSent < spacingMs) return null
        val k = q.keys.first()
        lastSent = nowMs
        q.remove(k)
    }?.also { c -> trace?.invoke("dequeue $c (${size} left)") }

    fun clear() {
        val n = synchronized(q) { q.size.also { q.clear() } }
        if (n > 0) trace?.invoke("queue cleared ($n dropped)")
    }
    val size: Int get() = synchronized(q) { q.size }

    companion object {
        /** Queue key for the amp-volume mode command (items use their own number 0xA0..0xAF). */
        const val KEY_AMP_VOL_MODE = 0x1015

        fun keyName(key: Int) = if (key == KEY_AMP_VOL_MODE) "amp-vol-mode" else "item 0x%02X".format(key)
    }
}
