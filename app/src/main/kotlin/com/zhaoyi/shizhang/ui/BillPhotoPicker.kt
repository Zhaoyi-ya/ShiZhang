package com.zhaoyi.shizhang.ui

import android.content.ContentResolver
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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

@Composable
internal fun rememberBillPhotoPicker(
    backdrop: Backdrop?,
    canReview: Boolean,
    insert: suspend (Transaction) -> Unit,
    sharedImage: Uri?,
    onSharedImageHandled: (Uri) -> Unit,
): () -> Unit {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val reviewVisible by rememberUpdatedState(canReview)
    var recognizing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var drafts by remember { mutableStateOf(emptyList<Transaction>()) }
    var index by remember { mutableIntStateOf(0) }
    val draft = drafts.getOrNull(index)

    fun message(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    fun recognizePhoto(uri: Uri) {
        if (recognizing || drafts.isNotEmpty()) return
        recognizing = true
        message("正在识别图片…")
        scope.launch {
            try {
                val image = withContext(Dispatchers.IO) { readBillPhoto(context.contentResolver, uri) }
                val result = RecognitionPipeline.recognize(context, image)
                if (result.transactions.isEmpty()) {
                    message(if (result.skippedOrderCount > 0) "图片中的账单信息不完整" else "图片中没有识别到账单")
                } else {
                    index = 0
                    drafts = result.transactions
                    if (!reviewVisible) message("识别完成，请回到记账页核对")
                    else if (result.skippedOrderCount > 0) message("已跳过 ${result.skippedOrderCount} 条信息不完整的记录")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message(e.message?.take(100) ?: "图片识别失败，请重试")
            } finally {
                recognizing = false
            }
        }
    }

    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> uri?.let(::recognizePhoto) }

    GlassDialog(
        show = canReview && sharedImage != null && !recognizing && draft == null,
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

    AddTransactionDialog(
        show = canReview && draft != null,
        backdrop = backdrop,
        draft = draft,
        draftTitle = if (drafts.size > 1) "核对账单 ${index + 1}/${drafts.size}" else "核对账单",
        onDismiss = { if (!saving) drafts = emptyList() },
        onAdd = { reviewed ->
            if (!saving && drafts.getOrNull(index)?.id == reviewed.id) {
                saving = true
                scope.launch {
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

    return {
        if (recognizing) message("正在识别图片…")
        else if (drafts.isEmpty()) picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
    }
}

private fun readBillPhoto(resolver: ContentResolver, uri: Uri): ByteArray {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val width = info.size.width
        val height = info.size.height
        val scale = (1600.0 / maxOf(width, height)).coerceAtMost(1.0)
        if (scale < 1.0) {
            decoder.setTargetSize((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1))
        }
    }
    return try {
        bitmap.toUploadJpeg().also { check(it.isNotEmpty()) { "无法读取这张图片" } }
    } finally {
        bitmap.recycle()
    }
}
