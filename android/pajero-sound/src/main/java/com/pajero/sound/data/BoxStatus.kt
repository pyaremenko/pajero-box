package com.pajero.sound.data

/**
 * Read-back from the patched Hiworld MT08 box, firmware PJ4+ (fw/hiworld_mt08_patch, README "v4").
 *
 * Once a second the box sends the head unit `5A A5 0C 7A d0..d11 CS` (Hiworld CS = sum(LEN..DATA) - 1). com.syu.ms
 * ignores command 0x7A (the HIWORLD handler j0.dk parses only E0 F0 11 12 18 1A 1F 20..27 21 22 31 32 34 36 41 48 50
 * 5E 61 74), but the canbox RX tap (CANBUS 1019) hands every raw UART chunk to us.
 *
 * Pure Kotlin, unit-tested.
 */
enum class Ack { UNKNOWN, OK, REJECTED, NOT_INIT }

data class BoxStatus(
    val version: Int,
    val alive: Boolean, val stateValid: Boolean, val loadedFromFlash: Boolean, val savePending: Boolean,
    val flashError: Boolean, val active: Boolean,
    /** What the amplifier itself reports (reply to the state query 28 00): volume 0..45, fader / balance 0..22. */
    val vol: Int, val fader: Int, val balance: Int, val source: Int,
    /** Reply counters since the box booted (mod 256). */
    val ok: Int, val rejected: Int, val notInit: Int, val lastRejectedHeader: Int,
    val tone: Ack, val volume: Ack, val query: Ack,
    val saves: Int,
    /** v2 (PJ5+): the settings the box keeps for items A0..A9 (index 0..9) and which of them are set; null = v1. */
    val stored: IntArray? = null, val storedMask: Int = 0,
) {
    /** The box holds settings it can give back to the app (A1..A9; A0 volume follows the Teyes knob). */
    val hasStored: Boolean get() = stored != null && storedMask and 0x3FE != 0

    companion object {
        const val CMD = 0x7A
        const val LEN = 12          // v1 payload; v2 = 24

        /**
         * App state after taking the box's stored values (the box is the master copy). Items the user changed while
         * the app was waiting for the box ([skip]) keep the app value. Listening position is only taken when a
         * Pro Logic II field is stored: otherwise the box holds 0 (what the app sends then), not the user's choice.
         */
        fun adopt(state: HwState, stored: IntArray, mask: Int, skip: Set<Int> = emptySet()): HwState {
            var s = state
            for (i in 1..9) {
                val item = Hw.VOL + i
                if (mask and (1 shl i) == 0 || item in skip) continue
                if (item == Hw.POS && (stored[Hw.FIELD - Hw.VOL] < 4 || mask and (1 shl (Hw.FIELD - Hw.VOL)) == 0)) continue
                s = s.with(item, stored[i])
            }
            return s
        }

        fun parse(d: IntArray): BoxStatus? {
            if (d.size < LEN || d[0] < 1) return null
            fun b(i: Int) = d[i] and 0xFF
            fun ack(v: Int) = Ack.entries[v and 3]
            val f = b(1)
            return BoxStatus(
                version = b(0),
                alive = f and 1 != 0, stateValid = f and 2 != 0, loadedFromFlash = f and 4 != 0,
                savePending = f and 8 != 0, flashError = f and 16 != 0, active = f and 32 != 0,
                vol = b(2), fader = b(3), balance = b(4), source = b(5),
                ok = b(6), rejected = b(7), notInit = b(8), lastRejectedHeader = b(9),
                tone = ack(b(10)), volume = ack(b(10) shr 2), query = ack(b(10) shr 4),
                saves = b(11),
                stored = if (b(0) >= 2 && d.size >= 24) IntArray(10) { b(12 + it) } else null,
                storedMask = if (b(0) >= 2 && d.size >= 24) b(22) or (b(23) shl 8) else 0,
            )
        }
    }
}

/** Reassembles Hiworld box -> HU frames `5A A5 LEN CMD DATA CS` from raw UART chunks (any split, garbage between). */
class HiworldStream {
    data class Frame(val cmd: Int, val data: IntArray)

    private val buf = ArrayList<Int>()

    fun feed(chunk: IntArray): List<Frame> {
        for (x in chunk) buf += x and 0xFF
        val out = ArrayList<Frame>()
        while (true) {
            val i = (0 until buf.size - 1).firstOrNull { buf[it] == 0x5A && buf[it + 1] == 0xA5 }
            if (i == null) { if (buf.size > 1) buf.subList(0, buf.size - 1).clear(); break }
            if (i > 0) buf.subList(0, i).clear()
            if (buf.size < 4) break
            val len = buf[2]
            val total = len + 5
            if (buf.size < total) break
            val cs = (buf.subList(2, 4 + len).sum() - 1) and 0xFF
            if (cs == buf[total - 1]) {
                out += Frame(buf[3], buf.subList(4, 4 + len).toIntArray())
                buf.subList(0, total).clear()
            } else buf.subList(0, 2).clear()   // bad checksum: resync after this sync word
        }
        if (buf.size > 512) buf.clear()
        return out
    }
}
