package com.cloak.agent.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * An app the agent must not control. Screen tools return APP_BLOCKED for it.
 * The user adds and removes these; nothing is blocked by default.
 */
@Entity(tableName = "blocked_apps")
data class BlockedAppEntity(
    @PrimaryKey val packageName: String,
    val label: String? = null,
    val addedAt: Long,
)
