package com.zhaoyi.shizhang.ui

import android.content.ContentResolver
import android.os.SystemClock
import com.zhaoyi.shizhang.ShizhangApp
import com.zhaoyi.shizhang.island.IslandNotifier
import androidx.compose.foundation.layout.Column
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import android.graphics.ImageDecoder
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.zhaoyi.shizhang.data.Transaction
import com.zhaoyi.shizhang.island.CaptureHelper.toUploadJpeg
import com.zhaoyi.shizhang.island.RecognitionPipeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole

internal data class BillPhotoPicker(val busy: Boolean, val picking: Boolean, val open: () -> Unit)

internal class PhotoRecognition(private val context: ShizhangApp) {
    private val scope = context.appScope
    var minimized by mutableStateOf(false)
        private set
    private var timer: Job? = null
    fun show() {
        minimized = false
        IslandNotifier.clearPhoto(context)
    }
    fun background() {
        if (task == null) return
        minimized = true
        if (!IslandNotifier.photoStatus(context)) message("已转入后台，通知不可用，点相册按钮查看进度")
    }
    private fun finish() {
        timer?.cancel()
        task = null
        if (minimized) IslandNotifier.photoStatus(context, drafts.size)
    }
    private var task by mutableStateOf<Job?>(null)
    var stage by mutableStateOf("")
    var failure by mutableStateOf<String?>(null)
    var elapsed by mutableIntStateOf(0)
    val recognizing get() = task != null
    var saving by mutableStateOf(false)
    var drafts by mutableStateOf(emptyList<Transaction>())
    var index by mutableIntStateOf(0)
    val draft get() = drafts.getOrNull(index)

    fun message(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    fun cancelRecognition() {
        val active = task
        task = null
        timer?.cancel()
        active?.cancel()
        IslandNotifier.clearPhoto(context)
        minimized = false
    }

    private fun startTimer(active: Job) {
        timer = scope.launch {
            val start = SystemClock.elapsedRealtime()
            while (task === active) {
                delay(1000)
                if (task !== active) break
                elapsed = ((SystemClock.elapsedRealtime() - start) / 1000).toInt()
                if (elapsed >= 90) {
                    active.cancel()
                    failure = "等待超过 90 秒，已停止本次识别。请检查网络，或将长截图按日期分段后重试。"
                    finish()
                    break
                }
            }
        }
    }

    fun recognizePhoto(uri: Uri) {
        if (task != null || drafts.isNotEmpty()) return
        minimized = false
        elapsed = 0
        failure = null
        stage = "正在读取图片"
        task = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val current = coroutineContext[Job]
            try {
                val mimo = RecognitionPipeline.isMimoBackend(context)
                val image = withContext(Dispatchers.IO) { readBillPhoto(context.contentResolver, uri, mimo) }
                stage = if (mimo) "正在等待小米 MiMo 识别" else "正在等待模型识别"
                val result = RecognitionPipeline.recognize(context, image) {
                    if (task === current) stage = "正在整理账单"
                }
                if (task !== current) return@launch
                if (result.transactions.isEmpty()) {
                    failure = if (result.skippedOrderCount > 0) "账单信息不完整，请保留日期和金额后重新选图。" else "未识别到账单，请换一张清晰的账单图片。"
                } else {
                    index = 0
                    drafts = result.transactions
                    if (result.skippedOrderCount > 0) message("已跳过 ${result.skippedOrderCount} 条信息不完整的记录")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (task === current) failure = e.message?.take(100) ?: "图片识别失败，请重试"
            } finally {
                if (task === current) finish()
            }
        }
        task?.let { startTimer(it); it.start() }
    }
}

@Composable
internal fun rememberBillPhotoPicker(
    backdrop: Backdrop?,
    canReview: Boolean,
    insert: suspend (Transaction) -> Unit,
    sharedImage: Uri?,
    onSharedImageHandled: (Uri) -> Unit,
): BillPhotoPicker {
    val app = LocalContext.current.applicationContext as ShizhangApp
    return with(app.photoTask) {
        val saveScope = rememberCoroutineScope()
        androidx.lifecycle.compose.LifecycleResumeEffect(canReview, recognizing, minimized) {
            if (canReview && !recognizing) {
                if (minimized) show() else IslandNotifier.clearPhoto(app)
            }
            onPauseOrDispose {}
        }
        var picking by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
            picking = false
            uri?.let { recognizePhoto(it) }
        }
        fun openPicker() {
            picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
            picking = true
        }

        GlassDialog(
            show = canReview && recognizing && !minimized,
            backdrop = backdrop,
            title = stage,
            summary = "已用 ${elapsed} 秒 · 识别后逐笔核对，确认后才会保存",
            onDismissRequest = { if (!minimized) background() },
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GlassDialogButton(onClick = { cancelRecognition() }, modifier = Modifier.weight(1f)) {
                        Text("取消识别")
                    }
                    GlassDialogButton(
                        onClick = { background() },
                        modifier = Modifier.weight(1f),
                        role = GlassDialogButtonRole.Primary,
                    ) { Text("后台识别") }
                }
            }
        }

        GlassDialog(
            show = canReview && failure != null,
            backdrop = backdrop,
            title = "未能导入账单",
            summary = failure.orEmpty(),
            onDismissRequest = { failure = null },
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassDialogButton(onClick = { failure = null }, modifier = Modifier.weight(1f)) { Text("关闭") }
                GlassDialogButton(
                    onClick = {
                        failure = null
                        openPicker()
                    },
                    role = GlassDialogButtonRole.Primary,
                    modifier = Modifier.weight(1f),
                ) { Text("重新选图") }
            }
        }

        GlassDialog(
            show = canReview && failure == null && sharedImage != null && !recognizing && draft == null,
            backdrop = backdrop,
            title = "识别分享图片",
            summary = "发送到当前配置的识别服务，识别后可核对账单。",
            onDismissRequest = { sharedImage?.let(onSharedImageHandled) },
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassDialogButton(
                    onClick = { sharedImage?.let(onSharedImageHandled) },
                    modifier = Modifier.weight(1f),
                ) { Text("取消") }
                GlassDialogButton(
                    onClick = {
                        sharedImage?.let { uri ->
                            onSharedImageHandled(uri)
                            recognizePhoto(uri)
                        }
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Primary,
                ) { Text("识别") }
            }
        }

        var confirmDiscard by androidx.compose.runtime.remember(drafts) { mutableStateOf(false) }
        AddTransactionDialog(
            show = canReview && draft != null,
            backdrop = backdrop,
            draft = draft,
            draftTitle = if (drafts.size > 1) "核对账单 ${index + 1}/${drafts.size}" else "核对账单",
            onDismiss = {
                if (!saving) {
                    if (drafts.size > 1) confirmDiscard = true else drafts = emptyList()
                }
            },
            onAdd = { reviewed ->
                if (!saving && !confirmDiscard && drafts.getOrNull(index)?.id == reviewed.id) {
                    saving = true
                    saveScope.launch {
                        try {
                            insert(reviewed)
                            if (index + 1 == drafts.size) {
                                message("已保存 ${drafts.size} 笔账单")
                                drafts = emptyList()
                            } else {
                                index++
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            message("保存失败，请重试")
                        } finally {
                            saving = false
                        }
                    }
                }
            },
        )

        GlassDialog(
            show = canReview && confirmDiscard && draft != null,
            backdrop = backdrop,
            title = "结束核对？",
            summary = "将丢弃剩余 ${drafts.size - index} 笔未保存的账单。已保存的账单不受影响。",
            onDismissRequest = { confirmDiscard = false },
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassDialogButton(
                    onClick = {
                        if (confirmDiscard && !saving) {
                            confirmDiscard = false
                            drafts = emptyList()
                            index = 0
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("丢弃剩余") }
                GlassDialogButton(
                    onClick = { confirmDiscard = false },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Primary,
                ) { Text("继续核对") }
            }
        }

        BillPhotoPicker(recognizing, picking) {
            if (recognizing) show()
            else if (drafts.isEmpty()) openPicker()
        }
    }
}

private fun readBillPhoto(resolver: ContentResolver, uri: Uri, mimo: Boolean): ByteArray {
    // Match the screenshot path for MiMo. This is a tested preset, not a server limit.
    val maxSide = if (mimo) 1600 else 4096
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val width = info.size.width
        val height = info.size.height
        // Preserve small text on long statements while bounding decoded memory.
        val scale = minOf(1.0, maxSide.toDouble() / maxOf(width, height),
            kotlin.math.sqrt(4_000_000.0 / width / height))
        if (scale < 1.0) {
            decoder.setTargetSize((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1))
        }
    }
    return try {
        bitmap.toUploadJpeg(maxSide = maxSide, quality = if (mimo) 82 else 90).also { check(it.isNotEmpty()) { "无法读取这张图片" } }
    } finally {
        bitmap.recycle()
    }
}
