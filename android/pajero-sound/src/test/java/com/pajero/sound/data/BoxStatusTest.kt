package com.pajero.sound.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoxStatusTest {
    private fun frame(cmd: Int, d: IntArray): IntArray {
        val body = intArrayOf(d.size, cmd) + d
        return intArrayOf(0x5A, 0xA5) + body + intArrayOf((body.sum() - 1) and 0xFF)
    }

    private val sample = intArrayOf(1, 0x27, 22, 0x0D, 0x09, 0, 40, 0, 0, 0, 0x15, 3)

    @Test fun parsesStatus() {
        val s = BoxStatus.parse(sample)!!
        assertTrue(s.alive && s.stateValid && s.loadedFromFlash && s.active)
        assertEquals(false, s.savePending); assertEquals(false, s.flashError)
        assertEquals(listOf(22, 0x0D, 0x09, 0), listOf(s.vol, s.fader, s.balance, s.source))
        assertEquals(40, s.ok)
        assertEquals(Ack.OK, s.tone); assertEquals(Ack.OK, s.volume); assertEquals(Ack.OK, s.query)
        assertEquals(3, s.saves)
        val r = BoxStatus.parse(sample.copyOf().also { it[10] = 0x02; it[9] = 0x23; it[7] = 5 })!!
        assertEquals(Ack.REJECTED, r.tone); assertEquals(0x23, r.lastRejectedHeader); assertEquals(5, r.rejected)
        assertNull(BoxStatus.parse(IntArray(5)))
    }

    @Test fun streamReassembles() {
        val st = frame(0x7A, sample)
        val ver = frame(0xF0, "H1H2MT083A-PJ4-45".map { it.code }.toIntArray())
        val all = ver + intArrayOf(0x00, 0x13) + st + frame(0x26, intArrayOf(0, 0))
        // the same bytes in every possible 2-way split, and one byte at a time
        for (cut in 1 until all.size) {
            val s = HiworldStream()
            val f = s.feed(all.copyOfRange(0, cut)) + s.feed(all.copyOfRange(cut, all.size))
            assertEquals("cut $cut", listOf(0xF0, 0x7A, 0x26), f.map { it.cmd })
        }
        val s = HiworldStream()
        val f = all.flatMap { s.feed(intArrayOf(it)) }
        assertEquals(listOf(0xF0, 0x7A, 0x26), f.map { it.cmd })
        assertEquals(sample.toList(), f[1].data.toList())
        // the format the box actually sends, checked against the firmware's checksum rule
        assertEquals((12 + 0x7A + sample.sum() - 1) and 0xFF, st.last())
    }

    @Test fun badChecksumSkipped() {
        val st = frame(0x7A, sample).also { it[it.size - 1] = it.last() xor 1 }
        val s = HiworldStream()
        assertEquals(0, s.feed(st).size)
        assertEquals(listOf(0x7A), s.feed(frame(0x7A, sample)).map { it.cmd })
    }

    @Test fun v2StoredAndAdopt() {
        val v2 = sample.copyOf().also { it[0] = 2 } + intArrayOf(30, 13, 9, 7, 5, 6, 3, 1, 2, 0, 0xFE, 0x01)
        val s = BoxStatus.parse(v2)!!
        assertTrue(s.hasStored)
        assertEquals(listOf(30, 13, 9, 7, 5, 6, 3, 1, 2, 0), s.stored!!.toList())
        val a = BoxStatus.adopt(HwState.STOCK.with(Hw.POS, 2), s.stored!!, s.storedMask)
        assertEquals(HwState(fader = 13, balance = 9, bass = 7, treble = 5, mid = 6, sub = 3, field = 1, eq = 2, pos = 2), a)
        // PL II stored: position is taken too; an item the user just touched keeps the app value
        val pl = s.stored!!.copyOf().also { it[7] = 4; it[9] = 1 }
        val b = BoxStatus.adopt(HwState.STOCK.with(Hw.BASS, 11), pl, 0x3FE, skip = setOf(Hw.BASS))
        assertEquals(11, b.bass); assertEquals(4, b.field); assertEquals(1, b.pos)
        // v1 (PJ4) and an empty box carry nothing to take over
        assertEquals(false, BoxStatus.parse(sample)!!.hasStored)
        assertEquals(false, BoxStatus.parse(v2.copyOf().also { it[22] = 1; it[23] = 0 })!!.hasStored)   // only A0
    }
}
