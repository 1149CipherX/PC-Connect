package com.pcconnect.android.phonehost

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.KeyEvent
import com.pcconnect.android.data.AndroidPhoneFileStore
import com.pcconnect.android.network.ProtocolCodec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

data class VerifiedWindowsViewer(
    val viewerId: String,
    val viewerName: String,
    val remoteAddress: String,
    val verifiedAtMs: Long,
    val lastConnectedMs: Long,
)

data class PendingPhoneViewerRequest(
    val requestId: String,
    val viewerName: String,
    val remoteAddress: String,
    val previouslyVerified: Boolean = false,
)

data class PhoneHostSnapshot(
    val phoneId: String = "",
    val isHosting: Boolean = false,
    val isScreenCasting: Boolean = false,
    val isViewerConnected: Boolean = false,
    val activeViewerId: String? = null,
    val viewerName: String? = null,
    val activeViewerVerified: Boolean = false,
    val pin: String = "000000",
    val localIp: String = "Unavailable",
    val port: Int = PhoneHostEngine.PORT_TCP,
    val fps: Int = 0,
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
    val maxWidth: Int = 720,
    val jpegQuality: Int = 62,
    val targetFps: Int = 12,
    val isVideoPausedByViewer: Boolean = false,
    val audioStreamingEnabled: Boolean = false,
    val sharedFilesCount: Int = 0,
    val lastFileMessage: String? = null,
    val autoApproveVerifiedViewers: Boolean = true,
    val verifiedViewers: List<VerifiedWindowsViewer> = emptyList(),
    val statusMessage: String = "Off · Tap Share Phone to PC to mirror & control on Windows",
    val pendingRequest: PendingPhoneViewerRequest? = null,
)

private data class SharedPhoneFileEntry(
    val name: String,
    val sizeBytes: Long,
    val uri: Uri? = null,
    val file: File? = null,
)

private data class IncomingPhoneRx(
    val fileId: String,
    val fileName: String,
    val totalBytes: Long,
    val tempFile: File,
    val stream: FileOutputStream,
)

private data class StoredViewerToken(
    val viewerId: String,
    val viewerName: String,
    val remoteAddress: String,
    val authToken: String,
    val verifiedAtMs: Long,
    val lastConnectedMs: Long,
) {
    fun toPublic(): VerifiedWindowsViewer = VerifiedWindowsViewer(
        viewerId = viewerId,
        viewerName = viewerName,
        remoteAddress = remoteAddress,
        verifiedAtMs = verifiedAtMs,
        lastConnectedMs = lastConnectedMs,
    )
}

/**
 * Reverse-direction host: exposes the Android phone screen and Accessibility touch/nav controls
 * on the local Wi-Fi network so PC Connect Windows can mirror and control the phone.
 */
object PhoneHostEngine {
    const val PORT_DISCOVERY_UDP = 48254
    const val PORT_TCP = 48255
    private const val PREF_NAME = "pc_connect_phone_host"
    private const val KEY_PHONE_ID = "phone_host_id"
    private const val KEY_VERIFIED_VIEWERS = "verified_viewers_v2"
    private const val KEY_TRUSTED_TOKENS_LEGACY = "trusted_viewer_tokens"
    private const val KEY_AUTO_APPROVE = "auto_approve_verified"
    private const val FRAME_SCREEN = 0x01

    private val random = SecureRandom()
    private val _snapshot = MutableStateFlow(PhoneHostSnapshot(pin = generatePin()))
    val snapshot: StateFlow<PhoneHostSnapshot> = _snapshot.asStateFlow()

    private val verifiedStore = mutableMapOf<String, StoredViewerToken>()
    private val sharedUris = mutableMapOf<String, SharedPhoneFileEntry>()
    private val incomingRx = ConcurrentHashMap<String, IncomingPhoneRx>()
    private val writeLock = Any()
    private val frameExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var appContext: Context? = null
    private var scope: CoroutineScope? = null
    private var serverSocket: ServerSocket? = null
    private var udpSocket: DatagramSocket? = null
    private var activeClientSocket: Socket? = null
    private var activeOut: OutputStream? = null
    private var pendingDecision: CompletableDeferred<Boolean>? = null
    private var lastFrameSentMs = 0L
    private var fpsWindowStart = System.currentTimeMillis()
    private var fpsFrameCounter = 0

    fun initialize(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        val phoneId = loadOrCreatePhoneId()
        val autoApprove = loadAutoApprove()
        loadVerifiedViewers()
        val ip = resolveLocalIpv4()
        _snapshot.value = _snapshot.value.copy(
            phoneId = phoneId,
            localIp = ip,
            autoApproveVerifiedViewers = autoApprove,
            verifiedViewers = publicVerifiedList(),
        )
    }

    fun refreshIpAddress() {
        val ip = resolveLocalIpv4()
        _snapshot.value = _snapshot.value.copy(localIp = ip)
    }

    fun rotatePin() {
        _snapshot.value = _snapshot.value.copy(pin = generatePin())
    }

    fun setAutoApproveVerifiedViewers(enabled: Boolean) {
        appContext?.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            ?.edit()?.putBoolean(KEY_AUTO_APPROVE, enabled)?.apply()
        _snapshot.value = _snapshot.value.copy(autoApproveVerifiedViewers = enabled)
    }

    fun revokeVerifiedViewer(viewerId: String) {
        synchronized(verifiedStore) {
            verifiedStore.remove(viewerId)
            saveVerifiedViewers()
        }
        val activeId = _snapshot.value.activeViewerId
        _snapshot.value = _snapshot.value.copy(
            verifiedViewers = publicVerifiedList(),
            activeViewerVerified = if (activeId == viewerId) false else _snapshot.value.activeViewerVerified,
        )
        if (activeId == viewerId) {
            closeActiveViewer("Revoked verified Windows PC")
        }
    }

    fun decidePendingRequest(accepted: Boolean) {
        pendingDecision?.complete(accepted)
        _snapshot.value = _snapshot.value.copy(pendingRequest = null)
    }

    fun startHosting(context: Context) {
        initialize(context)
        if (_snapshot.value.isHosting) return

        val hostScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = hostScope
        val localIp = resolveLocalIpv4()
        _snapshot.value = _snapshot.value.copy(
            isHosting = true,
            localIp = localIp,
            pin = generatePin(),
            verifiedViewers = publicVerifiedList(),
            statusMessage = "Listening on $localIp:$PORT_TCP (PIN ready for Windows)",
        )

        hostScope.launch { runUdpDiscoveryLoop(hostScope) }
        hostScope.launch { runTcpAcceptLoop(hostScope) }
    }

    fun stopHosting() {
        pendingDecision?.complete(false)
        pendingDecision = null
        try { activeClientSocket?.close() } catch (_: Exception) { }
        try { serverSocket?.close() } catch (_: Exception) { }
        try { udpSocket?.close() } catch (_: Exception) { }
        activeClientSocket = null
        activeOut = null
        serverSocket = null
        udpSocket = null
        scope?.cancel()
        scope = null
        _snapshot.value = _snapshot.value.copy(
            isHosting = false,
            isViewerConnected = false,
            activeViewerId = null,
            viewerName = null,
            activeViewerVerified = false,
            fps = 0,
            pendingRequest = null,
            statusMessage = "Phone Host stopped",
        )
    }

    fun setScreenCastingState(active: Boolean) {
        _snapshot.value = _snapshot.value.copy(
            isScreenCasting = active,
            fps = if (!active) 0 else _snapshot.value.fps,
            statusMessage = when {
                active && _snapshot.value.isViewerConnected ->
                    "Streaming phone screen to ${_snapshot.value.viewerName ?: "Windows"}"
                active && _snapshot.value.isHosting ->
                    "Screen capture ready on ${_snapshot.value.localIp}:$PORT_TCP"
                _snapshot.value.isHosting ->
                    "Listening on ${_snapshot.value.localIp}:$PORT_TCP"
                else -> "Phone Host stopped"
            },
        )
    }

    fun shouldCaptureFrameNow(): Boolean {
        val snap = _snapshot.value
        if (!snap.isHosting || !snap.isViewerConnected || snap.isVideoPausedByViewer || activeOut == null) {
            return false
        }
        val minIntervalMs = (1000L / snap.targetFps.coerceIn(2, 24)).coerceAtLeast(35L)
        return System.currentTimeMillis() - lastFrameSentMs >= minIntervalMs
    }

    fun submitJpegFrame(jpegBytes: ByteArray, width: Int, height: Int) {
        val out = activeOut ?: return
        val snap = _snapshot.value
        if (!snap.isViewerConnected || snap.isVideoPausedByViewer) return

        val now = System.currentTimeMillis()
        lastFrameSentMs = now
        fpsFrameCounter++
        var updatedFps = snap.fps
        if (now - fpsWindowStart >= 1000L) {
            updatedFps = ((fpsFrameCounter * 1000L) / (now - fpsWindowStart)).toInt()
            fpsFrameCounter = 0
            fpsWindowStart = now
        }

        _snapshot.value = snap.copy(
            fps = updatedFps,
            frameWidth = width,
            frameHeight = height,
        )

        frameExecutor.execute {
            if (!_snapshot.value.isViewerConnected || activeOut !== out) return@execute
            try {
                synchronized(writeLock) {
                    ProtocolCodec.writeTaggedBinaryFrame(out, FRAME_SCREEN.toByte(), jpegBytes)
                }
            } catch (_: Exception) {
                closeActiveViewer("Windows viewer disconnected")
            }
        }
    }

    fun submitAudioChunk(sampleRate: Int, channels: Int, pcmBytes: ByteArray) {
        val out = activeOut ?: return
        val snap = _snapshot.value
        if (!snap.isHosting || !snap.isViewerConnected || !snap.audioStreamingEnabled || pcmBytes.isEmpty()) {
            return
        }
        val payload = ByteBuffer.allocate(8 + pcmBytes.size).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(sampleRate)
            putShort(channels.toShort())
            putShort(16.toShort())
            put(pcmBytes)
        }.array()

        frameExecutor.execute {
            if (!_snapshot.value.isViewerConnected || activeOut !== out) return@execute
            try {
                synchronized(writeLock) {
                    ProtocolCodec.writeTaggedBinaryFrame(out, ProtocolCodec.FRAME_AUDIO_PCM16, payload)
                }
            } catch (_: Exception) {
            }
        }
    }

    fun addSharedFilesFromPicker(context: Context, uris: List<Uri>) {
        if (uris.isEmpty()) return
        val resolver = context.contentResolver
        synchronized(sharedUris) {
            uris.forEach { uri ->
                runCatching {
                    resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                var name = uri.lastPathSegment?.substringAfterLast('/') ?: "shared_file"
                var size = 0L
                runCatching {
                    resolver.query(uri, null, null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (nameIdx >= 0) cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                            if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                        }
                    }
                }
                val safeName = AndroidPhoneFileStore.sanitizeFileName(name)
                sharedUris[safeName] = SharedPhoneFileEntry(name = safeName, sizeBytes = size, uri = uri)
            }
            _snapshot.value = _snapshot.value.copy(
                sharedFilesCount = sharedUris.size,
                lastFileMessage = "${sharedUris.size} phone file(s) ready for Windows download.",
            )
        }
        val out = activeOut
        if (out != null && _snapshot.value.isViewerConnected) {
            scope?.launch(Dispatchers.IO) { sendPhoneFileList(out) }
        }
    }

    fun clearSharedFilesFromPicker() {
        synchronized(sharedUris) {
            sharedUris.clear()
        }
        _snapshot.value = _snapshot.value.copy(
            sharedFilesCount = 0,
            lastFileMessage = "Cleared picked shared phone files.",
        )
        val out = activeOut
        if (out != null && _snapshot.value.isViewerConnected) {
            scope?.launch(Dispatchers.IO) { sendPhoneFileList(out) }
        }
    }

    fun sendClipboardToWindows(text: String) {
        val out = activeOut ?: return
        if (!_snapshot.value.isViewerConnected || text.isBlank()) return
        scope?.launch(Dispatchers.IO) {
            sendControlJson(out, JSONObject().apply {
                put("type", "PHONE_CLIPBOARD")
                put("text", text.take(16 * 1024))
            })
        }
    }

    private suspend fun runUdpDiscoveryLoop(hostScope: CoroutineScope) {
        try {
            val socket = DatagramSocket(PORT_DISCOVERY_UDP, InetAddress.getByName("0.0.0.0")).apply {
                broadcast = true
                reuseAddress = true
                soTimeout = 1500
            }
            udpSocket = socket
            val buffer = ByteArray(1024)
            while (hostScope.isActive && _snapshot.value.isHosting) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                    val msg = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                    if (msg.contains("PC_CONNECT_DISCOVER_PHONE_V1")) {
                        val snap = _snapshot.value
                        val dm = appContext?.resources?.displayMetrics
                        val payload = JSONObject().apply {
                            put("kind", "PC_CONNECT_PHONE_ADVERT_V1")
                            put("phoneId", snap.phoneId.ifBlank { loadOrCreatePhoneId() })
                            put("deviceName", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                            put("ip", resolveLocalIpv4())
                            put("port", PORT_TCP)
                            put("accessibilityReady", PhoneControlAccessibilityService.isConnected.value)
                            put("screenCasting", snap.isScreenCasting)
                            put("width", dm?.widthPixels ?: 1080)
                            put("height", dm?.heightPixels ?: 2400)
                        }.toString().toByteArray(Charsets.UTF_8)
                        val reply = DatagramPacket(payload, payload.size, packet.address, packet.port)
                        socket.send(reply)
                    }
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
    }

    private suspend fun runTcpAcceptLoop(hostScope: CoroutineScope) {
        try {
            val srv = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(PORT_TCP))
            }
            serverSocket = srv
            while (hostScope.isActive && _snapshot.value.isHosting) {
                val client = srv.accept()
                handleViewerClient(client)
            }
        } catch (ex: Exception) {
            if (_snapshot.value.isHosting) {
                _snapshot.value = _snapshot.value.copy(
                    statusMessage = "Phone Host listener error: ${ex.message}",
                )
            }
        }
    }

    private suspend fun handleViewerClient(socket: Socket) {
        val remoteIp = socket.inetAddress?.hostAddress ?: "Windows PC"
        try {
            socket.soTimeout = 35_000
            val input = socket.getInputStream()
            val output = socket.getOutputStream()

            val firstPacket = ProtocolCodec.readMediaFrame(input)
            val request = (firstPacket as? ProtocolCodec.MediaPacket.ControlJson)?.json
            if (request == null || request.optString("type") != "PHONE_CONNECT_REQUEST") {
                socket.close()
                return
            }

            if (_snapshot.value.isViewerConnected) {
                sendControlJson(output, JSONObject().apply {
                    put("type", "PHONE_CONNECT_RESPONSE")
                    put("accepted", false)
                    put("reason", "Another Windows PC is already viewing this phone.")
                })
                socket.close()
                return
            }

            val viewerId = request.optString("viewerId").trim().ifBlank { remoteIp }
            val viewerName = request.optString("viewerName").trim().ifBlank { "Windows PC" }
            val submittedPin = request.optString("pin").trim()
            val submittedToken = request.optString("authToken").trim()

            val stored = synchronized(verifiedStore) { verifiedStore[viewerId] }
            val isTokenValid = stored != null && submittedToken.isNotBlank() && stored.authToken == submittedToken

            var approved = false
            var issuedToken = submittedToken
            val nowMs = System.currentTimeMillis()

            if (isTokenValid && _snapshot.value.autoApproveVerifiedViewers) {
                approved = true
            } else if (isTokenValid || submittedPin == _snapshot.value.pin) {
                val reqId = UUID.randomUUID().toString()
                val deferred = CompletableDeferred<Boolean>()
                pendingDecision = deferred
                _snapshot.value = _snapshot.value.copy(
                    pendingRequest = PendingPhoneViewerRequest(
                        requestId = reqId,
                        viewerName = viewerName,
                        remoteAddress = remoteIp,
                        previouslyVerified = isTokenValid,
                    ),
                )
                approved = withTimeoutOrNull(30_000L) { deferred.await() } ?: false
                pendingDecision = null
                _snapshot.value = _snapshot.value.copy(pendingRequest = null)
            }

            if (!approved) {
                sendControlJson(output, JSONObject().apply {
                    put("type", "PHONE_CONNECT_RESPONSE")
                    put("accepted", false)
                    put(
                        "reason",
                        if (!isTokenValid && submittedPin != _snapshot.value.pin) {
                            "Incorrect 6-digit Phone PIN."
                        } else {
                            "Connection declined on phone."
                        },
                    )
                })
                socket.close()
                return
            }

            if (!isTokenValid || issuedToken.isBlank()) {
                issuedToken = UUID.randomUUID().toString().replace("-", "")
                rotatePin()
            }

            synchronized(verifiedStore) {
                verifiedStore[viewerId] = StoredViewerToken(
                    viewerId = viewerId,
                    viewerName = viewerName,
                    remoteAddress = remoteIp,
                    authToken = issuedToken,
                    verifiedAtMs = stored?.verifiedAtMs ?: nowMs,
                    lastConnectedMs = nowMs,
                )
                saveVerifiedViewers()
            }

            val dm = appContext?.resources?.displayMetrics
            sendControlJson(output, JSONObject().apply {
                put("type", "PHONE_CONNECT_RESPONSE")
                put("accepted", true)
                put("phoneId", _snapshot.value.phoneId.ifBlank { loadOrCreatePhoneId() })
                put("authToken", issuedToken)
                put("verified", true)
                put("phoneName", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                put("width", dm?.widthPixels ?: 1080)
                put("height", dm?.heightPixels ?: 2400)
                put("accessibilityReady", PhoneControlAccessibilityService.isConnected.value)
            })

            activeClientSocket = socket
            activeOut = output
            _snapshot.value = _snapshot.value.copy(
                isViewerConnected = true,
                activeViewerId = viewerId,
                viewerName = viewerName,
                activeViewerVerified = true,
                isVideoPausedByViewer = false,
                verifiedViewers = publicVerifiedList(),
                statusMessage = "Connected · Verified PC: $viewerName ($remoteIp)",
            )

            socket.soTimeout = 0
            while (_snapshot.value.isHosting && !socket.isClosed) {
                val packet = ProtocolCodec.readMediaFrame(input) ?: break
                when (packet) {
                    is ProtocolCodec.MediaPacket.ControlJson -> {
                        val keepAlive = handleControlFromWindows(packet.json, output)
                        if (!keepAlive) break
                    }
                    is ProtocolCodec.MediaPacket.FileChunk -> {
                        val rx = incomingRx[packet.fileId]
                        if (rx != null) {
                            rx.stream.write(packet.data)
                        }
                    }
                    is ProtocolCodec.MediaPacket.FileComplete -> {
                        finalizeIncomingFileFromWindows(packet.fileId, packet.sha256Hex, output)
                    }
                    else -> Unit
                }
            }
        } catch (_: Exception) {
        } finally {
            closeActiveViewer("Waiting for Windows PC on ${_snapshot.value.localIp}:$PORT_TCP")
            try { socket.close() } catch (_: Exception) { }
        }
    }

    private fun handleControlFromWindows(json: JSONObject, output: OutputStream): Boolean {
        val ctx = appContext
        val access = PhoneControlAccessibilityService.instance
        val type = json.optString("type")

        fun notifyMissingAccessibility() {
            val enabledInSettings = ctx?.let { PhoneControlAccessibilityService.isEnabledInSettings(it) } ?: false
            val reason = if (enabledInSettings) {
                "Android Accessibility service is enabled in Settings but unbound — toggle 'PC Connect Phone Remote Control' off and back on."
            } else {
                "Touch & Back/Home/Recents blocked: On Android tap 'Enable Touch' (for sideloaded APK on Android 13+, first tap 'Allow Restricted Settings' in App Info)."
            }
            sendControlJson(output, JSONObject().apply {
                put("type", "PHONE_CONTROL_STATUS")
                put("accessibilityReady", false)
                put("reason", reason)
            })
        }

        runCatching {
            when (type) {
                "PHONE_PING" -> {
                    val (battPct, charging) = readBatteryStatus(ctx)
                    sendControlJson(output, JSONObject().apply {
                        put("type", "PHONE_PONG")
                        put("ts", json.optLong("ts", 0L))
                        put("accessibilityReady", access != null)
                        put("batteryPct", battPct)
                        put("isCharging", charging)
                        put("audioStreaming", _snapshot.value.audioStreamingEnabled)
                    })
                }
                "PHONE_LONG_PRESS" -> {
                    if (access == null) {
                        notifyMissingAccessibility()
                    } else {
                        access.performLongPress(
                            json.optDouble("x", 0.5),
                            json.optDouble("y", 0.5),
                            json.optLong("durationMs", 650L),
                        )
                    }
                }
                "PHONE_TAP" -> {
                    if (access == null) {
                        notifyMissingAccessibility()
                    } else {
                        access.performTap(json.optDouble("x", 0.5), json.optDouble("y", 0.5))
                    }
                }
                "PHONE_SWIPE" -> {
                    if (access == null) {
                        notifyMissingAccessibility()
                    } else {
                        access.performSwipe(
                            json.optDouble("x1", 0.5),
                            json.optDouble("y1", 0.7),
                            json.optDouble("x2", 0.5),
                            json.optDouble("y2", 0.3),
                            json.optLong("durationMs", 240L),
                        )
                    }
                }
                "PHONE_SCROLL" -> {
                    if (access == null) {
                        notifyMissingAccessibility()
                    } else {
                        val delta = json.optInt("delta", 0)
                        if (delta > 0) {
                            access.performSwipe(0.5, 0.35, 0.5, 0.72, 220L)
                        } else if (delta < 0) {
                            access.performSwipe(0.5, 0.72, 0.5, 0.35, 220L)
                        }
                    }
                }
                "PHONE_GLOBAL" -> {
                    val action = json.optString("action")
                    if (access == null) {
                        notifyMissingAccessibility()
                    } else {
                        access.performGlobal(action)
                    }
                }
                "PHONE_TEXT" -> {
                    val text = json.optString("text")
                    if (text.isNotEmpty()) {
                        if (access != null) {
                            access.injectText(text)
                        } else if (ctx != null) {
                            setClipboardOnMain(ctx, text)
                            notifyMissingAccessibility()
                        }
                    }
                }
                "PHONE_KEY" -> {
                    if (access == null) {
                        notifyMissingAccessibility()
                    } else {
                        access.injectKey(json.optString("key"))
                    }
                }
                "PHONE_MEDIA" -> {
                    if (ctx != null) {
                        val code = when (json.optString("action")) {
                            "play_pause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
                            "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                            else -> null
                        }
                        if (code != null) {
                            PhoneControlAccessibilityService.dispatchMediaKey(ctx, code)
                        }
                    }
                }
                "PHONE_CLIPBOARD" -> {
                    val text = json.optString("text")
                    if (text.isNotEmpty() && ctx != null) {
                        setClipboardOnMain(ctx, text)
                    }
                }
                "PHONE_CLIPBOARD_PULL" -> {
                    if (ctx != null) {
                        mainHandler.post {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val clip = cm?.primaryClip?.takeIf { it.itemCount > 0 }
                                ?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                            if (clip.isNotEmpty()) {
                                sendClipboardToWindows(clip)
                            }
                        }
                    }
                }
                "PHONE_FILE_LIST_REQUEST" -> sendPhoneFileList(output)
                "PHONE_FILE_PULL_REQUEST" -> {
                    val reqName = json.optString("fileName")
                    scope?.launch(Dispatchers.IO) {
                        sendPhoneFileToWindows(reqName, output)
                    }
                }
                "PHONE_FILE_PUSH_OFFER" -> startIncomingFileFromWindows(json, output)
                "PHONE_VOLUME" -> {
                    if (ctx != null) {
                        val dir = when (json.optString("direction")) {
                            "up" -> AudioManager.ADJUST_RAISE
                            "down" -> AudioManager.ADJUST_LOWER
                            "mute" -> AudioManager.ADJUST_TOGGLE_MUTE
                            else -> AudioManager.ADJUST_SAME
                        }
                        PhoneControlAccessibilityService.adjustVolume(ctx, dir)
                    }
                }
                "PHONE_PREFS" -> {
                    _snapshot.value = _snapshot.value.copy(
                        maxWidth = json.optInt("maxWidth", 720).coerceIn(360, 1080),
                        jpegQuality = json.optInt("jpegQuality", 62).coerceIn(30, 85),
                        targetFps = json.optInt("targetFps", 12).coerceIn(2, 20),
                        isVideoPausedByViewer = !json.optBoolean("screenEnabled", true),
                        audioStreamingEnabled = json.optBoolean("audioEnabled", _snapshot.value.audioStreamingEnabled),
                    )
                }
                "DISCONNECT" -> return false
            }
        }
        return true
    }

    private fun setClipboardOnMain(ctx: Context, text: String) {
        mainHandler.post {
            runCatching {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("PC Connect", text))
            }
        }
    }

    private fun closeActiveViewer(statusMsg: String) {
        try { activeClientSocket?.close() } catch (_: Exception) { }
        activeClientSocket = null
        activeOut = null
        incomingRx.values.forEach { rx ->
            try { rx.stream.close() } catch (_: Exception) { }
            rx.tempFile.delete()
        }
        incomingRx.clear()
        _snapshot.value = _snapshot.value.copy(
            isViewerConnected = false,
            activeViewerId = null,
            viewerName = null,
            activeViewerVerified = false,
            fps = 0,
            statusMessage = statusMsg,
        )
    }

    private fun sendControlJson(output: OutputStream, json: JSONObject) {
        try {
            synchronized(writeLock) {
                ProtocolCodec.writeTaggedControlFrame(output, json)
            }
        } catch (_: Exception) {
        }
    }

    private fun publicVerifiedList(): List<VerifiedWindowsViewer> = synchronized(verifiedStore) {
        verifiedStore.values
            .sortedByDescending { it.lastConnectedMs }
            .map { it.toPublic() }
    }

    private fun generatePin(): String = String.format("%06d", random.nextInt(1_000_000))

    private fun loadOrCreatePhoneId(): String {
        val prefs = appContext?.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            ?: return UUID.randomUUID().toString()
        val existing = prefs.getString(KEY_PHONE_ID, null)?.trim()
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_PHONE_ID, created).apply()
        return created
    }

    private fun loadAutoApprove(): Boolean =
        appContext?.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            ?.getBoolean(KEY_AUTO_APPROVE, true) ?: true

    private fun loadVerifiedViewers() {
        val prefs = appContext?.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE) ?: return
        verifiedStore.clear()
        val rawArray = prefs.getString(KEY_VERIFIED_VIEWERS, null)
        if (!rawArray.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(rawArray)
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val id = item.optString("viewerId").trim().takeIf(String::isNotBlank) ?: continue
                    val token = item.optString("authToken").trim().takeIf(String::isNotBlank) ?: continue
                    verifiedStore[id] = StoredViewerToken(
                        viewerId = id,
                        viewerName = item.optString("viewerName").ifBlank { id },
                        remoteAddress = item.optString("remoteAddress"),
                        authToken = token,
                        verifiedAtMs = item.optLong("verifiedAtMs", System.currentTimeMillis()),
                        lastConnectedMs = item.optLong("lastConnectedMs", System.currentTimeMillis()),
                    )
                }
            }
            return
        }

        // Migrate any legacy verified token map seamlessly
        val legacyRaw = prefs.getString(KEY_TRUSTED_TOKENS_LEGACY, null) ?: return
        runCatching {
            val obj = JSONObject(legacyRaw)
            val now = System.currentTimeMillis()
            obj.keys().forEach { key ->
                val token = obj.optString(key).trim()
                if (token.isNotBlank()) {
                    verifiedStore[key] = StoredViewerToken(
                        viewerId = key,
                        viewerName = key,
                        remoteAddress = "",
                        authToken = token,
                        verifiedAtMs = now,
                        lastConnectedMs = now,
                    )
                }
            }
            saveVerifiedViewers()
        }
    }

    private fun saveVerifiedViewers() {
        val prefs = appContext?.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE) ?: return
        val arr = JSONArray()
        verifiedStore.values.forEach { v ->
            arr.put(
                JSONObject()
                    .put("viewerId", v.viewerId)
                    .put("viewerName", v.viewerName)
                    .put("remoteAddress", v.remoteAddress)
                    .put("authToken", v.authToken)
                    .put("verifiedAtMs", v.verifiedAtMs)
                    .put("lastConnectedMs", v.lastConnectedMs),
            )
        }
        prefs.edit().putString(KEY_VERIFIED_VIEWERS, arr.toString()).apply()
    }

    private fun readBatteryStatus(ctx: Context?): Pair<Int, Boolean> {
        if (ctx == null) return -1 to false
        return runCatching {
            val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val pct = if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else -1
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            pct to charging
        }.getOrDefault(-1 to false)
    }

    private fun buildAvailablePhoneFiles(): List<SharedPhoneFileEntry> {
        val list = linkedMapOf<String, SharedPhoneFileEntry>()
        synchronized(sharedUris) {
            sharedUris.values.forEach { list[it.name] = it }
        }
        @Suppress("DEPRECATION")
        val dlDirs = listOfNotNull(
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "PC Connect"),
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
        )
        dlDirs.forEach { dir ->
            runCatching {
                if (dir.exists() && dir.isDirectory) {
                    dir.listFiles()
                        ?.filter { it.isFile && it.canRead() && it.length() in 1L..(150L * 1024L * 1024L) }
                        ?.sortedByDescending { it.lastModified() }
                        ?.take(25)
                        ?.forEach { file ->
                            if (!list.containsKey(file.name)) {
                                list[file.name] = SharedPhoneFileEntry(name = file.name, sizeBytes = file.length(), file = file)
                            }
                        }
                }
            }
        }
        return list.values.take(40)
    }

    private fun sendPhoneFileList(output: OutputStream) {
        val entries = buildAvailablePhoneFiles()
        val arr = JSONArray()
        entries.forEach { item ->
            arr.put(
                JSONObject()
                    .put("name", item.name)
                    .put("sizeBytes", item.sizeBytes),
            )
        }
        sendControlJson(
            output,
            JSONObject()
                .put("type", "PHONE_FILE_LIST_RESPONSE")
                .put("files", arr),
        )
    }

    private fun sendPhoneFileToWindows(fileName: String, output: OutputStream) {
        val match = buildAvailablePhoneFiles().firstOrNull { it.name == fileName }
        val ctx = appContext
        if (match == null || ctx == null) {
            sendControlJson(
                output,
                JSONObject()
                    .put("type", "PHONE_FILE_ERROR")
                    .put("reason", "File '$fileName' is not readable on phone. Pick it via Share Files to PC first."),
            )
            return
        }

        val fileId = UUID.randomUUID().toString().replace("-", "")
        try {
            val rawStream = when {
                match.file != null -> FileInputStream(match.file)
                match.uri != null -> ctx.contentResolver.openInputStream(match.uri)
                else -> null
            } ?: throw IllegalStateException("Cannot open file stream.")

            rawStream.use { input ->
                val actualSize = match.file?.length() ?: match.sizeBytes
                sendControlJson(
                    output,
                    JSONObject()
                        .put("type", "PHONE_FILE_OFFER")
                        .put("fileId", fileId)
                        .put("fileName", match.name)
                        .put("fileSize", actualSize),
                )

                val digest = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(64 * 1024)
                var offset = 0L
                while (_snapshot.value.isHosting && _snapshot.value.isViewerConnected && activeOut === output) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                    val chunkPayload = ProtocolCodec.buildFileChunkPayload(fileId, offset, buf, read)
                    synchronized(writeLock) {
                        ProtocolCodec.writeTaggedBinaryFrame(output, ProtocolCodec.FRAME_FILE_CHUNK, chunkPayload)
                    }
                    offset += read
                }

                val shaHex = digest.digest().joinToString("") { "%02X".format(it) }
                val donePayload = ProtocolCodec.buildFileCompletePayload(fileId, shaHex)
                synchronized(writeLock) {
                    ProtocolCodec.writeTaggedBinaryFrame(output, ProtocolCodec.FRAME_FILE_COMPLETE, donePayload)
                }
                _snapshot.value = _snapshot.value.copy(
                    lastFileMessage = "Sent ${match.name} to Windows PC.",
                )
            }
        } catch (ex: Exception) {
            sendControlJson(
                output,
                JSONObject()
                    .put("type", "PHONE_FILE_ERROR")
                    .put("reason", "Could not send $fileName: ${ex.message}"),
            )
        }
    }

    private fun startIncomingFileFromWindows(json: JSONObject, output: OutputStream) {
        val ctx = appContext ?: return
        val fileId = json.optString("fileId").trim()
        val fileName = AndroidPhoneFileStore.sanitizeFileName(json.optString("fileName"))
        val totalBytes = json.optLong("fileSize", 0L)
        if (fileId.isBlank() || totalBytes <= 0L || totalBytes > 150L * 1024L * 1024L) {
            sendControlJson(
                output,
                JSONObject()
                    .put("type", "PHONE_FILE_ERROR")
                    .put("reason", "Invalid file offer from Windows PC."),
            )
            return
        }
        val store = AndroidPhoneFileStore(ctx)
        val tempFile = store.tempCacheFile(fileId)
        if (tempFile.exists()) tempFile.delete()
        incomingRx[fileId] = IncomingPhoneRx(
            fileId = fileId,
            fileName = fileName,
            totalBytes = totalBytes,
            tempFile = tempFile,
            stream = FileOutputStream(tempFile),
        )
    }

    private fun finalizeIncomingFileFromWindows(fileId: String, expectedSha: String, output: OutputStream) {
        val rx = incomingRx.remove(fileId) ?: return
        val ctx = appContext
        try {
            rx.stream.flush()
            rx.stream.close()
            val actualSha = AndroidPhoneFileStore.sha256Hex(rx.tempFile)
            if (!actualSha.equals(expectedSha, ignoreCase = true) || ctx == null) {
                rx.tempFile.delete()
                sendControlJson(
                    output,
                    JSONObject()
                        .put("type", "PHONE_FILE_ERROR")
                        .put("reason", "Checksum mismatch saving ${rx.fileName} on phone."),
                )
                return
            }
            val saved = AndroidPhoneFileStore(ctx).commitToDownloads(rx.tempFile, rx.fileName)
            _snapshot.value = _snapshot.value.copy(
                lastFileMessage = "Saved on phone: ${saved.name} (${saved.locationLabel})",
            )
            sendControlJson(
                output,
                JSONObject()
                    .put("type", "PHONE_FILE_PUSH_ACK")
                    .put("accepted", true)
                    .put("fileId", fileId)
                    .put("fileName", saved.name)
                    .put("location", saved.locationLabel),
            )
        } catch (ex: Exception) {
            try { rx.stream.close() } catch (_: Exception) { }
            rx.tempFile.delete()
            sendControlJson(
                output,
                JSONObject()
                    .put("type", "PHONE_FILE_ERROR")
                    .put("reason", "Could not save ${rx.fileName} on phone: ${ex.message}"),
            )
        }
    }

    private fun resolveLocalIpv4(): String {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching "127.0.0.1"
            for (iface in interfaces.asSequence()) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.inetAddresses.asSequence()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return@runCatching addr.hostAddress ?: "127.0.0.1"
                    }
                }
            }
            "127.0.0.1"
        }.getOrDefault("127.0.0.1")
    }
}
