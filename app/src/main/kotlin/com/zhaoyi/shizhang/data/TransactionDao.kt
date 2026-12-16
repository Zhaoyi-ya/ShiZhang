package com.zhaoyi.shizhang.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TransactionDao {
    @Insert
    suspend fun enqueue(rows: List<Pending>)

    @Insert
    suspend fun addRule(rule: Recurring)

    @Query("SELECT EXISTS(SELECT 1 FROM recurring WHERE enabled=1)")
    suspend fun hasRules(): Boolean

    @Query("SELECT * FROM recurring ORDER BY next")
    fun rules(): Flow<List<Recurring>>

    @Query("SELECT * FROM recurring WHERE enabled = 1 AND next <= :now")
    suspend fun due(now: Long): List<Recurring>

    @Update
    suspend fun advance(rule: Recurring)

    @Query("UPDATE recurring SET enabled = :active, next = :next WHERE id = :id AND enabled != :active")
    suspend fun toggle(id: String, active: Boolean, next: Long)

    @Query("DELETE FROM recurring WHERE id = :id")
    suspend fun deleteRule(id: String)

    @Query("SELECT * FROM pending ORDER BY rowid")
    fun pending(): Flow<List<Transaction>>

    @Query("SELECT EXISTS(SELECT 1 FROM transactions WHERE type=:type AND amount=:amount AND date BETWEEN :time - 120000 AND :time + 120000)")
    suspend fun matches(type: TransactionType, amount: Double, time: Long): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM pending WHERE type=:type AND amount=:amount AND date BETWEEN :time - 120000 AND :time + 120000)")
    suspend fun pendingMatch(type: TransactionType, amount: Double, time: Long): Boolean

    @Query("DELETE FROM pending WHERE id IN (:ids)")
    suspend fun discard(ids: List<String>): Int

    @Query("UPDATE transactions SET category=:category WHERE type=:type AND id IN (:ids)")
    suspend fun categorize(ids: List<String>, type: TransactionType, category: String): Int

    @Insert
    suspend fun insert(t: Transaction)

    @Update
    suspend fun update(t: Transaction)

    @Query("SELECT * FROM transactions WHERE id=:id")
    suspend fun byId(id: String): Transaction?

    @Query("SELECT * FROM transactions WHERE refundOf IS NOT NULL OR id IN (SELECT refundOf FROM transactions WHERE refundOf IS NOT NULL)")
    suspend fun linkedRows(): List<Transaction>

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
