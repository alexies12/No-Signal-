package com.example.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.data.transport.ApkTransferService
import com.example.ui.viewmodel.PeerUpdateUiState
import java.io.File
import java.util.Locale

private fun formatApkBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return if (mb >= 1.0) {
        String.format(Locale.US, "%.1f MB", mb)
    } else {
        "${(bytes / 1024L).coerceAtLeast(1L)} KB"
    }
}

private fun openUnknownAppsSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }
}

@Composable
fun PeerUpdateBannerCard(
    state: PeerUpdateUiState,
    onStartDownload: (PeerUpdateUiState.Available) -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (state is PeerUpdateUiState.None) return

    val context = LocalContext.current
    var canInstall by remember { mutableStateOf(ApkTransferService.canRequestPackageInstalls(context)) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canInstall = ApkTransferService.canRequestPackageInstalls(context)
    }

    val (containerColor, contentColor, borderColor) = when (state) {
        is PeerUpdateUiState.ReadyToInstall -> Triple(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)
        )
        is PeerUpdateUiState.Failed -> Triple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
        )
        else -> Triple(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
        )
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("peer_update_banner"),
        shape = RoundedCornerShape(18.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when (state) {
                is PeerUpdateUiState.Available -> {
                    val label = state.versionName.ifBlank { "v${state.versionCode}" }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.SystemUpdate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "Update available ($label)",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = contentColor
                        )
                    }
                    Text(
                        text = "${state.peerName} has a newer version nearby. Transfer directly over Wi-Fi Direct with zero internet — checked against the same signing key before installing.",
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = contentColor
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { onStartDownload(state) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("peer_update_download_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Download update", fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("peer_update_dismiss_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Later")
                        }
                    }
                }

                is PeerUpdateUiState.Requesting -> {
                    val label = state.versionName.ifBlank { "update" }
                    Text(
                        text = "Requesting $label from ${state.peerName}…",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = contentColor
                    )
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    TextButton(
                        onClick = onCancel,
                        modifier = Modifier
                            .align(Alignment.End)
                            .heightIn(min = 48.dp)
                    ) {
                        Text("Cancel")
                    }
                }

                is PeerUpdateUiState.Downloading -> {
                    val label = state.versionName.ifBlank { "update" }
                    val pct = (state.progress * 100f).toInt().coerceIn(0, 100)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Downloading $label…",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = contentColor
                        )
                        Text(
                            text = "$pct%",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = contentColor
                        )
                    }
                    LinearProgressIndicator(
                        progress = { state.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${formatApkBytes(state.bytesRead)} / ${formatApkBytes(state.totalBytes)}",
                            fontSize = 12.sp,
                            color = contentColor.copy(alpha = 0.85f)
                        )
                        TextButton(
                            onClick = onCancel,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Cancel")
                        }
                    }
                }

                PeerUpdateUiState.Verifying -> {
                    Text(
                        text = "Verifying checksum & signing key…",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = contentColor
                    )
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                is PeerUpdateUiState.ReadyToInstall -> {
                    val label = state.versionName.ifBlank { "v${state.versionCode}" }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.VerifiedUser,
                            contentDescription = "Verified update",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "Ready to install ($label)",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = contentColor
                        )
                    }
                    Text(
                        text = if (canInstall) {
                            "Checksum and developer signing key match this app. Tap Install to let Android update No Signal."
                        } else {
                            "Verified and ready. First-time setup: allow No Signal to install updates in Settings, then return here to install."
                        },
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = contentColor
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (canInstall) {
                            Button(
                                onClick = {
                                    val launched = ApkTransferService.launchInstaller(context, File(state.apkPath))
                                    if (!launched) {
                                        onShowMessage("Could not open Android's installer. Try downloading again.")
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("peer_update_install_button"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Install update", fontWeight = FontWeight.SemiBold)
                            }
                        } else {
                            Button(
                                onClick = { openUnknownAppsSettings(context) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("peer_update_allow_installs_button"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Allow installs", fontWeight = FontWeight.SemiBold)
                            }
                        }
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier.heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Later")
                        }
                    }
                }

                is PeerUpdateUiState.Failed -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Update did not complete",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = contentColor
                        )
                    }
                    Text(
                        text = state.message,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = contentColor
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (state.retryPeer != null) {
                            Button(
                                onClick = { onStartDownload(state.retryPeer) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Try again", fontWeight = FontWeight.SemiBold)
                            }
                        }
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier.heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Dismiss")
                        }
                    }
                }

                PeerUpdateUiState.None -> Unit
            }
        }
    }
}

@Composable
fun PeerUpdatePromptDialog(
    available: PeerUpdateUiState.Available,
    onDownload: () -> Unit,
    onLater: () -> Unit
) {
    val label = available.versionName.ifBlank { "v${available.versionCode}" }
    AlertDialog(
        onDismissRequest = onLater,
        icon = {
            Icon(
                imageVector = Icons.Default.SystemUpdate,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text("Newer version nearby", fontWeight = FontWeight.Bold) },
        text = {
            Text(
                text = "${available.peerName} is running No Signal $label. You can download it straight from their phone over Radar with zero internet. The file's checksum and signing key are verified before Android asks you to install.",
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        },
        confirmButton = {
            Button(
                onClick = onDownload,
                modifier = Modifier.testTag("peer_update_dialog_confirm")
            ) {
                Text("Download update")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onLater,
                modifier = Modifier.testTag("peer_update_dialog_later")
            ) {
                Text("Later")
            }
        }
    )
}
