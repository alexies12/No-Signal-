package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.viewmodel.ConnectedPeerProfile

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddFamilyMemberSheet(
    connectedPeers: List<ConnectedPeerProfile>,
    hasGroupKey: Boolean,
    inviteCode: String,
    onDismiss: () -> Unit,
    onInvitePeer: (ConnectedPeerProfile) -> Unit,
    onOpenRadar: () -> Unit,
    onShowFamilyInviteQr: () -> Unit,
    onScanQr: () -> Unit,
    onAddManual: (name: String, role: String, code: String) -> Unit,
    onJoinByCode: (familyName: String, code: String) -> Unit,
    onCopyCode: (String) -> Unit
) {
    var memberName by rememberSaveable { mutableStateOf("") }
    var memberRole by rememberSaveable { mutableStateOf("") }
    var memberCode by rememberSaveable { mutableStateOf("") }
    var showJoinSection by rememberSaveable { mutableStateOf(false) }
    var joinFamilyName by rememberSaveable { mutableStateOf("") }
    var joinCode by rememberSaveable { mutableStateOf("") }

    val invitablePeers = remember(connectedPeers) { connectedPeers.filterNot { it.isSameFamily } }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Add a family member",
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }

            // 1. Invite specific connected nearby phone(s) over Wi-Fi Direct
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "1. Invite a connected phone",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    if (!hasGroupKey) {
                        Text(
                            text = "You need an existing member's invite first so your phone receives the family encryption key.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else if (invitablePeers.isNotEmpty()) {
                        Text(
                            text = "Each invite is end-to-end encrypted directly to that phone's key.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        invitablePeers.forEach { peer ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Column {
                                        Text(
                                            text = peer.displayName,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 14.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = peer.identityId,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Button(
                                    onClick = {
                                        onInvitePeer(peer)
                                        onDismiss()
                                    },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("sheet_send_p2p_invite_button"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Invite")
                                }
                            }
                        }
                    } else {
                        Text(
                            text = if (connectedPeers.isNotEmpty()) {
                                "Everyone currently connected is already in your family circle."
                            } else {
                                "Host or join a group on Radar with Wi-Fi turned on, then tap Invite beside each person."
                            },
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = onOpenRadar,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("sheet_open_radar_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Open Radar")
                        }
                    }
                }
            }

            // 2. Pair face-to-face with real QR codes
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "2. Pair face-to-face with QR",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = "Share your private family invite QR in person, or scan someone else's invite or contact QR.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onShowFamilyInviteQr,
                            enabled = hasGroupKey,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("sheet_show_family_qr_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Show QR", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onScanQr,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("sheet_scan_qr_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Scan QR", maxLines = 1)
                        }
                    }
                }
            }

            // 3. Save manually on this phone
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "3. Save someone by name",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
                OutlinedTextField(
                    value = memberName,
                    onValueChange = { memberName = it },
                    label = { Text("Name (e.g. Mom, David)") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manual_member_name_input"),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp)
                )
                OutlinedTextField(
                    value = memberRole,
                    onValueChange = { memberRole = it },
                    label = { Text("Role — optional (e.g. Sister, Medic)") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manual_member_role_input"),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp)
                )
                OutlinedTextField(
                    value = memberCode,
                    onValueChange = { memberCode = it },
                    label = { Text("Their No Signal code — optional") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manual_member_code_input"),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp)
                )
                Text(
                    text = "Saved locally only. Their status stays \"Not paired yet\" until they accept an invite or you scan their QR.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = { onAddManual(memberName, memberRole, memberCode) },
                    enabled = memberName.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("save_manual_member_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Save to family list", fontWeight = FontWeight.SemiBold)
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 4. Share code or join with code
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "4. Family code",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
                if (inviteCode.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Your code: $inviteCode",
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        TextButton(
                            onClick = { onCopyCode(inviteCode) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Copy")
                        }
                    }
                }
                TextButton(
                    onClick = { showJoinSection = !showJoinSection },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text(if (showJoinSection) "Hide join form" else "Enter someone else's family code")
                }
                if (showJoinSection) {
                    OutlinedTextField(
                        value = joinFamilyName,
                        onValueChange = { joinFamilyName = it },
                        label = { Text("Family name") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp)
                    )
                    OutlinedTextField(
                        value = joinCode,
                        onValueChange = { joinCode = it },
                        label = { Text("Invite code (e.g. NS-FAM-123456)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp)
                    )
                    Text(
                        text = "For security, the short code does not hold your encryption key. After saving it, accept an invite on Radar or scan the family QR.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = { onJoinByCode(joinFamilyName, joinCode) },
                        enabled = joinCode.isNotBlank(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Save family code")
                    }
                }
            }
        }
    }
}

@Composable
fun EditFamilyDialog(
    initialName: String,
    initialAdmin: String,
    initialAnnouncement: String,
    onDismiss: () -> Unit,
    onSave: (String, String, String) -> Unit
) {
    var familyName by remember { mutableStateOf(initialName) }
    var adminName by remember { mutableStateOf(initialAdmin) }
    var announcement by remember { mutableStateOf(initialAnnouncement) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit family circle") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = familyName,
                    onValueChange = { familyName = it },
                    label = { Text("Family name") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = adminName,
                    onValueChange = { adminName = it },
                    label = { Text("Organizer name") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = announcement,
                    onValueChange = { announcement = it },
                    label = { Text("Family note or announcement") },
                    maxLines = 3
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(familyName, adminName, announcement) },
                enabled = familyName.isNotBlank()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
