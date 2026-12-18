package com.example

import com.example.data.crypto.E2eeCrypto
import com.example.data.crypto.IdentityCrypto
import com.example.data.transport.ApkTransferService
import com.example.data.transport.P2pPacket
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM cryptographic verification (runs offline without Robolectric SDK downloads).
 * Covers deterministic NIST P-256 key derivation, public-key validation, safety numbers,
 * hybrid ECDH/HKDF/AES-256-GCM 1-to-1 envelopes, signed group envelopes, ECDSA handshakes,
 * and RFC 4648 Base64 / hex codecs.
 */
class E2eeCryptoTest {

    @Test
    fun deterministicDerivationProducesSameP256KeyPair() {
        val phrase = "acorn amber anchor apple apron arbor arrow aspen atlas autumn badge baker"
        val messy = "  ACORN   Amber\nanchor apple apron arbor arrow aspen atlas autumn badge BAKER  "

        val id1 = IdentityCrypto.deriveIdentityFromPhrase(phrase)
        val id2 = IdentityCrypto.deriveIdentityFromPhrase(messy)

        assertEquals(id1.identityId, id2.identityId)
        assertEquals(id1.publicKeyHex, id2.publicKeyHex)
        assertEquals(id1.privateKeyPkcs8Base64, id2.privateKeyPkcs8Base64)
        assertTrue(id1.identityId.startsWith("NS-"))
        assertTrue(IdentityCrypto.isValidPublicKeyHex(id1.publicKeyHex))
        assertNotNull(IdentityCrypto.loadPrivateKey(id1.privateKeyPkcs8Base64))
    }

    @Test
    fun rejectsShortRecoveryPhrase() {
        var threw = false
        try {
            IdentityCrypto.deriveIdentityFromPhrase("acorn amber anchor")
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun rejectsLegacyOrMalformedPublicKeys() {
        val legacySha256 = IdentityCrypto.hashMessage("legacy-uuid")
        assertFalse(IdentityCrypto.isValidPublicKeyHex(legacySha256))
        assertFalse(IdentityCrypto.isValidPublicKeyHex("not-hex"))
        assertFalse(IdentityCrypto.isValidPublicKeyHex(""))

        // Flip a byte inside the EC coordinate of a real X.509 P-256 key (off-curve)
        val valid = IdentityCrypto.generateNewIdentity()
        val raw = IdentityCrypto.fromHex(valid.publicKeyHex)
        raw[raw.lastIndex] = (raw[raw.lastIndex].toInt() xor 0x01).toByte()
        assertFalse(IdentityCrypto.isValidPublicKeyHex(IdentityCrypto.toHex(raw)))
    }

    @Test
    fun safetyNumberIsSymmetricAndFormatted() {
        val alice = IdentityCrypto.generateNewIdentity()
        val bob = IdentityCrypto.generateNewIdentity()
        val ab = IdentityCrypto.computeSafetyNumber(alice.publicKeyHex, bob.publicKeyHex)
        val ba = IdentityCrypto.computeSafetyNumber(bob.publicKeyHex, alice.publicKeyHex)
        assertEquals(ab, ba)
        assertEquals(6, ab.split(" ").size)
        assertEquals(24, ab.replace(" ", "").length)
    }

    @Test
    fun peerE2eeRoundTripAndTamperRejection() {
        val alice = IdentityCrypto.generateNewIdentity()
        val bob = IdentityCrypto.generateNewIdentity()
        val eve = IdentityCrypto.generateNewIdentity()

        val alicePriv = IdentityCrypto.loadPrivateKey(alice.privateKeyPkcs8Base64)!!
        val alicePub = IdentityCrypto.loadPublicKey(alice.publicKeyHex)!!
        val bobPriv = IdentityCrypto.loadPrivateKey(bob.privateKeyPkcs8Base64)!!
        val bobPub = IdentityCrypto.loadPublicKey(bob.publicKeyHex)!!
        val evePriv = IdentityCrypto.loadPrivateKey(eve.privateKeyPkcs8Base64)!!
        val evePub = IdentityCrypto.loadPublicKey(eve.publicKeyHex)!!

        val secret = "Meet at the north bridge at 18:00."
        val aad = "DIRECT_MSG:m1:${alice.identityId}:${bob.identityId}"
        val box = E2eeCrypto.encryptForPeer(secret, alicePriv, alice.publicKeyHex, bobPub, bob.publicKeyHex, aad)

        assertFalse(box.ciphertextBase64.contains("bridge"))
        val decrypted = E2eeCrypto.decryptFromPeer(box, bobPriv, bob.publicKeyHex, alicePub, alice.publicKeyHex, aad)
        assertEquals(secret, decrypted)

        // Wrong recipient (Eve / relay hub) cannot decrypt
        assertNull(E2eeCrypto.decryptFromPeer(box, evePriv, eve.publicKeyHex, alicePub, alice.publicKeyHex, aad))
        // Wrong claimed sender fails authentication
        assertNull(E2eeCrypto.decryptFromPeer(box, bobPriv, bob.publicKeyHex, evePub, eve.publicKeyHex, aad))
        // Wrong AAD fails authentication
        assertNull(E2eeCrypto.decryptFromPeer(box, bobPriv, bob.publicKeyHex, alicePub, alice.publicKeyHex, "WRONG"))
        // Tampered ciphertext fails authentication
        val rawCt = IdentityCrypto.fromBase64(box.ciphertextBase64)
        rawCt[0] = (rawCt[0].toInt() xor 0xFF).toByte()
        val tampered = box.copy(ciphertextBase64 = IdentityCrypto.toBase64(rawCt))
        assertNull(E2eeCrypto.decryptFromPeer(tampered, bobPriv, bob.publicKeyHex, alicePub, alice.publicKeyHex, aad))
    }

    @Test
    fun familyGroupE2eeVerifiesSignatureAndKey() {
        val alice = IdentityCrypto.generateNewIdentity()
        val eve = IdentityCrypto.generateNewIdentity()
        val groupKey = IdentityCrypto.generateGroupKeyBase64()
        val wrongKey = IdentityCrypto.generateGroupKeyBase64()

        val alicePriv = IdentityCrypto.loadPrivateKey(alice.privateKeyPkcs8Base64)!!
        val alicePub = IdentityCrypto.loadPublicKey(alice.publicKeyHex)!!
        val evePub = IdentityCrypto.loadPublicKey(eve.publicKeyHex)!!
        val aad = "FAMILY_CHAT:fam1:msg1:${alice.identityId}"

        val env = E2eeCrypto.encryptForGroup("Everyone is safe!", groupKey, alicePriv, aad)
        assertEquals("Everyone is safe!", E2eeCrypto.decryptFromGroup(env, groupKey, alicePub, aad))
        // Wrong group key rejected
        assertNull(E2eeCrypto.decryptFromGroup(env, wrongKey, alicePub, aad))
        // Impersonation (Eve claiming Alice's message) rejected
        assertNull(E2eeCrypto.decryptFromGroup(env, groupKey, evePub, aad))
        // Wrong AAD rejected
        assertNull(E2eeCrypto.decryptFromGroup(env, groupKey, alicePub, "FAMILY_CHAT:other:msg1:${alice.identityId}"))
        // Tampered ciphertext rejected
        val rawCt = IdentityCrypto.fromBase64(env.ciphertextBase64)
        rawCt[0] = (rawCt[0].toInt() xor 0x55).toByte()
        val tampered = env.copy(ciphertextBase64 = IdentityCrypto.toBase64(rawCt))
        assertNull(E2eeCrypto.decryptFromGroup(tampered, groupKey, alicePub, aad))
    }

    @Test
    fun ecdsaHelloSignatureRoundTrip() {
        val alice = IdentityCrypto.generateNewIdentity()
        val eve = IdentityCrypto.generateNewIdentity()
        val alicePriv = IdentityCrypto.loadPrivateKey(alice.privateKeyPkcs8Base64)!!
        val alicePub = IdentityCrypto.loadPublicKey(alice.publicKeyHex)!!
        val evePub = IdentityCrypto.loadPublicKey(eve.publicKeyHex)!!

        val payload = P2pPacket.helloSignatureInput(alice.identityId, "Alice", alice.publicKeyHex, "famhash", 1700000000L)
        val sig = E2eeCrypto.signBytes(alicePriv, payload)
        assertTrue(E2eeCrypto.verifyBytes(alicePub, payload, sig))
        assertFalse(E2eeCrypto.verifyBytes(evePub, payload, sig))

        val tampered = P2pPacket.helloSignatureInput(alice.identityId, "Mallory", alice.publicKeyHex, "famhash", 1700000000L)
        assertFalse(E2eeCrypto.verifyBytes(alicePub, tampered, sig))
    }

    @Test
    fun base64AndHexRoundTrip() {
        for (len in 0..35) {
            val bytes = ByteArray(len) { ((it * 37) and 0xFF).toByte() }
            assertArrayEquals(bytes, IdentityCrypto.fromBase64(IdentityCrypto.toBase64(bytes)))
            assertArrayEquals(bytes, IdentityCrypto.fromHex(IdentityCrypto.toHex(bytes)))
        }
        assertTrue(IdentityCrypto.isValidGroupKey(IdentityCrypto.generateGroupKeyBase64()))
        assertFalse(IdentityCrypto.isValidGroupKey("not-valid-base64!"))
    }

    @Test
    fun rejectsShortBackupPassword() {
        var threw = false
        try {
            E2eeCrypto.encryptBackupWithPassword("{}", "short")
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun appUpdateOfferSignatureAndTamperRejection() {
        val host = IdentityCrypto.generateNewIdentity()
        val eve = IdentityCrypto.generateNewIdentity()
        val hostPriv = IdentityCrypto.loadPrivateKey(host.privateKeyPkcs8Base64)!!
        val hostPub = IdentityCrypto.loadPublicKey(host.publicKeyHex)!!
        val evePub = IdentityCrypto.loadPublicKey(eve.publicKeyHex)!!

        val sha = "a".repeat(64)
        val token = "b".repeat(48)
        val input = P2pPacket.appUpdateOfferSignatureInput(
            requestId = "req-1",
            targetId = "NS-CLIENT",
            senderId = host.identityId,
            versionCode = 3L,
            versionName = "2.1",
            sizeBytes = 24_000_000L,
            apkSha256 = sha,
            token = token,
            port = ApkTransferService.PORT,
            error = ""
        )
        val sig = E2eeCrypto.signBytes(hostPriv, input)
        assertTrue(E2eeCrypto.verifyBytes(hostPub, input, sig))
        assertFalse(E2eeCrypto.verifyBytes(evePub, input, sig))

        val tamperedHash = P2pPacket.appUpdateOfferSignatureInput(
            requestId = "req-1",
            targetId = "NS-CLIENT",
            senderId = host.identityId,
            versionCode = 3L,
            versionName = "2.1",
            sizeBytes = 24_000_000L,
            apkSha256 = "c".repeat(64),
            token = token,
            port = ApkTransferService.PORT,
            error = ""
        )
        assertFalse(E2eeCrypto.verifyBytes(hostPub, tamperedHash, sig))
    }

    @Test
    fun apkTransferValidatorsRejectUnsafeInputs() {
        assertTrue(ApkTransferService.isValidSha256Hex("0123456789abcdef".repeat(4)))
        assertFalse(ApkTransferService.isValidSha256Hex("0123"))
        assertFalse(ApkTransferService.isValidSha256Hex("g".repeat(64)))

        assertTrue(ApkTransferService.isValidTokenHex("abcdef0123456789".repeat(3)))
        assertFalse(ApkTransferService.isValidTokenHex("short"))

        assertTrue(ApkTransferService.isAllowedPeerIp("192.168.49.1"))
        assertFalse(ApkTransferService.isAllowedPeerIp("127.0.0.1"))
        assertFalse(ApkTransferService.isAllowedPeerIp("0.0.0.0"))
        assertFalse(ApkTransferService.isAllowedPeerIp("not-an-ip"))
        assertFalse(ApkTransferService.isAllowedPeerIp("192.168.49.999"))
    }
}
