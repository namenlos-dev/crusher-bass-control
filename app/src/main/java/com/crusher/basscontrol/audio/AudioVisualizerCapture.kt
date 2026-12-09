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

        return try {
            val vis = Visualizer(0)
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
            visualizer = vis
            isCapturing = true
            Log.d(TAG, "Visualizer(0) started: captureSize=$captureSize, maxRate=${maxRate}mHz")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize Visualizer(0)", e)
            stop()
            onError("Audio-Visualizer konnte nicht gestartet werden: ${e.localizedMessage ?: "Berechtigung prüfen"}")
            false
        }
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
