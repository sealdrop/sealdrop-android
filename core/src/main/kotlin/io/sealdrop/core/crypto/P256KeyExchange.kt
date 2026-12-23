package io.sealdrop.core.crypto

import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.KeyAgreement

data class WrappedFileKeyV1(
    val wrappedKey: String,
    val ephemeralPublicKey: String,
    val wrappedKeyIv: String,
)

/**
 * Legacy receive protocol v1 (ECDH P-256) wrap/unwrap helpers so Android clients
 * can interact with pre-v2 `/r/<dropId>` drops and `/r/<dropId>/owner#privateKey=<pkcs8>` links.
 */
object P256KeyExchange {
    const val IDENTIFIER = "p256-v1"
    private val HKDF_INFO = "sealdrop-file-key-v1".toByteArray(Charsets.UTF_8)
    private val HKDF_SALT = ByteArray(32)

    fun wrapFileKey(fileKey: ByteArray, ownerPublicKey: String): WrappedFileKeyV1 {
        val kf = KeyFactory.getInstance("EC")
        val ownerPub = kf.generatePublic(X509EncodedKeySpec(Base64Url.decode(ownerPublicKey)))
        val kpg = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }
        val ephemeral = kpg.generateKeyPair()
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(ephemeral.private)
        ka.doPhase(ownerPub, true)
        val sharedSecret = ka.generateSecret()

        val hkdf = HKDFBytesGenerator(SHA256Digest())
        hkdf.init(HKDFParameters(sharedSecret, HKDF_SALT, HKDF_INFO))
        val wrappingKey = ByteArray(32)
        hkdf.generateBytes(wrappingKey, 0, 32)

        val iv = CryptoEngine.generateIv()
        val wrapped = CryptoEngine.encryptAesGcm(fileKey, wrappingKey, iv)
        return WrappedFileKeyV1(
            wrappedKey = Base64Url.encode(wrapped),
            ephemeralPublicKey = Base64Url.encode(ephemeral.public.encoded),
            wrappedKeyIv = Base64Url.encode(iv),
        )
    }

    fun unwrapFileKey(
        wrappedKey: String,
        ephemeralPublicKey: String,
        wrappedKeyIv: String,
        ownerPrivateKeyFragment: String,
    ): ByteArray {
        val kf = KeyFactory.getInstance("EC")
        val privKey = kf.generatePrivate(PKCS8EncodedKeySpec(Base64Url.decode(ownerPrivateKeyFragment)))
        val pubKey = kf.generatePublic(X509EncodedKeySpec(Base64Url.decode(ephemeralPublicKey)))
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(privKey)
        ka.doPhase(pubKey, true)
        val sharedSecret = ka.generateSecret()

        val hkdf = HKDFBytesGenerator(SHA256Digest())
        hkdf.init(HKDFParameters(sharedSecret, HKDF_SALT, HKDF_INFO))
        val wrappingKey = ByteArray(32)
        hkdf.generateBytes(wrappingKey, 0, 32)

        return CryptoEngine.decryptAesGcm(
            Base64Url.decode(wrappedKey),
            wrappingKey,
            Base64Url.decode(wrappedKeyIv),
        )
    }
}
