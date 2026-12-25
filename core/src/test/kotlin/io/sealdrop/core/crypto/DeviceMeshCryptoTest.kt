package io.sealdrop.core.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceMeshCryptoTest {
    @Test
    fun lanBeaconDeterministicVectorAndWindowMatching() {
        val fp = "test_fingerprint_0123456789abcdef0123456789a"
        val bucket = 5_790_000L
        val expectedTag = "497b462eccd31325"

        assertEquals(bucket, LanBeaconCrypto.currentBucket(bucket * 300L))
        assertEquals(bucket, LanBeaconCrypto.currentBucket(bucket * 300L + 299L))
        assertEquals(expectedTag, LanBeaconCrypto.computeTag(fp, bucket))

        val serviceName = LanBeaconCrypto.buildServiceName(fp, bucket * 300L)
        assertEquals("sd-$expectedTag", serviceName)
        assertEquals(19, serviceName.length)

        // Matches [bucket - 1, bucket, bucket + 1]
        assertTrue(LanBeaconCrypto.matchesServiceName(serviceName, fp, (bucket - 1L) * 300L))
        assertTrue(LanBeaconCrypto.matchesServiceName(serviceName, fp, bucket * 300L + 150L))
        assertTrue(LanBeaconCrypto.matchesServiceName(serviceName, fp, (bucket + 1L) * 300L + 299L))
        // Case-insensitive DNS label match
        assertTrue(LanBeaconCrypto.matchesServiceName(serviceName.uppercase(), fp, bucket * 300L))

        // Rejects outside window, wrong fingerprint, wrong prefix/length
        assertFalse(LanBeaconCrypto.matchesServiceName(serviceName, fp, (bucket - 2L) * 300L + 299L))
        assertFalse(LanBeaconCrypto.matchesServiceName(serviceName, fp, (bucket + 2L) * 300L))
        assertFalse(LanBeaconCrypto.matchesServiceName(serviceName, "other_fingerprint", bucket * 300L))
        assertFalse(LanBeaconCrypto.matchesServiceName("xx-$expectedTag", fp, bucket * 300L))
        assertFalse(LanBeaconCrypto.matchesServiceName("sd-${expectedTag}0", fp, bucket * 300L))
    }

    @Test
    fun pairCryptoRoundTripAadSeparationAndFingerprintVerification() {
        val kpA = XWingCrypto.generateOwnerKeyPair()
        val fpA = SealDropLinks.computePublicKeyFingerprint(kpA.publicKey)
        val kpB = XWingCrypto.generateOwnerKeyPair()
        val fpB = SealDropLinks.computePublicKeyFingerprint(kpB.publicKey)

        val infoA = PairDeviceInfo(
            inboxId = "a".repeat(32),
            displayName = "Phone A",
            publicKey = kpA.publicKey,
            fingerprint = fpA,
            origin = "https://sealdrop.io",
            requiresPin = false,
        )
        val infoB = PairDeviceInfo(
            inboxId = "b".repeat(32),
            displayName = "Desktop B",
            publicKey = kpB.publicKey,
            fingerprint = fpB,
            origin = "https://sealdrop.io",
            requiresPin = true,
        )

        assertTrue(PairCrypto.verifyDeviceInfo(infoA))
        assertTrue(PairCrypto.verifyDeviceInfo(infoB))
        assertFalse(PairCrypto.verifyDeviceInfo(infoA.copy(fingerprint = fpB)))
        assertFalse(PairCrypto.verifyDeviceInfo(infoA.copy(origin = "http://evil.example.com")))
        assertFalse(PairCrypto.verifyDeviceInfo(infoA.copy(inboxId = "not-hex")))

        val pairKey = PairCrypto.generatePairKey()
        val wrongKey = PairCrypto.generatePairKey()

        val offer = PairCrypto.encryptOffer(infoA, pairKey)
        assertEquals(infoA, PairCrypto.decryptOffer(offer.ciphertext, offer.iv, pairKey))
        assertThrows { PairCrypto.decryptReply(offer.ciphertext, offer.iv, pairKey) }
        assertThrows { PairCrypto.decryptOffer(offer.ciphertext, offer.iv, wrongKey) }

        val reply = PairCrypto.encryptReply(infoB, pairKey)
        assertEquals(infoB, PairCrypto.decryptReply(reply.ciphertext, reply.iv, pairKey))
        assertThrows { PairCrypto.decryptOffer(reply.ciphertext, reply.iv, pairKey) }

        val tampered = Base64Url.decode(reply.ciphertext).also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
        assertThrows { PairCrypto.decryptReply(Base64Url.encode(tampered), reply.iv, pairKey) }
    }

    @Test
    fun sealDropLinksParsesPairAndSyncLinks() {
        val pairId = "0123456789abcdef0123456789abcdef"
        val pairKey = ByteArray(32) { (it + 1).toByte() }
        val keyB64 = Base64Url.encode(pairKey)

        val https = SealDropLinks.parse("https://sealdrop.io/pair/$pairId#k=$keyB64") as? SealDropLink.PairDevice
        assertNotNull(https)
        assertEquals("https://sealdrop.io", https!!.origin)
        assertEquals(pairId, https.pairId)
        assertArrayEquals(pairKey, https.pairKey)

        val built = SealDropLinks.buildPairLink(pairId, pairKey, "https://sealdrop.io")
        assertEquals("https://sealdrop.io/pair/$pairId#k=$keyB64", built)

        val custom = SealDropLinks.parse("sealdrop://pair/$pairId#k=$keyB64") as? SealDropLink.PairDevice
        assertNotNull(custom)
        assertEquals("https://sealdrop.io", custom!!.origin)
        assertEquals(pairId, custom.pairId)
        assertArrayEquals(pairKey, custom.pairKey)

        val local = SealDropLinks.parse("http://10.0.2.2:8787/pair/$pairId#k=$keyB64") as? SealDropLink.PairDevice
        assertNotNull(local)
        assertEquals("http://10.0.2.2:8787", local!!.origin)

        assertNull(SealDropLinks.parse("http://sealdrop.io/pair/$pairId#k=$keyB64"))
        assertNull(SealDropLinks.parse("https://sealdrop.io/pair/short#k=$keyB64"))
        assertNull(SealDropLinks.parse("https://sealdrop.io/pair/$pairId#k=short"))
        assertNull(SealDropLinks.parse("https://sealdrop.io/pair/$pairId#key=$keyB64"))

        val code = "ABCDEF 123 456 789"
        val syncLink = SealDropLinks.buildSyncLink(code)
        assertTrue(syncLink.startsWith("sealdrop://link/sync?code="))
        assertEquals(code, SealDropLinks.extractSyncCode(syncLink))
        assertEquals(code, SealDropLinks.extractSyncCode("SEALDROP://LINK/sync/?src=share&code=ABCDEF%20123%20456%20789"))
        assertNull(SealDropLinks.extractSyncCode("sealdrop://link/sync?code=invalid"))
        assertNull(SealDropLinks.extractSyncCode("https://link/sync?code=ABCDEF%20123%20456%20789"))
        assertNull(SealDropLinks.extractSyncCode("sealdrop://other/sync?code=ABCDEF%20123%20456%20789"))
        assertNull(SealDropLinks.extractSyncCode("sealdrop://link/other?code=ABCDEF%20123%20456%20789"))
        assertNull(SealDropLinks.extractSyncCode("sealdrop://link/sync?other=ABCDEF%20123%20456%20789"))
        assertNull(SealDropLinks.extractSyncCode("plain text without sync code"))
    }

    @Test
    fun p2pKnockCryptoRoundTripAndTamperRejection() {
        val kp = XWingCrypto.generateOwnerKeyPair()
        val otherKp = XWingCrypto.generateOwnerKeyPair()
        val inboxId = "c".repeat(32)
        val otherInboxId = "d".repeat(32)
        val roomId = "e".repeat(32)
        val masterKey = Base64Url.encode(P2PCrypto.generateMasterKey())

        val payload = P2PKnockPayload(
            roomId = roomId,
            masterKey = masterKey,
            filename = "report.pdf",
            mimeType = "application/pdf",
            sizeBytes = 102_400L,
            senderName = "Voislav",
            note = "Urgent",
        )
        val encrypted = P2PKnockCrypto.encrypt(payload, inboxId, kp.publicKey)
        assertEquals("xwing-v1", encrypted.keyExchange)

        val decrypted = P2PKnockCrypto.decrypt(encrypted, inboxId, kp.privateKeyFragment)
        assertEquals(payload, decrypted)

        assertThrows { P2PKnockCrypto.decrypt(encrypted, otherInboxId, kp.privateKeyFragment) }
        assertThrows { P2PKnockCrypto.decrypt(encrypted, inboxId, otherKp.privateKeyFragment) }

        val badPayload = Base64Url.decode(encrypted.encryptedPayload).also {
            it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xAA).toByte()
        }
        assertThrows {
            P2PKnockCrypto.decrypt(
                encrypted.copy(encryptedPayload = Base64Url.encode(badPayload)),
                inboxId,
                kp.privateKeyFragment,
            )
        }

        val minimal = payload.copy(senderName = null, note = null)
        val encMinimal = P2PKnockCrypto.encrypt(minimal, inboxId, kp.publicKey)
        assertEquals(minimal, P2PKnockCrypto.decrypt(encMinimal, inboxId, kp.privateKeyFragment))
    }

    @Test
    fun lanCryptoHelloManifestAndFrameInterop() {
        val kp = XWingCrypto.generateOwnerKeyPair()
        val otherKp = XWingCrypto.generateOwnerKeyPair()
        val inboxId = "1".repeat(32)
        val baseIv = CryptoEngine.generateIv()

        val manifest = LanManifest(
            filename = "archive.zip",
            mimeType = "application/zip",
            sizeBytes = 100_000L,
            chunkSizeBytes = P2PCrypto.CHUNK_SIZE_BYTES,
            chunkCount = 3,
            baseIv = Base64Url.encode(baseIv),
            senderName = "Phone",
            note = "Over Wi-Fi",
        )
        val sealed = LanCrypto.createHello(manifest, inboxId, kp.publicKey)
        val wireHello = LanCrypto.encodeHello(sealed.hello)
        val wireText = wireHello.toString(Charsets.UTF_8)
        assertTrue(wireText.contains("\"v\":1"))
        val decodedHello = LanCrypto.decodeHello(wireHello)

        val opened = LanCrypto.openHello(decodedHello, inboxId, kp.privateKeyFragment)
        assertEquals(manifest, opened.manifest)
        assertEquals(P2PCrypto.CHUNK_SIZE_BYTES, opened.manifest.chunkSizeBytes)
        assertArrayEquals(sealed.dataKey, opened.dataKey)

        // Control frame & chunk interop
        val acceptFrame = P2PCrypto.encryptControlFrame(
            LanCrypto.encodeControlJson(LanControlMessage(type = "accept")),
            opened.dataKey,
            inboxId,
            seq = LanCrypto.CONTROL_SEQ_ACCEPT,
        )
        val acceptCtrl = P2PCrypto.decryptControlFrame(acceptFrame, sealed.dataKey, inboxId, expectedSeq = 0L)
        assertEquals("accept", LanCrypto.decodeControlJson(acceptCtrl.payloadJson).type)

        val ackFalseJson = LanCrypto.encodeControlJson(LanControlMessage(type = "ack", ok = false))
        assertTrue(ackFalseJson.contains("\"ok\":false"))

        val sampleChunk = ByteArray(1024) { (it * 13).toByte() }
        val chunkFrame = P2PCrypto.encryptChunk(sampleChunk, sealed.dataKey, baseIv, inboxId, chunkIndex = 0)
        assertArrayEquals(sampleChunk, P2PCrypto.decryptChunk(chunkFrame, opened.dataKey, baseIv, inboxId, expectedChunkIndex = 0))

        assertThrows { LanCrypto.openHello(decodedHello, "2".repeat(32), kp.privateKeyFragment) }
        assertThrows { LanCrypto.openHello(decodedHello, inboxId, otherKp.privateKeyFragment) }
        assertThrows { LanCrypto.openHello(decodedHello.copy(v = 2), inboxId, kp.privateKeyFragment) }

        sealed.clear()
        opened.clear()
    }

    private fun assertThrows(block: () -> Unit) {
        var threw = false
        try {
            block()
        } catch (_: Throwable) {
            threw = true
        }
        assertTrue("Expected exception to be thrown", threw)
    }
}
