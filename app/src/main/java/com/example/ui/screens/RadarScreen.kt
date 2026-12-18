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
    onInvitePeer: (ConnectedPeerProfile) -> Unit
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
                                text = "Wi-Fi Direct (offline)",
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
                    text = "For 3 or more people: tap Host group on one phone, then tap Scan nearby → Connect on every other phone to join the same encrypted offline group.",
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
                                                "Joined local group"
                                            },
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                        val count = connectedPeers.size
                                        Text(
                                            text = when {
                                                count == 0 && connectionState.isGroupOwner ->
                                                    "Waiting for family phones to open No Signal and join…"
                                                count == 0 ->
                                                    "Link active — completing encrypted handshake…"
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

                            if (connectedPeers.isNotEmpty()) {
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
                                    "Turn on Wi-Fi on all phones (no router or internet needed), keep No Signal open, and tap Scan nearby."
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
                items(peers, key = { it.deviceAddress }) { device ->
                    RealPeerCard(
                        device = device,
                        onConnect = { onConnectPeer(device) },
                        onDisconnect = onDisconnect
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
    onConnect: () -> Unit,
    onDisconnect: () -> Unit
) {
    val isConnected = device.status == WifiP2pDevice.CONNECTED
    val isInvited = device.status == WifiP2pDevice.INVITED
    val deviceLabel = device.deviceName.ifBlank { device.deviceAddress }
    val statusLabel = when {
        isConnected -> "Connected"
        isInvited -> "Waiting for acceptance…"
        device.isGroupOwner -> "Hosting a group • Tap Connect to join"
        device.status == WifiP2pDevice.AVAILABLE -> "Available"
        device.status == WifiP2pDevice.FAILED -> "Connection failed"
        device.status == WifiP2pDevice.UNAVAILABLE -> "Unavailable"
        else -> "Nearby"
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface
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
                OutlinedButton(
                    onClick = onDisconnect,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Leave", fontSize = 12.sp)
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
