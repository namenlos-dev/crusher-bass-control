package com.crusher.basscontrol.bluetooth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrusherProtocolTest {

    @Test
    fun commandFormatting_matchesAtSpecification() {
        assertEquals("AT.CRUSHER=on\r\n", CrusherProtocol.cmdEnableCrusher())
        assertEquals("AT.CRUSHER?\r\n", CrusherProtocol.cmdQueryCrusher())
        assertEquals("AT.CRUSHER=level,42\r\n", CrusherProtocol.cmdSetLevel(42))
        assertEquals("AT.CRUSHER=level,0\r\n", CrusherProtocol.cmdZeroLevel())
        assertEquals("AT.CRUSHER=level,100\r\n", CrusherProtocol.cmdSetLevel(150))
        assertEquals("AT.CRUSHER=level,0\r\n", CrusherProtocol.cmdSetLevel(-10))
    }

    @Test
    fun matchesTargetDevice_byNameOrMacPrefix() {
        assertTrue(CrusherProtocol.matchesTargetDevice("Crusher ANC 2", "AA:BB:CC:DD:EE:FF"))
        assertTrue(CrusherProtocol.matchesTargetDevice("My Headphones", "30:E1:AA:12:34:56"))
        assertTrue(CrusherProtocol.matchesTargetDevice("Skullcandy Crusher ANC 2", "30:e1:aa:00:11:22"))
        assertFalse(CrusherProtocol.matchesTargetDevice("Other BT Speaker", "11:22:33:44:55:66"))
    }

    @Test
    fun shouldSendLevel_enforcesRateLimitAndDeltaRules() {
        // Too soon (< 75 ms)
        assertFalse(
            CrusherProtocol.shouldSendLevel(
                newLevel = 50,
                lastSentLevel = 10,
                nowMs = 1_060L,
                lastSentTimeMs = 1_000L
            )
        )

        // Delta too small (< 4)
        assertFalse(
            CrusherProtocol.shouldSendLevel(
                newLevel = 53,
                lastSentLevel = 50,
                nowMs = 1_100L,
                lastSentTimeMs = 1_000L
            )
        )

        // Delta >= 4 and interval >= 75 ms -> send
        assertTrue(
            CrusherProtocol.shouldSendLevel(
                newLevel = 54,
                lastSentLevel = 50,
                nowMs = 1_075L,
                lastSentTimeMs = 1_000L
            )
        )

        // Zero level always sent if previous level was non-zero (even if delta < 4)
        assertTrue(
            CrusherProtocol.shouldSendLevel(
                newLevel = 0,
                lastSentLevel = 2,
                nowMs = 1_080L,
                lastSentTimeMs = 1_000L
            )
        )

        // Duplicate zero level suppressed
        assertFalse(
            CrusherProtocol.shouldSendLevel(
                newLevel = 0,
                lastSentLevel = 0,
                nowMs = 1_080L,
                lastSentTimeMs = 1_000L
            )
        )
    }

    @Test
    fun parseCrusherLevelPercent_parsesFractionAndPlainFormats() {
        assertEquals(100, CrusherProtocol.parseCrusherLevelPercent("level: 10/10"))
        assertEquals(60, CrusherProtocol.parseCrusherLevelPercent("level: 6/10"))
        assertEquals(0, CrusherProtocol.parseCrusherLevelPercent("level: 0/10"))
        assertEquals(56, CrusherProtocol.parseCrusherLevelPercent("level: 56/100"))
        assertEquals(42, CrusherProtocol.parseCrusherLevelPercent("level: 42"))
        assertEquals(null, CrusherProtocol.parseCrusherLevelPercent("OK"))
    }

    @Test
    fun headsetSettings_atAndRacePacketsMatchCapturedProtocol() {
        assertEquals("AT.UIAUDIO=anc,on\r\n", CrusherProtocol.cmdAncOn())
        assertEquals("AT.UIAUDIO=transparency,on\r\n", CrusherProtocol.cmdStayAwareOn())
        assertEquals("AT.UIAUDIO=anc,off\r\n", CrusherProtocol.cmdAncOff())
        assertEquals("AT.UI=set,headset,upper.click2,media.play_pause\r\n", CrusherProtocol.cmdSetButton("upper.click2", "media.play_pause"))
        assertEquals("upper.click" to "volume.up", CrusherProtocol.parseButtonMappingLine(".UI:used,headset,upper.click,volume.up"))

        val hex = { b: ByteArray -> b.joinToString("") { "%02X".format(it) } }
        assertEquals("055A05000009000002", hex(CrusherProtocol.raceSetEqPreset(2)))
        assertEquals(3, CrusherProtocol.parseRaceEqPresetIndex(byteArrayOf(0x05, 0x5B, 0x07, 0x00, 0x01, 0x09, 0x00, 0x00, 0x00, 0x03, 0x08)))
        assertEquals("055A0500822C100000", hex(CrusherProtocol.raceSetMultipoint(false)))
        assertEquals("055A0500822C100001", hex(CrusherProtocol.raceSetMultipoint(true)))
        assertEquals(true, CrusherProtocol.parseRaceMultipointEnabled(byteArrayOf(0x05, 0x5B, 0x06, 0x00, 0x83.toByte(), 0x2C, 0x00, 0x10, 0x00, 0x01)))
        assertEquals("055A0600060E000A0100", hex(CrusherProtocol.raceSelectAncFilter(false)))
        assertEquals("055A0600060E000A0900", hex(CrusherProtocol.raceSelectAncFilter(true)))
        assertEquals("055A0600060E000F30F8", hex(CrusherProtocol.raceSetAncGainDb(-20f)))
        assertEquals("055A0600060E000F0000", hex(CrusherProtocol.raceSetAncGainDb(0f)))
        assertEquals("055A0300D60C00", hex(CrusherProtocol.raceQueryBattery()))
        assertEquals(
            71,
            CrusherProtocol.parseRaceBatteryPercent(
                byteArrayOf(
                    0x05, 0x5B, 0x03, 0x00, 0xD6.toByte(), 0x0C, 0x00,
                    0x05, 0x5D, 0x05, 0x00, 0xD6.toByte(), 0x0C, 0x00, 0x00, 0x47
                )
            )
        )
    }
}
