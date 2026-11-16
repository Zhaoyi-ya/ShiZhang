package com.zhaoyi.maji.island

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 轻量日志门面：统一加时间戳与 tag 后转发到 logcat。
 * （原先还有一份 200 条的内存环形缓冲与落盘能力，两者都无读取方，已移除。）
 */
object AppLog {
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())

    fun i(tag: String, msg: String) = append("[$tag] $msg")
    fun e(tag: String, msg: String, tr: Throwable? = null) {
        val suffix = tr?.let { " | ${it.javaClass.simpleName}: ${it.message}" } ?: ""
        append("[$tag] ❌ $msg$suffix")
    }

    private fun append(s: String) {
        android.util.Log.i("AppLog", "${fmt.format(Date())} $s")
    }
}
