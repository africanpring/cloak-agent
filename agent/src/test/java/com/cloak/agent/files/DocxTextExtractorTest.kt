package com.cloak.agent.files

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocxTextExtractorTest {

    private fun docx(xml: String): ByteArrayInputStream {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write(xml.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("[Content_Types].xml"))
            zip.write("<Types/>".toByteArray())
            zip.closeEntry()
        }
        return ByteArrayInputStream(bytes.toByteArray())
    }

    @Test
    fun extractsParagraphsAsLines() {
        val xml = """
            <w:document><w:body>
              <w:p><w:r><w:t>First line</w:t></w:r></w:p>
              <w:p><w:r><w:t>Second &amp; last line</w:t></w:r></w:p>
            </w:body></w:document>
        """.trimIndent()

        val result = DocxTextExtractor.extract(docx(xml), maxChars = 10_000)

        assertTrue(result.foundDocumentXml)
        assertEquals("First line\nSecond & last line", result.text)
        assertFalse(result.truncated)
    }

    @Test
    fun decodesNumericEntities() {
        val xml = "<w:p><w:r><w:t>&#65;&#x42;</w:t></w:r></w:p>"
        val result = DocxTextExtractor.extract(docx(xml), maxChars = 1_000)
        assertEquals("AB", result.text)
    }

    @Test
    fun truncatesLongText() {
        val xml = "<w:p><w:r><w:t>${"x".repeat(500)}</w:t></w:r></w:p>"
        val result = DocxTextExtractor.extract(docx(xml), maxChars = 50)
        assertEquals(50, result.text.length)
        assertTrue(result.truncated)
    }

    @Test
    fun reportsMissingDocumentXml() {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry("other.xml"))
            zip.write("<x/>".toByteArray())
            zip.closeEntry()
        }
        val result = DocxTextExtractor.extract(ByteArrayInputStream(bytes.toByteArray()))
        assertFalse(result.foundDocumentXml)
        assertEquals("", result.text)
    }

    @Test
    fun brokenZipDoesNotThrow() {
        val result = DocxTextExtractor.extract(ByteArrayInputStream("not a zip".toByteArray()))
        assertFalse(result.foundDocumentXml)
    }
}
