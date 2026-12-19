package com.zhaoyi.shizhang.island

import android.content.Context
import com.zhaoyi.shizhang.Prefs

/**
 * 通知后端分发器：根据设置里的「岛样式」(island_mode) 在三种实现间切换。
 *  - [MODE_XIAOMI] : 小米超级岛（私有 miui.focus.param，HyperOS 专属浮岛）
 *  - [MODE_LIVE]   : 通知样式（Android 16 推广常驻通知 / Live Update）
 *  - [MODE_NORMAL] : 普通通知（不上岛、不推广，标准 Android 通知）
 *
 * 对外 API 与 [IslandNotifier] 对齐，调用方只需把 `IslandNotifier` 换成 `IslandController`。
 * 进度通知（截图中/识别中）与记账结果通知在三种后端下行为一致。
 */
object IslandController {

    const val MODE_XIAOMI = "xiaomi"
    const val MODE_LIVE = "live_update"
    const val MODE_NORMAL = "normal"
    private const val KEY = "island_mode"

    fun mode(context: Context): String {
        return Prefs.get(context, Prefs.Category.GENERAL).getString(KEY, MODE_XIAOMI) ?: MODE_XIAOMI
    }

    fun showProgress(context: Context, text: String) {
        when (mode(context)) {
            MODE_LIVE -> LiveUpdateNotifier.showProgress(context, text)
            MODE_NORMAL -> NormalNotifier.showProgress(context, text)
            else -> IslandNotifier.showProgress(context, text)
        }
    }

    fun dismissProgress(context: Context) {
        IslandNotifier.dismissProgress(context)
        LiveUpdateNotifier.dismissProgress(context)
        NormalNotifier.dismissProgress(context)
    }

    // 记账成功 → 上岛：两种后端都复用各自的岛位 slot 展示结果
    fun notifyLedger(context: Context, title: String, body: String, txnId: String? = null) {
        when (mode(context)) {
            MODE_LIVE -> LiveUpdateNotifier.notifyLedger(context, title, body, txnId)
            MODE_NORMAL -> NormalNotifier.notifyLedger(context, title, body, txnId)
            else -> IslandNotifier.notifyLedger(context, title, body, txnId)
        }
    }

    fun notifyEmptyResult(context: Context) {
        when (mode(context)) {
            MODE_NORMAL -> NormalNotifier.notifyEmptyResult(context)
            else -> IslandNotifier.notifyEmptyResult(context)
        }
    }

    /** 模型返回非账单内容（如服务端公告）时，原文以普通通知展示；三种通知样式共用同一实现。 */
    fun notifyModelNotice(context: Context, text: String) {
        IslandNotifier.notifyModelNotice(context, text)
    }
}
