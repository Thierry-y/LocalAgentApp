package com.yty.localagent.ui.chat

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yty.localagent.R
import com.yty.localagent.core.llm.LlmLimits
import com.yty.localagent.core.llm.LlmState
import com.yty.localagent.domain.chat.ChatConversation
import com.yty.localagent.domain.chat.ChatMessage
import com.yty.localagent.domain.chat.ChatMessageStatus
import com.yty.localagent.domain.chat.ChatRole
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * M6 聊天页：DeepSeek 网页版式布局——左侧会话抽屉、中间消息流、底部圆角输入框。
 * 所有业务状态在 [ChatViewModel]；这里只做渲染与用户操作转发。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    onBack: () -> Unit,
    onOpenProbe: () -> Unit,
    viewModel: ChatViewModel = viewModel(),
) {
    val state by viewModel.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var previewImage by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<ChatConversation?>(null) }
    var showTrimInfo by remember { mutableStateOf(false) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) viewModel.attachImage(uri)
    }

    DisposableEffect(Unit) {
        viewModel.onScreenEntered()
        onDispose {
            // 旋转/分屏导致的重建是配置变更：保持会话与生成，普通返回才收尾。
            val activity = context.findActivity()
            if (activity?.isChangingConfigurations != true) {
                viewModel.onScreenLeft()
            }
        }
    }

    BackHandler(
        enabled = previewImage == null && deleteTarget == null && !showTrimInfo,
    ) {
        if (drawerState.isOpen) {
            scope.launch { drawerState.close() }
        } else {
            onBack()
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ChatDrawer(
                state = state,
                onNewChat = {
                    scope.launch { drawerState.close() }
                    viewModel.newChat()
                },
                onOpenConversation = { id ->
                    scope.launch { drawerState.close() }
                    viewModel.openConversation(id)
                },
                onDeleteConversation = { conversation ->
                    deleteTarget = conversation
                    scope.launch { drawerState.close() }
                },
            )
        },
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = ChatIcons.ArrowBack,
                                contentDescription = stringResource(R.string.action_back),
                            )
                        }
                    },
                    title = {
                        val title = if (state.currentConversationId == null) {
                            stringResource(R.string.chat_new)
                        } else {
                            state.title.ifBlank { stringResource(R.string.chat_new) }
                        }
                        Text(
                            text = title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    actions = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(
                                imageVector = ChatIcons.Menu,
                                contentDescription = stringResource(R.string.chat_history),
                            )
                        }
                        IconButton(
                            onClick = viewModel::newChat,
                            enabled = !state.generating && !state.attachingImages,
                        ) {
                            Icon(
                                imageVector = ChatIcons.Add,
                                contentDescription = stringResource(R.string.chat_new),
                            )
                        }
                    },
                )
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .imePadding(),
            ) {
                ModelStatusBanner(
                    state = state,
                    onRetry = viewModel::retryModel,
                    onOpenProbe = onOpenProbe,
                )
                state.error?.let { error ->
                    ChatErrorBanner(error = error, onDismiss = viewModel::dismissError)
                }

                when {
                    state.loadingMessages -> Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator()
                            Text(
                                text = stringResource(R.string.chat_loading_conversation),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    state.messages.isEmpty() -> ChatEmptyState(
                        ready = state.modelReady,
                        onSuggestion = viewModel::updateInput,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                    else -> key(state.currentConversationId) {
                        ChatMessageList(
                            state = state,
                            onPreviewImage = { previewImage = it },
                            onRegenerate = viewModel::regenerate,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        )
                    }
                }

                if (state.contextTrimmed) {
                    Text(
                        text = stringResource(R.string.chat_context_trimmed_short),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier
                            .padding(horizontal = 14.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showTrimInfo = true }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }

                ChatComposer(
                    state = state,
                    onInputChange = viewModel::updateInput,
                    onPickImage = {
                        imagePicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    onRemovePendingImage = viewModel::removePendingImage,
                    onSend = viewModel::send,
                    onStop = viewModel::stopGenerating,
                )
            }
        }
    }

    if (showTrimInfo) {
        AlertDialog(
            onDismissRequest = { showTrimInfo = false },
            title = { Text(stringResource(R.string.chat_context_trimmed_short)) },
            text = { Text(stringResource(R.string.chat_context_trimmed)) },
            confirmButton = {
                TextButton(onClick = { showTrimInfo = false }) {
                    Text(stringResource(R.string.chat_close))
                }
            },
        )
    }
    previewImage?.let { path ->
        ImagePreviewDialog(path = path, onDismiss = { previewImage = null })
    }
    deleteTarget?.let { conversation ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.chat_delete_title)) },
            text = { Text(stringResource(R.string.chat_delete_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTarget = null
                        viewModel.deleteConversation(conversation.id)
                    },
                ) {
                    Text(stringResource(R.string.chat_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.chat_cancel))
                }
            },
        )
    }
}

@Composable
private fun ModelStatusBanner(
    state: ChatUiState,
    onRetry: () -> Unit,
    onOpenProbe: () -> Unit,
) {
    val llm = state.llm
    when {
        llm is LlmState.Loading -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = stringResource(R.string.chat_model_loading),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        llm is LlmState.Failed -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 4.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.chat_model_failed, llm.message),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRetry) {
                    Text(stringResource(R.string.chat_model_retry))
                }
                TextButton(onClick = onOpenProbe) {
                    Text(stringResource(R.string.chat_open_model_page))
                }
            }
        }
        llm is LlmState.Ready -> Unit
        state.selectionLoaded && state.selectedModelName == null -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 4.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.chat_no_model),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onOpenProbe) {
                    Text(stringResource(R.string.chat_open_model_page))
                }
            }
        }
        llm is LlmState.Idle -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 4.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.chat_model_idle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRetry) {
                    Text(stringResource(R.string.chat_model_retry))
                }
            }
        }
        else -> Unit
    }
}

@Composable
private fun ChatErrorBanner(error: String, onDismiss: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.chat_dismiss))
            }
        }
    }
}

@Composable
private fun ChatEmptyState(
    ready: Boolean,
    onSuggestion: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = 28.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(56.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = "AI",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
        Spacer(modifier = Modifier.heightIn(min = 14.dp))
        Text(
            text = stringResource(R.string.chat_empty_title),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.heightIn(min = 6.dp))
        Text(
            text = stringResource(R.string.chat_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (ready) {
            Spacer(modifier = Modifier.heightIn(min = 20.dp))
            val suggestions = listOf(
                stringResource(R.string.chat_suggestion_1),
                stringResource(R.string.chat_suggestion_2),
                stringResource(R.string.chat_suggestion_3),
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (suggestion in suggestions) {
                    OutlinedButton(
                        onClick = { onSuggestion(suggestion) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = suggestion, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatMessageList(
    state: ChatUiState,
    onPreviewImage: (String) -> Unit,
    onRegenerate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // reverseLayout + 倒序数据：最新消息固定在底部，流式变长时不会把新内容顶到屏幕外。
    val reversed = state.messages.asReversed()
    val listState = rememberLazyListState()
    val atBottom by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
        }
    }
    val lastMessageId = state.messages.lastOrNull()?.id
    val lastAssistantId = state.messages.lastOrNull()
        ?.takeIf { it.role == ChatRole.ASSISTANT }
        ?.id

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty() && atBottom) {
            listState.animateScrollToItem(0)
        }
    }
    LaunchedEffect(state.scrollToBottomRequest) {
        // 用户主动发送/重生成时无条件回到底部，即使他刚才正在翻旧消息。
        if (state.messages.isNotEmpty()) {
            listState.scrollToItem(0)
        }
    }
    LaunchedEffect(state.streamingText) {
        if (state.messages.isNotEmpty() && atBottom) {
            listState.scrollToItem(0)
        }
    }

    LazyColumn(
        modifier = modifier,
        state = listState,
        reverseLayout = true,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        items(items = reversed, key = { it.id }) { message ->
            // 新会话首次 Flow 到达、或 generateAssistant 刚设置 streamingMessageId 之前，
            // 只把“正在生成中的最后一条”当流式占位，避免生成结束后状态尚未落库时闪回 typing。
            val streaming = state.streamingMessageId == message.id ||
                (state.generating &&
                    message.status == ChatMessageStatus.STREAMING &&
                    message.id == lastMessageId)
            ChatMessageRow(
                message = message,
                displayText = if (streaming) state.streamingText else message.text,
                streaming = streaming,
                onPreviewImage = onPreviewImage,
                canRegenerate = message.id == lastAssistantId &&
                    !state.generating &&
                    !state.loadingMessages,
                onRegenerate = onRegenerate,
            )
        }
    }
}

@Composable
private fun ChatMessageRow(
    message: ChatMessage,
    displayText: String,
    streaming: Boolean,
    onPreviewImage: (String) -> Unit,
    canRegenerate: Boolean,
    onRegenerate: () -> Unit,
) {
    when (message.role) {
        ChatRole.USER -> ChatUserMessage(message = message, onPreviewImage = onPreviewImage)
        ChatRole.ASSISTANT -> ChatAssistantMessage(
            message = message,
            displayText = displayText,
            streaming = streaming,
            canRegenerate = canRegenerate,
            onRegenerate = onRegenerate,
        )
    }
}

@Composable
private fun ChatUserMessage(
    message: ChatMessage,
    onPreviewImage: (String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(0.86f),
            horizontalAlignment = Alignment.End,
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (message.imagePaths.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (path in message.imagePaths) {
                                ChatAsyncImage(
                                    path = path,
                                    contentDescription = stringResource(R.string.chat_image_preview),
                                    modifier = Modifier
                                        .size(108.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { onPreviewImage(path) },
                                )
                            }
                        }
                    }
                    if (message.text.isNotBlank()) {
                        SelectionContainer {
                            Text(
                                text = message.text,
                                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatAssistantMessage(
    message: ChatMessage,
    displayText: String,
    streaming: Boolean,
    canRegenerate: Boolean,
    onRegenerate: () -> Unit,
) {
    val assistantLabel = stringResource(R.string.chat_assistant_label)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier
                .size(30.dp)
                .semantics { contentDescription = assistantLabel },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = "AI",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (streaming && displayText.isEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = stringResource(R.string.chat_typing),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (displayText.isNotEmpty()) {
                MarkdownText(markdown = displayText)
            }

            if (!streaming) {
                when (message.status) {
                    ChatMessageStatus.CANCELLED -> Text(
                        text = stringResource(R.string.chat_response_cancelled),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                    ChatMessageStatus.ERROR -> Text(
                        text = stringResource(R.string.chat_response_failed),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    else -> Unit
                }
                if (message.status != ChatMessageStatus.STREAMING &&
                    (displayText.isNotEmpty() || canRegenerate)
                ) {
                    AssistantActions(
                        text = displayText,
                        canRegenerate = canRegenerate,
                        onRegenerate = onRegenerate,
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantActions(
    text: String,
    canRegenerate: Boolean,
    onRegenerate: () -> Unit,
) {
    val context = LocalContext.current
    var copied by remember(text) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (text.isNotEmpty()) {
            TextButton(
                onClick = {
                    copyPlainText(context, text)
                    copied = true
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            ) {
                Text(
                    text = stringResource(if (copied) R.string.chat_copied else R.string.chat_copy),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        if (canRegenerate) {
            TextButton(
                onClick = onRegenerate,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            ) {
                Text(
                    text = stringResource(R.string.chat_regenerate),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

@Composable
private fun ChatComposer(
    state: ChatUiState,
    onInputChange: (String) -> Unit,
    onPickImage: () -> Unit,
    onRemovePendingImage: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
            shadowElevation = 1.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (state.pendingImages.isNotEmpty() || state.attachingImages) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (path in state.pendingImages) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                ChatAsyncImage(
                                    path = path,
                                    contentDescription = stringResource(R.string.chat_image_preview),
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(RoundedCornerShape(10.dp)),
                                )
                                TextButton(
                                    onClick = { onRemovePendingImage(path) },
                                    enabled = !state.generating,
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.chat_remove_image),
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                        }
                        if (state.attachingImages) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(
                        onClick = onPickImage,
                        enabled = state.canAttachImage,
                    ) {
                        Icon(
                            imageVector = ChatIcons.Image,
                            contentDescription = stringResource(R.string.chat_attach_image),
                            tint = if (state.canAttachImage) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                            },
                        )
                    }
                    BasicTextField(
                        value = state.input,
                        onValueChange = onInputChange,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 28.dp, max = 132.dp)
                            .padding(vertical = 6.dp),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        maxLines = 6,
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        decorationBox = { innerTextField ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (state.input.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.chat_input_placeholder),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                innerTextField()
                            }
                        },
                    )
                    if (state.generating) {
                        FilledIconButton(
                            onClick = onStop,
                            modifier = Modifier.size(40.dp),
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                        ) {
                            Icon(
                                imageVector = ChatIcons.Stop,
                                contentDescription = stringResource(R.string.chat_stop),
                            )
                        }
                    } else {
                        FilledIconButton(
                            onClick = {
                                keyboard?.hide()
                                onSend()
                            },
                            enabled = state.canSend,
                            modifier = Modifier.size(40.dp),
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                        ) {
                            Icon(
                                imageVector = ChatIcons.Send,
                                contentDescription = stringResource(R.string.chat_send),
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val modelName = (state.llm as? LlmState.Ready)?.modelName ?: state.selectedModelName
            if (modelName != null) {
                Text(
                    text = modelName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }
            if (state.modelReady) {
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(
                        if (state.visionReady) R.string.chat_vision_on else R.string.chat_vision_off,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (state.visionReady) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            state.contextTokens?.let { tokens ->
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(
                        R.string.chat_context_usage,
                        tokens,
                        LlmLimits.MAX_CONTEXT_TOKENS,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(modifier = Modifier.heightIn(min = 4.dp))
    }
}

@Composable
private fun ChatDrawer(
    state: ChatUiState,
    onNewChat: () -> Unit,
    onOpenConversation: (Long) -> Unit,
    onDeleteConversation: (ChatConversation) -> Unit,
) {
    ModalDrawerSheet {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 16.dp),
        ) {
            Text(
                text = stringResource(R.string.chat_history),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            Spacer(modifier = Modifier.heightIn(min = 10.dp))
            FilledTonalButton(
                onClick = onNewChat,
                enabled = !state.generating && !state.attachingImages,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = ChatIcons.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.chat_new))
            }
            Spacer(modifier = Modifier.heightIn(min = 12.dp))
            if (state.conversations.isEmpty()) {
                Text(
                    text = stringResource(R.string.chat_no_conversations),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(state.conversations, key = { it.id }) { conversation ->
                        ConversationRow(
                            conversation = conversation,
                            selected = conversation.id == state.currentConversationId,
                            enabled = !state.generating && !state.attachingImages,
                            onOpen = { onOpenConversation(conversation.id) },
                            onDelete = { onDeleteConversation(conversation) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationRow(
    conversation: ChatConversation,
    selected: Boolean,
    enabled: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val updatedAt = remember(conversation.updatedAt) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            .format(Date(conversation.updatedAt))
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
            )
            .clickable(enabled = enabled, onClick = onOpen)
            .padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = conversation.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = updatedAt,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(
            onClick = onDelete,
            enabled = enabled,
            colors = ButtonDefaults.textButtonColors(
                contentColor = MaterialTheme.colorScheme.error,
            ),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        ) {
            Text(
                text = stringResource(R.string.chat_delete),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun ImagePreviewDialog(path: String, onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.Black,
            contentColor = Color.White,
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                ChatAsyncImage(
                    path = path,
                    contentDescription = stringResource(R.string.chat_image_preview),
                    modifier = Modifier.fillMaxSize(),
                    maxSize = 1536,
                    contentScale = ContentScale.Fit,
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp),
                ) {
                    Icon(
                        imageVector = ChatIcons.Close,
                        contentDescription = stringResource(R.string.chat_close),
                    )
                }
            }
        }
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
