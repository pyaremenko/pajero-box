package com.pajero.sound.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HiworldTest {
    @Test fun itemEncodingAndClamping() {
        assertArrayEquals(intArrayOf(0xA1, 11), Hw.encode(Hw.FADER, 11))
        assertArrayEquals(intArrayOf(0xA1, 22), Hw.encode(Hw.FADER, 99))
        assertArrayEquals(intArrayOf(0xA2, 0), Hw.encode(Hw.BALANCE, -4))
        for (i in listOf(Hw.BASS, Hw.TREBLE, Hw.MID)) {
            assertArrayEquals(intArrayOf(i, 12), Hw.encode(i, 13)); assertArrayEquals(intArrayOf(i, 0), Hw.encode(i, -1))
        }
        assertArrayEquals(intArrayOf(0xA6, 5), Hw.encode(Hw.SUB, 9))
        assertArrayEquals(intArrayOf(0xA7, 5), Hw.encode(Hw.FIELD, 6))
        assertArrayEquals(intArrayOf(0xA8, 4), Hw.encode(Hw.EQ, 5))
        assertArrayEquals(intArrayOf(0xA9, 2), Hw.encode(Hw.POS, 3))
        assertArrayEquals(intArrayOf(0xA0, 45), Hw.encode(Hw.VOL, 60))
        assertArrayEquals(intArrayOf(0xAF, 0x5A), Hw.encode(Hw.RESTORE, 0))   // only the magic value is ever sent
        assertEquals(listOf(0xA0, 0xA1, 0xA2, 0xA3, 0xA4, 0xA5, 0xA6, 0xA7, 0xA8, 0xA9, 0xAF),
            listOf(Hw.VOL, Hw.FADER, Hw.BALANCE, Hw.BASS, Hw.TREBLE, Hw.MID, Hw.SUB, Hw.FIELD, Hw.EQ, Hw.POS, Hw.RESTORE))
    }

    @Test(expected = IllegalArgumentException::class) fun unknownItemRejected() { Hw.encode(0xB0, 1) }

    @Test fun volumeMapping() {
        assertEquals(37, Hw.VOL_TABLE.size)
        assertEquals(0, Hw.ampVolume(0, 45))
        assertEquals(45, Hw.ampVolume(36, 45))
        assertEquals(16, Hw.ampVolume(7, 45))             // 1:1 from Teyes 7 (amp 16) up
        for (v in 7..36) assertEquals(v + 9, Hw.ampVolume(v, 45))
        assertEquals(45, Hw.ampVolume(36, 80))            // cap limited to 45
        assertEquals(45, Hw.ampVolume(50, 45))            // Teyes value clamped to 36
        assertEquals(0, Hw.ampVolume(-3, 45))
        assertEquals(30, Hw.ampVolume(36, 30))            // lower cap scales, top of the knob = cap
        assertEquals(19, Hw.ampVolume(19, 30))            // amp 28 * 30/45 = 18.67 -> 19
        var prev = -1
        for (v in 0..36) { val x = Hw.ampVolume(v, 30); assert(x >= prev && x in 0..30); prev = x }
    }

    @Test fun firmwareCapFromVersion() {
        assertEquals(30, Hw.firmwareCap("H1H2MT083A-PJ3-30"))
        assertEquals(45, Hw.firmwareCap(" H1H2MT083A-PJ3-45 "))
        assertEquals(20, Hw.firmwareCap("H1H2MT083A-PJ4-20"))
        assertEquals(null, Hw.firmwareCap("H1H2MT083A-250722"))   // stock
        assertEquals(null, Hw.firmwareCap(""))
        assertEquals(null, Hw.firmwareCap(null))
        assertEquals(null, Hw.firmwareCap("H1H2MT083A-PJ3-99"))   // out of range -> ignored
        // the curve never goes past the firmware cap: test build (30) with the app at 45 -> whole knob range used
        assertEquals(30, Hw.effectiveCap(45, 30))
        assertEquals(25, Hw.effectiveCap(25, 30))
        assertEquals(45, Hw.effectiveCap(45, null))
        assertEquals(30, Hw.ampVolume(36, Hw.effectiveCap(45, 30)))
        assert(Hw.ampVolume(30, Hw.effectiveCap(45, 30)) < 30)   // no dead zone above Teyes ~21 any more
    }

    @Test fun fullStateResendList() {
        val s = HwState(fader = 13, balance = 9, bass = 8, treble = 7, mid = 5, sub = 3, field = 4, eq = 2, pos = 1)
        val l = Hw.fullState(s, 20)
        assertEquals(listOf(0xA1 to 13, 0xA2 to 9, 0xA3 to 8, 0xA4 to 7, 0xA5 to 5, 0xA6 to 3, 0xA7 to 4, 0xA8 to 2, 0xA9 to 1, 0xA0 to 20), l)
        assertEquals(listOf(0xA1 to 11, 0xA2 to 11, 0xA3 to 6, 0xA4 to 6, 0xA5 to 6, 0xA6 to 4, 0xA7 to 0, 0xA8 to 0, 0xA9 to 0, 0xA0 to 45),
            Hw.fullState(HwState.STOCK, 99))
    }

    @Test fun stateWithAndPersistence() {
        val s = HwState.STOCK.with(Hw.FADER, 30).with(Hw.SUB, 2).with(Hw.VOL, 10)
        assertEquals(22, s.fader); assertEquals(2, s.sub)
        assertEquals(s, HwState.decode(s.encode()))
        assertEquals(HwState.STOCK, HwState.decode(null))
        assertEquals(HwState.STOCK, HwState.decode("1,2,3"))
        assertEquals(22, HwState.decode("99,11,6,6,6,4,0,0,0").fader)
    }

    @Test fun queueSpacing() {
        val q = SendQueue(40)
        q.offerItem(Hw.FADER, 10); q.offerItem(Hw.BALANCE, 12)
        assertEquals(Cmd(1, intArrayOf(0xA1, 10)), q.poll(1000))
        assertNull(q.poll(1000)); assertNull(q.poll(1039))
        assertEquals(Cmd(1, intArrayOf(0xA2, 12)), q.poll(1040))
        assertNull(q.poll(2000))                          // empty
    }

    @Test fun queueCoalescesLatestWinsInPlace() {
        val q = SendQueue(40)
        for (v in 0..22) q.offerItem(Hw.FADER, v)        // fast slider drag
        q.offerItem(Hw.SUB, 2)
        q.offerItem(Hw.FADER, 5)
        q.offer(SendQueue.KEY_AMP_VOL_MODE, Cmd(1015, intArrayOf(4, 0, 1)))
        q.offer(SendQueue.KEY_AMP_VOL_MODE, Cmd(1015, intArrayOf(4, 0, 1)))
        assertEquals(3, q.size)
        val out = generateSequence(0L) { it + 40 }.take(6).mapNotNull { q.poll(it) }.toList()
        assertEquals(listOf(Cmd(1, intArrayOf(0xA1, 5)), Cmd(1, intArrayOf(0xA6, 2)), Cmd(1015, intArrayOf(4, 0, 1))), out)
    }

    @Test fun queueClampsBeforeSending() {
        val q = SendQueue(40)
        q.offerItem(Hw.VOL, 99)
        assertEquals(Cmd(1, intArrayOf(0xA0, 45)), q.poll(0))
    }

    @Test fun posOnlySentWithProLogicField() {
        val s = HwState.STOCK.with(Hw.POS, 1)
        assertEquals(0, Hw.effectivePos(s.with(Hw.FIELD, 0)))
        assertEquals(1, Hw.effectivePos(s.with(Hw.FIELD, 4)))
        assertEquals(1, Hw.effectivePos(s.with(Hw.FIELD, 5)))
        assertTrue(Hw.fullState(s.with(Hw.FIELD, 1), 20).contains(Hw.POS to 0))
    }
}
