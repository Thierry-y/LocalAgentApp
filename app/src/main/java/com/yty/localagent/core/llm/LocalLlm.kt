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
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.ai.edge.litertlm.ToolProvider
import java.io.File
import java.util.concurrent.Executors
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 进程内唯一的推理入口。
 *
 * LiteRT-LM 的 Engine / Conversation 不是线程安全的：initialize、流式回调、cancelProcess、
 * close 必须串行。这里用一个单线程 executor 承载全部原生调用，外部只通过 suspend 方法交互。
 * 关闭顺序固定为「先 cancelProcess，等 flow 结束，再 close」——见 [generate] 的 finally。
 */
class LocalLlm(context: Context) {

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

    // 只在 dispatcher 线程上读写。
    private var engine: Engine? = null
    private var loadedModelPath: String? = null
    private var loadedBackend: BackendKind? = null
    private var activeConversation: Conversation? = null

    // 同一时间只允许一个 Agent 工具会话；普通生成在会话期间会被拒绝。
    private var toolSessionConversation: Conversation? = null
    private var toolSessionId: Long = 0
    private var nextToolSessionId: Long = 0

    suspend fun load(model: ModelFile, backend: BackendKind) = gate.withLock {
        if (toolSessionConversation != null) throw LlmBusyException("Agent 正在使用模型")
        if (!model.file.isFile) {
            _state.value = LlmState.Failed("Model file not found: ${model.path}")
            return@withLock
        }
        if (engine != null && loadedModelPath == model.path && loadedBackend == backend) {
            _state.value = LlmState.Ready(model.name, backend)
            return@withLock
        }

        withContext(dispatcher) { closeEngineQuietly() }
        _state.value = LlmState.Loading(model.name, backend)

        val startedAt = SystemClock.elapsedRealtime()
        try {
            val fallbackReason = withContext(dispatcher) {
                try {
                    initializeEngine(model, backend)
                    null
                } catch (primary: Throwable) {
                    if (backend != BackendKind.GPU) throw primary
                    // GPU 在部分 Mali/Adreno 上缺 OpenCL；按计划只回退一次 CPU。
                    closeEngineQuietly()
                    try {
                        initializeEngine(model, BackendKind.CPU)
                        primary.message ?: primary.javaClass.simpleName
                    } catch (secondary: Throwable) {
                        secondary.addSuppressed(primary)
                        throw secondary
                    }
                }
            }
            val readyBackend = if (fallbackReason == null) backend else BackendKind.CPU
            Log.i(TAG, "model ready in ${SystemClock.elapsedRealtime() - startedAt} ms on $readyBackend")
            _state.value = LlmState.Ready(model.name, readyBackend, fallbackReason)
        } catch (e: CancellationException) {
            // 取消可能发生在 initialize 返回之后、状态落盘之前；不要留下 Loading 或半初始化的 Engine。
            withContext(NonCancellable + dispatcher) { closeEngineQuietly() }
            _state.value = LlmState.Idle
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "model load failed", e)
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
        _state.value = if (closeFailure != null) {
            LlmState.Failed(closeFailure.message ?: closeFailure.javaClass.simpleName)
        } else {
            LlmState.Idle
        }
    }

    /** 必须在 dispatcher 线程上调用；initialize() 成功过才允许 close()。 */
    @OptIn(ExperimentalApi::class)
    private fun initializeEngine(model: ModelFile, backend: BackendKind) {
        // 不开这个开关，getBenchmarkInfo() 会直接抛 "Benchmark is not enabled"。
        // 它必须在 Engine 初始化前设置；M0 探针依赖它拿 decode tok/s。
        ExperimentalFlags.enableBenchmark = true
        val config = EngineConfig(
            modelPath = model.path,
            backend = backend.toBackend(),
            cacheDir = cacheDir.absolutePath,
            maxNumTokens = MAX_NUM_TOKENS,
        )
        val newEngine = Engine(config)
        // initialize 失败时不能 close（Engine.close() 会抛 "not initialized"），让它随进程释放。
        newEngine.initialize()
        try {
            // 顺手验证一次 ConversationConfig，避免第一次点生成才暴露配置问题。
            newEngine.createConversation(conversationConfig()).use { }
        } catch (e: Throwable) {
            runCatching { newEngine.close() }
            throw e
        }
        engine = newEngine
        loadedModelPath = model.path
        loadedBackend = backend
    }

    private fun closeEngineQuietly(): Throwable? {
        val current = engine ?: return null
        engine = null
        loadedModelPath = null
        loadedBackend = null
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

    private companion object {
        const val TAG = "LocalLlm"
        const val CACHE_DIR = "litert-lm"
        const val MAX_NUM_TOKENS = 4096
        const val MAX_OUTPUT_TOKENS = 512
        const val SYSTEM_PROMPT =
            "你是 LocalAgent，一个完全运行在 Android 手机本地的助手。回答准确、简洁，默认使用中文。"
    }
}
