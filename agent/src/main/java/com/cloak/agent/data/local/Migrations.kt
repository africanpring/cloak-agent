package com.cloak.agent.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Explicit Room migrations. Destructive fallback stays off, so every version
 * bump adds one entry here.
 */
object Migrations {

    /**
     * Version 2 adds source_folders and rebuilds file_index with the source
     * folder, extension and parent path columns.
     *
     * file_index is rebuilt (create, drop, rename) instead of ALTERed because the
     * new columns are NOT NULL and need a foreign key. Phase 1 never wrote any
     * rows, so dropping them loses nothing.
     */
    val MIGRATION_1_2: Migration = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `source_folders` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`treeUri` TEXT NOT NULL, " +
                    "`displayName` TEXT NOT NULL, " +
                    "`path` TEXT NOT NULL, " +
                    "`grantedAt` INTEGER NOT NULL, " +
                    "`lastIndexedAt` INTEGER)",
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_source_folders_treeUri` " +
                    "ON `source_folders` (`treeUri`)",
            )

            db.execSQL("DROP TABLE IF EXISTS `file_index`")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `file_index` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`uri` TEXT NOT NULL, " +
                    "`sourceFolderId` INTEGER NOT NULL, " +
                    "`displayName` TEXT NOT NULL, " +
                    "`extension` TEXT NOT NULL, " +
                    "`mimeType` TEXT NOT NULL, " +
                    "`sizeBytes` INTEGER NOT NULL, " +
                    "`lastModified` INTEGER NOT NULL, " +
                    "`parentPath` TEXT NOT NULL, " +
                    "`folderUri` TEXT, " +
                    "`contentHash` TEXT, " +
                    "`textPreview` TEXT, " +
                    "`indexedAt` INTEGER NOT NULL, " +
                    "FOREIGN KEY(`sourceFolderId`) REFERENCES `source_folders`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_file_index_uri` ON `file_index` (`uri`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_file_index_sourceFolderId` ON `file_index` (`sourceFolderId`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_file_index_displayName` ON `file_index` (`displayName`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_file_index_extension` ON `file_index` (`extension`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_file_index_mimeType` ON `file_index` (`mimeType`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_file_index_lastModified` ON `file_index` (`lastModified`)",
            )
        }
    }

    /** Version 3 adds the phone-control block list. Nothing else changes. */
    val MIGRATION_2_3: Migration = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `blocked_apps` (" +
                    "`packageName` TEXT NOT NULL, " +
                    "`label` TEXT, " +
                    "`addedAt` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`packageName`))",
            )
        }
    }

    /** Version 4 adds the generation settings for the on-device model. */
    val MIGRATION_3_4: Migration = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `agent_config` ADD COLUMN `topP` REAL NOT NULL DEFAULT 0.9")
            db.execSQL("ALTER TABLE `agent_config` ADD COLUMN `contextSize` INTEGER NOT NULL DEFAULT 4096")
            db.execSQL("ALTER TABLE `agent_config` ADD COLUMN `maxOutputTokens` INTEGER NOT NULL DEFAULT 512")
        }
    }

    /**
     * Version 5 adds long-term memory, its FTS index, and the engine snapshot on
     * conversations. Nothing is rebuilt and no existing row is touched.
     */
    val MIGRATION_4_5: Migration = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `conversations` ADD COLUMN `engineId` TEXT")
            db.execSQL("ALTER TABLE `conversations` ADD COLUMN `engineName` TEXT")
            db.execSQL("ALTER TABLE `conversations` ADD COLUMN `engineSettings` TEXT")

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `memories` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`kind` TEXT NOT NULL, " +
                    "`title` TEXT NOT NULL, " +
                    "`content` TEXT NOT NULL, " +
                    "`keywords` TEXT NOT NULL, " +
                    "`sourceTaskId` INTEGER, " +
                    "`sourceConversationId` INTEGER, " +
                    "`createdAt` INTEGER NOT NULL, " +
                    "`updatedAt` INTEGER NOT NULL, " +
                    "`lastUsedAt` INTEGER, " +
                    "`useCount` INTEGER NOT NULL, " +
                    "`pinned` INTEGER NOT NULL, " +
                    "`status` TEXT NOT NULL)",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_memories_kind` ON `memories` (`kind`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_memories_status` ON `memories` (`status`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_memories_lastUsedAt` ON `memories` (`lastUsedAt`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_memories_pinned` ON `memories` (`pinned`)")

            db.execSQL(
                "CREATE VIRTUAL TABLE IF NOT EXISTS `memories_fts` USING FTS4(" +
                    "`title` TEXT NOT NULL, `content` TEXT NOT NULL, `keywords` TEXT NOT NULL, " +
                    "content=`memories`)",
            )
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_memories_fts_BEFORE_UPDATE " +
                    "BEFORE UPDATE ON `memories` BEGIN DELETE FROM `memories_fts` WHERE `docid`=OLD.`rowid`; END",
            )
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_memories_fts_BEFORE_DELETE " +
                    "BEFORE DELETE ON `memories` BEGIN DELETE FROM `memories_fts` WHERE `docid`=OLD.`rowid`; END",
            )
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_memories_fts_AFTER_UPDATE " +
                    "AFTER UPDATE ON `memories` BEGIN INSERT INTO `memories_fts`(`docid`, `title`, `content`, `keywords`) " +
                    "VALUES (NEW.`rowid`, NEW.`title`, NEW.`content`, NEW.`keywords`); END",
            )
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_memories_fts_AFTER_INSERT " +
                    "AFTER INSERT ON `memories` BEGIN INSERT INTO `memories_fts`(`docid`, `title`, `content`, `keywords`) " +
                    "VALUES (NEW.`rowid`, NEW.`title`, NEW.`content`, NEW.`keywords`); END",
            )
        }
    }

    /**
     * Version 6 adds only indexes for queries the app already runs: task history
     * by date, file lookup by folder and name, and memory pin/status/keyword
     * filters. No table changes, no data touched.
     */
    val MIGRATION_5_6: Migration = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_createdAt` ON `tasks` (`createdAt`)")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_file_index_sourceFolderId_displayName` " +
                    "ON `file_index` (`sourceFolderId`, `displayName`)",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_memories_keywords` ON `memories` (`keywords`)")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_memories_status_pinned` ON `memories` (`status`, `pinned`)",
            )
        }
    }

    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
}
