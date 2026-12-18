package com.example.data.transport

import com.example.data.crypto.E2eeCrypto
import org.json.JSONArray
import org.json.JSONObject

data class PeerSummary(
    val identityId: String,
    val displayName: String,
    val publicKeyHex: String,
    val familyIdHash: String = ""
)

sealed class P2pPacket {
    abstract fun toJsonLine(): String

    data class Hello(
        val senderId: String,
        val senderName: String,
        val publicKeyHex: String,
        val familyIdHash: String,
        val timestamp: Long,
        val signatureBase64: String,
        val requiresReply: Boolean,
        val appVersionCode: Long = 0L,
        val appVersionName: String = "",
        val canShareApk: Boolean = false
    ) : P2pPacket() {
        override fun toJsonLine(): String = JSONObject().apply {
            put("v", PROTOCOL_VERSION)
            put("type", TYPE_HELLO)
            put("senderId", senderId)
            put("senderName", senderName.take(60))
            put("publicKeyHex", publicKeyHex)
            put("familyIdHash", familyIdHash)
            put("timestamp", timestamp)
            put("sig", signatureBase64)
            put("reply", requiresReply)
            if (appVersionCode > 0L) put("verCode", appVersionCode)
            if (appVersionName.isNotBlank()) put("verName", appVersionName.take(24))
            if (canShareApk) put("shareApk", true)
        }.toString()
    }

    data class PeerDirectory(
        val senderId: String,
        val peers: List<PeerSummary>
    ) : P2pPacket() {
        override fun toJsonLine(): String = JSONObject().apply {
            put("v", PROTOCOL_VERSION)
            put("type", TYPE_PEER_LIST)
            put("senderId", senderId)
            put("peers", JSONArray().apply {
                peers.forEach { peer ->
                    put(JSONObject().apply {
                        put("id", peer.identityId)
                        put("n", peer.displayName.take(60))
                        put("pk", peer.publicKeyHex)
                        put("fh", peer.familyIdHash)
                    })
                }
            })
        }.toString()
    }

    data class FamilyInvite(
        val inviteId: String,
        val targetId: String,
        val senderId: String,
        val senderName: String,
        val senderPublicKeyHex: String,
        val box: E2eeCrypto.SealedBox
    ) : P2pPacket() {
        override fun toJsonLine(): String = JSONObject().apply {
            put("v", PROTOCOL_VERSION)
            put("type", TYPE_FAMILY_INVITE)
            put("inviteId", inviteId)
            put("targetId", targetId)
            put("senderId", senderId)
            put("senderName", senderName.take(60))
            put("senderPublicKeyHex", senderPublicKeyHex)
            put("box", box.toJson())
        }.toString()
    }

    data class FamilyAccept(
        val inviteId: String,
        val targetId: String,
        val senderId: String,
        val senderName: String,
        val senderPublicKeyHex: String,
        val box: E2eeCrypto.SealedBox
    ) : P2pPacket() {
        override fun toJsonLine(): String = JSONObject().apply {
            put("v", PROTOCOL_VERSION)
            put("type", TYPE_FAMILY_ACCEPT)
            put("inviteId", inviteId)
            put("targetId", targetId)
            put("senderId", senderId)
            put("senderName", senderName.take(60))
            put("senderPublicKeyHex", senderPublicKeyHex)
            put("box", box.toJson())
        }.toString()
    }

    data class FamilyDecline(
        val inviteId: String,
        val targetId: String,
        val senderId: String,
        val senderName: String
    ) : P2pPacket() {
        override fun toJsonLine(): String = JSONObject().apply {
            put("v", PROTOCOL_VERSION)
            put("type", TYPE_FAMILY_DECLINE)
            put("inviteId", inviteId)
            put("targetId", targetId)
            put("senderId", senderId)
            put("senderName", senderName.take(60))
        }.toString()
    }

    data class FamilySync(
        val syncId: String,
        val familyId: String,
        val senderId: String,
        val senderPublicKeyHex: String,
        val envelope: E2eeCrypto.GroupEnvelope
    ) : P2pPacket() {
        override fun toJsonLine(): String = JSONObject().apply {
            put("v", PROTOCOL_VERSION)
            put("type", TYPE_FAMILY_SYNC)
            put("syncId", syncId)
            put("familyId", familyId)
            put("senderId", senderId)
            put("senderPublicKeyHex", senderPublicKeyHex)
            put("env", envelope.toJson())
        }.toString()
    }

    data class FamilyChat(
        val messageId: String,
        val familyId: String,
        val senderId: String,
        val senderPublicKeyHex: String,
        val timestamp: Long,
        val envelope: E2eeCrypto.GroupEnvelope
    ) : P2pPacket() {
        override fun toJsonLine(): String = JSONObject().apply {
            put("v", PROTOCOL_VERSION)
            put("type", TYPE_FAMILY_CHAT)
            put("messageId", messageId)
            put("familyId", familyId)
            put("senderId", senderId)
            put("senderPublicKeyHex", senderPublicKeyHex)
            put("timestamp", timestamp)
            put("env", envelope.toJson())
        }.toString()
    }

    data class ChatAck(
        val messageId: String,
        val targetId: String,
        val senderId: String
    ) : P2pPacket() {
        override fun toJsonLine(): String = JSONObject().apply {
            put("v", PROTOCOL_VERSION)
            put("type", TYPE_CHAT_ACK)
            put("messageId", messageId)
            put("targetId", targetId)
            put("senderId", senderId)
        }.toString()
    }

    data class DirectMessage(
        val messageId: String,
        val targetId: String,
        val destinationHash: String,
        val senderId: String,
        val senderPublicKeyHex: String,
        val timestamp: Long,
        val box: E2eeCrypto.SealedBox
    ) : P2pPacket() {
        override fun toJsonLine(): String = JSONObject().apply {
            put("v", PROTOCOL_VERSION)
            put("type", TYPE_DIRECT_MSG)
            put("messageId", messageId)
            put("targetId", targetId)
            put("destinationHash", destinationHash)
            put("senderId", senderId)
            put("senderPublicKeyHex", senderPublicKeyHex)
            put("timestamp", timestamp)
            put("box", box.toJson())
        }.toString()
    }

    data class DirectAck(
        val messageId: String,
        val targetId: String,
        val senderId: String
    ) : P2pPacket() {
        override fun toJsonLine(): String = JSONObject().apply {
            put("v", PROTOCOL_VERSION)
            put("type", TYPE_DIRECT_ACK)
            put("messageId", messageId)
            put("targetId", targetId)
            put("senderId", senderId)
        }.toString()
    }

    data class RelayForward(
        val packetId: String,
        val destinationHash: String,
        val payloadJson: String,
        val ttlHops: Int
    ) : P2pPacket() {
        override fun toJsonLine(): String = JSONObject().apply {
            put("v", PROTOCOL_VERSION)
            put("type", TYPE_RELAY)
            put("packetId", packetId)
            put("destinationHash", destinationHash)
            put("payload", payloadJson)
            put("ttlHops", ttlHops)
        }.toString()
    }

    data class Ping(val senderId: String) : P2pPacket() {
        override fun toJsonLine(): String = JSONObject().apply {
            put("v", PROTOCOL_VERSION)
            put("type", TYPE_PING)
            put("senderId", senderId)
        }.toString()
    }

    data class Pong(val senderId: String) : P2pPacket() {
        override fun toJsonLine(): String = JSONObject().apply {
            put("v", PROTOCOL_VERSION)
            put("type", TYPE_PONG)
            put("senderId", senderId)
        }.toString()
    }

    data class AppUpdateRequest(
        val requestId: String,
        val targetId: String,
        val senderId: String
    ) : P2pPacket() {
        override fun toJsonLine(): String = JSONObject().apply {
            put("v", PROTOCOL_VERSION)
            put("type", TYPE_APP_UPDATE_REQ)
            put("requestId", requestId.take(64))
            put("targetId", targetId.take(64))
            put("senderId", senderId.take(64))
        }.toString()
    }

    data class AppUpdateOffer(
        val requestId: String,
        val targetId: String,
        val senderId: String,
        val senderPublicKeyHex: String,
        val versionCode: Long,
        val versionName: String,
        val sizeBytes: Long,
        val apkSha256: String,
        val token: String,
        val port: Int,
        val error: String = "",
        val signatureBase64: String
    ) : P2pPacket() {
        override fun toJsonLine(): String = JSONObject().apply {
            put("v", PROTOCOL_VERSION)
            put("type", TYPE_APP_UPDATE_OFFER)
            put("requestId", requestId.take(64))
            put("targetId", targetId.take(64))
            put("senderId", senderId.take(64))
            put("senderPublicKeyHex", senderPublicKeyHex)
            put("verCode", versionCode)
            put("verName", versionName.take(24))
            put("size", sizeBytes)
            put("sha256", apkSha256.take(64))
            put("token", token.take(64))
            put("port", port)
            if (error.isNotBlank()) put("err", error.take(160))
            put("sig", signatureBase64)
        }.toString()
    }

    companion object {
        const val PROTOCOL_VERSION = 2
        const val TYPE_HELLO = "HELLO"
        const val TYPE_PEER_LIST = "PEER_LIST"
        const val TYPE_FAMILY_INVITE = "FAMILY_INVITE"
        const val TYPE_FAMILY_ACCEPT = "FAMILY_ACCEPT"
        const val TYPE_FAMILY_DECLINE = "FAMILY_DECLINE"
        const val TYPE_FAMILY_SYNC = "FAMILY_SYNC"
        const val TYPE_FAMILY_CHAT = "FAMILY_CHAT"
        const val TYPE_CHAT_ACK = "CHAT_ACK"
        const val TYPE_DIRECT_MSG = "DIRECT_MSG"
        const val TYPE_DIRECT_ACK = "DIRECT_ACK"
        const val TYPE_RELAY = "RELAY"
        const val TYPE_PING = "PING"
        const val TYPE_PONG = "PONG"
        const val TYPE_APP_UPDATE_REQ = "APP_UPDATE_REQ"
        const val TYPE_APP_UPDATE_OFFER = "APP_UPDATE_OFFER"

        fun helloSignatureInput(
            senderId: String,
            senderName: String,
            publicKeyHex: String,
            familyIdHash: String,
            timestamp: Long
        ): ByteArray = "nosignal-hello-v2:$senderId:${senderName.take(60)}:$publicKeyHex:$familyIdHash:$timestamp"
            .toByteArray(Charsets.UTF_8)

        fun appUpdateOfferSignatureInput(
            requestId: String,
            targetId: String,
            senderId: String,
            versionCode: Long,
            versionName: String,
            sizeBytes: Long,
            apkSha256: String,
            token: String,
            port: Int,
            error: String
        ): ByteArray = "nosignal-update-offer-v1:$requestId:$targetId:$senderId:$versionCode:${versionName.take(24)}:$sizeBytes:$apkSha256:$token:$port:${error.take(160)}"
            .toByteArray(Charsets.UTF_8)

        fun parse(line: String): P2pPacket? {
            if (line.isBlank() || !line.trimStart().startsWith("{")) return null
            return try {
                val obj = JSONObject(line)
                when (obj.optString("type")) {
                    TYPE_HELLO -> {
                        val pk = obj.optString("publicKeyHex").trim()
                        val sig = obj.optString("sig").trim()
                        val id = obj.optString("senderId").trim()
                        if (id.isEmpty() || pk.isEmpty() || sig.isEmpty()) return null
                        Hello(
                            senderId = id,
                            senderName = obj.optString("senderName").trim().take(60),
                            publicKeyHex = pk,
                            familyIdHash = obj.optString("familyIdHash").trim().take(32),
                            timestamp = obj.optLong("timestamp", 0L),
                            signatureBase64 = sig,
                            requiresReply = obj.optBoolean("reply", false),
                            appVersionCode = obj.optLong("verCode", 0L).coerceAtLeast(0L),
                            appVersionName = obj.optString("verName").trim().take(24),
                            canShareApk = obj.optBoolean("shareApk", false)
                        )
                    }

                    TYPE_PEER_LIST -> {
                        val arr = obj.optJSONArray("peers") ?: JSONArray()
                        val peers = buildList {
                            for (i in 0 until minOf(arr.length(), 64)) {
                                val item = arr.optJSONObject(i) ?: continue
                                val id = item.optString("id").trim()
                                val pk = item.optString("pk").trim()
                                if (id.isNotEmpty() && pk.isNotEmpty()) {
                                    add(
                                        PeerSummary(
                                            identityId = id,
                                            displayName = item.optString("n").trim().take(60),
                                            publicKeyHex = pk,
                                            familyIdHash = item.optString("fh").trim().take(32)
                                        )
                                    )
                                }
                            }
                        }
                        PeerDirectory(
                            senderId = obj.optString("senderId").trim(),
                            peers = peers
                        )
                    }

                    TYPE_FAMILY_INVITE -> {
                        val box = E2eeCrypto.SealedBox.fromJson(obj.optJSONObject("box")) ?: return null
                        FamilyInvite(
                            inviteId = obj.optString("inviteId").trim(),
                            targetId = obj.optString("targetId").trim(),
                            senderId = obj.optString("senderId").trim(),
                            senderName = obj.optString("senderName").trim().take(60),
                            senderPublicKeyHex = obj.optString("senderPublicKeyHex").trim(),
                            box = box
                        )
                    }

                    TYPE_FAMILY_ACCEPT -> {
                        val box = E2eeCrypto.SealedBox.fromJson(obj.optJSONObject("box")) ?: return null
                        FamilyAccept(
                            inviteId = obj.optString("inviteId").trim(),
                            targetId = obj.optString("targetId").trim(),
                            senderId = obj.optString("senderId").trim(),
                            senderName = obj.optString("senderName").trim().take(60),
                            senderPublicKeyHex = obj.optString("senderPublicKeyHex").trim(),
                            box = box
                        )
                    }

                    TYPE_FAMILY_DECLINE -> FamilyDecline(
                        inviteId = obj.optString("inviteId").trim(),
                        targetId = obj.optString("targetId").trim(),
                        senderId = obj.optString("senderId").trim(),
                        senderName = obj.optString("senderName").trim().take(60)
                    )

                    TYPE_FAMILY_SYNC -> {
                        val env = E2eeCrypto.GroupEnvelope.fromJson(obj.optJSONObject("env")) ?: return null
                        FamilySync(
                            syncId = obj.optString("syncId").trim(),
                            familyId = obj.optString("familyId").trim(),
                            senderId = obj.optString("senderId").trim(),
                            senderPublicKeyHex = obj.optString("senderPublicKeyHex").trim(),
                            envelope = env
                        )
                    }

                    TYPE_FAMILY_CHAT -> {
                        val env = E2eeCrypto.GroupEnvelope.fromJson(obj.optJSONObject("env")) ?: return null
                        FamilyChat(
                            messageId = obj.optString("messageId").trim(),
                            familyId = obj.optString("familyId").trim(),
                            senderId = obj.optString("senderId").trim(),
                            senderPublicKeyHex = obj.optString("senderPublicKeyHex").trim(),
                            timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                            envelope = env
                        )
                    }

                    TYPE_CHAT_ACK -> ChatAck(
                        messageId = obj.optString("messageId").trim(),
                        targetId = obj.optString("targetId").trim(),
                        senderId = obj.optString("senderId").trim()
                    )

                    TYPE_DIRECT_MSG -> {
                        val box = E2eeCrypto.SealedBox.fromJson(obj.optJSONObject("box")) ?: return null
                        DirectMessage(
                            messageId = obj.optString("messageId").trim(),
                            targetId = obj.optString("targetId").trim(),
                            destinationHash = obj.optString("destinationHash").trim(),
                            senderId = obj.optString("senderId").trim(),
                            senderPublicKeyHex = obj.optString("senderPublicKeyHex").trim(),
                            timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                            box = box
                        )
                    }

                    TYPE_DIRECT_ACK -> DirectAck(
                        messageId = obj.optString("messageId").trim(),
                        targetId = obj.optString("targetId").trim(),
                        senderId = obj.optString("senderId").trim()
                    )

                    TYPE_RELAY -> RelayForward(
                        packetId = obj.optString("packetId").trim(),
                        destinationHash = obj.optString("destinationHash").trim().take(32),
                        payloadJson = obj.optString("payload"),
                        ttlHops = obj.optInt("ttlHops", 0).coerceIn(0, 5)
                    )

                    TYPE_PING -> Ping(obj.optString("senderId").trim())
                    TYPE_PONG -> Pong(obj.optString("senderId").trim())

                    TYPE_APP_UPDATE_REQ -> AppUpdateRequest(
                        requestId = obj.optString("requestId").trim().take(64),
                        targetId = obj.optString("targetId").trim().take(64),
                        senderId = obj.optString("senderId").trim().take(64)
                    )

                    TYPE_APP_UPDATE_OFFER -> AppUpdateOffer(
                        requestId = obj.optString("requestId").trim().take(64),
                        targetId = obj.optString("targetId").trim().take(64),
                        senderId = obj.optString("senderId").trim().take(64),
                        senderPublicKeyHex = obj.optString("senderPublicKeyHex").trim(),
                        versionCode = obj.optLong("verCode", 0L).coerceAtLeast(0L),
                        versionName = obj.optString("verName").trim().take(24),
                        sizeBytes = obj.optLong("size", 0L).coerceAtLeast(0L),
                        apkSha256 = obj.optString("sha256").trim().lowercase().take(64),
                        token = obj.optString("token").trim().lowercase().take(64),
                        port = obj.optInt("port", 0),
                        error = obj.optString("err").trim().take(160),
                        signatureBase64 = obj.optString("sig").trim()
                    )

                    else -> null
                }
            } catch (_: Exception) {
                null
            }
        }
    }
}
