package com.yty.localagent.core.llm

/**
 * 引擎级限制。4096 是当前真机已经验证过的 KV cache 大小（gemma-4-E4B，GPU 约 10s 加载、
 * PSS 约 1.29 GB），M6 不贸然抬高，先用自动裁剪把多轮对话控制在窗口内。
 */
object LlmLimits {
    const val MAX_CONTEXT_TOKENS = 4096
    const val MAX_NUM_IMAGES = 2
}

object ChatLimits {
    const val MAX_OUTPUT_TOKENS = 1024
    const val MAX_IMAGES_PER_MESSAGE = 2
    /** system prompt 与聊天模板的粗略预留；真正预算由 ChatContextPlanner 计算。 */
    const val TEMPLATE_OVERHEAD_TOKENS = 96
}
