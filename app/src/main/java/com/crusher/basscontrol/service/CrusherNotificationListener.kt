package com.crusher.basscontrol.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.speech.tts.TextToSpeech
import android.util.Log
import com.crusher.basscontrol.CrusherApplication
import com.crusher.basscontrol.bluetooth.BluetoothConnectionState
import com.crusher.basscontrol.data.MediaContextCategory
import java.util.Locale

/**
 * Listens for incoming Android notifications (WhatsApp, messages, calls, etc.),
 * filters by user-selected apps, triggers a configurable haptic pulse (strength, frequency, L/R balance),
 * and optionally reads the notification aloud via Android TextToSpeech in any chosen language.
 */
class CrusherNotificationListener : NotificationListenerService() {

    companion object {
        private const val TAG = "CrusherNotifListener"
        private const val COOLDOWN_MS = 4_000L

        @Volatile
        private var lastPulseElapsedMs: Long = 0L

        fun isPermissionGranted(context: Context): Boolean {
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val target = ComponentName(context, CrusherNotificationListener::class.java).flattenToString()
            return flat.split(":").any { it.equals(target, ignoreCase = true) || it.contains(context.packageName) }
        }

        fun classifyPackageToMediaCategory(packageName: String): MediaContextCategory? {
            val p = packageName.lowercase()
            return when {
                listOf("discord", "whatsapp", "teams", "zoom", "skype", "telegram", "signal", "dialer", "telecom", "meet", "facetime")
                    .any { p.contains(it) } -> MediaContextCategory.VOICE
                listOf("youtube", "netflix", "amazon.avod", "primevideo", "disney", "twitch", "vlc", "plex", "hulu", "crunchyroll", "mxtech", "tiktok", "instagram")
                    .any { p.contains(it) } -> MediaContextCategory.VIDEO
                listOf("spotify", "music", "tidal", "deezer", "soundcloud", "pandora", "audible", "podcast", "poweramp", "foobar", "bandcamp")
                    .any { p.contains(it) } -> MediaContextCategory.MUSIC
                else -> null
            }
        }

        fun detectActiveMediaCategory(context: Context): MediaContextCategory? {
            if (!isPermissionGranted(context)) return null
            return try {
                val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                    ?: return null
                val cn = ComponentName(context, CrusherNotificationListener::class.java)
                val controllers = msm.getActiveSessions(cn)
                for (ctrl in controllers) {
                    val state = ctrl.playbackState?.state
                    if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
                        val pkg = ctrl.packageName ?: continue
                        val cat = classifyPackageToMediaCategory(pkg)
                        if (cat != null) return cat
                    }
                }
                null
            } catch (_: Exception) {
                null
            }
        }
    }

    private var tts: TextToSpeech? = null
    @Volatile
    private var ttsReady: Boolean = false
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        tts = TextToSpeech(applicationContext) { status ->
            ttsReady = (status == TextToSpeech.SUCCESS)
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        ttsReady = false
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName == packageName) return
        if (sbn.isOngoing) return

        val flags = sbn.notification?.flags ?: 0
        if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if ((flags and Notification.FLAG_FOREGROUND_SERVICE) != 0) return

        val app = application as? CrusherApplication ?: return
        val controller = app.serviceController
        val cfg = controller.boostEngine.getConfig()
        if (!cfg.notificationHapticsEnabled && !cfg.notificationTtsEnabled) return
        if (controller.connectionState.value !is BluetoothConnectionState.Connected) return

        // Per-app allowlist (empty = all apps)
        if (cfg.notificationAllowedPackages.isNotEmpty() &&
            sbn.packageName !in cfg.notificationAllowedPackages
        ) {
            return
        }

        val now = SystemClock.elapsedRealtime()
        if ((now - lastPulseElapsedMs) < COOLDOWN_MS) return
        lastPulseElapsedMs = now

        val appLabel = resolveAppLabel(sbn.packageName)
        if (cfg.notificationHapticsEnabled) {
            Log.d(TAG, "Triggering haptic alert for $appLabel (${cfg.notificationPulseFreqHz} Hz, ${cfg.notificationPulseIntensity}%)")
            controller.hapticPulsePlayer.triggerPulse(
                freqHz = cfg.notificationPulseFreqHz.coerceIn(20f, 120f),
                durationMs = 160,
                intensity = cfg.notificationPulseIntensity.coerceIn(10, 100),
                pan = cfg.hapticBalance.coerceIn(-1f, 1f),
                repeat = 2,
                gapMs = 100,
                label = "Benachrichtigung: $appLabel"
            )
        }

        if (cfg.notificationTtsEnabled) {
            val extras = sbn.notification?.extras
            val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
            val spoken = buildString {
                append(appLabel)
                if (title.isNotEmpty() && !title.equals(appLabel, ignoreCase = true)) {
                    append(": ").append(title)
                }
                if (text.isNotEmpty()) {
                    append(". ").append(text.take(180))
                }
            }
            if (spoken.isNotBlank()) {
                val delayMs = if (cfg.notificationHapticsEnabled) 450L else 0L
                mainHandler.postDelayed({
                    speakNotification(spoken, cfg.notificationTtsLanguage)
                }, delayMs)
            }
        }
    }

    private fun resolveAppLabel(pkg: String): String {
        return try {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString().ifBlank { pkg }
        } catch (_: Exception) {
            pkg.substringAfterLast('.')
        }
    }

    private fun speakNotification(text: String, languageTag: String) {
        val engine = tts
        if (!ttsReady || engine == null) return
        try {
            val locale = if (languageTag.isBlank() || languageTag.equals("system", ignoreCase = true)) {
                Locale.getDefault()
            } else {
                Locale.forLanguageTag(languageTag)
            }
            val res = engine.setLanguage(locale)
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.language = Locale.getDefault()
            }
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "crusher_notif_${System.currentTimeMillis()}")
        } catch (e: Exception) {
            Log.w(TAG, "Notification TTS failed: ${e.message}")
        }
    }
}
