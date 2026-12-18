package com.example.data.repository

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.crypto.E2eeCrypto
import com.example.data.crypto.IdentityCrypto
import com.example.data.crypto.QrPayload
import com.example.data.crypto.SecureKeyManager
import com.example.data.room.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.security.PrivateKey
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private val Context.noSignalDataStore by preferencesDataStore(name = "nosignal_prefs")

data class UnlockedIdentity(
    val entity: LocalIdentityEntity,
    val privateKey: PrivateKey,
    val privateKeyBase64: String,
    val recoveryPhrase: String
)

class NoSignalRepository(context: Context) {
    private val appContext = context.applicationContext
    private val dao = NoSignalDatabase.getDatabase(appContext).noSignalDao()

    companion object {
        private val KEY_RELAY_ENABLED = booleanPreferencesKey("relay_enabled")
        private val KEY_BACKGROUND_LISTENING_ENABLED = booleanPreferencesKey("background_listening_enabled")
        private const val BACKUP_FILE_NAME = "nosignal_backup.enc"
        private const val MAX_RELAY_PACKETS = 100
        private const val JOINED_BY_CODE_PREFIX = "Joined with invite code"
    }

    val identityFlow: Flow<LocalIdentityEntity?> = dao.getIdentityFlow().map { entity ->
        entity?.copy(
            recoveryPhrase = SecureKeyManager.decryptData(entity.recoveryPhrase),
            privateKeyEncrypted = "" // Never expose private key material to UI layer
        )
    }

    val familyGroupFlow: Flow<FamilyGroupEntity?> = dao.getFamilyGroupFlow()
    val pendingInvitesFlow: Flow<List<PendingFamilyInviteEntity>> = dao.getPendingInvitesFlow()
    val familyChatMessagesFlow: Flow<List<FamilyChatMessageEntity>> = dao.getFamilyChatMessagesFlow()
    val emergencyInfoFlow: Flow<EmergencyInfoEntity?> = dao.getEmergencyInfoFlow()
    val messagesFlow: Flow<List<OfflineMessageEntity>> = dao.getAllMessagesFlow()
    val relayPacketsFlow: Flow<List<RelayPacketEntity>> = dao.getRelayPacketsFlow()
    val endorsementsFlow: Flow<List<TrustEndorsementEntity>> = dao.getAllEndorsementsFlow()
    val recoveryBackupFlow: Flow<RecoveryBackupEntity?> = dao.getRecoveryBackupFlow()

    val relayEnabledFlow: Flow<Boolean> = appContext.noSignalDataStore.data.map { prefs ->
        prefs[KEY_RELAY_ENABLED] ?: true
    }

    suspend fun setRelayEnabled(enabled: Boolean) {
        appContext.noSignalDataStore.edit { prefs ->
            prefs[KEY_RELAY_ENABLED] = enabled
        }
    }

    val backgroundListeningEnabledFlow: Flow<Boolean> = appContext.noSignalDataStore.data.map { prefs ->
        prefs[KEY_BACKGROUND_LISTENING_ENABLED] ?: true
    }

    suspend fun setBackgroundListeningEnabled(enabled: Boolean) {
        appContext.noSignalDataStore.edit { prefs ->
            prefs[KEY_BACKGROUND_LISTENING_ENABLED] = enabled
        }
    }

    suspend fun getIdentitySync(): LocalIdentityEntity? {
        return dao.getIdentitySync()?.let { entity ->
            entity.copy(recoveryPhrase = SecureKeyManager.decryptData(entity.recoveryPhrase))
        }
    }

    /**
     * Ensures the stored identity has a real NIST P-256 keypair (upgrading legacy v1-v3 profiles
     * seamlessly from their existing recovery phrase without losing any family or emergency data).
     */
    suspend fun ensureIdentityAndKeysReady(): UnlockedIdentity? = withContext(Dispatchers.Default) {
        val existing = dao.getIdentitySync() ?: return@withContext null
        val plainPhrase = SecureKeyManager.decryptData(existing.recoveryPhrase)
        val plainPriv = SecureKeyManager.decryptData(existing.privateKeyEncrypted)
        val validPriv = IdentityCrypto.loadPrivateKey(plainPriv)
        val validPub = IdentityCrypto.isValidPublicKeyHex(existing.publicKeyHex)

        if (validPriv != null && validPub) {
            ensureLegacyFamilyGroupKey(existing.displayName, existing.id, existing.publicKeyHex)
            return@withContext UnlockedIdentity(existing, validPriv, plainPriv, plainPhrase)
        }

        val derived = if (IdentityCrypto.countRecoveryWords(plainPhrase) >= IdentityCrypto.RECOVERY_WORD_COUNT) {
            IdentityCrypto.deriveIdentityFromPhrase(plainPhrase)
        } else {
            IdentityCrypto.generateNewIdentity()
        }
        val upgraded = LocalIdentityEntity(
            id = derived.identityId,
            displayName = existing.displayName,
            bio = existing.bio,
            publicKeyHex = derived.publicKeyHex,
            recoveryPhrase = SecureKeyManager.encryptData(derived.recoveryPhrase),
            createdAt = existing.createdAt,
            privateKeyEncrypted = SecureKeyManager.encryptData(derived.privateKeyPkcs8Base64)
        )
        dao.replaceIdentity(upgraded)
        ensureLegacyFamilyGroupKey(upgraded.displayName, upgraded.id, upgraded.publicKeyHex)
        val privateKey = IdentityCrypto.loadPrivateKey(derived.privateKeyPkcs8Base64) ?: return@withContext null
        UnlockedIdentity(upgraded, privateKey, derived.privateKeyPkcs8Base64, derived.recoveryPhrase)
    }

    private suspend fun ensureLegacyFamilyGroupKey(
        ownerName: String,
        ownerId: String,
        ownerPublicKeyHex: String
    ) {
        val group = dao.getFamilyGroupSync() ?: return
        var needsSave = false
        var updatedGroup = group

        // Only generate a group key for self-created groups, never for groups awaiting an admin's invite
        if (updatedGroup.groupKeyEncrypted.isBlank() && !updatedGroup.announcement.startsWith(JOINED_BY_CODE_PREFIX)) {
            updatedGroup = updatedGroup.copy(
                groupKeyEncrypted = SecureKeyManager.encryptData(IdentityCrypto.generateGroupKeyBase64())
            )
            needsSave = true
        }

        val members = FamilyMemberCodec.parse(updatedGroup.membersJson).toMutableList()
        val selfIdx = members.indexOfFirst { it.status == MemberStatus.SELF }
        if (selfIdx >= 0) {
            val self = members[selfIdx]
            if (self.identityId != ownerId || self.publicKeyHex != ownerPublicKeyHex || self.name != ownerName) {
                members[selfIdx] = self.copy(
                    name = ownerName,
                    identityId = ownerId,
                    publicKeyHex = ownerPublicKeyHex
                )
                updatedGroup = updatedGroup.copy(membersJson = FamilyMemberCodec.encode(members))
                needsSave = true
            }
        }
        if (needsSave) {
            dao.insertFamilyGroup(updatedGroup)
        }
    }

    suspend fun getUnlockedIdentitySync(): UnlockedIdentity? = ensureIdentityAndKeysReady()

    suspend fun getUnlockedGroupKeySync(): String? {
        val group = dao.getFamilyGroupSync() ?: return null
        if (group.groupKeyEncrypted.isBlank()) return null
        val plain = SecureKeyManager.decryptData(group.groupKeyEncrypted)
        return plain.takeIf { IdentityCrypto.isValidGroupKey(it) }
    }

    suspend fun getFamilyGroupSync(): FamilyGroupEntity? = dao.getFamilyGroupSync()

    suspend fun createOrUpdateIdentity(displayName: String, bio: String): LocalIdentityEntity =
        withContext(Dispatchers.Default) {
            val cleanName = displayName.trim().take(60)
            val cleanBio = bio.trim().take(120)
            val existing = dao.getIdentitySync()
            val identityToStore = if (existing != null) {
                val plainPhrase = SecureKeyManager.decryptData(existing.recoveryPhrase)
                existing.copy(
                    displayName = cleanName,
                    bio = cleanBio,
                    recoveryPhrase = SecureKeyManager.encryptData(plainPhrase)
                )
            } else {
                val generated = IdentityCrypto.generateNewIdentity()
                LocalIdentityEntity(
                    id = generated.identityId,
                    displayName = cleanName,
                    bio = cleanBio,
                    publicKeyHex = generated.publicKeyHex,
                    recoveryPhrase = SecureKeyManager.encryptData(generated.recoveryPhrase),
                    createdAt = System.currentTimeMillis(),
                    privateKeyEncrypted = SecureKeyManager.encryptData(generated.privateKeyPkcs8Base64)
                )
            }
            dao.replaceIdentity(identityToStore)

            if (dao.getFamilyGroupSync() == null) {
                createDefaultFamilyGroup(
                    ownerName = identityToStore.displayName,
                    ownerIdentityId = identityToStore.id,
                    ownerPublicKeyHex = identityToStore.publicKeyHex,
                    ownerRole = identityToStore.bio
                )
            } else {
                ensureLegacyFamilyGroupKey(
                    identityToStore.displayName,
                    identityToStore.id,
                    identityToStore.publicKeyHex
                )
            }
            identityToStore.copy(
                recoveryPhrase = SecureKeyManager.decryptData(identityToStore.recoveryPhrase),
                privateKeyEncrypted = ""
            )
        }

    suspend fun restoreIdentityFromPhrase(
        displayName: String,
        bio: String,
        rawPhrase: String
    ): Result<LocalIdentityEntity> = withContext(Dispatchers.Default) {
        val cleanName = displayName.trim().take(60)
        if (cleanName.isEmpty()) return@withContext Result.failure(IllegalArgumentException("Enter your name."))
        if (IdentityCrypto.countRecoveryWords(rawPhrase) < IdentityCrypto.RECOVERY_WORD_COUNT) {
            return@withContext Result.failure(
                IllegalArgumentException("Enter all ${IdentityCrypto.RECOVERY_WORD_COUNT} recovery words separated by spaces.")
            )
        }
        return@withContext try {
            val derived = IdentityCrypto.deriveIdentityFromPhrase(rawPhrase)
            val entity = LocalIdentityEntity(
                id = derived.identityId,
                displayName = cleanName,
                bio = bio.trim().take(120),
                publicKeyHex = derived.publicKeyHex,
                recoveryPhrase = SecureKeyManager.encryptData(derived.recoveryPhrase),
                createdAt = System.currentTimeMillis(),
                privateKeyEncrypted = SecureKeyManager.encryptData(derived.privateKeyPkcs8Base64)
            )
            dao.replaceIdentity(entity)
            if (dao.getFamilyGroupSync() == null) {
                createDefaultFamilyGroup(
                    ownerName = entity.displayName,
                    ownerIdentityId = entity.id,
                    ownerPublicKeyHex = entity.publicKeyHex,
                    ownerRole = entity.bio
                )
            }
            Result.success(entity.copy(recoveryPhrase = derived.recoveryPhrase, privateKeyEncrypted = ""))
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException(e.message ?: "Could not restore recovery phrase."))
        }
    }

    private suspend fun createDefaultFamilyGroup(
        ownerName: String,
        ownerIdentityId: String,
        ownerPublicKeyHex: String,
        ownerRole: String
    ): FamilyGroupEntity {
        val selfMember = FamilyMember(
            id = "self",
            name = ownerName,
            role = ownerRole.ifBlank { "Admin" },
            identityId = ownerIdentityId,
            status = MemberStatus.SELF,
            addedAt = System.currentTimeMillis(),
            publicKeyHex = ownerPublicKeyHex,
            verifiedInPerson = true
        )
        val group = FamilyGroupEntity(
            id = UUID.randomUUID().toString(),
            familyName = "$ownerName's Family",
            adminName = ownerName,
            inviteCode = generateInviteCode(),
            membersJson = FamilyMemberCodec.encode(listOf(selfMember)),
            announcement = "Stay together and check in when you reach a safe place.",
            updatedAt = System.currentTimeMillis(),
            groupKeyEncrypted = SecureKeyManager.encryptData(IdentityCrypto.generateGroupKeyBase64())
        )
        dao.replaceFamilyGroup(group)
        return group
    }

    private fun generateInviteCode(): String =
        "NS-FAM-${UUID.randomUUID().toString().substring(0, 6).uppercase(Locale.US)}"

    suspend fun ensureFamilyGroup(): FamilyGroupEntity {
        val existing = dao.getFamilyGroupSync()
        if (existing != null) {
            if (existing.groupKeyEncrypted.isBlank() && !existing.announcement.startsWith(JOINED_BY_CODE_PREFIX)) {
                val withKey = existing.copy(
                    groupKeyEncrypted = SecureKeyManager.encryptData(IdentityCrypto.generateGroupKeyBase64())
                )
                dao.insertFamilyGroup(withKey)
                return withKey
            }
            return existing
        }
        val identity = dao.getIdentitySync()
        return createDefaultFamilyGroup(
            ownerName = identity?.displayName?.ifBlank { "Me" } ?: "Me",
            ownerIdentityId = identity?.id.orEmpty(),
            ownerPublicKeyHex = identity?.publicKeyHex.orEmpty(),
            ownerRole = identity?.bio.orEmpty()
        )
    }

    suspend fun saveFamilyGroup(familyName: String, adminName: String, announcement: String): FamilyGroupEntity {
        val existing = ensureFamilyGroup()
        val updated = existing.copy(
            familyName = familyName.trim().ifEmpty { existing.familyName },
            adminName = adminName.trim().ifEmpty { existing.adminName },
            announcement = announcement.trim(),
            updatedAt = System.currentTimeMillis()
        )
        dao.insertFamilyGroup(updated)
        return updated
    }

    suspend fun addOrUpdateFamilyMember(
        name: String,
        role: String = "",
        identityId: String = "",
        publicKeyHex: String = "",
        status: MemberStatus = MemberStatus.SAVED_LOCAL,
        verifiedInPerson: Boolean = false
    ): Boolean {
        val cleanName = name.trim().take(60)
        val cleanId = identityId.trim().uppercase(Locale.US)
        val cleanPk = publicKeyHex.trim().takeIf { IdentityCrypto.isValidPublicKeyHex(it) }.orEmpty()
        if (cleanName.isEmpty()) return false

        val group = ensureFamilyGroup()
        val members = FamilyMemberCodec.parse(group.membersJson).toMutableList()

        val matchIndex = members.indexOfFirst { member ->
            (cleanId.isNotEmpty() && member.identityId.equals(cleanId, ignoreCase = true)) ||
                (cleanId.isEmpty() && member.name.equals(cleanName, ignoreCase = true) && member.status != MemberStatus.SELF)
        }

        if (matchIndex >= 0) {
            val current = members[matchIndex]
            val mergedStatus = when {
                current.status == MemberStatus.SELF -> MemberStatus.SELF
                current.status == MemberStatus.PAIRED -> MemberStatus.PAIRED
                status == MemberStatus.PAIRED -> MemberStatus.PAIRED
                status == MemberStatus.INVITE_SENT -> MemberStatus.INVITE_SENT
                else -> current.status
            }
            // Never silently overwrite an already-pinned public key with a different key
            val safePk = if (current.publicKeyHex.isNotBlank() && !verifiedInPerson) {
                current.publicKeyHex
            } else {
                cleanPk.ifEmpty { current.publicKeyHex }
            }
            members[matchIndex] = current.copy(
                name = cleanName,
                role = role.trim().ifEmpty { current.role },
                identityId = cleanId.ifEmpty { current.identityId },
                publicKeyHex = safePk,
                status = mergedStatus,
                verifiedInPerson = current.verifiedInPerson || verifiedInPerson
            )
        } else {
            members.add(
                FamilyMember(
                    id = UUID.randomUUID().toString(),
                    name = cleanName,
                    role = role.trim().take(40),
                    identityId = cleanId,
                    status = status,
                    addedAt = System.currentTimeMillis(),
                    publicKeyHex = cleanPk,
                    verifiedInPerson = verifiedInPerson
                )
            )
        }

        dao.insertFamilyGroup(
            group.copy(
                membersJson = FamilyMemberCodec.encode(members),
                updatedAt = System.currentTimeMillis()
            )
        )
        return true
    }

    suspend fun markMemberVerified(memberId: String, verified: Boolean) {
        val group = dao.getFamilyGroupSync() ?: return
        val updated = FamilyMemberCodec.parse(group.membersJson).map {
            if (it.id == memberId) it.copy(verifiedInPerson = verified) else it
        }
        dao.insertFamilyGroup(group.copy(membersJson = FamilyMemberCodec.encode(updated)))
    }

    suspend fun removeFamilyMember(memberId: String) {
        val group = dao.getFamilyGroupSync() ?: return
        val filtered = FamilyMemberCodec.parse(group.membersJson)
            .filterNot { it.id == memberId && it.status != MemberStatus.SELF }
        dao.insertFamilyGroup(
            group.copy(
                membersJson = FamilyMemberCodec.encode(filtered),
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun mergeSyncedFamily(
        familyId: String,
        familyName: String,
        adminName: String,
        announcement: String,
        inviteCode: String,
        incomingMembersJson: String,
        incomingUpdatedAt: Long
    ) {
        val current = dao.getFamilyGroupSync() ?: return
        if (current.id != familyId) return
        val myIdentity = dao.getIdentitySync()
        val myId = myIdentity?.id.orEmpty()

        val currentMembers = FamilyMemberCodec.parse(current.membersJson)
        val merged = currentMembers.toMutableList()
        val incomingMembers = FamilyMemberCodec.parse(incomingMembersJson)

        for (inc in incomingMembers) {
            if (inc.identityId.equals(myId, ignoreCase = true)) continue
            if (inc.identityId.isBlank() && inc.status == MemberStatus.SELF) continue
            val validPk = inc.publicKeyHex.takeIf { IdentityCrypto.isValidPublicKeyHex(it) }.orEmpty()
            val idx = merged.indexOfFirst {
                inc.identityId.isNotBlank() && it.identityId.equals(inc.identityId, ignoreCase = true)
            }
            if (idx >= 0) {
                val existing = merged[idx]
                // Never overwrite a pinned public key from a remote sync
                val safePk = existing.publicKeyHex.ifBlank { validPk }
                val safeStatus = when {
                    existing.status == MemberStatus.SELF -> MemberStatus.SELF
                    existing.status == MemberStatus.PAIRED ||
                        inc.status == MemberStatus.PAIRED ||
                        inc.status == MemberStatus.SELF -> MemberStatus.PAIRED
                    else -> existing.status
                }
                merged[idx] = existing.copy(
                    name = inc.name.ifBlank { existing.name },
                    role = inc.role.ifBlank { existing.role },
                    publicKeyHex = safePk,
                    status = safeStatus
                )
            } else if (inc.name.isNotBlank() && validPk.isNotBlank()) {
                merged.add(
                    FamilyMember(
                        id = UUID.randomUUID().toString(),
                        name = inc.name,
                        role = inc.role,
                        identityId = inc.identityId.uppercase(Locale.US),
                        status = MemberStatus.PAIRED,
                        addedAt = System.currentTimeMillis(),
                        publicKeyHex = validPk,
                        verifiedInPerson = false
                    )
                )
            }
        }

        val useIncomingMeta = incomingUpdatedAt > 0L && incomingUpdatedAt >= current.updatedAt
        val isPlaceholderAnnouncement = announcement.startsWith("Joined in person with ") ||
            announcement.startsWith(JOINED_BY_CODE_PREFIX)
        dao.insertFamilyGroup(
            current.copy(
                familyName = if (useIncomingMeta && familyName.isNotBlank()) familyName else current.familyName,
                adminName = if (useIncomingMeta && adminName.isNotBlank()) adminName else current.adminName,
                announcement = if (useIncomingMeta && announcement.isNotBlank() && !isPlaceholderAnnouncement) {
                    announcement
                } else {
                    current.announcement
                },
                inviteCode = if (useIncomingMeta && inviteCode.isNotBlank()) inviteCode else current.inviteCode,
                membersJson = FamilyMemberCodec.encode(merged),
                updatedAt = maxOf(current.updatedAt, incomingUpdatedAt)
            )
        )
    }

    suspend fun joinFamilyByCode(familyName: String, inviteCode: String) {
        val identity = dao.getIdentitySync()
        val myName = identity?.displayName?.ifBlank { "Me" } ?: "Me"
        val selfMember = FamilyMember(
            id = "self",
            name = myName,
            role = identity?.bio?.ifBlank { "Member" } ?: "Member",
            identityId = identity?.id.orEmpty(),
            status = MemberStatus.SELF,
            addedAt = System.currentTimeMillis(),
            publicKeyHex = identity?.publicKeyHex.orEmpty(),
            verifiedInPerson = true
        )
        val existing = dao.getFamilyGroupSync()
        val updated = FamilyGroupEntity(
            id = existing?.id ?: UUID.randomUUID().toString(),
            familyName = familyName.trim().ifEmpty { "Family Circle" },
            adminName = myName,
            inviteCode = inviteCode.trim().uppercase(Locale.US),
            membersJson = FamilyMemberCodec.encode(listOf(selfMember)),
            announcement = "$JOINED_BY_CODE_PREFIX. Connect on Radar and accept an invite to receive the family encryption key.",
            updatedAt = System.currentTimeMillis(),
            groupKeyEncrypted = "" // Awaiting encrypted group key from an existing member
        )
        dao.replaceFamilyGroup(updated)
    }

    suspend fun savePendingInvite(invite: PendingFamilyInviteEntity) {
        dao.insertPendingInvite(invite)
    }

    suspend fun deletePendingInvite(inviteId: String) {
        dao.deletePendingInvite(inviteId)
    }

    suspend fun acceptPendingInvite(invite: PendingFamilyInviteEntity) {
        val plainGroupKey = if (invite.groupKeyEncrypted.isNotBlank()) {
            SecureKeyManager.decryptData(invite.groupKeyEncrypted)
        } else {
            ""
        }
        joinFamilyWithKey(
            familyId = invite.familyId,
            familyName = invite.familyName,
            inviteCode = invite.inviteCode,
            groupKeyBase64 = plainGroupKey,
            announcement = invite.announcement.ifBlank { "Connected with ${invite.senderName}." },
            inviterName = invite.senderName,
            inviterIdentityId = invite.senderIdentityId,
            inviterPublicKeyHex = invite.senderPublicKeyHex,
            incomingMembersJson = invite.membersJson,
            verifiedInPerson = false
        )
        dao.deletePendingInvite(invite.id)
    }

    suspend fun acceptQrFamilyInvite(qr: QrPayload.FamilyInvite) {
        joinFamilyWithKey(
            familyId = qr.familyId,
            familyName = qr.familyName,
            inviteCode = qr.inviteCode,
            groupKeyBase64 = qr.groupKeyBase64,
            announcement = "",
            inviterName = qr.inviterName,
            inviterIdentityId = qr.inviterId,
            inviterPublicKeyHex = qr.inviterPublicKeyHex,
            incomingMembersJson = "[]",
            verifiedInPerson = true
        )
    }

    private suspend fun joinFamilyWithKey(
        familyId: String,
        familyName: String,
        inviteCode: String,
        groupKeyBase64: String,
        announcement: String,
        inviterName: String,
        inviterIdentityId: String,
        inviterPublicKeyHex: String,
        incomingMembersJson: String,
        verifiedInPerson: Boolean
    ) {
        val identity = dao.getIdentitySync()
        val myName = identity?.displayName?.ifBlank { "Me" } ?: "Me"
        val myId = identity?.id.orEmpty()
        val myPk = identity?.publicKeyHex.orEmpty()

        val selfMember = FamilyMember(
            id = "self",
            name = myName,
            role = identity?.bio?.ifBlank { "Member" } ?: "Member",
            identityId = myId,
            status = MemberStatus.SELF,
            addedAt = System.currentTimeMillis(),
            publicKeyHex = myPk,
            verifiedInPerson = true
        )
        val inviterMember = FamilyMember(
            id = UUID.randomUUID().toString(),
            name = inviterName.ifBlank { "Family Member" },
            role = "Admin",
            identityId = inviterIdentityId.uppercase(Locale.US),
            status = MemberStatus.PAIRED,
            addedAt = System.currentTimeMillis(),
            publicKeyHex = inviterPublicKeyHex.takeIf { IdentityCrypto.isValidPublicKeyHex(it) }.orEmpty(),
            verifiedInPerson = verifiedInPerson
        )

        val members = mutableListOf(selfMember, inviterMember)
        val synced = FamilyMemberCodec.parse(incomingMembersJson)
        for (m in synced) {
            if (m.identityId.equals(myId, ignoreCase = true) || m.identityId.equals(inviterIdentityId, ignoreCase = true)) {
                continue
            }
            if (m.name.isNotBlank() && IdentityCrypto.isValidPublicKeyHex(m.publicKeyHex)) {
                members.add(
                    m.copy(
                        id = UUID.randomUUID().toString(),
                        status = MemberStatus.PAIRED,
                        verifiedInPerson = false
                    )
                )
            }
        }

        val encryptedKey = if (IdentityCrypto.isValidGroupKey(groupKeyBase64)) {
            SecureKeyManager.encryptData(groupKeyBase64)
        } else {
            ""
        }

        dao.replaceFamilyGroup(
            FamilyGroupEntity(
                id = familyId.ifBlank { UUID.randomUUID().toString() },
                familyName = familyName.ifBlank { "Family Circle" },
                adminName = inviterName.ifBlank { myName },
                inviteCode = inviteCode.ifBlank { generateInviteCode() },
                membersJson = FamilyMemberCodec.encode(members),
                announcement = announcement,
                // Start at 0 so the existing host/group metadata wins on first encrypted sync
                updatedAt = 0L,
                groupKeyEncrypted = encryptedKey
            )
        )
    }

    suspend fun findKnownPublicKey(identityId: String, displayName: String = ""): Pair<String, String>? {
        val cleanId = identityId.trim()
        val cleanName = displayName.trim()

        val members = FamilyMemberCodec.parse(dao.getFamilyGroupSync()?.membersJson)
        members.firstOrNull { m ->
            m.publicKeyHex.isNotBlank() && (
                (cleanId.isNotEmpty() && m.identityId.equals(cleanId, ignoreCase = true)) ||
                    (cleanName.isNotEmpty() && m.name.equals(cleanName, ignoreCase = true))
                )
        }?.let { return it.identityId to it.publicKeyHex }

        val endorsements = dao.getAllEndorsementsSync()
        endorsements.firstOrNull { e ->
            e.peerPublicKeyHex.isNotBlank() && (
                (cleanId.isNotEmpty() && e.peerIdentityId.equals(cleanId, ignoreCase = true)) ||
                    (cleanName.isNotEmpty() && e.peerName.equals(cleanName, ignoreCase = true))
                )
        }?.let { return it.peerIdentityId to it.peerPublicKeyHex }

        return null
    }

    suspend fun isKeyPinnedAndMismatched(identityId: String, incomingPublicKeyHex: String): Boolean {
        val cleanId = identityId.trim()
        if (cleanId.isEmpty() || incomingPublicKeyHex.isBlank()) return false

        val members = FamilyMemberCodec.parse(dao.getFamilyGroupSync()?.membersJson)
        val pinnedMember = members.firstOrNull {
            it.identityId.equals(cleanId, ignoreCase = true) && it.publicKeyHex.isNotBlank()
        }
        if (pinnedMember != null && !pinnedMember.publicKeyHex.equals(incomingPublicKeyHex, ignoreCase = true)) {
            return true
        }

        val pinnedTrust = dao.getAllEndorsementsSync().firstOrNull {
            it.peerIdentityId.equals(cleanId, ignoreCase = true) && it.peerPublicKeyHex.isNotBlank()
        }
        return pinnedTrust != null && !pinnedTrust.peerPublicKeyHex.equals(incomingPublicKeyHex, ignoreCase = true)
    }

    // --- Family chat ---

    suspend fun insertFamilyChatMessage(
        id: String = UUID.randomUUID().toString(),
        senderId: String = "",
        senderName: String,
        messageText: String,
        timestamp: Long = System.currentTimeMillis(),
        isFromMe: Boolean,
        deliveryStatus: String,
        isEncrypted: Boolean = false
    ): FamilyChatMessageEntity {
        val msg = FamilyChatMessageEntity(
            id = id,
            senderId = senderId,
            senderName = senderName,
            messageText = messageText.trim(),
            timestamp = timestamp,
            isFromMe = isFromMe,
            deliveryStatus = deliveryStatus,
            isEncrypted = isEncrypted
        )
        dao.insertFamilyChatMessage(msg)
        return msg
    }

    suspend fun insertIncomingFamilyChatIfNew(
        id: String,
        senderId: String,
        senderName: String,
        messageText: String,
        timestamp: Long,
        isEncrypted: Boolean
    ): Boolean {
        val rowId = dao.insertFamilyChatMessageIgnore(
            FamilyChatMessageEntity(
                id = id,
                senderId = senderId,
                senderName = senderName,
                messageText = messageText.trim(),
                timestamp = timestamp,
                isFromMe = false,
                deliveryStatus = FamilyChatMessageEntity.DELIVERY_RECEIVED,
                isEncrypted = isEncrypted
            )
        )
        return rowId != -1L
    }

    suspend fun updateFamilyChatDeliveryStatus(id: String, status: String) {
        dao.updateFamilyChatDeliveryStatus(id, status)
    }

    suspend fun getUnsentFamilyChatMessages(): List<FamilyChatMessageEntity> =
        dao.getUnsentFamilyChatMessages()

    suspend fun getRecentFamilyChatMessages(limit: Int = 30): List<FamilyChatMessageEntity> =
        dao.getRecentFamilyChatMessagesDesc(limit).reversed()

    // --- Emergency ---

    suspend fun saveEmergencyInfo(
        contacts: String,
        medicalNotes: String,
        meetingPoint: String,
        instructions: String
    ) {
        dao.insertEmergencyInfo(
            EmergencyInfoEntity(
                id = 1L,
                contactsJson = contacts,
                medicalNotes = medicalNotes,
                meetingPoint = meetingPoint,
                safetyInstructions = instructions
            )
        )
    }

    // --- Direct messages ---

    suspend fun queueOutgoingDirectMessage(
        id: String = UUID.randomUUID().toString(),
        senderId: String,
        senderName: String,
        recipientId: String,
        recipientName: String,
        text: String,
        status: String,
        isEncrypted: Boolean,
        timestamp: Long = System.currentTimeMillis()
    ): OfflineMessageEntity {
        val msg = OfflineMessageEntity(
            id = id,
            recipientName = recipientName.trim(),
            messageText = text.trim(),
            timestamp = timestamp,
            status = status,
            isEncrypted = isEncrypted,
            senderId = senderId,
            senderName = senderName,
            recipientId = recipientId.trim(),
            isIncoming = false
        )
        dao.insertMessage(msg)
        return msg
    }

    suspend fun insertIncomingDirectMessageIfNew(
        id: String,
        senderId: String,
        senderName: String,
        recipientId: String,
        recipientName: String,
        text: String,
        timestamp: Long
    ): Boolean {
        val rowId = dao.insertMessageIgnore(
            OfflineMessageEntity(
                id = id,
                recipientName = recipientName,
                messageText = text.trim(),
                timestamp = timestamp,
                status = "Received • End-to-end encrypted",
                isEncrypted = true,
                senderId = senderId,
                senderName = senderName,
                recipientId = recipientId,
                isIncoming = true
            )
        )
        return rowId != -1L
    }

    suspend fun getAllOfflineMessagesSync(): List<OfflineMessageEntity> = dao.getAllMessagesSync()

    suspend fun updateOfflineMessageStatus(id: String, status: String, isEncrypted: Boolean? = null) {
        if (isEncrypted != null) {
            dao.updateMessageStatusAndEncryption(id, status, isEncrypted)
        } else {
            dao.updateMessageStatus(id, status)
        }
    }

    suspend fun deleteMessage(id: String) {
        dao.deleteMessage(id)
    }

    // --- Relay ---

    suspend fun saveRelayPacket(packet: RelayPacketEntity): Boolean {
        val rowId = dao.insertRelayPacket(packet)
        if (rowId != -1L && dao.getRelayPacketCountSync() > MAX_RELAY_PACKETS) {
            dao.trimRelayPackets(MAX_RELAY_PACKETS)
        }
        return rowId != -1L
    }

    suspend fun getActiveRelayPacketsSync(): List<RelayPacketEntity> = dao.getActiveRelayPacketsSync()

    suspend fun updateRelayPacket(packetId: String, ttl: Int, status: String) {
        dao.updateRelayPacket(packetId, ttl, status)
    }

    suspend fun deleteRelayPacket(packetId: String) {
        dao.deleteRelayPacket(packetId)
    }

    // --- Trust ---

    suspend fun addEndorsement(
        peerName: String,
        peerIdentityId: String,
        trustLevel: String,
        peerPublicKeyHex: String = ""
    ) {
        val cleanId = peerIdentityId.trim().uppercase(Locale.US)
        val cleanName = peerName.trim().take(60)
        val cleanPk = peerPublicKeyHex.trim().takeIf { IdentityCrypto.isValidPublicKeyHex(it) }.orEmpty()
        val signature = IdentityCrypto.hashMessage("$cleanId:$cleanName:$cleanPk:${System.currentTimeMillis()}")
        dao.insertEndorsement(
            TrustEndorsementEntity(
                id = UUID.randomUUID().toString(),
                peerName = cleanName,
                peerIdentityId = cleanId,
                trustLevel = trustLevel,
                signatureHex = signature,
                timestamp = System.currentTimeMillis(),
                peerPublicKeyHex = cleanPk
            )
        )
    }

    suspend fun deleteEndorsement(id: String) {
        dao.deleteEndorsement(id)
    }

    // --- Backups ---

    private suspend fun buildSnapshotJson(): String? {
        val unlocked = ensureIdentityAndKeysReady() ?: return null
        val family = dao.getFamilyGroupSync()
        val plainGroupKey = getUnlockedGroupKeySync().orEmpty()
        val emergency = dao.getEmergencyInfoSync()
        val endorsements = dao.getAllEndorsementsSync()
        val recentChat = getRecentFamilyChatMessages(limit = 200)
        return BackupCodec.encodeSnapshot(
            identity = unlocked.entity,
            plainRecoveryPhrase = unlocked.recoveryPhrase,
            plainPrivateKeyBase64 = unlocked.privateKeyBase64,
            family = family,
            plainGroupKeyBase64 = plainGroupKey,
            emergency = emergency,
            endorsements = endorsements,
            chatMessages = recentChat
        )
    }

    suspend fun createEncryptedLocalBackup(): String = withContext(Dispatchers.IO) {
        val plainJson = buildSnapshotJson() ?: error("Create a profile first.")
        val encrypted = SecureKeyManager.encryptData(plainJson)
        val isProtected = SecureKeyManager.isEncrypted(encrypted)
        val file = File(appContext.filesDir, BACKUP_FILE_NAME)
        file.writeText(encrypted, Charsets.UTF_8)

        val timestamp = SimpleDateFormat("MMM d, yyyy 'at' HH:mm", Locale.getDefault()).format(Date())
        val sizeKb = ((file.length() + 1023) / 1024).coerceAtLeast(1)
        val status = if (isProtected) {
            "Saved local backup ($BACKUP_FILE_NAME, ~${sizeKb} KB) on $timestamp"
        } else {
            "Saved local file ($BACKUP_FILE_NAME, ~${sizeKb} KB) on $timestamp — hardware encryption unavailable"
        }
        dao.insertRecoveryBackup(
            RecoveryBackupEntity(1L, System.currentTimeMillis(), status)
        )
        status
    }

    suspend fun exportPasswordProtectedBackup(password: String): Result<String> = withContext(Dispatchers.Default) {
        if (password.length < E2eeCrypto.MIN_BACKUP_PASSWORD_LENGTH) {
            return@withContext Result.failure(
                IllegalArgumentException("Use at least ${E2eeCrypto.MIN_BACKUP_PASSWORD_LENGTH} characters for the backup password.")
            )
        }
        return@withContext try {
            val plainJson = buildSnapshotJson()
                ?: return@withContext Result.failure(IllegalStateException("Create a profile first."))
            val encrypted = E2eeCrypto.encryptBackupWithPassword(plainJson, password)
            val timestamp = SimpleDateFormat("MMM d, yyyy 'at' HH:mm", Locale.getDefault()).format(Date())
            dao.insertRecoveryBackup(
                RecoveryBackupEntity(
                    id = 1L,
                    lastBackupTimestamp = System.currentTimeMillis(),
                    backupStatus = "Exported password-protected backup on $timestamp"
                )
            )
            Result.success(encrypted)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun importPasswordProtectedBackup(fileContents: String, password: String): Result<String> =
        withContext(Dispatchers.Default) {
            if (fileContents.length > 10 * 1024 * 1024) {
                return@withContext Result.failure(IllegalArgumentException("Backup file is too large."))
            }
            val plainJson = E2eeCrypto.decryptBackupWithPassword(fileContents, password)
                ?: return@withContext Result.failure(IllegalArgumentException("Wrong password or damaged backup file."))
            val snapshot = BackupCodec.decodeSnapshot(plainJson)
                ?: return@withContext Result.failure(IllegalArgumentException("Backup file is not a valid No Signal backup."))

            val identityToStore = snapshot.identity.copy(
                recoveryPhrase = SecureKeyManager.encryptData(snapshot.plainRecoveryPhrase),
                privateKeyEncrypted = SecureKeyManager.encryptData(snapshot.plainPrivateKeyBase64)
            )
            val familyToStore = snapshot.family?.copy(
                groupKeyEncrypted = if (snapshot.plainGroupKeyBase64.isNotBlank()) {
                    SecureKeyManager.encryptData(snapshot.plainGroupKeyBase64)
                } else {
                    ""
                }
            )
            dao.restoreFullSnapshot(
                identity = identityToStore,
                family = familyToStore,
                emergency = snapshot.emergency,
                endorsements = snapshot.endorsements,
                chatMessages = snapshot.chatMessages
            )
            Result.success("Restored ${identityToStore.displayName}'s profile and family data.")
        }
}
