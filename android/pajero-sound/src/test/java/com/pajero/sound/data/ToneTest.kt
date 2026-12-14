package com.pajero.sound.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToneTest {
    @Test fun pjbRoundTripFullRange() {
        for (raw in 0..12) assertEquals(raw, Tone.decode(Tone.encode(raw, pjb = true)))
        assertEquals(1, Tone.encode(0, true)); assertEquals(13, Tone.encode(12, true)); assertEquals(7, Tone.encode(6, true))
    }

    @Test fun stockBoxStaysInsideHuRange() {
        for (raw in -3..15) assertTrue(Tone.encode(raw, pjb = false) in 2..12)
        for (raw in 1..11) assertEquals(raw, Tone.decode(Tone.encode(raw, pjb = false)))
        assertEquals(7, Tone.encode(6, false))            // centre = HU 7
    }

    @Test fun decodeOfHuUnitsMatchesBridgeMapping() {
        // bridge.c: tone = 6 + (item - 7)  →  same as decode(item)
        for (item in 2..12) assertEquals(6 + (item - 7), Tone.decode(item))
    }

    private fun frame(base: Int): Map<Int, Int> {
        val slots = (base..base + 12).associateWith { 0 }.toMutableMap()
        slots[base + 3] = 9; slots[base + 4] = 7; slots[base + 5] = 2; slots[base + 12] = 0x80 or 5
        return slots
    }

    @Test fun stateFrameDecodesToneMs26() {
        val a = AmpState.from(frame(125), ampSlotBaseFor(2126010909L))
        assertEquals(8, a.bass); assertEquals(6, a.mid); assertEquals(1, a.treble); assertTrue(a.pjb)
    }

    @Test fun stateFrameDecodesToneMs24() {
        val a = AmpState.from(frame(121), ampSlotBaseFor(2124070519L))
        assertEquals(8, a.bass); assertEquals(6, a.mid); assertEquals(1, a.treble); assertTrue(a.pjb)
    }

    @Test fun slotBaseByVersion() {
        assertEquals(125, ampSlotBaseFor(2126010909L)); assertEquals(121, ampSlotBaseFor(2124070519L)); assertEquals(121, ampSlotBaseFor(0L))
    }
}
