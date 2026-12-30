package com.yty.localagent.data.qq

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class QqConnectionState {
    STOPPED,
    CONNECTING,
    CONNECTED,
    ERROR,
}

enum class QqSkipReason {
    DUPLICATE,
    RATE_LIMIT,
    QUEUE_FULL,
    MODEL_UNAVAILABLE,
    MODEL_BUSY,
    GENERATION_FAILED,
    EMPTY_REPLY,
    SEND_FAILED,
    TOO_LONG,
}

/**
 * 服务与 QQ 页面之间的只读状态。只放运行状态/错误/计数，不放消息正文。
 * 只在进程内使用；服务被系统重建时由新服务重新写入。
 */
data class QqBotStatus(
    val running: Boolean = false,
    val connection: QqConnectionState = QqConnectionState.STOPPED,
    val lastError: String? = null,
    val modelError: String? = null,
    val lastEventAt: Long? = null,
    val lastReplyAt: Long? = null,
    val duplicates: Long = 0,
    val droppedRateLimit: Long = 0,
    val droppedQueueFull: Long = 0,
    val lastSkip: QqSkipReason? = null,
)

class QqBotStatusStore {
    private val _status = MutableStateFlow(QqBotStatus())
    val status: StateFlow<QqBotStatus> = _status.asStateFlow()

    fun update(transform: (QqBotStatus) -> QqBotStatus) {
        _status.update(transform)
    }
}
