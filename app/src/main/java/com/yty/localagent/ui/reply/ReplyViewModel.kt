package com.yty.localagent.ui.reply

import android.app.Application
import android.provider.Telephony
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yty.localagent.LocalAgentApplication
import com.yty.localagent.R
import com.yty.localagent.core.llm.LlmState
import com.yty.localagent.data.db.MessageEntity
import com.yty.localagent.data.db.SendLogEntity
import com.yty.localagent.data.db.SendLogRepository
import com.yty.localagent.data.sms.SendResult
import com.yty.localagent.data.sms.SmsPermissions
import com.yty.localagent.domain.reply.DraftReplyUseCase
import com.yty.localagent.domain.reply.ReplyTone
import com.yty.localagent.domain.reply.ReplyTooSimilarException
import com.yty.localagent.domain.reply.ReplyUnchangedException
import com.yty.localagent.domain.summary.ConversationThread
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ReplyMessage(val text: String, val isError: Boolean)

data class ReplyUiState(
    val threadId: String = "",
    val address: String = "",
    val thread: ConversationThread? = null,
    val latestInboundBody: String = "",
    val tone: ReplyTone = ReplyTone.SHORT,
    val drafts: Map<String, String> = emptyMap(),
    val instruction: String = "",
    val generating: Boolean = false,
    val revising: Boolean = false,
    val sending: Boolean = false,
    val canSend: Boolean = false,
    val sendLog: SendLogEntity? = null,
    val loaded: Boolean = false,
    val message: ReplyMessage? = null,
    val llm: LlmState = LlmState.Idle,
    val selectedModelName: String? = null,
    val selectionLoaded: Boolean = false,
) {
    val draft: String get() = drafts[tone.wire].orEmpty()

    val sent: Boolean
        get() {
            val log = sendLog ?: return false
            if (log.status != SendLogRepository.STATUS_SENT) return false
            val latestInboundAt = thread?.latestInbound?.receivedAt ?: return true
            return log.sentAt >= latestInboundAt
        }

    val busy: Boolean
        get() = generating || revising || sending ||
            sendLog?.status == SendLogRepository.STATUS_SENDING
}

class ReplyViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as LocalAgentApplication).container
    private val smsRepository = container.smsRepository
    private val sendLogRepository = container.sendLogRepository
    private val draftReplyUseCase: DraftReplyUseCase = container.draftReplyUseCase
    private val smsSender = container.smsSender
    private val localLlm = container.localLlm
    private val modelStore = container.modelStore

    private val _ui = MutableStateFlow(ReplyUiState())
    val ui: StateFlow<ReplyUiState> = _ui.asStateFlow()

    private var loadedThreadId: String? = null
    private var threadJob: Job? = null
    private var sendLogJob: Job? = null

    init {
        refreshPermissions()
        viewModelScope.launch {
            localLlm.state.collect { state -> _ui.update { it.copy(llm = state) } }
        }
        viewModelScope.launch {
            modelStore.selected.collect { model ->
                _ui.update {
                    it.copy(selectedModelName = model?.name, selectionLoaded = true)
                }
            }
        }
    }

    fun load(threadId: String) {
        if (loadedThreadId == threadId) return
        loadedThreadId = threadId
        threadJob?.cancel()
        sendLogJob?.cancel()
        _ui.value = ReplyUiState(
            threadId = threadId,
            canSend = SmsPermissions.state(getApplication()).canSend,
        )

        viewModelScope.launch {
            // 初始导入只有 90 天/2000 条；打开会话时补齐这个 thread 的旧消息。
            // 没有 READ_SMS 或被 ROM 限制时静默失败，继续用 Room 里已有的部分。
            try {
                smsRepository.importThread(threadId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 历史补拉失败不影响回复页；Room 里已有的消息仍然可用。
            }
        }
        threadJob = viewModelScope.launch {
            smsRepository.observeThread(threadId).collect { messages ->
                val previousInboundId = _ui.value.thread?.latestInbound?.id
                val thread = buildThread(threadId, messages)
                val newInboundId = thread?.latestInbound?.id
                val newInboundAt = thread?.latestInbound?.receivedAt ?: 0L
                val sentAt = _ui.value.sendLog?.sentAt ?: 0L
                val resetDraft = previousInboundId != null &&
                    newInboundId != null &&
                    newInboundId != previousInboundId &&
                    newInboundAt > sentAt
                _ui.update {
                    it.copy(
                        address = thread?.address.orEmpty(),
                        thread = thread,
                        latestInboundBody = thread?.pendingInbound?.lastOrNull()?.body
                            ?: thread?.latestInbound?.body.orEmpty(),
                        loaded = true,
                        drafts = if (resetDraft) emptyMap() else it.drafts,
                        instruction = if (resetDraft) "" else it.instruction,
                        message = if (resetDraft) null else it.message,
                    )
                }
            }
        }
        sendLogJob = viewModelScope.launch {
            sendLogRepository.observeLatestForThread(threadId).collect { log ->
                _ui.update {
                    it.copy(
                        sendLog = log,
                        sending = log?.status == SendLogRepository.STATUS_SENDING,
                    )
                }
            }
        }
        refreshPermissions()
    }

    fun refreshPermissions() {
        val state = SmsPermissions.state(getApplication())
        _ui.update { it.copy(canSend = state.canSend) }
    }

    fun setTone(tone: ReplyTone) {
        if (_ui.value.busy || _ui.value.sent) return
        _ui.update { it.copy(tone = tone, message = null) }
    }

    fun setDraft(text: String) {
        _ui.update {
            it.copy(drafts = it.drafts + (it.tone.wire to text), message = null)
        }
    }

    fun setInstruction(text: String) {
        _ui.update { it.copy(instruction = text) }
    }

    fun generateDraft() {
        val state = _ui.value
        val thread = state.thread ?: return
        if (state.busy || state.sent) return

        _ui.update { it.copy(generating = true, message = null) }
        viewModelScope.launch {
            try {
                if (ensureModelForReply() == null) {
                    _ui.update { it.copy(generating = false) }
                    return@launch
                }
                val draft = draftReplyUseCase.generate(
                    thread = thread,
                    tone = _ui.value.tone,
                    previousDraft = _ui.value.draft.takeIf { it.isNotBlank() },
                )
                _ui.update {
                    it.copy(
                        generating = false,
                        drafts = it.drafts + (it.tone.wire to draft),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ReplyUnchangedException) {
                _ui.update {
                    it.copy(
                        generating = false,
                        message = ReplyMessage(getString(R.string.reply_generate_unchanged), true),
                    )
                }
            } catch (e: ReplyTooSimilarException) {
                _ui.update {
                    it.copy(
                        generating = false,
                        message = ReplyMessage(getString(R.string.reply_short_repeated), true),
                    )
                }
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        generating = false,
                        message = ReplyMessage(
                            getString(R.string.reply_generate_failed, e.message.orEmpty()),
                            true,
                        ),
                    )
                }
            }
        }
    }

    fun reviseDraft() {
        val state = _ui.value
        val thread = state.thread ?: return
        if (state.busy || state.sent) return
        val instruction = state.instruction.trim()
        if (instruction.isEmpty()) {
            _ui.update { it.copy(message = ReplyMessage(getString(R.string.reply_empty_instruction), true)) }
            return
        }
        if (state.draft.isBlank()) {
            _ui.update { it.copy(message = ReplyMessage(getString(R.string.reply_empty_draft), true)) }
            return
        }

        _ui.update { it.copy(revising = true, message = null) }
        viewModelScope.launch {
            try {
                if (ensureModelForReply() == null) {
                    _ui.update { it.copy(revising = false) }
                    return@launch
                }
                val draft = draftReplyUseCase.revise(
                    thread = thread,
                    tone = _ui.value.tone,
                    currentDraft = _ui.value.draft,
                    instruction = instruction,
                )
                _ui.update {
                    it.copy(
                        revising = false,
                        drafts = it.drafts + (it.tone.wire to draft),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ReplyUnchangedException) {
                _ui.update {
                    it.copy(
                        revising = false,
                        message = ReplyMessage(getString(R.string.reply_revise_unchanged), true),
                    )
                }
            } catch (e: ReplyTooSimilarException) {
                _ui.update {
                    it.copy(
                        revising = false,
                        message = ReplyMessage(getString(R.string.reply_short_repeated), true),
                    )
                }
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        revising = false,
                        message = ReplyMessage(
                            getString(R.string.reply_revise_failed, e.message.orEmpty()),
                            true,
                        ),
                    )
                }
            }
        }
    }

    fun send() {
        val state = _ui.value
        val thread = state.thread ?: return
        val body = state.draft.trim()
        if (state.busy || state.sent) return
        if (body.isEmpty()) {
            _ui.update { it.copy(message = ReplyMessage(getString(R.string.reply_empty_draft), true)) }
            return
        }
        if (!state.canSend) {
            _ui.update { it.copy(message = ReplyMessage(getString(R.string.reply_send_no_permission), true)) }
            return
        }

        _ui.update { it.copy(sending = true, message = null) }
        viewModelScope.launch {
            try {
                val result = smsSender.send(
                    threadId = thread.threadId,
                    address = state.address,
                    body = body,
                    draftHash = draftHash(thread.threadId, body),
                )
                _ui.update {
                    when (result) {
                        is SendResult.Submitted -> {
                            val logStatus = it.sendLog?.status
                            it.copy(
                                sending = logStatus == null ||
                                    logStatus == SendLogRepository.STATUS_SENDING,
                                message = ReplyMessage(
                                    getString(R.string.reply_send_submitted),
                                    false,
                                ),
                            )
                        }
                        is SendResult.PermissionDenied -> it.copy(
                            sending = false,
                            message = ReplyMessage(getString(R.string.reply_send_no_permission), true),
                        )
                        is SendResult.Failed -> it.copy(
                            sending = false,
                            message = ReplyMessage(
                                getString(R.string.reply_send_failed, result.error),
                                true,
                            ),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        sending = false,
                        message = ReplyMessage(
                            getString(R.string.reply_send_failed, e.message.orEmpty()),
                            true,
                        ),
                    )
                }
            }
        }
    }

    fun dismissMessage() {
        _ui.update { it.copy(message = null) }
    }

    private fun ensureModelForReply(): String? {
        (localLlm.state.value as? LlmState.Ready)?.let { return it.modelName }
        _ui.update { it.copy(message = ReplyMessage(getString(R.string.reply_no_model), true)) }
        return null
    }

    /** 用户点击模型状态条的「加载模型」。 */
    fun loadModel() {
        val model = modelStore.selectedModel() ?: run {
            _ui.update { it.copy(message = ReplyMessage(getString(R.string.reply_no_model), true)) }
            return
        }
        container.appScope.launch {
            try {
                localLlm.load(model)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        message = ReplyMessage(
                            getString(R.string.reply_model_failed, e.message.orEmpty()),
                            true,
                        ),
                    )
                }
            }
        }
    }

    private fun buildThread(threadId: String, messages: List<MessageEntity>): ConversationThread? {
        val sorted = messages.sortedBy { it.receivedAt }
        if (sorted.isEmpty()) return null
        val latest = sorted.last()
        val latestInbound = sorted.lastOrNull { it.type == Telephony.Sms.MESSAGE_TYPE_INBOX }
        val latestOutbound = sorted.lastOrNull { it.type == Telephony.Sms.MESSAGE_TYPE_SENT }
        val pending = sorted.filter { message ->
            message.type == Telephony.Sms.MESSAGE_TYPE_INBOX &&
                (latestOutbound == null || message.receivedAt > latestOutbound.receivedAt)
        }
        return ConversationThread(
            threadId = threadId,
            address = latestInbound?.sender?.takeIf { it.isNotBlank() } ?: latest.sender,
            messages = sorted,
            latestMessage = latest,
            latestInbound = latestInbound,
            latestOutbound = latestOutbound,
            pendingInbound = pending,
            needsReply = pending.isNotEmpty(),
            summary = null,
        )
    }

    private fun draftHash(threadId: String, body: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$threadId\u0000$body".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xFF) }
    }

    private fun getString(resId: Int, vararg args: Any): String =
        getApplication<Application>().getString(resId, *args)
}
