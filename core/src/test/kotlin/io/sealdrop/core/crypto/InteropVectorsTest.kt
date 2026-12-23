package io.sealdrop.core.crypto

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class InteropVectorsTest {
    private val root by lazy {
        val text = javaClass.classLoader.getResourceAsStream("interop-vectors.json")
            ?.bufferedReader(Charsets.UTF_8)?.readText()
            ?: error("Missing interop-vectors.json resource")
        Json.parseToJsonElement(text).jsonObject
    }

    @Test
    fun `streaming chunks, IV derivation, and chained SHA-256 match web crypto`() {
        val s = root["streaming"]!!.jsonObject
        val key = Base64Url.decode(s["fileKey"]!!.jsonPrimitive.content)
        val baseIv = Base64Url.decode(s["baseIv"]!!.jsonPrimitive.content)
        val plainChunks = s["plainChunks"]!!.jsonArray.map { Base64Url.decode(it.jsonPrimitive.content) }
        val encChunks = s["encryptedChunks"]!!.jsonArray.map { Base64Url.decode(it.jsonPrimitive.content) }
        val expectedSha = s["chainedSha256"]!!.jsonPrimitive.content

        val derivedIvs = s["derivedIvs"]!!.jsonObject
        for ((idxStr, expectedIvEl) in derivedIvs) {
            val actualIv = StreamingCrypto.deriveChunkIv(baseIv, idxStr.toLong())
            assertEquals("IV mismatch for chunk $idxStr", expectedIvEl.jsonPrimitive.content, Base64Url.encode(actualIv))
        }

        val hasher = ChainedHasher()
        for (i in plainChunks.indices) {
            val dec = StreamingCrypto.decryptChunk(encChunks[i], key, baseIv, i.toLong())
            assertArrayEquals("chunk $i plaintext mismatch", plainChunks[i], dec)
            hasher.update(dec)
        }
        assertEquals(expectedSha, Base64Url.encode(hasher.digest()!!))

        // Full decryptStream verification
        val streamIn = ByteArrayOutputStream()
        encChunks.forEach { streamIn.write(it) }
        val totalSize = plainChunks.sumOf { it.size.toLong() }
        val plan = DownloadPlan.fromMetadata(
            FileMetadata(
                filename = "x",
                mimeType = "application/octet-stream",
                sizeBytes = totalSize,
                storageFormat = "stream-v1",
                chunkSizeBytes = 1024,
                chunkCount = plainChunks.size,
            ),
        )
        val out = ByteArrayOutputStream()
        val written = StreamingCrypto.decryptStream(
            ByteArrayInputStream(streamIn.toByteArray()),
            out,
            plan,
            key,
            baseIv,
            expectedSha,
        )
        assertEquals(totalSize, written)
        val expectedPlain = ByteArrayOutputStream().also { b -> plainChunks.forEach { b.write(it) } }.toByteArray()
        assertArrayEquals(expectedPlain, out.toByteArray())
    }

    @Test
    fun `metadata decryption matches web crypto unicode payload`() {
        val key = Base64Url.decode(root["streaming"]!!.jsonObject["fileKey"]!!.jsonPrimitive.content)
        val m = root["metadata"]!!.jsonObject
        val iv = Base64Url.decode(m["metadataIv"]!!.jsonPrimitive.content)
        val ct = Base64Url.decode(m["encryptedMetadata"]!!.jsonPrimitive.content)
        val plain = m["plain"]!!.jsonObject

        val decrypted = CryptoEngine.decryptMetadata(ct, key, iv)
        assertEquals(plain["filename"]!!.jsonPrimitive.content, decrypted.filename)
        assertEquals(plain["mimeType"]!!.jsonPrimitive.content, decrypted.mimeType)
        assertEquals(plain["sizeBytes"]!!.jsonPrimitive.long, decrypted.sizeBytes)
        assertEquals(plain["note"]!!.jsonPrimitive.content, decrypted.note)
        assertEquals(plain["sha256"]!!.jsonPrimitive.content, decrypted.sha256)
        assertEquals(true, decrypted.padded)
    }

    @Test
    fun `padding formulas match web crypto`() {
        val p = root["padding"]!!.jsonObject
        for ((k, v) in p["standard"]!!.jsonObject) {
            assertEquals(v.jsonPrimitive.long, Padding.paddedLength(k.toLong()))
        }
        for ((k, v) in p["enhanced"]!!.jsonObject) {
            assertEquals(v.jsonPrimitive.long, Padding.enhancedPaddedSize(k.toLong()))
        }
        for ((k, v) in p["maximum"]!!.jsonObject) {
            assertEquals(v.jsonPrimitive.long, Padding.maximumPaddedSize(k.toLong()))
        }
    }

    @Test
    fun `passphrase and access code unwrapping match web crypto`() {
        val expectedKey = Base64Url.decode(root["streaming"]!!.jsonObject["fileKey"]!!.jsonPrimitive.content)

        val pp = root["passphrase"]!!.jsonObject
        val parsedPp = SealDropLinks.parse(pp["link"]!!.jsonPrimitive.content) as SealDropLink.Send
        assertEquals(false, parsedPp.isAccessCode)
        val ppKey = PassphraseCrypto.unwrapKeyWithPassphrase(
            parsedPp.wrappedKey!!,
            pp["passphrase"]!!.jsonPrimitive.content,
            parsedPp.salt!!,
            parsedPp.iv!!,
        )
        assertArrayEquals(expectedKey, ppKey)

        val ac = root["accessCode"]!!.jsonObject
        val parsedAc = SealDropLinks.parse(ac["link"]!!.jsonPrimitive.content) as SealDropLink.Send
        assertEquals(true, parsedAc.isAccessCode)
        val acKey = PassphraseCrypto.unwrapKeyWithAccessCode(
            parsedAc.wrappedKey!!,
            ac["code"]!!.jsonPrimitive.content.lowercase(),
            parsedAc.salt!!,
            parsedAc.iv!!,
        )
        assertArrayEquals(expectedKey, acKey)
    }

    @Test
    fun `handoff code parsing and decryption match web crypto`() {
        val h = root["handoff"]!!.jsonObject
        val parsed = HandoffCrypto.parseHandoffCode(h["displayCode"]!!.jsonPrimitive.content)
        assertNotNull(parsed)
        assertEquals(h["handoffId"]!!.jsonPrimitive.content, parsed!!.handoffId)
        assertEquals(h["secret"]!!.jsonPrimitive.content, parsed.secret)

        val url = HandoffCrypto.decryptHandoffUrl(
            parsed.secret,
            h["encryptedPayload"]!!.jsonPrimitive.content,
            h["payloadIv"]!!.jsonPrimitive.content,
            h["kdfSalt"]!!.jsonPrimitive.content,
            h["kdfIterations"]!!.jsonPrimitive.content.toInt(),
        )
        assertEquals(h["url"]!!.jsonPrimitive.content, url)
    }

    @Test
    fun `xwing decapsulates web crypto ciphertext and roundtrips fresh Kotlin keypair`() {
        val x = root["xwing"]!!.jsonObject
        val expectedKey = Base64Url.decode(x["fileKey"]!!.jsonPrimitive.content)
        val unwrapped = XWingCrypto.unwrapFileKey(
            wrappedKey = x["wrappedKey"]!!.jsonPrimitive.content,
            kemCiphertext = x["kemCiphertext"]!!.jsonPrimitive.content,
            wrappedKeyIv = x["wrappedKeyIv"]!!.jsonPrimitive.content,
            ownerPrivateKeyFragment = x["privateKeyFragment"]!!.jsonPrimitive.content,
            dropId = x["dropId"]!!.jsonPrimitive.content,
        )
        assertArrayEquals(expectedKey, unwrapped)

        // Fresh Kotlin keypair + wrap + unwrap
        val kp = XWingCrypto.generateOwnerKeyPair()
        assertEquals(XWingCrypto.PUBLIC_KEY_BYTES, Base64Url.decode(kp.publicKey).size)
        assertTrue(kp.privateKeyFragment.startsWith(XWingCrypto.PRIVATE_KEY_PREFIX))
        val fileKey = CryptoEngine.generateFileKey()
        val wrapped = XWingCrypto.wrapFileKey(fileKey, kp.publicKey, "0123456789abcdef0123456789abcdef")
        assertEquals(XWingCrypto.CIPHERTEXT_BYTES, Base64Url.decode(wrapped.kemCiphertext).size)
        val recovered = XWingCrypto.unwrapFileKey(
            wrapped.wrappedKey,
            wrapped.kemCiphertext,
            wrapped.wrappedKeyIv,
            kp.privateKeyFragment,
            "0123456789abcdef0123456789abcdef",
        )
        assertArrayEquals(fileKey, recovered)
    }

    @Test
    fun `legacy P-256 unwrap matches web crypto`() {
        val p = root["p256"]!!.jsonObject
        val expectedKey = Base64Url.decode(p["fileKey"]!!.jsonPrimitive.content)
        val unwrapped = P256KeyExchange.unwrapFileKey(
            wrappedKey = p["wrappedKey"]!!.jsonPrimitive.content,
            ephemeralPublicKey = p["ephemeralPublicKey"]!!.jsonPrimitive.content,
            wrappedKeyIv = p["wrappedKeyIv"]!!.jsonPrimitive.content,
            ownerPrivateKeyFragment = p["privateKeyFragment"]!!.jsonPrimitive.content,
        )
        assertArrayEquals(expectedKey, unwrapped)
    }
}
