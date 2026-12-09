package com.crusher.basscontrol.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Synthesizes a bright, unmistakable "Ding!" bell chime on USAGE_MEDIA so it always
 * plays clearly through the connected Bluetooth headphones (even when phone is on Vibrate/Silent).
 */
object ChimePlayer {

    private const val TAG = "ChimePlayer"
    private const val SAMPLE_RATE = 44_100

    /**
     * Plays a clear two-harmonic "Ding!" bell (C6 1046.5 Hz + G6 1568 Hz + C7 2093 Hz, ~260 ms).
     */
    fun playWakePling() {
        Thread {
            playBellDing(durationMs = 260)
        }.start()
    }

    private fun playBellDing(durationMs: Int) {
        val sampleCount = (SAMPLE_RATE * durationMs) / 1000
        val pcm = ShortArray(sampleCount)

        val f1 = 1046.50 // C6
        val f2 = 1567.98 // G6
        val f3 = 2093.00 // C7

        for (i in 0 until sampleCount) {
            val t = i.toDouble() / SAMPLE_RATE
            val progress = i.toDouble() / sampleCount

            // Fast 3 ms attack + bright bell exponential decay
            val attack = (i.toDouble() / (SAMPLE_RATE * 0.003)).coerceAtMost(1.0)
            val decay = exp(-progress * 4.2)
            val env = attack * decay

            val wave = 0.55 * sin(2.0 * PI * f1 * t) +
                0.30 * sin(2.0 * PI * f2 * t) +
                0.15 * sin(2.0 * PI * f3 * t)

            pcm[i] = (wave * env * 29_500.0).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }

        var track: AudioTrack? = null
        try {
            // USAGE_MEDIA guarantees playback through Bluetooth A2DP even when phone is on Vibrate/Silent
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()

            track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(pcm.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            track.write(pcm, 0, pcm.size)
            track.play()
            Thread.sleep((durationMs + 80).toLong())
        } catch (e: Exception) {
            Log.w(TAG, "Failed to play wake ding: ${e.message}")
        } finally {
            try {
                track?.stop()
                track?.release()
            } catch (_: Exception) {
            }
        }
    }
}
