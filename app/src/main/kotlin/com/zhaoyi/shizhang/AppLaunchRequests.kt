package com.zhaoyi.shizhang

import android.net.Uri
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/** 把启动动作交给 MainScreen。冷启动时先入队，界面收到后即从队列移除。 */
object AppLaunchRequests {
    sealed interface Request
    data object OpenBackup : Request
    data object OpenPhotoReview : Request

    /** 通知点击后打开对应的编辑账单面板。 */
    data class OpenEditTxn(val txnId: String) : Request

    /** 系统分享传入的待确认图片。 */
    data class OpenSharedImage(val uri: Uri) : Request

    private val pending = Channel<Request>(Channel.BUFFERED)
    val requests: Flow<Request> = pending.receiveAsFlow()

    fun send(request: Request) {
        pending.trySend(request)
    }
}
