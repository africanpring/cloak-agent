package com.cloak.agent.memory

import com.cloak.agent.data.local.dao.MemoryDao
import com.cloak.agent.data.local.entity.MemoryEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** In-memory MemoryDao. FTS is simulated with a plain token match. */
class FakeMemoryDao : MemoryDao {

    val rows = mutableListOf<MemoryEntity>()
    private var nextId = 1L

    override suspend fun insert(memory: MemoryEntity): Long {
        val id = if (memory.id == 0L) nextId++ else memory.id
        rows.add(memory.copy(id = id))
        return id
    }

    override suspend fun update(memory: MemoryEntity) {
        val index = rows.indexOfFirst { it.id == memory.id }
        if (index >= 0) rows[index] = memory
    }

    override suspend fun delete(id: Long) {
        rows.removeAll { it.id == id }
    }

    override suspend fun deleteAll() = rows.clear()

    override suspend fun byId(id: Long): MemoryEntity? = rows.firstOrNull { it.id == id }

    override fun observeAll(): Flow<List<MemoryEntity>> =
        flowOf(rows.sortedWith(compareByDescending<MemoryEntity> { it.pinned }.thenByDescending { it.updatedAt }))

    override fun observePending(): Flow<List<MemoryEntity>> =
        flowOf(rows.filter { it.status.name == "PENDING" }.sortedByDescending { it.updatedAt })

    override suspend fun count(): Int = rows.size

    override suspend fun leastUsed(limit: Int): List<MemoryEntity> = rows
        .filter { !it.pinned && it.status.name == "ACCEPTED" }
        .sortedWith(compareBy<MemoryEntity> { it.useCount }.thenBy { it.lastUsedAt ?: it.updatedAt })
        .take(limit)

    override suspend fun accepted(kind: String?): List<MemoryEntity> =
        rows.filter { it.status.name == "ACCEPTED" && (kind == null || it.kind.name == kind) }

    override suspend fun pinned(): List<MemoryEntity> =
        rows.filter { it.status.name == "ACCEPTED" && it.pinned }.sortedByDescending { it.updatedAt }

    override suspend fun searchFts(match: String, kind: String?, limit: Int): List<MemoryEntity> {
        val tokens = match.split(" OR ").map { it.trim().trim('"').lowercase() }.filter { it.isNotEmpty() }
        return rows.filter { row ->
            row.status.name == "ACCEPTED" &&
                (kind == null || row.kind.name == kind) &&
                tokens.any { token ->
                    row.keywords.split(' ').contains(token) ||
                        row.title.lowercase().contains(token) ||
                        row.content.lowercase().contains(token)
                }
        }.take(limit)
    }

    override suspend fun markUsed(ids: List<Long>, now: Long) {
        rows.replaceAll { row ->
            if (row.id in ids) row.copy(useCount = row.useCount + 1, lastUsedAt = now) else row
        }
    }

    override suspend fun setPinned(id: Long, pinned: Boolean, now: Long) {
        rows.replaceAll { if (it.id == id) it.copy(pinned = pinned, updatedAt = now) else it }
    }

    override suspend fun accept(id: Long, now: Long) {
        rows.replaceAll { if (it.id == id) it.copy(status = com.cloak.agent.domain.model.MemoryStatus.ACCEPTED, updatedAt = now) else it }
    }
}
