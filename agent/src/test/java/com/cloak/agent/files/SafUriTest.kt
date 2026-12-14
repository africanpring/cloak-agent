package com.cloak.agent.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafUriTest {

    private val treeUri = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
    private val fileUri =
        "content://com.android.externalstorage.documents/tree/primary%3ADocuments/document/primary%3ADocuments%2Fwork%2Fa.txt"

    @Test
    fun parsesTreeUri() {
        val tree = SafUri.parseTree(treeUri)
        assertEquals("com.android.externalstorage.documents", tree?.authority)
        assertEquals("primary:Documents", tree?.treeDocumentId)
    }

    @Test
    fun parsesDocumentUriInsideTree() {
        val document = SafUri.parseDocument(fileUri)
        assertEquals("primary:Documents", document?.treeDocumentId)
        assertEquals("primary:Documents/work/a.txt", document?.documentId)
    }

    @Test
    fun rejectsDocumentUriWithTraversalSegment() {
        val evil = "content://com.android.externalstorage.documents/tree/primary%3ADocuments/document/primary%3ADocuments%2F..%2Fsecret.txt"
        assertNull(SafUri.parseDocument(evil))
    }

    @Test
    fun rejectsNonContentUris() {
        assertNull(SafUri.parseDocument("/sdcard/Download/a.txt"))
        assertNull(SafUri.parseTree("file:///sdcard"))
    }

    @Test
    fun keepsDocumentIdsInsideTheirTree() {
        assertTrue(SafUri.isUnderTree("primary:Documents/work/a.txt", "primary:Documents"))
        assertTrue(SafUri.isUnderTree("primary:Documents", "primary:Documents"))
        assertFalse(SafUri.isUnderTree("primary:Documents2/a.txt", "primary:Documents"))
        assertFalse(SafUri.isUnderTree("primary:Downloads/a.txt", "primary:Documents"))
        assertFalse(SafUri.isUnderTree("primary:Documents/../secret", "primary:Documents"))
    }

    @Test
    fun computesRelativePath() {
        assertEquals("work/a.txt", SafUri.relativePath("primary:Documents/work/a.txt", "primary:Documents"))
        assertEquals("", SafUri.relativePath("primary:Documents", "primary:Documents"))
        assertNull(SafUri.relativePath("primary:Downloads/a.txt", "primary:Documents"))
    }

    @Test
    fun computesParentDocumentId() {
        assertEquals(
            "primary:Documents/work",
            SafUri.parentDocumentId("primary:Documents/work/a.txt", "primary:Documents"),
        )
        assertEquals(
            "primary:Documents",
            SafUri.parentDocumentId("primary:Documents/a.txt", "primary:Documents"),
        )
        assertNull(SafUri.parentDocumentId("primary:Documents", "primary:Documents"))
    }

    @Test
    fun resolvesRelativePathInsideTheTree() {
        assertEquals("primary:Documents/a/b.txt", SafUri.resolveRelativePath("primary:Documents", "a/b.txt"))
        assertEquals("primary:Documents/b.txt", SafUri.resolveRelativePath("primary:Documents", "a/../b.txt"))
        assertEquals("primary:Documents/a", SafUri.resolveRelativePath("primary:Documents", "a/."))
    }

    @Test
    fun rejectsDotDotEscapes() {
        assertNull(SafUri.resolveRelativePath("primary:Documents", ".."))
        assertNull(SafUri.resolveRelativePath("primary:Documents", "../etc/passwd"))
        assertNull(SafUri.resolveRelativePath("primary:Documents", "a/../../b"))
        assertNull(SafUri.resolveRelativePath("primary:Documents", "a/../../../b"))
    }

    @Test
    fun rejectsPathsThatSwitchVolumeOrUseBackslashes() {
        assertNull(SafUri.resolveRelativePath("primary:Documents", "..\\..\\secret"))
        assertNull(SafUri.resolveRelativePath("primary:Documents", "other:Documents/a.txt"))
    }

    @Test
    fun rejectsUnsafeFileNames() {
        assertNull(SafUri.sanitizeFileName(".."))
        assertNull(SafUri.sanitizeFileName("../evil.txt"))
        assertNull(SafUri.sanitizeFileName("sub/dir.txt"))
        assertNull(SafUri.sanitizeFileName("sub\\dir.txt"))
        assertNull(SafUri.sanitizeFileName(""))
        assertNull(SafUri.sanitizeFileName("x".repeat(129)))
        assertEquals("notes.txt", SafUri.sanitizeFileName(" notes.txt "))
    }

    @Test
    fun readsExtension() {
        assertEquals("pdf", SafUri.extensionOf("Report.PDF"))
        assertEquals("txt", SafUri.extensionOf("notes.txt"))
        assertEquals("", SafUri.extensionOf("README"))
        assertEquals("", SafUri.extensionOf(".nomedia"))
        assertEquals("gz", SafUri.extensionOf("archive.tar.gz"))
    }
}
