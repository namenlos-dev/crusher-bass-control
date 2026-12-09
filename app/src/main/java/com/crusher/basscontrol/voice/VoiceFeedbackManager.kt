package com.crusher.basscontrol.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale

/**
 * Announces bass mode / preset changes via Android Text-to-Speech while smoothly
 * ducking (dimming) Spotify/background music via AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK.
 */
class VoiceFeedbackManager(context: Context) {

    companion object {
        private const val TAG = "VoiceFeedbackMgr"
        private const val DUCK_SAFETY_TIMEOUT_MS = 3_500L
    }

    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val speechAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val duckFocusRequest: AudioFocusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(speechAttributes)
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(false)
            .build()

    private val releaseFocusRunnable = Runnable { abandonDuckFocus() }

    @Volatile
    private var isReady = false

    @Volatile
    private var hasDuckFocus = false

    private var tts: TextToSpeech? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val engine = tts ?: return@TextToSpeech
                val langRes = engine.setLanguage(Locale.GERMAN)
                if (langRes == TextToSpeech.LANG_MISSING_DATA ||
                    langRes == TextToSpeech.LANG_NOT_SUPPORTED
                ) {
                    engine.language = Locale.getDefault()
                }
                engine.setAudioAttributes(speechAttributes)
                engine.setSpeechRate(1.05f)
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}

                    override fun onDone(utteranceId: String?) {
                        mainHandler.removeCallbacks(releaseFocusRunnable)
                        // Small tail delay so music fades back cleanly after the last word
                        mainHandler.postDelayed(releaseFocusRunnable, 120L)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        mainHandler.removeCallbacks(releaseFocusRunnable)
                        abandonDuckFocus()
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        mainHandler.removeCallbacks(releaseFocusRunnable)
                        abandonDuckFocus()
                    }
                })
                isReady = true
                Log.d(TAG, "TTS initialized (German, audio ducking enabled)")
            } else {
                Log.w(TAG, "TTS initialization failed: status=$status")
            }
        }
    }

    fun speak(text: String) {
        if (!isReady || text.isBlank()) return
        try {
            requestDuckFocus()
            // Brief pause (60 ms) lets Spotify start ducking before the first syllable
            mainHandler.postDelayed({
                try {
                    tts?.speak(
                        text,
                        TextToSpeech.QUEUE_FLUSH,
                        null,
                        "crusher_mode_${System.currentTimeMillis()}"
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "TTS speak failed: ${e.message}")
                    abandonDuckFocus()
                }
            }, 60L)
        } catch (e: Exception) {
            Log.w(TAG, "TTS duck/speak failed: ${e.message}")
            abandonDuckFocus()
        }
    }

    private fun requestDuckFocus() {
        mainHandler.removeCallbacks(releaseFocusRunnable)
        val result = audioManager.requestAudioFocus(duckFocusRequest)
        hasDuckFocus = (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        // Safety fallback so music ALWAYS returns to full volume even if onDone never fires
        mainHandler.postDelayed(releaseFocusRunnable, DUCK_SAFETY_TIMEOUT_MS)
    }

    private fun abandonDuckFocus() {
        if (hasDuckFocus) {
            hasDuckFocus = false
            try {
                audioManager.abandonAudioFocusRequest(duckFocusRequest)
            } catch (_: Exception) {
            }
        }
    }

    fun release() {
        isReady = false
        mainHandler.removeCallbacks(releaseFocusRunnable)
        abandonDuckFocus()
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
    }
}
