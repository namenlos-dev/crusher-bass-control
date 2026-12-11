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
import com.crusher.basscontrol.data.DefaultPresets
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
    val headsetSettings: HeadsetSettingsState = HeadsetSettingsState()
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as CrusherApplication
    private val repository = app.presetRepository
    private val controller = app.serviceController

    private val _config = MutableStateFlow(BassEngineConfig())
    private val _activePresetId = MutableStateFlow<String?>(null)
    private var prevEqBeforeDsp: DeviceEqPreset = DeviceEqPreset.MUSIC
    private var persistJob: Job? = null

    init {
        viewModelScope.launch {
            val savedConfig = repository.activeConfig.first()
            val savedPresetId = repository.activePresetId.first()
            _config.value = savedConfig
            _activePresetId.value = savedPresetId
            controller.updateEngineConfig(savedConfig)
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

    val uiState: StateFlow<CrusherUiState> = combine(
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

    fun onConnectClick() {
        controller.updateEngineConfig(_config.value)
        controller.startAndConnect()
    }

    fun onDisconnectClick() {
        controller.disconnectAndStop()
    }

    fun onTogglePause() {
        controller.togglePause()
    }

    fun onToggleVoiceControl(enabled: Boolean) {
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
        controller.setDeviceEqPreset(preset)
        val wantDsp = preset == DeviceEqPreset.BASS_BOOST
        if (_config.value.dspBassBoost != wantDsp) {
            applyConfigUpdate(_config.value.copy(dspBassBoost = wantDsp), presetId = _activePresetId.value)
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
            preset.config.copy(
                language = _config.value.language,
                wheelControlEnabled = _config.value.wheelControlEnabled,
                dspBassBoost = _config.value.dspBassBoost,
                spatial3dEnabled = _config.value.spatial3dEnabled
            ),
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
