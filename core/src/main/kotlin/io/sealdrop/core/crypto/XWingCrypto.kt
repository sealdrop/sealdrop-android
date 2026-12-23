package io.sealdrop.core.crypto

import org.bouncycastle.crypto.digests.SHA3Digest
import org.bouncycastle.crypto.digests.SHAKEDigest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.kems.MLKEMExtractor
import org.bouncycastle.crypto.kems.MLKEMGenerator
import org.bouncycastle.crypto.params.MLKEMParameters
import org.bouncycastle.crypto.params.MLKEMPrivateKeyParameters
import org.bouncycastle.crypto.params.MLKEMPublicKeyParameters
import org.bouncycastle.crypto.digests.SHA256Digest
import java.security.SecureRandom

data class XWingKeyPair(
    val publicKey: String,
    val privateKeyFragment: String,
)

data class WrappedFileKeyV2(
    val wrappedKey: String,
    val kemCiphertext: String,
    val wrappedKeyIv: String,
)

/**
 * Receive protocol v2 key exchange: X-Wing (ML-KEM-768 + X25519).
 * Composed directly from BouncyCastle's FIPS 203 ML-KEM-768, X25519, SHAKE256,
 * and SHA3-256 primitives to guarantee raw byte-for-byte compatibility with
 * @noble/post-quantum's `ml_kem768_x25519` and Apple CryptoKit X-Wing.
 */
object XWingCrypto {
    const val IDENTIFIER = "xwing-v1"
    const val PRIVATE_KEY_PREFIX = "$IDENTIFIER."
    const val PUBLIC_KEY_BYTES = 1216
    const val CIPHERTEXT_BYTES = 1120
    const val PRIVATE_KEY_BYTES = 32
    const val WRAPPED_KEY_BYTES = 48
    const val WRAP_IV_BYTES = 12

    private const val MLKEM_PUB_BYTES = 1184
    private const val MLKEM_CT_BYTES = 1088
    private const val X25519_BYTES = 32

    private val XWING_LABEL = "\\.//^\\".toByteArray(Charsets.US_ASCII)
    private val WRAP_INFO = "sealdrop-file-key-xwing-v1".toByteArray(Charsets.UTF_8)
    private val HKDF_SALT = ByteArray(32)
    private val secureRandom = SecureRandom()

    private fun expandSeed(seed: ByteArray): Triple<ByteArray, ByteArray, ByteArray> {
        require(seed.size == PRIVATE_KEY_BYTES) { "X-Wing seed must be 32 bytes" }
        val xof = SHAKEDigest(256)
        xof.update(seed, 0, seed.size)
        val expanded = ByteArray(96)
        xof.doFinal(expanded, 0, 96)
        val d = expanded.copyOfRange(0, 32)
        val z = expanded.copyOfRange(32, 64)
        val skX = expanded.copyOfRange(64, 96)
        return Triple(d, z, skX)
    }

    private fun combiner(ssM: ByteArray, ssX: ByteArray, ctX: ByteArray, pkX: ByteArray): ByteArray {
        val sha3 = SHA3Digest(256)
        sha3.update(ssM, 0, ssM.size)
        sha3.update(ssX, 0, ssX.size)
        sha3.update(ctX, 0, ctX.size)
        sha3.update(pkX, 0, pkX.size)
        sha3.update(XWING_LABEL, 0, XWING_LABEL.size)
        val out = ByteArray(32)
        sha3.doFinal(out, 0)
        return out
    }

    private fun deriveWrappingKey(sharedSecret: ByteArray): ByteArray {
        val hkdf = HKDFBytesGenerator(SHA256Digest())
        hkdf.init(HKDFParameters(sharedSecret, HKDF_SALT, WRAP_INFO))
        val out = ByteArray(32)
        hkdf.generateBytes(out, 0, 32)
        return out
    }

    private fun wrapAad(dropId: String): ByteArray {
        require(dropId.isNotEmpty()) { "drop ID is required for key wrapping" }
        return "sealdrop-file-wrap-xwing-v1:$dropId".toByteArray(Charsets.UTF_8)
    }

    private fun publicKeyFromSeed(seed: ByteArray): ByteArray {
        val (d, z, skX) = expandSeed(seed)
        val mlkemSeed = ByteArray(64)
        d.copyInto(mlkemSeed, 0)
        z.copyInto(mlkemSeed, 32)
        val mlkemPriv = MLKEMPrivateKeyParameters(MLKEMParameters.ml_kem_768, mlkemSeed)
        val pkM = mlkemPriv.publicKey
        val xPriv = X25519PrivateKeyParameters(skX, 0)
        val pkX = xPriv.generatePublicKey().encoded
        return pkM + pkX
    }

    fun generateOwnerKeyPair(): XWingKeyPair {
        val seed = CryptoEngine.randomBytes(PRIVATE_KEY_BYTES)
        val pub = publicKeyFromSeed(seed)
        require(pub.size == PUBLIC_KEY_BYTES)
        return XWingKeyPair(
            publicKey = Base64Url.encode(pub),
            privateKeyFragment = PRIVATE_KEY_PREFIX + Base64Url.encode(seed),
        )
    }

    fun parsePrivateKeyFragment(fragment: String): ByteArray? {
        if (!fragment.startsWith(PRIVATE_KEY_PREFIX)) return null
        return runCatching {
            Base64Url.decodeExact(
                fragment.removePrefix(PRIVATE_KEY_PREFIX),
                PRIVATE_KEY_BYTES,
                "X-Wing private key",
            )
        }.getOrNull()
    }

    fun encapsulate(publicKeyBytes: ByteArray): Pair<ByteArray, ByteArray> {
        require(publicKeyBytes.size == PUBLIC_KEY_BYTES) { "X-Wing public key must be 1216 bytes" }
        val pkMBytes = publicKeyBytes.copyOfRange(0, MLKEM_PUB_BYTES)
        val pkXBytes = publicKeyBytes.copyOfRange(MLKEM_PUB_BYTES, PUBLIC_KEY_BYTES)

        val mlkemPub = MLKEMPublicKeyParameters(MLKEMParameters.ml_kem_768, pkMBytes)
        val kemGen = MLKEMGenerator(secureRandom)
        val encap = kemGen.generateEncapsulated(mlkemPub)
        val ctM = encap.encapsulation
        val ssM = encap.secret

        val ekX = X25519PrivateKeyParameters(secureRandom)
        val ctX = ekX.generatePublicKey().encoded
        val ssX = ByteArray(X25519_BYTES)
        ekX.generateSecret(X25519PublicKeyParameters(pkXBytes, 0), ssX, 0)

        val ss = combiner(ssM, ssX, ctX, pkXBytes)
        return (ctM + ctX) to ss
    }

    fun decapsulate(ciphertextBytes: ByteArray, privateKeySeed: ByteArray): ByteArray {
        require(ciphertextBytes.size == CIPHERTEXT_BYTES) { "X-Wing ciphertext must be 1120 bytes" }
        val ctM = ciphertextBytes.copyOfRange(0, MLKEM_CT_BYTES)
        val ctX = ciphertextBytes.copyOfRange(MLKEM_CT_BYTES, CIPHERTEXT_BYTES)

        val (d, z, skX) = expandSeed(privateKeySeed)
        val mlkemSeed = ByteArray(64)
        d.copyInto(mlkemSeed, 0)
        z.copyInto(mlkemSeed, 32)
        val mlkemPriv = MLKEMPrivateKeyParameters(MLKEMParameters.ml_kem_768, mlkemSeed)
        val extractor = MLKEMExtractor(mlkemPriv)
        val ssM = extractor.extractSecret(ctM)

        val xPriv = X25519PrivateKeyParameters(skX, 0)
        val pkX = xPriv.generatePublicKey().encoded
        val ssX = ByteArray(X25519_BYTES)
        xPriv.generateSecret(X25519PublicKeyParameters(ctX, 0), ssX, 0)

        return combiner(ssM, ssX, ctX, pkX)
    }

    fun wrapFileKey(fileKey: ByteArray, ownerPublicKey: String, dropId: String): WrappedFileKeyV2 {
        val pubBytes = Base64Url.decodeExact(ownerPublicKey, PUBLIC_KEY_BYTES, "X-Wing public key")
        val (ct, sharedSecret) = encapsulate(pubBytes)
        val wrappingKey = deriveWrappingKey(sharedSecret)
        val iv = CryptoEngine.generateIv()
        val wrapped = CryptoEngine.encryptAesGcm(fileKey, wrappingKey, iv, wrapAad(dropId))
        return WrappedFileKeyV2(
            wrappedKey = Base64Url.encode(wrapped),
            kemCiphertext = Base64Url.encode(ct),
            wrappedKeyIv = Base64Url.encode(iv),
        )
    }

    fun unwrapFileKey(
        wrappedKey: String,
        kemCiphertext: String,
        wrappedKeyIv: String,
        ownerPrivateKeyFragment: String,
        dropId: String,
    ): ByteArray {
        val seed = parsePrivateKeyFragment(ownerPrivateKeyFragment)
            ?: throw IllegalArgumentException("invalid or unsupported owner private key")
        val ctBytes = Base64Url.decodeExact(kemCiphertext, CIPHERTEXT_BYTES, "X-Wing ciphertext")
        val wrappedBytes = Base64Url.decodeExact(wrappedKey, WRAPPED_KEY_BYTES, "wrapped file key")
        val ivBytes = Base64Url.decodeExact(wrappedKeyIv, WRAP_IV_BYTES, "wrapped key IV")
        val sharedSecret = decapsulate(ctBytes, seed)
        val wrappingKey = deriveWrappingKey(sharedSecret)
        return CryptoEngine.decryptAesGcm(wrappedBytes, wrappingKey, ivBytes, wrapAad(dropId))
    }
}
