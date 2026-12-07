package com.yty.localagent.ui.inbox

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yty.localagent.LocalAgentApplication
import com.yty.localagent.R
import com.yty.localagent.data.db.MessageEntity
import com.yty.localagent.data.sms.RomHint
import com.yty.localagent.data.sms.SmsAccessException
import com.yty.localagent.data.sms.SmsPermissionState
import com.yty.localagent.data.sms.SmsPermissions
import com.yty.localagent.data.sms.SmsReadProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class InboxMessage(val text: String, val isError: Boolean)

data class InboxUiState(
    val permissions: SmsPermissionState = SmsPermissionState(readSms = false),
    val romHint: RomHint? = null,
    val messages: List<MessageEntity> = emptyList(),
    val totalCount: Int = 0,
    val inboxCount: Int = 0,
    val sentCount: Int = 0,
    val importing: Boolean = false,
    val importProcessed: Int = 0,
    val importTotal: Int = 0,
    val readProbe: SmsReadProbe? = null,
    val lastSyncAt: Long? = null,
    val message: InboxMessage? = null,
) {
    val canReadHistory: Boolean get() = permissions.canReadHistory
}

class InboxViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as LocalAgentApplication).container
    private val repository = container.smsRepository
    private val reader = container.smsReader

    private val prefs = application.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _ui = MutableStateFlow(
        InboxUiState(romHint = SmsPermissions.romHint()),
    )
    val ui: StateFlow<InboxUiState> = _ui.asStateFlow()

    private var importJob: Job? = null
    private var silentSyncJob: Job? = null

    init {
        viewModelScope.launch {
            repository.recentMessages.collect { messages ->
                _ui.update { it.copy(messages = messages) }
            }
        }
        viewModelScope.launch {
            repository.totalCount.collect { count ->
                _ui.update { it.copy(totalCount = count) }
            }
        }
        viewModelScope.launch {
            repository.inboxCount.collect { count ->
                _ui.update { it.copy(inboxCount = count) }
            }
        }
        viewModelScope.launch {
            repository.sentCount.collect { count ->
                _ui.update { it.copy(sentCount = count) }
            }
        }
        refreshPermissions(autoSync = true)
    }

    /** 从「应用信息」返回、权限弹窗结束、或转屏回前台时都调用一次。 */
    fun refreshPermissions(autoSync: Boolean = false) {
        val state = SmsPermissions.state(getApplication())
        _ui.update { it.copy(permissions = state) }

        if (!state.canReadHistory || !autoSync) return
        // 用户点过「清空本地消息库」后不自动回填，等下一次手动同步再恢复。
        if (!prefs.getBoolean(KEY_AUTO_SYNC, true)) return

        if (!prefs.getBoolean(KEY_HISTORY_IMPORTED, false)) {
            // 第一次拿到 READ_SMS：补全最近 90 天；startImport 内部会防重复。
            startImport(days = HISTORY_DAYS, limit = HISTORY_LIMIT, markHistory = true)
        } else if (!_ui.value.importing && silentSyncJob?.isActive != true) {
            // 不做后台实时监听；每次进入/回到收件箱补拉最近 7 天，这样自己刚发的短信也能看到。
            silentSyncJob = viewModelScope.launch {
                runCatching {
                    repository.importRecent(days = SILENT_SYNC_DAYS, limit = SILENT_SYNC_LIMIT)
                }.onSuccess {
                    _ui.update { it.copy(lastSyncAt = System.currentTimeMillis()) }
                }
            }
        }
    }

    /** 请求权限弹窗关闭后调用。 */
    fun onPermissionResult() {
        refreshPermissions(autoSync = true)
    }

    fun importHistory() {
        prefs.edit().putBoolean(KEY_AUTO_SYNC, true).apply()
        startImport(days = HISTORY_DAYS, limit = HISTORY_LIMIT, markHistory = true)
    }

    fun syncNow() {
        prefs.edit().putBoolean(KEY_AUTO_SYNC, true).apply()
        startImport(days = SYNC_DAYS, limit = SYNC_LIMIT)
    }

    fun probeRead() {
        viewModelScope.launch {
            val result = reader.probeRead()
            _ui.update { it.copy(readProbe = result) }
        }
    }

    fun clearAll() {
        if (_ui.value.importing) return
        silentSyncJob?.cancel()
        silentSyncJob = null
        viewModelScope.launch {
            runCatching { repository.clearAll() }
                .onSuccess {
                    prefs.edit()
                        .putBoolean(KEY_HISTORY_IMPORTED, false)
                        .putBoolean(KEY_AUTO_SYNC, false)
                        .apply()
                    _ui.update {
                        it.copy(
                            lastSyncAt = null,
                            message = InboxMessage(getString(R.string.inbox_cleared), false),
                        )
                    }
                }
                .onFailure { error ->
                    _ui.update { it.copy(message = errorMessage(R.string.inbox_db_error, error)) }
                }
        }
    }

    fun dismissMessage() {
        _ui.update { it.copy(message = null) }
    }

    private fun startImport(days: Int, limit: Int, markHistory: Boolean = false) {
        if (importJob?.isActive == true || _ui.value.importing) return
        if (!_ui.value.canReadHistory) {
            _ui.update { it.copy(message = InboxMessage(getString(R.string.inbox_need_permission), true)) }
            return
        }
        silentSyncJob?.cancel()
        silentSyncJob = null
        _ui.update {
            it.copy(
                importing = true,
                importProcessed = 0,
                importTotal = 0,
                message = null,
            )
        }
        importJob = viewModelScope.launch {
            try {
                val result = repository.importRecent(days, limit) { processed, total ->
                    _ui.update {
                        it.copy(importProcessed = processed, importTotal = total)
                    }
                }
                if (markHistory) {
                    prefs.edit().putBoolean(KEY_HISTORY_IMPORTED, true).apply()
                }
                _ui.update {
                    it.copy(
                        importing = false,
                        lastSyncAt = System.currentTimeMillis(),
                        message = InboxMessage(
                            getString(R.string.inbox_import_result, result.inserted, result.candidates),
                            false,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SmsAccessException) {
                _ui.update {
                    it.copy(
                        importing = false,
                        message = errorMessage(R.string.inbox_import_failed, e),
                    )
                }
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        importing = false,
                        message = errorMessage(R.string.inbox_import_failed, e),
                    )
                }
            }
        }
    }

    private fun getString(resId: Int, vararg formatArgs: Any): String =
        getApplication<Application>().getString(resId, *formatArgs)

    private fun errorMessage(resId: Int, error: Throwable): InboxMessage {
        val base = getString(resId)
        val detail = error.message?.takeIf { it.isNotBlank() }
        return InboxMessage(
            text = if (detail == null) base else "$base\n$detail",
            isError = true,
        )
    }

    private companion object {
        const val HISTORY_DAYS = 90
        const val HISTORY_LIMIT = 2000
        const val SYNC_DAYS = 7
        const val SYNC_LIMIT = 500
        const val SILENT_SYNC_DAYS = 7
        const val SILENT_SYNC_LIMIT = 500
        const val PREFS = "sms_sync"
        const val KEY_HISTORY_IMPORTED = "history_imported_v2"
        const val KEY_AUTO_SYNC = "auto_sync"
    }
}
