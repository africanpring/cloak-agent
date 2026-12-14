package com.cloak.agent.memory

/** Token rules for memory matching. Plain words, no stemmer, no embeddings. */
object MemoryKeywords {

    private val SPLIT = Regex("[^\\p{L}\\p{N}_]+")

    private val STOP_WORDS = setOf(
        "the", "a", "an", "and", "or", "of", "to", "in", "on", "at", "for", "with",
        "is", "are", "was", "were", "be", "been", "being", "it", "this", "that",
        "i", "you", "me", "my", "mine", "we", "our", "they", "their", "he", "she",
        "by", "from", "as", "but", "not", "do", "does", "did", "have", "has", "had",
        "will", "would", "can", "could", "should", "about", "into", "over", "after",
        "before", "please", "remember", "that", "so", "if", "then", "than", "there",
        "here", "when", "what", "which", "who", "how", "also", "just", "very",
    )

    fun normalize(word: String): String = word.trim().trim('.', ',', ';', ':', '!', '?', '"', '\'').lowercase()

    /** Lowercase tokens, no stop words, no duplicates, at most [maxTokens]. */
    fun tokenize(text: String, maxTokens: Int = 40): List<String> {
        if (text.isBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        for (raw in text.split(SPLIT)) {
            val token = normalize(raw)
            if (token.length < 2) continue
            if (token in STOP_WORDS) continue
            if (token.all { it.isDigit() }) continue
            seen += token
            if (seen.size >= maxTokens) break
        }
        return seen.toList()
    }

    fun join(tokens: Collection<String>): String = tokens.joinToString(" ")

    /** Jaccard overlap of two keyword sets, from 0.0 to 1.0. */
    fun overlap(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val shared = a.count { it in b }
        val union = a.size + b.size - shared
        return if (union == 0) 0.0 else shared.toDouble() / union
    }

    fun parse(stored: String): Set<String> =
        stored.split(' ').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    /**
     * FTS4 match expression. Tokens are quoted so punctuation cannot break the
     * query. Returns null when there is nothing to search for.
     */
    fun ftsMatch(tokens: Collection<String>): String? {
        val safe = tokens.map { it.replace("\"", "") }.filter { it.isNotBlank() }
        if (safe.isEmpty()) return null
        return safe.joinToString(" OR ") { "\"$it\"" }
    }
}
