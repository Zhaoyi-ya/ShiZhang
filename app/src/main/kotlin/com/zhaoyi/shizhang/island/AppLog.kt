package com.zhaoyi.shizhang.island

import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 轻量日志门面：统一加时间戳与 tag 后转发到 logcat。
 * （原先还有一份 200 条的内存环形缓冲与落盘能力，两者都无读取方，已移除。）
 *
 * 时间格式化用 [DateTimeFormatter]（不可变、线程安全）而非 SimpleDateFormat：
 * AppLog 会被主线程、IO 线程、前台服务线程同时调用，SimpleDateFormat 作为单例字段
 * 并发 format 会串数据甚至抛 ArrayIndexOutOfBounds。
 */
object AppLog {
    private val fmt = DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.getDefault())

    fun i(tag: String, msg: String) = append("[$tag] $msg")
    fun e(tag: String, msg: String, tr: Throwable? = null) {
        val suffix = tr?.let { " | ${it.javaClass.simpleName}: ${it.message}" } ?: ""
        append("[$tag] ❌ $msg$suffix")
    }

    private fun append(s: String) {
        android.util.Log.i("AppLog", "${LocalTime.now().format(fmt)} $s")
    }
}
