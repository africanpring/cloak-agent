package com.cloak.agent.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.cloak.agent.data.local.entity.MemoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MemoryDao {

    @Insert
    suspend fun insert(memory: MemoryEntity): Long

    @Update
    suspend fun update(memory: MemoryEntity)

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM memories")
    suspend fun deleteAll()

    @Query("SELECT * FROM memories WHERE id = :id")
    suspend fun byId(id: Long): MemoryEntity?

    @Query("SELECT * FROM memories ORDER BY pinned DESC, updatedAt DESC")
    fun observeAll(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories WHERE status = 'PENDING' ORDER BY updatedAt DESC")
    fun observePending(): Flow<List<MemoryEntity>>

    @Query("SELECT COUNT(*) FROM memories")
    suspend fun count(): Int

    @Query(
        "SELECT * FROM memories WHERE pinned = 0 AND status = 'ACCEPTED' " +
            "ORDER BY useCount ASC, COALESCE(lastUsedAt, updatedAt) ASC LIMIT :limit",
    )
    suspend fun leastUsed(limit: Int): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE status = 'ACCEPTED' AND (:kind IS NULL OR kind = :kind)")
    suspend fun accepted(kind: String?): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE status = 'ACCEPTED' AND pinned = 1 ORDER BY updatedAt DESC")
    suspend fun pinned(): List<MemoryEntity>

    /** FTS candidate pass. The caller re-ranks the rows. */
    @Query(
        "SELECT m.* FROM memories m JOIN memories_fts fts ON m.id = fts.rowid " +
            "WHERE memories_fts MATCH :match AND m.status = 'ACCEPTED' " +
            "AND (:kind IS NULL OR m.kind = :kind) LIMIT :limit",
    )
    suspend fun searchFts(match: String, kind: String?, limit: Int): List<MemoryEntity>

    @Query("UPDATE memories SET lastUsedAt = :now, useCount = useCount + 1 WHERE id IN (:ids)")
    suspend fun markUsed(ids: List<Long>, now: Long)

    @Query("UPDATE memories SET pinned = :pinned, updatedAt = :now WHERE id = :id")
    suspend fun setPinned(id: Long, pinned: Boolean, now: Long)

    @Query("UPDATE memories SET status = 'ACCEPTED', updatedAt = :now WHERE id = :id")
    suspend fun accept(id: Long, now: Long)
}
