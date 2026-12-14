package com.cloak.agent.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.cloak.agent.data.local.entity.SourceFolderEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SourceFolderDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(folder: SourceFolderEntity): Long

    @Update
    suspend fun update(folder: SourceFolderEntity)

    @Query("SELECT * FROM source_folders ORDER BY grantedAt ASC")
    fun observeAll(): Flow<List<SourceFolderEntity>>

    @Query("SELECT * FROM source_folders ORDER BY grantedAt ASC")
    suspend fun all(): List<SourceFolderEntity>

    @Query("SELECT * FROM source_folders WHERE id = :id")
    suspend fun findById(id: Long): SourceFolderEntity?

    @Query("SELECT * FROM source_folders WHERE treeUri = :treeUri LIMIT 1")
    suspend fun findByTreeUri(treeUri: String): SourceFolderEntity?

    @Query("SELECT COUNT(*) FROM source_folders")
    suspend fun count(): Int

    @Query("UPDATE source_folders SET lastIndexedAt = :timestamp WHERE id = :id")
    suspend fun updateLastIndexed(id: Long, timestamp: Long)

    @Query("DELETE FROM source_folders WHERE id = :id")
    suspend fun delete(id: Long)
}
