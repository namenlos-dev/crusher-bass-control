package com.crusher.basscontrol.ui.components

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.crusher.basscontrol.ui.theme.CrusherColors

object CrusherPermissions {
    fun requiredPermissions(): List<String> = buildList {
        add(Manifest.permission.BLUETOOTH_CONNECT)
        add(Manifest.permission.BLUETOOTH_SCAN)
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun missingPermissions(context: Context): List<String> {
        return requiredPermissions().filter { permission ->
            ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED
        }
    }

    fun permissionDisplayName(permission: String): String = when (permission) {
        Manifest.permission.BLUETOOTH_CONNECT -> "Bluetooth verbinden (SPP-Steuerung)"
        Manifest.permission.BLUETOOTH_SCAN -> "Bluetooth scannen (Gerätesuche)"
        Manifest.permission.RECORD_AUDIO -> "Audio-Mix analysieren (Visualizer FFT)"
        Manifest.permission.POST_NOTIFICATIONS -> "Benachrichtigungen (Hintergrunddienst)"
        else -> permission.substringAfterLast('.')
    }
}

@Composable
fun PermissionRequestCard(
    missingPermissions: List<String>,
    onRequestPermissions: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (missingPermissions.isEmpty()) return
    val context = LocalContext.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF231914))
            .border(1.dp, CrusherColors.WarningOrange.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
            .padding(14.dp)
    ) {
        Text(
            text = "Erforderliche Berechtigungen",
            style = MaterialTheme.typography.titleMedium,
            color = CrusherColors.WarningOrange
        )
        Spacer(modifier = Modifier.height(6.dp))
        missingPermissions.forEach { perm ->
            Text(
                text = "• ${CrusherPermissions.permissionDisplayName(perm)}",
                style = MaterialTheme.typography.bodyMedium,
                color = CrusherColors.TextPrimary
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = onRequestPermissions,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CrusherColors.WarningOrange,
                    contentColor = Color.Black
                )
            ) {
                Text("Freigeben")
            }
            OutlinedButton(
                onClick = {
                    val intent = Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null)
                    )
                    context.startActivity(intent)
                }
            ) {
                Text("Einstellungen", color = CrusherColors.TextPrimary)
            }
        }
    }
}
