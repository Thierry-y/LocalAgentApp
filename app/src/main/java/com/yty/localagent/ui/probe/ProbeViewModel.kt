package com.yty.localagent.ui.probe

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yty.localagent.LocalAgentApplication
import com.yty.localagent.R
import com.yty.localagent.core.llm.BackendKind
import com.yty.localagent.core.llm.GenerationStats
import com.yty.localagent.core.llm.ImportFailure
import com.yty.localagent.core.llm.LlmLimits
import com.yty.localagent.core.llm.LlmState
import com.yty.localagent.core.llm.LlmToolResult
import com.yty.localagent.core.llm.ModelFile
import com.yty.localagent.core.llm.ModelImportException
import com.yty.localagent.core.llm.ModelInspection
import com.yty.localagent.core.settings.ThemeMode
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.tool
import com.google.gson.JsonObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ProbeMessage(val text: String, val isError: Boolean)

data class ProbeUiState(
    val models: List<ModelFile> = emptyList(),
    val selected: ModelFile? = null,
    val inspection: ModelInspection? = null,
    val importing: Boolean = false,
    val importProgress: Float? = null,
    val verifying: Boolean = false,
    val llm: LlmState = LlmState.Idle,
    val backend: BackendKind = BackendKind.GPU,
    val contextTokens: Int = LlmLimits.DEFAULT_CONTEXT_TOKENS,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val prompt: String = "",
    val output: String = "",
    val generating: Boolean = false,
    val stats: GenerationStats? = null,
    val message: ProbeMessage? = null,
    val toolTesting: Boolean = false,
    val toolTestResult: String = "",
) {
    val canLoad: Boolean
        get() = selected != null && llm !is LlmState.Loading && llm !is LlmState.Ready &&
            !generating && !toolTesting

    val canGenerate: Boolean
        get() = selected != null && llm is LlmState.Ready && !generating &&
            !toolTesting && prompt.isNotBlank()

    val canToolTest: Boolean
        get() = selected != null && llm is LlmState.Ready && !generating && !toolTesting
}

/**
 * M0 探针页的 ViewModel：只负责模型文件、后端选择、一条流式输出和 benchmark 展示。
 * 不做摘要/回复等业务，这些从 M2 开始。
 */
class ProbeViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as LocalAgentApplication).container
    private val store = container.modelStore
    private val llm = container.localLlm
    private val settings = container.appSettings

    private val _ui = MutableStateFlow(
        ProbeUiState(prompt = application.getString(R.string.probe_default_prompt)),
    )
    val ui: StateFlow<ProbeUiState> = _ui.asStateFlow()

    private var generateJob: Job? = null
    private var toolTestJob: Job? = null

    init {
        viewModelScope.launch {
            llm.state.collect { state -> _ui.update { it.copy(llm = state) } }
        }
        viewModelScope.launch {
            llm.isGenerating.collect { generating -> _ui.update { it.copy(generating = generating) } }
        }
        viewModelScope.launch {
            settings.backend.collect { backend -> _ui.update { it.copy(backend = backend) } }
        }
        viewModelScope.launch {
            settings.contextTokens.collect { tokens -> _ui.update { it.copy(contextTokens = tokens) } }
        }
        viewModelScope.launch {
            settings.themeMode.collect { mode -> _ui.update { it.copy(themeMode = mode) } }
        }
        viewModelScope.launch { restoreSelection() }
    }

    fun importModel(uri: Uri) {
        val current = _ui.value
        if (current.importing || current.generating || current.toolTesting ||
            current.llm is LlmState.Ready || current.llm is LlmState.Loading) {
            return
        }
        viewModelScope.launch {
            _ui.update {
                it.copy(importing = true, importProgress = null, message = null)
            }
            try {
                val model = store.import(uri) { copied, total ->
                    // 复制进度可能每 16 MB 回调一次，直接写 StateFlow 是线程安全的。
                    val progress = if (total > 0) {
                        (copied.toFloat() / total).coerceIn(0f, 1f)
                    } else {
                        null
                    }
                    _ui.update { it.copy(importProgress = progress) }
                }
                store.select(model)
                val models = store.listModels()
                _ui.update {
                    it.copy(
                        models = models,
                        selected = model,
                        importing = false,
                        importProgress = 1f,
                        inspection = null,
                        output = "",
                        stats = null,
                        message = ProbeMessage(getString(R.string.probe_import_done), false),
                    )
                }
                inspect(model, verifyHash = true)
            } catch (e: ModelImportException) {
                val textRes = when (e.failure) {
                    ImportFailure.INVALID_NAME -> R.string.probe_import_invalid_name
                    ImportFailure.NO_SPACE -> R.string.probe_import_no_space
                    ImportFailure.COPY_FAILED -> R.string.probe_import_copy_failed
                    ImportFailure.INVALID_MODEL -> R.string.probe_import_invalid_model
                }
                _ui.update {
                    it.copy(
                        importing = false,
                        importProgress = null,
                        message = errorMessage(textRes, e.cause ?: e),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        importing = false,
                        importProgress = null,
                        message = errorMessage(R.string.probe_import_copy_failed, e),
                    )
                }
            }
        }
    }

    fun selectModel(model: ModelFile) {
        val current = _ui.value
        if (current.generating || current.llm is LlmState.Ready || current.llm is LlmState.Loading) return
        store.select(model)
        _ui.update {
            it.copy(selected = model, inspection = null, output = "", stats = null, message = null)
        }
        inspect(model, verifyHash = false)
    }

    fun verifySelected() {
        val model = _ui.value.selected ?: return
        if (_ui.value.verifying || _ui.value.importing || _ui.value.generating) return
        inspect(model, verifyHash = true)
    }

    fun setBackend(backend: BackendKind) {
        val current = _ui.value.llm
        if (current is LlmState.Ready || current is LlmState.Loading) {
            _ui.update { it.copy(message = ProbeMessage(getString(R.string.probe_release_first), true)) }
            return
        }
        settings.setBackend(backend)
    }

    /** 上下文长度只在未加载模型时可改，避免和正在运行的引擎配置不一致。 */
    fun setContextTokens(tokens: Int) {
        val current = _ui.value.llm
        if (current is LlmState.Ready || current is LlmState.Loading) {
            _ui.update { it.copy(message = ProbeMessage(getString(R.string.probe_release_first), true)) }
            return
        }
        settings.setContextTokens(tokens)
    }

    fun setThemeMode(mode: ThemeMode) {
        settings.setThemeMode(mode)
    }

    fun setPrompt(prompt: String) {
        _ui.update { it.copy(prompt = prompt) }
    }

    fun load() {
        val state = _ui.value
        val model = state.selected ?: run {
            _ui.update { it.copy(message = ProbeMessage(getString(R.string.probe_need_model), true)) }
            return
        }
        if (!state.canLoad) return
        // 加载可能十来秒；放进程级 scope，切走页面也不会把正在初始化的引擎协程取消掉。
        container.appScope.launch {
            try {
                llm.load(model)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        message = ProbeMessage(
                            getString(R.string.probe_status_failed, e.message.orEmpty()),
                            true,
                        ),
                    )
                }
            }
        }
    }

    fun release() {
        if (_ui.value.generating || _ui.value.toolTesting) return
        container.appScope.launch { llm.release() }
    }

    fun generate() {
        val state = _ui.value
        if (generateJob?.isActive == true || state.toolTesting) return
        if (!state.canGenerate) {
            if (state.llm !is LlmState.Ready) {
                _ui.update { it.copy(message = ProbeMessage(getString(R.string.probe_load_first), true)) }
            }
            return
        }
        val prompt = state.prompt.trim()
        // generating 以 LocalLlm.isGenerating 为准；这里只清空上一轮结果。
        _ui.update { it.copy(output = "", stats = null, message = null) }
        // 挂在 appScope 上：转屏/返回不打断流式输出，close 始终发生在 flow 结束之后。
        generateJob = container.appScope.launch {
            try {
                val result = llm.generate(prompt) { chunk ->
                    _ui.update { it.copy(output = it.output + chunk) }
                }
                _ui.update {
                    it.copy(
                        generating = false,
                        stats = result.stats,
                        message = if (result.cancelled) {
                            ProbeMessage(getString(R.string.probe_cancelled), false)
                        } else {
                            it.message
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        generating = false,
                        message = errorMessage(R.string.probe_generation_failed, e),
                    )
                }
            }
        }
    }

    fun cancel() {
        viewModelScope.launch { llm.cancel() }
    }

    /**
     * 诊断用的工具调用测试：在同一个 Conversation 里手动跑「模型要求调用 -> 执行 ->
     * 回传工具结果 -> 模型继续」。它不依赖 Gmail，只验证 0.20.1 的原生工具调用链路。
     */
    fun testToolCalling() {
        val state = _ui.value
        if (state.toolTesting || state.generating) return
        if (state.llm !is LlmState.Ready) {
            _ui.update { it.copy(message = ProbeMessage(getString(R.string.probe_load_first), true)) }
            return
        }
        toolTestJob?.cancel()
        _ui.update {
            it.copy(toolTesting = true, toolTestResult = "", message = null)
        }
        toolTestJob = viewModelScope.launch {
            try {
                val session = llm.openToolSession(
                    systemPrompt = "你是一个工具调用测试助手。需要当前时间时必须调用 get_current_time 工具，拿到工具结果后再回答。",
                    tools = listOf(tool(CurrentTimeTool())),
                    maxOutputTokens = 256,
                    temperature = 0.0,
                )
                try {
                    var message = session.send(
                        "请调用 get_current_time 工具获取当前时间，然后用一句中文告诉我现在几点了。",
                    )
                    val stepNotes = ArrayList<String>()
                    var rounds = 0
                    while (message.toolCalls.isNotEmpty() && rounds < MAX_PROBE_TOOL_ROUNDS) {
                        rounds++
                        stepNotes += "第 $rounds 轮：模型请求调用 " +
                            message.toolCalls.joinToString { it.name }
                        val responses = message.toolCalls.map { call ->
                            LlmToolResult(call.name, currentTimeToolResponse(call.name))
                        }
                        message = session.sendToolResults(responses)
                    }
                    val output = buildString {
                        append("工具调用轮数：$rounds\n")
                        if (stepNotes.isNotEmpty()) append(stepNotes.joinToString("\n") + "\n")
                        append("最终回答：\n")
                        append(message.text.ifBlank { "（空）" })
                        if (message.toolCalls.isNotEmpty()) append("\n（达到测试轮数上限）")
                    }
                    _ui.update {
                        it.copy(toolTesting = false, toolTestResult = output)
                    }
                } finally {
                    withContext(NonCancellable) {
                        runCatching { session.close() }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        toolTesting = false,
                        message = errorMessage(R.string.probe_tool_test_failed, e),
                    )
                }
            }
        }
    }

    private fun currentTimeToolResponse(name: String): String {
        if (name != CURRENT_TIME_TOOL) return "{\"error\":\"unknown tool\"}"
        return currentTimeJson()
    }

    private fun currentTimeJson(): String {
        val now = Date()
        return JsonObject().apply {
            addProperty("time", SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(now))
            addProperty("date", SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(now))
        }.toString()
    }

    private class CurrentTimeTool : OpenApiTool {
        override fun getToolDescriptionJsonString(): String =
            """
            {
              "name": "get_current_time",
              "description": "Return the current local time. Call this when you need to know the time.",
              "parameters": {
                "type": "object",
                "properties": {}
              }
            }
            """.trimIndent()

        override fun execute(paramsJsonString: String): String = currentTimeJsonForTool()

        private fun currentTimeJsonForTool(): String {
            val now = Date()
            return JsonObject().apply {
                addProperty("time", SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(now))
                addProperty("date", SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(now))
            }.toString()
        }
    }

    fun dismissMessage() {
        _ui.update { it.copy(message = null) }
    }

    override fun onCleared() {
        super.onCleared()
        // 页面销毁时让推理自然收尾（cancelProcess -> flow 结束 -> close），
        // 不要直接 cancel 协程，否则会跳过关 conversation 的时机。
        if (generateJob?.isActive == true) {
            container.appScope.launch { llm.cancel() }
        }
        if (toolTestJob?.isActive == true) {
            container.appScope.launch { llm.cancel() }
        }
    }

    private suspend fun restoreSelection() {
        val (models, selected) = withContext(Dispatchers.IO) {
            val available = store.listModels()
            // 有模型但还没选过时默认选中最新的文件并落盘，这样进入 App 的询问弹窗和各页状态条
            // 都能看到一致的选择。用户仍可在本页切换。
            val current = store.selectedModel()
                ?: available.firstOrNull()?.also { store.select(it) }
            available to current
        }
        _ui.update { it.copy(models = models, selected = selected) }
        if (selected != null) {
            inspect(selected, verifyHash = false)
        } else {
            _ui.update { it.copy(message = ProbeMessage(getString(R.string.probe_need_model), false)) }
        }
    }

    private fun inspect(model: ModelFile, verifyHash: Boolean) {
        viewModelScope.launch {
            _ui.update {
                if (it.selected?.path == model.path) {
                    it.copy(verifying = verifyHash, inspection = null)
                } else {
                    it
                }
            }
            val result = runCatching {
                if (verifyHash) store.verify(model) else store.inspect(model)
            }
            result.onSuccess { inspection ->
                if (_ui.value.selected?.path == model.path) {
                    // 换了更小上下文的模型后，把设置档位夹到模型允许范围，避免设置和实际生效值不一致。
                    clampContextToModel(inspection.maxContextTokens)
                }
                _ui.update {
                    if (it.selected?.path == model.path) {
                        it.copy(inspection = inspection, verifying = false)
                    } else {
                        it
                    }
                }
            }.onFailure { error ->
                _ui.update {
                    if (it.selected?.path == model.path) {
                        it.copy(
                            verifying = false,
                            message = errorMessage(R.string.probe_import_invalid_model, error),
                        )
                    } else {
                        it
                    }
                }
            }
        }
    }

    private fun clampContextToModel(modelMaxContext: Int) {
        if (modelMaxContext <= 0) return
        if (settings.contextTokens.value <= modelMaxContext) return
        val allowed = LlmLimits.CONTEXT_TOKEN_OPTIONS
            .filter { it <= modelMaxContext }
            .maxOrNull() ?: return
        settings.setContextTokens(allowed)
    }

    private fun getString(resId: Int, vararg args: Any): String =
        getApplication<Application>().getString(resId, *args)

    private companion object {
        const val MAX_PROBE_TOOL_ROUNDS = 3
        const val CURRENT_TIME_TOOL = "get_current_time"
    }

    private fun errorMessage(resId: Int, error: Throwable?): ProbeMessage {
        val base = getString(resId)
        val detail = error?.message?.takeIf { it.isNotBlank() }
        return ProbeMessage(
            text = if (detail == null) base else "$base\n$detail",
            isError = true,
        )
    }
}
