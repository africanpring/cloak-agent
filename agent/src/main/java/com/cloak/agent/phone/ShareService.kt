package com.cloak.agent.phone

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.cloak.agent.files.SafDocuments
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Shares a file from a granted folder through the system share sheet.
 *
 * The SAF file is copied into the app cache and handed out as a FileProvider
 * URI, so the receiving app needs no grant on the whole folder. The user picks
 * the target app; nothing is sent automatically.
 */
class ShareService(
    private val context: Context,
    private val docs: SafDocuments,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    data class Shared(val contentUri: String, val cachedFile: String, val bytes: Long)

    suspend fun share(
        sourceUri: Uri,
        mimeType: String?,
        text: String?,
    ): Result<Shared> = withContext(Dispatchers.IO) {
        runCatching {
            val meta = docs.meta(sourceUri) ?: error("The file was not found.")
            if (meta.isDirectory) error("Folders cannot be shared.")

            val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
            val safeName = com.cloak.agent.files.SafUri.sanitizeFileName(meta.displayName)
                ?: "shared_${clock()}"
            val target = File(shareDir, "${clock()}_$safeName")

            val input = docs.openInput(sourceUri) ?: error("Android refused to open the file.")
            input.use { from ->
                target.outputStream().use { to -> from.copyTo(to, DEFAULT_BUFFER_SIZE) }
            }

            val authority = "${context.packageName}.share"
            val contentUri: Uri = FileProvider.getUriForFile(context, authority, target)

            val send = Intent(Intent.ACTION_SEND).apply {
                type = mimeType ?: meta.mimeType.ifBlank { "application/octet-stream" }
                putExtra(Intent.EXTRA_STREAM, contentUri)
                text?.let { putExtra(Intent.EXTRA_TEXT, it) }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(send, "Share file")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)

            Shared(
                contentUri = contentUri.toString(),
                cachedFile = target.name,
                bytes = target.length(),
            )
        }
    }
}
