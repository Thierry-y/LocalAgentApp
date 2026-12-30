package com.yty.localagent.data.qq

import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * QQ 网关长连接。官方 WebSocket 不要求公网地址：手机主动外连，
 * Identify/Heartbeat/Resume 都在这里；业务事件只转给 [Listener]。
 */
class QqGatewayClient(
    private val wsClient: OkHttpClient,
    private val api: QqApi,
    private val tokenProvider: QqAccessTokenProvider,
    private val scope: CoroutineScope,
    private val listener: Listener,
) {
    interface Listener {
        fun onConnecting()
        fun onConnected()
        fun onDisconnected(message: String)
        fun onEvent(eventName: String, data: JsonElement)
    }

    @Volatile
    private var job: Job? = null

    @Volatile
    private var current: WebSocket? = null

    @Volatile
    private var heartbeatJob: Job? = null

    @Volatile
    private var sessionId: String? = null

    @Volatile
    private var lastSeq: Long? = null

    @Volatile
    private var lastAckAt: Long = 0L

    @Volatile
    private var heartbeatIntervalMs: Long = DEFAULT_HEARTBEAT_MS

    private val stopped = AtomicBoolean(false)
    private val ready = AtomicBoolean(false)
    private val retrySignal = Channel<Unit>(Channel.CONFLATED)

    fun nudge() {
        retrySignal.trySend(Unit)
    }

    fun start() {
        if (job?.isActive == true) return
        stopped.set(false)
        job = scope.launch {
            var backoff = INITIAL_BACKOFF_MS
            while (isActive && !stopped.get()) {
                ready.set(false)
                val token: String
                val url: String
                try {
                    token = tokenProvider.accessToken()
                    url = api.gatewayUrl(token)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    if (stopped.get()) break
                    if (e is QqApiException && (e.isAuthFailure || e.code in AUTH_ERROR_CODES)) {
                        tokenProvider.invalidate()
                    }
                    val message = errorMessage(e)
                    listener.onDisconnected(message)
                    Log.w(TAG, "connect attempt failed: $message")
                    if (isConfigurationError(e)) {
                        backoff = CONFIG_BACKOFF_MS
                    }
                    awaitBackoff(backoff)
                    backoff = nextBackoff(backoff)
                    continue
                }

                listener.onConnecting()
                Log.i(TAG, "connecting")
                val outcome = try {
                    runOnce(token, url)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    QqConnectionClose(failure = errorMessage(e))
                }
                if (stopped.get()) break
                heartbeatJob?.cancel()
                heartbeatJob = null

                val wasReady = ready.getAndSet(false)
                var message = "QQ gateway disconnected"
                var forcedDelay: Long? = null
                when (outcome.code) {
                    CLOSE_TOKEN_INVALID -> {
                        tokenProvider.invalidate()
                        sessionId = null
                        lastSeq = null
                        message = "QQ token rejected (4004); refreshing"
                        forcedDelay = 1_000L
                    }
                    CLOSE_SESSION_INVALID -> {
                        sessionId = null
                        lastSeq = null
                        message = "QQ session invalid (4006); reconnecting"
                        forcedDelay = 1_000L
                    }
                    CLOSE_BAD_INTENTS -> {
                        sessionId = null
                        lastSeq = null
                        message = "QQ intents rejected (4013); check event permissions"
                        forcedDelay = CONFIG_BACKOFF_MS
                    }
                    CLOSE_INTENTS_NOT_ALLOWED -> {
                        sessionId = null
                        lastSeq = null
                        message = "QQ intents not allowed (4014); enable group/private events in the open platform"
                        forcedDelay = CONFIG_BACKOFF_MS
                    }
                    null -> message = outcome.failure ?: "QQ gateway disconnected"
                    else -> message = buildString {
                        append("QQ gateway closed (").append(outcome.code).append(")")
                        outcome.reason?.takeIf { it.isNotBlank() }?.let {
                            append(": ").append(it)
                        }
                    }
                }
                listener.onDisconnected(message)
                backoff = if (wasReady) INITIAL_BACKOFF_MS else nextBackoff(backoff)
                val retryDelay = forcedDelay ?: backoff
                Log.w(TAG, "disconnected: $message (retry in ${retryDelay}ms)")
                awaitBackoff(retryDelay)
            }
        }
    }

    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        Log.i(TAG, "stopping")
        heartbeatJob?.cancel()
        heartbeatJob = null
        current?.close(1000, "stopped")
        current = null
        job?.cancel()
        job = null
    }

    private suspend fun runOnce(token: String, url: String): QqConnectionClose {
        val closed = CompletableDeferred<QqConnectionClose>()
        val handshake = CompletableDeferred<Boolean>()
        val request = Request.Builder().url(url).build()
        val socket = wsClient.newWebSocket(
            request,
            object : WebSocketListener() {
                @Volatile
                private var peerCloseCode: Int? = null

                @Volatile
                private var peerCloseReason: String? = null

                override fun onOpen(webSocket: WebSocket, response: Response) {
                    // 官方要求等 op=10 Hello 再 Identify；真正的鉴权在 onMessage 里做。
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleFrame(webSocket, text, token, handshake)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    peerCloseCode = code
                    peerCloseReason = reason
                    webSocket.close(1000, null)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    ready.set(false)
                    heartbeatJob?.cancel()
                    heartbeatJob = null
                    handshake.complete(false)
                    closed.complete(
                        QqConnectionClose(
                            code = peerCloseCode ?: code,
                            reason = peerCloseReason ?: reason,
                        ),
                    )
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    ready.set(false)
                    heartbeatJob?.cancel()
                    heartbeatJob = null
                    handshake.complete(false)
                    closed.complete(QqConnectionClose(failure = errorMessage(t)))
                }
            },
        )
        current = socket
        try {
            val handshakeOk = withTimeoutOrNull(HANDSHAKE_TIMEOUT_MS) { handshake.await() }
            if (handshakeOk != true && !closed.isCompleted) {
                socket.cancel()
            }
            return closed.await()
        } catch (e: kotlinx.coroutines.CancellationException) {
            socket.cancel()
            throw e
        } finally {
            if (current === socket) current = null
        }
    }

    private fun handleFrame(
        socket: WebSocket,
        raw: String,
        token: String,
        handshake: CompletableDeferred<Boolean>,
    ) {
        when (val frame = QqGatewayParser.parseFrame(raw)) {
            is QqGatewayFrame.Hello -> {
                heartbeatIntervalMs = frame.heartbeatIntervalMs
                lastAckAt = System.currentTimeMillis()
                val session = sessionId
                val seq = lastSeq
                val sent = if (session != null && seq != null) {
                    socket.send(resumePayload(token, session, seq))
                } else {
                    lastSeq = null
                    socket.send(identifyPayload(token))
                }
                if (!sent) socket.cancel()
            }
            is QqGatewayFrame.Dispatch -> {
                frame.sequence?.let { lastSeq = it }
                when (frame.eventName) {
                    "READY" -> {
                        val data = frame.data as? JsonObject
                        sessionId = data?.string("session_id")?.takeIf { it.isNotBlank() }
                        markReady(socket)
                        handshake.complete(true)
                    }
                    "RESUMED" -> {
                        markReady(socket)
                        handshake.complete(true)
                    }
                    else -> listener.onEvent(frame.eventName, frame.data)
                }
            }
            QqGatewayFrame.HeartbeatAck -> {
                lastAckAt = System.currentTimeMillis()
            }
            QqGatewayFrame.Heartbeat -> {
                if (!socket.send(heartbeatPayload())) socket.cancel()
            }
            is QqGatewayFrame.Reconnect -> {
                socket.close(4000, "reconnect requested")
            }
            is QqGatewayFrame.InvalidSession -> {
                sessionId = null
                lastSeq = null
                socket.close(4001, "invalid session")
            }
            is QqGatewayFrame.Unknown -> Unit
        }
    }

    private fun markReady(socket: WebSocket) {
        ready.set(true)
        Log.i(TAG, "connected")
        lastAckAt = System.currentTimeMillis()
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive) {
                delay(heartbeatIntervalMs)
                val now = System.currentTimeMillis()
                if (now - lastAckAt > heartbeatIntervalMs * 2) {
                    socket.cancel()
                    break
                }
                if (!socket.send(heartbeatPayload())) {
                    socket.cancel()
                    break
                }
            }
        }
        listener.onConnected()
    }

    private fun identifyPayload(token: String): String = JsonObject().apply {
        addProperty("op", 2)
        add(
            "d",
            JsonObject().apply {
                addProperty("token", "QQBot $token")
                addProperty("intents", 1 shl 25)
                add(
                    "shard",
                    JsonArray().apply {
                        add(0)
                        add(1)
                    },
                )
                add(
                    "properties",
                    JsonObject().apply {
                        addProperty("\$os", "android")
                        addProperty("\$browser", "localagent")
                        addProperty("\$device", "localagent")
                    },
                )
            },
        )
    }.toString()

    private fun resumePayload(token: String, sessionId: String, seq: Long): String =
        JsonObject().apply {
            addProperty("op", 6)
            add(
                "d",
                JsonObject().apply {
                    addProperty("token", "QQBot $token")
                    addProperty("session_id", sessionId)
                    addProperty("seq", seq)
                },
            )
        }.toString()

    private fun heartbeatPayload(): String = JsonObject().apply {
        addProperty("op", 1)
        add("d", lastSeq?.let { JsonPrimitive(it) } ?: JsonNull.INSTANCE)
    }.toString()

    private fun JsonObject.string(name: String): String? {
        val value = get(name) ?: return null
        return if (value.isJsonPrimitive) value.asString else null
    }

    private fun errorMessage(t: Throwable): String =
        t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName

    private fun isConfigurationError(t: Throwable): Boolean {
        if (t is QqNotConfiguredException) return true
        val code = (t as? QqApiException)?.code ?: return false
        return code in setOf(10004, 10007, 100016)
    }

    private fun nextBackoff(current: Long): Long =
        (current * 2).coerceAtMost(MAX_BACKOFF_MS)

    /**
     * 等待重连退避；网络恢复（ConnectivityManager 回调）时用 nudge 立即打断等待。
     * 不取消/重建 job，避免新旧 socket 回调交叉。
     */
    private suspend fun awaitBackoff(ms: Long) {
        withTimeoutOrNull(ms) { retrySignal.receive() }
    }

    private data class QqConnectionClose(
        val code: Int? = null,
        val reason: String? = null,
        val failure: String? = null,
    )

    private companion object {
        const val TAG = "QqGateway"
        const val HANDSHAKE_TIMEOUT_MS = 30_000L
        const val INITIAL_BACKOFF_MS = 1_000L
        const val MAX_BACKOFF_MS = 30_000L
        const val CONFIG_BACKOFF_MS = 60_000L
        const val DEFAULT_HEARTBEAT_MS = 45_000L
        const val CLOSE_TOKEN_INVALID = 4004
        const val CLOSE_SESSION_INVALID = 4006
        const val CLOSE_BAD_INTENTS = 4013
        const val CLOSE_INTENTS_NOT_ALLOWED = 4014
        val AUTH_ERROR_CODES = setOf(11241, 11242, 40011027)
    }
}
