package com.yty.localagent.core.llm

/**
 * 模型引擎的对外状态。UI 只读这个状态，不直接碰 Engine / Conversation。
 */
sealed interface LlmState {
    /** 没有加载模型，但也不代表没有模型文件。 */
    data object Idle : LlmState

    data class Loading(
        val modelName: String,
        val backend: BackendKind,
        val phase: LlmLoadPhase = LlmLoadPhase.PREPARING,
        /**
         * 0f..1f。LiteRT-LM 0.20.1 的 Engine.initialize() 是阻塞调用，没有原生进度回调，
         * 这里用「上次加载耗时」估算的平滑进度，只用于反馈，不代表精确百分比。
         */
        val progress: Float = 0f,
    ) : LlmState

    data class Ready(
        val modelName: String,
        val backend: BackendKind,
        /** GPU 初始化失败后自动回退到 CPU 时带上原因，便于在设置页确认降级路径。 */
        val fallbackReason: String? = null,
        /** 本次实际给 EngineConfig.maxNumTokens 的上下文长度，UI 用它显示用量。 */
        val contextTokens: Int = LlmLimits.DEFAULT_CONTEXT_TOKENS,
    ) : LlmState

    data class Failed(val message: String) : LlmState
}

enum class LlmLoadPhase {
    /** 释放旧引擎、准备加载。 */
    PREPARING,
    /** 正在初始化 Engine / 加载权重。这是耗时最长的一段，进度为估算值。 */
    LOADING,
}

/** 一轮生成结束后的性能数据，全部来自 [com.google.ai.edge.litertlm.BenchmarkInfo]。 */
data class GenerationStats(
    val engineInitSeconds: Double,
    val timeToFirstTokenSeconds: Double,
    val prefillTokenCount: Int,
    val decodeTokenCount: Int,
    val prefillTokensPerSecond: Double,
    val decodeTokensPerSecond: Double,
    val conversationTokenCount: Int,
)

data class GenerationResult(
    val cancelled: Boolean,
    val stats: GenerationStats?,
)
