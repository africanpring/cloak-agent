package com.cloak.agent.files

/**
 * Pure parsing and safety checks for Storage Access Framework URIs.
 *
 * Nothing here touches Android, so the rules can be unit tested on the JVM.
 * A tree URI looks like:
 *   content://com.android.externalstorage.documents/tree/primary%3ADocuments
 * A document URI inside that tree looks like:
 *   .../tree/primary%3ADocuments/document/primary%3ADocuments%2Fwork%2Fa.txt
 *
 * A document id is a volume root plus a path, for example
 * "primary:Documents/work/a.txt". A document is inside a tree only when its id
 * equals the tree id or starts with "<tree id>/".
 */
object SafUri {

    data class TreeRef(val authority: String, val treeDocumentId: String)

    data class DocumentRef(val authority: String, val treeDocumentId: String, val documentId: String) {
        val isTreeRoot: Boolean get() = documentId == treeDocumentId
    }

    fun parseTree(uri: String): TreeRef? {
        val authority = authorityOf(uri) ?: return null
        val segments = segmentsOf(uri) ?: return null
        if (segments.size < 2 || segments[0] != "tree") return null
        val treeId = segments[1]
        if (treeId.isBlank() || hasTraversal(treeId)) return null
        return TreeRef(authority, treeId)
    }

    fun parseDocument(uri: String): DocumentRef? {
        val authority = authorityOf(uri) ?: return null
        val segments = segmentsOf(uri) ?: return null
        if (segments.size < 4 || segments[0] != "tree" || segments[2] != "document") return null
        val treeId = segments[1]
        val documentId = segments[3]
        if (treeId.isBlank() || documentId.isBlank()) return null
        if (hasTraversal(treeId) || hasTraversal(documentId)) return null
        return DocumentRef(authority, treeId, documentId)
    }

    /** True when [documentId] is the tree root or a descendant of it. */
    fun isUnderTree(documentId: String, treeDocumentId: String): Boolean {
        if (documentId.isEmpty() || treeDocumentId.isEmpty()) return false
        if (hasTraversal(documentId) || hasTraversal(treeDocumentId)) return false
        return documentId == treeDocumentId || documentId.startsWith("$treeDocumentId/")
    }

    /** Path inside the tree ("work/a.txt"), or null when outside. */
    fun relativePath(documentId: String, treeDocumentId: String): String? {
        if (!isUnderTree(documentId, treeDocumentId)) return null
        if (documentId == treeDocumentId) return ""
        return documentId.removePrefix("$treeDocumentId/")
    }

    fun parentDocumentId(documentId: String, treeDocumentId: String): String? {
        if (!isUnderTree(documentId, treeDocumentId) || documentId == treeDocumentId) return null
        val parent = documentId.substringBeforeLast('/', missingDelimiterValue = "")
        return when {
            parent.isEmpty() -> null
            parent == documentId -> null
            isUnderTree(parent, treeDocumentId) -> parent
            else -> treeDocumentId
        }
    }

    /**
     * Resolve a relative path against a tree root. Returns null when the path
     * climbs above the root (a ".." escape) or contains a volume/backslash.
     */
    fun resolveRelativePath(treeDocumentId: String, relativePath: String): String? {
        if (treeDocumentId.isBlank() || hasTraversal(treeDocumentId)) return null
        if (relativePath.contains('\\') || relativePath.contains('\u0000')) return null
        val stack = ArrayDeque<String>()
        for (segment in relativePath.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> {
                    if (stack.isEmpty()) return null
                    stack.removeLast()
                }
                else -> {
                    if (segment.contains(':')) return null
                    stack.addLast(segment)
                }
            }
        }
        if (stack.isEmpty()) return treeDocumentId
        return treeDocumentId + "/" + stack.joinToString("/")
    }

    /** A single file name, safe to create inside a granted folder. */
    fun sanitizeFileName(name: String): String? {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed.length > 128) return null
        if (trimmed == "." || trimmed == "..") return null
        if (trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains('\u0000')) return null
        if (trimmed.any { it.isISOControl() }) return null
        return trimmed
    }

    /** Lower case extension without the dot, or "" when there is none. */
    fun extensionOf(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return ""
        return name.substring(dot + 1).lowercase()
    }

    fun hasTraversal(documentId: String): Boolean =
        documentId.split('/').any { it == ".." || it == "." }

    private fun authorityOf(uri: String): String? {
        if (!uri.startsWith("content://", ignoreCase = true)) return null
        val rest = uri.substring("content://".length)
        val authority = rest.substringBefore('/')
        return authority.ifBlank { null }
    }

    private fun segmentsOf(uri: String): List<String>? {
        val withoutQuery = uri.substringBefore('?')
        val path = withoutQuery.substringAfter("content://", "")
            .substringAfter('/', "")
        if (path.isBlank()) return null
        return path.split('/').map { percentDecode(it) }
    }

    private fun percentDecode(value: String): String {
        if (!value.contains('%')) return value
        val out = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val char = value[index]
            if (char == '%' && index + 2 < value.length) {
                val hex = value.substring(index + 1, index + 3)
                val code = hex.toIntOrNull(16)
                if (code != null) {
                    out.append(code.toChar())
                    index += 3
                    continue
                }
            }
            out.append(char)
            index++
        }
        return out.toString()
    }
}
