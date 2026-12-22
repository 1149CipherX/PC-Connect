package com.pcconnect.android

import android.app.Application
import android.bluetooth.BluetoothSocket
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.pcconnect.android.data.AndroidPhoneFileStore
import com.pcconnect.android.data.PcHostRepository
import com.pcconnect.android.data.PhoneFileStore
import com.pcconnect.android.data.SharedPreferencesPcHostRepository
import com.pcconnect.android.data.StreamQualityPreset
import com.pcconnect.android.data.ThemeMode
import com.pcconnect.android.data.ThemePreferenceRepository
import com.pcconnect.android.data.ThemeStyle
import com.pcconnect.android.model.CustomShortcut
import com.pcconnect.android.model.DiscoveredPc
import com.pcconnect.android.model.HostInputField
import com.pcconnect.android.model.HostParseResult
import com.pcconnect.android.model.PcHost
import com.pcconnect.android.model.PcHostInput
import com.pcconnect.android.model.ProtocolDefaults
import com.pcconnect.android.model.TransportKind
import com.pcconnect.android.model.WindowsKeyCatalog
import com.pcconnect.android.network.BluetoothBondedPc
import com.pcconnect.android.network.BluetoothQueryResult
import com.pcconnect.android.network.BluetoothTransportHelper
import com.pcconnect.android.network.ConnectionState
import com.pcconnect.android.network.DiagnosticOutcome
import com.pcconnect.android.network.LanDiscoveryClient
import com.pcconnect.android.network.LiveSessionSnapshot
import com.pcconnect.android.network.PairOutcome
import com.pcconnect.android.network.PcConnectClient
import com.pcconnect.android.notifications.AndroidNotificationDispatcher
import com.pcconnect.android.notifications.AppNotificationEntry
import com.pcconnect.android.notifications.NotificationCategory
import com.pcconnect.android.notifications.NotificationDispatcher
import com.pcconnect.android.phonehost.PhoneControlAccessibilityService
import com.pcconnect.android.phonehost.PhoneHostEngine
import com.pcconnect.android.phonehost.PhoneHostSnapshot
import com.pcconnect.android.update.InstallLaunchResult
import com.pcconnect.android.update.RemoteReleaseInfo
import com.pcconnect.android.update.RemoteUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class AppSection { HOSTS, SESSION, TROUBLESHOOT, SETTINGS }

enum class TroubleshootTopic(val label: String) {
    LAN_DISCOVERY("PC not found on LAN"),
    CONNECTION_ERROR("Connection refused or timed out"),
    PAIRING_AUTH("PIN, token revoked, or TLS mismatch"),
    PERFORMANCE_TOUCH("Direct Touch, lag & battery"),
    FILE_SAVE("Saving files from PC"),
}

data class HostSaveError(
    val message: String,
    val field: HostInputField,
)

data class PcConnectUiState(
    val hosts: List<PcHost> = emptyList(),
    val selectedHostId: String? = null,
    val section: AppSection = AppSection.HOSTS,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val themeStyle: ThemeStyle = ThemeStyle.NEON_TECH,
    val notificationsEnabled: Boolean = true,
    val compactLayout: Boolean = false,
    val autoOpenSession: Boolean = true,
    val notifications: List<AppNotificationEntry> = emptyList(),
    val showNotificationCenter: Boolean = false,
    val streamQuality: StreamQualityPreset = StreamQualityPreset.BALANCED,
    val discoveredPcs: List<DiscoveredPc> = emptyList(),
    val isScanningLan: Boolean = false,
    val scanStatusMessage: String? = null,
    val pairingHostId: String? = null,
    val isPairingInProgress: Boolean = false,
    val pairingError: String? = null,
    val isTouchpadMode: Boolean = false,
    val isFullscreenSession: Boolean = false,
    val isLandscapeSession: Boolean = false,
    val isViewOnlyMode: Boolean = false,
    val experimentalLandscapeEnabled: Boolean = true,
    val experimentalDirectTouchZoom: Boolean = true,
    val keepScreenAwake: Boolean = true,
    val showWalkthrough: Boolean = false,
    val walkthroughStep: Int = 0,
    val activeTroubleshootTopic: TroubleshootTopic = TroubleshootTopic.LAN_DISCOVERY,
    val isRunningDiagnostic: Boolean = false,
    val diagnosticMessage: String? = null,
    val diagnosticSuggestRepair: Boolean = false,
    val showBluetoothPicker: Boolean = false,
    val bluetoothDevices: List<BluetoothBondedPc> = emptyList(),
    val bluetoothMessage: String? = null,
    val bluetoothNeedsPermission: Boolean = false,
    val customShortcuts: List<CustomShortcut> = WindowsKeyCatalog.defaultCustomShortcuts,
    val confirmOnLeave: Boolean = true,
    val showLeaveSessionDialog: Boolean = false,
    val pendingLeaveLabel: String? = null,
    val updateRepo: String = ThemePreferenceRepository.DEFAULT_UPDATE_REPO,
    val isCheckingUpdate: Boolean = false,
    val isDownloadingUpdate: Boolean = false,
    val updateProgress: Int = 0,
    val updateStatusMessage: String = "Current version v${RemoteUpdater.APP_VERSION}. Tap Check Updates to query GitHub Releases.",
    val availableRelease: RemoteReleaseInfo? = null,
)

class MainViewModel(
    private val repository: PcHostRepository,
    private val themePreferences: ThemePreferenceRepository,
    private val discoverLan: suspend () -> List<DiscoveredPc> = { LanDiscoveryClient.discover() },
    private val phoneFileStore: PhoneFileStore? = null,
    private val bluetoothConnector: ((String) -> BluetoothSocket)? = null,
    private val notificationDispatcher: NotificationDispatcher? = null,
    private val onApplyRemoteClipboard: (String) -> Unit = {},
) : androidx.lifecycle.ViewModel() {

    private val deviceId: String = repository.loadOrCreateDeviceId()
    private val client = PcConnectClient(
        phoneFileStore = phoneFileStore,
        bluetoothConnector = bluetoothConnector,
        onRemoteClipboard = { text ->
            lastClipboardText = text
            onApplyRemoteClipboard(text)
        },
    )

    @Volatile
    private var lastClipboardText: String? = null

    private val mutableState = MutableStateFlow(
        PcConnectUiState(
            hosts = repository.loadHosts(),
            themeMode = themePreferences.loadThemeMode(),
            themeStyle = themePreferences.loadThemeStyle(),
            notificationsEnabled = themePreferences.loadNotificationsEnabled(),
            compactLayout = themePreferences.loadCompactLayout(),
            autoOpenSession = themePreferences.loadAutoOpenSession(),
            streamQuality = themePreferences.loadStreamQuality(),
            customShortcuts = themePreferences.loadCustomShortcuts(),
            experimentalLandscapeEnabled = themePreferences.loadExperimentalLandscape(),
            experimentalDirectTouchZoom = themePreferences.loadExperimentalDirectTouchZoom(),
            keepScreenAwake = themePreferences.loadKeepScreenAwake(),
            showWalkthrough = !themePreferences.loadHasSeenWalkthrough(),
            confirmOnLeave = themePreferences.loadConfirmOnLeave(),
            updateRepo = themePreferences.loadUpdateRepo(),
        ),
    )
    val state: StateFlow<PcConnectUiState> = mutableState.asStateFlow()
    val sessionState: StateFlow<LiveSessionSnapshot> = client.sessionState
    val latestFrame: StateFlow<Bitmap?> = client.latestFrame
    val phoneHostState: StateFlow<PhoneHostSnapshot> = PhoneHostEngine.snapshot
    val phoneAccessibilityReady: StateFlow<Boolean> = PhoneControlAccessibilityService.isConnected

    private val observerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        observerScope.launch {
            var prevState = ConnectionState.DISCONNECTED
            var prevHostName: String? = null
            var prevFileMsg: String? = null
            var prevOngoingBody: String? = null
            client.sessionState.collect { snap ->
                if (snap.state != prevState) {
                    when (snap.state) {
                        ConnectionState.AWAITING_HOST_APPROVAL -> {
                            recordNotification(
                                title = "Approval requested",
                                body = "Click Accept on ${snap.hostName ?: "your PC"} to start the remote session.",
                                category = NotificationCategory.PAIRING,
                                pushOsAlert = true,
                            )
                        }
                        ConnectionState.CONNECTED -> {
                            val transport = if (snap.isBluetoothTransport) "Bluetooth RFCOMM" else "Wi-Fi TLS"
                            recordNotification(
                                title = "Connected to ${snap.hostName ?: "PC"}",
                                body = "Remote session active over $transport.",
                                category = NotificationCategory.SESSION,
                                pushOsAlert = false,
                            )
                        }
                        ConnectionState.ERROR -> {
                            recordNotification(
                                title = "Connection issue${snap.hostName?.let { " · $it" } ?: ""}",
                                body = snap.statusMessage,
                                category = NotificationCategory.ALERT,
                                troubleshootTopic = inferTroubleshootTopic(snap.statusMessage),
                                pushOsAlert = true,
                            )
                        }
                        ConnectionState.DISCONNECTED -> {
                            if (prevState == ConnectionState.CONNECTED) {
                                recordNotification(
                                    title = "Session ended",
                                    body = "Disconnected from ${prevHostName ?: "Windows PC"}.",
                                    category = NotificationCategory.SESSION,
                                    pushOsAlert = false,
                                )
                            }
                        }
                        ConnectionState.CONNECTING -> Unit
                    }
                    prevState = snap.state
                }

                if (snap.hostName != null) {
                    prevHostName = snap.hostName
                }

                if (snap.state == ConnectionState.CONNECTED ||
                    snap.state == ConnectionState.CONNECTING ||
                    snap.state == ConnectionState.AWAITING_HOST_APPROVAL
                ) {
                    val modeTag = when {
                        snap.isBluetoothTransport -> "Bluetooth Control"
                        snap.isScreenSharePaused -> "Control-Only"
                        snap.isBatterySaverMode -> "Battery Saver"
                        else -> "Live Desktop"
                    }
                    val metrics = buildList {
                        add(modeTag)
                        if (!snap.isScreenSharePaused && snap.fps > 0) add("${snap.fps} fps")
                        snap.latencyMs?.let { add("${it}ms") }
                    }.joinToString(" · ")
                    val ongoingTitle = "${snap.hostName ?: "PC Connect"} · ${
                        when (snap.state) {
                            ConnectionState.CONNECTED -> "Connected"
                            ConnectionState.AWAITING_HOST_APPROVAL -> "Awaiting Accept"
                            else -> "Connecting"
                        }
                    }"
                    if (mutableState.value.notificationsEnabled && metrics != prevOngoingBody) {
                        prevOngoingBody = metrics
                        notificationDispatcher?.updateLiveSessionNotification(
                            title = ongoingTitle,
                            body = metrics,
                            isConnected = snap.state == ConnectionState.CONNECTED,
                        )
                    }
                } else if (prevOngoingBody != null) {
                    prevOngoingBody = null
                    notificationDispatcher?.clearLiveSessionNotification()
                }

                val fileMsg = snap.lastFileMessage
                if (fileMsg != null && fileMsg != prevFileMsg && snap.activeTransfer == null) {
                    prevFileMsg = fileMsg
                    recordNotification(
                        title = "File transfer update",
                        body = fileMsg,
                        category = NotificationCategory.FILE,
                        pushOsAlert = true,
                    )
                } else if (fileMsg == null) {
                    prevFileMsg = null
                }
            }
        }

        observerScope.launch {
            var prevConnected = false
            var prevReqId: String? = null
            PhoneHostEngine.snapshot.collect { psnap ->
                val req = psnap.pendingRequest
                if (req != null && req.requestId != prevReqId) {
                    prevReqId = req.requestId
                    recordNotification(
                        title = if (req.previouslyVerified) "Verified PC · ${req.viewerName}" else "Phone View Request · ${req.viewerName}",
                        body = "${req.viewerName} (${req.remoteAddress}) wants to view this phone.",
                        category = NotificationCategory.PAIRING,
                        pushOsAlert = true,
                    )
                } else if (req == null) {
                    prevReqId = null
                }

                if (psnap.isViewerConnected && !prevConnected) {
                    prevConnected = true
                    recordNotification(
                        title = "Phone shared to ${psnap.viewerName ?: "Windows PC"}",
                        body = "Live phone mirroring active (${if (psnap.activeViewerVerified) "Verified PC" else "Session"}).",
                        category = NotificationCategory.SESSION,
                        pushOsAlert = false,
                    )
                } else if (!psnap.isViewerConnected && prevConnected) {
                    prevConnected = false
                    recordNotification(
                        title = "Phone share ended",
                        body = "Windows viewer disconnected.",
                        category = NotificationCategory.SESSION,
                        pushOsAlert = false,
                    )
                }
            }
        }
    }

    fun scanLan() {
        if (mutableState.value.isScanningLan) return
        mutableState.value = mutableState.value.copy(
            isScanningLan = true,
            scanStatusMessage = "Scanning local network…",
        )
        viewModelScope.launch {
            try {
                val found = discoverLan()
                mutableState.value = mutableState.value.copy(
                    discoveredPcs = found,
                    isScanningLan = false,
                    scanStatusMessage = if (found.isEmpty()) {
                        "No PCs responded. Make sure Windows Host is Online on the same Wi-Fi."
                    } else {
                        "Found ${found.size} PC${if (found.size == 1) "" else "s"} on your network."
                    },
                )
            } catch (ex: Exception) {
                mutableState.value = mutableState.value.copy(
                    isScanningLan = false,
                    scanStatusMessage = ex.message ?: "LAN scan failed.",
                )
            }
        }
    }

    fun addOrSelectDiscoveredPc(pc: DiscoveredPc): PcHost {
        val current = mutableState.value.hosts
        val existing = current.firstOrNull {
            it.transport == TransportKind.WIFI && (
                (pc.hostId.isNotBlank() && it.hostId == pc.hostId) ||
                    (it.address.equals(pc.address, ignoreCase = true) && it.effectiveControlPort() == pc.controlPort)
                )
        }

        val updatedHost = if (existing != null) {
            existing.copy(
                name = pc.name,
                address = pc.address,
                port = if (pc.controlPort == ProtocolDefaults.CONTROL_PORT) null else pc.controlPort,
                hostId = pc.hostId,
                mediaPort = pc.mediaPort,
                certSha256 = pc.certSha256,
            )
        } else {
            PcHost(
                name = pc.name,
                address = pc.address,
                port = if (pc.controlPort == ProtocolDefaults.CONTROL_PORT) null else pc.controlPort,
                hostId = pc.hostId,
                mediaPort = pc.mediaPort,
                certSha256 = pc.certSha256,
            )
        }

        val nextHosts = if (existing != null) {
            current.map { if (it.id == existing.id) updatedHost else it }
        } else {
            current + updatedHost
        }

        repository.saveHosts(nextHosts)
        mutableState.value = mutableState.value.copy(
            hosts = nextHosts,
            selectedHostId = updatedHost.id,
        )
        return updatedHost
    }

    fun openBluetoothPicker() {
        mutableState.value = mutableState.value.copy(showBluetoothPicker = true)
    }

    fun dismissBluetoothPicker() {
        mutableState.value = mutableState.value.copy(showBluetoothPicker = false)
    }

    fun applyBluetoothQueryResult(result: BluetoothQueryResult) {
        when (result) {
            is BluetoothQueryResult.Ready -> {
                mutableState.value = mutableState.value.copy(
                    bluetoothDevices = result.devices,
                    bluetoothNeedsPermission = false,
                    bluetoothMessage = if (result.devices.isEmpty()) {
                        "No paired Bluetooth devices found. Pair your Windows PC in phone Bluetooth Settings first."
                    } else {
                        "Select your paired Windows PC below (${result.devices.size} available)."
                    },
                )
            }
            BluetoothQueryResult.PermissionRequired -> {
                mutableState.value = mutableState.value.copy(
                    bluetoothDevices = emptyList(),
                    bluetoothNeedsPermission = true,
                    bluetoothMessage = "Bluetooth permission is needed to view paired PCs.",
                )
            }
            is BluetoothQueryResult.Unavailable -> {
                mutableState.value = mutableState.value.copy(
                    bluetoothDevices = emptyList(),
                    bluetoothNeedsPermission = false,
                    bluetoothMessage = result.reason,
                )
            }
        }
    }

    fun addOrSelectBluetoothPc(device: BluetoothBondedPc): PcHost {
        val current = mutableState.value.hosts
        val existing = current.firstOrNull {
            it.transport == TransportKind.BLUETOOTH &&
                it.bluetoothAddress.equals(device.address, ignoreCase = true)
        }
        val updatedHost = if (existing != null) {
            existing.copy(
                name = device.name,
                address = device.address,
                bluetoothAddress = device.address,
            )
        } else {
            PcHost(
                name = device.name,
                address = device.address,
                transport = TransportKind.BLUETOOTH,
                bluetoothAddress = device.address,
            )
        }
        val nextHosts = if (existing != null) {
            current.map { if (it.id == existing.id) updatedHost else it }
        } else {
            current + updatedHost
        }
        repository.saveHosts(nextHosts)
        mutableState.value = mutableState.value.copy(
            hosts = nextHosts,
            selectedHostId = updatedHost.id,
            showBluetoothPicker = false,
        )
        return updatedHost
    }

    fun addHost(name: String, address: String, port: String): HostSaveError? {
        return when (val parsed = PcHostInput.parse(name, address, port)) {
            is HostParseResult.Invalid -> HostSaveError(parsed.message, parsed.field)
            is HostParseResult.Valid -> {
                if (hasDuplicateEndpoint(parsed.host)) {
                    return HostSaveError(
                        "A PC with this address and port is already saved.",
                        HostInputField.ADDRESS,
                    )
                }
                val hosts = mutableState.value.hosts + parsed.host
                repository.saveHosts(hosts)
                mutableState.value = mutableState.value.copy(hosts = hosts)
                null
            }
        }
    }

    fun updateHost(hostId: String, name: String, address: String, port: String): HostSaveError? {
        val existing = mutableState.value.hosts.firstOrNull { it.id == hostId }
            ?: return HostSaveError("That saved PC no longer exists.", HostInputField.NAME)

        return when (val parsed = PcHostInput.parse(name, address, port, existingHost = existing)) {
            is HostParseResult.Invalid -> HostSaveError(parsed.message, parsed.field)
            is HostParseResult.Valid -> {
                if (hasDuplicateEndpoint(parsed.host, excludeId = hostId)) {
                    return HostSaveError(
                        "Another saved PC already uses this address and port.",
                        HostInputField.ADDRESS,
                    )
                }
                val hosts = mutableState.value.hosts.map { if (it.id == hostId) parsed.host else it }
                repository.saveHosts(hosts)
                mutableState.value = mutableState.value.copy(hosts = hosts)
                null
            }
        }
    }

    fun removeHost(hostId: String): PcHost? {
        val existing = mutableState.value.hosts.firstOrNull { it.id == hostId } ?: return null
        if (client.sessionState.value.hostId == hostId &&
            client.sessionState.value.state != ConnectionState.DISCONNECTED
        ) {
            client.disconnect()
        }
        val hosts = mutableState.value.hosts.filterNot { it.id == hostId }
        repository.saveHosts(hosts)
        mutableState.value = mutableState.value.copy(
            hosts = hosts,
            selectedHostId = mutableState.value.selectedHostId.takeUnless { it == hostId },
        )
        return existing
    }

    fun restoreHost(host: PcHost) {
        if (mutableState.value.hosts.any { it.id == host.id } || hasDuplicateEndpoint(host)) return
        val hosts = mutableState.value.hosts + host
        repository.saveHosts(hosts)
        mutableState.value = mutableState.value.copy(hosts = hosts)
    }

    fun openPairing(hostId: String) {
        mutableState.value = mutableState.value.copy(
            pairingHostId = hostId,
            pairingError = null,
            isPairingInProgress = false,
        )
    }

    fun dismissPairing() {
        if (mutableState.value.isPairingInProgress) return
        mutableState.value = mutableState.value.copy(
            pairingHostId = null,
            pairingError = null,
        )
    }

    fun submitPairing(hostId: String, pin: String) {
        val host = mutableState.value.hosts.firstOrNull { it.id == hostId } ?: return
        val trimmedPin = pin.trim()
        if (trimmedPin.length != 6 || trimmedPin.any { !it.isDigit() }) {
            mutableState.value = mutableState.value.copy(pairingError = "Enter the 6-digit PIN shown on your PC.")
            return
        }

        mutableState.value = mutableState.value.copy(
            isPairingInProgress = true,
            pairingError = null,
        )

        viewModelScope.launch {
            when (val outcome = client.pairHost(host, deviceId, trimmedPin)) {
                is PairOutcome.Failed -> {
                    mutableState.value = mutableState.value.copy(
                        isPairingInProgress = false,
                        pairingError = outcome.reason,
                    )
                    recordNotification(
                        title = "Pairing failed · ${host.name}",
                        body = outcome.reason,
                        category = NotificationCategory.ALERT,
                        troubleshootTopic = TroubleshootTopic.PAIRING_AUTH,
                        pushOsAlert = false,
                    )
                }
                is PairOutcome.Paired -> {
                    val updated = host.copy(
                        hostId = outcome.hostId,
                        name = outcome.hostName,
                        certSha256 = outcome.certSha256,
                        authToken = outcome.authToken,
                        mediaPort = outcome.mediaPort,
                    )
                    val nextHosts = mutableState.value.hosts.map { if (it.id == host.id) updated else it }
                    repository.saveHosts(nextHosts)
                    mutableState.value = mutableState.value.copy(
                        hosts = nextHosts,
                        selectedHostId = updated.id,
                        pairingHostId = null,
                        isPairingInProgress = false,
                        pairingError = null,
                    )
                    recordNotification(
                        title = "Device verified · ${updated.name}",
                        body = "Paired once. Reconnects automatically without repeat prompts.",
                        category = NotificationCategory.PAIRING,
                        pushOsAlert = true,
                    )
                }
            }
        }
    }

    fun connectHost(hostId: String) {
        val host = mutableState.value.hosts.firstOrNull { it.id == hostId } ?: return
        if (!host.isPaired) {
            openPairing(hostId)
            return
        }
        mutableState.value = mutableState.value.copy(
            selectedHostId = hostId,
            section = if (mutableState.value.autoOpenSession) AppSection.SESSION else mutableState.value.section,
        )
        client.connect(host, deviceId, mutableState.value.streamQuality)
    }

    fun unpairHost(hostId: String) {
        if (client.sessionState.value.hostId == hostId &&
            client.sessionState.value.state != ConnectionState.DISCONNECTED
        ) {
            client.disconnect()
        }
        val nextHosts = mutableState.value.hosts.map { host ->
            if (host.id == hostId) host.copy(certSha256 = null, authToken = null, hostId = null) else host
        }
        repository.saveHosts(nextHosts)
        mutableState.value = mutableState.value.copy(hosts = nextHosts)
    }

    fun setStreamQuality(preset: StreamQualityPreset) {
        if (mutableState.value.streamQuality == preset) return
        themePreferences.saveStreamQuality(preset)
        mutableState.value = mutableState.value.copy(streamQuality = preset)
        if (client.sessionState.value.state == ConnectionState.CONNECTED) {
            client.sendPowerAndStreamPrefs(preset)
        }
    }

    fun disconnectSession() {
        client.disconnect()
        mutableState.value = mutableState.value.copy(
            isFullscreenSession = false,
            isLandscapeSession = false,
            showLeaveSessionDialog = false,
            pendingLeaveLabel = null,
        )
    }

    fun setConfirmOnLeave(enabled: Boolean) {
        themePreferences.saveConfirmOnLeave(enabled)
        mutableState.value = mutableState.value.copy(
            confirmOnLeave = enabled,
            showLeaveSessionDialog = if (enabled) mutableState.value.showLeaveSessionDialog else false,
            pendingLeaveLabel = if (enabled) mutableState.value.pendingLeaveLabel else null,
        )
    }

    fun requestLeaveSession(label: String = "Leave your active PC connection?") {
        val sessionActive = client.sessionState.value.state != ConnectionState.DISCONNECTED
        if (!mutableState.value.confirmOnLeave || !sessionActive) {
            disconnectSession()
            return
        }
        mutableState.value = mutableState.value.copy(
            showLeaveSessionDialog = true,
            pendingLeaveLabel = label,
        )
    }

    fun stayInSession() {
        mutableState.value = mutableState.value.copy(
            showLeaveSessionDialog = false,
            pendingLeaveLabel = null,
        )
    }

    fun confirmLeaveSession() {
        disconnectSession()
    }

    fun setUpdateRepo(repo: String) {
        mutableState.value = mutableState.value.copy(updateRepo = repo)
        themePreferences.saveUpdateRepo(repo)
    }

    fun checkForUpdates() {
        if (mutableState.value.isCheckingUpdate || mutableState.value.isDownloadingUpdate) return
        val repoSlug = RemoteUpdater.normalizeRepoSlug(mutableState.value.updateRepo)
        mutableState.value = mutableState.value.copy(
            updateRepo = repoSlug,
            isCheckingUpdate = true,
            updateStatusMessage = "Checking $repoSlug for latest APK release...",
        )
        themePreferences.saveUpdateRepo(repoSlug)

        viewModelScope.launch {
            val result = RemoteUpdater.checkLatestRelease(repoSlug)
            result.fold(
                onSuccess = { release ->
                    val status = when {
                        release.isNewer && release.downloadUrl != null ->
                            "Update available: v${release.version} (${release.assetName ?: "APK ready"})."
                        release.isNewer ->
                            "Found v${release.version}, but this release has no .apk asset attached."
                        else ->
                            "Up to date (v${RemoteUpdater.APP_VERSION}, latest v${release.version})."
                    }
                    mutableState.value = mutableState.value.copy(
                        isCheckingUpdate = false,
                        availableRelease = release,
                        updateStatusMessage = status,
                    )
                },
                onFailure = { err ->
                    mutableState.value = mutableState.value.copy(
                        isCheckingUpdate = false,
                        availableRelease = null,
                        updateStatusMessage = err.message ?: "Unable to check GitHub Releases.",
                    )
                },
            )
        }
    }

    fun downloadAndInstallUpdate(context: Context) {
        val release = mutableState.value.availableRelease
        val apkUrl = release?.downloadUrl
        if (apkUrl.isNullOrBlank()) {
            mutableState.value = mutableState.value.copy(
                updateStatusMessage = "No downloadable .apk asset found in that release.",
            )
            return
        }
        if (mutableState.value.isDownloadingUpdate) return
        val appContext = context.applicationContext
        mutableState.value = mutableState.value.copy(
            isDownloadingUpdate = true,
            updateProgress = 0,
            updateStatusMessage = "Downloading v${release.version} APK...",
        )
        viewModelScope.launch {
            val dl = RemoteUpdater.downloadApk(appContext, apkUrl, release.assetName) { pct ->
                mutableState.value = mutableState.value.copy(updateProgress = pct)
            }
            dl.fold(
                onSuccess = { apkFile ->
                    val launched = RemoteUpdater.launchApkInstaller(appContext, apkFile)
                    val msg = when (launched) {
                        InstallLaunchResult.INSTALLER_LAUNCHED ->
                            "Update v${release.version} downloaded — confirm Android installer prompt."
                        InstallLaunchResult.NEEDS_UNKNOWN_SOURCES_PERMISSION ->
                            "Allow 'Install unknown apps' for PC Connect, then tap Download & Install again."
                        InstallLaunchResult.FAILED ->
                            "Downloaded to ${apkFile.name}, but Android could not open package installer."
                    }
                    mutableState.value = mutableState.value.copy(
                        isDownloadingUpdate = false,
                        updateProgress = 100,
                        updateStatusMessage = msg,
                    )
                },
                onFailure = { err ->
                    mutableState.value = mutableState.value.copy(
                        isDownloadingUpdate = false,
                        updateProgress = 0,
                        updateStatusMessage = err.message ?: "Failed to download update APK.",
                    )
                },
            )
        }
    }

    fun toggleTouchpadMode() {
        mutableState.value = mutableState.value.copy(isTouchpadMode = !mutableState.value.isTouchpadMode)
    }

    fun toggleFullscreenSession() {
        val nextFull = !mutableState.value.isFullscreenSession
        mutableState.value = mutableState.value.copy(
            isFullscreenSession = nextFull,
            isLandscapeSession = if (!nextFull) false else mutableState.value.isLandscapeSession,
        )
    }

    fun toggleLandscapeSession() {
        if (!mutableState.value.experimentalLandscapeEnabled) return
        val nextLandscape = !mutableState.value.isLandscapeSession
        mutableState.value = mutableState.value.copy(
            isLandscapeSession = nextLandscape,
            isFullscreenSession = nextLandscape,
        )
    }

    fun exitLandscapeSession() {
        if (!mutableState.value.isLandscapeSession) return
        mutableState.value = mutableState.value.copy(
            isLandscapeSession = false,
            isFullscreenSession = false,
        )
    }

    fun toggleViewOnlyMode() {
        mutableState.value = mutableState.value.copy(isViewOnlyMode = !mutableState.value.isViewOnlyMode)
    }

    fun setExperimentalLandscapeEnabled(enabled: Boolean) {
        themePreferences.saveExperimentalLandscape(enabled)
        mutableState.value = mutableState.value.copy(
            experimentalLandscapeEnabled = enabled,
            isLandscapeSession = if (enabled) mutableState.value.isLandscapeSession else false,
            isFullscreenSession = if (enabled) mutableState.value.isFullscreenSession else false,
        )
    }

    fun setExperimentalDirectTouchZoom(enabled: Boolean) {
        themePreferences.saveExperimentalDirectTouchZoom(enabled)
        mutableState.value = mutableState.value.copy(experimentalDirectTouchZoom = enabled)
    }

    fun openWalkthrough() {
        mutableState.value = mutableState.value.copy(
            showWalkthrough = true,
            walkthroughStep = 0,
        )
    }

    fun nextWalkthroughStep(totalSteps: Int) {
        val next = mutableState.value.walkthroughStep + 1
        if (next >= totalSteps) {
            completeWalkthrough()
        } else {
            mutableState.value = mutableState.value.copy(walkthroughStep = next)
        }
    }

    fun previousWalkthroughStep() {
        val prev = (mutableState.value.walkthroughStep - 1).coerceAtLeast(0)
        mutableState.value = mutableState.value.copy(walkthroughStep = prev)
    }

    fun completeWalkthrough() {
        themePreferences.saveHasSeenWalkthrough(true)
        mutableState.value = mutableState.value.copy(
            showWalkthrough = false,
            walkthroughStep = 0,
        )
    }

    fun toggleScreenSharePaused() {
        val next = !client.sessionState.value.isScreenSharePaused
        client.setScreenSharePaused(next, mutableState.value.streamQuality)
    }

    fun toggleAudioStreaming() {
        val next = !client.sessionState.value.isAudioStreamingEnabled
        client.setAudioStreamingEnabled(next, mutableState.value.streamQuality)
    }

    fun toggleClipboardSync() {
        val next = !client.sessionState.value.isClipboardSyncEnabled
        client.setClipboardSyncEnabled(next, mutableState.value.streamQuality)
    }

    fun toggleBatterySaverMode() {
        val next = !client.sessionState.value.isBatterySaverMode
        client.setBatterySaverMode(next, mutableState.value.streamQuality)
    }

    fun toggleKeepScreenAwake() {
        val next = !mutableState.value.keepScreenAwake
        themePreferences.saveKeepScreenAwake(next)
        mutableState.value = mutableState.value.copy(keepScreenAwake = next)
    }

    fun refreshSharedFiles() = client.requestSharedFiles()

    fun downloadSharedFile(fileName: String) = client.pullSharedFile(fileName)

    fun sendFileToPc(uri: Uri, contentResolver: android.content.ContentResolver) =
        client.pushFileToPc(uri, contentResolver)

    fun clearFileMessage() = client.clearFileMessage()

    fun openTroubleshoot(topic: TroubleshootTopic = TroubleshootTopic.LAN_DISCOVERY) {
        mutableState.value = mutableState.value.copy(
            section = AppSection.TROUBLESHOOT,
            activeTroubleshootTopic = topic,
            isLandscapeSession = false,
            isFullscreenSession = false,
        )
    }

    fun openTroubleshootForMessage(message: String?) {
        openTroubleshoot(inferTroubleshootTopic(message))
    }

    fun selectTroubleshootTopic(topic: TroubleshootTopic) {
        mutableState.value = mutableState.value.copy(activeTroubleshootTopic = topic)
    }

    fun runHostDiagnostic(hostId: String) {
        val host = mutableState.value.hosts.firstOrNull { it.id == hostId } ?: return
        if (mutableState.value.isRunningDiagnostic) return
        mutableState.value = mutableState.value.copy(
            isRunningDiagnostic = true,
            diagnosticMessage = if (host.transport == TransportKind.BLUETOOTH) {
                "Testing Bluetooth RFCOMM on ${host.bluetoothAddress ?: host.address}…"
            } else {
                "Testing TCP ${host.effectiveControlPort()} & TLS on ${host.address}…"
            },
            diagnosticSuggestRepair = false,
        )
        viewModelScope.launch {
            when (val outcome = client.runConnectionDiagnostic(host)) {
                is DiagnosticOutcome.Healthy -> {
                    mutableState.value = mutableState.value.copy(
                        isRunningDiagnostic = false,
                        diagnosticMessage = outcome.message,
                        diagnosticSuggestRepair = false,
                    )
                }
                is DiagnosticOutcome.CertificateChanged -> {
                    mutableState.value = mutableState.value.copy(
                        isRunningDiagnostic = false,
                        diagnosticMessage = outcome.message,
                        diagnosticSuggestRepair = true,
                        activeTroubleshootTopic = TroubleshootTopic.PAIRING_AUTH,
                    )
                }
                is DiagnosticOutcome.Unreachable -> {
                    mutableState.value = mutableState.value.copy(
                        isRunningDiagnostic = false,
                        diagnosticMessage = outcome.message,
                        diagnosticSuggestRepair = false,
                        activeTroubleshootTopic = TroubleshootTopic.CONNECTION_ERROR,
                    )
                }
            }
        }
    }

    fun sendMouse(action: String, nx: Double? = null, ny: Double? = null, button: Int = 0, delta: Int = 0) {
        if (mutableState.value.isViewOnlyMode) return
        client.sendMouse(action, nx, ny, button, delta)
    }

    fun sendKey(keyCode: Int, shift: Boolean = false, ctrl: Boolean = false, alt: Boolean = false, meta: Boolean = false) {
        if (mutableState.value.isViewOnlyMode) return
        client.sendKey(keyCode, shift, ctrl, alt, meta)
    }

    fun sendUnicodeText(text: String) {
        if (mutableState.value.isViewOnlyMode) return
        client.sendUnicodeText(text)
    }

    fun triggerCustomShortcut(shortcut: CustomShortcut) {
        sendKey(shortcut.keyCode, shortcut.shift, shortcut.ctrl, shortcut.alt, shortcut.meta)
    }

    fun addCustomShortcut(
        label: String,
        keyCode: Int,
        keyName: String,
        ctrl: Boolean,
        alt: Boolean,
        shift: Boolean,
        meta: Boolean,
    ) {
        val trimmed = label.trim().takeIf { it.isNotBlank() } ?: return
        val next = mutableState.value.customShortcuts + CustomShortcut(
            label = trimmed,
            keyCode = keyCode,
            keyName = keyName,
            ctrl = ctrl,
            alt = alt,
            shift = shift,
            meta = meta,
        )
        themePreferences.saveCustomShortcuts(next)
        mutableState.value = mutableState.value.copy(customShortcuts = next)
    }

    fun removeCustomShortcut(id: String) {
        val next = mutableState.value.customShortcuts.filterNot { it.id == id }
        themePreferences.saveCustomShortcuts(next)
        mutableState.value = mutableState.value.copy(customShortcuts = next)
    }

    fun resetCustomShortcuts() {
        val defaults = WindowsKeyCatalog.defaultCustomShortcuts
        themePreferences.saveCustomShortcuts(defaults)
        mutableState.value = mutableState.value.copy(customShortcuts = defaults)
    }

    fun rotatePhoneHostPin() = PhoneHostEngine.rotatePin()

    fun decidePhoneViewerRequest(accepted: Boolean) = PhoneHostEngine.decidePendingRequest(accepted)

    fun revokeVerifiedPhoneViewer(viewerId: String) = PhoneHostEngine.revokeVerifiedViewer(viewerId)

    fun setAutoApproveVerifiedViewers(enabled: Boolean) =
        PhoneHostEngine.setAutoApproveVerifiedViewers(enabled)

    fun onLocalClipboardChanged(text: String) {
        if (text.isEmpty() || text == lastClipboardText) return
        lastClipboardText = text
        client.sendClipboard(text)
    }

    fun viewHost(hostId: String) {
        if (mutableState.value.hosts.none { it.id == hostId }) return
        mutableState.value = mutableState.value.copy(
            selectedHostId = hostId,
            section = AppSection.SESSION,
        )
    }

    fun selectHostForSession(hostId: String?) {
        if (hostId != null && mutableState.value.hosts.none { it.id == hostId }) return
        mutableState.value = mutableState.value.copy(selectedHostId = hostId)
    }

    fun selectSection(section: AppSection) {
        mutableState.value = mutableState.value.copy(
            section = section,
            isLandscapeSession = if (section == AppSection.SESSION) mutableState.value.isLandscapeSession else false,
            isFullscreenSession = if (section == AppSection.SESSION) mutableState.value.isFullscreenSession else false,
        )
    }

    fun setThemeMode(mode: ThemeMode) {
        if (mutableState.value.themeMode == mode) return
        themePreferences.saveThemeMode(mode)
        mutableState.value = mutableState.value.copy(themeMode = mode)
    }

    fun cycleThemeMode() {
        val next = when (mutableState.value.themeMode) {
            ThemeMode.SYSTEM -> ThemeMode.LIGHT
            ThemeMode.LIGHT -> ThemeMode.DARK
            ThemeMode.DARK -> ThemeMode.SYSTEM
        }
        setThemeMode(next)
    }

    fun setThemeStyle(style: ThemeStyle) {
        if (mutableState.value.themeStyle == style) return
        themePreferences.saveThemeStyle(style)
        mutableState.value = mutableState.value.copy(themeStyle = style)
    }

    fun cycleThemeStyle() {
        val styles = ThemeStyle.entries
        val next = styles[(styles.indexOf(mutableState.value.themeStyle) + 1) % styles.size]
        setThemeStyle(next)
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        themePreferences.saveNotificationsEnabled(enabled)
        mutableState.value = mutableState.value.copy(notificationsEnabled = enabled)
        if (!enabled) {
            notificationDispatcher?.clearLiveSessionNotification()
        }
    }

    fun setCompactLayout(compact: Boolean) {
        themePreferences.saveCompactLayout(compact)
        mutableState.value = mutableState.value.copy(compactLayout = compact)
    }

    fun setAutoOpenSession(autoOpen: Boolean) {
        themePreferences.saveAutoOpenSession(autoOpen)
        mutableState.value = mutableState.value.copy(autoOpenSession = autoOpen)
    }

    fun openNotificationCenter() {
        mutableState.value = mutableState.value.copy(
            showNotificationCenter = true,
            notifications = mutableState.value.notifications.map { it.copy(isRead = true) },
        )
    }

    fun dismissNotificationCenter() {
        mutableState.value = mutableState.value.copy(showNotificationCenter = false)
    }

    fun clearNotifications() {
        mutableState.value = mutableState.value.copy(notifications = emptyList())
    }

    fun recordNotification(
        title: String,
        body: String,
        category: NotificationCategory,
        troubleshootTopic: TroubleshootTopic? = null,
        pushOsAlert: Boolean = false,
    ) {
        val entry = AppNotificationEntry(
            title = title,
            body = body,
            category = category,
            troubleshootTopic = troubleshootTopic,
            isRead = mutableState.value.showNotificationCenter,
        )
        val updated = (listOf(entry) + mutableState.value.notifications).take(30)
        mutableState.value = mutableState.value.copy(notifications = updated)
        if (pushOsAlert && mutableState.value.notificationsEnabled) {
            notificationDispatcher?.postAlertNotification(title, body, category)
        }
    }

    override fun onCleared() {
        observerScope.cancel()
        client.disconnect()
        super.onCleared()
    }

    private fun hasDuplicateEndpoint(candidate: PcHost, excludeId: String? = null): Boolean {
        return mutableState.value.hosts.any { existing ->
            if (existing.id == excludeId || existing.transport != candidate.transport) {
                false
            } else if (candidate.transport == TransportKind.BLUETOOTH) {
                (existing.bluetoothAddress ?: existing.address).equals(
                    candidate.bluetoothAddress ?: candidate.address,
                    ignoreCase = true,
                )
            } else {
                existing.address.equals(candidate.address, ignoreCase = true) &&
                    existing.effectiveControlPort() == candidate.effectiveControlPort()
            }
        }
    }

    companion object {
        fun inferTroubleshootTopic(message: String?): TroubleshootTopic {
            val text = message.orEmpty().lowercase()
            return when {
                "revoked" in text || "pin" in text || "pair" in text ||
                    "certificate" in text || "fingerprint" in text || "tls" in text ->
                    TroubleshootTopic.PAIRING_AUTH
                "file" in text || "checksum" in text || "download" in text ->
                    TroubleshootTopic.FILE_SAVE
                "discover" in text || "no pcs responded" in text || "scan" in text ->
                    TroubleshootTopic.LAN_DISCOVERY
                "bluetooth" in text || "rfcomm" in text ||
                    "refused" in text || "timed out" in text || "unreachable" in text ||
                    "busy" in text || "active" in text || "connect" in text ->
                    TroubleshootTopic.CONNECTION_ERROR
                else -> TroubleshootTopic.CONNECTION_ERROR
            }
        }

        fun factory(application: Application) = object : androidx.lifecycle.ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(MainViewModel::class.java))
                PhoneHostEngine.initialize(application)
                val repository = SharedPreferencesPcHostRepository(application)
                val clipboard = application.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                return MainViewModel(
                    repository = repository,
                    themePreferences = repository,
                    phoneFileStore = AndroidPhoneFileStore(application),
                    bluetoothConnector = { address ->
                        BluetoothTransportHelper.connectRfcommSocket(application, address)
                    },
                    notificationDispatcher = AndroidNotificationDispatcher(application),
                    onApplyRemoteClipboard = { text ->
                        clipboard?.setPrimaryClip(ClipData.newPlainText("PC Connect", text))
                    },
                ) as T
            }
        }
    }
}
