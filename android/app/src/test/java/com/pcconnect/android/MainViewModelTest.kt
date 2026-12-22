package com.pcconnect.android

import com.pcconnect.android.data.AndroidPhoneFileStore
import com.pcconnect.android.data.PcHostRepository
import com.pcconnect.android.data.StreamQualityPreset
import com.pcconnect.android.data.ThemeMode
import com.pcconnect.android.data.ThemePreferenceRepository
import com.pcconnect.android.data.ThemeStyle
import com.pcconnect.android.model.CustomShortcut
import com.pcconnect.android.model.DiscoveredPc
import com.pcconnect.android.model.PcHost
import com.pcconnect.android.model.TransportKind
import com.pcconnect.android.model.WindowsKeyCatalog
import com.pcconnect.android.network.BluetoothBondedPc
import com.pcconnect.android.network.BluetoothQueryResult
import com.pcconnect.android.network.ProtocolCodec
import com.pcconnect.android.notifications.AppNotificationEntry
import com.pcconnect.android.notifications.NotificationCategory
import com.pcconnect.android.notifications.NotificationDispatcher
import com.pcconnect.android.ui.ThemeCatalog
import com.pcconnect.android.update.RemoteUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

private class FakeHostRepository(
    initialHosts: List<PcHost> = emptyList(),
    initialTheme: ThemeMode = ThemeMode.SYSTEM,
) : PcHostRepository, ThemePreferenceRepository {
    var hosts: List<PcHost> = initialHosts
    var themeMode: ThemeMode = initialTheme
    var themeStyle: ThemeStyle = ThemeStyle.NEON_TECH
    var notificationsEnabled: Boolean = true
    var compactLayout: Boolean = false
    var autoOpenSession: Boolean = true
    var customShortcuts: List<CustomShortcut> = WindowsKeyCatalog.defaultCustomShortcuts
    var streamQuality: StreamQualityPreset = StreamQualityPreset.BALANCED
    var hasSeenWalkthrough: Boolean = true
    var experimentalLandscape: Boolean = true
    var experimentalDirectTouchZoom: Boolean = true
    var keepScreenAwake: Boolean = true
    var confirmOnLeave: Boolean = true
    var updateRepo: String = ThemePreferenceRepository.DEFAULT_UPDATE_REPO
    var deviceId: String = "test-device-id"

    override fun loadHosts(): List<PcHost> = hosts
    override fun saveHosts(hosts: List<PcHost>) {
        this.hosts = hosts
    }

    override fun loadOrCreateDeviceId(): String = deviceId

    override fun loadThemeMode(): ThemeMode = themeMode
    override fun saveThemeMode(mode: ThemeMode) {
        this.themeMode = mode
    }

    override fun loadThemeStyle(): ThemeStyle = themeStyle
    override fun saveThemeStyle(style: ThemeStyle) {
        this.themeStyle = style
    }

    override fun loadNotificationsEnabled(): Boolean = notificationsEnabled
    override fun saveNotificationsEnabled(enabled: Boolean) {
        this.notificationsEnabled = enabled
    }

    override fun loadCompactLayout(): Boolean = compactLayout
    override fun saveCompactLayout(enabled: Boolean) {
        this.compactLayout = enabled
    }

    override fun loadAutoOpenSession(): Boolean = autoOpenSession
    override fun saveAutoOpenSession(enabled: Boolean) {
        this.autoOpenSession = enabled
    }

    override fun loadCustomShortcuts(): List<CustomShortcut> = customShortcuts
    override fun saveCustomShortcuts(shortcuts: List<CustomShortcut>) {
        this.customShortcuts = shortcuts
    }

    override fun loadStreamQuality(): StreamQualityPreset = streamQuality
    override fun saveStreamQuality(preset: StreamQualityPreset) {
        this.streamQuality = preset
    }

    override fun loadHasSeenWalkthrough(): Boolean = hasSeenWalkthrough
    override fun saveHasSeenWalkthrough(seen: Boolean) {
        this.hasSeenWalkthrough = seen
    }

    override fun loadExperimentalLandscape(): Boolean = experimentalLandscape
    override fun saveExperimentalLandscape(enabled: Boolean) {
        this.experimentalLandscape = enabled
    }

    override fun loadExperimentalDirectTouchZoom(): Boolean = experimentalDirectTouchZoom
    override fun saveExperimentalDirectTouchZoom(enabled: Boolean) {
        this.experimentalDirectTouchZoom = enabled
    }

    override fun loadKeepScreenAwake(): Boolean = keepScreenAwake
    override fun saveKeepScreenAwake(enabled: Boolean) {
        this.keepScreenAwake = enabled
    }

    override fun loadConfirmOnLeave(): Boolean = confirmOnLeave
    override fun saveConfirmOnLeave(enabled: Boolean) {
        this.confirmOnLeave = enabled
    }

    override fun loadUpdateRepo(): String = updateRepo
    override fun saveUpdateRepo(repo: String) {
        this.updateRepo = repo.trim().ifBlank { ThemePreferenceRepository.DEFAULT_UPDATE_REPO }
    }
}

class MainViewModelTest {
    @Test
    fun addHostRejectsDuplicatesAndPersistsValidHost() {
        val repo = FakeHostRepository()
        val vm = MainViewModel(repo, repo)

        assertNull(vm.addHost("Office", "192.168.1.10", "48251"))
        assertEquals(1, vm.state.value.hosts.size)
        assertEquals(1, repo.hosts.size)

        val dupError = vm.addHost("Duplicate", "192.168.1.10", "")
        assertNotNull(dupError)
        assertEquals(1, vm.state.value.hosts.size)
    }

    @Test
    fun updateHostPreservesIdAndRejectsCrossHostDuplicate() {
        val first = PcHost(id = "id-1", name = "One", address = "pc1.local", port = null)
        val second = PcHost(id = "id-2", name = "Two", address = "pc2.local", port = 49000)
        val repo = FakeHostRepository(initialHosts = listOf(first, second))
        val vm = MainViewModel(repo, repo)

        assertNull(vm.updateHost("id-1", "One Renamed", "pc1.local", "48251"))
        assertEquals("One Renamed", vm.state.value.hosts.first().name)
        assertEquals(48251, vm.state.value.hosts.first().port)

        val collision = vm.updateHost("id-1", "Conflict", "PC2.LOCAL", "49000")
        assertNotNull(collision)
    }

    @Test
    fun removeAndRestoreHostUpdatesSelectionAndRepository() {
        val host = PcHost(id = "id-1", name = "Workstation", address = "10.0.0.5", port = null)
        val repo = FakeHostRepository(initialHosts = listOf(host))
        val vm = MainViewModel(repo, repo)

        vm.viewHost("id-1")
        assertEquals("id-1", vm.state.value.selectedHostId)
        assertEquals(AppSection.SESSION, vm.state.value.section)

        val removed = vm.removeHost("id-1")
        assertEquals(host, removed)
        assertEquals(0, vm.state.value.hosts.size)
        assertNull(vm.state.value.selectedHostId)

        vm.restoreHost(host)
        assertEquals(1, vm.state.value.hosts.size)
    }

    @Test
    fun discoveredPcUpsertsAndPinsFingerprint() {
        val repo = FakeHostRepository()
        val vm = MainViewModel(repo, repo)
        val discovered = DiscoveredPc(
            hostId = "win-1",
            name = "Gaming-PC",
            address = "192.168.1.44",
            controlPort = 48251,
            mediaPort = 48252,
            certSha256 = "0123456789ABCDEF0123456789ABCDEF",
        )

        val saved = vm.addOrSelectDiscoveredPc(discovered)
        assertEquals("Gaming-PC", saved.name)
        assertEquals("0123456789ABCDEF0123456789ABCDEF", saved.certSha256)
        assertEquals(1, vm.state.value.hosts.size)

        val updated = vm.addOrSelectDiscoveredPc(discovered.copy(address = "192.168.1.45"))
        assertEquals(1, vm.state.value.hosts.size)
        assertEquals("192.168.1.45", updated.address)
    }

    @Test
    fun pairingRejectsMalformedPinImmediately() {
        val host = PcHost(id = "id-1", name = "Desk", address = "192.168.1.10")
        val repo = FakeHostRepository(initialHosts = listOf(host))
        val vm = MainViewModel(repo, repo)

        vm.openPairing("id-1")
        vm.submitPairing("id-1", "123")
        assertNotNull(vm.state.value.pairingError)
    }

    @Test
    fun themeModeCyclesAndPersists() {
        val repo = FakeHostRepository(initialTheme = ThemeMode.SYSTEM)
        val vm = MainViewModel(repo, repo)

        assertEquals(ThemeMode.SYSTEM, vm.state.value.themeMode)
        vm.cycleThemeMode()
        assertEquals(ThemeMode.LIGHT, vm.state.value.themeMode)
        assertEquals(ThemeMode.LIGHT, repo.themeMode)

        vm.cycleThemeMode()
        assertEquals(ThemeMode.DARK, vm.state.value.themeMode)
        assertEquals(ThemeMode.DARK, repo.themeMode)

        vm.cycleThemeMode()
        assertEquals(ThemeMode.SYSTEM, vm.state.value.themeMode)
    }

    @Test
    fun unpairAndStreamQualityPersistCleanly() {
        val paired = PcHost(
            id = "id-1",
            name = "WorkPC",
            address = "192.168.1.50",
            hostId = "win-50",
            certSha256 = "AABBCC",
            authToken = "tok-123",
        )
        val repo = FakeHostRepository(initialHosts = listOf(paired))
        val vm = MainViewModel(repo, repo)

        vm.setStreamQuality(StreamQualityPreset.SHARP)
        assertEquals(StreamQualityPreset.SHARP, vm.state.value.streamQuality)
        assertEquals(StreamQualityPreset.SHARP, repo.streamQuality)

        vm.unpairHost("id-1")
        assertEquals(false, vm.state.value.hosts.first().isPaired)
        assertEquals("192.168.1.50", vm.state.value.hosts.first().address)
    }

    @Test
    fun walkthroughAndExperimentalLandscapeBehaveSafely() {
        val repo = FakeHostRepository().apply { hasSeenWalkthrough = false }
        val vm = MainViewModel(repo, repo)

        assertEquals(true, vm.state.value.showWalkthrough)
        vm.nextWalkthroughStep(5)
        assertEquals(1, vm.state.value.walkthroughStep)
        vm.previousWalkthroughStep()
        assertEquals(0, vm.state.value.walkthroughStep)
        vm.completeWalkthrough()
        assertEquals(false, vm.state.value.showWalkthrough)
        assertEquals(true, repo.hasSeenWalkthrough)

        vm.selectSection(AppSection.SESSION)
        vm.toggleLandscapeSession()
        assertEquals(true, vm.state.value.isLandscapeSession)

        // Leaving Session exits landscape safely
        vm.selectSection(AppSection.HOSTS)
        assertEquals(false, vm.state.value.isLandscapeSession)

        // Disabling experimental landscape prevents toggling into landscape
        vm.setExperimentalLandscapeEnabled(false)
        assertEquals(false, repo.experimentalLandscape)
        vm.selectSection(AppSection.SESSION)
        vm.toggleLandscapeSession()
        assertEquals(false, vm.state.value.isLandscapeSession)

        vm.toggleViewOnlyMode()
        assertEquals(true, vm.state.value.isViewOnlyMode)

        vm.setExperimentalDirectTouchZoom(false)
        assertEquals(false, repo.experimentalDirectTouchZoom)
    }

    @Test
    fun batterySaverOptionsAndFileNameSanitizationWork() {
        val repo = FakeHostRepository()
        val vm = MainViewModel(repo, repo)

        vm.toggleScreenSharePaused()
        assertEquals(true, vm.sessionState.value.isScreenSharePaused)

        vm.toggleBatterySaverMode()
        assertEquals(true, vm.sessionState.value.isBatterySaverMode)
        assertEquals(false, vm.sessionState.value.isAudioStreamingEnabled)

        vm.toggleClipboardSync()
        assertEquals(false, vm.sessionState.value.isClipboardSyncEnabled)

        vm.toggleKeepScreenAwake()
        assertEquals(false, vm.state.value.keepScreenAwake)
        assertEquals(false, repo.keepScreenAwake)

        assertEquals("report.pdf", AndroidPhoneFileStore.sanitizeFileName("../../secret/report.pdf"))
        assertEquals("my_file_.txt", AndroidPhoneFileStore.sanitizeFileName("my:file*.txt"))
    }

    @Test
    fun troubleshootRoutingInfersTopicsAndExitsLandscape() {
        val repo = FakeHostRepository()
        val vm = MainViewModel(repo, repo)

        assertEquals(TroubleshootTopic.PAIRING_AUTH, MainViewModel.inferTroubleshootTopic("Device token was revoked"))
        assertEquals(TroubleshootTopic.LAN_DISCOVERY, MainViewModel.inferTroubleshootTopic("No PCs responded."))
        assertEquals(TroubleshootTopic.CONNECTION_ERROR, MainViewModel.inferTroubleshootTopic("Connection refused by host"))
        assertEquals(TroubleshootTopic.FILE_SAVE, MainViewModel.inferTroubleshootTopic("Checksum mismatch on file"))

        vm.selectSection(AppSection.SESSION)
        vm.toggleLandscapeSession()
        assertEquals(true, vm.state.value.isLandscapeSession)

        vm.openTroubleshootForMessage("Host TLS certificate changed")
        assertEquals(AppSection.TROUBLESHOOT, vm.state.value.section)
        assertEquals(TroubleshootTopic.PAIRING_AUTH, vm.state.value.activeTroubleshootTopic)
        assertEquals(false, vm.state.value.isLandscapeSession)
        assertEquals(TroubleshootTopic.CONNECTION_ERROR, MainViewModel.inferTroubleshootTopic("Bluetooth RFCOMM timed out"))
    }

    @Test
    fun bluetoothHostAddDeduplicateAndPairingStateWork() {
        val repo = FakeHostRepository()
        val vm = MainViewModel(repo, repo)

        vm.openBluetoothPicker()
        assertEquals(true, vm.state.value.showBluetoothPicker)
        vm.applyBluetoothQueryResult(
            BluetoothQueryResult.Ready(
                listOf(BluetoothBondedPc(name = "Studio-PC", address = "AA:BB:CC:11:22:33")),
            ),
        )
        assertEquals(1, vm.state.value.bluetoothDevices.size)

        val first = vm.addOrSelectBluetoothPc(BluetoothBondedPc(name = "Studio-PC", address = "AA:BB:CC:11:22:33"))
        assertEquals(TransportKind.BLUETOOTH, first.transport)
        assertEquals("AA:BB:CC:11:22:33", first.bluetoothAddress)
        assertEquals(false, first.isPaired)
        assertEquals(false, vm.state.value.showBluetoothPicker)
        assertEquals("Bluetooth · AA:BB:CC:11:22:33", first.endpointLabel())

        // Adding the same Bluetooth address again updates in place without duplicating
        val second = vm.addOrSelectBluetoothPc(BluetoothBondedPc(name = "Studio-PC-Renamed", address = "aa:bb:cc:11:22:33"))
        assertEquals(1, vm.state.value.hosts.size)
        assertEquals(first.id, second.id)
        assertEquals("Studio-PC-Renamed", vm.state.value.hosts.first().name)
        assertEquals(true, second.copy(authToken = "bt-token-1").isPaired)
    }

    @Test
    fun sevenThemesLightDarkAndNotificationsWork() {
        assertEquals(7, ThemeStyle.entries.size)
        ThemeStyle.entries.forEach { style ->
            val light = ThemeCatalog.paletteFor(style, isDark = false)
            val dark = ThemeCatalog.paletteFor(style, isDark = true)
            assertEquals(false, light.isDark)
            assertEquals(true, dark.isDark)
        }

        val alertsPosted = mutableListOf<String>()
        var liveCleared = 0
        val dispatcher = object : NotificationDispatcher {
            override fun updateLiveSessionNotification(title: String, body: String, isConnected: Boolean) = Unit
            override fun clearLiveSessionNotification() {
                liveCleared++
            }
            override fun postAlertNotification(title: String, body: String, category: NotificationCategory) {
                alertsPosted += "$title:$body"
            }
        }

        val repo = FakeHostRepository()
        val vm = MainViewModel(repo, repo, notificationDispatcher = dispatcher)

        // Cycle through all 7 themes and back to NEON_TECH
        val seen = mutableSetOf(vm.state.value.themeStyle)
        repeat(7) {
            vm.cycleThemeStyle()
            seen += vm.state.value.themeStyle
        }
        assertEquals(7, seen.size)
        assertEquals(ThemeStyle.NEON_TECH, vm.state.value.themeStyle)

        vm.setThemeStyle(ThemeStyle.EMERALD_PULSE)
        assertEquals(ThemeStyle.EMERALD_PULSE, repo.themeStyle)

        vm.setCompactLayout(true)
        vm.setAutoOpenSession(false)
        assertEquals(true, repo.compactLayout)
        assertEquals(false, repo.autoOpenSession)

        vm.recordNotification(
            title = "Paired",
            body = "WorkPC verified",
            category = NotificationCategory.PAIRING,
            pushOsAlert = true,
        )
        assertEquals(1, vm.state.value.notifications.count { !it.isRead })
        assertEquals(1, alertsPosted.size)

        vm.openNotificationCenter()
        assertEquals(true, vm.state.value.showNotificationCenter)
        assertEquals(0, vm.state.value.notifications.count { !it.isRead })

        vm.setNotificationsEnabled(false)
        assertEquals(false, repo.notificationsEnabled)
        assertEquals(1, liveCleared)

        vm.clearNotifications()
        assertEquals(0, vm.state.value.notifications.size)
    }

    @Test
    fun functionKeysAndCustomShortcutsPersistCleanly() {
        assertEquals(12, WindowsKeyCatalog.functionKeys.size)
        val f4 = WindowsKeyCatalog.functionKeys.first { it.label == "F4" }
        assertEquals(0x73, f4.vkCode)

        val repo = FakeHostRepository()
        val vm = MainViewModel(repo, repo)
        val initialCount = vm.state.value.customShortcuts.size
        assertEquals(true, vm.state.value.customShortcuts.any { it.comboDisplay() == "Alt+F4" })

        vm.addCustomShortcut(
            label = "New Tab",
            keyCode = 'T'.code,
            keyName = "T",
            ctrl = true,
            alt = false,
            shift = true,
            meta = false,
        )
        assertEquals(initialCount + 1, vm.state.value.customShortcuts.size)
        val added = vm.state.value.customShortcuts.last()
        assertEquals("Ctrl+Shift+T", added.comboDisplay())
        assertEquals(initialCount + 1, repo.customShortcuts.size)

        vm.removeCustomShortcut(added.id)
        assertEquals(initialCount, vm.state.value.customShortcuts.size)

        vm.resetCustomShortcuts()
        assertEquals(WindowsKeyCatalog.defaultCustomShortcuts.size, vm.state.value.customShortcuts.size)
    }

    @Test
    fun followSystemConfirmOnLeaveAndRemoteUpdaterHelpersWork() {
        assertEquals("Follow System", ThemeMode.SYSTEM.label)

        val repo = FakeHostRepository()
        val vm = MainViewModel(repo, repo)
        assertEquals(true, vm.state.value.confirmOnLeave)
        assertEquals(ThemePreferenceRepository.DEFAULT_UPDATE_REPO, vm.state.value.updateRepo)

        vm.setConfirmOnLeave(false)
        assertEquals(false, repo.confirmOnLeave)
        assertEquals(false, vm.state.value.confirmOnLeave)

        vm.setUpdateRepo("1149CipherX/NOVA")
        assertEquals("1149CipherX/NOVA", repo.updateRepo)
        assertEquals("1149CipherX/PC-Connect", RemoteUpdater.normalizeRepoSlug("https://github.com/1149CipherX/PC-Connect/"))
        assertEquals("1149CipherX/PC-Connect", RemoteUpdater.normalizeRepoSlug("https://github.com/1149CipherX/PC-Connect.git"))
        assertEquals("1149CipherX/NOVA", RemoteUpdater.normalizeRepoSlug("1149CipherX/NOVA"))
        assertEquals(RemoteUpdater.DEFAULT_REPO_SLUG, RemoteUpdater.normalizeRepoSlug("invalid"))

        assertEquals(true, RemoteUpdater.isRemoteNewer("v1.2.0", "1.1.0"))
        assertEquals(true, RemoteUpdater.isRemoteNewer("1.1.1", "1.1.0"))
        assertEquals(false, RemoteUpdater.isRemoteNewer("v1.1.0", "1.1.0"))
        assertEquals(false, RemoteUpdater.isRemoteNewer("1.0.9", "1.1.0"))

        assertEquals("https://github.com/1149CipherX", RemoteUpdater.URL_GITHUB_PROFILE)
        assertEquals("https://github.com/1149CipherX", RemoteUpdater.URL_SUPPORT)
        assertEquals("https://github.com/1149CipherX/NOVA", RemoteUpdater.URL_PROJECT_NOVA)
        assertEquals("https://github.com/1149CipherX/mini-projects", RemoteUpdater.URL_PROJECT_MINI)
    }

    @Test
    fun protocolFileFramePayloadsRoundTripCleanly() {
        val sample = "hello-pc".toByteArray(Charsets.UTF_8)
        val chunkPayload = ProtocolCodec.buildFileChunkPayload("file-42", 128L, sample, sample.size)
        val decodedChunk = ProtocolCodec.readMediaFrame(
            java.io.ByteArrayInputStream(
                java.nio.ByteBuffer.allocate(5 + chunkPayload.size)
                    .order(java.nio.ByteOrder.BIG_ENDIAN)
                    .put(ProtocolCodec.FRAME_FILE_CHUNK)
                    .putInt(chunkPayload.size)
                    .put(chunkPayload)
                    .array(),
            ),
        ) as ProtocolCodec.MediaPacket.FileChunk
        assertEquals("file-42", decodedChunk.fileId)
        assertEquals(128L, decodedChunk.offset)
        assertEquals("hello-pc", String(decodedChunk.data, Charsets.UTF_8))

        val sha = "A".repeat(64)
        val donePayload = ProtocolCodec.buildFileCompletePayload("file-42", sha)
        val decodedDone = ProtocolCodec.readMediaFrame(
            java.io.ByteArrayInputStream(
                java.nio.ByteBuffer.allocate(5 + donePayload.size)
                    .order(java.nio.ByteOrder.BIG_ENDIAN)
                    .put(ProtocolCodec.FRAME_FILE_COMPLETE)
                    .putInt(donePayload.size)
                    .put(donePayload)
                    .array(),
            ),
        ) as ProtocolCodec.MediaPacket.FileComplete
        assertEquals("file-42", decodedDone.fileId)
        assertEquals(sha, decodedDone.sha256Hex)
    }
}
