package com.crusher.basscontrol.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Audio-plane low-frequency haptic pulse synthesizer for Android (AudioTrack stereo 16-bit PCM).
 * Coordinates with live FFT bass control via Smart Priority ([isOverrideActive]) so alerts,
 * resonance sweeps, L/R stereo tests, metronome ticks, and timer alerts cleanly pulse the
 * Crusher ANC 2 transducers at a gentle -14 dB output level.
 */
class HapticPulsePlayer(
    private val setHapticLevel: (level: Int, force: Boolean) -> Unit,
    private val onStatusChanged: (String) -> Unit = {}
) {
    companion object {
        private const val TAG = "HapticPulsePlayer"
        private const val SAMPLE_RATE = 48_000
        private const val PULSE_AMPLITUDE = 0.20f // ~ -14 dB gentle audio level
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val playMutex = Mutex()

    @Volatile
    private var overrideUntilElapsedMs: Long = 0L

    private var metronomeJob: Job? = null
    private var timerJob: Job? = null
    private var demoLoopTrack: AudioTrack? = null
    @Volatile
    private var activeDemoLoop: String? = null

    val isDemoLoopRunning: Boolean
        get() = activeDemoLoop != null

    fun startDemoLoop(loopKind: String) {
        stopDemoLoop()
        val pcm = synthesizeDemoLoop(loopKind)
        val byteLen = pcm.size * 2
        val frames = pcm.size / 2
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(byteLen)
        try {
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(pcm, 0, pcm.size)
            track.setLoopPoints(0, frames, -1)
            track.play()
            demoLoopTrack = track
            activeDemoLoop = loopKind
        } catch (e: Exception) {
            Log.w(TAG, "Demo loop start failed: ${e.message}")
            stopDemoLoop()
        }
    }

    fun stopDemoLoop() {
        activeDemoLoop = null
        try {
            demoLoopTrack?.stop()
            demoLoopTrack?.release()
        } catch (_: Exception) {
        }
        demoLoopTrack = null
    }

    /**
     * Synthesizes a seamless 2.0 s stereo PCM demo bass loop:
     * - "sub_drop": Sub-Bass Drop (20-45 Hz)
     * - "punchy_kick": Punchy Kick (55-90 Hz)
     * - "warm_mid": Warm Mid-Bass (105-165 Hz)
     */
    private fun synthesizeDemoLoop(kind: String): ShortArray {
        val durationSec = 2.0
        val frames = (SAMPLE_RATE * durationSec).toInt()
        val out = ShortArray(frames * 2)
        val beatSec = 0.5 // 120 BPM (4 beats per 2.0 s loop -> seamless!)

        for (i in 0 until frames) {
            val t = i.toDouble() / SAMPLE_RATE
            val beatT = t % beatSec
            val sample = when (kind) {
                "punchy_kick" -> {
                    // Tight 55-90 Hz pitch-drop kick every 0.5 s
                    val env = kotlin.math.exp(-beatT * 10.5)
                    val f = 56.0 + 34.0 * kotlin.math.exp(-beatT * 28.0)
                    (sin(2.0 * PI * f * beatT) * env * 0.45).toFloat()
                }
                "warm_mid" -> {
                    // Warm 115-150 Hz pulsing bassline + soft vocal-range harmonic
                    val env = 0.35 + 0.65 * kotlin.math.exp(-beatT * 5.0)
                    val base = sin(2.0 * PI * 120.0 * t) * 0.65 + sin(2.0 * PI * 150.0 * t) * 0.35
                    (base * env * 0.36).toFloat()
                }
                else -> {
                    // "sub_drop": Deep 34 Hz + 42 Hz sub-bass drop
                    val halfT = t % 1.0
                    val env = if (halfT < 0.04) halfT / 0.04 else kotlin.math.exp(-(halfT - 0.04) * 2.4)
                    val sub = sin(2.0 * PI * 34.0 * t) * 0.70 + sin(2.0 * PI * 42.0 * t) * 0.30
                    (sub * env * 0.48).toFloat()
                }
            }
            val s = (sample * 32767f).roundToInt().coerceIn(-32767, 32767).toShort()
            out[i * 2] = s
            out[i * 2 + 1] = s
        }
        return out
    }

    val isOverrideActive: Boolean
        get() = SystemClock.elapsedRealtime() < overrideUntilElapsedMs

    val isMetronomeRunning: Boolean
        get() = metronomeJob?.isActive == true

    private fun beginOverride(durationMs: Long) {
        val until = SystemClock.elapsedRealtime() + durationMs
        if (until > overrideUntilElapsedMs) {
            overrideUntilElapsedMs = until
        }
    }

    fun triggerPulse(
        freqHz: Float = 45f,
        durationMs: Int = 240,
        intensity: Int = 85,
        pan: Float = 0f,
        repeat: Int = 1,
        gapMs: Int = 120,
        label: String? = null
    ) {
        scope.launch {
            if (!playMutex.tryLock()) return@launch
            try {
                val totalMs = (durationMs * repeat + gapMs * (repeat - 1).coerceAtLeast(0)) + 260L
                beginOverride(totalMs)
                if (!label.isNullOrBlank()) onStatusChanged(label)
                val pcm = synthesizePulse(freqHz, durationMs, pan)
                val clamped = intensity.coerceIn(0, 100)
                for (idx in 0 until repeat) {
                    setHapticLevel(clamped, true)
                    delay(55L)
                    playStereoPcm(pcm)
                    if (idx + 1 < repeat) {
                        setHapticLevel(0, true)
                        delay(gapMs.toLong())
                    }
                }
                setHapticLevel(0, true)
            } finally {
                playMutex.unlock()
            }
        }
    }

    fun runResonanceSweep(
        intensity: Int = 85,
        pan: Float = 0f,
        onSweepFreqChanged: (Int) -> Unit = {}
    ) {
        scope.launch {
            if (!playMutex.tryLock()) return@launch
            var trackerJob: Job? = null
            try {
                val durationSec = 3.5f
                val durationMs = (durationSec * 1000f).toLong()
                beginOverride(durationMs + 500L)
                onStatusChanged("Sweep: 20 Hz")
                onSweepFreqChanged(20)
                val pcm = synthesizeSweep(20f, 120f, durationSec, pan = pan)
                setHapticLevel(intensity.coerceIn(0, 100), true)
                delay(60L)

                trackerJob = scope.launch {
                    val t0 = SystemClock.elapsedRealtime()
                    while (isActive) {
                        val elapsed = SystemClock.elapsedRealtime() - t0
                        val frac = (elapsed.toDouble() / durationMs.toDouble()).coerceIn(0.0, 1.0)
                        val curHz = (20.0 * (120.0 / 20.0).pow(frac)).roundToInt()
                        onStatusChanged("Sweep: $curHz Hz")
                        onSweepFreqChanged(curHz)
                        if (frac >= 1.0) break
                        delay(55L)
                    }
                }

                playStereoPcm(pcm)
                trackerJob.cancel()
                setHapticLevel(0, true)
                onSweepFreqChanged(0)
                onStatusChanged("Sweep fertig")
            } finally {
                trackerJob?.cancel()
                onSweepFreqChanged(0)
                playMutex.unlock()
            }
        }
    }

    fun runLrStereoTest(freqHz: Float = 45f, intensity: Int = 90) {
        scope.launch {
            if (!playMutex.tryLock()) return@launch
            try {
                beginOverride(1_900L)
                val clamped = intensity.coerceIn(0, 100)
                setHapticLevel(clamped, true)
                delay(60L)
                onStatusChanged("L/R Test: Links (${freqHz.roundToInt()} Hz)…")
                playStereoPcm(synthesizePulse(freqHz, 420, pan = -1f))
                delay(350L)
                onStatusChanged("L/R Test: Rechts (${freqHz.roundToInt()} Hz)…")
                playStereoPcm(synthesizePulse(freqHz, 420, pan = +1f))
                setHapticLevel(0, true)
                onStatusChanged("L/R Test fertig")
            } finally {
                playMutex.unlock()
            }
        }
    }

    fun startMetronome(bpm: Int, freqHz: Float = 45f, intensity: Int = 80, pan: Float = 0f) {
        stopMetronome()
        val safeBpm = bpm.coerceIn(40, 180)
        val intervalMs = (60_000L / safeBpm).coerceAtLeast(300L)
        val pcm = synthesizePulse(freqHz, 110, pan = pan)
        val clamped = intensity.coerceIn(0, 100)
        onStatusChanged("Metronome: $safeBpm BPM")
        metronomeJob = scope.launch {
            while (isActive) {
                val t0 = SystemClock.elapsedRealtime()
                beginOverride(minOf(intervalMs, 350L))
                setHapticLevel(clamped, true)
                playStereoPcm(pcm)
                setHapticLevel(0, true)
                val elapsed = SystemClock.elapsedRealtime() - t0
                val wait = intervalMs - elapsed
                if (wait > 0L) delay(wait)
            }
        }
    }

    fun stopMetronome() {
        metronomeJob?.cancel()
        metronomeJob = null
        onStatusChanged("Metronome gestoppt")
    }

    fun startTimer(minutes: Int, onTick: (remainingSec: Int) -> Unit) {
        stopTimer()
        val totalSec = (minutes * 60).coerceAtLeast(5)
        timerJob = scope.launch {
            var remaining = totalSec
            while (remaining > 0 && isActive) {
                onTick(remaining)
                delay(1_000L)
                remaining--
            }
            if (isActive) {
                onTick(0)
                triggerPulse(
                    freqHz = 45f,
                    durationMs = 260,
                    intensity = 92,
                    repeat = 3,
                    gapMs = 160,
                    label = "Timer fertig!"
                )
            }
        }
    }

    fun stopTimer() {
        timerJob?.cancel()
        timerJob = null
    }

    private fun synthesizePulse(freqHz: Float, durationMs: Int, pan: Float): ShortArray {
        val frames = ((SAMPLE_RATE * durationMs) / 1000).coerceAtLeast(64)
        val fade = minOf(frames / 4, (SAMPLE_RATE * 0.018f).toInt())
        val p = pan.coerceIn(-1f, 1f)
        val leftGain = if (p <= 0f) 1f else (1f - p)
        val rightGain = if (p >= 0f) 1f else (1f + p)
        val out = ShortArray(frames * 2)

        for (i in 0 until frames) {
            val env = when {
                fade > 1 && i < fade -> (0.5 * (1.0 - cos(PI * i / fade))).toFloat()
                fade > 1 && i >= frames - fade -> (0.5 * (1.0 - cos(PI * (frames - 1 - i) / fade))).toFloat()
                else -> 1f
            }
            val sample = sin(2.0 * PI * freqHz * i / SAMPLE_RATE).toFloat() * env * PULSE_AMPLITUDE
            out[i * 2] = (sample * leftGain * 32767f).roundToInt().coerceIn(-32767, 32767).toShort()
            out[i * 2 + 1] = (sample * rightGain * 32767f).roundToInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    private fun synthesizeSweep(
        startHz: Float,
        endHz: Float,
        durationSec: Float,
        pan: Float = 0f
    ): ShortArray {
        val frames = (SAMPLE_RATE * durationSec).toInt().coerceAtLeast(128)
        val fade = minOf(frames / 8, (SAMPLE_RATE * 0.04f).toInt())
        val k = (endHz.toDouble() / startHz.toDouble().coerceAtLeast(1.0)).pow(1.0 / durationSec.toDouble())
        val lnK = ln(k)
        val p = pan.coerceIn(-1f, 1f)
        val leftGain = if (p <= 0f) 1f else (1f - p)
        val rightGain = if (p >= 0f) 1f else (1f + p)
        val out = ShortArray(frames * 2)

        for (i in 0 until frames) {
            val t = i.toDouble() / SAMPLE_RATE
            val phase = 2.0 * PI * startHz * (k.pow(t) - 1.0) / lnK
            val env = when {
                fade > 1 && i < fade -> (0.5 * (1.0 - cos(PI * i / fade))).toFloat()
                fade > 1 && i >= frames - fade -> (0.5 * (1.0 - cos(PI * (frames - 1 - i) / fade))).toFloat()
                else -> 1f
            }
            val sample = sin(phase).toFloat() * env * PULSE_AMPLITUDE
            out[i * 2] = (sample * leftGain * 32767f).roundToInt().coerceIn(-32767, 32767).toShort()
            out[i * 2 + 1] = (sample * rightGain * 32767f).roundToInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    private fun playStereoPcm(pcm: ShortArray) {
        val byteLen = pcm.size * 2
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(byteLen)

        var track: AudioTrack? = null
        try {
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            track.write(pcm, 0, pcm.size)
            track.play()
            val playMs = ((pcm.size / 2) * 1000L / SAMPLE_RATE) + 30L
            Thread.sleep(playMs)
        } catch (e: Exception) {
            Log.w(TAG, "AudioTrack haptic playback failed: ${e.message}")
        } finally {
            try {
                track?.stop()
                track?.release()
            } catch (_: Exception) {
            }
        }
    }
}
