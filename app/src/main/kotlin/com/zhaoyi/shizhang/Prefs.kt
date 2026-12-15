package com.zhaoyi.shizhang

import android.content.Context


/**
 * 应用内 SharedPreferences 的统一入口。
 *
 * 每个 [Category] 对应一个独立文件，`clear()` 只会清掉一个关注点，互不影响；
 * 文件在首次访问时惰性创建。
 *
 */
object Prefs {
    private const val FILE_GENERAL = "general"

    enum class Category(val file: String) {
        GENERAL(FILE_GENERAL),
    }

    fun get(context: Context, category: Category): SecurePrefs =
        SecurePrefs.open(context, category.file)
}
