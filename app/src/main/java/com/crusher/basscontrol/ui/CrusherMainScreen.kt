package com.crusher.basscontrol.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crusher.basscontrol.bluetooth.AncMode
import com.crusher.basscontrol.bluetooth.BluetoothConnectionState
import com.crusher.basscontrol.bluetooth.DeviceEqPreset
import com.crusher.basscontrol.bluetooth.HeadsetButton
import com.crusher.basscontrol.bluetooth.HeadsetButtonAction
import com.crusher.basscontrol.bluetooth.HeadsetSettingsState
import com.crusher.basscontrol.data.AppLanguage
import com.crusher.basscontrol.data.AutoBassProfile
import com.crusher.basscontrol.data.BASS_OFF_PRESET_ID
import com.crusher.basscontrol.data.BassControlMode
import com.crusher.basscontrol.data.BassEngineConfig
import com.crusher.basscontrol.data.BassPreset
import com.crusher.basscontrol.data.CrusherWheelAction
import com.crusher.basscontrol.data.CustomEqPreset
import com.crusher.basscontrol.data.MediaContextCategory
import com.crusher.basscontrol.data.ThresholdMode
import com.crusher.basscontrol.service.CrusherNotificationListener
import com.crusher.basscontrol.ui.components.CrusherPermissions
import com.crusher.basscontrol.ui.components.PermissionRequestCard
import com.crusher.basscontrol.ui.components.SpectrumCurveEditorCard
import com.crusher.basscontrol.ui.theme.CrusherColors
import com.crusher.basscontrol.voice.VoiceControlState
import kotlin.math.roundToInt

private enum class MobilePage {
    HOME,
    BASS_CONTROL,
    ON_DEVICE_EQ,
    ANC,
    VOICE_CONTROL,
    EXTRAS,
    SETTINGS
}

@Composable
fun CrusherMainScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val hapticLabStatus by viewModel.hapticLabStatus.collectAsStateWithLifecycle()
    val hapticTimerRemainingSec by viewModel.hapticTimerRemainingSec.collectAsStateWithLifecycle()
    val hapticSweepFreqHz by viewModel.hapticSweepFreqHz.collectAsStateWithLifecycle()
    val activeMediaCategory by viewModel.activeMediaCategory.collectAsStateWithLifecycle()
    val strings = remember(state.config.language) { AppStrings.forLanguage(state.config.language) }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var missingPermissions by remember {
        mutableStateOf(CrusherPermissions.missingPermissions(context))
    }
    var currentPage by remember { mutableStateOf(MobilePage.HOME) }
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var showSaveEqPresetDialog by remember { mutableStateOf(false) }
    var showProfileWizard by remember { mutableStateOf(false) }
    var showPluginBuilder by remember { mutableStateOf(false) }
    val plugins by viewModel.plugins.collectAsStateWithLifecycle()
    var showExportPresetDialog by remember { mutableStateOf(false) }
    var showImportPresetDialog by remember { mutableStateOf(false) }
    var pendingExportJson by remember { mutableStateOf<String?>(null) }
    var importPresetRawInput by remember { mutableStateOf("") }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val content = pendingExportJson
        if (uri != null && content != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
            }
        }
        pendingExportJson = null
    }

    val importJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()?.let { text ->
                importPresetRawInput = text
            }
        }
    }

    val scanQrCameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview()
    ) { bitmap ->
        if (bitmap != null) {
            val decoded = QrCodeUtil.decodeQrFromBitmap(bitmap)
            if (!decoded.isNullOrBlank()) {
                importPresetRawInput = decoded
            }
        }
    }

    val scanQrGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    android.graphics.BitmapFactory.decodeStream(stream)
                }
            }.getOrNull()?.let { bmp ->
                val decoded = QrCodeUtil.decodeQrFromBitmap(bmp)
                if (!decoded.isNullOrBlank()) {
                    importPresetRawInput = decoded
                }
            }
        }
    }

    BackHandler(enabled = currentPage != MobilePage.HOME) {
        currentPage = MobilePage.HOME
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        missingPermissions = CrusherPermissions.missingPermissions(context)
        if (missingPermissions.isEmpty()) {
            viewModel.tryAutoConnectIfCrusherConnected()
        }
    }

    LaunchedEffect(missingPermissions.isEmpty()) {
        if (missingPermissions.isEmpty()) {
            viewModel.tryAutoConnectIfCrusherConnected()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.setUiVisible(true)
                Lifecycle.Event.ON_RESUME -> {
                    viewModel.setUiVisible(true)
                    missingPermissions = CrusherPermissions.missingPermissions(context)
                    if (missingPermissions.isEmpty()) {
                        viewModel.tryAutoConnectIfCrusherConnected()
                    }
                }
                Lifecycle.Event.ON_STOP -> viewModel.setUiVisible(false)
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            viewModel.setUiVisible(false)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val isConn = state.connectionState is BluetoothConnectionState.Connected

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CrusherColors.Background)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 0. Top Companion Bar (or Back Bar when inside a sub-page)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (currentPage == MobilePage.HOME) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "CRUSHER ANC 2",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.8.sp,
                        color = CrusherColors.TextPrimary
                    )
                    Text(
                        text = "Companion",
                        fontSize = 13.sp,
                        color = CrusherColors.TextMuted
                    )
                }
            } else {
                val pageTitle = when (currentPage) {
                    MobilePage.BASS_CONTROL -> strings.tileBassControl
                    MobilePage.ON_DEVICE_EQ -> strings.tileOnDeviceEq
                    MobilePage.ANC -> strings.tileAncHeadset
                    MobilePage.VOICE_CONTROL -> strings.tileVoiceControl
                    MobilePage.EXTRAS -> strings.tileExtras
                    MobilePage.SETTINGS -> strings.tilePresets
                    MobilePage.HOME -> "CRUSHER ANC 2"
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { currentPage = MobilePage.HOME }
                        .padding(vertical = 4.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "← ${strings.btnBack}",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CrusherColors.TextSecondary
                    )
                    Text(
                        text = "•",
                        color = CrusherColors.TextMuted
                    )
                    Text(
                        text = pageTitle,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = CrusherColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (isConn) CrusherColors.ConnectedGreenBg else CrusherColors.Surface)
                    .border(
                        1.dp,
                        if (isConn) CrusherColors.ConnectedGreenBorder else CrusherColors.Border,
                        RoundedCornerShape(14.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = if (isConn) "● CONNECTED" else "● STANDBY",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    color = if (isConn) CrusherColors.ConnectedGreen else CrusherColors.TextSecondary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        when (currentPage) {
            MobilePage.HOME -> {
                HeaderCard(
                    connectionState = state.connectionState,
                    lastSentLevel = state.lastSentLevel,
                    headsetSettings = state.headsetSettings,
                    isServiceRunning = state.isServiceRunning,
                    isPaused = state.isPaused,
                    hasAllPermissions = missingPermissions.isEmpty(),
                    selectedLanguage = state.config.language,
                    strings = strings,
                    onSelectLanguage = viewModel::onSelectLanguage,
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

                // 2x3 Rounded-Square Feature Tiles Grid (Zero endless scrolling!)
                val bassSubtitle = when (state.config.controlMode) {
                    BassControlMode.FULL_AUTO -> "Full-Auto • ${state.config.autoProfile.displayName}"
                    BassControlMode.AUTO_THRESHOLD -> "Auto-THR • ${state.config.thresholdMode.displayName}"
                    BassControlMode.MANUAL -> "Manual • ${state.config.thresholdDb.roundToInt()} dB"
                }
                val eqSubtitle = if (state.headsetSettings.deviceEqPreset == DeviceEqPreset.CUSTOM) {
                    val activeEqName = state.customEqPresets
                        .firstOrNull { it.id == state.activeCustomEqPresetId }?.name ?: "5-Band"
                    "Custom • $activeEqName"
                } else {
                    state.headsetSettings.deviceEqPreset.label
                }
                val ancSubtitle = when (state.headsetSettings.ancMode) {
                    AncMode.ANC -> "ANC ${state.headsetSettings.ancLevelPercent}%"
                    AncMode.STAY_AWARE -> "Stay-Aware ${state.headsetSettings.stayAwareLevelPercent}%"
                    AncMode.OFF -> "Off"
                }
                val voiceSubtitle = when {
                    !state.voiceControlEnabled -> "Off"
                    state.voiceControlState is VoiceControlState.ListeningForWakeWord -> "Listening"
                    state.voiceControlState is VoiceControlState.ListeningForCommand -> "Wakeword!"
                    else -> "Active"
                }
                val extrasParts = buildList {
                    if (state.config.dspBassBoost) add("DSP Boost")
                    if (state.config.spatial3dEnabled || state.systemSpatialEnabled) add("3D Sound")
                }
                val extrasSubtitle = if (extrasParts.isEmpty()) "Standard" else extrasParts.joinToString(" • ")
                val settingsSubtitle = if (state.headsetSettings.multipointEnabled == true) {
                    "Multipoint On • Buttons"
                } else {
                    "Multipoint • Buttons"
                }

                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        DashboardTile(
                            glyph = "≋",
                            title = strings.tileBassControl,
                            subtitle = bassSubtitle,
                            highlighted = state.lastSentLevel > 5,
                            onClick = { currentPage = MobilePage.BASS_CONTROL },
                            modifier = Modifier.weight(1f)
                        )
                        DashboardTile(
                            glyph = "≡",
                            title = strings.tileOnDeviceEq,
                            subtitle = eqSubtitle,
                            highlighted = state.headsetSettings.deviceEqPreset == DeviceEqPreset.CUSTOM,
                            onClick = { currentPage = MobilePage.ON_DEVICE_EQ },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        DashboardTile(
                            glyph = "◎",
                            title = strings.tileAncHeadset,
                            subtitle = ancSubtitle,
                            highlighted = state.headsetSettings.ancMode != AncMode.OFF && isConn,
                            onClick = { currentPage = MobilePage.ANC },
                            modifier = Modifier.weight(1f)
                        )
                        DashboardTile(
                            glyph = "♪",
                            title = strings.tileVoiceControl,
                            subtitle = voiceSubtitle,
                            highlighted = state.voiceControlEnabled,
                            onClick = { currentPage = MobilePage.VOICE_CONTROL },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        DashboardTile(
                            glyph = "3D",
                            title = strings.tileExtras,
                            subtitle = extrasSubtitle,
                            highlighted = extrasParts.isNotEmpty(),
                            onClick = { currentPage = MobilePage.EXTRAS },
                            modifier = Modifier.weight(1f)
                        )
                        DashboardTile(
                            glyph = "⚙",
                            title = strings.tilePresets,
                            subtitle = settingsSubtitle,
                            highlighted = state.headsetSettings.multipointEnabled == true,
                            onClick = { currentPage = MobilePage.SETTINGS },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            MobilePage.BASS_CONTROL -> {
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
                // Live Bass Level Indicator inside Bass Control tab
                LiveBassLevelBarCard(
                    lastSentLevel = state.lastSentLevel,
                    isPaused = state.isPaused,
                    isConnected = isConn
                )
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
                    onUpdateThresholdPoint = viewModel::onUpdateThresholdPoint,
                    title = strings.spectrumTitle,
                    slidersShowLabel = strings.slidersShow,
                    slidersHideLabel = strings.slidersHide,
                    boostTabLabel = strings.boostCurveTab,
                    thresholdTabLabel = strings.thresholdCurveTab
                )
                FineTuningCard(
                    config = state.config,
                    liveAutoThresholdDb = state.latestFrame.effectiveThresholdDb,
                    liveAttackMs = state.latestFrame.effectiveAttackMs,
                    liveReleaseMs = state.latestFrame.effectiveReleaseMs,
                    signatureLabel = state.latestFrame.detectedSignatureLabel,
                    currentTrackTitle = state.currentTrackTitle,
                    strings = strings,
                    onSelectMode = viewModel::onSelectControlMode,
                    onSelectAutoProfile = viewModel::onSelectAutoProfile,
                    onSelectThresholdMode = viewModel::onSelectThresholdMode,
                    onToggleWheelControl = viewModel::onToggleWheelControl,
                    onSelectWheelAction = viewModel::onSelectWheelAction,
                    onRecalibrateSong = viewModel::onRecalibrateSong,
                    onAutoSensitivityChange = viewModel::onUpdateAutoSensitivity,
                    onThresholdChange = viewModel::onUpdateThresholdDb,
                    onAttackChange = viewModel::onUpdateAttackMs,
                    onReleaseChange = viewModel::onUpdateReleaseMs,
                    onToggleOnsetDropBoost = viewModel::onToggleOnsetDropBoost,
                    onToggleHapticStabilizer = viewModel::onToggleHapticStabilizer,
                    onToggleExplosionAftershock = viewModel::onToggleExplosionAftershock,
                    onUpdateSmartParams = viewModel::onUpdateSmartHapticsParams,
                    onResetSmartDefaults = viewModel::onResetSmartHapticsDefaults
                )
                // Preset Import / Export Bar (User-Profile EQ Creator lives in Extras tab)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { showExportPresetDialog = true },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                    ) {
                        Text(strings.btnExport, fontSize = 12.sp, color = CrusherColors.TextPrimary, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            importPresetRawInput = ""
                            showImportPresetDialog = true
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                    ) {
                        Text(strings.btnImport, fontSize = 12.sp, color = CrusherColors.TextPrimary, maxLines = 1)
                    }
                }
                PresetsCard(
                    presets = state.presets,
                    activePresetId = state.activePresetId,
                    strings = strings,
                    onSelectPreset = viewModel::onSelectPreset,
                    onDeletePreset = viewModel::onDeleteCustomPreset,
                    onAddPresetClick = { showSavePresetDialog = true }
                )
            }

            MobilePage.ON_DEVICE_EQ -> {
                OnDeviceEqPageCard(
                    settings = state.headsetSettings,
                    customEqGainsDb = state.customEqGainsDb,
                    customEqPresets = state.customEqPresets,
                    activeCustomEqPresetId = state.activeCustomEqPresetId,
                    isBluetoothConnected = isConn,
                    strings = strings,
                    onSelectDeviceEq = viewModel::onSelectDeviceEqPreset,
                    onUpdateCustomEqBand = viewModel::onUpdateCustomEqBand,
                    onCommitCustomEq = viewModel::onCommitCustomEqToHeadset,
                    onFlattenCustomEq = viewModel::onFlattenCustomEq,
                    onSelectCustomEqPreset = viewModel::onSelectCustomEqPreset,
                    onDeleteCustomEqPreset = viewModel::onDeleteCustomEqPreset,
                    onSaveCustomEqPresetClick = { showSaveEqPresetDialog = true }
                )
            }

            MobilePage.ANC -> {
                AncOnlyCard(
                    settings = state.headsetSettings,
                    isBluetoothConnected = isConn,
                    strings = strings,
                    onSelectAncMode = viewModel::onSelectAncMode,
                    onUpdateAncLevel = viewModel::onUpdateAncLevel
                )
            }

            MobilePage.VOICE_CONTROL -> {
                VoiceControlCard(
                    enabled = state.voiceControlEnabled,
                    voiceState = state.voiceControlState,
                    lastCommand = state.lastVoiceCommand,
                    isBluetoothConnected = isConn,
                    strings = strings,
                    onToggleVoiceControl = viewModel::onToggleVoiceControl,
                    onDownloadModel = { viewModel.onDownloadVoiceModel(autoEnableAfterDownload = true) }
                )
            }

            MobilePage.EXTRAS -> {
                ExtrasCard(
                    dspBassBoost = state.config.dspBassBoost,
                    spatial3dEnabled = state.config.spatial3dEnabled,
                    systemSpatialEnabled = state.systemSpatialEnabled,
                    strings = strings,
                    onToggleDspBassBoost = viewModel::onToggleDspBassBoost,
                    onToggleSpatial3d = viewModel::onToggleSpatial3d,
                    onOpenSystemSoundSettings = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                )
                HapticLabCard(
                    statusText = hapticLabStatus,
                    timerRemainingSec = hapticTimerRemainingSec,
                    sweepFreqHz = hapticSweepFreqHz,
                    hapticBalance = state.config.hapticBalance,
                    notificationHapticsEnabled = state.config.notificationHapticsEnabled,
                    notificationPulseIntensity = state.config.notificationPulseIntensity,
                    notificationPulseFreqHz = state.config.notificationPulseFreqHz,
                    notificationTtsEnabled = state.config.notificationTtsEnabled,
                    notificationTtsLanguage = state.config.notificationTtsLanguage,
                    notificationAllowedPackages = state.config.notificationAllowedPackages,
                    notificationAccessGranted = CrusherNotificationListener.isPermissionGranted(context),
                    isMetronomeInitiallyRunning = viewModel.isMetronomeRunning(),
                    onTriggerPulse = viewModel::onTriggerHapticPulse,
                    onRunSweep = viewModel::onRunResonanceSweep,
                    onRunLrTest = viewModel::onRunLrStereoTest,
                    onUpdateHapticBalance = viewModel::onUpdateHapticBalance,
                    onToggleMetronome = viewModel::onToggleMetronome,
                    onStartTimer = viewModel::onStartHapticTimer,
                    onStopTimer = viewModel::onStopHapticTimer,
                    onToggleNotificationHaptics = viewModel::onToggleNotificationHaptics,
                    onUpdateNotifIntensity = viewModel::onUpdateNotificationPulseIntensity,
                    onUpdateNotifFreq = viewModel::onUpdateNotificationPulseFreq,
                    onTestNotifPulse = viewModel::onTestNotificationPulse,
                    onToggleNotifTts = viewModel::onToggleNotificationTts,
                    onSelectNotifTtsLang = viewModel::onSelectNotificationTtsLanguage,
                    onToggleNotifApp = viewModel::onToggleNotificationAppPackage,
                    onClearNotifApps = viewModel::onClearNotificationAppFilter,
                    onOpenNotificationAccess = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                )
                SafetyAndAutoContextCard(
                    hapticProtectionEnabled = state.config.hapticProtectionEnabled,
                    batteryPercent = state.headsetSettings.batteryPercent,
                    autoContextEnabled = state.config.autoContextEnabled,
                    activeMediaCategory = activeMediaCategory,
                    contextPresetMap = state.config.contextPresetMap,
                    presets = state.presets,
                    strings = strings,
                    onToggleHapticProtection = viewModel::onToggleHapticProtection,
                    onToggleAutoContext = viewModel::onToggleAutoContext,
                    onSetContextPresetMapping = viewModel::onSetContextPresetMapping
                )
                // User-Profile EQ Creator (Personal Bass Profile Wizard) Card — exclusively in Extras
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(CrusherColors.Surface)
                        .border(1.dp, CrusherColors.Border, RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = strings.wizardTriggerBtn,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = CrusherColors.TextPrimary
                    )
                    Text(
                        text = strings.wizardStep1Desc,
                        fontSize = 11.5.sp,
                        color = CrusherColors.TextSecondary
                    )
                    Button(
                        onClick = { showProfileWizard = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CrusherColors.AccentOrange,
                            contentColor = Color(0xFF0A0B0D)
                        )
                    ) {
                        Text(strings.wizardTriggerBtn, fontWeight = FontWeight.SemiBold)
                    }
                }
                // Visual Block-Based Plugin Builder Entry Card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(CrusherColors.Surface)
                        .border(1.dp, CrusherColors.Border, RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = strings.pluginBuilderTitle,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = CrusherColors.TextPrimary
                        )
                        Text(
                            text = "${plugins.count { it.enabled }}/${plugins.size}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CrusherColors.AccentOrange
                        )
                    }
                    Text(
                        text = strings.pluginBuilderDesc,
                        fontSize = 11.5.sp,
                        color = CrusherColors.TextSecondary
                    )
                    Button(
                        onClick = { showPluginBuilder = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CrusherColors.AccentOrange,
                            contentColor = Color(0xFF0A0B0D)
                        )
                    ) {
                        Text(strings.pluginOpenBuilder, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            MobilePage.SETTINGS -> {
                HeadsetControlsSettingsCard(
                    settings = state.headsetSettings,
                    isBluetoothConnected = isConn,
                    strings = strings,
                    onToggleMultipoint = viewModel::onToggleMultipoint,
                    onQueryButtons = viewModel::onQueryButtonMappings,
                    onSetButtonMapping = viewModel::onSetButtonMapping
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }

    if (showSavePresetDialog) {
        SavePresetDialog(
            strings = strings,
            onDismiss = { showSavePresetDialog = false },
            onConfirm = { name ->
                viewModel.onSaveCustomPreset(name)
                showSavePresetDialog = false
            }
        )
    }

    if (showSaveEqPresetDialog) {
        SavePresetDialog(
            strings = strings.copy(savePresetDialogTitle = strings.saveEqPresetDialogTitle),
            onDismiss = { showSaveEqPresetDialog = false },
            onConfirm = { name ->
                viewModel.onSaveCustomEqPreset(name)
                showSaveEqPresetDialog = false
            }
        )
    }

    if (showPluginBuilder) {
        VisualPluginBuilderDialog(
            plugins = plugins,
            presets = state.presets,
            strings = strings,
            onSavePlugins = viewModel::onSavePlugins,
            onExportShareCode = viewModel::onExportPluginShareCode,
            onExportJson = viewModel::onExportPluginJson,
            onParseImported = viewModel::onParseImportedPlugin,
            onTestRun = viewModel::onTestRunPlugin,
            onDismiss = { showPluginBuilder = false }
        )
    }

    if (showProfileWizard) {
        PersonalBassProfileWizardDialog(
            baseConfig = state.config,
            liveSpectrum = state.latestFrame.displaySpectrum,
            liveLevel = state.lastSentLevel,
            strings = strings,
            onPreviewConfig = viewModel::onPreviewWizardConfig,
            onStartDemoLoop = viewModel::onStartDemoLoop,
            onStopDemoLoop = viewModel::onStopDemoLoop,
            onSaveAndApply = { name, cfg ->
                viewModel.onSaveWizardPreset(name, cfg)
                showProfileWizard = false
            },
            onDismiss = { showProfileWizard = false }
        )
    }

    if (showExportPresetDialog) {
        val defaultSelection = remember(state.presets, state.activePresetId) {
            val activeId = state.activePresetId
            if (activeId != null && state.presets.any { it.id == activeId }) {
                setOf(activeId)
            } else {
                state.presets.firstOrNull()?.let { setOf(it.id) } ?: emptySet()
            }
        }
        var selectedIds by remember(showExportPresetDialog) { mutableStateOf(defaultSelection) }
        var showQrPreview by remember(showExportPresetDialog) { mutableStateOf(false) }

        val chosenPresets = remember(selectedIds, state.presets) {
            state.presets.filter { it.id in selectedIds }
        }
        val shareCode = remember(chosenPresets) {
            if (chosenPresets.isEmpty()) "" else runCatching { viewModel.exportPresetsShareCode(chosenPresets) }.getOrDefault("")
        }
        val jsonText = remember(chosenPresets) {
            if (chosenPresets.isEmpty()) "" else runCatching { viewModel.exportPresetsJson(chosenPresets) }.getOrDefault("")
        }
        val qrBitmap = remember(shareCode, showQrPreview) {
            if (showQrPreview && shareCode.isNotBlank()) QrCodeUtil.generateQrBitmap(shareCode, 480) else null
        }

        AlertDialog(
            onDismissRequest = { showExportPresetDialog = false },
            containerColor = CrusherColors.Surface,
            title = { Text("${strings.btnExport} (${chosenPresets.size}/${state.presets.size})", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = { selectedIds = state.presets.map { it.id }.toSet() },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                        ) { Text("Select All", fontSize = 11.sp, color = CrusherColors.TextPrimary) }
                        OutlinedButton(
                            onClick = { selectedIds = emptySet() },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                        ) { Text("Clear", fontSize = 11.sp, color = CrusherColors.TextSecondary) }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        state.presets.forEach { preset ->
                            val checked = preset.id in selectedIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (checked) CrusherColors.SurfaceElevated else CrusherColors.Background)
                                    .border(1.dp, if (checked) CrusherColors.AccentOrange else CrusherColors.Border, RoundedCornerShape(8.dp))
                                    .clickable {
                                        selectedIds = if (checked) selectedIds - preset.id else selectedIds + preset.id
                                    }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(preset.name, fontSize = 12.sp, color = CrusherColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text(
                                    text = if (checked) "Selected" else "Off",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (checked) CrusherColors.ConnectedGreen else CrusherColors.TextMuted
                                )
                            }
                        }
                    }

                    if (chosenPresets.isNotEmpty()) {
                        OutlinedTextField(
                            value = shareCode,
                            onValueChange = {},
                            readOnly = true,
                            maxLines = 3,
                            label = { Text("Share Code (Base64)", fontSize = 10.sp) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("Crusher Preset", shareCode))
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                            ) { Text("Copy Code", fontSize = 11.sp) }
                            OutlinedButton(
                                onClick = {
                                    pendingExportJson = jsonText
                                    val base = if (chosenPresets.size == 1) chosenPresets.first().name.replace(' ', '_') else "crusher_presets_pack"
                                    exportJsonLauncher.launch("$base.json")
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                            ) { Text("Save .json", fontSize = 11.sp, color = CrusherColors.TextPrimary) }
                            OutlinedButton(
                                onClick = { showQrPreview = !showQrPreview },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                            ) { Text(if (showQrPreview) "Hide QR" else "QR Code", fontSize = 11.sp, color = CrusherColors.AccentOrange) }
                        }

                        if (showQrPreview) {
                            if (qrBitmap != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = qrBitmap,
                                    contentDescription = "Preset QR Code",
                                    modifier = Modifier
                                        .size(210.dp)
                                        .align(Alignment.CenterHorizontally)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color.White)
                                        .padding(6.dp)
                                )
                            } else {
                                Text(
                                    text = "Payload too large for a single QR code — select fewer presets or save as .json.",
                                    fontSize = 11.sp,
                                    color = CrusherColors.WarningOrange
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showExportPresetDialog = false }) {
                    Text("OK")
                }
            }
        )
    }

    if (showImportPresetDialog) {
        val parseResult = remember(importPresetRawInput) {
            if (importPresetRawInput.isBlank()) null else viewModel.parseImportedPresets(importPresetRawInput)
        }
        val parsedPresets = parseResult?.getOrNull()
        val parseError = parseResult?.exceptionOrNull()?.message

        AlertDialog(
            onDismissRequest = { showImportPresetDialog = false },
            containerColor = CrusherColors.Surface,
            title = { Text("${strings.btnImport} Preset", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = importPresetRawInput,
                        onValueChange = { importPresetRawInput = it },
                        label = { Text("CRUSHER1 / CRUSHER_PACK1 / JSON") },
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = { importJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                        ) { Text(".json File", fontSize = 11.sp, color = CrusherColors.TextPrimary) }
                        OutlinedButton(
                            onClick = { scanQrCameraLauncher.launch(null) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                        ) { Text("Scan QR", fontSize = 11.sp, color = CrusherColors.AccentOrange) }
                        OutlinedButton(
                            onClick = { scanQrGalleryLauncher.launch("image/*") },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                        ) { Text("QR Image", fontSize = 11.sp, color = CrusherColors.TextPrimary) }
                    }
                    if (!parsedPresets.isNullOrEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            parsedPresets.take(6).forEach { p ->
                                val c = p.config
                                Text(
                                    text = "${p.name} • THR ${c.thresholdDb.roundToInt()} dB • ATK ${c.attackMs.roundToInt()} ms • REL ${c.releaseMs.roundToInt()} ms",
                                    fontSize = 11.sp,
                                    color = CrusherColors.ConnectedGreen
                                )
                            }
                            if (parsedPresets.size > 6) {
                                Text("+${parsedPresets.size - 6} more presets", fontSize = 10.5.sp, color = CrusherColors.TextSecondary)
                            }
                        }
                    } else if (parseError != null) {
                        Text(
                            text = parseError,
                            fontSize = 11.5.sp,
                            color = Color(0xFFFF5252)
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportPresetDialog = false }) {
                    Text(strings.btnCancel)
                }
            },
            confirmButton = {
                Button(
                    enabled = !parsedPresets.isNullOrEmpty(),
                    onClick = {
                        if (!parsedPresets.isNullOrEmpty()) {
                            viewModel.onSaveImportedPresets(parsedPresets)
                            showImportPresetDialog = false
                        }
                    }
                ) {
                    Text(strings.btnSave)
                }
            }
        )
    }
}

@Composable
private fun LiveBassLevelBarCard(
    lastSentLevel: Int,
    isPaused: Boolean,
    isConnected: Boolean
) {
    val animatedFraction by animateFloatAsState(
        targetValue = (lastSentLevel / 100f).coerceIn(0f, 1f),
        label = "bassTabLevel"
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CrusherColors.Surface)
            .border(1.dp, CrusherColors.Border, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "HAPTIK-BASS OUTPUT",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.1.sp,
                color = CrusherColors.TextMuted
            )
            Text(
                text = when {
                    !isConnected -> "Getrennt"
                    isPaused -> "Pausiert • 0 / 100"
                    else -> "$lastSentLevel / 100"
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (isConnected && !isPaused) CrusherColors.AccentOrange else CrusherColors.TextSecondary
            )
        }
        LinearProgressIndicator(
            progress = { if (isConnected && !isPaused) animatedFraction else 0f },
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = CrusherColors.AccentOrange,
            trackColor = CrusherColors.SurfaceElevated
        )
    }
}

@Composable
private fun HeaderCard(
    connectionState: BluetoothConnectionState,
    lastSentLevel: Int,
    headsetSettings: HeadsetSettingsState,
    isServiceRunning: Boolean,
    isPaused: Boolean,
    hasAllPermissions: Boolean,
    selectedLanguage: AppLanguage,
    strings: AppStrings,
    onSelectLanguage: (AppLanguage) -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onTogglePause: () -> Unit
) {
    var showLangMenu by remember { mutableStateOf(false) }
    val statusColor by animateColorAsState(
        targetValue = when (connectionState) {
            is BluetoothConnectionState.Connected ->
                if (isPaused) CrusherColors.ThresholdAmber else CrusherColors.ConnectedGreen
            is BluetoothConnectionState.Connecting -> CrusherColors.ThresholdAmber
            is BluetoothConnectionState.Error -> Color(0xFFFF5252)
            BluetoothConnectionState.Disconnected -> CrusherColors.TextMuted
        },
        label = "statusColor"
    )

    val animatedLevelFraction by animateFloatAsState(
        targetValue = (lastSentLevel / 100f).coerceIn(0f, 1f),
        label = "levelFraction"
    )
    val batteryPct = headsetSettings.batteryPercent
    val animatedBatteryFraction by animateFloatAsState(
        targetValue = ((batteryPct ?: 0) / 100f).coerceIn(0f, 1f),
        label = "batteryFraction"
    )
    val batteryColor = when {
        batteryPct == null -> CrusherColors.TextMuted
        batteryPct <= 15 -> Color(0xFFFF5252)
        batteryPct <= 30 -> CrusherColors.ThresholdAmber
        else -> CrusherColors.ConnectedGreen
    }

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
                            if (isPaused) "${strings.statusPaused} (${connectionState.macAddress})"
                            else "${strings.statusConnected} • ${connectionState.macAddress}"
                        is BluetoothConnectionState.Connecting ->
                            "${strings.statusConnecting} ${connectionState.deviceName}…"
                        is BluetoothConnectionState.Error ->
                            connectionState.message
                        BluetoothConnectionState.Disconnected ->
                            strings.statusDisconnected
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

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(CrusherColors.SurfaceElevated)
                            .border(1.dp, CrusherColors.Border, RoundedCornerShape(10.dp))
                            .clickable { showLangMenu = true }
                            .padding(horizontal = 9.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = selectedLanguage.shortCode,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = CrusherColors.AccentBlue,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    DropdownMenu(
                        expanded = showLangMenu,
                        onDismissRequest = { showLangMenu = false },
                        containerColor = CrusherColors.Surface
                    ) {
                        AppLanguage.entries.forEach { lang ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "${lang.shortCode}  •  ${lang.nativeName}",
                                        color = if (lang == selectedLanguage) CrusherColors.AccentBlue else CrusherColors.TextPrimary,
                                        fontWeight = if (lang == selectedLanguage) FontWeight.Bold else FontWeight.Normal
                                    )
                                },
                                onClick = {
                                    showLangMenu = false
                                    onSelectLanguage(lang)
                                }
                            )
                        }
                    }
                }

                // Circular Battery Percentage Ring Gauge (EVO Companion style)
                Box(
                    modifier = Modifier.size(64.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val stroke = 5.dp.toPx()
                        drawArc(
                            color = CrusherColors.Border,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            style = Stroke(width = stroke, cap = StrokeCap.Round)
                        )
                        if (batteryPct != null && animatedBatteryFraction > 0.01f) {
                            drawArc(
                                color = batteryColor,
                                startAngle = -90f,
                                sweepAngle = 360f * animatedBatteryFraction,
                                useCenter = false,
                                style = Stroke(width = stroke, cap = StrokeCap.Round)
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (batteryPct != null) "$batteryPct%" else "--%",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = CrusherColors.TextPrimary,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text(
                            text = "BATTERY",
                            fontSize = 6.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.7.sp,
                            color = CrusherColors.TextMuted,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Matte-obsidian Crusher ANC 2 headphones hero illustration + telemetry row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CrusherColors.Background)
                .border(1.dp, CrusherColors.Border, RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            HeadsetIllustration(
                isConnected = connectionState is BluetoothConnectionState.Connected,
                modifier = Modifier.size(width = 96.dp, height = 74.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("MODEL", fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, color = CrusherColors.TextMuted)
                    Text(headsetSettings.modelName, style = MaterialTheme.typography.labelSmall, color = CrusherColors.TextPrimary)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("CHIP", fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, color = CrusherColors.TextMuted)
                    Text("${headsetSettings.chipName} • ${headsetSettings.firmwareVersion}", style = MaterialTheme.typography.labelSmall, color = CrusherColors.TextPrimary)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("OUTPUT", fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, color = CrusherColors.TextMuted)
                    Text("$lastSentLevel / 100", style = MaterialTheme.typography.labelSmall, color = CrusherColors.TextPrimary)
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        LinearProgressIndicator(
            progress = { animatedLevelFraction },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp)),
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
                        text = if (hasAllPermissions) strings.btnConnect else strings.btnGrantAndConnect,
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
                    Text(strings.btnDisconnect, color = CrusherColors.AccentOrange)
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(CrusherColors.SurfaceElevated)
                        .border(
                            1.dp,
                            if (!isPaused) CrusherColors.ConnectedGreenBorder else CrusherColors.Border,
                            RoundedCornerShape(12.dp)
                        )
                        .clickable { onTogglePause() }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = strings.tileBassControl,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (!isPaused) CrusherColors.TextPrimary else CrusherColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Switch(
                        checked = !isPaused,
                        onCheckedChange = { onTogglePause() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.Black,
                            checkedTrackColor = CrusherColors.ConnectedGreen,
                            uncheckedThumbColor = CrusherColors.TextMuted,
                            uncheckedTrackColor = CrusherColors.Background
                        )
                    )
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
    strings: AppStrings,
    onSelectMode: (BassControlMode) -> Unit,
    onSelectAutoProfile: (AutoBassProfile) -> Unit,
    onSelectThresholdMode: (ThresholdMode) -> Unit,
    onToggleWheelControl: (Boolean) -> Unit,
    onSelectWheelAction: (CrusherWheelAction) -> Unit,
    onRecalibrateSong: () -> Unit,
    onAutoSensitivityChange: (Float) -> Unit,
    onThresholdChange: (Float) -> Unit,
    onAttackChange: (Float) -> Unit,
    onReleaseChange: (Float) -> Unit,
    onToggleOnsetDropBoost: () -> Unit,
    onToggleHapticStabilizer: () -> Unit,
    onToggleExplosionAftershock: () -> Unit,
    onUpdateSmartParams: (Float, Float, Float, Float, Float, Float) -> Unit,
    onResetSmartDefaults: () -> Unit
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
                    text = strings.modeCardTitle,
                    style = MaterialTheme.typography.titleMedium
                )
                val subtitle = when (config.controlMode) {
                    BassControlMode.FULL_AUTO -> buildString {
                        append(strings.modeSubtitleFullAuto)
                        if (!currentTrackTitle.isNullOrBlank()) {
                            append(" • $currentTrackTitle")
                        }
                    }
                    BassControlMode.AUTO_THRESHOLD -> strings.modeSubtitleAutoThr
                    BassControlMode.MANUAL -> strings.modeSubtitleManual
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
                        contentDescription = strings.recalibrateDesc,
                        tint = CrusherColors.AccentBlue
                    )
                }
            }
        }

        // 3-Way Mode Selector: Full-Auto | Auto-THR | Manual
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val modes = listOf(
                BassControlMode.FULL_AUTO to strings.modeFullAuto,
                BassControlMode.AUTO_THRESHOLD to strings.modeAutoThr,
                BassControlMode.MANUAL to strings.modeManual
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
                    text = strings.thresholdModeHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = CrusherColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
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
                label = "${strings.autoSensitivityLabel} (Live: ${liveAutoThresholdDb.roundToInt()} dB)",
                valueText = "$sensPercent%",
                value = config.autoThresholdSensitivity,
                valueRange = 0f..1f,
                accentColor = CrusherColors.AccentOrange,
                onValueChange = onAutoSensitivityChange
            )
        } else {
            TuningSliderRow(
                label = strings.thresholdSliderLabel,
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
                    text = signatureLabel ?: strings.songSignatureActive,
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
                label = strings.attackSliderLabel,
                valueText = "${config.attackMs.roundToInt()} ms",
                value = config.attackMs,
                valueRange = BassEngineConfig.MIN_ATTACK_MS..BassEngineConfig.MAX_ATTACK_MS,
                accentColor = CrusherColors.AccentBlue,
                onValueChange = onAttackChange
            )

            TuningSliderRow(
                label = strings.releaseSliderLabel,
                valueText = "${config.releaseMs.roundToInt()} ms",
                value = config.releaseMs,
                valueRange = BassEngineConfig.MIN_RELEASE_MS..BassEngineConfig.MAX_RELEASE_MS,
                accentColor = CrusherColors.AccentOrange,
                onValueChange = onReleaseChange
            )
        }

        // Smart Haptics DSP Enhancers (Onset/Drop Boost, Stabilizer, Explosion Aftershock)
        var showSmartAdv by remember { mutableStateOf(false) }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(CrusherColors.SurfaceElevated)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "SMART HAPTICS (DSP)",
                    style = MaterialTheme.typography.labelSmall,
                    color = CrusherColors.TextMuted,
                    letterSpacing = 1.sp
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (showSmartAdv) CrusherColors.AccentBlueSoft else CrusherColors.Surface)
                        .border(
                            1.dp,
                            if (showSmartAdv) CrusherColors.AccentBlue else CrusherColors.Border,
                            RoundedCornerShape(8.dp)
                        )
                        .clickable { showSmartAdv = !showSmartAdv }
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = "⚙",
                        fontSize = 12.sp,
                        color = if (showSmartAdv) Color.White else CrusherColors.TextSecondary
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val smartToggles = listOf(
                    Triple("Onset / Drop", config.onsetDropBoost, onToggleOnsetDropBoost),
                    Triple("Stabilizer", config.hapticStabilizer, onToggleHapticStabilizer),
                    Triple("Aftershock", config.explosionAftershock, onToggleExplosionAftershock)
                )
                smartToggles.forEach { (label, active, onClick) ->
                    FilterChip(
                        selected = active,
                        onClick = onClick,
                        label = {
                            Text(
                                text = label,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                softWrap = false
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = CrusherColors.Surface,
                            labelColor = CrusherColors.TextSecondary,
                            selectedContainerColor = CrusherColors.AccentOrangeSoft,
                            selectedLabelColor = Color.White
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = active,
                            borderColor = CrusherColors.Border,
                            selectedBorderColor = CrusherColors.AccentOrange
                        )
                    )
                }
            }

            if (showSmartAdv) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TuningSliderRow(
                        label = "Onset Sensitivity",
                        valueText = "%.1f".format(config.onsetSensitivity),
                        value = config.onsetSensitivity,
                        valueRange = 0.5f..3.5f,
                        accentColor = CrusherColors.AccentOrange,
                        onValueChange = {
                            onUpdateSmartParams(
                                it, config.onsetBoostStrength, config.stabilizerTarget,
                                config.stabilizerMaxGain, config.aftershockThreshold, config.aftershockDecayMs
                            )
                        }
                    )
                    TuningSliderRow(
                        label = "Drop Boost Strength",
                        valueText = "+${config.onsetBoostStrength.roundToInt()}%",
                        value = config.onsetBoostStrength,
                        valueRange = 5f..35f,
                        accentColor = CrusherColors.AccentOrange,
                        onValueChange = {
                            onUpdateSmartParams(
                                config.onsetSensitivity, it, config.stabilizerTarget,
                                config.stabilizerMaxGain, config.aftershockThreshold, config.aftershockDecayMs
                            )
                        }
                    )
                    TuningSliderRow(
                        label = "Stabilizer Target",
                        valueText = "${config.stabilizerTarget.roundToInt()}%",
                        value = config.stabilizerTarget,
                        valueRange = 60f..100f,
                        accentColor = CrusherColors.AccentBlue,
                        onValueChange = {
                            onUpdateSmartParams(
                                config.onsetSensitivity, config.onsetBoostStrength, it,
                                config.stabilizerMaxGain, config.aftershockThreshold, config.aftershockDecayMs
                            )
                        }
                    )
                    TuningSliderRow(
                        label = "Stabilizer Max Gain",
                        valueText = "%.2f×".format(config.stabilizerMaxGain),
                        value = config.stabilizerMaxGain,
                        valueRange = 1.0f..2.0f,
                        accentColor = CrusherColors.AccentBlue,
                        onValueChange = {
                            onUpdateSmartParams(
                                config.onsetSensitivity, config.onsetBoostStrength, config.stabilizerTarget,
                                it, config.aftershockThreshold, config.aftershockDecayMs
                            )
                        }
                    )
                    TuningSliderRow(
                        label = "Aftershock Trigger",
                        valueText = "${config.aftershockThreshold.roundToInt()}%",
                        value = config.aftershockThreshold,
                        valueRange = 55f..90f,
                        accentColor = CrusherColors.AccentOrange,
                        onValueChange = {
                            onUpdateSmartParams(
                                config.onsetSensitivity, config.onsetBoostStrength, config.stabilizerTarget,
                                config.stabilizerMaxGain, it, config.aftershockDecayMs
                            )
                        }
                    )
                    TuningSliderRow(
                        label = "Aftershock Decay",
                        valueText = "${config.aftershockDecayMs.roundToInt()} ms",
                        value = config.aftershockDecayMs,
                        valueRange = 150f..900f,
                        accentColor = CrusherColors.AccentOrange,
                        onValueChange = {
                            onUpdateSmartParams(
                                config.onsetSensitivity, config.onsetBoostStrength, config.stabilizerTarget,
                                config.stabilizerMaxGain, config.aftershockThreshold, it
                            )
                        }
                    )
                    OutlinedButton(
                        onClick = onResetSmartDefaults,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(vertical = 6.dp)
                    ) {
                        Text("Standardwerte zurücksetzen", fontSize = 11.5.sp, color = CrusherColors.TextPrimary)
                    }
                }
            }
        }

        // Crusher Bass Wheel (Headset Hardware Rotor) Assignment — In Development, OFF by default
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF06080C))
                .border(1.dp, CrusherColors.Border, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.wheelCardTitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (config.wheelControlEnabled) CrusherColors.TextPrimary else CrusherColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Switch(
                    checked = config.wheelControlEnabled,
                    onCheckedChange = onToggleWheelControl,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.Black,
                        checkedTrackColor = CrusherColors.AccentOrange,
                        uncheckedThumbColor = CrusherColors.TextSecondary,
                        uncheckedTrackColor = CrusherColors.SurfaceElevated
                    )
                )
            }

            if (config.wheelControlEnabled) {
                if (config.controlMode == BassControlMode.MANUAL) {
                    Text(
                        text = strings.wheelManualHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = CrusherColors.AccentOrange
                    )
                } else {
                    Text(
                        text = strings.wheelAutoHint,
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
                                        text = strings.wheelActionLabel(action),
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
private fun HeadsetIllustration(
    isConnected: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f + 2.dp.toPx()
        val archW = size.width * 0.72f
        val archH = size.height * 0.84f

        // Outer headband arch
        drawArc(
            brush = Brush.horizontalGradient(
                listOf(Color(0xFF2B2E36), Color(0xFF464B57), Color(0xFF24272F))
            ),
            startAngle = 195f,
            sweepAngle = 150f,
            useCenter = false,
            topLeft = Offset(cx - archW / 2f, cy - archH / 2f),
            size = Size(archW, archH),
            style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round)
        )

        // Metallic brushed yoke hinges
        val hingeW = 4.5.dp.toPx()
        val hingeH = 11.dp.toPx()
        val hingeBrush = Brush.verticalGradient(
            listOf(Color(0xFFD6DAE3), Color(0xFF8C92A0), Color(0xFF525763))
        )
        drawRoundRect(
            brush = hingeBrush,
            topLeft = Offset(cx - archW / 2f - hingeW / 2f, cy - 4.dp.toPx()),
            size = Size(hingeW, hingeH),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
        )
        drawRoundRect(
            brush = hingeBrush,
            topLeft = Offset(cx + archW / 2f - hingeW / 2f, cy - 4.dp.toPx()),
            size = Size(hingeW, hingeH),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
        )

        // Matte earcups
        val cupW = 17.dp.toPx()
        val cupH = 30.dp.toPx()
        val cupOffsetX = archW * 0.40f
        for (sign in listOf(-1f, 1f)) {
            val cupX = cx + sign * cupOffsetX - cupW / 2f
            val cupY = cy + 2.dp.toPx()
            drawRoundRect(
                brush = Brush.linearGradient(
                    listOf(Color(0xFF383C45), Color(0xFF1F2127), Color(0xFF121317))
                ),
                topLeft = Offset(cupX, cupY),
                size = Size(cupW, cupH),
                cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx())
            )
            drawRoundRect(
                color = Color(0xFF424753),
                topLeft = Offset(cupX, cupY),
                size = Size(cupW, cupH),
                cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                style = Stroke(width = 1.dp.toPx())
            )
            if (sign > 0f) {
                drawCircle(
                    color = if (isConnected) CrusherColors.ConnectedGreen else CrusherColors.TextMuted,
                    radius = 1.8.dp.toPx(),
                    center = Offset(cupX + cupW * 0.68f, cupY + cupH * 0.78f)
                )
            }
        }
    }
}

@Composable
private fun SafetyAndAutoContextCard(
    hapticProtectionEnabled: Boolean,
    batteryPercent: Int?,
    autoContextEnabled: Boolean,
    activeMediaCategory: MediaContextCategory?,
    contextPresetMap: Map<String, String>,
    presets: List<BassPreset>,
    strings: AppStrings,
    onToggleHapticProtection: (Boolean) -> Unit,
    onToggleAutoContext: (Boolean) -> Unit,
    onSetContextPresetMapping: (MediaContextCategory, String?) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CrusherColors.Surface)
            .border(1.dp, CrusherColors.Border, RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Haptic Safety Limiter & Battery Saver
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(CrusherColors.SurfaceElevated)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = strings.hapticProtectionTitle,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CrusherColors.TextPrimary
                )
                val batHint = if (hapticProtectionEnabled && batteryPercent != null && batteryPercent <= 25) {
                    " • Akku $batteryPercent% (Skaliert)"
                } else {
                    ""
                }
                Text(
                    text = strings.hapticProtectionDesc + batHint,
                    fontSize = 11.sp,
                    color = CrusherColors.TextSecondary,
                    lineHeight = 14.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = hapticProtectionEnabled,
                onCheckedChange = onToggleHapticProtection,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = CrusherColors.ConnectedGreen
                )
            )
        }

        // 2. Auto-Profile Switching (Media / App Context)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(CrusherColors.SurfaceElevated)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = strings.autoContextTitle,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CrusherColors.TextPrimary
                )
                val activeLabel = activeMediaCategory?.let { "Aktiv: ${it.displayName}" } ?: strings.autoContextDesc
                Text(
                    text = activeLabel,
                    fontSize = 11.sp,
                    color = if (activeMediaCategory != null) CrusherColors.AccentBlue else CrusherColors.TextSecondary,
                    lineHeight = 14.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = autoContextEnabled,
                onCheckedChange = onToggleAutoContext,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = CrusherColors.AccentBlue
                )
            )
        }

        if (autoContextEnabled) {
            MediaContextCategory.entries.forEach { cat ->
                var expanded by remember(cat) { mutableStateOf(false) }
                val mappedId = contextPresetMap[cat.name]
                val mappedName = when (mappedId) {
                    null -> "— Unverändert —"
                    BASS_OFF_PRESET_ID -> "Bass Off"
                    else -> presets.firstOrNull { it.id == mappedId }?.name ?: "— Unverändert —"
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(cat.displayName, fontSize = 12.sp, color = CrusherColors.TextSecondary)
                    Box {
                        OutlinedButton(
                            onClick = { expanded = true },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(mappedName, fontSize = 11.5.sp, color = CrusherColors.TextPrimary, maxLines = 1)
                        }
                        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            DropdownMenuItem(
                                text = { Text("— Unverändert —", fontSize = 12.sp) },
                                onClick = {
                                    onSetContextPresetMapping(cat, null)
                                    expanded = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Bass Off", fontSize = 12.sp, color = CrusherColors.ThresholdAmber) },
                                onClick = {
                                    onSetContextPresetMapping(cat, BASS_OFF_PRESET_ID)
                                    expanded = false
                                }
                            )
                            presets.forEach { p ->
                                DropdownMenuItem(
                                    text = { Text(p.name, fontSize = 12.sp) },
                                    onClick = {
                                        onSetContextPresetMapping(cat, p.id)
                                        expanded = false
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardTile(
    glyph: String,
    title: String,
    subtitle: String,
    highlighted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .height(116.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(CrusherColors.Surface)
            .border(
                width = 1.dp,
                color = if (highlighted) Color(0xFF3A3E4A) else CrusherColors.Border,
                shape = RoundedCornerShape(20.dp)
            )
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (highlighted) CrusherColors.TextPrimary else CrusherColors.SurfaceElevated)
                    .border(
                        1.dp,
                        if (highlighted) CrusherColors.TextPrimary else CrusherColors.Border,
                        RoundedCornerShape(10.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = glyph,
                    fontSize = if (glyph.length > 1) 11.sp else 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (highlighted) CrusherColors.Background else CrusherColors.TextPrimary
                )
            }
            Text(
                text = "›",
                fontSize = 18.sp,
                color = CrusherColors.TextMuted
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = CrusherColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = if (highlighted) CrusherColors.TextPrimary.copy(alpha = 0.8f) else CrusherColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun OnDeviceEqPageCard(
    settings: HeadsetSettingsState,
    customEqGainsDb: List<Float>,
    customEqPresets: List<CustomEqPreset>,
    activeCustomEqPresetId: String?,
    isBluetoothConnected: Boolean,
    strings: AppStrings,
    onSelectDeviceEq: (DeviceEqPreset) -> Unit,
    onUpdateCustomEqBand: (Int, Float) -> Unit,
    onCommitCustomEq: () -> Unit,
    onFlattenCustomEq: () -> Unit,
    onSelectCustomEqPreset: (CustomEqPreset) -> Unit,
    onDeleteCustomEqPreset: (CustomEqPreset) -> Unit,
    onSaveCustomEqPresetClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CrusherColors.Surface)
            .border(1.dp, CrusherColors.Border, RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = strings.deviceEqLabel,
            style = MaterialTheme.typography.titleMedium
        )
        if (!isBluetoothConnected) {
            Text(
                text = strings.headsetConnectHint,
                style = MaterialTheme.typography.labelSmall,
                color = CrusherColors.TextSecondary
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            DeviceEqPreset.entries.forEach { preset ->
                val selected = settings.deviceEqPreset == preset
                FilterChip(
                    selected = selected,
                    onClick = { onSelectDeviceEq(preset) },
                    label = {
                        Text(
                            text = preset.label,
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
                        selectedContainerColor = CrusherColors.TextPrimary,
                        selectedLabelColor = CrusherColors.Background
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = selected,
                        borderColor = CrusherColors.Border,
                        selectedBorderColor = CrusherColors.TextPrimary
                    )
                )
            }
        }

        // Always-accessible 5-Band Custom Hardware PEQ Studio + Custom EQ Presets on the dedicated EQ page
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CrusherColors.Background)
                .border(1.dp, CrusherColors.Border, RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.customEqTitle,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CrusherColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = onFlattenCustomEq,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(strings.btnFlatten, fontSize = 11.sp, color = CrusherColors.TextSecondary)
                    }
                    TextButton(
                        onClick = onSaveCustomEqPresetClick,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("+ ${strings.btnSave}", fontSize = 11.sp, color = CrusherColors.TextPrimary)
                    }
                }
            }

            val bandLabels = listOf("60 Hz", "250 Hz", "1 kHz", "4 kHz", "12 kHz")
            bandLabels.forEachIndexed { idx, label ->
                val gain = customEqGainsDb.getOrElse(idx) { 0f }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = CrusherColors.TextSecondary,
                        modifier = Modifier.width(44.dp)
                    )
                    Slider(
                        value = gain,
                        onValueChange = { v -> onUpdateCustomEqBand(idx, (v * 2f).roundToInt() / 2f) },
                        onValueChangeFinished = onCommitCustomEq,
                        valueRange = -12f..12f,
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(
                            thumbColor = CrusherColors.TextPrimary,
                            activeTrackColor = CrusherColors.TextPrimary,
                            inactiveTrackColor = CrusherColors.SurfaceElevated
                        )
                    )
                    Text(
                        text = String.format(java.util.Locale.US, "%+.1f", gain),
                        style = MaterialTheme.typography.labelSmall,
                        color = CrusherColors.TextPrimary,
                        modifier = Modifier.width(40.dp)
                    )
                }
            }

            customEqPresets.chunked(2).forEach { rowPresets ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    rowPresets.forEach { eqPreset ->
                        val isSel = eqPreset.id == activeCustomEqPresetId
                        FilterChip(
                            selected = isSel,
                            onClick = { onSelectCustomEqPreset(eqPreset) },
                            label = {
                                Text(
                                    text = eqPreset.name,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            trailingIcon = if (!eqPreset.isBuiltIn) {
                                {
                                    Icon(
                                        imageVector = Icons.Rounded.Delete,
                                        contentDescription = strings.deletePresetDesc,
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clickable { onDeleteCustomEqPreset(eqPreset) }
                                    )
                                }
                            } else null,
                            modifier = Modifier.weight(1f),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = CrusherColors.SurfaceElevated,
                                labelColor = CrusherColors.TextSecondary,
                                selectedContainerColor = CrusherColors.TextPrimary,
                                selectedLabelColor = CrusherColors.Background
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = isSel,
                                borderColor = CrusherColors.Border,
                                selectedBorderColor = CrusherColors.TextPrimary
                            )
                        )
                    }
                    if (rowPresets.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun ExtrasCard(
    dspBassBoost: Boolean,
    spatial3dEnabled: Boolean,
    systemSpatialEnabled: Boolean,
    strings: AppStrings,
    onToggleDspBassBoost: (Boolean) -> Unit,
    onToggleSpatial3d: (Boolean) -> Unit,
    onOpenSystemSoundSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CrusherColors.Surface)
            .border(1.dp, CrusherColors.Border, RoundedCornerShape(18.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = strings.extrasTitle,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.8.sp,
            color = CrusherColors.TextMuted
        )

        // DSP Bass Boost row (EVO Companion icon-badge + Switch)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(CrusherColors.SurfaceElevated)
                    .border(1.dp, CrusherColors.Border, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text("~", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = CrusherColors.TextPrimary)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = strings.dspBassBoostTitle,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CrusherColors.TextPrimary
                )
                Text(
                    text = strings.dspBassBoostDesc,
                    fontSize = 11.sp,
                    color = CrusherColors.TextSecondary,
                    lineHeight = 14.sp
                )
            }
            Switch(
                checked = dspBassBoost,
                onCheckedChange = onToggleDspBassBoost,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = CrusherColors.Background,
                    checkedTrackColor = CrusherColors.TextPrimary,
                    uncheckedThumbColor = CrusherColors.TextSecondary,
                    uncheckedTrackColor = CrusherColors.Background
                )
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(CrusherColors.Border)
        )

        // 3D Sound row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(CrusherColors.SurfaceElevated)
                    .border(1.dp, CrusherColors.Border, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text("3D", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CrusherColors.TextPrimary)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = strings.spatial3dTitle,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CrusherColors.TextPrimary
                )
                Text(
                    text = if (systemSpatialEnabled) strings.spatialSystemActive else strings.spatial3dDesc,
                    fontSize = 11.sp,
                    color = if (systemSpatialEnabled) CrusherColors.ConnectedGreen else CrusherColors.TextSecondary,
                    lineHeight = 14.sp
                )
            }
            Switch(
                checked = spatial3dEnabled,
                onCheckedChange = onToggleSpatial3d,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = CrusherColors.Background,
                    checkedTrackColor = CrusherColors.TextPrimary,
                    uncheckedThumbColor = CrusherColors.TextSecondary,
                    uncheckedTrackColor = CrusherColors.Background
                )
            )
        }

        // Universal Android Sound Settings shortcut (works across Samsung, Pixel, OnePlus, Xiaomi, etc.)
        OutlinedButton(
            onClick = onOpenSystemSoundSettings,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(
                text = strings.btnSystemSoundSettings,
                fontSize = 12.sp,
                color = CrusherColors.TextPrimary
            )
        }
        Text(
            text = strings.spatialSystemHint,
            fontSize = 10.5.sp,
            color = CrusherColors.TextMuted,
            lineHeight = 14.sp
        )
    }
}

@Composable
private fun HapticLabCard(
    statusText: String,
    timerRemainingSec: Int,
    sweepFreqHz: Int,
    hapticBalance: Float,
    notificationHapticsEnabled: Boolean,
    notificationPulseIntensity: Int,
    notificationPulseFreqHz: Float,
    notificationTtsEnabled: Boolean,
    notificationTtsLanguage: String,
    notificationAllowedPackages: List<String>,
    notificationAccessGranted: Boolean,
    isMetronomeInitiallyRunning: Boolean,
    onTriggerPulse: (Float) -> Unit,
    onRunSweep: () -> Unit,
    onRunLrTest: (Float) -> Unit,
    onUpdateHapticBalance: (Float) -> Unit,
    onToggleMetronome: (Int, Float) -> Boolean,
    onStartTimer: (Int) -> Unit,
    onStopTimer: () -> Unit,
    onToggleNotificationHaptics: (Boolean) -> Unit,
    onUpdateNotifIntensity: (Int) -> Unit,
    onUpdateNotifFreq: (Float) -> Unit,
    onTestNotifPulse: () -> Unit,
    onToggleNotifTts: (Boolean) -> Unit,
    onSelectNotifTtsLang: (String) -> Unit,
    onToggleNotifApp: (String) -> Unit,
    onClearNotifApps: () -> Unit,
    onOpenNotificationAccess: () -> Unit
) {
    val context = LocalContext.current
    var testFreqHz by remember { mutableStateOf(45f) }
    var metroBpm by remember { mutableStateOf(100f) }
    var metroRunning by remember { mutableStateOf(isMetronomeInitiallyRunning) }
    var showTtsLangMenu by remember { mutableStateOf(false) }
    var showAppPickerDialog by remember { mutableStateOf(false) }

    val ttsLanguages = remember {
        listOf(
            "system" to "System (Standard)",
            "de-DE" to "Deutsch",
            "en-US" to "English (US)",
            "en-GB" to "English (UK)",
            "es-ES" to "Español",
            "fr-FR" to "Français",
            "it-IT" to "Italiano",
            "pt-BR" to "Português",
            "nl-NL" to "Nederlands",
            "pl-PL" to "Polski",
            "tr-TR" to "Türkçe",
            "ru-RU" to "Русский",
            "ja-JP" to "日本語",
            "ko-KR" to "한국어",
            "zh-CN" to "中文",
            "ar-SA" to "العربية"
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CrusherColors.Surface)
            .border(1.dp, CrusherColors.Border, RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "HAPTIC LAB",
                style = MaterialTheme.typography.labelSmall,
                color = CrusherColors.TextMuted,
                letterSpacing = 1.2.sp
            )
            Text(
                text = statusText,
                fontSize = 11.sp,
                color = CrusherColors.AccentBlue,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // 1. Resonance & L/R Stereo Tester
        TuningSliderRow(
            label = "Test-Frequenz (Resonanz / L-R)",
            valueText = "${testFreqHz.roundToInt()} Hz",
            value = testFreqHz,
            valueRange = 20f..120f,
            accentColor = CrusherColors.AccentOrange,
            onValueChange = { testFreqHz = it }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { onTriggerPulse(testFreqHz) },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Text("Pulse", fontSize = 12.sp, color = CrusherColors.TextPrimary, maxLines = 1)
            }
            OutlinedButton(
                onClick = onRunSweep,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Text("Sweep", fontSize = 12.sp, color = CrusherColors.TextPrimary, maxLines = 1)
            }
            OutlinedButton(
                onClick = { onRunLrTest(testFreqHz) },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Text("L / R", fontSize = 12.sp, color = CrusherColors.TextPrimary, maxLines = 1)
            }
        }

        // Live visible rising frequency bar during bass sweep
        if (sweepFreqHz > 0) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(CrusherColors.SurfaceElevated)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Bass-Sweep aktiv", fontSize = 11.5.sp, color = CrusherColors.TextSecondary)
                    Text(
                        text = "$sweepFreqHz Hz",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = CrusherColors.AccentOrange
                    )
                }
                LinearProgressIndicator(
                    progress = { ((sweepFreqHz - 20f) / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = CrusherColors.AccentOrange,
                    trackColor = CrusherColors.Surface
                )
            }
        }

        // Left / Right Haptic Balance slider
        val balPct = (hapticBalance * 100f).roundToInt()
        val balLabel = when {
            balPct in -3..3 -> "Center"
            balPct < 0 -> "L ${-balPct}%"
            else -> "R $balPct%"
        }
        TuningSliderRow(
            label = "L / R Haptik-Balance",
            valueText = balLabel,
            value = hapticBalance,
            valueRange = -1f..1f,
            accentColor = CrusherColors.AccentBlue,
            onValueChange = onUpdateHapticBalance
        )

        // 2. Haptic Metronome & Countdown Timer
        TuningSliderRow(
            label = "Haptik-Metronom",
            valueText = "${metroBpm.roundToInt()} BPM",
            value = metroBpm,
            valueRange = 40f..180f,
            accentColor = CrusherColors.AccentBlue,
            onValueChange = { metroBpm = it }
        )
        Button(
            onClick = { metroRunning = onToggleMetronome(metroBpm.roundToInt(), testFreqHz) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (metroRunning) CrusherColors.AccentOrange else CrusherColors.SurfaceElevated,
                contentColor = Color.White
            )
        ) {
            Text(
                text = if (metroRunning) "Metronom stoppen" else "Metronom starten (${metroBpm.roundToInt()} BPM)",
                fontSize = 12.sp
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val timerText = if (timerRemainingSec > 0) {
                val m = timerRemainingSec / 60
                val s = timerRemainingSec % 60
                "Timer %d:%02d".format(m, s)
            } else {
                "Timer:"
            }
            Text(
                text = timerText,
                fontSize = 11.5.sp,
                color = if (timerRemainingSec > 0) CrusherColors.AccentOrange else CrusherColors.TextSecondary
            )
            listOf(1, 5, 10, 25).forEach { mins ->
                FilterChip(
                    selected = false,
                    onClick = { onStartTimer(mins) },
                    label = { Text("${mins}m", fontSize = 11.sp) }
                )
            }
            if (timerRemainingSec > 0) {
                FilterChip(
                    selected = true,
                    onClick = onStopTimer,
                    label = { Text("Stop", fontSize = 11.sp) }
                )
            }
        }

        // 3. Notification Haptics & TTS Readout (per-app + strength + frequency + any language)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(CrusherColors.SurfaceElevated)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Notification Haptics",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CrusherColors.TextPrimary
                    )
                    Text(
                        text = if (notificationAccessGranted) {
                            "${notificationPulseFreqHz.roundToInt()} Hz • $notificationPulseIntensity% (4s Cooldown)"
                        } else {
                            "Benachrichtigungszugriff erforderlich (1× aktivieren)"
                        },
                        fontSize = 11.sp,
                        color = CrusherColors.TextSecondary,
                        lineHeight = 14.sp
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = notificationHapticsEnabled,
                    onCheckedChange = onToggleNotificationHaptics,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = CrusherColors.AccentOrange
                    )
                )
            }

            if (notificationHapticsEnabled) {
                TuningSliderRow(
                    label = "Puls-Stärke",
                    valueText = "$notificationPulseIntensity%",
                    value = notificationPulseIntensity.toFloat(),
                    valueRange = 10f..100f,
                    accentColor = CrusherColors.AccentOrange,
                    onValueChange = { onUpdateNotifIntensity(it.roundToInt()) }
                )
                TuningSliderRow(
                    label = "Puls-Frequenz",
                    valueText = "${notificationPulseFreqHz.roundToInt()} Hz",
                    value = notificationPulseFreqHz,
                    valueRange = 20f..120f,
                    accentColor = CrusherColors.AccentOrange,
                    onValueChange = onUpdateNotifFreq
                )
                OutlinedButton(
                    onClick = onTestNotifPulse,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(vertical = 6.dp)
                ) {
                    Text("Benachrichtigungs-Puls testen", fontSize = 11.5.sp, color = CrusherColors.TextPrimary)
                }
            }

            // TTS Readout Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Benachrichtigungen vorlesen (TTS)",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CrusherColors.TextPrimary
                    )
                    Text(
                        text = "Liest App, Titel & Nachricht über das Headset vor",
                        fontSize = 10.5.sp,
                        color = CrusherColors.TextSecondary
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = notificationTtsEnabled,
                    onCheckedChange = onToggleNotifTts,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = CrusherColors.AccentBlue
                    )
                )
            }

            if (notificationTtsEnabled) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    val currentLangLabel = ttsLanguages.firstOrNull { it.first == notificationTtsLanguage }?.second
                        ?: notificationTtsLanguage
                    OutlinedButton(
                        onClick = { showTtsLangMenu = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "TTS-Sprache: $currentLangLabel",
                            fontSize = 11.5.sp,
                            color = CrusherColors.TextPrimary
                        )
                    }
                    DropdownMenu(
                        expanded = showTtsLangMenu,
                        onDismissRequest = { showTtsLangMenu = false }
                    ) {
                        ttsLanguages.forEach { (tag, label) ->
                            DropdownMenuItem(
                                text = { Text(label, fontSize = 13.sp) },
                                onClick = {
                                    onSelectNotifTtsLang(tag)
                                    showTtsLangMenu = false
                                }
                            )
                        }
                    }
                }
            }

            // Per-App filter picker
            val appFilterLabel = if (notificationAllowedPackages.isEmpty()) {
                "Apps wählen (Alle Apps aktiv)"
            } else {
                "Apps wählen (${notificationAllowedPackages.size} ausgewählt)"
            }
            OutlinedButton(
                onClick = { showAppPickerDialog = true },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(vertical = 6.dp)
            ) {
                Text(appFilterLabel, fontSize = 11.5.sp, color = CrusherColors.TextPrimary)
            }
        }

        if (!notificationAccessGranted) {
            OutlinedButton(
                onClick = onOpenNotificationAccess,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = "Benachrichtigungszugriff öffnen",
                    fontSize = 12.sp,
                    color = CrusherColors.TextPrimary
                )
            }
        }
    }

    if (showAppPickerDialog) {
        val installedApps = remember {
            val pm = context.packageManager
            val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(mainIntent, 0)
                .mapNotNull { ri ->
                    val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                    if (pkg == context.packageName) return@mapNotNull null
                    val label = ri.loadLabel(pm)?.toString()?.ifBlank { pkg } ?: pkg
                    pkg to label
                }
                .distinctBy { it.first }
                .sortedBy { it.second.lowercase() }
        }
        AlertDialog(
            onDismissRequest = { showAppPickerDialog = false },
            title = { Text("Apps für Benachrichtigungen", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Keine Auswahl = alle Apps aktiv.",
                        fontSize = 11.sp,
                        color = CrusherColors.TextSecondary,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                    installedApps.forEach { (pkg, label) ->
                        val checked = pkg in notificationAllowedPackages
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleNotifApp(pkg) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { onToggleNotifApp(pkg) },
                                colors = CheckboxDefaults.colors(checkedColor = CrusherColors.AccentOrange)
                            )
                            Text(
                                text = label,
                                fontSize = 13.sp,
                                color = CrusherColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { onClearNotifApps() }) {
                    Text("Alle Apps")
                }
            },
            confirmButton = {
                TextButton(onClick = { showAppPickerDialog = false }) {
                    Text("Fertig")
                }
            }
        )
    }
}

@Composable
private fun AncOnlyCard(
    settings: HeadsetSettingsState,
    isBluetoothConnected: Boolean,
    strings: AppStrings,
    onSelectAncMode: (AncMode) -> Unit,
    onUpdateAncLevel: (AncMode, Int) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CrusherColors.Surface)
            .border(1.dp, CrusherColors.Border, RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = strings.ancSectionLabel,
            style = MaterialTheme.typography.titleMedium
        )

        if (!isBluetoothConnected) {
            Text(
                text = strings.headsetConnectHint,
                style = MaterialTheme.typography.labelSmall,
                color = CrusherColors.TextSecondary
            )
            return
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AncMode.entries.forEach { mode ->
                val selected = settings.ancMode == mode
                FilterChip(
                    selected = selected,
                    onClick = { onSelectAncMode(mode) },
                    label = { Text(mode.label, fontSize = 12.sp, maxLines = 1, softWrap = false) },
                    modifier = Modifier.weight(1f),
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = CrusherColors.SurfaceElevated,
                        labelColor = CrusherColors.TextSecondary,
                        selectedContainerColor = CrusherColors.TextPrimary,
                        selectedLabelColor = CrusherColors.Background
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = selected,
                        borderColor = CrusherColors.Border,
                        selectedBorderColor = CrusherColors.TextPrimary
                    )
                )
            }
        }

        if (settings.ancMode != AncMode.OFF) {
            val isStayAware = settings.ancMode == AncMode.STAY_AWARE
            val currentPct = if (isStayAware) settings.stayAwareLevelPercent else settings.ancLevelPercent
            TuningSliderRow(
                label = if (isStayAware) strings.stayAwareLevelLabel else strings.ancLevelLabel,
                valueText = "$currentPct%",
                value = currentPct.toFloat(),
                valueRange = 0f..100f,
                accentColor = CrusherColors.TextPrimary,
                onValueChange = { v -> onUpdateAncLevel(settings.ancMode, v.roundToInt()) }
            )
        }
    }
}

@Composable
private fun HeadsetControlsSettingsCard(
    settings: HeadsetSettingsState,
    isBluetoothConnected: Boolean,
    strings: AppStrings,
    onToggleMultipoint: (Boolean) -> Unit,
    onQueryButtons: () -> Unit,
    onSetButtonMapping: (HeadsetButton, HeadsetButtonAction) -> Unit
) {
    var showButtonMapping by remember { mutableStateOf(true) }

    LaunchedEffect(isBluetoothConnected) {
        if (isBluetoothConnected) {
            onQueryButtons()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CrusherColors.Surface)
            .border(1.dp, CrusherColors.Border, RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = strings.headsetSettingsTitle,
            style = MaterialTheme.typography.titleMedium
        )

        if (!isBluetoothConnected) {
            Text(
                text = strings.headsetConnectHint,
                style = MaterialTheme.typography.labelSmall,
                color = CrusherColors.TextSecondary
            )
            return
        }

        // 1. Multipoint Pairing Toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(CrusherColors.Background)
                .border(1.dp, CrusherColors.Border, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = strings.multipointLabel,
                style = MaterialTheme.typography.labelMedium,
                color = CrusherColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = settings.multipointEnabled == true,
                onCheckedChange = onToggleMultipoint,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = CrusherColors.Background,
                    checkedTrackColor = CrusherColors.TextPrimary,
                    uncheckedThumbColor = CrusherColors.TextSecondary,
                    uncheckedTrackColor = CrusherColors.SurfaceElevated
                )
            )
        }

        // 2. Button Mapping (12-Gesture Editor)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(CrusherColors.Background)
                .border(1.dp, CrusherColors.Border, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.buttonMappingLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = CrusherColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = {
                        showButtonMapping = !showButtonMapping
                        if (showButtonMapping) onQueryButtons()
                    }
                ) {
                    Text(
                        text = if (showButtonMapping) strings.btnHide else strings.btnShow,
                        fontSize = 12.sp,
                        color = CrusherColors.TextSecondary
                    )
                }
            }

            if (showButtonMapping) {
                HeadsetButton.entries.forEach { btn ->
                    var menuOpen by remember(btn) { mutableStateOf(false) }
                    val currentAction = settings.buttonMappings[btn] ?: HeadsetButtonAction.NO_ACTION
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = btn.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = CrusherColors.TextSecondary,
                            modifier = Modifier.weight(0.42f)
                        )
                        Box(modifier = Modifier.weight(0.58f), contentAlignment = Alignment.CenterEnd) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(CrusherColors.SurfaceElevated)
                                    .border(1.dp, CrusherColors.Border, RoundedCornerShape(8.dp))
                                    .clickable { menuOpen = true }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = currentAction.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CrusherColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            DropdownMenu(
                                expanded = menuOpen,
                                onDismissRequest = { menuOpen = false },
                                containerColor = CrusherColors.Surface
                            ) {
                                HeadsetButtonAction.entries.forEach { act ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = act.label,
                                                color = if (act == currentAction) CrusherColors.TextPrimary else CrusherColors.TextSecondary,
                                                fontWeight = if (act == currentAction) FontWeight.Bold else FontWeight.Normal
                                            )
                                        },
                                        onClick = {
                                            menuOpen = false
                                            onSetButtonMapping(btn, act)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceControlCard(
    enabled: Boolean,
    voiceState: VoiceControlState,
    lastCommand: String?,
    isBluetoothConnected: Boolean,
    strings: AppStrings,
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
                        text = strings.voiceCardTitle,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val statusText = when (voiceState) {
                        VoiceControlState.ModelMissing -> strings.voiceModelMissing
                        is VoiceControlState.DownloadingModel ->
                            "${strings.voiceDownloading} ${(voiceState.progress * 100f).roundToInt()}%"
                        VoiceControlState.Starting -> strings.voiceStarting
                        VoiceControlState.ListeningForWakeWord -> strings.voiceListeningWake
                        is VoiceControlState.ListeningForCommand ->
                            if (voiceState.liveTranscript.isNotBlank()) {
                                "${strings.voiceListeningCmd} „${voiceState.liveTranscript}“"
                            } else {
                                strings.voiceWaitingCmd
                            }
                        is VoiceControlState.CommandExecuted ->
                            "${strings.voiceExecuted} ${voiceState.commandLabel}"
                        is VoiceControlState.Error -> voiceState.message
                        VoiceControlState.Disabled ->
                            if (enabled && !isBluetoothConnected) strings.voiceWaitingBt
                            else strings.voiceDisabled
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
                Text(strings.voiceDownloadBtn, color = CrusherColors.AccentBlue)
            }
        }

        // Toggleable complete command list
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (!lastCommand.isNullOrBlank()) "${strings.voiceLastCmdPrefix} $lastCommand" else strings.voiceAllCommands,
                style = MaterialTheme.typography.labelSmall,
                color = if (!lastCommand.isNullOrBlank()) CrusherColors.AccentOrange else CrusherColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { showCommandList = !showCommandList }) {
                Text(
                    text = if (showCommandList) strings.btnHide else strings.btnShow,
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
                    title = strings.voiceCatDirect,
                    accent = CrusherColors.AccentBlue,
                    entries = listOf(
                        "„Pause“ / „Stopp“" to "Musik pausieren",
                        "„Weiter“ / „Nächster“" to "Nächster Song (oder Fortsetzen wenn pausiert)",
                        "„Zurück“" to "Vorheriger Song",
                        "„Lauter“ / „Leiser“" to "Medienlautstärke regeln"
                    )
                )

                CommandCategoryBlock(
                    title = strings.voiceCatWake,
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
    strings: AppStrings,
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
                text = strings.presetsTitle,
                style = MaterialTheme.typography.titleMedium
            )
            TextButton(onClick = onAddPresetClick) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = strings.btnSave,
                    tint = CrusherColors.AccentBlue,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(strings.btnSave, color = CrusherColors.AccentBlue, fontSize = 13.sp)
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
                                    contentDescription = strings.deletePresetDesc,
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
    strings: AppStrings,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CrusherColors.Surface,
        title = { Text(strings.savePresetDialogTitle, color = CrusherColors.TextPrimary) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(strings.presetNameLabel) },
                placeholder = { Text(strings.presetNamePlaceholder) },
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
                Text(strings.btnSave, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.btnCancel, color = CrusherColors.TextSecondary)
            }
        }
    )
}
