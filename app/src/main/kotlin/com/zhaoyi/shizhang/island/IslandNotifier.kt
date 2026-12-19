package com.zhaoyi.shizhang.island

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.zhaoyi.shizhang.MainActivity
import com.zhaoyi.shizhang.R
import org.json.JSONObject

/**
 * 超级岛后端（小米 HyperOS）：承载进度通知（截图中 / 识别中）与记账结果上岛。
 *
 * 岛渲染结构严格沿用仓库初始提交中已验证可上岛、且左右不空的结构：
 *  - [bigIslandArea] 同时包含 [imageTextInfoLeft]（左：应用图标）与顶层 [textInfo]
 *    （右：文本，作为 imageTextInfoLeft 的兄弟节点，而非塞进其内部——塞进去会导致
 *    图标+文字全堆在左块、右边空一大块）；
 *  - [smallIslandArea] 使用 [imageTextInfoRight]（type=6）承载紧凑态；
 *  - 右栏组件必须用 type=6（普通图文组件1 用 type=1 在右栏不渲染）。
 *
 * 外层契约：
 *  - `miui.focus.param` → `param_v2.protocol`（3，匹配本机焦点协议）、`business`（业务标识）。
 */
object IslandNotifier {

    private const val CHANNEL_ID = "shizhang_island"
    private const val PHOTO_ID = 16221
    const val OPEN_PHOTO = "com.zhaoyi.shizhang.OPEN_PHOTO"

    fun clearPhoto(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(PHOTO_ID)
    }

    /** Independent from screenshot progress, which ScreenCaptureService clears on exit. */
    fun photoStatus(context: Context, resultCount: Int? = null): Boolean = runCatching {
        ensureChannel(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled() ||
            manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE
        ) return false
        val running = resultCount == null
        val title = when (resultCount) {
            null -> "识别中"
            0 -> "图片识别失败"
            else -> "待核对 $resultCount 笔"
        }
        val intent = Intent(context, MainActivity::class.java).setAction(OPEN_PHOTO)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val tap = PendingIntent.getActivity(context, PHOTO_ID, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher).setContentTitle(title)
            .setContentText(if (running) "正在识别相册账单，点按查看进度" else "点按返回拾账查看结果")
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(tap).setOnlyAlertOnce(true).setShowWhen(false)
            .setOngoing(running).setAutoCancel(!running).setTimeoutAfter(if (running) 120_000L else 600_000L)
        if (running) builder.setProgress(0, 0, true).setCategory(Notification.CATEGORY_PROGRESS)
        when (IslandController.mode(context)) {
            IslandController.MODE_XIAOMI -> {
                val label = when (resultCount) {
                    null -> "查看进度"
                    0 -> "查看原因"
                    else -> "核对账单"
                }
                val detail = when (resultCount) {
                    null -> "正在识别相册账单"
                    0 -> "返回拾账查看详情"
                    else -> "确认后才会保存到账本"
                }
                val focus = buildProgressFocusParam(title, detail, label)
                builder.setOngoing(true)
                    .addExtras(buildExtras(focus, context, tap, ACTION_PHOTO, label))
                    .addAction(R.mipmap.ic_launcher, label, tap)
            }
            IslandController.MODE_LIVE -> if (running) builder.setRequestPromotedOngoing(true)
        }
        manager.notify(PHOTO_ID, builder.build())
        true
    }.getOrDefault(false)

    private const val ID_BASE = 7100
    /** 岛展开态「编辑」按钮的 Action key，与 JSON 里 hintInfo.actionInfo.action 对应 */
    private const val ACTION_PHOTO = "miui.focus.action_shizhang_photo"
    private const val ACTION_EDIT = "miui.focus.action_shizhang_edit"

    // ── 对外 API ──

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "识别与记账提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "截图识别进度与记账结果通知"
                    setShowBadge(false)
                }
            )
        }
    }

    // ══════════════════════════════════════════════════════════
    //  岛 JSON 构造
    // ══════════════════════════════════════════════════════════

    /**
     * 构造记账结果的完整 `miui.focus.param`。
     *
     * 岛内展示效果（与进度岛同一套已验证结构，左右分栏）：
     *   大岛：左 [图标 + 已记X笔]    右 **¥6.0** / 其他
     *   小岛：右 [图标] **¥6.0** / 其他
     */
    private fun buildLedgerFocusParam(
        amount: String,       // e.g. "¥6.0"（大字 / 关键信息）
        category: String,     // e.g. "其他"（后置小字）
        description: String,  // e.g. "已记一笔"（前置小字）
    ): String {
        val appIcon = "miui.focus.pic_icon_main"
        val param = JSONObject().put("param_v2", JSONObject().apply {
            put("protocol", 3)
            put("business", "shizhang_ledger")
            put("ticker", "$description $amount")
            put("tickerPic", "miui.focus.pic_app")
            // 展开态内容（官方文档「通知内容数据」）：同时用于焦点通知卡片与岛展开态。
            // 缺这一段时岛只有摘要态，点开是空的，无法放「编辑」按钮。
            put("baseInfo", JSONObject().apply {
                put("title", description)          // 主文本：已记一笔
                put("content", "$category $amount") // 次要文本：分类 ¥金额
                put("colorTitle", "#FF6B00")       // 高亮色（拾账主题橙）
                put("type", 2)
            })
            put("hintInfo", JSONObject().apply {
                put("type", 1)
                put("title", "点击编辑")
                put("actionInfo", JSONObject().apply {
                    put("action", ACTION_EDIT)     // 对应 miui.focus.actions 里的 key
                })
            })
            put("param_island", JSONObject().apply {
                put("islandProperty", 1)

                // ── 大岛：左 [图标 + 已记X笔] + 右 [金额 / 分类] ──
                put("bigIslandArea", JSONObject().apply {
                    // 左：应用图标 + "已记X笔"（图文组件1，文本内嵌在组件左侧）
                    put("imageTextInfoLeft", JSONObject().apply {
                        put("type", 1)
                        put("picInfo", JSONObject().apply {
                            put("type", 1)
                            put("pic", appIcon)
                        })
                        put("textInfo", JSONObject().apply {
                            put("title", description)     // 左栏文字："已记一笔" / "已记X笔"
                            put("showHighlightColor", false)
                            put("narrowFont", false)
                        })
                    })
                    // 右：文本（与 imageTextInfoLeft 平级，渲染到图标右侧填满分栏）
                    put("textInfo", JSONObject().apply {
                        put("title", amount)             // 大字（关键信息）："¥6.0"
                        put("content", category)         // 后置小字："其他"
                        put("showHighlightColor", false)
                        put("narrowFont", false)
                    })
                })

                // ── 小岛：右栏图文组件（type=6）──
                put("smallIslandArea", JSONObject().apply {
                    put("imageTextInfoRight", JSONObject().apply {
                        put("type", 6)
                        put("textInfo", JSONObject().apply {
                            put("title", amount)         // 大字："¥6.0"
                            put("content", category)     // 小字："其他"
                            put("showHighlightColor", false)
                        })
                        put("picInfo", JSONObject().apply {
                            put("type", 4)
                            put("pic", appIcon)
                        })
                    })
                })
            })
        }).toString()
        return param
    }

    /**
     * 构造进度通知的完整 `miui.focus.param`（沿用仓库初始提交结构，左右不空）。
     *
     * 岛内展示：左 [图标] 右 [text]。
     */
    private fun buildProgressFocusParam(text: String, detail: String? = null, label: String? = null): String {
        val appIcon = "miui.focus.pic_icon_main"
        val param = JSONObject().put("param_v2", JSONObject().apply {
            put("protocol", 3)
            put("ticker", text)
            if (detail != null && label != null) {
                put("business", "shizhang_photo")
                put("baseInfo", JSONObject().put("type", 2).put("title", text).put("content", detail))
                put("hintInfo", JSONObject().put("type", 1).put("title", label)
                    .put("actionInfo", JSONObject().put("action", ACTION_PHOTO)))
            }
            put("tickerPic", "miui.focus.pic_app")
            put("param_island", JSONObject().apply {
                put("islandProperty", 1)
                put("bigIslandArea", JSONObject().apply {
                    // 左：应用图标
                    put("imageTextInfoLeft", JSONObject().apply {
                        put("type", 1)
                        put("picInfo", JSONObject().apply {
                            put("type", 1)
                            put("pic", appIcon)
                        })
                    })
                    // 右：文本（兄弟节点）
                    put("textInfo", JSONObject().apply {
                        put("title", text)
                        put("showHighlightColor", false)
                    })
                })
                // 小岛：右栏图文组件（type=6）
                put("smallIslandArea", JSONObject().apply {
                    put("imageTextInfoRight", JSONObject().apply {
                        put("type", 6)
                        put("textInfo", JSONObject().apply {
                            put("title", text)
                            put("showHighlightColor", false)
                        })
                        put("picInfo", JSONObject().apply {
                            put("type", 4)
                            put("pic", appIcon)
                        })
                    })
                })
            })
        }).toString()
        return param
    }

    // ══════════════════════════════════════════════════════════
    //  通用 extras
    // ══════════════════════════════════════════════════════════

    private fun buildExtras(
        paramJson: String,
        context: Context,
        editIntent: PendingIntent? = null,
        actionKey: String = ACTION_EDIT,
        actionLabel: String = "编辑账单",
    ): android.os.Bundle {
        val appIcon = android.graphics.drawable.Icon.createWithResource(context, R.mipmap.ic_launcher)
        val pics = android.os.Bundle().apply {
            putParcelable("miui.focus.pic_icon_main", appIcon)
            putParcelable("miui.focus.pic_app", appIcon)
        }
        return android.os.Bundle().apply {
            putString("miui.focus.param", paramJson)
            putBundle("miui.focus.pics", pics)
            // 展开态「编辑」按钮：官方文档 miui.focus.actions，key 必须与 JSON 里
            // hintInfo.actionInfo.action 一致。用 Notification.Action + getActivity 一步进编辑页。
            if (editIntent != null) {
                val editAction = Notification.Action.Builder(
                    appIcon, actionLabel, editIntent,
                ).build()
                putBundle("miui.focus.actions", android.os.Bundle().apply {
                    putParcelable(actionKey, editAction)
                })
            }
        }
    }

    // ══════════════════════════════════════════════════════════
    //  公开方法
    // ══════════════════════════════════════════════════════════

    /** 进度通知：截图中 / 识别中 —— 结构沿用初始提交，左右分栏不空。 */
    fun showProgress(context: Context, text: String) {
        ensureChannel(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        val n = Notification.Builder(context, CHANNEL_ID)
            .setContentTitle(text).setContentText("正在处理截图")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true).setShowWhen(false)
            .addExtras(buildExtras(buildProgressFocusParam(text), context))
            .build()
        nm.notify(PROGRESS_ID, n)
        progressCtx = context.applicationContext
        progressHandler.removeCallbacks(progressAutoDismiss)
        progressHandler.postDelayed(progressAutoDismiss, PROGRESS_TIMEOUT_MS)
    }

    fun dismissProgress(context: Context) {
        progressHandler.removeCallbacks(progressAutoDismiss)
        progressCtx = null
        context.getSystemService(NotificationManager::class.java).cancel(PROGRESS_ID)
    }

    /**
     * 记账成功 → 上岛：
     * 使用独立通知位 [LEDGER_ID]，作为全新岛条目展示；
     * 点击打开对应账单编辑面板；[LEDGER_TIMEOUT_MS] 后自动收起。
     *
     * 岛结构与进度岛同一套已验证渲染方案（左图标 + 右文本，拆成两部分）。
     *
     * @param title  人类可读标题（如 "已记一笔"），映射为左侧 imageTextInfoLeft.textInfo.title
     * @param body   "分类 ¥金额" 格式，内部解析为右侧 textInfo.title(金额) + textInfo.content(分类)
     * @param txnId  可选，点击时传入编辑面板的事务 ID
     */
    fun notifyLedger(context: Context, title: String, body: String, txnId: String? = null) {
        ensureChannel(context)
        val nm = context.getSystemService(NotificationManager::class.java)

        // 清掉进度残留
        progressHandler.removeCallbacks(progressAutoDismiss)
        progressCtx = null
        nm.cancel(PROGRESS_ID)

        // 解析 body "分类 ¥金额" → 分类 + 金额
        val parts = body.split(" ", limit = 2)
        val category = parts.getOrNull(0) ?: ""
        val amount = parts.getOrNull(1) ?: body

        val contentIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                if (txnId != null) putExtra(MainActivity.EXTRA_EDIT_TXN_ID, txnId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(context, CHANNEL_ID)
            .setContentTitle(title).setContentText(body)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true).setShowWhen(false)
            .setContentIntent(contentIntent)
            .addExtras(buildExtras(buildLedgerFocusParam(amount, category, title), context, contentIntent))
            .build()
        nm.notify(LEDGER_ID, n)

        // 自动收起
        ledgerCtx = context.applicationContext
        ledgerHandler.removeCallbacks(ledgerAutoDismiss)
        ledgerHandler.postDelayed(ledgerAutoDismiss, LEDGER_TIMEOUT_MS)
    }

    /** 识别到空内容时，发一条普通通知提醒。 */
    fun notifyEmptyResult(context: Context) {
        ensureChannel(context)
        val n = Notification.Builder(context, CHANNEL_ID)
            .setContentTitle("未识别到有效内容")
            .setContentText("截图中未检测到账单")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(EMPTY_ID, n)
    }

    /**
     * 模型正常返回了内容，但不是账单（服务端公告、功能限制、拒答等）：
     * 发一条普通通知把模型原文直接展示出来，点击回到拾账。
     */
    fun notifyModelNotice(context: Context, text: String) {
        ensureChannel(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        val content = text.trim().ifEmpty { "模型未返回账单内容" }
        val tap = PendingIntent.getActivity(
            context,
            NOTICE_ID,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("模型返回了提示")
            .setContentText(content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content))
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(tap)
            .build()
        manager.notify(NOTICE_ID, n)
    }

    // ══════════════════════════════════════════════════════════
    //  通知 ID & 自动收起
    // ══════════════════════════════════════════════════════════

    private const val PROGRESS_ID = ID_BASE + 9000
    private const val LEDGER_ID  = ID_BASE + 9001
    private const val EMPTY_ID   = ID_BASE + 9002
    private const val NOTICE_ID  = ID_BASE + 9008

    private const val PROGRESS_TIMEOUT_MS = 120_000L
    private val progressHandler = Handler(Looper.getMainLooper())
    private var progressCtx: Context? = null
    private val progressAutoDismiss = Runnable {
        progressCtx?.let { ctx ->
            runCatching { ctx.getSystemService(NotificationManager::class.java).cancel(PROGRESS_ID) }
        }
    }

    private const val LEDGER_TIMEOUT_MS = 6_000L
    private val ledgerHandler = Handler(Looper.getMainLooper())
    private var ledgerCtx: Context? = null
    private val ledgerAutoDismiss = Runnable {
        ledgerCtx?.let { ctx ->
            runCatching { ctx.getSystemService(NotificationManager::class.java).cancel(LEDGER_ID) }
        }
    }
}
