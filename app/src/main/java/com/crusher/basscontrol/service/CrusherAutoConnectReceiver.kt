package com.crusher.basscontrol.service

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.crusher.basscontrol.CrusherApplication
import com.crusher.basscontrol.bluetooth.CrusherProtocol

/**
 * Automatically starts the ForegroundService and connects to the Crusher ANC 2
 * when the headphones establish a Bluetooth ACL connection with the phone.
 */
class CrusherAutoConnectReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "CrusherAutoConnect"
    }

    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != BluetoothDevice.ACTION_ACL_CONNECTED) return

        val hasBt = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
        val hasAudio = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasBt || !hasAudio) return

        val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

        if (device == null) return
        val name = try { device.name } catch (_: SecurityException) { null }
        val addr = try { device.address } catch (_: SecurityException) { null }
        if (!CrusherProtocol.matchesTargetDevice(name, addr)) return

        val app = context.applicationContext as? CrusherApplication
        val controller = app?.serviceController
        if (controller != null && controller.isServiceRunning.value) {
            return
        }

        Log.i(TAG, "Crusher ANC 2 ACL connected ($name / $addr) — auto-starting service")
        try {
            val svcIntent = Intent(context, CrusherForegroundService::class.java).apply {
                action = CrusherForegroundService.ACTION_START_AND_CONNECT
            }
            ContextCompat.startForegroundService(context, svcIntent)
        } catch (e: Exception) {
            Log.w(TAG, "Background auto-start blocked by OS policy: ${e.message}")
        }
    }
}
