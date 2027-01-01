package com.yty.localagent.core.llm

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litertlm.BenchmarkInfo
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.ModelInfo
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.ai.edge.litertlm.ToolProvider
import com.yty.localagent.core.settings.AppSettingsStore
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.exp
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 进程内唯一的推理入口。
 *
 * LiteRT-LM 的 Engine / Conversation 不是线程安全的：initialize、流式回调、cancelProcess、
 * close 必须串行。这里用一个单线程 executor 承载全部原生调用，外部只通过 suspend 方法交互。
 * 一次性生成在 finally 里先 cancelProcess、等 flow 结束再 close；M6 的聊天会话则长期保留，
 * 只在切换/离开/取消/异常时关闭，见 [openChatSession] / [sendChatMessage]。
 */
class LocalLlm(
    context: Context,
    private val settings: AppSettingsStore,
) {

    private val cacheDir = File(context.applicationContext.cacheDir, CACHE_DIR).apply { mkdirs() }

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "local-llm").apply { isDaemon = true }
    }
    private val dispatcher = executor.asCoroutineDispatcher()

    private val gate = Mutex()
    private val _state = MutableStateFlow<LlmState>(LlmState.Idle)
    val state: StateFlow<LlmState> = _state.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    /** 本次真正初始化成功的模型能力；降级到纯文本时 vision=false。 */
    private val _modelCapabilities = MutableStateFlow<ModelCapabilities?>(null)
    val modelCapabilities: StateFlow<ModelCapabilities?> = _modelCapabilities.asStateFlow()

    // 只在 dispatcher 线程上读写（_state 除外）。
    private var engine: Engine? = null
    private var loadedModelPath: String? = null
    private var loadedBackend: BackendKind? = null
    private var loadedContextTokens: Int = 0
    private var loadedRequestedContextTokens: Int = 0
    private var activeConversation: Conversation? = null

    // 同一时间只允许一个 Agent 工具会话；普通生成/加载在会话期间会被拒绝。
    private var toolSessionConversation: Conversation? = null
    private var toolSessionId: Long = 0
    private var nextToolSessionId: Long = 0

    // 聊天页的长期会话。跨轮复用 KV cache；其它功能需要模型时关闭空闲聊天会话。
    private var chatConversation: Conversation? = null
    private var chatSessionId: Long = 0
    private var nextChatSessionId: Long = 0
    // 只在 chat 原生推理真正在跑时为 true；取消/完成回调在 native 线程，所以用原子量。
    private val chatInferenceActive = AtomicBoolean(false)
    private val chatCancelDeadlineMs = AtomicLong(0L)

    /**
     * 加载模型。后端与上下文长度来自设置页；加载过程不再由各功能页自动触发。
     * 进度是按上次加载耗时估算的平滑值（原生 initialize 没有进度回调）。
     */
    suspend fun load(model: ModelFile) = gate.withLock {
        val backend = settings.backend.value
        // 只读内存里的设置；模型元数据（可能是 GB 级文件）必须放到 dispatcher 线程再读。
        val requestedContextTokens = settings.contextTokens.value
        if (toolSessionConversation != null) throw LlmBusyException("Agent 正在使用模型")
        if (!model.file.isFile) {
            _state.value = LlmState.Failed("Model file not found: ${model.path}")
            return@withLock
        }
        if (engine != null && loadedModelPath == model.path && loadedBackend == backend &&
            loadedRequestedContextTokens == requestedContextTokens
        ) {
            _state.value = LlmState.Ready(
                model.name,
                backend,
                contextTokens = loadedContextTokens,
            )
            return@withLock
        }

        // 空闲聊天会话占着旧模型的 Conversation，重载引擎前必须先关。
        withContext(dispatcher) { closeEngineQuietly() }
        _modelCapabilities.value = null
        _state.value = LlmState.Loading(
            model.name,
            backend,
            LlmLoadPhase.PREPARING,
            PROGRESS_START,
        )

        val startedAt = SystemClock.elapsedRealtime()
        val expectedMillis = settings.lastLoadMillis(model.path, model.sizeBytes, backend)
            ?: if (backend == BackendKind.CPU) {
                DEFAULT_CPU_LOAD_MILLIS
            } else {
                DEFAULT_GPU_LOAD_MILLIS
            }
        try {
            val outcome = coroutineScope {
                val ticker = launch {
                    while (isActive) {
                        delay(PROGRESS_TICK_MILLIS)
                        val elapsed = SystemClock.elapsedRealtime() - startedAt
                        val eased = 1.0 - exp(-elapsed.toDouble() / expectedMillis)
                        _state.value = LlmState.Loading(
                            model.name,
                            backend,
                            LlmLoadPhase.LOADING,
                            (PROGRESS_FLOOR + eased * (PROGRESS_CEILING - PROGRESS_FLOOR))
                                .toFloat(),
                        )
                    }
                }
                try {
                    withContext(dispatcher) { loadEngine(model, backend) }
                } finally {
                    ticker.cancel()
                }
            }
            val elapsed = SystemClock.elapsedRealtime() - startedAt
            Log.i(
                TAG,
                "model ready in $elapsed ms on ${outcome.backend} " +
                    "(vision=${outcome.capabilities.vision}, context=${outcome.contextTokens})",
            )
            settings.recordLoadMillis(model.path, model.sizeBytes, backend, elapsed)
            // 先更新能力再切 Ready；UI 看到 Ready 时能力一定已就绪。
            _modelCapabilities.value = outcome.capabilities
            _state.value = LlmState.Ready(
                model.name,
                outcome.backend,
                outcome.fallbackReason,
                outcome.contextTokens,
            )
        } catch (e: CancellationException) {
            // 取消可能发生在 initialize 返回之后、状态落盘之前；不要留下 Loading 或半初始化的 Engine。
            withContext(NonCancellable + dispatcher) { closeEngineQuietly() }
            _modelCapabilities.value = null
            _state.value = LlmState.Idle
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "model load failed", e)
            _modelCapabilities.value = null
            _state.value = LlmState.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * 生成一轮回复。onChunk 在推理线程上被调用，只做 StateFlow 更新即可，不要碰 UI。
     * 返回时 conversation 已经关闭。
     */
    suspend fun generate(
        prompt: String,
        onChunk: (String) -> Unit,
    ): GenerationResult = gate.withLock {
        val currentEngine = engine ?: error("Model is not loaded")
        if (toolSessionConversation != null) throw LlmBusyException("Agent 正在使用模型")
        withContext(dispatcher) {
            closeChatConversationLocked()
            val conversation = currentEngine.createConversation(conversationConfig())
            activeConversation = conversation
            _isGenerating.value = true
            var cancelled = false
            var stats: GenerationStats? = null

            try {
                conversation.sendMessageAsync(prompt).collect { message ->
                    val chunk = message.contents.contents
                        .filterIsInstance<Content.Text>()
                        .joinToString(separator = "") { it.text }
                    if (chunk.isNotEmpty()) onChunk(chunk)
                }
                stats = readStats(conversation)
            } catch (e: CancellationException) {
                // 用户点取消时 cancelProcess() 会让 flow 以 CancellationException 结束；
                // 但如果是调用方协程自己被取消，就必须继续向上传播。
                currentCoroutineContext().ensureActive()
                cancelled = true
                stats = readStats(conversation)
            } finally {
                activeConversation = null
                _isGenerating.value = false
                closeConversation(conversation)
            }

            GenerationResult(cancelled = cancelled, stats = stats)
        }
    }

    /**
     * QQ 等后台通道的一轮多模态生成。历史由调用方按预算裁剪后传入，这里临时建一个
     * Conversation，生成完立即关闭；不需要长期占用聊天页的会话。
     *
     * 与聊天页互斥：进入前会关闭空闲的聊天会话（下一轮聊天页会自行重建）；
     * 如果聊天页正在生成，Mutex 会等它结束。取消/异常后原生会话一并关闭，调用方不需要 close。
     */
    suspend fun generateWithHistory(
        systemPrompt: String,
        history: List<LlmChatMessage>,
        text: String,
        imagePaths: List<String>,
        maxOutputTokens: Int = ChatLimits.MAX_OUTPUT_TOKENS,
        onChunk: (String) -> Unit = {},
    ): LlmChatReply = gate.withLock {
        val currentEngine = engine ?: error("Model is not loaded")
        if (toolSessionConversation != null) throw LlmBusyException("Agent 正在使用模型")
        if (text.isBlank() && imagePaths.isEmpty()) {
            throw IllegalArgumentException("Message is empty")
        }
        if (imagePaths.isNotEmpty() && _modelCapabilities.value?.vision != true) {
            throw IllegalStateException("Current model does not support image input")
        }
        withContext(dispatcher) {
            closeChatConversationLocked()
            val conversation = currentEngine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(systemPrompt),
                    initialMessages = history.mapNotNull { it.toNativeMessage() },
                    samplerConfig = SamplerConfig(
                        topK = 40,
                        topP = 0.95,
                        temperature = CHAT_TEMPERATURE,
                        seed = Random.nextInt(),
                    ),
                    maxOutputToken = maxOutputTokens,
                    thinkingConfig = ThinkingConfig(enableThinking = false),
                ),
            )
            _isGenerating.value = true
            try {
                streamEphemeral(conversation, text, imagePaths, onChunk)
            } finally {
                _isGenerating.value = false
                closeConversation(conversation)
            }
        }
    }

    /**
     * 一次性结构化输出：用 LLGuidance 约束 JSON schema，返回完整文本。
     * 阻塞调用放在单线程 dispatcher 上；M2 的批量摘要按 batch 串行执行。
     */
    suspend fun generateStructured(
        systemPrompt: String,
        prompt: String,
        schema: Map<String, Any?>,
        maxOutputTokens: Int = 1024,
    ): String = sendBlocking(
        systemPrompt = systemPrompt,
        prompt = prompt,
        responseFormat = ResponseFormat.json(schema),
        maxOutputTokens = maxOutputTokens,
        temperature = 0.2,
        seed = 0,
    )

    /**
     * 不启用约束解码的 JSON 文本兜底。部分后端/模型组合上 LLGuidance 可能初始化失败，
     * 这时仍可以用提示词要求模型输出 JSON，再由 SummaryResponseParser 解析。
     */
    suspend fun generateText(
        systemPrompt: String,
        prompt: String,
        maxOutputTokens: Int = 256,
        temperature: Double = 0.3,
        seed: Int = 0,
    ): String = sendBlocking(
        systemPrompt = systemPrompt,
        prompt = prompt,
        responseFormat = null,
        maxOutputTokens = maxOutputTokens,
        temperature = temperature,
        seed = seed,
    )

    suspend fun generateJsonText(
        systemPrompt: String,
        prompt: String,
        maxOutputTokens: Int = 1024,
    ): String = generateText(
        systemPrompt = systemPrompt,
        prompt = prompt,
        maxOutputTokens = maxOutputTokens,
        temperature = 0.2,
    )

    /**
     * 打开一个跨轮次的原生工具会话。automaticToolCalling 固定为 false：
     * 由上层执行工具、控制 5 轮/60 秒/用户输入，再通过 [LlmToolSession.sendToolResults] 回传。
     */
    suspend fun openToolSession(
        systemPrompt: String,
        tools: List<ToolProvider>,
        maxOutputTokens: Int = 512,
        temperature: Double = 0.2,
        automaticToolCalling: Boolean = false,
    ): LlmToolSession = gate.withLock {
        val currentEngine = engine ?: error("Model is not loaded")
        if (toolSessionConversation != null) throw LlmBusyException("已有一个 Agent 会话在运行")
        withContext(dispatcher) {
            closeChatConversationLocked()
            val conversation = currentEngine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(systemPrompt),
                    tools = tools,
                    automaticToolCalling = automaticToolCalling,
                    samplerConfig = SamplerConfig(
                        topK = 40,
                        topP = 0.95,
                        temperature = temperature,
                        seed = 0,
                    ),
                    maxOutputToken = maxOutputTokens,
                    thinkingConfig = ThinkingConfig(enableThinking = false),
                ),
            )
            toolSessionConversation = conversation
            toolSessionId = ++nextToolSessionId
            activeConversation = conversation
            LlmToolSession(this@LocalLlm, toolSessionId)
        }
    }

    internal suspend fun sendToolSession(
        sessionId: Long,
        text: String?,
        toolResults: List<LlmToolResult>?,
    ): LlmToolMessage = gate.withLock {
        val conversation = toolSessionConversation
        if (conversation == null || toolSessionId != sessionId) {
            throw IllegalStateException("Tool session is not active")
        }
        withContext(dispatcher) {
            val message = when {
                text != null -> conversation.sendMessage(text)
                toolResults != null -> conversation.sendMessage(
                    Message.tool(
                        Contents.of(
                            toolResults.map { result ->
                                Content.ToolResponse(result.name, result.response)
                            },
                        ),
                    ),
                )
                else -> error("Tool session input is empty")
            }
            LlmToolMessage(
                text = message.contents.contents
                    .filterIsInstance<Content.Text>()
                    .joinToString(separator = "") { it.text },
                toolCalls = message.toolCalls.map { call ->
                    LlmToolCall(name = call.name, arguments = call.arguments)
                },
            )
        }
    }

    internal suspend fun closeToolSession(sessionId: Long) {
        gate.withLock {
            if (toolSessionId != sessionId) return@withLock
            val conversation = toolSessionConversation
            toolSessionConversation = null
            toolSessionId = 0
            if (activeConversation === conversation) activeConversation = null
            if (conversation != null) {
                withContext(dispatcher) { closeConversation(conversation) }
            }
        }
    }

    /**
     * 打开（或替换）聊天页的原生会话。历史由上层用 [ChatContextPlanner] 裁剪好后传入；
     * 原生侧不负责预算判断，只负责把 `initialMessages` 渲染进 chat template。
     */
    suspend fun openChatSession(
        systemPrompt: String,
        history: List<LlmChatMessage>,
    ): LlmChatSessionHandle = gate.withLock {
        val currentEngine = engine ?: error("Model is not loaded")
        if (toolSessionConversation != null) throw LlmBusyException("Agent 正在使用模型")
        withContext(dispatcher) {
            closeChatConversationLocked()
            val nativeHistory = history.mapNotNull { it.toNativeMessage() }
            val conversation = currentEngine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(systemPrompt),
                    initialMessages = nativeHistory,
                    samplerConfig = SamplerConfig(
                        topK = 40,
                        topP = 0.95,
                        temperature = CHAT_TEMPERATURE,
                        // 重生成要给出不同结果，不能固定 seed；每开一次会话换一个。
                        seed = Random.nextInt(),
                    ),
                    maxOutputToken = ChatLimits.MAX_OUTPUT_TOKENS,
                    thinkingConfig = ThinkingConfig(enableThinking = false),
                ),
            )
            chatConversation = conversation
            chatSessionId = ++nextChatSessionId
            // 不写入 activeConversation：Gmail/探针的通用 cancel() 不能误取消长期聊天会话。
            LlmChatSessionHandle(
                id = chatSessionId,
                tokenCount = readTokenCount(conversation),
            )
        }
    }

    /**
     * 在已打开的聊天会话上发一轮。取消后原生会话状态不保证可继续使用，
     * 这里会主动关闭，下一次发送由上层重新打开。
     */
    suspend fun sendChatMessage(
        sessionId: Long,
        text: String,
        imagePaths: List<String>,
        onChunk: (String) -> Unit,
    ): LlmChatReply = gate.withLock {
        val conversation = chatConversation
        if (conversation == null || chatSessionId != sessionId) {
            throw ChatSessionNotActiveException("Chat session is not active")
        }
        if (toolSessionConversation != null) throw LlmBusyException("Agent 正在使用模型")
        if (text.isBlank() && imagePaths.isEmpty()) {
            throw IllegalArgumentException("Chat message is empty")
        }
        if (imagePaths.isNotEmpty() && _modelCapabilities.value?.vision != true) {
            // 兜底：UI 已禁用图片，但模型切换后不应把图片悄悄喂给纯文本引擎。
            throw IllegalStateException("Current model does not support image input")
        }

        _isGenerating.value = true
        try {
            val reply = withContext(dispatcher) {
                streamChat(conversation, text, imagePaths, onChunk)
            }
            if (reply.cancelled) {
                withContext(NonCancellable + dispatcher) { closeChatConversationLocked() }
            }
            reply
        } catch (e: CancellationException) {
            withContext(NonCancellable + dispatcher) { closeChatConversationLocked() }
            throw e
        } catch (e: Throwable) {
            withContext(NonCancellable + dispatcher) { closeChatConversationLocked() }
            throw e
        } finally {
            _isGenerating.value = false
        }
    }

    suspend fun closeChatSession(sessionId: Long) {
        gate.withLock {
            withContext(dispatcher) {
                if (chatSessionId == sessionId) closeChatConversationLocked()
            }
        }
    }

    /** 只发取消信号，不关会话；[sendChatMessage] 的终端回调返回后由它自己关闭。 */
    suspend fun cancelChat(sessionId: Long) {
        withContext(dispatcher) {
            if (chatSessionId != sessionId) return@withContext
            // 生成已经结束时不能再 cancelProcess：取消后的原生会话状态不保证可复用。
            if (!chatInferenceActive.get()) return@withContext
            chatCancelDeadlineMs.compareAndSet(
                0L,
                SystemClock.elapsedRealtime() + CANCEL_TERMINAL_TIMEOUT_MS,
            )
            chatConversation?.let { conversation ->
                runCatching { conversation.cancelProcess() }
                    .onFailure { Log.w(TAG, "chat cancelProcess failed", it) }
            }
        }
    }

    private suspend fun sendBlocking(
        systemPrompt: String,
        prompt: String,
        responseFormat: ResponseFormat?,
        maxOutputTokens: Int,
        temperature: Double,
        seed: Int,
    ): String = gate.withLock {
        val currentEngine = engine ?: error("Model is not loaded")
        if (toolSessionConversation != null) throw LlmBusyException("Agent 正在使用模型")
        withContext(dispatcher) {
            closeChatConversationLocked()
            val conversation = currentEngine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(systemPrompt),
                    samplerConfig = SamplerConfig(
                        topK = 40,
                        topP = 0.95,
                        temperature = temperature,
                        seed = seed,
                    ),
                    maxOutputToken = maxOutputTokens,
                    enableResponseFormat = responseFormat != null,
                    thinkingConfig = ThinkingConfig(enableThinking = false),
                ),
            )
            try {
                val response = conversation.sendMessage(
                    prompt,
                    responseFormat = responseFormat,
                )
                response.contents.contents
                    .filterIsInstance<Content.Text>()
                    .joinToString(separator = "") { it.text }
            } finally {
                closeConversation(conversation)
            }
        }
    }

    /** 只发取消信号；close 仍由 [generate] 的 finally 在 flow 结束后执行。 */
    suspend fun cancel() {
        withContext(dispatcher) {
            activeConversation?.let { conversation ->
                runCatching { conversation.cancelProcess() }
                    .onFailure { Log.w(TAG, "cancelProcess failed", it) }
            }
        }
    }

    suspend fun release() = gate.withLock {
        if (toolSessionConversation != null) throw LlmBusyException("Agent 正在使用模型")
        val closeFailure = withContext(dispatcher) {
            activeConversation?.let { conversation ->
                runCatching { conversation.cancelProcess() }
            }
            activeConversation = null
            closeEngineQuietly()
        }
        _modelCapabilities.value = null
        _state.value = if (closeFailure != null) {
            LlmState.Failed(closeFailure.message ?: closeFailure.javaClass.simpleName)
        } else {
            LlmState.Idle
        }
    }

    // ---------------------------------------------------------------- chat streaming

    private suspend fun streamChat(
        conversation: Conversation,
        text: String,
        imagePaths: List<String>,
        onChunk: (String) -> Unit,
    ): LlmChatReply {
        val contents = ArrayList<Content>()
        imagePaths.take(LlmLimits.MAX_NUM_IMAGES).forEach { path ->
            if (File(path).isFile) contents += Content.ImageFile(path)
        }
        if (text.isNotBlank()) contents += Content.Text(text)
        if (contents.isEmpty()) {
            throw IllegalArgumentException("Chat message has no usable text or image")
        }

        val result = StringBuilder()
        val done = CompletableDeferred<Unit>()
        val callbacksEnabled = AtomicBoolean(true)
        var cancelled = false
        var error: Throwable? = null
        val callback = object : MessageCallback {
            override fun onMessage(message: Message) {
                if (!callbacksEnabled.get()) return
                val chunk = message.contents.contents
                    .filterIsInstance<Content.Text>()
                    .joinToString(separator = "") { it.text }
                if (chunk.isNotEmpty()) {
                    result.append(chunk)
                    onChunk(chunk)
                }
            }

            override fun onDone() {
                chatInferenceActive.set(false)
                done.complete(Unit)
            }

            override fun onError(throwable: Throwable) {
                chatInferenceActive.set(false)
                if (throwable is CancellationException) {
                    cancelled = true
                } else {
                    error = throwable
                }
                done.complete(Unit)
            }
        }

        chatCancelDeadlineMs.set(0L)
        chatInferenceActive.set(true)
        try {
            conversation.sendMessageAsync(Message.user(Contents.of(contents)), callback)
            if (chatCancelDeadlineMs.get() != 0L) {
                // 停止请求恰好落在 native 启动之前：那次 cancelProcess 可能是空操作，这里补一次。
                runCatching { conversation.cancelProcess() }
                    .onFailure { Log.w(TAG, "chat cancelProcess failed", it) }
            }
            var timedOut = false
            while (!done.isCompleted) {
                val deadline = chatCancelDeadlineMs.get()
                val waitMs = if (deadline == 0L) {
                    CANCEL_POLL_MS
                } else {
                    val remaining = deadline - SystemClock.elapsedRealtime()
                    if (remaining <= 0) {
                        timedOut = true
                        break
                    }
                    minOf(remaining, CANCEL_POLL_MS)
                }
                withTimeoutOrNull(waitMs) { done.await() }
            }
            if (timedOut) {
                // 终端回调迟迟不来：保留已生成部分，关闭会话让 gate 释放；下轮从 DB 重建。
                callbacksEnabled.set(false)
                Log.w(TAG, "chat cancel timed out waiting for terminal callback")
                return LlmChatReply(
                    text = result.toString(),
                    cancelled = true,
                    tokenCount = null,
                )
            }
        } catch (e: CancellationException) {
            // 调用方协程被取消（例如 Activity 结束）：手动让原生推理停下，
            // 等终端回调后再返回，避免 close 与仍在跑的 native callback 抢锁。
            withContext(NonCancellable) {
                runCatching { conversation.cancelProcess() }
                    .onFailure { Log.w(TAG, "chat cancelProcess failed", it) }
                val finished = withTimeoutOrNull(CANCEL_TERMINAL_TIMEOUT_MS) { done.await() } != null
                if (!finished) {
                    callbacksEnabled.set(false)
                    Log.w(TAG, "chat cancel timed out waiting for terminal callback")
                }
            }
            throw e
        } finally {
            callbacksEnabled.set(false)
            chatInferenceActive.set(false)
            chatCancelDeadlineMs.set(0L)
        }

        error?.let { throw it }
        return LlmChatReply(
            text = result.toString(),
            cancelled = cancelled,
            tokenCount = readTokenCount(conversation),
        )
    }

    /** 一次性会话的发送与取消收尾；close 由调用方在 finally 做。 */
    private suspend fun streamEphemeral(
        conversation: Conversation,
        text: String,
        imagePaths: List<String>,
        onChunk: (String) -> Unit,
    ): LlmChatReply {
        val contents = ArrayList<Content>()
        imagePaths.take(LlmLimits.MAX_NUM_IMAGES).forEach { path ->
            if (File(path).isFile) contents += Content.ImageFile(path)
        }
        if (text.isNotBlank()) contents += Content.Text(text)
        if (contents.isEmpty()) {
            throw IllegalArgumentException("Message has no usable text or image")
        }

        val result = StringBuilder()
        val done = CompletableDeferred<Unit>()
        val callbacksEnabled = AtomicBoolean(true)
        var cancelled = false
        var error: Throwable? = null
        val callback = object : MessageCallback {
            override fun onMessage(message: Message) {
                if (!callbacksEnabled.get()) return
                val chunk = message.contents.contents
                    .filterIsInstance<Content.Text>()
                    .joinToString(separator = "") { it.text }
                if (chunk.isNotEmpty()) {
                    result.append(chunk)
                    onChunk(chunk)
                }
            }

            override fun onDone() {
                done.complete(Unit)
            }

            override fun onError(throwable: Throwable) {
                if (throwable is CancellationException) {
                    cancelled = true
                } else {
                    error = throwable
                }
                done.complete(Unit)
            }
        }

        try {
            conversation.sendMessageAsync(Message.user(Contents.of(contents)), callback)
            done.await()
        } catch (e: CancellationException) {
            // 服务停止/超时触发取消：先等终端回调，再让调用方 close，避免和 native 抢锁。
            withContext(NonCancellable) {
                runCatching { conversation.cancelProcess() }
                    .onFailure { Log.w(TAG, "ephemeral cancelProcess failed", it) }
                val finished = withTimeoutOrNull(CANCEL_TERMINAL_TIMEOUT_MS) { done.await() } != null
                if (!finished) {
                    callbacksEnabled.set(false)
                    Log.w(TAG, "ephemeral cancel timed out waiting for terminal callback")
                }
            }
            throw e
        } finally {
            callbacksEnabled.set(false)
        }
        error?.let { throw it }
        return LlmChatReply(
            text = result.toString(),
            cancelled = cancelled,
            tokenCount = readTokenCount(conversation),
        )
    }

    private fun LlmChatMessage.toNativeMessage(): Message? {
        if (role == LlmChatRole.ASSISTANT) {
            return text.takeIf { it.isNotBlank() }?.let { Message.model(it) }
        }
        // 历史回放时只把当前模型真正支持的图片传回去；纯文本模型下留占位。
        val supportsVision = _modelCapabilities.value?.vision == true
        val images = if (supportsVision) {
            imagePaths.take(LlmLimits.MAX_NUM_IMAGES).filter { File(it).isFile }
        } else {
            emptyList()
        }
        val body = when {
            text.isNotBlank() -> text
            images.isNotEmpty() -> null
            // 图片文件被外部删除时仍保留一条 user 消息，避免历史里出现没有 user 的 assistant。
            else -> MISSING_IMAGE_MARKER
        }
        // 官方示例把图片放在文本前面；顺序不对不会报错，但可能降低视觉定位质量。
        val contents = buildList<Content> {
            images.forEach { add(Content.ImageFile(it)) }
            if (body != null) add(Content.Text(body))
        }
        return Message.user(Contents.of(contents))
    }

    private fun readTokenCount(conversation: Conversation): Int? =
        runCatching { conversation.getTokenCount() }.getOrNull()?.takeIf { it > 0 }

    /** 必须在 dispatcher 线程上调用。 */
    private fun closeChatConversationLocked() {
        val conversation = chatConversation ?: return
        chatConversation = null
        chatSessionId = 0
        if (activeConversation === conversation) activeConversation = null
        closeConversation(conversation)
    }

    // ---------------------------------------------------------------- engine lifecycle

    /** 必须在 dispatcher 线程上调用；先尝试视觉，再退到 CPU 纯文本。 */
    private fun loadEngine(model: ModelFile, desired: BackendKind): ModelLoadOutcome {
        val declared = readCapabilities(model)
        // 设置档位按模型声明的最大上下文截断；实际生效值写进 Ready.contextTokens。
        val requested = settings.contextTokens.value
        val contextTokens = if (declared.modelMaxContextTokens > 0) {
            requested.coerceAtMost(declared.modelMaxContextTokens)
        } else {
            requested
        }
        var previousFailure: Throwable? = null
        val attempts = engineAttempts(desired, declared)
        for ((index, attempt) in attempts.withIndex()) {
            try {
                val newEngine = initializeEngine(model, attempt, contextTokens)
                engine = newEngine
                loadedModelPath = model.path
                loadedBackend = attempt.backend
                loadedContextTokens = contextTokens
                loadedRequestedContextTokens = requested
                return ModelLoadOutcome(
                    backend = attempt.backend,
                    capabilities = declared.copy(vision = declared.vision && attempt.vision),
                    contextTokens = contextTokens,
                    fallbackReason = if (index == 0) {
                        null
                    } else {
                        previousFailure?.message ?: previousFailure?.javaClass?.simpleName
                    },
                )
            } catch (e: Throwable) {
                Log.w(TAG, "engine init failed: backend=${attempt.backend} vision=${attempt.vision}", e)
                previousFailure = e
                closeEngineQuietly()
            }
        }
        throw previousFailure ?: IllegalStateException("No engine configuration was attempted")
    }

    private fun engineAttempts(
        desired: BackendKind,
        declared: ModelCapabilities,
    ): List<EngineAttempt> {
        val attempts = ArrayList<EngineAttempt>()
        if (declared.vision) {
            attempts += EngineAttempt(desired, vision = true)
            if (desired == BackendKind.GPU) {
                attempts += EngineAttempt(BackendKind.CPU, vision = true)
            }
        } else if (desired == BackendKind.GPU) {
            attempts += EngineAttempt(BackendKind.GPU, vision = false)
        }
        attempts += EngineAttempt(BackendKind.CPU, vision = false)
        return attempts.distinct()
    }

    private fun readCapabilities(model: ModelFile): ModelCapabilities = runCatching {
        ModelInfo.from(model.path).use { info ->
            val modalities = info.inputModalities()
            ModelCapabilities(
                vision = modalities.vision,
                audio = modalities.audio,
                modelMaxContextTokens = info.maxContextTokens(),
            )
        }
    }.onFailure {
        Log.w(TAG, "model capability read failed", it)
    }.getOrDefault(ModelCapabilities())

    /** 初始化并发起一次 Conversation 校验，避免第一次点生成才暴露配置问题。 */
    @OptIn(ExperimentalApi::class)
    private fun initializeEngine(
        model: ModelFile,
        attempt: EngineAttempt,
        contextTokens: Int,
    ): Engine {
        // 不开这个开关，getBenchmarkInfo() 会直接抛 "Benchmark is not enabled"。
        // 它必须在 Engine 初始化前设置；M0 探针依赖它拿 decode tok/s。
        ExperimentalFlags.enableBenchmark = true
        val backend = attempt.backend.toBackend()
        val config = EngineConfig(
            modelPath = model.path,
            backend = backend,
            visionBackend = if (attempt.vision) attempt.backend.toBackend() else null,
            maxNumTokens = contextTokens,
            maxNumImages = if (attempt.vision) LlmLimits.MAX_NUM_IMAGES else null,
            cacheDir = cacheDir.absolutePath,
        )
        val newEngine = Engine(config)
        // initialize 失败时不能 close（Engine.close() 会抛 "not initialized"），让它随进程释放。
        newEngine.initialize()
        try {
            newEngine.createConversation(conversationConfig()).use { }
        } catch (e: Throwable) {
            runCatching { newEngine.close() }
            throw e
        }
        return newEngine
    }

    private fun closeEngineQuietly(): Throwable? {
        closeChatConversationLocked()
        val current = engine
        engine = null
        loadedModelPath = null
        loadedBackend = null
        loadedContextTokens = 0
        loadedRequestedContextTokens = 0
        if (current == null) return null
        return runCatching { current.close() }.onFailure {
            Log.w(TAG, "engine close failed", it)
        }.exceptionOrNull()
    }

    private fun closeConversation(conversation: Conversation) {
        runCatching { conversation.close() }
            .onFailure { Log.w(TAG, "conversation close failed", it) }
    }

    @OptIn(ExperimentalApi::class)
    private fun readStats(conversation: Conversation): GenerationStats? = runCatching {
        val benchmark: BenchmarkInfo = conversation.getBenchmarkInfo()
        GenerationStats(
            engineInitSeconds = benchmark.initTimeInSecond,
            timeToFirstTokenSeconds = benchmark.timeToFirstTokenInSecond,
            prefillTokenCount = benchmark.lastPrefillTokenCount,
            decodeTokenCount = benchmark.lastDecodeTokenCount,
            prefillTokensPerSecond = benchmark.lastPrefillTokensPerSecond,
            decodeTokensPerSecond = benchmark.lastDecodeTokensPerSecond,
            conversationTokenCount = conversation.getTokenCount(),
        )
    }.onFailure { Log.w(TAG, "benchmark read failed", it) }.getOrNull()

    private fun conversationConfig() = ConversationConfig(
        systemInstruction = Contents.of(SYSTEM_PROMPT),
        samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.3),
        maxOutputToken = MAX_OUTPUT_TOKENS,
        // Qwen3 的 litertlm 文件默认开 thinking，512 输出预算会被推理过程吃光。
        // 探针只要一句中文回答，显式关掉；M2 再按任务决定是否打开。
        thinkingConfig = ThinkingConfig(enableThinking = false),
    )

    private data class EngineAttempt(
        val backend: BackendKind,
        val vision: Boolean,
    )

    private data class ModelLoadOutcome(
        val backend: BackendKind,
        val capabilities: ModelCapabilities,
        val contextTokens: Int,
        val fallbackReason: String?,
    )

    private companion object {
        const val TAG = "LocalLlm"
        const val CACHE_DIR = "litert-lm"
        const val MAX_OUTPUT_TOKENS = 512
        const val CHAT_TEMPERATURE = 0.7
        const val CANCEL_TERMINAL_TIMEOUT_MS = 20_000L
        const val CANCEL_POLL_MS = 500L
        const val MISSING_IMAGE_MARKER = "[image omitted]"
        const val PROGRESS_START = 0.02f
        const val PROGRESS_FLOOR = 0.06f
        const val PROGRESS_CEILING = 0.92f
        const val PROGRESS_TICK_MILLIS = 120L
        const val DEFAULT_GPU_LOAD_MILLIS = 12_000L
        const val DEFAULT_CPU_LOAD_MILLIS = 25_000L
        const val SYSTEM_PROMPT =
            "你是 LocalAgent，一个完全运行在 Android 手机本地的助手。回答准确、简洁，默认使用中文。"
    }
}
