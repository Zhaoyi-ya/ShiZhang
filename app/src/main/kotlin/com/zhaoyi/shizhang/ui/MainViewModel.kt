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
import com.zhaoyi.shizhang.data.accountingRows
import com.zhaoyi.shizhang.data.checkRefunds
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow

internal data class LedgerSnapshot(
    val rows: List<Transaction> = emptyList(),
    val statistics: List<Transaction> = emptyList(),
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AppDatabase.getInstance(application)
    private val tDao = database.transactionDao()

    // 原始流水和退款冲减后的统计值始终属于同一次查询，所有页面共享计算结果。
    internal val ledger = tDao.getAll()
        .map { rows -> LedgerSnapshot(rows, rows.accountingRows()) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000, 0), LedgerSnapshot())

    suspend fun transactionById(id: String): Transaction? = tDao.byId(id)

    suspend fun associateRefund(refund: Transaction, expense: Transaction?) {
        database.withTransaction {
            require(tDao.byId(refund.id) == refund) { "退款已变化，请重新选择" }
            if (expense != null) require(tDao.byId(expense.id) == expense) { "原支出已变化，请重新选择" }
            tDao.update(refund.copy(refundOf = expense?.id))
            tDao.linkedRows().checkRefunds()
        }
    }

    private val pendingWrites = java.util.concurrent.atomic.AtomicInteger()
    internal val hasPendingWrites get() = pendingWrites.get() != 0

    private fun launchWrite(block: suspend () -> Unit) {
        pendingWrites.incrementAndGet()
        viewModelScope.launch(Dispatchers.IO) {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val message = (e as? IllegalArgumentException)?.message ?: "写入账单失败，请重试"
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(getApplication<Application>(), message, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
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
        database.withTransaction {
            require(tDao.linkedRows().none { it.id == t.id }) { "已关联退款，请到记账页编辑原始流水" }
            tDao.update(t)
        }
    }

    /** 等待真正落库完成的删除。供「问问」的 delete_txn 工具使用，理由同 [insertNow]。 */
    suspend fun deleteNow(id: String) {
        database.withTransaction {
            tDao.deleteByIds(listOf(id))
            tDao.linkedRows().checkRefunds()
        }
    }

    fun updateTransaction(t: Transaction) {
        launchWrite {
            database.withTransaction {
                val current = requireNotNull(tDao.byId(t.id)) { "账单已删除" }
                require(current.refundOf == t.refundOf) { "关联已变化，请重新打开账单" }
                tDao.update(t)
                tDao.linkedRows().checkRefunds()
            }
        }
    }

    suspend fun categorize(rows: List<Transaction>, choices: Map<com.zhaoyi.shizhang.data.TransactionType, String>) {
        database.withTransaction {
            for ((type, group) in rows.groupBy { it.type }) {
                val category = choices.getValue(type)
                require(category in com.zhaoyi.shizhang.data.categoriesFor(type))
                for (ids in group.map { it.id }.chunked(500)) {
                    check(tDao.categorize(ids, type, category) == ids.size)
                }
            }
        }
    }

    fun deleteTransactions(ids: List<String>) {
        if (ids.isEmpty()) return
        launchWrite {
            database.withTransaction {
                ids.chunked(500).forEach { tDao.deleteByIds(it) }
                tDao.linkedRows().checkRefunds()
            }
        }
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
