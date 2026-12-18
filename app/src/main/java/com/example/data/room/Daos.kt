package com.example.data.room

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface NoSignalDao {

    @Query("SELECT * FROM local_identity LIMIT 1")
    fun getIdentityFlow(): Flow<LocalIdentityEntity?>

    @Query("SELECT * FROM local_identity LIMIT 1")
    suspend fun getIdentitySync(): LocalIdentityEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertIdentity(identity: LocalIdentityEntity)

    @Query("DELETE FROM local_identity")
    suspend fun clearIdentity()

    @Transaction
    suspend fun replaceIdentity(identity: LocalIdentityEntity) {
        clearIdentity()
        insertIdentity(identity)
    }

    @Query("SELECT * FROM family_group LIMIT 1")
    fun getFamilyGroupFlow(): Flow<FamilyGroupEntity?>

    @Query("SELECT * FROM family_group LIMIT 1")
    suspend fun getFamilyGroupSync(): FamilyGroupEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFamilyGroup(family: FamilyGroupEntity)

    @Query("DELETE FROM family_group")
    suspend fun clearFamilyGroups()

    @Transaction
    suspend fun replaceFamilyGroup(family: FamilyGroupEntity) {
        clearFamilyGroups()
        insertFamilyGroup(family)
    }

    @Query("SELECT * FROM pending_family_invites ORDER BY timestamp DESC")
    fun getPendingInvitesFlow(): Flow<List<PendingFamilyInviteEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPendingInvite(invite: PendingFamilyInviteEntity)

    @Query("DELETE FROM pending_family_invites WHERE id = :id")
    suspend fun deletePendingInvite(id: String)

    @Query("DELETE FROM pending_family_invites")
    suspend fun clearPendingInvites()

    @Query("SELECT * FROM family_chat_messages ORDER BY timestamp ASC")
    fun getFamilyChatMessagesFlow(): Flow<List<FamilyChatMessageEntity>>

    @Query("SELECT * FROM family_chat_messages ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentFamilyChatMessagesDesc(limit: Int): List<FamilyChatMessageEntity>

    @Query("SELECT * FROM family_chat_messages WHERE isFromMe = 1 AND deliveryStatus = 'SAVED_LOCAL' ORDER BY timestamp ASC")
    suspend fun getUnsentFamilyChatMessages(): List<FamilyChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFamilyChatMessage(message: FamilyChatMessageEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertFamilyChatMessageIgnore(message: FamilyChatMessageEntity): Long

    @Query("UPDATE family_chat_messages SET deliveryStatus = :status WHERE id = :id")
    suspend fun updateFamilyChatDeliveryStatus(id: String, status: String)

    @Query("UPDATE family_chat_messages SET isEncrypted = :encrypted WHERE id = :id")
    suspend fun updateFamilyChatEncrypted(id: String, encrypted: Boolean)

    @Query("DELETE FROM family_chat_messages")
    suspend fun clearFamilyChatMessages()

    @Query("SELECT * FROM emergency_info WHERE id = 1")
    fun getEmergencyInfoFlow(): Flow<EmergencyInfoEntity?>

    @Query("SELECT * FROM emergency_info WHERE id = 1")
    suspend fun getEmergencyInfoSync(): EmergencyInfoEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEmergencyInfo(emergency: EmergencyInfoEntity)

    @Query("SELECT * FROM offline_messages ORDER BY timestamp DESC")
    fun getAllMessagesFlow(): Flow<List<OfflineMessageEntity>>

    @Query("SELECT * FROM offline_messages ORDER BY timestamp ASC")
    suspend fun getAllMessagesSync(): List<OfflineMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: OfflineMessageEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessageIgnore(message: OfflineMessageEntity): Long

    @Query("UPDATE offline_messages SET status = :status, isEncrypted = :isEncrypted WHERE id = :id")
    suspend fun updateMessageStatusAndEncryption(id: String, status: String, isEncrypted: Boolean)

    @Query("UPDATE offline_messages SET status = :status WHERE id = :id")
    suspend fun updateMessageStatus(id: String, status: String)

    @Query("DELETE FROM offline_messages WHERE id = :id")
    suspend fun deleteMessage(id: String)

    @Query("DELETE FROM offline_messages")
    suspend fun clearMessages()

    @Query("SELECT * FROM relay_packets ORDER BY createdAt DESC")
    fun getRelayPacketsFlow(): Flow<List<RelayPacketEntity>>

    @Query("SELECT * FROM relay_packets WHERE ttlHops > 0")
    suspend fun getActiveRelayPacketsSync(): List<RelayPacketEntity>

    @Query("SELECT COUNT(*) FROM relay_packets")
    suspend fun getRelayPacketCountSync(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRelayPacket(packet: RelayPacketEntity): Long

    @Query("UPDATE relay_packets SET ttlHops = :ttl, status = :status WHERE packetId = :packetId")
    suspend fun updateRelayPacket(packetId: String, ttl: Int, status: String)

    @Query("DELETE FROM relay_packets WHERE packetId = :packetId")
    suspend fun deleteRelayPacket(packetId: String)

    @Query("DELETE FROM relay_packets WHERE packetId NOT IN (SELECT packetId FROM relay_packets ORDER BY createdAt DESC LIMIT :keepCount)")
    suspend fun trimRelayPackets(keepCount: Int)

    @Query("DELETE FROM relay_packets")
    suspend fun clearRelayPackets()

    @Query("SELECT * FROM trust_endorsements ORDER BY timestamp DESC")
    fun getAllEndorsementsFlow(): Flow<List<TrustEndorsementEntity>>

    @Query("SELECT * FROM trust_endorsements ORDER BY timestamp DESC")
    suspend fun getAllEndorsementsSync(): List<TrustEndorsementEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEndorsement(endorsement: TrustEndorsementEntity)

    @Query("DELETE FROM trust_endorsements WHERE id = :id")
    suspend fun deleteEndorsement(id: String)

    @Query("DELETE FROM trust_endorsements")
    suspend fun clearEndorsements()

    @Query("SELECT * FROM recovery_backup WHERE id = 1")
    fun getRecoveryBackupFlow(): Flow<RecoveryBackupEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRecoveryBackup(backup: RecoveryBackupEntity)

    @Transaction
    suspend fun restoreFullSnapshot(
        identity: LocalIdentityEntity,
        family: FamilyGroupEntity?,
        emergency: EmergencyInfoEntity?,
        endorsements: List<TrustEndorsementEntity>,
        chatMessages: List<FamilyChatMessageEntity>
    ) {
        clearIdentity()
        clearFamilyGroups()
        clearPendingInvites()
        clearFamilyChatMessages()
        clearEndorsements()
        clearRelayPackets()

        insertIdentity(identity)
        if (family != null) insertFamilyGroup(family)
        if (emergency != null) insertEmergencyInfo(emergency)
        endorsements.forEach { insertEndorsement(it) }
        chatMessages.forEach { insertFamilyChatMessage(it) }
    }
}
