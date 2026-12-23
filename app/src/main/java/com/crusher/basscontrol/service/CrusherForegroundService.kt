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
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.crusher.basscontrol.CrusherApplication
import com.crusher.basscontrol.MainActivity
import com.crusher.basscontrol.R
import com.crusher.basscontrol.audio.AudioVisualizerCapture
import com.crusher.basscontrol.bluetooth.BluetoothConnectionState
import com.crusher.basscontrol.data.AutoBassProfile
import com.crusher.basscontrol.data.BASS_OFF_PRESET_ID
import com.crusher.basscontrol.data.BassControlMode
import com.crusher.basscontrol.data.BassEngineConfig
import com.crusher.basscontrol.data.CrusherWheelAction
import com.crusher.basscontrol.data.MediaContextCategory
import com.crusher.basscontrol.data.PluginActionHost
import com.crusher.basscontrol.data.PluginRule
import com.crusher.basscontrol.data.PluginRuntimeEngine
import com.crusher.basscontrol.data.PluginRuntimeState
import com.crusher.basscontrol.data.PluginTriggerKind
import com.crusher.basscontrol.voice.ChimePlayer
import com.crusher.basscontrol.voice.OpusFrameDecoder
import com.crusher.basscontrol.voice.SkullVoiceEngine
import com.crusher.basscontrol.voice.VoiceCommand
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

    private var lastTrackKey: String? = null
    private var isTrackReceiverRegistered = false
    private var lastAppliedContextCategory: MediaContextCategory? = null
    private var playbackCallback: AudioManager.AudioPlaybackCallback? = null
    private lateinit var pluginRuntime: PluginRuntimeEngine
    @Volatile
    private var cachedPlugins: List<PluginRule> = emptyList()
    @Volatile
    private var lastBatteryForPlugins: Int? = null
    @Volatile
    private var wasConnectedForPlugins: Boolean = false
    @Volatile
    private var cachedActivePresetName: String? = null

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
        initPluginRuntime()
        registerTrackChangeReceiver()
        observeStateForNotifications()
        observeHeadsetBatteryForProtection()
        registerAudioPlaybackContextMonitor()
        observeCrusherWheelEvents()
        observePluginEvents()
    }

    private fun initPluginRuntime() {
        val presetRepository = (application as CrusherApplication).presetRepository
        val host = object : PluginActionHost {
            override fun getState(): PluginRuntimeState {
                val bm = getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager
                val devBat = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    ?.takeIf { it in 0..100 }
                val charging = bm?.isCharging == true
                val nowTime = java.time.LocalTime.now()
                    .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                val nowDate = java.time.LocalDate.now().toString()
                val fgApp = runCatching {
                    val usm = getSystemService(Context.USAGE_STATS_SERVICE) as? android.app.usage.UsageStatsManager
                    val end = System.currentTimeMillis()
                    val stats = usm?.queryUsageStats(android.app.usage.UsageStatsManager.INTERVAL_DAILY, end - 120_000L, end)
                    val pkg = stats?.maxByOrNull { it.lastTimeUsed }?.packageName
                    if (!pkg.isNullOrBlank()) {
                        runCatching {
                            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
                        }.getOrDefault(pkg)
                    } else null
                }.getOrNull()
                return PluginRuntimeState(
                    activePresetName = cachedActivePresetName,
                    isBassActive = !controller.isPaused.value,
                    batteryPercent = controller.headsetSettings.value.batteryPercent,
                    mediaCategory = controller.activeMediaCategory.value,
                    currentTime = nowTime,
                    currentDate = nowDate,
                    deviceBatteryPercent = devBat,
                    isDeviceCharging = charging,
                    foregroundApp = fgApp
                )
            }

            override fun applyPresetByName(presetName: String) {
                serviceScope.launch {
                    val all = presetRepository.allPresets.first()
                    val target = all.firstOrNull { it.name.equals(presetName, ignoreCase = true) }
                        ?: all.firstOrNull { it.name.contains(presetName, ignoreCase = true) }
                        ?: return@launch
                    controller.setPausedState(false)
                    controller.applyExternalConfigUpdate(presetId = target.id) { current ->
                        current.applyingPresetTuning(target.config)
                    }
                    presetRepository.saveActiveConfig(controller.boostEngine.getConfig(), target.id)
                    updateNotification()
                }
            }

            override fun setBassState(action: String) {
                val nowPaused = when (action.uppercase()) {
                    "ON" -> false
                    "OFF" -> true
                    else -> !controller.isPaused.value
                }
                controller.setPausedState(nowPaused)
                if (nowPaused) {
                    controller.boostEngine.resetEnvelope()
                    controller.bluetoothManager.setCrusherEnabled(false)
                } else {
                    controller.bluetoothManager.setCrusherEnabled(true)
                }
                updateNotification()
            }

            override fun adjustParameter(paramTarget: String, delta: Float) {
                controller.applyExternalConfigUpdate { current ->
                    when {
                        paramTarget == "THRESHOLD_DB" -> {
                            val nextThr = (current.thresholdDb + delta).coerceIn(
                                BassEngineConfig.MIN_THRESHOLD_DB,
                                BassEngineConfig.MAX_THRESHOLD_DB
                            )
                            val shifted = current.thresholdPoints.map { pt ->
                                pt.copy(
                                    boostPercent = (pt.boostPercent + delta).coerceIn(
                                        BassEngineConfig.MIN_THRESHOLD_DB,
                                        BassEngineConfig.MAX_THRESHOLD_DB
                                    )
                                )
                            }
                            current.copy(thresholdDb = nextThr, thresholdPoints = shifted)
                        }
                        paramTarget == "ATTACK_MS" -> current.copy(
                            attackMs = (current.attackMs + delta).coerceIn(
                                BassEngineConfig.MIN_ATTACK_MS,
                                BassEngineConfig.MAX_ATTACK_MS
                            )
                        )
                        paramTarget == "RELEASE_MS" -> current.copy(
                            releaseMs = (current.releaseMs + delta).coerceIn(
                                BassEngineConfig.MIN_RELEASE_MS,
                                BassEngineConfig.MAX_RELEASE_MS
                            )
                        )
                        paramTarget.startsWith("BAND_") -> {
                            val idx = paramTarget.removePrefix("BAND_").toIntOrNull()
                            if (idx != null && idx in current.controlPoints.indices) {
                                val updated = current.controlPoints.mapIndexed { i, pt ->
                                    if (i == idx) pt.copy(boostPercent = (pt.boostPercent + delta).coerceIn(0f, 100f))
                                    else pt
                                }
                                current.copy(controlPoints = updated)
                            } else current
                        }
                        else -> current
                    }
                }
            }

            override fun performMediaControl(mediaAction: String) {
                val exec = voiceExecutor ?: VoiceCommandExecutor(
                    context = applicationContext,
                    onBassPause = {},
                    onBassResume = {},
                    onBassFullAuto = {},
                    onSelectAutoProfile = {}
                )
                val cmd = when (mediaAction.uppercase()) {
                    "NEXT" -> VoiceCommand.MediaNext
                    "PREVIOUS" -> VoiceCommand.MediaPrevious
                    "VOLUME_UP" -> VoiceCommand.VolumeUp
                    "VOLUME_DOWN" -> VoiceCommand.VolumeDown
                    else -> VoiceCommand.MediaPlayPause
                }
                exec.execute(cmd)
            }

            override fun launchTarget(targetUri: String) {
                runCatching {
                    val trimmed = targetUri.trim()
                    val intent = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
                        Intent(Intent.ACTION_VIEW, android.net.Uri.parse(trimmed))
                    } else {
                        packageManager.getLaunchIntentForPackage(trimmed)
                            ?: Intent(Intent.ACTION_VIEW, android.net.Uri.parse(trimmed))
                    }
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                }.onFailure {
                    Log.w(TAG, "Plugin launchTarget failed for '$targetUri': ${it.message}")
                }
            }

            override fun showNotification(title: String, message: String) {
                val n = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_crusher_notification)
                    .setContentTitle(title)
                    .setContentText(message)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setAutoCancel(true)
                    .build()
                notificationManager.notify((System.currentTimeMillis() and 0x7FFF).toInt() + 2000, n)
            }

            override fun playAudioFeedback(feedbackKind: String, message: String) {
                if (feedbackKind.equals("TTS", ignoreCase = true) && message.isNotBlank()) {
                    voiceFeedback?.speak(message)
                } else {
                    ChimePlayer.playWakePling()
                }
            }
        }
        pluginRuntime = PluginRuntimeEngine(host)
    }

    private fun observePluginEvents() {
        val presetRepository = (application as CrusherApplication).presetRepository
        serviceScope.launch {
            presetRepository.plugins.collect { list -> cachedPlugins = list }
        }
        serviceScope.launch {
            combine(presetRepository.allPresets, presetRepository.activePresetId) { presets, activeId ->
                presets.firstOrNull { it.id == activeId }?.name
            }.collect { name -> cachedActivePresetName = name }
        }
        serviceScope.launch {
            controller.bluetoothManager.buttonEvents.collect { kind ->
                pluginRuntime.matchEventRules(cachedPlugins, kind).forEach { rule ->
                    serviceScope.launch { pluginRuntime.executeRule(rule) }
                }
            }
        }
        serviceScope.launch {
            controller.connectionState.collect { state ->
                val isConn = state is BluetoothConnectionState.Connected
                if (isConn && !wasConnectedForPlugins) {
                    pluginRuntime.matchEventRules(cachedPlugins, PluginTriggerKind.ON_CONNECT).forEach { rule ->
                        serviceScope.launch { pluginRuntime.executeRule(rule) }
                    }
                }
                wasConnectedForPlugins = isConn
            }
        }
        serviceScope.launch {
            controller.pluginTestRunRequests.collect { rule ->
                serviceScope.launch { pluginRuntime.executeRule(rule) }
            }
        }
    }

    private fun observeHeadsetBatteryForProtection() {
        serviceScope.launch {
            controller.headsetSettings.collect { settings ->
                val pct = settings.batteryPercent
                controller.boostEngine.setBatteryPercent(pct)
                if (pct != null) {
                    val prev = lastBatteryForPlugins
                    lastBatteryForPlugins = pct
                    pluginRuntime.matchBatteryDropRules(cachedPlugins, prev, pct).forEach { rule ->
                        serviceScope.launch { pluginRuntime.executeRule(rule) }
                    }
                }
            }
        }
    }

    private fun registerAudioPlaybackContextMonitor() {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val cb = object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
                val fromAudio = detectCategoryFromPlaybackConfigs(configs.orEmpty())
                val fromSession = CrusherNotificationListener.detectActiveMediaCategory(applicationContext)
                val resolved = fromSession ?: fromAudio
                controller.setActiveMediaCategory(resolved)
                if (resolved != null && resolved != lastAppliedContextCategory) {
                    applyAutoContextProfile(resolved)
                }
            }
        }
        playbackCallback = cb
        runCatching { audioManager.registerAudioPlaybackCallback(cb, null) }
    }

    private fun detectCategoryFromPlaybackConfigs(
        configs: List<AudioPlaybackConfiguration>
    ): MediaContextCategory? {
        var hasVideo = false
        var hasMusic = false
        for (cfg in configs) {
            val attrs = cfg.audioAttributes ?: continue
            when (attrs.usage) {
                AudioAttributes.USAGE_VOICE_COMMUNICATION,
                AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING -> return MediaContextCategory.VOICE
                AudioAttributes.USAGE_MEDIA -> {
                    if (attrs.contentType == AudioAttributes.CONTENT_TYPE_MOVIE) {
                        hasVideo = true
                    } else if (attrs.contentType == AudioAttributes.CONTENT_TYPE_SPEECH) {
                        return MediaContextCategory.VOICE
                    } else {
                        hasMusic = true
                    }
                }
            }
        }
        return when {
            hasVideo -> MediaContextCategory.VIDEO
            hasMusic -> MediaContextCategory.MUSIC
            else -> null
        }
    }

    private fun applyAutoContextProfile(category: MediaContextCategory) {
        val cfg = controller.boostEngine.getConfig()
        if (!cfg.autoContextEnabled) return
        val mappedId = cfg.contextPresetMap[category.name] ?: return
        lastAppliedContextCategory = category

        if (mappedId == BASS_OFF_PRESET_ID) {
            controller.setPausedState(true)
            controller.boostEngine.resetEnvelope()
            controller.bluetoothManager.setCrusherEnabled(false)
            updateNotification()
            return
        }

        serviceScope.launch {
            val presetRepository = (application as CrusherApplication).presetRepository
            val presets = presetRepository.allPresets.first()
            val target = presets.firstOrNull { it.id == mappedId } ?: return@launch
            controller.setPausedState(false)
            controller.applyExternalConfigUpdate(presetId = target.id) { current ->
                current.applyingPresetTuning(target.config)
            }
            presetRepository.saveActiveConfig(controller.boostEngine.getConfig(), target.id)
            updateNotification()
        }
    }

    private fun observeCrusherWheelEvents() {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val presetRepository = (application as CrusherApplication).presetRepository

        // Scroll on Crusher Bass Wheel
        serviceScope.launch {
            controller.bluetoothManager.wheelEvents.collect { direction ->
                // Trigger any matching WHEEL_UP / WHEEL_DOWN plugin rules
                val wheelKind = if (direction > 0) PluginTriggerKind.WHEEL_UP else PluginTriggerKind.WHEEL_DOWN
                val matchedWheelPlugins = pluginRuntime.matchEventRules(cachedPlugins, wheelKind)
                if (matchedWheelPlugins.isNotEmpty()) {
                    matchedWheelPlugins.forEach { rule ->
                        serviceScope.launch { pluginRuntime.executeRule(rule) }
                    }
                }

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
        if (intent == null) {
            // Never restart in background after LMK kill (avoids Android 14/15/16 FGS SecurityException)
            Log.w(TAG, "Service restarted with null intent in background; stopping cleanly")
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent.action) {
            ACTION_START_AND_CONNECT -> {
                if (!promoteToForeground()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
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
                    controller.bluetoothManager.setCrusherEnabled(false)
                } else {
                    controller.bluetoothManager.setCrusherEnabled(true)
                }
                updateNotification()
            }

            ACTION_DISCONNECT_AND_STOP -> {
                stopSessionAndSelf()
            }

            ACTION_SYNC_VOICE_CONTROL -> {
                serviceScope.launch {
                    syncVoicePipeline()
                }
            }

            else -> {
                if (!promoteToForeground()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                controller.setServiceRunning(true)
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun promoteToForeground(): Boolean {
        val notification = buildNotification(
            state = controller.connectionState.value,
            paused = controller.isPaused.value
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val fullTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            try {
                startForeground(NOTIFICATION_ID, notification, fullTypes)
                true
            } catch (se: SecurityException) {
                // Android 14/15/16 denies microphone FGS when started from background (e.g. ACL_CONNECTED).
                // Fall back gracefully to connectedDevice-only so Bluetooth bass control still works without crashing.
                Log.w(TAG, "Microphone FGS denied in background; falling back to connectedDevice only: ${se.message}")
                try {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                    )
                    true
                } catch (e: Exception) {
                    Log.e(TAG, "Connected-device FGS fallback failed: ${e.message}")
                    false
                }
            } catch (e: Exception) {
                Log.e(TAG, "Foreground service promotion not allowed: ${e.message}")
                false
            }
        } else {
            try {
                startForeground(NOTIFICATION_ID, notification)
                true
            } catch (e: Exception) {
                Log.e(TAG, "startForeground failed: ${e.message}")
                false
            }
        }
    }

    private fun startSession() {
        // Start audio FFT capture immediately so the live visualizer responds even while connecting
        startAudioCapture()
        controller.refreshSystemSpatialAudio()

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
            updateNotification()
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
                controller.bluetoothManager.setCrusherEnabled(false)
                updateNotification()
            },
            onBassResume = {
                controller.setPausedState(false)
                controller.bluetoothManager.setCrusherEnabled(true)
                updateNotification()
            },
            onBassFullAuto = {
                controller.setPausedState(false)
                controller.bluetoothManager.setCrusherEnabled(true)
                controller.applyVoiceBassMode(BassControlMode.FULL_AUTO)
            },
            onSelectAutoProfile = { profile ->
                controller.setPausedState(false)
                controller.bluetoothManager.setCrusherEnabled(true)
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
            },
            onCustomTranscript = { transcript ->
                val matched = pluginRuntime.matchVoiceRules(cachedPlugins, transcript)
                if (matched.isNotEmpty()) {
                    controller.setLastVoiceCommand("Plugin: ${matched.first().name}")
                    matched.forEach { rule ->
                        serviceScope.launch { pluginRuntime.executeRule(rule) }
                    }
                    true
                } else {
                    false
                }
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
                val uiVisible = controller.isUiVisible
                val frame = controller.boostEngine.processFft(
                    fft = fft,
                    samplingRateMilliHz = samplingRateMilliHz,
                    timestampMs = timestampMs,
                    includeDisplayBins = uiVisible
                )
                if (uiVisible) {
                    controller.publishAnalysisFrame(frame)
                }

                if (!controller.isPaused.value &&
                    !controller.hapticPulsePlayer.isOverrideActive &&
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
                controller.isPaused
            ) { state, paused ->
                state to paused
            }.collect { (state, paused) ->
                if (controller.isServiceRunning.value) {
                    updateNotification(
                        state = state,
                        paused = paused
                    )
                }
            }
        }
    }

    private fun updateNotification(
        state: BluetoothConnectionState = controller.connectionState.value,
        paused: Boolean = controller.isPaused.value
    ) {
        notificationManager.notify(NOTIFICATION_ID, buildNotification(state, paused))
    }

    private fun buildNotification(
        state: BluetoothConnectionState,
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
                "Verbunden (${state.deviceName}) • Aktiv"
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
        playbackCallback?.let { cb ->
            runCatching {
                val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                audioManager.unregisterAudioPlaybackCallback(cb)
            }
        }
        playbackCallback = null
        audioCapture?.stop()
        audioCapture = null
        controller.bluetoothManager.stopVoiceStreamImmediate()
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
