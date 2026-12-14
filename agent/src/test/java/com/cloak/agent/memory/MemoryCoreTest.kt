package com.cloak.agent.memory

import com.cloak.agent.ai.TokenCounter
import com.cloak.agent.data.local.entity.MessageEntity
import com.cloak.agent.domain.model.MemoryItem
import com.cloak.agent.domain.model.MemoryKind
import com.cloak.agent.domain.model.MemoryStatus
import com.cloak.agent.domain.model.MessageRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryCoreTest {

    // --- keywords ---

    @Test
    fun tokenizesAndDropsStopWords() {
        val tokens = MemoryKeywords.tokenize("My favourite colour is blue and green!")

        assertTrue(tokens.contains("favourite"))
        assertTrue(tokens.contains("colour"))
        assertTrue(!tokens.contains("my"))
        assertTrue(!tokens.contains("is"))
    }

    @Test
    fun normalizesCasePunctuationAndDuplicates() {
        val tokens = MemoryKeywords.tokenize("Coffee, COFFEE; coffee!")

        assertEquals(listOf("coffee"), tokens)
    }

    @Test
    fun overlapIsZeroToOne() {
        assertEquals(1.0, MemoryKeywords.overlap(setOf("a", "b"), setOf("a", "b")), 0.001)
        assertEquals(0.0, MemoryKeywords.overlap(setOf("a"), setOf("b")), 0.001)
        assertEquals(1.0 / 3.0, MemoryKeywords.overlap(setOf("a", "b"), setOf("b", "c")), 0.001)
    }

    @Test
    fun buildsAQuotedFtsMatch() {
        assertEquals("\"coffee\" OR \"morning\"", MemoryKeywords.ftsMatch(listOf("coffee", "morning")))
        assertNull(MemoryKeywords.ftsMatch(emptyList()))
    }

    @Test
    fun parsesStoredKeywords() {
        assertEquals(setOf("a", "b"), MemoryKeywords.parse("a b "))
    }

    // --- ranker ---

    private fun memory(
        id: Long,
        keywords: String,
        pinned: Boolean = false,
        kind: MemoryKind = MemoryKind.FACT,
        updatedAt: Long = 1_000L,
        useCount: Int = 0,
    ) = MemoryItem(
        id = id,
        kind = kind,
        title = "Title $id",
        content = "Content $id",
        keywords = keywords,
        sourceTaskId = null,
        sourceConversationId = null,
        createdAt = updatedAt,
        updatedAt = updatedAt,
        lastUsedAt = null,
        useCount = useCount,
        pinned = pinned,
        status = MemoryStatus.ACCEPTED,
    )

    @Test
    fun pinnedComesFirst() {
        val memories = listOf(
            memory(1, "coffee coffee coffee"),
            memory(2, "unrelated", pinned = true),
        )

        val ranked = MemoryRanker().rank(memories, setOf("coffee"), 2_000L)

        assertEquals(2L, ranked.first().memory.id)
    }

    @Test
    fun betterOverlapWins() {
        val memories = listOf(
            memory(1, "coffee"),
            memory(2, "coffee morning routine"),
        )

        val ranked = MemoryRanker().rank(memories, setOf("coffee", "morning"), 2_000L)

        assertEquals(2L, ranked.first().memory.id)
    }

    @Test
    fun kindFilterIsApplied() {
        val memories = listOf(
            memory(1, "coffee", kind = MemoryKind.FACT),
            memory(2, "coffee", kind = MemoryKind.PREFERENCE),
        )

        val ranked = MemoryRanker().rank(memories, setOf("coffee"), 2_000L, kind = MemoryKind.PREFERENCE)

        assertEquals(1, ranked.size)
        assertEquals(2L, ranked.first().memory.id)
    }

    @Test
    fun emptyQueryReturnsRecentAndPinned() {
        val ranked = MemoryRanker().rank(
            listOf(memory(1, "a", updatedAt = 900L), memory(2, "b", pinned = true, updatedAt = 100L)),
            emptySet(),
            2_000L,
        )

        assertEquals(2, ranked.size)
        assertEquals(2L, ranked.first().memory.id)
    }

    @Test
    fun recencyBonusFallsWithAge() {
        val ranker = MemoryRanker()
        assertTrue(ranker.recencyBonus(1_000L, 1_000L) > ranker.recencyBonus(1_000L, 1_000L + 90L * 86_400_000L))
    }

    // --- extractor ---

    private val extractor = MemoryExtractor()

    @Test
    fun extractsExplicitRemember() {
        val candidates = extractor.extract("Remember that my sister's birthday is 5 May.")

        assertTrue(candidates.any { it.confidence >= 0.9 && it.content.contains("5 May") })
    }

    @Test
    fun extractsNamePreferenceAndLocation() {
        val candidates = extractor.extract("My name is Ada. I prefer dark mode. I live in Lisbon.")

        assertTrue(candidates.any { it.kind == MemoryKind.CONTACT && it.content.contains("Ada") })
        assertTrue(candidates.any { it.kind == MemoryKind.PREFERENCE && it.content.contains("dark mode") })
        assertTrue(candidates.any { it.kind == MemoryKind.LOCATION && it.content.contains("Lisbon") })
        assertTrue(candidates.filter { it.kind != MemoryKind.ROUTINE }.all { !it.pending })
    }

    @Test
    fun routineIsPending() {
        val candidates = extractor.extract("Every morning I check the battery.")

        val routine = candidates.firstOrNull { it.kind == MemoryKind.ROUTINE }
        assertTrue(routine != null)
        assertTrue(routine!!.pending)
    }

    @Test
    fun extractsPathsAndPackages() {
        val candidates = extractor.extract(
            "Open /storage/emulated/0/Notes/todo.txt in com.example.notes please.",
        )

        assertTrue(candidates.any { it.content.contains("/storage/emulated/0/Notes/todo.txt") })
        assertTrue(candidates.any { it.content.contains("com.example.notes") })
    }

    @Test
    fun noPatternMeansNoCandidates() {
        assertTrue(extractor.extract("Hello there").isEmpty())
    }

    // --- prompt block ---

    private val counter = TokenCounter { it.length }

    @Test
    fun blockKeepsPinnedFirstAndRespectsBudget() {
        val pinned = listOf(memory(1, "a", pinned = true))
        val matches = listOf(memory(2, "b"), memory(3, "c"))

        val block = MemoryBlock.build(pinned, matches, tokenBudget = 500, counter = counter)!!

        assertTrue(block.indexOf("Content 1") < block.indexOf("Content 2"))
        assertTrue(block.contains("Content 3"))
    }

    @Test
    fun blockStopsAtTheBudget() {
        val matches = (1..20).map { memory(it.toLong(), "k$it") }

        val block = MemoryBlock.build(emptyList(), matches, tokenBudget = 200, counter = counter)!!

        assertTrue(block.length <= 200)
        assertTrue(!block.contains("Content 20"))
    }

    @Test
    fun blockIsNullWhenNothingFits() {
        val block = MemoryBlock.build(
            listOf(memory(1, "a")),
            emptyList(),
            tokenBudget = 5,
            counter = counter,
        )

        assertNull(block)
    }

    // --- conversation history ---

    @Test
    fun conversationHistoryMapsRolesAndKeepsNewest() {
        val messages = listOf(
            MessageEntity(1, 1, null, MessageRole.USER, "one", null, 1),
            MessageEntity(2, 1, null, MessageRole.TOOL, "tool output", "echo", 2),
            MessageEntity(3, 1, null, MessageRole.ASSISTANT, "two", null, 3),
            MessageEntity(4, 1, null, MessageRole.USER, "three", null, 4),
        )

        val turns = ConversationHistory.build(messages, maxTurns = 2)

        assertEquals(2, turns.size)
        assertEquals("two", turns[0].content)
        assertEquals("three", turns[1].content)
        assertTrue(turns.none { it.content == "tool output" })
    }
}
