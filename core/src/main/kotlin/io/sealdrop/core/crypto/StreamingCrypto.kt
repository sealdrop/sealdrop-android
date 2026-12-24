package io.sealdrop.core.crypto

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class TransferFormatException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

class ChainedHasher {
    private var state: ByteArray? = null
    private var activeDigest: MessageDigest? = null

    fun beginChunk() {
        val md = MessageDigest.getInstance("SHA-256")
        val prev = state
        if (prev != null) {
            md.update(prev)
        }
        activeDigest = md
    }

    fun updateChunk(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
        val md = activeDigest ?: error("beginChunk() must be called before updateChunk()")
        md.update(bytes, offset, length)
    }

    fun finishChunk() {
        val md = activeDigest ?: error("beginChunk() must be called before finishChunk()")
        state = md.digest()
        activeDigest = null
    }

    fun update(chunk: ByteArray, offset: Int = 0, length: Int = chunk.size - offset) {
        beginChunk()
        updateChunk(chunk, offset, length)
        finishChunk()
    }

    fun digest(): ByteArray? = state?.copyOf()
}

data class UploadPlan(
    val fileSize: Long,
    val chunkSizeBytes: Int = StreamingCrypto.CHUNK_SIZE_BYTES,
    val realChunkCount: Int,
    val chunkCount: Int,
    val partCount: Int,
    val paddedSizeBytes: Long?,
) {
    fun chunkRange(partIndex: Int): IntRange {
        require(partIndex in 0 until partCount) { "invalid part index $partIndex" }
        val start = partIndex * StreamingCrypto.TRANSPORT_CHUNKS_PER_PART
        val end = minOf(start + StreamingCrypto.TRANSPORT_CHUNKS_PER_PART, chunkCount)
        return start until end
    }

    fun originalChunkLength(chunkIndex: Int): Int {
        require(chunkIndex in 0 until realChunkCount) { "invalid chunk index $chunkIndex" }
        val start = chunkIndex.toLong() * chunkSizeBytes
        val length = minOf(chunkSizeBytes.toLong(), fileSize - start)
        return length.toInt()
    }

    fun encryptedPlaintextLength(chunkIndex: Int): Int {
        require(chunkIndex in 0 until chunkCount) { "invalid chunk index $chunkIndex" }
        if (paddedSizeBytes != null) {
            return minOf(chunkSizeBytes.toLong(), paddedSizeBytes - chunkIndex.toLong() * chunkSizeBytes).toInt()
        }
        val original = originalChunkLength(chunkIndex)
        return if (chunkIndex == chunkCount - 1) Padding.paddedLength(original.toLong()).toInt() else original
    }

    fun encryptedChunkLength(chunkIndex: Int): Int =
        encryptedPlaintextLength(chunkIndex) + CryptoEngine.GCM_TAG_BYTES

    fun partEncryptedLength(partIndex: Int): Long =
        chunkRange(partIndex).sumOf { encryptedChunkLength(it).toLong() }

    companion object {
        fun create(
            fileSize: Long,
            paddingLevel: PaddingLevel = PaddingLevel.STANDARD,
            chunkSizeBytes: Int = StreamingCrypto.CHUNK_SIZE_BYTES,
        ): UploadPlan = createWithPaddedSize(
            fileSize = fileSize,
            paddedSizeBytes = Padding.targetSizeForLevel(fileSize, paddingLevel),
            chunkSizeBytes = chunkSizeBytes,
        )

        fun createWithPaddedSize(
            fileSize: Long,
            paddedSizeBytes: Long? = null,
            chunkSizeBytes: Int = StreamingCrypto.CHUNK_SIZE_BYTES,
        ): UploadPlan {
            if (fileSize <= 0L) throw TransferFormatException("Empty files are not supported.")
            if (fileSize > StreamingCrypto.MAX_FILE_SIZE_BYTES) {
                throw TransferFormatException("File exceeds the 200 GiB upload limit.")
            }
            if (chunkSizeBytes <= 0) throw TransferFormatException("Invalid chunk size.")
            val realCountLong = (fileSize + chunkSizeBytes - 1L) / chunkSizeBytes
            if (realCountLong > Int.MAX_VALUE.toLong()) {
                throw TransferFormatException("File has too many chunks.")
            }
            val realCount = realCountLong.toInt()
            val effectivePadded: Long?
            val totalChunks: Int
            if (paddedSizeBytes != null) {
                if (paddedSizeBytes < fileSize) throw TransferFormatException("Invalid padded size.")
                if (paddedSizeBytes > fileSize) {
                    if (paddedSizeBytes > StreamingCrypto.MAX_FILE_SIZE_BYTES) {
                        throw TransferFormatException("Padded file exceeds the 200 GiB upload limit.")
                    }
                    effectivePadded = paddedSizeBytes
                    val totalLong = (paddedSizeBytes + chunkSizeBytes - 1L) / chunkSizeBytes
                    if (totalLong > Int.MAX_VALUE.toLong()) {
                        throw TransferFormatException("File has too many chunks.")
                    }
                    totalChunks = totalLong.toInt()
                } else {
                    effectivePadded = null
                    totalChunks = realCount
                }
            } else {
                effectivePadded = null
                totalChunks = realCount
            }
            val parts = (totalChunks + StreamingCrypto.TRANSPORT_CHUNKS_PER_PART - 1) /
                StreamingCrypto.TRANSPORT_CHUNKS_PER_PART
            return UploadPlan(fileSize, chunkSizeBytes, realCount, totalChunks, parts, effectivePadded)
        }
    }
}

data class DownloadPlan(
    val originalSize: Long,
    val chunkSizeBytes: Int,
    val chunkCount: Int,
    val decryptLength: Long,
    val expectedEncryptedSize: Long,
) {
    fun plaintextChunkLength(chunkIndex: Int): Int {
        val remaining = decryptLength - chunkIndex.toLong() * chunkSizeBytes
        return minOf(chunkSizeBytes.toLong(), maxOf(0L, remaining)).toInt()
    }

    fun encryptedChunkLength(chunkIndex: Int): Int =
        plaintextChunkLength(chunkIndex) + CryptoEngine.GCM_TAG_BYTES

    companion object {
        fun fromMetadata(metadata: FileMetadata, fallbackChunkCount: Int? = null): DownloadPlan {
            val originalSize = metadata.sizeBytes
            if (originalSize <= 0L || originalSize > StreamingCrypto.MAX_FILE_SIZE_BYTES) {
                throw TransferFormatException("Invalid file size in metadata.")
            }
            val chunkSize = metadata.chunkSizeBytes ?: StreamingCrypto.CHUNK_SIZE_BYTES
            if (chunkSize <= 0 || chunkSize > StreamingCrypto.CHUNK_SIZE_BYTES) {
                throw TransferFormatException("Invalid chunk size in metadata.")
            }
            val fallbackCountLong = maxOf(1L, (originalSize + chunkSize - 1L) / chunkSize)
            if (fallbackCountLong > Int.MAX_VALUE.toLong()) {
                throw TransferFormatException("Invalid chunk count in metadata.")
            }
            val chunkCount = metadata.chunkCount ?: fallbackChunkCount ?: fallbackCountLong.toInt()
            if (chunkCount <= 0) throw TransferFormatException("Invalid chunk count in metadata.")

            val decryptLength = when {
                metadata.paddedSizeBytes != null -> {
                    val maxAllowed = Padding.maxAllowedPaddedSize(originalSize)
                    if (metadata.paddedSizeBytes < originalSize || metadata.paddedSizeBytes > maxAllowed) {
                        throw TransferFormatException("Invalid padded size in metadata.")
                    }
                    metadata.paddedSizeBytes
                }
                metadata.padded == true -> {
                    val lastOriginal = originalSize - (chunkCount - 1).toLong() * chunkSize
                    if (lastOriginal <= 0L || lastOriginal > chunkSize) {
                        throw TransferFormatException("Invalid padded chunk length in metadata.")
                    }
                    (chunkCount - 1).toLong() * chunkSize + Padding.paddedLength(lastOriginal)
                }
                else -> originalSize
            }

            val expectedChunkCountLong = (decryptLength + chunkSize - 1L) / chunkSize
            if (expectedChunkCountLong > Int.MAX_VALUE.toLong() || chunkCount.toLong() != expectedChunkCountLong) {
                throw TransferFormatException("Chunk count does not match declared length.")
            }
            val encryptedPayload = decryptLength + chunkCount.toLong() * CryptoEngine.GCM_TAG_BYTES
            return DownloadPlan(originalSize, chunkSize, chunkCount, decryptLength, encryptedPayload)
        }
    }
}

object StreamingCrypto {
    const val CHUNK_SIZE_BYTES = 10 * 1024 * 1024 // 10 MiB
    const val TRANSPORT_CHUNKS_PER_PART = 8
    const val MAX_FILE_SIZE_BYTES = 200L * 1024 * 1024 * 1024 // 200 GiB
    private const val IO_BUFFER_BYTES = 64 * 1024 // 64 KiB

    fun deriveChunkIv(baseIv: ByteArray, chunkIndex: Long): ByteArray {
        require(baseIv.size == CryptoEngine.IV_BYTES) { "baseIv must be 12 bytes" }
        require(chunkIndex >= 0L) { "chunkIndex must be non-negative" }
        val iv = baseIv.copyOf()
        for (i in 0 until 8) {
            val idxByte = ((chunkIndex ushr (i * 8)) and 0xffL).toInt()
            iv[CryptoEngine.IV_BYTES - 1 - i] = (baseIv[CryptoEngine.IV_BYTES - 1 - i].toInt() xor idxByte).toByte()
        }
        return iv
    }

    private fun deriveLegacyBuggyChunkIv(baseIv: ByteArray, chunkIndex: Long): ByteArray {
        val iv = baseIv.copyOf()
        val idx32 = chunkIndex.toInt()
        for (i in 0 until 8) {
            val shift = (i * 8) and 31
            val idxByte = (idx32 shr shift) and 0xff
            iv[CryptoEngine.IV_BYTES - 1 - i] = (baseIv[CryptoEngine.IV_BYTES - 1 - i].toInt() xor idxByte).toByte()
        }
        return iv
    }

    fun encryptChunk(
        plaintext: ByteArray,
        key: ByteArray,
        baseIv: ByteArray,
        chunkIndex: Long,
    ): ByteArray = CryptoEngine.encryptAesGcm(plaintext, key, deriveChunkIv(baseIv, chunkIndex))

    fun decryptChunk(
        ciphertext: ByteArray,
        key: ByteArray,
        baseIv: ByteArray,
        chunkIndex: Long,
    ): ByteArray = decryptChunkSlice(ciphertext, 0, ciphertext.size, key, baseIv, chunkIndex)

    private fun decryptChunkSlice(
        ciphertext: ByteArray,
        offset: Int,
        length: Int,
        key: ByteArray,
        baseIv: ByteArray,
        chunkIndex: Long,
    ): ByteArray = try {
        CryptoEngine.decryptAesGcm(ciphertext, offset, length, key, deriveChunkIv(baseIv, chunkIndex))
    } catch (err: AEADBadTagException) {
        if (chunkIndex in 1L..0xFFFF_FFFFL) {
            CryptoEngine.decryptAesGcm(ciphertext, offset, length, key, deriveLegacyBuggyChunkIv(baseIv, chunkIndex))
        } else {
            throw err
        }
    }

    fun readFully(input: InputStream, target: ByteArray, length: Int = target.size): Int {
        var offset = 0
        while (offset < length) {
            val n = input.read(target, offset, length - offset)
            if (n < 0) break
            offset += n
        }
        return offset
    }

    /**
     * Reads [input] in 64 KiB streaming blocks, hashes original unpadded bytes, pads per [plan],
     * and streams encrypted `stream-v1` bytes directly through AES-GCM into [output].
     * Keeps peak heap allocation under ~256 KiB regardless of chunk or padding size.
     */
    fun encryptChunkRange(
        input: InputStream,
        output: OutputStream,
        plan: UploadPlan,
        chunkRange: IntRange,
        key: ByteArray,
        baseIv: ByteArray,
        hasher: ChainedHasher? = null,
        onBytesRead: ((Long) -> Unit)? = null,
        checkCancelled: (() -> Unit)? = null,
    ): Long {
        require(key.size == CryptoEngine.KEY_BYTES) { "AES-256 key must be 32 bytes" }
        var totalEncrypted = 0L
        var totalPlainRead = 0L
        val inBuf = ByteArray(IO_BUFFER_BYTES)
        var outBuf = ByteArray(IO_BUFFER_BYTES + CryptoEngine.GCM_TAG_BYTES + 16)
        val secretKey = SecretKeySpec(key, "AES")

        try {
            for (chunkIndex in chunkRange) {
                checkCancelled?.invoke()
                val iv = deriveChunkIv(baseIv, chunkIndex.toLong())
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(CryptoEngine.GCM_TAG_BITS, iv))

                val expectedRealLen = if (chunkIndex < plan.realChunkCount) plan.originalChunkLength(chunkIndex) else 0
                val encPlainLen = plan.encryptedPlaintextLength(chunkIndex)
                if (expectedRealLen > 0) {
                    hasher?.beginChunk()
                }

                var realRemaining = expectedRealLen
                while (realRemaining > 0) {
                    checkCancelled?.invoke()
                    val want = minOf(inBuf.size, realRemaining)
                    val read = readFully(input, inBuf, want)
                    if (read != want) {
                        throw TransferFormatException("The selected file changed while it was being uploaded.")
                    }
                    hasher?.updateChunk(inBuf, 0, read)
                    totalPlainRead += read
                    onBytesRead?.invoke(totalPlainRead)

                    val needOut = cipher.getOutputSize(read)
                    if (outBuf.size < needOut) outBuf = ByteArray(needOut)
                    val produced = cipher.update(inBuf, 0, read, outBuf, 0)
                    if (produced > 0) {
                        output.write(outBuf, 0, produced)
                        totalEncrypted += produced
                    }
                    realRemaining -= read
                }
                if (expectedRealLen > 0) {
                    hasher?.finishChunk()
                }

                var padRemaining = encPlainLen - expectedRealLen
                while (padRemaining > 0) {
                    checkCancelled?.invoke()
                    val padLen = minOf(inBuf.size, padRemaining)
                    CryptoEngine.fillRandom(inBuf, 0, padLen)
                    val needOut = cipher.getOutputSize(padLen)
                    if (outBuf.size < needOut) outBuf = ByteArray(needOut)
                    val produced = cipher.update(inBuf, 0, padLen, outBuf, 0)
                    if (produced > 0) {
                        output.write(outBuf, 0, produced)
                        totalEncrypted += produced
                    }
                    padRemaining -= padLen
                }

                val finalNeed = cipher.getOutputSize(0)
                if (outBuf.size < finalNeed) outBuf = ByteArray(finalNeed)
                val finalLen = cipher.doFinal(outBuf, 0)
                if (finalLen > 0) {
                    output.write(outBuf, 0, finalLen)
                    totalEncrypted += finalLen
                }
            }
        } finally {
            inBuf.fill(0)
        }
        return totalEncrypted
    }

    /**
     * Computes the chained SHA-256 digest of [input] using [chunkSizeBytes] boundaries
     * with a constant 64 KiB read buffer.
     */
    fun computeChainedSha256(
        input: InputStream,
        expectedSize: Long,
        chunkSizeBytes: Int = CHUNK_SIZE_BYTES,
        checkCancelled: (() -> Unit)? = null,
    ): String {
        val hasher = ChainedHasher()
        val buf = ByteArray(IO_BUFFER_BYTES)
        var remaining = expectedSize
        while (remaining > 0L) {
            val chunkTarget = minOf(chunkSizeBytes.toLong(), remaining)
            var chunkRemaining = chunkTarget
            hasher.beginChunk()
            while (chunkRemaining > 0L) {
                checkCancelled?.invoke()
                val want = minOf(buf.size.toLong(), chunkRemaining).toInt()
                val got = readFully(input, buf, want)
                if (got != want) throw TransferFormatException("File changed before upload started.")
                hasher.updateChunk(buf, 0, got)
                chunkRemaining -= got
            }
            hasher.finishChunk()
            remaining -= chunkTarget
        }
        val extra = input.read()
        if (extra >= 0) throw TransferFormatException("File changed before upload started.")
        val digest = hasher.digest() ?: throw TransferFormatException("Empty files are not supported.")
        return Base64Url.encode(digest)
    }

    /**
     * Decrypts a `stream-v1` encrypted input stream into [output], stripping padding,
     * rejecting truncation or trailing data, and verifying chained SHA-256 if present.
     */
    fun decryptStream(
        input: InputStream,
        output: OutputStream,
        plan: DownloadPlan,
        key: ByteArray,
        baseIv: ByteArray,
        expectedSha256: String?,
        onProgress: ((Long) -> Unit)? = null,
        checkCancelled: (() -> Unit)? = null,
    ): Long {
        val hasher = if (expectedSha256 != null) ChainedHasher() else null
        var originalRemaining = plan.originalSize
        var written = 0L
        val encBuf = ByteArray(plan.chunkSizeBytes + CryptoEngine.GCM_TAG_BYTES)

        try {
            for (chunkIndex in 0 until plan.chunkCount) {
                checkCancelled?.invoke()
                val encLen = plan.encryptedChunkLength(chunkIndex)
                val read = readFully(input, encBuf, encLen)
                if (read != encLen) {
                    throw TransferFormatException("The download was incomplete or damaged.", EOFException())
                }
                val decrypted = decryptChunkSlice(encBuf, 0, encLen, key, baseIv, chunkIndex.toLong())
                val emitLen = minOf(decrypted.size.toLong(), originalRemaining).toInt()
                if (emitLen > 0) {
                    hasher?.update(decrypted, 0, emitLen)
                    output.write(decrypted, 0, emitLen)
                    originalRemaining -= emitLen
                    written += emitLen
                    onProgress?.invoke(written)
                }
                decrypted.fill(0)
            }
        } finally {
            encBuf.fill(0)
        }

        if (input.read() >= 0) {
            throw TransferFormatException("The download contained unexpected extra data.")
        }

        if (expectedSha256 != null) {
            val actual = hasher?.digest()?.let { Base64Url.encode(it) }
            if (actual == null || !constantTimeEquals(actual, expectedSha256)) {
                throw TransferFormatException("Integrity verification failed. The downloaded file was discarded.")
            }
        }

        return written
    }

    fun constantTimeEquals(a: String, b: String): Boolean {
        val ab = a.toByteArray(Charsets.UTF_8)
        val bb = b.toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(ab, bb)
    }
}
