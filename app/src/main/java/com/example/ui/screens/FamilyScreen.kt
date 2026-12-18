package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
import java.util.Date
import java.util.Locale

private enum class FamilySection { MEMBERS, CHAT }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WarmFamilyScreen(
    familyGroup: FamilyGroupEntity?,
    members: List<FamilyMember>,
    pendingInvites: List<PendingFamilyInviteEntity>,
    familyChatMessages: List<FamilyChatMessageEntity>,
    currentUserId: String,
    currentUserName: String,
    myPublicKeyHex: String,
    connectionState: P2pConnectionState,
    connectedPeers: List<ConnectedPeerProfile>,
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
    onSendChatMessage: (String) -> Unit,
    onRetryUnsent: () -> Unit,
    onOpenRadar: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var selectedSection by rememberSaveable { mutableStateOf(FamilySection.MEMBERS) }
    var showAddSheet by rememberSaveable { mutableStateOf(false) }
    var showEditDialog by rememberSaveable { mutableStateOf(false) }
    var showScanner by rememberSaveable { mutableStateOf(false) }
    var inviteQrPayload by remember { mutableStateOf<String?>(null) }
    var memberPendingDelete by remember { mutableStateOf<FamilyMember?>(null) }
    var memberForSafety by remember { mutableStateOf<FamilyMember?>(null) }

    val hasGroupKey = !familyGroup?.groupKeyEncrypted.isNullOrBlank()
    val peerCount = connectedPeers.size
    val invitablePeers = remember(connectedPeers) { connectedPeers.filterNot { it.isSameFamily } }
    val onlineMemberIds = remember(connectedPeers) { connectedPeers.map { it.identityId.uppercase() }.toSet() }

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
                        Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Favorite,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = familyGroup?.familyName ?: "$currentUserName's Family",
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = when {
                                        !hasGroupKey -> Icons.Default.LockOpen
                                        peerCount > 0 -> Icons.Default.Lock
                                        else -> Icons.Default.WifiOff
                                    },
                                    contentDescription = null,
                                    tint = if (hasGroupKey && peerCount > 0) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = when {
                                        !hasGroupKey -> "Waiting for encryption key (accept an invite)"
                                        peerCount == 1 -> "1 phone connected • End-to-end encrypted"
                                        peerCount > 1 -> "$peerCount phones connected • End-to-end encrypted"
                                        connectionState.isHostingGroup -> "Hosting group • Encrypted"
                                        else -> "Offline • End-to-end encrypted"
                                    },
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (hasGroupKey && peerCount > 0) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    val announcementText = familyGroup?.announcement.orEmpty().trim()
                    if (announcementText.isNotEmpty()) {
                        Text(
                            text = announcementText,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    val inviteCode = familyGroup?.inviteCode
                    if (!inviteCode.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface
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
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text("Invite code:", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(
                                        text = inviteCode,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        clipboard.setText(AnnotatedString(inviteCode))
                                        onShowMessage("Invite code copied: $inviteCode")
                                    },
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

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = selectedSection == FamilySection.MEMBERS,
                    onClick = { selectedSection = FamilySection.MEMBERS },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("family_tab_members")
                ) {
                    val badgeSuffix = if (pendingInvites.isNotEmpty()) " • ${pendingInvites.size}" else ""
                    Text("Members (${displayMembers.size})$badgeSuffix", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                SegmentedButton(
                    selected = selectedSection == FamilySection.CHAT,
                    onClick = { selectedSection = FamilySection.CHAT },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("family_tab_chat")
                ) {
                    Text("Group chat (${familyChatMessages.size})", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            when (selectedSection) {
                FamilySection.MEMBERS -> {
                    FamilyMembersContent(
                        members = displayMembers,
                        pendingInvites = pendingInvites,
                        invitablePeers = if (hasGroupKey) invitablePeers else emptyList(),
                        onlineMemberIds = onlineMemberIds,
                        onOpenAddSheet = { showAddSheet = true },
                        onInvitePeer = onInvitePeer,
                        onVerifyMember = { memberForSafety = it },
                        onRequestRemove = { memberPendingDelete = it },
                        onAcceptInvite = onAcceptInvite,
                        onDeclineInvite = onDeclineInvite,
                        modifier = Modifier.weight(1f)
                    )
                }

                FamilySection.CHAT -> {
                    FamilyChatContent(
                        messages = familyChatMessages,
                        currentUserId = currentUserId,
                        hasGroupKey = hasGroupKey,
                        connectedCount = peerCount,
                        onSend = onSendChatMessage,
                        onRetryUnsent = onRetryUnsent,
                        onOpenRadar = onOpenRadar,
                        modifier = Modifier.weight(1f)
                    )
                }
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
                scope.launch {
                    val payload = onBuildFamilyInviteQr()
                    if (payload != null) {
                        inviteQrPayload = payload
                    } else {
                        onShowMessage("Your family encryption key isn't ready yet.")
                    }
                }
            },
            onScanQr = {
                showAddSheet = false
                showScanner = true
            },
            onAddManual = { name, role, code ->
                onAddMember(name, role, code)
                showAddSheet = false
            },
            onJoinByCode = { familyName, code ->
                onJoinFamilyByCode(familyName, code)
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
            initialName = familyGroup?.familyName ?: "$currentUserName's Family",
            initialAdmin = familyGroup?.adminName ?: currentUserName,
            initialAnnouncement = familyGroup?.announcement ?: "",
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
            familyName = familyGroup?.familyName ?: "Family Circle",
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
private fun FamilyMembersContent(
    members: List<FamilyMember>,
    pendingInvites: List<PendingFamilyInviteEntity>,
    invitablePeers: List<ConnectedPeerProfile>,
    onlineMemberIds: Set<String>,
    onOpenAddSheet: () -> Unit,
    onInvitePeer: (ConnectedPeerProfile) -> Unit,
    onVerifyMember: (FamilyMember) -> Unit,
    onRequestRemove: (FamilyMember) -> Unit,
    onAcceptInvite: (PendingFamilyInviteEntity) -> Unit,
    onDeclineInvite: (PendingFamilyInviteEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 12.dp)
    ) {
        if (pendingInvites.isNotEmpty()) {
            items(pendingInvites, key = { "invite_${it.id}" }) { invite ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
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
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { onAcceptInvite(invite) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("accept_family_invite_button"),
                                shape = RoundedCornerShape(12.dp)
                            ) { Text("Accept") }
                            OutlinedButton(
                                onClick = { onDeclineInvite(invite) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("decline_family_invite_button"),
                                shape = RoundedCornerShape(12.dp)
                            ) { Text("Decline") }
                        }
                    }
                }
            }
        }

        if (invitablePeers.isNotEmpty()) {
            items(invitablePeers, key = { "peer_${it.identityId}" }) { peer ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${peer.displayName} is connected nearby",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        TextButton(
                            onClick = { onInvitePeer(peer) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Send invite", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        items(members, key = { it.id }) { member ->
            val isOnline = member.identityId.isNotBlank() && member.identityId.uppercase() in onlineMemberIds
            FamilyMemberRow(
                member = member,
                isOnline = isOnline,
                onVerify = { onVerifyMember(member) },
                onRemove = { onRequestRemove(member) }
            )
        }

        if (members.size <= 1) {
            item(key = "only_you_hint") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.GroupAdd,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = "Only you are in this circle right now",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "Connect phones on Radar and send encrypted invites, or tap Add to show/scan a family QR code in person.",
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
                onClick = onOpenAddSheet,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(top = 4.dp)
                    .testTag("family_add_member_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Add family member", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
        }
    }
}

@Composable
private fun FamilyMemberRow(
    member: FamilyMember,
    isOnline: Boolean,
    onVerify: () -> Unit,
    onRemove: () -> Unit
) {
    val initial = member.name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    val isActive = member.status == MemberStatus.SELF || member.status == MemberStatus.PAIRED
    val statusColor = when {
        isOnline || isActive -> MaterialTheme.colorScheme.secondary
        member.status == MemberStatus.INVITE_SENT -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(
                        if (isActive) MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = initial,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = if (isActive) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = member.name,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (member.verifiedInPerson && member.status != MemberStatus.SELF) {
                        Icon(
                            imageVector = Icons.Default.VerifiedUser,
                            contentDescription = "Verified in person",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(14.dp)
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
                        Text(
                            text = "• ${member.role}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Text(
                    text = buildString {
                        append(member.status.label)
                        if (isOnline) append(" • Nearby now")
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = statusColor
                )
                if (member.identityId.isNotBlank() && member.status != MemberStatus.SELF) {
                    Text(
                        text = "Code: ${member.identityId}",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (member.status != MemberStatus.SELF && member.hasEncryptionKey) {
                IconButton(onClick = onVerify) {
                    Icon(
                        imageVector = Icons.Default.VerifiedUser,
                        contentDescription = "Check safety number for ${member.name}",
                        tint = if (member.verifiedInPerson) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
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
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun FamilyChatContent(
    messages: List<FamilyChatMessageEntity>,
    currentUserId: String,
    hasGroupKey: Boolean,
    connectedCount: Int,
    onSend: (String) -> Unit,
    onRetryUnsent: () -> Unit,
    onOpenRadar: () -> Unit,
    modifier: Modifier = Modifier
) {
    var chatInput by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val isConnected = connectedCount > 0
    val unsentCount = remember(messages) {
        messages.count { it.isFromMe && it.deliveryStatus == FamilyChatMessageEntity.DELIVERY_SAVED_LOCAL }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .imePadding(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = if (isConnected && hasGroupKey) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = when {
                            !hasGroupKey -> "Accept a family invite first to unlock encrypted group chat"
                            connectedCount == 1 -> "Encrypted • Sending to 1 connected phone"
                            connectedCount > 1 -> "Encrypted • Sending to $connectedCount connected phones"
                            else -> "Offline • Messages save encrypted until you connect on Radar"
                        },
                        fontSize = 12.sp,
                        color = if (isConnected && hasGroupKey) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.weight(1f)
                    )
                    if (!isConnected) {
                        TextButton(onClick = onOpenRadar, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("Radar")
                        }
                    } else if (unsentCount > 0 && hasGroupKey) {
                        TextButton(onClick = onRetryUnsent, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("Send $unsentCount")
                        }
                    }
                }
            }

            if (messages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No family messages yet.\nEverything sent here is end-to-end encrypted with your family's key and automatically shared across everyone in the group.",
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(messages, key = { it.id }) { msg ->
                        FamilyChatMessageBubble(msg = msg, currentUserId = currentUserId)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = chatInput,
                    onValueChange = { chatInput = it },
                    placeholder = { Text("Write an encrypted message…") },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("family_chat_input"),
                    maxLines = 3,
                    shape = RoundedCornerShape(14.dp)
                )
                IconButton(
                    onClick = {
                        if (chatInput.isNotBlank()) {
                            onSend(chatInput)
                            chatInput = ""
                        }
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .testTag("family_chat_send_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send family message",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun FamilyChatMessageBubble(msg: FamilyChatMessageEntity, currentUserId: String) {
    val isMe = msg.isFromMe || (msg.senderId.isNotBlank() && msg.senderId == currentUserId)
    val timeStr = remember(msg.timestamp) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(msg.timestamp))
    }
    val statusText = when {
        !isMe -> null
        msg.deliveryStatus == FamilyChatMessageEntity.DELIVERY_DELIVERED -> "Delivered"
        msg.deliveryStatus == FamilyChatMessageEntity.DELIVERY_SENT -> "Sent"
        else -> "Saved here"
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isMe) Alignment.End else Alignment.Start
    ) {
        Text(
            text = if (isMe) "You" else msg.senderName,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
        )
        Surface(
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (isMe) 16.dp else 4.dp,
                bottomEnd = if (isMe) 4.dp else 16.dp
            ),
            color = if (isMe) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.widthIn(max = 280.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(
                    text = msg.messageText,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    color = if (isMe) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(3.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.align(Alignment.End)
                ) {
                    if (msg.isEncrypted) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "Encrypted",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(10.dp)
                        )
                    }
                    if (statusText != null) {
                        Text(
                            text = statusText,
                            fontSize = 10.sp,
                            color = if (msg.deliveryStatus == FamilyChatMessageEntity.DELIVERY_DELIVERED) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Text(
                        text = timeStr,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
