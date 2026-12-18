package com.example.data.crypto

import org.json.JSONObject

sealed class QrPayload {
    abstract fun encode(): String

    data class Contact(
        val identityId: String,
        val displayName: String,
        val publicKeyHex: String
    ) : QrPayload() {
        override fun encode(): String = JSONObject().apply {
            put("ns", 1)
            put("t", "id")
            put("id", identityId)
            put("n", displayName.take(60))
            put("pk", publicKeyHex)
        }.toString()
    }

    data class FamilyInvite(
        val familyId: String,
        val familyName: String,
        val inviteCode: String,
        val groupKeyBase64: String,
        val inviterId: String,
        val inviterName: String,
        val inviterPublicKeyHex: String
    ) : QrPayload() {
        override fun encode(): String = JSONObject().apply {
            put("ns", 1)
            put("t", "fam")
            put("fid", familyId)
            put("fn", familyName.take(60))
            put("c", inviteCode)
            put("gk", groupKeyBase64)
            put("id", inviterId)
            put("n", inviterName.take(60))
            put("pk", inviterPublicKeyHex)
        }.toString()
    }

    companion object {
        fun parse(raw: String): QrPayload? {
            val trimmed = raw.trim()
            if (trimmed.length > 4096 || !trimmed.startsWith("{")) return null
            return try {
                val obj = JSONObject(trimmed)
                if (obj.optInt("ns") != 1) return null
                when (obj.optString("t")) {
                    "id" -> {
                        val id = obj.optString("id").trim()
                        val name = obj.optString("n").trim()
                        val pk = obj.optString("pk").trim()
                        if (id.isEmpty() || name.isEmpty() || !IdentityCrypto.isValidPublicKeyHex(pk)) return null
                        Contact(id, name, pk)
                    }
                    "fam" -> {
                        val fid = obj.optString("fid").trim()
                        val fn = obj.optString("fn").trim()
                        val code = obj.optString("c").trim()
                        val gk = obj.optString("gk").trim()
                        val id = obj.optString("id").trim()
                        val name = obj.optString("n").trim()
                        val pk = obj.optString("pk").trim()
                        if (
                            fid.isEmpty() || fn.isEmpty() || code.isEmpty() ||
                            !IdentityCrypto.isValidGroupKey(gk) ||
                            id.isEmpty() || name.isEmpty() ||
                            !IdentityCrypto.isValidPublicKeyHex(pk)
                        ) return null
                        FamilyInvite(fid, fn, code, gk, id, name, pk)
                    }
                    else -> null
                }
            } catch (_: Exception) {
                null
            }
        }
    }
}
