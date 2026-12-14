package com.pajero.sound.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class TrafficLogTest {
    private val utc = TimeZone.getTimeZone("UTC")
    // 2026-12-13 09:05:07.042 UTC
    private val t0 = 1_797_152_707_042L

    @Test fun timeFormat() {
        assertEquals("09:05:07.042", LogFormat.time(t0, utc))
        assertEquals("00:00:00.000", LogFormat.time(0, utc))
        assertEquals("11:05:07.042", LogFormat.time(t0, TimeZone.getTimeZone("GMT+02:00")))
        assertEquals("23:59:59.999", LogFormat.time(-1, utc))
    }

    @Test fun ipcLines() {
        val t = "09:05:07.042"
        assertEquals("$t >> CANBUS cmd 2 [161,5] [] []", LogFormat.ipc(t, LogFormat.OUT, 7, "cmd", 2, intArrayOf(161, 5), null, null))
        assertEquals("$t << SOUND upd 2 [12] [1.5] [\"a\\\"b\",null]",
            LogFormat.ipc(t, LogFormat.IN, 4, "upd", 2, intArrayOf(12), floatArrayOf(1.5f), arrayOf("a\"b", null)))
        assertEquals("$t << CAN_UP upd 100 [] [] []", LogFormat.ipc(t, LogFormat.IN, 14, "upd", 100, IntArray(0), null, emptyArray()))
        assertEquals("$t >> M9 register 1000", LogFormat.ipcBare(t, LogFormat.OUT, 9, "register", 1000))
        assertEquals("$t -- MS line1\n    line2", LogFormat.internal(t, "MS", "line1\nline2"))
        assertEquals("$t << LOGCAT x", LogFormat.logcat(t, "x"))
    }

    @Test fun hexAndUart() {
        val b = byteArrayOf(0x2E, 0x84.toByte(), 0x02, 0x07, 0x03, 0x6D)
        assertEquals("2E 84 02 07 03 6D", LogFormat.hex(b))
        assertEquals("84 02", LogFormat.hex(b, 1, 2))
        assertEquals("", LogFormat.hex(null))
        assertEquals("t >>U UART 2E 84 02 07 03 6D", LogFormat.uart("t", false, b))
        assertEquals("t <<U UART FF  ; ack", LogFormat.uart("t", true, byteArrayOf(-1), note = "ack"))
    }

    @Test fun quoteEscapes() {
        assertEquals("\"a\\nb\\t\\\\\\u0001\"", LogFormat.quote("a\nb\t\\\u0001"))
    }

    @Test fun fileNames() {
        assertEquals("pajero-20261213-090507.log", LogRotation.fileName(t0, utc))
        assertEquals("pajero-20261213-090507-2.log", LogRotation.fileName(t0, utc, 2))
        assertEquals("20261213", LogRotation.dayKey(t0, utc))
        assertTrue(LogRotation.isLog("pajero-20261213-090507.log"))
        assertFalse(LogRotation.isLog("pajero-logs.zip"))
    }

    @Test fun rollOnDayOrSize() {
        assertFalse(LogRotation.needsRoll(100, "20261213", "20261213", 1000))
        assertTrue(LogRotation.needsRoll(1000, "20261213", "20261213", 1000))
        assertTrue(LogRotation.needsRoll(0, "20261213", "20261214", 1000))
    }

    private fun f(i: Int, size: Long) = LogRotation.F("pajero-202612%02d-000000.log".format(i), size)

    @Test fun rotationKeepsNewestByCount() {
        val files = (1..13).map { f(it, 10) } + LogRotation.F("notes.txt", 999)
        val del = LogRotation.toDelete(files, f(13, 10).name, maxFiles = 10, maxBytes = 1_000_000)
        assertEquals((1..3).map { f(it, 0).name }, del.sorted())
    }

    @Test fun rotationKeepsTotalSize() {
        // newest first: 13 (current, 8) + 12 (5) = 13 <= 15; 11 (5) would make 18 -> deleted, older ones too
        val files = listOf(f(10, 1), f(11, 5), f(12, 5), f(13, 8))
        val del = LogRotation.toDelete(files, f(13, 0).name, maxFiles = 10, maxBytes = 15)
        assertEquals(listOf(f(11, 0).name, f(10, 0).name), del)
    }

    @Test fun rotationNeverDeletesCurrent() {
        val files = listOf(f(1, 100), f(2, 100))
        val del = LogRotation.toDelete(files, f(1, 0).name, maxFiles = 1, maxBytes = 10)
        assertEquals(listOf(f(2, 0).name), del)
    }

    @Test fun logcatFilter() {
        val ms = "12-13 10:15:00.123  1234  1250 I MockSyuMs: module 7 cmd(2, [161, 5])"
        val other = "12-13 10:15:00.124  4321  4321 D Foo     : hello"
        val tracked = "12-13 10:15:00.125  5555  5560 W ToolkitService: cmd module=7 code=2"
        val own = "12-13 10:15:00.126   777   777 W PajeroSound: canbus thing"
        val start = "12-13 10:15:00.127   600   650 I ActivityManager: Start proc 2468:com.syu.canbus/u0a52 for service"
        assertEquals(LogcatFilter.Line(1234, 1250, 'I', "MockSyuMs", "module 7 cmd(2, [161, 5])"), LogcatFilter.parse(ms))
        assertEquals("Foo", LogcatFilter.parse(other)?.tag)
        assertNull(LogcatFilter.parse("--------- beginning of main"))
        assertTrue(LogcatFilter.keep(ms, emptySet(), 777))
        assertFalse(LogcatFilter.keep(other, emptySet(), 777))
        assertFalse(LogcatFilter.keep(tracked, emptySet(), 777))
        assertTrue(LogcatFilter.keep(tracked, setOf(5555), 777))
        assertFalse(LogcatFilter.keep(own, setOf(777), 777))
        assertEquals(2468, LogcatFilter.startedPid(start))
        assertTrue(LogcatFilter.keep(start, emptySet(), 777))
    }

    @Test fun uartWithMono() {
        assertEquals("12.000000345", LogFormat.mono(12_000_000_345L))
        assertEquals("t <<U UART 17 0D  ; mono=0.000001000 upd 1019", LogFormat.uart("t", true, byteArrayOf(0x17, 0x0D), note = "upd 1019", monoNs = 1000))
    }

    @Test fun canboxRxKinds() {
        assertEquals(CanboxRx.Kind.EMPTY, CanboxRx.kind(null))
        assertEquals(CanboxRx.Kind.FRAME, CanboxRx.kind(intArrayOf(0x17, 0x02, 1, 2)))
        assertEquals(CanboxRx.Kind.RAW_HIWORLD, CanboxRx.kind(intArrayOf(0x5A, 0xA5, 0x02)))
        assertEquals(CanboxRx.Kind.FRAME, CanboxRx.kind(intArrayOf(0x5A, 0x01)))   // 0x5A command, not a sync
        assertEquals(CanboxRx.Kind.RAW_XP, CanboxRx.kind(intArrayOf(0x2E, 0x84)))
        assertEquals(CanboxRx.Kind.RAW_CONT, CanboxRx.kind(intArrayOf(7, 3, 0x6F), rawMode = true))
        assertEquals("upd 1019: frame cmd 0x1B len 2", CanboxRx.describe(1019, intArrayOf(0x1B, 2, 0xA1, 5)))
        assertEquals("upd 1019: frame cmd 0x17 len 13 (payload 2, mismatch)", CanboxRx.describe(1019, intArrayOf(0x17, 13, 0, 0)))
        assertEquals("upd 1024: raw chunk (2E, XP)", CanboxRx.describe(1024, intArrayOf(0x2E)))
        assertEquals("FF 01", LogFormat.hex(CanboxRx.bytes(intArrayOf(255, 1))))
    }

    @Test fun xpAmpFrameChecksum() {
        // CS = (0x84 + 0x02 + 0x07 + 0x03) ^ 0xFF = 0x90 ^ 0xFF = 0x6F
        assertEquals("2E 84 02 07 03 6F", LogFormat.hex(CanboxRx.xpAmpFrame(7, 3)))
    }

    @Test fun mcuLogcatLines() {
        val mcu = "12-13 10:15:00.123  1234  1250 E MCU     : MCU  Data : 2E 17 0D 01 ff"
        assertTrue(LogcatFilter.keep(mcu, emptySet(), 777))
        assertEquals("2E 17 0D 01 FF", LogFormat.hex(LogcatFilter.mcuData(mcu)))
        assertNull(LogcatFilter.mcuData("12-13 10:15:00.123  1234  1250 I MockSyuMs: Data : 01"))
    }
}
