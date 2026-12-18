package com.example.data.repository

import com.example.data.crypto.IdentityCrypto
import com.example.data.room.EmergencyInfoEntity
import com.example.data.room.FamilyChatMessageEntity
import com.example.data.room.FamilyGroupEntity
import com.example.data.room.LocalIdentityEntity
import com.example.data.room.TrustEndorsementEntity
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class DecryptedBackupSnapshot(
    val identity: LocalIdentityEntity,
    val plainRecoveryPhrase: String,
    val plainPrivateKeyBase64: String,
    val family: FamilyGroupEntity?,
    val plainGroupKeyBase64: String,
    val emergency: EmergencyInfoEntity?,
    val endorsements: List<TrustEndorsementEntity>,
    val chatMessages: List<FamilyChatMessageEntity>
)

object BackupCodec {
    private const val SNAPSHOT_VERSION = 2

    fun encodeSnapshot(
        identity: LocalIdentityEntity,
        plainRecoveryPhrase: String,
        plainPrivateKeyBase64: String,
        family: FamilyGroupEntity?,
        plainGroupKeyBase64: String,
        emergency: EmergencyInfoEntity?,
        endorsements: List<TrustEndorsementEntity>,
        chatMessages: List<FamilyChatMessageEntity>
    ): String {
        return JSONObject().apply {
            put("version", SNAPSHOT_VERSION)
            put("exportedAt", System.currentTimeMillis())
            put("identity", JSONObject().apply {
                put("id", identity.id)
                put("displayName", identity.displayName)
                put("bio", identity.bio)
                put("publicKeyHex", identity.publicKeyHex)
                put("privateKeyBase64", plainPrivateKeyBase64)
                put("recoveryPhrase", plainRecoveryPhrase)
                put("createdAt", identity.createdAt)
            })
            if (family != null) {
                put("family", JSONObject().apply {
                    put("id", family.id)
                    put("familyName", family.familyName)
                    put("adminName", family.adminName)
                    put("inviteCode", family.inviteCode)
                    put("membersJson", family.membersJson)
                    put("announcement", family.announcement)
                    put("groupKeyBase64", plainGroupKeyBase64)
                    put("updatedAt", family.updatedAt)
                })
            }
            if (emergency != null) {
                put("emergency", JSONObject().apply {
                    put("contacts", emergency.contactsJson)
                    put("medicalNotes", emergency.medicalNotes)
                    put("meetingPoint", emergency.meetingPoint)
                    put("instructions", emergency.safetyInstructions)
                })
            }
            put("endorsements", JSONArray().apply {
                endorsements.forEach { e ->
                    put(JSONObject().apply {
                        put("id", e.id)
                        put("peerName", e.peerName)
                        put("peerIdentityId", e.peerIdentityId)
                        put("peerPublicKeyHex", e.peerPublicKeyHex)
                        put("trustLevel", e.trustLevel)
                        put("signatureHex", e.signatureHex)
                        put("timestamp", e.timestamp)
                    })
                }
            })
            put("chatMessages", JSONArray().apply {
                chatMessages.forEach { m ->
                    put(JSONObject().apply {
                        put("id", m.id)
                        put("senderId", m.senderId)
                        put("senderName", m.senderName)
                        put("messageText", m.messageText)
                        put("timestamp", m.timestamp)
                        put("isFromMe", m.isFromMe)
                        put("deliveryStatus", m.deliveryStatus)
                        put("isEncrypted", m.isEncrypted)
                    })
                }
            })
        }.toString()
    }

    fun decodeSnapshot(plainJson: String): DecryptedBackupSnapshot? {
        return try {
            val root = JSONObject(plainJson)
            val idObj = root.optJSONObject("identity") ?: return null
            val displayName = idObj.optString("displayName").trim().take(60)
            val bio = idObj.optString("bio").trim().take(120)
            val phrase = idObj.optString("recoveryPhrase").trim()
            if (displayName.isEmpty()) return null

            var id = idObj.optString("id").trim()
            var pubHex = idObj.optString("publicKeyHex").trim()
            var privB64 = idObj.optString("privateKeyBase64").trim()

            // Re-derive valid P-256 keypair if importing an older backup without private key
            if (!IdentityCrypto.isValidPublicKeyHex(pubHex) || IdentityCrypto.loadPrivateKey(privB64) == null) {
                val derived = if (IdentityCrypto.countRecoveryWords(phrase) >= IdentityCrypto.RECOVERY_WORD_COUNT) {
                    IdentityCrypto.deriveIdentityFromPhrase(phrase)
                } else {
                    IdentityCrypto.generateNewIdentity()
                }
                id = derived.identityId
                pubHex = derived.publicKeyHex
                privB64 = derived.privateKeyPkcs8Base64
            }
            if (id.isEmpty()) {
                id = IdentityCrypto.deriveIdentityId(IdentityCrypto.fromHex(pubHex))
            }

            val identity = LocalIdentityEntity(
                id = id,
                displayName = displayName,
                bio = bio,
                publicKeyHex = pubHex,
                recoveryPhrase = "",
                createdAt = idObj.optLong("createdAt", System.currentTimeMillis()),
                privateKeyEncrypted = ""
            )

            val famObj = root.optJSONObject("family")
            var plainGroupKey = ""
            val family = if (famObj != null) {
                val candidateKey = famObj.optString("groupKeyBase64").trim()
                if (IdentityCrypto.isValidGroupKey(candidateKey)) {
                    plainGroupKey = candidateKey
                }
                FamilyGroupEntity(
                    id = famObj.optString("id").trim().ifEmpty { UUID.randomUUID().toString() },
                    familyName = famObj.optString("familyName").trim().ifEmpty { "$displayName's Family" },
                    adminName = famObj.optString("adminName").trim().ifEmpty { displayName },
                    inviteCode = famObj.optString("inviteCode").trim(),
                    membersJson = famObj.optString("membersJson", "[]"),
                    announcement = famObj.optString("announcement").trim(),
                    updatedAt = famObj.optLong("updatedAt", System.currentTimeMillis()),
                    groupKeyEncrypted = ""
                )
            } else {
                null
            }

            val emObj = root.optJSONObject("emergency")
            val emergency = if (emObj != null) {
                EmergencyInfoEntity(
                    id = 1L,
                    contactsJson = emObj.optString("contacts"),
                    medicalNotes = emObj.optString("medicalNotes"),
                    meetingPoint = emObj.optString("meetingPoint"),
                    safetyInstructions = emObj.optString("instructions")
                )
            } else {
                null
            }

            val endArr = root.optJSONArray("endorsements") ?: JSONArray()
            val endorsements = buildList {
                for (i in 0 until minOf(endArr.length(), 500)) {
                    val o = endArr.optJSONObject(i) ?: continue
                    val pName = o.optString("peerName").trim()
                    val pId = o.optString("peerIdentityId").trim()
                    if (pName.isEmpty() || pId.isEmpty()) continue
                    val pk = o.optString("peerPublicKeyHex").trim()
                    add(
                        TrustEndorsementEntity(
                            id = o.optString("id").trim().ifEmpty { UUID.randomUUID().toString() },
                            peerName = pName,
                            peerIdentityId = pId,
                            peerPublicKeyHex = if (IdentityCrypto.isValidPublicKeyHex(pk)) pk else "",
                            trustLevel = o.optString("trustLevel", "Checked in person"),
                            signatureHex = o.optString("signatureHex"),
                            timestamp = o.optLong("timestamp", System.currentTimeMillis())
                        )
                    )
                }
            }

            val msgArr = root.optJSONArray("chatMessages") ?: JSONArray()
            val chatMessages = buildList {
                for (i in 0 until minOf(msgArr.length(), 500)) {
                    val o = msgArr.optJSONObject(i) ?: continue
                    val text = o.optString("messageText").trim()
                    if (text.isEmpty()) continue
                    add(
                        FamilyChatMessageEntity(
                            id = o.optString("id").trim().ifEmpty { UUID.randomUUID().toString() },
                            senderId = o.optString("senderId").trim(),
                            senderName = o.optString("senderName").trim().ifEmpty { "Member" },
                            messageText = text,
                            timestamp = o.optLong("timestamp", System.currentTimeMillis()),
                            isFromMe = o.optBoolean("isFromMe", false),
                            deliveryStatus = o.optString("deliveryStatus", FamilyChatMessageEntity.DELIVERY_SAVED_LOCAL),
                            isEncrypted = o.optBoolean("isEncrypted", false)
                        )
                    )
                }
            }

            DecryptedBackupSnapshot(
                identity = identity,
                plainRecoveryPhrase = phrase,
                plainPrivateKeyBase64 = privB64,
                family = family,
                plainGroupKeyBase64 = plainGroupKey,
                emergency = emergency,
                endorsements = endorsements,
                chatMessages = chatMessages
            )
        } catch (_: Exception) {
            null
        }
    }
}
