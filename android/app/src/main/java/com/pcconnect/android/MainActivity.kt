package com.pcconnect.android

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pcconnect.android.data.StreamQualityPreset
import com.pcconnect.android.data.ThemeMode
import com.pcconnect.android.data.ThemeStyle
import com.pcconnect.android.model.CustomShortcut
import com.pcconnect.android.model.DiscoveredPc
import com.pcconnect.android.model.HostInputField
import com.pcconnect.android.model.PcHost
import com.pcconnect.android.model.TransportKind
import com.pcconnect.android.network.BluetoothBondedPc
import com.pcconnect.android.network.BluetoothTransportHelper
import com.pcconnect.android.network.ConnectionState
import com.pcconnect.android.network.LiveSessionSnapshot
import com.pcconnect.android.phonehost.PhoneHostSnapshot
import com.pcconnect.android.ui.BellIconButton
import com.pcconnect.android.ui.EnhancedKeyboardControlCard
import com.pcconnect.android.ui.HostsOverviewStrip
import com.pcconnect.android.ui.LiveTelemetryCard
import com.pcconnect.android.ui.NotificationCenterDialog
import com.pcconnect.android.ui.PcConnectPalette
import com.pcconnect.android.ui.PhoneOnWindowsCard
import com.pcconnect.android.ui.StepListVisualCard
import com.pcconnect.android.update.RemoteReleaseInfo
import com.pcconnect.android.update.RemoteUpdater
import com.pcconnect.android.ui.ThemeCatalog
import com.pcconnect.android.ui.ThemeStudioCard
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val model: MainViewModel = viewModel(factory = MainViewModel.factory(application))
            PCConnectApp(model)
        }
    }
}

@Composable
private fun rememberAnimatedPalette(target: PcConnectPalette): PcConnectPalette {
    val spec = tween<Color>(durationMillis = 280, easing = FastOutSlowInEasing)
    val bg by animateColorAsState(target.background, spec, label = "bg")
    val surface by animateColorAsState(target.surface, spec, label = "surface")
    val surfaceAlt by animateColorAsState(target.surfaceAlt, spec, label = "surfaceAlt")
    val primary by animateColorAsState(target.primary, spec, label = "primary")
    val nav by animateColorAsState(target.navContainer, spec, label = "nav")
    val ink by animateColorAsState(target.ink, spec, label = "ink")
    return target.copy(
        background = bg,
        surface = surface,
        surfaceAlt = surfaceAlt,
        primary = primary,
        navContainer = nav,
        ink = ink,
    )
}

@Composable
private fun PCConnectApp(viewModel: MainViewModel) {
    val state by viewModel.state.collectAsState()
    val session by viewModel.sessionState.collectAsState()
    val frame by viewModel.latestFrame.collectAsState()
    val phoneHost by viewModel.phoneHostState.collectAsState()
    val phoneAccessibilityReady by viewModel.phoneAccessibilityReady.collectAsState()

    val systemDark = isSystemInDarkTheme()
    val useDarkTheme = when (state.themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val palette = rememberAnimatedPalette(
        ThemeCatalog.paletteFor(state.themeStyle, useDarkTheme),
    )

    val hostsScroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }
    val sessionScroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }
    val troubleshootScroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }
    val settingsScroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }

    var showHostDialog by rememberSaveable { mutableStateOf(false) }
    var editingHostId by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val appContext = LocalContext.current

    val isLandscapeActive = state.section == AppSection.SESSION &&
        state.isLandscapeSession &&
        state.experimentalLandscapeEnabled

    ApplySystemBarColors(palette)
    ApplyLandscapeAndImmersive(isLandscapeActive = isLandscapeActive)
    ApplyKeepScreenOn(
        keepAwake = state.keepScreenAwake &&
            session.state == ConnectionState.CONNECTED &&
            !session.isScreenSharePaused,
    )
    BindClipboardSync(
        enabled = session.state == ConnectionState.CONNECTED &&
            session.capabilities.clipboardAllowed &&
            session.isClipboardSyncEnabled,
        onClipboardChanged = viewModel::onLocalClipboardChanged,
    )

    LaunchedEffect(session.lastFileMessage) {
        val msg = session.lastFileMessage ?: return@LaunchedEffect
        if (session.activeTransfer == null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearFileMessage()
        }
    }

    BackHandler(
        enabled = isLandscapeActive ||
            state.isFullscreenSession ||
            (state.section == AppSection.SESSION &&
                session.state != ConnectionState.DISCONNECTED &&
                state.confirmOnLeave),
    ) {
        if (isLandscapeActive) {
            viewModel.exitLandscapeSession()
        } else if (state.isFullscreenSession) {
            viewModel.toggleFullscreenSession()
        } else {
            viewModel.requestLeaveSession("Leave your active PC connection?")
        }
    }

    val colorScheme = if (useDarkTheme) {
        darkColorScheme(
            primary = palette.primary,
            onPrimary = palette.onPrimary,
            secondary = palette.secondary,
            background = palette.background,
            surface = palette.surface,
            surfaceVariant = palette.surfaceAlt,
            onBackground = palette.ink,
            onSurface = palette.ink,
            onSurfaceVariant = palette.muted,
            outline = palette.border,
            error = palette.dangerText,
        )
    } else {
        lightColorScheme(
            primary = palette.primary,
            onPrimary = palette.onPrimary,
            secondary = palette.secondary,
            background = palette.background,
            surface = palette.surface,
            surfaceVariant = palette.surfaceAlt,
            onBackground = palette.ink,
            onSurface = palette.ink,
            onSurfaceVariant = palette.muted,
            outline = palette.border,
            error = palette.dangerText,
        )
    }

    MaterialTheme(colorScheme = colorScheme) {
        Scaffold(
            containerColor = if (isLandscapeActive) Color(0xFF040810) else palette.background,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                if (!state.isFullscreenSession && !isLandscapeActive) {
                    AppBrandHeader(
                        palette = palette,
                        themeMode = state.themeMode,
                        themeStyle = state.themeStyle,
                        unreadNotifications = state.notifications.count { !it.isRead },
                        connectionState = session.state,
                        onOpenNotifications = viewModel::openNotificationCenter,
                        onCycleTheme = viewModel::cycleThemeMode,
                        onOpenWalkthrough = viewModel::openWalkthrough,
                    )
                }
            },
            bottomBar = {
                if (!state.isFullscreenSession && !isLandscapeActive) {
                    AppBottomChrome(
                        palette = palette,
                        currentSection = state.section,
                        onSelectSection = viewModel::selectSection,
                    )
                }
            },
        ) { innerPadding ->
            when (state.section) {
                AppSection.HOSTS -> HostsScreen(
                    hosts = state.hosts,
                    selectedHostId = state.selectedHostId,
                    discoveredPcs = state.discoveredPcs,
                    isScanningLan = state.isScanningLan,
                    scanStatusMessage = state.scanStatusMessage,
                    sessionState = session.state,
                    unreadAlerts = state.notifications.count { !it.isRead },
                    compactLayout = state.compactLayout,
                    phoneHost = phoneHost,
                    phoneAccessibilityReady = phoneAccessibilityReady,
                    palette = palette,
                    scrollState = hostsScroll,
                    modifier = Modifier.padding(innerPadding),
                    onScanLan = viewModel::scanLan,
                    onOpenBluetooth = viewModel::openBluetoothPicker,
                    onRotatePhonePin = viewModel::rotatePhoneHostPin,
                    onDecidePhoneViewer = viewModel::decidePhoneViewerRequest,
                    onRevokePhoneViewer = viewModel::revokeVerifiedPhoneViewer,
                    onToggleAutoApprovePhoneViewers = viewModel::setAutoApproveVerifiedViewers,
                    onSelectDiscovered = { discovered ->
                        val saved = viewModel.addOrSelectDiscoveredPc(discovered)
                        if (saved.isPaired) {
                            viewModel.connectHost(saved.id)
                        } else {
                            viewModel.openPairing(saved.id)
                        }
                    },
                    onAddHost = {
                        editingHostId = null
                        showHostDialog = true
                    },
                    onEditHost = { host ->
                        editingHostId = host.id
                        showHostDialog = true
                    },
                    onUnpairHost = { host ->
                        viewModel.unpairHost(host.id)
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar("Cleared pairing for ${host.name}")
                        }
                    },
                    onPairOrConnect = { host ->
                        if (host.isPaired) {
                            viewModel.connectHost(host.id)
                        } else {
                            viewModel.openPairing(host.id)
                        }
                    },
                    onRemoveHost = { hostId ->
                        val removed = viewModel.removeHost(hostId) ?: return@HostsScreen
                        coroutineScope.launch {
                            snackbarHostState.currentSnackbarData?.dismiss()
                            val result = snackbarHostState.showSnackbar(
                                message = "Removed ${removed.name}",
                                actionLabel = "Undo",
                                duration = SnackbarDuration.Short,
                            )
                            if (result == SnackbarResult.ActionPerformed) {
                                viewModel.restoreHost(removed)
                            }
                        }
                    },
                    onTroubleshootScan = { viewModel.openTroubleshoot(TroubleshootTopic.LAN_DISCOVERY) },
                )

                AppSection.SESSION -> SessionScreen(
                    host = state.hosts.firstOrNull { it.id == state.selectedHostId },
                    hosts = state.hosts,
                    session = session,
                    frame = frame,
                    isTouchpadMode = state.isTouchpadMode,
                    isFullscreen = state.isFullscreenSession,
                    isLandscape = isLandscapeActive,
                    isViewOnly = state.isViewOnlyMode,
                    experimentalLandscapeEnabled = state.experimentalLandscapeEnabled,
                    experimentalDirectTouchZoom = state.experimentalDirectTouchZoom,
                    streamQuality = state.streamQuality,
                    customShortcuts = state.customShortcuts,
                    palette = palette,
                    scrollState = sessionScroll,
                    modifier = if (isLandscapeActive) Modifier.fillMaxSize() else Modifier.padding(innerPadding),
                    onSelectHost = viewModel::selectHostForSession,
                    onConnect = viewModel::connectHost,
                    onPair = viewModel::openPairing,
                    onDisconnect = { viewModel.requestLeaveSession("Leave your active PC connection?") },
                    onToggleTouchpad = viewModel::toggleTouchpadMode,
                    onToggleFullscreen = viewModel::toggleFullscreenSession,
                    onToggleLandscape = viewModel::toggleLandscapeSession,
                    onExitLandscape = viewModel::exitLandscapeSession,
                    onToggleViewOnly = viewModel::toggleViewOnlyMode,
                    onToggleScreenSharePaused = viewModel::toggleScreenSharePaused,
                    onToggleAudioStreaming = viewModel::toggleAudioStreaming,
                    onToggleBatterySaver = viewModel::toggleBatterySaverMode,
                    onSelectStreamQuality = viewModel::setStreamQuality,
                    onRefreshFiles = viewModel::refreshSharedFiles,
                    onDownloadFile = viewModel::downloadSharedFile,
                    onSendFileToPc = { uri -> viewModel.sendFileToPc(uri, appContext.contentResolver) },
                    onSendMouse = viewModel::sendMouse,
                    onSendKey = viewModel::sendKey,
                    onSendText = viewModel::sendUnicodeText,
                    onTriggerCustomShortcut = viewModel::triggerCustomShortcut,
                    onAddCustomShortcut = viewModel::addCustomShortcut,
                    onRemoveCustomShortcut = viewModel::removeCustomShortcut,
                    onResetCustomShortcuts = viewModel::resetCustomShortcuts,
                    onSendClipboard = { text ->
                        viewModel.onLocalClipboardChanged(text)
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar("Clipboard sent to PC")
                        }
                    },
                    onOpenHosts = { viewModel.selectSection(AppSection.HOSTS) },
                    onOpenTroubleshoot = { msg -> viewModel.openTroubleshootForMessage(msg) },
                )

                AppSection.TROUBLESHOOT -> TroubleshootScreen(
                    hosts = state.hosts,
                    selectedHost = state.hosts.firstOrNull { it.id == state.selectedHostId } ?: state.hosts.firstOrNull(),
                    activeTopic = state.activeTroubleshootTopic,
                    isRunningDiagnostic = state.isRunningDiagnostic,
                    diagnosticMessage = state.diagnosticMessage,
                    diagnosticSuggestRepair = state.diagnosticSuggestRepair,
                    palette = palette,
                    scrollState = troubleshootScroll,
                    modifier = Modifier.padding(innerPadding),
                    onSelectTopic = viewModel::selectTroubleshootTopic,
                    onSelectHost = viewModel::selectHostForSession,
                    onRunDiagnostic = viewModel::runHostDiagnostic,
                    onScanLan = {
                        viewModel.selectSection(AppSection.HOSTS)
                        viewModel.scanLan()
                    },
                    onPairHost = { id ->
                        viewModel.selectSection(AppSection.HOSTS)
                        viewModel.openPairing(id)
                    },
                    onEnableBatterySaver = {
                        if (!session.isBatterySaverMode) viewModel.toggleBatterySaverMode()
                        viewModel.selectSection(AppSection.SESSION)
                    },
                    onOpenSession = { viewModel.selectSection(AppSection.SESSION) },
                )

                AppSection.SETTINGS -> SettingsScreen(
                    hostCount = state.hosts.size,
                    pairedCount = state.hosts.count { it.isPaired },
                    themeMode = state.themeMode,
                    themeStyle = state.themeStyle,
                    notificationsEnabled = state.notificationsEnabled,
                    compactLayout = state.compactLayout,
                    autoOpenSession = state.autoOpenSession,
                    unreadAlerts = state.notifications.count { !it.isRead },
                    streamQuality = state.streamQuality,
                    session = session,
                    keepScreenAwake = state.keepScreenAwake,
                    confirmOnLeave = state.confirmOnLeave,
                    experimentalLandscape = state.experimentalLandscapeEnabled,
                    experimentalDirectTouchZoom = state.experimentalDirectTouchZoom,
                    updateRepo = state.updateRepo,
                    isCheckingUpdate = state.isCheckingUpdate,
                    isDownloadingUpdate = state.isDownloadingUpdate,
                    updateProgress = state.updateProgress,
                    updateStatusMessage = state.updateStatusMessage,
                    availableRelease = state.availableRelease,
                    palette = palette,
                    scrollState = settingsScroll,
                    modifier = Modifier.padding(innerPadding),
                    onSelectThemeMode = viewModel::setThemeMode,
                    onSelectThemeStyle = viewModel::setThemeStyle,
                    onToggleNotifications = viewModel::setNotificationsEnabled,
                    onOpenNotificationCenter = viewModel::openNotificationCenter,
                    onToggleCompactLayout = viewModel::setCompactLayout,
                    onToggleAutoOpenSession = viewModel::setAutoOpenSession,
                    onToggleConfirmOnLeave = viewModel::setConfirmOnLeave,
                    onSelectStreamQuality = viewModel::setStreamQuality,
                    onToggleScreenSharePaused = viewModel::toggleScreenSharePaused,
                    onToggleBatterySaver = viewModel::toggleBatterySaverMode,
                    onToggleAudioStreaming = viewModel::toggleAudioStreaming,
                    onToggleClipboardSync = viewModel::toggleClipboardSync,
                    onToggleKeepAwake = viewModel::toggleKeepScreenAwake,
                    onToggleExperimentalLandscape = viewModel::setExperimentalLandscapeEnabled,
                    onToggleExperimentalDirectTouchZoom = viewModel::setExperimentalDirectTouchZoom,
                    onUpdateRepoChange = viewModel::setUpdateRepo,
                    onCheckUpdates = viewModel::checkForUpdates,
                    onDownloadAndInstallUpdate = { viewModel.downloadAndInstallUpdate(appContext) },
                    onOpenWalkthrough = viewModel::openWalkthrough,
                )
            }

            if (showHostDialog) {
                val editingHost = editingHostId?.let { id ->
                    state.hosts.firstOrNull { it.id == id }
                }
                AddOrEditHostDialog(
                    editingHost = editingHost,
                    palette = palette,
                    onDismiss = {
                        showHostDialog = false
                        editingHostId = null
                    },
                    onSave = { name, address, port ->
                        if (editingHost == null) {
                            viewModel.addHost(name, address, port)
                        } else {
                            viewModel.updateHost(editingHost.id, name, address, port)
                        }
                    },
                )
            }

            val pairingHost = state.pairingHostId?.let { id ->
                state.hosts.firstOrNull { it.id == id }
            }
            if (pairingHost != null) {
                PairHostDialog(
                    host = pairingHost,
                    isBusy = state.isPairingInProgress,
                    errorMessage = state.pairingError,
                    palette = palette,
                    onDismiss = viewModel::dismissPairing,
                    onTroubleshoot = {
                        viewModel.dismissPairing()
                        viewModel.openTroubleshoot(TroubleshootTopic.PAIRING_AUTH)
                    },
                    onSubmitPin = { pin -> viewModel.submitPairing(pairingHost.id, pin) },
                )
            }

            if (state.showWalkthrough) {
                WalkthroughDialog(
                    stepIndex = state.walkthroughStep,
                    palette = palette,
                    onNext = { viewModel.nextWalkthroughStep(WALKTHROUGH_STEPS.size) },
                    onPrevious = viewModel::previousWalkthroughStep,
                    onSkip = viewModel::completeWalkthrough,
                    onStartScanning = {
                        viewModel.completeWalkthrough()
                        viewModel.selectSection(AppSection.HOSTS)
                        viewModel.scanLan()
                    },
                )
            }

            if (state.showBluetoothPicker) {
                BluetoothDevicesDialog(
                    devices = state.bluetoothDevices,
                    statusMessage = state.bluetoothMessage,
                    needsPermission = state.bluetoothNeedsPermission,
                    palette = palette,
                    onRefresh = { ctx ->
                        viewModel.applyBluetoothQueryResult(BluetoothTransportHelper.loadBondedDevices(ctx))
                    },
                    onSelectDevice = { device ->
                        val saved = viewModel.addOrSelectBluetoothPc(device)
                        if (saved.isPaired) {
                            viewModel.connectHost(saved.id)
                        } else {
                            viewModel.openPairing(saved.id)
                        }
                    },
                    onDismiss = viewModel::dismissBluetoothPicker,
                )
            }

            if (state.showNotificationCenter) {
                NotificationCenterDialog(
                    notifications = state.notifications,
                    notificationsEnabled = state.notificationsEnabled,
                    palette = palette,
                    onToggleOsNotifications = viewModel::setNotificationsEnabled,
                    onClearAll = viewModel::clearNotifications,
                    onOpenFix = { topic ->
                        viewModel.dismissNotificationCenter()
                        viewModel.openTroubleshoot(topic)
                    },
                    onDismiss = viewModel::dismissNotificationCenter,
                )
            }

            if (state.showLeaveSessionDialog) {
                LeaveOrStayDialog(
                    title = state.pendingLeaveLabel ?: "Leave active PC connection?",
                    hostName = session.hostName ?: "PC Host",
                    palette = palette,
                    onStay = viewModel::stayInSession,
                    onLeave = viewModel::confirmLeaveSession,
                )
            }
        }
    }
}

@Composable
private fun ApplyKeepScreenOn(keepAwake: Boolean) {
    val context = LocalContext.current
    DisposableEffect(keepAwake, context) {
        val window = (context as? Activity)?.window
        if (window != null && keepAwake) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}

@Composable
private fun ApplyLandscapeAndImmersive(isLandscapeActive: Boolean) {
    val view = LocalView.current
    val context = LocalContext.current
    DisposableEffect(isLandscapeActive, view, context) {
        val activity = context as? Activity
        if (activity != null && !view.isInEditMode) {
            val controller = WindowCompat.getInsetsController(activity.window, view)
            if (isLandscapeActive) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            if (activity != null && !view.isInEditMode && isLandscapeActive) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                WindowCompat.getInsetsController(activity.window, view)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}

@Composable
private fun BindClipboardSync(
    enabled: Boolean,
    onClipboardChanged: (String) -> Unit,
) {
    val context = LocalContext.current
    DisposableEffect(enabled, context) {
        if (!enabled) {
            return@DisposableEffect onDispose { }
        }
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return@DisposableEffect onDispose { }
        val listener = ClipboardManager.OnPrimaryClipChangedListener {
            val text = manager.primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.coerceToText(context)?.toString()
            if (!text.isNullOrEmpty()) {
                onClipboardChanged(text)
            }
        }
        manager.addPrimaryClipChangedListener(listener)
        onDispose {
            manager.removePrimaryClipChangedListener(listener)
        }
    }
}

@Composable
@Suppress("DEPRECATION")
private fun ApplySystemBarColors(palette: PcConnectPalette) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            window.statusBarColor = palette.surface.toArgb()
            window.navigationBarColor = palette.navContainer.toArgb()
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !palette.isDark
            controller.isAppearanceLightNavigationBars = !palette.isDark
        }
    }
}

@Composable
private fun AppBrandHeader(
    palette: PcConnectPalette,
    themeMode: ThemeMode,
    themeStyle: ThemeStyle,
    unreadNotifications: Int,
    connectionState: ConnectionState,
    onOpenNotifications: () -> Unit,
    onCycleTheme: () -> Unit,
    onOpenWalkthrough: () -> Unit,
) {
    val dotColor = when (connectionState) {
        ConnectionState.CONNECTED -> palette.onlineText
        ConnectionState.CONNECTING, ConnectionState.AWAITING_HOST_APPROVAL -> palette.warningText
        ConnectionState.ERROR -> palette.dangerText
        ConnectionState.DISCONNECTED -> palette.muted.copy(alpha = 0.65f)
    }

    Surface(color = palette.surface, tonalElevation = 0.dp) {
        Column(modifier = Modifier.fillMaxWidth().statusBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Image(
                        painter = painterResource(R.drawable.pc_connect_logo),
                        contentDescription = "PC Connect logo",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(42.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "PC Connect",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.ink,
                            maxLines = 1,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                            Text(
                                text = themeStyle.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BellIconButton(
                        unreadCount = unreadNotifications,
                        palette = palette,
                        onClick = onOpenNotifications,
                    )
                    OutlinedButton(
                        onClick = onOpenWalkthrough,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, palette.border.copy(alpha = 0.75f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = palette.surfaceAlt,
                            contentColor = palette.primary,
                        ),
                    ) {
                        Text(
                            text = "Guide",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    OutlinedButton(
                        onClick = onCycleTheme,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, palette.border.copy(alpha = 0.75f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = palette.surfaceAlt,
                            contentColor = palette.ink,
                        ),
                    ) {
                        Crossfade(targetState = themeMode, animationSpec = tween(220), label = "themeTag") { mode ->
                            val label = when (mode) {
                                ThemeMode.SYSTEM -> "Follow"
                                ThemeMode.LIGHT -> "Light"
                                ThemeMode.DARK -> "Dark"
                            }
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = palette.border.copy(alpha = 0.65f), thickness = 1.dp)
        }
    }
}

@Composable
private fun AppBottomChrome(
    palette: PcConnectPalette,
    currentSection: AppSection,
    onSelectSection: (AppSection) -> Unit,
) {
    Surface(color = palette.navContainer) {
        Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
            HorizontalDivider(color = palette.border.copy(alpha = 0.65f), thickness = 1.dp)
            NavigationBar(
                containerColor = palette.navContainer,
                windowInsets = WindowInsets(0, 0, 0, 0),
            ) {
                val itemColors = NavigationBarItemDefaults.colors(
                    selectedIconColor = palette.primary,
                    selectedTextColor = palette.primary,
                    indicatorColor = palette.navIndicator,
                    unselectedIconColor = palette.muted,
                    unselectedTextColor = palette.muted,
                )
                NavigationBarItem(
                    selected = currentSection == AppSection.HOSTS,
                    onClick = { onSelectSection(AppSection.HOSTS) },
                    icon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_hosts),
                            contentDescription = "Hosts",
                            modifier = Modifier.size(22.dp),
                        )
                    },
                    label = { Text("Hosts", maxLines = 1) },
                    colors = itemColors,
                )
                NavigationBarItem(
                    selected = currentSection == AppSection.SESSION,
                    onClick = { onSelectSection(AppSection.SESSION) },
                    icon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_session),
                            contentDescription = "Session",
                            modifier = Modifier.size(22.dp),
                        )
                    },
                    label = { Text("Session", maxLines = 1) },
                    colors = itemColors,
                )
                NavigationBarItem(
                    selected = currentSection == AppSection.TROUBLESHOOT,
                    onClick = { onSelectSection(AppSection.TROUBLESHOOT) },
                    icon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_help),
                            contentDescription = "Troubleshoot",
                            modifier = Modifier.size(22.dp),
                        )
                    },
                    label = { Text("Help", maxLines = 1) },
                    colors = itemColors,
                )
                NavigationBarItem(
                    selected = currentSection == AppSection.SETTINGS,
                    onClick = { onSelectSection(AppSection.SETTINGS) },
                    icon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_settings),
                            contentDescription = "Settings",
                            modifier = Modifier.size(22.dp),
                        )
                    },
                    label = { Text("Settings", maxLines = 1) },
                    colors = itemColors,
                )
            }
            HorizontalDivider(color = palette.border.copy(alpha = 0.45f), thickness = 1.dp)
            Text(
                text = "Built by Sami",
                style = MaterialTheme.typography.labelSmall,
                color = palette.muted,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun HostsScreen(
    hosts: List<PcHost>,
    selectedHostId: String?,
    discoveredPcs: List<DiscoveredPc>,
    isScanningLan: Boolean,
    scanStatusMessage: String?,
    sessionState: ConnectionState,
    unreadAlerts: Int,
    compactLayout: Boolean,
    phoneHost: PhoneHostSnapshot,
    phoneAccessibilityReady: Boolean,
    palette: PcConnectPalette,
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    onScanLan: () -> Unit,
    onOpenBluetooth: () -> Unit,
    onRotatePhonePin: () -> Unit,
    onDecidePhoneViewer: (Boolean) -> Unit,
    onRevokePhoneViewer: (String) -> Unit,
    onToggleAutoApprovePhoneViewers: (Boolean) -> Unit,
    onSelectDiscovered: (DiscoveredPc) -> Unit,
    onAddHost: () -> Unit,
    onEditHost: (PcHost) -> Unit,
    onUnpairHost: (PcHost) -> Unit,
    onPairOrConnect: (PcHost) -> Unit,
    onRemoveHost: (String) -> Unit,
    onTroubleshootScan: () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(if (compactLayout) 14.dp else 20.dp),
    ) {
        HeroLogoCard(palette = palette)
        Spacer(Modifier.height(12.dp))
        HostsOverviewStrip(
            totalCount = hosts.size,
            pairedCount = hosts.count { it.isPaired },
            unreadAlerts = unreadAlerts,
            sessionState = sessionState,
            palette = palette,
        )
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onScanLan,
                enabled = !isScanningLan,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            ) {
                if (isScanningLan) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = palette.onPrimary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Scanning…", maxLines = 1, softWrap = false)
                } else {
                    Text("Scan LAN", fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                }
            }
            OutlinedButton(
                onClick = onOpenBluetooth,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, palette.border.copy(alpha = 0.78f)),
                modifier = Modifier.weight(1f),
            ) {
                Text("Bluetooth", fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = onAddHost,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, palette.border.copy(alpha = 0.68f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Add Wi-Fi IP manually", fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
        }

        AnimatedVisibility(
            visible = scanStatusMessage != null || discoveredPcs.isNotEmpty(),
            enter = fadeIn(tween(220)) + expandVertically(tween(240)),
            exit = fadeOut(tween(150)) + shrinkVertically(tween(180)),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(top = 18.dp)) {
                Text(
                    text = "Discovered on LAN",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = palette.ink,
                )
                if (scanStatusMessage != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = scanStatusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted,
                    )
                    if (discoveredPcs.isEmpty() && !isScanningLan) {
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = onTroubleshootScan,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, palette.border),
                        ) {
                            Text("Troubleshoot LAN scan", maxLines = 1, softWrap = false)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                discoveredPcs.forEach { pc ->
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = palette.surface),
                        border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.5f)),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                Text(
                                    text = pc.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${pc.address}:${pc.controlPort}",
                                    style = MaterialTheme.typography.bodySmall.merge(
                                        TextStyle(fontFeatureSettings = "tnum"),
                                    ),
                                    color = palette.muted,
                                )
                                Text(
                                    text = "TLS ${pc.shortFingerprint()}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = palette.muted,
                                )
                            }
                            Button(
                                onClick = { onSelectDiscovered(pc) },
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Pair", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Saved PCs",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = palette.ink,
            )
            Surface(shape = RoundedCornerShape(50), color = palette.badgeBg) {
                AnimatedContent(
                    targetState = hosts.size,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                    label = "hostCount",
                ) { count ->
                    Text(
                        text = "$count",
                        style = MaterialTheme.typography.labelMedium.merge(
                            TextStyle(fontFeatureSettings = "tnum"),
                        ),
                        fontWeight = FontWeight.SemiBold,
                        color = palette.badgeText,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        if (hosts.isEmpty()) {
            InfoCard(
                title = "Ready to connect your first PC",
                body = "Start the Windows Host on your computer, then tap Scan LAN above to discover it automatically with verified TLS identity.",
                palette = palette,
            )
        } else {
            hosts.forEach { host ->
                HostCard(
                    host = host,
                    isSelected = host.id == selectedHostId,
                    compactLayout = compactLayout,
                    palette = palette,
                    onPrimaryAction = { onPairOrConnect(host) },
                    onEdit = { onEditHost(host) },
                    onUnpair = { onUnpairHost(host) },
                    onRemove = { onRemoveHost(host.id) },
                )
                Spacer(Modifier.height(if (compactLayout) 8.dp else 12.dp))
            }
        }

        Spacer(Modifier.height(16.dp))
        PhoneOnWindowsCard(
            phoneHost = phoneHost,
            accessibilityReady = phoneAccessibilityReady,
            palette = palette,
            onRotatePin = onRotatePhonePin,
            onDecideViewer = onDecidePhoneViewer,
            onRevokeViewer = onRevokePhoneViewer,
            onToggleAutoApprove = onToggleAutoApprovePhoneViewers,
        )
    }
}

@Composable
private fun HeroLogoCard(palette: PcConnectPalette) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.28f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(R.drawable.pc_connect_logo),
                contentDescription = "PC Connect Neon Tech Logo",
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(68.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Control your Windows PC",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = palette.ink,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf("Wi-Fi TLS", "Bluetooth", "Touch", "Files").forEach { tag ->
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = palette.badgeBg,
                        ) {
                            Text(
                                text = tag,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.badgeText,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HostCard(
    host: PcHost,
    isSelected: Boolean,
    compactLayout: Boolean,
    palette: PcConnectPalette,
    onPrimaryAction: () -> Unit,
    onEdit: () -> Unit,
    onUnpair: () -> Unit,
    onRemove: () -> Unit,
) {
    var expanded by rememberSaveable(host.id) { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(tween(240, easing = FastOutSlowInEasing)),
        shape = RoundedCornerShape(if (compactLayout) 16.dp else 20.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) palette.primary else palette.border.copy(alpha = 0.72f),
        ),
    ) {
        Column(Modifier.padding(if (compactLayout) 12.dp else 16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(
                                    if (host.isPaired) palette.onlineText else palette.warningText,
                                ),
                        )
                        Text(
                            text = host.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = host.endpointLabel(),
                        color = palette.muted,
                        style = MaterialTheme.typography.bodySmall.merge(
                            TextStyle(fontFeatureSettings = "tnum"),
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (host.isPaired) palette.onlineBg else palette.warningBg,
                    ) {
                        Text(
                            text = if (host.isPaired) "Paired" else "PIN Needed",
                            color = if (host.isPaired) palette.onlineText else palette.warningText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (host.transport == TransportKind.BLUETOOTH) {
                            palette.secondary.copy(alpha = 0.16f)
                        } else {
                            palette.badgeBg
                        },
                    ) {
                        Text(
                            text = if (host.transport == TransportKind.BLUETOOTH) "Bluetooth" else "Wi-Fi TLS",
                            color = if (host.transport == TransportKind.BLUETOOTH) palette.secondary else palette.badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            if (expanded) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.surfaceAlt,
                    border = BorderStroke(1.dp, palette.border.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (host.transport == TransportKind.BLUETOOTH) {
                            Text(
                                text = "Transport: Bluetooth RFCOMM · Control-first (no Wi-Fi)",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.muted,
                            )
                            Text(
                                text = if (host.isPaired) {
                                    "Verified once with 6-digit PIN (${host.bluetoothAddress ?: host.address})"
                                } else {
                                    "Not paired yet. Enter the 6-digit PIN from Windows Host to connect over Bluetooth."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = if (host.isPaired) FontFamily.Monospace else FontFamily.Default,
                                color = palette.ink,
                            )
                        } else {
                            Text(
                                text = "Control port: ${host.effectiveControlPort()} · Media port: ${host.mediaPort}",
                                style = MaterialTheme.typography.labelSmall.merge(
                                    TextStyle(fontFeatureSettings = "tnum"),
                                ),
                                color = palette.muted,
                            )
                            Text(
                                text = host.shortFingerprint()?.let { "TLS SHA-256: $it" }
                                    ?: "Not paired yet. Enter the 6-digit PIN from your PC to pin its TLS certificate.",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = if (host.isPaired) FontFamily.Monospace else FontFamily.Default,
                                color = palette.ink,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = onPrimaryAction, shape = RoundedCornerShape(12.dp)) {
                    Text(
                        text = if (host.isPaired) "Connect" else "Pair",
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                OutlinedButton(
                    onClick = { expanded = !expanded },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, palette.border.copy(alpha = 0.72f)),
                ) {
                    Text(if (expanded) "Hide" else "Details", maxLines = 1, softWrap = false)
                }
                if (host.transport != TransportKind.BLUETOOTH) {
                    OutlinedButton(
                        onClick = onEdit,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, palette.border.copy(alpha = 0.72f)),
                    ) {
                        Text("Edit", maxLines = 1, softWrap = false)
                    }
                }
            }

            if (expanded) {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (host.isPaired) {
                        OutlinedButton(
                            onClick = onUnpair,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = palette.dangerBg,
                                contentColor = palette.dangerText,
                            ),
                            border = BorderStroke(1.dp, palette.dangerText.copy(alpha = 0.35f)),
                        ) {
                            Text("Unpair", maxLines = 1, softWrap = false)
                        }
                    }
                    OutlinedButton(
                        onClick = onRemove,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = palette.dangerBg,
                            contentColor = palette.dangerText,
                        ),
                        border = BorderStroke(1.dp, palette.dangerText.copy(alpha = 0.35f)),
                    ) {
                        Text("Remove PC", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionScreen(
    host: PcHost?,
    hosts: List<PcHost>,
    session: LiveSessionSnapshot,
    frame: Bitmap?,
    isTouchpadMode: Boolean,
    isFullscreen: Boolean,
    isLandscape: Boolean,
    isViewOnly: Boolean,
    experimentalLandscapeEnabled: Boolean,
    experimentalDirectTouchZoom: Boolean,
    streamQuality: StreamQualityPreset,
    customShortcuts: List<CustomShortcut>,
    palette: PcConnectPalette,
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    onSelectHost: (String) -> Unit,
    onConnect: (String) -> Unit,
    onPair: (String) -> Unit,
    onDisconnect: () -> Unit,
    onToggleTouchpad: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onToggleLandscape: () -> Unit,
    onExitLandscape: () -> Unit,
    onToggleViewOnly: () -> Unit,
    onToggleScreenSharePaused: () -> Unit,
    onToggleAudioStreaming: () -> Unit,
    onToggleBatterySaver: () -> Unit,
    onSelectStreamQuality: (StreamQualityPreset) -> Unit,
    onRefreshFiles: () -> Unit,
    onDownloadFile: (String) -> Unit,
    onSendFileToPc: (Uri) -> Unit,
    onSendMouse: (String, Double?, Double?, Int, Int) -> Unit,
    onSendKey: (Int, Boolean, Boolean, Boolean, Boolean) -> Unit,
    onSendText: (String) -> Unit,
    onTriggerCustomShortcut: (CustomShortcut) -> Unit,
    onAddCustomShortcut: (String, Int, String, Boolean, Boolean, Boolean, Boolean) -> Unit,
    onRemoveCustomShortcut: (String) -> Unit,
    onResetCustomShortcuts: () -> Unit,
    onSendClipboard: (String) -> Unit,
    onOpenHosts: () -> Unit,
    onOpenTroubleshoot: (String?) -> Unit,
) {
    val context = LocalContext.current
    var showKeyboardPanel by rememberSaveable { mutableStateOf(false) }
    var showFilesPanel by rememberSaveable { mutableStateOf(false) }
    var showLandscapeHud by rememberSaveable { mutableStateOf(true) }
    var textBuffer by rememberSaveable { mutableStateOf("") }
    var ctrlMod by rememberSaveable { mutableStateOf(false) }
    var altMod by rememberSaveable { mutableStateOf(false) }
    var shiftMod by rememberSaveable { mutableStateOf(false) }
    var winMod by rememberSaveable { mutableStateOf(false) }

    val isConnected = session.state == ConnectionState.CONNECTED
    val isBusy = session.state == ConnectionState.CONNECTING ||
        session.state == ConnectionState.AWAITING_HOST_APPROVAL

    if (isLandscape) {
        Box(modifier = modifier.fillMaxSize().background(Color(0xFF040810))) {
            RemoteDesktopCanvas(
                frame = frame,
                isConnected = isConnected,
                isBusy = isBusy,
                screenAllowed = session.capabilities.screenAllowed,
                isScreenSharePaused = session.isScreenSharePaused,
                isTouchpadMode = isTouchpadMode,
                isViewOnly = isViewOnly,
                enablePinchZoom = experimentalDirectTouchZoom,
                isFullscreen = true,
                isLandscape = true,
                palette = palette,
                onSendMouse = onSendMouse,
            )

            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AnimatedVisibility(
                    visible = showLandscapeHud,
                    enter = fadeIn(tween(200)) + scaleIn(initialScale = 0.95f, animationSpec = tween(220)),
                    exit = fadeOut(tween(150)) + scaleOut(targetScale = 0.95f, animationSpec = tween(150)),
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xCC09111F),
                        border = BorderStroke(1.dp, Color(0xFF2B4368)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (isConnected) Color(0xFF4CE3A8) else Color(0xFFFF8C82)),
                            )
                            val telemetry = buildList {
                                if (session.isScreenSharePaused) add("NO-VIDEO")
                                else if (session.fps > 0) add("${session.fps}fps")
                                session.latencyMs?.let { add("${it}ms") }
                                if (isViewOnly) add("LOCKED")
                            }.joinToString(" · ")
                            if (telemetry.isNotEmpty()) {
                                Text(
                                    text = telemetry,
                                    color = Color(0xFFEAF3FF),
                                    style = MaterialTheme.typography.labelSmall.merge(
                                        TextStyle(fontFeatureSettings = "tnum"),
                                    ),
                                )
                            }
                            TextButton(onClick = onToggleTouchpad) {
                                Text(
                                    text = if (isTouchpadMode) "Trackpad" else "Direct",
                                    color = Color(0xFF4AD8FF),
                                    maxLines = 1,
                                )
                            }
                            TextButton(onClick = onToggleScreenSharePaused) {
                                Text(
                                    text = if (session.isScreenSharePaused) "Resume Video" else "No Video",
                                    color = if (session.isScreenSharePaused) Color(0xFFF2B95F) else Color(0xFFEAF3FF),
                                    maxLines = 1,
                                )
                            }
                            TextButton(onClick = onToggleViewOnly) {
                                Text(
                                    text = if (isViewOnly) "Unlock" else "Lock",
                                    color = if (isViewOnly) Color(0xFFF2B95F) else Color(0xFFEAF3FF),
                                    maxLines = 1,
                                )
                            }
                            TextButton(onClick = { showKeyboardPanel = !showKeyboardPanel }) {
                                Text("Keys", color = Color(0xFFEAF3FF), maxLines = 1)
                            }
                            TextButton(onClick = onExitLandscape) {
                                Text("Exit", color = Color(0xFFEAF3FF), maxLines = 1)
                            }
                            if (isConnected || isBusy) {
                                TextButton(onClick = onDisconnect) {
                                    Text("Stop", color = Color(0xFFFF8C82), maxLines = 1)
                                }
                            }
                        }
                    }
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color(0xCC09111F),
                    border = BorderStroke(1.dp, Color(0xFF2B4368)),
                ) {
                    TextButton(onClick = { showLandscapeHud = !showLandscapeHud }) {
                        Text(
                            text = if (showLandscapeHud) "Hide" else "HUD",
                            color = Color(0xFF4AD8FF),
                            maxLines = 1,
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = showKeyboardPanel,
                enter = fadeIn(tween(200)) + expandVertically(tween(240)),
                exit = fadeOut(tween(150)) + shrinkVertically(tween(180)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(12.dp)
                    .imePadding(),
            ) {
                EnhancedKeyboardControlCard(
                    textBuffer = textBuffer,
                    ctrlMod = ctrlMod,
                    altMod = altMod,
                    shiftMod = shiftMod,
                    winMod = winMod,
                    customShortcuts = customShortcuts,
                    palette = palette,
                    inputWarning = when {
                        !isConnected -> "Connect to PC first to send keys & shortcuts."
                        isViewOnly -> "View-Only Lock is ON — tap View-Only On / Unlock to allow shortcuts."
                        !session.capabilities.inputAllowed -> "Mouse & keyboard is unchecked on Windows Host."
                        else -> null
                    },
                    onTextChange = { textBuffer = it },
                    onSendTyped = {
                        if (textBuffer.isNotEmpty()) {
                            onSendText(textBuffer)
                            textBuffer = ""
                        }
                    },
                    onToggleCtrl = { ctrlMod = !ctrlMod },
                    onToggleAlt = { altMod = !altMod },
                    onToggleShift = { shiftMod = !shiftMod },
                    onToggleWin = { winMod = !winMod },
                    onSendVirtualKey = { vk ->
                        onSendKey(vk, shiftMod, ctrlMod, altMod, winMod)
                        ctrlMod = false; altMod = false; shiftMod = false; winMod = false
                    },
                    onSendShortcut = { vk, s, c, a, m -> onSendKey(vk, s, c, a, m) },
                    onTriggerCustomShortcut = onTriggerCustomShortcut,
                    onAddCustomShortcut = onAddCustomShortcut,
                    onRemoveCustomShortcut = onRemoveCustomShortcut,
                    onResetCustomShortcuts = onResetCustomShortcuts,
                )
            }
        }
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .then(if (isFullscreen) Modifier.statusBarsPadding().navigationBarsPadding() else Modifier)
            .verticalScroll(scrollState)
            .padding(if (isFullscreen) 8.dp else 18.dp),
    ) {
        if (!isFullscreen) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Remote session",
                        color = palette.primary,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = host?.name ?: "Session",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = palette.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (host != null) {
                    if (isConnected || isBusy) {
                        OutlinedButton(
                            onClick = onDisconnect,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = palette.dangerBg,
                                contentColor = palette.dangerText,
                            ),
                            border = BorderStroke(1.dp, palette.dangerText.copy(alpha = 0.35f)),
                        ) {
                            Text("Disconnect", maxLines = 1, softWrap = false)
                        }
                    } else {
                        Button(
                            onClick = { if (host.isPaired) onConnect(host.id) else onPair(host.id) },
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(if (host.isPaired) "Connect" else "Pair", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            LiveTelemetryCard(
                session = session,
                isViewOnly = isViewOnly,
                isTouchpadMode = isTouchpadMode,
                palette = palette,
            )

            if (session.state == ConnectionState.ERROR && host != null) {
                Spacer(Modifier.height(10.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = palette.dangerBg),
                    border = BorderStroke(1.dp, palette.dangerText.copy(alpha = 0.45f)),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Connection issue",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = palette.dangerText,
                        )
                        Text(
                            text = session.statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.ink,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(onClick = { onConnect(host.id) }, shape = RoundedCornerShape(10.dp)) {
                                Text("Retry", maxLines = 1, softWrap = false)
                            }
                            if ("revoked" in session.statusMessage.lowercase() ||
                                "certificate" in session.statusMessage.lowercase() ||
                                "pin" in session.statusMessage.lowercase()
                            ) {
                                OutlinedButton(onClick = { onPair(host.id) }, shape = RoundedCornerShape(10.dp)) {
                                    Text("Re-pair PC", maxLines = 1, softWrap = false)
                                }
                            }
                            OutlinedButton(
                                onClick = { onOpenTroubleshoot(session.statusMessage) },
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("Open Fix Guide", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }

        val isBluetoothSession = session.isBluetoothTransport || host?.transport == TransportKind.BLUETOOTH
        if (isBluetoothSession && !isFullscreen) {
            Spacer(Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.surfaceAlt,
                border = BorderStroke(1.dp, palette.border.copy(alpha = 0.72f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Bluetooth Mode Note",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.primary,
                    )
                    Text(
                        text = "Best for Mouse, Trackpad, Keyboard, Shortcuts & Clipboard without Wi-Fi. Audio is off and video preview is capped (~4 fps, low res) due to Bluetooth bandwidth — keep Pause Video on to save battery.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted,
                    )
                }
            }
        }

        if (host == null && hosts.isEmpty()) {
            Spacer(Modifier.height(14.dp))
            InfoCard(
                title = "No PCs saved yet",
                body = "Scan your LAN or add a Windows PC on the Hosts tab before starting a remote session.",
                palette = palette,
            )
            Spacer(Modifier.height(10.dp))
            Button(onClick = onOpenHosts, shape = RoundedCornerShape(12.dp)) {
                Text("Go to Hosts", maxLines = 1, softWrap = false)
            }
        } else if (!isConnected && !isBusy && hosts.isNotEmpty() && !isFullscreen) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                hosts.forEach { item ->
                    FilterChip(
                        selected = item.id == host?.id,
                        onClick = { onSelectHost(item.id) },
                        label = { Text(item.name, maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = palette.badgeBg,
                            selectedLabelColor = palette.badgeText,
                        ),
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        RemoteDesktopCanvas(
            frame = frame,
            isConnected = isConnected,
            isBusy = isBusy,
            screenAllowed = session.capabilities.screenAllowed,
            isScreenSharePaused = session.isScreenSharePaused,
            isTouchpadMode = isTouchpadMode,
            isViewOnly = isViewOnly,
            enablePinchZoom = experimentalDirectTouchZoom,
            isFullscreen = isFullscreen,
            isLandscape = false,
            palette = palette,
            onSendMouse = onSendMouse,
        )

        Spacer(Modifier.height(10.dp))

        // Primary control & battery-saver row
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (experimentalLandscapeEnabled) {
                FilterChip(
                    selected = false,
                    onClick = onToggleLandscape,
                    label = { Text("Landscape", maxLines = 1) },
                )
            }
            FilterChip(
                selected = !isTouchpadMode,
                onClick = onToggleTouchpad,
                label = { Text(if (isTouchpadMode) "Trackpad" else "Direct Touch", maxLines = 1) },
            )
            FilterChip(
                selected = session.isScreenSharePaused,
                onClick = onToggleScreenSharePaused,
                label = { Text(if (session.isScreenSharePaused) "No Video On" else "Pause Video", maxLines = 1) },
            )
            FilterChip(
                selected = session.isBatterySaverMode,
                onClick = onToggleBatterySaver,
                label = { Text(if (session.isBatterySaverMode) "Battery Saver On" else "Battery Saver", maxLines = 1) },
            )
            FilterChip(
                selected = showFilesPanel,
                onClick = {
                    showFilesPanel = !showFilesPanel
                    if (showFilesPanel && isConnected) onRefreshFiles()
                },
                label = { Text("Files ⇄ PC", maxLines = 1) },
            )
            FilterChip(
                selected = showKeyboardPanel,
                onClick = { showKeyboardPanel = !showKeyboardPanel },
                label = { Text("Keyboard", maxLines = 1) },
            )
            FilterChip(
                selected = isViewOnly,
                onClick = onToggleViewOnly,
                label = { Text(if (isViewOnly) "View-Only On" else "Input On", maxLines = 1) },
            )
            FilterChip(
                selected = !isBluetoothSession && session.isAudioStreamingEnabled && session.capabilities.audioAllowed,
                enabled = !isBluetoothSession,
                onClick = onToggleAudioStreaming,
                label = {
                    Text(
                        text = when {
                            isBluetoothSession -> "Audio (Wi-Fi only)"
                            session.isAudioStreamingEnabled -> "Audio On"
                            else -> "Audio Off"
                        },
                        maxLines = 1,
                    )
                },
            )
            FilterChip(
                selected = false,
                onClick = {
                    val entries = StreamQualityPreset.entries
                    val next = entries[(entries.indexOf(streamQuality) + 1) % entries.size]
                    onSelectStreamQuality(next)
                },
                label = { Text("Quality: ${streamQuality.label}", maxLines = 1) },
            )
            FilterChip(
                selected = isFullscreen,
                onClick = onToggleFullscreen,
                label = { Text(if (isFullscreen) "Exit Full" else "Fullscreen", maxLines = 1) },
            )
        }

        if (isConnected) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { onSendMouse("click", null, null, 0, 0) },
                    enabled = !isViewOnly,
                    shape = RoundedCornerShape(10.dp),
                ) { Text("Left Click", maxLines = 1, softWrap = false) }
                OutlinedButton(
                    onClick = { onSendMouse("dblclick", null, null, 0, 0) },
                    enabled = !isViewOnly,
                    shape = RoundedCornerShape(10.dp),
                ) { Text("2× Click", maxLines = 1, softWrap = false) }
                OutlinedButton(
                    onClick = { onSendMouse("click", null, null, 1, 0) },
                    enabled = !isViewOnly,
                    shape = RoundedCornerShape(10.dp),
                ) { Text("Right Click", maxLines = 1, softWrap = false) }
                OutlinedButton(
                    onClick = { onSendMouse("click", null, null, 2, 0) },
                    enabled = !isViewOnly,
                    shape = RoundedCornerShape(10.dp),
                ) { Text("Mid Click", maxLines = 1, softWrap = false) }
                OutlinedButton(
                    onClick = { onSendMouse("scroll", null, null, 0, 240) },
                    enabled = !isViewOnly,
                    shape = RoundedCornerShape(10.dp),
                ) { Text("Scroll ↑", maxLines = 1, softWrap = false) }
                OutlinedButton(
                    onClick = { onSendMouse("scroll", null, null, 0, -240) },
                    enabled = !isViewOnly,
                    shape = RoundedCornerShape(10.dp),
                ) { Text("Scroll ↓", maxLines = 1, softWrap = false) }
                OutlinedButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val clip = cm?.primaryClip?.takeIf { it.itemCount > 0 }
                            ?.getItemAt(0)?.coerceToText(context)?.toString()
                        if (!clip.isNullOrEmpty()) onSendClipboard(clip)
                    },
                    shape = RoundedCornerShape(10.dp),
                ) { Text("Send Clipboard", maxLines = 1, softWrap = false) }
                if (isFullscreen) {
                    OutlinedButton(onClick = onDisconnect, shape = RoundedCornerShape(10.dp)) {
                        Text("Disconnect", maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = showFilesPanel || session.activeTransfer != null,
            enter = fadeIn(tween(220)) + expandVertically(tween(250, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(150)) + shrinkVertically(tween(180)),
        ) {
            Column {
                Spacer(Modifier.height(10.dp))
                SaveFromPcCard(
                    session = session,
                    isConnected = isConnected,
                    palette = palette,
                    onRefresh = onRefreshFiles,
                    onDownloadFile = onDownloadFile,
                    onSendFileToPc = onSendFileToPc,
                )
            }
        }

        AnimatedVisibility(
            visible = showKeyboardPanel,
            enter = fadeIn(tween(220)) + expandVertically(tween(250, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(150)) + shrinkVertically(tween(180)),
        ) {
            Column {
                Spacer(Modifier.height(10.dp))
                EnhancedKeyboardControlCard(
                    textBuffer = textBuffer,
                    ctrlMod = ctrlMod,
                    altMod = altMod,
                    shiftMod = shiftMod,
                    winMod = winMod,
                    customShortcuts = customShortcuts,
                    palette = palette,
                    inputWarning = when {
                        !isConnected -> "Connect to PC first to send keys & shortcuts."
                        isViewOnly -> "View-Only Lock is ON — tap View-Only On / Unlock to allow shortcuts."
                        !session.capabilities.inputAllowed -> "Mouse & keyboard is unchecked on Windows Host."
                        else -> null
                    },
                    onTextChange = { textBuffer = it },
                    onSendTyped = {
                        if (textBuffer.isNotEmpty()) {
                            onSendText(textBuffer)
                            textBuffer = ""
                        }
                    },
                    onToggleCtrl = { ctrlMod = !ctrlMod },
                    onToggleAlt = { altMod = !altMod },
                    onToggleShift = { shiftMod = !shiftMod },
                    onToggleWin = { winMod = !winMod },
                    onSendVirtualKey = { vk ->
                        onSendKey(vk, shiftMod, ctrlMod, altMod, winMod)
                        ctrlMod = false
                        altMod = false
                        shiftMod = false
                        winMod = false
                    },
                    onSendShortcut = { vk, s, c, a, m ->
                        onSendKey(vk, s, c, a, m)
                    },
                    onTriggerCustomShortcut = onTriggerCustomShortcut,
                    onAddCustomShortcut = onAddCustomShortcut,
                    onRemoveCustomShortcut = onRemoveCustomShortcut,
                    onResetCustomShortcuts = onResetCustomShortcuts,
                )
            }
        }
    }
}

@Composable
private fun SaveFromPcCard(
    session: LiveSessionSnapshot,
    isConnected: Boolean,
    palette: PcConnectPalette,
    onRefresh: () -> Unit,
    onDownloadFile: (String) -> Unit,
    onSendFileToPc: (Uri) -> Unit,
) {
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            onSendFileToPc(uri)
        }
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(1.dp, palette.border.copy(alpha = 0.72f)),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Files · Save on PC or Phone",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = palette.ink,
                    )
                    Text(
                        text = if (session.sharedFolderName.isNotBlank()) {
                            "PC folder: ${session.sharedFolderName} ⇄ Downloads/PC Connect"
                        } else {
                            "Send phone files to save on Windows PC or save PC shared files here."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted,
                    )
                }
                if (isConnected) {
                    OutlinedButton(onClick = onRefresh, shape = RoundedCornerShape(10.dp)) {
                        Text("Refresh", maxLines = 1, softWrap = false)
                    }
                }
            }

            if (isConnected && session.capabilities.fileTransferAllowed) {
                Button(
                    onClick = { filePickerLauncher.launch(arrayOf("*/*")) },
                    enabled = session.activeTransfer == null,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Send File to Save on PC",
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            session.activeTransfer?.let { transfer ->
                val pct = if (transfer.totalBytes > 0) {
                    (transfer.receivedBytes.toFloat() / transfer.totalBytes.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.surfaceAlt,
                    border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "${if (transfer.isUpload) "Saving on PC" else "Saving on Phone"}: ${transfer.fileName} (${formatBytes(transfer.receivedBytes)} / ${formatBytes(transfer.totalBytes)})",
                            style = MaterialTheme.typography.labelSmall.merge(
                                TextStyle(fontFeatureSettings = "tnum"),
                            ),
                            fontWeight = FontWeight.SemiBold,
                            color = palette.ink,
                        )
                        LinearProgressIndicator(
                            progress = { pct },
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                        )
                    }
                }
            }

            if (!isConnected) {
                Text(
                    text = "Connect to your Windows PC to browse and save files.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.muted,
                )
            } else if (!session.capabilities.fileTransferAllowed) {
                Text(
                    text = "File save to phone is turned off on the Windows Host.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.dangerText,
                )
            } else if (session.sharedFiles.isEmpty()) {
                Text(
                    text = "No files in the shared folder, or tap Refresh to load. You can also click Send file to phone on Windows.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.muted,
                )
            } else {
                session.sharedFiles.take(15).forEach { file ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.surfaceAlt,
                        border = BorderStroke(1.dp, palette.border.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = file.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = formatBytes(file.sizeBytes),
                                    style = MaterialTheme.typography.labelSmall.merge(
                                        TextStyle(fontFeatureSettings = "tnum"),
                                    ),
                                    color = palette.muted,
                                )
                            }
                            Button(
                                onClick = { onDownloadFile(file.name) },
                                enabled = session.activeTransfer == null,
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("Save", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }

            if (session.savedOnPcFiles.isNotEmpty()) {
                HorizontalDivider(color = palette.border.copy(alpha = 0.5f))
                Text(
                    text = "Saved on Windows PC",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = palette.ink,
                )
                session.savedOnPcFiles.take(6).forEach { saved ->
                    Text(
                        text = "• ${saved.name} (${formatBytes(saved.sizeBytes)}) — ${saved.locationLabel}",
                        style = MaterialTheme.typography.labelSmall.merge(
                            TextStyle(fontFeatureSettings = "tnum"),
                        ),
                        color = palette.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (session.savedFiles.isNotEmpty()) {
                HorizontalDivider(color = palette.border.copy(alpha = 0.5f))
                Text(
                    text = "Saved on this phone",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = palette.ink,
                )
                session.savedFiles.take(6).forEach { saved ->
                    Text(
                        text = "• ${saved.name} (${formatBytes(saved.sizeBytes)}) — ${saved.locationLabel}",
                        style = MaterialTheme.typography.labelSmall.merge(
                            TextStyle(fontFeatureSettings = "tnum"),
                        ),
                        color = palette.onlineText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    if (bytes < 1024 * 1024) return "${"%.1f".format(bytes / 1024.0)} KB"
    return "${"%.1f".format(bytes / (1024.0 * 1024.0))} MB"
}

@Composable
private fun RemoteDesktopCanvas(
    frame: Bitmap?,
    isConnected: Boolean,
    isBusy: Boolean,
    screenAllowed: Boolean,
    isScreenSharePaused: Boolean,
    isTouchpadMode: Boolean,
    isViewOnly: Boolean,
    enablePinchZoom: Boolean,
    isFullscreen: Boolean,
    isLandscape: Boolean,
    palette: PcConnectPalette,
    onSendMouse: (String, Double?, Double?, Int, Int) -> Unit,
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var cursorNx by remember { mutableDoubleStateOf(0.5) }
    var cursorNy by remember { mutableDoubleStateOf(0.5) }

    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    var pulsePoint by remember { mutableStateOf<Offset?>(null) }
    var pulseIsRight by remember { mutableStateOf(false) }
    var pulseTrigger by remember { mutableIntStateOf(0) }
    val pulseProgress = remember { Animatable(1f) }

    // Keep fresh values inside rememberUpdatedState so incoming video frames NEVER cancel active touch gestures.
    val currentFrame by rememberUpdatedState(frame)
    val currentBoxSize by rememberUpdatedState(boxSize)
    val currentZoom by rememberUpdatedState(zoomScale)
    val currentPan by rememberUpdatedState(panOffset)
    val currentTouchpad by rememberUpdatedState(isTouchpadMode || isScreenSharePaused)
    val currentViewOnly by rememberUpdatedState(isViewOnly)
    val currentSendMouse by rememberUpdatedState(onSendMouse)

    LaunchedEffect(enablePinchZoom, isConnected, isScreenSharePaused) {
        if (!enablePinchZoom || !isConnected || isScreenSharePaused) {
            zoomScale = 1f
            panOffset = Offset.Zero
        }
    }

    LaunchedEffect(pulseTrigger) {
        if (pulseTrigger > 0) {
            pulseProgress.snapTo(0f)
            pulseProgress.animateTo(1f, animationSpec = tween(320, easing = FastOutSlowInEasing))
        }
    }

    val clampPan: (Offset, Float) -> Offset = { candidate, scale ->
        val sz = currentBoxSize
        if (scale <= 1.01f || sz.width <= 0 || sz.height <= 0) {
            Offset.Zero
        } else {
            val maxX = (sz.width * (scale - 1f)) / 2f
            val maxY = (sz.height * (scale - 1f)) / 2f
            Offset(candidate.x.coerceIn(-maxX, maxX), candidate.y.coerceIn(-maxY, maxY))
        }
    }

    val mapOffsetToNormalized: (Offset) -> Pair<Double, Double> = { pos ->
        val sz = currentBoxSize
        val bmp = currentFrame
        if (sz.width <= 0 || sz.height <= 0) {
            cursorNx to cursorNy
        } else if (bmp == null || bmp.width <= 0 || bmp.height <= 0) {
            val nx = (pos.x / sz.width.toFloat()).toDouble().coerceIn(0.0, 1.0)
            val ny = (pos.y / sz.height.toFloat()).toDouble().coerceIn(0.0, 1.0)
            nx to ny
        } else {
            val centerX = sz.width / 2f
            val centerY = sz.height / 2f
            val z = currentZoom
            val p = currentPan
            val unzoomedX = centerX + (pos.x - centerX - p.x) / z
            val unzoomedY = centerY + (pos.y - centerY - p.y) / z

            val scale = minOf(
                sz.width.toFloat() / bmp.width.toFloat(),
                sz.height.toFloat() / bmp.height.toFloat(),
            )
            val drawW = bmp.width * scale
            val drawH = bmp.height * scale
            val offsetX = (sz.width - drawW) / 2f
            val offsetY = (sz.height - drawH) / 2f
            val nx = ((unzoomedX - offsetX) / drawW).toDouble().coerceIn(0.0, 1.0)
            val ny = ((unzoomedY - offsetY) / drawH).toDouble().coerceIn(0.0, 1.0)
            nx to ny
        }
    }

    val imageBitmap = remember(frame) { frame?.asImageBitmap() }

    val cardModifier = when {
        isLandscape -> Modifier.fillMaxSize()
        isFullscreen -> Modifier.fillMaxWidth().height(460.dp)
        else -> Modifier.fillMaxWidth().aspectRatio(16f / 10f)
    }

    Card(
        modifier = cardModifier,
        shape = if (isLandscape) RoundedCornerShape(0.dp) else RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF060B14)),
        border = if (isLandscape) null else BorderStroke(1.dp, palette.border.copy(alpha = 0.72f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { boxSize = it }
                .pointerInput(enablePinchZoom, isConnected) {
                    if (!enablePinchZoom || !isConnected) return@pointerInput
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressedCount = event.changes.count { it.pressed }
                            if (pressedCount >= 2) {
                                val zoomDelta = event.calculateZoom()
                                val panDelta = event.calculatePan()
                                val nextZoom = (zoomScale * zoomDelta).coerceIn(1f, 3f)
                                zoomScale = nextZoom
                                panOffset = clampPan(panOffset + panDelta, nextZoom)
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .pointerInput(isConnected) {
                    if (!isConnected) return@pointerInput
                    detectTapGestures(
                        onDoubleTap = { pos ->
                            if (currentViewOnly) return@detectTapGestures
                            pulsePoint = pos
                            pulseIsRight = false
                            pulseTrigger++
                            if (currentTouchpad) {
                                currentSendMouse("dblclick", cursorNx, cursorNy, 0, 0)
                            } else {
                                val (nx, ny) = mapOffsetToNormalized(pos)
                                cursorNx = nx; cursorNy = ny
                                currentSendMouse("dblclick", nx, ny, 0, 0)
                            }
                        },
                        onLongPress = { pos ->
                            if (currentViewOnly) return@detectTapGestures
                            pulsePoint = pos
                            pulseIsRight = true
                            pulseTrigger++
                            if (currentTouchpad) {
                                currentSendMouse("click", cursorNx, cursorNy, 1, 0)
                            } else {
                                val (nx, ny) = mapOffsetToNormalized(pos)
                                cursorNx = nx; cursorNy = ny
                                currentSendMouse("click", nx, ny, 1, 0)
                            }
                        },
                        onTap = { pos ->
                            if (currentViewOnly) return@detectTapGestures
                            pulsePoint = pos
                            pulseIsRight = false
                            pulseTrigger++
                            if (currentTouchpad) {
                                currentSendMouse("click", cursorNx, cursorNy, 0, 0)
                            } else {
                                val (nx, ny) = mapOffsetToNormalized(pos)
                                cursorNx = nx; cursorNy = ny
                                currentSendMouse("click", nx, ny, 0, 0)
                            }
                        },
                    )
                }
                .pointerInput(isConnected) {
                    if (!isConnected) return@pointerInput
                    detectDragGestures(
                        onDragStart = { pos ->
                            if (currentViewOnly) return@detectDragGestures
                            if (!currentTouchpad) {
                                val (nx, ny) = mapOffsetToNormalized(pos)
                                cursorNx = nx; cursorNy = ny
                                currentSendMouse("down", nx, ny, 0, 0)
                            }
                        },
                        onDrag = { change, dragAmount ->
                            if (currentViewOnly || change.isConsumed) return@detectDragGestures
                            change.consume()
                            if (currentTouchpad) {
                                val w = currentBoxSize.width.coerceAtLeast(1).toDouble()
                                val h = currentBoxSize.height.coerceAtLeast(1).toDouble()
                                cursorNx = (cursorNx + (dragAmount.x / w) * 1.4).coerceIn(0.0, 1.0)
                                cursorNy = (cursorNy + (dragAmount.y / h) * 1.4).coerceIn(0.0, 1.0)
                                currentSendMouse("move", cursorNx, cursorNy, 0, 0)
                            } else {
                                val (nx, ny) = mapOffsetToNormalized(change.position)
                                cursorNx = nx; cursorNy = ny
                                currentSendMouse("move", nx, ny, 0, 0)
                            }
                        },
                        onDragEnd = {
                            if (currentViewOnly) return@detectDragGestures
                            if (!currentTouchpad) {
                                currentSendMouse("up", cursorNx, cursorNy, 0, 0)
                            }
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            if (imageBitmap != null && isConnected && screenAllowed && !isScreenSharePaused) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = "Windows remote desktop stream",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(
                            scaleX = zoomScale,
                            scaleY = zoomScale,
                            translationX = panOffset.x,
                            translationY = panOffset.y,
                        ),
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(20.dp),
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(color = palette.primary)
                        Spacer(Modifier.height(12.dp))
                    }
                    Text(
                        text = when {
                            isBusy -> "Waiting for Accept on Windows Host…"
                            isConnected && isScreenSharePaused -> "Screen-share paused (Battery Saver Pad)"
                            isConnected && !screenAllowed -> "Screen capture paused on Windows Host"
                            else -> "No active desktop stream"
                        },
                        color = Color(0xFFEAF3FF),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = when {
                            isConnected && isScreenSharePaused ->
                                "Video capture is stopped on your PC to save battery. Slide here to move the cursor, tap to click, or hold to right-click."
                            isConnected && !screenAllowed ->
                                "Enable Screen capture in the Windows Host dashboard to resume video."
                            else ->
                                "Tap Connect to view your Windows desktop and touch directly, or use Pause Video for battery-saving control."
                        },
                        color = Color(0xFF93A8C6),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            if (isConnected && pulsePoint != null && pulseProgress.value < 1f) {
                val p = pulsePoint!!
                val t = pulseProgress.value
                val ringColor = if (pulseIsRight) palette.secondary else palette.primary
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawCircle(
                        color = ringColor.copy(alpha = (1f - t) * 0.85f),
                        radius = 12f + (t * 42f),
                        center = p,
                        style = Stroke(width = 3f),
                    )
                }
            }

            if (isConnected && zoomScale > 1.05f) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color(0xCC09111F),
                    border = BorderStroke(1.dp, Color(0xFF2B4368)),
                    modifier = Modifier.align(Alignment.BottomStart).padding(10.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${"%.1f".format(zoomScale)}×",
                            color = Color(0xFF4AD8FF),
                            style = MaterialTheme.typography.labelSmall.merge(
                                TextStyle(fontFeatureSettings = "tnum"),
                            ),
                        )
                        TextButton(onClick = { zoomScale = 1f; panOffset = Offset.Zero }) {
                            Text("Reset", color = Color(0xFFEAF3FF), maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    hostCount: Int,
    pairedCount: Int,
    themeMode: ThemeMode,
    themeStyle: ThemeStyle,
    notificationsEnabled: Boolean,
    compactLayout: Boolean,
    autoOpenSession: Boolean,
    unreadAlerts: Int,
    streamQuality: StreamQualityPreset,
    session: LiveSessionSnapshot,
    keepScreenAwake: Boolean,
    confirmOnLeave: Boolean,
    experimentalLandscape: Boolean,
    experimentalDirectTouchZoom: Boolean,
    updateRepo: String,
    isCheckingUpdate: Boolean,
    isDownloadingUpdate: Boolean,
    updateProgress: Int,
    updateStatusMessage: String,
    availableRelease: RemoteReleaseInfo?,
    palette: PcConnectPalette,
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onSelectThemeStyle: (ThemeStyle) -> Unit,
    onToggleNotifications: (Boolean) -> Unit,
    onOpenNotificationCenter: () -> Unit,
    onToggleCompactLayout: (Boolean) -> Unit,
    onToggleAutoOpenSession: (Boolean) -> Unit,
    onToggleConfirmOnLeave: (Boolean) -> Unit,
    onSelectStreamQuality: (StreamQualityPreset) -> Unit,
    onToggleScreenSharePaused: () -> Unit,
    onToggleBatterySaver: () -> Unit,
    onToggleAudioStreaming: () -> Unit,
    onToggleClipboardSync: () -> Unit,
    onToggleKeepAwake: () -> Unit,
    onToggleExperimentalLandscape: (Boolean) -> Unit,
    onToggleExperimentalDirectTouchZoom: (Boolean) -> Unit,
    onUpdateRepoChange: (String) -> Unit,
    onCheckUpdates: () -> Unit,
    onDownloadAndInstallUpdate: () -> Unit,
    onOpenWalkthrough: () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(20.dp),
    ) {
        Text(
            text = "PC Connect",
            color = palette.primary,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Customize & Settings",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = palette.ink,
        )
        Spacer(Modifier.height(16.dp))

        ThemeStudioCard(
            themeMode = themeMode,
            themeStyle = themeStyle,
            palette = palette,
            onSelectThemeMode = onSelectThemeMode,
            onSelectThemeStyle = onSelectThemeStyle,
        )

        Spacer(Modifier.height(12.dp))

        // Notifications & Workspace Customization
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = palette.surface),
            border = BorderStroke(1.dp, palette.secondary.copy(alpha = 0.4f)),
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Notifications & workspace",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.ink,
                    )
                    OutlinedButton(
                        onClick = onOpenNotificationCenter,
                        shape = RoundedCornerShape(50),
                    ) {
                        Text(
                            text = if (unreadAlerts > 0) "Alerts ($unreadAlerts)" else "Activity Feed",
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                SettingToggleRow(
                    title = "Live status & alert notifications",
                    subtitle = "Shows active connection metrics, file save confirmations, and error alerts in Android notifications.",
                    checked = notificationsEnabled,
                    palette = palette,
                    onCheckedChange = onToggleNotifications,
                )
                HorizontalDivider(color = palette.border.copy(alpha = 0.5f))
                SettingToggleRow(
                    title = "Auto-open Session on connect",
                    subtitle = "Jumps straight to Remote Session when connecting to a paired PC.",
                    checked = autoOpenSession,
                    palette = palette,
                    onCheckedChange = onToggleAutoOpenSession,
                )
                HorizontalDivider(color = palette.border.copy(alpha = 0.5f))
                SettingToggleRow(
                    title = "Compact host cards",
                    subtitle = "Tighter card spacing so more saved PCs fit on screen.",
                    checked = compactLayout,
                    palette = palette,
                    onCheckedChange = onToggleCompactLayout,
                )
                HorizontalDivider(color = palette.border.copy(alpha = 0.5f))
                SettingToggleRow(
                    title = "Confirm before leaving session (Leave / Stay)",
                    subtitle = "Asks Leave or Stay when tapping Disconnect or Back during an active PC connection.",
                    checked = confirmOnLeave,
                    palette = palette,
                    onCheckedChange = onToggleConfirmOnLeave,
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // Battery & Power Optimization
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = palette.surface),
            border = BorderStroke(1.dp, palette.onlineText.copy(alpha = 0.4f)),
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Battery & power saver",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = palette.ink,
                )
                SettingToggleRow(
                    title = "Don't screen-share (control-only)",
                    subtitle = "Stops desktop capture & JPEG streaming on your PC while keeping touch/trackpad, keyboard, clipboard, and file saving active.",
                    checked = session.isScreenSharePaused,
                    palette = palette,
                    onCheckedChange = { onToggleScreenSharePaused() },
                )
                HorizontalDivider(color = palette.border.copy(alpha = 0.5f))
                SettingToggleRow(
                    title = "Battery saver mode",
                    subtitle = "Caps stream to 6 fps (800px), pauses audio streaming, and lowers heartbeat frequency.",
                    checked = session.isBatterySaverMode,
                    palette = palette,
                    onCheckedChange = { onToggleBatterySaver() },
                )
                HorizontalDivider(color = palette.border.copy(alpha = 0.5f))
                SettingToggleRow(
                    title = "Audio streaming",
                    subtitle = "Turn off to stop WASAPI audio capture on Windows and AudioTrack playback on phone.",
                    checked = session.isAudioStreamingEnabled,
                    palette = palette,
                    onCheckedChange = { onToggleAudioStreaming() },
                )
                HorizontalDivider(color = palette.border.copy(alpha = 0.5f))
                SettingToggleRow(
                    title = "Clipboard sync",
                    subtitle = "Disable to stop background clipboard polling on PC and phone.",
                    checked = session.isClipboardSyncEnabled,
                    palette = palette,
                    onCheckedChange = { onToggleClipboardSync() },
                )
                HorizontalDivider(color = palette.border.copy(alpha = 0.5f))
                SettingToggleRow(
                    title = "Keep phone screen awake during video",
                    subtitle = "Prevents phone display sleep while live desktop video is streaming.",
                    checked = keepScreenAwake,
                    palette = palette,
                    onCheckedChange = { onToggleKeepAwake() },
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // Experimental Lab
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = palette.surface),
            border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.45f)),
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Experimental features",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.ink,
                    )
                    Surface(shape = RoundedCornerShape(50), color = palette.badgeBg) {
                        Text(
                            text = "LAB",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = palette.badgeText,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                SettingToggleRow(
                    title = "Landscape remote mode",
                    subtitle = "Rotates phone into full-screen landscape with a collapsible floating HUD. Automatically restores portrait on exit or disconnect.",
                    checked = experimentalLandscape,
                    palette = palette,
                    onCheckedChange = onToggleExperimentalLandscape,
                )
                HorizontalDivider(color = palette.border.copy(alpha = 0.5f))
                SettingToggleRow(
                    title = "Precision direct touch & pinch zoom",
                    subtitle = "Pinch 1×–3× and pan with two fingers to click small Windows targets accurately. Pair with View-Only lock to prevent accidental taps.",
                    checked = experimentalDirectTouchZoom,
                    palette = palette,
                    onCheckedChange = onToggleExperimentalDirectTouchZoom,
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = palette.surface),
            border = BorderStroke(1.dp, palette.border.copy(alpha = 0.72f)),
        ) {
            Column(Modifier.padding(18.dp)) {
                Text(
                    text = "Stream quality",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = palette.ink,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Tune desktop capture width, JPEG compression, and target frame rate for battery vs sharpness.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.muted,
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StreamQualityPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = streamQuality == preset,
                            onClick = { onSelectStreamQuality(preset) },
                            label = { Text(preset.label, fontWeight = FontWeight.SemiBold, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.badgeBg,
                                selectedLabelColor = palette.badgeText,
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Active preset: up to ${streamQuality.maxWidth}px · ${streamQuality.targetFps} fps · ${streamQuality.jpegQuality}% JPEG",
                    style = MaterialTheme.typography.labelSmall.merge(
                        TextStyle(fontFeatureSettings = "tnum"),
                    ),
                    color = palette.muted,
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // Remote Self-Update + GitHub / Support / Companion Projects
        val context = LocalContext.current
        fun openExternalUrl(url: String) {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = palette.surface),
            border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.45f)),
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Remote updates & links",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.ink,
                        )
                        Text(
                            text = "In-app GitHub Releases updater & official Sami (1149CipherX) links",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.muted,
                        )
                    }
                    Surface(
                        color = palette.badgeBg,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, palette.border.copy(alpha = 0.7f)),
                    ) {
                        Text(
                            text = "v${RemoteUpdater.APP_VERSION}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.badgeText,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }

                OutlinedTextField(
                    value = updateRepo,
                    onValueChange = onUpdateRepoChange,
                    label = { Text("GitHub releases repo (owner/repo)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onCheckUpdates,
                        enabled = !isCheckingUpdate && !isDownloadingUpdate,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            text = if (isCheckingUpdate) "Checking..." else "Check Updates",
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    if (availableRelease?.isNewer == true && !availableRelease.downloadUrl.isNullOrBlank()) {
                        Button(
                            onClick = onDownloadAndInstallUpdate,
                            enabled = !isDownloadingUpdate,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.onlineText,
                                contentColor = Color.White,
                            ),
                        ) {
                            Text(
                                text = if (isDownloadingUpdate) "$updateProgress%" else "Install v${availableRelease.version}",
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }

                if (isDownloadingUpdate) {
                    LinearProgressIndicator(
                        progress = { (updateProgress.coerceIn(0, 100) / 100f) },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                    )
                }

                Text(
                    text = updateStatusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.muted,
                )

                HorizontalDivider(color = palette.border.copy(alpha = 0.5f))

                Text(
                    text = "Sami (1149CipherX) · GitHub, Support & Other Projects",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.ink,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { openExternalUrl(RemoteUpdater.URL_GITHUB_PROFILE) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("GitHub Profile", maxLines = 1, softWrap = false)
                    }
                    Button(
                        onClick = { openExternalUrl(RemoteUpdater.URL_SUPPORT) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Support", maxLines = 1, softWrap = false)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { openExternalUrl(RemoteUpdater.URL_PROJECT_NOVA) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("NOVA Super-App", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = { openExternalUrl(RemoteUpdater.URL_PROJECT_MINI) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Mini Projects", maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = palette.surface),
            border = BorderStroke(1.dp, palette.border.copy(alpha = 0.72f)),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Guided walkthrough",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.ink,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Review LAN discovery, PIN pairing, landscape touch, file saving, and security guardrails.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted,
                    )
                }
                OutlinedButton(onClick = onOpenWalkthrough, shape = RoundedCornerShape(12.dp)) {
                    Text("Replay", maxLines = 1, softWrap = false)
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        InfoCard(
            title = "Discovery & ports",
            body = "LAN discovery uses UDP port 48250. Control and pairing use TLS on TCP port 48251 (or your custom port), and media/audio/file transfer use TLS on TCP port 48252.",
            palette = palette,
        )
        Spacer(Modifier.height(12.dp))
        InfoCard(
            title = "Security & TLS pinning",
            body = "Pairing requires the Windows Host's 6-digit PIN and manual Accept approval. Files saved from PC are SHA-256 verified before saving to Downloads/PC Connect.",
            palette = palette,
        )
        Spacer(Modifier.height(12.dp))
            InfoCard(
                title = "Saved endpoints",
                body = "$hostCount saved PC${if (hostCount == 1) "" else "s"} ($pairedCount paired).",
                palette = palette,
            )
        }
}

@Composable
private fun LeaveOrStayDialog(
    title: String,
    hostName: String,
    palette: PcConnectPalette,
    onStay: () -> Unit,
    onLeave: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onStay,
        containerColor = palette.surface,
        titleContentColor = palette.ink,
        textContentColor = palette.muted,
        title = {
            Text(
                text = title,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Text(
                text = "You are currently connected to $hostName. Choose Stay to keep your session running, or Leave to disconnect cleanly.",
            )
        },
        confirmButton = {
            Button(
                onClick = onLeave,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.dangerText,
                    contentColor = Color.White,
                ),
            ) {
                Text("Leave")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onStay) {
                Text("Stay")
            }
        },
    )
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    palette: PcConnectPalette,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = palette.ink,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.muted,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private data class WalkthroughStepData(
    val badge: String,
    val title: String,
    val summary: String,
    val highlight: String,
)

private val WALKTHROUGH_STEPS = listOf(
    WalkthroughStepData(
        badge = "1 / 5 · DISCOVERY",
        title = "Scan LAN & verify identity",
        summary = "Start the Windows Host on your PC, then tap Scan LAN (Wi-Fi) or Bluetooth to connect with verified pairing.",
        highlight = "Security: Compare the short SHA-256 fingerprint with the Windows Host before trusting.",
    ),
    WalkthroughStepData(
        badge = "2 / 5 · PAIRING",
        title = "Verify once — no repeat prompts",
        summary = "Enter the 6-digit PIN shown on Windows and click Accept once. Verified devices pin the host certificate and reconnect directly next time.",
        highlight = "Security: You can revoke any paired device in one click on Windows.",
    ),
    WalkthroughStepData(
        badge = "3 / 5 · BATTERY & FILES",
        title = "Save battery & save PC files",
        summary = "Use Pause Video (Don't screen-share) or Battery Saver to cut radio & CPU drain, and save files from your PC straight into Downloads/PC Connect.",
        highlight = "SHA-256 verified transfers over encrypted TLS.",
    ),
    WalkthroughStepData(
        badge = "4 / 5 · EXPERIMENTAL",
        title = "Landscape mode & Direct Touch",
        summary = "Tap Landscape in Session for a full-screen wide desktop view. Tap or drag anywhere to touch the Windows screen, or pinch 1×–3× to zoom in.",
        highlight = "Usability: Exit Landscape or press Back anytime to return smoothly to portrait.",
    ),
    WalkthroughStepData(
        badge = "5 / 5 · HELP & SAFETY",
        title = "Diagnostics, View-Only & revoke",
        summary = "Use the Help tab for 1-tap reachability & TLS checks, toggle View-Only to lock clicks, or revoke any paired device from Windows.",
        highlight = "Full control: Built-in error links jump straight to the matching fix.",
    ),
)

@Composable
private fun WalkthroughDialog(
    stepIndex: Int,
    palette: PcConnectPalette,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSkip: () -> Unit,
    onStartScanning: () -> Unit,
) {
    val safeIndex = stepIndex.coerceIn(0, WALKTHROUGH_STEPS.lastIndex)
    val step = WALKTHROUGH_STEPS[safeIndex]
    val isLast = safeIndex == WALKTHROUGH_STEPS.lastIndex

    Dialog(
        onDismissRequest = onSkip,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = palette.surface),
            border = BorderStroke(1.dp, palette.border),
        ) {
            Column(Modifier.padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(shape = RoundedCornerShape(50), color = palette.badgeBg) {
                        Text(
                            text = step.badge,
                            style = MaterialTheme.typography.labelSmall.merge(
                                TextStyle(fontFeatureSettings = "tnum"),
                            ),
                            fontWeight = FontWeight.Bold,
                            color = palette.badgeText,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    TextButton(onClick = onSkip) {
                        Text("Skip", maxLines = 1, softWrap = false)
                    }
                }

                Spacer(Modifier.height(12.dp))

                AnimatedContent(
                    targetState = safeIndex,
                    transitionSpec = {
                        (fadeIn(tween(240)) + scaleIn(initialScale = 0.94f, animationSpec = tween(240))) togetherWith
                            (fadeOut(tween(150)) + scaleOut(targetScale = 0.97f, animationSpec = tween(150)))
                    },
                    label = "walkthroughStage",
                ) { idx ->
                    val active = WALKTHROUGH_STEPS[idx]
                    Column {
                        WalkthroughIllustration(stepIndex = idx, palette = palette)
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = active.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = palette.ink,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = active.summary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.muted,
                        )
                        Spacer(Modifier.height(12.dp))
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.surfaceAlt,
                            border = BorderStroke(1.dp, palette.border.copy(alpha = 0.65f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = active.highlight,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = palette.ink,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    WALKTHROUGH_STEPS.indices.forEach { idx ->
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 3.dp)
                                .height(6.dp)
                                .width(if (idx == safeIndex) 20.dp else 6.dp)
                                .clip(CircleShape)
                                .background(if (idx == safeIndex) palette.primary else palette.border),
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (safeIndex > 0) {
                        OutlinedButton(
                            onClick = onPrevious,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, palette.border),
                        ) {
                            Text("Back", maxLines = 1, softWrap = false)
                        }
                    } else {
                        Spacer(Modifier.width(1.dp))
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isLast) {
                            OutlinedButton(onClick = onSkip, shape = RoundedCornerShape(12.dp)) {
                                Text("Done", maxLines = 1, softWrap = false)
                            }
                            Button(onClick = onStartScanning, shape = RoundedCornerShape(12.dp)) {
                                Text("Scan LAN", maxLines = 1, softWrap = false)
                            }
                        } else {
                            Button(onClick = onNext, shape = RoundedCornerShape(12.dp)) {
                                Text("Next", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WalkthroughIllustration(stepIndex: Int, palette: PcConnectPalette) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.logoContainerBg,
        border = BorderStroke(1.dp, palette.border.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth().height(126.dp),
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            val w = size.width
            val h = size.height
            val primary = palette.primary
            val secondary = palette.secondary
            val ink = palette.ink

            when (stepIndex) {
                0 -> {
                    drawRoundRect(
                        color = primary,
                        topLeft = Offset(w * 0.14f, h * 0.22f),
                        size = Size(w * 0.28f, h * 0.52f),
                        cornerRadius = CornerRadius(12f, 12f),
                        style = Stroke(width = 5f),
                    )
                    listOf(0.22f, 0.36f, 0.5f).forEach { r ->
                        drawCircle(
                            color = secondary.copy(alpha = 0.65f),
                            radius = h * r,
                            center = Offset(w * 0.72f, h * 0.5f),
                            style = Stroke(width = 3.5f),
                        )
                    }
                    drawCircle(color = primary, radius = 9f, center = Offset(w * 0.72f, h * 0.5f))
                }
                1 -> {
                    val boxW = w * 0.1f
                    repeat(6) { idx ->
                        val x = w * 0.11f + idx * (boxW + 10f)
                        drawRoundRect(
                            color = primary,
                            topLeft = Offset(x, h * 0.3f),
                            size = Size(boxW, h * 0.42f),
                            cornerRadius = CornerRadius(10f, 10f),
                            style = Stroke(width = 4f),
                        )
                        drawCircle(color = ink, radius = 5f, center = Offset(x + boxW / 2f, h * 0.51f))
                    }
                }
                2 -> {
                    drawRoundRect(
                        color = palette.onlineText,
                        topLeft = Offset(w * 0.18f, h * 0.24f),
                        size = Size(w * 0.26f, h * 0.52f),
                        cornerRadius = CornerRadius(14f, 14f),
                        style = Stroke(width = 5f),
                    )
                    drawRoundRect(
                        color = primary,
                        topLeft = Offset(w * 0.54f, h * 0.24f),
                        size = Size(w * 0.28f, h * 0.52f),
                        cornerRadius = CornerRadius(14f, 14f),
                    )
                }
                3 -> {
                    drawRoundRect(
                        color = ink,
                        topLeft = Offset(w * 0.15f, h * 0.12f),
                        size = Size(w * 0.70f, h * 0.76f),
                        cornerRadius = CornerRadius(18f, 18f),
                        style = Stroke(width = 5f),
                    )
                    drawCircle(
                        color = primary,
                        radius = h * 0.24f,
                        center = Offset(w * 0.5f, h * 0.5f),
                        style = Stroke(width = 4f),
                    )
                    drawCircle(color = secondary, radius = 8f, center = Offset(w * 0.5f, h * 0.5f))
                }
                else -> {
                    drawCircle(
                        color = palette.onlineText,
                        radius = h * 0.34f,
                        center = Offset(w * 0.5f, h * 0.5f),
                        style = Stroke(width = 5f),
                    )
                    drawRoundRect(
                        color = palette.onlineText,
                        topLeft = Offset(w * 0.44f, h * 0.44f),
                        size = Size(w * 0.12f, h * 0.22f),
                        cornerRadius = CornerRadius(8f, 8f),
                    )
                }
            }
        }
    }
}

@Composable
private fun InfoCard(
    title: String,
    body: String,
    palette: PcConnectPalette,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(1.dp, palette.border.copy(alpha = 0.72f)),
    ) {
        Column(Modifier.padding(18.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = palette.ink,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.muted,
            )
        }
    }
}

@Composable
private fun PairHostDialog(
    host: PcHost,
    isBusy: Boolean,
    errorMessage: String?,
    palette: PcConnectPalette,
    onDismiss: () -> Unit,
    onTroubleshoot: () -> Unit,
    onSubmitPin: (String) -> Unit,
) {
    var pin by rememberSaveable(host.id) { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        containerColor = palette.surface,
        titleContentColor = palette.ink,
        textContentColor = palette.ink,
        title = { Text("Pair with ${host.name}") },
        text = {
            Column(
                modifier = Modifier.imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Enter the 6-digit PIN displayed on the Windows Host, then click Accept on your PC.",
                    color = palette.muted,
                    style = MaterialTheme.typography.bodySmall,
                )
                host.shortFingerprint()?.let { fp ->
                    Text(
                        text = "Expected TLS: $fp",
                        color = palette.muted,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                OutlinedTextField(
                    value = pin,
                    onValueChange = { input -> pin = input.filter(Char::isDigit).take(6) },
                    label = { Text("6-digit Pairing PIN") },
                    enabled = !isBusy,
                    singleLine = true,
                    textStyle = TextStyle(fontFeatureSettings = "tnum"),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { if (!isBusy) onSubmitPin(pin) }),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (isBusy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Waiting for Accept approval on Windows Host…",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.primary,
                        )
                    }
                }
                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            Button(enabled = !isBusy && pin.length == 6, onClick = { onSubmitPin(pin) }) {
                Text("Pair", maxLines = 1, softWrap = false)
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (errorMessage != null && !isBusy) {
                    TextButton(onClick = onTroubleshoot) {
                        Text("Troubleshoot", maxLines = 1, softWrap = false)
                    }
                }
                TextButton(enabled = !isBusy, onClick = onDismiss) {
                    Text("Cancel", maxLines = 1, softWrap = false)
                }
            }
        },
    )
}

@Composable
private fun TroubleshootScreen(
    hosts: List<PcHost>,
    selectedHost: PcHost?,
    activeTopic: TroubleshootTopic,
    isRunningDiagnostic: Boolean,
    diagnosticMessage: String?,
    diagnosticSuggestRepair: Boolean,
    palette: PcConnectPalette,
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    onSelectTopic: (TroubleshootTopic) -> Unit,
    onSelectHost: (String) -> Unit,
    onRunDiagnostic: (String) -> Unit,
    onScanLan: () -> Unit,
    onPairHost: (String) -> Unit,
    onEnableBatterySaver: () -> Unit,
    onOpenSession: () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(20.dp),
    ) {
        Text(
            text = "PC Connect",
            color = palette.primary,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Troubleshooting",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = palette.ink,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Run a live connection check or expand any issue below for quick fixes.",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.muted,
        )
        Spacer(Modifier.height(16.dp))

        // Live Host Reachability & TLS Check
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = palette.surface),
            border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.45f)),
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Live connection & TLS check",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = palette.ink,
                )
                if (hosts.isEmpty()) {
                    Text(
                        text = "No PCs saved yet. Tap Scan LAN to find your Windows PC automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted,
                    )
                    Button(onClick = onScanLan, shape = RoundedCornerShape(12.dp)) {
                        Text("Scan LAN", maxLines = 1, softWrap = false)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        hosts.forEach { item ->
                            FilterChip(
                                selected = item.id == selectedHost?.id,
                                onClick = { onSelectHost(item.id) },
                                label = { Text(item.name, maxLines = 1) },
                            )
                        }
                    }
                    if (selectedHost != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onRunDiagnostic(selectedHost.id) },
                                enabled = !isRunningDiagnostic,
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                if (isRunningDiagnostic) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = palette.onPrimary,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Testing…", maxLines = 1)
                                } else {
                                    Text("Test ${selectedHost.name}", maxLines = 1, softWrap = false)
                                }
                            }
                            if (diagnosticSuggestRepair) {
                                OutlinedButton(
                                    onClick = { onPairHost(selectedHost.id) },
                                    shape = RoundedCornerShape(12.dp),
                                ) {
                                    Text("Re-pair PC", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                    if (diagnosticMessage != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.surfaceAlt,
                            border = BorderStroke(1.dp, palette.border.copy(alpha = 0.65f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = diagnosticMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.ink,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        TroubleshootTopic.entries.forEach { topic ->
            val isExpanded = activeTopic == topic
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 5.dp)
                    .animateContentSize(tween(240, easing = FastOutSlowInEasing)),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = palette.surface),
                border = BorderStroke(
                    width = if (isExpanded) 1.5.dp else 1.dp,
                    color = if (isExpanded) palette.primary else palette.border.copy(alpha = 0.72f),
                ),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = topic.label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = palette.ink,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        TextButton(onClick = { onSelectTopic(topic) }) {
                            Text(if (isExpanded) "Open" else "Show fix", maxLines = 1)
                        }
                    }

                    if (isExpanded) {
                        Spacer(Modifier.height(10.dp))
                        val steps = when (topic) {
                            TroubleshootTopic.LAN_DISCOVERY -> listOf(
                                "Open PC Connect Windows Host and click Start host (green Online status).",
                                "Confirm phone and PC are on the same Wi-Fi (not guest isolation or VPN).",
                                "On Windows Host click Troubleshoot -> Copy firewall command and run in Admin PowerShell for UDP 48250 & TCP 48251-48252.",
                            )
                            TroubleshootTopic.CONNECTION_ERROR -> listOf(
                                "If the PC router IP changed, tap Scan LAN to refresh automatically.",
                                "Confirm Windows Host is Online and no duplicate Host window holds ports 48250-48252.",
                                "Use Test Connection above to verify TCP & TLS or Bluetooth RFCOMM reachability.",
                                "For Bluetooth mode: pair phone & PC in system Bluetooth Settings first, keep Windows Host started, and grant Bluetooth permissions.",
                            )
                            TroubleshootTopic.PAIRING_AUTH -> listOf(
                                "Enter the current 6-digit PIN shown on Windows and click Accept on the PC.",
                                "Once verified, your phone reconnects automatically without repeat prompts.",
                                "If revoked on Windows or reinstalled, tap Re-pair PC to pin the new TLS key.",
                            )
                            TroubleshootTopic.PERFORMANCE_TOUCH -> listOf(
                                "Tap Battery Saver or Pause Video in Session to reduce Wi-Fi & CPU drain.",
                                "In Direct Touch, pinch with two fingers (1×–3×) for precise small targets.",
                                "If clicks are blocked, check View-Only is Off on Android and Mouse & keyboard is checked on Windows.",
                            )
                            TroubleshootTopic.FILE_SAVE -> listOf(
                                "Confirm File save to phone is checked on the Windows Host dashboard.",
                                "Use Send file to phone on Windows or Save from PC in Session (up to 150 MB).",
                                "Saved files land in Downloads/PC Connect after SHA-256 checksum verification.",
                            )
                        }
                        StepListVisualCard(
                            steps = steps,
                            accentColor = palette.primary,
                            palette = palette,
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            when (topic) {
                                TroubleshootTopic.LAN_DISCOVERY,
                                TroubleshootTopic.CONNECTION_ERROR -> {
                                    Button(onClick = onScanLan, shape = RoundedCornerShape(10.dp)) {
                                        Text("Scan LAN now", maxLines = 1, softWrap = false)
                                    }
                                    if (selectedHost != null) {
                                        OutlinedButton(
                                            onClick = { onRunDiagnostic(selectedHost.id) },
                                            shape = RoundedCornerShape(10.dp),
                                        ) {
                                            Text("Run Check", maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                                TroubleshootTopic.PAIRING_AUTH -> {
                                    if (selectedHost != null) {
                                        Button(
                                            onClick = { onPairHost(selectedHost.id) },
                                            shape = RoundedCornerShape(10.dp),
                                        ) {
                                            Text("Re-pair ${selectedHost.name}", maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                                TroubleshootTopic.PERFORMANCE_TOUCH -> {
                                    Button(onClick = onEnableBatterySaver, shape = RoundedCornerShape(10.dp)) {
                                        Text("Use Battery Saver", maxLines = 1, softWrap = false)
                                    }
                                    OutlinedButton(onClick = onOpenSession, shape = RoundedCornerShape(10.dp)) {
                                        Text("Open Session", maxLines = 1, softWrap = false)
                                    }
                                }
                                TroubleshootTopic.FILE_SAVE -> {
                                    Button(onClick = onOpenSession, shape = RoundedCornerShape(10.dp)) {
                                        Text("Open Session", maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddOrEditHostDialog(
    editingHost: PcHost?,
    palette: PcConnectPalette,
    onDismiss: () -> Unit,
    onSave: (String, String, String) -> HostSaveError?,
) {
    var name by rememberSaveable(editingHost?.id) { mutableStateOf(editingHost?.name ?: "") }
    var address by rememberSaveable(editingHost?.id) { mutableStateOf(editingHost?.address ?: "") }
    var port by rememberSaveable(editingHost?.id) {
        mutableStateOf(editingHost?.port?.toString() ?: "")
    }
    var saveError by remember { mutableStateOf<HostSaveError?>(null) }

    val submit = {
        val result = onSave(name, address, port)
        if (result == null) {
            onDismiss()
        } else {
            saveError = result
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        titleContentColor = palette.ink,
        textContentColor = palette.ink,
        title = { Text(if (editingHost == null) "Add a PC" else "Edit PC") },
        text = {
            Column(
                modifier = Modifier.imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Save an endpoint locally. Pair with the 6-digit PIN before connecting.",
                    color = palette.muted,
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; saveError = null },
                    label = { Text("Display name") },
                    isError = saveError?.field == HostInputField.NAME,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Next,
                    ),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it; saveError = null },
                    label = { Text("Host name or IP address") },
                    placeholder = { Text("e.g. 192.168.1.20") },
                    isError = saveError?.field == HostInputField.ADDRESS,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Next,
                    ),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { input ->
                        port = input.filter { it.isDigit() }.take(5)
                        saveError = null
                    },
                    label = { Text("Control port (default 48251)") },
                    isError = saveError?.field == HostInputField.PORT,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                saveError?.let { error ->
                    Text(
                        text = error.message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = submit) {
                Text(
                    text = if (editingHost == null) "Save endpoint" else "Update endpoint",
                    maxLines = 1,
                    softWrap = false,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", maxLines = 1, softWrap = false) }
        },
    )
}

@Composable
private fun BluetoothDevicesDialog(
    devices: List<BluetoothBondedPc>,
    statusMessage: String?,
    needsPermission: Boolean,
    palette: PcConnectPalette,
    onRefresh: (Context) -> Unit,
    onSelectDevice: (BluetoothBondedPc) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        onRefresh(context)
    }

    LaunchedEffect(Unit) {
        val perms = BluetoothTransportHelper.requiredRuntimePermissions()
        if (perms.isNotEmpty() && !BluetoothTransportHelper.hasBluetoothPermission(context)) {
            permissionLauncher.launch(perms)
        } else {
            onRefresh(context)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        titleContentColor = palette.ink,
        textContentColor = palette.ink,
        title = { Text("Connect via Bluetooth") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.surfaceAlt,
                    border = BorderStroke(1.dp, palette.border.copy(alpha = 0.72f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "Note when using Bluetooth",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.primary,
                        )
                        Text(
                            text = "• Best for Mouse, Trackpad, Keyboard, Shortcuts, Clipboard & small files when Wi-Fi isn't available.\n" +
                                "• Screen sharing starts paused (Control-Only) and audio is off; optional video preview is capped (~4 fps, low res) due to Bluetooth bandwidth (~1–2 Mbps).\n" +
                                "• First pair your phone and Windows PC once in system Bluetooth Settings, and keep Windows Host running.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.muted,
                        )
                    }
                }

                if (needsPermission) {
                    val perms = BluetoothTransportHelper.requiredRuntimePermissions()
                    Button(
                        onClick = {
                            if (perms.isNotEmpty()) {
                                permissionLauncher.launch(perms)
                            } else {
                                onRefresh(context)
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Grant Bluetooth Permission", maxLines = 1, softWrap = false)
                    }
                }

                if (!statusMessage.isNullOrBlank()) {
                    Text(
                        text = statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted,
                    )
                }

                if (devices.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        devices.forEach { device ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = palette.background,
                                border = BorderStroke(1.dp, palette.border.copy(alpha = 0.65f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(
                                            text = device.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = palette.ink,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = device.address,
                                            style = MaterialTheme.typography.labelSmall.merge(
                                                TextStyle(fontFeatureSettings = "tnum"),
                                            ),
                                            color = palette.muted,
                                            maxLines = 1,
                                        )
                                    }
                                    Button(
                                        onClick = { onSelectDevice(device) },
                                        shape = RoundedCornerShape(10.dp),
                                    ) {
                                        Text("Select", maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { onRefresh(context) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Refresh", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("BT Settings", maxLines = 1, softWrap = false)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", maxLines = 1, softWrap = false)
            }
        },
    )
}
