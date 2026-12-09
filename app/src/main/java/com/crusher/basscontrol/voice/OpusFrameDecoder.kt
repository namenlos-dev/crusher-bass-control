package com.crusher.basscontrol.voice

import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decodes raw 40-byte RFC 6716 Opus frames (TOC 0xB8: CELT WB, 16 kHz, Mono, 20 ms)
 * from Skullcandy Crusher ANC 2 RFCOMM Channel 11 into 16 kHz 16-bit signed LE Mono PCM
 * using Android's built-in MediaCodec Opus decoder.
 */
class OpusFrameDecoder {

    companion object {
        private const val TAG = "OpusFrameDecoder"
        private const val TARGET_SAMPLE_RATE = 16_000
        private const val CHANNEL_COUNT = 1
        private const val FRAME_DURATION_US = 20_000L
    }

    private var codec: MediaCodec? = null
    private var outputSampleRate: Int = TARGET_SAMPLE_RATE
    private var presentationTimeUs: Long = 0L

    fun start(): Boolean {
        release()
        return try {
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_OPUS,
                TARGET_SAMPLE_RATE,
                CHANNEL_COUNT
            ).apply {
                setByteBuffer("csd-0", buildOpusHeadBuffer(TARGET_SAMPLE_RATE, CHANNEL_COUNT))
                setByteBuffer("csd-1", longToLeByteBuffer(0L)) // Pre-skip in ns
                setByteBuffer("csd-2", longToLeByteBuffer(0L)) // Seek pre-roll in ns
            }

            val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
            decoder.configure(format, null, null, 0)
            decoder.start()
            codec = decoder
            outputSampleRate = TARGET_SAMPLE_RATE
            presentationTimeUs = 0L
            Log.d(TAG, "Android MediaCodec Opus decoder started")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start MediaCodec Opus decoder", e)
            release()
            false
        }
    }

    /**
     * Decodes a single 40-byte raw Opus frame into 16 kHz 16-bit Mono PCM bytes.
     * Automatically downsamples 3:1 if the platform Opus decoder outputs 48 kHz.
     */
    fun decodeFrame(opusFrame: ByteArray): ByteArray? {
        val decoder = codec ?: return null

        try {
            val inIdx = decoder.dequeueInputBuffer(5_000L)
            if (inIdx >= 0) {
                val inputBuf = decoder.getInputBuffer(inIdx)
                inputBuf?.clear()
                inputBuf?.put(opusFrame)
                decoder.queueInputBuffer(
                    inIdx,
                    0,
                    opusFrame.size,
                    presentationTimeUs,
                    0
                )
                presentationTimeUs += FRAME_DURATION_US
            }

            val info = MediaCodec.BufferInfo()
            var result: ByteArray? = null

            while (true) {
                val outIdx = decoder.dequeueOutputBuffer(info, 2_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFormat = decoder.outputFormat
                        if (newFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            outputSampleRate = newFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            Log.d(TAG, "Opus decoder output sample rate: $outputSampleRate Hz")
                        }
                    }

                    outIdx >= 0 -> {
                        val outBuf = decoder.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val rawPcm = ByteArray(info.size)
                            outBuf.get(rawPcm)

                            val pcm16k = if (outputSampleRate == 48_000) {
                                downsample48kTo16kMono(rawPcm)
                            } else {
                                rawPcm
                            }
                            result = if (result == null) pcm16k else result + pcm16k
                        }
                        decoder.releaseOutputBuffer(outIdx, false)
                    }

                    else -> break
                }
            }
            return result
        } catch (e: Exception) {
            Log.w(TAG, "Opus decode error: ${e.message}")
            return null
        }
    }

    fun release() {
        try {
            codec?.stop()
        } catch (_: Exception) {
        }
        try {
            codec?.release()
        } catch (_: Exception) {
        }
        codec = null
    }

    /**
     * 3:1 boxcar downsampler converting 48 kHz 16-bit LE Mono PCM to 16 kHz 16-bit LE Mono PCM.
     */
    private fun downsample48kTo16kMono(pcm48k: ByteArray): ByteArray {
        val totalSamples = pcm48k.size / 2
        val outSamples = totalSamples / 3
        if (outSamples <= 0) return ByteArray(0)

        val inBuf = ByteBuffer.wrap(pcm48k).order(ByteOrder.LITTLE_ENDIAN)
        val outBytes = ByteArray(outSamples * 2)
        val outBuf = ByteBuffer.wrap(outBytes).order(ByteOrder.LITTLE_ENDIAN)

        for (i in 0 until outSamples) {
            val s0 = inBuf.short.toInt()
            val s1 = inBuf.short.toInt()
            val s2 = inBuf.short.toInt()
            val avg = ((s0 + s1 + s2) / 3).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            outBuf.putShort(avg.toShort())
        }
        return outBytes
    }

    private fun buildOpusHeadBuffer(sampleRate: Int, channels: Int): ByteBuffer {
        val buf = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("OpusHead".toByteArray(Charsets.US_ASCII))
        buf.put(1.toByte())           // Version 1
        buf.put(channels.toByte())    // Channel count (1 = Mono)
        buf.putShort(0)               // Pre-skip
        buf.putInt(sampleRate)        // Input sample rate (16000)
        buf.putShort(0)               // Output gain
        buf.put(0.toByte())           // Channel mapping family 0
        buf.flip()
        return buf
    }

    private fun longToLeByteBuffer(value: Long): ByteBuffer {
        val buf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        buf.putLong(value)
        buf.flip()
        return buf
    }
}
