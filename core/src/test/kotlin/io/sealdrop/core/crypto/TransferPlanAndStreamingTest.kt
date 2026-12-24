package io.sealdrop.core.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Random

class TransferPlanAndStreamingTest {
    @Test
    fun `roundtrips standard enhanced and maximum padding plans`() {
        val rng = Random(42L)
        val data = ByteArray(10_000).also { rng.nextBytes(it) }
        val key = CryptoEngine.generateFileKey()
        val baseIv = CryptoEngine.generateIv()

        for (level in PaddingLevel.entries) {
            val plan = UploadPlan.create(data.size.toLong(), level, chunkSizeBytes = 4096)
            val encOut = ByteArrayOutputStream()
            val hasher = ChainedHasher()
            StreamingCrypto.encryptChunkRange(
                input = ByteArrayInputStream(data),
                output = encOut,
                plan = plan,
                chunkRange = 0 until plan.chunkCount,
                key = key,
                baseIv = baseIv,
                hasher = hasher,
            )
            val sha = Base64Url.encode(hasher.digest()!!)
            val meta = FileMetadata(
                filename = "test.bin",
                mimeType = "application/octet-stream",
                sizeBytes = data.size.toLong(),
                storageFormat = "stream-v1",
                chunkSizeBytes = 4096,
                chunkCount = plan.chunkCount,
                padded = if (level == PaddingLevel.STANDARD) true else null,
                paddedSizeBytes = plan.paddedSizeBytes,
                sha256 = sha,
            )
            val dlPlan = DownloadPlan.fromMetadata(meta)
            val decOut = ByteArrayOutputStream()
            val written = StreamingCrypto.decryptStream(
                input = ByteArrayInputStream(encOut.toByteArray()),
                output = decOut,
                plan = dlPlan,
                key = key,
                baseIv = baseIv,
                expectedSha256 = sha,
            )
            assertEquals("size mismatch for $level", data.size.toLong(), written)
            assertArrayEquals("bytes mismatch for $level", data, decOut.toByteArray())
        }
    }

    @Test
    fun `rejects tampered ciphertext and trailing bytes`() {
        val data = ByteArray(6000) { (it * 7).toByte() }
        val key = CryptoEngine.generateFileKey()
        val baseIv = CryptoEngine.generateIv()
        val plan = UploadPlan.create(data.size.toLong(), PaddingLevel.STANDARD, chunkSizeBytes = 4096)
        val encOut = ByteArrayOutputStream()
        val hasher = ChainedHasher()
        StreamingCrypto.encryptChunkRange(ByteArrayInputStream(data), encOut, plan, 0 until plan.chunkCount, key, baseIv, hasher)
        val encBytes = encOut.toByteArray()
        val sha = Base64Url.encode(hasher.digest()!!)
        val dlPlan = DownloadPlan.fromMetadata(
            FileMetadata("a.bin", "application/octet-stream", data.size.toLong(), "stream-v1", 4096, plan.chunkCount, padded = true, sha256 = sha),
        )

        val tampered = encBytes.copyOf().also { it[10] = (it[10].toInt() xor 0x01).toByte() }
        val tamperedFailed = runCatching {
            StreamingCrypto.decryptStream(ByteArrayInputStream(tampered), ByteArrayOutputStream(), dlPlan, key, baseIv, sha)
        }.isFailure
        assertTrue(tamperedFailed)

        val withTrailing = encBytes + byteArrayOf(0x00)
        val trailingFailed = runCatching {
            StreamingCrypto.decryptStream(ByteArrayInputStream(withTrailing), ByteArrayOutputStream(), dlPlan, key, baseIv, sha)
        }.isFailure
        assertTrue(trailingFailed)
    }

    @Test
    fun `parses and rejects SealDrop link variants`() {
        val id = "0123456789abcdef0123456789abcdef"
        val key = CryptoEngine.generateFileKey()
        val send = SealDropLinks.parse(SealDropLinks.buildSendLink(id, key)) as SealDropLink.Send
        assertEquals(id, send.fileId)
        assertArrayEquals(key, send.rawKey)

        val del = SealDropLinks.parse(SealDropLinks.buildDeleteLink(id, "tok123")) as SealDropLink.Delete
        assertEquals("tok123", del.deleteToken)

        val drop = SealDropLinks.parse(SealDropLinks.buildDropLink(id)) as SealDropLink.ReceiveDrop
        assertEquals(id, drop.dropId)

        val owner = SealDropLinks.parse(SealDropLinks.buildOwnerLink(id, "xwing-v1.abc")) as SealDropLink.Owner
        assertEquals("xwing-v1.abc", owner.privateKeyFragment)

        assertNull(SealDropLinks.parse("ftp://sealdrop.io/s/$id#key=${Base64Url.encode(key)}"))
        assertNull(SealDropLinks.parse("http://sealdrop.io/s/$id#key=${Base64Url.encode(key)}"))
        assertNull(SealDropLinks.parse("https://sealdrop.io:99999/s/$id#key=${Base64Url.encode(key)}"))
        assertNull(SealDropLinks.parse("https://sealdrop.io:0/s/$id#key=${Base64Url.encode(key)}"))
        assertNull(SealDropLinks.parse("https://sealdrop.io/s/$id/delete#token=bad\ntok"))
        assertNotNull(SealDropLinks.parse("http://127.0.0.1:8787/s/$id#key=${Base64Url.encode(key)}"))
        assertNotNull(HandoffCrypto.parseHandoffCode("a7kp2m-482-913-774"))
        assertNull(HandoffCrypto.parseHandoffCode("../../123456789"))
    }

    @Test
    fun `streaming hash matches encryptChunkRange and enforces metadata and handoff bounds`() {
        val rng = Random(99L)
        val data = ByteArray(150_000).also { rng.nextBytes(it) } // spans >2 64 KiB read blocks
        val key = CryptoEngine.generateFileKey()
        val baseIv = CryptoEngine.generateIv()
        val chunkSize = 65_536 + 1024 // forces non-64K boundary
        val shaStreaming = StreamingCrypto.computeChainedSha256(
            ByteArrayInputStream(data),
            data.size.toLong(),
            chunkSizeBytes = chunkSize,
        )
        val plan = UploadPlan.create(data.size.toLong(), PaddingLevel.ENHANCED, chunkSizeBytes = chunkSize)
        val hasher = ChainedHasher()
        val encOut = ByteArrayOutputStream()
        StreamingCrypto.encryptChunkRange(
            input = ByteArrayInputStream(data),
            output = encOut,
            plan = plan,
            chunkRange = 0 until plan.chunkCount,
            key = key,
            baseIv = baseIv,
            hasher = hasher,
        )
        assertEquals(shaStreaming, Base64Url.encode(hasher.digest()!!))

        val dlPlan = DownloadPlan.fromMetadata(
            FileMetadata("big.bin", "application/octet-stream", data.size.toLong(), "stream-v1", chunkSize, plan.chunkCount, paddedSizeBytes = plan.paddedSizeBytes, sha256 = shaStreaming),
        )
        val decOut = ByteArrayOutputStream()
        val written = StreamingCrypto.decryptStream(ByteArrayInputStream(encOut.toByteArray()), decOut, dlPlan, key, baseIv, shaStreaming)
        assertEquals(data.size.toLong(), written)
        assertArrayEquals(data, decOut.toByteArray())

        // Cancellation hook stops streaming work
        var calls = 0
        assertTrue(
            runCatching {
                StreamingCrypto.computeChainedSha256(ByteArrayInputStream(data), data.size.toLong(), chunkSize) {
                    if (++calls >= 2) throw IllegalStateException("cancelled")
                }
            }.isFailure,
        )

        // DownloadPlan rejects oversized chunkSizeBytes, excessive paddedSizeBytes, and overflow
        assertTrue(runCatching { DownloadPlan.fromMetadata(FileMetadata("x", "a/b", 100L, chunkSizeBytes = 50_000_000, chunkCount = 1)) }.isFailure)
        assertTrue(runCatching { DownloadPlan.fromMetadata(FileMetadata("x", "a/b", 100L, chunkSizeBytes = 4096, chunkCount = 100_000, paddedSizeBytes = 200_000_000L)) }.isFailure)
        assertTrue(runCatching { DownloadPlan.fromMetadata(FileMetadata("x", "a/b", 3_000_000_000L, chunkSizeBytes = 1)) }.isFailure)

        // Handoff KDF iteration count must match fixed constant
        val enc = HandoffCrypto.encryptHandoffUrl("https://sealdrop.io/s/0123456789abcdef0123456789abcdef")
        assertTrue(runCatching { HandoffCrypto.decryptHandoffUrl(enc.secret, enc.encryptedPayload, enc.payloadIv, enc.kdfSalt, 2_000_000) }.isFailure)
        assertTrue(runCatching { HandoffCrypto.decryptHandoffUrl(enc.secret, enc.encryptedPayload, enc.payloadIv, enc.kdfSalt, 0) }.isFailure)
    }
}
