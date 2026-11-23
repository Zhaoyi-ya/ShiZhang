package com.zhaoyi.shizhang

import android.content.Context
import android.content.SharedPreferences

/**
 * 应用内 SharedPreferences 的统一入口。
 *
 * 每个 [Category] 对应一个独立文件，`clear()` 只会清掉一个关注点，互不影响；
 * 文件在首次访问时惰性创建。
 *
 * 注意：大模型接口配置沿用历史文件 `recognition`（见 RecognitionPipeline / SettingsPage，
 * 那边直接 getSharedPreferences），登录态在 `miclaw_session`，都不走这里。
 */
object Prefs {
    private const val FILE_GENERAL = "general"
    private const val FILE_NOTIFY = "notify"

    enum class Category(val file: String) {
        GENERAL(FILE_GENERAL),
        NOTIFY(FILE_NOTIFY),
    }

    fun get(context: Context, category: Category): SharedPreferences =
        context.getSharedPreferences(category.file, Context.MODE_PRIVATE)
}
