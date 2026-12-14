package com.cloak.agent.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.cloak.agent.data.local.dao.FileIndexDao
import com.cloak.agent.data.local.dao.SourceFolderDao
import com.cloak.agent.data.local.entity.SourceFolderEntity
import kotlinx.coroutines.flow.Flow

/**
 * Owns the folder grants: takes the persistable URI permission, stores the tree
 * in Room, lists it, removes it, and drops grants that no longer work.
 */
class GrantedFolderManager(
    private val context: Context,
    private val folderDao: SourceFolderDao,
    private val fileDao: FileIndexDao,
    private val docs: SafDocuments,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    sealed interface AddResult {
        data class Added(val folder: SourceFolderEntity) : AddResult
        data class AlreadyAdded(val folder: SourceFolderEntity) : AddResult
        data object LimitReached : AddResult
        data class Invalid(val reason: String) : AddResult
    }

    data class RestoreReport(val kept: Int, val dropped: Int, val messages: List<String>)

    fun observeFolders(): Flow<List<SourceFolderEntity>> = folderDao.observeAll()

    suspend fun list(): List<SourceFolderEntity> = folderDao.all()

    suspend fun findById(id: Long): SourceFolderEntity? = folderDao.findById(id)

    suspend fun count(): Int = folderDao.count()

    suspend fun add(treeUri: Uri): AddResult {
        val treeString = treeUri.toString()
        folderDao.findByTreeUri(treeString)?.let { return AddResult.AlreadyAdded(it) }
        if (folderDao.count() >= MAX_FOLDERS) return AddResult.LimitReached

        val ref = SafUri.parseTree(treeString)
            ?: return AddResult.Invalid("That is not a folder tree URI.")

        if (!takePermission(treeUri)) {
            return AddResult.Invalid("Android did not grant access to this folder.")
        }

        val meta = docs.meta(treeUri, ref.treeDocumentId)
        if (meta == null || !meta.isDirectory) {
            releasePermission(treeUri)
            return AddResult.Invalid("The folder cannot be read. Pick it again.")
        }

        val folder = SourceFolderEntity(
            treeUri = treeString,
            displayName = meta.displayName.ifBlank { treeDocumentIdToLabel(ref.treeDocumentId) },
            path = treeDocumentIdToLabel(ref.treeDocumentId),
            grantedAt = clock(),
        )
        val id = folderDao.insert(folder)
        return AddResult.Added(folder.copy(id = id))
    }

    suspend fun remove(folderId: Long) {
        val folder = folderDao.findById(folderId) ?: return
        releasePermission(Uri.parse(folder.treeUri))
        fileDao.deleteForFolder(folderId)
        folderDao.delete(folderId)
    }

    suspend fun updateLastIndexed(folderId: Long, timestamp: Long) {
        folderDao.updateLastIndexed(folderId, timestamp)
    }

    /**
     * Called at app start. A grant is kept only when the persisted permission is
     * still there and the tree can still be read.
     */
    suspend fun restoreOnStart(): RestoreReport {
        val persisted = runCatching { context.contentResolver.persistedUriPermissions }
            .getOrDefault(emptyList())
        val messages = mutableListOf<String>()
        var kept = 0
        var dropped = 0

        for (folder in folderDao.all()) {
            val treeUri = runCatching { Uri.parse(folder.treeUri) }.getOrNull()
            val hasGrant = treeUri != null && persisted.any { it.isReadPermission && it.uri == treeUri }
            val ref = SafUri.parseTree(folder.treeUri)
            val meta = if (hasGrant && ref != null && treeUri != null) {
                docs.meta(treeUri, ref.treeDocumentId)
            } else {
                null
            }

            if (hasGrant && meta != null) {
                kept++
            } else {
                if (treeUri != null) releasePermission(treeUri)
                fileDao.deleteForFolder(folder.id)
                folderDao.delete(folder.id)
                dropped++
                messages += "Removed \"${folder.displayName}\": the folder grant is no longer valid."
            }
        }
        return RestoreReport(kept, dropped, messages)
    }

    /** True when the system still holds a read (and optionally write) grant. */
    fun hasPersistedGrant(treeUri: Uri, write: Boolean = false): Boolean = runCatching {
        context.contentResolver.persistedUriPermissions.any { grant ->
            grant.uri == treeUri && (if (write) grant.isWritePermission else grant.isReadPermission)
        }
    }.getOrDefault(false)

    private fun takePermission(treeUri: Uri): Boolean {
        val both = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val readOnly = Intent.FLAG_GRANT_READ_URI_PERMISSION
        return runCatching {
            context.contentResolver.takePersistableUriPermission(treeUri, both)
            true
        }.getOrElse {
            runCatching {
                context.contentResolver.takePersistableUriPermission(treeUri, readOnly)
                true
            }.getOrDefault(false)
        }
    }

    private fun releasePermission(treeUri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.releasePersistableUriPermission(treeUri, flags) }
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }

    private fun treeDocumentIdToLabel(treeDocumentId: String): String {
        val cleaned = treeDocumentId.substringAfter(':', treeDocumentId)
        return cleaned.ifBlank { treeDocumentId }
    }

    companion object {
        const val MAX_FOLDERS = 5
    }
}
