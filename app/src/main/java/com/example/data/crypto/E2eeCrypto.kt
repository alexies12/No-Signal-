package com.example.data.crypto

import org.json.JSONObject
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * End-to-end encryption primitives for offline peer-to-peer messaging,
 * family group chats, ECDSA authentication, and password-protected backups.
 *
 * - 1-to-1 envelopes: Hybrid ECDH (static-static || ephemeral-static on P-256)
 *   + HKDF-SHA256 + AES-256-GCM with AAD binding keys and context.
 * - Family group envelopes: 256-bit group key + AES-256-GCM with AAD + ECDSA signature.
 * - Portable backups: PBKDF2WithHmacSHA256 (120,000 iterations) + AES-256-GCM.
 */
object E2eeCrypto {

    private const val AES_GCM = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
    private const val SALT_BYTES = 16
    private const val BACKUP_KDF_ITERATIONS = 120_000
    const val MIN_BACKUP_PASSWORD_LENGTH = 8

    data class SealedBox(
        val ephemeralPublicKeyHex: String,
        val saltBase64: String,
        val ivBase64: String,
        val ciphertextBase64: String
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("v", 1)
            put("epk", ephemeralPublicKeyHex)
            put("s", saltBase64)
            put("iv", ivBase64)
            put("ct", ciphertextBase64)
        }

        companion object {
            fun fromJson(obj: JSONObject?): SealedBox? {
                if (obj == null) return null
                val epk = obj.optString("epk")
                val s = obj.optString("s")
                val iv = obj.optString("iv")
                val ct = obj.optString("ct")
                if (epk.isBlank() || s.isBlank() || iv.isBlank() || ct.isBlank()) return null
                return SealedBox(epk, s, iv, ct)
            }
        }
    }

    data class GroupEnvelope(
        val ivBase64: String,
        val ciphertextBase64: String,
        val signatureBase64: String
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("v", 1)
            put("iv", ivBase64)
            put("ct", ciphertextBase64)
            put("sig", signatureBase64)
        }

        companion object {
            fun fromJson(obj: JSONObject?): GroupEnvelope? {
                if (obj == null) return null
                val iv = obj.optString("iv")
                val ct = obj.optString("ct")
                val sig = obj.optString("sig")
                if (iv.isBlank() || ct.isBlank() || sig.isBlank()) return null
                return GroupEnvelope(iv, ct, sig)
            }
        }
    }

    fun encryptForPeer(
        plaintext: String,
        senderPrivateKey: PrivateKey,
        senderPublicKeyHex: String,
        recipientPublicKey: PublicKey,
        recipientPublicKeyHex: String,
        contextAad: String
    ): SealedBox {
        val ephemeral = IdentityCrypto.generateEphemeralKeyPair()
        val ephPubHex = IdentityCrypto.publicKeyToHex(ephemeral.public)

        val staticShared = ecdh(senderPrivateKey, recipientPublicKey)
        val ephShared = ecdh(ephemeral.private, recipientPublicKey)
        val ikm = staticShared + ephShared
        val salt = IdentityCrypto.randomBytes(SALT_BYTES)
        val info = "nosignal-peer-v1:$contextAad".toByteArray(Charsets.UTF_8)
        val aesKeyBytes = hkdfSha256(ikm, salt, info, 32)
        val iv = IdentityCrypto.randomBytes(GCM_IV_BYTES)
        val fullAad = buildPeerAad(contextAad, senderPublicKeyHex, recipientPublicKeyHex, ephPubHex)

        return try {
            val ct = aesGcmEncrypt(aesKeyBytes, iv, plaintext.toByteArray(Charsets.UTF_8), fullAad)
            SealedBox(
                ephemeralPublicKeyHex = ephPubHex,
                saltBase64 = IdentityCrypto.toBase64(salt),
                ivBase64 = IdentityCrypto.toBase64(iv),
                ciphertextBase64 = IdentityCrypto.toBase64(ct)
            )
        } finally {
            staticShared.fill(0)
            ephShared.fill(0)
            ikm.fill(0)
            aesKeyBytes.fill(0)
        }
    }

    fun decryptFromPeer(
        box: SealedBox,
        recipientPrivateKey: PrivateKey,
        recipientPublicKeyHex: String,
        senderPublicKey: PublicKey,
        senderPublicKeyHex: String,
        contextAad: String
    ): String? {
        val ephemeralPub = IdentityCrypto.loadPublicKey(box.ephemeralPublicKeyHex) ?: return null
        return try {
            val salt = IdentityCrypto.fromBase64(box.saltBase64)
            val iv = IdentityCrypto.fromBase64(box.ivBase64)
            val ct = IdentityCrypto.fromBase64(box.ciphertextBase64)
            if (iv.size != GCM_IV_BYTES || ct.size < 16) return null

            val staticShared = ecdh(recipientPrivateKey, senderPublicKey)
            val ephShared = ecdh(recipientPrivateKey, ephemeralPub)
            val ikm = staticShared + ephShared
            val info = "nosignal-peer-v1:$contextAad".toByteArray(Charsets.UTF_8)
            val aesKeyBytes = hkdfSha256(ikm, salt, info, 32)
            val fullAad = buildPeerAad(contextAad, senderPublicKeyHex, recipientPublicKeyHex, box.ephemeralPublicKeyHex)
            try {
                val plain = aesGcmDecrypt(aesKeyBytes, iv, ct, fullAad)
                String(plain, Charsets.UTF_8)
            } finally {
                staticShared.fill(0)
                ephShared.fill(0)
                ikm.fill(0)
                aesKeyBytes.fill(0)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun encryptForGroup(
        plaintext: String,
        groupKeyBase64: String,
        senderPrivateKey: PrivateKey,
        contextAad: String
    ): GroupEnvelope {
        val groupKey = IdentityCrypto.fromBase64(groupKeyBase64.trim())
        require(groupKey.size == 32) { "Group key must be 32 bytes" }
        val iv = IdentityCrypto.randomBytes(GCM_IV_BYTES)
        val aadBytes = "nosignal-group-v1:$contextAad".toByteArray(Charsets.UTF_8)
        return try {
            val ct = aesGcmEncrypt(groupKey, iv, plaintext.toByteArray(Charsets.UTF_8), aadBytes)
            val ivB64 = IdentityCrypto.toBase64(iv)
            val ctB64 = IdentityCrypto.toBase64(ct)
            val sigInput = "nosignal-group-sig-v1:$contextAad:$ivB64:$ctB64".toByteArray(Charsets.UTF_8)
            val sigB64 = IdentityCrypto.toBase64(signBytes(senderPrivateKey, sigInput))
            GroupEnvelope(ivB64, ctB64, sigB64)
        } finally {
            groupKey.fill(0)
        }
    }

    fun decryptFromGroup(
        envelope: GroupEnvelope,
        groupKeyBase64: String,
        senderPublicKey: PublicKey?,
        contextAad: String
    ): String? {
        return try {
            val groupKey = IdentityCrypto.fromBase64(groupKeyBase64.trim())
            if (groupKey.size != 32) return null
            val iv = IdentityCrypto.fromBase64(envelope.ivBase64)
            val ct = IdentityCrypto.fromBase64(envelope.ciphertextBase64)
            val sig = IdentityCrypto.fromBase64(envelope.signatureBase64)
            if (iv.size != GCM_IV_BYTES || ct.size < 16) return null

            if (senderPublicKey != null) {
                val sigInput = "nosignal-group-sig-v1:$contextAad:${envelope.ivBase64}:${envelope.ciphertextBase64}"
                    .toByteArray(Charsets.UTF_8)
                if (!verifyBytes(senderPublicKey, sigInput, sig)) return null
            }

            val aadBytes = "nosignal-group-v1:$contextAad".toByteArray(Charsets.UTF_8)
            try {
                String(aesGcmDecrypt(groupKey, iv, ct, aadBytes), Charsets.UTF_8)
            } finally {
                groupKey.fill(0)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun signBytes(privateKey: PrivateKey, data: ByteArray): ByteArray {
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(privateKey)
        signer.update(data)
        return signer.sign()
    }

    fun verifyBytes(publicKey: PublicKey, data: ByteArray, signature: ByteArray): Boolean {
        return try {
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(publicKey)
            verifier.update(data)
            verifier.verify(signature)
        } catch (_: Exception) {
            false
        }
    }

    fun encryptBackupWithPassword(plainJson: String, password: String): String {
        require(password.length >= MIN_BACKUP_PASSWORD_LENGTH) {
            "Password must be at least $MIN_BACKUP_PASSWORD_LENGTH characters."
        }
        val salt = IdentityCrypto.randomBytes(SALT_BYTES)
        val iv = IdentityCrypto.randomBytes(GCM_IV_BYTES)
        val key = derivePasswordKey(password, salt, BACKUP_KDF_ITERATIONS)
        val aad = "nosignal-backup-v2".toByteArray(Charsets.UTF_8)
        return try {
            val ct = aesGcmEncrypt(key, iv, plainJson.toByteArray(Charsets.UTF_8), aad)
            JSONObject().apply {
                put("format", "nosignal-backup")
                put("v", 2)
                put("kdf", "PBKDF2WithHmacSHA256")
                put("iter", BACKUP_KDF_ITERATIONS)
                put("salt", IdentityCrypto.toBase64(salt))
                put("iv", IdentityCrypto.toBase64(iv))
                put("ct", IdentityCrypto.toBase64(ct))
            }.toString()
        } finally {
            key.fill(0)
        }
    }

    fun decryptBackupWithPassword(fileContents: String, password: String): String? {
        if (password.isEmpty() || fileContents.isBlank()) return null
        return try {
            val obj = JSONObject(fileContents.trim())
            if (obj.optString("format") != "nosignal-backup" || obj.optInt("v") != 2) return null
            val iterations = obj.optInt("iter", BACKUP_KDF_ITERATIONS)
            if (iterations < 10_000 || iterations > 2_000_000) return null
            val salt = IdentityCrypto.fromBase64(obj.optString("salt"))
            val iv = IdentityCrypto.fromBase64(obj.optString("iv"))
            val ct = IdentityCrypto.fromBase64(obj.optString("ct"))
            if (salt.size != SALT_BYTES || iv.size != GCM_IV_BYTES || ct.size < 16) return null
            val key = derivePasswordKey(password, salt, iterations)
            val aad = "nosignal-backup-v2".toByteArray(Charsets.UTF_8)
            try {
                String(aesGcmDecrypt(key, iv, ct, aad), Charsets.UTF_8)
            } finally {
                key.fill(0)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun derivePasswordKey(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun buildPeerAad(
        contextAad: String,
        senderPubHex: String,
        recipientPubHex: String,
        ephPubHex: String
    ): ByteArray = "nosignal-peer-aad-v1:$contextAad:$senderPubHex:$recipientPubHex:$ephPubHex"
        .lowercase()
        .toByteArray(Charsets.UTF_8)

    private fun ecdh(privateKey: PrivateKey, peerPublicKey: PublicKey): ByteArray {
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(privateKey)
        ka.doPhase(peerPublicKey, true)
        return ka.generateSecret()
    }

    private fun aesGcmEncrypt(key: ByteArray, iv: ByteArray, plaintext: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(plaintext)
    }

    private fun aesGcmDecrypt(key: ByteArray, iv: ByteArray, ciphertext: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
    }

    // RFC 5869 HKDF-SHA256
    private fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val effectiveSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val prk = hmacSha256(effectiveSalt, ikm)
        val out = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter: Byte = 1
        while (offset < length) {
            t = hmacSha256(prk, t + info + byteArrayOf(counter))
            val copyLen = minOf(t.size, length - offset)
            System.arraycopy(t, 0, out, offset, copyLen)
            offset += copyLen
            counter++
        }
        prk.fill(0)
        return out
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }
}
