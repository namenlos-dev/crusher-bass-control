package com.crusher.basscontrol.bluetooth

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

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

    const val MIN_PACKET_INTERVAL_MS: Long = 75L
    const val MIN_LEVEL_DELTA: Int = 4
    const val ACK_TIMEOUT_MS: Long = 120L

    const val CRLF: String = "\r\n"
    const val ACK_TOKEN: String = "OK"

    fun cmdEnableCrusher(): String = "AT.CRUSHER=on$CRLF"
    fun cmdDisableCrusher(): String = "AT.CRUSHER=off$CRLF"
    fun cmdQueryCrusher(): String = "AT.CRUSHER?$CRLF"
    fun cmdQueryDevInfo(): String = "AT.DEVINFO?$CRLF"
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

    /** Airoha RACE_GET_BATTERY (0x0CD6, agent 0x00): 05 5A 03 00 D6 0C 00 */
    fun raceQueryBattery(): ByteArray = byteArrayOf(0x05, 0x5A, 0x03, 0x00, 0xD6.toByte(), 0x0C, 0x00)

    /**
     * Parses Airoha battery indication: 05 5D 05 00 D6 0C 00 00 <pct> (e.g. 0x47 = 71%).
     * Scans the buffer so a preceding 05 5B ACK packet in the same read is handled cleanly.
     */
    fun parseRaceBatteryPercent(packet: ByteArray): Int? {
        if (packet.size < 9) return null
        for (i in 0..(packet.size - 9)) {
            if (packet[i] == 0x05.toByte() &&
                packet[i + 1] == 0x5D.toByte() &&
                packet[i + 4] == 0xD6.toByte() &&
                packet[i + 5] == 0x0C.toByte()
            ) {
                val pct = packet[i + 8].toInt() and 0xFF
                if (pct in 0..100) return pct
            }
        }
        return null
    }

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

    val CUSTOM_EQ_FREQUENCIES_HZ = floatArrayOf(60f, 250f, 1000f, 4000f, 12000f)
    const val CUSTOM_EQ_Q = 0.91

    private fun packAiroha24Bit(valInt24: Long): ByteArray {
        val clamped = valInt24.coerceIn(-0x800000L, 0x7FFFFFL).toInt()
        val u24 = clamped and 0xFFFFFF
        val hi16 = (u24 ushr 8) and 0xFFFF
        val lo8 = u24 and 0xFF
        return byteArrayOf(
            (hi16 and 0xFF).toByte(),
            ((hi16 ushr 8) and 0xFF).toByte(),
            0x00,
            lo8.toByte()
        )
    }

    private fun computePeqRescaleDb(gainsDb: List<Float>): Double {
        var peakDb = 0.0
        val probes = doubleArrayOf(30.0, 60.0, 120.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 12000.0, 16000.0)
        for (fTest in probes) {
            var total = 0.0
            for (i in CUSTOM_EQ_FREQUENCIES_HZ.indices) {
                val f0 = CUSTOM_EQ_FREQUENCIES_HZ[i].toDouble()
                val g = gainsDb.getOrElse(i) { 0f }.toDouble()
                val ratio = (fTest / f0) - (f0 / fTest)
                val weight = 1.0 / (1.0 + (CUSTOM_EQ_Q * ratio) * (CUSTOM_EQ_Q * ratio))
                total += g * weight
            }
            if (total > peakDb) peakDb = total
        }
        return peakDb.coerceAtLeast(0.0)
    }

    fun raceQueryCustomPeqUi(): ByteArray =
        byteArrayOf(0x05, 0x5A, 0x06, 0x00, 0x00, 0x0A, 0x00, 0xEF.toByte(), 0xE8.toByte(), 0x03)

    fun parseRaceCustomPeqUi(packet: ByteArray): List<Float>? {
        if (packet.size < 13 + 5 * 18) return null
        if (packet[0] != 0x05.toByte() || packet[1] != 0x5B.toByte() ||
            packet[4] != 0x00.toByte() || packet[5] != 0x0A.toByte() ||
            packet[6] != 0xB9.toByte()
        ) return null
        val buf = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN)
        val out = ArrayList<Float>(5)
        var offset = 13
        for (i in 0 until 5) {
            val enabled = packet[offset].toInt() != 0
            val gainX100 = buf.getInt(offset + 6)
            val db = if (enabled) (gainX100 / 100f).coerceIn(-12f, 12f) else 0f
            out.add(db)
            offset += 18
        }
        return out
    }

    fun raceSaveCustomPeqUi(gainsDb: List<Float>): ByteArray {
        val g5 = List(5) { i -> gainsDb.getOrElse(i) { 0f }.coerceIn(-12f, 12f) }
        val payload = ByteBuffer.allocate(5 + 10 * 18 + 8).order(ByteOrder.LITTLE_ENDIAN)
        repeat(5) { payload.put(0) }
        for (i in 0 until 5) {
            val f0 = CUSTOM_EQ_FREQUENCIES_HZ[i].toDouble()
            payload.put(1) // enabled
            payload.put(2) // peaking
            payload.putInt((f0 * 100.0).roundToInt())
            payload.putInt((g5[i] * 100.0).roundToInt())
            payload.putInt(((f0 / CUSTOM_EQ_Q) * 100.0).roundToInt())
            payload.putInt((CUSTOM_EQ_Q * 100.0).roundToInt())
        }
        repeat(5) {
            payload.put(0)
            payload.put(2)
            payload.putInt(0)
            payload.putInt(0)
            payload.putInt(0)
            payload.putInt(0)
        }
        val rescaleX100 = (computePeqRescaleDb(g5) * 100.0).roundToInt()
        payload.putInt(rescaleX100)
        payload.putInt(rescaleX100)
        val body = payload.array()
        val length = 2 + body.size
        return byteArrayOf(
            0x05, 0x5A,
            (length and 0xFF).toByte(),
            ((length ushr 8) and 0xFF).toByte(),
            0x2B, 0x0E
        ) + body
    }

    private fun buildAirohaSrBiquadBlock(gainsDb: List<Float>, sampleRateHz: Double): ByteArray {
        val order = intArrayOf(0, 4, 3, 2, 1)
        val rescaleDb = computePeqRescaleDb(gainsDb)
        val rescaleLin = 10.0.pow(-rescaleDb / 20.0)
        val out = ByteArrayOutputStream(106)
        out.write(5)
        out.write(0)
        var prodB0 = 1.0
        val q23 = (1L shl 23).toDouble()
        val q22 = (1L shl 22).toDouble()
        val q20 = (1L shl 20).toDouble()
        for (idx in order) {
            val f0 = CUSTOM_EQ_FREQUENCIES_HZ[idx].toDouble()
            val g = gainsDb.getOrElse(idx) { 0f }.coerceIn(-12f, 12f).toDouble()
            val a = 10.0.pow(g / 40.0)
            val w0 = 2.0 * PI * f0 / sampleRateHz
            val alpha = sin(w0) / (2.0 * CUSTOM_EQ_Q)
            val cosW0 = cos(w0)

            val b0 = 1.0 + alpha * a
            val b1 = -2.0 * cosW0
            val b2 = 1.0 - alpha * a
            val a0 = 1.0 + alpha / a
            val a1 = -2.0 * cosW0
            val a2 = 1.0 - alpha / a

            prodB0 *= (b0 / a0)

            out.write(packAiroha24Bit((1.0 * q23).roundToLong()))
            out.write(packAiroha24Bit(((b1 / b0) * q22).roundToLong()))
            out.write(packAiroha24Bit(((b2 / b0) * q23).roundToLong()))
            out.write(packAiroha24Bit(((a1 / a0) * q22).roundToLong()))
            out.write(packAiroha24Bit(((a2 / a0) * q23).roundToLong()))
        }
        val totalGain = (rescaleLin * prodB0).coerceIn(0.05, 4.0)
        out.write(packAiroha24Bit((totalGain * q20).roundToLong()))
        return out.toByteArray()
    }

    fun raceSetCustomPeqRealtime(gainsDb: List<Float>): ByteArray {
        val g5 = List(5) { i -> gainsDb.getOrElse(i) { 0f }.coerceIn(-12f, 12f) }
        val sr441 = buildAirohaSrBiquadBlock(g5, 44100.0)
        val sr480 = buildAirohaSrBiquadBlock(g5, 48000.0)
        val w441 = sr441.size / 2
        val w480 = sr480.size / 2
        val payload = ByteArrayOutputStream(5 + 4 + sr441.size + 4 + sr480.size)
        payload.write(byteArrayOf(0x00, 0x02, 0x00, 0x00, 0x00))
        payload.write(byteArrayOf(0x01, 0x00, (w441 and 0xFF).toByte(), ((w441 ushr 8) and 0xFF).toByte()))
        payload.write(sr441)
        payload.write(byteArrayOf(0x02, 0x00, (w480 and 0xFF).toByte(), ((w480 ushr 8) and 0xFF).toByte()))
        payload.write(sr480)
        val body = payload.toByteArray()
        val length = 2 + body.size
        return byteArrayOf(
            0x05, 0x5A,
            (length and 0xFF).toByte(),
            ((length ushr 8) and 0xFF).toByte(),
            0x03, 0x0E
        ) + body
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
    val customEqGainsDb: List<Float> = listOf(0f, 0f, 0f, 0f, 0f),
    val multipointEnabled: Boolean? = null,
    val buttonMappings: Map<HeadsetButton, HeadsetButtonAction> = emptyMap(),
    val isRaceConnected: Boolean = false,
    val batteryPercent: Int? = null,
    val modelName: String = "S6CAW",
    val firmwareVersion: String = "5.1.0",
    val chipName: String = "AB1568",
    val serialNumber: String? = null
)
