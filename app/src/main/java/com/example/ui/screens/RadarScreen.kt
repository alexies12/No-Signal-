package com.example.ui.screens

import android.net.wifi.p2p.WifiP2pDevice
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.transport.P2pConnectionState
import com.example.ui.viewmodel.ConnectedPeerProfile
import com.example.ui.viewmodel.PeerUpdateUiState
import com.example.util.openAppSettings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadarScreen(
    myPublicKeyHex: String,
    hasNearbyPermission: Boolean,
    isSupported: Boolean,
    isWifiP2pEnabled: Boolean,
    isDiscovering: Boolean,
    statusMessage: String,
    thisDeviceName: String?,
    peers: List<WifiP2pDevice>,
    connectionState: P2pConnectionState,
    connectedPeers: List<ConnectedPeerProfile>,
    onRequestPermission: () -> Unit,
    onHostGroup: () -> Unit,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnectPeer: (WifiP2pDevice) -> Unit,
    onDisconnect: () -> Unit,
    onInvitePeer: (ConnectedPeerProfile) -> Unit,
    peerUpdateState: PeerUpdateUiState,
    onStartPeerUpdate: (PeerUpdateUiState.Available) -> Unit,
    onCancelPeerUpdate: () -> Unit,
    onDismissPeerUpdate: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    var peerForSafetyDialog by remember { mutableStateOf<ConnectedPeerProfile?>(null) }

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Nearby phones",
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 12.dp)
        ) {
            item(key = "status_card") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Radar,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Direct phone link · Zero internet",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = statusMessage,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (!thisDeviceName.isNullOrBlank()) {
                                Text(
                                    text = "This phone: $thisDeviceName",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            if (isDiscovering) {
                item(key = "scan_progress") {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                    )
                }
            }

            if (peerUpdateState !is PeerUpdateUiState.None) {
                item(key = "peer_update_banner") {
                    PeerUpdateBannerCard(
                        state = peerUpdateState,
                        onStartDownload = onStartPeerUpdate,
                        onCancel = onCancelPeerUpdate,
                        onDismiss = onDismissPeerUpdate,
                        onShowMessage = onShowMessage
                    )
                }
            }

            if (!hasNearbyPermission) {
                item(key = "perm_card") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f))
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Permission needed to scan",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = "Allow nearby device access so Android lets No Signal search for phones around you.",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = onRequestPermission,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("radar_grant_permission_button"),
                                    shape = RoundedCornerShape(12.dp)
                                ) { Text("Allow") }
                                OutlinedButton(
                                    onClick = { openAppSettings(context) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp),
                                    shape = RoundedCornerShape(12.dp)
                                ) { Text("Settings") }
                            }
                        }
                    }
                }
            }

            // Host / Scan controls for multi-phone groups
            item(key = "group_controls") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (!connectionState.isHostingGroup) {
                        OutlinedButton(
                            onClick = {
                                if (!hasNearbyPermission) onRequestPermission() else onHostGroup()
                            },
                            enabled = isSupported && !connectionState.isConnected,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("radar_host_group_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Router, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Host group", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    } else {
                        OutlinedButton(
                            onClick = onDisconnect,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("radar_stop_host_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Stop hosting", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    Button(
                        onClick = {
                            when {
                                !hasNearbyPermission -> onRequestPermission()
                                isDiscovering -> onStopScan()
                                else -> onStartScan()
                            }
                        },
                        enabled = isSupported,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("radar_scan_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(if (isDiscovering) "Stop scan" else "Scan nearby", maxLines = 1)
                    }
                }
            }

            item(key = "multi_phone_tip") {
                Text(
                    text = "For 3 or more people: tap Host group on one phone, then tap Scan nearby → Join on every other phone to enter the same encrypted group — no internet needed.",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (connectionState.isConnected) {
                item(key = "active_group_card") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Wifi,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column {
                                        Text(
                                            text = if (connectionState.isGroupOwner) {
                                                "Hosting local group"
                                            } else {
                                                val hostLabel = connectionState.peerDeviceName
                                                if (!hostLabel.isNullOrBlank()) "Joined $hostLabel" else "Joined local group"
                                            },
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val count = connectedPeers.size
                                        val wifiCount = connectionState.connectedDevices.size
                                        Text(
                                            text = when {
                                                count == 0 && connectionState.isGroupOwner && wifiCount == 0 ->
                                                    "Waiting for family phones to open No Signal and join…"
                                                count == 0 && connectionState.isGroupOwner ->
                                                    "$wifiCount ${if (wifiCount == 1) "phone" else "phones"} joined Wi-Fi • waiting for No Signal…"
                                                count == 0 ->
                                                    "Connected via Wi-Fi • completing encrypted handshake…"
                                                count == 1 ->
                                                    "1 person ready • End-to-end encrypted"
                                                else ->
                                                    "$count people ready • End-to-end encrypted"
                                            },
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                    }
                                }
                                if (!connectionState.isGroupOwner) {
                                    TextButton(
                                        onClick = onDisconnect,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("radar_disconnect_button")
                                    ) {
                                        Text("Leave")
                                    }
                                }
                            }

                            if (connectedPeers.isNotEmpty() || connectionState.connectedDevices.isNotEmpty()) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.15f)
                                )
                                connectedPeers.forEach { peer ->
                                    ConnectedPeerRow(
                                        peer = peer,
                                        onVerify = { peerForSafetyDialog = peer },
                                        onInvite = { onInvitePeer(peer) }
                                    )
                                }
                                val unhandshakedCount = (connectionState.connectedDevices.size - connectedPeers.count { it.isDirectLink }).coerceAtLeast(0)
                                if (connectionState.isGroupOwner && unhandshakedCount > 0) {
                                    Text(
                                        text = "$unhandshakedCount ${if (unhandshakedCount == 1) "phone" else "phones"} connected on Wi-Fi — make sure No Signal is active on that phone.",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item(key = "found_header") {
                Text(
                    text = "Nearby Wi-Fi Direct devices (${peers.size})",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            if (peers.isEmpty()) {
                item(key = "empty_peers") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (isWifiP2pEnabled) Icons.Default.Devices else Icons.Default.WifiOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(32.dp)
                            )
                            Text(
                                text = if (isWifiP2pEnabled) "No phones found yet" else "Wi-Fi is turned off",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (isWifiP2pEnabled) {
                                    "Turn on Wi-Fi on all phones (no router or internet needed), keep No Signal active, and tap Scan nearby."
                                } else {
                                    "Turn on your phone's Wi-Fi switch. No internet or router is required for Wi-Fi Direct."
                                },
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                val ownerCount = peers.count { it.isGroupOwner }
                val sortedPeers = peers.sortedWith(
                    compareByDescending<WifiP2pDevice> { connectionState.isDeviceConnected(it, ownerCount == 1) }
                        .thenByDescending { it.isGroupOwner }
                        .thenBy { it.deviceName.lowercase() }
                )
                items(sortedPeers, key = { it.deviceAddress }) { device ->
                    val isConnected = connectionState.isDeviceConnected(device, ownerCount == 1)
                    RealPeerCard(
                        device = device,
                        isConnected = isConnected,
                        isHostingGroup = connectionState.isGroupOwner,
                        onConnect = { onConnectPeer(device) }
                    )
                }
            }
        }
    }

    peerForSafetyDialog?.let { peer ->
        SafetyNumberDialog(
            peerName = peer.displayName,
            peerId = peer.identityId,
            myPublicKeyHex = myPublicKeyHex,
            peerPublicKeyHex = peer.publicKeyHex,
            onDismiss = { peerForSafetyDialog = null }
        )
    }
}

@Composable
private fun ConnectedPeerRow(
    peer: ConnectedPeerProfile,
    onVerify: () -> Unit,
    onInvite: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = if (peer.isSameFamily) Icons.Default.VerifiedUser else Icons.Default.Lock,
            contentDescription = "Encrypted link",
            tint = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.size(18.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = peer.displayName,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val tag = buildString {
                append(peer.identityId)
                if (peer.isSameFamily) append(" • In your family")
                else if (!peer.isDirectLink) append(" • Via group host")
            }
            Text(
                text = tag,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
            )
        }
        TextButton(onClick = onVerify, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Verify", fontSize = 12.sp)
        }
        if (!peer.isSameFamily) {
            Button(
                onClick = onInvite,
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 12.dp),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Invite", fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun RealPeerCard(
    device: WifiP2pDevice,
    isConnected: Boolean,
    isHostingGroup: Boolean,
    onConnect: () -> Unit
) {
    val isInvited = !isConnected && device.status == WifiP2pDevice.INVITED
    val deviceLabel = device.deviceName.ifBlank { device.deviceAddress }
    val statusLabel = when {
        isConnected && isHostingGroup -> "Connected • In your hosted group"
        isConnected && device.isGroupOwner -> "Connected • Group host"
        isConnected -> "Connected via Wi-Fi Direct"
        isInvited -> "Waiting for acceptance…"
        device.isGroupOwner -> "Hosting a group • Tap Join"
        device.status == WifiP2pDevice.AVAILABLE -> "Available"
        device.status == WifiP2pDevice.FAILED -> "Connection failed"
        device.status == WifiP2pDevice.UNAVAILABLE -> "Unavailable"
        else -> "Nearby"
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = if (isConnected) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = if (isConnected) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f))
        } else {
            null
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = when {
                    isConnected -> Icons.Default.Wifi
                    device.isGroupOwner -> Icons.Default.Router
                    else -> Icons.Default.Devices
                },
                contentDescription = null,
                tint = if (isConnected || device.isGroupOwner) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(26.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = deviceLabel,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = statusLabel,
                    fontSize = 12.sp,
                    color = if (isConnected || device.isGroupOwner) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }

            if (isConnected) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Connected",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Connected",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            } else {
                Button(
                    onClick = onConnect,
                    enabled = !isInvited,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = when {
                            isInvited -> "Invited"
                            device.isGroupOwner -> "Join"
                            else -> "Connect"
                        },
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}
