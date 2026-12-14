package com.cloak.agent.files

import com.cloak.agent.data.local.dao.FileIndexDao
import com.cloak.agent.data.local.entity.FileIndexEntity

/**
 * Ranking for search results: exact name first, then a name that starts with
 * the query, then a name that contains it. Newer files win inside a rank.
 * Pure on purpose: one function, easy to test.
 */
object SearchRanker {

    const val EXACT = 0
    const val PREFIX = 1
    const val CONTAINS = 2

    fun rank(query: String, displayName: String): Int {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return CONTAINS
        val name = displayName.lowercase()
        val withoutExtension = name.substringBeforeLast('.', name)
        return when {
            name == needle || withoutExtension == needle -> EXACT
            name.startsWith(needle) -> PREFIX
            else -> CONTAINS
        }
    }

    fun rankAll(items: List<FileIndexEntity>, query: String): List<FileIndexEntity> =
        items.sortedWith(
            compareBy<FileIndexEntity> { rank(query, it.displayName) }
                .thenByDescending { it.lastModified }
                .thenBy { it.displayName.lowercase() },
        )
}

/**
 * Search over the local index. It only reads Room, so it works when no
 * indexing run is active.
 *
 * Matching happens in SQL (name contains, extension, size, dates, folder), then
 * the matching rows are ranked and paged in memory. Candidate rows are capped
 * at [CANDIDATE_LIMIT] so a huge index cannot stall the UI.
 */
class FileSearch(private val dao: FileIndexDao) {

    data class Criteria(
        val query: String = "",
        val extension: String = "",
        val mimePrefix: String = "",
        val minSize: Long? = null,
        val maxSize: Long? = null,
        val modifiedAfter: Long? = null,
        val modifiedBefore: Long? = null,
        val folderId: Long? = null,
    )

    data class Page(
        val items: List<FileIndexEntity>,
        val page: Int,
        val pageSize: Int,
        val totalMatches: Int,
    ) {
        val hasMore: Boolean get() = (page + 1) * pageSize < totalMatches
    }

    suspend fun search(criteria: Criteria, page: Int = 0, pageSize: Int = 20): Page {
        val candidates = dao.searchCandidates(
            query = criteria.query.trim(),
            extension = criteria.extension.trim().lowercase().removePrefix("."),
            mimePrefix = criteria.mimePrefix.trim(),
            minSize = criteria.minSize,
            maxSize = criteria.maxSize,
            modifiedAfter = criteria.modifiedAfter,
            modifiedBefore = criteria.modifiedBefore,
            folderId = criteria.folderId,
            candidateLimit = CANDIDATE_LIMIT,
        )
        return paginate(SearchRanker.rankAll(candidates, criteria.query), page, pageSize)
    }

    companion object {
        const val CANDIDATE_LIMIT = 500
        const val DEFAULT_PAGE_SIZE = 20
        const val MAX_PAGE_SIZE = 100

        fun paginate(items: List<FileIndexEntity>, page: Int, pageSize: Int): Page {
            val safePage = page.coerceAtLeast(0)
            val safeSize = pageSize.coerceIn(1, MAX_PAGE_SIZE)
            val from = safePage * safeSize
            val slice = if (from >= items.size) emptyList() else {
                items.subList(from, minOf(from + safeSize, items.size)).toList()
            }
            return Page(items = slice, page = safePage, pageSize = safeSize, totalMatches = items.size)
        }
    }
}
