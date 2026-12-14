package com.cloak.agent.memory

import com.cloak.agent.ai.TokenCounter
import com.cloak.agent.domain.model.MemoryItem

/**
 * Builds the memory block for the prompt. Pinned memories come first, then the
 * best matches. The block stops at [tokenBudget] so it can never push the rules
 * or the tool schemas out of the context window.
 */
object MemoryBlock {

    fun build(
        pinned: List<MemoryItem>,
        matches: List<MemoryItem>,
        tokenBudget: Int,
        counter: TokenCounter,
    ): String? {
        if (tokenBudget <= 0) return null
        val seen = HashSet<Long>()
        val lines = mutableListOf<String>()
        var used = counter.count(HEADER)

        for (memory in (pinned + matches)) {
            if (!seen.add(memory.id)) continue
            val line = "- [${memory.kind.name.lowercase()}] ${memory.content.replace('\n', ' ')}"
            val cost = counter.count(line) + 1
            if (used + cost > tokenBudget) break
            lines += line
            used += cost
        }

        if (lines.isEmpty()) return null
        return buildString {
            append(HEADER)
            lines.forEach { line ->
                append('\n')
                append(line)
            }
        }
    }

    const val HEADER = "Saved memories that may help with this task:"
    const val DEFAULT_TOKEN_BUDGET = 300
}
