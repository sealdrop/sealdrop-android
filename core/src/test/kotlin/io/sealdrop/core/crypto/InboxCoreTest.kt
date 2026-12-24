package io.sealdrop.core.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxCoreTest {
    @Test
    fun generatesOwnerTokenHashFingerprintAndParsesLinks() {
        val t1 = SealDropLinks.generateInboxOwnerToken()
        val t2 = SealDropLinks.generateInboxOwnerToken()
        assertEquals(43, t1.length)
        assertNotEquals(t1, t2)

        val h1 = SealDropLinks.hashInboxOwnerToken(t1)
        assertEquals(43, h1.length)
        assertEquals(h1, SealDropLinks.hashInboxOwnerToken(t1))
        assertNotEquals(h1, SealDropLinks.hashInboxOwnerToken(t2))

        val kp = XWingCrypto.generateOwnerKeyPair()
        val fp = SealDropLinks.computePublicKeyFingerprint(kp.publicKey)
        assertEquals(43, fp.length)
        assertEquals(fp, SealDropLinks.computePublicKeyFingerprint(kp.publicKey))

        val inboxId = "a".repeat(32)
        val pubUrl = SealDropLinks.buildInboxLink(inboxId, fp, "https://sealdrop.io")
        assertEquals("https://sealdrop.io/to/$inboxId#fp=$fp", pubUrl)
        assertEquals(
            SealDropLink.InboxUpload("https://sealdrop.io", inboxId, fp),
            SealDropLinks.parse(pubUrl),
        )
        assertEquals(
            SealDropLink.InboxUpload("https://sealdrop.io", inboxId, null),
            SealDropLinks.parse("https://sealdrop.io/to/$inboxId"),
        )

        val ownerUrl = SealDropLinks.buildInboxOwnerLink(inboxId, kp.privateKeyFragment, t1, "https://sealdrop.io")
        assertEquals(
            SealDropLink.InboxOwner("https://sealdrop.io", inboxId, kp.privateKeyFragment, t1),
            SealDropLinks.parse(ownerUrl),
        )
        assertNull(SealDropLinks.parse("https://sealdrop.io/to/$inboxId/owner#sk=${kp.privateKeyFragment}"))
    }

    @Test
    fun wrapsUnwrapsWithInboxIdAadAndEncryptsSenderName() {
        val kp = XWingCrypto.generateOwnerKeyPair()
        val fileKey = CryptoEngine.generateFileKey()
        val metaIv = CryptoEngine.generateIv()
        val inboxId = "b".repeat(32)
        val wrapped = XWingCrypto.wrapFileKey(fileKey, kp.publicKey, inboxId)
        val unwrapped = XWingCrypto.unwrapFileKey(
            wrappedKey = wrapped.wrappedKey,
            kemCiphertext = wrapped.kemCiphertext,
            wrappedKeyIv = wrapped.wrappedKeyIv,
            ownerPrivateKeyFragment = kp.privateKeyFragment,
            dropId = inboxId,
        )
        assertArrayEquals(fileKey, unwrapped)

        val encMeta = CryptoEngine.encryptMetadata(
            FileMetadata(filename = "invoice.pdf", mimeType = "application/pdf", sizeBytes = 42, senderName = "Dana", note = "Q4"),
            fileKey,
            metaIv,
        )
        val decMeta = CryptoEngine.decryptMetadata(encMeta, unwrapped, metaIv)
        assertEquals("invoice.pdf", decMeta.filename)
        assertEquals("Dana", decMeta.senderName)
        assertEquals("Q4", decMeta.note)
        assertTrue(decMeta.sizeBytes == 42L)
    }

    @Test
    fun parsesDnsBackedInboxDomainLinksAndRejectsInvalidDomains() {
        assertEquals(
            SealDropLink.InboxDomain("https://sealdrop.io", "example.com"),
            SealDropLinks.parse("https://sealdrop.io/to/@Example.COM"),
        )
        assertEquals(
            SealDropLink.InboxDomain("https://sealdrop.io", "sub.example.org"),
            SealDropLinks.parse("sealdrop://to/@sub.example.org"),
        )
        assertEquals(
            SealDropLink.InboxDomain("https://sealdrop.io", "example.com"),
            SealDropLinks.parse("@example.com"),
        )
        assertNull(SealDropLinks.parse("https://sealdrop.io/to/@localhost"))
        assertNull(SealDropLinks.parse("https://sealdrop.io/to/@box.local"))
        assertNull(SealDropLinks.parse("https://sealdrop.io/to/@127.0.0.1"))
    }
}
