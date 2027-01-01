package com.yty.localagent.data.qq

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.PowerManager
import android.util.Log
import com.google.gson.JsonElement
import com.yty.localagent.core.llm.BackendKind
import com.yty.localagent.core.llm.ChatLimits
import com.yty.localagent.core.llm.LlmBusyException
import com.yty.localagent.core.llm.LlmChatReply
import com.yty.localagent.core.llm.LlmLimits
import com.yty.localagent.core.llm.LlmState
import com.yty.localagent.core.llm.LocalLlm
import com.yty.localagent.core.llm.ModelStore
import com.yty.localagent.data.chat.ChatImageStore
import com.yty.localagent.domain.chat.ChatContextPlanner
import com.yty.localagent.domain.chat.ChatMessage
import com.yty.localagent.domain.chat.ChatMessageStatus
import com.yty.localagent.domain.chat.ChatRole
import com.yty.localagent.domain.qq.QqHistoryMessage
import com.yty.localagent.domain.qq.QqIdentityGuard
import com.yty.localagent.domain.qq.QqMessageSplitter
import com.yty.localagent.domain.qq.QqPrompt
import com.yty.localagent.domain.qq.QqReplyCleaner
import com.yty.localagent.domain.qq.QqReplyLimiter
import com.yty.localagent.domain.qq.QqScene
import com.yty.localagent.domain.qq.QqTextSanitizer
import com.yty.localagent.domain.qq.QqTranscript
import java.io.File
import java.io.IOException
import java.util.LinkedHashMap
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

class QqModelUnavailableException(message: String) : IllegalStateException(message)

/**
 * QQ 机器人的进程内运行时：token/网关、入站队列、限频、图片、LocalLlm、QQ 回复。
 * 由 QqBotService 创建和停止；状态只写 [QqBotStatusStore]，日志不打印消息内容。
 */
class QqBotRuntime(
    context: Context,
    private val scope: CoroutineScope,
    private val settings: QqSettingsStore,
    private val credentials: QqCredentialStore,
    private val repository: QqRepository,
    private val imageStore: ChatImageStore,
    private val localLlm: LocalLlm,
    private val modelStore: ModelStore,
    private val statusStore: QqBotStatusStore,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val appContext = context.applicationContext
    private val apiClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .build()
    private val wsClient = apiClient.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private val api = QqApi(apiClient)
    private val tokenProvider = QqAccessTokenProvider(api, settings, credentials, now)
    private val limiter = QqReplyLimiter(now)
    private val inbound = Channel<QqInboundEvent>(QUEUE_CAPACITY)
    private val attachmentDir = File(appContext.cacheDir, "qq_attachments")
    private val wakeLock = appContext.getSystemService(PowerManager::class.java)
        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "localagent:qq")
        ?.apply { setReferenceCounted(false) }

    private val gateway = QqGatewayClient(
        wsClient = wsClient,
        api = api,
        tokenProvider = tokenProvider,
        scope = scope,
        listener = object : QqGatewayClient.Listener {
            override fun onConnecting() {
                if (stopped.get()) return
                statusStore.update {
                    it.copy(connection = QqConnectionState.CONNECTING, lastError = null)
                }
            }

            override fun onConnected() {
                if (stopped.get()) return
                statusStore.update {
                    it.copy(connection = QqConnectionState.CONNECTED, lastError = null)
                }
            }

            override fun onDisconnected(message: String) {
                if (stopped.get()) return
                statusStore.update {
                    it.copy(connection = QqConnectionState.ERROR, lastError = message)
                }
            }

            override fun onEvent(eventName: String, data: JsonElement) {
                handleGatewayEvent(eventName, data)
            }
        },
    )

    private var workerJob: Job? = null
    private var preloadJob: Job? = null
    private val stopped = java.util.concurrent.atomic.AtomicBoolean(false)
    private var started = false
    private val recentIdsLock = Any()
    private val recentIds = object : LinkedHashMap<String, Long>(128, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
            size > MAX_RECENT_IDS
    }
    private val connectivityManager = appContext.getSystemService(ConnectivityManager::class.java)
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (stopped.get()) return
            Log.i(TAG, "network available")
            gateway.nudge()
        }

        override fun onLost(network: Network) {
            Log.i(TAG, "network lost")
        }
    }

    fun start() {
        if (started) return
        started = true
        stopped.set(false)
        statusStore.update {
            it.copy(
                connection = QqConnectionState.CONNECTING,
                lastError = null,
                modelError = null,
            )
        }
        workerJob = scope.launch { runWorker() }
        preloadJob = scope.launch { preloadModel() }
        gateway.start()
        runCatching { connectivityManager?.registerDefaultNetworkCallback(networkCallback) }
            .onFailure { Log.w(TAG, "network callback registration failed (${it.javaClass.simpleName})") }
        Log.i(TAG, "runtime started")
    }

    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        runCatching { connectivityManager?.unregisterNetworkCallback(networkCallback) }
        gateway.stop()
        inbound.close()
        workerJob?.cancel()
        workerJob = null
        preloadJob?.cancel()
        preloadJob = null
        releaseWakeLock()
        runCatching { apiClient.dispatcher.executorService.shutdown() }
        runCatching { wsClient.dispatcher.executorService.shutdown() }
        runCatching { apiClient.connectionPool.evictAll() }
        runCatching { wsClient.connectionPool.evictAll() }
        Log.i(TAG, "runtime stopped")
    }

    /** 服务收到“重新连接”或屏幕亮起等信号时调用；只打断重连退避，不重建连接对象。 */
    fun requestReconnect() {
        if (!stopped.get()) gateway.nudge()
    }

    private fun handleGatewayEvent(eventName: String, data: JsonElement) {
        if (stopped.get()) return
        val event = QqInboundEventParser.parse(eventName, data) ?: return
        if (event.fromBot) return
        val current = now()
        statusStore.update { it.copy(lastEventAt = current) }
        val dedupeKey = "${event.scene.name}:${event.messageId}"
        val duplicate = synchronized(recentIdsLock) {
            val seenAt = recentIds[dedupeKey]
            if (seenAt != null && current - seenAt < DEDUPE_TTL_MS) {
                true
            } else {
                recentIds[dedupeKey] = current
                false
            }
        }
        if (duplicate) {
            statusStore.update {
                it.copy(
                    duplicates = it.duplicates + 1,
                    lastSkip = QqSkipReason.DUPLICATE,
                )
            }
            return
        }
        // 限频在入站时判定：一条消息算一次回复配额，即使模型生成较慢，
        // 同一分钟内涌入的刷屏消息也会在第 N 条之后被丢弃，而不是排队到下一分钟。
        if (!limiter.allow(
                conversationKey(event.scene, event.targetOpenId),
                settings.replyLimitPerMinute(),
            )
        ) {
            statusStore.update {
                it.copy(
                    droppedRateLimit = it.droppedRateLimit + 1,
                    lastSkip = QqSkipReason.RATE_LIMIT,
                )
            }
            return
        }
        val result = inbound.trySend(event)
        if (result.isFailure) {
            statusStore.update {
                it.copy(
                    droppedQueueFull = it.droppedQueueFull + 1,
                    lastSkip = QqSkipReason.QUEUE_FULL,
                )
            }
        }
    }

    private suspend fun runWorker() {
        for (event in inbound) {
            if (stopped.get() || !settings.enabled()) break
            try {
                processEvent(event)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 不把用户消息或 secret 写进日志；状态页显示技术错误供排查。
                Log.w(TAG, "QQ turn failed (${e.javaClass.simpleName})")
                statusStore.update {
                    it.copy(
                        lastError = errorMessage(e),
                        lastSkip = QqSkipReason.GENERATION_FAILED,
                    )
                }
            }
        }
    }

    private suspend fun preloadModel() {
        try {
            loadSelectedModel()
            statusStore.update { it.copy(modelError = null) }
        } catch (e: LlmBusyException) {
            // 聊天/邮件 Agent 正在用模型；等 QQ 收到消息时再试。
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            statusStore.update { it.copy(modelError = errorMessage(e)) }
        }
    }

    private suspend fun loadSelectedModel() {
        val selected = withContext(Dispatchers.IO) { modelStore.selectedModel() }
            ?: throw QqModelUnavailableException("No model selected")
        localLlm.load(selected, BackendKind.GPU)
        val state = localLlm.state.value
        if (state !is LlmState.Ready) {
            throw QqModelUnavailableException(
                (state as? LlmState.Failed)?.message ?: "Model is not ready",
            )
        }
    }

    private suspend fun ensureModelForTurn() {
        var busyAttempts = 0
        while (true) {
            try {
                loadSelectedModel()
                statusStore.update { it.copy(modelError = null) }
                return
            } catch (e: LlmBusyException) {
                busyAttempts++
                if (busyAttempts > MAX_BUSY_RETRIES) {
                    val message = "Model is busy with another task"
                    statusStore.update {
                        it.copy(
                            modelError = message,
                            lastSkip = QqSkipReason.MODEL_BUSY,
                        )
                    }
                    throw QqModelUnavailableException(message)
                }
                delay(BUSY_RETRY_DELAY_MS)
            } catch (e: QqModelUnavailableException) {
                statusStore.update {
                    it.copy(
                        modelError = errorMessage(e),
                        lastSkip = QqSkipReason.MODEL_UNAVAILABLE,
                    )
                }
                throw e
            }
        }
    }

    private suspend fun processEvent(event: QqInboundEvent) {
        if (stopped.get() || !settings.enabled()) return
        val externalId = "${event.scene.name}:${event.messageId}"
        if (repository.hasExternalId(externalId)) {
            statusStore.update {
                it.copy(
                    duplicates = it.duplicates + 1,
                    lastSkip = QqSkipReason.DUPLICATE,
                )
            }
            return
        }
        acquireWakeLock()
        var conversationId: Long? = null
        val persona = settings.persona()
        val customPersona = !QqPrompt.isDefaultPersona(persona)
        val customIdentity = if (customPersona) QqPrompt.customIdentity(persona) else null
        if (customPersona) {
            Log.i(TAG, "custom persona active, identityResolved=${customIdentity != null}")
        }
        try {
            ensureModelForTurn()
            val conversation = repository.findOrCreateConversation(
                scene = event.scene,
                targetOpenId = event.targetOpenId,
                peerNickname = event.senderNickname,
                now = now(),
            )
            conversationId = conversation.id
            val prior = repository.messages(conversation.id)

            val requestedImages = event.images.take(MAX_IMAGES_PER_MESSAGE)
            val downloadedImages = downloadImages(requestedImages)
            val failedImages = requestedImages.size - downloadedImages.size
            val extraImages = event.images.size - requestedImages.size
            val vision = localLlm.modelCapabilities.value?.vision == true

            val rawText = event.text
            val storedText = when {
                rawText.isNotBlank() -> rawText
                event.images.isNotEmpty() -> "[image]"
                event.hasUnsupportedAttachments -> "[attachment]"
                else -> "[empty]"
            }
            val userMessageId = repository.addUserMessage(
                conversationId = conversation.id,
                text = storedText,
                imagePaths = downloadedImages,
                senderNickname = event.senderNickname,
                externalId = externalId,
                now = now(),
            )
            if (userMessageId < 0) {
                deleteImages(downloadedImages)
                statusStore.update {
                    it.copy(
                        duplicates = it.duplicates + 1,
                        lastSkip = QqSkipReason.DUPLICATE,
                    )
                }
                return
            }

            val hasImages = event.images.isNotEmpty()
            val imageOnly = rawText.isBlank() && hasImages
            val unsupportedOnly = rawText.isBlank() && !hasImages && event.hasUnsupportedAttachments
            val noContent = rawText.isBlank() && !hasImages && !event.hasUnsupportedAttachments

            val fixedReply = when {
                unsupportedOnly -> "目前只能理解文字和图片，语音、视频和文件暂时还不行。"
                imageOnly && !vision -> "当前模型还不能识别图片，请先用文字描述。"
                imageOnly && downloadedImages.isEmpty() -> "图片读取失败了，请再发一次。"
                else -> null
            }
            if (fixedReply != null) {
                deliverReply(conversation.id, event, fixedReply)
                return
            }

            val effectiveImages = if (vision) downloadedImages else emptyList()
            val omittedImages = when {
                !vision -> event.images.size
                else -> failedImages + extraImages
            }
            val imageNote = if (omittedImages > 0) "\n[image omitted]" else ""
            val baseText = if (noContent) {
                if (event.scene == QqScene.GROUP) {
                    "用户只@了你，没有说具体内容，请简短回应。"
                } else {
                    "用户发来一个空消息，请简短回应。"
                }
            } else {
                storedText
            }
            val modelText = baseText + imageNote
            val systemOverhead = qqSystemOverhead(event.scene, persona)
            val inputTokens = ChatContextPlanner.estimateTokens(modelText) +
                ChatContextPlanner.MESSAGE_OVERHEAD_TOKENS +
                effectiveImages.size * ChatContextPlanner.IMAGE_TOKEN_ESTIMATE
            if (inputTokens + systemOverhead + QQ_TRANSCRIPT_OVERHEAD_TOKENS +
                QQ_MAX_OUTPUT_TOKENS > LlmLimits.MAX_CONTEXT_TOKENS
            ) {
                statusStore.update { it.copy(lastSkip = QqSkipReason.TOO_LONG) }
                deliverReply(
                    conversation.id,
                    event,
                    "这条消息太长了，当前本机上下文放不下，请缩短后再试。",
                )
                return
            }

            val history = buildHistory(prior, event.scene, conversation.id)
            val plan = ChatContextPlanner.plan(
                priorMessages = history,
                incomingText = modelText,
                incomingImagePaths = effectiveImages,
                maxContextTokens = LlmLimits.MAX_CONTEXT_TOKENS,
                maxOutputTokens = QQ_MAX_OUTPUT_TOKENS,
                overheadTokens = systemOverhead + QQ_TRANSCRIPT_OVERHEAD_TOKENS,
                maxImagesInContext = LlmLimits.MAX_NUM_IMAGES,
                supportsVision = vision,
            )
            val systemPrompt = QqPrompt.system(event.scene, plan.trimmed, persona)
            // 不依赖 initialMessages 回放：把历史明确放进当前轮，Gemma4 真机上更可靠。
            val fullPrompt = QqTranscript.build(
                entries = plan.entries,
                currentText = modelText,
            )
            val reply = generateReply(
                systemPrompt = systemPrompt,
                modelText = fullPrompt,
                imagePaths = effectiveImages,
            ) ?: return
            if (reply.cancelled) {
                statusStore.update { it.copy(lastError = "QQ generation cancelled") }
                return
            }
            val replyText = reply.text.trim()
            if (replyText.isEmpty()) {
                statusStore.update { it.copy(lastSkip = QqSkipReason.EMPTY_REPLY) }
                return
            }
            // 身份类问题如果模型仍然自称 Gemma/Google 等基础模型，直接改写成产品身份。
            val finalReplyText = QqIdentityGuard.maybeRewrite(
                userText = rawText,
                reply = replyText,
                identityName = if (customPersona) customIdentity?.name else QqPrompt.IDENTITY_NAME,
                fallbackAnswer = if (customPersona) customIdentity?.answer else null,
            )
            if (finalReplyText != replyText) {
                Log.i(TAG, "identity fallback rewritten")
            }
            deliverReply(conversation.id, event, finalReplyText)
        } catch (e: CancellationException) {
            throw e
        } catch (e: QqModelUnavailableException) {
            statusStore.update { it.copy(lastError = errorMessage(e)) }
        } catch (e: Exception) {
            statusStore.update {
                it.copy(
                    lastError = errorMessage(e),
                    lastSkip = QqSkipReason.GENERATION_FAILED,
                )
            }
        } finally {
            conversationId?.let { id ->
                runCatching { repository.prune(id, MAX_STORED_MESSAGES) }
            }
            releaseWakeLock()
        }
    }

    private suspend fun generateReply(
        systemPrompt: String,
        modelText: String,
        imagePaths: List<String>,
    ): LlmChatReply? {
        var busyAttempts = 0
        var reloadAttempts = 0
        while (true) {
            try {
                val reply = withTimeoutOrNull(GENERATION_TIMEOUT_MS) {
                    localLlm.generateWithHistory(
                        systemPrompt = systemPrompt,
                        history = emptyList(),
                        text = modelText,
                        imagePaths = imagePaths,
                        maxOutputTokens = QQ_MAX_OUTPUT_TOKENS,
                    )
                }
                if (reply == null) {
                    statusStore.update {
                        it.copy(
                            lastError = "QQ generation timed out",
                            lastSkip = QqSkipReason.GENERATION_FAILED,
                        )
                    }
                }
                return reply
            } catch (e: LlmBusyException) {
                busyAttempts++
                if (busyAttempts > MAX_BUSY_RETRIES) {
                    statusStore.update {
                        it.copy(
                            modelError = "Model is busy with another task",
                            lastSkip = QqSkipReason.MODEL_BUSY,
                        )
                    }
                    throw QqModelUnavailableException("Model is busy with another task")
                }
                delay(BUSY_RETRY_DELAY_MS)
            } catch (e: IllegalStateException) {
                if (e.message?.contains("Model is not loaded") == true && reloadAttempts < 2) {
                    reloadAttempts++
                    ensureModelForTurn()
                } else {
                    throw e
                }
            }
        }
    }

    private suspend fun deliverReply(
        conversationId: Long,
        event: QqInboundEvent,
        replyText: String,
    ) {
        val cleaned = QqReplyCleaner.clean(
            reply = replyText,
            userText = event.text,
            senderNickname = event.senderNickname,
        )
        val sanitized = QqTextSanitizer.sanitize(cleaned).trim()
        val chunks = QqMessageSplitter.split(sanitized)
        if (chunks.isEmpty()) {
            statusStore.update { it.copy(lastSkip = QqSkipReason.EMPTY_REPLY) }
            return
        }
        try {
            chunks.forEachIndexed { index, chunk ->
                sendChunk(event, chunk, index + 1)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            statusStore.update {
                it.copy(
                    lastError = errorMessage(e),
                    lastSkip = QqSkipReason.SEND_FAILED,
                )
            }
            return
        }
        repository.addAssistantMessage(
            conversationId = conversationId,
            text = chunks.joinToString("\n"),
            now = now(),
        )
        statusStore.update { it.copy(lastReplyAt = now(), lastError = null) }
    }

    private suspend fun sendChunk(event: QqInboundEvent, content: String, msgSeq: Int) {
        var authRetried = false
        var networkRetried = false
        while (true) {
            try {
                val token = tokenProvider.accessToken(forceRefresh = authRetried)
                when (event.scene) {
                    QqScene.GROUP -> api.sendGroupMessage(
                        accessToken = token,
                        groupOpenId = event.targetOpenId,
                        content = content,
                        msgId = event.messageId,
                        msgSeq = msgSeq,
                    )
                    QqScene.C2C -> api.sendC2cMessage(
                        accessToken = token,
                        userOpenId = event.targetOpenId,
                        content = content,
                        msgId = event.messageId,
                        msgSeq = msgSeq,
                    )
                }
                return
            } catch (e: QqApiException) {
                // 同 msg_id+msg_seq 的重复请求说明之前那次其实已送达；不要当失败。
                if (e.code == ERROR_DUPLICATE_MESSAGE) return
                if (!authRetried && (e.isAuthFailure || e.code in AUTH_ERROR_CODES)) {
                    authRetried = true
                    tokenProvider.invalidate()
                    continue
                }
                throw e
            } catch (e: IOException) {
                if (!networkRetried) {
                    networkRetried = true
                    continue
                }
                throw e
            }
        }
    }

    private suspend fun downloadImages(attachments: List<QqAttachment>): List<String> {
        if (attachments.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            attachmentDir.mkdirs()
            val imported = ArrayList<String>(attachments.size)
            for (attachment in attachments) {
                val temp = File(attachmentDir, "download-${UUID.randomUUID()}.img")
                try {
                    api.downloadAttachment(attachment.url, temp, MAX_IMAGE_BYTES)
                    imported += imageStore.importFile(temp)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // URL 带签名参数，不能进日志；图片失败只影响当前这一张。
                    Log.w(TAG, "QQ image download failed (${e.javaClass.simpleName})")
                } finally {
                    temp.delete()
                }
            }
            imported
        }
    }

    private suspend fun deleteImages(paths: List<String>) {
        if (paths.isEmpty()) return
        withContext(Dispatchers.IO) { imageStore.deleteAll(paths) }
    }

    private fun buildHistory(
        messages: List<QqHistoryMessage>,
        scene: QqScene,
        conversationId: Long,
    ): List<ChatMessage> = messages.map { message ->
        val text = if (scene == QqScene.GROUP && message.role == ChatRole.USER) {
            message.senderNickname?.takeIf { it.isNotBlank() }
                ?.let { "$it：${message.text}" }
                ?: message.text
        } else {
            message.text
        }
        ChatMessage(
            id = message.id,
            conversationId = conversationId,
            role = message.role,
            text = text,
            imagePaths = message.imagePaths.filter { imageStore.exists(it) },
            createdAt = message.createdAt,
            status = ChatMessageStatus.COMPLETE,
            tokenCount = null,
        )
    }

    private fun qqSystemOverhead(scene: QqScene, persona: String): Int = maxOf(
        ChatContextPlanner.estimateTokens(QqPrompt.system(scene, false, persona)),
        ChatContextPlanner.estimateTokens(QqPrompt.system(scene, true, persona)),
    ) + ChatLimits.TEMPLATE_OVERHEAD_TOKENS

    private fun conversationKey(scene: QqScene, targetOpenId: String): String =
        "${scene.name.lowercase()}:$targetOpenId"

    private fun acquireWakeLock() {
        runCatching { wakeLock?.acquire(WAKE_LOCK_TIMEOUT_MS) }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock.release()
        }
    }

    private fun errorMessage(t: Throwable): String =
        t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName

    private companion object {
        const val TAG = "QqBot"
        const val QUEUE_CAPACITY = 16
        const val MAX_STORED_MESSAGES = 50
        const val MAX_IMAGES_PER_MESSAGE = 2
        const val MAX_IMAGE_BYTES = 20L * 1024 * 1024
        const val QQ_MAX_OUTPUT_TOKENS = 512
        const val QQ_TRANSCRIPT_OVERHEAD_TOKENS = 160
        const val GENERATION_TIMEOUT_MS = 300_000L
        const val BUSY_RETRY_DELAY_MS = 5_000L
        const val MAX_BUSY_RETRIES = 24
        const val MAX_RECENT_IDS = 512
        const val DEDUPE_TTL_MS = 10 * 60 * 1000L
        const val WAKE_LOCK_TIMEOUT_MS = 10 * 60 * 1000L
        const val ERROR_DUPLICATE_MESSAGE = 40054005
        val AUTH_ERROR_CODES = setOf(11241, 11242, 40011027)
    }
}
