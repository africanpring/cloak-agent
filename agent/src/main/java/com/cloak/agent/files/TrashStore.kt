package com.cloak.agent.files

import android.net.Uri
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Soft delete. Before a file is deleted or overwritten, its bytes are copied to
 * this app's own storage, so nothing disappears without a copy. Only after the
 * copy succeeds does the caller delete the document.
 */
class TrashStore(
    private val rootDir: File,
    private val docs: SafDocuments,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    data class Stashed(val file: File, val originalName: String, val bytes: Long)

    fun trashDir(): File = rootDir.apply { mkdirs() }

    suspend fun stash(uri: Uri, meta: SafDocuments.Meta): Stashed? = withContext(Dispatchers.IO) {
        val safeName = SafUri.sanitizeFileName(meta.displayName) ?: "file"
        val stamp = clock()
        val target = File(trashDir(), "${stamp}_$safeName")
        val input = docs.openInput(uri) ?: return@withContext null

        val copied = runCatching {
            input.use { source ->
                target.outputStream().use { sink -> source.copyTo(sink, DEFAULT_BUFFER_SIZE) }
            }
            target.length()
        }.getOrElse {
            runCatching { target.delete() }
            return@withContext null
        }

        runCatching {
            File(trashDir(), "${stamp}_$safeName.meta.json").writeText(
                buildJsonObject {
                    put("originalUri", uri.toString())
                    put("displayName", meta.displayName)
                    put("mimeType", meta.mimeType)
                    put("sizeBytes", meta.size)
                    put("trashedAt", stamp)
                }.toString(),
            )
        }

        Stashed(file = target, originalName = meta.displayName, bytes = copied)
    }

    fun list(): List<File> =
        trashDir().listFiles()?.filter { it.isFile && !it.name.endsWith(".meta.json") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    fun totalBytes(): Long = list().sumOf { it.length() }
}
