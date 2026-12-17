package com.crusher.basscontrol.voice

import android.os.SystemClock
import android.util.Log
import com.crusher.basscontrol.data.AutoBassProfile
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File

sealed interface VoiceCommand {
    val label: String

    data object MediaPlayPause : VoiceCommand { override val label = "Play / Pause" }
    data object MediaPause : VoiceCommand { override val label = "Pause" }
    data object MediaPlay : VoiceCommand { override val label = "Abspielen" }
    data object MediaNext : VoiceCommand { override val label = "Weiter" }
    data object MediaPrevious : VoiceCommand { override val label = "Zurück" }
    data object VolumeUp : VoiceCommand { override val label = "Lauter" }
    data object VolumeDown : VoiceCommand { override val label = "Leiser" }
    data object OpenSpotify : VoiceCommand { override val label = "Spotify" }
    data object OpenAssistant : VoiceCommand { override val label = "Assistent" }
    data object BassPause : VoiceCommand { override val label = "Bass aus" }
    data object BassResume : VoiceCommand { override val label = "Bass an" }
    data object BassFullAuto : VoiceCommand { override val label = "Full-Auto" }
    data class SetAutoProfile(val profile: AutoBassProfile) : VoiceCommand {
        override val label = "Profil: ${profile.displayName}"
    }
}

sealed interface VoiceControlState {
    data object Disabled : VoiceControlState
    data object ModelMissing : VoiceControlState
    data class DownloadingModel(val progress: Float) : VoiceControlState
    data object Starting : VoiceControlState
    data object ListeningForWakeWord : VoiceControlState
    data class ListeningForCommand(val liveTranscript: String = "") : VoiceControlState
    data class CommandExecuted(val commandLabel: String) : VoiceControlState
    data class Error(val message: String) : VoiceControlState
}

/**
 * Parses recognized German/English voice transcripts for the "Computer" wake word,
 * direct wake-word-free commands, and full command phrases.
 */
object VoiceCommandParser {

    private val wakePatterns = listOf(
        "computer",
        "komputer"
    )

    fun containsWakeWord(rawText: String): Boolean {
        val text = rawText.lowercase().trim()
        return wakePatterns.any { text.contains(it) }
    }

    fun stripWakeWord(rawText: String): String {
        var text = rawText.lowercase().trim()
        for (pattern in wakePatterns) {
            val idx = text.indexOf(pattern)
            if (idx >= 0) {
                text = text.substring(idx + pattern.length).trim()
                break
            }
        }
        return text
    }

    /**
     * Quick media/volume commands that work directly WITHOUT saying "Computer".
     * Requires a short utterance (<= 3 words) to avoid false triggers in conversation.
     */
    fun parseDirectCommand(rawText: String): VoiceCommand? {
        val text = rawText.lowercase().trim()
        if (text.isEmpty()) return null
        val words = text.split(Regex("\\s+"))
        if (words.size > 3) return null

        return when {
            text == "pause" || text == "stopp" || text == "stop" || text == "anhalten" ->
                VoiceCommand.MediaPause
            text == "weiter" || text == "nächster" || text == "nächster song" || text == "next" || text == "skip" ->
                VoiceCommand.MediaNext
            text == "zurück" || text == "vorheriger" || text == "vorheriger song" || text == "previous" ->
                VoiceCommand.MediaPrevious
            text == "lauter" || text == "volume up" ->
                VoiceCommand.VolumeUp
            text == "leiser" || text == "volume down" ->
                VoiceCommand.VolumeDown
            else -> null
        }
    }

    /**
     * Parses any command spoken during the 5-second window after "Computer" + Pling.
     * Includes German phonetic variants for English terms so vosk-model-small-de matches reliably.
     */
    fun parseCommand(rawText: String): VoiceCommand? {
        val text = rawText.lowercase().trim()
        if (text.isEmpty()) return null

        return when {
            // Bass on/off (handles German Vosk phonetic variants like "was aus", "bach auf", "pass aus", "was an")
            text == "aus" || text.endsWith(" aus") || text.contains(" aus ") ||
                text.contains("bach auf") || text.contains("bass auf") ||
                text.contains("was auf") || text.contains("pass auf") ||
                text.contains("haptik aus") || text.contains("crusher aus") ->
                VoiceCommand.BassPause
            text == "an" || text == "ein" || text.endsWith(" an") || text.contains(" an ") ||
                text.endsWith(" ein") || text.contains("haptik an") || text.contains("crusher an") ->
                VoiceCommand.BassResume

            // 8 Auto-Bass profiles (including Auto EQ & German phonetic matches)
            text.contains("auto eq") || text.contains("auto e q") || text.contains("auto profil") ||
                text.contains("automatik eq") || text.contains("eq auto") ->
                VoiceCommand.SetAutoProfile(AutoBassProfile.AUTO)
            text.contains("punch") || text.contains("punsch") || text.contains("pant") ->
                VoiceCommand.SetAutoProfile(AutoBassProfile.KICK_PUNCH)
            text.contains("kick") || text.contains("klick") || text.contains("kicken") ->
                VoiceCommand.SetAutoProfile(AutoBassProfile.KICK_BASS)
            text.contains("sub") || text.contains("suppe") || text.contains("only sub") || text.contains("nur sub") ->
                VoiceCommand.SetAutoProfile(AutoBassProfile.ONLY_SUBBASS)
            text.contains("tief") || text.contains("deep") ->
                VoiceCommand.SetAutoProfile(AutoBassProfile.DEEP_BASS)
            text.contains("mid") || text.contains("mit bass") || text.contains("mit pass") || text.contains("mittel") ->
                VoiceCommand.SetAutoProfile(AutoBassProfile.MID_BASS)
            text.contains("warm") ->
                VoiceCommand.SetAutoProfile(AutoBassProfile.WARM)
            text.contains("balanced") || text.contains("balance") || text.contains("ausgewogen") || text.contains("normal") ->
                VoiceCommand.SetAutoProfile(AutoBassProfile.BALANCED)
            text.contains("full auto") || text.contains("vollautomatik") || text.contains("automatik") || text.contains("auto") ->
                VoiceCommand.BassFullAuto

            // Media, volume & apps
            text.contains("pause") || text.contains("stopp") || text.contains("stop") || text.contains("anhalten") ->
                VoiceCommand.MediaPause
            text.contains("weiter") || text.contains("nächst") || text.contains("skip") || text.contains("next") ->
                VoiceCommand.MediaNext
            text.contains("zurück") || text.contains("vorher") || text.contains("previous") || text.contains("back") ->
                VoiceCommand.MediaPrevious
            text.contains("lauter") || text.contains("volume up") || text.contains("hoch") ->
                VoiceCommand.VolumeUp
            text.contains("leiser") || text.contains("volume down") || text.contains("runter") ->
                VoiceCommand.VolumeDown
            text.contains("spotify") || text.contains("spott") || text.contains("musik") ->
                VoiceCommand.OpenSpotify
            text.contains("assistent") || text.contains("assistant") || text.contains("google") || text.contains("gemini") ->
                VoiceCommand.OpenAssistant
            text.contains("play") || text.contains("abspielen") || text.contains("fortsetzen") || text.contains("start") ->
                VoiceCommand.MediaPlay

            else -> null
        }
    }
}

/**
 * Offline Vosk speech recognition engine fed directly by decoded 16 kHz Mono PCM
 * from the Skullcandy Crusher ANC 2 RFCOMM Channel 11 Opus stream.
 */
class SkullVoiceEngine(
    private val onStateChanged: (VoiceControlState) -> Unit,
    private val onWakeWordDetected: () -> Unit,
    private val onCommandWindowTimeout: () -> Unit,
    private val onCommandRecognized: (VoiceCommand) -> Unit,
    private val onCustomTranscript: (String) -> Boolean = { false }
) {
    companion object {
        private const val TAG = "SkullVoiceEngine"
        private const val SAMPLE_RATE_HZ = 16_000f
        private const val PLING_GUARD_MS = 340L
        private const val COMMAND_WINDOW_MS = 5_000L
        private const val EXECUTED_BADGE_MS = 2_200L
        private const val DIRECT_COMMAND_COOLDOWN_MS = 900L
    }

    private val voskLock = Any()
    private var model: Model? = null
    private var recognizer: Recognizer? = null

    @Volatile
    private var isReleased: Boolean = false

    @Volatile
    private var ignoreAudioUntilMs: Long = 0L

    @Volatile
    private var pendingResetAfterPling: Boolean = false

    @Volatile
    private var commandWindowUntilMs: Long = 0L

    @Volatile
    private var badgeHoldUntilMs: Long = 0L

    @Volatile
    private var lastDirectCommandMs: Long = 0L

    @Volatile
    private var lastShownTranscript: String = ""

    fun start(modelDir: File): Boolean {
        release()
        return synchronized(voskLock) {
            try {
                val loadedModel = Model(modelDir.absolutePath)
                val rec = Recognizer(loadedModel, SAMPLE_RATE_HZ)
                model = loadedModel
                recognizer = rec
                isReleased = false
                ignoreAudioUntilMs = 0L
                pendingResetAfterPling = false
                commandWindowUntilMs = 0L
                badgeHoldUntilMs = 0L
                lastDirectCommandMs = 0L
                lastShownTranscript = ""
                onStateChanged(VoiceControlState.ListeningForWakeWord)
                Log.d(TAG, "Vosk offline recognizer initialized")
                true
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize Vosk recognizer", e)
                releaseLocked()
                onStateChanged(VoiceControlState.Error("Sprach-Engine Fehler: ${e.localizedMessage ?: "Unbekannt"}"))
                false
            }
        }
    }

    /**
     * Feeds 16 kHz 16-bit signed LE Mono PCM bytes into Vosk.
     * All native JNI calls are serialized under [voskLock] so [release] can never
     * close the native Recognizer/Model while acceptWaveForm is in flight (prevents SIGABRT).
     */
    fun acceptPcm16k(pcmBytes: ByteArray) {
        if (isReleased || pcmBytes.isEmpty()) return

        val now = SystemClock.elapsedRealtime()

        // Ignore audio briefly while the Pling tone & final syllable of "Computer" finish
        if (now < ignoreAudioUntilMs) {
            return
        }

        // Perform a clean Vosk reset right after the Pling guard ends so the 5s window is spotless
        if (pendingResetAfterPling) {
            pendingResetAfterPling = false
            lastShownTranscript = ""
            resetRecognizerSafely()
        }

        if (commandWindowUntilMs > 0L && now > commandWindowUntilMs) {
            commandWindowUntilMs = 0L
            lastShownTranscript = ""
            onCommandWindowTimeout()
            onStateChanged(VoiceControlState.ListeningForWakeWord)
        } else if (badgeHoldUntilMs > 0L && now > badgeHoldUntilMs && commandWindowUntilMs == 0L) {
            badgeHoldUntilMs = 0L
            onStateChanged(VoiceControlState.ListeningForWakeWord)
        }

        val text = synchronized(voskLock) {
            val rec = recognizer
            if (isReleased || rec == null) return
            try {
                val isFinal = rec.acceptWaveForm(pcmBytes, pcmBytes.size)
                if (isFinal) {
                    extractField(rec.result, "text")
                } else {
                    extractField(rec.partialResult, "partial")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Vosk recognition error: ${e.message}")
                ""
            }
        }

        if (text.isBlank() || isReleased) return

        val inCommandWindow = commandWindowUntilMs > now

        if (inCommandWindow) {
            // Show live recognized words in UI while waiting for command
            val cleaned = VoiceCommandParser.stripWakeWord(text).ifBlank { text }
            if (cleaned != lastShownTranscript) {
                lastShownTranscript = cleaned
                onStateChanged(VoiceControlState.ListeningForCommand(cleaned))
            }

            val cmd = VoiceCommandParser.parseCommand(cleaned)
            if (cmd != null) {
                triggerCommand(cmd, now)
                resetRecognizerSafely()
            } else if (onCustomTranscript(cleaned)) {
                commandWindowUntilMs = 0L
                lastShownTranscript = ""
                badgeHoldUntilMs = now + EXECUTED_BADGE_MS
                onStateChanged(VoiceControlState.CommandExecuted("Plugin: $cleaned"))
                resetRecognizerSafely()
            }
            return
        }

        // Outside command window: check custom plugin voice phrases (with cooldown)
        if ((now - lastDirectCommandMs) >= DIRECT_COMMAND_COOLDOWN_MS && onCustomTranscript(text)) {
            lastDirectCommandMs = now
            badgeHoldUntilMs = now + EXECUTED_BADGE_MS
            onStateChanged(VoiceControlState.CommandExecuted("Plugin: $text"))
            resetRecognizerSafely()
            return
        }

        // Outside command window: check for "Computer" wake word first
        if (VoiceCommandParser.containsWakeWord(text)) {
            val remainder = VoiceCommandParser.stripWakeWord(text)
            val inlineCmd = VoiceCommandParser.parseCommand(remainder)
            if (inlineCmd != null) {
                onWakeWordDetected()
                triggerCommand(inlineCmd, now)
                ignoreAudioUntilMs = now + PLING_GUARD_MS
                pendingResetAfterPling = true
            } else {
                onWakeWordDetected()
                ignoreAudioUntilMs = now + PLING_GUARD_MS
                pendingResetAfterPling = true
                commandWindowUntilMs = now + PLING_GUARD_MS + COMMAND_WINDOW_MS
                lastShownTranscript = ""
                onStateChanged(VoiceControlState.ListeningForCommand(""))
            }
            resetRecognizerSafely()
            return
        }

        // Direct wake-word-free commands: Pause, Weiter, Zurück, Lauter, Leiser
        if ((now - lastDirectCommandMs) >= DIRECT_COMMAND_COOLDOWN_MS) {
            val directCmd = VoiceCommandParser.parseDirectCommand(text)
            if (directCmd != null) {
                lastDirectCommandMs = now
                triggerCommand(directCmd, now)
                resetRecognizerSafely()
            }
        }
    }

    private fun resetRecognizerSafely() {
        synchronized(voskLock) {
            if (isReleased) return
            try {
                recognizer?.reset()
            } catch (_: Exception) {
            }
        }
    }

    private fun triggerCommand(command: VoiceCommand, nowMs: Long) {
        Log.d(TAG, "Voice command executed: ${command.label}")
        commandWindowUntilMs = 0L
        lastShownTranscript = ""
        badgeHoldUntilMs = nowMs + EXECUTED_BADGE_MS
        onStateChanged(VoiceControlState.CommandExecuted(command.label))
        onCommandRecognized(command)
    }

    private fun extractField(json: String?, key: String): String {
        if (json.isNullOrBlank()) return ""
        return try {
            JSONObject(json).optString(key, "").trim()
        } catch (_: Exception) {
            ""
        }
    }

    fun release() {
        isReleased = true
        synchronized(voskLock) {
            releaseLocked()
        }
    }

    private fun releaseLocked() {
        val rec = recognizer
        val mod = model
        recognizer = null
        model = null
        try {
            rec?.close()
        } catch (_: Exception) {
        }
        try {
            mod?.close()
        } catch (_: Exception) {
        }
        ignoreAudioUntilMs = 0L
        pendingResetAfterPling = false
        commandWindowUntilMs = 0L
        badgeHoldUntilMs = 0L
        lastShownTranscript = ""
    }
}
