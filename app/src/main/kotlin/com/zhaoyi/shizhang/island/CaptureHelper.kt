package com.zhaoyi.shizhang.island

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * 截图工具：Shizuku 和 Root 两种方式。
 */
object CaptureHelper {

    fun shizukuReady(): Boolean = try {
        Shizuku.pingBinder() &&
            Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
    } catch (_: Exception) { false }

    fun requestShizuku(requestCode: Int = 7001): Boolean = try {
        if (!Shizuku.pingBinder()) false
        else { Shizuku.requestPermission(requestCode); true }
    } catch (_: Exception) { false }

    /** 供后台任务调用。超时后释放子进程。 */
    fun hasRoot(): Boolean = try {
        val process = ProcessBuilder("su", "-c", "id").start()
        try {
            process.waitFor(2, TimeUnit.SECONDS) && process.exitValue() == 0
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    } catch (_: Exception) {
        false
    }

    /** Shizuku 反射调用 screencap -p */
    fun captureShizuku(): Bitmap? {
        if (!shizukuReady()) return null
        return try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java,
            )
            method.isAccessible = true
            val process = method.invoke(null, arrayOf("screencap", "-p"), null, null)
                as rikka.shizuku.ShizukuRemoteProcess
            val bitmap = BitmapFactory.decodeStream(process.inputStream)
            process.waitFor()
            bitmap
        } catch (_: Exception) { null }
    }

    /** Root 调用 screencap -p */
    fun captureRoot(): Bitmap? {
        return try {
            val process = ProcessBuilder("su", "-c", "screencap -p").start()
            BitmapFactory.decodeStream(process.inputStream).also {
                process.waitFor()
            }
        } catch (_: Exception) { null }
    }

    /** 可用截图方式：null=需 MediaProjection */
    suspend fun preferredMode(): String? = withContext(Dispatchers.IO) {
        when {
            shizukuReady() -> CAPTURE_SHIZUKU
            hasRoot() -> CAPTURE_ROOT
            else -> null
        }
    }

    fun startCaptureService(context: Context, mode: String, fromTile: Boolean) {
        ContextCompat.startForegroundService(
            context,
            Intent(context, ScreenCaptureService::class.java)
                .putExtra("capture_mode", mode)
                .putExtra("from_tile", fromTile),
        )
    }

    fun projectionIntent(context: Context): Intent =
        Intent(context, PermissionBridgeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun Bitmap.toUploadJpeg(maxSide: Int = 1600, quality: Int = 82): ByteArray {
        val scale = (maxSide.toFloat() / maxOf(width, height)).coerceAtMost(1f)
        val resized = if (scale < 1f) {
            Bitmap.createScaledBitmap(this, (width * scale).toInt(), (height * scale).toInt(), true)
        } else this
        return try {
            ByteArrayOutputStream().use {
                resized.compress(Bitmap.CompressFormat.JPEG, quality, it)
                it.toByteArray()
            }
        } finally {
            // 只回收自己创建的缩放副本；绝不回收调用方传进来的原图
            // （旧实现会把 this 一并 recycle，调用方之后再用就是野对象）
            if (resized !== this) resized.recycle()
        }
    }

    const val CAPTURE_SHIZUKU = "shizuku"
    const val CAPTURE_ROOT = "root"
    const val CAPTURE_PROJECTION = "projection"
}
