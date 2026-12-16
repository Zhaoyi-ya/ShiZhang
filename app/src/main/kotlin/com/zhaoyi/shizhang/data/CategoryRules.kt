package com.zhaoyi.shizhang.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal data class CategoryRule(val keyword: String, val type: TransactionType, val category: String, val enabled: Boolean = true)

internal fun List<CategoryRule>.categoryFor(type: TransactionType, fields: List<String>, allowed: List<String>): String? =
    asSequence().filter { rule ->
        rule.enabled && rule.type == type && rule.keyword.isNotBlank() && rule.category in allowed &&
            fields.any { field -> field.contains(rule.keyword, ignoreCase = true) }
    }.maxByOrNull { it.keyword.length }?.category

internal object CategoryRules {
    private val current = MutableStateFlow<List<CategoryRule>>(emptyList())
    val rules = current.asStateFlow()
    private lateinit var prefs: android.content.SharedPreferences

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("category_rules", Context.MODE_PRIVATE)
        val data = runCatching { JSONArray(prefs.getString("rules", "[]")) }.getOrNull() ?: return
        current.value = (0 until data.length()).mapNotNull { i ->
            runCatching {
                val rule = data.getJSONObject(i)
                CategoryRule(rule.getString("keyword"), TransactionType.valueOf(rule.getString("type")),
                    rule.getString("category"), rule.getBoolean("enabled"))
            }.getOrNull()
        }
    }

    fun save(rows: List<CategoryRule>) {
        val data = JSONArray()
        rows.forEach { rule ->
            data.put(JSONObject().put("keyword", rule.keyword).put("type", rule.type.name)
                .put("category", rule.category).put("enabled", rule.enabled))
        }
        prefs.edit().putString("rules", data.toString()).apply()
        current.value = rows
    }
}
