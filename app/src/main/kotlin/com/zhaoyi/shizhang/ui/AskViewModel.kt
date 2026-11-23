package com.zhaoyi.shizhang.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zhaoyi.shizhang.data.LedgerActions
import com.zhaoyi.shizhang.data.Transaction
import com.zhaoyi.shizhang.island.AskClient
import com.zhaoyi.shizhang.island.AskTurn
import com.zhaoyi.shizhang.island.stripAnswerLabels
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 「问问」的会话状态。
 *
 * 放在 ViewModel 而不是 composable 的 `remember` 里：首页是 HorizontalPager，
 * 滑到别的 tab 时本页会被移出组合，`remember` 的对话会整段丢；ViewModel 归 Activity 所有，
 * 切 tab、转屏都还在（进程被杀才清空）。
 */
class AskViewModel(application: Application) : AndroidViewModel(application) {

    data class Turn(
        val question: String,
        val answer: String = "",
        /** 本轮是否还在等模型（含工具调用阶段），用于显示进度状态 */
        val pending: Boolean = false,
        /** 当前阶段的一行说明：正在理解问题 / 正在查询账本 · 拆分构成（2026-11）… */
        val status: String? = null,
        val error: String? = null,
    )

    private val _turns = MutableStateFlow<List<Turn>>(emptyList())
    val turns: StateFlow<List<Turn>> = _turns.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    /**
     * 已完成的轮次（问句 + 最终答复），作为追问上下文交给模型。
     * 失败 / 空答复的轮次不参与，免得把错误文案喂回去。
     */
    private fun historyOf(list: List<Turn>): List<AskTurn> =
        list.filter { !it.pending && it.error == null && it.answer.isNotBlank() }
            .map { AskTurn(it.question, it.answer) }

    fun send(
        question: String,
        transactions: List<Transaction>,
        actions: LedgerActions?,
    ) {
        val q = question.trim()
        if (q.isBlank() || _loading.value) return
        // 快照历史，避免本轮增量写回 turns 时把上下文带脏
        val history = historyOf(_turns.value)

        _turns.update { it + Turn(question = q, pending = true, status = "正在理解问题…") }
        _loading.value = true

        viewModelScope.launch {
            val buffer = StringBuilder()
            try {
                val result = AskClient.ask(
                    context = getApplication<Application>(),
                    question = q,
                    transactions = transactions,
                    actions = actions,
                    history = history,
                    onDelta = { chunk ->
                        // 回调来自 Rust/IO 线程：StateFlow.update 是线程安全的，UI 在主线程收集
                        buffer.append(chunk)
                        // 边流边剥「结论：」这类前缀，避免先闪一下标签再被最终结果替换
                        val snapshot = stripAnswerLabels(buffer.toString())
                        _turns.update { list ->
                            list.mapIndexed { i, t ->
                                // 正文一开始，进度行就让位给内容
                                if (i == list.lastIndex) t.copy(answer = snapshot, status = null) else t
                            }
                        }
                    },
                    onProgress = { text ->
                        _turns.update { list ->
                            list.mapIndexed { i, t ->
                                // 已经有正文时不再覆盖状态，避免进度行把答案顶掉
                                if (i == list.lastIndex && t.answer.isBlank()) t.copy(status = text) else t
                            }
                        }
                    },
                )
                _turns.update { list ->
                    list.mapIndexed { i, t ->
                        if (i == list.lastIndex) t.copy(answer = result.answer, pending = false, status = null) else t
                    }
                }
            } catch (e: Exception) {
                val msg = friendlyError(e.message)
                _turns.update { list ->
                    list.mapIndexed { i, t ->
                        if (i == list.lastIndex) t.copy(pending = false, status = null, error = msg) else t
                    }
                }
            } finally {
                _loading.value = false
            }
        }
    }

    fun clear() {
        if (_loading.value) return
        _turns.value = emptyList()
    }
}

/**
 * 把后端抛出的原始异常整理成用户能看懂的一句话。
 * 完整堆栈 / 响应体已经写进 AppLog，界面上不需要暴露。
 */
internal fun friendlyError(raw: String?): String {
    val m = raw.orEmpty()
    return when {
        m.contains("未登录") || m.contains("登录已过期") -> "还没有登录小米 MiMo，请先到设置页登录。"
        m.contains("未配置 API") || m.contains("未配置模型") -> "OpenAI 兼容后端还没配置完整，请到设置页填写。"
        m.contains("HTTP 401") -> "登录状态已失效，请到设置页重新登录 MiMo。"
        m.contains("HTTP 400") -> "模型接口拒绝了这次请求，稍后重试或换个问法。"
        m.contains("timeout", true) || m.contains("超时") -> "网络超时了，检查一下网络再试。"
        m.contains("HTTP 5") -> "模型服务暂时不可用，稍后再试。"
        m.isBlank() -> "查询失败，请稍后再试。"
        else -> m.take(160)
    }
}
