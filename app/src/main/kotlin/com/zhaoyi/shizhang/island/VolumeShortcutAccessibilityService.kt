package com.zhaoyi.shizhang.island

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** 响应系统音量键快捷方式，启动截图流程后关闭自身。 */
class VolumeShortcutAccessibilityService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var trigger: Job? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (trigger?.isActive == true) return
        trigger = scope.launch {
            val mode = CaptureHelper.preferredMode()
            if (mode != null) {
                CaptureHelper.startCaptureService(this@VolumeShortcutAccessibilityService, mode, fromTile = false)
            } else {
                startActivity(CaptureHelper.projectionIntent(this@VolumeShortcutAccessibilityService))
            }
            disableSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
