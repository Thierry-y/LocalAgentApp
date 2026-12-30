package com.yty.localagent.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        MessageEntity::class,
        ThreadSummaryEntity::class,
        SendLogEntity::class,
        GmailMessageEntity::class,
        RecipientEntity::class,
        ChatConversationEntity::class,
        ChatMessageEntity::class,
        QqConversationEntity::class,
        QqMessageEntity::class,
    ],
    version = 9,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun messageDao(): MessageDao

    abstract fun threadSummaryDao(): ThreadSummaryDao

    abstract fun sendLogDao(): SendLogDao

    abstract fun gmailMessageDao(): GmailMessageDao

    abstract fun recipientDao(): RecipientDao

    abstract fun chatDao(): ChatDao

    abstract fun qqDao(): QqDao

    companion object {
        private const val NAME = "localagent.db"

        /**
         * v1 曾有 SMS_RECEIVED 直接入库 + provider 同步双写；两边 date 可能差几秒，
         * raw_hash 不同就会留下两条。这里删掉有 provider 对应行的广播副本，
         * 并清掉同一个 provider _id 的重复行。
         */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    DELETE FROM messages
                    WHERE external_id IS NULL
                      AND EXISTS (
                        SELECT 1 FROM messages AS provider
                        WHERE provider.external_id IS NOT NULL
                          AND provider.sender = messages.sender
                          AND provider.body = messages.body
                          AND ABS(provider.received_at - messages.received_at) <= 60000
                      )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    DELETE FROM messages
                    WHERE external_id IS NOT NULL
                      AND rowid NOT IN (
                        SELECT MIN(rowid) FROM messages
                        WHERE external_id IS NOT NULL
                        GROUP BY external_id
                      )
                    """.trimIndent(),
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `summaries` (
                      `message_id` TEXT NOT NULL,
                      `summary` TEXT NOT NULL,
                      `key_points` TEXT NOT NULL,
                      `action_required` INTEGER NOT NULL,
                      `deadline` INTEGER,
                      `category` TEXT NOT NULL,
                      `urgency` TEXT NOT NULL,
                      `suggested_reply` TEXT NOT NULL,
                      `model` TEXT NOT NULL,
                      `created_at` INTEGER NOT NULL,
                      PRIMARY KEY(`message_id`),
                      FOREIGN KEY(`message_id`) REFERENCES `messages`(`id`)
                        ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `summaries`")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `thread_summaries` (
                      `thread_id` TEXT NOT NULL,
                      `summary` TEXT NOT NULL,
                      `key_points` TEXT NOT NULL,
                      `action_required` INTEGER NOT NULL,
                      `deadline` INTEGER,
                      `category` TEXT NOT NULL,
                      `urgency` TEXT NOT NULL,
                      `model` TEXT NOT NULL,
                      `created_at` INTEGER NOT NULL,
                      `last_message_id` TEXT NOT NULL,
                      `last_message_at` INTEGER NOT NULL,
                      PRIMARY KEY(`thread_id`)
                    )
                    """.trimIndent(),
                )
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `send_log` (
                      `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                      `thread_id` TEXT NOT NULL,
                      `address` TEXT NOT NULL,
                      `body` TEXT NOT NULL,
                      `sent_at` INTEGER NOT NULL,
                      `status` TEXT NOT NULL,
                      `error` TEXT,
                      `draft_hash` TEXT NOT NULL,
                      `parts_total` INTEGER NOT NULL,
                      `parts_ok` INTEGER NOT NULL,
                      `parts_failed` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_send_log_thread_id` ON `send_log` (`thread_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_send_log_sent_at` ON `send_log` (`sent_at`)")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `gmail_messages` (
                      `id` TEXT NOT NULL,
                      `thread_id` TEXT NOT NULL,
                      `rfc_message_id` TEXT,
                      `references` TEXT,
                      `from_address` TEXT NOT NULL,
                      `from_name` TEXT,
                      `to_addresses` TEXT NOT NULL,
                      `subject` TEXT NOT NULL,
                      `snippet` TEXT NOT NULL,
                      `body_text` TEXT NOT NULL,
                      `received_at` INTEGER NOT NULL,
                      `unread` INTEGER NOT NULL,
                      `label_ids` TEXT NOT NULL,
                      `fetched_at` INTEGER NOT NULL,
                      PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_gmail_messages_thread_id` " +
                        "ON `gmail_messages` (`thread_id`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_gmail_messages_received_at` " +
                        "ON `gmail_messages` (`received_at`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_gmail_messages_unread` " +
                        "ON `gmail_messages` (`unread`)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `recipients` (
                      `address` TEXT NOT NULL,
                      `display_name` TEXT,
                      `last_used_at` INTEGER NOT NULL,
                      `source` TEXT NOT NULL,
                      `use_count` INTEGER NOT NULL,
                      PRIMARY KEY(`address`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_recipients_last_used_at` " +
                        "ON `recipients` (`last_used_at`)",
                )
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `gmail_messages` ADD COLUMN `needs_reply` INTEGER NOT NULL DEFAULT 0",
                )
                // 升级前未读的收件箱邮件先当作待回复；已读邮件要等下一次收件箱同步补齐。
                db.execSQL(
                    "UPDATE `gmail_messages` SET `needs_reply` = 1 " +
                        "WHERE `label_ids` LIKE '%INBOX%' AND `label_ids` NOT LIKE '%SENT%' " +
                        "AND `unread` = 1",
                )
            }
        }

        /**
         * M6 聊天：新表与 Gmail/短信表完全独立。聊天消息可能带图片路径，
         * 但图片文件放在 filesDir/chat_images，不写进数据库 BLOB。
         */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `chat_conversations` (
                      `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                      `title` TEXT NOT NULL,
                      `created_at` INTEGER NOT NULL,
                      `updated_at` INTEGER NOT NULL,
                      `model` TEXT NOT NULL,
                      `context_tokens` INTEGER,
                      `context_trimmed` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_chat_conversations_updated_at` " +
                        "ON `chat_conversations` (`updated_at`)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `chat_messages` (
                      `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                      `conversation_id` INTEGER NOT NULL,
                      `role` TEXT NOT NULL,
                      `text` TEXT NOT NULL,
                      `image_paths` TEXT NOT NULL,
                      `created_at` INTEGER NOT NULL,
                      `status` TEXT NOT NULL,
                      `token_count` INTEGER,
                      FOREIGN KEY(`conversation_id`) REFERENCES `chat_conversations`(`id`)
                        ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_chat_messages_conversation_id` " +
                        "ON `chat_messages` (`conversation_id`)",
                )
            }
        }

        /**
         * M7 QQ 机器人。独立于聊天/短信/Gmail 表；external_id 唯一索引负责
         * 平台重复推送的去重，assistant 行的 external_id 为 NULL。
         */
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `qq_conversations` (
                      `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                      `conversation_key` TEXT NOT NULL,
                      `scene` TEXT NOT NULL,
                      `target_openid` TEXT NOT NULL,
                      `peer_nickname` TEXT,
                      `created_at` INTEGER NOT NULL,
                      `updated_at` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "`index_qq_conversations_conversation_key` " +
                        "ON `qq_conversations` (`conversation_key`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_qq_conversations_updated_at` " +
                        "ON `qq_conversations` (`updated_at`)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `qq_messages` (
                      `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                      `conversation_id` INTEGER NOT NULL,
                      `role` TEXT NOT NULL,
                      `text` TEXT NOT NULL,
                      `image_paths` TEXT NOT NULL,
                      `sender_nickname` TEXT,
                      `external_id` TEXT,
                      `created_at` INTEGER NOT NULL,
                      FOREIGN KEY(`conversation_id`) REFERENCES `qq_conversations`(`id`)
                        ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_qq_messages_conversation_id` " +
                        "ON `qq_messages` (`conversation_id`)",
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_qq_messages_external_id` " +
                        "ON `qq_messages` (`external_id`)",
                )
            }
        }

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                NAME,
            )
                .addMigrations(
                    MIGRATION_1_2,
                    MIGRATION_2_3,
                    MIGRATION_3_4,
                    MIGRATION_4_5,
                    MIGRATION_5_6,
                    MIGRATION_6_7,
                    MIGRATION_7_8,
                    MIGRATION_8_9,
                )
                .build()
    }
}
