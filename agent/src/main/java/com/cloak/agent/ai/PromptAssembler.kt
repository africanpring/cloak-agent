package com.cloak.agent.ai

/** Counts prompt tokens. The real engine uses llama.cpp; tests use the estimate. */
fun interface TokenCounter {
    fun count(text: String): Int
}

/**
 * Rough BPE estimate: about four characters per token. It is only used when the
 * native tokenizer is not available (unit tests, no native build).
 */
object HeuristicTokenCounter : TokenCounter {
    override fun count(text: String): Int {
        if (text.isBlank()) return 0
        return (text.length + 3) / 4
    }
}

enum class ChatRole { USER, ASSISTANT, TOOL }

data class ChatTurn(val role: ChatRole, val content: String)

data class PromptParts(
    val systemRules: String,
    val toolCatalog: String,
    val instruction: String,
    val screen: String?,
    val history: List<ChatTurn>,
    val memory: String? = null,
)

data class AssembledPrompt(
    val system: String,
    val turns: List<ChatTurn>,
    val screen: String?,
    val memory: String?,
    val usedTokens: Int,
    val droppedHistory: Int,
    val screenDropped: Boolean,
    val memoryDropped: Boolean,
    val overBudget: Boolean,
)

/**
 * Fits the prompt into the context window.
 *
 * Order of removal: the oldest conversation turns first, then the screen
 * summary. The system block (rules and the generated tool catalog) is never
 * trimmed, and the current instruction is always kept.
 */
class PromptAssembler(private val counter: TokenCounter = HeuristicTokenCounter) {

    fun assemble(parts: PromptParts, contextSize: Int, maxOutputTokens: Int): AssembledPrompt {
        val system = parts.systemRules.trimEnd() + "\n\n" + parts.toolCatalog.trimEnd()
        val budget = (contextSize - maxOutputTokens - SAFETY_TOKENS).coerceAtLeast(1)

        var used = counter.count(system) + counter.count(parts.instruction)
        val screenTokens = parts.screen?.let { counter.count(it) } ?: 0
        val memoryTokens = parts.memory?.let { counter.count(it) } ?: 0

        // The memory block is small. Keep it before history when it fits.
        val keepMemory = parts.memory != null && used + memoryTokens <= budget
        if (keepMemory) used += memoryTokens

        // Screen first: conversation turns are trimmed before it.
        val keepScreen = parts.screen != null && used + screenTokens <= budget
        if (keepScreen) used += screenTokens

        // Newest turns win; the oldest are dropped first.
        val kept = ArrayDeque<ChatTurn>()
        var dropped = 0
        for (turn in parts.history.asReversed()) {
            val tokens = counter.count(turn.content) + ROLE_OVERHEAD_TOKENS
            if (used + tokens <= budget) {
                kept.addFirst(turn)
                used += tokens
            } else {
                dropped++
            }
        }

        var screen = if (keepScreen) parts.screen else null
        var screenDropped = parts.screen != null && !keepScreen
        var memory = if (keepMemory) parts.memory else null
        var memoryDropped = parts.memory != null && !keepMemory

        // Last resort: the screen goes, so more of the task survives.
        if (used > budget && screen != null) {
            used -= screenTokens
            screen = null
            screenDropped = true
        }
        if (used > budget && memory != null) {
            used -= memoryTokens
            memory = null
            memoryDropped = true
        }

        return AssembledPrompt(
            system = system,
            turns = kept.toList() + ChatTurn(ChatRole.USER, parts.instruction),
            screen = screen,
            memory = memory,
            usedTokens = used,
            droppedHistory = dropped,
            screenDropped = screenDropped,
            memoryDropped = memoryDropped,
            overBudget = used > budget,
        )
    }

    companion object {
        /** Headroom for chat-template tokens and small formatting mistakes. */
        const val SAFETY_TOKENS = 64
        const val ROLE_OVERHEAD_TOKENS = 4
    }
}
