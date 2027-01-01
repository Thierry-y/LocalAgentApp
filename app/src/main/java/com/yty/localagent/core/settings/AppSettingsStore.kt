package com.yty.localagent.core.settings

import android.content.Context
import com.yty.localagent.core.llm.BackendKind
import com.yty.localagent.core.llm.LlmLimits
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 外观模式。SYSTEM 跟随系统深色开关。 */
enum class ThemeMode(val storageValue: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromStorage(value: String?): ThemeMode =
            entries.firstOrNull { it.storageValue == value } ?: SYSTEM
    }
}

/**
 * 全局设置：外观、模型后端、上下文长度与上次加载耗时。
 * 主题要驱动整个 Compose 树，所以对外用 StateFlow，存 SharedPreferences。
 *
 * 模型加载耗时只用来给进度条一个估计速度，不是精确值；真机没有原生进度回调。
 */
class AppSettingsStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _themeMode = MutableStateFlow(
        ThemeMode.fromStorage(prefs.getString(KEY_THEME_MODE, null)),
    )
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _backend = MutableStateFlow(readBackend())
    val backend: StateFlow<BackendKind> = _backend.asStateFlow()

    private val _contextTokens = MutableStateFlow(readContextTokens())
    val contextTokens: StateFlow<Int> = _contextTokens.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        if (_themeMode.value == mode) return
        _themeMode.value = mode
        prefs.edit().putString(KEY_THEME_MODE, mode.storageValue).apply()
    }

    fun setBackend(backend: BackendKind) {
        if (_backend.value == backend) return
        _backend.value = backend
        prefs.edit().putString(KEY_BACKEND, backend.name).apply()
    }

    fun setContextTokens(tokens: Int) {
        val sanitized = sanitizeContextTokens(tokens)
        if (_contextTokens.value == sanitized) return
        _contextTokens.value = sanitized
        prefs.edit().putInt(KEY_CONTEXT_TOKENS, sanitized).apply()
    }

    /**
     * 上次成功加载这个模型的实际耗时（毫秒）。没记录过返回 null，由调用方用默认值。
     * 换后端/模型后旧的耗时可能偏差较大，所以按「模型路径 + 大小 + 后端」分开存。
     */
    fun lastLoadMillis(modelPath: String, modelSizeBytes: Long, backend: BackendKind): Long? {
        val value = prefs.getLong(loadMillisKey(modelPath, modelSizeBytes, backend), -1L)
        return value.takeIf { it > 0L }
    }

    fun recordLoadMillis(
        modelPath: String,
        modelSizeBytes: Long,
        backend: BackendKind,
        millis: Long,
    ) {
        if (millis <= 0L) return
        prefs.edit()
            .putLong(loadMillisKey(modelPath, modelSizeBytes, backend), millis)
            .apply()
    }

    private fun readBackend(): BackendKind {
        val raw = prefs.getString(KEY_BACKEND, null)
        return BackendKind.entries.firstOrNull { it.name == raw } ?: BackendKind.GPU
    }

    private fun readContextTokens(): Int =
        sanitizeContextTokens(prefs.getInt(KEY_CONTEXT_TOKENS, LlmLimits.DEFAULT_CONTEXT_TOKENS))

    private fun loadMillisKey(modelPath: String, modelSizeBytes: Long, backend: BackendKind): String =
        "load_ms:${backend.name}:$modelPath:$modelSizeBytes"

    companion object {
        private const val PREFS = "app_settings"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_BACKEND = "model_backend"
        private const val KEY_CONTEXT_TOKENS = "context_tokens"

        /** 只接受界面里给出的档位，避免手改 prefs 把 KV cache 拉到离谱的大小。 */
        fun sanitizeContextTokens(tokens: Int): Int =
            if (tokens in LlmLimits.CONTEXT_TOKEN_OPTIONS) {
                tokens
            } else {
                LlmLimits.DEFAULT_CONTEXT_TOKENS
            }
    }
}
