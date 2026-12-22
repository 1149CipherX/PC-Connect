package com.pcconnect.android.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.pcconnect.android.model.CustomShortcut
import com.pcconnect.android.model.WindowsKeyCatalog
import com.pcconnect.android.phonehost.PhoneHostSnapshot
import com.pcconnect.android.phonehost.PhoneScreenCastService

@Composable
fun PhoneOnWindowsCard(
    phoneHost: PhoneHostSnapshot,
    accessibilityReady: Boolean,
    palette: PcConnectPalette,
    onRotatePin: () -> Unit,
    onDecideViewer: (Boolean) -> Unit,
    onRevokeViewer: (String) -> Unit,
    onToggleAutoApprove: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val svcIntent = Intent(context, PhoneScreenCastService::class.java).apply {
                action = PhoneScreenCastService.ACTION_START
                putExtra(PhoneScreenCastService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(PhoneScreenCastService.EXTRA_RESULT_DATA, data)
            }
            ContextCompat.startForegroundService(context, svcIntent)
        }
    }
    val shareFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            com.pcconnect.android.phonehost.PhoneHostEngine.addSharedFilesFromPicker(context, uris)
        }
    }
    val audioPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(
            width = if (phoneHost.isViewerConnected || phoneHost.isHosting) 1.5.dp else 1.dp,
            color = if (phoneHost.isViewerConnected) palette.onlineText else palette.secondary.copy(alpha = 0.55f),
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "Phone on Windows (Reverse)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.ink,
                    )
                    Text(
                        text = phoneHost.statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = when {
                        phoneHost.isViewerConnected -> palette.onlineBg
                        phoneHost.isHosting -> palette.badgeBg
                        else -> palette.surfaceAlt
                    },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        phoneHost.isViewerConnected -> palette.onlineText
                                        phoneHost.isHosting -> palette.primary
                                        else -> palette.muted
                                    },
                                ),
                        )
                        Text(
                            text = when {
                                phoneHost.isViewerConnected -> "Streaming ${phoneHost.fps}fps"
                                phoneHost.isHosting -> "Ready"
                                else -> "Off"
                            },
                            style = MaterialTheme.typography.labelSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
                            fontWeight = FontWeight.Bold,
                            color = if (phoneHost.isViewerConnected) palette.onlineText else palette.ink,
                            maxLines = 1,
                        )
                    }
                }
            }

            // Endpoint + 6-digit Phone PIN + Accessibility Touch status
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.surfaceAlt,
                border = BorderStroke(1.dp, palette.border.copy(alpha = 0.65f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "PHONE PIN · ${phoneHost.localIp}:${phoneHost.port}",
                            style = MaterialTheme.typography.labelSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
                            color = palette.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = phoneHost.pin,
                            style = MaterialTheme.typography.titleLarge.merge(
                                TextStyle(fontFeatureSettings = "tnum"),
                            ),
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = palette.primary,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = onRotatePin, shape = RoundedCornerShape(10.dp)) {
                            Text("New PIN", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            // Pending Windows approval prompt
            phoneHost.pendingRequest?.let { req ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.badgeBg,
                    border = BorderStroke(1.5.dp, palette.primary),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (req.previouslyVerified) palette.onlineBg else palette.warningBg,
                            ) {
                                Text(
                                    text = if (req.previouslyVerified) "Verified PC ✓" else "New PC · PIN OK",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (req.previouslyVerified) palette.onlineText else palette.warningText,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                            Text(
                                text = req.viewerName,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = palette.ink,
                            )
                        }
                        Text(
                            text = "${req.viewerName} (${req.remoteAddress}) wants to view & control this phone",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.muted,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onDecideViewer(true) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Accept", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = { onDecideViewer(false) },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = palette.dangerBg,
                                    contentColor = palette.dangerText,
                                ),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Reject", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (phoneHost.isHosting) {
                    OutlinedButton(
                        onClick = {
                            context.startService(
                                Intent(context, PhoneScreenCastService::class.java).apply {
                                    action = PhoneScreenCastService.ACTION_STOP
                                },
                            )
                            com.pcconnect.android.phonehost.PhoneHostEngine.stopHosting()
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = palette.dangerBg,
                            contentColor = palette.dangerText,
                        ),
                        border = BorderStroke(1.dp, palette.dangerText.copy(alpha = 0.4f)),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Stop Sharing", maxLines = 1, softWrap = false)
                    }
                } else {
                    Button(
                        onClick = {
                            val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
                            if (mgr != null) {
                                mediaProjectionLauncher.launch(mgr.createScreenCaptureIntent())
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Share Phone to PC", maxLines = 1, softWrap = false)
                    }
                }

                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (accessibilityReady) palette.onlineBg else palette.warningBg,
                        contentColor = if (accessibilityReady) palette.onlineText else palette.warningText,
                    ),
                    border = BorderStroke(
                        1.dp,
                        (if (accessibilityReady) palette.onlineText else palette.warningText).copy(alpha = 0.4f),
                    ),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = if (accessibilityReady) "Touch Ready ✓" else "Enable Touch",
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            if (!accessibilityReady) {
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
                            text = "Touch, Back, Home & Recents require Accessibility",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.warningText,
                        )
                        Text(
                            text = "On Android 13–15 sideloaded APKs: first tap App Info -> ⋮ -> Allow restricted settings, then tap Enable Touch and turn ON 'PC Connect Phone Remote Control'.",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.ink,
                        )
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.parse("package:${context.packageName}"),
                                        ),
                                    )
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Open App Info (Allow Restricted)", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            // Auto-connect verified PCs toggle + Verified Windows PCs list (mirrors PC-on-Phone verified workflow)
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.surfaceAlt,
                border = BorderStroke(1.dp, palette.border.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "Auto-connect verified PCs",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.ink,
                        )
                        Text(
                            text = if (phoneHost.autoApproveVerifiedViewers) {
                                "Verified PCs reconnect without repeat prompts"
                            } else {
                                "Prompt Accept even for verified PCs"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.muted,
                        )
                    }
                    androidx.compose.material3.Switch(
                        checked = phoneHost.autoApproveVerifiedViewers,
                        onCheckedChange = onToggleAutoApprove,
                    )
                }
            }

            // Share Phone Files to Windows PC + Optional Android 10+ Audio Capture Permission
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.surfaceAlt,
                border = BorderStroke(1.dp, palette.border.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { shareFilesLauncher.launch(arrayOf("*/*")) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = if (phoneHost.sharedFilesCount > 0) {
                                    "Share Files (${phoneHost.sharedFilesCount})"
                                } else {
                                    "Share Files to PC"
                                },
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        if (phoneHost.sharedFilesCount > 0) {
                            OutlinedButton(
                                onClick = {
                                    com.pcconnect.android.phonehost.PhoneHostEngine.clearSharedFilesFromPicker()
                                },
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("Clear", maxLines = 1, softWrap = false)
                            }
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            val hasAudioPerm = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO,
                            ) == PackageManager.PERMISSION_GRANTED
                            if (!hasAudioPerm) {
                                OutlinedButton(
                                    onClick = { audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text("Allow Audio", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                    phoneHost.lastFileMessage?.let { fileMsg ->
                        Text(
                            text = fileMsg,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.primary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Verified Windows PCs",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = palette.ink,
                )
                Surface(shape = RoundedCornerShape(50), color = palette.badgeBg) {
                    Text(
                        text = "${phoneHost.verifiedViewers.size}",
                        style = MaterialTheme.typography.labelSmall.merge(TextStyle(fontFeatureSettings = "tnum")),
                        fontWeight = FontWeight.Bold,
                        color = palette.badgeText,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }

            if (phoneHost.verifiedViewers.isEmpty()) {
                Text(
                    text = "No verified PCs yet. Connect once from Windows using the 6-digit PIN to mark a PC Verified.",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.muted,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    phoneHost.verifiedViewers.forEach { viewer ->
                        val isActiveViewer = phoneHost.isViewerConnected && phoneHost.activeViewerId == viewer.viewerId
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isActiveViewer) palette.onlineBg else palette.background,
                            border = BorderStroke(
                                1.dp,
                                (if (isActiveViewer) palette.onlineText else palette.border).copy(alpha = 0.55f),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = viewer.viewerName,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = palette.ink,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Surface(shape = RoundedCornerShape(50), color = palette.onlineBg) {
                                            Text(
                                                text = if (isActiveViewer) "Verified · Active" else "Verified ✓",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = palette.onlineText,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
                                            )
                                        }
                                    }
                                    val rel = android.text.format.DateUtils.getRelativeTimeSpanString(
                                        viewer.lastConnectedMs,
                                        System.currentTimeMillis(),
                                        android.text.format.DateUtils.MINUTE_IN_MILLIS,
                                    )
                                    Text(
                                        text = "${viewer.remoteAddress.ifBlank { "Wi-Fi" }} · Last seen $rel",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                OutlinedButton(
                                    onClick = { onRevokeViewer(viewer.viewerId) },
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = palette.dangerBg,
                                        contentColor = palette.dangerText,
                                    ),
                                    border = BorderStroke(1.dp, palette.dangerText.copy(alpha = 0.35f)),
                                ) {
                                    Text("Revoke", maxLines = 1, softWrap = false)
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
fun EnhancedKeyboardControlCard(
    textBuffer: String,
    ctrlMod: Boolean,
    altMod: Boolean,
    shiftMod: Boolean,
    winMod: Boolean,
    customShortcuts: List<CustomShortcut>,
    palette: PcConnectPalette,
    inputWarning: String? = null,
    onTextChange: (String) -> Unit,
    onSendTyped: () -> Unit,
    onToggleCtrl: () -> Unit,
    onToggleAlt: () -> Unit,
    onToggleShift: () -> Unit,
    onToggleWin: () -> Unit,
    onSendVirtualKey: (Int) -> Unit,
    onSendShortcut: (Int, Boolean, Boolean, Boolean, Boolean) -> Unit,
    onTriggerCustomShortcut: (CustomShortcut) -> Unit,
    onAddCustomShortcut: (String, Int, String, Boolean, Boolean, Boolean, Boolean) -> Unit,
    onRemoveCustomShortcut: (String) -> Unit,
    onResetCustomShortcuts: () -> Unit,
) {
    var activeTab by rememberSaveable { mutableStateOf(0) } // 0=Core+Shortcuts, 1=F1-F12, 2=Media+Nav
    var showAddDialog by remember { mutableStateOf(false) }
    var manageMode by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(1.dp, palette.border.copy(alpha = 0.72f)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Keyboard, F-Keys & Shortcuts",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = palette.ink,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { manageMode = !manageMode }) {
                        Text(if (manageMode) "Done" else "Edit", maxLines = 1, softWrap = false)
                    }
                    Button(
                        onClick = { showAddDialog = true },
                        shape = RoundedCornerShape(50),
                    ) {
                        Text("+ Custom", maxLines = 1, softWrap = false)
                    }
                }
            }

            if (!inputWarning.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = palette.warningBg,
                    border = BorderStroke(1.dp, palette.warningText.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = inputWarning,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.warningText,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = textBuffer,
                    onValueChange = onTextChange,
                    label = { Text("Type text to send") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSendTyped() }),
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = onSendTyped, shape = RoundedCornerShape(10.dp)) {
                    Text("Send", maxLines = 1, softWrap = false)
                }
            }

            // Sticky modifier row (always visible so Ctrl/Alt/Shift/Win apply to F1..F12 & keys!)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = ctrlMod,
                    onClick = onToggleCtrl,
                    label = { Text("Ctrl", maxLines = 1) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = palette.badgeBg, selectedLabelColor = palette.badgeText),
                )
                FilterChip(
                    selected = altMod,
                    onClick = onToggleAlt,
                    label = { Text("Alt", maxLines = 1) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = palette.badgeBg, selectedLabelColor = palette.badgeText),
                )
                FilterChip(
                    selected = shiftMod,
                    onClick = onToggleShift,
                    label = { Text("Shift", maxLines = 1) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = palette.badgeBg, selectedLabelColor = palette.badgeText),
                )
                FilterChip(
                    selected = winMod,
                    onClick = onToggleWin,
                    label = { Text("Win", maxLines = 1) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = palette.badgeBg, selectedLabelColor = palette.badgeText),
                )
                OutlinedButton(onClick = { onSendVirtualKey(0x1B) }) { Text("Esc", maxLines = 1) }
                OutlinedButton(onClick = { onSendVirtualKey(0x09) }) { Text("Tab", maxLines = 1) }
                OutlinedButton(onClick = { onSendVirtualKey(0x08) }) { Text("Bksp", maxLines = 1) }
                OutlinedButton(onClick = { onSendVirtualKey(0x0D) }) { Text("Enter", maxLines = 1) }
                OutlinedButton(onClick = { onSendVirtualKey(0x2E) }) { Text("Del", maxLines = 1) }
            }

            // Tab selector: Core+Custom / F1-F12 / Media & Nav
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("Custom & Combos", "F1 – F12", "Media & Arrows").forEachIndexed { index, label ->
                    FilterChip(
                        selected = activeTab == index,
                        onClick = { activeTab = index },
                        label = { Text(label, fontWeight = FontWeight.SemiBold, maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = palette.primary,
                            selectedLabelColor = palette.onPrimary,
                        ),
                    )
                }
            }

            when (activeTab) {
                0 -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedButton(onClick = { onSendShortcut(0x43, false, true, false, false) }) { Text("Ctrl+C", maxLines = 1, softWrap = false) }
                        OutlinedButton(onClick = { onSendShortcut(0x56, false, true, false, false) }) { Text("Ctrl+V", maxLines = 1, softWrap = false) }
                        OutlinedButton(onClick = { onSendShortcut(0x58, false, true, false, false) }) { Text("Ctrl+X", maxLines = 1, softWrap = false) }
                        OutlinedButton(onClick = { onSendShortcut(0x5A, false, true, false, false) }) { Text("Ctrl+Z", maxLines = 1, softWrap = false) }
                        OutlinedButton(onClick = { onSendShortcut(0x41, false, true, false, false) }) { Text("Ctrl+A", maxLines = 1, softWrap = false) }
                        OutlinedButton(onClick = { onSendShortcut(0x53, false, true, false, false) }) { Text("Ctrl+S", maxLines = 1, softWrap = false) }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        customShortcuts.forEach { shortcut ->
                            Surface(
                                onClick = {
                                    if (manageMode) {
                                        onRemoveCustomShortcut(shortcut.id)
                                    } else {
                                        onTriggerCustomShortcut(shortcut)
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = if (manageMode) palette.dangerBg else palette.badgeBg,
                                border = BorderStroke(
                                    1.dp,
                                    if (manageMode) palette.dangerText.copy(alpha = 0.5f) else palette.primary.copy(alpha = 0.35f),
                                ),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        text = if (manageMode) "✕ ${shortcut.label}" else shortcut.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (manageMode) palette.dangerText else palette.badgeText,
                                        maxLines = 1,
                                    )
                                    Text(
                                        text = shortcut.comboDisplay(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.muted,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    if (manageMode) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Tap a shortcut to delete it.",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.muted,
                            )
                            TextButton(onClick = onResetCustomShortcuts) {
                                Text("Reset Defaults", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
                1 -> {
                    // Full F1-F12 row + sticky modifiers supported via onSendVirtualKey!
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Tip: Toggle Alt/Ctrl/Shift above then tap F4 for Alt+F4.",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.muted,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            WindowsKeyCatalog.functionKeys.take(6).forEach { fk ->
                                OutlinedButton(onClick = { onSendVirtualKey(fk.vkCode) }) {
                                    Text(fk.label, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            WindowsKeyCatalog.functionKeys.drop(6).forEach { fk ->
                                OutlinedButton(onClick = { onSendVirtualKey(fk.vkCode) }) {
                                    Text(fk.label, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }
                else -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedButton(onClick = { onSendVirtualKey(0x25) }) { Text("←", maxLines = 1) }
                            OutlinedButton(onClick = { onSendVirtualKey(0x26) }) { Text("↑", maxLines = 1) }
                            OutlinedButton(onClick = { onSendVirtualKey(0x28) }) { Text("↓", maxLines = 1) }
                            OutlinedButton(onClick = { onSendVirtualKey(0x27) }) { Text("→", maxLines = 1) }
                            OutlinedButton(onClick = { onSendShortcut(0x5B, false, false, false, false) }) { Text("Win Menu", maxLines = 1, softWrap = false) }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            WindowsKeyCatalog.mediaAndSystemKeys.forEach { mk ->
                                OutlinedButton(onClick = { onSendVirtualKey(mk.vkCode) }) {
                                    Text(mk.label, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddCustomShortcutDialog(
            palette = palette,
            onDismiss = { showAddDialog = false },
            onSave = { label, keyCode, keyName, c, a, s, m ->
                onAddCustomShortcut(label, keyCode, keyName, c, a, s, m)
                showAddDialog = false
            },
        )
    }
}

@Composable
private fun AddCustomShortcutDialog(
    palette: PcConnectPalette,
    onDismiss: () -> Unit,
    onSave: (String, Int, String, Boolean, Boolean, Boolean, Boolean) -> Unit,
) {
    var label by remember { mutableStateOf("") }
    var ctrl by remember { mutableStateOf(false) }
    var alt by remember { mutableStateOf(false) }
    var shift by remember { mutableStateOf(false) }
    var win by remember { mutableStateOf(false) }
    var selectedKey by remember { mutableStateOf(WindowsKeyCatalog.pickableKeysForShortcut.first()) }

    val previewCombo = buildList {
        if (ctrl) add("Ctrl")
        if (alt) add("Alt")
        if (shift) add("Shift")
        if (win) add("Win")
        add(selectedKey.label)
    }.joinToString("+")

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        titleContentColor = palette.ink,
        textContentColor = palette.ink,
        title = { Text("New Custom Shortcut") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Button Label (e.g. New Tab, Mute, Build)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = palette.badgeBg,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Preview: $previewCombo",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.badgeText,
                        modifier = Modifier.padding(10.dp),
                    )
                }
                Text("Modifiers", style = MaterialTheme.typography.labelMedium, color = palette.muted)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(selected = ctrl, onClick = { ctrl = !ctrl }, label = { Text("Ctrl", maxLines = 1) })
                    FilterChip(selected = alt, onClick = { alt = !alt }, label = { Text("Alt", maxLines = 1) })
                    FilterChip(selected = shift, onClick = { shift = !shift }, label = { Text("Shift", maxLines = 1) })
                    FilterChip(selected = win, onClick = { win = !win }, label = { Text("Win", maxLines = 1) })
                }
                Text("Target Key (F1–F12, A–Z, Arrows, etc.)", style = MaterialTheme.typography.labelMedium, color = palette.muted)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    WindowsKeyCatalog.pickableKeysForShortcut.forEach { key ->
                        FilterChip(
                            selected = selectedKey.vkCode == key.vkCode,
                            onClick = { selectedKey = key },
                            label = { Text(key.label, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.primary,
                                selectedLabelColor = palette.onPrimary,
                            ),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val safeLabel = label.trim().ifBlank { previewCombo }
                    onSave(safeLabel, selectedKey.vkCode, selectedKey.label, ctrl, alt, shift, win)
                },
            ) {
                Text("Save", maxLines = 1, softWrap = false)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", maxLines = 1, softWrap = false) }
        },
    )
}
