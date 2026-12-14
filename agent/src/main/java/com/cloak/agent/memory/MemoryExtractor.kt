package com.cloak.agent.memory

import com.cloak.agent.domain.model.MemoryCandidate
import com.cloak.agent.domain.model.MemoryKind

/**
 * Cheap, deterministic extraction of possible memories from a user request and
 * the agent's answer. No model is involved.
 *
 * High confidence items can be saved automatically. Low confidence items become
 * pending suggestions that the user accepts or rejects. The agent never keeps a
 * guess silently.
 */
class MemoryExtractor {

    fun extract(request: String, answer: String? = null): List<MemoryCandidate> {
        val candidates = mutableListOf<MemoryCandidate>()
        val text = request.trim()
        if (text.isBlank()) return candidates

        // "remember that ..." is explicit and always high confidence.
        Regex("(?i)\\bremember (?:that )?(.{3,300})").findAll(text).forEach { match ->
            val content = clean(match.groupValues[1])
            if (content.isNotBlank()) {
                candidates += MemoryCandidate(
                    kind = MemoryKind.FACT,
                    title = "Remembered: ${content.take(40)}",
                    content = content,
                    confidence = 0.95,
                )
            }
        }

        Regex("(?i)\\bmy name is ([\\p{L} .'-]{2,60})").findAll(text).forEach { match ->
            val name = clean(match.groupValues[1])
            candidates += MemoryCandidate(
                kind = MemoryKind.CONTACT,
                title = "User name",
                content = "The user's name is $name.",
                confidence = 0.9,
            )
        }

        Regex("(?i)\\bi prefer ([^.!?\\n]{2,200})").findAll(text).forEach { match ->
            val preference = clean(match.groupValues[1])
            candidates += MemoryCandidate(
                kind = MemoryKind.PREFERENCE,
                title = "Preference: ${preference.take(40)}",
                content = "The user prefers $preference.",
                confidence = 0.85,
            )
        }

        Regex("(?i)\\bi (?:live|am based) in ([\\p{L} ,.'-]{2,80})").findAll(text).forEach { match ->
            val place = clean(match.groupValues[1])
            candidates += MemoryCandidate(
                kind = MemoryKind.LOCATION,
                title = "Location: ${place.take(40)}",
                content = "The user lives in $place.",
                confidence = 0.85,
            )
        }

        Regex("(?i)\\b(?:every (?:day|morning|evening|week|monday|weekend)|i usually) ([^.!?\\n]{2,200})")
            .findAll(text)
            .forEach { match ->
                val routine = clean(match.groupValues[1])
                candidates += MemoryCandidate(
                    kind = MemoryKind.ROUTINE,
                    title = "Routine: ${routine.take(40)}",
                    content = "The user usually $routine.",
                    confidence = 0.6,
                )
            }

        // Package ids and file paths from the request or the answer.
        val sources = listOfNotNull(text, answer).joinToString("\n")
        Regex("\\b(?:[a-z][a-z0-9_]*\\.){2,}[a-zA-Z][a-zA-Z0-9_]*\\b")
            .findAll(sources)
            .map { it.value }
            .filter { it.count { char -> char == '.' } >= 2 }
            .distinct()
            .take(5)
            .forEach { packageName ->
                candidates += MemoryCandidate(
                    kind = MemoryKind.FACT,
                    title = "Package: $packageName",
                    content = "The package $packageName is used on this phone.",
                    confidence = 0.6,
                )
            }

        Regex("(?:/storage/|/sdcard/|content://)[^\\s\"'<>]{4,200}")
            .findAll(sources)
            .map { it.value }
            .distinct()
            .take(5)
            .forEach { path ->
                candidates += MemoryCandidate(
                    kind = MemoryKind.FACT,
                    title = "Path: ${path.take(48)}",
                    content = "A file path mentioned by the user: $path",
                    confidence = 0.65,
                )
            }

        // One candidate per content, keeping the highest confidence.
        return candidates
            .groupBy { it.content.lowercase() }
            .map { (_, group) -> group.maxByOrNull { it.confidence }!! }
    }

    private fun clean(value: String): String =
        value.trim().trimEnd('.', ',', ';', ':', '!', '?', '"').trim()
}
