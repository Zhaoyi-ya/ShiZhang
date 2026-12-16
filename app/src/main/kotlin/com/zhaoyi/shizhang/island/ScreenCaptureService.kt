package com.zhaoyi.shizhang.island

import androidx.room.withTransaction
import com.zhaoyi.shizhang.data.Pending
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.widget.Toast
import com.zhaoyi.shizhang.MainActivity
import com.zhaoyi.shizhang.R
import com.zhaoyi.shizhang.data.AppDatabase
import com.zhaoyi.shizhang.island.CaptureHelper.toUploadJpeg
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 截取一帧并在线识别，识别完成后写入账本。 */
class ScreenCaptureService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var captureJob: Job? = null
    private var latestStartId = 0
    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        if (captureJob?.isActive == true) return START_NOT_STICKY

        val mode = intent?.getStringExtra("capture_mode") ?: CaptureHelper.CAPTURE_PROJECTION
        val fromTile = intent?.getBooleanExtra("from_tile", false) ?: false
        startForegroundNotify(mode == CaptureHelper.CAPTURE_PROJECTION)
        captureJob = scope.launch {
            // 截图和预热并行，选择 OpenAI 后端时无需请求 MiMo。
            val warmup = launch(Dispatchers.IO) {
                if (RecognitionPipeline.isMimoBackend(applicationContext)) {
                    val session = MiclawSessionStore.load(applicationContext)
                    if (session?.serviceToken?.isNotBlank() == true && !RustBridge.isWarm()) {
                        RustBridge.warmUpMiclaw(session.serviceToken, session.userId, session.cUserId)
                    }
                }
            }
            var captured: Bitmap? = null
            try {
                if (fromTile) {
                    IslandController.showProgress(applicationContext, "截图中")
                    delay(450)
                }
                when (mode) {
                    CaptureHelper.CAPTURE_SHIZUKU -> withContext(Dispatchers.IO) {
                        captured = CaptureHelper.captureShizuku()
                    }
                    CaptureHelper.CAPTURE_ROOT -> withContext(Dispatchers.IO) {
                        captured = CaptureHelper.captureRoot()
                    }
                    CaptureHelper.CAPTURE_PROJECTION -> captured = captureProjection(intent)
                }
                val bitmap = captured ?: error("截图失败，请检查截图权限后重试")
                IslandController.showProgress(applicationContext, "识别中")
                val jpeg = withContext(Dispatchers.Default) { bitmap.toUploadJpeg() }
                bitmap.recycle()
                captured = null
                recognize(jpeg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("截图识别", "处理失败：" + e.javaClass.simpleName)
                toast(e.message ?: "截图识别失败，请重试")
            } finally {
                captured?.recycle()
                warmup.cancel()
                releaseProjection()
                IslandController.dismissProgress(applicationContext)
                stopSelfResult(latestStartId)
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun captureProjection(intent: Intent?): Bitmap? {
        val resultCode = intent?.getIntExtra("resultCode", Activity.RESULT_CANCELED) ?: return null
        if (resultCode != Activity.RESULT_OK) return null
        val data = intent.getParcelableExtra("data", Intent::class.java) ?: return null
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = manager.getMediaProjection(resultCode, data) ?: return null
        mediaProjection = projection
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                if (projectionCallback !== this) return
                captureJob?.cancel()
                toast("系统截图授权已结束，请重试")
            }
        }
        projectionCallback = callback
        projection.registerCallback(callback, Handler(mainLooper))

        val metrics = resources.displayMetrics
        val reader = ImageReader.newInstance(metrics.widthPixels, metrics.heightPixels, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        virtualDisplay = projection.createVirtualDisplay(
            "ShizhangCapture", metrics.widthPixels, metrics.heightPixels, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, null,
        )
        delay(900)
        repeat(5) {
            acquireBitmap(reader)?.let { frame ->
                releaseProjection()
                return frame
            }
            delay(100)
        }
        return null
    }

    private suspend fun recognize(jpeg: ByteArray) {
        val data = RecognitionPipeline.recognize(applicationContext, jpeg)
        val transactions = data.transactions
        val skipped = data.skippedOrderCount
        IslandController.dismissProgress(applicationContext)
        if (transactions.isEmpty()) {
            if (skipped > 0) toast("有 $skipped 笔信息不明确，未记账")
            else IslandController.notifyEmptyResult(applicationContext)
            return
        }

        val db = AppDatabase.getInstance(applicationContext)
        val dao = db.transactionDao()
        val review = db.withTransaction {
            val suspect = transactions.withIndex().any { (i, t) ->
                dao.matches(t.type, t.amount, t.date) || dao.pendingMatch(t.type, t.amount, t.date) ||
                    transactions.take(i).any { it.type == t.type && it.amount == t.amount &&
                        kotlin.math.abs(it.date - t.date) <= 120_000L }
            }
            if (suspect) dao.enqueue(transactions.map(::Pending)) else dao.insertAll(transactions)
            suspect
        }
        if (review) {
            IslandNotifier.photoStatus(applicationContext, transactions.size)
            toast("疑似重复，本次截图已转入待核对，请打开拾账确认")
            return
        }
        val count = transactions.size
        val title = if (count > 1) "已记 $count 笔" else "已记一笔"
        val body = if (count > 1) "共 ¥%.2f".format(transactions.sumOf { it.amount }) else {
            val transaction = transactions.first()
            "${transaction.category} ¥${transaction.amount}"
        }
        val detail = if (skipped > 0) "$title · 跳过 $skipped 笔" else title
        IslandController.notifyLedger(applicationContext, detail, body, transactions.last().id)
        if (skipped > 0) toast("已跳过 $skipped 笔信息不明确的记录")
    }

    private fun acquireBitmap(reader: ImageReader): Bitmap? {
        return reader.acquireLatestImage()?.use { image ->
            val plane = image.planes[0]
            val rowPadding = plane.rowStride - plane.pixelStride * image.width
            val padded = Bitmap.createBitmap(
                image.width + rowPadding / plane.pixelStride, image.height, Bitmap.Config.ARGB_8888,
            )
            var returnedBitmap: Bitmap? = null
            try {
                padded.copyPixelsFromBuffer(plane.buffer)
                Bitmap.createBitmap(padded, 0, 0, image.width, image.height).also { returnedBitmap = it }
            } finally {
                if (returnedBitmap !== padded) padded.recycle()
            }
        }
    }

    private fun releaseProjection() {
        val projection = mediaProjection
        val callback = projectionCallback
        projectionCallback = null
        mediaProjection = null
        if (callback != null) projection?.unregisterCallback(callback)
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        projection?.stop()
    }

    private fun startForegroundNotify(useProjection: Boolean) {
        val channelId = "shizhang_capture"
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(channelId, "截图识别", NotificationManager.IMPORTANCE_LOW))
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = Notification.Builder(this, channelId)
            .setContentTitle("正在截图识别")
            .setContentText("在线大模型识别中")
            .setSmallIcon(R.drawable.ic_island_notification)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
        when {
            useProjection -> startForeground(8101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            Build.VERSION.SDK_INT >= 34 -> startForeground(8101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else -> startForeground(8101, notification)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        releaseProjection()
        IslandController.dismissProgress(applicationContext)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }
}
