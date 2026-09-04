package com.zhaoyi.maji.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zhaoyi.maji.data.AppDatabase
import com.zhaoyi.maji.data.Transaction
import com.zhaoyi.maji.widget.MiniWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow
import java.nio.charset.StandardCharsets

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val tDao = AppDatabase.getInstance(application).transactionDao()

    // ---- 记账 ----
    val transactions: StateFlow<List<Transaction>> = tDao.getAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun addTransaction(t: Transaction) {
        viewModelScope.launch(Dispatchers.IO) { tDao.insert(t); refreshWidget() }
    }

    fun deleteTransaction(t: Transaction) {
        viewModelScope.launch(Dispatchers.IO) { tDao.delete(t); refreshWidget() }
    }

    fun updateTransaction(t: Transaction) {
        viewModelScope.launch(Dispatchers.IO) { tDao.update(t); refreshWidget() }
    }

    /** 记账变更后通知桌面小组件刷新（跨进程显式广播落到 :widgetProvider 进程） */
    private fun refreshWidget() {
        val app = getApplication<Application>()
        app.sendBroadcast(
            Intent(app, MiniWidgetProvider::class.java).setAction(MiniWidgetProvider.ACTION_REFRESH)
        )
    }

    // ---- 多选删除 ----
    //
    // 注意：这里绝不能构造「只填了 id 的空壳对象」再交给 Room 的 @Update/@Delete。
    // @Update 是按主键整行覆盖，空壳会把金额 / 分类 / 日期全部清成空值，
    // 直接毁掉这条记录。一律按 id 删除。

    fun deleteTransactions(ids: List<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) { tDao.deleteByIds(ids); refreshWidget() }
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

    // ---- 导出 / 加密备份 ----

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

    /** 导出全部账单为密码加密 .zyk 到用户选择的 URI（SAF）。 */
    fun exportEncryptedZip(context: Context, uri: Uri, password: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val all = tDao.getAllList()
            val data = com.zhaoyi.maji.bill.BillBackup.encryptZyk(all, password)
            context.contentResolver.openOutputStream(uri)?.use { os -> os.write(data) }
        }
    }

    /** 从加密 .zyk 解密并导入账单（复用通用CSV解析 + 去重）。密码错误会反馈 error。 */
    fun importEncryptedZip(context: Context, uri: Uri, password: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@launch
            val csv = try {
                com.zhaoyi.maji.bill.BillBackup.decryptZyk(bytes, password)
            } catch (e: Exception) {
                _importResult.value = BillImportResult(0, 0, "密码错误或文件损坏，无法解密")
                return@launch
            }
            val bill = com.zhaoyi.maji.bill.BillImporters.parseCsvText(csv)
            val existing = tDao.getAllList()
            val toInsert = com.zhaoyi.maji.bill.BillImporters.toTransactions(bill, existing)
            toInsert.forEach { tDao.insert(it) }
            val duplicates = bill.transactions.size - toInsert.size
            _importResult.value = BillImportResult(toInsert.size, bill.skipped + duplicates)
        }
    }

    fun clearImportResult() { _importResult.value = null }

    data class BillImportResult(val inserted: Int, val skipped: Int, val error: String? = null)
}
