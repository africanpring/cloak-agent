package com.cloak.agent.ai.model

import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.InputStream

/** Header facts read from a GGUF file. */
data class GgufInfo(
    val version: Int,
    val name: String?,
    val fileType: Long?,
    val quantization: String?,
    val tensorCount: Long,
    val metadataCount: Long,
)

/**
 * Minimal GGUF header reader. It reads only the metadata keys the app shows:
 * `general.name` and `general.file_type`. Everything else is skipped, and the
 * read stops after a byte cap so a broken file cannot hang the app.
 *
 * Format: magic "GGUF", u32 version, u64 tensor count, u64 metadata count,
 * then metadata key/value pairs (string key, u32 type, value).
 */
object GgufHeader {

    const val MAGIC: Int = 0x46554747 // "GGUF" in little endian
    private const val MAX_HEADER_BYTES = 4 * 1024 * 1024
    private const val MAX_METADATA = 256

    private const val TYPE_UINT8 = 0
    private const val TYPE_INT8 = 1
    private const val TYPE_UINT16 = 2
    private const val TYPE_INT16 = 3
    private const val TYPE_UINT32 = 4
    private const val TYPE_INT32 = 5
    private const val TYPE_FLOAT32 = 6
    private const val TYPE_BOOL = 7
    private const val TYPE_STRING = 8
    private const val TYPE_ARRAY = 9
    private const val TYPE_UINT64 = 10
    private const val TYPE_INT64 = 11
    private const val TYPE_FLOAT64 = 12

    /** Reads the header, or returns null when the file is not a GGUF file. */
    fun read(file: File): GgufInfo? {
        if (!file.isFile) return null
        return runCatching { FileInputStream(file).use { read(it) } }.getOrNull()
    }

    fun read(input: InputStream): GgufInfo? = runCatching { readUnsafe(input) }.getOrNull()

    private fun readUnsafe(input: InputStream): GgufInfo {
        val reader = LittleEndianReader(input, MAX_HEADER_BYTES)
        val magic = reader.int()
        if (magic != MAGIC) throw IllegalStateException("Not a GGUF file")
        val version = reader.int()
        val tensorCount = reader.long()
        val metadataCount = reader.long()

        var name: String? = null
        var fileType: Long? = null
        var readCount = 0
        val limit = minOf(metadataCount, MAX_METADATA.toLong())
        while (readCount < limit) {
            val key = reader.string()
            val type = reader.int()
            when (type) {
                TYPE_STRING -> {
                    val value = reader.string()
                    if (key == "general.name") name = value
                }

                TYPE_UINT32, TYPE_INT32 -> {
                    val value = reader.int().toLong() and 0xFFFFFFFFL
                    if (key == "general.file_type") fileType = value
                }

                TYPE_UINT64, TYPE_INT64 -> {
                    val value = reader.long()
                    if (key == "general.file_type") fileType = value
                }

                else -> reader.skipValue(type)
            }
            readCount++
        }

        return GgufInfo(
            version = version,
            name = name?.takeIf { it.isNotBlank() },
            fileType = fileType,
            quantization = quantizationName(fileType),
            tensorCount = tensorCount,
            metadataCount = metadataCount,
        )
    }

    /** llama.cpp `general.file_type` values to short names. */
    fun quantizationName(fileType: Long?): String? = when (fileType) {
        0L -> "F32"
        1L -> "F16"
        2L -> "Q4_0"
        3L -> "Q4_1"
        7L -> "Q8_0"
        8L -> "Q5_0"
        9L -> "Q5_1"
        10L -> "Q2_K"
        11L -> "Q3_K_S"
        12L -> "Q3_K_M"
        13L -> "Q3_K_L"
        14L -> "Q4_K_S"
        15L -> "Q4_K_M"
        16L -> "Q5_K_S"
        17L -> "Q5_K_M"
        18L -> "Q6_K"
        19L -> "IQ2_XXS"
        20L -> "IQ2_XS"
        21L -> "IQ3_XXS"
        22L -> "IQ1_S"
        23L -> "IQ4_NL"
        24L -> "IQ3_S"
        25L -> "IQ2_S"
        26L -> "IQ4_XS"
        27L -> "IQ1_M"
        28L -> "BF16"
        29L -> "Q4_0_4_4"
        30L -> "Q4_0_4_8"
        31L -> "Q4_0_8_8"
        32L -> "TQ1_0"
        33L -> "TQ2_0"
        else -> null
    }

    private class LittleEndianReader(private val input: InputStream, private val maxBytes: Int) {

        private var bytesRead = 0

        fun int(): Int {
            val b0 = byte()
            val b1 = byte()
            val b2 = byte()
            val b3 = byte()
            return (b0 and 0xFF) or ((b1 and 0xFF) shl 8) or
                ((b2 and 0xFF) shl 16) or ((b3 and 0xFF) shl 24)
        }

        fun long(): Long {
            val low = int().toLong() and 0xFFFFFFFFL
            val high = int().toLong() and 0xFFFFFFFFL
            return low or (high shl 32)
        }

        fun string(): String {
            val length = long()
            if (length < 0 || length > maxBytes) throw EOFException("Bad string length $length")
            val bytes = ByteArray(length.toInt())
            var offset = 0
            while (offset < bytes.size) {
                val read = input.read(bytes, offset, bytes.size - offset)
                if (read < 0) throw EOFException("Truncated string")
                offset += read
                bytesRead += read
                checkLimit()
            }
            return String(bytes, Charsets.UTF_8)
        }

        fun skipValue(type: Int) {
            when (type) {
                TYPE_UINT8, TYPE_INT8, TYPE_BOOL -> skip(1)
                TYPE_UINT16, TYPE_INT16 -> skip(2)
                TYPE_UINT32, TYPE_INT32, TYPE_FLOAT32 -> skip(4)
                TYPE_UINT64, TYPE_INT64, TYPE_FLOAT64 -> skip(8)
                TYPE_STRING -> skip(string().toByteArray(Charsets.UTF_8).size)
                TYPE_ARRAY -> {
                    val itemType = int()
                    val count = long()
                    if (count < 0 || count > maxBytes) throw EOFException("Bad array length $count")
                    var index = 0L
                    while (index < count) {
                        skipValue(itemType)
                        index++
                    }
                }

                else -> throw EOFException("Unknown metadata type $type")
            }
        }

        private fun skip(count: Int) {
            val skipped = input.skip(count.toLong())
            bytesRead += skipped.toInt()
            if (skipped < count) throw EOFException("Truncated value")
            checkLimit()
        }

        private fun byte(): Int {
            val value = input.read()
            if (value < 0) throw EOFException("Truncated header")
            bytesRead++
            checkLimit()
            return value
        }

        private fun checkLimit() {
            if (bytesRead > maxBytes) throw EOFException("Header is too large")
        }
    }
}
