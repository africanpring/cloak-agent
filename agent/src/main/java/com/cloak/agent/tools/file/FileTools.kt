package com.cloak.agent.tools.file

import android.net.Uri
import com.cloak.agent.files.DocumentReader
import com.cloak.agent.files.FileAccessGuard
import com.cloak.agent.files.FileEnvironment
import com.cloak.agent.files.FileError
import com.cloak.agent.files.FileSearch
import com.cloak.agent.files.SafUri
import com.cloak.agent.tools.RiskLevel
import com.cloak.agent.tools.Tool
import com.cloak.agent.tools.ToolContext
import com.cloak.agent.tools.ToolErrorCode
import com.cloak.agent.tools.ToolPermission
import com.cloak.agent.tools.ToolResult
import com.cloak.agent.tools.objectSchema
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * FILE tools. Phase 2 implementation over the Storage Access Framework.
 *
 * Rules shared by all eight tools:
 * - arguments are validated against the JSON schema by ToolRegistry first,
 * - the URI must sit inside a folder the user granted (FileAccessGuard),
 * - no raw paths and no MANAGE_EXTERNAL_STORAGE,
 * - every failure is a typed tool error, never an exception.
 */

class SearchFilesTool : Tool {

    override val name: String = "search_files"

    override val description: String =
        "Search the indexed files by name, extension, size or modified date. Results are ranked: exact name, then prefix, then contains. Works without an active index run."

    override val inputSchema: JsonObject = objectSchema {
        string("query", "Text to find in file names. Use an empty string to list by other filters.", maxLength = 200)
        string("extension", "Optional file extension without the dot, for example pdf.", required = false, maxLength = 16)
        string("mimeType", "Optional MIME type prefix, for example application/pdf.", required = false, maxLength = 100)
        integer("minSizeBytes", "Optional smallest size in bytes.", required = false, minimum = 0)
        integer("maxSizeBytes", "Optional largest size in bytes.", required = false, minimum = 0)
        integer("modifiedAfterEpochMs", "Optional earliest modified time in epoch milliseconds.", required = false, minimum = 0)
        integer("modifiedBeforeEpochMs", "Optional latest modified time in epoch milliseconds.", required = false, minimum = 0)
        integer("folderId", "Optional source folder id to search only that folder.", required = false, minimum = 1)
        integer("page", "Page number, starting at 0.", required = false, minimum = 0)
        integer("pageSize", "Results per page.", required = false, minimum = 1, maximum = 100)
    }

    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.FILES_READ)

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val env = FileToolSupport.environment(context) ?: return FileToolSupport.precondition()

        return withContext(Dispatchers.IO) {
            val criteria = FileSearch.Criteria(
                query = FileToolSupport.string(arguments, "query").orEmpty(),
                extension = FileToolSupport.string(arguments, "extension").orEmpty(),
                mimePrefix = FileToolSupport.string(arguments, "mimeType").orEmpty(),
                minSize = FileToolSupport.long(arguments, "minSizeBytes"),
                maxSize = FileToolSupport.long(arguments, "maxSizeBytes"),
                modifiedAfter = FileToolSupport.long(arguments, "modifiedAfterEpochMs"),
                modifiedBefore = FileToolSupport.long(arguments, "modifiedBeforeEpochMs"),
                folderId = FileToolSupport.long(arguments, "folderId"),
            )
            val page = FileToolSupport.int(arguments, "page") ?: 0
            val pageSize = FileToolSupport.int(arguments, "pageSize") ?: FileSearch.DEFAULT_PAGE_SIZE

            val result = runCatching { env.search.search(criteria, page, pageSize) }
                .getOrElse {
                    return@withContext FileToolSupport.fileFailure(
                        FileError.IO_ERROR,
                        "Search failed: ${it.message}",
                    )
                }

            val payload = buildJsonObject {
                put("page", result.page)
                put("pageSize", result.pageSize)
                put("totalMatches", result.totalMatches)
                put("hasMore", result.hasMore)
                put(
                    "results",
                    kotlinx.serialization.json.buildJsonArray {
                        result.items.forEach { item ->
                            add(
                                buildJsonObject {
                                    put("uri", item.uri)
                                    put("name", item.displayName)
                                    put("extension", item.extension)
                                    put("mimeType", item.mimeType)
                                    put("sizeBytes", item.sizeBytes)
                                    put("lastModified", item.lastModified)
                                    put("parentPath", item.parentPath)
                                    put("sourceFolderId", item.sourceFolderId)
                                },
                            )
                        }
                    },
                )
            }
            ToolResult.success(payload.toString())
        }
    }
}

class ReadFileTool : Tool {

    override val name: String = "read_file"

    override val description: String =
        "Read a text document from a granted folder: text, JSON, CSV, Markdown or code. Returns the text and a truncation flag. PDF text is not supported by Android without OCR; DOCX text is extracted."

    override val inputSchema: JsonObject = objectSchema {
        string("uri", "Content URI of the file to read.", minLength = 1)
        integer("maxChars", "Maximum characters to return.", required = false, minimum = 1)
    }

    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.FILES_READ)

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val env = FileToolSupport.environment(context) ?: return FileToolSupport.precondition()
        val uri = FileToolSupport.string(arguments, "uri").orEmpty()

        return withContext(Dispatchers.IO) {
            val decision = env.guard.check(uri, requireWrite = false)
            if (decision is FileAccessGuard.Decision.Denied) {
                return@withContext FileToolSupport.denied(decision)
            }

            when (val outcome = env.reader.read(uri, FileToolSupport.int(arguments, "maxChars"))) {
                is DocumentReader.Outcome.Text -> ToolResult.success(
                    buildJsonObject {
                        put("uri", uri)
                        put("text", outcome.text)
                        put("truncated", outcome.truncated)
                        put("mimeType", outcome.mimeType)
                        put("sizeBytes", outcome.sizeBytes)
                    }.toString(),
                )

                is DocumentReader.Outcome.Failure ->
                    FileToolSupport.fileFailure(outcome.error, outcome.message)
            }
        }
    }
}

class CreateFileTool : Tool {

    override val name: String = "create_file"

    override val description: String =
        "Create a text file inside a granted folder. If the name exists, the call fails unless overwrite is true; an overwrite asks for approval and copies the old file to the app trash first."

    override val inputSchema: JsonObject = objectSchema {
        string("folderUri", "Content URI of the granted folder.", minLength = 1)
        string("name", "Plain file name with extension, for example notes.txt.", minLength = 1, maxLength = 128)
        string("content", "Initial UTF-8 text content.", required = false)
        boolean("overwrite", "Replace an existing file with the same name. Asks for approval.", required = false)
    }

    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.FILES_WRITE)

    override fun needsApproval(arguments: JsonObject): Boolean =
        FileToolSupport.bool(arguments, "overwrite") == true

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        // Name checks are pure: they run before any Android call, so a ".." path
        // is rejected even when the file engine is not available.
        val rawName = FileToolSupport.string(arguments, "name").orEmpty()
        val name = SafUri.sanitizeFileName(rawName) ?: return FileToolSupport.invalidName(rawName)
        val env = FileToolSupport.environment(context) ?: return FileToolSupport.precondition()
        val content = FileToolSupport.string(arguments, "content").orEmpty()
        val overwrite = FileToolSupport.bool(arguments, "overwrite") ?: false
        val folderUri = FileToolSupport.string(arguments, "folderUri").orEmpty()

        return withContext(Dispatchers.IO) {
            val decision = env.guard.check(folderUri, requireWrite = true)
            if (decision is FileAccessGuard.Decision.Denied) {
                return@withContext FileToolSupport.denied(decision)
            }
            val allowed = decision as FileAccessGuard.Decision.Allowed

            val folderMeta = env.docs.meta(allowed.treeUri, allowed.documentId)
                ?: return@withContext FileToolSupport.fileFailure(
                    FileError.FILE_NOT_FOUND,
                    "The folder was not found. Remove and add the folder again.",
                )
            if (!folderMeta.isDirectory) {
                return@withContext ToolResult.failure(
                    ToolErrorCode.INVALID_ARGUMENTS,
                    "folderUri points to a file, not a folder.",
                )
            }

            val existing = env.docs.children(allowed.treeUri, allowed.documentId)
                .firstOrNull { it.displayName == name }

            if (existing != null && !overwrite) {
                return@withContext ToolResult.failure(
                    ToolErrorCode.FILE_EXISTS,
                    "\"$name\" already exists. Set overwrite=true to replace it; that asks for your approval.",
                )
            }

            if (existing != null) {
                val existingUri = env.docs.documentUri(allowed.treeUri, existing.documentId)
                env.trash.stash(existingUri, existing)
                    ?: return@withContext ToolResult.failure(
                        ToolErrorCode.IO_ERROR,
                        "Could not copy \"$name\" to the app trash, so nothing was overwritten.",
                    )
                if (!FileToolSupport.writeContent(env, existingUri, content)) {
                    return@withContext ToolResult.failure(
                        ToolErrorCode.IO_ERROR,
                        "Could not write \"$name\". The old copy is in the app trash.",
                    )
                }
                val meta = env.docs.meta(existingUri)
                FileToolSupport.index(env, allowed.treeUri, allowed.folder.id, meta ?: existing)
                return@withContext ToolResult.success(
                    buildJsonObject {
                        put("uri", existingUri.toString())
                        put("name", name)
                        put("overwritten", true)
                        put("bytes", content.toByteArray(Charsets.UTF_8).size)
                    }.toString(),
                )
            }

            val parentUri = env.docs.documentUri(allowed.treeUri, allowed.documentId)
            val created = env.docs.createFile(parentUri, FileToolSupport.mimeFor(name), name)
                ?: return@withContext ToolResult.failure(
                    ToolErrorCode.IO_ERROR,
                    "Android refused to create \"$name\" in this folder.",
                )

            if (!FileToolSupport.writeContent(env, created, content)) {
                env.docs.delete(created)
                return@withContext ToolResult.failure(
                    ToolErrorCode.IO_ERROR,
                    "The file was created but the content could not be written, so it was removed again.",
                )
            }

            val meta = env.docs.meta(created)
            if (meta != null) {
                FileToolSupport.index(env, allowed.treeUri, allowed.folder.id, meta)
            }

            ToolResult.success(
                buildJsonObject {
                    put("uri", created.toString())
                    put("name", name)
                    put("overwritten", false)
                    put("bytes", content.toByteArray(Charsets.UTF_8).size)
                }.toString(),
            )
        }
    }
}

class RenameFileTool : Tool {

    override val name: String = "rename_file"

    override val description: String = "Rename a file inside a granted folder."

    override val inputSchema: JsonObject = objectSchema {
        string("uri", "Content URI of the file.", minLength = 1)
        string("newName", "New plain file name with extension.", minLength = 1, maxLength = 128)
    }

    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.FILES_WRITE)

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val rawName = FileToolSupport.string(arguments, "newName").orEmpty()
        val newName = SafUri.sanitizeFileName(rawName) ?: return FileToolSupport.invalidName(rawName)
        val env = FileToolSupport.environment(context) ?: return FileToolSupport.precondition()
        val uriString = FileToolSupport.string(arguments, "uri").orEmpty()

        return withContext(Dispatchers.IO) {
            val decision = env.guard.check(uriString, requireWrite = true)
            if (decision is FileAccessGuard.Decision.Denied) {
                return@withContext FileToolSupport.denied(decision)
            }
            val allowed = decision as FileAccessGuard.Decision.Allowed
            val sourceUri = env.docs.documentUri(allowed.treeUri, allowed.documentId)

            val meta = env.docs.meta(sourceUri)
                ?: return@withContext FileToolSupport.fileFailure(FileError.FILE_NOT_FOUND, "The file was not found.")

            val renamed = env.docs.rename(sourceUri, newName)
                ?: return@withContext FileToolSupport.fileFailure(
                    FileError.IO_ERROR,
                    "Android refused to rename \"${meta.displayName}\".",
                )

            env.indexDao.delete(uriString)
            val newMeta = env.docs.meta(renamed)
            if (newMeta != null) {
                FileToolSupport.index(env, allowed.treeUri, allowed.folder.id, newMeta)
            }

            ToolResult.success(
                buildJsonObject {
                    put("uri", renamed.toString())
                    put("oldName", meta.displayName)
                    put("newName", newName)
                }.toString(),
            )
        }
    }
}

class MoveFileTool : Tool {

    override val name: String = "move_file"

    override val description: String = "Move a file from one granted folder to another."

    override val inputSchema: JsonObject = objectSchema {
        string("sourceUri", "Content URI of the file to move.", minLength = 1)
        string("destinationFolderUri", "Content URI of the destination folder.", minLength = 1)
    }

    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.FILES_WRITE)

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val env = FileToolSupport.environment(context) ?: return FileToolSupport.precondition()
        val sourceString = FileToolSupport.string(arguments, "sourceUri").orEmpty()
        val destinationString = FileToolSupport.string(arguments, "destinationFolderUri").orEmpty()

        return withContext(Dispatchers.IO) {
            val sourceDecision = env.guard.check(sourceString, requireWrite = true)
            if (sourceDecision is FileAccessGuard.Decision.Denied) {
                return@withContext FileToolSupport.denied(sourceDecision)
            }
            val source = sourceDecision as FileAccessGuard.Decision.Allowed

            val destinationDecision = env.guard.check(destinationString, requireWrite = true)
            if (destinationDecision is FileAccessGuard.Decision.Denied) {
                return@withContext FileToolSupport.denied(destinationDecision)
            }
            val destination = destinationDecision as FileAccessGuard.Decision.Allowed

            val destinationMeta = env.docs.meta(destination.treeUri, destination.documentId)
                ?: return@withContext FileToolSupport.fileFailure(
                    FileError.FILE_NOT_FOUND,
                    "The destination folder was not found.",
                )
            if (!destinationMeta.isDirectory) {
                return@withContext ToolResult.failure(
                    ToolErrorCode.INVALID_ARGUMENTS,
                    "destinationFolderUri points to a file, not a folder.",
                )
            }

            val parentId = SafUri.parentDocumentId(
                source.documentId,
                SafUri.parseTree(source.treeUri.toString())?.treeDocumentId.orEmpty(),
            ) ?: return@withContext FileToolSupport.fileFailure(
                FileError.INVALID_ARGUMENT,
                "The granted folder root cannot be moved.",
            )

            val sourceUri = env.docs.documentUri(source.treeUri, source.documentId)
            val moved = env.docs.move(
                sourceUri = sourceUri,
                sourceParentUri = env.docs.documentUri(source.treeUri, parentId),
                destinationParentUri = env.docs.documentUri(destination.treeUri, destination.documentId),
            ) ?: return@withContext FileToolSupport.fileFailure(
                FileError.IO_ERROR,
                "Android refused to move the file. Check that you granted write access to both folders.",
            )

            env.indexDao.delete(sourceString)
            val movedMeta = env.docs.meta(moved)
            if (movedMeta != null) {
                FileToolSupport.index(env, destination.treeUri, destination.folder.id, movedMeta)
            }

            ToolResult.success(
                buildJsonObject {
                    put("uri", moved.toString())
                    put("destinationFolderUri", destinationString)
                    put("sourceParentDocumentId", parentId)
                }.toString(),
            )
        }
    }
}

class CopyFileTool : Tool {

    override val name: String = "copy_file"

    override val description: String = "Copy a file into a granted folder, streaming the bytes. Fails when the target name already exists."

    override val inputSchema: JsonObject = objectSchema {
        string("sourceUri", "Content URI of the file to copy.", minLength = 1)
        string("destinationFolderUri", "Content URI of the destination folder.", minLength = 1)
        string("newName", "Optional new file name for the copy.", required = false, maxLength = 128)
    }

    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.FILES_WRITE)

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val env = FileToolSupport.environment(context) ?: return FileToolSupport.precondition()
        val sourceString = FileToolSupport.string(arguments, "sourceUri").orEmpty()
        val destinationString = FileToolSupport.string(arguments, "destinationFolderUri").orEmpty()
        val requestedName = FileToolSupport.string(arguments, "newName")

        return withContext(Dispatchers.IO) {
            val sourceDecision = env.guard.check(sourceString, requireWrite = false)
            if (sourceDecision is FileAccessGuard.Decision.Denied) {
                return@withContext FileToolSupport.denied(sourceDecision)
            }
            val source = sourceDecision as FileAccessGuard.Decision.Allowed

            val destinationDecision = env.guard.check(destinationString, requireWrite = true)
            if (destinationDecision is FileAccessGuard.Decision.Denied) {
                return@withContext FileToolSupport.denied(destinationDecision)
            }
            val destination = destinationDecision as FileAccessGuard.Decision.Allowed

            val destinationFolderMeta = env.docs.meta(destination.treeUri, destination.documentId)
                ?: return@withContext FileToolSupport.fileFailure(
                    FileError.FILE_NOT_FOUND,
                    "The destination folder was not found.",
                )
            if (!destinationFolderMeta.isDirectory) {
                return@withContext ToolResult.failure(
                    ToolErrorCode.INVALID_ARGUMENTS,
                    "destinationFolderUri points to a file, not a folder.",
                )
            }

            val sourceUri = env.docs.documentUri(source.treeUri, source.documentId)
            val sourceMeta = env.docs.meta(sourceUri)
                ?: return@withContext FileToolSupport.fileFailure(FileError.FILE_NOT_FOUND, "The source file was not found.")
            if (sourceMeta.isDirectory) {
                return@withContext FileToolSupport.fileFailure(
                    FileError.UNSUPPORTED_TYPE,
                    "Folders cannot be copied in phase 2.",
                )
            }

            val rawName = requestedName ?: sourceMeta.displayName
            val newName = SafUri.sanitizeFileName(rawName) ?: return@withContext FileToolSupport.invalidName(rawName)

            val clash = env.docs.children(destination.treeUri, destination.documentId)
                .any { it.displayName == newName }
            if (clash) {
                return@withContext ToolResult.failure(
                    ToolErrorCode.FILE_EXISTS,
                    "\"$newName\" already exists in the destination folder.",
                )
            }

            val created = env.docs.createFile(
                env.docs.documentUri(destination.treeUri, destination.documentId),
                sourceMeta.mimeType.ifBlank { FileToolSupport.mimeFor(newName) },
                newName,
            ) ?: return@withContext ToolResult.failure(
                ToolErrorCode.IO_ERROR,
                "Android refused to create \"$newName\" in the destination folder.",
            )

            val copied = runCatching {
                val input = env.docs.openInput(sourceUri) ?: error("The source cannot be opened.")
                val output = env.docs.openOutput(created) ?: error("The target cannot be opened.")
                input.use { from ->
                    output.use { to -> from.copyTo(to, DEFAULT_BUFFER_SIZE) }
                }
            }

            if (copied.isFailure) {
                env.docs.delete(created)
                return@withContext ToolResult.failure(
                    ToolErrorCode.IO_ERROR,
                    "Copying failed: ${copied.exceptionOrNull()?.message}. The partial copy was removed.",
                )
            }

            val meta = env.docs.meta(created)
            if (meta != null) {
                FileToolSupport.index(env, destination.treeUri, destination.folder.id, meta)
            }

            ToolResult.success(
                buildJsonObject {
                    put("uri", created.toString())
                    put("name", newName)
                    put("sourceUri", sourceString)
                    put("sizeBytes", sourceMeta.size)
                }.toString(),
            )
        }
    }
}

class DeleteFileTool : Tool {

    override val name: String = "delete_file"

    override val description: String =
        "Delete a file from a granted folder. This is sensitive, so it always needs approval. The bytes are copied to the app trash first."

    override val inputSchema: JsonObject = objectSchema {
        string("uri", "Content URI of the file to delete.", minLength = 1)
    }

    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.FILES_WRITE)

    override val risk: RiskLevel = RiskLevel.HIGH

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val env = FileToolSupport.environment(context) ?: return FileToolSupport.precondition()
        val uriString = FileToolSupport.string(arguments, "uri").orEmpty()

        return withContext(Dispatchers.IO) {
            val decision = env.guard.check(uriString, requireWrite = true)
            if (decision is FileAccessGuard.Decision.Denied) {
                return@withContext FileToolSupport.denied(decision)
            }
            val allowed = decision as FileAccessGuard.Decision.Allowed
            val documentUri = env.docs.documentUri(allowed.treeUri, allowed.documentId)

            val meta = env.docs.meta(documentUri)
                ?: return@withContext FileToolSupport.fileFailure(FileError.FILE_NOT_FOUND, "The file was not found.")
            if (meta.isDirectory) {
                return@withContext FileToolSupport.fileFailure(
                    FileError.UNSUPPORTED_TYPE,
                    "Folder deletion is not supported. Remove the folder grant in the Permissions screen instead.",
                )
            }

            val stashed = env.trash.stash(documentUri, meta)
                ?: return@withContext FileToolSupport.fileFailure(
                    FileError.IO_ERROR,
                    "Could not copy \"${meta.displayName}\" to the app trash, so it was not deleted.",
                )

            if (!env.docs.delete(documentUri)) {
                return@withContext FileToolSupport.fileFailure(
                    FileError.IO_ERROR,
                    "Android refused to delete \"${meta.displayName}\". A copy is in the app trash.",
                )
            }

            env.indexDao.delete(uriString)

            ToolResult.success(
                buildJsonObject {
                    put("uri", uriString)
                    put("name", meta.displayName)
                    put("deleted", true)
                    put("trashedFile", stashed.file.name)
                    put("trashedBytes", stashed.bytes)
                }.toString(),
            )
        }
    }
}

class GetFileMetadataTool : Tool {

    override val name: String = "get_file_metadata"

    override val description: String =
        "Read name, MIME type, extension, size, last modified time and parent path for a file in a granted folder. Adds the page count for PDFs."

    override val inputSchema: JsonObject = objectSchema {
        string("uri", "Content URI of the file.", minLength = 1)
    }

    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.FILES_READ)

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val env = FileToolSupport.environment(context) ?: return FileToolSupport.precondition()
        val uriString = FileToolSupport.string(arguments, "uri").orEmpty()

        return withContext(Dispatchers.IO) {
            val decision = env.guard.check(uriString, requireWrite = false)
            if (decision is FileAccessGuard.Decision.Denied) {
                return@withContext FileToolSupport.denied(decision)
            }
            val allowed = decision as FileAccessGuard.Decision.Allowed
            val documentUri: Uri = env.docs.documentUri(allowed.treeUri, allowed.documentId)

            val meta = env.docs.meta(documentUri)
                ?: return@withContext FileToolSupport.fileFailure(FileError.FILE_NOT_FOUND, "The file was not found.")

            val ref = SafUri.parseTree(allowed.treeUri.toString())
            val relative = ref?.let { SafUri.relativePath(allowed.documentId, it.treeDocumentId) }.orEmpty()
            val extension = SafUri.extensionOf(meta.displayName)

            val pdfPages = if (extension == "pdf" || meta.mimeType == "application/pdf") {
                env.reader.pdfPageCount(documentUri)
            } else {
                null
            }

            ToolResult.success(
                buildJsonObject {
                    put("uri", documentUri.toString())
                    put("name", meta.displayName)
                    put("extension", extension)
                    put("mimeType", meta.mimeType)
                    put("sizeBytes", meta.size)
                    put("lastModified", meta.lastModified)
                    put("isDirectory", meta.isDirectory)
                    put("parentPath", relative.substringBeforeLast('/', ""))
                    put("sourceFolderId", allowed.folder.id)
                    put("pdfPages", pdfPages)
                }.toString(),
            )
        }
    }
}
