package com.cloak.agent.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey
import com.cloak.agent.domain.model.MemoryKind
import com.cloak.agent.domain.model.MemoryStatus

/** One long-term memory, or a pending suggestion. */
@Entity(
    tableName = "memories",
    indices = [
        Index("kind"),
        Index("status"),
        Index("lastUsedAt"),
        Index("pinned"),
        Index("keywords"),
        Index(value = ["status", "pinned"]),
    ],
)
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: MemoryKind,
    val title: String,
    val content: String,
    /** Normalized tokens, space separated. */
    val keywords: String,
    val sourceTaskId: Long? = null,
    val sourceConversationId: Long? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val lastUsedAt: Long? = null,
    val useCount: Int = 0,
    val pinned: Boolean = false,
    val status: MemoryStatus = MemoryStatus.ACCEPTED,
)

/**
 * Full-text index over memory text. FTS4 with external content: Room keeps it
 * in sync through triggers, so writes go to [MemoryEntity] only.
 */
@Fts4(contentEntity = MemoryEntity::class)
@Entity(tableName = "memories_fts")
data class MemoryFtsEntity(
    @PrimaryKey
    @ColumnInfo(name = "rowid")
    val rowId: Long,
    val title: String,
    val content: String,
    val keywords: String,
)
