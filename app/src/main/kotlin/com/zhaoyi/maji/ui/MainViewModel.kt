package com.zhaoyi.maji.ui

import android.content.Context
import android.net.Uri
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zhaoyi.maji.data.Account
import com.zhaoyi.maji.data.AppDatabase
import com.zhaoyi.maji.data.Transaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow
import java.nio.charset.StandardCharsets

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val tDao = AppDatabase.getInstance(application).transactionDao()
    private val aDao = AppDatabase.getInstance(application).accountDao()

    // ---- 记账 ----
    val transactions: StateFlow<List<Transaction>> = tDao.getAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 可选账户（归档的不出现）。记账面板与后续统计维度都用它。 */
    val accounts: StateFlow<List<Account>> = aDao.getAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 含已归档账户，仅用于把流水的归属认全（账户页的"无账户"汇总要用）。 */
    val allAccounts: StateFlow<List<Account>> = aDao.getAllIncludingArchived()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    suspend fun saveAccount(account: Account) {
        withContext(Dispatchers.IO) { aDao.upsert(account) }
    }

    /**
     * 删除账户：有流水就归档（历史与统计仍保留），没流水才真删。
     * 直接删会让已有流水的 accountId 指向不存在的账户，统计时变成"未知账户"。
     */
    suspend fun removeAccount(account: Account) = removeAccounts(listOf(account))

    /** 批量删除：有流水的一律归档，没流水的才真删（避免流水指向不存在的账户）。 */
    suspend fun removeAccounts(list: List<Account>) {
        if (list.isEmpty()) return
        withContext(Dispatchers.IO) {
            list.forEach { a ->
                if (aDao.countTransactions(a.id) > 0) aDao.upsert(a.copy(archived = true))
                else aDao.deleteById(a.id)
            }
        }
    }

    fun addTransaction(t: Transaction) {
        viewModelScope.launch(Dispatchers.IO) { tDao.insert(t) }
    }

    /**
     * 等待真正落库完成的写入。供「问问」页的 add_txn 工具使用——
     * 工具必须拿到确定结果再回话，否则模型会先声称"已记好"，而数据还没进库。
     */
    suspend fun insertNow(t: Transaction) {
        withContext(Dispatchers.IO) {
            tDao.insert(t)
        }
    }

    /** 等待真正落库完成的修改。供「问问」的 update_txn 工具使用，理由同 [insertNow]。 */
    suspend fun updateNow(t: Transaction) {
        withContext(Dispatchers.IO) {
            tDao.update(t)
        }
    }

    /** 等待真正落库完成的删除。供「问问」的 delete_txn 工具使用，理由同 [insertNow]。 */
    suspend fun deleteNow(id: String) {
        withContext(Dispatchers.IO) {
            tDao.deleteByIds(listOf(id))
        }
    }

    fun updateTransaction(t: Transaction) {
        viewModelScope.launch(Dispatchers.IO) { tDao.update(t) }
    }


    // ---- 多选删除 ----
    //
    // 注意：这里绝不能构造「只填了 id 的空壳对象」再交给 Room 的 @Update/@Delete。
    // @Update 是按主键整行覆盖，空壳会把金额 / 分类 / 日期全部清成空值，
    // 直接毁掉这条记录。一律按 id 删除。

    fun deleteTransactions(ids: List<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) { tDao.deleteByIds(ids) }
    }

    // ---- 账单导入（支付宝 / 微信） ----

    /** 导入结果（插入数 + 跳过数），供 UI 弹 Toast 后清空 */
    private val _importResult = MutableStateFlow<BillImportResult?>(null)
    val importResult: StateFlow<BillImportResult?> = _importResult

    fun importBill(context: Context, uri: Uri, platform: com.zhaoyi.maji.bill.BillPlatform) {
        viewModelScope.launch(Dispatchers.IO) {
            val bill = com.zhaoyi.maji.bill.BillImporters.parse(context, uri, platform)
            val existing = tDao.getAllList()
            val toInsert = com.zhaoyi.maji.bill.BillImporters.toTransactions(bill, existing)
            toInsert.forEach { tDao.insert(it) }
            val duplicates = bill.transactions.size - toInsert.size
            _importResult.value = BillImportResult(toInsert.size, bill.skipped + duplicates)
        }
    }

    // ---- 导出 ----

    /** 导出全部账单为通用 CSV 到用户选择的 URI（SAF）。 */
    fun exportCsv(context: Context, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val all = tDao.getAllList()
            val csv = com.zhaoyi.maji.bill.BillBackup.buildCsv(all)
            context.contentResolver.openOutputStream(uri)?.use { os ->
                // UTF-8 BOM：让中文 Windows 版 Excel 自动以 UTF-8 打开，避免 GBK 乱码。
                os.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                os.write(csv.toByteArray(StandardCharsets.UTF_8))
            }
        }
    }

    fun clearImportResult() { _importResult.value = null }

    data class BillImportResult(val inserted: Int, val skipped: Int, val error: String? = null)
}
