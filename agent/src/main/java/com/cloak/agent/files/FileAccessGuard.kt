package com.cloak.agent.files

import android.net.Uri
import com.cloak.agent.data.local.entity.SourceFolderEntity

/**
 * The boundary check for every file tool.
 *
 * A URI is usable only when it points inside a tree the user granted, the
 * persisted permission is still alive, and the document id really is under the
 * tree id. Forged URIs and ".." paths fail here, before any SAF call runs.
 */
class FileAccessGuard(
    private val folders: GrantedFolderManager,
) {

    sealed interface Decision {
        data class Allowed(
            val folder: SourceFolderEntity,
            val documentId: String,
            val treeUri: Uri,
        ) : Decision

        data class Denied(val error: FileError, val message: String) : Decision
    }

    suspend fun check(uriString: String, requireWrite: Boolean = false): Decision {
        val ref = SafUri.parseDocument(uriString)
            ?: return Decision.Denied(
                FileError.OUTSIDE_GRANTED_TREE,
                "The URI is not a document inside a granted folder: $uriString",
            )

        val folder = folders.list().firstOrNull { candidate ->
            val tree = SafUri.parseTree(candidate.treeUri)
            tree != null &&
                tree.authority == ref.authority &&
                tree.treeDocumentId == ref.treeDocumentId
        } ?: return Decision.Denied(
            FileError.OUTSIDE_GRANTED_TREE,
            "This document is not inside a folder you granted.",
        )

        val treeUri = Uri.parse(folder.treeUri)
        if (!folders.hasPersistedGrant(treeUri, write = requireWrite)) {
            return Decision.Denied(
                FileError.PERMISSION_DENIED,
                "Android no longer grants access to \"${folder.displayName}\". Remove and add the folder again.",
            )
        }

        if (!SafUri.isUnderTree(ref.documentId, ref.treeDocumentId)) {
            return Decision.Denied(
                FileError.OUTSIDE_GRANTED_TREE,
                "The document path points outside the granted folder.",
            )
        }

        return Decision.Allowed(folder = folder, documentId = ref.documentId, treeUri = treeUri)
    }
}
