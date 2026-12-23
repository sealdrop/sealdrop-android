package io.sealdrop.core.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec

class P256KeyExchangeTest {
    @Test
    fun wrapAndUnwrapRoundTrip() {
        val kpg = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }
        val owner = kpg.generateKeyPair()
        val ownerPub = Base64Url.encode(owner.public.encoded)
        val ownerPriv = Base64Url.encode(owner.private.encoded)
        val fileKey = CryptoEngine.generateFileKey()

        val wrapped = P256KeyExchange.wrapFileKey(fileKey, ownerPub)
        val recovered = P256KeyExchange.unwrapFileKey(
            wrappedKey = wrapped.wrappedKey,
            ephemeralPublicKey = wrapped.ephemeralPublicKey,
            wrappedKeyIv = wrapped.wrappedKeyIv,
            ownerPrivateKeyFragment = ownerPriv,
        )

        assertArrayEquals(fileKey, recovered)
    }
}
