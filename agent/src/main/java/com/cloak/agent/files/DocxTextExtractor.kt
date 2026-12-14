package com.cloak.agent.files

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Reads the main text of a .docx file with java.util.zip.
 *
 * A .docx is a ZIP with word/document.xml inside. The XML is stripped to plain
 * text here: paragraphs become newlines, tabs stay tabs, entities are decoded.
 * This is a best-effort reader, not a full Word layout engine. It never throws
 * on bad input; [Result.foundDocumentXml] says whether a real docx was seen.
 */
object DocxTextExtractor {

    data class Result(
        val text: String,
        val truncated: Boolean,
        val foundDocumentXml: Boolean,
    )

    fun extract(input: InputStream, maxChars: Int = 200_000): Result {
        val byteCap = maxChars.coerceAtLeast(1).toLong() * 4
        return runCatching {
            ZipInputStream(BufferedInputStream(input)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (entry.name == "word/document.xml") {
                        return@use readEntry(zip, byteCap, maxChars)
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
                Result(text = "", truncated = false, foundDocumentXml = false)
            }
        }.getOrDefault(Result(text = "", truncated = false, foundDocumentXml = false))
    }

    private fun readEntry(zip: ZipInputStream, byteCap: Long, maxChars: Int): Result {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var read = zip.read(buffer)
        var truncated = false
        while (read > 0) {
            val remaining = byteCap - bytes.size()
            if (remaining <= 0) {
                truncated = true
                break
            }
            val take = minOf(read.toLong(), remaining).toInt()
            bytes.write(buffer, 0, take)
            if (take < read) truncated = true
            read = zip.read(buffer)
        }
        val xml = bytes.toString(Charsets.UTF_8.name())
        val text = stripXml(xml)
        val clipped = text.length > maxChars
        return Result(
            text = if (clipped) text.take(maxChars) else text,
            truncated = truncated || clipped,
            foundDocumentXml = true,
        )
    }

    /** Turn WordprocessingML into readable text. */
    fun stripXml(xml: String): String {
        val marked = xml
            .replace("</w:p>", "\n")
            .replace("<w:br/>", "\n")
            .replace("<w:br />", "\n")
            .replace("<w:tab/>", "\t")
            .replace("<w:tab />", "\t")

        val text = StringBuilder(marked.length / 2)
        var insideTag = false
        for (char in marked) {
            when {
                char == '<' -> insideTag = true
                char == '>' -> insideTag = false
                !insideTag -> text.append(char)
            }
        }
        return decodeEntities(text.toString())
            .replace(Regex("\n[ \\t]+"), "\n")
            .replace(Regex("[ \\t]+\n"), "\n")
            .replace(Regex("\n[ \\t]*\n+"), "\n")
            .trim()
    }

    fun decodeEntities(value: String): String {
        if (!value.contains('&')) return value
        return value
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
            .replace(NUMERIC_ENTITY) { match ->
                val body = match.groupValues[1]
                val code = if (body.startsWith("x", ignoreCase = true)) {
                    body.drop(1).toIntOrNull(16)
                } else {
                    body.toIntOrNull()
                }
                code?.let { String(Character.toChars(it)) } ?: match.value
            }
    }

    private val NUMERIC_ENTITY = Regex("&#([0-9a-fA-FxX]+);")
}
