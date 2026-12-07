package com.yty.localagent.core.llm

import com.google.ai.edge.litertlm.Backend

/** 推理后端。M0 只做 GPU / CPU 两档，NPU 等后续里程碑再评估。 */
enum class BackendKind {
    GPU,
    CPU;

    fun toBackend(): Backend = when (this) {
        GPU -> Backend.GPU()
        CPU -> Backend.CPU()
    }

    val label: String
        get() = when (this) {
            GPU -> "GPU"
            CPU -> "CPU"
        }
}
