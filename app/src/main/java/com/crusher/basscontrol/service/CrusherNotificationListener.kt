package com.crusher.basscontrol.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.crusher.basscontrol.CrusherApplication
import com.crusher.basscontrol.bluetooth.BluetoothConnectionState

/**
 * Listens for incoming Android notifications (WhatsApp, messages, calls, etc.) and triggers
 * a gentle double-thump 45 Hz haptic pulse on the Crusher ANC 2 when Notification Haptics is
 * enabled. Ignores ongoing/media/group-summary/self notifications and enforces a 4s cooldown.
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
        if (!controller.boostEngine.getConfig().notificationHapticsEnabled) return
        if (controller.connectionState.value !is BluetoothConnectionState.Connected) return

        val now = SystemClock.elapsedRealtime()
        if ((now - lastPulseElapsedMs) < COOLDOWN_MS) return
        lastPulseElapsedMs = now

        Log.d(TAG, "Triggering haptic alert for notification from ${sbn.packageName}")
        controller.hapticPulsePlayer.triggerPulse(
            freqHz = 45f,
            durationMs = 150,
            intensity = 82,
            repeat = 2,
            gapMs = 100,
            label = "Benachrichtigung"
        )
    }
}
