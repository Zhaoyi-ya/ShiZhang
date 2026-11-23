package com.zhaoyi.shizhang.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [Transaction::class],
    // 项目尚未发布、无真实数据：schema 变化一律靠 destructive fallback 清库重建，
    // 版本号因此固定从 1 开始，不维护迁移链
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun transactionDao(): TransactionDao

    companion object {
        private const val DB_NAME = "shizhang.db"

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DB_NAME
                )
                    // 无历史用户、无真实数据：版本变化直接清库重建。
                    // 原先 v2→v3→v4→v5 那三坨迁移（收藏 items、取件码 pickup_codes）都是为
                    // 早已删掉的功能服务的，留着只是负担，已整体移除。
                    //
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
