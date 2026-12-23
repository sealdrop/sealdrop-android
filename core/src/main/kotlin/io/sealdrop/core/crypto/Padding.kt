package io.sealdrop.core.crypto

enum class PaddingLevel(val id: String) {
    STANDARD("standard"),
    ENHANCED("enhanced"),
    MAXIMUM("maximum"),
}

object Padding {
    const val PADDING_BLOCK_BYTES = 4096L
    private const val MIB = 1024L * 1024L
    private val MAXIMUM_BUCKETS = longArrayOf(
        10_000_000L,
        50_000_000L,
        100_000_000L,
        500_000_000L,
        1_073_741_824L,
    )

    fun paddedLength(originalLength: Long): Long {
        if (originalLength <= 0L) return 0L
        val remainder = originalLength % PADDING_BLOCK_BYTES
        return if (remainder == 0L) originalLength else originalLength + (PADDING_BLOCK_BYTES - remainder)
    }

    fun enhancedPaddedSize(fileSize: Long): Long {
        if (fileSize <= 0L) return MIB
        return ((fileSize + MIB - 1L) / MIB) * MIB
    }

    fun maximumPaddedSize(fileSize: Long): Long {
        for (bucket in MAXIMUM_BUCKETS) {
            if (fileSize <= bucket) return bucket
        }
        return fileSize
    }

    fun targetSizeForLevel(fileSize: Long, level: PaddingLevel): Long? = when (level) {
        PaddingLevel.STANDARD -> null
        PaddingLevel.ENHANCED -> enhancedPaddedSize(fileSize).takeIf { it > fileSize }
        PaddingLevel.MAXIMUM -> maximumPaddedSize(fileSize).takeIf { it > fileSize }
    }

    fun maxAllowedPaddedSize(fileSize: Long, maxFileSizeBytes: Long = StreamingCrypto.MAX_FILE_SIZE_BYTES): Long {
        if (fileSize <= 0L) return 0L
        val allowed = maxOf(fileSize, enhancedPaddedSize(fileSize), maximumPaddedSize(fileSize))
        return minOf(maxFileSizeBytes, allowed)
    }

    fun padToBlock(data: ByteArray): ByteArray {
        val target = paddedLength(data.size.toLong()).toInt()
        if (target == data.size) return data
        val out = ByteArray(target)
        data.copyInto(out, 0)
        val pad = CryptoEngine.randomBytes(target - data.size)
        pad.copyInto(out, data.size)
        return out
    }

    fun padToSize(data: ByteArray, targetSize: Int): ByteArray {
        if (data.size >= targetSize) return data
        val out = ByteArray(targetSize)
        data.copyInto(out, 0)
        val pad = CryptoEngine.randomBytes(targetSize - data.size)
        pad.copyInto(out, data.size)
        return out
    }
}
