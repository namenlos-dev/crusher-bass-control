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
        // Too soon (< 50 ms)
        assertFalse(
            CrusherProtocol.shouldSendLevel(
                newLevel = 50,
                lastSentLevel = 10,
                nowMs = 1_040L,
                lastSentTimeMs = 1_000L
            )
        )

        // Delta too small (< 3)
        assertFalse(
            CrusherProtocol.shouldSendLevel(
                newLevel = 52,
                lastSentLevel = 50,
                nowMs = 1_100L,
                lastSentTimeMs = 1_000L
            )
        )

        // Delta >= 3 and interval >= 50 ms -> send
        assertTrue(
            CrusherProtocol.shouldSendLevel(
                newLevel = 53,
                lastSentLevel = 50,
                nowMs = 1_050L,
                lastSentTimeMs = 1_000L
            )
        )

        // Zero level always sent if previous level was non-zero (even if delta < 3)
        assertTrue(
            CrusherProtocol.shouldSendLevel(
                newLevel = 0,
                lastSentLevel = 2,
                nowMs = 1_060L,
                lastSentTimeMs = 1_000L
            )
        )

        // Duplicate zero level suppressed
        assertFalse(
            CrusherProtocol.shouldSendLevel(
                newLevel = 0,
                lastSentLevel = 0,
                nowMs = 1_060L,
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
}
