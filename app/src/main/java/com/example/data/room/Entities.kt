package com.example.data.room

import androidx.room.Entity
import androidx.room.PrimaryKey
import org.json.JSONArray
import org.json.JSONObject

@Entity(tableName = "local_identity")
data class LocalIdentityEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val bio: String,
    val publicKeyHex: String,
    val recoveryPhrase: String,
    val createdAt: Long,
    val privateKeyEncrypted: String = ""
)

@Entity(tableName = "family_group")
data class FamilyGroupEntity(
    @PrimaryKey val id: String,
    val familyName: String,
    val adminName: String,
    val inviteCode: String,
    val membersJson: String,
    val announcement: String,
    val updatedAt: Long,
    val groupKeyEncrypted: String = ""
)

enum class MemberStatus(val label: String) {
    SELF("You • On this phone"),
    PAIRED("Paired • Encrypted"),
    INVITE_SENT("Invite sent — waiting for reply"),
    SAVED_LOCAL("Saved locally — not paired yet");

    companion object {
        fun fromName(value: String): MemberStatus =
            entries.firstOrNull { it.name == value } ?: SAVED_LOCAL
    }
}

data class FamilyMember(
    val id: String,
    val name: String,
    val role: String = "",
    val identityId: String = "",
    val status: MemberStatus = MemberStatus.SAVED_LOCAL,
    val addedAt: Long = 0L,
    val publicKeyHex: String = "",
    val verifiedInPerson: Boolean = false
) {
    val hasEncryptionKey: Boolean get() = publicKeyHex.isNotBlank()
}

object FamilyMemberCodec {
    fun parse(json: String?): List<FamilyMember> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(json)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.opt(i)
                    when (item) {
                        is JSONObject -> {
                            add(
                                FamilyMember(
                                    id = item.optString("id", "member_$i"),
                                    name = item.optString("name", "").trim(),
                                    role = item.optString("role", "").trim(),
                                    identityId = item.optString("identityId", "").trim(),
                                    status = MemberStatus.fromName(
                                        item.optString("status", MemberStatus.SAVED_LOCAL.name)
                                    ),
                                    addedAt = item.optLong("addedAt", 0L),
                                    publicKeyHex = item.optString("publicKeyHex", "").trim(),
                                    verifiedInPerson = item.optBoolean("verifiedInPerson", false)
                                )
                            )
                        }
                        is String -> {
                            val trimmed = item.trim()
                            if (trimmed.isNotEmpty()) {
                                val isAdmin = trimmed.endsWith("(Admin)")
                                val cleanName = trimmed.removeSuffix("(Admin)").trim()
                                add(
                                    FamilyMember(
                                        id = if (isAdmin) "self" else "legacy_$i",
                                        name = cleanName.ifEmpty { trimmed },
                                        role = if (isAdmin) "Admin" else "",
                                        status = if (isAdmin) MemberStatus.SELF else MemberStatus.SAVED_LOCAL
                                    )
                                )
                            }
                        }
                    }
                }
            }.filter { it.name.isNotBlank() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun encode(members: List<FamilyMember>): String {
        val array = JSONArray()
        members.forEach { member ->
            array.put(
                JSONObject().apply {
                    put("id", member.id)
                    put("name", member.name)
                    put("role", member.role)
                    put("identityId", member.identityId)
                    put("status", member.status.name)
                    put("addedAt", member.addedAt)
                    put("publicKeyHex", member.publicKeyHex)
                    put("verifiedInPerson", member.verifiedInPerson)
                }
            )
        }
        return array.toString()
    }
}

@Entity(tableName = "pending_family_invites")
data class PendingFamilyInviteEntity(
    @PrimaryKey val id: String,
    val familyId: String,
    val familyName: String,
    val inviteCode: String,
    val senderName: String,
    val senderIdentityId: String,
    val senderDeviceAddress: String,
    val timestamp: Long,
    val senderPublicKeyHex: String = "",
    val groupKeyEncrypted: String = "",
    val announcement: String = "",
    val membersJson: String = ""
)

@Entity(tableName = "family_chat_messages")
data class FamilyChatMessageEntity(
    @PrimaryKey val id: String,
    val senderName: String,
    val messageText: String,
    val timestamp: Long,
    val isFromMe: Boolean,
    val deliveryStatus: String = DELIVERY_SAVED_LOCAL,
    val senderId: String = "",
    val isEncrypted: Boolean = false
) {
    companion object {
        const val DELIVERY_SAVED_LOCAL = "SAVED_LOCAL"
        const val DELIVERY_SENT = "SENT"
        const val DELIVERY_DELIVERED = "DELIVERED"
        const val DELIVERY_RECEIVED = "RECEIVED"
    }
}

@Entity(tableName = "emergency_info")
data class EmergencyInfoEntity(
    @PrimaryKey val id: Long = 1L,
    val contactsJson: String,
    val medicalNotes: String,
    val meetingPoint: String,
    val safetyInstructions: String
)

@Entity(tableName = "offline_messages")
data class OfflineMessageEntity(
    @PrimaryKey val id: String,
    val recipientName: String,
    val messageText: String,
    val timestamp: Long,
    val status: String,
    val isEncrypted: Boolean,
    val senderId: String = "",
    val senderName: String = "",
    val recipientId: String = "",
    val isIncoming: Boolean = false
)

@Entity(tableName = "relay_packets")
data class RelayPacketEntity(
    @PrimaryKey val packetId: String,
    val destinationHash: String,
    val payload: String,
    val ttlHops: Int,
    val status: String,
    val createdAt: Long
)

@Entity(tableName = "trust_endorsements")
data class TrustEndorsementEntity(
    @PrimaryKey val id: String,
    val peerName: String,
    val peerIdentityId: String,
    val trustLevel: String,
    val signatureHex: String,
    val timestamp: Long,
    val peerPublicKeyHex: String = ""
)

@Entity(tableName = "recovery_backup")
data class RecoveryBackupEntity(
    @PrimaryKey val id: Long = 1L,
    val lastBackupTimestamp: Long,
    val backupStatus: String
)
