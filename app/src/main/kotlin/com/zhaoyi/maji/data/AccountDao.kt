package com.zhaoyi.maji.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts WHERE archived = 0 ORDER BY sortOrder ASC, name ASC")
    fun getAll(): Flow<List<Account>>

    @Query("SELECT * FROM accounts WHERE archived = 0 ORDER BY sortOrder ASC, name ASC")
    suspend fun getAllList(): List<Account>

    /** 含已归档账户：统计时要能认出"这笔属于已归档账户"，而不是误算成无账户。 */
    @Query("SELECT * FROM accounts ORDER BY archived ASC, sortOrder ASC, name ASC")
    fun getAllIncludingArchived(): Flow<List<Account>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(a: Account)

    @Query("SELECT COUNT(*) FROM transactions WHERE accountId = :id")
    suspend fun countTransactions(id: String): Int

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun deleteById(id: String)
}
