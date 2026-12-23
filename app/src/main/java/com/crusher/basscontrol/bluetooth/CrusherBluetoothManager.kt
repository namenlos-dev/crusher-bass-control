package com.crusher.basscontrol.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Manages the Classic Bluetooth SPP (RFCOMM) connection to the Skullcandy Crusher ANC 2,
 * including a non-blocking rate-limited command queue and OK\r\n ACK handling.
 */
class CrusherBluetoothManager(
    private val context: Context
) {
    companion object {
        private const val TAG = "CrusherBluetoothMgr"
    }

    private sealed interface QueuedCommand {
        data class Raw(
            val payload: String,
            val completion: CompletableDeferred<String?>? = null
        ) : QueuedCommand

        data class Level(
            val level: Int,
            val force: Boolean = false
        ) : QueuedCommand
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connectionMutex = Mutex()

    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        manager?.adapter
    }

    private var connectedDevice: BluetoothDevice? = null
    private var socket: BluetoothSocket? = null
    private var outputStream: OutputStream? = null
    private var inputStream: InputStream? = null

    private var voiceSocket: BluetoothSocket? = null
    private var voiceReaderJob: Job? = null

    private val raceMutex = Mutex()
    private var raceSocket: BluetoothSocket? = null
    private var raceOutputStream: OutputStream? = null
    private var raceInputStream: InputStream? = null

    private val _headsetSettings = MutableStateFlow(HeadsetSettingsState())
    val headsetSettings: StateFlow<HeadsetSettingsState> = _headsetSettings.asStateFlow()

    private var readerJob: Job? = null
    private var writerJob: Job? = null
    private var batteryPollJob: Job? = null

    // Non-blocking command channels: priority commands (init/pause/query) + conflated latest level
    private val rawCommandChannel = Channel<QueuedCommand.Raw>(capacity = Channel.UNLIMITED)
    private val latestLevelChannel = Channel<QueuedCommand.Level>(capacity = Channel.CONFLATED)

    // Channel fed by the background reader coroutine with each complete line received from the headset
    private val incomingLines = Channel<String>(capacity = 64)

    private val lastSentLevelAtomic = AtomicInteger(-1)
    private val lastSentTimeMsAtomic = AtomicLong(0L)

    @Volatile
    private var suppressWheelEventsUntilMs: Long = 0L
    @Volatile
    private var headsetLevelBaseline: Int = -1
    @Volatile
    private var lastWheelEventTimeMs: Long = 0L
    @Volatile
    private var lastReportedState: String? = null
    @Volatile
    private var ignoreNextLevelAfterStateChange: Boolean = false

    private val _wheelEvents = MutableSharedFlow<Int>(extraBufferCapacity = 16)
    /** Emits +1 when the physical Crusher Bass Wheel is scrolled UP, -1 when scrolled DOWN. */
    val wheelEvents: SharedFlow<Int> = _wheelEvents.asSharedFlow()

    private val _buttonEvents = MutableSharedFlow<com.crusher.basscontrol.data.PluginTriggerKind>(extraBufferCapacity = 16)
    /** Emits hardware headset button events (single/double/triple/long press) for plugin triggers. */
    val buttonEvents: SharedFlow<com.crusher.basscontrol.data.PluginTriggerKind> = _buttonEvents.asSharedFlow()

    private val _connectionState = MutableStateFlow<BluetoothConnectionState>(
        BluetoothConnectionState.Disconnected
    )
    val connectionState: StateFlow<BluetoothConnectionState> = _connectionState.asStateFlow()

    private val _lastSentLevel = MutableStateFlow(0)
    val lastSentLevel: StateFlow<Int> = _lastSentLevel.asStateFlow()

    private val _lastDeviceResponse = MutableStateFlow<String?>(null)
    val lastDeviceResponse: StateFlow<String?> = _lastDeviceResponse.asStateFlow()

    /**
     * Finds paired Skullcandy Crusher ANC 2 devices by name ("Crusher ANC 2") or MAC prefix ("30:E1:AA").
     */
    @SuppressLint("MissingPermission")
    fun findPairedCrusherDevices(): List<BluetoothDevice> {
        val adapter = bluetoothAdapter ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()

        return try {
            adapter.bondedDevices
                ?.filter { device ->
                    CrusherProtocol.matchesTargetDevice(device.name, device.address)
                }
                .orEmpty()
        } catch (se: SecurityException) {
            Log.e(TAG, "Missing BLUETOOTH_CONNECT permission while querying bonded devices", se)
            emptyList()
        }
    }

    /**
     * Connects to the specified device or automatically discovers the paired Crusher ANC 2.
     */
    @SuppressLint("MissingPermission")
    suspend fun connect(targetDevice: BluetoothDevice? = null): Boolean = connectionMutex.withLock {
        if (_connectionState.value is BluetoothConnectionState.Connected &&
            socket?.isConnected == true &&
            readerJob?.isActive == true
        ) {
            Log.d(TAG, "Already connected to Crusher ANC 2; skipping duplicate connect")
            return true
        }

        val adapter = bluetoothAdapter
        if (adapter == null) {
            _connectionState.value = BluetoothConnectionState.Error("Bluetooth wird nicht unterstützt")
            return false
        }
        if (!adapter.isEnabled) {
            _connectionState.value = BluetoothConnectionState.Error("Bluetooth ist deaktiviert")
            return false
        }

        val device = targetDevice ?: findPairedCrusherDevices().firstOrNull()
        if (device == null) {
            _connectionState.value = BluetoothConnectionState.Error(
                "Keine gekoppelten Crusher ANC 2 gefunden (Name oder MAC 30:E1:AA)"
            )
            return false
        }

        closeSocketInternal()

        val deviceName = try {
            device.name ?: CrusherProtocol.TARGET_DEVICE_NAME
        } catch (_: SecurityException) {
            CrusherProtocol.TARGET_DEVICE_NAME
        }
        val macAddress = device.address ?: "Unknown"

        _connectionState.value = BluetoothConnectionState.Connecting(deviceName)

        return withContext(Dispatchers.IO) {
            try {
                try {
                    adapter.cancelDiscovery()
                } catch (_: SecurityException) {
                    // Ignore if BLUETOOTH_SCAN isn't granted yet
                }

                // Try direct RFCOMM Channel 9 first (exact Crusher ANC 2 AT channel),
                // then fall back to SPP UUID. Verify the socket stays open and responds
                // so a rejected/wrong SDP channel automatically falls through to the next candidate.
                val candidates: List<Pair<String, () -> BluetoothSocket>> = listOf(
                    "RFCOMM Channel ${CrusherProtocol.RFCOMM_CHANNEL}" to {
                        val method = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                        method.invoke(device, CrusherProtocol.RFCOMM_CHANNEL) as BluetoothSocket
                    },
                    "insecure RFCOMM Channel ${CrusherProtocol.RFCOMM_CHANNEL}" to {
                        val method = device.javaClass.getMethod("createInsecureRfcommSocket", Int::class.javaPrimitiveType)
                        method.invoke(device, CrusherProtocol.RFCOMM_CHANNEL) as BluetoothSocket
                    },
                    "secure SPP UUID" to {
                        device.createRfcommSocketToServiceRecord(CrusherProtocol.SPP_UUID)
                    },
                    "insecure SPP UUID" to {
                        device.createInsecureRfcommSocketToServiceRecord(CrusherProtocol.SPP_UUID)
                    }
                )

                var lastError: String? = null
                for ((label, socketFactory) in candidates) {
                    var candidateSocket: BluetoothSocket? = null
                    try {
                        candidateSocket = socketFactory()
                        candidateSocket.connect()
                        Log.d(TAG, "Opened socket via $label")

                        connectedDevice = device
                        socket = candidateSocket
                        outputStream = candidateSocket.outputStream
                        inputStream = candidateSocket.inputStream

                        lastSentLevelAtomic.set(-1)
                        lastSentTimeMsAtomic.set(0L)
                        _lastSentLevel.value = 0

                        startReaderLoop(candidateSocket.inputStream)
                        startWriterLoop()

                        // Protocol initialization: AT.CRUSHER=on\r\n and query AT.CRUSHER?\r\n
                        suppressWheelEventsUntilMs = System.currentTimeMillis() + 800L
                        val initAck = sendRawCommandAndAwait(CrusherProtocol.cmdEnableCrusher())
                        Log.d(TAG, "[$label] AT.CRUSHER=on response: $initAck")

                        val queryResp = sendRawCommandAndAwait(CrusherProtocol.cmdQueryCrusher())
                        Log.d(TAG, "[$label] AT.CRUSHER? response: $queryResp")

                        val alive = candidateSocket.isConnected &&
                            readerJob?.isActive == true &&
                            socket === candidateSocket
                        if (alive && (initAck != null || queryResp != null)) {
                            _lastDeviceResponse.value = queryResp ?: initAck
                            suppressWheelEventsUntilMs = System.currentTimeMillis() + 250L
                            _connectionState.value = BluetoothConnectionState.Connected(
                                deviceName = deviceName,
                                macAddress = macAddress
                            )
                            scope.launch {
                                queryHeadsetSettings()
                            }
                            return@withContext true
                        }

                        lastError = "$label sofort geschlossen (Kanal belegt?)"
                        Log.w(TAG, "Socket via $label closed or gave no AT response (alive=$alive); trying next candidate...")
                        closeSocketInternal()
                    } catch (e: Exception) {
                        lastError = e.localizedMessage ?: e.javaClass.simpleName
                        Log.w(TAG, "$label failed: $lastError")
                        try {
                            candidateSocket?.close()
                        } catch (_: IOException) {
                        }
                        closeSocketInternal()
                    }
                }

                _connectionState.value = BluetoothConnectionState.Error(
                    "Verbindung fehlgeschlagen (${lastError ?: "Kanal 9 blockiert"}) – andere App/PC trennen oder Kopfhörer kurz neu starten"
                )
                false
            } catch (e: Exception) {
                Log.e(TAG, "Failed to connect to Crusher ANC 2", e)
                closeSocketInternal()
                _connectionState.value = BluetoothConnectionState.Error(
                    "Verbindung fehlgeschlagen: ${e.localizedMessage ?: "Unbekannter Fehler"}"
                )
                false
            }
        }
    }

    /**
     * Non-blocking enqueue of a haptic bass level (0..100).
     * Rate-limiting (>= 50 ms) and delta filtering (>= 3 or == 0) are enforced by the writer loop.
     */
    fun enqueueLevel(level: Int, force: Boolean = false) {
        if (_connectionState.value !is BluetoothConnectionState.Connected) return
        val clamped = level.coerceIn(0, 100)
        latestLevelChannel.trySend(QueuedCommand.Level(clamped, force))
    }

    /**
     * Opens RFCOMM Channel 11 for the Crusher ANC 2 live Opus microphone stream
     * and activates it via AT.UIVOICE=enable + AT.UIVOICE=start,spp on Channel 9.
     */
    @SuppressLint("MissingPermission")
    suspend fun startVoiceStream(
        onOpusFrame: (ByteArray) -> Unit,
        onStreamClosed: (String?) -> Unit = {}
    ): Boolean = withContext(Dispatchers.IO) {
        val device = connectedDevice
        if (device == null || _connectionState.value !is BluetoothConnectionState.Connected) {
            return@withContext false
        }

        stopVoiceStreamInternal(sendStopCommand = false)

        try {
            val vSocket = openVoiceChannel11Socket(device)
            voiceSocket = vSocket

            // Activate Skull-iQ SPP voice streaming on Channel 9 (matches Wireshark #7319 & #7334)
            val enableResp = sendRawCommandAndAwait(CrusherProtocol.cmdVoiceEnable())
            Log.d(TAG, "AT.UIVOICE=enable response: $enableResp")

            val startResp = sendRawCommandAndAwait(CrusherProtocol.cmdVoiceStartSpp())
            Log.d(TAG, "AT.UIVOICE=start,spp response: $startResp")

            voiceReaderJob = scope.launch {
                readOpusFramesLoop(vSocket.inputStream, onOpusFrame, onStreamClosed)
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start Channel 11 voice stream", e)
            stopVoiceStreamInternal(sendStopCommand = false)
            onStreamClosed("Channel 11 fehlgeschlagen: ${e.localizedMessage ?: "Fehler"}")
            false
        }
    }

    suspend fun stopVoiceStream() = withContext(Dispatchers.IO) {
        val job = voiceReaderJob
        stopVoiceStreamInternal(sendStopCommand = true)
        if (job != null) {
            withTimeoutOrNull(400L) {
                job.cancelAndJoin()
            }
        }
    }

    fun stopVoiceStreamImmediate() {
        stopVoiceStreamInternal(sendStopCommand = false)
    }

    @SuppressLint("MissingPermission")
    private fun openVoiceChannel11Socket(device: BluetoothDevice): BluetoothSocket {
        try {
            val method = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
            val s = method.invoke(device, CrusherProtocol.VOICE_RFCOMM_CHANNEL) as BluetoothSocket
            s.connect()
            Log.d(TAG, "Connected to Voice RFCOMM Channel ${CrusherProtocol.VOICE_RFCOMM_CHANNEL}")
            return s
        } catch (e: Exception) {
            Log.w(TAG, "Secure Channel 11 failed (${e.message}), trying insecure Channel 11...")
        }

        val insecureMethod = device.javaClass.getMethod(
            "createInsecureRfcommSocket",
            Int::class.javaPrimitiveType
        )
        val s = insecureMethod.invoke(device, CrusherProtocol.VOICE_RFCOMM_CHANNEL) as BluetoothSocket
        s.connect()
        Log.d(TAG, "Connected to insecure Voice RFCOMM Channel ${CrusherProtocol.VOICE_RFCOMM_CHANNEL}")
        return s
    }

    /**
     * Reads continuous 40-byte raw Opus frames (TOC 0xB8, 16 kHz Mono, 20 ms) from Channel 11.
     */
    private fun readOpusFramesLoop(
        stream: InputStream,
        onOpusFrame: (ByteArray) -> Unit,
        onStreamClosed: (String?) -> Unit
    ) {
        val frameSize = CrusherProtocol.OPUS_FRAME_SIZE
        val readBuf = ByteArray(640)
        val accumulator = ByteArray(1280)
        var accLen = 0

        try {
            while (voiceReaderJob?.isActive == true) {
                val read = stream.read(readBuf)
                if (read <= 0) break

                if (accLen + read > accumulator.size) {
                    accLen = 0
                }
                System.arraycopy(readBuf, 0, accumulator, accLen, read)
                accLen += read

                var offset = 0
                while (accLen - offset >= frameSize) {
                    // Verify alignment on Opus TOC byte 0xB8; resync if needed
                    if (accumulator[offset] != CrusherProtocol.OPUS_TOC_BYTE) {
                        var syncPos = -1
                        for (i in offset + 1 until accLen) {
                            if (accumulator[i] == CrusherProtocol.OPUS_TOC_BYTE) {
                                syncPos = i
                                break
                            }
                        }
                        if (syncPos < 0) {
                            offset = accLen
                            break
                        }
                        offset = syncPos
                        if (accLen - offset < frameSize) break
                    }

                    val frame = accumulator.copyOfRange(offset, offset + frameSize)
                    onOpusFrame(frame)
                    offset += frameSize
                }

                val remaining = accLen - offset
                if (remaining > 0 && offset > 0) {
                    System.arraycopy(accumulator, offset, accumulator, 0, remaining)
                }
                accLen = remaining
            }
            onStreamClosed(null)
        } catch (e: IOException) {
            if (voiceReaderJob?.isActive == true) {
                Log.w(TAG, "Voice Channel 11 closed: ${e.message}")
                onStreamClosed(e.localizedMessage)
            }
        }
    }

    private fun stopVoiceStreamInternal(sendStopCommand: Boolean) {
        val job = voiceReaderJob
        voiceReaderJob = null
        job?.cancel()

        if (sendStopCommand && _connectionState.value is BluetoothConnectionState.Connected) {
            rawCommandChannel.trySend(QueuedCommand.Raw(CrusherProtocol.cmdVoiceStopSpp()))
        }

        // Closing the socket first unblocks stream.read() immediately
        try {
            voiceSocket?.close()
        } catch (_: IOException) {
        }
        voiceSocket = null
    }

    /**
     * Immediately queues AT.CRUSHER=level,0\r\n (used for brief wake-word silence).
     */
    fun sendZeroLevel() {
        if (_connectionState.value !is BluetoothConnectionState.Connected) {
            _lastSentLevel.value = 0
            return
        }
        rawCommandChannel.trySend(QueuedCommand.Raw(CrusherProtocol.cmdZeroLevel()))
        lastSentLevelAtomic.set(0)
        headsetLevelBaseline = 0
        _lastSentLevel.value = 0
    }

    /**
     * Fully powers the Crusher haptic motor OFF (AT.CRUSHER=off) or ON (AT.CRUSHER=on)
     * so disabling Bass Control truly turns Crusher bass completely off (not 5% idle rumble).
     */
    fun setCrusherEnabled(enabled: Boolean) {
        if (_connectionState.value !is BluetoothConnectionState.Connected) {
            if (!enabled) _lastSentLevel.value = 0
            return
        }
        suppressWheelEventsUntilMs = System.currentTimeMillis() + 500L
        if (enabled) {
            rawCommandChannel.trySend(QueuedCommand.Raw(CrusherProtocol.cmdEnableCrusher()))
            lastSentLevelAtomic.set(-1)
        } else {
            rawCommandChannel.trySend(QueuedCommand.Raw(CrusherProtocol.cmdZeroLevel()))
            rawCommandChannel.trySend(QueuedCommand.Raw(CrusherProtocol.cmdDisableCrusher()))
            lastSentLevelAtomic.set(0)
            headsetLevelBaseline = 0
            _lastSentLevel.value = 0
        }
    }

    private suspend fun sendRawCommandAndAwait(payload: String): String? {
        val deferred = CompletableDeferred<String?>()
        rawCommandChannel.trySend(QueuedCommand.Raw(payload, deferred))
        return withTimeoutOrNull(CrusherProtocol.ACK_TIMEOUT_MS * 3) {
            deferred.await()
        }
    }

    private fun startReaderLoop(stream: InputStream) {
        readerJob?.cancel()
        readerJob = scope.launch {
            val reader = BufferedReader(InputStreamReader(stream, StandardCharsets.US_ASCII))
            try {
                while (isActive) {
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (trimmed.isNotEmpty()) {
                        _lastDeviceResponse.value = trimmed
                        incomingLines.trySend(trimmed)
                        handlePotentialWheelLine(trimmed)
                        handleHeadsetNotificationLine(trimmed)
                    }
                }
            } catch (e: IOException) {
                if (isActive) {
                    Log.w(TAG, "Bluetooth input stream closed: ${e.message}")
                    handleUnexpectedDisconnect()
                }
            }
        }
    }

    /**
     * Detects unsolicited physical Crusher Bass Wheel scroll events on Channel 9
     * ("level: X/10").
     *
     * The Crusher ANC 2 firmware steps +/-10% from its CURRENT internal bass level
     * (which is updated both by our AT.CRUSHER=level,<0..100> packets AND by prior wheel notches).
     * Comparing strictly against [headsetLevelBaseline] gives exact UP (+1) / DOWN (-1) direction.
     */
    private fun handlePotentialWheelLine(line: String) {
        val now = System.currentTimeMillis()
        val lower = line.lowercase()

        // Emit hardware button events (.UI:used,headset,<btn>,<act>) for Visual Block Plugin triggers
        CrusherProtocol.parseButtonMappingLine(line)?.let { (btn, _) ->
            val kind = when {
                btn.contains("3x", ignoreCase = true) || btn.contains("triple", ignoreCase = true) ->
                    com.crusher.basscontrol.data.PluginTriggerKind.BUTTON_TRIPLE
                btn.contains("2x", ignoreCase = true) || btn.contains("double", ignoreCase = true) ->
                    com.crusher.basscontrol.data.PluginTriggerKind.BUTTON_DOUBLE
                btn.contains("hold", ignoreCase = true) || btn.contains("long", ignoreCase = true) ->
                    com.crusher.basscontrol.data.PluginTriggerKind.BUTTON_LONG
                btn.contains("1x", ignoreCase = true) || btn.contains("single", ignoreCase = true) || btn.contains("press", ignoreCase = true) ->
                    com.crusher.basscontrol.data.PluginTriggerKind.BUTTON_SINGLE
                else -> null
            }
            if (kind != null) {
                Log.d(TAG, "Headset button event: $btn -> $kind")
                _buttonEvents.tryEmit(kind)
            }
            return
        }

        // Track state line only to suppress the accompanying level line after an on/off toggle
        if (lower.startsWith("state:")) {
            val stateVal = lower.substringAfter("state:").trim()
            if (now >= suppressWheelEventsUntilMs && lastReportedState != null && lastReportedState != stateVal) {
                ignoreNextLevelAfterStateChange = true
            }
            lastReportedState = stateVal
            return
        }

        val reportedPercent = CrusherProtocol.parseCrusherLevelPercent(line) ?: return

        if (now < suppressWheelEventsUntilMs) {
            headsetLevelBaseline = reportedPercent
            return
        }

        if (ignoreNextLevelAfterStateChange) {
            ignoreNextLevelAfterStateChange = false
            headsetLevelBaseline = reportedPercent
            return
        }

        if (headsetLevelBaseline < 0) {
            headsetLevelBaseline = reportedPercent
            lastWheelEventTimeMs = now
            return
        }

        if ((now - lastWheelEventTimeMs) < 80L && reportedPercent == headsetLevelBaseline) {
            return
        }

        val reference = headsetLevelBaseline
        val direction = when {
            reportedPercent > reference -> +1
            reportedPercent < reference -> -1
            reportedPercent >= 95 -> +1 // Already at 10/10 while scrolling UP
            reportedPercent <= 5 -> -1  // Already at 0/10 while scrolling DOWN
            else -> 0
        }

        headsetLevelBaseline = reportedPercent
        lastWheelEventTimeMs = now

        if (direction != 0) {
            Log.d(TAG, "Crusher Wheel SCROLL: dir=$direction (reported=$reportedPercent, baseline=$reference)")
            _wheelEvents.tryEmit(direction)
        }
    }

    private fun startWriterLoop() {
        writerJob?.cancel()
        writerJob = scope.launch {
            while (isActive) {
                // Prioritize any immediately queued raw control command (init, query, forced pause/zero)
                val immediateRaw = rawCommandChannel.tryReceive().getOrNull()
                if (immediateRaw != null) {
                    val response = transmitAndWaitAck(immediateRaw.payload)
                    immediateRaw.completion?.complete(response)
                    continue
                }

                // Event-driven suspend: zero CPU wakeups when idle (replaces 10 ms busy-poll)
                select<Unit> {
                    rawCommandChannel.onReceive { rawCmd ->
                        val response = transmitAndWaitAck(rawCmd.payload)
                        rawCmd.completion?.complete(response)
                    }
                    latestLevelChannel.onReceive { levelCmd ->
                        handleQueuedLevel(levelCmd)
                    }
                }
            }
        }
    }

    private suspend fun handleQueuedLevel(levelCmd: QueuedCommand.Level) {
        val now = System.currentTimeMillis()
        val lastLevel = lastSentLevelAtomic.get()
        val lastTime = lastSentTimeMsAtomic.get()

        if (CrusherProtocol.shouldSendLevel(
                newLevel = levelCmd.level,
                lastSentLevel = lastLevel,
                nowMs = now,
                lastSentTimeMs = lastTime,
                force = levelCmd.force
            )
        ) {
            transmitAndWaitAck(CrusherProtocol.cmdSetLevel(levelCmd.level))
            lastSentLevelAtomic.set(levelCmd.level)
            headsetLevelBaseline = levelCmd.level
            _lastSentLevel.value = levelCmd.level
        } else if (levelCmd.level != lastLevel &&
            (now - lastTime) < CrusherProtocol.MIN_PACKET_INTERVAL_MS
        ) {
            // Wait remaining interval only if a newer command hasn't already superseded this one
            val waitMs = CrusherProtocol.MIN_PACKET_INTERVAL_MS - (now - lastTime)
            delay(waitMs.coerceIn(5L, CrusherProtocol.MIN_PACKET_INTERVAL_MS))
            val latestNow = latestLevelChannel.tryReceive().getOrNull() ?: levelCmd
            val nowAfter = System.currentTimeMillis()
            if (CrusherProtocol.shouldSendLevel(
                    newLevel = latestNow.level,
                    lastSentLevel = lastSentLevelAtomic.get(),
                    nowMs = nowAfter,
                    lastSentTimeMs = lastSentTimeMsAtomic.get(),
                    force = latestNow.force
                )
            ) {
                transmitAndWaitAck(CrusherProtocol.cmdSetLevel(latestNow.level))
                lastSentLevelAtomic.set(latestNow.level)
                headsetLevelBaseline = latestNow.level
                _lastSentLevel.value = latestNow.level
            }
        }
    }

    /**
     * Writes an ASCII AT command to the RFCOMM stream, enforcing the 50 ms minimum spacing
     * and waiting up to 120 ms for an "OK" response line so the headset buffer never overflows.
     */
    private suspend fun transmitAndWaitAck(payload: String): String? {
        val out = outputStream ?: return null

        // Enforce >= 50 ms spacing between packets
        val elapsed = System.currentTimeMillis() - lastSentTimeMsAtomic.get()
        if (elapsed < CrusherProtocol.MIN_PACKET_INTERVAL_MS) {
            delay(CrusherProtocol.MIN_PACKET_INTERVAL_MS - elapsed)
        }

        // Drain stale lines before transmitting
        while (incomingLines.tryReceive().isSuccess) {
            // discard old lines
        }

        return try {
            out.write(payload.toByteArray(StandardCharsets.US_ASCII))
            out.flush()
            lastSentTimeMsAtomic.set(System.currentTimeMillis())

            // Wait for OK\r\n with 120 ms timeout
            val collected = StringBuilder()
            withTimeoutOrNull(CrusherProtocol.ACK_TIMEOUT_MS) {
                while (true) {
                    val line = incomingLines.receive()
                    if (collected.isNotEmpty()) collected.append(" | ")
                    collected.append(line)
                    if (line.equals(CrusherProtocol.ACK_TOKEN, ignoreCase = true) ||
                        line.endsWith(CrusherProtocol.ACK_TOKEN, ignoreCase = true)
                    ) {
                        break
                    }
                }
            }
            collected.toString().ifEmpty { null }
        } catch (e: IOException) {
            Log.e(TAG, "Write error on Bluetooth SPP socket", e)
            handleUnexpectedDisconnect()
            null
        }
    }

    private fun handleUnexpectedDisconnect() {
        if (_connectionState.value is BluetoothConnectionState.Connected) {
            scope.launch {
                connectionMutex.withLock {
                    closeSocketInternal()
                    _connectionState.value = BluetoothConnectionState.Disconnected
                }
            }
        }
    }

    /**
     * Gracefully sets haptic bass to 0 and closes the SPP connection.
     */
    suspend fun disconnect() = connectionMutex.withLock {
        withContext(Dispatchers.IO) {
            if (_connectionState.value is BluetoothConnectionState.Connected) {
                try {
                    outputStream?.apply {
                        write(CrusherProtocol.cmdZeroLevel().toByteArray(StandardCharsets.US_ASCII))
                        flush()
                    }
                    delay(60L)
                } catch (_: IOException) {
                    // Best-effort zero level on shutdown
                }
            }
            closeSocketInternal()
            _lastSentLevel.value = 0
            _connectionState.value = BluetoothConnectionState.Disconnected
        }
    }

    // --- Headset Settings: ANC / Stay-Aware, On-Device EQ, Multipoint & Button Mapping ---

    private fun handleHeadsetNotificationLine(line: String) {
        val lower = line.lowercase()
        when {
            lower.startsWith(".uiaudio:anc,on") ->
                _headsetSettings.value = _headsetSettings.value.copy(ancMode = AncMode.ANC)
            lower.startsWith(".uiaudio:transparency,on") ->
                _headsetSettings.value = _headsetSettings.value.copy(ancMode = AncMode.STAY_AWARE)
            lower.startsWith(".uiaudio:anc,off") ->
                _headsetSettings.value = _headsetSettings.value.copy(ancMode = AncMode.OFF)
            lower.startsWith(".ui:used,headset,") -> {
                CrusherProtocol.parseButtonMappingLine(line)?.let { (btnId, actId) ->
                    val btn = HeadsetButton.entries.firstOrNull { it.protocolId.equals(btnId, ignoreCase = true) }
                    if (btn != null) {
                        val updated = _headsetSettings.value.buttonMappings.toMutableMap()
                        updated[btn] = HeadsetButtonAction.fromProtocolId(actId)
                        _headsetSettings.value = _headsetSettings.value.copy(buttonMappings = updated)
                    }
                }
            }
            lower.startsWith("model:") -> {
                val v = line.substringAfter(":").trim()
                if (v.isNotEmpty()) _headsetSettings.value = _headsetSettings.value.copy(modelName = v)
            }
            lower.startsWith("fwv:") -> {
                val v = line.substringAfter(":").trim()
                if (v.isNotEmpty()) _headsetSettings.value = _headsetSettings.value.copy(firmwareVersion = v)
            }
            lower.startsWith("chip:") -> {
                val v = line.substringAfter(":").trim().uppercase()
                if (v.isNotEmpty()) _headsetSettings.value = _headsetSettings.value.copy(chipName = v)
            }
            lower.startsWith("sn:") -> {
                val v = line.substringAfter(":").trim()
                if (v.isNotEmpty()) _headsetSettings.value = _headsetSettings.value.copy(serialNumber = v)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun openRaceChannel21Socket(device: BluetoothDevice): BluetoothSocket {
        try {
            val method = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
            val s = method.invoke(device, CrusherProtocol.RACE_RFCOMM_CHANNEL) as BluetoothSocket
            s.connect()
            Log.d(TAG, "Connected to Airoha RACE Channel ${CrusherProtocol.RACE_RFCOMM_CHANNEL}")
            return s
        } catch (e: Exception) {
            Log.w(TAG, "Secure Channel 21 failed (${e.message}), trying insecure Channel 21...")
        }
        val insecureMethod = device.javaClass.getMethod("createInsecureRfcommSocket", Int::class.javaPrimitiveType)
        val s = insecureMethod.invoke(device, CrusherProtocol.RACE_RFCOMM_CHANNEL) as BluetoothSocket
        s.connect()
        Log.d(TAG, "Connected to insecure Airoha RACE Channel ${CrusherProtocol.RACE_RFCOMM_CHANNEL}")
        return s
    }

    private suspend fun ensureRaceSocket(): Boolean = raceMutex.withLock {
        if (raceSocket?.isConnected == true && raceOutputStream != null && raceInputStream != null) {
            return@withLock true
        }
        val device = connectedDevice ?: return@withLock false
        return@withLock withContext(Dispatchers.IO) {
            try {
                closeRaceSocketInternal()
                val s = openRaceChannel21Socket(device)
                raceSocket = s
                raceOutputStream = s.outputStream
                raceInputStream = s.inputStream
                _headsetSettings.value = _headsetSettings.value.copy(isRaceConnected = true)
                true
            } catch (e: Exception) {
                Log.w(TAG, "Airoha RACE Channel 21 unavailable: ${e.message}")
                closeRaceSocketInternal()
                false
            }
        }
    }

    private suspend fun sendRaceCommand(
        packet: ByteArray,
        readResponse: Boolean = true,
        waitForBatteryIndication: Boolean = false
    ): ByteArray? = raceMutex.withLock {
        withContext(Dispatchers.IO) {
            if (raceSocket?.isConnected != true) {
                val device = connectedDevice ?: return@withContext null
                try {
                    closeRaceSocketInternal()
                    val s = openRaceChannel21Socket(device)
                    raceSocket = s
                    raceOutputStream = s.outputStream
                    raceInputStream = s.inputStream
                    _headsetSettings.value = _headsetSettings.value.copy(isRaceConnected = true)
                } catch (e: Exception) {
                    Log.w(TAG, "RACE connect failed: ${e.message}")
                    closeRaceSocketInternal()
                    return@withContext null
                }
            }
            val out = raceOutputStream ?: return@withContext null
            val inp = raceInputStream ?: return@withContext null
            try {
                // Drain any stale bytes before sending
                while (inp.available() > 0) {
                    inp.read(ByteArray(minOf(inp.available(), 256)))
                }
                out.write(packet)
                out.flush()
                if (!readResponse) return@withContext ByteArray(0)

                val deadline = System.currentTimeMillis() + 650L
                val buf = ByteArray(256)
                val acc = java.io.ByteArrayOutputStream()
                while (System.currentTimeMillis() < deadline) {
                    if (inp.available() > 0) {
                        val n = inp.read(buf)
                        if (n > 0) {
                            acc.write(buf, 0, n)
                            val collected = acc.toByteArray()
                            if (!waitForBatteryIndication || CrusherProtocol.parseRaceBatteryPercent(collected) != null) {
                                return@withContext collected
                            }
                        }
                    }
                    delay(15L)
                }
                val finalBytes = acc.toByteArray()
                if (finalBytes.isNotEmpty()) finalBytes else null
            } catch (e: IOException) {
                Log.w(TAG, "RACE I/O error: ${e.message}")
                closeRaceSocketInternal()
                null
            }
        }
    }

    private fun closeRaceSocketInternal() {
        try { raceInputStream?.close() } catch (_: IOException) {}
        try { raceOutputStream?.close() } catch (_: IOException) {}
        try { raceSocket?.close() } catch (_: IOException) {}
        raceInputStream = null
        raceOutputStream = null
        raceSocket = null
        _headsetSettings.value = _headsetSettings.value.copy(isRaceConnected = false)
    }

    /**
     * Checks whether a paired Crusher ANC 2 headset is currently connected via Bluetooth ACL/A2DP.
     */
    @SuppressLint("MissingPermission")
    fun isCrusherAlreadyConnected(): Boolean {
        val paired = findPairedCrusherDevices()
        for (dev in paired) {
            val connected = try {
                val method = dev.javaClass.getMethod("isConnected")
                (method.invoke(dev) as? Boolean) == true
            } catch (_: Exception) {
                false
            }
            if (connected) return true
        }
        return false
    }

    fun setAncMode(mode: AncMode) {
        if (_connectionState.value !is BluetoothConnectionState.Connected) return
        val cmd = when (mode) {
            AncMode.ANC -> CrusherProtocol.cmdAncOn()
            AncMode.STAY_AWARE -> CrusherProtocol.cmdStayAwareOn()
            AncMode.OFF -> CrusherProtocol.cmdAncOff()
        }
        _headsetSettings.value = _headsetSettings.value.copy(ancMode = mode)
        rawCommandChannel.trySend(QueuedCommand.Raw(cmd))
    }

    fun setAncLevel(mode: AncMode, percent: Int) {
        if (_connectionState.value !is BluetoothConnectionState.Connected) return
        val clamped = percent.coerceIn(0, 100)
        val isStayAware = mode == AncMode.STAY_AWARE
        _headsetSettings.value = if (isStayAware) {
            _headsetSettings.value.copy(stayAwareLevelPercent = clamped)
        } else {
            _headsetSettings.value.copy(ancLevelPercent = clamped)
        }
        val gainDb = CrusherProtocol.levelPercentToAncGainDb(clamped)
        scope.launch {
            sendRaceCommand(CrusherProtocol.raceSelectAncFilter(isStayAware), readResponse = true)
            sendRaceCommand(CrusherProtocol.raceSetAncGainDb(gainDb), readResponse = true)
        }
    }

    fun setDeviceEqPreset(preset: DeviceEqPreset) {
        if (_connectionState.value !is BluetoothConnectionState.Connected) return
        _headsetSettings.value = _headsetSettings.value.copy(deviceEqPreset = preset)
        scope.launch {
            sendRaceCommand(CrusherProtocol.raceSetEqPreset(preset.raceIndex), readResponse = true)
        }
    }

    fun setCustomEqGains(gainsDb: List<Float>) {
        val g5 = List(5) { i -> gainsDb.getOrElse(i) { 0f }.coerceIn(-12f, 12f) }
        _headsetSettings.value = _headsetSettings.value.copy(
            deviceEqPreset = DeviceEqPreset.CUSTOM,
            customEqGainsDb = g5
        )
        if (_connectionState.value !is BluetoothConnectionState.Connected) return
        scope.launch {
            sendRaceCommand(CrusherProtocol.raceSetEqPreset(DeviceEqPreset.CUSTOM.raceIndex), readResponse = true)
            sendRaceCommand(CrusherProtocol.raceSaveCustomPeqUi(g5), readResponse = true)
            sendRaceCommand(CrusherProtocol.raceSetCustomPeqRealtime(g5), readResponse = true)
        }
    }

    fun setMultipointEnabled(enabled: Boolean) {
        if (_connectionState.value !is BluetoothConnectionState.Connected) return
        _headsetSettings.value = _headsetSettings.value.copy(multipointEnabled = enabled)
        scope.launch {
            sendRaceCommand(CrusherProtocol.raceSetMultipoint(enabled), readResponse = true)
        }
    }

    suspend fun queryBatteryPercent() {
        if (_connectionState.value !is BluetoothConnectionState.Connected) return
        sendRaceCommand(
            CrusherProtocol.raceQueryBattery(),
            readResponse = true,
            waitForBatteryIndication = true
        )?.let { resp ->
            CrusherProtocol.parseRaceBatteryPercent(resp)?.let { pct ->
                _headsetSettings.value = _headsetSettings.value.copy(batteryPercent = pct)
                Log.d(TAG, "Headset battery: $pct%")
            }
        }
    }

    suspend fun queryHeadsetSettings() {
        if (_connectionState.value !is BluetoothConnectionState.Connected) return
        rawCommandChannel.trySend(QueuedCommand.Raw(CrusherProtocol.cmdQueryDevInfo()))
        if (ensureRaceSocket()) {
            queryBatteryPercent()
            sendRaceCommand(CrusherProtocol.raceQueryEqPreset(), readResponse = true)?.let { resp ->
                CrusherProtocol.parseRaceEqPresetIndex(resp)?.let { idx ->
                    DeviceEqPreset.fromRaceIndex(idx)?.let { preset ->
                        _headsetSettings.value = _headsetSettings.value.copy(deviceEqPreset = preset)
                    }
                }
            }
            sendRaceCommand(CrusherProtocol.raceQueryCustomPeqUi(), readResponse = true)?.let { resp ->
                CrusherProtocol.parseRaceCustomPeqUi(resp)?.let { gains ->
                    _headsetSettings.value = _headsetSettings.value.copy(customEqGainsDb = gains)
                }
            }
            sendRaceCommand(CrusherProtocol.raceQueryMultipoint(), readResponse = true)?.let { resp ->
                CrusherProtocol.parseRaceMultipointEnabled(resp)?.let { mp ->
                    _headsetSettings.value = _headsetSettings.value.copy(multipointEnabled = mp)
                }
            }
            batteryPollJob?.cancel()
            batteryPollJob = scope.launch {
                while (isActive && _connectionState.value is BluetoothConnectionState.Connected) {
                    delay(60_000L)
                    queryBatteryPercent()
                }
            }
        }
    }

    fun queryButtonMappings() {
        if (_connectionState.value !is BluetoothConnectionState.Connected) return
        scope.launch {
            for (btn in HeadsetButton.entries) {
                sendRawCommandAndAwait(CrusherProtocol.cmdQueryButton(btn.protocolId))
                delay(30L)
            }
        }
    }

    fun setButtonMapping(button: HeadsetButton, action: HeadsetButtonAction) {
        if (_connectionState.value !is BluetoothConnectionState.Connected) return
        val updated = _headsetSettings.value.buttonMappings.toMutableMap()
        updated[button] = action
        _headsetSettings.value = _headsetSettings.value.copy(buttonMappings = updated)
        rawCommandChannel.trySend(
            QueuedCommand.Raw(CrusherProtocol.cmdSetButton(button.protocolId, action.protocolId))
        )
    }

    private fun closeSocketInternal() {
        stopVoiceStreamInternal(sendStopCommand = false)
        closeRaceSocketInternal()
        batteryPollJob?.cancel()
        batteryPollJob = null
        writerJob?.cancel()
        writerJob = null
        readerJob?.cancel()
        readerJob = null
        _headsetSettings.value = _headsetSettings.value.copy(batteryPercent = null)

        while (rawCommandChannel.tryReceive().isSuccess) {
            // drain stale queued commands from dead connection
        }
        while (latestLevelChannel.tryReceive().isSuccess) {
            // drain stale levels
        }
        while (incomingLines.tryReceive().isSuccess) {
            // drain stale incoming lines
        }

        try {
            inputStream?.close()
        } catch (_: IOException) {
        }
        try {
            outputStream?.close()
        } catch (_: IOException) {
        }
        try {
            socket?.close()
        } catch (_: IOException) {
        }
        inputStream = null
        outputStream = null
        socket = null
        connectedDevice = null
    }

    fun release() {
        closeSocketInternal()
        scope.cancel()
    }
}
