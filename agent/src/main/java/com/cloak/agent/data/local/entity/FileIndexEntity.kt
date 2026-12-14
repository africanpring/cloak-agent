package com.cloak.agent.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One indexed file. Phase 2 fills this from granted folders only.
 *
 * [extension] is lower case without the dot. [parentPath] is the path of the
 * parent folder inside the granted tree ("Documents/work"), not a device path.
 */
@Entity(
    tableName = "file_index",
    foreignKeys = [
        ForeignKey(
            entity = SourceFolderEntity::class,
            parentColumns = ["id"],
            childColumns = ["sourceFolderId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["uri"], unique = true),
        Index("sourceFolderId"),
        Index("displayName"),
        Index("extension"),
        Index("mimeType"),
        Index("lastModified"),
        Index(value = ["sourceFolderId", "displayName"]),
    ],
)
data class FileIndexEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uri: String,
    val sourceFolderId: Long,
    val displayName: String,
    val extension: String,
    val mimeType: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val parentPath: String,
    val folderUri: String? = null,
    val contentHash: String? = null,
    val textPreview: String? = null,
    val indexedAt: Long,
)
