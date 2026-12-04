package com.zhaoyi.shizhang.island

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.core.content.ContextCompat

/** 快捷入口未找到 Shizuku 或 Root 时，获取一次系统截图授权。 */
class PermissionBridgeActivity : Activity() {
    private val requestCode = 5301

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(manager.createScreenCaptureIntent(), requestCode)
    }

    @Deprecated("Deprecated in Android SDK")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != this.requestCode) return
        if (resultCode == Activity.RESULT_OK && data != null) {
            ContextCompat.startForegroundService(this,
                Intent(this, ScreenCaptureService::class.java)
                    .putExtra("capture_mode", CaptureHelper.CAPTURE_PROJECTION)
                    .putExtra("resultCode", resultCode)
                    .putExtra("data", data))
        }
        finish()
    }
}
