package com.cloak.agent.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One folder tree the user granted through ACTION_OPEN_DOCUMENT_TREE.
 * The URI is the persisted SAF tree URI; the grant itself lives in the
 * system's persisted URI permission store, not in this table.
 */
@Entity(
    tableName = "source_folders",
    indices = [Index(value = ["treeUri"], unique = true)],
)
data class SourceFolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val treeUri: String,
    val displayName: String,
    val path: String,
    val grantedAt: Long,
    val lastIndexedAt: Long? = null,
)
