package com.zhaoyi.shizhang.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@androidx.room.Entity(tableName = "pending", primaryKeys = ["id"])
data class Pending(@androidx.room.Embedded val item: Transaction)

@androidx.room.Entity(tableName = "recurring", primaryKeys = ["id"])
data class Recurring(
    @androidx.room.Embedded val item: Transaction,
    val frequency: String,
    val next: Long,
    val until: Long,
    val enabled: Boolean = true,
)

@Database(
    entities = [Transaction::class, Pending::class, Recurring::class],
    version = 4,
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
                    .addMigrations(object : androidx.room.migration.Migration(1, 2) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("""CREATE TABLE pending (
                                id TEXT NOT NULL PRIMARY KEY, amount REAL NOT NULL, type TEXT NOT NULL,
                                category TEXT NOT NULL, note TEXT, date INTEGER NOT NULL, createdAt INTEGER NOT NULL
                            )""")
                        }
                    })
                    .addMigrations(object : androidx.room.migration.Migration(2, 3) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            for (table in listOf("transactions", "pending")) {
                                db.execSQL("ALTER TABLE $table ADD COLUMN excluded INTEGER NOT NULL DEFAULT 0")
                            }
                            db.execSQL("""CREATE TABLE recurring (
                                id TEXT NOT NULL PRIMARY KEY, amount REAL NOT NULL, type TEXT NOT NULL,
                                category TEXT NOT NULL, note TEXT, date INTEGER NOT NULL, createdAt INTEGER NOT NULL,
                                excluded INTEGER NOT NULL DEFAULT 0, frequency TEXT NOT NULL, next INTEGER NOT NULL,
                                until INTEGER NOT NULL, enabled INTEGER NOT NULL
                            )""")
                        }
                    })
                    .addMigrations(object : androidx.room.migration.Migration(3, 4) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            for (table in listOf("transactions", "pending", "recurring")) {
                                db.execSQL("ALTER TABLE $table ADD COLUMN refundOf TEXT")
                            }
                        }
                    })
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
