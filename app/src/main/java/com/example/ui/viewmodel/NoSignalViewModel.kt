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
import com.example.data.transport.P2pConnectionState
import com.example.data.transport.P2pPacket
import com.example.data.transport.PeerSummary
import com.example.data.transport.WifiDirectManager
import com.example.data.transport.WifiDirectTransportService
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

data class ConnectedPeerProfile(
    val identityId: String,
    val displayName: String,
    val publicKeyHex: String,
    val ipAddress: String = "",
    val isDirectLink: Boolean = true,
    val isSameFamily: Boolean = false,
    val lastSeenMs: Long = System.currentTimeMillis()
)

class NoSignalViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val repository = NoSignalRepository(application)
    private val transportService = WifiDirectTransportService()
    private val wifiDirectManager = WifiDirectManager(application)

    private val peerTable = ConcurrentHashMap<String, ConnectedPeerProfile>()
    private val seenPacketIds = LinkedHashSet<String>()
    private val seenLock = Any()

    private var helloJob: Job? = null
    private var keepaliveJob: Job? = null

    private val _connectedPeers = MutableStateFlow<List<ConnectedPeerProfile>>(emptyList())
    val connectedPeers: StateFlow<List<ConnectedPeerProfile>> = _connectedPeers.asStateFlow()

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

        wifiDirectManager.registerReceiver()

        // Start concurrent local TCP listener for encrypted Wi-Fi Direct packets
        viewModelScope.launch {
            transportService.startServer { rawLine, remoteIp ->
                viewModelScope.launch {
                    handleIncomingPacket(rawLine, remoteIp, isFromRelay = false)
                }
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
                }
        }
    }

    override fun onCleared() {
        super.onCleared()
        helloJob?.cancel()
        keepaliveJob?.cancel()
        wifiDirectManager.unregisterReceiver()
        transportService.stopServer()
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
            requiresReply = requiresReply
        )
    }

    private suspend fun sendHelloWithRetry(targetIp: String) {
        delay(400) // Allow Android DHCP/p2p0 address assignment to settle
        repeat(5) { attempt ->
            val sent = sendHelloToIp(targetIp, requiresReply = true)
            if (sent) {
                syncPendingWithAllPeers()
                return
            }
            if (attempt < 4) delay(1500)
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
                    if (!ok) {
                        peerTable.remove(peer.identityId)
                        removedAny = true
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
                        transportService.sendMessageToPeer(ownerIp, pingLine)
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
                        familyIdHash = if (p.isSameFamily) myFamHash else ""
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
                }
            }

            is P2pPacket.Pong -> {
                peerTable[packet.senderId]?.let { existing ->
                    peerTable[packet.senderId] = existing.copy(lastSeenMs = System.currentTimeMillis())
                }
            }

            is P2pPacket.Hello -> {
                if (isFromRelay || packet.senderId == myId) return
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
                val wasKnown = peerTable.containsKey(packet.senderId)

                peerTable[packet.senderId] = ConnectedPeerProfile(
                    identityId = packet.senderId,
                    displayName = peerName,
                    publicKeyHex = packet.publicKeyHex,
                    ipAddress = remoteIp,
                    isDirectLink = true,
                    isSameFamily = sameFamily,
                    lastSeenMs = System.currentTimeMillis()
                )
                publishPeers()

                if (unlocked != null && remoteIp.isNotBlank() && packet.requiresReply) {
                    sendHelloToIp(remoteIp, requiresReply = false)
                }
                if (isHub) {
                    broadcastPeerDirectory()
                }
                if (!wasKnown || packet.requiresReply) {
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

                for (summary in packet.peers) {
                    if (summary.identityId == myId) continue
                    if (!IdentityCrypto.isValidPublicKeyHex(summary.publicKeyHex)) continue
                    if (repository.isKeyPinnedAndMismatched(summary.identityId, summary.publicKeyHex)) continue
                    activeIds.add(summary.identityId)
                    val isHost = summary.identityId == packet.senderId
                    val existing = peerTable[summary.identityId]
                    peerTable[summary.identityId] = ConnectedPeerProfile(
                        identityId = summary.identityId,
                        displayName = summary.displayName.ifBlank { existing?.displayName ?: "Nearby phone" },
                        publicKeyHex = summary.publicKeyHex,
                        ipAddress = if (isHost) ownerIp else "",
                        isDirectLink = isHost,
                        isSameFamily = myFamHash.isNotBlank() && myFamHash == summary.familyIdHash,
                        lastSeenMs = System.currentTimeMillis()
                    )
                }
                // Remove peers that left the host's group
                peerTable.keys.removeAll { it !in activeIds }
                publishPeers()
                if (ownerIp.isNotBlank()) {
                    flushPendingDirectAndRelay(ownerIp)
                }
            }

            is P2pPacket.FamilyInvite -> {
                if (packet.inviteId.isBlank() || !markPacketSeen("inv:${packet.inviteId}")) return
                if (packet.targetId != myId) {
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

                repository.savePendingInvite(
                    PendingFamilyInviteEntity(
                        id = packet.inviteId,
                        familyId = obj.optString("familyId").trim(),
                        familyName = obj.optString("familyName").trim().ifBlank { "Family Circle" },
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
                _uiMessages.tryEmit("${packet.senderName} sent an encrypted family invite. Open Family to reply.")
            }

            is P2pPacket.FamilyAccept -> {
                if (packet.inviteId.isBlank() || !markPacketSeen("acc:${packet.inviteId}")) return
                if (packet.targetId != myId) {
                    if (isHub && !isFromRelay) routePacketToTarget(packet.targetId, rawLine, excludeIp = remoteIp)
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
                repository.addOrUpdateFamilyMember(
                    name = packet.senderName.ifBlank { "Family Member" },
                    role = obj.optString("senderRole").trim(),
                    identityId = packet.senderId,
                    publicKeyHex = packet.senderPublicKeyHex,
                    status = MemberStatus.PAIRED
                )
                peerTable[packet.senderId]?.let { existing ->
                    peerTable[packet.senderId] = existing.copy(isSameFamily = true)
                    publishPeers()
                }
                sendFamilySync()
                if (remoteIp.isNotBlank()) {
                    sendRecentChatCatchUp(remoteIp)
                }
                _uiMessages.tryEmit("${packet.senderName} joined your encrypted family circle!")
            }

            is P2pPacket.FamilyDecline -> {
                if (packet.inviteId.isBlank() || !markPacketSeen("dec:${packet.inviteId}")) return
                if (packet.targetId != myId) {
                    if (isHub && !isFromRelay) routePacketToTarget(packet.targetId, rawLine, excludeIp = remoteIp)
                    return
                }
                _uiMessages.tryEmit("${packet.senderName} declined the family invite.")
            }

            is P2pPacket.FamilySync -> {
                if (packet.syncId.isBlank() || !markPacketSeen("sync:${packet.syncId}")) return
                if (isHub && !isFromRelay) {
                    broadcastToDirectPeers(rawLine, excludeIp = remoteIp)
                }
                val group = repository.getFamilyGroupSync() ?: return
                if (group.id != packet.familyId) return
                val groupKey = repository.getUnlockedGroupKeySync() ?: return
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
                repository.mergeSyncedFamily(
                    familyId = packet.familyId,
                    familyName = obj.optString("familyName"),
                    adminName = obj.optString("adminName"),
                    announcement = obj.optString("announcement"),
                    inviteCode = obj.optString("inviteCode"),
                    incomingMembersJson = obj.optString("membersJson", "[]"),
                    incomingUpdatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                )
            }

            is P2pPacket.FamilyChat -> {
                if (packet.messageId.isBlank() || !markPacketSeen("fchat:${packet.messageId}")) return
                // Group owner forwards encrypted group messages to all other connected phones
                if (isHub && !isFromRelay) {
                    broadcastToDirectPeers(rawLine, excludeIp = remoteIp)
                }
                val group = repository.getFamilyGroupSync()
                val groupKey = repository.getUnlockedGroupKeySync()
                if (group != null && group.id == packet.familyId && groupKey != null && packet.senderId != myId) {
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
                        repository.insertIncomingFamilyChatIfNew(
                            id = packet.messageId,
                            senderId = packet.senderId,
                            senderName = senderName,
                            messageText = text,
                            timestamp = packet.timestamp,
                            isEncrypted = true
                        )
                        if (myId.isNotBlank() && !isFromRelay) {
                            val ack = P2pPacket.ChatAck(packet.messageId, packet.senderId, myId).toJsonLine()
                            if (!routePacketToTarget(packet.senderId, ack) && remoteIp.isNotBlank()) {
                                transportService.sendMessageToPeer(remoteIp, ack)
                            }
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
            val unlocked = repository.getUnlockedIdentitySync()
            val senderPub = IdentityCrypto.loadPublicKey(invite.senderPublicKeyHex)
            if (unlocked != null && senderPub != null) {
                val inner = JSONObject().apply {
                    put("familyId", invite.familyId)
                    put("senderRole", unlocked.entity.bio)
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
                if (!routePacketToTarget(invite.senderIdentityId, accept) && invite.senderDeviceAddress.isNotBlank()) {
                    transportService.sendMessageToPeer(invite.senderDeviceAddress, accept)
                }
                // Re-announce updated familyIdHash to connected peers
                directPeerIps().forEach { ip -> sendHelloToIp(ip, requiresReply = false) }
            }
            _uiMessages.tryEmit("Joined ${invite.familyName}! Messages are end-to-end encrypted.")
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
            directPeerIps().forEach { ip -> sendHelloToIp(ip, requiresReply = true) }
            _uiMessages.tryEmit("Joined ${invite.familyName} with end-to-end encryption!")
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
