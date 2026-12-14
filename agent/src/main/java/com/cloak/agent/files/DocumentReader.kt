package com.cloak.agent.files

import android.graphics.pdf.PdfRenderer
import android.net.Uri
import java.io.InputStreamReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads supported documents through SAF content URIs.
 *
 * Text types are read as UTF-8 with a character cap and a truncation flag.
 * DOCX is unzipped with java.util.zip. PDF is opened with PdfRenderer, which can
 * only render pages: Android has no PDF text API, so PDF text returns a typed
 * UNSUPPORTED_TYPE error (see README). Nothing here throws to the caller.
 */
class DocumentReader(
    private val docs: SafDocuments,
    private val limits: Limits = Limits(),
) {

    data class Limits(
        val maxTextChars: Int = 200_000,
        val hardMaxBytes: Long = 20_000_000,
        val maxPdfPages: Int = 5,
    )

    sealed interface Outcome {
        data class Text(
            val text: String,
            val truncated: Boolean,
            val mimeType: String,
            val sizeBytes: Long,
        ) : Outcome

        data class Failure(val error: FileError, val message: String) : Outcome
    }

    suspend fun read(uriString: String, maxChars: Int? = null): Outcome = withContext(Dispatchers.IO) {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull()
            ?: return@withContext Outcome.Failure(FileError.INVALID_ARGUMENT, "The URI is not valid.")

        val meta = docs.meta(uri)
            ?: return@withContext Outcome.Failure(FileError.FILE_NOT_FOUND, "No readable document at $uriString")

        if (meta.isDirectory) {
            return@withContext Outcome.Failure(
                FileError.UNSUPPORTED_TYPE,
                "\"${meta.displayName}\" is a folder, not a document.",
            )
        }
        if (meta.size > limits.hardMaxBytes) {
            return@withContext Outcome.Failure(
                FileError.TOO_LARGE,
                "\"${meta.displayName}\" is ${meta.size} bytes. The reader stops at ${limits.hardMaxBytes} bytes.",
            )
        }

        val extension = SafUri.extensionOf(meta.displayName)
        val cap = (maxChars ?: limits.maxTextChars).coerceIn(1, limits.maxTextChars)

        when {
            extension == "pdf" || meta.mimeType == "application/pdf" -> pdfOutcome(uri, meta)
            extension in DOCX_EXTENSIONS -> docxOutcome(uri, meta, cap)
            isTextType(extension, meta.mimeType) -> textOutcome(uri, meta, cap)
            else -> Outcome.Failure(
                FileError.UNSUPPORTED_TYPE,
                "Cannot read \"${meta.displayName}\" (${meta.mimeType}). " +
                    "Supported: text, JSON, CSV, Markdown, code, DOCX. PDF text needs OCR.",
            )
        }
    }

    /** Page count of a PDF, or null when the file is not a readable PDF. */
    fun pdfPageCount(uri: Uri): Int? {
        val descriptor = docs.openFileDescriptor(uri) ?: return null
        return try {
            val renderer = runCatching { PdfRenderer(descriptor) }.getOrNull() ?: return null
            try {
                renderer.pageCount
            } finally {
                renderer.close()
            }
        } catch (error: Exception) {
            null
        } finally {
            runCatching { descriptor.close() }
        }
    }

    private fun textOutcome(uri: Uri, meta: SafDocuments.Meta, cap: Int): Outcome {
        val input = docs.openInput(uri)
            ?: return Outcome.Failure(FileError.IO_ERROR, "Android refused to open \"${meta.displayName}\".")

        return input.use { stream ->
            val builder = StringBuilder()
            val reader = InputStreamReader(stream, Charsets.UTF_8)
            val buffer = CharArray(8192)
            var truncated = meta.size > cap

            while (true) {
                val read = readUpTo(reader, buffer)
                if (read <= 0) break
                val remaining = cap - builder.length
                if (remaining <= 0) {
                    truncated = true
                    break
                }
                if (read > remaining) {
                    builder.append(buffer, 0, remaining)
                    truncated = true
                    break
                }
                builder.append(buffer, 0, read)
            }

            Outcome.Text(
                text = builder.toString(),
                truncated = truncated,
                mimeType = meta.mimeType,
                sizeBytes = meta.size,
            )
        }
    }

    private fun readUpTo(reader: java.io.Reader, buffer: CharArray): Int = runCatching {
        reader.read(buffer)
    }.getOrElse { -1 }

    private fun docxOutcome(uri: Uri, meta: SafDocuments.Meta, cap: Int): Outcome {
        val input = docs.openInput(uri)
            ?: return Outcome.Failure(FileError.IO_ERROR, "Android refused to open \"${meta.displayName}\".")

        val result = input.use { DocxTextExtractor.extract(it, cap) }
        if (!result.foundDocumentXml) {
            return Outcome.Failure(
                FileError.UNSUPPORTED_TYPE,
                "\"${meta.displayName}\" is not a readable DOCX (word/document.xml is missing).",
            )
        }
        return Outcome.Text(
            text = result.text,
            truncated = result.truncated,
            mimeType = meta.mimeType,
            sizeBytes = meta.size,
        )
    }

    private fun pdfOutcome(uri: Uri, meta: SafDocuments.Meta): Outcome {
        val pages = pdfPageCount(uri)
        val pageText = pages?.let { "$it pages" } ?: "an unknown number of pages"
        return Outcome.Failure(
            FileError.UNSUPPORTED_TYPE,
            "\"${meta.displayName}\" has $pageText. Android's PdfRenderer can render PDF pages but " +
                "has no text API, so PDF text extraction needs OCR, which is not part of phase 2. " +
                "Use get_file_metadata for the page count.",
        )
    }

    private fun isTextType(extension: String, mimeType: String): Boolean {
        if (extension in TEXT_EXTENSIONS) return true
        if (mimeType.startsWith("text/")) return true
        return mimeType in STRUCTURED_TEXT_MIME_TYPES
    }

    companion object {
        val TEXT_EXTENSIONS = setOf(
            "txt", "md", "markdown", "json", "csv", "tsv", "log", "xml", "yaml", "yml",
            "kt", "kts", "java", "py", "js", "ts", "html", "htm", "css", "scss",
            "sh", "toml", "ini", "gradle", "properties", "sql", "c", "h", "cpp", "rs", "go",
        )
        val DOCX_EXTENSIONS = setOf("docx")
        val STRUCTURED_TEXT_MIME_TYPES = setOf(
            "application/json",
            "application/xml",
            "application/x-yaml",
            "application/javascript",
            "application/x-sh",
        )
    }
}
