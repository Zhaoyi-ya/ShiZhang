package com.zhaoyi.shizhang.island

import android.app.PendingIntent
import android.os.Build
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** 快捷磁贴负责选择截图方式或打开系统录屏授权。 */
class CaptureTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var trigger: Job? = null

    override fun onClick() {
        super.onClick()
        if (trigger?.isActive == true) return
        trigger = scope.launch {
            val mode = CaptureHelper.preferredMode()
            if (mode != null) {
                CaptureHelper.startCaptureService(this@CaptureTileService, mode, fromTile = true)
            } else {
                val intent = CaptureHelper.projectionIntent(this@CaptureTileService)
                if (Build.VERSION.SDK_INT >= 34) {
                    val request = PendingIntent.getActivity(
                        this@CaptureTileService,
                        0,
                        intent,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                    startActivityAndCollapse(request)
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(intent)
                }
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
