package com.cloak.agent.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.cloak.agent.data.local.dao.AgentConfigDao
import com.cloak.agent.data.local.dao.BlockedAppDao
import com.cloak.agent.data.local.dao.ConversationDao
import com.cloak.agent.data.local.dao.FileIndexDao
import com.cloak.agent.data.local.dao.MemoryDao
import com.cloak.agent.data.local.dao.MessageDao
import com.cloak.agent.data.local.dao.PreferenceDao
import com.cloak.agent.data.local.dao.SourceFolderDao
import com.cloak.agent.data.local.dao.TaskDao
import com.cloak.agent.data.local.dao.TaskStepDao
import com.cloak.agent.data.local.dao.ToolExecutionLogDao
import com.cloak.agent.data.local.entity.AgentConfigEntity
import com.cloak.agent.data.local.entity.BlockedAppEntity
import com.cloak.agent.data.local.entity.ConversationEntity
import com.cloak.agent.data.local.entity.FileIndexEntity
import com.cloak.agent.data.local.entity.MemoryEntity
import com.cloak.agent.data.local.entity.MemoryFtsEntity
import com.cloak.agent.data.local.entity.MessageEntity
import com.cloak.agent.data.local.entity.SourceFolderEntity
import com.cloak.agent.data.local.entity.TaskEntity
import com.cloak.agent.data.local.entity.TaskStepEntity
import com.cloak.agent.data.local.entity.ToolExecutionLogEntity
import com.cloak.agent.data.local.entity.UserPreferenceEntity

/**
 * Local memory of the agent. Schema version 3 adds the phone-control block list.
 *
 * Migration policy (see README): destructive migration is OFF. Every version
 * bump gets an explicit Migration in [Migrations]. Schema JSON is exported to
 * agent/schemas for tests.
 */
@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        TaskEntity::class,
        TaskStepEntity::class,
        SourceFolderEntity::class,
        FileIndexEntity::class,
        UserPreferenceEntity::class,
        ToolExecutionLogEntity::class,
        AgentConfigEntity::class,
        BlockedAppEntity::class,
        MemoryEntity::class,
        MemoryFtsEntity::class,
    ],
    version = AgentDatabase.VERSION,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AgentDatabase : RoomDatabase() {

    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun taskDao(): TaskDao
    abstract fun taskStepDao(): TaskStepDao
    abstract fun sourceFolderDao(): SourceFolderDao
    abstract fun fileIndexDao(): FileIndexDao
    abstract fun preferenceDao(): PreferenceDao
    abstract fun toolLogDao(): ToolExecutionLogDao
    abstract fun agentConfigDao(): AgentConfigDao
    abstract fun blockedAppDao(): BlockedAppDao
    abstract fun memoryDao(): MemoryDao

    companion object {
        const val VERSION = 6
        const val NAME = "cloak_agent.db"

        fun build(context: Context): AgentDatabase =
            Room.databaseBuilder(context.applicationContext, AgentDatabase::class.java, NAME)
                .addMigrations(*Migrations.ALL)
                .build()
    }
}
