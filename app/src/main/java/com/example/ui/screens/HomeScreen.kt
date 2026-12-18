package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Handshake
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.room.FamilyGroupEntity
import com.example.data.room.LocalIdentityEntity
import com.example.data.transport.P2pConnectionState
import com.example.ui.viewmodel.ConnectedPeerProfile

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WarmHomeScreen(
    identity: LocalIdentityEntity,
    familyGroup: FamilyGroupEntity?,
    memberCount: Int,
    pendingInviteCount: Int,
    messagesCount: Int,
    endorsementsCount: Int,
    relayPacketsCount: Int,
    relayEnabled: Boolean,
    connectionState: P2pConnectionState,
    connectedPeers: List<ConnectedPeerProfile>,
    onTabSelect: (String) -> Unit,
    onOpenProfile: () -> Unit
) {
    val peerCount = connectedPeers.size
    val isLive = peerCount > 0 || connectionState.isConnected

    val summaryNames = connectedPeers.take(3).joinToString(", ") { it.displayName }
    val heroBody = when {
        peerCount > 0 -> {
            val extra = if (peerCount > 3) " +${peerCount - 3} more" else ""
            "Connected offline with $summaryNames$extra. Messages are end-to-end encrypted."
        }
        connectionState.isHostingGroup ->
            "You are hosting a local offline group. Ask others to open Radar and tap Scan nearby → Join."
        connectionState.isConnected ->
            "Wi-Fi Direct link active — completing encrypted handshake…"
        else ->
            "Everything stays on your phone. Host or join a group on Radar to chat with family offline."
    }

    val statusLine = when {
        peerCount == 1 -> "1 nearby phone connected • Encrypted • No internet"
        peerCount > 1 -> "$peerCount nearby phones connected • Encrypted • No internet"
        connectionState.isHostingGroup -> "Hosting group • 0 joined yet • No internet"
        else -> "0 nearby phones connected • Offline mode"
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(id = R.drawable.nosignal_app_icon),
                            contentDescription = "No Signal",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(9.dp))
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("No Signal", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenProfile,
                        modifier = Modifier.testTag("home_profile_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.AccountCircle,
                            contentDescription = "My profile and backup",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Hi, ${identity.displayName}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 22.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = heroBody,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (isLive) Icons.Default.Lock else Icons.Default.WifiOff,
                            contentDescription = null,
                            tint = if (isLive) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = statusLine,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isLive) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }

            if (pendingInviteCount > 0) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onTabSelect("family") },
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Favorite,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "You have $pendingInviteCount new encrypted family ${if (pendingInviteCount == 1) "invite" else "invites"}. Tap to reply.",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FriendlyCard(
                    title = "Family",
                    subtitle = if (familyGroup != null) "$memberCount in circle" else "Add loved ones",
                    icon = Icons.Default.Favorite,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("home_card_family"),
                    onClick = { onTabSelect("family") }
                )
                FriendlyCard(
                    title = "Nearby phones",
                    subtitle = when {
                        peerCount > 0 -> "$peerCount connected"
                        connectionState.isHostingGroup -> "Hosting group"
                        else -> "Host or scan"
                    },
                    icon = Icons.Default.Radar,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("home_card_radar"),
                    onClick = { onTabSelect("radar") }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FriendlyCard(
                    title = "Messages",
                    subtitle = if (messagesCount > 0) "$messagesCount saved" else "Private encrypted",
                    icon = Icons.Default.ChatBubble,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("home_card_messages"),
                    onClick = { onTabSelect("messages") }
                )
                FriendlyCard(
                    title = "Safety & SOS",
                    subtitle = "Contacts & notes",
                    icon = Icons.Default.Security,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("home_card_safety"),
                    onClick = { onTabSelect("safety") }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FriendlyCard(
                    title = "Trusted people",
                    subtitle = if (endorsementsCount > 0) "$endorsementsCount saved" else "Scan QR codes",
                    icon = Icons.Default.Handshake,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("home_card_trust"),
                    onClick = { onTabSelect("trust") }
                )
                FriendlyCard(
                    title = "Relay",
                    subtitle = when {
                        !relayEnabled -> "Off · Tap to turn on"
                        relayPacketsCount > 0 -> "On · $relayPacketsCount encrypted"
                        else -> "On · Tap to manage"
                    },
                    icon = Icons.Default.Hub,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("home_card_relay"),
                    onClick = { onTabSelect("relay") }
                )
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenProfile)
                    .testTag("home_card_backup"),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.VpnKey,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp)
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Profile, QR & backup",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Your code: ${identity.id}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun FriendlyCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .height(124.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column {
                Text(
                    text = title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
