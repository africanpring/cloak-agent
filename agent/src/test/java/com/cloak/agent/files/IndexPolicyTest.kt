package com.cloak.agent.files

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IndexPolicyTest {

    private val limits = IndexLimits(maxDepth = 3, maxFilesPerFolder = 2, maxTotalFiles = 5)

    @Test
    fun skipsHiddenFilesAndNoiseDirectories() {
        assertTrue(IndexPolicy.shouldSkip(".nomedia"))
        assertTrue(IndexPolicy.shouldSkip(".git"))
        assertTrue(IndexPolicy.shouldSkip("node_modules"))
        assertTrue(IndexPolicy.shouldSkip("Node_Modules"))
        assertTrue(IndexPolicy.shouldSkip("build"))
        assertTrue(IndexPolicy.shouldSkip("__pycache__"))
        assertTrue(IndexPolicy.shouldSkip(""))
    }

    @Test
    fun keepsNormalNamesAndFolders() {
        assertFalse(IndexPolicy.shouldSkip("Documents"))
        assertFalse(IndexPolicy.shouldSkip("report.pdf"))
        assertFalse(IndexPolicy.shouldSkip("notes"))
        assertFalse(IndexPolicy.shouldSkip("build-notes.txt"))
    }

    @Test
    fun stopsDescendingAtTheDepthLimit() {
        assertTrue(IndexPolicy.shouldDescend(0, limits))
        assertTrue(IndexPolicy.shouldDescend(2, limits))
        assertFalse(IndexPolicy.shouldDescend(3, limits))
        assertFalse(IndexPolicy.shouldDescend(9, limits))
    }

    @Test
    fun enforcesFileCountLimits() {
        assertTrue(IndexPolicy.acceptsFile(0, limits))
        assertTrue(IndexPolicy.acceptsFile(1, limits))
        assertFalse(IndexPolicy.acceptsFile(2, limits))
        assertFalse(IndexPolicy.acceptsFile(100, limits))

        assertTrue(IndexPolicy.acceptsTotal(4, limits))
        assertFalse(IndexPolicy.acceptsTotal(5, limits))
    }

    @Test
    fun defaultLimitsAreFinite() {
        val defaults = IndexLimits()
        assertTrue(defaults.maxDepth in 1..32)
        assertTrue(defaults.maxFilesPerFolder in 1..100_000)
        assertTrue(defaults.maxTotalFiles >= defaults.maxFilesPerFolder)
    }
}
