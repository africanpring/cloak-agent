package com.cloak.agent.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What one model reply means. */
sealed interface ParsedReply {
    data class FinalAnswer(val text: String) : ParsedReply
    data class ToolCall(val name: String, val arguments: JsonObject) : ParsedReply
    data class Invalid(val reason: String) : ParsedReply
}

/**
 * Parses a model reply into a tool call or a final answer.
 *
 * Local models are not strict JSON writers, so this is deliberately tolerant:
 * it strips code fences and prose, takes the first balanced JSON object, and
 * repairs trailing commas. It never invents a call: if no usable object is
 * found, the reply is [ParsedReply.Invalid].
 */
object ToolCallParser {

    private val json = Json { isLenient = true; ignoreUnknownKeys = true }

    fun parse(raw: String): ParsedReply {
        val text = stripFences(raw).trim()
        if (text.isEmpty()) return ParsedReply.Invalid("The model returned an empty reply.")

        // The contract says JSON only, so plain prose is a broken reply.
        val candidate = extractFirstObject(text)
            ?: return ParsedReply.Invalid("No JSON object found in the reply.")

        val element = parseObject(candidate)
            ?: return ParsedReply.Invalid("The reply is not valid JSON: ${candidate.take(160)}")

        return fromObject(element)
    }

    private fun fromObject(obj: JsonObject): ParsedReply {
        (obj["final_answer"] ?: obj["finalAnswer"])?.let { answer ->
            val text = if (answer is JsonPrimitive && answer.isString) answer.content else answer.toString()
            if (text.isNotBlank()) return ParsedReply.FinalAnswer(text)
        }

        val nested = (obj["tool_call"] ?: obj["toolCall"]) as? JsonObject
        if (nested != null) return fromToolObject(nested)

        return fromToolObject(obj)
    }

    private fun fromToolObject(obj: JsonObject): ParsedReply {
        val nameElement = obj["name"] ?: obj["tool"] ?: obj["tool_name"]
        if (nameElement is JsonPrimitive && nameElement.isString) {
            val name = nameElement.content.trim()
            if (name.isBlank()) return ParsedReply.Invalid("The tool name is empty.")
            val arguments = argumentsOf(obj)
                ?: return ParsedReply.Invalid("Arguments for '$name' are not a JSON object.")
            return ParsedReply.ToolCall(name, arguments)
        }

        // A bare "arguments" object without a name is still a broken call.
        if (obj.containsKey("arguments") || obj.containsKey("args")) {
            return ParsedReply.Invalid("The reply has arguments but no tool name.")
        }
        return ParsedReply.Invalid("The reply is JSON but not a tool call or final answer.")
    }

    private fun argumentsOf(obj: JsonObject): JsonObject? {
        val raw = obj["arguments"] ?: obj["args"] ?: obj["parameters"] ?: return JsonObject(emptyMap())
        return when (raw) {
            is JsonObject -> raw
            is JsonPrimitive -> if (raw.isString) {
                parseObject(raw.content) ?: return null
            } else {
                null
            }

            else -> null
        }
    }

    private fun parseObject(text: String): JsonObject? {
        val repaired = repairTrailingCommas(text)
        return runCatching { json.parseToJsonElement(repaired) as? JsonObject }.getOrNull()
    }

    /** Removes ``` fences, keeping the inner text. */
    fun stripFences(raw: String): String {
        var text = raw.trim()
        if (!text.contains("```")) return text
        val fenced = Regex("```[a-zA-Z0-9_-]*\\s*([\\s\\S]*?)```").find(text)
        if (fenced != null) {
            text = fenced.groupValues[1].trim()
        } else {
            text = text.replace("```", "").trim()
        }
        return text
    }

    /** First balanced `{...}` block, aware of strings and escapes. */
    fun extractFirstObject(text: String): String? {
        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (index in start until text.length) {
            val char = text[index]
            if (inString) {
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }
                continue
            }
            when (char) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return text.substring(start, index + 1)
                }
            }
        }
        return null
    }

    /** Drops commas directly before `}` or `]`, outside strings. */
    fun repairTrailingCommas(text: String): String {
        val out = StringBuilder(text.length)
        var inString = false
        var escaped = false
        var index = 0
        while (index < text.length) {
            val char = text[index]
            if (inString) {
                out.append(char)
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }
                index++
                continue
            }
            when (char) {
                '"' -> {
                    inString = true
                    out.append(char)
                }

                ',' -> {
                    var look = index + 1
                    while (look < text.length && text[look].isWhitespace()) look++
                    if (look < text.length && (text[look] == '}' || text[look] == ']')) {
                        // skip the comma, keep the whitespace
                    } else {
                        out.append(char)
                    }
                }

                else -> out.append(char)
            }
            index++
        }
        return out.toString()
    }

    /** Reads a reply's JSON element, used by the repair round. */
    fun elementOrNull(raw: String): JsonElement? {
        val candidate = extractFirstObject(stripFences(raw)) ?: return null
        return runCatching { json.parseToJsonElement(repairTrailingCommas(candidate)) }.getOrNull()
    }
}
