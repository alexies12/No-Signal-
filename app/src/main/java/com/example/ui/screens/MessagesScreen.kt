package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.room.FamilyMember
import com.example.data.room.MemberStatus
import com.example.data.room.OfflineMessageEntity
import com.example.data.room.TrustEndorsementEntity
import com.example.ui.viewmodel.ConnectedPeerProfile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class QuickRecipient(
    val identityId: String,
    val displayName: String,
    val isOnline: Boolean
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WarmMessagesScreen(
    messages: List<OfflineMessageEntity>,
    connectedPeers: List<ConnectedPeerProfile>,
    familyMembers: List<FamilyMember>,
    endorsements: List<TrustEndorsementEntity>,
    onSendMessage: (recipient: String, text: String, recipientIdHint: String) -> Unit,
    onDeleteMessage: (String) -> Unit
) {
    var recipient by rememberSaveable { mutableStateOf("") }
    var recipientIdHint by rememberSaveable { mutableStateOf("") }
    var messageText by rememberSaveable { mutableStateOf("") }

    val quickRecipients = remember(connectedPeers, familyMembers, endorsements) {
        val map = linkedMapOf<String, QuickRecipient>()
        connectedPeers.forEach { p ->
            map[p.identityId.uppercase()] = QuickRecipient(p.identityId, p.displayName, isOnline = true)
        }
        familyMembers.filter { it.status != MemberStatus.SELF && it.hasEncryptionKey && it.identityId.isNotBlank() }
            .forEach { m ->
                map.putIfAbsent(m.identityId.uppercase(), QuickRecipient(m.identityId, m.name, isOnline = false))
            }
        endorsements.filter { it.peerPublicKeyHex.isNotBlank() && it.peerIdentityId.isNotBlank() }
            .forEach { e ->
                map.putIfAbsent(e.peerIdentityId.uppercase(), QuickRecipient(e.peerIdentityId, e.peerName, isOnline = false))
            }
        map.values.toList()
    }

    val isConnected = connectedPeers.isNotEmpty()

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Direct messages", fontWeight = FontWeight.Bold) },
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
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = if (isConnected) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                }
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = if (isConnected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = if (isConnected) {
                                "${connectedPeers.size} ${if (connectedPeers.size == 1) "person" else "people"} connected nearby"
                            } else {
                                "Private & end-to-end encrypted"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = if (isConnected) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                        Text(
                            text = "Only the recipient can read these messages — even the group host or relay phones cannot. Nothing is sent without an encryption key.",
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = if (isConnected) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }

            if (quickRecipients.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    quickRecipients.forEach { contact ->
                        val selected = recipientIdHint.equals(contact.identityId, ignoreCase = true)
                        FilterChip(
                            selected = selected,
                            onClick = {
                                recipient = contact.displayName
                                recipientIdHint = contact.identityId
                            },
                            label = {
                                Text(
                                    text = if (contact.isOnline) "${contact.displayName} • live" else contact.displayName,
                                    maxLines = 1
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                            },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
            }

            OutlinedTextField(
                value = recipient,
                onValueChange = {
                    recipient = it
                    recipientIdHint = ""
                },
                label = { Text("To (tap someone above or type name/code)") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("direct_message_recipient_input"),
                singleLine = true,
                shape = RoundedCornerShape(12.dp)
            )

            OutlinedTextField(
                value = messageText,
                onValueChange = { messageText = it },
                label = { Text("Private message") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("direct_message_body_input"),
                maxLines = 3,
                shape = RoundedCornerShape(12.dp)
            )

            Button(
                onClick = {
                    if (recipient.isNotBlank() && messageText.isNotBlank()) {
                        onSendMessage(recipient, messageText, recipientIdHint)
                        messageText = ""
                    }
                },
                enabled = recipient.isNotBlank() && messageText.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("direct_message_send_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(if (isConnected) "Send encrypted" else "Save encrypted note", fontWeight = FontWeight.SemiBold)
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Text(
                text = "Inbox & outbox (${messages.size})",
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = MaterialTheme.colorScheme.onBackground
            )

            if (messages.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Text(
                        text = "No direct messages yet. Scan someone's QR code or connect on Radar so your phones exchange encryption keys.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(20.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 12.dp)
                ) {
                    items(messages, key = { it.id }) { msg ->
                        DirectMessageCard(
                            message = msg,
                            onReply = {
                                if (msg.isIncoming) {
                                    recipient = msg.senderName.ifBlank { msg.senderId }
                                    recipientIdHint = msg.senderId
                                } else {
                                    recipient = msg.recipientName
                                    recipientIdHint = msg.recipientId
                                }
                            },
                            onDelete = { onDeleteMessage(msg.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectMessageCard(
    message: OfflineMessageEntity,
    onReply: () -> Unit,
    onDelete: () -> Unit
) {
    val dateStr = remember(message.timestamp) {
        SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(message.timestamp))
    }
    val isDelivered = message.status.startsWith("Delivered") || message.isIncoming
    val header = if (message.isIncoming) {
        "From: ${message.senderName.ifBlank { message.senderId }}"
    } else {
        "To: ${message.recipientName}"
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = if (message.isIncoming) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 10.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.Top
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (message.isEncrypted) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "End-to-end encrypted",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    Text(text = header, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
                Text(text = message.messageText, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    text = "${message.status} • $dateStr",
                    fontSize = 11.sp,
                    color = if (isDelivered) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (message.isIncoming) {
                IconButton(onClick = onReply) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Reply,
                        contentDescription = "Reply",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = "Delete message",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
