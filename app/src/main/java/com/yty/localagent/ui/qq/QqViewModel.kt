package com.yty.localagent.ui.qq

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yty.localagent.LocalAgentApplication
import com.yty.localagent.R
import com.yty.localagent.core.llm.LlmState
import com.yty.localagent.core.llm.ModelCapabilities
import com.yty.localagent.data.qq.QqBotStatus
import com.yty.localagent.data.qq.QqSettingsStore
import com.yty.localagent.data.qq.QqSkipReason
import com.yty.localagent.domain.qq.QqConversationSummary
import com.yty.localagent.domain.qq.QqPrompt
import com.yty.localagent.service.QqBotService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class QqUiState(
    val appIdInput: String = "",
    val secretInput: String = "",
    val hasSecret: Boolean = false,
    val enabled: Boolean = false,
    val limitPerMinute: Int = QqSettingsStore.DEFAULT_REPLY_LIMIT,
    val personaInput: String = QqPrompt.DEFAULT_PERSONA,
    val personaSaved: String = QqPrompt.DEFAULT_PERSONA,
    val status: QqBotStatus = QqBotStatus(),
    val llm: LlmState = LlmState.Idle,
    val modelCapabilities: ModelCapabilities? = null,
    val selectedModelName: String? = null,
    val selectionLoaded: Boolean = false,
    val summaries: List<QqConversationSummary> = emptyList(),
    val saving: Boolean = false,
    val clearing: Boolean = false,
    val message: String? = null,
    val error: String? = null,
)

/**
 * QQ 页只做设置/状态展示。凭据保存、前台服务启停都在这里；真正的网络/模型在
 * QqBotService/QqBotRuntime，状态从 QqBotStatusStore 读。
 */
class QqViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as LocalAgentApplication
    private val container = app.container
    private val settings = container.qqSettings
    private val credentials = container.qqCredentials
    private val repository = container.qqRepository
    private val llm = container.localLlm
    private val modelStore = container.modelStore

    private val _ui = MutableStateFlow(QqUiState())
    val ui: StateFlow<QqUiState> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                LoadedSettings(
                    appId = settings.appId(),
                    hasSecret = credentials.hasSecret(),
                    enabled = settings.enabled(),
                    limit = settings.replyLimitPerMinute(),
                    persona = settings.persona(),
                    modelName = modelStore.selectedModel()?.name,
                )
            }
            _ui.update {
                it.copy(
                    appIdInput = loaded.appId,
                    hasSecret = loaded.hasSecret,
                    enabled = loaded.enabled,
                    limitPerMinute = loaded.limit,
                    personaInput = loaded.persona,
                    personaSaved = loaded.persona,
                    selectedModelName = loaded.modelName,
                )
            }
        }
        viewModelScope.launch {
            container.qqStatus.status.collect { status ->
                _ui.update { it.copy(status = status) }
            }
        }
        viewModelScope.launch {
            llm.state.collect { state ->
                _ui.update { it.copy(llm = state) }
                // 模型刚就绪时清掉上一次「未加载/模型不可用」的旧状态，避免状态卡残留误导。
                if (state is LlmState.Ready) {
                    container.qqStatus.update { status ->
                        val modelRelatedSkip = status.lastSkip == QqSkipReason.MODEL_UNAVAILABLE ||
                            status.lastSkip == QqSkipReason.MODEL_BUSY
                        if (status.modelError != null || modelRelatedSkip) {
                            status.copy(
                                modelError = null,
                                lastSkip = if (modelRelatedSkip) null else status.lastSkip,
                            )
                        } else {
                            status
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            modelStore.selected.collect { model ->
                _ui.update {
                    it.copy(selectedModelName = model?.name, selectionLoaded = true)
                }
            }
        }
        viewModelScope.launch {
            llm.modelCapabilities.collect { capabilities ->
                _ui.update { it.copy(modelCapabilities = capabilities) }
            }
        }
        viewModelScope.launch {
            repository.observeSummaries().collect { summaries ->
                _ui.update { it.copy(summaries = summaries) }
            }
        }
    }

    /** 每次回到 QQ 页刷新模型选择；开关仍开启但服务不在时尝试恢复。 */
    fun refresh() {
        viewModelScope.launch {
            val selected = withContext(Dispatchers.IO) { modelStore.selectedModel()?.name }
            _ui.update { it.copy(selectedModelName = selected) }
            if (settings.enabled() && credentials.hasSecret() &&
                !container.qqStatus.status.value.running
            ) {
                QqBotService.startIfEnabled(app)
            }
        }
    }

    fun updateAppId(value: String) {
        _ui.update { it.copy(appIdInput = value, error = null, message = null) }
    }

    /** 用户点击模型状态条的「加载模型」。QQ 运行时不会自己加载或重试加载。 */
    fun loadModel() {
        val model = modelStore.selectedModel() ?: run {
            _ui.update { it.copy(error = app.getString(R.string.qq_error_no_model)) }
            return
        }
        container.appScope.launch {
            try {
                llm.load(model)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(error = e.message.orEmpty()) }
            }
        }
    }

    fun updateSecret(value: String) {
        _ui.update { it.copy(secretInput = value, error = null, message = null) }
    }

    fun updatePersona(value: String) {
        // 输入框直接截断到上限；QqPrompt 和 QqSettingsStore 还会再归一化一次。
        _ui.update {
            it.copy(
                personaInput = value.take(QqPrompt.MAX_PERSONA_CHARS),
                error = null,
                message = null,
            )
        }
    }

    fun savePersona() {
        settings.setPersona(_ui.value.personaInput)
        val saved = settings.persona()
        _ui.update {
            it.copy(
                personaInput = saved,
                personaSaved = saved,
                error = null,
                message = app.getString(R.string.qq_persona_saved),
            )
        }
    }

    fun resetPersona() {
        settings.setPersona(QqPrompt.DEFAULT_PERSONA)
        val saved = settings.persona()
        _ui.update {
            it.copy(
                personaInput = saved,
                personaSaved = saved,
                error = null,
                message = app.getString(R.string.qq_persona_reset_done),
            )
        }
    }

    fun saveCredentials() {
        val state = _ui.value
        val appId = state.appIdInput.trim()
        val secret = state.secretInput.trim()
        if (appId.isEmpty()) {
            _ui.update { it.copy(error = app.getString(R.string.qq_error_no_app_id)) }
            return
        }
        if (secret.isEmpty() && !state.hasSecret) {
            _ui.update { it.copy(error = app.getString(R.string.qq_error_no_secret)) }
            return
        }
        _ui.update { it.copy(saving = true, error = null, message = null) }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    settings.saveAppId(appId)
                    if (secret.isNotEmpty()) credentials.saveSecret(secret)
                }
                _ui.update {
                    it.copy(
                        saving = false,
                        hasSecret = credentials.hasSecret(),
                        secretInput = "",
                        message = app.getString(R.string.qq_saved),
                    )
                }
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        saving = false,
                        error = app.getString(R.string.qq_error_save_failed),
                    )
                }
            }
        }
    }

    fun setEnabled(value: Boolean) {
        if (!value) {
            settings.setEnabled(false)
            QqBotService.stop(app)
            _ui.update { it.copy(enabled = false, error = null, message = null) }
            return
        }
        val state = _ui.value
        val appId = state.appIdInput.trim()
        val secret = state.secretInput.trim()
        if (appId.isEmpty()) {
            _ui.update { it.copy(error = app.getString(R.string.qq_error_no_app_id)) }
            return
        }
        if (secret.isEmpty() && !state.hasSecret) {
            _ui.update { it.copy(error = app.getString(R.string.qq_error_no_secret)) }
            return
        }
        if (state.llm !is LlmState.Ready) {
            _ui.update { it.copy(error = app.getString(R.string.qq_need_model_loaded)) }
            return
        }
        _ui.update { it.copy(error = null, message = null) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                settings.saveAppId(appId)
                if (secret.isNotEmpty()) credentials.saveSecret(secret)
            }
            val selected = withContext(Dispatchers.IO) { modelStore.selectedModel() }
            if (selected == null) {
                _ui.update {
                    it.copy(
                        hasSecret = credentials.hasSecret(),
                        secretInput = "",
                        selectedModelName = null,
                        error = app.getString(R.string.qq_error_no_model),
                    )
                }
                return@launch
            }
            settings.setEnabled(true)
            if (!QqBotService.start(app)) {
                settings.setEnabled(false)
                _ui.update {
                    it.copy(
                        enabled = false,
                        hasSecret = credentials.hasSecret(),
                        secretInput = "",
                        error = app.getString(R.string.qq_error_start_failed),
                    )
                }
                return@launch
            }
            _ui.update {
                it.copy(
                    enabled = true,
                    hasSecret = credentials.hasSecret(),
                    secretInput = "",
                    selectedModelName = selected.name,
                )
            }
        }
    }

    fun changeLimit(delta: Int) {
        val next = (_ui.value.limitPerMinute + delta).coerceIn(
            QqSettingsStore.MIN_REPLY_LIMIT,
            QqSettingsStore.MAX_REPLY_LIMIT,
        )
        if (next == _ui.value.limitPerMinute) return
        settings.setReplyLimitPerMinute(next)
        _ui.update { it.copy(limitPerMinute = next) }
    }

    fun reconnect() {
        if (!_ui.value.enabled) return
        QqBotService.reconnect(app)
    }

    fun clearHistory() {
        val state = _ui.value
        if (state.enabled || state.status.running || state.clearing) return
        _ui.update { it.copy(clearing = true, error = null, message = null) }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { repository.clearAll() }
                _ui.update {
                    it.copy(
                        clearing = false,
                        message = app.getString(R.string.qq_cleared),
                    )
                }
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        clearing = false,
                        error = app.getString(R.string.qq_error_clear_failed),
                    )
                }
            }
        }
    }

    private data class LoadedSettings(
        val appId: String,
        val hasSecret: Boolean,
        val enabled: Boolean,
        val limit: Int,
        val persona: String,
        val modelName: String?,
    )
}
