package com.zhaoyi.shizhang.ui

import android.content.Context
import android.net.Uri
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.zhaoyi.shizhang.bill.BillBackup
import com.zhaoyi.shizhang.bill.BillImportException
import com.zhaoyi.shizhang.bill.BillImporters
import com.zhaoyi.shizhang.bill.BillPlatform
import com.zhaoyi.shizhang.data.AppDatabase
import com.zhaoyi.shizhang.data.Transaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AppDatabase.getInstance(application)
    private val tDao = database.transactionDao()

    // ---- 记账 ----
    val transactions: StateFlow<List<Transaction>> = tDao.getAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000, replayExpirationMillis = 0), emptyList())


    private val pendingWrites = java.util.concurrent.atomic.AtomicInteger()
    internal val hasPendingWrites get() = pendingWrites.get() != 0

    private fun launchWrite(block: suspend () -> Unit) {
        pendingWrites.incrementAndGet()
        viewModelScope.launch(Dispatchers.IO) { block() }
            .invokeOnCompletion { pendingWrites.decrementAndGet() }
    }

    fun addTransaction(t: Transaction) {
        launchWrite { tDao.insert(t) }
    }

    /**
     * 等待真正落库完成的写入。供「问问」页的 add_txn 工具使用——
     * 工具必须拿到确定结果再回话，否则模型会先声称"已记好"，而数据还没进库。
     */
    suspend fun insertNow(t: Transaction) {
        withContext(Dispatchers.IO) { tDao.insert(t) }
    }

    /** 等待真正落库完成的修改。供「问问」的 update_txn 工具使用，理由同 [insertNow]。 */
    suspend fun updateNow(t: Transaction) {
        withContext(Dispatchers.IO) { tDao.update(t) }
    }

    /** 等待真正落库完成的删除。供「问问」的 delete_txn 工具使用，理由同 [insertNow]。 */
    suspend fun deleteNow(id: String) {
        withContext(Dispatchers.IO) { tDao.deleteByIds(listOf(id)) }
    }

    fun updateTransaction(t: Transaction) {
        launchWrite { tDao.update(t) }
    }


    // ---- 多选删除 ----
    //
    // 注意：这里绝不能构造「只填了 id 的空壳对象」再交给 Room 的 @Update/@Delete。
    // @Update 是按主键整行覆盖，空壳会把金额 / 分类 / 日期全部清成空值，
    // 直接毁掉这条记录。一律按 id 删除。

    fun deleteTransactions(ids: List<String>) {
        if (ids.isEmpty()) return
        launchWrite { tDao.deleteByIds(ids) }
    }

    // ---- 账单导入（支付宝 / 微信） ----

    /** 导入结果（插入数 + 跳过数），供 UI 弹 Toast 后清空 */
    private val _importResult = MutableStateFlow<BillImportResult?>(null)
    val importResult: StateFlow<BillImportResult?> = _importResult

    fun importBill(context: Context, uri: Uri, platform: BillPlatform) {
        launchWrite {
            _importResult.value = try {
                val bill = BillImporters.parse(context, uri, platform)
                database.withTransaction {
                    val toInsert = BillImporters.toTransactions(bill, tDao.getAllList())
                    if (toInsert.isNotEmpty()) tDao.insertAll(toInsert)
                    val duplicates = bill.transactions.size - toInsert.size
                    BillImportResult(toInsert.size, bill.skipped + duplicates)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: BillImportException) {
                BillImportResult(0, 0, error = error.message)
            } catch (_: Exception) {
                BillImportResult(0, 0, error = "导入账单失败，请检查文件后重试")
            }
        }
    }

    // ---- 导出 ----

    private val _exportMessage = MutableStateFlow<String?>(null)
    val exportMessage: StateFlow<String?> = _exportMessage

    /** 导出全部账单为通用 CSV 到用户选择的 URI（SAF）。 */
    fun exportCsv(context: Context, uri: Uri) {
        launchWrite {
            _exportMessage.value = try {
                val transactions = tDao.getAllList()
                BillBackup.writeCsv(transactions) { context.contentResolver.openOutputStream(uri) }
                "已导出 ${transactions.size} 条账单"
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                "导出失败，请检查保存位置和剩余空间后重试"
            }
        }
    }

    fun clearExportMessage() { _exportMessage.value = null }

    fun clearImportResult() { _importResult.value = null }

    data class BillImportResult(val inserted: Int, val skipped: Int, val error: String? = null)
}
