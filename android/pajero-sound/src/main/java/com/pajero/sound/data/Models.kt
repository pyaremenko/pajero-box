package com.pajero.sound.data

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Protocol-354 items + PJB extension (XP 354 profile, used by the experimental bridge mode). */
object Items {
    const val FAD = 1; const val BAL = 2; const val EQ = 3; const val BASS = 4; const val MID = 5; const val TRE = 6
    const val PUNCH = 7; const val VOL = 8; const val AMP_ON = 9; const val SURROUND = 10; const val POSITION = 11
    const val PJB_FIELD = 20; const val PJB_POS = 21; const val PJB_TEST = 22; const val PJB_BEEP = 23
    const val PJB_AMP_EQ = 24; const val PJB_PRESET_LOAD = 25; const val PJB_PRESET_SAVE = 26; const val PJB_SUB = 27
    const val TEST_STOP = 255
}

val FIELD_NAMES = listOf("Normal", "Stage", "Live", "Hall", "PL II Movie", "PL II Music")
val POS_NAMES = listOf("All seats", "Front", "Rear")
val AMP_EQ_NAMES = listOf("Classic", "Jazz", "Pop", "Rock", "Hip-hop")
val AMP_STATE_NAMES = listOf("Off", "Starting", "Initialising", "Initialising", "Syncing", "Running", "No response")

/**
 * Speaker-test channels, same order as the bridge test channels (fw/core rf_test_code). The amp has 11 outputs, but
 * both sub outputs drive the one subwoofer (two voice coils [I]) and share one test code: 10 test channels, 9 = sub.
 */
val SPEAKERS = listOf("Tweeter L", "Tweeter R", "Front door L", "Front door R", "Rear door L", "Rear door R", "Centre", "Tailgate L", "Tailgate R", "Subwoofer")

/**
 * Tone units. The amp works in raw 0..12 (centre 6). On the HU wire (items 4/5/6 and state D3..D5) the value is
 * raw + 1. PJB bridge: 1..13 (full range). Stock protocol-354 boxes: the stock screen uses 2..12
 * (centre 7), so raw is limited to 1..11 there. Encode and decode are exact inverses within each range.
 */
object Tone {
    fun range(pjb: Boolean) = if (pjb) 0..12 else 1..11
    fun encode(raw: Int, pjb: Boolean) = raw.coerceIn(range(pjb).first, range(pjb).last) + 1
    fun decode(wire: Int) = max(0, min(12, wire - 1))
}

/** com.syu.ms 26.x (versionCode >= 2126000000) stores frame 0x17 D0..D12 in slots 125..137, 24.x in 121..133. */
fun ampSlotBaseFor(msVersionCode: Long): Int = if (msVersionCode >= 2126000000L) 125 else 121

/** Amp state decoded from canbus slots base..base+12 (frame 0x17, D0..D12). */
data class AmpState(
    val valid: Boolean,
    val pjb: Boolean,
    val fader: Int, val balance: Int,
    val bass: Int, val mid: Int, val treble: Int,  // raw 0..12
    val sub: Int, val field: Int, val pos: Int, val ampEq: Int,
    val vol: Int, val punch: Int,
    val ampState: Int, val pon: Boolean, val testActive: Boolean,
) {
    companion object {
        fun from(s: Map<Int, Int>, base: Int = 125): AmpState {
            fun d(i: Int) = s[base + i] ?: 0
            val valid = (0..12).any { d(it) != 0 }
            val st = d(12)
            val pjb = st and 0x80 != 0
            val punch = d(6)
            val subFromPunch = ((max(2, min(8, punch)) - 2) * 5 + 3) / 6
            val sfMap = intArrayOf(0, 5, 3)
            return AmpState(
                valid = valid, pjb = pjb,
                fader = d(0), balance = d(1),
                bass = Tone.decode(d(3)), mid = Tone.decode(d(4)), treble = Tone.decode(d(5)),
                sub = if (pjb) d(11) shr 4 else subFromPunch,
                field = if (pjb) d(10) and 0x0F else sfMap[min(2, d(8))],
                pos = if (pjb) d(11) and 0x0F else d(9),
                ampEq = if (pjb) d(10) shr 4 else intArrayOf(3, 2, 4, 1, 0)[min(4, d(2))],
                vol = d(7), punch = punch,
                ampState = if (pjb) st and 0x0F else -1,
                pon = pjb && st and 0x10 != 0,
                testActive = pjb && st and 0x20 != 0,
            )
        }
    }
}

/** Approximate output level 0..1 per speaker for the visualisation (mirrors the sim amp model). */
fun speakerLevels(a: AmpState, testCh: Int?): List<Float> {
    val c = FloatArray(10)
    if (!a.valid) return c.toList()
    if (testCh != null && testCh >= 0) {
        c[min(9, testCh)] = 0.9f; return c.toList()
    }
    val master = if (a.vol <= 0) 0.0 else 10.0.pow((-30.0 + a.vol * (30.0 / 45.0)) / 20.0)
    val fd = a.fader - 11; val bl = a.balance - 11
    val front = if (fd < 0) 1 + fd / 11.0 else 1.0
    val rear = if (fd > 0) 1 - fd / 11.0 else 1.0
    val left = if (bl < 0) 1 + bl / 11.0 else 1.0
    val right = if (bl > 0) 1 - bl / 11.0 else 1.0
    val pl2 = a.field >= 4
    fun l(v: Double) = v.coerceIn(0.0, 1.0).toFloat()
    c[0] = l(master * front * left * 0.8); c[1] = l(master * front * right * 0.8)
    c[2] = l(master * front * left); c[3] = l(master * front * right)
    c[4] = l(master * rear * left); c[5] = l(master * rear * right)
    c[6] = if (pl2) l(master * front * 0.8) else 0f
    c[7] = l(master * rear * left * (if (pl2) 0.8 else 0.5)); c[8] = l(master * rear * right * (if (pl2) 0.8 else 0.5))
    c[9] = l(master * (0.15 + 0.85 * a.sub / 5.0))
    return c.toList()
}

/** Teyes DSP (com.syu.ms module 4) — update codes. */
object Snd {
    const val U_MODULE_ID = 1; const val U_VOLUME = 2; const val U_FIELD = 4; const val U_BALFAD = 8
    const val U_BAND = 9; const val U_PRESET = 10; const val U_LOUD = 11; const val U_SRC = 12; const val U_AMP = 13
    const val U_FREQ = 18; const val U_Q = 20; const val U_SUB_LEVEL = 26; const val U_XOVER = 31
    const val U_SURROUND = 32; const val U_REVERB = 33; const val U_DELAY = 34; const val U_SUB_ON = 38
    const val U_POWER = 52; const val U_SPK_LEVEL = 53; const val U_SPK_LINK = 55; const val U_POSITION = 70

    // cmd codes
    const val C_VOLUME = 0; const val C_BAND = 1; const val C_PRESET = 2; const val C_BALFAD = 3; const val C_FIELD = 4
    const val C_LOUD = 5; const val C_SRC = 6; const val C_FREQ = 15; const val C_Q = 16; const val C_XOVER = 29
    const val C_SURROUND = 30; const val C_REVERB = 31; const val C_DELAY = 32; const val C_SUB_ON = 36; const val C_POWER = 52
    const val C_SPK_LEVEL = 53
    const val C_SAVE = 73

    val XOVER_KEYS = listOf(0x10010, 0x10020, 0x20010, 0x20020)
    val DELAY_SPK = listOf(0x11000, 0x12000, 0x21000, 0x22000)
    val SRC_NAMES = listOf("Media", "TV", "DVD", "Radio", "AUX")
    val PRESET_NAMES = listOf("Custom", "Standard", "Rock", "Soft", "Classic", "Pop", "Hall", "Jazz", "Cinema")

    /** Driver id -> band count (Teyes SOUND module, static analysis). */
    fun bandsFor(driver: Int): Int = when (driver) {
        10 -> 27
        11, 12, 13, 14, 15, 16, 17, 18 -> 36
        else -> 0
    }

    fun driverName(id: Int) = when (id) {
        10 -> "BU32107 + ADAU1701, 27 bands"
        13 -> "AKM AK7738, 36 bands"
        16 -> "AKM AK7739, 36 bands"
        15 -> "AK7738 (NOR7870 TDM), 36 bands"
        17, 18 -> "DU561, 36 bands"
        4 -> "MCU-controlled, no DSP"
        -1 -> "unknown"
        else -> "driver #$id"
    }
}

/** "Rockford-safe": Teyes DSP settings that must stay neutral in front of the factory amp. */
data class SafeItem(val label: String, val cmd: Int, val ints: IntArray, val update: Int, val key: Int, val want: IntArray)

fun rockfordSafeItems(): List<SafeItem> {
    val l = mutableListOf(
        SafeItem("Teyes balance and fader centred", Snd.C_BALFAD, intArrayOf(8, 8), Snd.U_BALFAD, -1, intArrayOf(8, 8)),
        SafeItem("Teyes subwoofer output off", Snd.C_SUB_ON, intArrayOf(0), Snd.U_SUB_ON, -1, intArrayOf(0)),
        // NOT here (2026-12-13, user's CC3): "surround" cmd 30 -> 0 muted the output on this unit (sprd ums512,
        // BU32107 + ADAU1701), and listening position cmd 4 echoes on u8, not u4 (u4 = key beep). Both stay untouched.
        SafeItem("Reverb and SRS off", Snd.C_REVERB, intArrayOf(0), Snd.U_REVERB, -1, intArrayOf(0)),
    )
    for (k in Snd.XOVER_KEYS) l += SafeItem("Crossover ${xoName(k)} off", Snd.C_XOVER, intArrayOf(k, 0), Snd.U_XOVER, k, intArrayOf(k, 0))
    for (k in Snd.DELAY_SPK) l += SafeItem("Delay ${spkName(k)} = 0", Snd.C_DELAY, intArrayOf(k, 0), Snd.U_DELAY, k, intArrayOf(k, 0))
    // The amp only gets Teyes FRONT L/R (8701A222 has 2 inputs) and spreads them over all 11 speakers itself:
    // any FL/FR level difference in the Teyes DSP shifts the whole stage. 8 = Teyes default (0 dB, SOUND_module §3.1).
    for (k in Snd.DELAY_SPK.take(2)) l += SafeItem("Level ${spkName(k)} = 8 (0 dB)", Snd.C_SPK_LEVEL, intArrayOf(k, 8), Snd.U_SPK_LEVEL, k, intArrayOf(k, 8))
    return l
}

fun xoName(k: Int) = when (k) { 0x10010 -> "front high-pass"; 0x10020 -> "front low-pass"; 0x20010 -> "rear high-pass"; else -> "rear low-pass" }
fun spkName(k: Int) = when (k) { 0x11000 -> "FL"; 0x12000 -> "FR"; 0x21000 -> "RL"; else -> "RR" }
