package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import android.net.wifi.p2p.WifiP2pDevice
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.crypto.E2eeCrypto
import com.example.data.crypto.IdentityCrypto
import com.example.data.crypto.QrPayload
import com.example.data.crypto.SecureKeyManager
import com.example.data.repository.NoSignalRepository
import com.example.data.repository.UnlockedIdentity
import com.example.data.room.*
import com.example.data.transport.ApkTransferService
import com.example.data.transport.P2pConnectionState
import com.example.data.transport.P2pPacket
import com.example.data.transport.PeerSummary
import com.example.data.transport.WifiDirectManager
import com.example.data.transport.WifiDirectTransportService
import com.example.service.NoSignalBackgroundService
import com.example.service.NoSignalNotificationManager
import com.example.util.hasNearbyPermission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

sealed interface IdentityUiState {
    data object Loading : IdentityUiState
    data object NeedsOnboarding : IdentityUiState
    data class Ready(val identity: LocalIdentityEntity) : IdentityUiState
}

sealed interface PeerUpdateUiState {
    data object None : PeerUpdateUiState
    data class Available(
        val peerId: String,
        val peerName: String,
        val versionCode: Long,
        val versionName: String
    ) : PeerUpdateUiState
    data class Requesting(val peerName: String, val versionName: String) : PeerUpdateUiState
    data class Downloading(
        val peerName: String,
        val versionName: String,
        val progress: Float,
        val bytesRead: Long,
        val totalBytes: Long
    ) : PeerUpdateUiState
    data object Verifying : PeerUpdateUiState
    data class ReadyToInstall(
        val versionCode: Long,
        val versionName: String,
        val apkPath: String
    ) : PeerUpdateUiState
    data class Failed(
        val message: String,
        val retryPeer: Available? = null
    ) : PeerUpdateUiState
}

private data class PendingUpdateRequest(
    val requestId: String,
    val peerId: String,
    val peerName: String,
    val peerPublicKeyHex: String,
    val peerIp: String,
    val available: PeerUpdateUiState.Available
)

data class ConnectedPeerProfile(
    val identityId: String,
    val displayName: String,
    val publicKeyHex: String,
    val ipAddress: String = "",
    val isDirectLink: Boolean = true,
    val isSameFamily: Boolean = false,
    val familyIdHash: String = "",
    val missedPings: Int = 0,
    val lastSeenMs: Long = System.currentTimeMillis(),
    val appVersionCode: Long = 0L,
    val appVersionName: String = "",
    val canShareApk: Boolean = false
)

class NoSignalViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val repository = NoSignalRepository(application)
    private val transportService = WifiDirectTransportService()
    private val wifiDirectManager = WifiDirectManager(application)
    private val apkTransferService = ApkTransferService(application)

    private val peerTable = ConcurrentHashMap<String, ConnectedPeerProfile>()
    private val seenPacketIds = LinkedHashSet<String>()
    private val seenLock = Any()

    private var serverJob: Job? = null
    private var helloJob: Job? = null
    private var keepaliveJob: Job? = null
    private var updateDownloadJob: Job? = null
    private var updateRequestTimeoutJob: Job? = null
    @Volatile
    private var pendingUpdateRequest: PendingUpdateRequest? = null
    @Volatile
    private var dismissedUpdateVersionCode: Long = 0L

    @Volatile
    private var isAppInForeground: Boolean = false

    @Volatile
    private var activeTab: String = "home"

    @Volatile
    private var backgroundPrefLoaded: Boolean = false

    private val _connectedPeers = MutableStateFlow<List<ConnectedPeerProfile>>(emptyList())
    val connectedPeers: StateFlow<List<ConnectedPeerProfile>> = _connectedPeers.asStateFlow()

    private val _peerUpdateState = MutableStateFlow<PeerUpdateUiState>(PeerUpdateUiState.None)
    val peerUpdateState: StateFlow<PeerUpdateUiState> = _peerUpdateState.asStateFlow()

    private val _uiMessages = MutableSharedFlow<String>(extraBufferCapacity = 12)
    val uiMessages: SharedFlow<String> = _uiMessages.asSharedFlow()

    private val _pendingQrInvite = MutableStateFlow<QrPayload.FamilyInvite?>(null)
    val pendingQrInvite: StateFlow<QrPayload.FamilyInvite?> = _pendingQrInvite.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    val identityUiState: StateFlow<IdentityUiState> = repository.identityFlow
        .map { entity ->
            if (entity == null) IdentityUiState.NeedsOnboarding else IdentityUiState.Ready(entity)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), IdentityUiState.Loading)

    val familyGroup = repository.familyGroupFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val familyMembers: StateFlow<List<FamilyMember>> = repository.familyGroupFlow
        .map { group -> FamilyMemberCodec.parse(group?.membersJson) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val pendingInvites = repository.pendingInvitesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val familyChatMessages = repository.familyChatMessagesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val emergencyInfo = repository.emergencyInfoFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val messages = repository.messagesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val relayPackets = repository.relayPacketsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val relayEnabled = repository.relayEnabledFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val backgroundListeningEnabled = repository.backgroundListeningEnabledFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val endorsements = repository.endorsementsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recoveryBackup = repository.recoveryBackupFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val isWifiP2pSupported: StateFlow<Boolean> = wifiDirectManager.isSupported
    val isWifiP2pEnabled: StateFlow<Boolean> = wifiDirectManager.isWifiP2pEnabled
    val isDiscoveringPeers: StateFlow<Boolean> = wifiDirectManager.isDiscovering
    val discoveredPeers: StateFlow<List<WifiP2pDevice>> = wifiDirectManager.peers
    val connectionState: StateFlow<P2pConnectionState> = wifiDirectManager.connectionState
    val radarStatusMessage: StateFlow<String> = wifiDirectManager.statusMessage
    val thisDeviceName: StateFlow<String?> = wifiDirectManager.thisDeviceName

    init {
        viewModelScope.launch {
            repository.ensureIdentityAndKeysReady()
        }

        ensureListening()

        viewModelScope.launch {
            repository.backgroundListeningEnabledFlow
                .distinctUntilChanged()
                .collect { enabled ->
                    backgroundPrefLoaded = true
                    syncBackgroundService(overrideEnabled = enabled)
                }
        }

        // React only to structural connection changes so peerDeviceName refreshes never cancel handshake
        viewModelScope.launch {
            wifiDirectManager.connectionState
                .map { Triple(it.isConnected, it.isGroupOwner, it.groupOwnerAddress) }
                .distinctUntilChanged()
                .collect { (isConnected, isGroupOwner, ownerIp) ->
                    helloJob?.cancel()
                    keepaliveJob?.cancel()
                    if (isConnected) {
                        if (!isGroupOwner && !ownerIp.isNullOrBlank()) {
                            helloJob = viewModelScope.launch {
                                sendHelloWithRetry(ownerIp)
                            }
                        }
                        keepaliveJob = viewModelScope.launch {
                            runKeepaliveLoop()
                        }
                    } else {
                        peerTable.clear()
                        clearSeenPackets()
                        publishPeers()
                        apkTransferService.stopServer()
                        cancelInFlightUpdateOnDisconnect()
                    }
                }
        }

        // If user finishes onboarding while already joined to a Wi-Fi Direct group, greet the host
        viewModelScope.launch {
            identityUiState
                .filterIsInstance<IdentityUiState.Ready>()
                .map { it.identity.id }
                .distinctUntilChanged()
                .collect {
                    val state = connectionState.value
                    val ownerIp = state.groupOwnerAddress
                    if (state.isConnected && !state.isGroupOwner && !ownerIp.isNullOrBlank()) {
                        sendHelloToIp(ownerIp, requiresReply = true)
                    }
                    syncBackgroundService()
                }
        }
    }

    fun ensureListening() {
        wifiDirectManager.registerReceiver()
        if (serverJob?.isActive != true) {
            serverJob = viewModelScope.launch {
                transportService.startServer { rawLine, remoteIp ->
                    viewModelScope.launch {
                        handleIncomingPacket(rawLine, remoteIp, isFromRelay = false)
                    }
                }
            }
        }
    }

    fun stopListening() {
        helloJob?.cancel()
        keepaliveJob?.cancel()
        serverJob?.cancel()
        serverJob = null
        updateRequestTimeoutJob?.cancel()
        updateDownloadJob?.cancel()
        pendingUpdateRequest = null
        apkTransferService.stopServer()
        wifiDirectManager.unregisterReceiver()
        transportService.stopServer()
    }

    fun setAppInForeground(inForeground: Boolean) {
        isAppInForeground = inForeground
        if (inForeground) {
            ensureListening()
            clearNotificationsForTab(activeTab)
            if (backgroundPrefLoaded) {
                syncBackgroundService()
            }
        }
    }

    fun setActiveTab(tab: String) {
        activeTab = tab
        if (isAppInForeground) {
            clearNotificationsForTab(tab)
        }
    }

    fun syncBackgroundService(overrideEnabled: Boolean? = null) {
        val enabled = overrideEnabled ?: backgroundListeningEnabled.value
        if (!enabled) {
            NoSignalBackgroundService.stop(appContext)
            return
        }
        val ready = identityUiState.value is IdentityUiState.Ready
        if (isAppInForeground && ready && hasNearbyPermission(appContext)) {
            NoSignalBackgroundService.start(appContext)
        }
    }

    fun setBackgroundListeningEnabled(enabled: Boolean) {
        viewModelScope.launch {
            backgroundPrefLoaded = true
            repository.setBackgroundListeningEnabled(enabled)
            if (enabled) {
                ensureListening()
                syncBackgroundService(overrideEnabled = true)
                _uiMessages.tryEmit("Background receiving is on.")
            } else {
                NoSignalBackgroundService.stop(appContext)
                _uiMessages.tryEmit("Background receiving turned off.")
            }
        }
    }

    fun onBackgroundServiceStoppedByUser() {
        viewModelScope.launch {
            backgroundPrefLoaded = true
            repository.setBackgroundListeningEnabled(false)
            if (!isAppInForeground) {
                stopListening()
            }
        }
    }

    fun onNotificationPermissionGranted() {
        syncBackgroundService()
    }

    private fun clearNotificationsForTab(tab: String) {
        when (tab) {
            "family_chat" -> NoSignalNotificationManager.clearFamilyMessages(appContext)
            "messages" -> NoSignalNotificationManager.clearDirectMessages(appContext)
            "family" -> NoSignalNotificationManager.clearInvites(appContext)
        }
    }

    override fun onCleared() {
        super.onCleared()
        NoSignalBackgroundService.stop(appContext)
        stopListening()
    }

    private fun publishPeers() {
        _connectedPeers.value = peerTable.values.sortedBy { it.displayName.lowercase() }
    }

    private fun markPacketSeen(packetId: String): Boolean {
        if (packetId.isBlank()) return true
        synchronized(seenLock) {
            if (seenPacketIds.contains(packetId)) return false
            seenPacketIds.add(packetId)
            if (seenPacketIds.size > 1000) {
                val iterator = seenPacketIds.iterator()
                if (iterator.hasNext()) {
                    iterator.next()
                    iterator.remove()
                }
            }
            return true
        }
    }

    private fun clearSeenPackets() {
        synchronized(seenLock) {
            seenPacketIds.clear()
        }
    }

    private suspend fun myFamilyIdHash(): String {
        val group = repository.getFamilyGroupSync() ?: return ""
        return if (group.groupKeyEncrypted.isNotBlank()) {
            IdentityCrypto.hashMessage("fam:${group.id}").take(16)
        } else {
            ""
        }
    }

    private suspend fun buildSignedHello(unlocked: UnlockedIdentity, requiresReply: Boolean): P2pPacket.Hello {
        val famHash = myFamilyIdHash()
        val now = System.currentTimeMillis()
        val sigInput = P2pPacket.helloSignatureInput(
            senderId = unlocked.entity.id,
            senderName = unlocked.entity.displayName,
            publicKeyHex = unlocked.entity.publicKeyHex,
            familyIdHash = famHash,
            timestamp = now
        )
        val sigB64 = IdentityCrypto.toBase64(E2eeCrypto.signBytes(unlocked.privateKey, sigInput))
        return P2pPacket.Hello(
            senderId = unlocked.entity.id,
            senderName = unlocked.entity.displayName,
            publicKeyHex = unlocked.entity.publicKeyHex,
            familyIdHash = famHash,
            timestamp = now,
            signatureBase64 = sigB64,
            requiresReply = requiresReply,
            appVersionCode = ApkTransferService.getCurrentVersionCode(appContext),
            appVersionName = ApkTransferService.getCurrentVersionName(appContext),
            canShareApk = ApkTransferService.isUniversalApk(appContext)
        )
    }

    private suspend fun sendHelloWithRetry(targetIp: String) {
        delay(400) // Allow Android DHCP/p2p0 address assignment to settle
        repeat(8) { attempt ->
            val sent = sendHelloToIp(targetIp, requiresReply = true)
            if (sent) {
                flushPendingDirectAndRelay(targetIp)
                return
            }
            if (attempt < 7) delay(1500)
        }
    }

    private suspend fun sendHelloToIp(targetIp: String, requiresReply: Boolean): Boolean {
        val unlocked = repository.getUnlockedIdentitySync() ?: return false
        val hello = buildSignedHello(unlocked, requiresReply)
        return transportService.sendMessageToPeer(targetIp, hello.toJsonLine())
    }

    private suspend fun runKeepaliveLoop() {
        while (viewModelScope.isActive && connectionState.value.isConnected) {
            delay(18_000)
            val state = connectionState.value
            if (!state.isConnected) break
            val myId = repository.getIdentitySync()?.id ?: continue
            val pingLine = P2pPacket.Ping(myId).toJsonLine()

            if (state.isGroupOwner) {
                var removedAny = false
                val snapshot = peerTable.values.filter { it.isDirectLink && it.ipAddress.isNotBlank() }
                for (peer in snapshot) {
                    val ok = transportService.sendMessageToPeer(peer.ipAddress, pingLine)
                    if (ok) {
                        peerTable[peer.identityId] = peer.copy(missedPings = 0, lastSeenMs = System.currentTimeMillis())
                    } else {
                        val misses = peer.missedPings + 1
                        if (misses >= 2) {
                            peerTable.remove(peer.identityId)
                            removedAny = true
                        } else {
                            peerTable[peer.identityId] = peer.copy(missedPings = misses)
                        }
                    }
                }
                if (removedAny) {
                    publishPeers()
                    broadcastPeerDirectory()
                }
            } else {
                val ownerIp = state.groupOwnerAddress
                if (!ownerIp.isNullOrBlank()) {
                    if (peerTable.isEmpty()) {
                        sendHelloToIp(ownerIp, requiresReply = true)
                    } else {
                        val ok = transportService.sendMessageToPeer(ownerIp, pingLine)
                        if (!ok) {
                            sendHelloToIp(ownerIp, requiresReply = true)
                        }
                    }
                }
            }
        }
    }

    private suspend fun broadcastPeerDirectory() {
        if (!connectionState.value.isGroupOwner) return
        val unlocked = repository.getUnlockedIdentitySync() ?: return
        val myFamHash = myFamilyIdHash()
        val allPeers = buildList {
            add(
                PeerSummary(
                    identityId = unlocked.entity.id,
                    displayName = unlocked.entity.displayName,
                    publicKeyHex = unlocked.entity.publicKeyHex,
                    familyIdHash = myFamHash
                )
            )
            peerTable.values.forEach { p ->
                add(
                    PeerSummary(
                        identityId = p.identityId,
                        displayName = p.displayName,
                        publicKeyHex = p.publicKeyHex,
                        familyIdHash = p.familyIdHash.ifBlank { if (p.isSameFamily) myFamHash else "" }
                    )
                )
            }
        }
        val directClients = peerTable.values.filter { it.isDirectLink && it.ipAddress.isNotBlank() }
        for (client in directClients) {
            val filtered = allPeers.filterNot { it.identityId == client.identityId }
            val line = P2pPacket.PeerDirectory(unlocked.entity.id, filtered).toJsonLine()
            transportService.sendMessageToPeer(client.ipAddress, line)
        }
    }

    private fun directPeerIps(excludeIp: String? = null): List<String> {
        val ips = linkedSetOf<String>()
        peerTable.values.forEach { peer ->
            if (peer.isDirectLink && peer.ipAddress.isNotBlank() && peer.ipAddress != excludeIp) {
                ips.add(peer.ipAddress)
            }
        }
        val state = connectionState.value
        val ownerIp = state.groupOwnerAddress
        if (state.isConnected && !state.isGroupOwner && !ownerIp.isNullOrBlank() && ownerIp != excludeIp) {
            ips.add(ownerIp)
        }
        return ips.toList()
    }

    private suspend fun routePacketToTarget(targetId: String, jsonLine: String, excludeIp: String? = null): Boolean {
        val directPeer = peerTable[targetId]
        if (directPeer != null && directPeer.isDirectLink && directPeer.ipAddress.isNotBlank() && directPeer.ipAddress != excludeIp) {
            return transportService.sendMessageToPeer(directPeer.ipAddress, jsonLine)
        }
        val state = connectionState.value
        if (!state.isGroupOwner && !state.groupOwnerAddress.isNullOrBlank() && state.groupOwnerAddress != excludeIp) {
            // Clients route through the Group Owner hub (end-to-end encrypted; hub cannot read payload)
            return transportService.sendMessageToPeer(state.groupOwnerAddress, jsonLine)
        }
        return false
    }

    private suspend fun broadcastToDirectPeers(jsonLine: String, excludeIp: String? = null): Boolean {
        var anySent = false
        for (ip in directPeerIps(excludeIp)) {
            if (transportService.sendMessageToPeer(ip, jsonLine)) {
                anySent = true
            }
        }
        return anySent
    }

    private suspend fun handleIncomingPacket(rawLine: String, remoteIp: String, isFromRelay: Boolean) {
        val packet = P2pPacket.parse(rawLine) ?: return
        val unlocked = repository.getUnlockedIdentitySync()
        val myId = unlocked?.entity?.id.orEmpty()
        val isHub = connectionState.value.isGroupOwner

        when (packet) {
            is P2pPacket.Ping -> {
                if (!isFromRelay && remoteIp.isNotBlank() && myId.isNotBlank()) {
                    transportService.sendMessageToPeer(remoteIp, P2pPacket.Pong(myId).toJsonLine())
                    // Auto-heal peer table if a previously connected peer was pruned after a brief timeout
                    val existing = peerTable[packet.senderId]
                    if (existing == null) {
                        sendHelloToIp(remoteIp, requiresReply = true)
                    } else {
                        peerTable[packet.senderId] = existing.copy(missedPings = 0, lastSeenMs = System.currentTimeMillis())
                    }
                }
            }

            is P2pPacket.Pong -> {
                peerTable[packet.senderId]?.let { existing ->
                    peerTable[packet.senderId] = existing.copy(missedPings = 0, lastSeenMs = System.currentTimeMillis())
                }
            }

            is P2pPacket.Hello -> {
                if (isFromRelay || packet.senderId.equals(myId, ignoreCase = true)) return
                val pubKey = IdentityCrypto.loadPublicKey(packet.publicKeyHex) ?: return
                val sigBytes = try {
                    IdentityCrypto.fromBase64(packet.signatureBase64)
                } catch (_: Exception) {
                    return
                }
                val sigInput = P2pPacket.helloSignatureInput(
                    packet.senderId,
                    packet.senderName,
                    packet.publicKeyHex,
                    packet.familyIdHash,
                    packet.timestamp
                )
                if (!E2eeCrypto.verifyBytes(pubKey, sigInput, sigBytes)) return

                if (repository.isKeyPinnedAndMismatched(packet.senderId, packet.publicKeyHex)) {
                    _uiMessages.tryEmit("Security alert: ${packet.senderName.ifBlank { packet.senderId }}'s encryption key changed. Connection ignored.")
                    return
                }

                val myFamHash = myFamilyIdHash()
                val sameFamily = myFamHash.isNotBlank() && myFamHash == packet.familyIdHash
                val peerName = packet.senderName.ifBlank { "Nearby phone" }
                val existing = peerTable[packet.senderId]
                val wasKnown = existing != null
                val becameSameFamily = sameFamily && (existing?.isSameFamily != true)

                peerTable[packet.senderId] = ConnectedPeerProfile(
                    identityId = packet.senderId,
                    displayName = peerName,
                    publicKeyHex = packet.publicKeyHex,
                    ipAddress = remoteIp,
                    isDirectLink = true,
                    isSameFamily = sameFamily,
                    familyIdHash = packet.familyIdHash,
                    missedPings = 0,
                    lastSeenMs = System.currentTimeMillis(),
                    appVersionCode = packet.appVersionCode,
                    appVersionName = packet.appVersionName,
                    canShareApk = packet.canShareApk
                )
                publishPeers()
                evaluatePeerUpdateOffer(
                    peerId = packet.senderId,
                    peerName = peerName,
                    peerIp = remoteIp,
                    peerVersionCode = packet.appVersionCode,
                    peerVersionName = packet.appVersionName,
                    canShareApk = packet.canShareApk
                )

                if (unlocked != null && remoteIp.isNotBlank() && packet.requiresReply) {
                    sendHelloToIp(remoteIp, requiresReply = false)
                }
                if (isHub) {
                    broadcastPeerDirectory()
                }
                if (!wasKnown || packet.requiresReply || becameSameFamily) {
                    if (sameFamily) {
                        sendFamilySync()
                        sendRecentChatCatchUp(remoteIp)
                    }
                    flushPendingDirectAndRelay(remoteIp)
                }
            }

            is P2pPacket.PeerDirectory -> {
                if (isFromRelay || isHub || myId.isBlank()) return
                val myFamHash = myFamilyIdHash()
                val ownerIp = connectionState.value.groupOwnerAddress.orEmpty()
                val activeIds = mutableSetOf<String>()
                var anyNewFamilyMember = false

                for (summary in packet.peers) {
                    if (summary.identityId.equals(myId, ignoreCase = true)) continue
                    if (!IdentityCrypto.isValidPublicKeyHex(summary.publicKeyHex)) continue
                    if (repository.isKeyPinnedAndMismatched(summary.identityId, summary.publicKeyHex)) continue
                    activeIds.add(summary.identityId)
                    val isHost = summary.identityId.equals(packet.senderId, ignoreCase = true)
                    val existing = peerTable[summary.identityId]
                    val sameFamily = myFamHash.isNotBlank() && myFamHash == summary.familyIdHash
                    if (sameFamily && existing?.isSameFamily != true) {
                        anyNewFamilyMember = true
                    }
                    peerTable[summary.identityId] = ConnectedPeerProfile(
                        identityId = summary.identityId,
                        displayName = summary.displayName.ifBlank { existing?.displayName ?: "Nearby phone" },
                        publicKeyHex = summary.publicKeyHex,
                        ipAddress = if (isHost) ownerIp else "",
                        isDirectLink = isHost,
                        isSameFamily = sameFamily,
                        familyIdHash = summary.familyIdHash,
                        missedPings = 0,
                        lastSeenMs = System.currentTimeMillis(),
                        appVersionCode = existing?.appVersionCode ?: 0L,
                        appVersionName = existing?.appVersionName.orEmpty(),
                        canShareApk = existing?.canShareApk ?: false
                    )
                }
                // Remove peers that left the host's group
                peerTable.keys.removeAll { it !in activeIds }
                publishPeers()
                if (ownerIp.isNotBlank()) {
                    if (anyNewFamilyMember) {
                        sendFamilySync()
                        sendRecentChatCatchUp(ownerIp)
                    }
                    flushPendingDirectAndRelay(ownerIp)
                }
            }

            is P2pPacket.FamilyInvite -> {
                if (packet.inviteId.isBlank() || !markPacketSeen("inv:${packet.inviteId}")) return
                if (!packet.targetId.equals(myId, ignoreCase = true)) {
                    if (isHub && !isFromRelay) routePacketToTarget(packet.targetId, rawLine, excludeIp = remoteIp)
                    return
                }
                if (unlocked == null) return
                val senderPub = IdentityCrypto.loadPublicKey(packet.senderPublicKeyHex) ?: return
                if (repository.isKeyPinnedAndMismatched(packet.senderId, packet.senderPublicKeyHex)) {
                    _uiMessages.tryEmit("Security alert: Invite from ${packet.senderName} rejected (key mismatch).")
                    return
                }
                val plain = E2eeCrypto.decryptFromPeer(
                    box = packet.box,
                    recipientPrivateKey = unlocked.privateKey,
                    recipientPublicKeyHex = unlocked.entity.publicKeyHex,
                    senderPublicKey = senderPub,
                    senderPublicKeyHex = packet.senderPublicKeyHex,
                    contextAad = "FAMILY_INVITE:${packet.inviteId}:${packet.senderId}:${packet.targetId}"
                ) ?: return

                val obj = try {
                    JSONObject(plain)
                } catch (_: Exception) {
                    return
                }
                val groupKey = obj.optString("groupKeyBase64").trim()
                if (!IdentityCrypto.isValidGroupKey(groupKey)) return

                val invitedFamilyName = obj.optString("familyName").trim().ifBlank { "Family Circle" }
                repository.savePendingInvite(
                    PendingFamilyInviteEntity(
                        id = packet.inviteId,
                        familyId = obj.optString("familyId").trim(),
                        familyName = invitedFamilyName,
                        inviteCode = obj.optString("inviteCode").trim(),
                        senderName = packet.senderName.ifBlank { "Nearby phone" },
                        senderIdentityId = packet.senderId,
                        senderDeviceAddress = remoteIp,
                        timestamp = System.currentTimeMillis(),
                        senderPublicKeyHex = packet.senderPublicKeyHex,
                        groupKeyEncrypted = SecureKeyManager.encryptData(groupKey),
                        announcement = obj.optString("announcement").trim(),
                        membersJson = obj.optString("membersJson", "[]")
                    )
                )
                if (!isAppInForeground || activeTab != "family") {
                    NoSignalNotificationManager.showFamilyInvite(
                        context = appContext,
                        senderName = packet.senderName.ifBlank { "Nearby phone" },
                        familyName = invitedFamilyName
                    )
                }
                _uiMessages.tryEmit("${packet.senderName} sent an encrypted family invite. Open Family to reply.")
            }

            is P2pPacket.FamilyAccept -> {
                if (packet.inviteId.isBlank()) return
                if (!packet.targetId.equals(myId, ignoreCase = true)) {
                    if (isHub && !isFromRelay && markPacketSeen("fwd:acc:${packet.inviteId}")) {
                        routePacketToTarget(packet.targetId, rawLine, excludeIp = remoteIp)
                    }
                    return
                }
                if (unlocked == null) return
                val senderPub = IdentityCrypto.loadPublicKey(packet.senderPublicKeyHex) ?: return
                if (repository.isKeyPinnedAndMismatched(packet.senderId, packet.senderPublicKeyHex)) return
                val plain = E2eeCrypto.decryptFromPeer(
                    box = packet.box,
                    recipientPrivateKey = unlocked.privateKey,
                    recipientPublicKeyHex = unlocked.entity.publicKeyHex,
                    senderPublicKey = senderPub,
                    senderPublicKeyHex = packet.senderPublicKeyHex,
                    contextAad = "FAMILY_ACCEPT:${packet.inviteId}:${packet.senderId}:${packet.targetId}"
                ) ?: return

                val obj = try {
                    JSONObject(plain)
                } catch (_: Exception) {
                    return
                }
                val currentGroup = repository.getFamilyGroupSync() ?: return
                val myGroupKey = repository.getUnlockedGroupKeySync()
                val acceptedFamilyId = obj.optString("familyId").trim()
                if (acceptedFamilyId.isNotBlank() && acceptedFamilyId != currentGroup.id) return

                // Require proof of the shared 256-bit group key for QR-based accepts (or whenever provided)
                val providedProof = obj.optString("groupKeyProof").trim()
                val expectedProof = if (!myGroupKey.isNullOrBlank()) {
                    groupKeyProof(currentGroup.id, myGroupKey)
                } else {
                    ""
                }
                val isQrAccept = packet.inviteId.startsWith("qr-")
                if (isQrAccept && (expectedProof.isEmpty() || providedProof != expectedProof)) return
                if (providedProof.isNotEmpty() && expectedProof.isNotEmpty() && providedProof != expectedProof) return

                val alreadyHandled = !markPacketSeen("acc:${packet.inviteId}")
                repository.addOrUpdateFamilyMember(
                    name = packet.senderName.ifBlank { "Family Member" },
                    role = obj.optString("senderRole").trim(),
                    identityId = packet.senderId,
                    publicKeyHex = packet.senderPublicKeyHex,
                    status = MemberStatus.PAIRED,
                    verifiedInPerson = isQrAccept
                )
                markPeerAsSameFamily(packet.senderId, packet.senderName, packet.senderPublicKeyHex, remoteIp)
                sendFamilySync()
                if (remoteIp.isNotBlank()) {
                    sendRecentChatCatchUp(remoteIp)
                }
                if (isHub) {
                    broadcastPeerDirectory()
                }
                if (!alreadyHandled) {
                    if (!isAppInForeground || (activeTab != "family" && activeTab != "family_chat")) {
                        NoSignalNotificationManager.showFamilyMemberJoined(
                            context = appContext,
                            memberName = packet.senderName.ifBlank { "Family member" },
                            familyName = currentGroup.familyName.ifBlank { "your family circle" }
                        )
                    }
                    _uiMessages.tryEmit("${packet.senderName} joined your encrypted family circle!")
                }
            }

            is P2pPacket.FamilyDecline -> {
                if (packet.inviteId.isBlank() || !markPacketSeen("dec:${packet.inviteId}")) return
                if (!packet.targetId.equals(myId, ignoreCase = true)) {
                    if (isHub && !isFromRelay) routePacketToTarget(packet.targetId, rawLine, excludeIp = remoteIp)
                    return
                }
                _uiMessages.tryEmit("${packet.senderName} declined the family invite.")
            }

            is P2pPacket.FamilySync -> {
                if (packet.syncId.isBlank()) return
                if (isHub && !isFromRelay && markPacketSeen("fwd:sync:${packet.syncId}")) {
                    broadcastToDirectPeers(rawLine, excludeIp = remoteIp)
                }
                val group = repository.getFamilyGroupSync() ?: return
                if (group.id != packet.familyId) return
                val groupKey = repository.getUnlockedGroupKeySync() ?: return
                if (!markPacketSeen("sync:${packet.syncId}")) return
                val senderPub = IdentityCrypto.loadPublicKey(packet.senderPublicKeyHex) ?: return
                if (repository.isKeyPinnedAndMismatched(packet.senderId, packet.senderPublicKeyHex)) return

                val plain = E2eeCrypto.decryptFromGroup(
                    envelope = packet.envelope,
                    groupKeyBase64 = groupKey,
                    senderPublicKey = senderPub,
                    contextAad = "FAMILY_SYNC:${packet.familyId}:${packet.syncId}:${packet.senderId}"
                ) ?: return

                val obj = try {
                    JSONObject(plain)
                } catch (_: Exception) {
                    return
                }
                val beforeCount = FamilyMemberCodec.parse(group.membersJson).size
                repository.mergeSyncedFamily(
                    familyId = packet.familyId,
                    familyName = obj.optString("familyName"),
                    adminName = obj.optString("adminName"),
                    announcement = obj.optString("announcement"),
                    inviteCode = obj.optString("inviteCode"),
                    incomingMembersJson = obj.optString("membersJson", "[]"),
                    incomingUpdatedAt = obj.optLong("updatedAt", 0L)
                )
                // Sender cryptographically proved possession of the group key + signed this sync
                if (!packet.senderId.equals(myId, ignoreCase = true)) {
                    val peerName = peerTable[packet.senderId]?.displayName?.ifBlank { "Family Member" }
                        ?: FamilyMemberCodec.parse(obj.optString("membersJson", "[]"))
                            .firstOrNull { it.identityId.equals(packet.senderId, ignoreCase = true) }
                            ?.name
                            ?.ifBlank { "Family Member" }
                        ?: "Family Member"
                    repository.addOrUpdateFamilyMember(
                        name = peerName,
                        identityId = packet.senderId,
                        publicKeyHex = packet.senderPublicKeyHex,
                        status = MemberStatus.PAIRED
                    )
                    val changedPeer = markPeerAsSameFamily(packet.senderId, peerName, packet.senderPublicKeyHex, remoteIp)
                    val afterCount = FamilyMemberCodec.parse(repository.getFamilyGroupSync()?.membersJson).size
                    if (isHub && (changedPeer || afterCount > beforeCount)) {
                        broadcastPeerDirectory()
                    }
                }
            }

            is P2pPacket.FamilyChat -> {
                if (packet.messageId.isBlank()) return
                // Group owner forwards encrypted group messages once to all other connected phones
                if (isHub && !isFromRelay && markPacketSeen("fwd:fchat:${packet.messageId}")) {
                    broadcastToDirectPeers(rawLine, excludeIp = remoteIp)
                }
                val group = repository.getFamilyGroupSync()
                val groupKey = repository.getUnlockedGroupKeySync()
                if (group != null && group.id == packet.familyId && groupKey != null &&
                    !packet.senderId.equals(myId, ignoreCase = true)
                ) {
                    val senderPub = IdentityCrypto.loadPublicKey(packet.senderPublicKeyHex) ?: return
                    if (repository.isKeyPinnedAndMismatched(packet.senderId, packet.senderPublicKeyHex)) return
                    val plain = E2eeCrypto.decryptFromGroup(
                        envelope = packet.envelope,
                        groupKeyBase64 = groupKey,
                        senderPublicKey = senderPub,
                        contextAad = "FAMILY_CHAT:${packet.familyId}:${packet.messageId}:${packet.senderId}"
                    ) ?: return
                    val obj = try {
                        JSONObject(plain)
                    } catch (_: Exception) {
                        return
                    }
                    val text = obj.optString("text").trim()
                    val senderName = obj.optString("senderName").trim().ifBlank { "Family Member" }
                    if (text.isNotEmpty()) {
                        // Room ignores duplicate IDs; always ACK live packets in case an earlier ACK dropped
                        val inserted = repository.insertIncomingFamilyChatIfNew(
                            id = packet.messageId,
                            senderId = packet.senderId,
                            senderName = senderName,
                            messageText = text,
                            timestamp = packet.timestamp,
                            isEncrypted = true
                        )
                        // Ensure verified sender is also listed as paired in our family roster
                        val alreadyPaired = FamilyMemberCodec.parse(group.membersJson).any {
                            it.identityId.equals(packet.senderId, ignoreCase = true) && it.status == MemberStatus.PAIRED
                        }
                        if (!alreadyPaired) {
                            repository.addOrUpdateFamilyMember(
                                name = senderName,
                                identityId = packet.senderId,
                                publicKeyHex = packet.senderPublicKeyHex,
                                status = MemberStatus.PAIRED
                            )
                            markPeerAsSameFamily(packet.senderId, senderName, packet.senderPublicKeyHex, remoteIp)
                        }
                        if (myId.isNotBlank() && !isFromRelay) {
                            val ack = P2pPacket.ChatAck(packet.messageId, packet.senderId, myId).toJsonLine()
                            if (!routePacketToTarget(packet.senderId, ack) && remoteIp.isNotBlank()) {
                                transportService.sendMessageToPeer(remoteIp, ack)
                            }
                        }
                        if (inserted && (!isAppInForeground || activeTab != "family_chat")) {
                            NoSignalNotificationManager.showFamilyMessage(
                                context = appContext,
                                familyName = group.familyName.ifBlank { "Family Chat" },
                                senderName = senderName,
                                messageText = text
                            )
                        }
                    }
                } else if (relayEnabled.value && group?.id != packet.familyId && !isFromRelay) {
                    val destHash = IdentityCrypto.hashMessage("fam:${packet.familyId}").take(16)
                    repository.saveRelayPacket(
                        RelayPacketEntity(
                            packetId = packet.messageId,
                            destinationHash = destHash,
                            payload = rawLine,
                            ttlHops = 4,
                            status = "Stored encrypted — waiting for nearby phone",
                            createdAt = System.currentTimeMillis()
                        )
                    )
                }
            }

            is P2pPacket.ChatAck -> {
                if (packet.messageId.isBlank()) return
                if (!markPacketSeen("cack:${packet.messageId}:${packet.senderId}")) return
                if (packet.targetId == myId) {
                    repository.updateFamilyChatDeliveryStatus(
                        packet.messageId,
                        FamilyChatMessageEntity.DELIVERY_DELIVERED
                    )
                } else if (isHub && !isFromRelay) {
                    routePacketToTarget(packet.targetId, rawLine, excludeIp = remoteIp)
                }
            }

            is P2pPacket.DirectMessage -> {
                if (packet.messageId.isBlank() || !markPacketSeen("dm:${packet.messageId}")) return
                val isForMe = unlocked != null && packet.targetId.equals(myId, ignoreCase = true)
                if (isForMe && unlocked != null) {
                    val senderPub = IdentityCrypto.loadPublicKey(packet.senderPublicKeyHex) ?: return
                    if (repository.isKeyPinnedAndMismatched(packet.senderId, packet.senderPublicKeyHex)) {
                        _uiMessages.tryEmit("Security alert: Rejected message claiming to be from ${packet.senderId} (key mismatch).")
                        return
                    }
                    val plain = E2eeCrypto.decryptFromPeer(
                        box = packet.box,
                        recipientPrivateKey = unlocked.privateKey,
                        recipientPublicKeyHex = unlocked.entity.publicKeyHex,
                        senderPublicKey = senderPub,
                        senderPublicKeyHex = packet.senderPublicKeyHex,
                        contextAad = "DIRECT_MSG:${packet.messageId}:${packet.senderId}:${packet.targetId}"
                    ) ?: return
                    val obj = try {
                        JSONObject(plain)
                    } catch (_: Exception) {
                        return
                    }
                    val senderName = obj.optString("senderName").trim().ifBlank { packet.senderId }
                    val text = obj.optString("text").trim()
                    if (text.isNotEmpty()) {
                        val inserted = repository.insertIncomingDirectMessageIfNew(
                            id = packet.messageId,
                            senderId = packet.senderId,
                            senderName = senderName,
                            recipientId = myId,
                            recipientName = unlocked.entity.displayName,
                            text = text,
                            timestamp = packet.timestamp
                        )
                        if (!isFromRelay) {
                            val ack = P2pPacket.DirectAck(packet.messageId, packet.senderId, myId).toJsonLine()
                            if (!routePacketToTarget(packet.senderId, ack) && remoteIp.isNotBlank()) {
                                transportService.sendMessageToPeer(remoteIp, ack)
                            }
                        }
                        if (inserted) {
                            if (!isAppInForeground || activeTab != "messages") {
                                NoSignalNotificationManager.showDirectMessage(
                                    context = appContext,
                                    senderName = senderName,
                                    messageText = text
                                )
                            }
                            _uiMessages.tryEmit("New encrypted message from $senderName.")
                        }
                    }
                } else {
                    val forwarded = if (isHub && !isFromRelay) {
                        routePacketToTarget(packet.targetId, rawLine, excludeIp = remoteIp)
                    } else {
                        false
                    }
                    if (!forwarded && relayEnabled.value && !isFromRelay) {
                        val destHash = packet.destinationHash.ifBlank {
                            IdentityCrypto.hashMessage("id:${packet.targetId.uppercase()}").take(16)
                        }
                        repository.saveRelayPacket(
                            RelayPacketEntity(
                                packetId = packet.messageId,
                                destinationHash = destHash,
                                payload = rawLine,
                                ttlHops = 4,
                                status = "Stored encrypted — waiting for nearby phone",
                                createdAt = System.currentTimeMillis()
                            )
                        )
                    }
                }
            }

            is P2pPacket.DirectAck -> {
                if (packet.messageId.isBlank()) return
                if (!markPacketSeen("dack:${packet.messageId}:${packet.senderId}")) return
                if (packet.targetId == myId) {
                    repository.updateOfflineMessageStatus(packet.messageId, "Delivered • End-to-end encrypted", true)
                } else if (isHub && !isFromRelay) {
                    routePacketToTarget(packet.targetId, rawLine, excludeIp = remoteIp)
                }
            }

            is P2pPacket.RelayForward -> {
                if (isFromRelay || packet.packetId.isBlank() || packet.payloadJson.isBlank()) return
                if (!markPacketSeen("rel:${packet.packetId}")) return

                val myIdHash = if (myId.isNotBlank()) IdentityCrypto.hashMessage("id:${myId.uppercase()}").take(16) else ""
                val myFamHash = myFamilyIdHash()

                // Unpack and deliver if this relayed encrypted packet is addressed to us or our family
                if ((myIdHash.isNotBlank() && packet.destinationHash == myIdHash) ||
                    (myFamHash.isNotBlank() && packet.destinationHash == myFamHash)
                ) {
                    handleIncomingPacket(packet.payloadJson, remoteIp, isFromRelay = true)
                    // Still allow hub to pass family relay packets to other connected family phones
                    if (isHub && myFamHash.isNotBlank() && packet.destinationHash == myFamHash && packet.ttlHops > 1) {
                        val next = packet.copy(ttlHops = packet.ttlHops - 1).toJsonLine()
                        broadcastToDirectPeers(next, excludeIp = remoteIp)
                    }
                    return
                }

                // Forward to other connected phones if acting as hub and TTL permits
                if (isHub && packet.ttlHops > 1) {
                    val next = packet.copy(ttlHops = packet.ttlHops - 1).toJsonLine()
                    broadcastToDirectPeers(next, excludeIp = remoteIp)
                }

                if (relayEnabled.value && packet.ttlHops > 1) {
                    val nextTtl = packet.ttlHops - 1
                    repository.saveRelayPacket(
                        RelayPacketEntity(
                            packetId = packet.packetId,
                            destinationHash = packet.destinationHash,
                            payload = packet.payloadJson,
                            ttlHops = nextTtl,
                            status = "Stored encrypted to pass on",
                            createdAt = System.currentTimeMillis()
                        )
                    )
                }
            }

            is P2pPacket.AppUpdateRequest -> {
                if (isFromRelay || packet.requestId.isBlank() || remoteIp.isBlank()) return
                if (!packet.targetId.equals(myId, ignoreCase = true)) return
                if (unlocked == null) return
                // Only serve update offers to peers already authenticated via signed Hello
                if (!peerTable.containsKey(packet.senderId)) return
                if (!markPacketSeen("upreq:${packet.requestId}")) return

                viewModelScope.launch {
                    val info = apkTransferService.getLocalApkInfo()
                    val size: Long
                    val sha: String
                    val token: String
                    val port: Int
                    val err: String
                    if (info == null || !info.isUniversal || info.sha256Hex.isBlank()) {
                        size = 0L
                        sha = ""
                        token = ""
                        port = 0
                        err = "This phone uses a split install and cannot share a standalone APK."
                    } else {
                        size = info.sizeBytes
                        sha = info.sha256Hex
                        token = apkTransferService.issueTokenAndEnsureServer(viewModelScope)
                        port = ApkTransferService.PORT
                        err = ""
                    }
                    val verCode = info?.versionCode ?: ApkTransferService.getCurrentVersionCode(appContext)
                    val verName = info?.versionName ?: ApkTransferService.getCurrentVersionName(appContext)
                    val sigInput = P2pPacket.appUpdateOfferSignatureInput(
                        requestId = packet.requestId,
                        targetId = packet.senderId,
                        senderId = unlocked.entity.id,
                        versionCode = verCode,
                        versionName = verName,
                        sizeBytes = size,
                        apkSha256 = sha,
                        token = token,
                        port = port,
                        error = err
                    )
                    val sig = IdentityCrypto.toBase64(E2eeCrypto.signBytes(unlocked.privateKey, sigInput))
                    val offer = P2pPacket.AppUpdateOffer(
                        requestId = packet.requestId,
                        targetId = packet.senderId,
                        senderId = unlocked.entity.id,
                        senderPublicKeyHex = unlocked.entity.publicKeyHex,
                        versionCode = verCode,
                        versionName = verName,
                        sizeBytes = size,
                        apkSha256 = sha,
                        token = token,
                        port = port,
                        error = err,
                        signatureBase64 = sig
                    )
                    transportService.sendMessageToPeer(remoteIp, offer.toJsonLine())
                }
            }

            is P2pPacket.AppUpdateOffer -> {
                if (isFromRelay || packet.requestId.isBlank()) return
                if (!packet.targetId.equals(myId, ignoreCase = true)) return
                val pending = pendingUpdateRequest ?: return
                if (packet.requestId != pending.requestId || !packet.senderId.equals(pending.peerId, ignoreCase = true)) return
                if (!packet.senderPublicKeyHex.equals(pending.peerPublicKeyHex, ignoreCase = true)) return
                if (repository.isKeyPinnedAndMismatched(packet.senderId, packet.senderPublicKeyHex)) return

                val senderPub = IdentityCrypto.loadPublicKey(packet.senderPublicKeyHex) ?: return
                val sigBytes = try {
                    IdentityCrypto.fromBase64(packet.signatureBase64)
                } catch (_: Exception) {
                    return
                }
                val sigInput = P2pPacket.appUpdateOfferSignatureInput(
                    requestId = packet.requestId,
                    targetId = packet.targetId,
                    senderId = packet.senderId,
                    versionCode = packet.versionCode,
                    versionName = packet.versionName,
                    sizeBytes = packet.sizeBytes,
                    apkSha256 = packet.apkSha256,
                    token = packet.token,
                    port = packet.port,
                    error = packet.error
                )
                if (!E2eeCrypto.verifyBytes(senderPub, sigInput, sigBytes)) return

                pendingUpdateRequest = null
                updateRequestTimeoutJob?.cancel()

                if (packet.error.isNotBlank()) {
                    _peerUpdateState.value = PeerUpdateUiState.Failed(packet.error, retryPeer = null)
                    return
                }

                val myVersion = ApkTransferService.getCurrentVersionCode(appContext)
                if (packet.versionCode <= myVersion ||
                    packet.port != ApkTransferService.PORT ||
                    !ApkTransferService.isValidSha256Hex(packet.apkSha256) ||
                    !ApkTransferService.isValidTokenHex(packet.token) ||
                    packet.sizeBytes !in ApkTransferService.MIN_APK_BYTES..ApkTransferService.MAX_APK_BYTES
                ) {
                    _peerUpdateState.value = PeerUpdateUiState.Failed(
                        "Update offer failed validation.",
                        retryPeer = pending.available
                    )
                    return
                }

                val displayVersion = packet.versionName.ifBlank { pending.available.versionName }
                updateDownloadJob?.cancel()
                updateDownloadJob = viewModelScope.launch {
                    _peerUpdateState.value = PeerUpdateUiState.Downloading(
                        peerName = pending.peerName,
                        versionName = displayVersion,
                        progress = 0f,
                        bytesRead = 0L,
                        totalBytes = packet.sizeBytes
                    )
                    val result = apkTransferService.downloadAndVerifyApk(
                        peerIp = pending.peerIp,
                        token = packet.token,
                        expectedSizeBytes = packet.sizeBytes,
                        expectedSha256Hex = packet.apkSha256,
                        onProgress = { read, total ->
                            if (read >= total) {
                                _peerUpdateState.value = PeerUpdateUiState.Verifying
                            } else {
                                _peerUpdateState.value = PeerUpdateUiState.Downloading(
                                    peerName = pending.peerName,
                                    versionName = displayVersion,
                                    progress = (read.toFloat() / total.toFloat()).coerceIn(0f, 1f),
                                    bytesRead = read,
                                    totalBytes = total
                                )
                            }
                        }
                    )
                    result.onSuccess { (apkFile, versionPair) ->
                        _peerUpdateState.value = PeerUpdateUiState.ReadyToInstall(
                            versionCode = versionPair.first,
                            versionName = versionPair.second,
                            apkPath = apkFile.absolutePath
                        )
                    }.onFailure { err ->
                        if (err is kotlinx.coroutines.CancellationException) return@onFailure
                        _peerUpdateState.value = PeerUpdateUiState.Failed(
                            message = err.message ?: "Could not verify update.",
                            retryPeer = pending.available
                        )
                    }
                }
            }
        }
    }

    private fun evaluatePeerUpdateOffer(
        peerId: String,
        peerName: String,
        peerIp: String,
        peerVersionCode: Long,
        peerVersionName: String,
        canShareApk: Boolean
    ) {
        if (!canShareApk || peerIp.isBlank() || peerVersionCode <= 0L) return
        val myVersion = ApkTransferService.getCurrentVersionCode(appContext)
        if (peerVersionCode <= myVersion || peerVersionCode == dismissedUpdateVersionCode) return

        val current = _peerUpdateState.value
        val shouldReplace = when (current) {
            PeerUpdateUiState.None -> true
            is PeerUpdateUiState.Available -> peerVersionCode > current.versionCode
            is PeerUpdateUiState.ReadyToInstall -> peerVersionCode > current.versionCode
            else -> false
        }
        if (shouldReplace) {
            _peerUpdateState.value = PeerUpdateUiState.Available(
                peerId = peerId,
                peerName = peerName,
                versionCode = peerVersionCode,
                versionName = peerVersionName.ifBlank { peerVersionCode.toString() }
            )
        }
    }

    fun requestPeerUpdate(available: PeerUpdateUiState.Available) {
        val peer = peerTable[available.peerId]
        if (peer == null || !peer.isDirectLink || peer.ipAddress.isBlank()) {
            _peerUpdateState.value = PeerUpdateUiState.Failed(
                "${available.peerName} is no longer connected directly. Reconnect on Radar and try again.",
                retryPeer = null
            )
            return
        }
        viewModelScope.launch {
            val myId = repository.getIdentitySync()?.id.orEmpty()
            if (myId.isBlank()) return@launch
            val reqId = UUID.randomUUID().toString()
            pendingUpdateRequest = PendingUpdateRequest(
                requestId = reqId,
                peerId = peer.identityId,
                peerName = peer.displayName,
                peerPublicKeyHex = peer.publicKeyHex,
                peerIp = peer.ipAddress,
                available = available
            )
            _peerUpdateState.value = PeerUpdateUiState.Requesting(peer.displayName, available.versionName)

            val req = P2pPacket.AppUpdateRequest(
                requestId = reqId,
                targetId = peer.identityId,
                senderId = myId
            )
            val sent = transportService.sendMessageToPeer(peer.ipAddress, req.toJsonLine())
            if (!sent) {
                pendingUpdateRequest = null
                _peerUpdateState.value = PeerUpdateUiState.Failed(
                    "Could not reach ${peer.displayName}. Stay close on Radar and try again.",
                    retryPeer = available
                )
                return@launch
            }

            updateRequestTimeoutJob?.cancel()
            updateRequestTimeoutJob = viewModelScope.launch {
                delay(15_000L)
                if (pendingUpdateRequest?.requestId == reqId) {
                    pendingUpdateRequest = null
                    _peerUpdateState.value = PeerUpdateUiState.Failed(
                        "${peer.displayName}'s phone did not respond in time. Try again while both phones are active.",
                        retryPeer = available
                    )
                }
            }
        }
    }

    fun cancelPeerUpdate() {
        updateRequestTimeoutJob?.cancel()
        updateDownloadJob?.cancel()
        val prev = pendingUpdateRequest?.available
        pendingUpdateRequest = null
        _peerUpdateState.value = prev ?: PeerUpdateUiState.None
    }

    fun dismissPeerUpdate() {
        val current = _peerUpdateState.value
        if (current is PeerUpdateUiState.Available) {
            dismissedUpdateVersionCode = current.versionCode
        }
        if (current is PeerUpdateUiState.ReadyToInstall) {
            dismissedUpdateVersionCode = current.versionCode
        }
        _peerUpdateState.value = PeerUpdateUiState.None
    }

    private fun cancelInFlightUpdateOnDisconnect() {
        updateRequestTimeoutJob?.cancel()
        updateDownloadJob?.cancel()
        pendingUpdateRequest = null
        if (_peerUpdateState.value !is PeerUpdateUiState.ReadyToInstall) {
            _peerUpdateState.value = PeerUpdateUiState.None
        }
    }

    private suspend fun sendFamilySync() {
        val unlocked = repository.getUnlockedIdentitySync() ?: return
        val group = repository.getFamilyGroupSync() ?: return
        val groupKey = repository.getUnlockedGroupKeySync() ?: return
        val syncId = UUID.randomUUID().toString()
        val payload = JSONObject().apply {
            put("familyName", group.familyName)
            put("adminName", group.adminName)
            put("announcement", group.announcement)
            put("inviteCode", group.inviteCode)
            put("membersJson", group.membersJson)
            put("updatedAt", group.updatedAt)
        }.toString()
        val env = E2eeCrypto.encryptForGroup(
            plaintext = payload,
            groupKeyBase64 = groupKey,
            senderPrivateKey = unlocked.privateKey,
            contextAad = "FAMILY_SYNC:${group.id}:$syncId:${unlocked.entity.id}"
        )
        val packet = P2pPacket.FamilySync(syncId, group.id, unlocked.entity.id, unlocked.entity.publicKeyHex, env)
        broadcastToDirectPeers(packet.toJsonLine())
    }

    private suspend fun sendRecentChatCatchUp(targetIp: String) {
        val unlocked = repository.getUnlockedIdentitySync() ?: return
        val group = repository.getFamilyGroupSync() ?: return
        val groupKey = repository.getUnlockedGroupKeySync() ?: return
        val recent = repository.getRecentFamilyChatMessages(limit = 30)
        for (msg in recent) {
            if (!msg.isFromMe) continue
            val inner = JSONObject().apply {
                put("senderName", msg.senderName)
                put("text", msg.messageText)
            }.toString()
            val env = E2eeCrypto.encryptForGroup(
                plaintext = inner,
                groupKeyBase64 = groupKey,
                senderPrivateKey = unlocked.privateKey,
                contextAad = "FAMILY_CHAT:${group.id}:${msg.id}:${unlocked.entity.id}"
            )
            val pkt = P2pPacket.FamilyChat(
                messageId = msg.id,
                familyId = group.id,
                senderId = unlocked.entity.id,
                senderPublicKeyHex = unlocked.entity.publicKeyHex,
                timestamp = msg.timestamp,
                envelope = env
            )
            val sent = transportService.sendMessageToPeer(targetIp, pkt.toJsonLine())
            if (sent && msg.deliveryStatus == FamilyChatMessageEntity.DELIVERY_SAVED_LOCAL) {
                repository.updateFamilyChatDeliveryStatus(msg.id, FamilyChatMessageEntity.DELIVERY_SENT)
            }
        }
    }

    private suspend fun flushPendingDirectAndRelay(targetIp: String) {
        val unlocked = repository.getUnlockedIdentitySync() ?: return

        val outbox = repository.getAllOfflineMessagesSync().filter {
            !it.isIncoming && (it.status.startsWith("Saved") || it.status.startsWith("Waiting"))
        }
        for (msg in outbox) {
            val resolved = resolveRecipientKey(msg.recipientId, msg.recipientName) ?: continue
            val (targetId, targetPkHex) = resolved
            val targetPub = IdentityCrypto.loadPublicKey(targetPkHex) ?: continue
            val inner = JSONObject().apply {
                put("senderName", unlocked.entity.displayName)
                put("text", msg.messageText)
            }.toString()
            val box = E2eeCrypto.encryptForPeer(
                plaintext = inner,
                senderPrivateKey = unlocked.privateKey,
                senderPublicKeyHex = unlocked.entity.publicKeyHex,
                recipientPublicKey = targetPub,
                recipientPublicKeyHex = targetPkHex,
                contextAad = "DIRECT_MSG:${msg.id}:${unlocked.entity.id}:$targetId"
            )
            val destHash = IdentityCrypto.hashMessage("id:${targetId.uppercase()}").take(16)
            val pkt = P2pPacket.DirectMessage(
                messageId = msg.id,
                targetId = targetId,
                destinationHash = destHash,
                senderId = unlocked.entity.id,
                senderPublicKeyHex = unlocked.entity.publicKeyHex,
                timestamp = msg.timestamp,
                box = box
            )
            if (transportService.sendMessageToPeer(targetIp, pkt.toJsonLine())) {
                repository.updateOfflineMessageStatus(msg.id, "Sent encrypted (awaiting receipt)", true)
            }
        }

        if (relayEnabled.value) {
            val activePackets = repository.getActiveRelayPacketsSync()
            for (pkt in activePackets) {
                val forward = P2pPacket.RelayForward(
                    packetId = pkt.packetId,
                    destinationHash = pkt.destinationHash,
                    payloadJson = pkt.payload,
                    ttlHops = pkt.ttlHops
                )
                if (transportService.sendMessageToPeer(targetIp, forward.toJsonLine())) {
                    val remaining = (pkt.ttlHops - 1).coerceAtLeast(0)
                    repository.updateRelayPacket(
                        pkt.packetId,
                        remaining,
                        if (remaining > 0) "Forwarded encrypted to nearby phone" else "Forwarded (hop limit reached)"
                    )
                }
            }
        }
    }

    private fun groupKeyProof(familyId: String, groupKeyBase64: String): String =
        IdentityCrypto.hashMessage("nosignal-fam-proof-v1:$familyId:${groupKeyBase64.trim()}").take(32)

    private suspend fun markPeerAsSameFamily(
        identityId: String,
        displayName: String,
        publicKeyHex: String,
        remoteIp: String
    ): Boolean {
        val myFamHash = myFamilyIdHash()
        val existing = peerTable[identityId]
        val changed = existing == null || !existing.isSameFamily
        if (existing != null) {
            peerTable[identityId] = existing.copy(
                displayName = displayName.ifBlank { existing.displayName },
                isSameFamily = true,
                familyIdHash = myFamHash.ifBlank { existing.familyIdHash },
                ipAddress = if (remoteIp.isNotBlank() && existing.isDirectLink) remoteIp else existing.ipAddress,
                missedPings = 0,
                lastSeenMs = System.currentTimeMillis()
            )
            publishPeers()
        } else if (remoteIp.isNotBlank() && IdentityCrypto.isValidPublicKeyHex(publicKeyHex)) {
            peerTable[identityId] = ConnectedPeerProfile(
                identityId = identityId,
                displayName = displayName.ifBlank { "Family Member" },
                publicKeyHex = publicKeyHex,
                ipAddress = remoteIp,
                isDirectLink = true,
                isSameFamily = true,
                familyIdHash = myFamHash
            )
            publishPeers()
        }
        return changed
    }

    private suspend fun unpackRelayedPacketsForCurrentFamily() {
        val myFamHash = myFamilyIdHash()
        if (myFamHash.isBlank()) return
        val active = repository.getActiveRelayPacketsSync()
        for (pkt in active) {
            if (pkt.destinationHash == myFamHash) {
                handleIncomingPacket(pkt.payload, remoteIp = "", isFromRelay = true)
                repository.deleteRelayPacket(pkt.packetId)
            }
        }
    }

    private suspend fun syncPendingWithAllPeers() {
        for (ip in directPeerIps()) {
            sendRecentChatCatchUp(ip)
            flushPendingDirectAndRelay(ip)
        }
    }

    private suspend fun resolveRecipientKey(recipientIdHint: String, recipientNameOrCode: String): Pair<String, String>? {
        val hint = recipientIdHint.trim()
        val query = recipientNameOrCode.trim()
        peerTable.values.firstOrNull { p ->
            (hint.isNotEmpty() && p.identityId.equals(hint, ignoreCase = true)) ||
                p.identityId.equals(query, ignoreCase = true) ||
                p.displayName.equals(query, ignoreCase = true)
        }?.let { return it.identityId to it.publicKeyHex }

        return repository.findKnownPublicKey(
            identityId = hint.ifEmpty { query },
            displayName = query
        )
    }

    // --- Wi-Fi Direct controls ---

    fun onPermissionStatusChanged(granted: Boolean) {
        if (granted) {
            wifiDirectManager.refreshConnectionAndPeers()
            syncBackgroundService()
        }
    }

    fun hostGroup() = wifiDirectManager.createGroup()
    fun startPeerScan() = wifiDirectManager.discoverPeers()
    fun stopPeerScan() = wifiDirectManager.stopDiscovery()
    fun connectToPeer(device: WifiP2pDevice) = wifiDirectManager.connectToPeer(device)
    fun disconnectPeer() = wifiDirectManager.disconnect()

    // --- Identity & Recovery ---

    fun createIdentity(displayName: String, bio: String) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                repository.createOrUpdateIdentity(displayName, bio)
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun restoreFromRecoveryPhrase(displayName: String, bio: String, phrase: String, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val result = repository.restoreIdentityFromPhrase(displayName, bio, phrase)
                result.onSuccess {
                    _uiMessages.tryEmit("Profile and encryption keys restored for ${it.displayName}.")
                    onDone(true)
                }.onFailure {
                    _uiMessages.tryEmit(it.message ?: "Could not restore recovery phrase.")
                    onDone(false)
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    // --- Family ---

    fun saveFamilyGroup(familyName: String, adminName: String, announcement: String) {
        viewModelScope.launch {
            repository.saveFamilyGroup(familyName, adminName, announcement)
            sendFamilySync()
            _uiMessages.tryEmit("Family circle updated.")
        }
    }

    fun addFamilyMember(name: String, role: String = "", identityId: String = "", publicKeyHex: String = "") {
        viewModelScope.launch {
            val added = repository.addOrUpdateFamilyMember(
                name = name,
                role = role,
                identityId = identityId,
                publicKeyHex = publicKeyHex,
                status = MemberStatus.SAVED_LOCAL
            )
            if (added) {
                _uiMessages.tryEmit("${name.trim()} added to your family list.")
            }
        }
    }

    fun markMemberVerified(memberId: String, verified: Boolean) {
        viewModelScope.launch {
            repository.markMemberVerified(memberId, verified)
            _uiMessages.tryEmit(if (verified) "Marked as verified in person." else "Verification cleared.")
        }
    }

    fun removeFamilyMember(memberId: String) {
        viewModelScope.launch {
            repository.removeFamilyMember(memberId)
            _uiMessages.tryEmit("Family member removed on this phone.")
        }
    }

    fun joinFamilyByCode(familyName: String, inviteCode: String) {
        viewModelScope.launch {
            repository.joinFamilyByCode(familyName, inviteCode)
            _uiMessages.tryEmit("Saved family code. Connect on Radar and accept an invite to unlock encryption.")
        }
    }

    fun sendInviteToPeer(peerIdentityId: String, fallbackName: String = "") {
        viewModelScope.launch {
            val unlocked = repository.getUnlockedIdentitySync()
            if (unlocked == null) {
                _uiMessages.tryEmit("Create your profile first.")
                return@launch
            }
            val group = repository.ensureFamilyGroup()
            val groupKey = repository.getUnlockedGroupKeySync()
            if (groupKey.isNullOrBlank()) {
                _uiMessages.tryEmit("You don't have this family's encryption key yet. Ask an existing member to invite you first.")
                return@launch
            }
            val targetPeer = peerTable[peerIdentityId] ?: peerTable.values.firstOrNull()
            if (targetPeer == null) {
                _uiMessages.tryEmit("No phone with No Signal open is ready yet. Make sure both phones are connected on Radar.")
                return@launch
            }
            val targetPub = IdentityCrypto.loadPublicKey(targetPeer.publicKeyHex)
            if (targetPub == null) {
                _uiMessages.tryEmit("Waiting for ${targetPeer.displayName}'s encryption key.")
                return@launch
            }

            val inviteId = UUID.randomUUID().toString()
            val inner = JSONObject().apply {
                put("familyId", group.id)
                put("familyName", group.familyName)
                put("inviteCode", group.inviteCode)
                put("groupKeyBase64", groupKey)
                put("announcement", group.announcement)
                put("membersJson", group.membersJson)
            }.toString()

            val box = E2eeCrypto.encryptForPeer(
                plaintext = inner,
                senderPrivateKey = unlocked.privateKey,
                senderPublicKeyHex = unlocked.entity.publicKeyHex,
                recipientPublicKey = targetPub,
                recipientPublicKeyHex = targetPeer.publicKeyHex,
                contextAad = "FAMILY_INVITE:$inviteId:${unlocked.entity.id}:${targetPeer.identityId}"
            )
            val packet = P2pPacket.FamilyInvite(
                inviteId = inviteId,
                targetId = targetPeer.identityId,
                senderId = unlocked.entity.id,
                senderName = unlocked.entity.displayName,
                senderPublicKeyHex = unlocked.entity.publicKeyHex,
                box = box
            )
            val sent = routePacketToTarget(targetPeer.identityId, packet.toJsonLine())
            val label = targetPeer.displayName.ifBlank { fallbackName.ifBlank { "Nearby phone" } }
            if (sent) {
                repository.addOrUpdateFamilyMember(
                    name = label,
                    identityId = targetPeer.identityId,
                    publicKeyHex = targetPeer.publicKeyHex,
                    status = MemberStatus.INVITE_SENT
                )
                _uiMessages.tryEmit("Encrypted invite sent to $label. Waiting for them to accept.")
            } else {
                _uiMessages.tryEmit("Could not reach $label right now. Check the connection on Radar.")
            }
        }
    }

    fun acceptPendingInvite(invite: PendingFamilyInviteEntity) {
        viewModelScope.launch {
            repository.acceptPendingInvite(invite)
            clearSeenPackets()
            unpackRelayedPacketsForCurrentFamily()
            val unlocked = repository.getUnlockedIdentitySync()
            val groupKey = repository.getUnlockedGroupKeySync().orEmpty()
            val senderPub = IdentityCrypto.loadPublicKey(invite.senderPublicKeyHex)
            markPeerAsSameFamily(invite.senderIdentityId, invite.senderName, invite.senderPublicKeyHex, invite.senderDeviceAddress)

            if (unlocked != null && senderPub != null) {
                val inner = JSONObject().apply {
                    put("familyId", invite.familyId)
                    put("senderRole", unlocked.entity.bio)
                    if (groupKey.isNotBlank()) {
                        put("groupKeyProof", groupKeyProof(invite.familyId, groupKey))
                    }
                }.toString()
                val box = E2eeCrypto.encryptForPeer(
                    plaintext = inner,
                    senderPrivateKey = unlocked.privateKey,
                    senderPublicKeyHex = unlocked.entity.publicKeyHex,
                    recipientPublicKey = senderPub,
                    recipientPublicKeyHex = invite.senderPublicKeyHex,
                    contextAad = "FAMILY_ACCEPT:${invite.id}:${unlocked.entity.id}:${invite.senderIdentityId}"
                )
                val accept = P2pPacket.FamilyAccept(
                    inviteId = invite.id,
                    targetId = invite.senderIdentityId,
                    senderId = unlocked.entity.id,
                    senderName = unlocked.entity.displayName,
                    senderPublicKeyHex = unlocked.entity.publicKeyHex,
                    box = box
                ).toJsonLine()
                var sent = routePacketToTarget(invite.senderIdentityId, accept) ||
                    (invite.senderDeviceAddress.isNotBlank() && transportService.sendMessageToPeer(invite.senderDeviceAddress, accept))
                if (!sent) {
                    delay(600)
                    sent = routePacketToTarget(invite.senderIdentityId, accept) ||
                        (invite.senderDeviceAddress.isNotBlank() && transportService.sendMessageToPeer(invite.senderDeviceAddress, accept))
                }
                // Re-announce updated familyIdHash and sync roster/messages with connected peers
                val ips = directPeerIps()
                ips.forEach { ip -> sendHelloToIp(ip, requiresReply = true) }
                sendFamilySync()
                if (connectionState.value.isGroupOwner) {
                    broadcastPeerDirectory()
                }
            }
            if (directPeerIps().isNotEmpty()) {
                _uiMessages.tryEmit("Joined ${invite.familyName}! Syncing encrypted messages.")
            } else {
                _uiMessages.tryEmit("Joined ${invite.familyName}! Connect on Radar to send and receive messages live.")
            }
        }
    }

    fun declinePendingInvite(invite: PendingFamilyInviteEntity) {
        viewModelScope.launch {
            repository.deletePendingInvite(invite.id)
            val my = repository.getIdentitySync()
            if (my != null) {
                val decline = P2pPacket.FamilyDecline(invite.id, invite.senderIdentityId, my.id, my.displayName).toJsonLine()
                if (!routePacketToTarget(invite.senderIdentityId, decline) && invite.senderDeviceAddress.isNotBlank()) {
                    transportService.sendMessageToPeer(invite.senderDeviceAddress, decline)
                }
            }
            _uiMessages.tryEmit("Invite declined.")
        }
    }

    suspend fun buildFamilyInviteQrPayload(): String? {
        val unlocked = repository.getUnlockedIdentitySync() ?: return null
        val group = repository.ensureFamilyGroup()
        val groupKey = repository.getUnlockedGroupKeySync() ?: return null
        return QrPayload.FamilyInvite(
            familyId = group.id,
            familyName = group.familyName,
            inviteCode = group.inviteCode,
            groupKeyBase64 = groupKey,
            inviterId = unlocked.entity.id,
            inviterName = unlocked.entity.displayName,
            inviterPublicKeyHex = unlocked.entity.publicKeyHex
        ).encode()
    }

    fun handleScannedQr(raw: String, addToFamilyIfContact: Boolean = false) {
        viewModelScope.launch {
            when (val parsed = QrPayload.parse(raw)) {
                null -> _uiMessages.tryEmit("That QR code is not a valid No Signal code.")
                is QrPayload.Contact -> {
                    val myId = repository.getIdentitySync()?.id
                    if (parsed.identityId.equals(myId, ignoreCase = true)) {
                        _uiMessages.tryEmit("That is your own No Signal QR code.")
                        return@launch
                    }
                    repository.addEndorsement(
                        peerName = parsed.displayName,
                        peerIdentityId = parsed.identityId,
                        trustLevel = "Verified by QR in person",
                        peerPublicKeyHex = parsed.publicKeyHex
                    )
                    if (addToFamilyIfContact) {
                        repository.addOrUpdateFamilyMember(
                            name = parsed.displayName,
                            identityId = parsed.identityId,
                            publicKeyHex = parsed.publicKeyHex,
                            status = MemberStatus.SAVED_LOCAL,
                            verifiedInPerson = true
                        )
                    }
                    _uiMessages.tryEmit("Saved ${parsed.displayName}'s verified encryption key.")
                    syncPendingWithAllPeers()
                }
                is QrPayload.FamilyInvite -> {
                    _pendingQrInvite.value = parsed
                }
            }
        }
    }

    fun confirmQrFamilyInvite() {
        val invite = _pendingQrInvite.value ?: return
        _pendingQrInvite.value = null
        viewModelScope.launch {
            repository.acceptQrFamilyInvite(invite)
            clearSeenPackets()
            unpackRelayedPacketsForCurrentFamily()
            markPeerAsSameFamily(invite.inviterId, invite.inviterName, invite.inviterPublicKeyHex, remoteIp = "")

            val ips = directPeerIps()
            if (ips.isNotEmpty()) {
                val unlocked = repository.getUnlockedIdentitySync()
                val inviterPub = IdentityCrypto.loadPublicKey(invite.inviterPublicKeyHex)
                if (unlocked != null && inviterPub != null) {
                    val qrInviteId = "qr-${UUID.randomUUID()}"
                    val inner = JSONObject().apply {
                        put("familyId", invite.familyId)
                        put("senderRole", unlocked.entity.bio)
                        put("groupKeyProof", groupKeyProof(invite.familyId, invite.groupKeyBase64))
                    }.toString()
                    val box = E2eeCrypto.encryptForPeer(
                        plaintext = inner,
                        senderPrivateKey = unlocked.privateKey,
                        senderPublicKeyHex = unlocked.entity.publicKeyHex,
                        recipientPublicKey = inviterPub,
                        recipientPublicKeyHex = invite.inviterPublicKeyHex,
                        contextAad = "FAMILY_ACCEPT:$qrInviteId:${unlocked.entity.id}:${invite.inviterId}"
                    )
                    val acceptLine = P2pPacket.FamilyAccept(
                        inviteId = qrInviteId,
                        targetId = invite.inviterId,
                        senderId = unlocked.entity.id,
                        senderName = unlocked.entity.displayName,
                        senderPublicKeyHex = unlocked.entity.publicKeyHex,
                        box = box
                    ).toJsonLine()
                    if (!routePacketToTarget(invite.inviterId, acceptLine)) {
                        broadcastToDirectPeers(acceptLine)
                    }
                }
                ips.forEach { ip -> sendHelloToIp(ip, requiresReply = true) }
                sendFamilySync()
                syncPendingWithAllPeers()
                if (connectionState.value.isGroupOwner) {
                    broadcastPeerDirectory()
                }
                _uiMessages.tryEmit("Joined ${invite.familyName}! Syncing encrypted messages now.")
            } else {
                _uiMessages.tryEmit("Joined ${invite.familyName}! Open Radar next to connect over Wi-Fi Direct so messages deliver live.")
            }
        }
    }

    fun dismissQrFamilyInvite() {
        _pendingQrInvite.value = null
    }

    // --- Family chat ---

    fun sendFamilyChatMessage(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val unlocked = repository.getUnlockedIdentitySync() ?: return@launch
            val group = repository.ensureFamilyGroup()
            val groupKey = repository.getUnlockedGroupKeySync()
            val hasKey = !groupKey.isNullOrBlank()

            val saved = repository.insertFamilyChatMessage(
                senderId = unlocked.entity.id,
                senderName = unlocked.entity.displayName,
                messageText = clean,
                isFromMe = true,
                deliveryStatus = FamilyChatMessageEntity.DELIVERY_SAVED_LOCAL,
                isEncrypted = hasKey
            )

            if (!hasKey) {
                _uiMessages.tryEmit("Saved locally. Accept a family invite first so your phone has the group encryption key.")
                return@launch
            }

            val inner = JSONObject().apply {
                put("senderName", unlocked.entity.displayName)
                put("text", saved.messageText)
            }.toString()
            val env = E2eeCrypto.encryptForGroup(
                plaintext = inner,
                groupKeyBase64 = groupKey,
                senderPrivateKey = unlocked.privateKey,
                contextAad = "FAMILY_CHAT:${group.id}:${saved.id}:${unlocked.entity.id}"
            )
            val packet = P2pPacket.FamilyChat(
                messageId = saved.id,
                familyId = group.id,
                senderId = unlocked.entity.id,
                senderPublicKeyHex = unlocked.entity.publicKeyHex,
                timestamp = saved.timestamp,
                envelope = env
            )
            if (broadcastToDirectPeers(packet.toJsonLine())) {
                repository.updateFamilyChatDeliveryStatus(saved.id, FamilyChatMessageEntity.DELIVERY_SENT)
            }
        }
    }

    fun retryUnsentMessages() {
        viewModelScope.launch {
            val targets = directPeerIps()
            if (targets.isEmpty()) {
                _uiMessages.tryEmit("No nearby phone connected. Connect on Radar first.")
                return@launch
            }
            sendFamilySync()
            syncPendingWithAllPeers()
            _uiMessages.tryEmit("Checked and sent waiting encrypted messages.")
        }
    }

    // --- Emergency ---

    fun saveEmergencyInfo(
        contacts: String,
        medicalNotes: String,
        meetingPoint: String,
        instructions: String
    ) {
        viewModelScope.launch {
            repository.saveEmergencyInfo(contacts, medicalNotes, meetingPoint, instructions)
            _uiMessages.tryEmit("Emergency info saved on this phone.")
        }
    }

    // --- Direct messages ---

    fun sendMessage(recipient: String, text: String, recipientIdHint: String = "") {
        val cleanRecipient = recipient.trim()
        val cleanText = text.trim()
        if (cleanRecipient.isEmpty() || cleanText.isEmpty()) return
        viewModelScope.launch {
            val unlocked = repository.getUnlockedIdentitySync() ?: return@launch
            val resolved = resolveRecipientKey(recipientIdHint, cleanRecipient)
            if (resolved == null) {
                repository.queueOutgoingDirectMessage(
                    senderId = unlocked.entity.id,
                    senderName = unlocked.entity.displayName,
                    recipientId = recipientIdHint.trim(),
                    recipientName = cleanRecipient,
                    text = cleanText,
                    status = "Saved locally — scan their QR or connect once to exchange encryption keys",
                    isEncrypted = false
                )
                _uiMessages.tryEmit("Saved locally. Waiting for $cleanRecipient's encryption key (never sent unencrypted).")
                return@launch
            }

            val (targetId, targetPkHex) = resolved
            val targetPub = IdentityCrypto.loadPublicKey(targetPkHex) ?: return@launch
            val saved = repository.queueOutgoingDirectMessage(
                senderId = unlocked.entity.id,
                senderName = unlocked.entity.displayName,
                recipientId = targetId,
                recipientName = cleanRecipient,
                text = cleanText,
                status = "Saved encrypted — waiting for nearby phone",
                isEncrypted = true
            )
            val inner = JSONObject().apply {
                put("senderName", unlocked.entity.displayName)
                put("text", cleanText)
            }.toString()
            val box = E2eeCrypto.encryptForPeer(
                plaintext = inner,
                senderPrivateKey = unlocked.privateKey,
                senderPublicKeyHex = unlocked.entity.publicKeyHex,
                recipientPublicKey = targetPub,
                recipientPublicKeyHex = targetPkHex,
                contextAad = "DIRECT_MSG:${saved.id}:${unlocked.entity.id}:$targetId"
            )
            val destHash = IdentityCrypto.hashMessage("id:${targetId.uppercase()}").take(16)
            val pkt = P2pPacket.DirectMessage(
                messageId = saved.id,
                targetId = targetId,
                destinationHash = destHash,
                senderId = unlocked.entity.id,
                senderPublicKeyHex = unlocked.entity.publicKeyHex,
                timestamp = saved.timestamp,
                box = box
            )
            val line = pkt.toJsonLine()
            val sentDirect = routePacketToTarget(targetId, line)
            val sentAny = sentDirect || broadcastToDirectPeers(line)
            if (sentAny) {
                repository.updateOfflineMessageStatus(saved.id, "Sent encrypted (awaiting receipt)", true)
            }
        }
    }

    fun deleteMessage(id: String) {
        viewModelScope.launch { repository.deleteMessage(id) }
    }

    // --- Relay ---

    fun setRelayEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setRelayEnabled(enabled) }
    }

    fun deleteRelayPacket(packetId: String) {
        viewModelScope.launch { repository.deleteRelayPacket(packetId) }
    }

    // --- Trust ---

    fun addEndorsement(
        peerName: String,
        peerIdentityId: String,
        trustLevel: String,
        peerPublicKeyHex: String = ""
    ) {
        viewModelScope.launch {
            repository.addEndorsement(peerName, peerIdentityId, trustLevel, peerPublicKeyHex)
            _uiMessages.tryEmit("${peerName.trim()} added to trusted people.")
        }
    }

    fun deleteEndorsement(id: String) {
        viewModelScope.launch { repository.deleteEndorsement(id) }
    }

    // --- Backups ---

    fun performEncryptedBackup() {
        viewModelScope.launch {
            try {
                val status = repository.createEncryptedLocalBackup()
                _uiMessages.tryEmit(status)
            } catch (e: Exception) {
                _uiMessages.tryEmit("Backup failed: ${e.message ?: "unknown error"}")
            }
        }
    }

    fun exportBackupToUri(uri: Uri, password: String) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val result = repository.exportPasswordProtectedBackup(password)
                result.onSuccess { encryptedText ->
                    val written = withContext(Dispatchers.IO) {
                        try {
                            appContext.contentResolver.openOutputStream(uri)?.use { out ->
                                out.write(encryptedText.toByteArray(Charsets.UTF_8))
                                out.flush()
                            } ?: error("Could not open file for writing.")
                            true
                        } catch (e: Exception) {
                            _uiMessages.tryEmit("Could not save file: ${e.message ?: "error"}")
                            false
                        }
                    }
                    if (written) {
                        _uiMessages.tryEmit("Encrypted backup exported. Keep your password safe!")
                    }
                }.onFailure {
                    _uiMessages.tryEmit(it.message ?: "Could not create backup.")
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun importBackupFromUri(uri: Uri, password: String, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val contents = withContext(Dispatchers.IO) {
                    try {
                        appContext.contentResolver.openInputStream(uri)?.use { input ->
                            val buffer = ByteArrayOutputStream()
                            val chunk = ByteArray(8192)
                            var total = 0
                            while (true) {
                                val read = input.read(chunk)
                                if (read == -1) break
                                total += read
                                if (total > 10 * 1024 * 1024) error("Backup file is too large.")
                                buffer.write(chunk, 0, read)
                            }
                            buffer.toString(Charsets.UTF_8.name())
                        }
                    } catch (e: Exception) {
                        _uiMessages.tryEmit("Could not read file: ${e.message ?: "error"}")
                        null
                    }
                }
                if (contents == null) {
                    onDone(false)
                    return@launch
                }
                val result = repository.importPasswordProtectedBackup(contents, password)
                result.onSuccess { msg ->
                    _uiMessages.tryEmit(msg)
                    directPeerIps().forEach { ip -> sendHelloToIp(ip, requiresReply = true) }
                    onDone(true)
                }.onFailure {
                    _uiMessages.tryEmit(it.message ?: "Restore failed.")
                    onDone(false)
                }
            } finally {
                _isBusy.value = false
            }
        }
    }
}
