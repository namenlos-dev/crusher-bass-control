package com.crusher.basscontrol.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crusher.basscontrol.bluetooth.BluetoothConnectionState
import com.crusher.basscontrol.data.AutoBassProfile
import com.crusher.basscontrol.data.BassControlMode
import com.crusher.basscontrol.data.BassEngineConfig
import com.crusher.basscontrol.data.BassPreset
import com.crusher.basscontrol.data.CrusherWheelAction
import com.crusher.basscontrol.data.ThresholdMode
import com.crusher.basscontrol.ui.components.CrusherPermissions
import com.crusher.basscontrol.ui.components.PermissionRequestCard
import com.crusher.basscontrol.ui.components.SpectrumCurveEditorCard
import com.crusher.basscontrol.ui.theme.CrusherColors
import com.crusher.basscontrol.voice.VoiceControlState
import kotlin.math.roundToInt

@Composable
fun CrusherMainScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var missingPermissions by remember {
        mutableStateOf(CrusherPermissions.missingPermissions(context))
    }
    var showSavePresetDialog by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        missingPermissions = CrusherPermissions.missingPermissions(context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                missingPermissions = CrusherPermissions.missingPermissions(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CrusherColors.Background)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Header: Connection status, Connect/Disconnect, Pause/Resume & Live Level Badge
        HeaderCard(
            connectionState = state.connectionState,
            lastSentLevel = state.lastSentLevel,
            isServiceRunning = state.isServiceRunning,
            isPaused = state.isPaused,
            hasAllPermissions = missingPermissions.isEmpty(),
            onConnect = {
                if (missingPermissions.isNotEmpty()) {
                    permissionLauncher.launch(missingPermissions.toTypedArray())
                } else {
                    viewModel.onConnectClick()
                }
            },
            onDisconnect = viewModel::onDisconnectClick,
            onTogglePause = viewModel::onTogglePause
        )

        if (missingPermissions.isNotEmpty()) {
            PermissionRequestCard(
                missingPermissions = missingPermissions,
                onRequestPermissions = {
                    permissionLauncher.launch(missingPermissions.toTypedArray())
                }
            )
        }

        state.visualizerError?.let { errorMsg ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF1F120A))
                    .border(1.dp, CrusherColors.AccentOrange, RoundedCornerShape(12.dp))
                    .padding(12.dp)
            ) {
                Text(
                    text = errorMsg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFFFD6B0)
                )
            }
        }

        // 2. Live-Visualizer & 10-Band EQ Boost + Multipoint Threshold Curve Editor (20 Hz – 200 Hz)
        val activeThresholdDb = if (state.config.isAutoThresholdActive) {
            state.latestFrame.effectiveThresholdDb
        } else {
            state.config.thresholdDb
        }
        val activeThresholdPoints = if (state.config.isAutoThresholdActive &&
            state.latestFrame.effectiveThresholdPoints.isNotEmpty()
        ) {
            state.latestFrame.effectiveThresholdPoints
        } else {
            state.config.thresholdPoints
        }
        val activeControlPoints = if (state.config.isFullAutoActive &&
            state.latestFrame.effectiveControlPoints.isNotEmpty()
        ) {
            state.latestFrame.effectiveControlPoints
        } else {
            state.config.controlPoints
        }
        SpectrumCurveEditorCard(
            spectrum = state.latestFrame.displaySpectrum,
            controlPoints = activeControlPoints,
            thresholdPoints = activeThresholdPoints,
            thresholdDb = activeThresholdDb,
            thresholdModeLabel = state.latestFrame.activeThresholdModeLabel,
            isAutoThreshold = state.config.isAutoThresholdActive,
            isFullAuto = state.config.isFullAutoActive,
            signatureLabel = state.latestFrame.detectedSignatureLabel,
            onUpdateControlPoint = viewModel::onUpdateControlPoint,
            onUpdateThresholdPoint = viewModel::onUpdateThresholdPoint
        )

        // 3. Mode & Fine-Tuning Controls
        FineTuningCard(
            config = state.config,
            liveAutoThresholdDb = state.latestFrame.effectiveThresholdDb,
            liveAttackMs = state.latestFrame.effectiveAttackMs,
            liveReleaseMs = state.latestFrame.effectiveReleaseMs,
            signatureLabel = state.latestFrame.detectedSignatureLabel,
            currentTrackTitle = state.currentTrackTitle,
            onSelectMode = viewModel::onSelectControlMode,
            onSelectAutoProfile = viewModel::onSelectAutoProfile,
            onSelectThresholdMode = viewModel::onSelectThresholdMode,
            onSelectWheelAction = viewModel::onSelectWheelAction,
            onRecalibrateSong = viewModel::onRecalibrateSong,
            onAutoSensitivityChange = viewModel::onUpdateAutoSensitivity,
            onThresholdChange = viewModel::onUpdateThresholdDb,
            onAttackChange = viewModel::onUpdateAttackMs,
            onReleaseChange = viewModel::onUpdateReleaseMs
        )

        // 4. Native Skullcandy Channel-11 Voice Control + Full Command List
        VoiceControlCard(
            enabled = state.voiceControlEnabled,
            voiceState = state.voiceControlState,
            lastCommand = state.lastVoiceCommand,
            isBluetoothConnected = state.connectionState is BluetoothConnectionState.Connected,
            onToggleVoiceControl = viewModel::onToggleVoiceControl,
            onDownloadModel = { viewModel.onDownloadVoiceModel(autoEnableAfterDownload = true) }
        )

        // 5. Presets Selector & Custom Preset Management
        PresetsCard(
            presets = state.presets,
            activePresetId = state.activePresetId,
            onSelectPreset = viewModel::onSelectPreset,
            onDeletePreset = viewModel::onDeleteCustomPreset,
            onAddPresetClick = { showSavePresetDialog = true }
        )

        Spacer(modifier = Modifier.height(16.dp))
    }

    if (showSavePresetDialog) {
        SavePresetDialog(
            onDismiss = { showSavePresetDialog = false },
            onConfirm = { name ->
                viewModel.onSaveCustomPreset(name)
                showSavePresetDialog = false
            }
        )
    }
}

@Composable
private fun HeaderCard(
    connectionState: BluetoothConnectionState,
    lastSentLevel: Int,
    isServiceRunning: Boolean,
    isPaused: Boolean,
    hasAllPermissions: Boolean,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onTogglePause: () -> Unit
) {
    val statusColor by animateColorAsState(
        targetValue = when (connectionState) {
            is BluetoothConnectionState.Connected ->
                if (isPaused) CrusherColors.AccentOrange else CrusherColors.AccentBlue
            is BluetoothConnectionState.Connecting -> CrusherColors.AccentOrange
            is BluetoothConnectionState.Error -> Color(0xFFFF5252)
            BluetoothConnectionState.Disconnected -> CrusherColors.TextMuted
        },
        label = "statusColor"
    )

    val animatedLevelFraction by animateFloatAsState(
        targetValue = (lastSentLevel / 100f).coerceIn(0f, 1f),
        label = "levelFraction"
    )

    val isConnectedOrConnecting = connectionState is BluetoothConnectionState.Connected ||
        connectionState is BluetoothConnectionState.Connecting ||
        isServiceRunning

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CrusherColors.Surface)
            .border(1.dp, CrusherColors.Border, RoundedCornerShape(18.dp))
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Crusher ANC 2",
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(modifier = Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Spacer(modifier = Modifier.width(7.dp))
                    val statusLabel = when (connectionState) {
                        is BluetoothConnectionState.Connected ->
                            if (isPaused) "Pausiert (${connectionState.macAddress})"
                            else "Verbunden • ${connectionState.macAddress}"
                        is BluetoothConnectionState.Connecting ->
                            "Verbinde mit ${connectionState.deviceName}…"
                        is BluetoothConnectionState.Error ->
                            connectionState.message
                        BluetoothConnectionState.Disconnected ->
                            "Getrennt • Bereit für SPP"
                    }
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = CrusherColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (lastSentLevel > 0) CrusherColors.AccentOrangeSoft
                        else CrusherColors.SurfaceElevated
                    )
                    .border(
                        width = 1.dp,
                        color = if (lastSentLevel > 0) CrusherColors.AccentOrange else CrusherColors.Border,
                        shape = RoundedCornerShape(12.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "Level: $lastSentLevel / 100",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (lastSentLevel > 0) CrusherColors.AccentOrange else CrusherColors.TextSecondary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        LinearProgressIndicator(
            progress = { animatedLevelFraction },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp)),
            color = CrusherColors.AccentOrange,
            trackColor = CrusherColors.SurfaceElevated
        )

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!isConnectedOrConnecting) {
                Button(
                    onClick = onConnect,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CrusherColors.AccentOrange,
                        contentColor = Color.Black
                    )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bluetooth,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (hasAllPermissions) "Verbinden" else "Berechtigen & Verbinden",
                        fontWeight = FontWeight.SemiBold
                    )
                }
            } else {
                OutlinedButton(
                    onClick = onDisconnect,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(
                        imageVector = if (connectionState is BluetoothConnectionState.Connected) {
                            Icons.Rounded.BluetoothConnected
                        } else {
                            Icons.Rounded.BluetoothDisabled
                        },
                        contentDescription = null,
                        tint = CrusherColors.AccentOrange,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Trennen", color = CrusherColors.AccentOrange)
                }

                Button(
                    onClick = onTogglePause,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isPaused) CrusherColors.AccentBlue else CrusherColors.SurfaceElevated,
                        contentColor = if (isPaused) Color.Black else CrusherColors.TextPrimary
                    )
                ) {
                    Icon(
                        imageVector = if (isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isPaused) "Fortsetzen" else "Pausieren")
                }
            }
        }
    }
}

@Composable
private fun FineTuningCard(
    config: BassEngineConfig,
    liveAutoThresholdDb: Float,
    liveAttackMs: Float,
    liveReleaseMs: Float,
    signatureLabel: String?,
    currentTrackTitle: String?,
    onSelectMode: (BassControlMode) -> Unit,
    onSelectAutoProfile: (AutoBassProfile) -> Unit,
    onSelectThresholdMode: (ThresholdMode) -> Unit,
    onSelectWheelAction: (CrusherWheelAction) -> Unit,
    onRecalibrateSong: () -> Unit,
    onAutoSensitivityChange: (Float) -> Unit,
    onThresholdChange: (Float) -> Unit,
    onAttackChange: (Float) -> Unit,
    onReleaseChange: (Float) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CrusherColors.Surface)
            .border(1.dp, CrusherColors.Border, RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Modus & Feintuning",
                    style = MaterialTheme.typography.titleMedium
                )
                val subtitle = when (config.controlMode) {
                    BassControlMode.FULL_AUTO -> buildString {
                        append("Full-Auto: passt 10-Band, THR & Envelope pro Song an")
                        if (!currentTrackTitle.isNullOrBlank()) {
                            append(" • $currentTrackTitle")
                        }
                    }
                    BassControlMode.AUTO_THRESHOLD ->
                        "Auto-Threshold: eigener 10-Band EQ + Auto-Schwellenwert"
                    BassControlMode.MANUAL ->
                        "Manuell: volle Kontrolle (-55 dB bis 0 dB)"
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = CrusherColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (config.isAutoThresholdActive) {
                IconButton(onClick = onRecalibrateSong) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Song neu kalibrieren",
                        tint = CrusherColors.AccentBlue
                    )
                }
            }
        }

        // 3-Way Mode Selector: Full-Auto | Auto-THR | Manuell
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val modes = listOf(
                BassControlMode.FULL_AUTO to "Full-Auto",
                BassControlMode.AUTO_THRESHOLD to "Auto-THR",
                BassControlMode.MANUAL to "Manuell"
            )
            modes.forEach { (mode, label) ->
                val selected = config.controlMode == mode
                FilterChip(
                    selected = selected,
                    onClick = { onSelectMode(mode) },
                    label = { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) },
                    modifier = Modifier.weight(1f),
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = CrusherColors.SurfaceElevated,
                        labelColor = CrusherColors.TextSecondary,
                        selectedContainerColor = if (mode == BassControlMode.FULL_AUTO) {
                            CrusherColors.AccentBlueSoft
                        } else {
                            CrusherColors.AccentOrangeSoft
                        },
                        selectedLabelColor = Color.White
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = selected,
                        borderColor = CrusherColors.Border,
                        selectedBorderColor = if (mode == BassControlMode.FULL_AUTO) {
                            CrusherColors.AccentBlue
                        } else {
                            CrusherColors.AccentOrange
                        }
                    )
                )
            }
        }

        if (config.isFullAutoActive) {
            // 7 selectable Auto-Bass Styles
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AutoBassProfile.entries.forEach { profile ->
                    val selected = config.autoProfile == profile
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectAutoProfile(profile) },
                        label = {
                            Text(
                                text = profile.displayName,
                                fontSize = 12.sp,
                                maxLines = 1,
                                softWrap = false
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = CrusherColors.SurfaceElevated,
                            labelColor = CrusherColors.TextSecondary,
                            selectedContainerColor = CrusherColors.AccentBlueSoft,
                            selectedLabelColor = Color.White
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            borderColor = CrusherColors.Border,
                            selectedBorderColor = CrusherColors.AccentBlue
                        )
                    )
                }
            }
        }

        if (config.isAutoThresholdActive) {
            // 4-Way Threshold Mode Selector: Auto | Boost | Kick | Soft
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Threshold-Modus (Auto wechselt je nach Song-Signatur)",
                    style = MaterialTheme.typography.labelSmall,
                    color = CrusherColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ThresholdMode.entries.forEach { tm ->
                        val selected = config.thresholdMode == tm
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectThresholdMode(tm) },
                            label = {
                                Text(
                                    text = tm.displayName,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            },
                            modifier = Modifier.weight(1f),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = CrusherColors.SurfaceElevated,
                                labelColor = CrusherColors.TextSecondary,
                                selectedContainerColor = if (tm == ThresholdMode.AUTO) {
                                    CrusherColors.AccentBlueSoft
                                } else {
                                    CrusherColors.AccentOrangeSoft
                                },
                                selectedLabelColor = Color.White
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = CrusherColors.Border,
                                selectedBorderColor = if (tm == ThresholdMode.AUTO) {
                                    CrusherColors.AccentBlue
                                } else {
                                    CrusherColors.AccentOrange
                                }
                            )
                        )
                    }
                }
            }

            val sensPercent = (config.autoThresholdSensitivity * 100f).roundToInt()
            TuningSliderRow(
                label = "Auto-Sensitivität (Live: ${liveAutoThresholdDb.roundToInt()} dB)",
                valueText = "$sensPercent%",
                value = config.autoThresholdSensitivity,
                valueRange = 0f..1f,
                accentColor = CrusherColors.AccentOrange,
                onValueChange = onAutoSensitivityChange
            )
        } else {
            TuningSliderRow(
                label = "Threshold (Schwellenwert)",
                valueText = "${config.thresholdDb.roundToInt()} dB",
                value = config.thresholdDb,
                valueRange = BassEngineConfig.MIN_THRESHOLD_DB..BassEngineConfig.MAX_THRESHOLD_DB,
                accentColor = CrusherColors.AccentOrange,
                onValueChange = onThresholdChange
            )
        }

        if (config.isFullAutoActive) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(CrusherColors.SurfaceElevated)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = signatureLabel ?: "Song-Signatur aktiv",
                    style = MaterialTheme.typography.labelMedium,
                    color = CrusherColors.AccentBlue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "ATK ${liveAttackMs.roundToInt()} ms • REL ${liveReleaseMs.roundToInt()} ms",
                    style = MaterialTheme.typography.labelSmall,
                    color = CrusherColors.TextSecondary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        } else {
            TuningSliderRow(
                label = "Attack (Ansprechzeit)",
                valueText = "${config.attackMs.roundToInt()} ms",
                value = config.attackMs,
                valueRange = BassEngineConfig.MIN_ATTACK_MS..BassEngineConfig.MAX_ATTACK_MS,
                accentColor = CrusherColors.AccentBlue,
                onValueChange = onAttackChange
            )

            TuningSliderRow(
                label = "Release (Ausklingzeit)",
                valueText = "${config.releaseMs.roundToInt()} ms",
                value = config.releaseMs,
                valueRange = BassEngineConfig.MIN_RELEASE_MS..BassEngineConfig.MAX_RELEASE_MS,
                accentColor = CrusherColors.AccentOrange,
                onValueChange = onReleaseChange
            )
        }

        // Crusher Bass Wheel (Headset Hardware Rotor) Assignment
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF06080C))
                .border(1.dp, CrusherColors.Border, RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Crusher Bass-Regler (Pause for better results)",
                style = MaterialTheme.typography.labelMedium,
                color = CrusherColors.TextPrimary
            )

            if (config.controlMode == BassControlMode.MANUAL) {
                Text(
                    text = "Scrollen: Threshold (↑ senkt -2 dB, ↓ erhöht +2 dB)",
                    style = MaterialTheme.typography.labelSmall,
                    color = CrusherColors.AccentOrange
                )
            } else {
                Text(
                    text = "Scrollen am Rad steuert (bei Modi/Presets inkl. Musik-Dimmen + Ansage):",
                    style = MaterialTheme.typography.labelSmall,
                    color = CrusherColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CrusherWheelAction.entries.forEach { action ->
                        val selected = config.wheelAction == action
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectWheelAction(action) },
                            label = {
                                Text(
                                    text = action.displayName,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            modifier = Modifier.weight(1f),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = CrusherColors.SurfaceElevated,
                                labelColor = CrusherColors.TextSecondary,
                                selectedContainerColor = CrusherColors.AccentOrangeSoft,
                                selectedLabelColor = Color.White
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = CrusherColors.Border,
                                selectedBorderColor = CrusherColors.AccentOrange
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TuningSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    accentColor: Color,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = CrusherColors.TextPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(CrusherColors.SurfaceElevated)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.labelMedium,
                    color = accentColor,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = accentColor,
                activeTrackColor = accentColor,
                inactiveTrackColor = CrusherColors.Border
            )
        )
    }
}

@Composable
private fun VoiceControlCard(
    enabled: Boolean,
    voiceState: VoiceControlState,
    lastCommand: String?,
    isBluetoothConnected: Boolean,
    onToggleVoiceControl: (Boolean) -> Unit,
    onDownloadModel: () -> Unit
) {
    var showCommandList by remember { mutableStateOf(true) }

    val isListeningCommand = voiceState is VoiceControlState.ListeningForCommand
    val borderColor = when {
        isListeningCommand -> CrusherColors.AccentBlue
        voiceState is VoiceControlState.CommandExecuted -> CrusherColors.AccentOrange
        voiceState is VoiceControlState.Error -> Color(0xFFFF5252)
        else -> CrusherColors.Border
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CrusherColors.Surface)
            .border(1.dp, borderColor, RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Mic,
                    contentDescription = null,
                    tint = if (enabled && isBluetoothConnected) CrusherColors.AccentBlue else CrusherColors.TextSecondary,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Sprachsteuerung (Ch. 11 Opus)",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val statusText = when (voiceState) {
                        VoiceControlState.ModelMissing -> "Offline-Sprachmodell (~45 MB) einmalig laden"
                        is VoiceControlState.DownloadingModel ->
                            "Lade Sprachmodell… ${(voiceState.progress * 100f).roundToInt()}%"
                        VoiceControlState.Starting -> "Starte Channel 11 & Opus-Decoder…"
                        VoiceControlState.ListeningForWakeWord ->
                            "Aktiv • Sage „Computer“ oder Direktbefehl"
                        is VoiceControlState.ListeningForCommand ->
                            if (voiceState.liveTranscript.isNotBlank()) {
                                "Höre: „${voiceState.liveTranscript}“"
                            } else {
                                "Pling! Warte 5 s auf Befehl…"
                            }
                        is VoiceControlState.CommandExecuted ->
                            "Ausgeführt: ${voiceState.commandLabel}"
                        is VoiceControlState.Error -> voiceState.message
                        VoiceControlState.Disabled ->
                            if (enabled && !isBluetoothConnected) "Wartet auf Bluetooth-Verbindung…"
                            else "Deaktiviert (100 % offline über Ch. 11)"
                    }
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = when (voiceState) {
                            is VoiceControlState.ListeningForCommand -> CrusherColors.AccentBlue
                            is VoiceControlState.CommandExecuted -> CrusherColors.AccentOrange
                            is VoiceControlState.Error -> Color(0xFFFF8A80)
                            else -> CrusherColors.TextSecondary
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Switch(
                checked = enabled,
                onCheckedChange = onToggleVoiceControl,
                enabled = voiceState !is VoiceControlState.DownloadingModel,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.Black,
                    checkedTrackColor = CrusherColors.AccentBlue,
                    uncheckedThumbColor = CrusherColors.TextSecondary,
                    uncheckedTrackColor = CrusherColors.SurfaceElevated
                )
            )
        }

        if (voiceState is VoiceControlState.DownloadingModel) {
            LinearProgressIndicator(
                progress = { voiceState.progress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = CrusherColors.AccentBlue,
                trackColor = CrusherColors.SurfaceElevated
            )
        } else if (voiceState is VoiceControlState.ModelMissing) {
            OutlinedButton(
                onClick = onDownloadModel,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = null,
                    tint = CrusherColors.AccentBlue,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Deutsches Offline-Modell laden (~45 MB)", color = CrusherColors.AccentBlue)
            }
        }

        // Toggleable complete command list
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (!lastCommand.isNullOrBlank()) "Letzter Befehl: $lastCommand" else "Alle Sprachbefehle",
                style = MaterialTheme.typography.labelSmall,
                color = if (!lastCommand.isNullOrBlank()) CrusherColors.AccentOrange else CrusherColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { showCommandList = !showCommandList }) {
                Text(
                    text = if (showCommandList) "Ausblenden" else "Anzeigen",
                    fontSize = 12.sp,
                    color = CrusherColors.AccentBlue
                )
            }
        }

        if (showCommandList) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF06080C))
                    .border(1.dp, CrusherColors.Border, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CommandCategoryBlock(
                    title = "Direkt (ohne Wakeword)",
                    accent = CrusherColors.AccentBlue,
                    entries = listOf(
                        "„Pause“ / „Stopp“" to "Musik pausieren",
                        "„Weiter“ / „Nächster“" to "Nächster Song (oder Fortsetzen wenn pausiert)",
                        "„Zurück“" to "Vorheriger Song",
                        "„Lauter“ / „Leiser“" to "Medienlautstärke regeln"
                    )
                )

                CommandCategoryBlock(
                    title = "Nach „Computer“ + Pling (5 s Fenster)",
                    accent = CrusherColors.AccentOrange,
                    entries = listOf(
                        "„Bass aus“ / „Bass an“" to "Crusher Haptik pausieren / fortsetzen",
                        "„Full-Auto“ / „Automatik“" to "Full-Auto-Modus aktivieren",
                        "„Only Subbass“ / „Sub“" to "Profil: Only Subbass",
                        "„Tiefbass“" to "Profil: Tiefbass",
                        "„Kick-Bass“ / „Kick“" to "Profil: Kick-Bass",
                        "„Kick-Punch“ / „Punch“" to "Profil: Kick-Punch",
                        "„Mid-Bass“ / „Mittel“" to "Profil: Mid-Bass",
                        "„Warm“" to "Profil: Warm",
                        "„Balanced“ / „Normal“" to "Profil: Balanced",
                        "„Spotify“ / „Musik“" to "Spotify öffnen & abspielen",
                        "„Assistent“ / „Google“" to "Sprachassistent starten"
                    )
                )
            }
        }
    }
}

@Composable
private fun CommandCategoryBlock(
    title: String,
    accent: Color,
    entries: List<Pair<String, String>>
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = accent,
            fontWeight = FontWeight.Bold
        )
        entries.forEach { (phrase, action) ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    text = phrase,
                    style = MaterialTheme.typography.labelSmall,
                    color = CrusherColors.TextPrimary,
                    modifier = Modifier.weight(0.46f)
                )
                Text(
                    text = action,
                    style = MaterialTheme.typography.labelSmall,
                    color = CrusherColors.TextSecondary,
                    modifier = Modifier.weight(0.54f)
                )
            }
        }
    }
}

@Composable
private fun PresetsCard(
    presets: List<BassPreset>,
    activePresetId: String?,
    onSelectPreset: (BassPreset) -> Unit,
    onDeletePreset: (BassPreset) -> Unit,
    onAddPresetClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CrusherColors.Surface)
            .border(1.dp, CrusherColors.Border, RoundedCornerShape(18.dp))
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Presets",
                style = MaterialTheme.typography.titleMedium
            )
            TextButton(onClick = onAddPresetClick) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "Preset speichern",
                    tint = CrusherColors.AccentBlue,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Speichern", color = CrusherColors.AccentBlue, fontSize = 13.sp)
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            presets.forEach { preset ->
                val selected = preset.id == activePresetId
                FilterChip(
                    selected = selected,
                    onClick = { onSelectPreset(preset) },
                    label = {
                        Text(
                            text = preset.name,
                            fontSize = 13.sp
                        )
                    },
                    trailingIcon = if (!preset.isBuiltIn) {
                        {
                            IconButton(
                                onClick = { onDeletePreset(preset) },
                                modifier = Modifier.size(18.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Preset löschen",
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    } else null,
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = CrusherColors.SurfaceElevated,
                        labelColor = CrusherColors.TextSecondary,
                        selectedContainerColor = CrusherColors.AccentOrangeSoft,
                        selectedLabelColor = Color.White
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = selected,
                        borderColor = CrusherColors.Border,
                        selectedBorderColor = CrusherColors.AccentOrange
                    )
                )
            }
        }
    }
}

@Composable
private fun SavePresetDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CrusherColors.Surface,
        title = { Text("Neues Preset speichern", color = CrusherColors.TextPrimary) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Preset-Name") },
                placeholder = { Text("z. B. Deep Techno") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name) },
                enabled = name.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CrusherColors.AccentOrange,
                    contentColor = Color.Black
                )
            ) {
                Text("Speichern", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Abbrechen", color = CrusherColors.TextSecondary)
            }
        }
    )
}
