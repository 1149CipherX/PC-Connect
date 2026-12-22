package com.pcconnect.android.network

import android.bluetooth.BluetoothSocket
import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.pcconnect.android.data.AndroidPhoneFileStore
import com.pcconnect.android.data.PhoneFileStore
import com.pcconnect.android.data.SavedPhoneFile
import com.pcconnect.android.data.StreamQualityPreset
import com.pcconnect.android.model.PcHost
import com.pcconnect.android.model.TransportKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

sealed interface PairOutcome {
    data class Paired(
        val hostId: String,
        val hostName: String,
        val certSha256: String,
        val authToken: String,
        val mediaPort: Int,
    ) : PairOutcome

    data class Failed(val reason: String) : PairOutcome
}

sealed interface DiagnosticOutcome {
    data class Healthy(val message: String) : DiagnosticOutcome
    data class CertificateChanged(val message: String) : DiagnosticOutcome
    data class Unreachable(val message: String) : DiagnosticOutcome
}

data class SessionCapabilities(
    val screenAllowed: Boolean = true,
    val inputAllowed: Boolean = true,
    val clipboardAllowed: Boolean = true,
    val audioAllowed: Boolean = true,
    val fileTransferAllowed: Boolean = true,
)

data class RemoteFileItem(
    val name: String,
    val sizeBytes: Long,
    val modifiedIso: String,
)

data class FileTransferProgress(
    val fileId: String,
    val fileName: String,
    val receivedBytes: Long,
    val totalBytes: Long,
    val isUpload: Boolean = false,
)

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    AWAITING_HOST_APPROVAL,
    CONNECTED,
    ERROR,
}

data class LiveSessionSnapshot(
    val state: ConnectionState = ConnectionState.DISCONNECTED,
    val hostId: String? = null,
    val hostName: String? = null,
    val statusMessage: String = "Not connected",
    val isBluetoothTransport: Boolean = false,
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
    val fps: Int = 0,
    val latencyMs: Int? = null,
    val capabilities: SessionCapabilities = SessionCapabilities(),
    val isScreenSharePaused: Boolean = false,
    val isAudioStreamingEnabled: Boolean = true,
    val isClipboardSyncEnabled: Boolean = true,
    val isBatterySaverMode: Boolean = false,
    val sharedFolderName: String = "",
    val sharedFiles: List<RemoteFileItem> = emptyList(),
    val activeTransfer: FileTransferProgress? = null,
    val savedFiles: List<SavedPhoneFile> = emptyList(),
    val savedOnPcFiles: List<SavedPhoneFile> = emptyList(),
    val lastFileMessage: String? = null,
)

/**
 * Handles Wi-Fi TLS and Bluetooth RFCOMM pairing, authenticated remote session control,
 * desktop streaming, Win32 input forwarding, clipboard sync, audio playback, and file saving.
 */
class PcConnectClient(
    private val phoneFileStore: PhoneFileStore? = null,
    private val bluetoothConnector: ((String) -> BluetoothSocket)? = null,
    private val onRemoteClipboard: (String) -> Unit,
) {
    private val _sessionState = MutableStateFlow(LiveSessionSnapshot())
    val sessionState: StateFlow<LiveSessionSnapshot> = _sessionState.asStateFlow()

    private val _latestFrame = MutableStateFlow<Bitmap?>(null)
    val latestFrame: StateFlow<Bitmap?> = _latestFrame.asStateFlow()

    private val incomingTransfers = ConcurrentHashMap<String, IncomingFileTransfer>()
    private val controlWriteLock = Any()
    private val mediaWriteLock = Any()
    private var sessionScope: CoroutineScope? = null
    private var controlSocket: SSLSocket? = null
    private var mediaSocket: SSLSocket? = null
    private var bluetoothSocket: BluetoothSocket? = null
    private var isBluetoothSession: Boolean = false
    private var controlOut: OutputStream? = null
    private var audioTrack: AudioTrack? = null
    private var audioSampleRate: Int = 0
    private var audioChannels: Int = 0

    suspend fun pairHost(
        host: PcHost,
        deviceId: String,
        pin: String,
    ): PairOutcome = withContext(Dispatchers.IO) {
        if (host.transport == TransportKind.BLUETOOTH) {
            return@withContext pairBluetoothHost(host, deviceId, pin)
        }

        val observedCert = AtomicReference<String?>(null)
        var socket: SSLSocket? = null
        try {
            val factory = ProtocolCodec.createPinnedSocketFactory(
                expectedSha256 = host.certSha256,
                observedSha256 = observedCert,
            )
            socket = (factory.createSocket() as SSLSocket).apply {
                soTimeout = 65_000
                connect(InetSocketAddress(host.address, host.effectiveControlPort()), 8_000)
                startHandshake()
            }

            val peerSha = observedCert.get()
                ?: return@withContext PairOutcome.Failed("Could not inspect host TLS certificate.")

            val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android Device" }
            val request = JSONObject()
                .put("type", "PAIR_REQUEST")
                .put("deviceId", deviceId)
                .put("deviceName", deviceName)
                .put("pin", pin.trim())

            ProtocolCodec.writeJsonFrame(socket.outputStream, request)

            val response = ProtocolCodec.readJsonFrame(socket.inputStream)
                ?: return@withContext PairOutcome.Failed("Host closed connection during pairing.")

            if (!response.optBoolean("accepted", false)) {
                val reason = response.optString("reason", "Pairing was rejected.")
                return@withContext PairOutcome.Failed(reason)
            }

            val returnedSha = response.optString("certSha256").trim().uppercase()
            if (returnedSha.isBlank() || returnedSha != peerSha) {
                return@withContext PairOutcome.Failed("TLS certificate verification mismatch.")
            }

            val authToken = response.optString("authToken").trim()
            val hostId = response.optString("hostId").trim()
            val hostName = response.optString("hostName").trim().ifBlank { host.name }
            val mediaPort = response.optInt("mediaPort", host.mediaPort)
            if (authToken.isBlank() || hostId.isBlank()) {
                return@withContext PairOutcome.Failed("Host returned incomplete pairing credentials.")
            }

            PairOutcome.Paired(
                hostId = hostId,
                hostName = hostName,
                certSha256 = returnedSha,
                authToken = authToken,
                mediaPort = mediaPort,
            )
        } catch (ex: Exception) {
            PairOutcome.Failed(formatNetworkError(ex, host))
        } finally {
            try { socket?.close() } catch (_: Exception) { }
        }
    }

    private fun pairBluetoothHost(host: PcHost, deviceId: String, pin: String): PairOutcome {
        val btAddr = host.bluetoothAddress
            ?: return PairOutcome.Failed("Missing Bluetooth address for ${host.name}.")
        val connector = bluetoothConnector
            ?: return PairOutcome.Failed("Bluetooth transport is unavailable.")
        var btSocket: BluetoothSocket? = null
        return try {
            btSocket = connector(btAddr)
            val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android Device" }
            val request = JSONObject()
                .put("type", "PAIR_REQUEST")
                .put("deviceId", deviceId)
                .put("deviceName", deviceName)
                .put("pin", pin.trim())
            ProtocolCodec.writeTaggedControlFrame(btSocket.outputStream, request)

            val packet = ProtocolCodec.readMediaFrame(btSocket.inputStream)
            val response = (packet as? ProtocolCodec.MediaPacket.ControlJson)?.json
                ?: return PairOutcome.Failed("PC closed Bluetooth connection during pairing.")

            if (!response.optBoolean("accepted", false)) {
                return PairOutcome.Failed(response.optString("reason", "Pairing was rejected."))
            }

            val authToken = response.optString("authToken").trim()
            val hostId = response.optString("hostId").trim()
            val hostName = response.optString("hostName").trim().ifBlank { host.name }
            val certSha256 = response.optString("certSha256").trim().uppercase()
            val mediaPort = response.optInt("mediaPort", host.mediaPort)
            if (authToken.isBlank() || hostId.isBlank()) {
                return PairOutcome.Failed("PC returned incomplete pairing credentials.")
            }

            PairOutcome.Paired(hostId, hostName, certSha256, authToken, mediaPort)
        } catch (ex: Exception) {
            PairOutcome.Failed(
                "Bluetooth pairing failed: ${ex.message ?: "confirm Windows Host is Online and paired in Windows Bluetooth settings."}",
            )
        } finally {
            try { btSocket?.close() } catch (_: Exception) { }
        }
    }

    suspend fun runConnectionDiagnostic(host: PcHost): DiagnosticOutcome = withContext(Dispatchers.IO) {
        if (host.transport == TransportKind.BLUETOOTH) {
            val btAddr = host.bluetoothAddress
                ?: return@withContext DiagnosticOutcome.Unreachable("Missing Bluetooth address.")
            val connector = bluetoothConnector
                ?: return@withContext DiagnosticOutcome.Unreachable("Bluetooth transport unavailable.")
            var bt: BluetoothSocket? = null
            return@withContext try {
                bt = connector(btAddr)
                DiagnosticOutcome.Healthy(
                    "Bluetooth RFCOMM service on ${host.name} ($btAddr) is reachable and ready.",
                )
            } catch (ex: Exception) {
                DiagnosticOutcome.Unreachable(
                    "Bluetooth RFCOMM unreachable on ${host.name}: ${ex.message ?: "make sure Windows Host is Online and Bluetooth is enabled on both devices."}",
                )
            } finally {
                try { bt?.close() } catch (_: Exception) { }
            }
        }

        val observedCert = AtomicReference<String?>(null)
        var socket: SSLSocket? = null
        try {
            val factory = ProtocolCodec.createPinnedSocketFactory(
                expectedSha256 = null,
                observedSha256 = observedCert,
            )
            socket = (factory.createSocket() as SSLSocket).apply {
                soTimeout = 5_000
                connect(InetSocketAddress(host.address, host.effectiveControlPort()), 5_000)
                startHandshake()
            }
            val actual = observedCert.get()
            val expected = host.certSha256?.trim()?.uppercase()
            when {
                expected == null -> DiagnosticOutcome.Healthy(
                    "Reachable on ${host.address}:${host.effectiveControlPort()} (unpaired — ready to pair with 6-digit PIN).",
                )
                actual != expected -> {
                    val shortActual = actual?.take(16)?.chunked(2)?.joinToString(":") ?: "unknown"
                    DiagnosticOutcome.CertificateChanged(
                        "Reached ${host.address}, but its TLS certificate changed ($shortActual). Tap Re-pair to trust the updated PC identity.",
                    )
                }
                else -> DiagnosticOutcome.Healthy(
                    "Reachable on ${host.address}:${host.effectiveControlPort()} and pinned TLS identity matches.",
                )
            }
        } catch (ex: Exception) {
            DiagnosticOutcome.Unreachable(formatNetworkError(ex, host))
        } finally {
            try { socket?.close() } catch (_: Exception) { }
        }
    }

    private fun formatNetworkError(ex: Exception, host: PcHost): String {
        val msg = ex.message.orEmpty()
        return when {
            host.transport == TransportKind.BLUETOOTH ->
                "Bluetooth connection failed for ${host.name}: ${ex.message ?: "confirm Windows Host is Online and Bluetooth is paired."}"
            ex is CertificateException || msg.contains("fingerprint mismatch", ignoreCase = true) ->
                "Host TLS certificate changed or does not match. Re-pair with the 6-digit PIN."
            ex is ConnectException || msg.contains("ECONNREFUSED", ignoreCase = true) ->
                "Connection refused by ${host.address}:${host.effectiveControlPort()}. Click Start host on Windows or allow TCP ${host.effectiveControlPort()} in Windows Firewall."
            ex is SocketTimeoutException || msg.contains("timed out", ignoreCase = true) ->
                "Timed out reaching ${host.address}. Confirm both devices are on the same Wi-Fi and Scan LAN if the PC's IP changed."
            ex is SSLException ->
                "TLS handshake failed with ${host.address}: ${ex.message ?: "check host status"}."
            else -> ex.message ?: "Unable to connect to ${host.address}."
        }
    }

    fun connect(
        host: PcHost,
        deviceId: String,
        qualityPreset: StreamQualityPreset = StreamQualityPreset.BALANCED,
    ) {
        if (!host.isPaired) {
            _sessionState.value = _sessionState.value.copy(
                state = ConnectionState.ERROR,
                hostId = host.id,
                hostName = host.name,
                statusMessage = "Pair with ${host.name} first using the 6-digit PIN.",
            )
            return
        }

        if (host.transport == TransportKind.BLUETOOTH) {
            connectBluetooth(host, deviceId, qualityPreset)
            return
        }

        val certSha = host.certSha256!!
        val authToken = host.authToken!!
        val initialScreenPaused = _sessionState.value.isScreenSharePaused
        val initialAudioEnabled = _sessionState.value.isAudioStreamingEnabled
        val initialClipboardEnabled = _sessionState.value.isClipboardSyncEnabled
        val initialBatterySaver = _sessionState.value.isBatterySaverMode

        disconnectInternal(
            newState = ConnectionState.CONNECTING,
            message = "Connecting to ${host.name}…",
            host = host,
        )

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        sessionScope = scope

        scope.launch {
            try {
                val factory = ProtocolCodec.createPinnedSocketFactory(expectedSha256 = certSha)
                val ctrl = (factory.createSocket() as SSLSocket).apply {
                    soTimeout = 70_000
                    connect(InetSocketAddress(host.address, host.effectiveControlPort()), 8_000)
                    startHandshake()
                }
                isBluetoothSession = false
                controlSocket = ctrl
                controlOut = ctrl.outputStream

                _sessionState.value = _sessionState.value.copy(
                    state = ConnectionState.AWAITING_HOST_APPROVAL,
                    statusMessage = "Authorizing with ${host.name}…",
                )

                val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android Device" }
                val req = JSONObject()
                    .put("type", "SESSION_REQUEST")
                    .put("deviceId", deviceId)
                    .put("deviceName", deviceName)
                    .put("authToken", authToken)
                sendControl(req)

                val resp = ProtocolCodec.readJsonFrame(ctrl.inputStream)
                    ?: throw IllegalStateException("Host closed the control connection.")

                if (!resp.optBoolean("accepted", false)) {
                    val reason = resp.optString("reason", "Session declined by host.")
                    disconnectInternal(ConnectionState.ERROR, reason, host)
                    return@launch
                }

                val sessionId = resp.optString("sessionId")
                val mediaToken = resp.optString("mediaToken")
                val mediaPort = resp.optInt("mediaPort", host.mediaPort)
                val caps = SessionCapabilities(
                    screenAllowed = resp.optBoolean("screenAllowed", true),
                    inputAllowed = resp.optBoolean("inputAllowed", true),
                    clipboardAllowed = resp.optBoolean("clipboardAllowed", true),
                    audioAllowed = resp.optBoolean("audioAllowed", true),
                    fileTransferAllowed = resp.optBoolean("fileTransferAllowed", true),
                )

                ctrl.soTimeout = 0

                val media = (factory.createSocket() as SSLSocket).apply {
                    connect(InetSocketAddress(host.address, mediaPort), 8_000)
                    startHandshake()
                }
                mediaSocket = media

                val mediaAuth = JSONObject()
                    .put("type", "MEDIA_AUTH")
                    .put("sessionId", sessionId)
                    .put("mediaToken", mediaToken)
                ProtocolCodec.writeJsonFrame(media.outputStream, mediaAuth)

                _sessionState.value = _sessionState.value.copy(
                    state = ConnectionState.CONNECTED,
                    hostId = host.id,
                    hostName = host.name,
                    isBluetoothTransport = false,
                    statusMessage = "Connected to ${host.name}",
                    capabilities = caps,
                    isScreenSharePaused = initialScreenPaused,
                    isAudioStreamingEnabled = initialAudioEnabled,
                    isClipboardSyncEnabled = initialClipboardEnabled,
                    isBatterySaverMode = initialBatterySaver,
                )

                sendPowerAndStreamPrefs(qualityPreset)
                requestSharedFiles()

                val controlReader: Job = launch { readControlLoop(ctrl, host) }
                val mediaReader: Job = launch { readMediaLoop(media) }
                val heartbeat: Job = launch { heartbeatLoop() }
                controlReader.join()
                heartbeat.cancel()
                mediaReader.cancel()
            } catch (ex: Exception) {
                if (scope.isActive) {
                    disconnectInternal(
                        ConnectionState.ERROR,
                        formatNetworkError(ex, host),
                        host,
                    )
                }
            }
        }
    }

    private fun connectBluetooth(host: PcHost, deviceId: String, qualityPreset: StreamQualityPreset) {
        val btAddr = host.bluetoothAddress!!
        val authToken = host.authToken!!
        val connector = bluetoothConnector
        if (connector == null) {
            _sessionState.value = _sessionState.value.copy(
                state = ConnectionState.ERROR,
                hostId = host.id,
                hostName = host.name,
                statusMessage = "Bluetooth transport is unavailable on this device.",
            )
            return
        }

        disconnectInternal(
            newState = ConnectionState.CONNECTING,
            message = "Connecting via Bluetooth to ${host.name}…",
            host = host,
        )

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        sessionScope = scope

        scope.launch {
            try {
                val bt = connector(btAddr)
                isBluetoothSession = true
                bluetoothSocket = bt
                controlOut = bt.outputStream

                _sessionState.value = _sessionState.value.copy(
                    state = ConnectionState.AWAITING_HOST_APPROVAL,
                    isBluetoothTransport = true,
                    statusMessage = "Authorizing via Bluetooth with ${host.name}…",
                )

                val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android Device" }
                val req = JSONObject()
                    .put("type", "SESSION_REQUEST")
                    .put("deviceId", deviceId)
                    .put("deviceName", deviceName)
                    .put("authToken", authToken)
                sendControl(req)

                val respPacket = ProtocolCodec.readMediaFrame(bt.inputStream)
                val resp = (respPacket as? ProtocolCodec.MediaPacket.ControlJson)?.json
                    ?: throw IllegalStateException("Host closed the Bluetooth connection.")

                if (!resp.optBoolean("accepted", false)) {
                    val reason = resp.optString("reason", "Session declined by host.")
                    disconnectInternal(ConnectionState.ERROR, reason, host)
                    return@launch
                }

                val caps = SessionCapabilities(
                    screenAllowed = resp.optBoolean("screenAllowed", true),
                    inputAllowed = resp.optBoolean("inputAllowed", true),
                    clipboardAllowed = resp.optBoolean("clipboardAllowed", true),
                    audioAllowed = false,
                    fileTransferAllowed = resp.optBoolean("fileTransferAllowed", true),
                )

                // Default to Control-Only ("Don't screen-share") over Bluetooth for crisp responsiveness.
                _sessionState.value = _sessionState.value.copy(
                    state = ConnectionState.CONNECTED,
                    hostId = host.id,
                    hostName = host.name,
                    isBluetoothTransport = true,
                    statusMessage = "Bluetooth connected to ${host.name}",
                    capabilities = caps,
                    isScreenSharePaused = true,
                    isAudioStreamingEnabled = false,
                    isClipboardSyncEnabled = true,
                )

                sendPowerAndStreamPrefs(qualityPreset)
                requestSharedFiles()

                val btReader: Job = launch { readBluetoothLoop(bt, host) }
                val heartbeat: Job = launch { heartbeatLoop() }
                btReader.join()
                heartbeat.cancel()
            } catch (ex: Exception) {
                if (scope.isActive) {
                    disconnectInternal(
                        ConnectionState.ERROR,
                        formatNetworkError(ex, host),
                        host,
                    )
                }
            }
        }
    }

    fun disconnect() {
        val out = controlOut
        val btMode = isBluetoothSession
        val ctrl = controlSocket
        val media = mediaSocket
        val bt = bluetoothSocket
        val oldScope = sessionScope
        sessionScope = null
        controlSocket = null
        mediaSocket = null
        bluetoothSocket = null
        isBluetoothSession = false
        controlOut = null

        CoroutineScope(Dispatchers.IO).launch {
            if (out != null) {
                try {
                    synchronized(controlWriteLock) {
                        val payload = JSONObject().apply { put("type", "DISCONNECT") }
                        if (btMode) {
                            ProtocolCodec.writeTaggedControlFrame(out, payload)
                        } else {
                            ProtocolCodec.writeJsonFrame(out, payload)
                        }
                    }
                } catch (_: Exception) {
                }
            }
            try { ctrl?.close() } catch (_: Exception) { }
            try { media?.close() } catch (_: Exception) { }
            try { bt?.close() } catch (_: Exception) { }
            oldScope?.cancel()
        }
        disconnectInternal(ConnectionState.DISCONNECTED, "Disconnected", null)
    }

    fun setScreenSharePaused(paused: Boolean, qualityPreset: StreamQualityPreset) {
        _sessionState.value = _sessionState.value.copy(
            isScreenSharePaused = paused,
            fps = if (paused) 0 else _sessionState.value.fps,
        )
        if (paused) {
            _latestFrame.value = null
        }
        sendPowerAndStreamPrefs(qualityPreset)
    }

    fun setAudioStreamingEnabled(enabled: Boolean, qualityPreset: StreamQualityPreset) {
        val effectiveAudio = if (_sessionState.value.isBluetoothTransport) false else enabled
        _sessionState.value = _sessionState.value.copy(isAudioStreamingEnabled = effectiveAudio)
        if (!effectiveAudio) {
            releaseAudioTrack()
        }
        sendPowerAndStreamPrefs(qualityPreset)
    }

    fun setClipboardSyncEnabled(enabled: Boolean, qualityPreset: StreamQualityPreset) {
        _sessionState.value = _sessionState.value.copy(isClipboardSyncEnabled = enabled)
        sendPowerAndStreamPrefs(qualityPreset)
    }

    fun setBatterySaverMode(enabled: Boolean, qualityPreset: StreamQualityPreset) {
        _sessionState.value = _sessionState.value.copy(
            isBatterySaverMode = enabled,
            isAudioStreamingEnabled = if (enabled || _sessionState.value.isBluetoothTransport) {
                false
            } else {
                _sessionState.value.isAudioStreamingEnabled
            },
        )
        if (enabled) {
            releaseAudioTrack()
        }
        sendPowerAndStreamPrefs(qualityPreset)
    }

    fun sendPowerAndStreamPrefs(preset: StreamQualityPreset) {
        val snap = _sessionState.value
        if (snap.state != ConnectionState.CONNECTED) return
        val effective = if (snap.isBatterySaverMode) StreamQualityPreset.BATTERY_SAVER else preset
        val json = JSONObject().apply {
            put("type", "STREAM_PREFS")
            put("maxWidth", if (snap.isBluetoothTransport) 800 else effective.maxWidth)
            put("jpegQuality", if (snap.isBluetoothTransport) 42 else effective.jpegQuality)
            put("targetFps", if (snap.isBluetoothTransport) 4 else effective.targetFps)
            put("screenEnabled", !snap.isScreenSharePaused)
            put("audioEnabled", !snap.isBluetoothTransport && snap.isAudioStreamingEnabled)
            put("clipboardEnabled", snap.isClipboardSyncEnabled)
        }
        postControl(json)
    }

    fun requestSharedFiles() {
        if (_sessionState.value.state != ConnectionState.CONNECTED) return
        postControl(JSONObject().apply { put("type", "FILE_LIST_REQUEST") })
    }

    fun pullSharedFile(fileName: String) {
        if (fileName.isBlank() || _sessionState.value.state != ConnectionState.CONNECTED) return
        _sessionState.value = _sessionState.value.copy(lastFileMessage = "Requesting $fileName…")
        postControl(
            JSONObject().apply {
                put("type", "FILE_PULL_REQUEST")
                put("fileName", fileName)
            },
        )
    }

    fun pushFileToPc(uri: Uri, contentResolver: ContentResolver) {
        val snap = _sessionState.value
        if (snap.state != ConnectionState.CONNECTED) {
            _sessionState.value = snap.copy(lastFileMessage = "Connect to your Windows PC first.")
            return
        }
        if (!snap.capabilities.fileTransferAllowed) {
            _sessionState.value = snap.copy(lastFileMessage = "File transfer is disabled on Windows Host.")
            return
        }
        if (snap.activeTransfer != null) {
            _sessionState.value = snap.copy(lastFileMessage = "Wait for the current file transfer to finish.")
            return
        }

        sessionScope?.launch(Dispatchers.IO) {
            val (displayName, resolvedSize) = queryUriMetadata(contentResolver, uri)
            val fileId = UUID.randomUUID().toString().replace("-", "")
            try {
                val inputStream = contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Could not open selected file.")

                inputStream.use { input ->
                    val maxBytes = 150L * 1024L * 1024L
                    if (resolvedSize > maxBytes) {
                        throw IllegalStateException("File exceeds 150 MB transfer limit.")
                    }

                    // If ContentResolver didn't provide exact size, spool to temp file to determine exact size cleanly.
                    val workingFile = if (resolvedSize <= 0L) {
                        val tmp = File.createTempFile("pcc_up_", ".part")
                        tmp.outputStream().use { out -> input.copyTo(out) }
                        tmp
                    } else {
                        null
                    }

                    try {
                        val totalBytes = workingFile?.length() ?: resolvedSize
                        if (totalBytes <= 0L || totalBytes > maxBytes) {
                            throw IllegalStateException("File must be between 1 byte and 150 MB.")
                        }

                        _sessionState.value = _sessionState.value.copy(
                            activeTransfer = FileTransferProgress(
                                fileId = fileId,
                                fileName = displayName,
                                receivedBytes = 0L,
                                totalBytes = totalBytes,
                                isUpload = true,
                            ),
                            lastFileMessage = "Sending $displayName to PC…",
                        )

                        sendControl(
                            JSONObject()
                                .put("type", "FILE_PUSH_OFFER")
                                .put("fileId", fileId)
                                .put("fileName", displayName)
                                .put("fileSize", totalBytes),
                        )

                        val mediaStream = if (isBluetoothSession) bluetoothSocket?.outputStream else mediaSocket?.outputStream
                        val writeGuard = if (isBluetoothSession) controlWriteLock else mediaWriteLock
                        if (mediaStream == null) {
                            throw IllegalStateException("Media connection is unavailable.")
                        }

                        val digest = MessageDigest.getInstance("SHA-256")
                        val buffer = ByteArray(64 * 1024)
                        var sentBytes = 0L

                        val sourceStream = workingFile?.inputStream() ?: input
                        sourceStream.use { src ->
                            while (sessionScope?.isActive == true && _sessionState.value.state == ConnectionState.CONNECTED) {
                                val read = src.read(buffer)
                                if (read <= 0) break
                                digest.update(buffer, 0, read)
                                val chunkPayload = ProtocolCodec.buildFileChunkPayload(fileId, sentBytes, buffer, read)
                                synchronized(writeGuard) {
                                    ProtocolCodec.writeTaggedBinaryFrame(
                                        mediaStream,
                                        ProtocolCodec.FRAME_FILE_CHUNK,
                                        chunkPayload,
                                    )
                                }
                                sentBytes += read
                                _sessionState.value = _sessionState.value.copy(
                                    activeTransfer = FileTransferProgress(
                                        fileId = fileId,
                                        fileName = displayName,
                                        receivedBytes = sentBytes,
                                        totalBytes = totalBytes,
                                        isUpload = true,
                                    ),
                                )
                            }
                        }

                        val shaHex = digest.digest().joinToString("") { "%02X".format(it) }
                        val donePayload = ProtocolCodec.buildFileCompletePayload(fileId, shaHex)
                        synchronized(writeGuard) {
                            ProtocolCodec.writeTaggedBinaryFrame(
                                mediaStream,
                                ProtocolCodec.FRAME_FILE_COMPLETE,
                                donePayload,
                            )
                        }

                        _sessionState.value = _sessionState.value.copy(
                            lastFileMessage = "Verifying $displayName on Windows PC…",
                        )
                    } finally {
                        workingFile?.delete()
                    }
                }
            } catch (ex: Exception) {
                _sessionState.value = _sessionState.value.copy(
                    activeTransfer = null,
                    lastFileMessage = "Could not send $displayName: ${ex.message}",
                )
            }
        }
    }

    private fun queryUriMetadata(contentResolver: ContentResolver, uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "phone_file"
        var size = -1L
        runCatching {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0) {
                        cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        }
        return AndroidPhoneFileStore.sanitizeFileName(name) to size
    }

    fun clearFileMessage() {
        _sessionState.value = _sessionState.value.copy(lastFileMessage = null)
    }

    fun sendMouse(action: String, nx: Double? = null, ny: Double? = null, button: Int = 0, delta: Int = 0) {
        if (!_sessionState.value.capabilities.inputAllowed) return
        val json = JSONObject()
            .put("type", "MOUSE_EVENT")
            .put("action", action)
            .put("button", button)
        if (nx != null && ny != null) {
            json.put("x", nx.coerceIn(0.0, 1.0))
            json.put("y", ny.coerceIn(0.0, 1.0))
        }
        if (delta != 0) {
            json.put("delta", delta)
        }
        postControl(json)
    }

    fun sendKey(keyCode: Int, shift: Boolean = false, ctrl: Boolean = false, alt: Boolean = false, meta: Boolean = false) {
        if (!_sessionState.value.capabilities.inputAllowed) return
        val json = JSONObject()
            .put("type", "KEY_EVENT")
            .put("action", "press")
            .put("keyCode", keyCode)
            .put("shift", shift)
            .put("ctrl", ctrl)
            .put("alt", alt)
            .put("meta", meta)
        postControl(json)
    }

    fun sendUnicodeText(text: String) {
        if (!_sessionState.value.capabilities.inputAllowed || text.isEmpty()) return
        val json = JSONObject()
            .put("type", "KEY_EVENT")
            .put("text", text)
        postControl(json)
    }

    fun sendClipboard(text: String) {
        val snap = _sessionState.value
        if (!snap.capabilities.clipboardAllowed || !snap.isClipboardSyncEnabled || text.isEmpty()) return
        val json = JSONObject()
            .put("type", "CLIPBOARD_SET")
            .put("clipboardText", text)
        postControl(json)
    }

    private fun postControl(json: JSONObject) {
        if (_sessionState.value.state != ConnectionState.CONNECTED) return
        sessionScope?.launch(Dispatchers.IO) {
            try {
                sendControl(json)
            } catch (_: Exception) {
            }
        }
    }

    private fun sendControl(json: JSONObject) {
        val out = controlOut ?: return
        synchronized(controlWriteLock) {
            if (isBluetoothSession) {
                ProtocolCodec.writeTaggedControlFrame(out, json)
            } else {
                ProtocolCodec.writeJsonFrame(out, json)
            }
        }
    }

    private suspend fun heartbeatLoop() {
        while (sessionScope?.isActive == true && _sessionState.value.state == ConnectionState.CONNECTED) {
            try {
                sendControl(
                    JSONObject()
                        .put("type", "PING")
                        .put("timestamp", System.currentTimeMillis()),
                )
            } catch (_: Exception) {
                break
            }
            val interval = if (_sessionState.value.isBatterySaverMode ||
                _sessionState.value.isScreenSharePaused ||
                _sessionState.value.isBluetoothTransport
            ) {
                8_000L
            } else {
                3_000L
            }
            delay(interval)
        }
    }

    private fun readControlLoop(ctrl: SSLSocket, host: PcHost) {
        try {
            while (sessionScope?.isActive == true) {
                val msg = ProtocolCodec.readJsonFrame(ctrl.inputStream) ?: break
                if (!handleControlMessage(msg, host)) return
            }
        } catch (_: Exception) {
        }
        if (_sessionState.value.state == ConnectionState.CONNECTED) {
            disconnectInternal(ConnectionState.DISCONNECTED, "Disconnected from ${host.name}", host)
        }
    }

    private fun readMediaLoop(media: SSLSocket) {
        val stats = FpsTracker()
        try {
            while (sessionScope?.isActive == true) {
                val packet = ProtocolCodec.readMediaFrame(media.inputStream) ?: break
                handleMediaPacket(packet, stats)
            }
        } catch (_: Exception) {
        }
    }

    private fun readBluetoothLoop(bt: BluetoothSocket, host: PcHost) {
        val stats = FpsTracker()
        try {
            while (sessionScope?.isActive == true) {
                val packet = ProtocolCodec.readMediaFrame(bt.inputStream) ?: break
                if (packet is ProtocolCodec.MediaPacket.ControlJson) {
                    if (!handleControlMessage(packet.json, host)) return
                } else {
                    handleMediaPacket(packet, stats)
                }
            }
        } catch (_: Exception) {
        }
        if (_sessionState.value.state == ConnectionState.CONNECTED) {
            disconnectInternal(ConnectionState.DISCONNECTED, "Bluetooth disconnected from ${host.name}", host)
        }
    }

    private fun handleControlMessage(msg: JSONObject, host: PcHost): Boolean {
        when (msg.optString("type")) {
            "CAPABILITIES_UPDATE" -> {
                _sessionState.value = _sessionState.value.copy(
                    capabilities = SessionCapabilities(
                        screenAllowed = msg.optBoolean("screenAllowed", true),
                        inputAllowed = msg.optBoolean("inputAllowed", true),
                        clipboardAllowed = msg.optBoolean("clipboardAllowed", true),
                        audioAllowed = msg.optBoolean("audioAllowed", true),
                        fileTransferAllowed = msg.optBoolean("fileTransferAllowed", true),
                    ),
                )
            }
            "CLIPBOARD_SET" -> {
                val text = msg.optString("clipboardText")
                if (text.isNotEmpty() &&
                    _sessionState.value.capabilities.clipboardAllowed &&
                    _sessionState.value.isClipboardSyncEnabled
                ) {
                    onRemoteClipboard(text)
                }
            }
            "PONG" -> {
                val sentAt = msg.optLong("timestamp", 0L)
                if (sentAt > 0L) {
                    val rtt = (System.currentTimeMillis() - sentAt).coerceIn(1L, 9999L).toInt()
                    _sessionState.value = _sessionState.value.copy(latencyMs = rtt)
                }
            }
            "FILE_LIST_RESPONSE" -> {
                val folderName = msg.optString("folderName", "")
                val arr = msg.optJSONArray("files")
                val list = buildList {
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val name = obj.optString("name").takeIf(String::isNotBlank) ?: continue
                            add(
                                RemoteFileItem(
                                    name = name,
                                    sizeBytes = obj.optLong("sizeBytes", 0L),
                                    modifiedIso = obj.optString("modifiedIso", ""),
                                ),
                            )
                        }
                    }
                }
                _sessionState.value = _sessionState.value.copy(
                    sharedFolderName = folderName,
                    sharedFiles = list,
                )
            }
            "FILE_OFFER" -> {
                val store = phoneFileStore ?: return true
                val fileId = msg.optString("fileId").takeIf(String::isNotBlank) ?: return true
                val fileName = msg.optString("fileName").takeIf(String::isNotBlank) ?: return true
                val fileSize = msg.optLong("fileSize", 0L)
                val temp = store.tempCacheFile(fileId)
                if (temp.exists()) temp.delete()
                incomingTransfers[fileId] = IncomingFileTransfer(
                    fileId = fileId,
                    fileName = fileName,
                    totalBytes = fileSize,
                    tempFile = temp,
                    stream = FileOutputStream(temp),
                )
                _sessionState.value = _sessionState.value.copy(
                    activeTransfer = FileTransferProgress(fileId, fileName, 0L, fileSize),
                    lastFileMessage = "Downloading $fileName…",
                )
            }
            "FILE_PUSH_COMPLETE_ACK" -> {
                val savedName = msg.optString("fileName").ifBlank { "file" }
                val folderName = msg.optString("folderName").ifBlank { "Received from Phone" }
                val currentTransfer = _sessionState.value.activeTransfer
                val totalSize = currentTransfer?.totalBytes ?: 0L
                val savedEntry = SavedPhoneFile(
                    name = savedName,
                    sizeBytes = totalSize,
                    locationLabel = "PC / $folderName",
                )
                _sessionState.value = _sessionState.value.copy(
                    activeTransfer = null,
                    savedOnPcFiles = listOf(savedEntry) + _sessionState.value.savedOnPcFiles.take(19),
                    lastFileMessage = "Saved on PC: $savedName ($folderName)",
                )
            }
            "FILE_ERROR" -> {
                val reason = msg.optString("reason", "File transfer failed.")
                _sessionState.value = _sessionState.value.copy(
                    activeTransfer = null,
                    lastFileMessage = reason,
                )
            }
            "DISCONNECT" -> {
                val reason = msg.optString("reason", "Session ended by Windows host.")
                disconnectInternal(ConnectionState.DISCONNECTED, reason, host)
                return false
            }
        }
        return true
    }

    private fun handleMediaPacket(packet: ProtocolCodec.MediaPacket, stats: FpsTracker) {
        when (packet) {
            is ProtocolCodec.MediaPacket.ScreenFrame -> {
                if (_sessionState.value.isScreenSharePaused) return
                val bmp = BitmapFactory.decodeByteArray(packet.jpegBytes, 0, packet.jpegBytes.size)
                if (bmp != null) {
                    _latestFrame.value = bmp
                    val nextFps = stats.recordFrame(_sessionState.value.fps)
                    if (_sessionState.value.frameWidth != packet.width ||
                        _sessionState.value.frameHeight != packet.height ||
                        _sessionState.value.fps != nextFps
                    ) {
                        _sessionState.value = _sessionState.value.copy(
                            frameWidth = packet.width,
                            frameHeight = packet.height,
                            fps = nextFps,
                        )
                    }
                }
            }
            is ProtocolCodec.MediaPacket.AudioChunk -> {
                if (!_sessionState.value.isBluetoothTransport &&
                    _sessionState.value.isAudioStreamingEnabled &&
                    _sessionState.value.capabilities.audioAllowed
                ) {
                    playAudioChunk(packet)
                }
            }
            is ProtocolCodec.MediaPacket.FileChunk -> {
                val transfer = incomingTransfers[packet.fileId] ?: return
                transfer.stream.write(packet.data)
                transfer.receivedBytes += packet.data.size
                _sessionState.value = _sessionState.value.copy(
                    activeTransfer = FileTransferProgress(
                        fileId = transfer.fileId,
                        fileName = transfer.fileName,
                        receivedBytes = transfer.receivedBytes,
                        totalBytes = transfer.totalBytes,
                    ),
                )
            }
            is ProtocolCodec.MediaPacket.FileComplete -> {
                val transfer = incomingTransfers.remove(packet.fileId) ?: return
                try {
                    transfer.stream.flush()
                    transfer.stream.close()
                    val actualSha = AndroidPhoneFileStore.sha256Hex(transfer.tempFile)
                    if (actualSha != packet.sha256Hex) {
                        transfer.tempFile.delete()
                        _sessionState.value = _sessionState.value.copy(
                            activeTransfer = null,
                            lastFileMessage = "Checksum mismatch while saving ${transfer.fileName}.",
                        )
                    } else {
                        val saved = phoneFileStore?.commitToDownloads(transfer.tempFile, transfer.fileName)
                        val updatedList = if (saved != null) {
                            listOf(saved) + _sessionState.value.savedFiles.take(19)
                        } else {
                            _sessionState.value.savedFiles
                        }
                        _sessionState.value = _sessionState.value.copy(
                            activeTransfer = null,
                            savedFiles = updatedList,
                            lastFileMessage = saved?.let {
                                "Saved ${it.name} to ${it.locationLabel}"
                            } ?: "File received.",
                        )
                    }
                } catch (ex: Exception) {
                    try { transfer.stream.close() } catch (_: Exception) { }
                    transfer.tempFile.delete()
                    _sessionState.value = _sessionState.value.copy(
                        activeTransfer = null,
                        lastFileMessage = "Could not save ${transfer.fileName}: ${ex.message}",
                    )
                }
            }
            is ProtocolCodec.MediaPacket.ControlJson -> Unit
        }
    }

    private fun playAudioChunk(chunk: ProtocolCodec.MediaPacket.AudioChunk) {
        if (chunk.sampleRate <= 0 || chunk.channels <= 0 || chunk.pcmBytes.isEmpty()) return
        val channelMask = if (chunk.channels == 1) {
            AudioFormat.CHANNEL_OUT_MONO
        } else {
            AudioFormat.CHANNEL_OUT_STEREO
        }

        if (audioTrack == null || audioSampleRate != chunk.sampleRate || audioChannels != chunk.channels) {
            releaseAudioTrack()
            val minBuf = AudioTrack.getMinBufferSize(
                chunk.sampleRate,
                channelMask,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(chunk.pcmBytes.size * 2)

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(chunk.sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(channelMask)
                        .build(),
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track.play()
            audioTrack = track
            audioSampleRate = chunk.sampleRate
            audioChannels = chunk.channels
        }

        audioTrack?.write(chunk.pcmBytes, 0, chunk.pcmBytes.size)
    }

    private fun releaseAudioTrack() {
        try {
            audioTrack?.stop()
        } catch (_: Exception) {
        }
        try {
            audioTrack?.release()
        } catch (_: Exception) {
        }
        audioTrack = null
        audioSampleRate = 0
        audioChannels = 0
    }

    private fun disconnectInternal(newState: ConnectionState, message: String, host: PcHost?) {
        sessionScope?.cancel()
        sessionScope = null
        try { controlSocket?.close() } catch (_: Exception) { }
        try { mediaSocket?.close() } catch (_: Exception) { }
        try { bluetoothSocket?.close() } catch (_: Exception) { }
        controlSocket = null
        mediaSocket = null
        bluetoothSocket = null
        isBluetoothSession = false
        controlOut = null
        releaseAudioTrack()
        incomingTransfers.values.forEach { t ->
            try { t.stream.close() } catch (_: Exception) { }
            t.tempFile.delete()
        }
        incomingTransfers.clear()
        _latestFrame.value = null

        val prev = _sessionState.value
        _sessionState.value = LiveSessionSnapshot(
            state = newState,
            hostId = host?.id,
            hostName = host?.name,
            statusMessage = message,
            isBluetoothTransport = host?.transport == TransportKind.BLUETOOTH,
            isScreenSharePaused = prev.isScreenSharePaused,
            isAudioStreamingEnabled = if (host?.transport == TransportKind.BLUETOOTH) false else prev.isAudioStreamingEnabled,
            isClipboardSyncEnabled = prev.isClipboardSyncEnabled,
            isBatterySaverMode = prev.isBatterySaverMode,
            savedFiles = prev.savedFiles,
            savedOnPcFiles = prev.savedOnPcFiles,
        )
    }

    private class FpsTracker {
        private var windowStart = System.currentTimeMillis()
        private var frames = 0

        fun recordFrame(currentFps: Int): Int {
            frames++
            val now = System.currentTimeMillis()
            val elapsed = now - windowStart
            return if (elapsed >= 1000L) {
                val computed = ((frames * 1000L) / elapsed).toInt()
                frames = 0
                windowStart = now
                computed
            } else {
                currentFps
            }
        }
    }

    private class IncomingFileTransfer(
        val fileId: String,
        val fileName: String,
        val totalBytes: Long,
        val tempFile: File,
        val stream: FileOutputStream,
        var receivedBytes: Long = 0L,
    )
}
