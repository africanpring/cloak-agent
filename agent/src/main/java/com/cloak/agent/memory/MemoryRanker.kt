package com.cloak.agent.memory

import com.cloak.agent.domain.model.MemoryHit
import com.cloak.agent.domain.model.MemoryItem
import com.cloak.agent.domain.model.MemoryKind

/**
 * Ranking without embeddings: keyword overlap, a title hit, pinned, recent use.
 * This class is the only place the order is decided, so an embedding model can
 * replace it later behind [MemoryRetriever].
 */
class MemoryRanker {

    fun rank(
        memories: List<MemoryItem>,
        queryTokens: Collection<String>,
        now: Long,
        limit: Int = 20,
        kind: MemoryKind? = null,
    ): List<MemoryHit> {
        val tokens = queryTokens.toSet()
        val hits = memories
            .asSequence()
            .filter { it.status == com.cloak.agent.domain.model.MemoryStatus.ACCEPTED }
            .filter { kind == null || it.kind == kind }
            .map { memory -> MemoryHit(memory, score(memory, tokens, now)) }
            .filter { tokens.isEmpty() || it.score > 0.0 }
            .sortedWith(
                compareByDescending<MemoryHit> { it.memory.pinned }
                    .thenByDescending { it.score }
                    .thenByDescending { it.memory.updatedAt },
            )
            .take(limit)
            .toList()
        return hits
    }

    fun score(memory: MemoryItem, queryTokens: Set<String>, now: Long): Double {
        val stored = MemoryKeywords.parse(memory.keywords)
        var score = 0.0
        if (queryTokens.isNotEmpty()) {
            score += 3.0 * MemoryKeywords.overlap(stored, queryTokens)
            val titleTokens = MemoryKeywords.tokenize(memory.title)
            if (titleTokens.any { it in queryTokens }) score += 1.5
            if (queryTokens.any { token -> memory.content.lowercase().contains(token) }) score += 0.5
        }
        if (memory.pinned) score += 2.0
        score += recencyBonus(memory.updatedAt, now)
        score += (memory.useCount.coerceAtMost(5)) * 0.1
        return score
    }

    /** Up to 1.0 for a memory touched today, falling to 0 after 180 days. */
    fun recencyBonus(updatedAt: Long, now: Long): Double {
        val age = (now - updatedAt).coerceAtLeast(0L)
        val days = age / DAY_MS.toDouble()
        return (1.0 - days / 180.0).coerceIn(0.0, 1.0)
    }

    private companion object {
        const val DAY_MS = 86_400_000L
    }
}
