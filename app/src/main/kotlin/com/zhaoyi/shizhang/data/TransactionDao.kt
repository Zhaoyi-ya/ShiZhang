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

    /**
     * 取某个入库时间点之后写入的账单，用于通知去重。
     *
     * 按 `createdAt`（落库时间）而非 `date`（消费发生时间）过滤：
     * 去重的语义是「刚才是否已经入库过同款」，与这笔消费实际发生在什么时候无关。
     * 否则银行短信延迟几小时才到、或模型把日期解析成过去时，窗口会直接失效。
     */
    @Query("SELECT * FROM transactions WHERE createdAt >= :since")
    suspend fun getSince(since: Long): List<Transaction>

    @Query("DELETE FROM transactions WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    /** 恢复备份时整表替换 */
    @Query("DELETE FROM transactions")
    suspend fun clear()

    @Insert
    suspend fun insertAll(list: List<Transaction>)
}
