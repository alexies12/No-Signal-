package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Security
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.crypto.IdentityCrypto
import com.example.data.room.MemberStatus
import com.example.ui.viewmodel.IdentityUiState
import com.example.ui.viewmodel.NoSignalViewModel
import com.example.ui.viewmodel.PeerUpdateUiState
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun MainNavigator(
    viewModel: NoSignalViewModel,
    hasNearbyPermission: Boolean,
    onRequestNearbyPermission: () -> Unit,
    hasNotificationPermission: Boolean,
    onRequestNotificationPermission: () -> Unit,
    openTabRequest: String? = null,
    onOpenTabHandled: () -> Unit = {}
) {
    val identityState by viewModel.identityUiState.collectAsStateWithLifecycle()
    val familyGroup by viewModel.familyGroup.collectAsStateWithLifecycle()
    val familyMembers by viewModel.familyMembers.collectAsStateWithLifecycle()
    val pendingInvites by viewModel.pendingInvites.collectAsStateWithLifecycle()
    val familyChatMessages by viewModel.familyChatMessages.collectAsStateWithLifecycle()
    val emergencyInfo by viewModel.emergencyInfo.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val relayPackets by viewModel.relayPackets.collectAsStateWithLifecycle()
    val relayEnabled by viewModel.relayEnabled.collectAsStateWithLifecycle()
    val backgroundListeningEnabled by viewModel.backgroundListeningEnabled.collectAsStateWithLifecycle()
    val endorsements by viewModel.endorsements.collectAsStateWithLifecycle()
    val recoveryBackup by viewModel.recoveryBackup.collectAsStateWithLifecycle()
    val pendingQrInvite by viewModel.pendingQrInvite.collectAsStateWithLifecycle()
    val peerUpdateState by viewModel.peerUpdateState.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()

    val isWifiP2pSupported by viewModel.isWifiP2pSupported.collectAsStateWithLifecycle()
    val isWifiP2pEnabled by viewModel.isWifiP2pEnabled.collectAsStateWithLifecycle()
    val isDiscoveringPeers by viewModel.isDiscoveringPeers.collectAsStateWithLifecycle()
    val discoveredPeers by viewModel.discoveredPeers.collectAsStateWithLifecycle()
    val connectionState by viewModel.connectionState.collectAsStateWithLifecycle()
    val connectedPeers by viewModel.connectedPeers.collectAsStateWithLifecycle()
    val radarStatusMessage by viewModel.radarStatusMessage.collectAsStateWithLifecycle()
    val thisDeviceName by viewModel.thisDeviceName.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val showMessage: (String) -> Unit = { text ->
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(text, duration = SnackbarDuration.Short)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.uiMessages.collect { msg ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
        }
    }

    LaunchedEffect(hasNearbyPermission) {
        viewModel.onPermissionStatusChanged(hasNearbyPermission)
    }

    when (val state = identityState) {
        IdentityUiState.Loading -> {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background
            ) {
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }

        IdentityUiState.NeedsOnboarding -> {
            Scaffold(
                contentWindowInsets = WindowInsets(0.dp),
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
            ) { padding ->
                Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                    WarmOnboardingScreen(
                        isBusy = isBusy,
                        onComplete = { name, bio -> viewModel.createIdentity(name, bio) },
                        onRestorePhrase = { name, bio, phrase, onDone ->
                            viewModel.restoreFromRecoveryPhrase(name, bio, phrase, onDone)
                        },
                        onRestoreBackup = { uri, password, onDone ->
                            viewModel.importBackupFromUri(uri, password, onDone)
                        }
                    )
                }
            }
        }

        is IdentityUiState.Ready -> {
            val identity = state.identity
            var currentTab by rememberSaveable { mutableStateOf("home") }
            var showProfileDialog by rememberSaveable { mutableStateOf(false) }
            var promptedUpdateVersionCode by rememberSaveable { mutableLongStateOf(0L) }

            LaunchedEffect(currentTab) {
                viewModel.setActiveTab(currentTab)
            }

            LaunchedEffect(openTabRequest) {
                val allowed = setOf("home", "family", "family_chat", "radar", "messages", "safety", "trust", "relay")
                if (openTabRequest != null && openTabRequest in allowed) {
                    currentTab = openTabRequest
                }
                if (openTabRequest != null) {
                    onOpenTabHandled()
                }
            }

            BackHandler(enabled = currentTab != "home") {
                currentTab = if (currentTab == "family_chat") "family" else "home"
            }

            val isFullScreenChat = currentTab == "family_chat"

            Scaffold(
                contentWindowInsets = WindowInsets(0.dp),
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = {
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = if (isFullScreenChat) {
                            Modifier
                                .navigationBarsPadding()
                                .imePadding()
                                .padding(bottom = 72.dp)
                        } else {
                            Modifier
                        }
                    )
                },
                bottomBar = {
                    if (!isFullScreenChat) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 4.dp
                    ) {
                        NavigationBarItem(
                            icon = { Icon(Icons.Default.Home, contentDescription = null) },
                            label = { Text("Home", maxLines = 1) },
                            selected = currentTab == "home",
                            onClick = { currentTab = "home" },
                            modifier = Modifier.testTag("nav_home")
                        )
                        NavigationBarItem(
                            icon = {
                                BadgedBox(
                                    badge = {
                                        if (pendingInvites.isNotEmpty()) {
                                            Badge { Text("${pendingInvites.size}") }
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.Favorite, contentDescription = null)
                                }
                            },
                            label = { Text("Family", maxLines = 1) },
                            selected = currentTab == "family",
                            onClick = { currentTab = "family" },
                            modifier = Modifier.testTag("nav_family")
                        )
                        NavigationBarItem(
                            icon = {
                                BadgedBox(
                                    badge = {
                                        if (connectedPeers.isNotEmpty()) {
                                            Badge(containerColor = MaterialTheme.colorScheme.secondary) {
                                                Text("${connectedPeers.size}")
                                            }
                                        } else if (connectionState.isHostingGroup) {
                                            Badge(containerColor = MaterialTheme.colorScheme.secondary)
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.Radar, contentDescription = null)
                                }
                            },
                            label = { Text("Radar", maxLines = 1) },
                            selected = currentTab == "radar",
                            onClick = { currentTab = "radar" },
                            modifier = Modifier.testTag("nav_radar")
                        )
                        NavigationBarItem(
                            icon = { Icon(Icons.Default.ChatBubble, contentDescription = null) },
                            label = { Text("Chat", maxLines = 1) },
                            selected = currentTab == "messages",
                            onClick = { currentTab = "messages" },
                            modifier = Modifier.testTag("nav_messages")
                        )
                        NavigationBarItem(
                            icon = { Icon(Icons.Default.Security, contentDescription = null) },
                            label = { Text("Safety", maxLines = 1) },
                            selected = currentTab == "safety",
                            onClick = { currentTab = "safety" },
                            modifier = Modifier.testTag("nav_safety")
                        )
                    }
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = innerPadding.calculateBottomPadding()),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Box(modifier = Modifier.widthIn(max = 680.dp).fillMaxSize()) {
                        when (currentTab) {
                            "home" -> WarmHomeScreen(
                                identity = identity,
                                familyGroup = familyGroup,
                                memberCount = familyMembers.size.coerceAtLeast(1),
                                pendingInviteCount = pendingInvites.size,
                                messagesCount = messages.size,
                                endorsementsCount = endorsements.size,
                                relayPacketsCount = relayPackets.size,
                                relayEnabled = relayEnabled,
                                backgroundListeningEnabled = backgroundListeningEnabled,
                                hasNotificationPermission = hasNotificationPermission,
                                connectionState = connectionState,
                                connectedPeers = connectedPeers,
                                peerUpdateState = peerUpdateState,
                                onStartPeerUpdate = { viewModel.requestPeerUpdate(it) },
                                onCancelPeerUpdate = { viewModel.cancelPeerUpdate() },
                                onDismissPeerUpdate = { viewModel.dismissPeerUpdate() },
                                onShowMessage = showMessage,
                                onToggleBackgroundListening = { enabled ->
                                    viewModel.setBackgroundListeningEnabled(enabled)
                                    if (enabled && !hasNotificationPermission) {
                                        onRequestNotificationPermission()
                                    }
                                },
                                onRequestNotificationPermission = onRequestNotificationPermission,
                                onTabSelect = { currentTab = it },
                                onOpenProfile = { showProfileDialog = true }
                            )

                            "radar" -> RadarScreen(
                                myPublicKeyHex = identity.publicKeyHex,
                                hasNearbyPermission = hasNearbyPermission,
                                isSupported = isWifiP2pSupported,
                                isWifiP2pEnabled = isWifiP2pEnabled,
                                isDiscovering = isDiscoveringPeers,
                                statusMessage = radarStatusMessage,
                                thisDeviceName = thisDeviceName,
                                peers = discoveredPeers,
                                connectionState = connectionState,
                                connectedPeers = connectedPeers,
                                onRequestPermission = onRequestNearbyPermission,
                                onHostGroup = { viewModel.hostGroup() },
                                onStartScan = { viewModel.startPeerScan() },
                                onStopScan = { viewModel.stopPeerScan() },
                                onConnectPeer = { viewModel.connectToPeer(it) },
                                onDisconnect = { viewModel.disconnectPeer() },
                                onInvitePeer = { peer ->
                                    viewModel.sendInviteToPeer(peer.identityId, peer.displayName)
                                },
                                peerUpdateState = peerUpdateState,
                                onStartPeerUpdate = { viewModel.requestPeerUpdate(it) },
                                onCancelPeerUpdate = { viewModel.cancelPeerUpdate() },
                                onDismissPeerUpdate = { viewModel.dismissPeerUpdate() },
                                onShowMessage = showMessage
                            )

                            "relay" -> RelayScreen(
                                relayEnabled = relayEnabled,
                                packets = relayPackets,
                                onToggleRelay = { viewModel.setRelayEnabled(it) },
                                onDeletePacket = { viewModel.deleteRelayPacket(it) },
                                onBack = { currentTab = "home" }
                            )

                            "family" -> FamilyMembersScreen(
                                familyGroup = familyGroup,
                                members = familyMembers,
                                pendingInvites = pendingInvites,
                                latestMessage = familyChatMessages.lastOrNull(),
                                messageCount = familyChatMessages.size,
                                currentUserId = identity.id,
                                currentUserName = identity.displayName,
                                myPublicKeyHex = identity.publicKeyHex,
                                connectionState = connectionState,
                                connectedPeers = connectedPeers,
                                onOpenChat = { currentTab = "family_chat" },
                                onSaveFamily = { name, admin, announcement ->
                                    viewModel.saveFamilyGroup(name, admin, announcement)
                                },
                                onAddMember = { name, role, code ->
                                    viewModel.addFamilyMember(name, role, code)
                                },
                                onMarkMemberVerified = { id, verified ->
                                    viewModel.markMemberVerified(id, verified)
                                },
                                onRemoveMember = { viewModel.removeFamilyMember(it) },
                                onJoinFamilyByCode = { familyName, code ->
                                    viewModel.joinFamilyByCode(familyName, code)
                                },
                                onInvitePeer = { peer ->
                                    viewModel.sendInviteToPeer(peer.identityId, peer.displayName)
                                },
                                onAcceptInvite = { viewModel.acceptPendingInvite(it) },
                                onDeclineInvite = { viewModel.declinePendingInvite(it) },
                                onBuildFamilyInviteQr = { viewModel.buildFamilyInviteQrPayload() },
                                onScanQr = { raw -> viewModel.handleScannedQr(raw, addToFamilyIfContact = true) },
                                onOpenRadar = { currentTab = "radar" },
                                onShowMessage = showMessage
                            )

                            "family_chat" -> {
                                val onlineIds = remember(connectedPeers) {
                                    connectedPeers.map { it.identityId.uppercase(Locale.ROOT) }.toSet()
                                }
                                val onlineFamilyCount = remember(familyMembers, connectedPeers, onlineIds) {
                                    val pairedOnline = familyMembers.count {
                                        it.status != MemberStatus.SELF &&
                                            it.identityId.isNotBlank() &&
                                            it.identityId.uppercase(Locale.ROOT) in onlineIds
                                    }
                                    maxOf(pairedOnline, connectedPeers.count { it.isSameFamily })
                                }
                                FamilyChatScreen(
                                    familyName = familyGroup?.familyName?.takeIf { it.isNotBlank() }
                                        ?: "${identity.displayName}'s Family",
                                    announcement = familyGroup?.announcement.orEmpty(),
                                    memberCount = familyMembers.size.coerceAtLeast(1),
                                    onlineFamilyCount = onlineFamilyCount,
                                    pendingInviteCount = pendingInvites.size,
                                    messages = familyChatMessages,
                                    currentUserId = identity.id,
                                    hasGroupKey = !familyGroup?.groupKeyEncrypted.isNullOrBlank(),
                                    connectedCount = connectedPeers.size,
                                    isHostingGroup = connectionState.isHostingGroup,
                                    onSend = { viewModel.sendFamilyChatMessage(it) },
                                    onRetryUnsent = { viewModel.retryUnsentMessages() },
                                    onOpenMembers = { currentTab = "family" },
                                    onOpenRadar = { currentTab = "radar" },
                                    onBack = { currentTab = "family" }
                                )
                            }

                            "messages" -> WarmMessagesScreen(
                                messages = messages,
                                connectedPeers = connectedPeers,
                                familyMembers = familyMembers,
                                endorsements = endorsements,
                                onSendMessage = { recipient, text, hint ->
                                    viewModel.sendMessage(recipient, text, hint)
                                },
                                onDeleteMessage = { viewModel.deleteMessage(it) }
                            )

                            "safety" -> WarmSafetyScreen(
                                emergencyInfo = emergencyInfo,
                                onSaveEmergency = { c, m, p, i -> viewModel.saveEmergencyInfo(c, m, p, i) }
                            )

                            "trust" -> WarmTrustScreen(
                                identity = identity,
                                endorsements = endorsements,
                                onAddEndorsement = { name, id, level ->
                                    viewModel.addEndorsement(name, id, level)
                                },
                                onDeleteEndorsement = { viewModel.deleteEndorsement(it) },
                                onScanQr = { raw -> viewModel.handleScannedQr(raw, addToFamilyIfContact = false) },
                                onShowMessage = showMessage,
                                onBack = { currentTab = "home" }
                            )
                        }
                    }
                }
            }

            if (showProfileDialog) {
                ProfileAndRecoveryDialog(
                    identity = identity,
                    recoveryBackup = recoveryBackup,
                    isBusy = isBusy,
                    onPerformBackup = { viewModel.performEncryptedBackup() },
                    onExportBackup = { uri, password -> viewModel.exportBackupToUri(uri, password) },
                    onImportBackup = { uri, password, onDone -> viewModel.importBackupFromUri(uri, password, onDone) },
                    onShowMessage = showMessage,
                    onDismiss = { showProfileDialog = false }
                )
            }

            pendingQrInvite?.let { invite ->
                AlertDialog(
                    onDismissRequest = { viewModel.dismissQrFamilyInvite() },
                    icon = { Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    title = { Text("Join ${invite.familyName}?", fontWeight = FontWeight.Bold) },
                    text = {
                        val linkNote = if (connectedPeers.isNotEmpty() || connectionState.isConnected) {
                            "Joining replaces your current family circle, saves their encryption key, and syncs over your active Wi-Fi Direct link."
                        } else {
                            "Joining replaces your current family circle and saves their encryption key. After joining, open Radar to connect your phones over Wi-Fi Direct so messages deliver live."
                        }
                        Text(
                            text = "${invite.inviterName} (${invite.inviterId}) shared an encrypted invite QR for \"${invite.familyName}\". $linkNote",
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                    },
                    confirmButton = {
                        Button(onClick = { viewModel.confirmQrFamilyInvite() }) {
                            Text("Join family")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { viewModel.dismissQrFamilyInvite() }) {
                            Text("Cancel")
                        }
                    }
                )
            }

            val availableUpdate = peerUpdateState as? PeerUpdateUiState.Available
            if (availableUpdate != null &&
                availableUpdate.versionCode != promptedUpdateVersionCode &&
                pendingQrInvite == null
            ) {
                PeerUpdatePromptDialog(
                    available = availableUpdate,
                    onDownload = {
                        promptedUpdateVersionCode = availableUpdate.versionCode
                        viewModel.requestPeerUpdate(availableUpdate)
                    },
                    onLater = {
                        promptedUpdateVersionCode = availableUpdate.versionCode
                    }
                )
            }
        }
    }
}

@Composable
fun WarmOnboardingScreen(
    isBusy: Boolean,
    onComplete: (String, String) -> Unit,
    onRestorePhrase: (name: String, bio: String, phrase: String, onDone: (Boolean) -> Unit) -> Unit,
    onRestoreBackup: (Uri, String, (Boolean) -> Unit) -> Unit
) {
    var name by rememberSaveable { mutableStateOf("") }
    var bio by rememberSaveable { mutableStateOf("") }
    var showRestoreDialog by rememberSaveable { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "NO SIGNAL",
                fontWeight = FontWeight.Bold,
                fontSize = 34.sp,
                color = MaterialTheme.colorScheme.primary,
                letterSpacing = 2.sp
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Life beyond connectivity.",
                fontSize = 16.sp,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(24.dp))

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Private & encrypted — no internet needed.",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "No accounts, phone numbers, or servers. Pick a name so your family recognizes you when phones connect nearby.",
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Your name") },
                placeholder = { Text("e.g. Alex, Mom") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("onboarding_name_input"),
                singleLine = true,
                shape = RoundedCornerShape(12.dp)
            )

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedTextField(
                value = bio,
                onValueChange = { bio = it },
                label = { Text("Role — optional") },
                placeholder = { Text("e.g. Parent, First aid") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("onboarding_role_input"),
                singleLine = true,
                shape = RoundedCornerShape(12.dp)
            )

            Spacer(modifier = Modifier.height(22.dp))

            Button(
                onClick = { if (name.isNotBlank()) onComplete(name, bio) },
                enabled = name.isNotBlank() && !isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("onboarding_continue_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Text("Create my profile", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            TextButton(
                onClick = { showRestoreDialog = true },
                enabled = !isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("onboarding_restore_button")
            ) {
                Text("Restore existing profile")
            }
        }
    }

    if (showRestoreDialog) {
        RestoreProfileDialog(
            initialName = name,
            initialBio = bio,
            isBusy = isBusy,
            onRestorePhrase = onRestorePhrase,
            onRestoreBackup = onRestoreBackup,
            onDismiss = { showRestoreDialog = false }
        )
    }
}

@Composable
private fun RestoreProfileDialog(
    initialName: String,
    initialBio: String,
    isBusy: Boolean,
    onRestorePhrase: (String, String, String, (Boolean) -> Unit) -> Unit,
    onRestoreBackup: (Uri, String, (Boolean) -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    var displayName by rememberSaveable { mutableStateOf(initialName) }
    var phrase by rememberSaveable { mutableStateOf("") }
    var pendingFileUri by remember { mutableStateOf<Uri?>(null) }
    val wordCount = remember(phrase) { IdentityCrypto.countRecoveryWords(phrase) }

    val openBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) pendingFileUri = uri
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Restore profile", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Option 1: Enter your 12 recovery words to recreate your exact ID and encryption keys.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text("Your name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = phrase,
                    onValueChange = { phrase = it },
                    label = { Text("12 recovery words ($wordCount/${IdentityCrypto.RECOVERY_WORD_COUNT})") },
                    minLines = 3,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        onRestorePhrase(displayName, initialBio, phrase) { ok ->
                            if (ok) onDismiss()
                        }
                    },
                    enabled = !isBusy && displayName.isNotBlank() && wordCount >= IdentityCrypto.RECOVERY_WORD_COUNT,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text("Restore from 12 words")
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                Text(
                    text = "Option 2: Import a password-protected .nsbak backup file (also restores your family list, emergency notes, and recent chats).",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = { openBackupLauncher.launch(arrayOf("*/*")) },
                    enabled = !isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text("Choose backup file")
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )

    pendingFileUri?.let { uri ->
        BackupPasswordDialog(
            title = "Enter backup password",
            message = "Enter the password you set when exporting this backup file.",
            confirmLabel = "Restore",
            requireConfirmation = false,
            onDismiss = { pendingFileUri = null },
            onConfirm = { password ->
                pendingFileUri = null
                onRestoreBackup(uri, password) { ok ->
                    if (ok) onDismiss()
                }
            }
        )
    }
}
