package com.crusher.basscontrol.voice

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import com.crusher.basscontrol.data.AutoBassProfile

/**
 * Executes recognized Skullcandy voice commands on Android (media keys, volume,
 * Spotify launch, Google Assistant/Gemini) and delegates bass commands to callbacks.
 */
class VoiceCommandExecutor(
    private val context: Context,
    private val onBassPause: () -> Unit,
    private val onBassResume: () -> Unit,
    private val onBassFullAuto: () -> Unit,
    private val onSelectAutoProfile: (AutoBassProfile) -> Unit
) {
    companion object {
        private const val TAG = "VoiceCommandExecutor"
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    @Volatile
    private var pausedMusicForWakeWord: Boolean = false

    /**
     * Pauses currently playing music when the "Computer" wake word triggers.
     */
    fun pauseMusicForWakeWord() {
        if (audioManager.isMusicActive) {
            pausedMusicForWakeWord = true
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
        } else {
            pausedMusicForWakeWord = false
        }
    }

    /**
     * Resumes music if we paused it for the wake word and the 5-second window timed out.
     */
    fun resumeMusicIfPausedForWakeWord() {
        if (pausedMusicForWakeWord) {
            pausedMusicForWakeWord = false
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
        }
    }

    fun execute(command: VoiceCommand) {
        Log.d(TAG, "Executing voice command: ${command.label}")
        val wasPausedByWakeWord = pausedMusicForWakeWord
        pausedMusicForWakeWord = false

        when (command) {
            VoiceCommand.MediaPlayPause -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            VoiceCommand.MediaPause -> {
                if (!wasPausedByWakeWord) sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
            }
            VoiceCommand.MediaPlay -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            VoiceCommand.MediaNext -> {
                if (!wasPausedByWakeWord && !audioManager.isMusicActive) {
                    // Playback is currently paused -> "Weiter" resumes playback
                    sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
                } else {
                    // Playback is active (or was paused by "Computer") -> skip to next track
                    sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                    if (wasPausedByWakeWord) sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
                }
            }
            VoiceCommand.MediaPrevious -> {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                if (wasPausedByWakeWord) sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            }
            VoiceCommand.VolumeUp -> {
                audioManager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_RAISE,
                    AudioManager.FLAG_SHOW_UI
                )
                if (wasPausedByWakeWord) sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            }
            VoiceCommand.VolumeDown -> {
                audioManager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_LOWER,
                    AudioManager.FLAG_SHOW_UI
                )
                if (wasPausedByWakeWord) sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            }
            VoiceCommand.OpenSpotify -> openSpotifyOrPlay()
            VoiceCommand.OpenAssistant -> openAssistant()
            VoiceCommand.BassPause -> {
                onBassPause()
                if (wasPausedByWakeWord) sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            }
            VoiceCommand.BassResume -> {
                onBassResume()
                if (wasPausedByWakeWord) sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            }
            VoiceCommand.BassFullAuto -> {
                onBassFullAuto()
                if (wasPausedByWakeWord) sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            }
            is VoiceCommand.SetAutoProfile -> {
                onSelectAutoProfile(command.profile)
                if (wasPausedByWakeWord) sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            }
        }
    }

    private fun sendMediaKey(keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0)
        val up = KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0)
        audioManager.dispatchMediaKeyEvent(down)
        audioManager.dispatchMediaKeyEvent(up)
    }

    private fun openSpotifyOrPlay() {
        try {
            val launchIntent = context.packageManager.getLaunchIntentForPackage("com.spotify.music")
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
            }
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
        } catch (e: Exception) {
            Log.w(TAG, "Could not launch Spotify: ${e.message}")
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
        }
    }

    private fun openAssistant() {
        try {
            val intent = Intent(Intent.ACTION_VOICE_COMMAND).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Could not launch Voice Assistant: ${e.message}")
        }
    }
}
