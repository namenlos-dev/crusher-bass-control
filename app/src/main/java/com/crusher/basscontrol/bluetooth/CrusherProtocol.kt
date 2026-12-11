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
    const val RACE_RFCOMM_CHANNEL: Int = 21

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

    // --- ANC / Stay-Aware (Channel 9 AT) ---
    fun cmdAncOn(): String = "AT.UIAUDIO=anc,on$CRLF"
    fun cmdStayAwareOn(): String = "AT.UIAUDIO=transparency,on$CRLF"
    fun cmdAncOff(): String = "AT.UIAUDIO=anc,off$CRLF"

    // --- Button Mapping (Channel 9 AT.UI) ---
    fun cmdQueryButton(buttonId: String): String = "AT.UI=used,headset,$buttonId$CRLF"
    fun cmdSetButton(buttonId: String, actionId: String): String = "AT.UI=set,headset,$buttonId,$actionId$CRLF"

    fun parseButtonMappingLine(line: String): Pair<String, String>? {
        val trimmed = line.trim()
        val prefix = ".UI:used,headset,"
        if (!trimmed.startsWith(prefix, ignoreCase = true)) return null
        val rest = trimmed.substring(prefix.length)
        val parts = rest.split(",")
        val btn = parts.getOrNull(0)?.trim().orEmpty()
        if (btn.isEmpty()) return null
        val act = parts.getOrNull(1)?.trim().orEmpty().ifEmpty { "device.no_action" }
        return btn to act
    }

    // --- Airoha AB1568 RACE Binary Packets (Channel 21) ---
    fun raceQueryEqPreset(): ByteArray = byteArrayOf(0x05, 0x5A, 0x04, 0x00, 0x01, 0x09, 0x00, 0x00)

    fun raceSetEqPreset(presetIndex: Int): ByteArray = byteArrayOf(
        0x05, 0x5A, 0x05, 0x00, 0x00, 0x09, 0x00, 0x00,
        presetIndex.coerceIn(1, 4).toByte()
    )

    fun parseRaceEqPresetIndex(packet: ByteArray): Int? {
        // Response: 05 5B 07 00 01 09 00 00 00 <idx> <status>
        if (packet.size >= 10 &&
            packet[0] == 0x05.toByte() &&
            packet[1] == 0x5B.toByte() &&
            packet[4] == 0x01.toByte() &&
            packet[5] == 0x09.toByte()
        ) {
            return packet[9].toInt() and 0xFF
        }
        return null
    }

    fun raceQueryMultipoint(): ByteArray = byteArrayOf(0x05, 0x5A, 0x04, 0x00, 0x83.toByte(), 0x2C, 0x10, 0x00)

    fun raceSetMultipoint(enabled: Boolean): ByteArray = byteArrayOf(
        0x05, 0x5A, 0x05, 0x00, 0x82.toByte(), 0x2C, 0x10, 0x00,
        if (enabled) 0x01 else 0x00
    )

    fun parseRaceMultipointEnabled(packet: ByteArray): Boolean? {
        // Response: 05 5B 06 00 83 2C 00 10 00 <00|01>
        if (packet.size >= 10 &&
            packet[0] == 0x05.toByte() &&
            packet[1] == 0x5B.toByte() &&
            packet[4] == 0x83.toByte() &&
            packet[5] == 0x2C.toByte()
        ) {
            return (packet[9].toInt() and 0xFF) != 0
        }
        return null
    }

    fun raceSelectAncFilter(isStayAware: Boolean): ByteArray = byteArrayOf(
        0x05, 0x5A, 0x06, 0x00, 0x06, 0x0E, 0x00, 0x0A,
        if (isStayAware) 0x09 else 0x01, 0x00
    )

    /**
     * Sets ANC or Stay-Aware gain in dB (-20.0 dB .. 0.0 dB), encoded as signed int16 LE (dB * 100).
     */
    fun raceSetAncGainDb(gainDb: Float): ByteArray {
        val scaled = (gainDb.coerceIn(-20f, 0f) * 100f).toInt().coerceIn(-2000, 0)
        val lo = (scaled and 0xFF).toByte()
        val hi = ((scaled shr 8) and 0xFF).toByte()
        return byteArrayOf(0x05, 0x5A, 0x06, 0x00, 0x06, 0x0E, 0x00, 0x0F, lo, hi)
    }

    /** Maps a 0..100 UI level percentage onto -20.0 dB .. 0.0 dB. */
    fun levelPercentToAncGainDb(percent: Int): Float {
        val p = percent.coerceIn(0, 100)
        return -20f + (p / 100f) * 20f
    }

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

enum class AncMode(val label: String) {
    ANC("ANC"),
    STAY_AWARE("Stay-Aware"),
    OFF("Off")
}

enum class DeviceEqPreset(val raceIndex: Int, val label: String) {
    MUSIC(1, "Music"),
    BASS_BOOST(2, "Bass Boost"),
    PODCAST(3, "Podcast"),
    CUSTOM(4, "Custom");

    companion object {
        fun fromRaceIndex(idx: Int): DeviceEqPreset? = entries.firstOrNull { it.raceIndex == idx }
    }
}

enum class HeadsetButton(val protocolId: String, val label: String) {
    UPPER_CLICK("upper.click", "Vol+ 1×"),
    UPPER_CLICK2("upper.click2", "Vol+ 2×"),
    UPPER_CLICK3("upper.click3", "Vol+ 3×"),
    UPPER_HOLD("upper.hold_up", "Vol+ Hold"),
    CENTR_CLICK2("centr.click2", "Mid 2×"),
    CENTR_CLICK3("centr.click3", "Mid 3×"),
    CENTR_HOLD("centr.hold_up", "Mid Hold"),
    LOWER_CLICK("lower.click", "Vol- 1×"),
    LOWER_CLICK2("lower.click2", "Vol- 2×"),
    LOWER_CLICK3("lower.click3", "Vol- 3×"),
    LOWER_HOLD("lower.hold_up", "Vol- Hold"),
    ROTOR_CLICK2("rotor.click2", "Wheel 2×")
}

enum class HeadsetButtonAction(val protocolId: String, val label: String) {
    VOLUME_UP("volume.up", "Volume +"),
    VOLUME_DOWN("volume.down", "Volume -"),
    PLAY_PAUSE("media.play_pause", "Play / Pause"),
    NEXT_TRACK("media.next", "Next Track"),
    PREV_TRACK("media.prev", "Prev Track"),
    SPOTIFY_TAP("spotify.onetouch", "Spotify Tap"),
    ASSISTANT("assistant.toggle", "Voice Assistant"),
    TAKE_PHOTO("remote.hid_volume_down", "Take Photo"),
    NO_ACTION("device.no_action", "Disabled");

    companion object {
        fun fromProtocolId(id: String): HeadsetButtonAction =
            entries.firstOrNull { it.protocolId.equals(id, ignoreCase = true) } ?: NO_ACTION
    }
}

data class HeadsetSettingsState(
    val ancMode: AncMode = AncMode.ANC,
    val ancLevelPercent: Int = 100,
    val stayAwareLevelPercent: Int = 100,
    val deviceEqPreset: DeviceEqPreset = DeviceEqPreset.MUSIC,
    val multipointEnabled: Boolean? = null,
    val buttonMappings: Map<HeadsetButton, HeadsetButtonAction> = emptyMap(),
    val isRaceConnected: Boolean = false
)
