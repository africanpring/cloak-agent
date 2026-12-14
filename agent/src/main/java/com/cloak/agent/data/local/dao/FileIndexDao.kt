package com.cloak.agent.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import com.cloak.agent.data.local.entity.FileIndexEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FileIndexDao {

    @Upsert
    suspend fun upsert(entry: FileIndexEntity): Long

    @Upsert
    suspend fun upsertAll(entries: List<FileIndexEntity>)

    @Query("SELECT * FROM file_index ORDER BY lastModified DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<FileIndexEntity>>

    @Query("SELECT * FROM file_index WHERE sourceFolderId = :folderId ORDER BY lastModified DESC")
    suspend fun forFolder(folderId: Long): List<FileIndexEntity>

    @Query("SELECT * FROM file_index WHERE sourceFolderId = :folderId ORDER BY lastModified DESC LIMIT :limit")
    fun observeForFolder(folderId: Long, limit: Int): Flow<List<FileIndexEntity>>

    @Query("SELECT * FROM file_index WHERE uri = :uri")
    suspend fun findByUri(uri: String): FileIndexEntity?

    @Query("SELECT COUNT(*) FROM file_index")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM file_index WHERE sourceFolderId = :folderId")
    suspend fun countForFolder(folderId: Long): Int

    @Query("DELETE FROM file_index WHERE uri = :uri")
    suspend fun delete(uri: String)

    @Query("DELETE FROM file_index WHERE sourceFolderId = :folderId")
    suspend fun deleteForFolder(folderId: Long)

    @Query("DELETE FROM file_index WHERE sourceFolderId = :folderId AND uri NOT IN (:uris)")
    suspend fun deleteStale(folderId: Long, uris: List<String>)

    @Query("DELETE FROM file_index")
    suspend fun clear()

    /**
     * Candidate rows for search. Ordering and paging happen in [FileSearch] so the
     * ranking rule (exact, prefix, contains) is one testable function.
     */
    @Query(
        """
        SELECT * FROM file_index
        WHERE (displayName LIKE '%' || :query || '%')
          AND (:extension = '' OR extension = :extension)
          AND (:mimePrefix = '' OR mimeType LIKE :mimePrefix || '%')
          AND (:minSize IS NULL OR sizeBytes >= :minSize)
          AND (:maxSize IS NULL OR sizeBytes <= :maxSize)
          AND (:modifiedAfter IS NULL OR lastModified >= :modifiedAfter)
          AND (:modifiedBefore IS NULL OR lastModified <= :modifiedBefore)
          AND (:folderId IS NULL OR sourceFolderId = :folderId)
        ORDER BY lastModified DESC
        LIMIT :candidateLimit
        """,
    )
    suspend fun searchCandidates(
        query: String,
        extension: String,
        mimePrefix: String,
        minSize: Long?,
        maxSize: Long?,
        modifiedAfter: Long?,
        modifiedBefore: Long?,
        folderId: Long?,
        candidateLimit: Int,
    ): List<FileIndexEntity>
}
