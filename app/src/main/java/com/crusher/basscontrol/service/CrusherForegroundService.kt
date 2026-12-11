package com.crusher.basscontrol.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.Spatializer
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.crusher.basscontrol.CrusherApplication
import com.crusher.basscontrol.MainActivity
import com.crusher.basscontrol.R
import com.crusher.basscontrol.audio.AudioVisualizerCapture
import com.crusher.basscontrol.bluetooth.BluetoothConnectionState
import com.crusher.basscontrol.data.AutoBassProfile
import com.crusher.basscontrol.data.BassControlMode
import com.crusher.basscontrol.data.BassEngineConfig
import com.crusher.basscontrol.data.CrusherWheelAction
import com.crusher.basscontrol.voice.ChimePlayer
import com.crusher.basscontrol.voice.OpusFrameDecoder
import com.crusher.basscontrol.voice.SkullVoiceEngine
import com.crusher.basscontrol.voice.VoiceCommandExecutor
import com.crusher.basscontrol.voice.VoiceControlState
import com.crusher.basscontrol.voice.VoiceFeedbackManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * ForegroundService encapsulating real-time Visualizer(0) FFT analysis and
 * Bluetooth SPP communication so haptic bass control continues seamlessly
 * when the screen is off or the app is in the background.
 */
class CrusherForegroundService : Service() {

    companion object {
        private const val TAG = "CrusherForegroundSvc"
        private const val CHANNEL_ID = "crusher_haptic_control_channel"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_START_AND_CONNECT = "com.crusher.basscontrol.action.START_AND_CONNECT"
        const val ACTION_TOGGLE_PAUSE = "com.crusher.basscontrol.action.TOGGLE_PAUSE"
        const val ACTION_DISCONNECT_AND_STOP = "com.crusher.basscontrol.action.DISCONNECT_AND_STOP"
        const val ACTION_SYNC_VOICE_CONTROL = "com.crusher.basscontrol.action.SYNC_VOICE_CONTROL"
        const val ACTION_SYNC_SPATIAL_3D = "com.crusher.basscontrol.action.SYNC_SPATIAL_3D"

        private const val NOTIFICATION_MIN_UPDATE_INTERVAL_MS = 500L
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var controller: CrusherServiceController
    private lateinit var notificationManager: NotificationManager
    private var audioCapture: AudioVisualizerCapture? = null
    private var opusDecoder: OpusFrameDecoder? = null
    private var voiceEngine: SkullVoiceEngine? = null
    private var voiceExecutor: VoiceCommandExecutor? = null
    private var voiceFeedback: VoiceFeedbackManager? = null
    @Volatile
    private var isVoicePipelineRunning = false

    private var lastNotificationUpdateMs = 0L
    private var lastTrackKey: String? = null
    private var isTrackReceiverRegistered = false

    /**
     * Listens for Spotify (Device Broadcast Status) and standard Android music track-change
     * broadcasts so Full-Auto & Auto-Threshold reset immediately when the next song starts.
     */
    private val trackChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val trackId = intent.getStringExtra("id")
            val artist = intent.getStringExtra("artist")
            val track = intent.getStringExtra("track")
            val key = trackId ?: listOfNotNull(artist, track).joinToString(" - ").ifBlank { null }

            if (key != null && key != lastTrackKey) {
                lastTrackKey = key
                val label = when {
                    !artist.isNullOrBlank() && !track.isNullOrBlank() -> "$artist – $track"
                    !track.isNullOrBlank() -> track
                    else -> null
                }
                Log.d(TAG, "New song detected via broadcast: $label")
                controller.notifyNewSong(label)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        controller = (application as CrusherApplication).serviceController
        notificationManager = getSystemService(NotificationManager::class.java)
        voiceFeedback = VoiceFeedbackManager(applicationContext)
        createNotificationChannel()
        registerTrackChangeReceiver()
        observeStateForNotifications()
        observeCrusherWheelEvents()
    }

    private fun observeCrusherWheelEvents() {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val presetRepository = (application as CrusherApplication).presetRepository

        // Scroll on Crusher Bass Wheel
        serviceScope.launch {
            controller.bluetoothManager.wheelEvents.collect { direction ->
                val cfg = controller.boostEngine.getConfig()
                if (!cfg.wheelControlEnabled) return@collect
                when (cfg.controlMode) {
                    BassControlMode.MANUAL -> {
                        // Scroll UP (+1) lowers all 10 threshold points (-2 dB), scroll DOWN raises (+2 dB)
                        val deltaDb = if (direction > 0) -2f else +2f
                        controller.applyExternalConfigUpdate { current ->
                            val shifted = current.thresholdPoints.map { pt ->
                                pt.copy(
                                    boostPercent = (pt.boostPercent + deltaDb).coerceIn(
                                        BassEngineConfig.MIN_THRESHOLD_DB,
                                        BassEngineConfig.MAX_THRESHOLD_DB
                                    )
                                )
                            }
                            val avgDb = if (shifted.isNotEmpty()) {
                                shifted.map { it.boostPercent }.average().toFloat()
                            } else {
                                (current.thresholdDb + deltaDb).coerceIn(
                                    BassEngineConfig.MIN_THRESHOLD_DB,
                                    BassEngineConfig.MAX_THRESHOLD_DB
                                )
                            }
                            current.copy(thresholdDb = avgDb, thresholdPoints = shifted)
                        }
                    }

                    BassControlMode.AUTO_THRESHOLD,
                    BassControlMode.FULL_AUTO -> {
                        when (cfg.wheelAction) {
                            CrusherWheelAction.CYCLE_AUTO_PROFILES -> {
                                if (cfg.isFullAutoActive) {
                                    val profiles = AutoBassProfile.entries
                                    val curIdx = profiles.indexOf(cfg.autoProfile).coerceAtLeast(0)
                                    val nextIdx = (curIdx + direction + profiles.size) % profiles.size
                                    val nextProfile = profiles[nextIdx]
                                    controller.applyExternalConfigUpdate { current ->
                                        current.copy(
                                            controlMode = BassControlMode.FULL_AUTO,
                                            autoProfile = nextProfile
                                        )
                                    }
                                    voiceFeedback?.speak(nextProfile.displayName)
                                } else {
                                    val presets = presetRepository.allPresets.first()
                                    if (presets.isNotEmpty()) {
                                        val activeId = presetRepository.activePresetId.first()
                                        val curIdx = presets.indexOfFirst { it.id == activeId }.let {
                                            if (it < 0) 0 else it
                                        }
                                        val nextIdx = (curIdx + direction + presets.size) % presets.size
                                        val nextPreset = presets[nextIdx]
                                        controller.applyExternalConfigUpdate(presetId = nextPreset.id) { current ->
                                            nextPreset.config.copy(
                                                controlMode = BassControlMode.AUTO_THRESHOLD,
                                                wheelAction = current.wheelAction
                                            )
                                        }
                                        voiceFeedback?.speak(nextPreset.name.substringBefore(" ("))
                                    }
                                }
                            }

                            CrusherWheelAction.VOLUME -> {
                                val adjust = if (direction > 0) {
                                    AudioManager.ADJUST_RAISE
                                } else {
                                    AudioManager.ADJUST_LOWER
                                }
                                audioManager.adjustStreamVolume(
                                    AudioManager.STREAM_MUSIC,
                                    adjust,
                                    AudioManager.FLAG_SHOW_UI
                                )
                            }

                            CrusherWheelAction.AUTO_SENSITIVITY -> {
                                // Scroll UP (+1) -> lower auto-threshold (more sensitive / more bass)
                                val deltaSens = if (direction > 0) -0.05f else +0.05f
                                controller.applyExternalConfigUpdate { current ->
                                    current.copy(
                                        autoThresholdSensitivity = (current.autoThresholdSensitivity + deltaSens)
                                            .coerceIn(0f, 1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun registerTrackChangeReceiver() {
        if (isTrackReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction("com.spotify.music.metadatachanged")
            addAction("com.android.music.metadatachanged")
        }
        ContextCompat.registerReceiver(
            this,
            trackChangeReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        isTrackReceiverRegistered = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_AND_CONNECT -> {
                promoteToForeground()
                controller.setServiceRunning(true)
                controller.setPausedState(false)
                controller.setVisualizerError(null)
                startSession()
            }

            ACTION_TOGGLE_PAUSE -> {
                val nowPaused = !controller.isPaused.value
                controller.setPausedState(nowPaused)
                if (nowPaused) {
                    controller.boostEngine.resetEnvelope()
                    controller.bluetoothManager.sendZeroLevel()
                }
                updateNotification(force = true)
            }

            ACTION_DISCONNECT_AND_STOP -> {
                stopSessionAndSelf()
            }

            ACTION_SYNC_VOICE_CONTROL -> {
                serviceScope.launch {
                    syncVoicePipeline()
                }
            }

            ACTION_SYNC_SPATIAL_3D -> {
                syncSpatial3dEffect()
            }

            else -> {
                promoteToForeground()
                controller.setServiceRunning(true)
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun promoteToForeground() {
        val notification = buildNotification(
            state = controller.connectionState.value,
            level = controller.lastSentLevel.value,
            paused = controller.isPaused.value
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val serviceTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(NOTIFICATION_ID, notification, serviceTypes)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startSession() {
        // Start audio FFT capture immediately so the live visualizer responds even while connecting
        startAudioCapture()
        syncSpatial3dEffect()

        serviceScope.launch {
            // Ensure saved voice-control preference is restored even if started via ACL_CONNECTED receiver
            val savedVoice = (application as CrusherApplication).presetRepository.voiceControlEnabled.first()
            if (savedVoice && !controller.voiceControlEnabled.value) {
                controller.setVoiceControlEnabled(true)
            }
            val connected = controller.bluetoothManager.connect()
            Log.d(TAG, "Bluetooth connect result: $connected")
            if (connected) {
                syncVoicePipeline()
            }
            updateNotification(force = true)
        }
    }

    private suspend fun syncVoicePipeline() {
        val wantVoice = controller.voiceControlEnabled.value
        val isConnected = controller.connectionState.value is BluetoothConnectionState.Connected

        if (!wantVoice || !isConnected) {
            stopVoicePipeline()
            return
        }

        if (isVoicePipelineRunning) return

        if (!controller.voskModelManager.isModelReady()) {
            controller.setVoiceControlState(VoiceControlState.ModelMissing)
            return
        }

        controller.setVoiceControlState(VoiceControlState.Starting)

        val decoder = OpusFrameDecoder()
        if (!decoder.start()) {
            controller.setVoiceControlState(VoiceControlState.Error("Opus-Decoder konnte nicht gestartet werden"))
            return
        }

        val executor = VoiceCommandExecutor(
            context = applicationContext,
            onBassPause = {
                controller.setPausedState(true)
                controller.boostEngine.resetEnvelope()
                controller.bluetoothManager.sendZeroLevel()
                updateNotification(force = true)
            },
            onBassResume = {
                controller.setPausedState(false)
                updateNotification(force = true)
            },
            onBassFullAuto = {
                controller.setPausedState(false)
                controller.applyVoiceBassMode(BassControlMode.FULL_AUTO)
            },
            onSelectAutoProfile = { profile ->
                controller.setPausedState(false)
                controller.applyVoiceBassMode(BassControlMode.FULL_AUTO, profile)
            }
        )

        val engine = SkullVoiceEngine(
            onStateChanged = { state -> controller.setVoiceControlState(state) },
            onWakeWordDetected = {
                // Stop music, silence Crusher haptics briefly, and play the Pling chime
                executor.pauseMusicForWakeWord()
                controller.bluetoothManager.sendZeroLevel()
                ChimePlayer.playWakePling()
            },
            onCommandWindowTimeout = {
                // Resume music if no command arrived within 5 seconds
                executor.resumeMusicIfPausedForWakeWord()
            },
            onCommandRecognized = { cmd ->
                controller.setLastVoiceCommand(cmd.label)
                executor.execute(cmd)
            }
        )

        if (!engine.start(controller.voskModelManager.modelDirectory)) {
            decoder.release()
            return
        }

        opusDecoder = decoder
        voiceEngine = engine
        voiceExecutor = executor
        isVoicePipelineRunning = true

        val streamStarted = controller.bluetoothManager.startVoiceStream(
            onOpusFrame = { opusFrame ->
                val pcm16k = opusDecoder?.decodeFrame(opusFrame)
                if (pcm16k != null && pcm16k.isNotEmpty()) {
                    voiceEngine?.acceptPcm16k(pcm16k)
                }
            },
            onStreamClosed = { reason ->
                serviceScope.launch {
                    stopVoicePipeline(errorReason = reason)
                }
            }
        )

        if (!streamStarted) {
            stopVoicePipeline(errorReason = "Channel 11 konnte nicht geöffnet werden")
        }
    }

    private suspend fun stopVoicePipeline(errorReason: String? = null) {
        isVoicePipelineRunning = false
        controller.bluetoothManager.stopVoiceStream()
        voiceEngine?.release()
        voiceEngine = null
        opusDecoder?.release()
        opusDecoder = null
        voiceExecutor = null

        val nextState = when {
            !errorReason.isNullOrBlank() -> VoiceControlState.Error(errorReason)
            !controller.voskModelManager.isModelReady() -> VoiceControlState.ModelMissing
            else -> VoiceControlState.Disabled
        }
        controller.setVoiceControlState(nextState)
    }

    private fun startAudioCapture() {
        if (audioCapture?.isCapturing == true) return

        audioCapture = AudioVisualizerCapture(
            onFftFrame = { fft, samplingRateMilliHz, timestampMs ->
                val frame = controller.boostEngine.processFft(
                    fft = fft,
                    samplingRateMilliHz = samplingRateMilliHz,
                    timestampMs = timestampMs
                )
                controller.publishAnalysisFrame(frame)

                if (!controller.isPaused.value &&
                    controller.connectionState.value is BluetoothConnectionState.Connected
                ) {
                    controller.bluetoothManager.enqueueLevel(frame.targetLevel)
                }
            },
            onError = { message ->
                controller.setVisualizerError(message)
            }
        )
        audioCapture?.start()
    }

    /**
     * Queries the standard Android Spatializer API (API 32+, OEM-agnostic) and reports
     * live OS Spatial Audio status to the UI without using the deprecated Virtualizer class.
     */
    private fun syncSpatial3dEffect() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) {
            try {
                val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val spatializer = audioManager.spatializer
                val available = spatializer.immersiveAudioLevel != Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_NONE &&
                    spatializer.isAvailable
                val active = available && spatializer.isEnabled
                controller.setSystemSpatialAudioState(available = available, enabled = active)
                Log.d(TAG, "Android Spatializer status: available=$available, enabled=$active")
            } catch (e: Exception) {
                Log.w(TAG, "Spatializer query failed: ${e.message}")
                controller.setSystemSpatialAudioState(available = false, enabled = false)
            }
        } else {
            controller.setSystemSpatialAudioState(available = false, enabled = false)
        }
    }

    private fun stopSessionAndSelf() {
        audioCapture?.stop()
        audioCapture = null
        controller.boostEngine.resetEnvelope()
        controller.setPausedState(false)
        controller.setServiceRunning(false)

        serviceScope.launch {
            stopVoicePipeline()
            controller.bluetoothManager.disconnect()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun observeStateForNotifications() {
        serviceScope.launch {
            combine(
                controller.connectionState,
                controller.lastSentLevel,
                controller.isPaused
            ) { state, level, paused ->
                Triple(state, level, paused)
            }.collect { (state, level, paused) ->
                if (controller.isServiceRunning.value) {
                    updateNotification(
                        force = state !is BluetoothConnectionState.Connected,
                        state = state,
                        level = level,
                        paused = paused
                    )
                }
            }
        }
    }

    private fun updateNotification(
        force: Boolean = false,
        state: BluetoothConnectionState = controller.connectionState.value,
        level: Int = controller.lastSentLevel.value,
        paused: Boolean = controller.isPaused.value
    ) {
        val now = SystemClock.elapsedRealtime()
        if (!force && (now - lastNotificationUpdateMs) < NOTIFICATION_MIN_UPDATE_INTERVAL_MS) {
            return
        }
        lastNotificationUpdateMs = now
        notificationManager.notify(NOTIFICATION_ID, buildNotification(state, level, paused))
    }

    private fun buildNotification(
        state: BluetoothConnectionState,
        level: Int,
        paused: Boolean
    ): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val togglePauseIntent = Intent(this, CrusherForegroundService::class.java).apply {
            action = ACTION_TOGGLE_PAUSE
        }
        val togglePausePendingIntent = PendingIntent.getService(
            this,
            1,
            togglePauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val disconnectIntent = Intent(this, CrusherForegroundService::class.java).apply {
            action = ACTION_DISCONNECT_AND_STOP
        }
        val disconnectPendingIntent = PendingIntent.getService(
            this,
            2,
            disconnectIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val statusText = when {
            paused -> "Pausiert • Level: 0 / 100"
            state is BluetoothConnectionState.Connected ->
                "Verbunden (${state.deviceName}) • Level: $level / 100"
            state is BluetoothConnectionState.Connecting ->
                "Verbinde mit ${state.deviceName}…"
            state is BluetoothConnectionState.Error ->
                state.message
            else -> "Getrennt • Audio-Analyse bereit"
        }

        val pauseLabel = if (paused) "Fortsetzen" else "Pausieren"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_crusher_notification)
            .setContentTitle("Crusher ANC 2 Haptik-Bass")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(contentPendingIntent)
            .addAction(0, pauseLabel, togglePausePendingIntent)
            .addAction(0, "Trennen", disconnectPendingIntent)
            .build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        if (isTrackReceiverRegistered) {
            try {
                unregisterReceiver(trackChangeReceiver)
            } catch (_: IllegalArgumentException) {
            }
            isTrackReceiverRegistered = false
        }
        audioCapture?.stop()
        audioCapture = null
        voiceEngine?.release()
        voiceEngine = null
        opusDecoder?.release()
        opusDecoder = null
        voiceFeedback?.release()
        voiceFeedback = null
        controller.setServiceRunning(false)
        serviceScope.cancel()
        super.onDestroy()
    }
}
