package com.yty.localagent.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [MessageEntity::class, ThreadSummaryEntity::class],
    version = 4,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun messageDao(): MessageDao

    abstract fun threadSummaryDao(): ThreadSummaryDao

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

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                NAME,
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()
    }
}
