package com.pcconnect.android

import com.pcconnect.android.data.AndroidPhoneFileStore
import com.pcconnect.android.data.PcHostRepository
import com.pcconnect.android.data.StreamQualityPreset
import com.pcconnect.android.data.ThemeMode
import com.pcconnect.android.data.ThemePreferenceRepository
import com.pcconnect.android.model.DiscoveredPc
import com.pcconnect.android.model.PcHost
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
    var streamQuality: StreamQualityPreset = StreamQualityPreset.BALANCED
    var hasSeenWalkthrough: Boolean = true
    var experimentalLandscape: Boolean = true
    var experimentalDirectTouchZoom: Boolean = true
    var keepScreenAwake: Boolean = true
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
    }
}
