package com.cloak.agent.files

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import java.io.InputStream
import java.io.OutputStream

/**
 * Thin wrapper over DocumentsContract. Every call goes through a content URI
 * that comes from a granted tree, so the app never uses raw file paths.
 */
class SafDocuments(private val context: Context) {

    private val resolver get() = context.contentResolver

    data class Meta(
        val documentId: String,
        val displayName: String,
        val mimeType: String,
        val size: Long,
        val lastModified: Long,
        val isDirectory: Boolean,
    )

    fun treeUriOf(uri: String): Uri? = runCatching { Uri.parse(uri) }.getOrNull()

    fun documentUri(tree: Uri, documentId: String): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, documentId)

    fun childDocumentsUri(tree: Uri, parentDocumentId: String): Uri =
        DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentDocumentId)

    fun meta(tree: Uri, documentId: String): Meta? = query(documentUri(tree, documentId))

    fun meta(uri: Uri): Meta? = query(uri)

    fun children(tree: Uri, parentDocumentId: String): List<Meta> {
        val uri = childDocumentsUri(tree, parentDocumentId)
        val cursor = runCatching {
            resolver.query(uri, PROJECTION, null, null, null)
        }.getOrNull() ?: return emptyList()

        return cursor.use { rows ->
            val list = ArrayList<Meta>(rows.count.coerceAtLeast(0).coerceAtMost(512))
            while (rows.moveToNext()) {
                list.add(readRow(rows))
            }
            list
        }
    }

    fun createFile(parentDocumentUri: Uri, mimeType: String, displayName: String): Uri? =
        runCatching {
            DocumentsContract.createDocument(resolver, parentDocumentUri, mimeType, displayName)
        }.getOrNull()

    fun createDirectory(parentDocumentUri: Uri, displayName: String): Uri? =
        runCatching {
            DocumentsContract.createDocument(
                resolver,
                parentDocumentUri,
                DocumentsContract.Document.MIME_TYPE_DIR,
                displayName,
            )
        }.getOrNull()

    fun rename(documentUri: Uri, newName: String): Uri? =
        runCatching { DocumentsContract.renameDocument(resolver, documentUri, newName) }.getOrNull()

    fun delete(documentUri: Uri): Boolean =
        runCatching { DocumentsContract.deleteDocument(resolver, documentUri) }.getOrDefault(false)

    fun move(sourceUri: Uri, sourceParentUri: Uri, destinationParentUri: Uri): Uri? =
        runCatching {
            DocumentsContract.moveDocument(resolver, sourceUri, sourceParentUri, destinationParentUri)
        }.getOrNull()

    fun openInput(uri: Uri): InputStream? =
        runCatching { resolver.openInputStream(uri) }.getOrNull()

    fun openOutput(uri: Uri, append: Boolean = false): OutputStream? =
        runCatching {
            resolver.openOutputStream(uri, if (append) "wa" else "w")
        }.getOrNull()

    fun openFileDescriptor(uri: Uri, mode: String = "r"): ParcelFileDescriptor? =
        runCatching { resolver.openFileDescriptor(uri, mode) }.getOrNull()

    fun exists(uri: Uri): Boolean = meta(uri) != null

    private fun query(uri: Uri): Meta? {
        val cursor = runCatching { resolver.query(uri, PROJECTION, null, null, null) }.getOrNull()
            ?: return null
        return cursor.use { rows ->
            if (!rows.moveToFirst()) return@use null
            readRow(rows)
        }
    }

    private fun readRow(cursor: android.database.Cursor): Meta {
        val id = cursor.getString(cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID))
        val name = cursor.getString(cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME))
            ?: ""
        val mime = cursor.getString(cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE))
            ?: "application/octet-stream"
        val size = cursor.getLong(cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE))
        val modified = cursor.getLong(cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED))
        return Meta(
            documentId = id,
            displayName = name,
            mimeType = mime,
            size = size,
            lastModified = modified,
            isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR,
        )
    }

    private companion object {
        val PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
    }
}
