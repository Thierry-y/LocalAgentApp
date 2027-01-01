package com.yty.localagent.ui.gmail

import android.app.Application
import android.content.Intent
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yty.localagent.LocalAgentApplication
import com.yty.localagent.R
import com.yty.localagent.core.llm.LlmState
import com.yty.localagent.data.db.GmailMessageEntity
import com.yty.localagent.data.gmail.GmailApiException
import com.yty.localagent.data.gmail.GmailAuthException
import com.yty.localagent.data.gmail.GmailAuthState
import com.yty.localagent.data.gmail.GmailOAuthConfig
import com.yty.localagent.data.gmail.MailAddressParser
import com.yty.localagent.data.gmail.RecipientCandidate
import com.yty.localagent.domain.mail.EmailDraftException
import com.yty.localagent.domain.mail.EmailPlan
import com.yty.localagent.domain.mail.EmailTone
import com.yty.localagent.domain.mail.agent.EmailAgentCancelledException
import com.yty.localagent.domain.mail.agent.EmailAgentFatalException
import com.yty.localagent.domain.mail.agent.EmailAgentResult
import com.yty.localagent.domain.mail.agent.EmailAgentSearchApproval
import com.yty.localagent.domain.mail.agent.EmailAgentStopReason
import com.yty.localagent.domain.mail.agent.EmailAgentTimeoutException
import com.yty.localagent.domain.mail.agent.EmailAgentUserInteraction
import com.yty.localagent.domain.mail.agent.EmailAgentUserResponse
import com.yty.localagent.domain.mail.agent.EmailEvidence
import com.yty.localagent.domain.mail.agent.EmailReplySafetyReason
import com.yty.localagent.domain.mail.agent.EmailReplySafetyWarning
import com.yty.localagent.domain.mail.agent.GmailEmailAgentToolbox
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class GmailUiMessage(val text: String, val isError: Boolean)

enum class GmailTab { UNREAD, COMPOSE, ACCOUNT }

enum class ReplyMode { NORMAL, AGENT }

data class AgentQuestionState(
    val id: Long,
    val question: String,
    val suggestions: List<String>,
)

data class AgentSearchApprovalState(
    val id: Long,
    val query: String,
    val from: String?,
    val limit: Int,
)

data class GmailUiState(
    val auth: GmailAuthState = GmailAuthState.Disconnected,
    val tab: GmailTab = GmailTab.UNREAD,
    val messages: List<GmailMessageEntity> = emptyList(),
    val needsReplyCount: Int = 0,
    val totalCount: Int = 0,
    val lastSyncAt: Long? = null,
    val syncing: Boolean = false,
    val opened: GmailMessageEntity? = null,
    val llm: LlmState = LlmState.Idle,
    val selectedModelName: String? = null,
    val selectionLoaded: Boolean = false,
    val info: GmailUiMessage? = null,
    val error: GmailUiMessage? = null,
    val clientId: String = GmailOAuthConfig.clientId,
    val redirectUri: String = GmailOAuthConfig.redirectUri.toString(),
    val signatureName: String = "",
    // Compose
    val instruction: String = "",
    val recipientQuery: String = "",
    val plan: EmailPlan? = null,
    val candidates: List<RecipientCandidate> = emptyList(),
    val selectedRecipient: RecipientCandidate? = null,
    val manualAddress: String = "",
    val subject: String = "",
    val body: String = "",
    val tone: EmailTone = EmailTone.FORMAL,
    val planning: Boolean = false,
    val writing: Boolean = false,
    val sending: Boolean = false,
    val savedDraftId: String? = null,
    val composeSent: Boolean = false,
    // Reply inside the opened message
    val replyInstruction: String = "",
    val replyBody: String = "",
    val replyTone: EmailTone = EmailTone.FORMAL,
    val replyGenerating: Boolean = false,
    val replySending: Boolean = false,
    val replySent: Boolean = false,
    val replyMode: ReplyMode = ReplyMode.NORMAL,
    val agentRunning: Boolean = false,
    val agentToolCalls: Int = 0,
    val agentElapsedMs: Long = 0,
    val agentProgressLabel: String = "",
    val agentQuestion: AgentQuestionState? = null,
    val agentSearchApproval: AgentSearchApprovalState? = null,
    val agentEvidence: List<EmailEvidence> = emptyList(),
    val agentNotice: String? = null,
) {
    val configured: Boolean get() = auth !is GmailAuthState.NotConfigured
    val signedIn: Boolean get() = auth is GmailAuthState.Connected

    val recipientAddress: String?
        get() = selectedRecipient?.address
            ?: manualAddress.trim().takeIf { MailAddressParser.isEmail(it) }

    val recipientLabel: String?
        get() = selectedRecipient?.displayName
            ?: plan?.recipientQuery?.takeIf { it.isNotBlank() && !MailAddressParser.isEmail(it) }

    val canSend: Boolean
        get() = recipientAddress != null && subject.isNotBlank() &&
            body.isNotBlank() && !sending && !composeSent

    val busy: Boolean
        get() = planning || writing || sending || replyGenerating || replySending || syncing ||
            agentRunning
}

/**
 * Gmail 页面的唯一状态源。UI 只读 StateFlow；发信前必须经过确认对话框，
 * 这里不做「自动发送」，只负责把草稿/发送结果落回状态。
 */
class GmailViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as LocalAgentApplication).container
    private val repository = container.gmailRepository
    private val recipientRepository = container.recipientRepository
    private val composeUseCase = container.composeEmailUseCase
    private val auth = container.gmailAuth
    private val credentials = container.gmailCredentials
    private val localLlm = container.localLlm
    private val modelStore = container.modelStore

    private val _ui = MutableStateFlow(
        GmailUiState(
            auth = auth.state.value,
            lastSyncAt = repository.lastSyncAt.takeIf { it > 0 },
            signatureName = container.gmailCredentials.signatureName().orEmpty(),
        ),
    )
    val ui: StateFlow<GmailUiState> = _ui.asStateFlow()

    private var detailJob: Job? = null
    private var autoSyncDone = false
    private var agentJob: Job? = null
    private var agentTickerJob: Job? = null
    private var pendingQuestion: CompletableDeferred<EmailAgentUserResponse>? = null
    private var pendingApproval: CompletableDeferred<Boolean>? = null
    private var questionCounter = 0L
    private var agentStartedAt = 0L
    private var agentWaitedMs = 0L
    private var agentWaitingSince: Long? = null

    init {
        viewModelScope.launch {
            repository.messages.collect { messages ->
                _ui.update { it.copy(messages = messages) }
            }
        }
        viewModelScope.launch {
            repository.needsReplyCount.collect { count ->
                _ui.update { it.copy(needsReplyCount = count) }
            }
        }
        viewModelScope.launch {
            repository.totalCount.collect { count -> _ui.update { it.copy(totalCount = count) } }
        }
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
        viewModelScope.launch {
            auth.state.collect { state ->
                val wasSignedIn = _ui.value.signedIn
                _ui.update { it.copy(auth = state) }
                if (state is GmailAuthState.Connected && _ui.value.signatureName.isBlank()) {
                    // 没设置过署名时，先用邮箱前缀兜底；Account 页可以改成真实姓名。
                    _ui.update { it.copy(signatureName = state.email.substringBefore('@')) }
                }
                if (state is GmailAuthState.Connected && (!wasSignedIn || !autoSyncDone)) {
                    autoSyncDone = true
                    sync()
                }
            }
        }
    }

    fun setTab(tab: GmailTab) {
        _ui.update { it.copy(tab = tab) }
    }

    fun startLogin(): Intent? = runCatching { auth.authorizationIntent() }
        .onFailure {
            auth.cancelAuthorization()
            showError(it)
        }
        .getOrNull()

    fun onAuthResult(intent: Intent?) {
        if (intent == null) {
            auth.cancelAuthorization()
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(syncing = true) }
            try {
                auth.completeAuthorization(intent)
                val email = (auth.state.value as? GmailAuthState.Connected)?.email.orEmpty()
                _ui.update {
                    it.copy(info = GmailUiMessage(getString(R.string.gmail_connected, email), false))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showError(e)
            } finally {
                _ui.update { it.copy(syncing = false) }
            }
            if (_ui.value.signedIn) sync()
        }
    }

    fun sync() {
        if (_ui.value.syncing) return
        if (!_ui.value.signedIn) {
            showError(GmailAuthException("Sign in to Gmail first."))
            return
        }
        _ui.update { it.copy(syncing = true, error = null) }
        viewModelScope.launch {
            try {
                val result = repository.syncInbox()
                _ui.update {
                    it.copy(
                        syncing = false,
                        lastSyncAt = repository.lastSyncAt.takeIf { at -> at > 0 },
                        info = GmailUiMessage(
                            getString(
                                R.string.gmail_sync_result,
                                result.needsReplyFound,
                                result.fetched,
                                result.inserted,
                            ),
                            false,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(syncing = false) }
                showError(e)
            }
        }
    }

    fun openMessage(id: String) {
        cancelAgentInternal()
        detailJob?.cancel()
        val fromList = _ui.value.messages.firstOrNull { it.id == id }
        _ui.update {
            it.copy(
                opened = fromList,
                tab = GmailTab.UNREAD,
                replyInstruction = "",
                replyBody = "",
                replyTone = EmailTone.FORMAL,
                replySent = false,
                replyGenerating = false,
                replySending = false,
                error = null,
                replyMode = ReplyMode.NORMAL,
                agentRunning = false,
                agentToolCalls = 0,
                agentElapsedMs = 0,
                agentProgressLabel = "",
                agentQuestion = null,
                agentSearchApproval = null,
                agentEvidence = emptyList(),
                agentNotice = null,
            )
        }
        detailJob = viewModelScope.launch {
            repository.observeMessage(id).collect { entity ->
                if (entity != null) _ui.update { it.copy(opened = entity) }
            }
        }
        viewModelScope.launch { runCatching { repository.markRead(id) } }
    }

    fun closeMessage() {
        cancelAgentInternal()
        detailJob?.cancel()
        detailJob = null
        _ui.update {
            it.copy(
                opened = null,
                replyInstruction = "",
                replyBody = "",
                replySent = false,
                info = null,
                replyMode = ReplyMode.NORMAL,
                agentRunning = false,
                agentToolCalls = 0,
                agentElapsedMs = 0,
                agentProgressLabel = "",
                agentQuestion = null,
                agentSearchApproval = null,
                agentEvidence = emptyList(),
                agentNotice = null,
            )
        }
    }

    fun updateInstruction(value: String) {
        _ui.update { it.copy(instruction = value, composeSent = false) }
    }

    fun updateRecipientQuery(value: String) {
        _ui.update {
            it.copy(
                recipientQuery = value,
                selectedRecipient = null,
                manualAddress = if (MailAddressParser.isEmail(value)) value.trim() else it.manualAddress,
                savedDraftId = null,
                composeSent = false,
            )
        }
    }

    fun findRecipients() {
        val state = _ui.value
        if (state.planning || state.writing) return
        val query = state.recipientQuery.trim()
        if (query.isEmpty()) {
            showInfo(getString(R.string.gmail_need_recipient))
            return
        }
        viewModelScope.launch {
            val candidates = resolveEmailCandidates(query)
            val auto = candidates.singleOrNull()
            _ui.update {
                it.copy(
                    candidates = candidates,
                    selectedRecipient = auto,
                    manualAddress = if (auto == null && MailAddressParser.isEmail(query)) query else "",
                )
            }
        }
    }

    fun selectRecipient(candidate: RecipientCandidate) {
        _ui.update {
            it.copy(
                selectedRecipient = candidate,
                manualAddress = "",
                savedDraftId = null,
                composeSent = false,
            )
        }
    }

    fun clearRecipientSelection() {
        _ui.update { it.copy(selectedRecipient = null) }
    }

    fun updateManualAddress(value: String) {
        _ui.update {
            it.copy(
                manualAddress = value,
                selectedRecipient = null,
                savedDraftId = null,
                composeSent = false,
            )
        }
    }

    fun updateSubject(value: String) {
        _ui.update { it.copy(subject = value, savedDraftId = null, composeSent = false) }
    }

    fun updateBody(value: String) {
        _ui.update { it.copy(body = value, savedDraftId = null, composeSent = false) }
    }

    fun setTone(tone: EmailTone) {
        _ui.update { it.copy(tone = tone, savedDraftId = null, composeSent = false) }
    }

    fun updateSignatureName(value: String) {
        _ui.update { it.copy(signatureName = value.replace(Regex("[\\r\\n]+"), " ").take(30)) }
    }

    fun saveSignature() {
        val name = _ui.value.signatureName.trim()
        if (name.isEmpty()) {
            showInfo(getString(R.string.gmail_signature_empty))
            return
        }
        runCatching { credentials.saveSignatureName(name) }
            .onSuccess {
                _ui.update { it.copy(signatureName = name) }
                showInfo(getString(R.string.gmail_signature_saved))
            }
            .onFailure { showError(it) }
    }

    /** 不依赖模型的手动写信入口：模型不可用或解析失败时仍然能发邮件。 */
    fun startManualCompose() {
        if (_ui.value.planning || _ui.value.writing) return
        _ui.update {
            it.copy(
                plan = EmailPlan(
                    recipientQuery = "",
                    subject = "",
                    intent = it.instruction.trim(),
                    tone = EmailTone.FORMAL,
                ),
                subject = "",
                body = "",
                recipientQuery = "",
                candidates = emptyList(),
                selectedRecipient = null,
                manualAddress = "",
                savedDraftId = null,
                composeSent = false,
                error = null,
            )
        }
    }

    /**
     * 两段式：先让模型拆出收件人/主题/意图，再生成正文。收件人由本地缓存命中，
     * 命中多个时只展示候选，不自动任选。
     */
    fun composeFromInstruction() {
        val instruction = _ui.value.instruction.trim()
        if (instruction.isEmpty()) {
            showInfo(getString(R.string.gmail_need_instruction))
            return
        }
        if (_ui.value.planning || _ui.value.writing) return

        _ui.update {
            it.copy(
                planning = true,
                writing = false,
                info = null,
                error = null,
                plan = null,
                candidates = emptyList(),
                selectedRecipient = null,
                manualAddress = "",
                subject = "",
                body = "",
                savedDraftId = null,
                composeSent = false,
            )
        }
        viewModelScope.launch {
            try {
                if (!ensureModel()) return@launch
                val plan = composeUseCase.plan(instruction)
                _ui.update {
                    it.copy(
                        plan = plan,
                        recipientQuery = plan.recipientQuery,
                        subject = plan.subject,
                        tone = plan.tone,
                        planning = false,
                        writing = true,
                    )
                }
                val candidates = if (plan.recipientQuery.isBlank()) {
                    emptyList()
                } else {
                    resolveEmailCandidates(plan.recipientQuery)
                }
                val auto = candidates.singleOrNull()
                _ui.update {
                    it.copy(
                        candidates = candidates,
                        selectedRecipient = auto,
                        manualAddress = if (auto == null && MailAddressParser.isEmail(plan.recipientQuery)) {
                            plan.recipientQuery
                        } else {
                            ""
                        },
                    )
                }
                val body = composeUseCase.writeBody(
                    plan = plan,
                    recipientLabel = auto?.displayName
                        ?: plan.recipientQuery.takeIf { it.isNotBlank() },
                    address = auto?.address,
                    signatureName = signatureForGeneration(),
                )
                _ui.update {
                    it.copy(
                        body = body,
                        writing = false,
                        info = GmailUiMessage(getString(R.string.gmail_draft_generated), false),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(planning = false, writing = false) }
                showError(e)
            } finally {
                // ensureModel() 失败时直接 return，别把界面永远锁在「生成中」。
                _ui.update {
                    if (it.planning || it.writing) it.copy(planning = false, writing = false) else it
                }
            }
        }
    }

    fun regenerateBody() {
        val state = _ui.value
        val plan = state.plan ?: return
        if (state.writing) return
        _ui.update { it.copy(writing = true, error = null) }
        viewModelScope.launch {
            try {
                if (!ensureModel()) return@launch
                val body = composeUseCase.writeBody(
                    plan = plan.copy(tone = state.tone, subject = state.subject),
                    recipientLabel = state.recipientLabel,
                    address = state.recipientAddress,
                    signatureName = signatureForGeneration(),
                )
                _ui.update {
                    it.copy(
                        body = body,
                        writing = false,
                        savedDraftId = null,
                        composeSent = false,
                        info = GmailUiMessage(getString(R.string.gmail_draft_regenerated), false),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(writing = false) }
                showError(e)
            } finally {
                _ui.update { if (it.writing) it.copy(writing = false) else it }
            }
        }
    }

    fun saveDraft() {
        val state = _ui.value
        val address = state.recipientAddress
        if (address == null) {
            showInfo(getString(R.string.gmail_need_recipient))
            return
        }
        if (state.body.isBlank()) {
            showInfo(getString(R.string.gmail_need_body))
            return
        }
        if (state.sending) return

        _ui.update { it.copy(sending = true, error = null) }
        viewModelScope.launch {
            try {
                val draft = repository.createDraft(address, state.subject, state.body)
                rememberRecipient(address, state)
                _ui.update {
                    it.copy(
                        sending = false,
                        savedDraftId = draft.draftId,
                        info = GmailUiMessage(getString(R.string.gmail_draft_saved), false),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(sending = false) }
                showError(e)
            }
        }
    }

    /** 发送前 UI 已经弹过确认框；这里先建草稿再发送，失败能在 Gmail 草稿箱找回。 */
    fun sendComposed() {
        val state = _ui.value
        val address = state.recipientAddress
        if (address == null) {
            showInfo(getString(R.string.gmail_need_recipient))
            return
        }
        if (state.body.isBlank()) {
            showInfo(getString(R.string.gmail_need_body))
            return
        }
        if (state.sending) return

        _ui.update { it.copy(sending = true, error = null) }
        viewModelScope.launch {
            try {
                val draftId = state.savedDraftId
                    ?: repository.createDraft(address, state.subject, state.body).draftId
                repository.sendDraft(draftId)
                rememberRecipient(address, state)
                _ui.update {
                    it.copy(
                        sending = false,
                        savedDraftId = draftId,
                        composeSent = true,
                        info = GmailUiMessage(getString(R.string.gmail_sent), false),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(sending = false) }
                showError(e)
            }
        }
    }

    fun updateReplyInstruction(value: String) {
        _ui.update { it.copy(replyInstruction = value) }
    }

    fun updateReplyBody(value: String) {
        _ui.update { it.copy(replyBody = value) }
    }

    fun setReplyTone(tone: EmailTone) {
        _ui.update { it.copy(replyTone = tone) }
    }

    fun setReplyMode(mode: ReplyMode) {
        if (_ui.value.agentRunning) return
        _ui.update {
            it.copy(
                replyMode = mode,
                agentEvidence = emptyList(),
                agentNotice = null,
                agentSearchApproval = null,
                agentToolCalls = 0,
                agentElapsedMs = 0,
                agentProgressLabel = "",
            )
        }
    }

    fun generateReply() {
        if (_ui.value.replyMode == ReplyMode.AGENT) generateAgentReply() else generateNormalReply()
    }

    private fun generateNormalReply() {
        val message = _ui.value.opened ?: return
        val state = _ui.value
        if (state.replyGenerating || state.replySending || state.agentRunning) return
        _ui.update {
            it.copy(
                replyGenerating = true,
                error = null,
                agentEvidence = emptyList(),
                agentNotice = null,
                agentSearchApproval = null,
                agentToolCalls = 0,
                agentElapsedMs = 0,
                agentProgressLabel = "",
            )
        }
        viewModelScope.launch {
            try {
                if (!ensureModel()) return@launch
                val body = composeUseCase.writeReply(
                    fromLabel = message.fromName ?: message.fromAddress,
                    subject = message.subject,
                    originalBody = message.bodyText,
                    instruction = state.replyInstruction,
                    tone = state.replyTone,
                    signatureName = signatureForGeneration(),
                )
                _ui.update {
                    it.copy(
                        replyBody = body,
                        replyGenerating = false,
                        replySent = false,
                        info = GmailUiMessage(getString(R.string.gmail_reply_generated), false),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(replyGenerating = false) }
                showError(e)
            } finally {
                _ui.update { if (it.replyGenerating) it.copy(replyGenerating = false) else it }
            }
        }
    }

    private fun generateAgentReply() {
        val message = _ui.value.opened ?: return
        val state = _ui.value
        if (state.replyGenerating || state.replySending || state.agentRunning) return
        _ui.update {
            it.copy(
                replyGenerating = true,
                agentRunning = true,
                agentToolCalls = 0,
                agentElapsedMs = 0,
                agentProgressLabel = "",
                agentEvidence = emptyList(),
                agentNotice = null,
                agentSearchApproval = null,
                error = null,
                info = null,
            )
        }
        startAgentTimer()
        agentJob = viewModelScope.launch {
            try {
                if (!ensureModel()) return@launch
                if (!ensureAgentModelSupport()) return@launch
                val toolbox = GmailEmailAgentToolbox(
                    repository = repository,
                    interaction = AgentInteraction(),
                    promptBuilder = container.emailAgentPromptBuilder,
                )
                val result = container.emailReplyAgentUseCase.run(
                    message = message,
                    tone = state.replyTone,
                    instruction = state.replyInstruction,
                    signatureName = signatureForGeneration(),
                    toolbox = toolbox,
                    onProgress = { progress ->
                        _ui.update {
                            it.copy(
                                agentToolCalls = progress.toolCalls,
                                agentElapsedMs = progress.elapsedMs,
                                agentProgressLabel = progress.label,
                            )
                        }
                    },
                )
                if (result.safety.blocked) {
                    val reasons = result.safety.blockedReasons.joinToString("、") {
                        safetyReasonLabel(it)
                    }
                    _ui.update {
                        it.copy(
                            replyGenerating = false,
                            agentRunning = false,
                            agentToolCalls = result.toolCalls,
                            agentElapsedMs = result.elapsedMs,
                            agentEvidence = result.evidence,
                            agentNotice = null,
                            agentProgressLabel = "",
                            error = GmailUiMessage(
                                getString(R.string.gmail_agent_safety_blocked, reasons),
                                true,
                            ),
                            info = null,
                        )
                    }
                } else {
                    _ui.update {
                        it.copy(
                            replyBody = result.draft,
                            replySent = false,
                            replyGenerating = false,
                            agentRunning = false,
                            agentToolCalls = result.toolCalls,
                            agentElapsedMs = result.elapsedMs,
                            agentEvidence = result.evidence,
                            agentNotice = agentNotice(result),
                            agentProgressLabel = "",
                            error = null,
                            info = GmailUiMessage(getString(R.string.gmail_reply_generated), false),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: EmailAgentCancelledException) {
                _ui.update {
                    it.copy(info = GmailUiMessage(getString(R.string.gmail_agent_cancelled), false))
                }
            } catch (e: EmailAgentTimeoutException) {
                _ui.update {
                    it.copy(error = GmailUiMessage(getString(R.string.gmail_agent_timeout), true))
                }
            } catch (e: EmailAgentFatalException) {
                if (e.needsReauth) auth.invalidateForReauth(e.message.orEmpty())
                _ui.update {
                    it.copy(
                        error = GmailUiMessage(
                            e.message ?: getString(R.string.gmail_error, ""),
                            true,
                        ),
                    )
                }
            } catch (e: Exception) {
                _ui.update { it.copy(error = GmailUiMessage(userMessage(e), true)) }
            } finally {
                pendingQuestion?.let { if (!it.isCompleted) it.complete(EmailAgentUserResponse.Cancelled) }
                pendingApproval?.let { if (!it.isCompleted) it.complete(false) }
                pendingQuestion = null
                pendingApproval = null
                stopAgentTimer()
                _ui.update {
                    it.copy(
                        replyGenerating = false,
                        agentRunning = false,
                        agentQuestion = null,
                        agentSearchApproval = null,
                        agentProgressLabel = "",
                    )
                }
            }
        }
    }

    fun answerAgentQuestion(text: String) {
        val answer = text.trim()
        if (answer.isEmpty()) return
        val deferred = pendingQuestion ?: return
        if (!deferred.isCompleted) deferred.complete(EmailAgentUserResponse.Answer(answer))
    }

    fun declineAgentQuestion() {
        val deferred = pendingQuestion ?: return
        if (!deferred.isCompleted) deferred.complete(EmailAgentUserResponse.NoInfo)
    }

    fun cancelAgent() {
        val deferred = pendingQuestion
        if (deferred != null && !deferred.isCompleted) {
            deferred.complete(EmailAgentUserResponse.Cancelled)
        }
        pendingApproval?.let { if (!it.isCompleted) it.complete(false) }
        agentJob?.cancel()
        viewModelScope.launch { runCatching { localLlm.cancel() } }
        _ui.update {
            it.copy(
                agentQuestion = null,
                agentSearchApproval = null,
                agentProgressLabel = getString(R.string.gmail_agent_cancelling),
            )
        }
    }

    fun allowAgentSearch() {
        val deferred = pendingApproval ?: return
        if (!deferred.isCompleted) deferred.complete(true)
    }

    fun rejectAgentSearch() {
        val deferred = pendingApproval ?: return
        if (!deferred.isCompleted) deferred.complete(false)
    }

    private inner class AgentInteraction : EmailAgentUserInteraction {
        override suspend fun ask(
            question: String,
            suggestions: List<String>,
        ): EmailAgentUserResponse {
            val deferred = CompletableDeferred<EmailAgentUserResponse>()
            pendingQuestion = deferred
            agentWaitingSince = SystemClock.elapsedRealtime()
            val id = ++questionCounter
            _ui.update {
                it.copy(agentQuestion = AgentQuestionState(id, question, suggestions))
            }
            return try {
                deferred.await()
            } finally {
                _ui.update {
                    if (it.agentQuestion?.id == id) it.copy(agentQuestion = null) else it
                }
                if (pendingQuestion === deferred) pendingQuestion = null
                resumeAgentTimer()
            }
        }

        override suspend fun approveSearch(request: EmailAgentSearchApproval): Boolean {
            val deferred = CompletableDeferred<Boolean>()
            pendingApproval = deferred
            agentWaitingSince = SystemClock.elapsedRealtime()
            val id = ++questionCounter
            _ui.update {
                it.copy(
                    agentSearchApproval = AgentSearchApprovalState(
                        id = id,
                        query = request.query,
                        from = request.from,
                        limit = request.limit,
                    ),
                )
            }
            return try {
                deferred.await()
            } finally {
                _ui.update {
                    if (it.agentSearchApproval?.id == id) {
                        it.copy(agentSearchApproval = null)
                    } else {
                        it
                    }
                }
                if (pendingApproval === deferred) pendingApproval = null
                resumeAgentTimer()
            }
        }
    }

    private fun startAgentTimer() {
        agentStartedAt = SystemClock.elapsedRealtime()
        agentWaitedMs = 0L
        agentWaitingSince = null
        agentTickerJob?.cancel()
        agentTickerJob = viewModelScope.launch {
            while (isActive) {
                val now = SystemClock.elapsedRealtime()
                val waiting = agentWaitingSince?.let { now - it } ?: 0L
                val elapsed = (now - agentStartedAt - agentWaitedMs - waiting).coerceAtLeast(0L)
                _ui.update { if (it.agentRunning) it.copy(agentElapsedMs = elapsed) else it }
                delay(500L)
            }
        }
    }

    private fun stopAgentTimer() {
        agentTickerJob?.cancel()
        agentTickerJob = null
        agentWaitingSince = null
    }

    private fun resumeAgentTimer() {
        val since = agentWaitingSince ?: return
        agentWaitedMs += (SystemClock.elapsedRealtime() - since).coerceAtLeast(0L)
        agentWaitingSince = null
    }

    fun sendReply() {
        val message = _ui.value.opened ?: return
        val body = _ui.value.replyBody.trim()
        if (body.isEmpty()) {
            showInfo(getString(R.string.gmail_need_body))
            return
        }
        if (_ui.value.replySending || _ui.value.agentRunning) return
        _ui.update { it.copy(replySending = true, error = null) }
        viewModelScope.launch {
            try {
                repository.sendReply(message, body)
                runCatching {
                    recipientRepository.remember(
                        address = message.fromAddress,
                        displayName = message.fromName,
                        source = "gmail",
                    )
                }
                _ui.update {
                    it.copy(
                        replySending = false,
                        replySent = true,
                        info = GmailUiMessage(getString(R.string.gmail_reply_sent), false),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(replySending = false) }
                showError(e)
            }
        }
    }

    fun disconnect() {
        cancelAgentInternal()
        auth.disconnect()
        viewModelScope.launch {
            runCatching {
                repository.clearLocal()
                recipientRepository.clear()
            }
            _ui.update {
                it.copy(
                    messages = emptyList(),
                    needsReplyCount = 0,
                    totalCount = 0,
                    lastSyncAt = null,
                    opened = null,
                    info = GmailUiMessage(getString(R.string.gmail_signed_out), false),
                )
            }
        }
    }

    fun clearCache() {
        cancelAgentInternal()
        viewModelScope.launch {
            runCatching {
                repository.clearLocal()
                recipientRepository.clear()
            }.onSuccess {
                _ui.update { it.copy(info = GmailUiMessage(getString(R.string.gmail_cleared), false)) }
            }.onFailure { showError(it) }
        }
    }

    fun dismissMessage() {
        _ui.update { it.copy(info = null, error = null) }
    }

    override fun onCleared() {
        pendingQuestion?.let { if (!it.isCompleted) it.complete(EmailAgentUserResponse.Cancelled) }
        pendingApproval?.let { if (!it.isCompleted) it.complete(false) }
        pendingQuestion = null
        pendingApproval = null
        agentJob?.cancel()
        // viewModelScope 即将取消；用 appScope 发取消信号，避免模型原生调用继续占着引擎。
        container.appScope.launch { runCatching { localLlm.cancel() } }
        super.onCleared()
    }

    private fun signatureForGeneration(): String =
        _ui.value.signatureName.trim().ifBlank {
            auth.accountEmail?.substringBefore('@').orEmpty()
        }

    private fun cancelAgentInternal() {
        val hadAgent = _ui.value.agentRunning || agentJob?.isActive == true ||
            pendingQuestion != null || pendingApproval != null
        pendingQuestion?.let { if (!it.isCompleted) it.complete(EmailAgentUserResponse.Cancelled) }
        pendingApproval?.let { if (!it.isCompleted) it.complete(false) }
        pendingQuestion = null
        pendingApproval = null
        agentJob?.cancel()
        if (hadAgent) {
            viewModelScope.launch { runCatching { localLlm.cancel() } }
        }
        stopAgentTimer()
        _ui.update {
            it.copy(
                agentRunning = false,
                replyGenerating = false,
                agentQuestion = null,
                agentSearchApproval = null,
                agentProgressLabel = "",
            )
        }
    }

    private fun agentNotice(result: EmailAgentResult): String? {
        val notes = ArrayList<String>()
        when (result.stopReason) {
            EmailAgentStopReason.TOOL_LIMIT ->
                notes += getString(R.string.gmail_agent_tool_limit)
            EmailAgentStopReason.TIME_LIMIT ->
                notes += getString(R.string.gmail_agent_time_limit)
            EmailAgentStopReason.COMPLETED -> Unit
        }
        if (result.evidence.isEmpty()) {
            notes += getString(R.string.gmail_agent_no_evidence)
        }
        if (result.safety.warnings.contains(EmailReplySafetyWarning.CROSS_THREAD_EVIDENCE)) {
            notes += getString(R.string.gmail_agent_cross_thread_warning)
        }
        return notes.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    private fun safetyReasonLabel(reason: EmailReplySafetyReason): String = when (reason) {
        EmailReplySafetyReason.PASSWORD -> getString(R.string.gmail_safety_password)
        EmailReplySafetyReason.VERIFICATION_CODE -> getString(R.string.gmail_safety_verification_code)
        EmailReplySafetyReason.CARD_NUMBER -> getString(R.string.gmail_safety_card_number)
        EmailReplySafetyReason.CVV -> getString(R.string.gmail_safety_cvv)
        EmailReplySafetyReason.PRIVATE_KEY -> getString(R.string.gmail_safety_private_key)
        EmailReplySafetyReason.API_KEY -> getString(R.string.gmail_safety_api_key)
        EmailReplySafetyReason.BANK_ACCOUNT -> getString(R.string.gmail_safety_bank_account)
    }

    private suspend fun ensureAgentModelSupport(): Boolean {
        val model = modelStore.selectedModel()
        if (model == null) {
            _ui.update {
                it.copy(error = GmailUiMessage(getString(R.string.gmail_no_model), true))
            }
            return false
        }
        val inspection = runCatching { modelStore.inspect(model) }.getOrNull()
        if (inspection?.supportsTools != true) {
            _ui.update {
                it.copy(
                    error = GmailUiMessage(
                        getString(R.string.gmail_agent_unsupported_model),
                        true,
                    ),
                )
            }
            return false
        }
        return true
    }

    private suspend fun resolveEmailCandidates(query: String): List<RecipientCandidate> =
        recipientRepository.resolve(query).filter { MailAddressParser.isEmail(it.address) }

    /**
     * 这里只检查模型是否就绪，不自动加载。未加载时把提示交给页面顶部状态条，
     * 用户点「加载模型」后才真正触发加载。
     */
    private fun ensureModel(): Boolean {
        (localLlm.state.value as? LlmState.Ready)?.let { return true }
        if (localLlm.state.value is LlmState.Loading) {
            _ui.update {
                it.copy(info = GmailUiMessage(getString(R.string.gmail_model_loading), false))
            }
        } else {
            _ui.update {
                it.copy(error = GmailUiMessage(getString(R.string.gmail_no_model), true))
            }
        }
        return false
    }

    /** 用户点击模型状态条的「加载模型」。 */
    fun loadModel() {
        val model = modelStore.selectedModel() ?: run {
            _ui.update {
                it.copy(error = GmailUiMessage(getString(R.string.gmail_no_model), true))
            }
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
                        error = GmailUiMessage(
                            getString(R.string.gmail_model_failed, e.message.orEmpty()),
                            true,
                        ),
                    )
                }
            }
        }
    }

    private suspend fun rememberRecipient(address: String, state: GmailUiState) {
        runCatching {
            recipientRepository.remember(
                address = address,
                displayName = state.selectedRecipient?.displayName
                    ?: state.plan?.recipientQuery?.takeIf { !MailAddressParser.isEmail(it) },
                source = "manual",
            )
        }
    }

    private fun showInfo(text: String) {
        _ui.update { it.copy(info = GmailUiMessage(text, false)) }
    }

    private fun showError(error: Throwable) {
        if (error is GmailApiException && error.needsReauth) {
            auth.invalidateForReauth("Gmail 授权已过期，请重新登录")
        }
        _ui.update { it.copy(error = GmailUiMessage(userMessage(error), true)) }
    }

    private fun userMessage(error: Throwable): String = when (error) {
        is GmailAuthException -> error.message ?: getString(R.string.gmail_needs_reauth, "")
        is GmailApiException -> if (error.needsReauth) {
            getString(R.string.gmail_needs_reauth, error.message.orEmpty())
        } else {
            error.message ?: error.javaClass.simpleName
        }
        is EmailDraftException -> error.message ?: getString(R.string.gmail_error, "")
        else -> error.message?.takeIf { it.isNotBlank() }
            ?: getString(R.string.gmail_error, error.javaClass.simpleName)
    }

    private fun getString(resId: Int, vararg formatArgs: Any): String =
        getApplication<Application>().getString(resId, *formatArgs)

    companion object {
        fun formatTime(timestamp: Long): String =
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(Date(timestamp))
    }
}
