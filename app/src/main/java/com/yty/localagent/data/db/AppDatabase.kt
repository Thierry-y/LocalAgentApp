package com.yty.localagent.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [MessageEntity::class],
    version = 2,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun messageDao(): MessageDao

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

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                NAME,
            )
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}
