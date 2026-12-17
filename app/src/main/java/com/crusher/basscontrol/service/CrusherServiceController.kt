package com.crusher.basscontrol.service

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.Spatializer
import android.os.Build
import androidx.core.content.ContextCompat
import com.crusher.basscontrol.audio.EngineAnalysisFrame
import com.crusher.basscontrol.audio.FrequencyBoostEngine
import com.crusher.basscontrol.audio.HapticPulsePlayer
import com.crusher.basscontrol.bluetooth.AncMode
import com.crusher.basscontrol.bluetooth.BluetoothConnectionState
import com.crusher.basscontrol.bluetooth.CrusherBluetoothManager
import com.crusher.basscontrol.bluetooth.DeviceEqPreset
import com.crusher.basscontrol.bluetooth.HeadsetButton
import com.crusher.basscontrol.bluetooth.HeadsetButtonAction
import com.crusher.basscontrol.bluetooth.HeadsetSettingsState
import com.crusher.basscontrol.data.AutoBassProfile
import com.crusher.basscontrol.data.BassControlMode
import com.crusher.basscontrol.data.BassEngineConfig
import com.crusher.basscontrol.data.DefaultPresets
import com.crusher.basscontrol.data.MediaContextCategory
import com.crusher.basscontrol.voice.VoiceControlState
import com.crusher.basscontrol.voice.VoskModelManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Application-scoped shared state hub connecting the ForegroundService,
 * CrusherBluetoothManager, FrequencyBoostEngine, Voice Control, and Jetpack Compose UI.
 */
class CrusherServiceController(context: Context) {

    private val appContext = context.applicationContext

    val bluetoothManager = CrusherBluetoothManager(appContext)
    val boostEngine = FrequencyBoostEngine(DefaultPresets.SubbassOnly.config)
    val voskModelManager = VoskModelManager(appContext)

    private val _hapticLabStatus = MutableStateFlow("Smart Priority • 45 Hz")
    val hapticLabStatus: StateFlow<String> = _hapticLabStatus.asStateFlow()

    private val _hapticTimerRemainingSec = MutableStateFlow(0)
    val hapticTimerRemainingSec: StateFlow<Int> = _hapticTimerRemainingSec.asStateFlow()

    private val _hapticSweepFreqHz = MutableStateFlow(0)
    val hapticSweepFreqHz: StateFlow<Int> = _hapticSweepFreqHz.asStateFlow()

    private val _activeMediaCategory = MutableStateFlow<MediaContextCategory?>(null)
    val activeMediaCategory: StateFlow<MediaContextCategory?> = _activeMediaCategory.asStateFlow()

    internal fun setActiveMediaCategory(category: MediaContextCategory?) {
        _activeMediaCategory.value = category
    }

    val hapticPulsePlayer = HapticPulsePlayer(
        setHapticLevel = { level, force -> bluetoothManager.enqueueLevel(level, force) },
        onStatusChanged = { msg -> _hapticLabStatus.value = msg }
    )

    fun runResonanceSweep(pan: Float = 0f) {
        hapticPulsePlayer.runResonanceSweep(
            pan = pan,
            onSweepFreqChanged = { hz -> _hapticSweepFreqHz.value = hz }
        )
    }

    fun startHapticTimer(minutes: Int) {
        hapticPulsePlayer.startTimer(minutes) { rem ->
            _hapticTimerRemainingSec.value = rem
        }
    }

    fun stopHapticTimer() {
        hapticPulsePlayer.stopTimer()
        _hapticTimerRemainingSec.value = 0
    }

    val connectionState: StateFlow<BluetoothConnectionState> = bluetoothManager.connectionState
    val lastSentLevel: StateFlow<Int> = bluetoothManager.lastSentLevel
    val lastDeviceResponse: StateFlow<String?> = bluetoothManager.lastDeviceResponse
    val headsetSettings: StateFlow<HeadsetSettingsState> = bluetoothManager.headsetSettings

    fun setAncMode(mode: AncMode) = bluetoothManager.setAncMode(mode)
    fun setAncLevel(mode: AncMode, percent: Int) = bluetoothManager.setAncLevel(mode, percent)
    fun setDeviceEqPreset(preset: DeviceEqPreset) = bluetoothManager.setDeviceEqPreset(preset)
    fun setCustomEqGains(gainsDb: List<Float>) = bluetoothManager.setCustomEqGains(gainsDb)
    fun setMultipointEnabled(enabled: Boolean) = bluetoothManager.setMultipointEnabled(enabled)
    fun queryButtonMappings() = bluetoothManager.queryButtonMappings()
    fun setButtonMapping(button: HeadsetButton, action: HeadsetButtonAction) =
        bluetoothManager.setButtonMapping(button, action)

    private val _isServiceRunning = MutableStateFlow(false)
    val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    private val _visualizerError = MutableStateFlow<String?>(null)
    val visualizerError: StateFlow<String?> = _visualizerError.asStateFlow()

    private val _currentTrackTitle = MutableStateFlow<String?>(null)
    val currentTrackTitle: StateFlow<String?> = _currentTrackTitle.asStateFlow()

    private val _voiceControlEnabled = MutableStateFlow(false)
    val voiceControlEnabled: StateFlow<Boolean> = _voiceControlEnabled.asStateFlow()

    private val _voiceControlState = MutableStateFlow<VoiceControlState>(
        if (voskModelManager.isModelReady()) VoiceControlState.Disabled else VoiceControlState.ModelMissing
    )
    val voiceControlState: StateFlow<VoiceControlState> = _voiceControlState.asStateFlow()

    private val _lastVoiceCommand = MutableStateFlow<String?>(null)
    val lastVoiceCommand: StateFlow<String?> = _lastVoiceCommand.asStateFlow()

    private val _pluginTestRunRequests = kotlinx.coroutines.flow.MutableSharedFlow<com.crusher.basscontrol.data.PluginRule>(extraBufferCapacity = 8)
    val pluginTestRunRequests: kotlinx.coroutines.flow.SharedFlow<com.crusher.basscontrol.data.PluginRule> = _pluginTestRunRequests

    fun requestPluginTestRun(rule: com.crusher.basscontrol.data.PluginRule) {
        _pluginTestRunRequests.tryEmit(rule)
    }

    @Volatile
    private var _isUiVisible: Boolean = true
    val isUiVisible: Boolean get() = _isUiVisible

    fun setUiVisible(visible: Boolean) {
        _isUiVisible = visible
        if (visible) {
            refreshSystemSpatialAudio()
        }
    }

    private val _systemSpatialAudio = MutableStateFlow(false to false) // (available, enabled)
    val systemSpatialAudio: StateFlow<Pair<Boolean, Boolean>> = _systemSpatialAudio.asStateFlow()

    fun refreshSystemSpatialAudio() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) {
            try {
                val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val spatializer = audioManager.spatializer
                val available = spatializer.immersiveAudioLevel != Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_NONE &&
                    spatializer.isAvailable
                val active = available && spatializer.isEnabled
                _systemSpatialAudio.value = available to active
            } catch (_: Exception) {
                _systemSpatialAudio.value = false to false
            }
        } else {
            _systemSpatialAudio.value = false to false
        }
    }

    fun isCrusherAlreadyConnected(): Boolean = bluetoothManager.isCrusherAlreadyConnected()

    private val _voiceConfigUpdates = MutableSharedFlow<Pair<BassEngineConfig, String?>>(extraBufferCapacity = 4)
    val voiceConfigUpdates: SharedFlow<Pair<BassEngineConfig, String?>> = _voiceConfigUpdates.asSharedFlow()

    private val _latestFrame = MutableStateFlow(
        EngineAnalysisFrame(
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
        )
    )
    val latestFrame: StateFlow<EngineAnalysisFrame> = _latestFrame.asStateFlow()

    fun updateEngineConfig(config: BassEngineConfig) {
        boostEngine.updateConfig(config)
    }

    /**
     * Resets Auto-Threshold & Full-Auto signature adaptation immediately for a new song.
     */
    fun notifyNewSong(trackLabel: String? = null) {
        if (!trackLabel.isNullOrBlank()) {
            _currentTrackTitle.value = trackLabel
        }
        boostEngine.onNewSongDetected()
    }

    fun setVoiceControlEnabled(enabled: Boolean) {
        _voiceControlEnabled.value = enabled
        if (!enabled) {
            _voiceControlState.value = if (voskModelManager.isModelReady()) {
                VoiceControlState.Disabled
            } else {
                VoiceControlState.ModelMissing
            }
        }
        if (_isServiceRunning.value) {
            val intent = Intent(appContext, CrusherForegroundService::class.java).apply {
                action = CrusherForegroundService.ACTION_SYNC_VOICE_CONTROL
            }
            runCatching { appContext.startService(intent) }
        }
    }

    fun setVoiceControlState(state: VoiceControlState) {
        _voiceControlState.value = state
    }

    internal fun setLastVoiceCommand(label: String) {
        _lastVoiceCommand.value = label
    }

    internal fun applyVoiceBassMode(mode: BassControlMode, profile: AutoBassProfile? = null) {
        val current = boostEngine.getConfig()
        val updated = current.copy(
            controlMode = mode,
            autoProfile = profile ?: current.autoProfile
        )
        boostEngine.updateConfig(updated)
        _voiceConfigUpdates.tryEmit(updated to null)
    }

    internal fun applyExternalConfigUpdate(
        presetId: String? = null,
        transform: (BassEngineConfig) -> BassEngineConfig
    ) {
        val current = boostEngine.getConfig()
        val updated = transform(current)
        if (updated != current || presetId != null) {
            boostEngine.updateConfig(updated)
            _voiceConfigUpdates.tryEmit(updated to presetId)
        }
    }

    internal fun setServiceRunning(running: Boolean) {
        _isServiceRunning.value = running
    }

    internal fun setPausedState(paused: Boolean) {
        _isPaused.value = paused
    }

    internal fun setVisualizerError(error: String?) {
        _visualizerError.value = error
    }

    internal fun publishAnalysisFrame(frame: EngineAnalysisFrame) {
        _latestFrame.value = frame
    }

    fun startAndConnect() {
        val intent = Intent(appContext, CrusherForegroundService::class.java).apply {
            action = CrusherForegroundService.ACTION_START_AND_CONNECT
        }
        ContextCompat.startForegroundService(appContext, intent)
    }

    fun togglePause() {
        val intent = Intent(appContext, CrusherForegroundService::class.java).apply {
            action = CrusherForegroundService.ACTION_TOGGLE_PAUSE
        }
        runCatching { appContext.startService(intent) }
    }

    fun disconnectAndStop() {
        val intent = Intent(appContext, CrusherForegroundService::class.java).apply {
            action = CrusherForegroundService.ACTION_DISCONNECT_AND_STOP
        }
        runCatching { appContext.startService(intent) }
    }
}
