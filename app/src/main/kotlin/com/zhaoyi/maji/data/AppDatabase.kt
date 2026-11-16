package com.zhaoyi.maji.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [Transaction::class],
    // 账户功能已移除，schema 变化；无真实数据，靠 destructive fallback 清库重建
    version = 7,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun transactionDao(): TransactionDao

    companion object {
        private const val DB_NAME = "maji.db"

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
