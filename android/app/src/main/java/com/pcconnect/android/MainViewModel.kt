package com.pcconnect.android

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.viewModelScope
import com.pcconnect.android.data.AndroidPhoneFileStore
import com.pcconnect.android.data.PcHostRepository
import com.pcconnect.android.data.PhoneFileStore
import com.pcconnect.android.data.SharedPreferencesPcHostRepository
import com.pcconnect.android.data.StreamQualityPreset
import com.pcconnect.android.data.ThemeMode
import com.pcconnect.android.data.ThemePreferenceRepository
import com.pcconnect.android.model.DiscoveredPc
import com.pcconnect.android.model.HostInputField
import com.pcconnect.android.model.HostParseResult
import com.pcconnect.android.model.PcHost
import com.pcconnect.android.model.PcHostInput
import com.pcconnect.android.model.ProtocolDefaults
import com.pcconnect.android.network.ConnectionState
import com.pcconnect.android.network.DiagnosticOutcome
import com.pcconnect.android.network.LanDiscoveryClient
import com.pcconnect.android.network.LiveSessionSnapshot
import com.pcconnect.android.network.PairOutcome
import com.pcconnect.android.network.PcConnectClient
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
)

class MainViewModel(
    private val repository: PcHostRepository,
    private val themePreferences: ThemePreferenceRepository,
    private val discoverLan: suspend () -> List<DiscoveredPc> = { LanDiscoveryClient.discover() },
    private val phoneFileStore: PhoneFileStore? = null,
    private val onApplyRemoteClipboard: (String) -> Unit = {},
) : androidx.lifecycle.ViewModel() {

    private val deviceId: String = repository.loadOrCreateDeviceId()
    private val client = PcConnectClient(
        phoneFileStore = phoneFileStore,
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
            streamQuality = themePreferences.loadStreamQuality(),
            experimentalLandscapeEnabled = themePreferences.loadExperimentalLandscape(),
            experimentalDirectTouchZoom = themePreferences.loadExperimentalDirectTouchZoom(),
            keepScreenAwake = themePreferences.loadKeepScreenAwake(),
            showWalkthrough = !themePreferences.loadHasSeenWalkthrough(),
        ),
    )
    val state: StateFlow<PcConnectUiState> = mutableState.asStateFlow()
    val sessionState: StateFlow<LiveSessionSnapshot> = client.sessionState
    val latestFrame: StateFlow<Bitmap?> = client.latestFrame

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
            (pc.hostId.isNotBlank() && it.hostId == pc.hostId) ||
                (it.address.equals(pc.address, ignoreCase = true) && it.effectiveControlPort() == pc.controlPort)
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
            section = AppSection.SESSION,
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
        )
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
            diagnosticMessage = "Testing TCP ${host.effectiveControlPort()} & TLS on ${host.address}…",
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

    override fun onCleared() {
        client.disconnect()
        super.onCleared()
    }

    private fun hasDuplicateEndpoint(candidate: PcHost, excludeId: String? = null): Boolean {
        return mutableState.value.hosts.any { existing ->
            existing.id != excludeId &&
                existing.address.equals(candidate.address, ignoreCase = true) &&
                existing.effectiveControlPort() == candidate.effectiveControlPort()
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
                val repository = SharedPreferencesPcHostRepository(application)
                val clipboard = application.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                return MainViewModel(
                    repository = repository,
                    themePreferences = repository,
                    phoneFileStore = AndroidPhoneFileStore(application),
                    onApplyRemoteClipboard = { text ->
                        clipboard?.setPrimaryClip(ClipData.newPlainText("PC Connect", text))
                    },
                ) as T
            }
        }
    }
}
