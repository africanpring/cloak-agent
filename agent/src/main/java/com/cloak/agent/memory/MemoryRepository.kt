package com.cloak.agent.memory

import com.cloak.agent.ai.TokenCounter
import com.cloak.agent.data.local.dao.MemoryDao
import com.cloak.agent.data.local.dao.PreferenceDao
import com.cloak.agent.data.local.dao.TaskDao
import com.cloak.agent.data.local.dao.TaskStepDao
import com.cloak.agent.data.local.dao.ToolExecutionLogDao
import com.cloak.agent.data.local.entity.MemoryEntity
import com.cloak.agent.data.local.entity.UserPreferenceEntity
import com.cloak.agent.domain.model.MemoryCandidate
import com.cloak.agent.domain.model.MemoryHit
import com.cloak.agent.domain.model.MemoryItem
import com.cloak.agent.domain.model.MemoryKind
import com.cloak.agent.domain.model.MemoryStatus
import com.cloak.agent.domain.model.TaskHistoryEntry
import com.cloak.agent.domain.model.TaskHistoryFilter
import com.cloak.agent.domain.model.TaskHistoryStep
import com.cloak.agent.domain.model.TaskStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** The boundary an embedding model can replace later. Keyword-only today. */
interface MemoryRetriever {
    suspend fun search(query: String, kind: MemoryKind? = null, limit: Int = 20): List<MemoryHit>
}

sealed interface MemorySaveResult {
    data class Saved(val memory: MemoryItem, val replaced: Boolean, val evicted: String? = null) :
        MemorySaveResult

    data class Rejected(val reason: String) : MemorySaveResult
}

/**
 * Long-term memory on top of Room. All retrieval is keyword based: FTS4 gives
 * candidate rows, then [MemoryRanker] orders them. No embeddings are used, and
 * nothing leaves the phone.
 */
class MemoryRepository(
    private val dao: MemoryDao,
    private val taskDao: TaskDao,
    private val stepDao: TaskStepDao,
    private val logDao: ToolExecutionLogDao,
    private val preferences: PreferenceDao,
    private val clock: () -> Long = System::currentTimeMillis,
    private val cap: Int = DEFAULT_CAP,
    private val logger: (String) -> Unit = {},
) : MemoryRetriever {

    private val ranker = MemoryRanker()

    fun observeAll(): Flow<List<MemoryItem>> = dao.observeAll().map { rows -> rows.map { it.toItem() } }

    fun observePending(): Flow<List<MemoryItem>> =
        dao.observePending().map { rows -> rows.map { it.toItem() } }

    suspend fun count(): Int = dao.count()

    /** Saves one memory. Near duplicates are updated, not added again. */
    suspend fun save(
        content: String,
        kind: MemoryKind = MemoryKind.FACT,
        title: String? = null,
        pinned: Boolean = false,
        sourceTaskId: Long? = null,
        sourceConversationId: Long? = null,
        status: MemoryStatus = MemoryStatus.ACCEPTED,
    ): MemorySaveResult {
        val clean = content.trim()
        if (clean.length < MIN_CONTENT) {
            return MemorySaveResult.Rejected("The memory content is too short.")
        }
        val now = clock()
        val keywords = MemoryKeywords.tokenize(clean)
        if (keywords.isEmpty()) {
            return MemorySaveResult.Rejected("The memory has no usable keywords.")
        }
        val finalTitle = title?.trim().takeUnless { it.isNullOrBlank() } ?: defaultTitle(clean)

        val duplicate = findDuplicate(keywords, finalTitle)
        if (duplicate != null) {
            val merged = MemoryKeywords.tokenize(duplicate.content + " " + clean)
            dao.update(
                duplicate.copy(
                    content = clean,
                    title = finalTitle,
                    keywords = MemoryKeywords.join(merged),
                    updatedAt = now,
                ),
            )
            return MemorySaveResult.Saved(duplicate.copy(content = clean, title = finalTitle).toItem(), replaced = true)
        }

        var evicted: String? = null
        if (dao.count() >= cap) {
            val victim = dao.leastUsed(1).firstOrNull()
            if (victim != null) {
                dao.delete(victim.id)
                evicted = victim.title
                logger("Memory cap of $cap reached. Evicted least used memory id=${victim.id}.")
            } else {
                logger("Memory cap of $cap reached, but every remaining memory is pinned or pending.")
            }
        }

        val entity = MemoryEntity(
            kind = kind,
            title = finalTitle,
            content = clean,
            keywords = MemoryKeywords.join(keywords),
            sourceTaskId = sourceTaskId,
            sourceConversationId = sourceConversationId,
            createdAt = now,
            updatedAt = now,
            lastUsedAt = null,
            useCount = 0,
            pinned = pinned,
            status = status,
        )
        val id = dao.insert(entity)
        return MemorySaveResult.Saved(entity.copy(id = id).toItem(), replaced = false, evicted = evicted)
    }

    suspend fun update(id: Long, content: String? = null, title: String? = null): Boolean {
        val existing = dao.byId(id) ?: return false
        val newContent = content?.trim()?.takeIf { it.isNotBlank() } ?: existing.content
        val newTitle = title?.trim()?.takeIf { it.isNotBlank() } ?: existing.title
        dao.update(
            existing.copy(
                content = newContent,
                title = newTitle,
                keywords = MemoryKeywords.join(MemoryKeywords.tokenize(newContent)),
                updatedAt = clock(),
            ),
        )
        return true
    }

    suspend fun delete(id: Long) = dao.delete(id)

    suspend fun forgetAll() = dao.deleteAll()

    suspend fun setPinned(id: Long, pinned: Boolean) = dao.setPinned(id, pinned, clock())

    suspend fun accept(id: Long) = dao.accept(id, clock())

    suspend fun reject(id: Long) = dao.delete(id)

    override suspend fun search(query: String, kind: MemoryKind?, limit: Int): List<MemoryHit> {
        val tokens = MemoryKeywords.tokenize(query)
        val candidates = if (tokens.isEmpty()) {
            emptyList()
        } else {
            val match = MemoryKeywords.ftsMatch(tokens)
            if (match == null) emptyList() else dao.searchFts(match, kind?.name, limit * 3)
        }
        val pool = if (candidates.isEmpty()) dao.accepted(kind?.name) else candidates
        val ranked = ranker.rank(pool.map { it.toItem() }, tokens, clock(), limit, kind)
        if (ranked.isNotEmpty()) {
            dao.markUsed(ranked.map { it.memory.id }, clock())
        }
        return ranked
    }

    suspend fun pinnedMemories(): List<MemoryItem> = dao.pinned().map { it.toItem() }

    /** Prompt block: pinned first, then matches for this request, within budget. */
    suspend fun promptBlock(
        request: String,
        tokenBudget: Int = MemoryBlock.DEFAULT_TOKEN_BUDGET,
        counter: TokenCounter,
    ): String? {
        val pinned = pinnedMemories()
        val matches = search(request, limit = 8).map { it.memory }
        return MemoryBlock.build(pinned, matches, tokenBudget, counter)
    }

    suspend fun rememberExtraction(
        candidates: List<MemoryCandidate>,
        taskId: Long?,
        conversationId: Long?,
    ): Pair<Int, Int> {
        var accepted = 0
        var pending = 0
        for (candidate in candidates) {
            val result = save(
                content = candidate.content,
                kind = candidate.kind,
                title = candidate.title,
                sourceTaskId = taskId,
                sourceConversationId = conversationId,
                status = if (candidate.pending) MemoryStatus.PENDING else MemoryStatus.ACCEPTED,
            )
            if (result is MemorySaveResult.Saved) {
                if (candidate.pending) pending++ else accepted++
            }
        }
        return accepted to pending
    }

    suspend fun taskHistory(filter: TaskHistoryFilter): List<TaskHistoryEntry> {
        val pageSize = filter.pageSize.coerceIn(1, 50)
        val page = filter.page.coerceAtLeast(0)
        val rows = taskDao.history(
            from = filter.from,
            to = filter.to,
            status = filter.status?.name,
            tool = filter.tool,
            limit = pageSize,
            offset = page * pageSize,
        )
        if (rows.isEmpty()) return emptyList()
        return rows.map { task ->
            val steps = stepDao.forTask(task.id).map { step ->
                TaskHistoryStep(
                    stepIndex = step.stepIndex,
                    toolName = step.toolName,
                    status = step.status,
                    argumentsJson = shorten(step.argumentsJson, 200),
                    output = step.outputJson?.let { shorten(it, 300) },
                    error = step.errorMessage?.let { shorten(it, 200) },
                )
            }
            TaskHistoryEntry(
                taskId = task.id,
                instruction = shorten(task.instruction, 300),
                status = TaskStatus.valueOf(task.status.name),
                createdAt = task.createdAt,
                finishedAt = task.completedAt,
                answer = task.resultSummary?.let { shorten(it, 400) },
                error = task.errorMessage?.let { shorten(it, 300) },
                steps = steps,
            )
        }
    }

    suspend fun autoMemoryEnabled(): Boolean =
        preferences.get(PREF_AUTO_MEMORY)?.value?.toBooleanStrictOrNull() ?: true

    suspend fun setAutoMemoryEnabled(enabled: Boolean) {
        preferences.put(
            UserPreferenceEntity(
                key = PREF_AUTO_MEMORY,
                value = enabled.toString(),
                updatedAt = clock(),
            ),
        )
    }

    private suspend fun findDuplicate(keywords: List<String>, title: String): MemoryEntity? {
        val wanted = keywords.toSet()
        val existing = dao.accepted(null)
        return existing.firstOrNull { row ->
            val overlap = MemoryKeywords.overlap(MemoryKeywords.parse(row.keywords), wanted)
            overlap >= DEDUPE_OVERLAP || row.title.equals(title, ignoreCase = true)
        }
    }

    private fun defaultTitle(content: String): String =
        content.replace('\n', ' ').trim().take(48).let { if (content.length > 48) "$it..." else it }

    private fun shorten(text: String, max: Int): String =
        if (text.length <= max) text else text.take(max) + "..."

    private fun MemoryEntity.toItem(): MemoryItem = MemoryItem(
        id = id,
        kind = kind,
        title = title,
        content = content,
        keywords = keywords,
        sourceTaskId = sourceTaskId,
        sourceConversationId = sourceConversationId,
        createdAt = createdAt,
        updatedAt = updatedAt,
        lastUsedAt = lastUsedAt,
        useCount = useCount,
        pinned = pinned,
        status = status,
    )

    private fun MemoryEntity.toItemOrNull(): MemoryItem? = toItem()

    companion object {
        const val DEFAULT_CAP = 2_000
        const val MIN_CONTENT = 3
        const val DEDUPE_OVERLAP = 0.6
        const val PREF_AUTO_MEMORY = "auto_memory_enabled"
    }
}
