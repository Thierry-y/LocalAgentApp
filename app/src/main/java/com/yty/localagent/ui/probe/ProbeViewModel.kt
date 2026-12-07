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
import com.yty.localagent.core.llm.LlmState
import com.yty.localagent.core.llm.ModelFile
import com.yty.localagent.core.llm.ModelImportException
import com.yty.localagent.core.llm.ModelInspection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    val prompt: String = "",
    val output: String = "",
    val generating: Boolean = false,
    val stats: GenerationStats? = null,
    val message: ProbeMessage? = null,
) {
    val canLoad: Boolean
        get() = selected != null && llm !is LlmState.Loading && llm !is LlmState.Ready && !generating

    val canGenerate: Boolean
        get() = selected != null && llm is LlmState.Ready && !generating && prompt.isNotBlank()
}

/**
 * M0 探针页的 ViewModel：只负责模型文件、后端选择、一条流式输出和 benchmark 展示。
 * 不做摘要/回复等业务，这些从 M2 开始。
 */
class ProbeViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as LocalAgentApplication).container
    private val store = container.modelStore
    private val llm = container.localLlm

    private val _ui = MutableStateFlow(
        ProbeUiState(prompt = application.getString(R.string.probe_default_prompt)),
    )
    val ui: StateFlow<ProbeUiState> = _ui.asStateFlow()

    private var generateJob: Job? = null

    init {
        viewModelScope.launch {
            llm.state.collect { state -> _ui.update { it.copy(llm = state) } }
        }
        viewModelScope.launch {
            llm.isGenerating.collect { generating -> _ui.update { it.copy(generating = generating) } }
        }
        viewModelScope.launch { restoreSelection() }
    }

    fun importModel(uri: Uri) {
        val current = _ui.value
        if (current.importing || current.generating || current.llm is LlmState.Ready || current.llm is LlmState.Loading) {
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
        _ui.update { it.copy(backend = backend) }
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
        viewModelScope.launch { llm.load(model, state.backend) }
    }

    fun release() {
        if (_ui.value.generating) return
        viewModelScope.launch { llm.release() }
    }

    fun generate() {
        val state = _ui.value
        if (generateJob?.isActive == true) return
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
    }

    private suspend fun restoreSelection() {
        val (models, selected) = withContext(Dispatchers.IO) {
            val available = store.listModels()
            available to (store.selectedModel() ?: available.firstOrNull())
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

    private fun getString(resId: Int): String = getApplication<Application>().getString(resId)

    private fun errorMessage(resId: Int, error: Throwable?): ProbeMessage {
        val base = getString(resId)
        val detail = error?.message?.takeIf { it.isNotBlank() }
        return ProbeMessage(
            text = if (detail == null) base else "$base\n$detail",
            isError = true,
        )
    }
}
