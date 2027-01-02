package com.yty.localagent.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yty.localagent.LocalAgentApplication
import com.yty.localagent.R
import com.yty.localagent.core.llm.ImportFailure
import com.yty.localagent.core.llm.LlmState
import com.yty.localagent.core.llm.ModelImportException
import com.yty.localagent.core.settings.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RootUiState(
    val selectedModelName: String? = null,
    val selectionLoaded: Boolean = false,
    val llm: LlmState = LlmState.Idle,
    /** 进入 App 时询问一次是否加载模型；用户选「稍后」后本次进程不再弹出。 */
    val showModelPrompt: Boolean = false,
    val importing: Boolean = false,
    val importProgress: Float? = null,
    val importError: String? = null,
)

/**
 * App 级状态：主题模式、启动时的模型询问、当前模型状态。
 * 这里只决定「要不要问」，实际加载仍然由用户点按钮触发。
 */
class RootViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as LocalAgentApplication).container
    private val modelStore = container.modelStore
    private val localLlm = container.localLlm

    val themeMode: StateFlow<ThemeMode> = container.appSettings.themeMode

    private val _ui = MutableStateFlow(RootUiState())
    val ui: StateFlow<RootUiState> = _ui.asStateFlow()

    private var promptEvaluated = false

    init {
        viewModelScope.launch {
            modelStore.selected.collect { model ->
                _ui.update { it.copy(selectedModelName = model?.name, selectionLoaded = true) }
                maybePrompt()
            }
        }
        viewModelScope.launch {
            localLlm.state.collect { state ->
                _ui.update { it.copy(llm = state) }
                maybePrompt()
            }
        }
    }

    private fun maybePrompt() {
        if (promptEvaluated) return
        val state = _ui.value
        if (!state.selectionLoaded) return
        // 每个进程只判断一次：空闲时询问；正在加载/已加载/上次失败都不重复弹，
        // 失败留给各功能页的状态条重试。
        // 不能读 _ui.value.llm：selected 的首次发射可能早于 llm.state 收集器，那时还是默认 Idle。
        promptEvaluated = true
        if (localLlm.state.value is LlmState.Idle) {
            _ui.update { it.copy(showModelPrompt = true) }
        }
    }

    /** 用户点了「加载」：后台加载，弹窗继续显示进度。 */
    fun loadSelectedModel() {
        val model = modelStore.selectedModel() ?: return
        container.appScope.launch {
            try {
                localLlm.load(model)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 失败会写进 LocalLlm 的 Failed 状态，由弹窗和各页状态条展示。
            }
        }
    }

    /**
     * 首次安装引导里选完模型文件后：自动复制、读元数据、选中。
     * 选中的模型更新后，启动弹窗会自动切到「是否加载模型」。
     */
    fun importModel(uri: Uri) {
        if (_ui.value.importing) return
        _ui.update { it.copy(importing = true, importProgress = null, importError = null) }
        viewModelScope.launch {
            try {
                val (model, _) = modelStore.importValidated(uri) { copied, total ->
                    val progress = if (total > 0) {
                        (copied.toFloat() / total).coerceIn(0f, 1f)
                    } else {
                        null
                    }
                    _ui.update { it.copy(importProgress = progress) }
                }
                modelStore.select(model)
                _ui.update {
                    it.copy(importing = false, importProgress = null, importError = null)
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
                        importError = getString(textRes),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        importing = false,
                        importProgress = null,
                        importError = getString(R.string.probe_import_copy_failed),
                    )
                }
            }
        }
    }

    fun dismissPrompt() {
        _ui.update { it.copy(showModelPrompt = false) }
    }

    private fun getString(resId: Int): String =
        getApplication<Application>().getString(resId)
}
