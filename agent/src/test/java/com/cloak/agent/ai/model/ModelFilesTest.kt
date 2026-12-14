package com.cloak.agent.ai.model

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelFilesTest {

    // --- size rules ---

    @Test
    fun refusesAnUnknownSize() {
        assertTrue(ModelLimits.check(null) is ModelLimits.SizeCheck.Refused)
        assertTrue(ModelLimits.check(-5) is ModelLimits.SizeCheck.Refused)
    }

    @Test
    fun refusesTinyAndHugeFiles() {
        assertTrue(ModelLimits.check(10) is ModelLimits.SizeCheck.Refused)
        assertTrue(ModelLimits.check(ModelLimits.MAX_BYTES + 1) is ModelLimits.SizeCheck.Refused)
    }

    @Test
    fun acceptsNormalModels() {
        val check = ModelLimits.check(2L * 1024 * 1024 * 1024)
        assertTrue(check is ModelLimits.SizeCheck.Ok)
        assertNull((check as ModelLimits.SizeCheck.Ok).warning)
    }

    @Test
    fun warnsAboveThreeGigabytes() {
        val check = ModelLimits.check(3_500_000_000L)
        assertTrue(check is ModelLimits.SizeCheck.Ok)
        assertTrue((check as ModelLimits.SizeCheck.Ok).warning != null)
    }

    @Test
    fun formatsSizes() {
        assertEquals("500 B", ModelLimits.formatSize(500))
        assertEquals("1.0 MB", ModelLimits.formatSize(1024L * 1024))
        assertEquals("4.00 GB", ModelLimits.formatSize(4L * 1024 * 1024 * 1024))
    }

    // --- GGUF header ---

    private fun gguf(
        name: String? = "Tiny Test Model",
        fileType: Int? = 15,
        version: Int = 3,
        magic: Int = GgufHeader.MAGIC,
    ): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            fun intLE(value: Int) {
                out.write(value and 0xFF)
                out.write((value shr 8) and 0xFF)
                out.write((value shr 16) and 0xFF)
                out.write((value shr 24) and 0xFF)
            }

            fun longLE(value: Long) {
                intLE((value and 0xFFFFFFFFL).toInt())
                intLE(((value shr 32) and 0xFFFFFFFFL).toInt())
            }

            fun string(value: String) {
                val data = value.toByteArray(Charsets.UTF_8)
                longLE(data.size.toLong())
                out.write(data)
            }

            intLE(magic)
            intLE(version)
            longLE(2) // tensor count
            longLE(((if (name != null) 1 else 0) + (if (fileType != null) 1 else 0)).toLong())

            if (name != null) {
                string("general.name")
                intLE(8)
                string(name)
            }
            if (fileType != null) {
                string("general.file_type")
                intLE(4)
                intLE(fileType)
            }
        }
        return bytes.toByteArray()
    }

    @Test
    fun readsNameAndQuantization() {
        val info = GgufHeader.read(gguf().inputStream())

        assertEquals(3, info!!.version)
        assertEquals("Tiny Test Model", info.name)
        assertEquals("Q4_K_M", info.quantization)
        assertEquals(2L, info.tensorCount)
    }

    @Test
    fun readsOtherQuantizations() {
        assertEquals("Q8_0", GgufHeader.read(gguf(fileType = 7).inputStream())!!.quantization)
        assertEquals("F16", GgufHeader.read(gguf(fileType = 1).inputStream())!!.quantization)
        assertNull(GgufHeader.read(gguf(fileType = 99).inputStream())!!.quantization)
    }

    @Test
    fun rejectsBadMagicAndTruncatedHeaders() {
        assertNull(GgufHeader.read(gguf(magic = 0x12345678).inputStream()))
        assertNull(GgufHeader.read("GGUF".toByteArray().inputStream()))
        assertNull(GgufHeader.read(ByteArray(0).inputStream()))
    }

    @Test
    fun handlesAMissingName() {
        val info = GgufHeader.read(gguf(name = null).inputStream())
        assertNull(info!!.name)
        assertEquals("Q4_K_M", info.quantization)
    }

    @Test
    fun safeFileNameStripsUnsafeCharacters() {
        assertEquals("model.gguf", ModelStore.safeFileName("model.gguf"))
        assertEquals("a_b.gguf", ModelStore.safeFileName("a b.gguf"))
        assertEquals("evil.gguf", ModelStore.safeFileName("../../evil"))
        assertEquals("x.gguf", ModelStore.safeFileName("x"))
    }
}
