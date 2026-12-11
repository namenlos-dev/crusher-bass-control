package com.crusher.basscontrol.audio

import android.media.audiofx.Visualizer
import android.os.SystemClock
import android.util.Log

/**
 * Captures global audio mix FFT frames using android.media.audiofx.Visualizer(0)
 * with captureSize = 1024 and maximum capture rate.
 */
class AudioVisualizerCapture(
    private val onFftFrame: (fft: ByteArray, samplingRateMilliHz: Int, timestampMs: Long) -> Unit,
    private val onError: (String) -> Unit = {}
) {
    companion object {
        private const val TAG = "AudioVisualizerCapture"
        private const val PREFERRED_CAPTURE_SIZE = 1024
    }

    private var visualizer: Visualizer? = null

    @Volatile
    var isCapturing: Boolean = false
        private set

    fun start(): Boolean {
        if (isCapturing) return true
        stop()

        var lastError: Exception? = null
        for (attempt in 1..3) {
            var vis: Visualizer? = null
            try {
                vis = Visualizer(0)
                visualizer = vis

                // Crucial on Samsung One UI / Android 15+: session-0 Visualizer may already be
                // in STATE_ENABLED (2); disable it before calling setCaptureSize / setScalingMode.
                if (vis.enabled) {
                    vis.enabled = false
                }

                val range = Visualizer.getCaptureSizeRange()
                val captureSize = PREFERRED_CAPTURE_SIZE.coerceIn(range[0], range[1])
                vis.captureSize = captureSize
                // Use AS_PLAYED so quiet songs stay genuinely quiet instead of being AGC-boosted to 0 dB
                vis.scalingMode = Visualizer.SCALING_MODE_AS_PLAYED

                val maxRate = Visualizer.getMaxCaptureRate()
                val listener = object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(
                        visualizer: Visualizer?,
                        waveform: ByteArray?,
                        samplingRate: Int
                    ) {
                        // Waveform capture is disabled; only FFT is used.
                    }

                    override fun onFftDataCapture(
                        visualizer: Visualizer?,
                        fft: ByteArray?,
                        samplingRate: Int
                    ) {
                        if (fft == null || fft.isEmpty()) return
                        onFftFrame(fft, samplingRate, SystemClock.elapsedRealtime())
                    }
                }

                vis.setDataCaptureListener(listener, maxRate, false, true)
                vis.enabled = true
                isCapturing = true
                Log.d(TAG, "Visualizer(0) started (attempt $attempt): captureSize=$captureSize, maxRate=${maxRate}mHz")
                return true
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "Visualizer(0) init attempt $attempt failed: ${e.message}")
                try { vis?.enabled = false } catch (_: Exception) {}
                try { vis?.release() } catch (_: Exception) {}
                visualizer = null
                isCapturing = false
                if (attempt < 3) {
                    try {
                        Thread.sleep(200L)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
        }

        Log.e(TAG, "Failed to initialize Visualizer(0) after retries", lastError)
        stop()
        onError("Audio-Visualizer konnte nicht gestartet werden: ${lastError?.localizedMessage ?: "Berechtigung prüfen"}")
        return false
    }

    fun stop() {
        isCapturing = false
        try {
            visualizer?.enabled = false
        } catch (_: Exception) {
        }
        try {
            visualizer?.release()
        } catch (_: Exception) {
        }
        visualizer = null
    }
}
