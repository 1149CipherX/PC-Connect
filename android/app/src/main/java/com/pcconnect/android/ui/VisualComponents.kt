package com.pcconnect.android.ui

import android.Manifest
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pcconnect.android.TroubleshootTopic
import com.pcconnect.android.data.ThemeMode
import com.pcconnect.android.data.ThemeStyle
import com.pcconnect.android.network.ConnectionState
import com.pcconnect.android.network.LiveSessionSnapshot
import com.pcconnect.android.notifications.AndroidNotificationDispatcher
import com.pcconnect.android.notifications.AppNotificationEntry
import com.pcconnect.android.notifications.NotificationCategory

@Composable
fun BellIconButton(
    unreadCount: Int,
    palette: PcConnectPalette,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (unreadCount > 0) palette.badgeBg else palette.surfaceAlt,
        border = BorderStroke(
            width = 1.dp,
            color = if (unreadCount > 0) palette.primary.copy(alpha = 0.55f) else palette.border.copy(alpha = 0.75f),
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            val bellColor = if (unreadCount > 0) palette.primary else palette.ink
            Canvas(modifier = Modifier.size(16.dp)) {
                val w = size.width
                val h = size.height
                val path = Path().apply {
                    moveTo(w * 0.5f, h * 0.14f)
                    cubicTo(w * 0.25f, h * 0.14f, w * 0.22f, h * 0.42f, w * 0.22f, h * 0.65f)
                    lineTo(w * 0.12f, h * 0.78f)
                    lineTo(w * 0.88f, h * 0.78f)
                    lineTo(w * 0.78f, h * 0.65f)
                    cubicTo(w * 0.78f, h * 0.42f, w * 0.75f, h * 0.14f, w * 0.5f, h * 0.14f)
                    close()
                }
                drawPath(path = path, color = bellColor, style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round))
                drawCircle(color = bellColor, radius = 1.5.dp.toPx(), center = Offset(w * 0.5f, h * 0.88f))
            }
            if (unreadCount > 0) {
                Surface(shape = CircleShape, color = palette.primary) {
                    Text(
                        text = if (unreadCount > 9) "9+" else "$unreadCount",
                        style = MaterialTheme.typography.labelSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
                        color = palette.onPrimary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun HostsOverviewStrip(
    totalCount: Int,
    pairedCount: Int,
    unreadAlerts: Int,
    sessionState: ConnectionState,
    palette: PcConnectPalette,
) {
    val activeLabel = when (sessionState) {
        ConnectionState.CONNECTED -> "Online"
        ConnectionState.CONNECTING, ConnectionState.AWAITING_HOST_APPROVAL -> "Linking"
        ConnectionState.ERROR -> "Issue"
        ConnectionState.DISCONNECTED -> "Idle"
    }
    val activeColor = when (sessionState) {
        ConnectionState.CONNECTED -> palette.onlineText
        ConnectionState.CONNECTING, ConnectionState.AWAITING_HOST_APPROVAL -> palette.warningText
        ConnectionState.ERROR -> palette.dangerText
        ConnectionState.DISCONNECTED -> palette.muted
    }
    val activeBg = when (sessionState) {
        ConnectionState.CONNECTED -> palette.onlineBg
        ConnectionState.CONNECTING, ConnectionState.AWAITING_HOST_APPROVAL -> palette.warningBg
        ConnectionState.ERROR -> palette.dangerBg
        ConnectionState.DISCONNECTED -> palette.surfaceAlt
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StatTile(
            label = "Saved",
            value = "$totalCount",
            dotColor = palette.primary,
            containerColor = palette.surface,
            palette = palette,
            modifier = Modifier.weight(1f),
        )
        StatTile(
            label = "Verified",
            value = "$pairedCount",
            dotColor = palette.onlineText,
            containerColor = palette.surface,
            palette = palette,
            modifier = Modifier.weight(1f),
        )
        StatTile(
            label = if (unreadAlerts > 0) "Alerts ($unreadAlerts)" else "Link",
            value = activeLabel,
            dotColor = activeColor,
            containerColor = activeBg,
            palette = palette,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun StatTile(
    label: String,
    value: String,
    dotColor: Color,
    containerColor: Color,
    palette: PcConnectPalette,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(1.dp, palette.border.copy(alpha = 0.7f)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.merge(TextStyle(fontFeatureSettings = "tnum")),
                fontWeight = FontWeight.Bold,
                color = palette.ink,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun LiveTelemetryCard(
    session: LiveSessionSnapshot,
    isViewOnly: Boolean,
    isTouchpadMode: Boolean,
    palette: PcConnectPalette,
) {
    val isConnected = session.state == ConnectionState.CONNECTED
    val isError = session.state == ConnectionState.ERROR
    val isBusy = session.state == ConnectionState.CONNECTING ||
        session.state == ConnectionState.AWAITING_HOST_APPROVAL

    val bg by animateColorAsState(
        targetValue = when {
            isConnected -> palette.onlineBg
            isError -> palette.dangerBg
            isBusy -> palette.warningBg
            else -> palette.surface
        },
        animationSpec = tween(250, easing = FastOutSlowInEasing),
        label = "telemetryBg",
    )
    val accentColor = when {
        isConnected -> palette.onlineText
        isError -> palette.dangerText
        isBusy -> palette.warningText
        else -> palette.muted
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = bg,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(accentColor))
                    Text(
                        text = session.statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isConnected) palette.onlineText else palette.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (session.isBluetoothTransport) palette.secondary.copy(alpha = 0.18f) else palette.badgeBg,
                ) {
                    Text(
                        text = if (session.isBluetoothTransport) "Bluetooth" else "Wi-Fi TLS",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (session.isBluetoothTransport) palette.secondary else palette.badgeText,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    )
                }
            }

            if (isConnected) {
                // Visual telemetry row: Signal bars + FPS progress + Capability indicators
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SignalBarsBadge(latencyMs = session.latencyMs, palette = palette)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = palette.surface.copy(alpha = 0.78f),
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = if (session.isScreenSharePaused) {
                                        "Control-Only"
                                    } else if (session.frameWidth > 0) {
                                        "${session.frameWidth}×${session.frameHeight}"
                                    } else {
                                        "Waiting video"
                                    },
                                    style = MaterialTheme.typography.labelSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.ink,
                                    maxLines = 1,
                                )
                                Text(
                                    text = if (session.isScreenSharePaused) "0 fps" else "${session.fps} fps",
                                    style = MaterialTheme.typography.labelSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
                                    fontWeight = FontWeight.Bold,
                                    color = accentColor,
                                    maxLines = 1,
                                )
                            }
                            LinearProgressIndicator(
                                progress = {
                                    if (session.isScreenSharePaused) {
                                        0f
                                    } else {
                                        (session.fps / 24f).coerceIn(0.08f, 1f)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)),
                                color = accentColor,
                                trackColor = palette.border.copy(alpha = 0.5f),
                            )
                        }
                    }
                }

                // Visual color dots for active features
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CapabilityDotPill(
                        label = "Screen",
                        active = session.capabilities.screenAllowed && !session.isScreenSharePaused,
                        palette = palette,
                    )
                    CapabilityDotPill(
                        label = if (isTouchpadMode) "Trackpad" else "Direct Touch",
                        active = session.capabilities.inputAllowed && !isViewOnly,
                        palette = palette,
                    )
                    CapabilityDotPill(
                        label = "Clipboard",
                        active = session.capabilities.clipboardAllowed && session.isClipboardSyncEnabled,
                        palette = palette,
                    )
                    CapabilityDotPill(
                        label = "Audio",
                        active = !session.isBluetoothTransport &&
                            session.capabilities.audioAllowed &&
                            session.isAudioStreamingEnabled,
                        palette = palette,
                    )
                    CapabilityDotPill(
                        label = "Files",
                        active = session.capabilities.fileTransferAllowed,
                        palette = palette,
                    )
                }
            }
        }
    }
}

@Composable
private fun SignalBarsBadge(latencyMs: Int?, palette: PcConnectPalette) {
    val activeBars = when {
        latencyMs == null -> 1
        latencyMs < 35 -> 4
        latencyMs < 85 -> 3
        latencyMs < 160 -> 2
        else -> 1
    }
    val barColor = when {
        latencyMs == null -> palette.muted
        latencyMs < 35 -> palette.onlineText
        latencyMs < 85 -> palette.warningText
        else -> palette.dangerText
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = palette.surface.copy(alpha = 0.78f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Canvas(modifier = Modifier.size(width = 20.dp, height = 16.dp)) {
                val barWidth = size.width / 5.5f
                val gap = barWidth * 0.45f
                for (i in 0 until 4) {
                    val hFrac = (i + 1) * 0.25f
                    val h = size.height * hFrac
                    val x = i * (barWidth + gap)
                    val color = if (i < activeBars) barColor else palette.border
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(x, size.height - h),
                        size = Size(barWidth, h),
                        cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                    )
                }
            }
            Text(
                text = latencyMs?.let { "${it}ms" } ?: "--ms",
                style = MaterialTheme.typography.labelSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
                fontWeight = FontWeight.Bold,
                color = palette.ink,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CapabilityDotPill(
    label: String,
    active: Boolean,
    palette: PcConnectPalette,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = palette.surface.copy(alpha = 0.8f),
        border = BorderStroke(1.dp, palette.border.copy(alpha = 0.55f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (active) palette.onlineText else palette.muted.copy(alpha = 0.45f)),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (active) palette.ink else palette.muted,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun ThemeStudioCard(
    themeMode: ThemeMode,
    themeStyle: ThemeStyle,
    palette: PcConnectPalette,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onSelectThemeStyle: (ThemeStyle) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.35f)),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "Theme Studio (7 Styles)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.ink,
                    )
                    Text(
                        text = "${themeStyle.label} · ${themeStyle.tagline}",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.primary,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Surface(shape = RoundedCornerShape(50), color = palette.badgeBg) {
                    Text(
                        text = if (palette.isDark) "DARK" else "LIGHT",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = palette.badgeText,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    )
                }
            }

            // Graphical Mode Switcher
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = themeMode == mode,
                        onClick = { onSelectThemeMode(mode) },
                        label = { Text(mode.label, fontWeight = FontWeight.SemiBold, maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = palette.badgeBg,
                            selectedLabelColor = palette.badgeText,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // 7 Visual Palette Swatch Tiles
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ThemeStyle.entries.forEach { style ->
                    val lightPreview = ThemeCatalog.paletteFor(style, isDark = false)
                    val darkPreview = ThemeCatalog.paletteFor(style, isDark = true)
                    val activePreview = ThemeCatalog.paletteFor(style, isDark = palette.isDark)
                    val selected = themeStyle == style

                    Surface(
                        onClick = { onSelectThemeStyle(style) },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) palette.badgeBg else palette.surfaceAlt,
                        border = BorderStroke(
                            width = if (selected) 2.dp else 1.dp,
                            color = if (selected) palette.primary else palette.border.copy(alpha = 0.7f),
                        ),
                        modifier = Modifier.width(102.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            // Dual Light/Dark split swatch graphic
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(CircleShape)
                                    .border(2.dp, activePreview.primary, CircleShape),
                            ) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    drawArc(
                                        color = lightPreview.background,
                                        startAngle = 90f,
                                        sweepAngle = 180f,
                                        useCenter = true,
                                    )
                                    drawArc(
                                        color = darkPreview.background,
                                        startAngle = -90f,
                                        sweepAngle = 180f,
                                        useCenter = true,
                                    )
                                    drawCircle(
                                        color = activePreview.primary,
                                        radius = size.minDimension * 0.24f,
                                        center = Offset(size.width * 0.5f, size.height * 0.5f),
                                    )
                                    drawCircle(
                                        color = activePreview.secondary,
                                        radius = size.minDimension * 0.11f,
                                        center = Offset(size.width * 0.74f, size.height * 0.72f),
                                    )
                                }
                            }
                            Text(
                                text = style.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                color = if (selected) palette.badgeText else palette.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun NotificationCenterDialog(
    notifications: List<AppNotificationEntry>,
    notificationsEnabled: Boolean,
    palette: PcConnectPalette,
    onToggleOsNotifications: (Boolean) -> Unit,
    onClearAll: () -> Unit,
    onOpenFix: (TroubleshootTopic) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var canPostOs by remember {
        mutableStateOf(AndroidNotificationDispatcher.canPostNotifications(context))
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        canPostOs = granted && AndroidNotificationDispatcher.canPostNotifications(context)
        if (granted) onToggleOsNotifications(true)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        titleContentColor = palette.ink,
        textContentColor = palette.ink,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Activity & Alerts")
                if (notifications.isNotEmpty()) {
                    TextButton(onClick = onClearAll) {
                        Text("Clear", maxLines = 1, softWrap = false)
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (AndroidNotificationDispatcher.requiresRuntimePermission() && !canPostOs) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.warningBg,
                        border = BorderStroke(1.dp, palette.warningText.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Phone notification bar alerts are off",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = palette.warningText,
                            )
                            Button(
                                onClick = {
                                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Enable Notification Alerts", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }

                if (notifications.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.surfaceAlt,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "All caught up",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = palette.ink,
                            )
                            Text(
                                text = "Connection status, pairing approvals, saved PC files, and error alerts appear here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.muted,
                            )
                        }
                    }
                } else {
                    notifications.forEach { item ->
                        val catBg = when (item.category) {
                            NotificationCategory.SESSION -> palette.onlineBg
                            NotificationCategory.PAIRING -> palette.badgeBg
                            NotificationCategory.FILE -> palette.surfaceAlt
                            NotificationCategory.ALERT -> palette.dangerBg
                            NotificationCategory.SYSTEM -> palette.warningBg
                        }
                        val catText = when (item.category) {
                            NotificationCategory.SESSION -> palette.onlineText
                            NotificationCategory.PAIRING -> palette.badgeText
                            NotificationCategory.FILE -> palette.primary
                            NotificationCategory.ALERT -> palette.dangerText
                            NotificationCategory.SYSTEM -> palette.warningText
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.background,
                            border = BorderStroke(1.dp, catText.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Surface(shape = RoundedCornerShape(50), color = catBg) {
                                        Text(
                                            text = item.category.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = catText,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                        )
                                    }
                                    Text(
                                        text = DateUtils.getRelativeTimeSpanString(
                                            item.timestampMillis,
                                            System.currentTimeMillis(),
                                            DateUtils.MINUTE_IN_MILLIS,
                                        ).toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.muted,
                                    )
                                }
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.ink,
                                )
                                Text(
                                    text = item.body,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.muted,
                                )
                                if (item.troubleshootTopic != null) {
                                    OutlinedButton(
                                        onClick = { onOpenFix(item.troubleshootTopic) },
                                        shape = RoundedCornerShape(10.dp),
                                    ) {
                                        Text("Open Fix Guide", maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("Done", maxLines = 1, softWrap = false)
            }
        },
    )
}

@Composable
fun StepListVisualCard(
    steps: List<String>,
    accentColor: Color,
    palette: PcConnectPalette,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        steps.forEachIndexed { index, stepText ->
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .padding(top = 1.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.16f))
                        .border(1.dp, accentColor.copy(alpha = 0.5f), CircleShape),
                ) {
                    Text(
                        text = "${index + 1}",
                        style = MaterialTheme.typography.labelSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
                        fontWeight = FontWeight.Bold,
                        color = accentColor,
                    )
                }
                Text(
                    text = stepText,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
