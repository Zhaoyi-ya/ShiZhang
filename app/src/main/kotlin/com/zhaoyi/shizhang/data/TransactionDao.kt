package com.zhaoyi.shizhang.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TransactionDao {
    @Insert
    suspend fun insert(t: Transaction)

    @Update
    suspend fun update(t: Transaction)

    @Query("SELECT * FROM transactions ORDER BY date DESC, createdAt DESC")
    fun getAll(): Flow<List<Transaction>>

    @Query("SELECT * FROM transactions")
    suspend fun getAllList(): List<Transaction>

    @Query("DELETE FROM transactions WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    /** 恢复备份时整表替换 */
    @Query("DELETE FROM transactions")
    suspend fun clear()

    @Insert
    suspend fun insertAll(list: List<Transaction>)
}
