package com.cloak.agent.tools.memory

import com.cloak.agent.domain.model.MemoryKind
import com.cloak.agent.domain.model.TaskHistoryFilter
import com.cloak.agent.domain.model.TaskStatus
import com.cloak.agent.memory.MemoryRepository
import com.cloak.agent.memory.MemorySaveResult
import com.cloak.agent.tools.RiskLevel
import com.cloak.agent.tools.Tool
import com.cloak.agent.tools.ToolContext
import com.cloak.agent.tools.ToolErrorCode
import com.cloak.agent.tools.ToolPermission
import com.cloak.agent.tools.ToolResult
import com.cloak.agent.tools.memoryRepositoryOrNull
import com.cloak.agent.tools.objectSchema
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.number(key: String): Long? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull()

/** Saves a fact or preference to local memory. Duplicates update the old row. */
class SaveMemoryTool : Tool {

    override val name: String = "save_memory"
    override val description: String = "Save a short fact or preference to local memory."
    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.MEMORY)
    override val risk: RiskLevel = RiskLevel.LOW

    override val inputSchema: JsonObject = objectSchema {
        string("content", "The fact or preference to remember.", minLength = 3, maxLength = 2000)
        string("title", "Short label. Optional.", required = false, maxLength = 80)
        string(
            "kind",
            "One of fact, preference, contact, location, routine. Default: fact.",
            required = false,
        )
        boolean("pinned", "Keep this memory at the top and never evict it.", required = false)
    }

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val repository = context.memoryRepositoryOrNull()
            ?: return ToolResult.failure(
                ToolErrorCode.PRECONDITION_FAILED,
                "Memory is not available in this context.",
            )
        val content = arguments.text("content")?.trim().orEmpty()
        if (content.length < 3) {
            return ToolResult.failure(ToolErrorCode.INVALID_ARGUMENTS, "content is required.")
        }
        val kindText = arguments.text("kind")
        val kind = if (kindText == null) {
            MemoryKind.FACT
        } else {
            MemoryKind.parse(kindText)
                ?: return ToolResult.failure(
                    ToolErrorCode.INVALID_ARGUMENTS,
                    "kind must be one of ${MemoryKind.entries.joinToString { it.name.lowercase() }}.",
                )
        }
        val pinned = (arguments["pinned"] as? JsonPrimitive)?.booleanOrNull ?: false

        return when (
            val result = repository.save(
                content = content,
                kind = kind,
                title = arguments.text("title"),
                pinned = pinned,
                sourceTaskId = context.taskId,
                sourceConversationId = null,
            )
        ) {
            is MemorySaveResult.Rejected -> ToolResult.failure(ToolErrorCode.INVALID_ARGUMENTS, result.reason)
            is MemorySaveResult.Saved -> ToolResult.success(
                buildJsonObject {
                    put("saved", true)
                    put("id", result.memory.id)
                    put("kind", result.memory.kind.name.lowercase())
                    put("replacedDuplicate", result.replaced)
                    result.evicted?.let { put("evicted", it) }
                }.toString(),
            )
        }
    }
}

/** Keyword search over saved memory. Ranks by keywords, pin and recency. */
class SearchMemoryTool : Tool {

    override val name: String = "search_memory"
    override val description: String =
        "Search saved memories. Keyword matching only, no semantic search."
    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.MEMORY)

    override val inputSchema: JsonObject = objectSchema {
        string("query", "What to look for.", minLength = 1, maxLength = 500)
        string(
            "kind",
            "Filter: fact, preference, contact, location or routine. Optional.",
            required = false,
        )
        integer("limit", "Maximum results.", required = false, minimum = 1, maximum = 50)
    }

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val repository = context.memoryRepositoryOrNull()
            ?: return ToolResult.failure(
                ToolErrorCode.PRECONDITION_FAILED,
                "Memory is not available in this context.",
            )
        val query = arguments.text("query")?.trim().orEmpty()
        if (query.isBlank()) {
            return ToolResult.failure(ToolErrorCode.INVALID_ARGUMENTS, "query is required.")
        }
        val kindText = arguments.text("kind")
        val kind = if (kindText == null) {
            null
        } else {
            MemoryKind.parse(kindText)
                ?: return ToolResult.failure(
                    ToolErrorCode.INVALID_ARGUMENTS,
                    "kind must be one of ${MemoryKind.entries.joinToString { it.name.lowercase() }}.",
                )
        }
        val limit = (arguments.number("limit") ?: 10).toInt().coerceIn(1, 50)

        val hits = repository.search(query, kind, limit)
        return ToolResult.success(
            buildJsonObject {
                put("count", hits.size)
                put("semantic", false)
                put(
                    "memories",
                    buildJsonArray {
                        hits.forEach { hit ->
                            add(
                                buildJsonObject {
                                    put("id", hit.memory.id)
                                    put("kind", hit.memory.kind.name.lowercase())
                                    put("title", hit.memory.title)
                                    put("content", hit.memory.content)
                                    put("score", (hit.score * 100).toInt() / 100.0)
                                    hit.memory.lastUsedAt?.let { put("lastUsedAt", it) }
                                },
                            )
                        }
                    },
                )
            }.toString(),
        )
    }
}

/** Past tasks with their steps, newest first, with filters and paging. */
class GetTaskHistoryTool : Tool {

    override val name: String = "get_task_history"
    override val description: String = "Read past tasks and their step results, newest first."
    override val requiredPermissions: Set<ToolPermission> = setOf(ToolPermission.MEMORY)

    override val inputSchema: JsonObject = objectSchema {
        integer("from", "Start time in epoch milliseconds. Optional.", required = false)
        integer("to", "End time in epoch milliseconds. Optional.", required = false)
        string("status", "Filter by task status, for example DONE or FAILED.", required = false)
        string("tool", "Only tasks that called this tool.", required = false)
        integer("page", "Page number, starting at 0.", required = false, minimum = 0)
        integer("pageSize", "Tasks per page.", required = false, minimum = 1, maximum = 50)
    }

    override suspend fun execute(context: ToolContext, arguments: JsonObject): ToolResult {
        val repository = context.memoryRepositoryOrNull()
            ?: return ToolResult.failure(
                ToolErrorCode.PRECONDITION_FAILED,
                "Memory is not available in this context.",
            )
        val statusText = arguments.text("status")
        val status = if (statusText == null) {
            null
        } else {
            runCatching { TaskStatus.valueOf(statusText.trim().uppercase()) }.getOrNull()
                ?: return ToolResult.failure(
                    ToolErrorCode.INVALID_ARGUMENTS,
                    "status must be one of ${TaskStatus.entries.joinToString { it.name }}.",
                )
        }

        val entries = repository.taskHistory(
            TaskHistoryFilter(
                from = arguments.number("from"),
                to = arguments.number("to"),
                status = status,
                tool = arguments.text("tool")?.trim()?.takeIf { it.isNotBlank() },
                page = (arguments.number("page") ?: 0).toInt(),
                pageSize = (arguments.number("pageSize") ?: 10).toInt(),
            ),
        )

        return ToolResult.success(
            buildJsonObject {
                put("count", entries.size)
                put(
                    "tasks",
                    buildJsonArray {
                        entries.forEach { entry ->
                            add(
                                buildJsonObject {
                                    put("taskId", entry.taskId)
                                    put("instruction", entry.instruction)
                                    put("status", entry.status.name)
                                    put("createdAt", entry.createdAt)
                                    entry.finishedAt?.let { put("finishedAt", it) }
                                    entry.answer?.let { put("answer", it) }
                                    entry.error?.let { put("error", it) }
                                    put(
                                        "steps",
                                        buildJsonArray {
                                            entry.steps.forEach { step ->
                                                add(
                                                    buildJsonObject {
                                                        put("index", step.stepIndex)
                                                        put("tool", step.toolName)
                                                        put("status", step.status.name)
                                                        put("arguments", step.argumentsJson)
                                                        step.output?.let { put("output", it) }
                                                        step.error?.let { put("error", it) }
                                                    },
                                                )
                                            }
                                        },
                                    )
                                },
                            )
                        }
                    },
                )
            }.toString(),
        )
    }
}
