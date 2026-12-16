package com.zhaoyi.shizhang

import android.app.ActivityManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import com.zhaoyi.shizhang.ui.MainScreen
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.lightColorScheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import androidx.compose.ui.graphics.Color

class MainActivity : ComponentActivity() {

    companion object {
        /** 点击「记一笔」通知后，进入软件并打开对应账单的编辑面板 */
        const val OPEN_BACKUP = "com.zhaoyi.shizhang.OPEN_BACKUP"
        const val EXTRA_EDIT_TXN_ID = "com.zhaoyi.shizhang.extra.EDIT_TXN_ID"
        /** 设置项：是否在多任务最近列表隐藏本应用 */
        const val HIDE_FROM_RECENTS = "hide_from_recents"

        /** 动态控制当前 task 是否从最近任务列表排除（API 21+）。 */
        fun applyHideFromRecents(context: Context, enabled: Boolean) {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
            am.appTasks?.forEach { it.setExcludeFromRecents(enabled) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 首次进入时先派发启动动作，恢复 Activity 时沿用界面状态。
        if (savedInstanceState == null) handleLaunchIntent(intent)

        val prefs = Prefs.get(this, Prefs.Category.GENERAL)
        val savedMode = prefs.getString("theme_mode", "system") ?: "system"
        val themeMode = mutableIntStateOf(0)

        themeMode.intValue = when (savedMode) { "light" -> 1; "dark" -> 2; else -> 0 }

        setContent {
            val mode = themeMode.intValue
            val colorSchemeMode = when (mode) {
                1 -> ColorSchemeMode.Light
                2 -> ColorSchemeMode.Dark
                else -> ColorSchemeMode.System
            }
            // 主题色固定为蓝色：去掉主题色选项，避免部分按钮在非蓝主题下配色异常
            val accentColor = Color(0xFF3482FF)

            val controller = remember(colorSchemeMode, accentColor) {
                ThemeController(
                    colorSchemeMode,
                    lightColors = lightColorScheme(primary = accentColor, onPrimary = Color.White),
                    darkColors = darkColorScheme(primary = accentColor, onPrimary = Color.White)
                )
            }

            val dark = when (mode) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark },
                )
                window.isNavigationBarContrastEnforced = false
                onDispose {}
            }

            // 打开 App 即确保前台保活服务在运行：进程在 App 关闭后仍保持存活，
            // MiMo 暖连接 / 超级岛等依赖常驻进程的功能持续可用（不弹额外界面）。
            androidx.compose.runtime.LaunchedEffect(Unit) { KeepAliveService.start(this@MainActivity) }

            MiuixTheme(controller = controller) {
                MainScreen(
                    onThemeChange = { newMode ->
                        themeMode.intValue = when (newMode) { "light" -> 1; "dark" -> 2; else -> 0 }
                        prefs.edit().putString("theme_mode", newMode).apply()
                    },
                )
            }
        }
    }

    internal var idleLedger: (() -> Boolean)? = null
    internal var hasConversation = false
    private var releaseJob: Job? = null

    override fun onStart() {
        releaseJob?.cancel()
        releaseJob = null
        super.onStart()
    }

    override fun onStop() {
        super.onStop()
        if (isFinishing || isChangingConfigurations) return
        // 快速切换应用时保留热界面。长时间停留后台时只释放可恢复的空闲首页。
        releaseJob = lifecycleScope.launch {
            delay(20_000)
            if (lifecycle.currentState != Lifecycle.State.CREATED || isFinishing ||
                isChangingConfigurations || hasConversation || idleLedger?.invoke() != true
            ) return@launch
            val photo = (application as ShizhangApp).photoTask
            if (!photo.recognizing && !photo.saving && photo.drafts.isEmpty() && photo.failure == null) {
                releaseInstance()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val enabled = Prefs.get(this, Prefs.Category.GENERAL).getBoolean(HIDE_FROM_RECENTS, false)
        applyHideFromRecents(this, enabled)
    }

    /** 已有实例通过 onNewIntent 接收新的通知点击或分享。 */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            OPEN_BACKUP -> AppLaunchRequests.send(AppLaunchRequests.OpenBackup)
            com.zhaoyi.shizhang.island.IslandNotifier.OPEN_PHOTO -> AppLaunchRequests.send(AppLaunchRequests.OpenPhotoReview)
            Intent.ACTION_SEND -> sharedImageUri(intent)?.let { uri ->
                AppLaunchRequests.send(AppLaunchRequests.OpenSharedImage(uri))
            }
            Intent.ACTION_SEND_MULTIPLE -> Unit
            else -> runCatching { intent.getStringExtra(EXTRA_EDIT_TXN_ID) }.getOrNull()?.let { id ->
                AppLaunchRequests.send(AppLaunchRequests.OpenEditTxn(id))
            }
        }
    }

    private fun sharedImageUri(intent: Intent): Uri? {
        val mimeType = intent.type ?: return null
        if (!mimeType.startsWith("image/", ignoreCase = true) || mimeType.length == "image/".length) return null

        val stream = runCatching {
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        }.getOrNull()?.takeIf { it.isContentUri() }
        if (stream != null) return stream

        return runCatching {
            intent.clipData?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.uri
        }.getOrNull()?.takeIf { it.isContentUri() }
    }

    private fun Uri.isContentUri(): Boolean =
        scheme == ContentResolver.SCHEME_CONTENT && !authority.isNullOrBlank()
}
