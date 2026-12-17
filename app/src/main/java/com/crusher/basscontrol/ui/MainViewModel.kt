package com.crusher.basscontrol.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.crusher.basscontrol.CrusherApplication
import com.crusher.basscontrol.audio.EngineAnalysisFrame
import com.crusher.basscontrol.bluetooth.AncMode
import com.crusher.basscontrol.bluetooth.BluetoothConnectionState
import com.crusher.basscontrol.bluetooth.DeviceEqPreset
import com.crusher.basscontrol.bluetooth.HeadsetButton
import com.crusher.basscontrol.bluetooth.HeadsetButtonAction
import com.crusher.basscontrol.bluetooth.HeadsetSettingsState
import com.crusher.basscontrol.data.AppLanguage
import com.crusher.basscontrol.data.AutoBassProfile
import com.crusher.basscontrol.data.BassControlMode
import com.crusher.basscontrol.data.BassEngineConfig
import com.crusher.basscontrol.data.BassPreset
import com.crusher.basscontrol.data.CrusherWheelAction
import com.crusher.basscontrol.data.CustomEqPreset
import com.crusher.basscontrol.data.DefaultCustomEqPresets
import com.crusher.basscontrol.data.DefaultPresets
import com.crusher.basscontrol.data.MediaContextCategory
import com.crusher.basscontrol.data.ThresholdMode
import com.crusher.basscontrol.voice.VoiceControlState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class CrusherUiState(
    val connectionState: BluetoothConnectionState = BluetoothConnectionState.Disconnected,
    val lastSentLevel: Int = 0,
    val isServiceRunning: Boolean = false,
    val isPaused: Boolean = false,
    val visualizerError: String? = null,
    val currentTrackTitle: String? = null,
    val voiceControlEnabled: Boolean = false,
    val voiceControlState: VoiceControlState = VoiceControlState.Disabled,
    val lastVoiceCommand: String? = null,
    val latestFrame: EngineAnalysisFrame = EngineAnalysisFrame(
        targetLevel = 0,
        rawTargetLevel = 0f,
        peakDb = BassEngineConfig.MIN_DB,
        effectiveThresholdDb = DefaultPresets.SubbassOnly.config.thresholdDb,
        effectiveThresholdPoints = DefaultPresets.SubbassOnly.config.thresholdPoints,
        activeThresholdModeLabel = null,
        effectiveAttackMs = DefaultPresets.SubbassOnly.config.attackMs,
        effectiveReleaseMs = DefaultPresets.SubbassOnly.config.releaseMs,
        effectiveControlPoints = DefaultPresets.SubbassOnly.config.controlPoints,
        detectedSignatureLabel = null,
        dominantFrequencyHz = 0f,
        displaySpectrum = emptyList()
    ),
    val config: BassEngineConfig = BassEngineConfig(),
    val presets: List<BassPreset> = DefaultPresets.all,
    val activePresetId: String? = null,
    val headsetSettings: HeadsetSettingsState = HeadsetSettingsState(),
    val customEqGainsDb: List<Float> = listOf(0f, 0f, 0f, 0f, 0f),
    val customEqPresets: List<CustomEqPreset> = DefaultCustomEqPresets.all,
    val activeCustomEqPresetId: String? = null,
    val systemSpatialAvailable: Boolean = false,
    val systemSpatialEnabled: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as CrusherApplication
    private val repository = app.presetRepository
    private val controller = app.serviceController

    private val _config = MutableStateFlow(BassEngineConfig())
    private val _activePresetId = MutableStateFlow<String?>(null)
    private val _customEqGains = MutableStateFlow(listOf(0f, 0f, 0f, 0f, 0f))
    private val _activeCustomEqPresetId = MutableStateFlow<String?>(null)
    private var prevEqBeforeDsp: DeviceEqPreset = DeviceEqPreset.MUSIC
    private var userManuallyDisconnected: Boolean = false
    private var lastAutoConnectAttemptMs: Long = 0L
    private var persistJob: Job? = null

    init {
        viewModelScope.launch {
            val savedConfig = repository.activeConfig.first()
            val savedPresetId = repository.activePresetId.first()
            val savedCustomGains = repository.savedCustomEqGains.first()
            val savedCustomEqId = repository.activeCustomEqPresetId.first()
            val savedVoiceEnabled = repository.voiceControlEnabled.first()
            _config.value = savedConfig
            _activePresetId.value = savedPresetId
            _customEqGains.value = savedCustomGains
            _activeCustomEqPresetId.value = savedCustomEqId
            controller.updateEngineConfig(savedConfig)
            if (savedVoiceEnabled && controller.voskModelManager.isModelReady()) {
                controller.setVoiceControlEnabled(true)
            }
        }

        // Keep UI & DataStore synced when a voice command or Crusher Wheel changes the bass mode/preset
        viewModelScope.launch {
            controller.voiceConfigUpdates.collect { (updatedConfig, presetId) ->
                _config.value = updatedConfig
                _activePresetId.value = presetId
                repository.saveActiveConfig(updatedConfig, presetId = presetId)
            }
        }
    }

    private val serviceStateFlow = combine(
        controller.connectionState,
        controller.lastSentLevel,
        controller.isServiceRunning,
        controller.isPaused,
        controller.visualizerError
    ) { conn, sentLevel, running, paused, visError ->
        ServiceSnapshot(conn, sentLevel, running, paused, visError)
    }

    private val voiceStateFlow = combine(
        controller.voiceControlEnabled,
        controller.voiceControlState,
        controller.lastVoiceCommand,
        controller.headsetSettings
    ) { enabled, state, lastCmd, headset ->
        VoiceSnapshot(enabled, state, lastCmd, headset)
    }

    private val mediaFrameFlow = combine(
        controller.latestFrame,
        controller.currentTrackTitle,
        voiceStateFlow
    ) { frame, trackTitle, voice ->
        Triple(frame, trackTitle, voice)
    }

    private val customEqFlow = combine(
        _customEqGains,
        repository.allCustomEqPresets,
        _activeCustomEqPresetId
    ) { gains, presets, activeId ->
        Triple(gains, presets, activeId)
    }

    private val baseUiState: StateFlow<CrusherUiState> = combine(
        serviceStateFlow,
        mediaFrameFlow,
        _config,
        repository.allPresets,
        _activePresetId
    ) { svc, (frame, trackTitle, voice), cfg, presets, presetId ->
        CrusherUiState(
            connectionState = svc.connectionState,
            lastSentLevel = svc.lastSentLevel,
            isServiceRunning = svc.isServiceRunning,
            isPaused = svc.isPaused,
            visualizerError = svc.visualizerError,
            currentTrackTitle = trackTitle,
            voiceControlEnabled = voice.enabled,
            voiceControlState = voice.state,
            lastVoiceCommand = voice.lastCommand,
            latestFrame = frame,
            config = cfg,
            presets = presets,
            activePresetId = presetId,
            headsetSettings = voice.headsetSettings
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CrusherUiState()
    )

    val uiState: StateFlow<CrusherUiState> = combine(
        baseUiState,
        customEqFlow,
        controller.systemSpatialAudio
    ) { base, (gains, eqPresets, eqActiveId), (spAvail, spEnabled) ->
        base.copy(
            customEqGainsDb = gains,
            customEqPresets = eqPresets,
            activeCustomEqPresetId = eqActiveId,
            systemSpatialAvailable = spAvail,
            systemSpatialEnabled = spEnabled
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CrusherUiState()
    )

    fun setUiVisible(visible: Boolean) {
        controller.setUiVisible(visible)
    }

    fun tryAutoConnectIfCrusherConnected() {
        if (userManuallyDisconnected) return
        val now = android.os.SystemClock.elapsedRealtime()
        if ((now - lastAutoConnectAttemptMs) < 2_500L) return
        if (controller.isServiceRunning.value) return
        if (controller.connectionState.value is BluetoothConnectionState.Connected ||
            controller.connectionState.value is BluetoothConnectionState.Connecting
        ) return
        if (controller.isCrusherAlreadyConnected()) {
            lastAutoConnectAttemptMs = now
            onConnectClick()
        }
    }

    fun onConnectClick() {
        userManuallyDisconnected = false
        controller.updateEngineConfig(_config.value)
        controller.startAndConnect()
    }

    fun onDisconnectClick() {
        userManuallyDisconnected = true
        controller.disconnectAndStop()
    }

    fun onTogglePause() {
        controller.togglePause()
    }

    fun onToggleVoiceControl(enabled: Boolean) {
        viewModelScope.launch {
            repository.saveVoiceControlEnabled(enabled)
        }
        if (enabled && !controller.voskModelManager.isModelReady()) {
            onDownloadVoiceModel(autoEnableAfterDownload = true)
            return
        }
        controller.setVoiceControlEnabled(enabled)
    }

    fun onDownloadVoiceModel(autoEnableAfterDownload: Boolean = true) {
        if (controller.voiceControlState.value is VoiceControlState.DownloadingModel) return
        viewModelScope.launch {
            controller.setVoiceControlState(VoiceControlState.DownloadingModel(0f))
            val result = controller.voskModelManager.downloadAndExtractModel { progress ->
                controller.setVoiceControlState(VoiceControlState.DownloadingModel(progress))
            }
            if (result.isSuccess) {
                if (autoEnableAfterDownload) {
                    controller.setVoiceControlEnabled(true)
                } else {
                    controller.setVoiceControlState(VoiceControlState.Disabled)
                }
            } else {
                val msg = result.exceptionOrNull()?.localizedMessage ?: "Download fehlgeschlagen"
                controller.setVoiceControlState(VoiceControlState.Error(msg))
            }
        }
    }

    fun onSelectControlMode(mode: BassControlMode) {
        val current = _config.value
        if (current.controlMode == mode) return
        if (mode == BassControlMode.FULL_AUTO) {
            controller.notifyNewSong()
        }
        applyConfigUpdate(current.copy(controlMode = mode), presetId = null)
    }

    fun onSelectAutoProfile(profile: AutoBassProfile) {
        val current = _config.value
        if (current.autoProfile == profile) return
        applyConfigUpdate(
            current.copy(autoProfile = profile, controlMode = BassControlMode.FULL_AUTO),
            presetId = null
        )
    }

    fun onToggleWheelControl(enabled: Boolean) {
        val current = _config.value
        if (current.wheelControlEnabled == enabled) return
        applyConfigUpdate(current.copy(wheelControlEnabled = enabled), presetId = _activePresetId.value)
    }

    fun onSelectWheelAction(action: CrusherWheelAction) {
        val current = _config.value
        if (current.wheelAction == action) return
        applyConfigUpdate(current.copy(wheelAction = action), presetId = null)
    }

    val hapticLabStatus: StateFlow<String> = controller.hapticLabStatus
    val hapticTimerRemainingSec: StateFlow<Int> = controller.hapticTimerRemainingSec
    val hapticSweepFreqHz: StateFlow<Int> = controller.hapticSweepFreqHz
    val activeMediaCategory: StateFlow<MediaContextCategory?> = controller.activeMediaCategory

    fun onPreviewWizardConfig(config: BassEngineConfig) {
        controller.updateEngineConfig(config)
    }

    fun onStartDemoLoop(kind: String) = controller.hapticPulsePlayer.startDemoLoop(kind)

    fun onStopDemoLoop() = controller.hapticPulsePlayer.stopDemoLoop()

    fun onSaveWizardPreset(name: String, config: BassEngineConfig) {
        val cleanName = name.trim().ifEmpty { "Personal Profile" }
        val merged = _config.value.applyingPresetTuning(config)
        _config.value = merged
        controller.updateEngineConfig(merged)
        viewModelScope.launch {
            val saved = repository.saveCustomPreset(cleanName, merged)
            _activePresetId.value = saved.id
        }
    }

    fun exportPresetShareCode(preset: BassPreset): String = repository.exportPresetShareCode(preset)

    fun exportPresetJson(preset: BassPreset): String = repository.exportPresetJson(preset)

    fun exportPresetsShareCode(presets: List<BassPreset>): String = repository.exportPresetsShareCode(presets)

    fun exportPresetsJson(presets: List<BassPreset>): String = repository.exportPresetsJson(presets)

    fun parseImportedPreset(rawInput: String): Result<BassPreset> = repository.parseImportedPreset(rawInput)

    fun parseImportedPresets(rawInput: String): Result<List<BassPreset>> = repository.parseImportedPresets(rawInput)

    fun onSaveImportedPreset(imported: BassPreset) {
        onSaveImportedPresets(listOf(imported))
    }

    fun onSaveImportedPresets(importedList: List<BassPreset>) {
        if (importedList.isEmpty()) return
        val current = _config.value
        val firstMerged = current.applyingPresetTuning(importedList.first().config)
        _config.value = firstMerged
        controller.updateEngineConfig(firstMerged)
        viewModelScope.launch {
            var lastSavedId: String? = null
            for (item in importedList) {
                val merged = current.applyingPresetTuning(item.config)
                val saved = repository.saveCustomPreset(item.name, merged)
                if (lastSavedId == null) lastSavedId = saved.id
            }
            _activePresetId.value = lastSavedId
            repository.saveActiveConfig(firstMerged, lastSavedId)
        }
    }

    fun onToggleHapticProtection(enabled: Boolean) {
        val current = _config.value
        applyConfigUpdate(current.copy(hapticProtectionEnabled = enabled), presetId = _activePresetId.value)
    }

    fun onToggleAutoContext(enabled: Boolean) {
        val current = _config.value
        applyConfigUpdate(current.copy(autoContextEnabled = enabled), presetId = _activePresetId.value)
    }

    fun onSetContextPresetMapping(category: MediaContextCategory, presetId: String?) {
        val current = _config.value
        val updated = current.contextPresetMap.toMutableMap()
        if (presetId.isNullOrBlank()) {
            updated.remove(category.name)
        } else {
            updated[category.name] = presetId
        }
        applyConfigUpdate(current.copy(contextPresetMap = updated), presetId = _activePresetId.value)
    }

    fun isMetronomeRunning(): Boolean = controller.hapticPulsePlayer.isMetronomeRunning

    fun onToggleOnsetDropBoost() {
        val current = _config.value
        applyConfigUpdate(current.copy(onsetDropBoost = !current.onsetDropBoost), presetId = _activePresetId.value)
    }

    fun onToggleHapticStabilizer() {
        val current = _config.value
        applyConfigUpdate(current.copy(hapticStabilizer = !current.hapticStabilizer), presetId = _activePresetId.value)
    }

    fun onToggleExplosionAftershock() {
        val current = _config.value
        applyConfigUpdate(current.copy(explosionAftershock = !current.explosionAftershock), presetId = _activePresetId.value)
    }

    fun onUpdateSmartHapticsParams(
        onsetSensitivity: Float = _config.value.onsetSensitivity,
        onsetBoostStrength: Float = _config.value.onsetBoostStrength,
        stabilizerTarget: Float = _config.value.stabilizerTarget,
        stabilizerMaxGain: Float = _config.value.stabilizerMaxGain,
        aftershockThreshold: Float = _config.value.aftershockThreshold,
        aftershockDecayMs: Float = _config.value.aftershockDecayMs
    ) {
        val current = _config.value
        applyConfigUpdate(
            current.copy(
                onsetSensitivity = onsetSensitivity.coerceIn(0.5f, 3.5f),
                onsetBoostStrength = onsetBoostStrength.coerceIn(5f, 35f),
                stabilizerTarget = stabilizerTarget.coerceIn(60f, 100f),
                stabilizerMaxGain = stabilizerMaxGain.coerceIn(1.0f, 2.0f),
                aftershockThreshold = aftershockThreshold.coerceIn(55f, 90f),
                aftershockDecayMs = aftershockDecayMs.coerceIn(150f, 900f)
            ),
            presetId = _activePresetId.value
        )
    }

    fun onResetSmartHapticsDefaults() {
        onUpdateSmartHapticsParams(
            onsetSensitivity = 1.8f,
            onsetBoostStrength = 22f,
            stabilizerTarget = 88f,
            stabilizerMaxGain = 1.45f,
            aftershockThreshold = 76f,
            aftershockDecayMs = 420f
        )
    }

    fun onUpdateHapticBalance(balance: Float) {
        val current = _config.value
        applyConfigUpdate(current.copy(hapticBalance = balance.coerceIn(-1f, 1f)), presetId = _activePresetId.value)
    }

    fun onToggleNotificationHaptics(enabled: Boolean) {
        val current = _config.value
        applyConfigUpdate(current.copy(notificationHapticsEnabled = enabled), presetId = _activePresetId.value)
    }

    fun onUpdateNotificationPulseIntensity(intensity: Int) {
        val current = _config.value
        applyConfigUpdate(current.copy(notificationPulseIntensity = intensity.coerceIn(10, 100)), presetId = _activePresetId.value)
    }

    fun onUpdateNotificationPulseFreq(freqHz: Float) {
        val current = _config.value
        applyConfigUpdate(current.copy(notificationPulseFreqHz = freqHz.coerceIn(20f, 120f)), presetId = _activePresetId.value)
    }

    fun onToggleNotificationTts(enabled: Boolean) {
        val current = _config.value
        applyConfigUpdate(current.copy(notificationTtsEnabled = enabled), presetId = _activePresetId.value)
    }

    fun onSelectNotificationTtsLanguage(langTag: String) {
        val current = _config.value
        applyConfigUpdate(current.copy(notificationTtsLanguage = langTag), presetId = _activePresetId.value)
    }

    fun onToggleNotificationAppPackage(packageName: String) {
        val current = _config.value
        val updated = current.notificationAllowedPackages.toMutableList()
        if (packageName in updated) updated.remove(packageName) else updated.add(packageName)
        applyConfigUpdate(current.copy(notificationAllowedPackages = updated), presetId = _activePresetId.value)
    }

    fun onClearNotificationAppFilter() {
        val current = _config.value
        applyConfigUpdate(current.copy(notificationAllowedPackages = emptyList()), presetId = _activePresetId.value)
    }

    fun onTestNotificationPulse() {
        val cfg = _config.value
        controller.hapticPulsePlayer.triggerPulse(
            freqHz = cfg.notificationPulseFreqHz,
            durationMs = 160,
            intensity = cfg.notificationPulseIntensity,
            pan = cfg.hapticBalance,
            repeat = 2,
            gapMs = 100,
            label = "Notif-Test (${cfg.notificationPulseFreqHz.toInt()} Hz • ${cfg.notificationPulseIntensity}%)"
        )
    }

    fun onTriggerHapticPulse(freqHz: Float) {
        controller.hapticPulsePlayer.triggerPulse(
            freqHz = freqHz,
            pan = _config.value.hapticBalance,
            label = "Pulse ${freqHz.toInt()} Hz"
        )
    }

    fun onRunResonanceSweep() {
        controller.runResonanceSweep(pan = _config.value.hapticBalance)
    }

    fun onRunLrStereoTest(freqHz: Float) {
        controller.hapticPulsePlayer.runLrStereoTest(freqHz = freqHz)
    }

    fun onToggleMetronome(bpm: Int, freqHz: Float): Boolean {
        return if (controller.hapticPulsePlayer.isMetronomeRunning) {
            controller.hapticPulsePlayer.stopMetronome()
            false
        } else {
            controller.hapticPulsePlayer.startMetronome(
                bpm = bpm,
                freqHz = freqHz,
                pan = _config.value.hapticBalance
            )
            true
        }
    }

    fun onStartHapticTimer(minutes: Int) = controller.startHapticTimer(minutes)
    fun onStopHapticTimer() = controller.stopHapticTimer()

    fun onSelectLanguage(language: AppLanguage) {
        val current = _config.value
        if (current.language == language) return
        applyConfigUpdate(current.copy(language = language), presetId = _activePresetId.value)
    }

    fun onSelectThresholdMode(mode: ThresholdMode) {
        val current = _config.value
        val nextControlMode = if (current.isAutoThresholdActive) {
            current.controlMode
        } else {
            BassControlMode.AUTO_THRESHOLD
        }
        applyConfigUpdate(
            current.copy(thresholdMode = mode, controlMode = nextControlMode),
            presetId = null
        )
    }

    fun onUpdateThresholdPoint(index: Int, newThresholdDb: Float) {
        val current = _config.value
        val basePoints = if (current.isAutoThresholdActive &&
            controller.latestFrame.value.effectiveThresholdPoints.size == current.thresholdPoints.size
        ) {
            controller.latestFrame.value.effectiveThresholdPoints
        } else {
            current.thresholdPoints
        }
        if (index !in basePoints.indices) return

        val clamped = newThresholdDb.coerceIn(
            BassEngineConfig.MIN_THRESHOLD_DB,
            BassEngineConfig.MAX_THRESHOLD_DB
        )
        val updated = basePoints.toMutableList().apply {
            this[index] = this[index].copy(boostPercent = clamped)
        }
        val avgDb = updated.map { it.boostPercent }.average().toFloat()
        applyConfigUpdate(
            current.copy(
                thresholdPoints = updated,
                thresholdDb = avgDb,
                controlMode = BassControlMode.MANUAL
            ),
            presetId = null
        )
    }

    fun onSelectAncMode(mode: AncMode) = controller.setAncMode(mode)
    fun onUpdateAncLevel(mode: AncMode, percent: Int) = controller.setAncLevel(mode, percent)
    fun onSelectDeviceEqPreset(preset: DeviceEqPreset) {
        if (preset != DeviceEqPreset.BASS_BOOST) {
            prevEqBeforeDsp = preset
        }
        if (preset == DeviceEqPreset.CUSTOM) {
            controller.setCustomEqGains(_customEqGains.value)
        } else {
            controller.setDeviceEqPreset(preset)
        }
        val wantDsp = preset == DeviceEqPreset.BASS_BOOST
        if (_config.value.dspBassBoost != wantDsp) {
            applyConfigUpdate(_config.value.copy(dspBassBoost = wantDsp), presetId = _activePresetId.value)
        }
    }

    fun onUpdateCustomEqBand(bandIndex: Int, gainDb: Float) {
        if (bandIndex !in 0..4) return
        val updated = _customEqGains.value.toMutableList().apply {
            this[bandIndex] = gainDb.coerceIn(-12f, 12f)
        }
        _customEqGains.value = updated
        _activeCustomEqPresetId.value = null
    }

    fun onCommitCustomEqToHeadset() {
        val gains = _customEqGains.value
        controller.setCustomEqGains(gains)
        if (_config.value.dspBassBoost) {
            applyConfigUpdate(_config.value.copy(dspBassBoost = false), presetId = _activePresetId.value)
        }
        viewModelScope.launch {
            repository.saveCustomEqGains(gains, _activeCustomEqPresetId.value)
        }
    }

    fun onFlattenCustomEq() {
        val flat = listOf(0f, 0f, 0f, 0f, 0f)
        _customEqGains.value = flat
        _activeCustomEqPresetId.value = "eq_flat"
        onCommitCustomEqToHeadset()
    }

    fun onSelectCustomEqPreset(preset: CustomEqPreset) {
        _customEqGains.value = preset.gainsDb
        _activeCustomEqPresetId.value = preset.id
        onCommitCustomEqToHeadset()
    }

    fun onSaveCustomEqPreset(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val gains = _customEqGains.value
        viewModelScope.launch {
            val saved = repository.saveCustomEqPreset(trimmed, gains)
            _activeCustomEqPresetId.value = saved.id
        }
    }

    fun onDeleteCustomEqPreset(preset: CustomEqPreset) {
        if (preset.isBuiltIn) return
        viewModelScope.launch {
            repository.deleteCustomEqPreset(preset.id)
            if (_activeCustomEqPresetId.value == preset.id) {
                _activeCustomEqPresetId.value = null
            }
        }
    }

    fun onToggleDspBassBoost(enabled: Boolean) {
        val current = _config.value
        if (enabled) {
            val curEq = controller.headsetSettings.value.deviceEqPreset
            if (curEq != DeviceEqPreset.BASS_BOOST) {
                prevEqBeforeDsp = curEq
            }
            controller.setDeviceEqPreset(DeviceEqPreset.BASS_BOOST)
        } else {
            val restore = if (prevEqBeforeDsp == DeviceEqPreset.BASS_BOOST) DeviceEqPreset.MUSIC else prevEqBeforeDsp
            controller.setDeviceEqPreset(restore)
        }
        applyConfigUpdate(current.copy(dspBassBoost = enabled), presetId = _activePresetId.value)
    }

    fun onToggleSpatial3d(enabled: Boolean) {
        val current = _config.value
        if (current.spatial3dEnabled == enabled) return
        applyConfigUpdate(current.copy(spatial3dEnabled = enabled), presetId = _activePresetId.value)
    }
    fun onToggleMultipoint(enabled: Boolean) = controller.setMultipointEnabled(enabled)
    fun onQueryButtonMappings() = controller.queryButtonMappings()
    fun onSetButtonMapping(button: HeadsetButton, action: HeadsetButtonAction) =
        controller.setButtonMapping(button, action)

    fun onRecalibrateSong() {
        controller.notifyNewSong()
    }

    fun onUpdateControlPoint(index: Int, newBoostPercent: Float) {
        val current = _config.value
        // If user manually drags a curve point while in Full-Auto, transition to Auto-Threshold
        // starting from the currently adapted curve so edits feel seamless
        val basePoints = if (current.isFullAutoActive && controller.latestFrame.value.effectiveControlPoints.size == current.controlPoints.size) {
            controller.latestFrame.value.effectiveControlPoints
        } else {
            current.controlPoints
        }
        if (index !in basePoints.indices) return

        val clamped = newBoostPercent.coerceIn(0f, 100f)
        val updatedPoints = basePoints.toMutableList().apply {
            this[index] = this[index].copy(boostPercent = clamped)
        }
        val nextMode = if (current.isFullAutoActive) BassControlMode.AUTO_THRESHOLD else current.controlMode
        applyConfigUpdate(
            current.copy(controlPoints = updatedPoints, controlMode = nextMode),
            presetId = null
        )
    }

    fun onUpdateThresholdDb(newThresholdDb: Float) {
        val current = _config.value
        val clamped = newThresholdDb.coerceIn(
            BassEngineConfig.MIN_THRESHOLD_DB,
            BassEngineConfig.MAX_THRESHOLD_DB
        )
        val delta = clamped - current.thresholdDb
        val shifted = current.thresholdPoints.map { pt ->
            pt.copy(
                boostPercent = (pt.boostPercent + delta).coerceIn(
                    BassEngineConfig.MIN_THRESHOLD_DB,
                    BassEngineConfig.MAX_THRESHOLD_DB
                )
            )
        }
        applyConfigUpdate(
            current.copy(
                thresholdDb = clamped,
                thresholdPoints = shifted,
                controlMode = BassControlMode.MANUAL
            ),
            presetId = null
        )
    }

    fun onUpdateAutoSensitivity(sensitivity: Float) {
        applyConfigUpdate(
            _config.value.copy(autoThresholdSensitivity = sensitivity.coerceIn(0f, 1f)),
            presetId = null
        )
    }

    fun onUpdateAttackMs(newAttackMs: Float) {
        val clamped = newAttackMs.coerceIn(
            BassEngineConfig.MIN_ATTACK_MS,
            BassEngineConfig.MAX_ATTACK_MS
        )
        val nextMode = if (_config.value.isFullAutoActive) BassControlMode.AUTO_THRESHOLD else _config.value.controlMode
        applyConfigUpdate(
            _config.value.copy(attackMs = clamped, controlMode = nextMode),
            presetId = null
        )
    }

    fun onUpdateReleaseMs(newReleaseMs: Float) {
        val clamped = newReleaseMs.coerceIn(
            BassEngineConfig.MIN_RELEASE_MS,
            BassEngineConfig.MAX_RELEASE_MS
        )
        val nextMode = if (_config.value.isFullAutoActive) BassControlMode.AUTO_THRESHOLD else _config.value.controlMode
        applyConfigUpdate(
            _config.value.copy(releaseMs = clamped, controlMode = nextMode),
            presetId = null
        )
    }

    fun onSelectPreset(preset: BassPreset) {
        applyConfigUpdate(
            _config.value.applyingPresetTuning(preset.config),
            presetId = preset.id
        )
    }

    fun onSaveCustomPreset(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val cfg = _config.value
        viewModelScope.launch {
            val saved = repository.saveCustomPreset(trimmed, cfg)
            _activePresetId.value = saved.id
        }
    }

    fun onDeleteCustomPreset(preset: BassPreset) {
        if (preset.isBuiltIn) return
        viewModelScope.launch {
            repository.deleteCustomPreset(preset.id)
            if (_activePresetId.value == preset.id) {
                _activePresetId.value = null
            }
        }
    }

    val plugins: StateFlow<List<com.crusher.basscontrol.data.PluginRule>> = repository.plugins.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = emptyList()
    )

    fun onSavePlugins(rules: List<com.crusher.basscontrol.data.PluginRule>) {
        viewModelScope.launch {
            repository.savePlugins(rules)
        }
    }

    fun onExportPluginShareCode(rule: com.crusher.basscontrol.data.PluginRule): String =
        repository.exportPluginShareCode(rule)

    fun onExportPluginJson(rule: com.crusher.basscontrol.data.PluginRule): String =
        repository.exportPluginJson(rule)

    fun onParseImportedPlugin(raw: String): Result<com.crusher.basscontrol.data.PluginRule> =
        repository.parseImportedPlugin(raw)

    fun onTestRunPlugin(rule: com.crusher.basscontrol.data.PluginRule) {
        controller.requestPluginTestRun(rule)
    }

    private fun applyConfigUpdate(newConfig: BassEngineConfig, presetId: String?) {
        _config.value = newConfig
        _activePresetId.value = presetId
        controller.updateEngineConfig(newConfig)

        persistJob?.cancel()
        persistJob = viewModelScope.launch {
            delay(250L)
            repository.saveActiveConfig(newConfig, presetId)
        }
    }

    private data class ServiceSnapshot(
        val connectionState: BluetoothConnectionState,
        val lastSentLevel: Int,
        val isServiceRunning: Boolean,
        val isPaused: Boolean,
        val visualizerError: String?
    )

    private data class VoiceSnapshot(
        val enabled: Boolean,
        val state: VoiceControlState,
        val lastCommand: String?,
        val headsetSettings: HeadsetSettingsState
    )
}
