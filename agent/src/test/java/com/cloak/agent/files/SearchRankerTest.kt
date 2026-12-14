package com.cloak.agent.files

import com.cloak.agent.data.local.entity.FileIndexEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRankerTest {

    private fun file(name: String, id: Long = 1, modified: Long = 0): FileIndexEntity =
        FileIndexEntity(
            id = id,
            uri = "content://tree/document/$name",
            sourceFolderId = 1,
            displayName = name,
            extension = SafUri.extensionOf(name),
            mimeType = "text/plain",
            sizeBytes = 10,
            lastModified = modified,
            parentPath = "",
            indexedAt = 0,
        )

    @Test
    fun exactNameRanksFirst() {
        assertEquals(SearchRanker.EXACT, SearchRanker.rank("report", "report"))
        assertEquals(SearchRanker.EXACT, SearchRanker.rank("report", "Report.pdf"))
        assertEquals(SearchRanker.PREFIX, SearchRanker.rank("report", "report-final.pdf"))
        assertEquals(SearchRanker.CONTAINS, SearchRanker.rank("report", "my-report-2026.pdf"))
    }

    @Test
    fun rankingIsCaseInsensitive() {
        assertEquals(SearchRanker.EXACT, SearchRanker.rank("REPORT", "report.pdf"))
        assertEquals(SearchRanker.PREFIX, SearchRanker.rank("rep", "REPORT.pdf"))
    }

    @Test
    fun emptyQueryKeepsEverythingInContainsRank() {
        assertEquals(SearchRanker.CONTAINS, SearchRanker.rank("", "anything.txt"))
        assertEquals(SearchRanker.CONTAINS, SearchRanker.rank("   ", "anything.txt"))
    }

    @Test
    fun rankAllOrdersExactThenPrefixThenContains() {
        val items = listOf(
            file("my-report.pdf", 1, modified = 300),
            file("report-final.pdf", 2, modified = 200),
            file("report.pdf", 3, modified = 100),
        )

        val ranked = SearchRanker.rankAll(items, "report")

        assertEquals("report.pdf", ranked[0].displayName)
        assertEquals("report-final.pdf", ranked[1].displayName)
        assertEquals("my-report.pdf", ranked[2].displayName)
    }

    @Test
    fun newerFileWinsInsideTheSameRank() {
        val items = listOf(
            file("report-a.pdf", 1, modified = 100),
            file("report-b.pdf", 2, modified = 500),
        )

        val ranked = SearchRanker.rankAll(items, "report")

        assertEquals("report-b.pdf", ranked[0].displayName)
    }

    @Test
    fun paginateSlicesByPageSize() {
        val items = (1..25).map { file("file$it.txt", it.toLong()) }

        val first = FileSearch.paginate(items, page = 0, pageSize = 10)
        val second = FileSearch.paginate(items, page = 1, pageSize = 10)
        val third = FileSearch.paginate(items, page = 2, pageSize = 10)

        assertEquals(10, first.items.size)
        assertEquals(10, second.items.size)
        assertEquals(5, third.items.size)
        assertEquals(25, first.totalMatches)
        assertTrue(first.hasMore)
        assertFalse(third.hasMore)
        assertEquals("file11.txt", second.items.first().displayName)
    }

    @Test
    fun paginateHandlesOutOfRangePageAndClampsPageSize() {
        val items = (1..5).map { file("file$it.txt", it.toLong()) }

        val beyond = FileSearch.paginate(items, page = 9, pageSize = 10)
        assertTrue(beyond.items.isEmpty())
        assertFalse(beyond.hasMore)

        val clamped = FileSearch.paginate(items, page = 0, pageSize = 1000)
        assertEquals(100, clamped.pageSize)
        assertEquals(5, clamped.items.size)
    }
}
