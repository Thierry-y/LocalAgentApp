package com.yty.localagent.ui.chat

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yty.localagent.LocalAgentApplication
import com.yty.localagent.R
import com.yty.localagent.core.llm.BackendKind
import com.yty.localagent.core.llm.ChatLimits
import com.yty.localagent.core.llm.ChatSessionNotActiveException
import com.yty.localagent.core.llm.LlmBusyException
import com.yty.localagent.core.llm.LlmChatMessage
import com.yty.localagent.core.llm.LlmChatReply
import com.yty.localagent.core.llm.LlmChatRole
import com.yty.localagent.core.llm.LlmLimits
import com.yty.localagent.core.llm.LlmState
import com.yty.localagent.core.llm.ModelCapabilities
import com.yty.localagent.core.llm.ModelFile
import com.yty.localagent.domain.chat.ChatContextPlanner
import com.yty.localagent.domain.chat.ChatConversation
import com.yty.localagent.domain.chat.ChatMessage
import com.yty.localagent.domain.chat.ChatMessageStatus
import com.yty.localagent.domain.chat.ChatPrompt
import com.yty.localagent.domain.chat.ChatRole
import com.yty.localagent.domain.chat.ChatTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class ChatUiState(
    val conversations: List<ChatConversation> = emptyList(),
    val currentConversationId: Long? = null,
    val title: String = "",
    val messages: List<ChatMessage> = emptyList(),
    val input: String = "",
    val pendingImages: List<String> = emptyList(),
    val attachingImages: Boolean = false,
    val generating: Boolean = false,
    val streamingMessageId: Long? = null,
    val streamingText: String = "",
    /** 用户主动发送/重生成时递增，让列表无条件滚到底部（即使他之前往上翻了历史）。 */
    val scrollToBottomRequest: Long = 0L,
    val llm: LlmState = LlmState.Idle,
    val capabilities: ModelCapabilities? = null,
    val selectedModelName: String? = null,
    /** 首次读取模型选择的 IO 完成前不显示「没有模型」，避免进页闪一下。 */
    val selectionLoaded: Boolean = false,
    val contextTokens: Int? = null,
    val contextTrimmed: Boolean = false,
    val loadingMessages: Boolean = false,
    val error: String? = null,
) {
    val modelReady: Boolean get() = llm is LlmState.Ready
    val visionReady: Boolean get() = capabilities?.vision == true
    val canAttachImage: Boolean
        get() = modelReady && visionReady && !generating && !attachingImages &&
            pendingImages.size < ChatLimits.MAX_IMAGES_PER_MESSAGE
    val canSend: Boolean
        get() = modelReady && !generating && !attachingImages && !loadingMessages &&
            (input.isNotBlank() || pendingImages.isNotEmpty())
}

/**
 * M6 聊天页。这里只管 UI 状态与编排；原生 Conversation 的生命周期在 LocalLlm，
 * 上下文裁剪在 ChatContextPlanner，历史与图片在 ChatRepository / ChatImageStore。
 *
 * 生成任务放 appScope：转屏/页面销毁时不能用普通协程取消来打断原生回调；
 * 停止统一走 cancelChat()，等原生终端回调回来后再关闭会话。
 */
class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as LocalAgentApplication).container
    private val repository = container.chatRepository
    private val imageStore = container.chatImageStore
    private val llm = container.localLlm
    private val modelStore = container.modelStore

    private val _ui = MutableStateFlow(ChatUiState())
    val ui: StateFlow<ChatUiState> = _ui.asStateFlow()

    private var messagesJob: Job? = null
    private var conversationLoadJob: Job? = null
    private var modelLoadJob: Job? = null
    private var generationJob: Job? = null
    private var screenActive = false

    /** 当前 LocalLlm 里的聊天会话；会话被其它功能关闭后这里会清空并触发重建。 */
    private var activeSessionId: Long? = null
    private var activeSessionConversationId: Long? = null
    private var activeSessionModel: String? = null
    private var forceRebuild = true
    private var lastTokenCount: Int? = null
    private var conversationToken = 0L

    // 让“准备阶段（加载历史/建会话）里点停止”也能生效，而不是只能停正在流式的阶段。
    @Volatile
    private var stopRequested = false

    init {
        viewModelScope.launch {
            llm.state.collect { state -> onLlmState(state) }
        }
        viewModelScope.launch {
            llm.modelCapabilities.collect { capabilities ->
                _ui.update { it.copy(capabilities = capabilities) }
            }
        }
        viewModelScope.launch {
            repository.observeConversations().collect { conversations ->
                _ui.update { it.copy(conversations = conversations) }
            }
        }
        viewModelScope.launch { refreshSelectedModel() }
    }

    // ---------------------------------------------------------------- model

    private fun onLlmState(state: LlmState) {
        _ui.update {
            it.copy(
                llm = state,
                // 模型不在 Ready 时能力不可信；避免用旧模型的能力继续启用图片。
                capabilities = if (state is LlmState.Ready) it.capabilities else null,
            )
        }
        if (state !is LlmState.Ready) {
            forgetActiveSessionWithoutClosing()
        }
        if (state is LlmState.Idle) {
            // 模型页释放过程中返回聊天页时，onScreenEntered 可能还看到旧的 Ready；
            // 等真的变成 Idle 后再尝试自动加载一次。
            maybeAutoLoadModel()
        }
    }

    private fun maybeAutoLoadModel() {
        if (!screenActive) return
        if (llm.state.value !is LlmState.Idle) return
        if (modelLoadJob?.isActive == true) return
        viewModelScope.launch {
            refreshSelectedModel()
            val selected = withContext(Dispatchers.IO) { modelStore.selectedModel() } ?: return@launch
            if (screenActive && llm.state.value is LlmState.Idle) loadModel(selected)
        }
    }

    private suspend fun refreshSelectedModel() {
        val name = withContext(Dispatchers.IO) { modelStore.selectedModel()?.name }
        _ui.update { it.copy(selectedModelName = name, selectionLoaded = true) }
    }

    private fun loadModel(model: ModelFile) {
        if (modelLoadJob?.isActive == true) return
        modelLoadJob = viewModelScope.launch {
            try {
                llm.load(model, BackendKind.GPU)
            } catch (e: CancellationException) {
                throw e
            } catch (e: LlmBusyException) {
                _ui.update { it.copy(error = getString(R.string.chat_model_busy)) }
            } catch (e: Exception) {
                _ui.update { it.copy(error = errorText(e)) }
            }
        }
    }

    fun onScreenEntered() {
        screenActive = true
        _ui.update { it.copy(error = null) }
        viewModelScope.launch {
            refreshSelectedModel()
            maybeAutoLoadModel()
        }
    }

    /**
     * 离开聊天页：停止生成、等生成协程落盘后关闭原生会话。
     * 返回聊天页时缓存不在了，下一轮会从数据库重建上下文。
     */
    fun onScreenLeft() {
        screenActive = false
        stopRequested = true
        val session = activeSessionId
        val job = generationJob
        forgetActiveSessionWithoutClosing()
        if (job != null && job.isActive) {
            container.appScope.launch {
                if (session != null) runCatching { llm.cancelChat(session) }
                withTimeoutOrNull(CLEANUP_TIMEOUT_MS) { job.join() }
                if (session != null) runCatching { llm.closeChatSession(session) }
            }
        } else if (session != null) {
            container.appScope.launch {
                runCatching { llm.closeChatSession(session) }
            }
        }
    }

    fun retryModel() {
        viewModelScope.launch {
            refreshSelectedModel()
            val current = llm.state.value
            if (current is LlmState.Loading || current is LlmState.Ready) return@launch
            val selected = withContext(Dispatchers.IO) { modelStore.selectedModel() } ?: return@launch
            _ui.update { it.copy(error = null) }
            loadModel(selected)
        }
    }

    // ---------------------------------------------------------------- composer

    fun updateInput(text: String) {
        _ui.update { it.copy(input = text) }
    }

    fun dismissError() {
        _ui.update { it.copy(error = null) }
    }

    fun attachImage(uri: Uri) {
        val state = _ui.value
        if (state.generating || state.attachingImages || state.loadingMessages) return
        if (!state.modelReady) {
            _ui.update { it.copy(error = getString(R.string.chat_model_not_ready)) }
            return
        }
        if (!state.visionReady) {
            _ui.update { it.copy(error = getString(R.string.chat_vision_required)) }
            return
        }
        if (state.pendingImages.size >= ChatLimits.MAX_IMAGES_PER_MESSAGE) {
            _ui.update { it.copy(error = getString(R.string.chat_max_images, ChatLimits.MAX_IMAGES_PER_MESSAGE)) }
            return
        }
        _ui.update { it.copy(attachingImages = true, error = null) }
        viewModelScope.launch {
            try {
                val path = imageStore.import(uri)
                val current = _ui.value
                val rejected = current.generating ||
                    current.pendingImages.size >= ChatLimits.MAX_IMAGES_PER_MESSAGE ||
                    !current.visionReady
                if (rejected) {
                    container.appScope.launch(Dispatchers.IO) { imageStore.delete(path) }
                    val message = when {
                        !current.visionReady -> getString(R.string.chat_vision_required)
                        current.generating -> getString(R.string.chat_stop_first)
                        else -> getString(R.string.chat_max_images, ChatLimits.MAX_IMAGES_PER_MESSAGE)
                    }
                    _ui.update { it.copy(attachingImages = false, error = message) }
                } else {
                    _ui.update {
                        it.copy(
                            pendingImages = it.pendingImages + path,
                            attachingImages = false,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        attachingImages = false,
                        error = getString(R.string.chat_image_import_failed),
                    )
                }
            }
        }
    }

    fun removePendingImage(path: String) {
        if (_ui.value.generating) return
        _ui.update { it.copy(pendingImages = it.pendingImages - path) }
        // 文件删除不挂 ViewModel：页面立刻销毁时也要把未发送的图清掉。
        container.appScope.launch(Dispatchers.IO) { imageStore.delete(path) }
    }

    private fun discardPendingImages() {
        val images = _ui.value.pendingImages
        if (images.isEmpty()) return
        _ui.update { it.copy(pendingImages = emptyList()) }
        container.appScope.launch(Dispatchers.IO) { imageStore.deleteAll(images) }
    }

    // ---------------------------------------------------------------- sending

    fun send() {
        val state = _ui.value
        if (state.generating) return
        if (state.loadingMessages) return
        val ready = state.llm as? LlmState.Ready
        if (ready == null) {
            _ui.update { it.copy(error = getString(R.string.chat_model_not_ready)) }
            return
        }
        if (state.attachingImages) {
            _ui.update { it.copy(error = getString(R.string.chat_image_loading)) }
            return
        }
        if (state.pendingImages.size > ChatLimits.MAX_IMAGES_PER_MESSAGE) {
            _ui.update { it.copy(error = getString(R.string.chat_max_images, ChatLimits.MAX_IMAGES_PER_MESSAGE)) }
            return
        }
        if (state.pendingImages.isNotEmpty() && !state.visionReady) {
            _ui.update { it.copy(error = getString(R.string.chat_vision_required)) }
            return
        }

        val originalInput = state.input
        val trimmedInput = originalInput.trim()
        if (trimmedInput.isEmpty() && state.pendingImages.isEmpty()) return
        val images = state.pendingImages
        val text = trimmedInput.ifEmpty { getString(R.string.chat_image_only_prompt) }
        if (!messageFits(text, images)) {
            _ui.update { it.copy(error = getString(R.string.chat_message_too_long)) }
            return
        }

        stopRequested = false
        _ui.update {
            it.copy(
                input = "",
                pendingImages = emptyList(),
                error = null,
                generating = true,
                streamingMessageId = null,
                streamingText = "",
                scrollToBottomRequest = it.scrollToBottomRequest + 1,
            )
        }

        generationJob = container.appScope.launch {
            var stored = false
            var createdConversationId: Long? = null
            try {
                val now = System.currentTimeMillis()
                var conversationId = _ui.value.currentConversationId
                if (conversationId == null) {
                    val title = ChatTitle.from(trimmedInput) ?: getString(
                        if (images.isNotEmpty()) R.string.chat_title_image else R.string.chat_new,
                    )
                    conversationId = repository.createConversation(title, ready.modelName, now)
                    createdConversationId = conversationId
                    _ui.update {
                        it.copy(
                            currentConversationId = conversationId,
                            title = title,
                            messages = emptyList(),
                            contextTokens = null,
                            contextTrimmed = false,
                            // 先保持 loading，等带 user/assistant 的首次 Flow 发射，
                            // 避免新会话瞬间闪一下空状态+示例提示。
                            loadingMessages = true,
                        )
                    }
                } else {
                    repository.markInterrupted(conversationId)
                }

                val (userMessageId, assistantId) =
                    repository.addTurn(conversationId, text, images, now)
                stored = true
                if (createdConversationId != null) observeMessages(conversationId)
                generateAssistant(
                    conversationId = conversationId,
                    assistantId = assistantId,
                    userMessageId = userMessageId,
                    incomingText = text,
                    incomingImages = images,
                    modelName = ready.modelName,
                )
            } catch (e: CancellationException) {
                if (!stored) restoreComposer(originalInput, images)
                throw e
            } catch (e: Exception) {
                if (!stored) {
                    restoreComposer(originalInput, images)
                    // 新建了空会话但第一轮没写进去时不要留下空会话。
                    createdConversationId?.let { emptyId ->
                        runCatching {
                            if (repository.messages(emptyId).isEmpty()) repository.deleteConversation(emptyId)
                        }
                    }
                    if (createdConversationId != null) {
                        _ui.update {
                            it.copy(
                                currentConversationId = null,
                                title = "",
                                messages = emptyList(),
                                loadingMessages = false,
                            )
                        }
                    }
                }
                _ui.update { it.copy(error = errorText(e)) }
            } finally {
                _ui.update {
                    it.copy(
                        generating = false,
                        streamingMessageId = null,
                        streamingText = "",
                        attachingImages = false,
                    )
                }
            }
        }
    }

    fun stopGenerating() {
        if (!_ui.value.generating) return
        stopRequested = true
        val session = activeSessionId ?: return
        viewModelScope.launch {
            runCatching { llm.cancelChat(session) }
        }
    }

    fun regenerate() {
        val state = _ui.value
        if (state.generating || state.loadingMessages) return
        val ready = state.llm as? LlmState.Ready ?: return
        val conversationId = state.currentConversationId ?: return
        val assistant = state.messages.lastOrNull() ?: return
        if (assistant.role != ChatRole.ASSISTANT) return
        val user = state.messages.getOrNull(state.messages.size - 2) ?: return
        if (user.role != ChatRole.USER) return
        if (user.imagePaths.isNotEmpty() && !state.visionReady) {
            _ui.update { it.copy(error = getString(R.string.chat_vision_required)) }
            return
        }
        val incomingText = user.text.ifBlank { getString(R.string.chat_image_only_prompt) }
        if (!messageFits(incomingText, user.imagePaths)) {
            _ui.update { it.copy(error = getString(R.string.chat_message_too_long)) }
            return
        }

        stopRequested = false
        _ui.update {
            it.copy(
                error = null,
                generating = true,
                streamingMessageId = null,
                streamingText = "",
                scrollToBottomRequest = it.scrollToBottomRequest + 1,
            )
        }
        generationJob = container.appScope.launch {
            try {
                val now = System.currentTimeMillis()
                repository.markInterrupted(conversationId)
                val assistantId = repository.replaceAssistant(conversationId, assistant.id, now)
                // 删掉了旧助手消息，原生上下文必须重建。
                forceRebuild = true
                generateAssistant(
                    conversationId = conversationId,
                    assistantId = assistantId,
                    userMessageId = user.id,
                    incomingText = incomingText,
                    incomingImages = user.imagePaths,
                    modelName = ready.modelName,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(error = errorText(e)) }
            } finally {
                _ui.update {
                    it.copy(
                        generating = false,
                        streamingMessageId = null,
                        streamingText = "",
                    )
                }
            }
        }
    }

    /**
     * 生成一轮助手回复。异常路径都在这里落盘并恢复状态；
     * 只有在协程真正被取消（进程退出）时才把 CancellationException 往上抛。
     */
    private suspend fun generateAssistant(
        conversationId: Long,
        assistantId: Long,
        userMessageId: Long,
        incomingText: String,
        incomingImages: List<String>,
        modelName: String,
    ) {
        var attempts = 0
        while (true) {
            val builder = StringBuilder()
            try {
                val sessionId = ensureChatSession(
                    conversationId = conversationId,
                    assistantId = assistantId,
                    userMessageId = userMessageId,
                    incomingText = incomingText,
                    incomingImages = incomingImages,
                    modelName = modelName,
                )
                if (stopRequested) {
                    withContext(NonCancellable) {
                        runCatching {
                            repository.updateAssistant(assistantId, "", ChatMessageStatus.CANCELLED, null)
                        }
                        runCatching {
                            repository.updateContext(
                                conversationId = conversationId,
                                model = modelName,
                                tokens = null,
                                trimmed = _ui.value.contextTrimmed,
                                now = System.currentTimeMillis(),
                            )
                        }
                    }
                    closeSessionAwait()
                    return
                }

                _ui.update { it.copy(streamingMessageId = assistantId, streamingText = "") }
                val reply = streamAssistant(
                    sessionId = sessionId,
                    text = incomingText,
                    images = incomingImages,
                    assistantId = assistantId,
                    builder = builder,
                )
                val finalText = reply.text.ifEmpty { builder.toString() }
                val status = when {
                    reply.cancelled -> ChatMessageStatus.CANCELLED
                    finalText.isBlank() -> ChatMessageStatus.ERROR
                    else -> ChatMessageStatus.COMPLETE
                }
                val trimmed = _ui.value.contextTrimmed
                val displayTokens = reply.tokenCount

                withContext(NonCancellable) {
                    runCatching {
                        repository.updateAssistant(assistantId, finalText, status, displayTokens)
                    }
                    runCatching {
                        repository.updateContext(
                            conversationId = conversationId,
                            model = modelName,
                            tokens = displayTokens,
                            trimmed = trimmed,
                            now = System.currentTimeMillis(),
                        )
                    }
                }

                if (reply.cancelled || stopRequested || status == ChatMessageStatus.ERROR) {
                    // 取消/停止后的原生会话状态不保证一致；空回复也按失败处理，下轮重建。
                    // 即使 stop 落在 onDone 之后，也关闭会话，绝不复用可能被 cancelProcess 碰过的会话。
                    closeSessionAwait()
                } else {
                    lastTokenCount = reply.tokenCount ?: lastTokenCount
                }
                _ui.update {
                    it.copy(
                        contextTokens = displayTokens ?: it.contextTokens,
                        contextTrimmed = trimmed,
                        error = if (status == ChatMessageStatus.ERROR) {
                            getString(R.string.chat_empty_reply)
                        } else {
                            it.error
                        },
                    )
                }
                return
            } catch (e: ChatSessionNotActiveException) {
                if (attempts == 0) {
                    // 会话被 Gmail/探针等空闲抢用关闭了：重建一次再发。
                    attempts++
                    forgetActiveSessionWithoutClosing()
                    _ui.update { it.copy(streamingText = "") }
                    continue
                }
                finalizeFailure(
                    conversationId = conversationId,
                    assistantId = assistantId,
                    partial = builder.toString(),
                    modelName = modelName,
                    error = getString(R.string.chat_session_lost),
                )
                return
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    runCatching {
                        repository.updateAssistant(
                            assistantId,
                            builder.toString(),
                            ChatMessageStatus.CANCELLED,
                            null,
                        )
                    }
                    runCatching {
                        repository.updateContext(
                            conversationId = conversationId,
                            model = modelName,
                            tokens = null,
                            trimmed = _ui.value.contextTrimmed,
                            now = System.currentTimeMillis(),
                        )
                    }
                }
                throw e
            } catch (e: Exception) {
                finalizeFailure(
                    conversationId = conversationId,
                    assistantId = assistantId,
                    partial = builder.toString(),
                    modelName = modelName,
                    error = errorText(e),
                )
                return
            }
        }
    }

    private suspend fun ensureChatSession(
        conversationId: Long,
        assistantId: Long,
        userMessageId: Long,
        incomingText: String,
        incomingImages: List<String>,
        modelName: String,
    ): Long {
        val shouldRebuild = activeSessionId == null ||
            activeSessionConversationId != conversationId ||
            activeSessionModel != modelName ||
            forceRebuild ||
            exceedsContextBudget(incomingText, incomingImages)
        if (!shouldRebuild) return activeSessionId ?: error("Chat session id is missing")

        val rawPrior = repository.messages(conversationId)
            .filter { it.id != userMessageId && it.id != assistantId }
        val prior = withContext(Dispatchers.IO) {
            rawPrior.map { message ->
                message.copy(imagePaths = message.imagePaths.filter(imageStore::exists))
            }
        }
        forgetActiveSessionWithoutClosing()
        val plan = ChatContextPlanner.plan(
            priorMessages = prior,
            incomingText = incomingText,
            incomingImagePaths = incomingImages,
            maxContextTokens = LlmLimits.MAX_CONTEXT_TOKENS,
            maxOutputTokens = ChatLimits.MAX_OUTPUT_TOKENS,
            overheadTokens = systemPromptOverhead(),
            maxImagesInContext = LlmLimits.MAX_NUM_IMAGES,
            supportsVision = llm.modelCapabilities.value?.vision == true,
        )
        val handle = llm.openChatSession(
            systemPrompt = ChatPrompt.system(plan.trimmed),
            history = plan.entries.map { entry ->
                LlmChatMessage(
                    role = if (entry.role == ChatRole.USER) LlmChatRole.USER else LlmChatRole.ASSISTANT,
                    text = entry.text,
                    imagePaths = entry.imagePaths,
                )
            },
        )
        activeSessionId = handle.id
        activeSessionConversationId = conversationId
        activeSessionModel = modelName
        forceRebuild = false
        lastTokenCount = handle.tokenCount
        _ui.update { it.copy(contextTrimmed = plan.trimmed, contextTokens = handle.tokenCount) }
        runCatching {
            repository.updateContext(
                conversationId = conversationId,
                model = modelName,
                tokens = handle.tokenCount,
                trimmed = plan.trimmed,
                now = System.currentTimeMillis(),
            )
        }
        return handle.id
    }

    private suspend fun streamAssistant(
        sessionId: Long,
        text: String,
        images: List<String>,
        assistantId: Long,
        builder: StringBuilder,
    ): LlmChatReply = coroutineScope {
        // 单个写协程负责把流式文本节流落库，避免每个 token 写一次 Room，也避免乱序覆盖。
        val writer = launch {
            while (isActive) {
                delay(PERSIST_INTERVAL_MS)
                val snapshot = synchronized(builder) { builder.toString() }
                if (snapshot.isNotEmpty()) {
                    runCatching {
                        repository.updateAssistant(
                            assistantId,
                            snapshot,
                            ChatMessageStatus.STREAMING,
                            null,
                        )
                    }
                }
            }
        }
        try {
            llm.sendChatMessage(
                sessionId = sessionId,
                text = text,
                imagePaths = images,
                onChunk = { chunk ->
                    val snapshot = synchronized(builder) {
                        builder.append(chunk)
                        builder.toString()
                    }
                    _ui.update { state ->
                        if (state.streamingMessageId == assistantId) {
                            state.copy(streamingText = snapshot)
                        } else {
                            state
                        }
                    }
                },
            )
        } finally {
            writer.cancelAndJoin()
        }
    }

    private suspend fun finalizeFailure(
        conversationId: Long,
        assistantId: Long,
        partial: String,
        modelName: String,
        error: String,
    ) {
        withContext(NonCancellable) {
            runCatching {
                repository.updateAssistant(assistantId, partial, ChatMessageStatus.ERROR, null)
            }
            runCatching {
                repository.updateContext(
                    conversationId = conversationId,
                    model = modelName,
                    tokens = null,
                    trimmed = _ui.value.contextTrimmed,
                    now = System.currentTimeMillis(),
                )
            }
        }
        closeSessionAwait()
        _ui.update { it.copy(error = error) }
    }

    private suspend fun closeSessionAwait() {
        val session = activeSessionId
        forgetActiveSessionWithoutClosing()
        if (session != null) {
            runCatching { llm.closeChatSession(session) }
        }
    }

    // ---------------------------------------------------------------- conversations

    fun openConversation(conversationId: Long) {
        val state = _ui.value
        if (state.generating) {
            _ui.update { it.copy(error = getString(R.string.chat_stop_first)) }
            return
        }
        if (state.attachingImages) {
            _ui.update { it.copy(error = getString(R.string.chat_image_loading)) }
            return
        }
        if (conversationId == state.currentConversationId) return

        discardPendingImages()
        closeActiveSessionAsync()
        messagesJob?.cancel()
        conversationLoadJob?.cancel()
        val token = ++conversationToken
        val cached = state.conversations.firstOrNull { it.id == conversationId }
        _ui.update {
            it.copy(
                currentConversationId = conversationId,
                title = cached?.title.orEmpty(),
                messages = emptyList(),
                input = "",
                pendingImages = emptyList(),
                contextTokens = cached?.contextTokens,
                contextTrimmed = cached?.contextTrimmed ?: false,
                loadingMessages = true,
                streamingMessageId = null,
                streamingText = "",
                error = null,
            )
        }
        conversationLoadJob = viewModelScope.launch {
            try {
                val conversation = repository.conversation(conversationId)
                if (conversationToken != token) return@launch
                if (conversation == null) {
                    _ui.update {
                        it.copy(
                            currentConversationId = null,
                            title = "",
                            messages = emptyList(),
                            contextTokens = null,
                            contextTrimmed = false,
                            loadingMessages = false,
                            error = getString(R.string.chat_conversation_missing),
                        )
                    }
                    return@launch
                }
                _ui.update {
                    it.copy(
                        title = conversation.title,
                        contextTokens = conversation.contextTokens,
                        contextTrimmed = conversation.contextTrimmed,
                    )
                }
                repository.markInterrupted(conversationId)
                if (conversationToken != token) return@launch
                messagesJob = viewModelScope.launch {
                    repository.observeMessages(conversationId)
                        .catch { e ->
                            if (e is CancellationException) throw e
                            if (conversationToken == token) {
                                // 清空当前会话 id，让用户能从抽屉重新打开同一个会话重试。
                                _ui.update {
                                    it.copy(
                                        currentConversationId = null,
                                        title = "",
                                        messages = emptyList(),
                                        contextTokens = null,
                                        contextTrimmed = false,
                                        loadingMessages = false,
                                        error = errorText(e),
                                    )
                                }
                            }
                        }
                        .collect { messages ->
                            if (_ui.value.currentConversationId == conversationId &&
                                conversationToken == token
                            ) {
                                _ui.update {
                                    it.copy(messages = messages, loadingMessages = false)
                                }
                            }
                        }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (conversationToken == token) {
                    _ui.update {
                        it.copy(
                            currentConversationId = null,
                            title = "",
                            messages = emptyList(),
                            contextTokens = null,
                            contextTrimmed = false,
                            loadingMessages = false,
                            error = errorText(e),
                        )
                    }
                }
            }
        }
    }

    private fun observeMessages(conversationId: Long) {
        messagesJob?.cancel()
        messagesJob = viewModelScope.launch {
            repository.observeMessages(conversationId)
                .catch { e ->
                    if (e is CancellationException) throw e
                    if (_ui.value.currentConversationId == conversationId) {
                        _ui.update { it.copy(loadingMessages = false, error = errorText(e)) }
                    }
                }
                .collect { messages ->
                    if (_ui.value.currentConversationId == conversationId) {
                        _ui.update { it.copy(messages = messages, loadingMessages = false) }
                    }
                }
        }
    }

    fun newChat() {
        if (_ui.value.generating) {
            _ui.update { it.copy(error = getString(R.string.chat_stop_first)) }
            return
        }
        if (_ui.value.attachingImages) {
            _ui.update { it.copy(error = getString(R.string.chat_image_loading)) }
            return
        }
        conversationToken++
        conversationLoadJob?.cancel()
        messagesJob?.cancel()
        discardPendingImages()
        closeActiveSessionAsync()
        _ui.update {
            it.copy(
                currentConversationId = null,
                title = "",
                messages = emptyList(),
                input = "",
                pendingImages = emptyList(),
                loadingMessages = false,
                contextTokens = null,
                contextTrimmed = false,
                streamingMessageId = null,
                streamingText = "",
                error = null,
            )
        }
    }

    fun deleteConversation(conversationId: Long) {
        val state = _ui.value
        if (state.generating) {
            _ui.update { it.copy(error = getString(R.string.chat_stop_first)) }
            return
        }
        if (state.attachingImages) {
            _ui.update { it.copy(error = getString(R.string.chat_image_loading)) }
            return
        }
        val current = state.currentConversationId == conversationId
        if (current) {
            conversationToken++
            conversationLoadJob?.cancel()
            messagesJob?.cancel()
            discardPendingImages()
            closeActiveSessionAsync()
            _ui.update {
                it.copy(
                    currentConversationId = null,
                    title = "",
                    messages = emptyList(),
                    input = "",
                    pendingImages = emptyList(),
                    loadingMessages = false,
                    contextTokens = null,
                    contextTrimmed = false,
                    streamingMessageId = null,
                    streamingText = "",
                )
            }
        }
        container.appScope.launch {
            runCatching { repository.deleteConversation(conversationId) }
                .onFailure {
                    _ui.update {
                        it.copy(error = getString(R.string.chat_conversation_delete_failed))
                    }
                }
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun closeActiveSessionAsync() {
        val session = activeSessionId
        forgetActiveSessionWithoutClosing()
        if (session != null) {
            container.appScope.launch {
                runCatching { llm.closeChatSession(session) }
            }
        }
    }

    private fun forgetActiveSessionWithoutClosing() {
        activeSessionId = null
        activeSessionConversationId = null
        activeSessionModel = null
        forceRebuild = true
        lastTokenCount = null
    }

    private fun restoreComposer(input: String, images: List<String>) {
        _ui.update { current ->
            if (current.input.isBlank() && current.pendingImages.isEmpty()) {
                current.copy(input = input, pendingImages = images)
            } else {
                current
            }
        }
    }

    private fun systemPromptOverhead(): Int = maxOf(
        ChatContextPlanner.estimateTokens(ChatPrompt.system(false)),
        ChatContextPlanner.estimateTokens(ChatPrompt.system(true)),
    ) + ChatLimits.TEMPLATE_OVERHEAD_TOKENS

    /** 单条输入自带历史放不下也无解，直接拒绝，不让原生长上下文溢出。 */
    private fun messageFits(text: String, images: List<String>): Boolean {
        val incoming = ChatContextPlanner.estimateTokens(text) +
            ChatContextPlanner.MESSAGE_OVERHEAD_TOKENS +
            images.size * ChatContextPlanner.IMAGE_TOKEN_ESTIMATE
        return incoming + systemPromptOverhead() + ChatLimits.MAX_OUTPUT_TOKENS <=
            LlmLimits.MAX_CONTEXT_TOKENS
    }

    private fun exceedsContextBudget(text: String, images: List<String>): Boolean {
        val used = lastTokenCount ?: return false
        val incoming = ChatContextPlanner.estimateTokens(text) +
            ChatContextPlanner.MESSAGE_OVERHEAD_TOKENS +
            images.size * ChatContextPlanner.IMAGE_TOKEN_ESTIMATE
        return used + incoming + ChatLimits.MAX_OUTPUT_TOKENS + CONTEXT_SAFETY_TOKENS >
            LlmLimits.MAX_CONTEXT_TOKENS
    }

    private fun errorText(e: Throwable): String = getString(
        R.string.chat_error_prefix,
        e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName,
    )

    private fun getString(resId: Int, vararg formatArgs: Any): String =
        getApplication<Application>().getString(resId, *formatArgs)

    override fun onCleared() {
        super.onCleared()
        val pending = _ui.value.pendingImages
        if (pending.isNotEmpty()) {
            container.appScope.launch(Dispatchers.IO) { imageStore.deleteAll(pending) }
        }
        onScreenLeft()
    }

    private companion object {
        const val PERSIST_INTERVAL_MS = 700L
        const val CLEANUP_TIMEOUT_MS = 30_000L
        const val CONTEXT_SAFETY_TOKENS = 96
    }
}
