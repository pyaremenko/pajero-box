package com.pajero.sound.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StereoTest {
    @Test fun directions() {
        assertEquals(-4, Stereo.teyesBalance(4).value)            // driver preset (4,4) = left
        assertEquals(1, Stereo.teyesLevel(7, 8).value)             // FR louder -> right
        assertEquals(3, Stereo.teyesDelay(3, 0).value)             // FL later -> right
        assertEquals(10, Stereo.ampBalance("amp", 1).value)        // amp balance 1 = right 10
        assertEquals(-2, Stereo.ampBalance("amp", 13).value)       // "Driver" button 13 = left 2
        assertNull(Stereo.teyesLevel(null, 8).value)
    }

    @Test fun verdict() {
        val ok = listOf(Stereo.teyesBalance(8), Stereo.teyesLevel(8, 8), Stereo.teyesDelay(0, 0), Stereo.ampBalance("Amp", 11))
        assertEquals("Nothing in the chain shifts left/right.", Stereo.verdict(ok))
        assertEquals(0f, Stereo.net(ok))
        val bad = listOf(Stereo.teyesBalance(8), Stereo.teyesLevel(6, 8), Stereo.ampBalance("Amp balance", 13))
        assertEquals("To the RIGHT: Teyes level FL / FR · To the LEFT: Amp balance", Stereo.verdict(bad))
        assertTrue(Stereo.verdict(listOf(Stereo.teyesBalance(null))).contains("unknown"))
        assertEquals("R 10", Stereo.side(10)); assertEquals("L 2", Stereo.side(-2)); assertEquals("centre", Stereo.side(0))
    }
}
