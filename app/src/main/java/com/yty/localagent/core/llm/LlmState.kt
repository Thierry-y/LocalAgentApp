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
    ) : LlmState

    data class Ready(
        val modelName: String,
        val backend: BackendKind,
        /** GPU 初始化失败后自动回退到 CPU 时带上原因，便于在探针页确认降级路径。 */
        val fallbackReason: String? = null,
    ) : LlmState

    data class Failed(val message: String) : LlmState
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
