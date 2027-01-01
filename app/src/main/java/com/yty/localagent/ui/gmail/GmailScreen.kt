package com.yty.localagent.ui.gmail

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yty.localagent.R
import com.yty.localagent.core.llm.LlmState
import com.yty.localagent.data.db.GmailMessageEntity
import com.yty.localagent.data.gmail.GmailAuthState
import com.yty.localagent.data.gmail.RecipientCandidate
import com.yty.localagent.domain.mail.EmailTone
import com.yty.localagent.domain.mail.agent.EmailEvidence
import com.yty.localagent.domain.mail.agent.EmailEvidenceSource
import com.yty.localagent.ui.components.AppIcons
import com.yty.localagent.ui.components.ModelStatusStrip

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GmailScreen(
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: GmailViewModel = viewModel(),
) {
    val state by viewModel.ui.collectAsStateWithLifecycle()
    var showSendConfirm by remember { mutableStateOf(false) }
    var showLogoutConfirm by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val authLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.onAuthResult(result.data)
        } else {
            viewModel.onAuthResult(null)
        }
    }

    fun signIn() {
        val intent = viewModel.startLogin() ?: return
        runCatching { authLauncher.launch(intent) }
            .onFailure { viewModel.onAuthResult(null) }
    }

    BackHandler {
        if (state.opened != null) viewModel.closeMessage() else onBack()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        // 底部导航由 App 外壳统一处理；只避让横向系统栏/刘海与输入法，不重复加底部导航栏 inset。
        contentWindowInsets = WindowInsets.safeDrawing
            .only(WindowInsetsSides.Horizontal)
            .union(WindowInsets.ime),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = state.opened?.subject ?: stringResource(R.string.gmail_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    if (state.opened != null) {
                        IconButton(onClick = { viewModel.closeMessage() }) {
                            Icon(
                                imageVector = AppIcons.Back,
                                contentDescription = stringResource(R.string.action_back),
                            )
                        }
                    }
                },
                actions = {
                    if (state.opened == null && state.configured) {
                        TextButton(
                            onClick = { viewModel.sync() },
                            enabled = state.signedIn && !state.syncing,
                        ) {
                            Text(stringResource(R.string.gmail_sync))
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(modifier = Modifier.padding(innerPadding)) {
            ModelStatusStrip(
                llm = state.llm,
                selectedModelName = state.selectedModelName,
                selectionLoaded = state.selectionLoaded,
                featureLabel = stringResource(R.string.feature_gmail),
                onLoad = viewModel::loadModel,
                onOpenSettings = onOpenSettings,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            if (state.opened != null) {
                EmailDetail(
                    state = state,
                    viewModel = viewModel,
                    onSendReply = { showSendConfirm = true },
                )
            } else {
                MessageBanner(state = state, onDismiss = viewModel::dismissMessage)
                if (!state.configured) {
                    NotConfiguredCard(state = state)
                } else {
                    PrimaryTabRow(selectedTabIndex = state.tab.ordinal) {
                        GmailTab.entries.forEach { tab ->
                            Tab(
                                selected = state.tab == tab,
                                onClick = { viewModel.setTab(tab) },
                                text = {
                                    Text(
                                        stringResource(
                                            when (tab) {
                                                GmailTab.UNREAD -> R.string.gmail_tab_unread
                                                GmailTab.COMPOSE -> R.string.gmail_tab_compose
                                                GmailTab.ACCOUNT -> R.string.gmail_tab_account
                                            },
                                        ),
                                    )
                                },
                            )
                        }
                    }
                    when (state.tab) {
                        GmailTab.UNREAD -> UnreadTab(
                            state = state,
                            viewModel = viewModel,
                            onSignIn = ::signIn,
                        )
                        GmailTab.COMPOSE -> ComposeTab(
                            state = state,
                            viewModel = viewModel,
                            onSend = { showSendConfirm = true },
                        )
                        GmailTab.ACCOUNT -> AccountTab(
                            state = state,
                            onSignIn = ::signIn,
                            onLogout = { showLogoutConfirm = true },
                            onClearCache = { showClearConfirm = true },
                            onSync = viewModel::sync,
                            onSignatureChange = viewModel::updateSignatureName,
                            onSaveSignature = viewModel::saveSignature,
                        )
                    }
                }
            }
        }
    }

    if (showSendConfirm) {
        val opened = state.opened
        if (opened != null) {
            SendConfirmDialog(
                title = stringResource(R.string.gmail_reply_confirm_title),
                to = opened.fromAddress,
                subject = stringResource(R.string.gmail_reply_subject, opened.subject),
                body = state.replyBody,
                warning = state.agentNotice,
                onDismiss = { showSendConfirm = false },
                onConfirm = {
                    showSendConfirm = false
                    viewModel.sendReply()
                },
            )
        } else {
            SendConfirmDialog(
                title = stringResource(R.string.gmail_confirm_title),
                to = state.recipientAddress.orEmpty(),
                subject = state.subject,
                body = state.body,
                onDismiss = { showSendConfirm = false },
                onConfirm = {
                    showSendConfirm = false
                    viewModel.sendComposed()
                },
            )
        }
    }

    if (showLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            title = { Text(stringResource(R.string.gmail_disconnect_title)) },
            text = { Text(stringResource(R.string.gmail_disconnect_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLogoutConfirm = false
                        viewModel.disconnect()
                    },
                ) { Text(stringResource(R.string.gmail_logout)) }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirm = false }) {
                    Text(stringResource(R.string.gmail_cancel))
                }
            },
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text(stringResource(R.string.gmail_clear_cache)) },
            text = { Text(stringResource(R.string.gmail_clear_cache_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirm = false
                        viewModel.clearCache()
                    },
                ) { Text(stringResource(R.string.gmail_clear_cache)) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(stringResource(R.string.gmail_cancel))
                }
            },
        )
    }

    state.agentQuestion?.let { question ->
        AgentQuestionDialog(
            question = question,
            onSubmit = viewModel::answerAgentQuestion,
            onDecline = viewModel::declineAgentQuestion,
            onCancel = viewModel::cancelAgent,
        )
    }

    state.agentSearchApproval?.let { approval ->
        AgentSearchApprovalDialog(
            approval = approval,
            onAllow = viewModel::allowAgentSearch,
            onReject = viewModel::rejectAgentSearch,
            onCancel = viewModel::cancelAgent,
        )
    }
}

@Composable
private fun MessageBanner(state: GmailUiState, onDismiss: () -> Unit) {
    val info = state.info
    val error = state.error
    if (info == null && error == null) return
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (error != null) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.secondaryContainer
            },
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = error?.text ?: info?.text.orEmpty(),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.gmail_dismiss))
            }
        }
    }
}

@Composable
private fun NotConfiguredCard(state: GmailUiState) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.gmail_not_configured_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.gmail_not_configured_body),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        LabeledValue(stringResource(R.string.gmail_client_id), state.clientId.ifBlank { "(not set)" })
        LabeledValue(stringResource(R.string.gmail_redirect), state.redirectUri)
        Text(
            text = stringResource(R.string.gmail_privacy_note),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun UnreadTab(
    state: GmailUiState,
    viewModel: GmailViewModel,
    onSignIn: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        AccountStatusCard(
            state = state,
            onSignIn = onSignIn,
            onSync = viewModel::sync,
        )
        if (state.messages.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.gmail_empty),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(state.messages, key = { it.id }) { message ->
                    MessageCard(message = message, onClick = { viewModel.openMessage(message.id) })
                }
            }
        }
    }
}

@Composable
private fun AccountStatusCard(
    state: GmailUiState,
    onSignIn: () -> Unit,
    onSync: () -> Unit,
) {
    Card(modifier = Modifier.padding(16.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (val auth = state.auth) {
                is GmailAuthState.Connected -> {
                    Text(
                        text = stringResource(R.string.gmail_connected, auth.email),
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
                is GmailAuthState.Connecting -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(auth.message, style = MaterialTheme.typography.bodySmall)
                    }
                }
                is GmailAuthState.NeedsReauth -> {
                    Text(
                        text = stringResource(R.string.gmail_needs_reauth, auth.reason),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Button(onClick = onSignIn) {
                        Text(stringResource(R.string.gmail_reauth))
                    }
                }
                GmailAuthState.Disconnected -> {
                    Text(
                        text = stringResource(R.string.gmail_disconnected),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(onClick = onSignIn) {
                        Text(stringResource(R.string.gmail_login))
                    }
                }
                GmailAuthState.NotConfigured -> Unit
            }

            if (state.signedIn) {
                Text(
                    text = stringResource(R.string.gmail_count, state.needsReplyCount, state.totalCount),
                    style = MaterialTheme.typography.bodySmall,
                )
                state.lastSyncAt?.let { at ->
                    Text(
                        text = stringResource(R.string.gmail_last_sync, GmailViewModel.formatTime(at)),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                OutlinedButton(onClick = onSync, enabled = !state.syncing) {
                    Text(
                        if (state.syncing) {
                            stringResource(R.string.gmail_syncing)
                        } else {
                            stringResource(R.string.gmail_sync)
                        },
                    )
                }
                if (state.syncing) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun MessageCard(message: GmailMessageEntity, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(14.dp)) {
            Box(
                modifier = Modifier
                    .padding(top = 6.dp)
                    .size(8.dp)
                    .background(
                        color = if (message.unread) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        },
                        shape = CircleShape,
                    ),
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = message.fromName ?: message.fromAddress,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = GmailViewModel.formatTime(message.receivedAt),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = message.subject,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (message.unread) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = message.snippet,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun EmailDetail(
    state: GmailUiState,
    viewModel: GmailViewModel,
    onSendReply: () -> Unit,
) {
    val message = state.opened ?: return
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MessageBanner(state = state, onDismiss = viewModel::dismissMessage)
        Text(message.subject, style = MaterialTheme.typography.titleLarge)
        Text(
            text = stringResource(
                R.string.gmail_detail_from,
                message.fromName?.let { "$it <${message.fromAddress}>" } ?: message.fromAddress,
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        if (message.toAddresses.isNotBlank()) {
            Text(
                text = stringResource(R.string.gmail_detail_to, message.toAddresses),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            text = GmailViewModel.formatTime(message.receivedAt),
            style = MaterialTheme.typography.labelSmall,
        )
        HorizontalDivider()
        SelectionContainer {
            Text(
                text = message.bodyText.ifBlank { message.snippet },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        HorizontalDivider()
        Text(
            text = stringResource(R.string.gmail_reply),
            style = MaterialTheme.typography.titleMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReplyMode.entries.forEach { mode ->
                FilterChip(
                    selected = state.replyMode == mode,
                    onClick = { viewModel.setReplyMode(mode) },
                    enabled = !state.agentRunning && !state.replyGenerating,
                    label = {
                        Text(
                            stringResource(
                                when (mode) {
                                    ReplyMode.NORMAL -> R.string.gmail_reply_mode_normal
                                    ReplyMode.AGENT -> R.string.gmail_reply_mode_agent
                                },
                            ),
                        )
                    },
                )
            }
        }
        if (state.replyMode == ReplyMode.AGENT) {
            Text(
                text = stringResource(R.string.gmail_agent_mode_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ToneSelector(
            selected = state.replyTone,
            onSelect = viewModel::setReplyTone,
            enabled = !state.agentRunning && !state.replyGenerating,
        )
        OutlinedTextField(
            value = state.replyInstruction,
            onValueChange = viewModel::updateReplyInstruction,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.gmail_reply_instruction)) },
            minLines = 1,
            enabled = !state.agentRunning,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = viewModel::generateReply,
                enabled = !state.replyGenerating && !state.replySending && !state.agentRunning,
            ) {
                Text(
                    stringResource(
                        when {
                            state.replyMode == ReplyMode.AGENT && state.replyBody.isBlank() ->
                                R.string.gmail_agent_generate
                            state.replyMode == ReplyMode.AGENT -> R.string.gmail_agent_regenerate
                            state.replyBody.isBlank() -> R.string.gmail_generate_reply
                            else -> R.string.gmail_regenerate
                        },
                    ),
                )
            }
            if (state.replyGenerating && !state.agentRunning) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
        AgentProgressAndEvidence(
            state = state,
            onCancel = viewModel::cancelAgent,
        )
        OutlinedTextField(
            value = state.replyBody,
            onValueChange = viewModel::updateReplyBody,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.gmail_reply_body)) },
            minLines = 4,
            enabled = !state.agentRunning,
        )
        Button(
            onClick = onSendReply,
            enabled = state.replyBody.isNotBlank() && !state.replySending &&
                !state.replySent && !state.agentRunning,
        ) {
            Text(stringResource(R.string.gmail_send_reply))
        }
        if (state.replySent) {
            Text(
                text = stringResource(R.string.gmail_reply_sent),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (state.replySending) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        ModelStatus(state = state)
    }
}

@Composable
private fun AgentProgressAndEvidence(
    state: GmailUiState,
    onCancel: () -> Unit,
) {
    if (state.agentRunning) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val progressText = if (state.agentQuestion != null) {
                    stringResource(R.string.gmail_agent_waiting)
                } else {
                    stringResource(
                        R.string.gmail_agent_progress,
                        state.agentToolCalls,
                        state.agentProgressLabel.ifBlank { "…" },
                        (state.agentElapsedMs / 1000L).toInt(),
                    )
                }
                Text(text = progressText, style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = onCancel) {
                    Text(stringResource(R.string.gmail_agent_cancel))
                }
            }
        }
    }
    state.agentNotice?.takeIf { it.isNotBlank() }?.let { notice ->
        Text(
            text = notice,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (state.agentEvidence.isNotEmpty()) {
        HorizontalDivider()
        Text(
            text = stringResource(R.string.gmail_agent_evidence_title, state.agentEvidence.size),
            style = MaterialTheme.typography.titleSmall,
        )
        state.agentEvidence.forEach { evidence ->
            EvidenceCard(evidence)
        }
    }
}

@Composable
private fun EvidenceCard(evidence: EmailEvidence) {
    var expanded by remember(evidence.messageId) { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = evidence.from,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${evidenceSourceLabel(evidence.source)} · " +
                    GmailViewModel.formatTime(evidence.receivedAt),
                style = MaterialTheme.typography.labelSmall,
            )
            Text(
                text = evidence.subject.ifBlank { "—" },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = evidence.snippet.ifBlank { evidence.bodyPreview.take(160) },
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = { expanded = !expanded }) {
                Text(
                    stringResource(
                        if (expanded) {
                            R.string.gmail_agent_evidence_hide
                        } else {
                            R.string.gmail_agent_evidence_show
                        },
                    ),
                )
            }
            if (expanded) {
                SelectionContainer {
                    Text(
                        text = evidence.bodyPreview.ifBlank { evidence.snippet },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun evidenceSourceLabel(source: EmailEvidenceSource): String = stringResource(
    when (source) {
        EmailEvidenceSource.CURRENT_THREAD -> R.string.gmail_agent_evidence_current_thread
        EmailEvidenceSource.GMAIL_SEARCH -> R.string.gmail_agent_evidence_search
        EmailEvidenceSource.GMAIL_MAIL -> R.string.gmail_agent_evidence_mail
        EmailEvidenceSource.LOCAL_CACHE -> R.string.gmail_agent_evidence_local
    },
)

@Composable
private fun AgentQuestionDialog(
    question: AgentQuestionState,
    onSubmit: (String) -> Unit,
    onDecline: () -> Unit,
    onCancel: () -> Unit,
) {
    var answer by remember(question.id) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.gmail_agent_question_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(question.question, style = MaterialTheme.typography.bodyMedium)
                question.suggestions.forEach { suggestion ->
                    OutlinedButton(
                        onClick = { answer = suggestion },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(suggestion)
                    }
                }
                OutlinedTextField(
                    value = answer,
                    onValueChange = { answer = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.gmail_agent_question_hint)) },
                    minLines = 2,
                )
                Text(
                    text = stringResource(R.string.gmail_agent_question_security_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSubmit(answer) },
                enabled = answer.isNotBlank(),
            ) {
                Text(stringResource(R.string.gmail_agent_question_submit))
            }
        },
        dismissButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = onDecline) {
                    Text(stringResource(R.string.gmail_agent_question_decline))
                }
                TextButton(onClick = onCancel) {
                    Text(stringResource(R.string.gmail_agent_question_cancel))
                }
            }
        },
    )
}

@Composable
private fun ComposeTab(
    state: GmailUiState,
    viewModel: GmailViewModel,
    onSend: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedTextField(
            value = state.instruction,
            onValueChange = viewModel::updateInstruction,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.gmail_compose_instruction)) },
            minLines = 2,
            enabled = !state.planning && !state.writing,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = viewModel::composeFromInstruction,
                enabled = !state.planning && !state.writing && state.instruction.isNotBlank(),
            ) {
                Text(stringResource(R.string.gmail_extract))
            }
            OutlinedButton(
                onClick = viewModel::startManualCompose,
                enabled = !state.planning && !state.writing,
            ) {
                Text(stringResource(R.string.gmail_manual_compose))
            }
            if (state.planning || state.writing) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(
                    text = stringResource(
                        if (state.planning) R.string.gmail_planning else R.string.gmail_writing,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        if (state.plan != null) {
            HorizontalDivider()
            Text(
                text = stringResource(R.string.gmail_recipient),
                style = MaterialTheme.typography.titleSmall,
            )
            OutlinedTextField(
                value = state.recipientQuery,
                onValueChange = viewModel::updateRecipientQuery,
                modifier = Modifier.fillMaxWidth(),
                label = {
                    Text(
                        if (state.plan.recipientQuery.isBlank()) {
                            stringResource(R.string.gmail_recipient)
                        } else {
                            stringResource(R.string.gmail_recipient_query, state.plan.recipientQuery)
                        },
                    )
                },
                singleLine = true,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = viewModel::findRecipients) {
                    Text(stringResource(R.string.gmail_find_recipients))
                }
            }
            if (state.candidates.isEmpty() && state.selectedRecipient == null) {
                Text(
                    text = stringResource(R.string.gmail_recipient_none),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            state.candidates.forEach { candidate ->
                RecipientRow(
                    candidate = candidate,
                    selected = state.selectedRecipient?.address == candidate.address,
                    onClick = { viewModel.selectRecipient(candidate) },
                )
            }
            OutlinedTextField(
                value = state.manualAddress,
                onValueChange = viewModel::updateManualAddress,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.gmail_manual_address)) },
                singleLine = true,
            )

            HorizontalDivider()
            ToneSelector(selected = state.tone, onSelect = viewModel::setTone)
            OutlinedTextField(
                value = state.subject,
                onValueChange = viewModel::updateSubject,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.gmail_subject)) },
                singleLine = true,
            )
            OutlinedTextField(
                value = state.body,
                onValueChange = viewModel::updateBody,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.gmail_body)) },
                minLines = 6,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = viewModel::regenerateBody,
                    enabled = !state.writing && !state.sending,
                ) {
                    Text(stringResource(R.string.gmail_regenerate))
                }
                OutlinedButton(
                    onClick = viewModel::saveDraft,
                    enabled = state.canSend && state.savedDraftId == null,
                ) {
                    Text(stringResource(R.string.gmail_save_draft))
                }
            }
            Button(
                onClick = onSend,
                enabled = state.canSend,
            ) {
                Text(stringResource(R.string.gmail_send))
            }
            if (state.sending) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (state.composeSent) {
                Text(
                    text = stringResource(R.string.gmail_sent),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else if (state.savedDraftId != null) {
                Text(
                    text = stringResource(R.string.gmail_draft_saved),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        ModelStatus(state = state)
    }
}

@Composable
private fun RecipientRow(
    candidate: RecipientCandidate,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(candidate.label, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = "${candidate.address} · ${recipientSourceLabel(candidate.source)}",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun recipientSourceLabel(source: String): String = when (source) {
    "saved" -> stringResource(R.string.gmail_recipient_source_manual)
    "gmail" -> stringResource(R.string.gmail_recipient_source_gmail)
    "sms" -> stringResource(R.string.gmail_recipient_source_sms)
    else -> source
}

@Composable
private fun ToneSelector(
    selected: EmailTone,
    onSelect: (EmailTone) -> Unit,
    enabled: Boolean = true,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.gmail_tone),
            style = MaterialTheme.typography.labelMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EmailTone.entries.forEach { tone ->
                FilterChip(
                    selected = selected == tone,
                    onClick = { onSelect(tone) },
                    enabled = enabled,
                    label = {
                        Text(
                            stringResource(
                                when (tone) {
                                    EmailTone.FORMAL -> R.string.gmail_tone_formal
                                    EmailTone.FRIENDLY -> R.string.gmail_tone_friendly
                                    EmailTone.BRIEF -> R.string.gmail_tone_brief
                                },
                            ),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun AccountTab(
    state: GmailUiState,
    onSignIn: () -> Unit,
    onLogout: () -> Unit,
    onClearCache: () -> Unit,
    onSync: () -> Unit,
    onSignatureChange: (String) -> Unit,
    onSaveSignature: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (val auth = state.auth) {
            is GmailAuthState.Connected -> {
                Text(
                    text = stringResource(R.string.gmail_connected, auth.email),
                    style = MaterialTheme.typography.titleMedium,
                )
                OutlinedButton(onClick = onLogout) {
                    Text(stringResource(R.string.gmail_logout))
                }
            }
            is GmailAuthState.NeedsReauth -> {
                Text(
                    text = stringResource(R.string.gmail_needs_reauth, auth.reason),
                    color = MaterialTheme.colorScheme.error,
                )
                Button(onClick = onSignIn) {
                    Text(stringResource(R.string.gmail_reauth))
                }
            }
            GmailAuthState.Disconnected -> {
                Text(stringResource(R.string.gmail_disconnected))
                Button(onClick = onSignIn) {
                    Text(stringResource(R.string.gmail_login))
                }
            }
            is GmailAuthState.Connecting -> Text(auth.message)
            GmailAuthState.NotConfigured -> Unit
        }
        if (state.signedIn) {
            OutlinedButton(onClick = onSync, enabled = !state.syncing) {
                Text(stringResource(R.string.gmail_sync))
            }
            Text(
                text = stringResource(R.string.gmail_count, state.needsReplyCount, state.totalCount),
                style = MaterialTheme.typography.bodySmall,
            )
            state.lastSyncAt?.let { at ->
                Text(
                    text = stringResource(R.string.gmail_last_sync, GmailViewModel.formatTime(at)),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedTextField(
                value = state.signatureName,
                onValueChange = onSignatureChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.gmail_signature)) },
                supportingText = { Text(stringResource(R.string.gmail_signature_hint)) },
                singleLine = true,
            )
            OutlinedButton(onClick = onSaveSignature) {
                Text(stringResource(R.string.gmail_save_signature))
            }
            OutlinedButton(onClick = onClearCache) {
                Text(stringResource(R.string.gmail_clear_cache))
            }
        }
        HorizontalDivider()
        LabeledValue(stringResource(R.string.gmail_client_id), state.clientId.ifBlank { "(not set)" })
        LabeledValue(stringResource(R.string.gmail_redirect), state.redirectUri)
        Text(
            text = stringResource(R.string.gmail_refresh_token_note),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            text = stringResource(R.string.gmail_privacy_note),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun LabeledValue(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium)
        SelectionContainer {
            Text(value, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ModelStatus(state: GmailUiState) {
    val llm = state.llm
    if (llm is LlmState.Ready) return
    Text(
        text = when (llm) {
            is LlmState.Loading -> stringResource(R.string.gmail_model_loading)
            is LlmState.Failed -> stringResource(R.string.gmail_model_failed, llm.message)
            else -> stringResource(R.string.gmail_no_model)
        },
        style = MaterialTheme.typography.bodySmall,
        color = if (llm is LlmState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun AgentSearchApprovalDialog(
    approval: AgentSearchApprovalState,
    onAllow: () -> Unit,
    onReject: () -> Unit,
    onCancel: () -> Unit,
) {
    val scope = approval.from?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.gmail_agent_search_approval_all_senders)
    AlertDialog(
        onDismissRequest = onReject,
        title = { Text(stringResource(R.string.gmail_agent_search_approval_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(
                        R.string.gmail_agent_search_approval_body,
                        approval.query,
                        scope,
                        approval.limit,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onAllow) {
                Text(stringResource(R.string.gmail_agent_search_approval_allow))
            }
        },
        dismissButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = onReject) {
                    Text(stringResource(R.string.gmail_agent_search_approval_reject))
                }
                TextButton(onClick = onCancel) {
                    Text(stringResource(R.string.gmail_agent_question_cancel))
                }
            }
        },
    )
}

@Composable
private fun SendConfirmDialog(
    title: String,
    to: String,
    subject: String,
    body: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    warning: String? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.gmail_confirm_to, to),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.gmail_confirm_subject, subject),
                    style = MaterialTheme.typography.bodyMedium,
                )
                warning?.takeIf { it.isNotBlank() }?.let { text ->
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                SelectionContainer {
                    Text(body.take(1500), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.gmail_confirm_send))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.gmail_cancel))
            }
        },
    )
}
