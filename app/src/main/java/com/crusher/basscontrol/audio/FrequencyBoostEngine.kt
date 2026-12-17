package com.crusher.basscontrol.audio

import com.crusher.basscontrol.data.AutoBassProfile
import com.crusher.basscontrol.data.BassEngineConfig
import com.crusher.basscontrol.data.DEFAULT_CONTROL_FREQUENCIES_HZ
import com.crusher.basscontrol.data.FrequencyControlPoint
import com.crusher.basscontrol.data.ThresholdMode
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.roundToInt

/**
 * Single frequency bin from the real-time FFT spectrum.
 */
data class SpectrumBin(
    val frequencyHz: Float,
    val db: Float,               // -60 dB .. 0 dB
    val normalizedLevel: Float,  // 0f .. 1f mapped from -60..0 dB for UI rendering
    val curveBoostPercent: Float,// 0f .. 100f interpolated boost curve value at this frequency
    val thresholdDb: Float,      // -55 dB .. 0 dB interpolated multipoint threshold at this frequency
    val isTriggering: Boolean    // true when bin exceeds threshold and curve boost > 0
)

/**
 * Result of a single FFT frame analysis.
 */
data class EngineAnalysisFrame(
    val targetLevel: Int,                                     // Smoothed 0..100 haptic target level
    val rawTargetLevel: Float,                                // Pre-envelope 0..100 target level
    val peakDb: Float,                                        // Peak dB in 20..200 Hz range
    val effectiveThresholdDb: Float,                          // Average active threshold (dB)
    val effectiveThresholdPoints: List<FrequencyControlPoint>,// 10-point multipoint threshold curve (dB)
    val activeThresholdModeLabel: String?,                    // e.g. "AUTO → Kick", "Boost", "Soft"
    val effectiveAttackMs: Float,                             // Active attack (manual or Full-Auto)
    val effectiveReleaseMs: Float,                            // Active release (manual or Full-Auto)
    val effectiveControlPoints: List<FrequencyControlPoint>,  // Active 10-band boost curve (%)
    val detectedSignatureLabel: String?,                      // Song signature label in Full-Auto mode
    val dominantFrequencyHz: Float,                           // Frequency bin contributing most to output
    val displaySpectrum: List<SpectrumBin>                    // Smooth 20..200 Hz bins for visualizer
)

internal data class FullAutoAdaptation(
    val controlPoints: List<FrequencyControlPoint>,
    val attackMs: Float,
    val releaseMs: Float,
    val signatureLabel: String
)

internal data class MultipointThresholdResult(
    val bandThresholdsDb: FloatArray,
    val resolvedMode: ThresholdMode,
    val outputScale: Float,
    val didSongReset: Boolean,
    val pickedFrequenciesHz: List<Int> = emptyList()
)

/**
 * Computes the 10-point multipoint threshold curve for Boost, Kick, Soft, and Auto modes.
 *
 * - BOOST: Low threshold across sub-bass/bass (20–70 Hz), steep gate above (85–165 Hz).
 * - KICK: Finds the single strongest bass/kick frequency in the current song and carves a narrow
 *   threshold notch ONLY at that band while blocking all other 9 bands.
 * - SOFT: Selective threshold with gentle output cap (~42%) and silky envelope for calm songs.
 * - AUTO: Switches smoothly between SOFT, KICK, and BOOST based on the song's live bass signature.
 */
internal class MultipointThresholdController(private val bandCount: Int) {
    companion object {
        private const val WINDOW_CAPACITY = 160
        private const val SILENCE_GATE_DB = -52f
        private const val TRACK_CHANGE_SILENCE_MS = 500L
        const val MIN_AUTO_THRESHOLD_DB = -52f
        const val MAX_AUTO_THRESHOLD_DB = -1f
        private const val DEFAULT_INITIAL_DB = -34f

        private val BOOST_BAND_OFFSETS = floatArrayOf(
            -2.0f, -2.0f, -1.5f, -1.0f, 0.0f, 2.5f, 7.0f, 12.0f, 16.0f, 20.0f
        )
        private val SOFT_BAND_OFFSETS = floatArrayOf(
            1.0f, 0.5f, 0.0f, 0.0f, 1.5f, 3.5f, 6.0f, 10.0f, 14.0f, 18.0f
        )
    }

    private val ringBuffer = Array(WINDOW_CAPACITY) { FloatArray(bandCount) }
    private var sampleCount = 0
    private var writeIndex = 0
    private var framesSincePercentileRecalc = 0

    // Pre-allocated scratch buffers so update() & recentDynamicSpanDb() allocate zero arrays per frame
    private val floorDbs = FloatArray(bandCount) { DEFAULT_INITIAL_DB }
    private val p70Dbs = FloatArray(bandCount) { DEFAULT_INITIAL_DB }
    private val peakDbs = FloatArray(bandCount) { DEFAULT_INITIAL_DB }
    private val spans = FloatArray(bandCount) { 8f }
    private val colScratch = FloatArray(WINDOW_CAPACITY)
    private val targetsScratch = FloatArray(bandCount)
    private val bassPeaksScratch = FloatArray(minOf(7, bandCount))
    private val peaksScratch = FloatArray(WINDOW_CAPACITY)
    private val fpmScoresScratch = FloatArray(bandCount)
    private val fpmPickedFlags = BooleanArray(bandCount)
    private var lastPickedFrequenciesHz: List<Int> = emptyList()
    private var cachedDynamicSpanDb = 8f

    private var silenceStartMs = -1L
    private val smoothedThresholds = FloatArray(bandCount) { DEFAULT_INITIAL_DB }
    private var lastUpdateMs = -1L

    private var autoResolvedMode: ThresholdMode = ThresholdMode.BOOST
    private var candidateMode: ThresholdMode = ThresholdMode.BOOST
    private var candidateFrames: Int = 0

    fun reset() {
        sampleCount = 0
        writeIndex = 0
        framesSincePercentileRecalc = 0
        cachedDynamicSpanDb = 8f
        floorDbs.fill(DEFAULT_INITIAL_DB)
        p70Dbs.fill(DEFAULT_INITIAL_DB)
        peakDbs.fill(DEFAULT_INITIAL_DB)
        spans.fill(8f)
        silenceStartMs = -1L
        smoothedThresholds.fill(DEFAULT_INITIAL_DB)
        lastUpdateMs = -1L
        autoResolvedMode = ThresholdMode.BOOST
        candidateMode = ThresholdMode.BOOST
        candidateFrames = 0
        lastPickedFrequenciesHz = emptyList()
    }

    fun update(
        bandDbs: FloatArray,
        peakBassDb: Float,
        requestedMode: ThresholdMode,
        sensitivity: Float,
        timestampMs: Long
    ): MultipointThresholdResult {
        if (peakBassDb <= SILENCE_GATE_DB) {
            var resetTriggered = false
            if (silenceStartMs < 0L) {
                silenceStartMs = timestampMs
            } else if ((timestampMs - silenceStartMs) >= TRACK_CHANGE_SILENCE_MS && sampleCount > 0) {
                sampleCount = 0
                writeIndex = 0
                candidateFrames = 0
                resetTriggered = true
            }
            lastUpdateMs = timestampMs
            val resolved = if (requestedMode == ThresholdMode.AUTO) autoResolvedMode else requestedMode
            val scale = if (resolved == ThresholdMode.SOFT) 0.42f else 1.0f
            return MultipointThresholdResult(
                bandThresholdsDb = smoothedThresholds.copyOf(),
                resolvedMode = resolved,
                outputScale = scale,
                didSongReset = resetTriggered,
                pickedFrequenciesHz = if (resolved == ThresholdMode.FPM) lastPickedFrequenciesHz else emptyList()
            )
        }

        silenceStartMs = -1L
        bandDbs.copyInto(ringBuffer[writeIndex])
        writeIndex = (writeIndex + 1) % WINDOW_CAPACITY
        if (sampleCount < WINDOW_CAPACITY) {
            sampleCount++
        }

        // Recompute sorted percentiles every 4th frame (~5 Hz) once calibrated; cuts sorting CPU by 75%
        val shouldRecalc = sampleCount < 20 || framesSincePercentileRecalc == 0
        framesSincePercentileRecalc = (framesSincePercentileRecalc + 1) and 3
        if (shouldRecalc) {
            for (b in 0 until bandCount) {
                for (s in 0 until sampleCount) {
                    colScratch[s] = ringBuffer[s][b]
                }
                colScratch.sort(0, sampleCount)
                floorDbs[b] = percentile(colScratch, sampleCount, 0.25f)
                p70Dbs[b] = percentile(colScratch, sampleCount, 0.70f)
                peakDbs[b] = percentile(colScratch, sampleCount, 0.92f)
                spans[b] = (peakDbs[b] - floorDbs[b]).coerceAtLeast(3f)
            }
            if (sampleCount >= 4) {
                for (s in 0 until sampleCount) {
                    var m = BassEngineConfig.MIN_DB
                    for (b in 0 until bandCount) {
                        if (ringBuffer[s][b] > m) m = ringBuffer[s][b]
                    }
                    peaksScratch[s] = m
                }
                peaksScratch.sort(0, sampleCount)
                cachedDynamicSpanDb = (
                    percentile(peaksScratch, sampleCount, 0.92f) -
                        percentile(peaksScratch, sampleCount, 0.25f)
                    ).coerceAtLeast(1f)
            }
        }

        val resolved = if (requestedMode == ThresholdMode.AUTO) {
            classifySongMode(floorDbs, peakDbs, spans)
        } else {
            requestedMode
        }

        val sens = sensitivity.coerceIn(0f, 1f)
        val sensBiasDb = (sens - 0.45f) * 14f
        val targets = targetsScratch
        val outputScale: Float

        when (resolved) {
            ThresholdMode.BOOST -> {
                val baseFrac = 0.14f + sens * 0.45f
                for (b in 0 until bandCount) {
                    val offset = BOOST_BAND_OFFSETS.getOrElse(b) { 12f }
                    targets[b] = floorDbs[b] + baseFrac * spans[b] + offset
                }
                outputScale = 1.0f
            }

            ThresholdMode.KICK -> {
                // Find the single strongest bass/kick band (focusing on 28–105 Hz, indices 1..7)
                var domIdx = 2
                var bestScore = Float.NEGATIVE_INFINITY
                for (b in 0 until bandCount) {
                    var score = peakDbs[b] + spans[b] * 0.45f
                    if (b == 0) score -= 3f
                    if (b >= 8) score -= 12f
                    if (score > bestScore) {
                        bestScore = score
                        domIdx = b
                    }
                }
                // Raise all other bands above their peaks so ONLY the dominant kick band breaks through
                for (b in 0 until bandCount) {
                    targets[b] = (peakDbs[b] + 8f).coerceAtMost(MAX_AUTO_THRESHOLD_DB)
                }
                targets[domIdx] = p70Dbs[domIdx] - 2.5f + sensBiasDb * 0.6f
                if (domIdx - 1 >= 0) {
                    targets[domIdx - 1] = (peakDbs[domIdx - 1] + 3.5f + (sensBiasDb * 0.4f).coerceAtLeast(0f))
                        .coerceAtMost(MAX_AUTO_THRESHOLD_DB)
                }
                if (domIdx + 1 < bandCount) {
                    targets[domIdx + 1] = (peakDbs[domIdx + 1] + 3.5f + (sensBiasDb * 0.4f).coerceAtLeast(0f))
                        .coerceAtMost(MAX_AUTO_THRESHOLD_DB)
                }
                outputScale = 1.0f
            }

            ThresholdMode.FPM -> {
                // Frequency Picking Mode (FPM): automatically pick 2-3 standout bass frequencies
                // (20..105 Hz) by peak energy, dynamic punch, and local prominence, and cut all other bands.
                fpmPickedFlags.fill(false)
                for (b in 0 until bandCount) {
                    var score = peakDbs[b] + spans[b] * 0.40f
                    val leftPeak = if (b > 0) peakDbs[b - 1] else Float.NEGATIVE_INFINITY
                    val rightPeak = if (b < bandCount - 1) peakDbs[b + 1] else Float.NEGATIVE_INFINITY
                    if (peakDbs[b] >= leftPeak && peakDbs[b] >= rightPeak) {
                        score += 2.0f // reward distinct local peaks
                    }
                    if (b == 0) score -= 1.5f
                    if (b == 8) score -= 9.0f
                    if (b >= 9) score -= 14.0f
                    fpmScoresScratch[b] = score
                }

                // 1. Primary standout bass band (search indices 0..7 -> 20..105 Hz)
                val bassLimit = minOf(8, bandCount)
                var primaryIdx = 0
                var bestPrimaryScore = Float.NEGATIVE_INFINITY
                for (b in 0 until bassLimit) {
                    if (fpmScoresScratch[b] > bestPrimaryScore) {
                        bestPrimaryScore = fpmScoresScratch[b]
                        primaryIdx = b
                    }
                }
                fpmPickedFlags[primaryIdx] = true
                var pickedCount = 1
                val primaryPeak = peakDbs[primaryIdx]

                // 2. Pick up to 2 additional distinct non-adjacent bass bands within 9 dB of primary
                while (pickedCount < 3) {
                    var nextIdx = -1
                    var nextBestScore = Float.NEGATIVE_INFINITY
                    for (b in 0 until bassLimit) {
                        if (fpmPickedFlags[b]) continue
                        val adjacentPicked = (b > 0 && fpmPickedFlags[b - 1]) ||
                            (b + 1 < bandCount && fpmPickedFlags[b + 1])
                        if (adjacentPicked) continue
                        if (peakDbs[b] >= primaryPeak - 9.0f && peakDbs[b] > -36f) {
                            if (fpmScoresScratch[b] > nextBestScore) {
                                nextBestScore = fpmScoresScratch[b]
                                nextIdx = b
                            }
                        }
                    }
                    if (nextIdx < 0) break
                    fpmPickedFlags[nextIdx] = true
                    pickedCount++
                }

                // 3. Ensure at least 2 picked bands if a strong secondary band exists (even adjacent)
                if (pickedCount < 2) {
                    var fallbackIdx = -1
                    var fallbackScore = Float.NEGATIVE_INFINITY
                    for (b in 0 until bassLimit) {
                        if (fpmPickedFlags[b]) continue
                        if (peakDbs[b] >= primaryPeak - 11.0f && peakDbs[b] > -36f) {
                            if (fpmScoresScratch[b] > fallbackScore) {
                                fallbackScore = fpmScoresScratch[b]
                                fallbackIdx = b
                            }
                        }
                    }
                    if (fallbackIdx >= 0) {
                        fpmPickedFlags[fallbackIdx] = true
                    }
                }

                // Cut all unpicked bands above their peaks; carve clean notches at picked frequencies
                val pickedHz = ArrayList<Int>(3)
                for (b in 0 until bandCount) {
                    if (fpmPickedFlags[b]) {
                        val offset = if (b == primaryIdx) -2.2f else -1.2f
                        targets[b] = p70Dbs[b] + offset + sensBiasDb * 0.65f
                        if (b < DEFAULT_CONTROL_FREQUENCIES_HZ.size) {
                            pickedHz.add(DEFAULT_CONTROL_FREQUENCIES_HZ[b].roundToInt())
                        }
                    } else {
                        targets[b] = (peakDbs[b] + 8.5f).coerceAtMost(MAX_AUTO_THRESHOLD_DB)
                    }
                }
                lastPickedFrequenciesHz = pickedHz
                outputScale = 1.0f
            }

            ThresholdMode.SOFT, ThresholdMode.AUTO -> {
                val baseFrac = 0.44f + sens * 0.36f
                for (b in 0 until bandCount) {
                    val offset = SOFT_BAND_OFFSETS.getOrElse(b) { 12f }
                    targets[b] = floorDbs[b] + baseFrac * spans[b] + offset
                }
                outputScale = 0.42f
            }
        }

        for (b in 0 until bandCount) {
            targets[b] = targets[b].coerceIn(MIN_AUTO_THRESHOLD_DB, MAX_AUTO_THRESHOLD_DB)
        }

        if (lastUpdateMs < 0L || sampleCount <= 6) {
            targets.copyInto(smoothedThresholds)
        } else {
            val dtMs = (timestampMs - lastUpdateMs).coerceIn(1L, 500L).toFloat()
            val tauMs = if (sampleCount < 35) 260f else 1100f
            val alpha = 1f - exp(-dtMs / tauMs)
            for (b in 0 until bandCount) {
                smoothedThresholds[b] = (smoothedThresholds[b] + alpha * (targets[b] - smoothedThresholds[b]))
                    .coerceIn(MIN_AUTO_THRESHOLD_DB, MAX_AUTO_THRESHOLD_DB)
            }
        }
        lastUpdateMs = timestampMs

        return MultipointThresholdResult(
            bandThresholdsDb = smoothedThresholds.copyOf(),
            resolvedMode = resolved,
            outputScale = outputScale,
            didSongReset = false,
            pickedFrequenciesHz = if (resolved == ThresholdMode.FPM) lastPickedFrequenciesHz else emptyList()
        )
    }

    private fun classifySongMode(
        floorDbs: FloatArray,
        peakDbs: FloatArray,
        spans: FloatArray
    ): ThresholdMode {
        val bassCount = bassPeaksScratch.size // 20..85 Hz
        for (i in 0 until bassCount) {
            bassPeaksScratch[i] = peakDbs[i]
        }
        bassPeaksScratch.sort(0, bassCount)
        val maxBassPeak = bassPeaksScratch[bassCount - 1]
        val medianBassPeak = percentile(bassPeaksScratch, bassCount, 0.50f)
        val peakConcentration = maxBassPeak - medianBassPeak

        var maxSpan = 0f
        for (i in 0 until bassCount) {
            if (spans[i] > maxSpan) maxSpan = spans[i]
        }
        var floorSum = 0f
        val floorCount = minOf(6, bandCount)
        for (i in 0 until floorCount) floorSum += floorDbs[i]
        val meanBassFloor = floorSum / floorCount

        val candidate = when {
            maxBassPeak < -18f || (meanBassFloor < -38f && maxBassPeak < -13f) -> ThresholdMode.SOFT
            peakConcentration >= 5.5f && maxSpan >= 10f -> ThresholdMode.KICK
            peakConcentration >= 3.5f && maxSpan >= 8f -> ThresholdMode.FPM
            else -> ThresholdMode.BOOST
        }

        if (candidate == candidateMode) {
            candidateFrames++
        } else {
            candidateMode = candidate
            candidateFrames = 1
        }

        val requiredFrames = if (sampleCount < 35) 10 else 40
        if (candidateFrames >= requiredFrames) {
            autoResolvedMode = candidateMode
        }
        return autoResolvedMode
    }

    fun recentDynamicSpanDb(): Float = if (sampleCount < 4) 8f else cachedDynamicSpanDb

    private fun percentile(sorted: FloatArray, length: Int, p: Float): Float {
        if (length <= 0) return DEFAULT_INITIAL_DB
        if (length == 1) return sorted[0]
        val idx = ((length - 1) * p).coerceIn(0f, (length - 1).toFloat())
        val low = idx.toInt()
        val high = (low + 1).coerceAtMost(length - 1)
        val frac = idx - low
        return sorted[low] + frac * (sorted[high] - sorted[low])
    }
}

/**
 * Continuously analyzes the current song's 10-band bass frequency signature (20..165 Hz)
 * and transient punchiness to adapt the boost curve, attack, and release in real time.
 */
internal class FullAutoSignatureAdapter {
    companion object {
        private const val SILENCE_GATE_DB = -52f
        private const val CALIBRATION_FRAMES = 14
        private const val SHIFT_DETECT_FRAMES = 22
        private const val SHIFT_THRESHOLD_NORM = 0.28f
    }

    private val frequencies = DEFAULT_CONTROL_FREQUENCIES_HZ
    private val bandCount = frequencies.size

    private val bandEnergyEma = FloatArray(bandCount) { 0f }
    private val fastBandEma = FloatArray(bandCount) { 0f }

    private val adaptedBoosts = FloatArray(bandCount) { idx -> defaultBaseBoost(idx) }
    private var adaptedAttackMs = 22f
    private var adaptedReleaseMs = 180f
    private var activeFrameCount = 0
    private var sustainedShiftFrames = 0
    private var lastUpdateMs = -1L
    private var autoResolvedProfile: AutoBassProfile = AutoBassProfile.BALANCED
    private var candidateProfile: AutoBassProfile = AutoBassProfile.BALANCED
    private var candidateFrames: Int = 0

    fun reset() {
        for (i in 0 until bandCount) {
            bandEnergyEma[i] = 0f
            fastBandEma[i] = 0f
            adaptedBoosts[i] = defaultBaseBoost(i)
        }
        adaptedAttackMs = 22f
        adaptedReleaseMs = 180f
        activeFrameCount = 0
        sustainedShiftFrames = 0
        lastUpdateMs = -1L
        autoResolvedProfile = AutoBassProfile.BALANCED
        candidateProfile = AutoBassProfile.BALANCED
        candidateFrames = 0
    }

    private fun classifyBestProfile(peakBassDb: Float, punchiness: Float): AutoBassProfile {
        val e = bandEnergyEma
        // 10 bands: 0=20, 1=28, 2=36, 3=45, 4=55, 5=70, 6=85, 7=105, 8=130, 9=165 Hz
        val subEnergy = (e[0] + e[1] + e[2]) / 3f
        val lowBassEnergy = (e[2] + e[3] + e[4]) / 3f
        val kickEnergy = (e[4] + e[5] + e[6]) / 3f
        val midBassEnergy = (e[6] + e[7] + e[8] + e[9]) / 4f
        val lowSum = (e[0] + e[1] + e[2] + e[3]) / 4f
        val upperSum = midBassEnergy

        val maxBandEnergy = e.maxOrNull() ?: 0f
        val candidate = when {
            punchiness < 0.28f && (peakBassDb < -14f || maxBandEnergy < 0.45f) ->
                AutoBassProfile.WARM
            subEnergy > kickEnergy * 1.15f && subEnergy > midBassEnergy * 1.35f && lowSum > upperSum * 1.55f ->
                AutoBassProfile.ONLY_SUBBASS
            lowBassEnergy > midBassEnergy * 1.25f && subEnergy >= kickEnergy * 0.90f && punchiness < 0.65f ->
                AutoBassProfile.DEEP_BASS
            kickEnergy >= subEnergy * 0.88f && kickEnergy >= midBassEnergy * 1.05f && punchiness >= 0.55f ->
                AutoBassProfile.KICK_PUNCH
            kickEnergy >= subEnergy * 0.92f && kickEnergy >= midBassEnergy * 1.05f ->
                AutoBassProfile.KICK_BASS
            midBassEnergy > subEnergy * 1.20f && midBassEnergy > kickEnergy * 1.02f ->
                AutoBassProfile.MID_BASS
            else -> AutoBassProfile.BALANCED
        }

        if (candidate == candidateProfile) {
            candidateFrames++
        } else {
            candidateProfile = candidate
            candidateFrames = 1
        }

        val requiredFrames = if (activeFrameCount < 35) 10 else 45
        if (candidateFrames >= requiredFrames) {
            autoResolvedProfile = candidateProfile
        }
        return autoResolvedProfile
    }

    fun update(
        bandDbs: FloatArray,
        peakBassDb: Float,
        dynamicSpanDb: Float,
        profile: AutoBassProfile,
        timestampMs: Long
    ): FullAutoAdaptation {
        if (peakBassDb <= SILENCE_GATE_DB) {
            lastUpdateMs = timestampMs
            return currentSnapshot(profile)
        }

        val dtMs = if (lastUpdateMs < 0L) 40f else (timestampMs - lastUpdateMs).coerceIn(1L, 400L).toFloat()
        lastUpdateMs = timestampMs

        val normBands = FloatArray(bandCount) { i ->
            ((bandDbs[i] - BassEngineConfig.MIN_DB) /
                (BassEngineConfig.MAX_DB - BassEngineConfig.MIN_DB)).coerceIn(0f, 1f)
        }

        if (activeFrameCount == 0) {
            for (i in 0 until bandCount) {
                bandEnergyEma[i] = normBands[i]
                fastBandEma[i] = normBands[i]
            }
        } else {
            val fastAlpha = 1f - exp(-dtMs / 400f)
            val songTau = if (activeFrameCount < 50) 550f else 3500f
            val songAlpha = 1f - exp(-dtMs / songTau)

            var totalDiff = 0f
            for (i in 0 until bandCount) {
                fastBandEma[i] += fastAlpha * (normBands[i] - fastBandEma[i])
                totalDiff += abs(fastBandEma[i] - bandEnergyEma[i])
            }
            val meanDiff = totalDiff / bandCount

            if (activeFrameCount > 60 && meanDiff > SHIFT_THRESHOLD_NORM) {
                sustainedShiftFrames++
                if (sustainedShiftFrames >= SHIFT_DETECT_FRAMES) {
                    reset()
                    for (i in 0 until bandCount) {
                        bandEnergyEma[i] = normBands[i]
                        fastBandEma[i] = normBands[i]
                    }
                    activeFrameCount = 1
                    return currentSnapshot(profile)
                }
            } else {
                sustainedShiftFrames = (sustainedShiftFrames - 1).coerceAtLeast(0)
            }

            for (i in 0 until bandCount) {
                bandEnergyEma[i] += songAlpha * (normBands[i] - bandEnergyEma[i])
            }
        }
        activeFrameCount++

        val punchiness = ((dynamicSpanDb - 6f) / 14f).coerceIn(0f, 1f)
        val resolvedProfile = if (profile == AutoBassProfile.AUTO) {
            classifyBestProfile(peakBassDb, punchiness)
        } else {
            profile
        }

        val profileWeights = profileBandWeights(resolvedProfile)
        val maxBand = bandEnergyEma.maxOrNull()?.coerceAtLeast(0.08f) ?: 0.08f

        val targetBoosts = FloatArray(bandCount) { i ->
            val relWeight = (bandEnergyEma[i] / maxBand).coerceIn(0f, 1f)
            val shaped = (26f + relWeight * 74f) * profileWeights[i]
            shaped.coerceIn(0f, 100f)
        }

        val (attackBias, releaseBias) = profileEnvelopeBiases(resolvedProfile)
        val targetAttack = (34f - punchiness * 20f + attackBias).coerceIn(8f, 65f)
        val targetRelease = (255f - punchiness * 125f + releaseBias).coerceIn(75f, 420f)

        val adaptTau = if (activeFrameCount < 45) 400f else 1800f
        val adaptAlpha = 1f - exp(-dtMs / adaptTau)
        for (i in 0 until bandCount) {
            adaptedBoosts[i] += adaptAlpha * (targetBoosts[i] - adaptedBoosts[i])
        }
        adaptedAttackMs += adaptAlpha * (targetAttack - adaptedAttackMs)
        adaptedReleaseMs += adaptAlpha * (targetRelease - adaptedReleaseMs)

        val label = when {
            activeFrameCount < CALIBRATION_FRAMES -> "Kalibriere (${profile.displayName})…"
            profile == AutoBassProfile.AUTO -> "Auto EQ → ${resolvedProfile.displayName}"
            else -> profile.displayName
        }

        return FullAutoAdaptation(
            controlPoints = frequencies.mapIndexed { idx, hz ->
                FrequencyControlPoint(hz, adaptedBoosts[idx].coerceIn(0f, 100f))
            },
            attackMs = adaptedAttackMs,
            releaseMs = adaptedReleaseMs,
            signatureLabel = label
        )
    }

    private fun currentSnapshot(profile: AutoBassProfile): FullAutoAdaptation {
        val label = when {
            activeFrameCount < CALIBRATION_FRAMES -> "Warte (${profile.displayName})…"
            profile == AutoBassProfile.AUTO -> "Auto EQ → ${autoResolvedProfile.displayName} • Stille"
            else -> "${profile.displayName} • Stille"
        }
        return FullAutoAdaptation(
            controlPoints = frequencies.mapIndexed { idx, hz ->
                FrequencyControlPoint(hz, adaptedBoosts[idx].coerceIn(0f, 100f))
            },
            attackMs = adaptedAttackMs,
            releaseMs = adaptedReleaseMs,
            signatureLabel = label
        )
    }

    private fun profileBandWeights(profile: AutoBassProfile): FloatArray = when (profile) {
        AutoBassProfile.AUTO, AutoBassProfile.BALANCED ->
            floatArrayOf(0.95f, 0.96f, 0.95f, 0.90f, 0.84f, 0.72f, 0.58f, 0.42f, 0.25f, 0.12f)
        AutoBassProfile.ONLY_SUBBASS ->
            floatArrayOf(1.00f, 1.00f, 0.96f, 0.85f, 0.30f, 0.08f, 0.00f, 0.00f, 0.00f, 0.00f)
        AutoBassProfile.DEEP_BASS ->
            floatArrayOf(1.00f, 1.00f, 0.98f, 0.90f, 0.72f, 0.48f, 0.28f, 0.14f, 0.04f, 0.00f)
        AutoBassProfile.KICK_BASS ->
            floatArrayOf(0.50f, 0.68f, 0.86f, 0.96f, 1.00f, 0.92f, 0.76f, 0.42f, 0.18f, 0.06f)
        AutoBassProfile.KICK_PUNCH ->
            floatArrayOf(0.38f, 0.58f, 0.80f, 0.95f, 1.00f, 0.96f, 0.82f, 0.45f, 0.18f, 0.05f)
        AutoBassProfile.MID_BASS ->
            floatArrayOf(0.18f, 0.28f, 0.44f, 0.62f, 0.80f, 0.96f, 1.00f, 0.92f, 0.68f, 0.38f)
        AutoBassProfile.WARM ->
            floatArrayOf(0.82f, 0.88f, 0.92f, 0.92f, 0.88f, 0.82f, 0.74f, 0.60f, 0.42f, 0.22f)
    }

    private fun profileEnvelopeBiases(profile: AutoBassProfile): Pair<Float, Float> = when (profile) {
        AutoBassProfile.AUTO, AutoBassProfile.BALANCED -> 0f to 0f
        AutoBassProfile.ONLY_SUBBASS -> 4f to 40f
        AutoBassProfile.DEEP_BASS -> 6f to 65f
        AutoBassProfile.KICK_BASS -> -6f to -45f
        AutoBassProfile.KICK_PUNCH -> -12f to -85f
        AutoBassProfile.MID_BASS -> -4f to -25f
        AutoBassProfile.WARM -> 14f to 95f
    }

    private fun defaultBaseBoost(index: Int): Float = when (index) {
        0 -> 88f
        1 -> 88f
        2 -> 85f
        3 -> 80f
        4 -> 72f
        5 -> 58f
        6 -> 44f
        7 -> 28f
        8 -> 16f
        else -> 8f
    }
}

/**
 * Pure Kotlin real-time DSP engine that maps Android Visualizer FFT bytes
 * onto a 10-band boost curve + 10-point multipoint threshold curve (Auto/Boost/Kick/Soft or Manual)
 * with Attack/Release envelope smoothing.
 */
class FrequencyBoostEngine(
    initialConfig: BassEngineConfig = BassEngineConfig()
) {
    companion object {
        // Exact full-scale FFT magnitude for signed 8-bit real/imag pairs: hypot(128, 128)
        private const val MAX_FFT_MAGNITUDE = 181.01933f
        private const val DISPLAY_BIN_COUNT = 37 // 20 Hz .. 200 Hz in 5 Hz steps
    }

    @Volatile
    private var config: BassEngineConfig = initialConfig

    private val thresholdController = MultipointThresholdController(DEFAULT_CONTROL_FREQUENCIES_HZ.size)
    private val fullAutoAdapter = FullAutoSignatureAdapter()
    private var envelopeValue: Float = 0f
    private var lastTimestampMs: Long = -1L

    // Pre-allocated primitive FFT scratch buffers (eliminates per-frame ArrayList boxing & FloatArray GC churn)
    private val rawFreqsBuf = FloatArray(64)
    private val rawDbsBuf = FloatArray(64)
    private val binFreqsBuf = FloatArray(DISPLAY_BIN_COUNT) { i -> BassEngineConfig.SPECTRUM_MIN_HZ + i * 5f }
    private val binDbsBuf = FloatArray(DISPLAY_BIN_COUNT)
    private val bandDbsBuf = FloatArray(DEFAULT_CONTROL_FREQUENCIES_HZ.size)
    private val prevBassDbsBuf = FloatArray(8) { BassEngineConfig.MIN_DB }
    private var hasPrevBassDbs = false
    private var fluxEma = 0f
    private var stabilizerPeakEma = 75f
    private var aftershockLevel = 0f
    private var aftershockTsMs = -1L
    private var subHoldEma = 0f
    @Volatile
    private var headsetBatteryPercent: Int? = null

    fun setBatteryPercent(percent: Int?) {
        headsetBatteryPercent = percent?.coerceIn(0, 100)
    }

    fun lowBatteryScaleFactor(): Float {
        if (!config.hapticProtectionEnabled) return 1f
        val bat = headsetBatteryPercent ?: return 1f
        if (bat > 25) return 1f
        val frac = ((bat.coerceIn(5, 25) - 5) / 20f).coerceIn(0f, 1f)
        return 0.55f + frac * 0.45f
    }

    fun updateConfig(newConfig: BassEngineConfig) {
        config = newConfig.copy(
            controlPoints = newConfig.controlPoints.sortedBy { it.frequencyHz },
            thresholdPoints = newConfig.thresholdPoints.sortedBy { it.frequencyHz }
        )
    }

    fun getConfig(): BassEngineConfig = config

    fun resetEnvelope() {
        envelopeValue = 0f
        lastTimestampMs = -1L
        hasPrevBassDbs = false
        fluxEma = 0f
        stabilizerPeakEma = 75f
        aftershockLevel = 0f
        aftershockTsMs = -1L
        subHoldEma = 0f
        thresholdController.reset()
        fullAutoAdapter.reset()
    }

    fun onNewSongDetected() {
        thresholdController.reset()
        fullAutoAdapter.reset()
    }

    fun interpolateBoostAt(
        frequencyHz: Float,
        controlPoints: List<FrequencyControlPoint> = config.controlPoints
    ): Float {
        if (controlPoints.isEmpty()) return 0f
        if (frequencyHz < BassEngineConfig.SPECTRUM_MIN_HZ || frequencyHz > BassEngineConfig.SPECTRUM_MAX_HZ) {
            return 0f
        }

        val first = controlPoints.first()
        val last = controlPoints.last()
        if (frequencyHz <= first.frequencyHz) return first.boostPercent.coerceIn(0f, 100f)
        if (frequencyHz >= last.frequencyHz) {
            val span = (BassEngineConfig.SPECTRUM_MAX_HZ - last.frequencyHz).coerceAtLeast(1f)
            val fraction = ((BassEngineConfig.SPECTRUM_MAX_HZ - frequencyHz) / span).coerceIn(0f, 1f)
            return (last.boostPercent * fraction).coerceIn(0f, 100f)
        }

        for (i in 0 until controlPoints.lastIndex) {
            val left = controlPoints[i]
            val right = controlPoints[i + 1]
            if (frequencyHz in left.frequencyHz..right.frequencyHz) {
                val span = (right.frequencyHz - left.frequencyHz).coerceAtLeast(0.001f)
                val t = (frequencyHz - left.frequencyHz) / span
                return (left.boostPercent + t * (right.boostPercent - left.boostPercent)).coerceIn(0f, 100f)
            }
        }
        return 0f
    }

    fun interpolateThresholdAt(
        frequencyHz: Float,
        thresholdPoints: List<FrequencyControlPoint> = config.thresholdPoints
    ): Float {
        if (thresholdPoints.isEmpty()) return config.thresholdDb
        val first = thresholdPoints.first()
        val last = thresholdPoints.last()
        if (frequencyHz <= first.frequencyHz) {
            return first.boostPercent.coerceIn(BassEngineConfig.MIN_THRESHOLD_DB, BassEngineConfig.MAX_THRESHOLD_DB)
        }
        if (frequencyHz >= last.frequencyHz) {
            return last.boostPercent.coerceIn(BassEngineConfig.MIN_THRESHOLD_DB, BassEngineConfig.MAX_THRESHOLD_DB)
        }
        for (i in 0 until thresholdPoints.lastIndex) {
            val left = thresholdPoints[i]
            val right = thresholdPoints[i + 1]
            if (frequencyHz in left.frequencyHz..right.frequencyHz) {
                val span = (right.frequencyHz - left.frequencyHz).coerceAtLeast(0.001f)
                val t = (frequencyHz - left.frequencyHz) / span
                return (left.boostPercent + t * (right.boostPercent - left.boostPercent))
                    .coerceIn(BassEngineConfig.MIN_THRESHOLD_DB, BassEngineConfig.MAX_THRESHOLD_DB)
            }
        }
        return config.thresholdDb
    }

    fun processFft(
        fft: ByteArray,
        samplingRateMilliHz: Int,
        timestampMs: Long,
        includeDisplayBins: Boolean = true
    ): EngineAnalysisFrame {
        val currentConfig = config
        val n = fft.size
        if (n < 4 || samplingRateMilliHz <= 0) {
            return emptyFrame(currentConfig)
        }

        val sampleRateHz = samplingRateMilliHz / 1000.0
        val binResolutionHz = sampleRateHz / n.toDouble()
        val halfN = n / 2

        var rawCount = 0
        val dcMag = abs(fft[0].toFloat()) * 0.25f
        rawFreqsBuf[rawCount] = 0f
        rawDbsBuf[rawCount] = magnitudeToDb(dcMag)
        rawCount++

        for (k in 1 until halfN) {
            if (rawCount >= rawFreqsBuf.size) break
            val freqHz = (k * binResolutionHz).toFloat()
            val real = fft[2 * k].toFloat()
            val imag = fft[2 * k + 1].toFloat()
            val magnitude = hypot(real, imag)
            val db = magnitudeToDb(magnitude)

            rawFreqsBuf[rawCount] = freqHz
            rawDbsBuf[rawCount] = db
            rawCount++
            if (freqHz > 260f) break
        }

        val binFreqs = binFreqsBuf
        val binDbs = binDbsBuf
        var peakDb = BassEngineConfig.MIN_DB

        for (i in 0 until DISPLAY_BIN_COUNT) {
            val freqHz = binFreqs[i]
            val db = interpolateDbFromRawBins(freqHz, rawFreqsBuf, rawDbsBuf, rawCount)
            binDbs[i] = db
            if (db > peakDb) peakDb = db
        }

        val bandDbs = bandDbsBuf
        for (idx in DEFAULT_CONTROL_FREQUENCIES_HZ.indices) {
            bandDbs[idx] = interpolateDbFromRawBins(DEFAULT_CONTROL_FREQUENCIES_HZ[idx], rawFreqsBuf, rawDbsBuf, rawCount)
        }

        // 1. Multipoint 10-band Threshold (Auto/Boost/Kick/Soft vs Manual)
        val effectiveThresholdPoints: List<FrequencyControlPoint>
        val effectiveThresholdAvg: Float
        val thrModeLabel: String?
        val outputScale: Float
        val resolvedMode: ThresholdMode?
        var songResetFromSilence = false

        if (currentConfig.isAutoThresholdActive) {
            val res = thresholdController.update(
                bandDbs = bandDbs,
                peakBassDb = peakDb,
                requestedMode = currentConfig.thresholdMode,
                sensitivity = currentConfig.autoThresholdSensitivity,
                timestampMs = timestampMs
            )
            songResetFromSilence = res.didSongReset
            resolvedMode = res.resolvedMode
            outputScale = res.outputScale
            effectiveThresholdPoints = DEFAULT_CONTROL_FREQUENCIES_HZ.mapIndexed { i, hz ->
                FrequencyControlPoint(hz, res.bandThresholdsDb[i])
            }
            effectiveThresholdAvg = res.bandThresholdsDb.average().toFloat()
            val resolvedLabel = if (res.resolvedMode == ThresholdMode.FPM && res.pickedFrequenciesHz.isNotEmpty()) {
                "FPM (${res.pickedFrequenciesHz.joinToString("/")} Hz)"
            } else {
                res.resolvedMode.displayName
            }
            thrModeLabel = if (currentConfig.thresholdMode == ThresholdMode.AUTO) {
                "AUTO → $resolvedLabel"
            } else {
                resolvedLabel
            }
        } else {
            resolvedMode = null
            outputScale = 1.0f
            thrModeLabel = null
            effectiveThresholdPoints = currentConfig.thresholdPoints.ifEmpty {
                DEFAULT_CONTROL_FREQUENCIES_HZ.map { FrequencyControlPoint(it, currentConfig.thresholdDb) }
            }
            effectiveThresholdAvg = effectiveThresholdPoints.map { it.boostPercent }.average().toFloat()
        }

        if (songResetFromSilence) {
            fullAutoAdapter.reset()
        }

        // 2. Curve + Envelope
        val effectiveControlPoints: List<FrequencyControlPoint>
        var effectiveAttackMs: Float
        var effectiveReleaseMs: Float
        val signatureLabel: String?

        if (currentConfig.isFullAutoActive) {
            val adapted = fullAutoAdapter.update(
                bandDbs = bandDbs,
                peakBassDb = peakDb,
                dynamicSpanDb = thresholdController.recentDynamicSpanDb(),
                profile = currentConfig.autoProfile,
                timestampMs = timestampMs
            )
            effectiveControlPoints = adapted.controlPoints
            effectiveAttackMs = adapted.attackMs
            effectiveReleaseMs = adapted.releaseMs
            signatureLabel = adapted.signatureLabel
        } else {
            effectiveControlPoints = currentConfig.controlPoints
            effectiveAttackMs = currentConfig.attackMs
            effectiveReleaseMs = currentConfig.releaseMs
            signatureLabel = null
        }

        when (resolvedMode) {
            ThresholdMode.SOFT -> {
                effectiveAttackMs = effectiveAttackMs.coerceAtLeast(46f)
                effectiveReleaseMs = effectiveReleaseMs.coerceAtLeast(260f)
            }
            ThresholdMode.KICK -> {
                effectiveAttackMs = effectiveAttackMs.coerceAtMost(14f)
                effectiveReleaseMs = effectiveReleaseMs.coerceAtMost(130f)
            }
            else -> {}
        }

        // 3. Evaluate each bin against its frequency-specific threshold with punchy 14 dB headroom
        val displayBins = if (includeDisplayBins) ArrayList<SpectrumBin>(DISPLAY_BIN_COUNT) else null
        var maxWeightedLevel = 0f
        var weightedEnergySum = 0f
        var activeBinCount = 0
        var dominantFreq = 0f

        for (i in 0 until DISPLAY_BIN_COUNT) {
            val freqHz = binFreqs[i]
            val db = binDbs[i]
            val boost = interpolateBoostAt(freqHz, effectiveControlPoints)
            val binThr = interpolateThresholdAt(freqHz, effectiveThresholdPoints)

            val aboveThreshold = db > binThr && boost > 0.5f
            val weighted = if (aboveThreshold) {
                val headroom = (BassEngineConfig.MAX_DB - binThr).coerceIn(3.5f, 14f)
                val excess = ((db - binThr) / headroom).coerceIn(0f, 1f)
                excess * boost * outputScale
            } else {
                0f
            }

            if (weighted > 0f) {
                weightedEnergySum += weighted
                activeBinCount++
                if (weighted > maxWeightedLevel) {
                    maxWeightedLevel = weighted
                    dominantFreq = freqHz
                }
            }

            if (displayBins != null) {
                val normalized = ((db - BassEngineConfig.MIN_DB) /
                    (BassEngineConfig.MAX_DB - BassEngineConfig.MIN_DB)).coerceIn(0f, 1f)

                displayBins.add(
                    SpectrumBin(
                        frequencyHz = freqHz,
                        db = db,
                        normalizedLevel = normalized,
                        curveBoostPercent = boost,
                        thresholdDb = binThr,
                        isTriggering = aboveThreshold
                    )
                )
            }
        }

        val meanActive = if (activeBinCount > 0) weightedEnergySum / activeBinCount else 0f
        val dspScale = if (currentConfig.dspBassBoost) 1.15f else 1f
        val finalReleaseMs = if (currentConfig.spatial3dEnabled) {
            (effectiveReleaseMs * 1.22f).coerceAtMost(BassEngineConfig.MAX_RELEASE_MS)
        } else {
            effectiveReleaseMs
        }
        var rawTarget = ((maxWeightedLevel * 0.85f + meanActive * 0.15f) * dspScale).coerceIn(0f, 100f)

        // 4. Optional Smart Haptic DSP Enhancers (zero per-frame allocations)
        val bassLimit = minOf(8, bandDbs.size)
        var posFlux = 0f
        if (hasPrevBassDbs) {
            var fluxSum = 0f
            for (b in 0 until bassLimit) {
                val diff = bandDbs[b] - prevBassDbsBuf[b]
                if (diff > 0f) fluxSum += diff
            }
            posFlux = fluxSum / bassLimit
        }
        for (b in 0 until bassLimit) {
            prevBassDbsBuf[b] = bandDbs[b]
        }
        hasPrevBassDbs = true
        fluxEma = fluxEma * 0.88f + posFlux * 0.12f

        if (currentConfig.onsetDropBoost && rawTarget > 5f) {
            val fluxSpike = (posFlux - fluxEma * 1.15f).coerceAtLeast(0f)
            val sensThr = currentConfig.onsetSensitivity.coerceIn(0.5f, 3.5f)
            val maxBoost = currentConfig.onsetBoostStrength.coerceIn(5f, 35f)
            if (fluxSpike > sensThr) {
                rawTarget = (rawTarget + ((fluxSpike - sensThr * 0.5f) * 3.6f).coerceAtMost(maxBoost))
                    .coerceAtMost(100f)
            } else if (posFlux < 0.6f && rawTarget < 65f) {
                rawTarget *= 0.90f
            }
        }

        if (currentConfig.hapticStabilizer && rawTarget > 6f) {
            stabilizerPeakEma = if (rawTarget > stabilizerPeakEma) {
                stabilizerPeakEma * 0.85f + rawTarget * 0.15f
            } else {
                stabilizerPeakEma * 0.992f + rawTarget * 0.008f
            }
            val targetPct = currentConfig.stabilizerTarget.coerceIn(60f, 100f)
            val maxGain = currentConfig.stabilizerMaxGain.coerceIn(1.0f, 2.0f)
            val stabGain = (targetPct / stabilizerPeakEma.coerceAtLeast(30f)).coerceIn(0.70f, maxGain)
            rawTarget = (rawTarget * stabGain).coerceAtMost(100f)
        }

        if (currentConfig.explosionAftershock) {
            var subPeakDb = BassEngineConfig.MIN_DB
            val subCount = minOf(5, bandDbs.size)
            for (b in 0 until subCount) {
                if (bandDbs[b] > subPeakDb) subPeakDb = bandDbs[b]
            }
            val trigThr = currentConfig.aftershockThreshold.coerceIn(55f, 90f)
            val decayMs = currentConfig.aftershockDecayMs.coerceIn(150f, 900f)
            if (rawTarget >= trigThr && subPeakDb > -14f && posFlux >= 2.0f) {
                aftershockLevel = maxOf(aftershockLevel, (rawTarget * 0.92f).coerceAtMost(94f))
                aftershockTsMs = timestampMs
            } else if (aftershockLevel > 1f && aftershockTsMs >= 0L) {
                val dtAfter = (timestampMs - aftershockTsMs).coerceIn(1L, 250L).toFloat()
                aftershockTsMs = timestampMs
                aftershockLevel *= exp(-dtAfter / decayMs)
                if (aftershockLevel < 2f) aftershockLevel = 0f
            }
            rawTarget = maxOf(rawTarget, aftershockLevel)
        }

        // 5. Haptic Safety Limiter (20-45 Hz sustained clipping protection) & Low-Battery Scaling
        if (currentConfig.hapticProtectionEnabled) {
            var sub20To45Peak = BassEngineConfig.MIN_DB
            val subEnd = minOf(4, bandDbs.size) // 20, 28, 36, 45 Hz
            for (b in 0 until subEnd) {
                if (bandDbs[b] > sub20To45Peak) sub20To45Peak = bandDbs[b]
            }
            val subNorm = ((sub20To45Peak - (-40f)) / 40f).coerceIn(0f, 1f)
            subHoldEma = subHoldEma * 0.90f + subNorm * 0.10f
            if (rawTarget > 72f && subHoldEma > 0.65f) {
                rawTarget = (72f + (rawTarget - 72f) * 0.42f).coerceAtMost(86f)
            }
            val batScale = lowBatteryScaleFactor()
            if (batScale < 0.999f) {
                rawTarget = (rawTarget * batScale).coerceIn(0f, 100f)
            }
        }

        val smoothed = applyEnvelope(rawTarget, timestampMs, effectiveAttackMs, finalReleaseMs)
        val outputInt = smoothed.roundToInt().coerceIn(0, 100)

        return EngineAnalysisFrame(
            targetLevel = outputInt,
            rawTargetLevel = rawTarget,
            peakDb = peakDb,
            effectiveThresholdDb = effectiveThresholdAvg,
            effectiveThresholdPoints = effectiveThresholdPoints,
            activeThresholdModeLabel = thrModeLabel,
            effectiveAttackMs = effectiveAttackMs,
            effectiveReleaseMs = effectiveReleaseMs,
            effectiveControlPoints = effectiveControlPoints,
            detectedSignatureLabel = signatureLabel,
            dominantFrequencyHz = dominantFreq,
            displaySpectrum = displayBins ?: emptyList()
        )
    }

    private fun applyEnvelope(
        rawTarget: Float,
        timestampMs: Long,
        attackMs: Float,
        releaseMs: Float
    ): Float {
        if (lastTimestampMs < 0L) {
            lastTimestampMs = timestampMs
            envelopeValue = rawTarget
            return envelopeValue
        }

        val dtMs = (timestampMs - lastTimestampMs).coerceIn(1L, 250L).toFloat()
        lastTimestampMs = timestampMs

        val timeConstantMs = if (rawTarget > envelopeValue) {
            attackMs.coerceAtLeast(1f)
        } else {
            releaseMs.coerceAtLeast(1f)
        }

        val alpha = 1f - exp(-dtMs / timeConstantMs)
        envelopeValue += alpha * (rawTarget - envelopeValue)

        if (rawTarget == 0f && envelopeValue < 0.75f) {
            envelopeValue = 0f
        }
        return envelopeValue.coerceIn(0f, 100f)
    }

    private fun magnitudeToDb(magnitude: Float): Float {
        if (magnitude <= 0.001f) return BassEngineConfig.MIN_DB
        val ratio = (magnitude / MAX_FFT_MAGNITUDE).coerceAtLeast(1e-4f)
        return (20.0 * log10(ratio.toDouble())).toFloat()
            .coerceIn(BassEngineConfig.MIN_DB, BassEngineConfig.MAX_DB)
    }

    private fun interpolateDbFromRawBins(
        targetFreq: Float,
        freqs: FloatArray,
        dbs: FloatArray,
        count: Int
    ): Float {
        if (count <= 0) return BassEngineConfig.MIN_DB
        if (targetFreq <= freqs[0]) return dbs[0]
        if (targetFreq >= freqs[count - 1]) return dbs[count - 1]

        for (i in 0 until count - 1) {
            val f0 = freqs[i]
            val f1 = freqs[i + 1]
            if (targetFreq in f0..f1) {
                val span = (f1 - f0).coerceAtLeast(0.001f)
                val t = (targetFreq - f0) / span
                return dbs[i] + t * (dbs[i + 1] - dbs[i])
            }
        }
        return BassEngineConfig.MIN_DB
    }

    private fun emptyFrame(currentConfig: BassEngineConfig): EngineAnalysisFrame {
        val thrPts = currentConfig.thresholdPoints.ifEmpty {
            DEFAULT_CONTROL_FREQUENCIES_HZ.map { FrequencyControlPoint(it, currentConfig.thresholdDb) }
        }
        val bins = (0 until DISPLAY_BIN_COUNT).map { i ->
            val f = BassEngineConfig.SPECTRUM_MIN_HZ + i * 5f
            SpectrumBin(
                frequencyHz = f,
                db = BassEngineConfig.MIN_DB,
                normalizedLevel = 0f,
                curveBoostPercent = interpolateBoostAt(f, currentConfig.controlPoints),
                thresholdDb = interpolateThresholdAt(f, thrPts),
                isTriggering = false
            )
        }
        return EngineAnalysisFrame(
            targetLevel = 0,
            rawTargetLevel = 0f,
            peakDb = BassEngineConfig.MIN_DB,
            effectiveThresholdDb = currentConfig.thresholdDb,
            effectiveThresholdPoints = thrPts,
            activeThresholdModeLabel = if (currentConfig.isAutoThresholdActive) currentConfig.thresholdMode.displayName else null,
            effectiveAttackMs = currentConfig.attackMs,
            effectiveReleaseMs = currentConfig.releaseMs,
            effectiveControlPoints = currentConfig.controlPoints,
            detectedSignatureLabel = if (currentConfig.isFullAutoActive) "Warte auf Song…" else null,
            dominantFrequencyHz = 0f,
            displaySpectrum = bins
        )
    }
}
