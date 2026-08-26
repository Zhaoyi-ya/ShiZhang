package com.zhaoyi.maji.island

import android.content.Context
import com.zhaoyi.maji.Prefs

/**
 * 超级岛后端分发器：根据设置里的「岛样式」(island_mode) 在两种实现间切换。
 *  - [MODE_XIAOMI] : 小米超级岛（私有 miui.focus.param，HyperOS 专属浮岛）
 *  - [MODE_LIVE]   : Android 16 通用实时更新（AOSP 推广常驻通知）
 *
 * 对外 API 与 [IslandNotifier] 对齐，调用方只需把 `IslandNotifier` 换成 `IslandController`。
 * 进度通知（截图中/识别中）与记账结果通知在两种后端下行为一致。
 */
object IslandController {

    const val MODE_XIAOMI = "xiaomi"
    const val MODE_LIVE = "live_update"
    private const val KEY = "island_mode"

    fun mode(context: Context): String {
        return Prefs.get(context, Prefs.Category.GENERAL).getString(KEY, MODE_XIAOMI) ?: MODE_XIAOMI
    }

    fun isLive(context: Context) = mode(context) == MODE_LIVE

    fun showProgress(context: Context, text: String) {
        if (isLive(context)) LiveUpdateNotifier.showProgress(context, text)
        else IslandNotifier.showProgress(context, text)
    }

    fun dismissProgress(context: Context) {
        IslandNotifier.dismissProgress(context)
        LiveUpdateNotifier.dismissProgress(context)
    }

    // 记账成功 → 上岛：两种后端都复用各自的岛位 slot 展示结果
    fun notifyLedger(context: Context, title: String, body: String, txnId: String? = null) {
        if (isLive(context)) LiveUpdateNotifier.notifyLedger(context, title, body, txnId)
        else IslandNotifier.notifyLedger(context, title, body, txnId)
    }

    fun notifyEmptyResult(context: Context) {
        IslandNotifier.notifyEmptyResult(context)
    }

    fun ensureChannel(context: Context) {
        IslandNotifier.ensureChannel(context)
    }
}
