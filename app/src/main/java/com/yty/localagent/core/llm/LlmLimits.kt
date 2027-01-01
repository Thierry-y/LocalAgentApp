package com.yty.localagent.core.llm

/**
 * 引擎级限制。4096 是当前真机验证过的 KV cache 大小（gemma-4-E4B，GPU 约 10s 加载、
 * PSS 约 1.29 GB）。用户可以在「设置 → 模型」里改上下文长度；默认仍是验证过的 4096，
 * 更大的档位会占用更多内存，界面会明确提示。
 */
object LlmLimits {
    const val DEFAULT_CONTEXT_TOKENS = 4096

    /** 设置页给出的上下文档位。不要把 4096 随手改成默认更大的值。 */
    val CONTEXT_TOKEN_OPTIONS = listOf(2048, 4096, 8192)

    const val MAX_NUM_IMAGES = 2
}

object ChatLimits {
    const val MAX_OUTPUT_TOKENS = 1024
    const val MAX_IMAGES_PER_MESSAGE = 2
    /** system prompt 与聊天模板的粗略预留；真正预算由 ChatContextPlanner 计算。 */
    const val TEMPLATE_OVERHEAD_TOKENS = 96
}
