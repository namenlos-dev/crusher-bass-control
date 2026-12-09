package com.crusher.basscontrol.bluetooth

import java.util.UUID
import kotlin.math.abs

/**
 * Protocol constants, AT command builders, and rate-limiting rules for the
 * Skullcandy Crusher ANC 2 Bluetooth SPP interface.
 */
object CrusherProtocol {
    val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    const val RFCOMM_CHANNEL: Int = 9
    const val VOICE_RFCOMM_CHANNEL: Int = 11

    // Channel 11 streams 8 x 40-byte raw Opus frames (TOC 0xB8: CELT WB 16 kHz Mono 20 ms)
    const val OPUS_FRAME_SIZE: Int = 40
    const val OPUS_TOC_BYTE: Byte = 0xB8.toByte()

    const val TARGET_DEVICE_NAME: String = "Crusher ANC 2"
    const val TARGET_MAC_PREFIX: String = "30:E1:AA"

    const val MIN_PACKET_INTERVAL_MS: Long = 50L
    const val MIN_LEVEL_DELTA: Int = 3
    const val ACK_TIMEOUT_MS: Long = 120L

    const val CRLF: String = "\r\n"
    const val ACK_TOKEN: String = "OK"

    fun cmdEnableCrusher(): String = "AT.CRUSHER=on$CRLF"
    fun cmdQueryCrusher(): String = "AT.CRUSHER?$CRLF"
    fun cmdSetLevel(level: Int): String = "AT.CRUSHER=level,${level.coerceIn(0, 100)}$CRLF"
    fun cmdZeroLevel(): String = cmdSetLevel(0)

    fun cmdVoiceEnable(): String = "AT.UIVOICE=enable$CRLF"
    fun cmdVoiceStartSpp(): String = "AT.UIVOICE=start,spp$CRLF"
    fun cmdVoiceStopSpp(): String = "AT.UIVOICE=stop,spp$CRLF"
    fun cmdVoiceDisable(): String = "AT.UIVOICE=disable$CRLF"

    private val levelFractionRegex = Regex("""level:\s*(\d+)\s*/\s*(\d+)""", RegexOption.IGNORE_CASE)
    private val levelPlainRegex = Regex("""level:\s*(\d+)""", RegexOption.IGNORE_CASE)

    /**
     * Parses a headset ".CRUSHER:" level line (e.g. "level: 7/10", "level: 65/100", or "level: 65")
     * into a normalized 0..100 integer percentage, or null if the line is not a level report.
     */
    fun parseCrusherLevelPercent(line: String): Int? {
        val fracMatch = levelFractionRegex.find(line)
        if (fracMatch != null) {
            val num = fracMatch.groupValues[1].toIntOrNull() ?: return null
            val den = fracMatch.groupValues[2].toIntOrNull()?.coerceAtLeast(1) ?: return null
            return ((num * 100f) / den).toInt().coerceIn(0, 100)
        }
        val plainMatch = levelPlainRegex.find(line)
        if (plainMatch != null) {
            return plainMatch.groupValues[1].toIntOrNull()?.coerceIn(0, 100)
        }
        return null
    }

    fun matchesTargetDevice(name: String?, address: String?): Boolean {
        val nameMatch = name?.contains(TARGET_DEVICE_NAME, ignoreCase = true) == true
        val macMatch = address?.uppercase()?.startsWith(TARGET_MAC_PREFIX) == true
        return nameMatch || macMatch
    }

    /**
     * Determines whether a new haptic level should be transmitted given the last sent level
     * and the elapsed time since the previous packet.
     */
    fun shouldSendLevel(
        newLevel: Int,
        lastSentLevel: Int,
        nowMs: Long,
        lastSentTimeMs: Long,
        force: Boolean = false
    ): Boolean {
        val clamped = newLevel.coerceIn(0, 100)
        if (force) return true

        val elapsed = nowMs - lastSentTimeMs
        if (elapsed < MIN_PACKET_INTERVAL_MS) return false

        if (clamped == 0) {
            return lastSentLevel != 0
        }
        return abs(clamped - lastSentLevel) >= MIN_LEVEL_DELTA
    }
}

sealed interface BluetoothConnectionState {
    data object Disconnected : BluetoothConnectionState
    data class Connecting(val deviceName: String) : BluetoothConnectionState
    data class Connected(val deviceName: String, val macAddress: String) : BluetoothConnectionState
    data class Error(val message: String) : BluetoothConnectionState
}
