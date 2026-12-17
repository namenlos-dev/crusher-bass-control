package com.crusher.basscontrol.audio

import com.crusher.basscontrol.data.AutoBassProfile
import com.crusher.basscontrol.data.BassControlMode
import com.crusher.basscontrol.data.BassEngineConfig
import com.crusher.basscontrol.data.BassPreset
import com.crusher.basscontrol.data.FrequencyControlPoint
import com.crusher.basscontrol.data.PresetShareCodec
import com.crusher.basscontrol.data.ThresholdMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrequencyBoostEngineTest {

    @Test
    fun interpolateBoostAt_interpolatesBetweenControlPointsAndTapersAtTop() {
        val engine = FrequencyBoostEngine(
            BassEngineConfig(
                controlPoints = listOf(
                    FrequencyControlPoint(25f, 100f),
                    FrequencyControlPoint(40f, 80f),
                    FrequencyControlPoint(55f, 40f),
                    FrequencyControlPoint(75f, 20f),
                    FrequencyControlPoint(100f, 10f),
                    FrequencyControlPoint(140f, 0f)
                )
            )
        )

        assertEquals(100f, engine.interpolateBoostAt(25f), 0.01f)
        assertEquals(90f, engine.interpolateBoostAt(32.5f), 0.01f)
        assertEquals(60f, engine.interpolateBoostAt(47.5f), 0.01f)
        assertEquals(0f, engine.interpolateBoostAt(140f), 0.01f)
        assertEquals(0f, engine.interpolateBoostAt(200f), 0.01f)
    }

    @Test
    fun processFft_silenceRemainsZero() {
        val engine = FrequencyBoostEngine(
            BassEngineConfig(
                controlMode = BassControlMode.MANUAL,
                thresholdDb = -35f,
                attackMs = 20f,
                releaseMs = 100f
            )
        )
        val silentFft = ByteArray(1024) { 0 }
        val frame = engine.processFft(silentFft, samplingRateMilliHz = 48_000_000, timestampMs = 100L)

        assertEquals(0, frame.targetLevel)
        assertEquals(37, frame.displaySpectrum.size)
        assertTrue(frame.displaySpectrum.none { it.isTriggering })
    }

    @Test
    fun processFft_strongSubbassPeakTriggersConfiguredBoostAndFollowsEnvelope() {
        val engine = FrequencyBoostEngine(
            BassEngineConfig(
                controlPoints = listOf(
                    FrequencyControlPoint(25f, 100f),
                    FrequencyControlPoint(40f, 100f),
                    FrequencyControlPoint(55f, 80f),
                    FrequencyControlPoint(75f, 20f),
                    FrequencyControlPoint(100f, 0f),
                    FrequencyControlPoint(140f, 0f)
                ),
                controlMode = BassControlMode.MANUAL,
                thresholdDb = -35f,
                attackMs = 20f,
                releaseMs = 200f
            )
        )

        // At 48 kHz and N=1024, bin k=1 corresponds to 46.875 Hz
        val bassFft = ByteArray(1024) { 0 }
        bassFft[2] = 100 // real_1
        bassFft[3] = 80  // imag_1

        val firstFrame = engine.processFft(bassFft, 48_000_000, timestampMs = 1_000L)
        assertTrue("Expected strong bass trigger, got ${firstFrame.targetLevel}", firstFrame.targetLevel > 60)

        val silentFft = ByteArray(1024) { 0 }
        val releaseFrame1 = engine.processFft(silentFft, 48_000_000, timestampMs = 1_050L)
        val releaseFrame2 = engine.processFft(silentFft, 48_000_000, timestampMs = 1_250L)

        assertTrue(releaseFrame1.targetLevel < firstFrame.targetLevel)
        assertTrue(releaseFrame1.targetLevel > 0)
        assertTrue(releaseFrame2.targetLevel < releaseFrame1.targetLevel)
    }

    @Test
    fun autoThreshold_supportsRangeAboveMinus10DbAndResetsForQuietSong() {
        val engine = FrequencyBoostEngine(
            BassEngineConfig(
                controlMode = BassControlMode.AUTO_THRESHOLD,
                autoThresholdSensitivity = 0.85f,
                attackMs = 20f,
                releaseMs = 150f
            )
        )

        // Very loud mastered song (peaks near -1 dB at ~46.8 Hz, band index 3 = 45 Hz)
        val loudFloor = ByteArray(1024).apply { this[2] = 85; this[3] = 40 }
        val loudKick = ByteArray(1024).apply { this[2] = 125; this[3] = 120 }
        var t = 1_000L
        var loudBand45Threshold = -30f
        repeat(40) { i ->
            val fft = if (i % 3 == 0) loudKick else loudFloor
            val frame = engine.processFft(fft, 48_000_000, t)
            loudBand45Threshold = frame.effectiveThresholdPoints[3].boostPercent
            t += 50L
        }
        assertTrue(
            "Expected loud track 45 Hz threshold above -10 dB, got $loudBand45Threshold dB",
            loudBand45Threshold > -10f
        )

        // Simulate track change (1 second of silence)
        val silence = ByteArray(1024)
        repeat(20) {
            engine.processFft(silence, 48_000_000, t)
            t += 50L
        }

        // Quieter song
        val quietFloor = ByteArray(1024).apply { this[2] = 6 }
        val quietKick = ByteArray(1024).apply { this[2] = 24 }
        var quietBand45Threshold = loudBand45Threshold
        repeat(40) { i ->
            val fft = if (i % 4 == 0) quietKick else quietFloor
            val frame = engine.processFft(fft, 48_000_000, t)
            quietBand45Threshold = frame.effectiveThresholdPoints[3].boostPercent
            t += 50L
        }

        assertTrue(
            "Expected quiet song 45 Hz threshold ($quietBand45Threshold dB) well below loud song ($loudBand45Threshold dB)",
            quietBand45Threshold < loudBand45Threshold - 10f
        )
    }

    @Test
    fun multipointThresholdModes_boostKickSoftAndAutoBehaveDistinctly() {
        // 1. BOOST: keeps low bass open and gates upper bass
        val boostEngine = FrequencyBoostEngine(
            BassEngineConfig(
                controlMode = BassControlMode.AUTO_THRESHOLD,
                thresholdMode = ThresholdMode.BOOST,
                autoThresholdSensitivity = 0.45f
            )
        )
        // Equal energy across bins k=1 (~47 Hz), k=2 (~94 Hz), k=3 (~141 Hz)
        val broadbandBass = ByteArray(1024).apply {
            this[2] = 90; this[3] = 40
            this[4] = 90; this[5] = 40
            this[6] = 90; this[7] = 40
        }
        var t = 1_000L
        var boostFrame = boostEngine.processFft(broadbandBass, 48_000_000, t)
        repeat(30) {
            t += 50L
            boostFrame = boostEngine.processFft(broadbandBass, 48_000_000, t)
        }
        val boostThr45 = boostFrame.effectiveThresholdPoints[3].boostPercent
        val boostThr130 = boostFrame.effectiveThresholdPoints[8].boostPercent
        assertTrue(
            "Expected BOOST 45 Hz threshold ($boostThr45 dB) lower than 130 Hz ($boostThr130 dB)",
            boostThr45 < boostThr130 - 5f
        )

        // 2. KICK: carves V-notch on dominant kick band (~47 Hz) and raises other bands above peaks
        val kickEngine = FrequencyBoostEngine(
            BassEngineConfig(
                controlMode = BassControlMode.AUTO_THRESHOLD,
                thresholdMode = ThresholdMode.KICK,
                autoThresholdSensitivity = 0.45f
            )
        )
        val kickFloor = ByteArray(1024).apply {
            this[2] = 35; this[4] = 55; this[6] = 55
        }
        val kickHit = ByteArray(1024).apply {
            this[2] = 125; this[3] = 90; this[4] = 60; this[6] = 60
        }
        var kickFrame = kickEngine.processFft(kickHit, 48_000_000, t)
        repeat(35) { i ->
            t += 50L
            val fft = if (i % 3 == 0) kickHit else kickFloor
            kickFrame = kickEngine.processFft(fft, 48_000_000, t)
        }
        // Evaluate on an actual kick hit frame
        t += 50L
        kickFrame = kickEngine.processFft(kickHit, 48_000_000, t)
        // On a kick hit, the dominant kick band (55 Hz, index 4 — loudest interpolated band between 46.8 Hz & 93.7 Hz)
        // must exceed its carved V-notch threshold, while non-dominant 105 Hz (index 7) stays gated.
        val kickThr55 = kickFrame.effectiveThresholdPoints[4].boostPercent
        val kickThr105 = kickFrame.effectiveThresholdPoints[7].boostPercent
        val bin55 = kickFrame.displaySpectrum.minBy { kotlin.math.abs(it.frequencyHz - 55f) }
        val bin105 = kickFrame.displaySpectrum.minBy { kotlin.math.abs(it.frequencyHz - 105f) }
        assertTrue(
            "Expected KICK dominant 55 Hz (${bin55.db} dB) to exceed its notch threshold ($kickThr55 dB)",
            bin55.db > kickThr55
        )
        assertTrue(
            "Expected KICK non-dominant 105 Hz (${bin105.db} dB) to be gated below its threshold ($kickThr105 dB)",
            bin105.db < kickThr105
        )
        assertTrue(kickFrame.effectiveAttackMs <= 14f)
        assertTrue(kickFrame.effectiveReleaseMs <= 130f)

        // 3. SOFT: gentle output cap (~42%) and smooth envelope
        val softEngine = FrequencyBoostEngine(
            BassEngineConfig(
                controlMode = BassControlMode.AUTO_THRESHOLD,
                thresholdMode = ThresholdMode.SOFT,
                autoThresholdSensitivity = 0.45f
            )
        )
        var softFrame = softEngine.processFft(kickHit, 48_000_000, t)
        repeat(25) {
            t += 50L
            softFrame = softEngine.processFft(kickHit, 48_000_000, t)
        }
        assertTrue("Expected SOFT output capped <= 45%, got ${softFrame.targetLevel}", softFrame.targetLevel <= 45)
        assertTrue(softFrame.effectiveAttackMs >= 46f)
        assertTrue(softFrame.effectiveReleaseMs >= 260f)

        // 4. AUTO: classifies quiet song as Soft
        val autoEngine = FrequencyBoostEngine(
            BassEngineConfig(
                controlMode = BassControlMode.AUTO_THRESHOLD,
                thresholdMode = ThresholdMode.AUTO
            )
        )
        val calmSong = ByteArray(1024).apply { this[2] = 12 }
        var autoFrame = autoEngine.processFft(calmSong, 48_000_000, t)
        repeat(20) {
            t += 50L
            autoFrame = autoEngine.processFft(calmSong, 48_000_000, t)
        }
        assertEquals("AUTO → Soft", autoFrame.activeThresholdModeLabel)

        // 5. FPM (Frequency Picking Mode): picks 2-3 standout bass frequencies and cuts the rest
        val fpmEngine = FrequencyBoostEngine(
            BassEngineConfig(
                controlMode = BassControlMode.AUTO_THRESHOLD,
                thresholdMode = ThresholdMode.FPM,
                autoThresholdSensitivity = 0.45f
            )
        )
        // Two distinct bass peaks: bin k=1 (~46.9 Hz) and bin k=2 (~93.8 Hz), while k=3 (~140.6 Hz) is lower
        val dualBassHit = ByteArray(1024).apply {
            this[2] = 112
            this[4] = 98
            this[6] = 28
        }
        val dualBassFloor = ByteArray(1024).apply {
            this[2] = 22
            this[4] = 18
            this[6] = 14
        }
        var fpmFrame = fpmEngine.processFft(dualBassFloor, 48_000_000, t)
        repeat(40) { i ->
            t += 50L
            val fft = if (i % 4 == 0) dualBassHit else dualBassFloor
            fpmFrame = fpmEngine.processFft(fft, 48_000_000, t)
        }
        t += 50L
        fpmFrame = fpmEngine.processFft(dualBassHit, 48_000_000, t)
        assertTrue(
            "Expected FPM label to list picked frequencies, got ${fpmFrame.activeThresholdModeLabel}",
            fpmFrame.activeThresholdModeLabel?.startsWith("FPM (") == true
        )
        val triggeringBassBins = fpmFrame.displaySpectrum.count { it.frequencyHz <= 105f && it.isTriggering }
        val cutBins = fpmFrame.displaySpectrum.count { !it.isTriggering }
        val bin165 = fpmFrame.displaySpectrum.first { it.frequencyHz == 165f }
        assertTrue(
            "Expected FPM to let picked bass frequencies trigger, got $triggeringBassBins triggering bins (${fpmFrame.activeThresholdModeLabel})",
            triggeringBassBins >= 2
        )
        assertTrue(
            "Expected FPM to cut the majority of unpicked frequencies, got only $cutBins cut bins",
            cutBins >= 20
        )
        assertTrue(
            "Expected FPM unpicked 165 Hz (${bin165.db} dB) to be cut below threshold (${bin165.thresholdDb} dB)",
            !bin165.isTriggering
        )
    }

    @Test
    fun fullAutoMode_adaptsCurveToSongSignatureAndResetsOnNewSong() {
        val engine = FrequencyBoostEngine(
            BassEngineConfig(
                controlMode = BassControlMode.FULL_AUTO,
                autoThresholdSensitivity = 0.45f
            )
        )

        // Sub-bass heavy track (energy concentrated at bin k=1 ~46.8 Hz)
        val subBassTrack = ByteArray(1024).apply {
            this[2] = 110
            this[3] = 60
        }
        var t = 1_000L
        var lastFrame = engine.processFft(subBassTrack, 48_000_000, t)
        repeat(35) {
            t += 50L
            lastFrame = engine.processFft(subBassTrack, 48_000_000, t)
        }

        assertNotNull(lastFrame.detectedSignatureLabel)
        assertEquals(10, lastFrame.effectiveControlPoints.size)
        val boost45Hz = lastFrame.effectiveControlPoints[3].boostPercent
        val boost165Hz = lastFrame.effectiveControlPoints[9].boostPercent
        assertTrue(
            "Expected Full-Auto to boost 45 Hz ($boost45Hz%) much more than 165 Hz ($boost165Hz%)",
            boost45Hz > boost165Hz + 30f
        )

        // Explicit new song notification resets calibration
        engine.onNewSongDetected()
        val freshFrame = engine.processFft(subBassTrack, 48_000_000, t + 50L)
        assertTrue(freshFrame.detectedSignatureLabel?.startsWith("Kalibriere") == true)
    }

    @Test
    fun autoEqMode_switchesPresetsForDifferentSongSignatures() {
        val engine = FrequencyBoostEngine(
            BassEngineConfig(
                controlMode = BassControlMode.FULL_AUTO,
                autoProfile = AutoBassProfile.AUTO
            )
        )

        // 1. Mid-bass dominant track (bin k=3 ~140.6 Hz) -> Auto EQ selects Mid-Bass
        val midBassTrack = ByteArray(1024).apply {
            this[6] = 110
            this[7] = 50
        }
        var t = 1_000L
        var frame = engine.processFft(midBassTrack, 48_000_000, t)
        repeat(30) {
            t += 50L
            frame = engine.processFft(midBassTrack, 48_000_000, t)
        }
        assertEquals("Auto EQ → Mid-Bass", frame.detectedSignatureLabel)

        // 2. Song change to quiet calm acoustic track -> Auto EQ selects Warm
        engine.onNewSongDetected()
        val quietTrack = ByteArray(1024).apply {
            this[2] = 14
            this[4] = 12
        }
        repeat(30) {
            t += 50L
            frame = engine.processFft(quietTrack, 48_000_000, t)
        }
        assertEquals("Auto EQ → Warm", frame.detectedSignatureLabel)
    }

    @Test
    fun hapticProtection_limitsSustainedSubBassAndScalesOnLowBattery() {
        val baseConfig = BassEngineConfig(
            controlMode = BassControlMode.MANUAL,
            thresholdDb = -60f,
            attackMs = 15f,
            releaseMs = 200f,
            hapticProtectionEnabled = false,
            controlPoints = listOf(
                FrequencyControlPoint(20f, 100f),
                FrequencyControlPoint(27f, 100f),
                FrequencyControlPoint(35f, 100f),
                FrequencyControlPoint(45f, 100f),
                FrequencyControlPoint(58f, 80f),
                FrequencyControlPoint(72f, 60f),
                FrequencyControlPoint(90f, 40f),
                FrequencyControlPoint(110f, 20f),
                FrequencyControlPoint(135f, 10f),
                FrequencyControlPoint(165f, 0f)
            )
        )
        val unprotected = FrequencyBoostEngine(baseConfig)
        val protected = FrequencyBoostEngine(baseConfig.copy(hapticProtectionEnabled = true))
        protected.setBatteryPercent(10)

        val sustainedSubFft = ByteArray(1024).apply {
            this[2] = 124
            this[3] = 80
        }
        var t = 1_000L
        var rawOut = 0
        var safeOut = 0
        repeat(35) {
            t += 40L
            rawOut = unprotected.processFft(sustainedSubFft, 48_000_000, t).targetLevel
            safeOut = protected.processFft(sustainedSubFft, 48_000_000, t).targetLevel
        }

        assertTrue("Expected low-battery scale factor < 0.8 at 10%", protected.lowBatteryScaleFactor() < 0.8f)
        assertTrue(
            "Expected haptic protection + low battery ($safeOut) to reduce sustained extreme sub-bass below raw ($rawOut)",
            safeOut < rawOut - 10
        )
    }

    @Test
    fun presetShareCodec_roundTripsShareCodeAndJsonAndRejectsMalformed() {
        val original = BassPreset(
            id = "wizard_test",
            name = "Personal Profile",
            config = BassEngineConfig(
                controlMode = BassControlMode.MANUAL,
                thresholdDb = -26f,
                attackMs = 28f,
                releaseMs = 290f,
                controlPoints = listOf(
                    FrequencyControlPoint(20f, 92f),
                    FrequencyControlPoint(27f, 96f),
                    FrequencyControlPoint(35f, 88f),
                    FrequencyControlPoint(45f, 80f),
                    FrequencyControlPoint(58f, 68f),
                    FrequencyControlPoint(72f, 56f),
                    FrequencyControlPoint(90f, 44f),
                    FrequencyControlPoint(110f, 28f),
                    FrequencyControlPoint(135f, 16f),
                    FrequencyControlPoint(165f, 8f)
                )
            )
        )

        val shareCode = PresetShareCodec.exportShareCode(original)
        assertTrue(shareCode.startsWith("CRUSHER1:"))
        val fromCode = PresetShareCodec.importFromString(shareCode).getOrThrow()
        assertEquals("Personal Profile", fromCode.name)
        assertEquals(28f, fromCode.config.attackMs, 0.2f)
        assertEquals(290f, fromCode.config.releaseMs, 0.2f)
        assertEquals(-26f, fromCode.config.thresholdDb, 0.2f)
        assertEquals(10, fromCode.config.controlPoints.size)
        assertEquals(92f, fromCode.config.controlPoints[0].boostPercent, 0.2f)

        val json = PresetShareCodec.exportJson(original)
        val fromJson = PresetShareCodec.importFromString(json).getOrThrow()
        assertEquals(original.name, fromJson.name)
        assertEquals(original.config.releaseMs, fromJson.config.releaseMs, 0.2f)

        // Malformed inputs must fail cleanly
        assertTrue(PresetShareCodec.importFromString("CRUSHER1:not-valid-base64!!!").isFailure)
        assertTrue(PresetShareCodec.importFromString("{\"schemaVersion\":99,\"type\":\"crusher_preset\"}").isFailure)
        assertTrue(PresetShareCodec.importFromString("{\"schemaVersion\":1,\"type\":\"crusher_preset\",\"name\":\"Bad\",\"controlPoints\":[]}").isFailure)
    }
}
