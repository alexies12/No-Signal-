package com.example.data.crypto

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Locale
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Offline identity and NIST P-256 (secp256r1) key derivation using standard JCA.
 * Pure Kotlin/Java (no Android-only imports) so unit tests run directly on the JVM.
 */
object IdentityCrypto {

    const val RECOVERY_WORD_COUNT = 12
    private const val CURVE_NAME = "secp256r1"
    private const val PHRASE_KDF_ITERATIONS = 120_000
    private val PHRASE_KDF_SALT = "nosignal-identity-p256-v2".toByteArray(Charsets.UTF_8)

    // FIPS 186-4 NIST P-256 parameters
    private val P = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
    private val A = BigInteger("ffffffff00000001000000000000000000000000fffffffffffffffffffffffc", 16)
    private val B = BigInteger("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16)
    private val N = BigInteger("ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551", 16)
    private val GX = BigInteger("6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296", 16)
    private val GY = BigInteger("4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5", 16)
    private val TWO = BigInteger.valueOf(2)
    private val THREE = BigInteger.valueOf(3)

    private val secureRandom = SecureRandom()

    private val ecParams: ECParameterSpec by lazy {
        val params = AlgorithmParameters.getInstance("EC")
        params.init(ECGenParameterSpec(CURVE_NAME))
        params.getParameterSpec(ECParameterSpec::class.java)
    }

    // 256 distinct, easy-to-spell, unambiguous English words (no digits or lookalikes)
    private val WORD_LIST = listOf(
        "acorn", "amber", "anchor", "apple", "apron", "arbor", "arrow", "aspen",
        "atlas", "autumn", "badge", "baker", "bamboo", "banjo", "barge", "barley",
        "basket", "beacon", "beaver", "belfry", "berry", "birch", "bison", "blanket",
        "blossom", "boulder", "branch", "breeze", "bridge", "brook", "bucket", "bundle",
        "butter", "cabin", "cactus", "cairn", "candle", "canoe", "canopy", "canyon",
        "canvas", "caper", "cargo", "carpet", "carrot", "castle", "cedar", "cellar",
        "chalk", "chapel", "cherry", "chest", "chime", "cider", "cinder", "circle",
        "citrus", "clasp", "clover", "coast", "cobalt", "cocoa", "coffee", "collar",
        "comet", "compass", "copper", "coral", "corner", "cotton", "cougar", "cradle",
        "crane", "creek", "crest", "cricket", "crocus", "crown", "crumb", "crystal",
        "cupboard", "curtain", "cypress", "dagger", "daisy", "dancer", "delta", "desert",
        "dewdrop", "dimple", "dolphin", "donkey", "dragon", "drawer", "drift", "drum",
        "eagle", "earth", "easel", "echo", "eclipse", "elder", "elm", "ember",
        "emerald", "engine", "ermine", "falcon", "family", "feather", "fennel", "fern",
        "ferry", "field", "fig", "finch", "firefly", "fjord", "flame", "flannel",
        "flask", "flint", "flock", "flower", "flute", "forest", "fossil", "fountain",
        "fox", "frost", "funnel", "garden", "garland", "garnet", "gate", "gazelle",
        "gecko", "geyser", "ginger", "glacier", "glade", "glider", "globe", "glory",
        "gopher", "granite", "grape", "gravel", "griffin", "grove", "hammock", "harbor",
        "harvest", "haven", "hawk", "hazel", "hearth", "heather", "helmet", "heron",
        "hickory", "hill", "hollow", "honey", "horizon", "hornet", "husk", "icicle",
        "iguana", "indigo", "inlet", "island", "ivory", "jacket", "jade", "jaguar",
        "jasmine", "jasper", "jelly", "juniper", "kayak", "kelp", "kernel", "kettle",
        "kestrel", "key", "kindle", "king", "kite", "kitten", "knoll", "ladder",
        "lagoon", "lamp", "lantern", "larch", "lark", "laurel", "lava", "lavender",
        "leaf", "ledge", "lemon", "leopard", "lichen", "lighthouse", "lilac", "linden",
        "linen", "lion", "lizard", "locket", "lodge", "lotus", "lumber", "lynx",
        "magnet", "magpie", "mallow", "mango", "manor", "mantle", "maple", "marble",
        "margin", "marina", "market", "marmot", "marsh", "marten", "meadow", "melon",
        "merlin", "mesa", "meteor", "mitten", "monkey", "moon", "moose", "morning",
        "moss", "moth", "mountain", "mulberry", "mussel", "myrtle", "nectar", "needle",
        "nest", "nettle", "newt", "nimbus", "noodle", "north", "nutmeg", "oak"
    )

    data class GeneratedIdentity(
        val identityId: String,
        val publicKeyHex: String,
        val privateKeyPkcs8Base64: String,
        val recoveryPhrase: String
    )

    fun generateNewIdentity(): GeneratedIdentity {
        val words = List(RECOVERY_WORD_COUNT) {
            WORD_LIST[secureRandom.nextInt(WORD_LIST.size)]
        }
        return deriveIdentityFromPhrase(words.joinToString(" "))
    }

    fun normalizeRecoveryPhrase(raw: String): String =
        raw.trim()
            .lowercase(Locale.US)
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .joinToString(" ")

    fun countRecoveryWords(raw: String): Int =
        raw.trim().split(Regex("\\s+")).count { it.isNotEmpty() }

    /**
     * Deterministically derives a real NIST P-256 EC keypair and identity code from a recovery phrase.
     * Accepts any phrase with at least 12 words (including phrases created in older app versions).
     */
    fun deriveIdentityFromPhrase(rawPhrase: String): GeneratedIdentity {
        val normalized = normalizeRecoveryPhrase(rawPhrase)
        require(countRecoveryWords(normalized) >= RECOVERY_WORD_COUNT) {
            "Recovery phrase must contain at least $RECOVERY_WORD_COUNT words."
        }

        val spec = PBEKeySpec(normalized.toCharArray(), PHRASE_KDF_SALT, PHRASE_KDF_ITERATIONS, 256)
        val seed = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }

        // Map 256-bit seed safely into [1, N - 1]
        val d = BigInteger(1, seed).mod(N.subtract(BigInteger.ONE)).add(BigInteger.ONE)
        seed.fill(0)

        val (qx, qy) = scalarMultiply(d, GX, GY)
            ?: error("Failed to derive public key point on P-256.")

        val keyFactory = KeyFactory.getInstance("EC")
        val privateKey = keyFactory.generatePrivate(ECPrivateKeySpec(d, ecParams))
        val publicKey = keyFactory.generatePublic(ECPublicKeySpec(ECPoint(qx, qy), ecParams))

        val pubBytes = publicKey.encoded
        val pubHex = toHex(pubBytes)
        val privBase64 = toBase64(privateKey.encoded)
        val identityId = deriveIdentityId(pubBytes)

        return GeneratedIdentity(
            identityId = identityId,
            publicKeyHex = pubHex,
            privateKeyPkcs8Base64 = privBase64,
            recoveryPhrase = normalized
        )
    }

    fun generateEphemeralKeyPair(): KeyPair {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec(CURVE_NAME), secureRandom)
        return kpg.generateKeyPair()
    }

    fun generateGroupKeyBase64(): String {
        val key = ByteArray(32)
        secureRandom.nextBytes(key)
        return toBase64(key)
    }

    fun randomBytes(length: Int): ByteArray = ByteArray(length).also { secureRandom.nextBytes(it) }

    fun deriveIdentityId(publicKeyX509Bytes: ByteArray): String {
        val hash = sha256(publicKeyX509Bytes)
        return "NS-" + toHex(hash.copyOfRange(0, 4)).uppercase(Locale.US)
    }

    fun isValidPublicKeyHex(hex: String): Boolean {
        return loadPublicKey(hex) != null
    }

    /**
     * Parses and validates an X.509-encoded NIST P-256 public key.
     * Rejects malformed encodings, infinity points, and off-curve points.
     */
    fun loadPublicKey(hex: String): ECPublicKey? {
        val clean = hex.trim()
        if (clean.length < 100 || clean.length > 400 || clean.length % 2 != 0) return null
        return try {
            val bytes = fromHex(clean)
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes)) as? ECPublicKey
                ?: return null
            val point = key.w
            if (point == ECPoint.POINT_INFINITY) return null
            val x = point.affineX
            val y = point.affineY
            if (x.signum() < 0 || x >= P || y.signum() < 0 || y >= P) return null
            val lhs = y.multiply(y).mod(P)
            val rhs = x.pow(3).add(A.multiply(x)).add(B).mod(P)
            if (lhs != rhs) return null
            key
        } catch (_: Exception) {
            null
        }
    }

    fun loadPrivateKey(pkcs8Base64: String): PrivateKey? {
        val clean = pkcs8Base64.trim()
        if (clean.isEmpty()) return null
        return try {
            val bytes = fromBase64(clean)
            KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(bytes))
        } catch (_: Exception) {
            null
        }
    }

    fun fingerprint(publicKeyHex: String): String {
        val bytes = try {
            fromHex(publicKeyHex.trim())
        } catch (_: Exception) {
            publicKeyHex.toByteArray(Charsets.UTF_8)
        }
        val hash = sha256(bytes)
        return toHex(hash.copyOfRange(0, 8)).uppercase(Locale.US).chunked(4).joinToString(" ")
    }

    /**
     * Order-independent 24-digit safety number shared by two peers for face-to-face verification.
     */
    fun computeSafetyNumber(publicKeyHexA: String, publicKeyHexB: String): String {
        val a = publicKeyHexA.trim().lowercase(Locale.US)
        val b = publicKeyHexB.trim().lowercase(Locale.US)
        if (a.isEmpty() || b.isEmpty()) return ""
        val first = if (a <= b) a else b
        val second = if (a <= b) b else a
        val digest = sha256("nosignal-safety-v1:$first:$second".toByteArray(Charsets.UTF_8))
        val digits = StringBuilder(24)
        for (i in 0 until 24) {
            val unsigned = digest[i].toInt() and 0xFF
            digits.append(unsigned % 10)
        }
        return digits.toString().chunked(4).joinToString(" ")
    }

    fun hashMessage(message: String): String = toHex(sha256(message.toByteArray(Charsets.UTF_8)))

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun isValidGroupKey(groupKeyBase64: String): Boolean {
        if (groupKeyBase64.isBlank()) return false
        return try {
            fromBase64(groupKeyBase64.trim()).size == 32
        } catch (_: Exception) {
            false
        }
    }

    // --- Affine NIST P-256 point arithmetic (used only for deterministic key derivation) ---

    private fun pointDouble(x: BigInteger, y: BigInteger): Pair<BigInteger, BigInteger>? {
        if (y.signum() == 0) return null
        val numerator = THREE.multiply(x).multiply(x).add(A).mod(P)
        val denominator = TWO.multiply(y).mod(P).modInverse(P)
        val slope = numerator.multiply(denominator).mod(P)
        val xr = slope.multiply(slope).subtract(TWO.multiply(x)).mod(P)
        val yr = slope.multiply(x.subtract(xr)).subtract(y).mod(P)
        return xr to yr
    }

    private fun pointAdd(
        p1: Pair<BigInteger, BigInteger>?,
        p2: Pair<BigInteger, BigInteger>?
    ): Pair<BigInteger, BigInteger>? {
        if (p1 == null) return p2
        if (p2 == null) return p1
        val (x1, y1) = p1
        val (x2, y2) = p2
        if (x1 == x2) {
            return if (y1 == y2) pointDouble(x1, y1) else null
        }
        val slope = y2.subtract(y1).mod(P).multiply(x2.subtract(x1).mod(P).modInverse(P)).mod(P)
        val xr = slope.multiply(slope).subtract(x1).subtract(x2).mod(P)
        val yr = slope.multiply(x1.subtract(xr)).subtract(y1).mod(P)
        return xr to yr
    }

    private fun scalarMultiply(
        scalar: BigInteger,
        gx: BigInteger,
        gy: BigInteger
    ): Pair<BigInteger, BigInteger>? {
        var result: Pair<BigInteger, BigInteger>? = null
        var addend: Pair<BigInteger, BigInteger>? = gx to gy
        for (bit in 0 until scalar.bitLength()) {
            if (scalar.testBit(bit)) {
                result = pointAdd(result, addend)
            }
            addend = addend?.let { pointDouble(it.first, it.second) }
        }
        return result
    }

    // --- Pure Kotlin Hex & RFC 4648 Base64 (API 24+ and JVM compatible) ---

    private val HEX_CHARS = "0123456789abcdef".toCharArray()
    private val B64_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray()
    private val B64_DEC = IntArray(128) { -1 }.apply {
        B64_CHARS.forEachIndexed { idx, ch -> this[ch.code] = idx }
        this['-'.code] = 62
        this['_'.code] = 63
    }

    fun toHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(out)
    }

    fun fromHex(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0) { "Invalid hex length" }
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(clean[i * 2], 16)
            val lo = Character.digit(clean[i * 2 + 1], 16)
            require(hi >= 0 && lo >= 0) { "Invalid hex character" }
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    fun toBase64(data: ByteArray): String {
        val out = StringBuilder(((data.size + 2) / 3) * 4)
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val has1 = i + 1 < data.size
            val has2 = i + 2 < data.size
            val b1 = if (has1) data[i + 1].toInt() and 0xFF else 0
            val b2 = if (has2) data[i + 2].toInt() and 0xFF else 0
            val triple = (b0 shl 16) or (b1 shl 8) or b2
            out.append(B64_CHARS[(triple ushr 18) and 0x3F])
            out.append(B64_CHARS[(triple ushr 12) and 0x3F])
            out.append(if (has1) B64_CHARS[(triple ushr 6) and 0x3F] else '=')
            out.append(if (has2) B64_CHARS[triple and 0x3F] else '=')
            i += 3
        }
        return out.toString()
    }

    fun fromBase64(input: String): ByteArray {
        val clean = input.filter { !it.isWhitespace() }
        if (clean.isEmpty()) return ByteArray(0)
        val padding = when {
            clean.endsWith("==") -> 2
            clean.endsWith("=") -> 1
            else -> 0
        }
        require(clean.length % 4 == 0) { "Invalid Base64 length" }
        val out = ByteArray((clean.length / 4) * 3 - padding)
        var outIdx = 0
        var i = 0
        while (i < clean.length) {
            val c0 = decodeB64Char(clean[i])
            val c1 = decodeB64Char(clean[i + 1])
            val c2 = if (clean[i + 2] == '=') 0 else decodeB64Char(clean[i + 2])
            val c3 = if (clean[i + 3] == '=') 0 else decodeB64Char(clean[i + 3])
            val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
            if (outIdx < out.size) out[outIdx++] = ((triple ushr 16) and 0xFF).toByte()
            if (outIdx < out.size) out[outIdx++] = ((triple ushr 8) and 0xFF).toByte()
            if (outIdx < out.size) out[outIdx++] = (triple and 0xFF).toByte()
            i += 4
        }
        return out
    }

    private fun decodeB64Char(ch: Char): Int {
        val code = ch.code
        val v = if (code < B64_DEC.size) B64_DEC[code] else -1
        require(v >= 0) { "Invalid Base64 character" }
        return v
    }

    fun publicKeyToHex(publicKey: PublicKey): String = toHex(publicKey.encoded)
}
