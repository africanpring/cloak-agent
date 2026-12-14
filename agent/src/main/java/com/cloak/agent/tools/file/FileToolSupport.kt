package com.cloak.agent.tools.file

import android.net.Uri
import android.webkit.MimeTypeMap
import com.cloak.agent.data.local.entity.FileIndexEntity
import com.cloak.agent.files.FileAccessGuard
import com.cloak.agent.files.FileEnvironment
import com.cloak.agent.files.FileError
import com.cloak.agent.files.SafDocuments
import com.cloak.agent.files.SafUri
import com.cloak.agent.tools.ToolContext
import com.cloak.agent.tools.ToolErrorCode
import com.cloak.agent.tools.ToolResult
import com.cloak.agent.tools.fileEnvironmentOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** Shared plumbing for the eight file tools. */
internal object FileToolSupport {

    fun environment(context: ToolContext): FileEnvironment? = context.fileEnvironmentOrNull()

    fun precondition(): ToolResult = ToolResult.failure(
        ToolErrorCode.PRECONDITION_FAILED,
        "The file engine is not available in this context.",
    )

    fun denied(decision: FileAccessGuard.Decision.Denied): ToolResult =
        ToolResult.failure(code(decision.error), decision.message)

    fun fileFailure(error: FileError, message: String): ToolResult =
        ToolResult.failure(code(error), message)

    fun invalidName(rawName: String): ToolResult {
        val traversal = rawName.contains("..") || rawName.contains('/') || rawName.contains('\\')
        return if (traversal) {
            ToolResult.failure(
                ToolErrorCode.OUTSIDE_GRANTED_TREE,
                "The file name \"$rawName\" contains a path. Use a plain file name without / or .. .",
            )
        } else {
            ToolResult.failure(
                ToolErrorCode.INVALID_ARGUMENTS,
                "The file name \"$rawName\" is not allowed. Use 1 to 128 plain characters.",
            )
        }
    }

    fun string(arguments: JsonObject, key: String): String? =
        (arguments[key] as? JsonPrimitive)?.contentOrNull

    fun long(arguments: JsonObject, key: String): Long? =
        (arguments[key] as? JsonPrimitive)?.longOrNull

    fun int(arguments: JsonObject, key: String): Int? =
        (arguments[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

    fun bool(arguments: JsonObject, key: String): Boolean? =
        (arguments[key] as? JsonPrimitive)?.booleanOrNull

    fun code(error: FileError): ToolErrorCode = when (error) {
        FileError.FILE_NOT_FOUND -> ToolErrorCode.FILE_NOT_FOUND
        FileError.FILE_EXISTS -> ToolErrorCode.FILE_EXISTS
        FileError.PERMISSION_DENIED -> ToolErrorCode.PERMISSION_DENIED
        FileError.OUTSIDE_GRANTED_TREE -> ToolErrorCode.OUTSIDE_GRANTED_TREE
        FileError.UNSUPPORTED_TYPE -> ToolErrorCode.UNSUPPORTED_TYPE
        FileError.TOO_LARGE -> ToolErrorCode.TOO_LARGE
        FileError.INVALID_ARGUMENT -> ToolErrorCode.INVALID_ARGUMENTS
        FileError.IO_ERROR -> ToolErrorCode.IO_ERROR
    }

    fun mimeFor(name: String): String {
        val extension = SafUri.extensionOf(name)
        if (extension.isEmpty()) return "application/octet-stream"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: when (extension) {
                "md", "markdown" -> "text/markdown"
                "json" -> "application/json"
                "csv" -> "text/csv"
                "kt", "kts" -> "text/x-kotlin"
                else -> "application/octet-stream"
            }
    }

    /** Writes [content] to an existing document URI. Returns true on success. */
    fun writeContent(env: FileEnvironment, uri: Uri, content: String): Boolean = runCatching {
        val stream = env.docs.openOutput(uri) ?: return false
        stream.use { it.write(content.toByteArray(Charsets.UTF_8)) }
        true
    }.getOrDefault(false)

    /** Adds or refreshes one index row after a write operation. */
    suspend fun index(
        env: FileEnvironment,
        treeUri: Uri,
        folderId: Long,
        meta: SafDocuments.Meta,
    ): FileIndexEntity? {
        val ref = SafUri.parseTree(treeUri.toString()) ?: return null
        val relative = SafUri.relativePath(meta.documentId, ref.treeDocumentId) ?: return null
        val entity = FileIndexEntity(
            uri = env.docs.documentUri(treeUri, meta.documentId).toString(),
            sourceFolderId = folderId,
            displayName = meta.displayName,
            extension = SafUri.extensionOf(meta.displayName),
            mimeType = meta.mimeType,
            sizeBytes = meta.size.coerceAtLeast(0),
            lastModified = meta.lastModified,
            parentPath = relative.substringBeforeLast('/', ""),
            folderUri = treeUri.toString(),
            indexedAt = System.currentTimeMillis(),
        )
        env.indexDao.upsert(entity)
        return entity
    }
}
