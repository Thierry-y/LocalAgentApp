package com.yty.localagent.ui.probe

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yty.localagent.LocalAgentApplication
import com.yty.localagent.R
import com.yty.localagent.core.llm.BackendKind
import com.yty.localagent.core.llm.ImportFailure
import com.yty.localagent.core.llm.LlmLimits
import com.yty.localagent.core.llm.LlmState
import com.yty.localagent.core.llm.ModelFile
import com.yty.localagent.core.llm.ModelImportException
import com.yty.localagent.core.llm.ModelInspection
import com.yty.localagent.core.settings.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
    val llm: LlmState = LlmState.Idle,
    val backend: BackendKind = BackendKind.GPU,
    val contextTokens: Int = LlmLimits.DEFAULT_CONTEXT_TOKENS,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val message: ProbeMessage? = null,
) {
    val canLoad: Boolean
        get() = selected != null && llm !is LlmState.Loading && llm !is LlmState.Ready &&
            !importing
}

/**
 * 设置页的 ViewModel：模型文件、后端、上下文长度与加载/释放。
 * 生成测试、工具调用测试等面向开发者的入口已按用户要求移除。
 */
class ProbeViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as LocalAgentApplication).container
    private val store = container.modelStore
    private val llm = container.localLlm
    private val settings = container.appSettings

    private val _ui = MutableStateFlow(ProbeUiState())
    val ui: StateFlow<ProbeUiState> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            llm.state.collect { state -> _ui.update { it.copy(llm = state) } }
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
        if (current.importing || current.llm is LlmState.Ready || current.llm is LlmState.Loading) {
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(importing = true, importProgress = null, message = null) }
            try {
                // 先复制、读元数据，确认是有效模型后才选中，避免坏文件被当成当前模型。
                val (model, inspection) = store.importValidated(uri) { copied, total ->
                    // 复制进度可能每 16 MB 回调一次，直接写 StateFlow 是线程安全的。
                    val progress = if (total > 0) {
                        (copied.toFloat() / total).coerceIn(0f, 1f)
                    } else {
                        null
                    }
                    _ui.update { it.copy(importProgress = progress) }
                }
                clampContextToModel(inspection.maxContextTokens)
                store.select(model)
                _ui.update {
                    it.copy(
                        models = store.listModels(),
                        selected = model,
                        importing = false,
                        importProgress = 1f,
                        inspection = inspection,
                        message = ProbeMessage(getString(R.string.probe_import_done), false),
                    )
                }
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
        if (current.importing || current.llm is LlmState.Ready ||
            current.llm is LlmState.Loading
        ) {
            return
        }
        store.select(model)
        _ui.update {
            it.copy(selected = model, inspection = null, message = null)
        }
        inspectModel(model)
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
        if (_ui.value.importing) return
        container.appScope.launch { llm.release() }
    }

    fun dismissMessage() {
        _ui.update { it.copy(message = null) }
    }

    private suspend fun restoreSelection() {
        val (models, selected) = withContext(Dispatchers.IO) {
            val available = store.listModels()
            // ModelStore 会在没有记录时回退到最新模型；这里再兜底一次，防止并发删除。
            available to (store.selectedModel() ?: available.firstOrNull())
        }
        _ui.update { it.copy(models = models, selected = selected) }
        if (selected != null) {
            inspectModel(selected)
        } else {
            _ui.update { it.copy(message = ProbeMessage(getString(R.string.probe_need_model), false)) }
        }
    }

    private fun inspectModel(model: ModelFile) {
        viewModelScope.launch {
            _ui.update {
                if (it.selected?.path == model.path) it.copy(inspection = null) else it
            }
            val result = runCatching { store.inspect(model) }
            result.onSuccess { inspection ->
                if (_ui.value.selected?.path == model.path) {
                    // 换了更小上下文的模型后，把设置档位夹到模型允许范围，避免设置和实际生效值不一致。
                    clampContextToModel(inspection.maxContextTokens)
                }
                _ui.update {
                    if (it.selected?.path == model.path) {
                        it.copy(inspection = inspection)
                    } else {
                        it
                    }
                }
            }.onFailure { error ->
                _ui.update {
                    if (it.selected?.path == model.path) {
                        it.copy(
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

    private fun errorMessage(resId: Int, error: Throwable?): ProbeMessage {
        val base = getString(resId)
        val detail = error?.message?.takeIf { it.isNotBlank() }
        return ProbeMessage(
            text = if (detail == null) base else "$base\n$detail",
            isError = true,
        )
    }
}
