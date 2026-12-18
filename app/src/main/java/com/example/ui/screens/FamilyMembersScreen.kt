package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.room.FamilyChatMessageEntity
import com.example.data.room.FamilyGroupEntity
import com.example.data.room.FamilyMember
import com.example.data.room.MemberStatus
import com.example.data.room.PendingFamilyInviteEntity
import com.example.data.transport.P2pConnectionState
import com.example.ui.viewmodel.ConnectedPeerProfile
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

internal fun isPlaceholderFamilyAnnouncement(text: String): Boolean {
    val trimmed = text.trim()
    return trimmed.isEmpty() ||
        trimmed.startsWith("Joined in person with ", ignoreCase = true) ||
        trimmed.startsWith("Joined with invite code", ignoreCase = true)
}

internal fun isSameCalendarDay(firstMillis: Long, secondMillis: Long): Boolean {
    val first = Calendar.getInstance().apply { timeInMillis = firstMillis }
    val second = Calendar.getInstance().apply { timeInMillis = secondMillis }
    return first.get(Calendar.YEAR) == second.get(Calendar.YEAR) &&
        first.get(Calendar.DAY_OF_YEAR) == second.get(Calendar.DAY_OF_YEAR)
}

internal fun formatChatPreviewTime(timestamp: Long): String {
    val now = System.currentTimeMillis()
    if (isSameCalendarDay(timestamp, now)) {
        return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))
    }
    val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }.timeInMillis
    if (isSameCalendarDay(timestamp, yesterday)) return "Yesterday"
    return SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(timestamp))
}

@Composable
internal fun FamilyMonogramAvatar(
    name: String,
    size: Dp,
    showOnlineDot: Boolean,
    usePrimaryTone: Boolean = true,
    ringColor: Color = MaterialTheme.colorScheme.surface,
    modifier: Modifier = Modifier
) {
    val initials = remember(name) {
        val parts = name.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        when {
            parts.isEmpty() -> "?"
            parts.size == 1 -> parts[0].first().uppercaseChar().toString()
            else -> "${parts[0].first().uppercaseChar()}${parts[1].first().uppercaseChar()}"
        }
    }
    val containerColor = if (usePrimaryTone) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val contentColor = if (usePrimaryTone) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }
    val fontSize = (size.value * 0.36f).coerceIn(11f, 22f).sp
    val dotSize = (size.value * 0.28f).coerceIn(9.dp.value, 14.dp.value).dp

    Box(modifier = modifier.size(size)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(containerColor),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initials,
                fontWeight = FontWeight.Bold,
                fontSize = fontSize,
                color = contentColor,
                maxLines = 1
            )
        }
        if (showOnlineDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(dotSize)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondary)
                    .border(2.dp, ringColor, CircleShape)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FamilyMembersScreen(
    familyGroup: FamilyGroupEntity?,
    members: List<FamilyMember>,
    pendingInvites: List<PendingFamilyInviteEntity>,
    latestMessage: FamilyChatMessageEntity?,
    messageCount: Int,
    currentUserId: String,
    currentUserName: String,
    myPublicKeyHex: String,
    connectionState: P2pConnectionState,
    connectedPeers: List<ConnectedPeerProfile>,
    onOpenChat: () -> Unit,
    onSaveFamily: (String, String, String) -> Unit,
    onAddMember: (name: String, role: String, identityId: String) -> Unit,
    onMarkMemberVerified: (memberId: String, verified: Boolean) -> Unit,
    onRemoveMember: (memberId: String) -> Unit,
    onJoinFamilyByCode: (familyName: String, inviteCode: String) -> Unit,
    onInvitePeer: (ConnectedPeerProfile) -> Unit,
    onAcceptInvite: (PendingFamilyInviteEntity) -> Unit,
    onDeclineInvite: (PendingFamilyInviteEntity) -> Unit,
    onBuildFamilyInviteQr: suspend () -> String?,
    onScanQr: (String) -> Unit,
    onOpenRadar: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var showAddSheet by rememberSaveable { mutableStateOf(false) }
    var showEditDialog by rememberSaveable { mutableStateOf(false) }
    var showScanner by rememberSaveable { mutableStateOf(false) }
    var inviteQrPayload by remember { mutableStateOf<String?>(null) }
    var memberPendingDelete by remember { mutableStateOf<FamilyMember?>(null) }
    var memberForSafety by remember { mutableStateOf<FamilyMember?>(null) }

    val familyName = familyGroup?.familyName?.takeIf { it.isNotBlank() } ?: "$currentUserName's Family"
    val hasGroupKey = !familyGroup?.groupKeyEncrypted.isNullOrBlank()
    val invitablePeers = remember(connectedPeers) { connectedPeers.filterNot { it.isSameFamily } }
    val onlineMemberIds = remember(connectedPeers) {
        connectedPeers.map { it.identityId.uppercase(Locale.ROOT) }.toSet()
    }

    val displayMembers = remember(members, currentUserName, currentUserId) {
        if (members.isNotEmpty()) {
            members
        } else {
            listOf(
                FamilyMember(
                    id = "self",
                    name = currentUserName,
                    role = "Admin",
                    identityId = currentUserId,
                    status = MemberStatus.SELF
                )
            )
        }
    }

    val onlineFamilyCount = remember(displayMembers, connectedPeers, onlineMemberIds) {
        val pairedOnline = displayMembers.count {
            it.status != MemberStatus.SELF &&
                it.identityId.isNotBlank() &&
                it.identityId.uppercase(Locale.ROOT) in onlineMemberIds
        }
        maxOf(pairedOnline, connectedPeers.count { it.isSameFamily })
    }

    val openQrDialog: () -> Unit = {
        scope.launch {
            val payload = onBuildFamilyInviteQr()
            if (payload != null) {
                inviteQrPayload = payload
            } else {
                onShowMessage("Your family encryption key isn't ready yet.")
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Family",
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                actions = {
                    TextButton(
                        onClick = { showAddSheet = true },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("family_top_add_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PersonAdd,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Add", fontWeight = FontWeight.SemiBold)
                    }
                    IconButton(
                        onClick = { showEditDialog = true },
                        modifier = Modifier.testTag("family_edit_button")
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit family circle")
                    }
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
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (pendingInvites.isNotEmpty()) {
                items(pendingInvites, key = { "invite_${it.id}" }) { invite ->
                    PendingInviteCard(
                        invite = invite,
                        onAccept = { onAcceptInvite(invite) },
                        onDecline = { onDeclineInvite(invite) }
                    )
                }
            }

            item(key = "family_hero_card") {
                FamilyHeroCard(
                    familyName = familyName,
                    memberCount = displayMembers.size,
                    onlineFamilyCount = onlineFamilyCount,
                    isHostingGroup = connectionState.isHostingGroup,
                    hasGroupKey = hasGroupKey,
                    announcement = familyGroup?.announcement.orEmpty(),
                    inviteCode = familyGroup?.inviteCode.orEmpty(),
                    latestMessage = latestMessage,
                    messageCount = messageCount,
                    currentUserId = currentUserId,
                    onOpenChat = onOpenChat,
                    onCopyCode = { code ->
                        clipboard.setText(AnnotatedString(code))
                        onShowMessage("Invite code copied: $code")
                    }
                )
            }

            item(key = "quick_qr_strip") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(
                        onClick = openQrDialog,
                        enabled = hasGroupKey,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .testTag("family_show_qr_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Show QR", fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { showScanner = true },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .testTag("family_scan_qr_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Scan QR", fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }

            if (hasGroupKey && invitablePeers.isNotEmpty()) {
                item(key = "nearby_header") {
                    Text(
                        text = "NEARBY ON RADAR",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
                items(invitablePeers, key = { "peer_${it.identityId}" }) { peer ->
                    InvitablePeerCard(peer = peer, onInvite = { onInvitePeer(peer) })
                }
            } else if (connectedPeers.isEmpty()) {
                item(key = "radar_link_hint") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Radar,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Connect on Radar to chat & sync live",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            TextButton(
                                onClick = onOpenRadar,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("family_open_radar_button")
                            ) {
                                Text("Radar", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            item(key = "members_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Members",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = "${displayMembers.size}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    if (onlineFamilyCount > 0) {
                        Text(
                            text = "$onlineFamilyCount online",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            }

            items(displayMembers, key = { it.id }) { member ->
                val isOnline = member.status != MemberStatus.SELF &&
                    member.identityId.isNotBlank() &&
                    member.identityId.uppercase(Locale.ROOT) in onlineMemberIds
                FamilyMemberCard(
                    member = member,
                    isOnline = isOnline,
                    onVerify = { memberForSafety = member },
                    onRemove = { memberPendingDelete = member }
                )
            }

            if (displayMembers.size <= 1) {
                item(key = "only_you_hint") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.GroupAdd,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(30.dp)
                            )
                            Text(
                                text = "Only you are in this circle right now",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = "Scan or show a QR code in person, then connect phones on Radar to invite and message live.",
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            item(key = "add_member_cta") {
                Button(
                    onClick = { showAddSheet = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("family_add_member_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Add family member", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }

    if (showAddSheet) {
        AddFamilyMemberSheet(
            connectedPeers = connectedPeers,
            hasGroupKey = hasGroupKey,
            inviteCode = familyGroup?.inviteCode.orEmpty(),
            onDismiss = { showAddSheet = false },
            onInvitePeer = onInvitePeer,
            onOpenRadar = {
                showAddSheet = false
                onOpenRadar()
            },
            onShowFamilyInviteQr = {
                showAddSheet = false
                openQrDialog()
            },
            onScanQr = {
                showAddSheet = false
                showScanner = true
            },
            onAddManual = { name, role, code ->
                onAddMember(name, role, code)
                showAddSheet = false
            },
            onJoinByCode = { joinName, code ->
                onJoinFamilyByCode(joinName, code)
                showAddSheet = false
            },
            onCopyCode = { code ->
                clipboard.setText(AnnotatedString(code))
                onShowMessage("Invite code copied: $code")
            }
        )
    }

    if (showEditDialog) {
        EditFamilyDialog(
            initialName = familyName,
            initialAdmin = familyGroup?.adminName ?: currentUserName,
            initialAnnouncement = familyGroup?.announcement.orEmpty(),
            onDismiss = { showEditDialog = false },
            onSave = { name, admin, announcement ->
                onSaveFamily(name, admin, announcement)
                showEditDialog = false
            }
        )
    }

    if (showScanner) {
        QrScannerDialog(
            title = "Scan family or contact QR",
            subtitle = "Scan a family invite QR to join with encryption, or a friend's QR to save their key.",
            onScanned = { raw ->
                showScanner = false
                onScanQr(raw)
            },
            onDismiss = { showScanner = false }
        )
    }

    inviteQrPayload?.let { payload ->
        FamilyInviteQrDialog(
            familyName = familyName,
            qrPayload = payload,
            onDismiss = { inviteQrPayload = null }
        )
    }

    memberForSafety?.let { member ->
        SafetyNumberDialog(
            peerName = member.name,
            peerId = member.identityId,
            myPublicKeyHex = myPublicKeyHex,
            peerPublicKeyHex = member.publicKeyHex,
            isVerified = member.verifiedInPerson,
            onToggleVerified = {
                onMarkMemberVerified(member.id, !member.verifiedInPerson)
                memberForSafety = member.copy(verifiedInPerson = !member.verifiedInPerson)
            },
            onDismiss = { memberForSafety = null }
        )
    }

    memberPendingDelete?.let { member ->
        AlertDialog(
            onDismissRequest = { memberPendingDelete = null },
            title = { Text("Remove ${member.name}?") },
            text = { Text("This removes ${member.name} from the family list on this phone.") },
            confirmButton = {
                Button(
                    onClick = {
                        onRemoveMember(member.id)
                        memberPendingDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { memberPendingDelete = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun FamilyHeroCard(
    familyName: String,
    memberCount: Int,
    onlineFamilyCount: Int,
    isHostingGroup: Boolean,
    hasGroupKey: Boolean,
    announcement: String,
    inviteCode: String,
    latestMessage: FamilyChatMessageEntity?,
    messageCount: Int,
    currentUserId: String,
    onOpenChat: () -> Unit,
    onCopyCode: (String) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                FamilyMonogramAvatar(
                    name = familyName,
                    size = 54.dp,
                    showOnlineDot = onlineFamilyCount > 0,
                    usePrimaryTone = true
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = familyName,
                        fontWeight = FontWeight.Bold,
                        fontSize = 19.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val memberLabel = if (memberCount == 1) "1 member" else "$memberCount members"
                    val statusSuffix = when {
                        onlineFamilyCount > 0 -> " · $onlineFamilyCount online"
                        isHostingGroup -> " · Hosting"
                        else -> ""
                    }
                    Text(
                        text = "$memberLabel$statusSuffix",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (onlineFamilyCount > 0) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (hasGroupKey) Icons.Default.Lock else Icons.Default.LockOpen,
                            contentDescription = null,
                            tint = if (hasGroupKey) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = if (hasGroupKey) "End-to-end encrypted" else "Waiting for encryption key",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (!isPlaceholderFamilyAnnouncement(announcement)) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = "Pinned note",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(15.dp)
                        )
                        Text(
                            text = announcement.trim(),
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            val previewText = remember(latestMessage, currentUserId, hasGroupKey) {
                when {
                    latestMessage != null -> {
                        val isMe = latestMessage.isFromMe ||
                            (latestMessage.senderId.isNotBlank() &&
                                latestMessage.senderId.equals(currentUserId, ignoreCase = true))
                        val prefix = if (isMe) "You" else latestMessage.senderName.ifBlank { "Member" }
                        "$prefix: ${latestMessage.messageText.replace('\n', ' ')}"
                    }
                    hasGroupKey -> "Start an encrypted family chat"
                    else -> "Accept an invite or scan QR to chat"
                }
            }
            val previewTime = remember(latestMessage?.timestamp) {
                latestMessage?.timestamp?.let { formatChatPreviewTime(it) }
            }

            Surface(
                onClick = onOpenChat,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 68.dp)
                    .testTag("open_family_chat_button"),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChatBubble,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Open Family Chat",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (messageCount > 0) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primary
                                ) {
                                    Text(
                                        text = if (messageCount > 99) "99+" else "$messageCount",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = previewText,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (previewTime != null) {
                                Text(
                                    text = "· $previewTime",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            if (inviteCode.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Invite code",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = inviteCode,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(
                            onClick = { onCopyCode(inviteCode) },
                            modifier = Modifier.testTag("copy_invite_code_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = "Copy invite code",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PendingInviteCard(
    invite: PendingFamilyInviteEntity,
    onAccept: () -> Unit,
    onDecline: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Encrypted invite from ${invite.senderName}",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            Text(
                text = "Join \"${invite.familyName}\" (code ${invite.inviteCode}). Includes the shared family encryption key.",
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onAccept,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("accept_family_invite_button"),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("Accept", fontWeight = FontWeight.SemiBold) }
                OutlinedButton(
                    onClick = onDecline,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("decline_family_invite_button"),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("Decline", fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

@Composable
private fun InvitablePeerCard(
    peer: ConnectedPeerProfile,
    onInvite: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FamilyMonogramAvatar(
                name = peer.displayName,
                size = 40.dp,
                showOnlineDot = true,
                usePrimaryTone = false,
                ringColor = MaterialTheme.colorScheme.secondaryContainer
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = peer.displayName,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Connected nearby",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
                )
            }
            TextButton(
                onClick = onInvite,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("invite_peer_${peer.identityId}")
            ) {
                Text("Send invite", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun FamilyMemberCard(
    member: FamilyMember,
    isOnline: Boolean,
    onVerify: () -> Unit,
    onRemove: () -> Unit
) {
    val isActive = member.status == MemberStatus.SELF || member.status == MemberStatus.PAIRED
    val statusColor = when {
        isOnline || isActive -> MaterialTheme.colorScheme.secondary
        member.status == MemberStatus.INVITE_SENT -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (isOnline) {
                MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FamilyMonogramAvatar(
                name = member.name,
                size = 46.dp,
                showOnlineDot = isOnline,
                usePrimaryTone = member.status == MemberStatus.SELF
            )

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = member.name,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (member.verifiedInPerson && member.status != MemberStatus.SELF) {
                        Icon(
                            imageVector = Icons.Default.VerifiedUser,
                            contentDescription = "Verified in person",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(15.dp)
                        )
                    } else if (member.hasEncryptionKey && member.status != MemberStatus.SELF) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "Encryption key saved",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    if (member.role.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = member.role,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Text(
                    text = buildString {
                        append(member.status.label)
                        if (isOnline) append(" · Online now")
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = statusColor
                )
                if (member.identityId.isNotBlank() && member.status != MemberStatus.SELF) {
                    Text(
                        text = member.identityId,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (member.status != MemberStatus.SELF && member.hasEncryptionKey) {
                IconButton(
                    onClick = onVerify,
                    modifier = Modifier.testTag("verify_member_${member.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.VerifiedUser,
                        contentDescription = "Check safety number for ${member.name}",
                        tint = if (member.verifiedInPerson) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (member.status != MemberStatus.SELF) {
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.testTag("remove_member_${member.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Remove ${member.name}",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
