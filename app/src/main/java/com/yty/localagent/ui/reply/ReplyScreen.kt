package com.yty.localagent.ui.reply

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yty.localagent.R
import com.yty.localagent.data.db.SendLogRepository
import com.yty.localagent.data.sms.SmsPermissions
import com.yty.localagent.domain.reply.ReplyTone
import com.yty.localagent.ui.components.AppIcons
import com.yty.localagent.ui.components.ModelStatusStrip

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReplyScreen(
    threadId: String,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: ReplyViewModel = viewModel(),
) {
    val state by viewModel.ui.collectAsStateWithLifecycle()
    var showConfirm by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        viewModel.refreshPermissions()
    }

    LaunchedEffect(threadId) { viewModel.load(threadId) }
    LifecycleResumeEffect(Unit) {
        viewModel.refreshPermissions()
        onPauseOrDispose { }
    }
    BackHandler(onBack = onBack)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.reply_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = AppIcons.Back,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        if (!state.loaded) {
            Column(
                modifier = Modifier
                    .padding(innerPadding)
                    .fillMaxSize()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator()
                Text(
                    text = stringResource(R.string.reply_loading),
                    modifier = Modifier.padding(top = 16.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                state.message?.let { message ->
                    ReplyMessageCard(message, viewModel::dismissMessage)
                }

                ModelStatusStrip(
                    llm = state.llm,
                    selectedModelName = state.selectedModelName,
                    selectionLoaded = state.selectionLoaded,
                    featureLabel = stringResource(R.string.feature_sms_reply),
                    onLoad = viewModel::loadModel,
                    onOpenSettings = onOpenSettings,
                )

                ContactCard(state)

                if (!state.canSend) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                        ),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.reply_need_send_permission),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Button(onClick = { permissionLauncher.launch(SmsPermissions.required) }) {
                                Text(stringResource(R.string.reply_request_permission))
                            }
                        }
                    }
                }

                ToneCard(state, viewModel::setTone)
                DraftCard(state, viewModel)
                RevisionCard(state, viewModel)
                SendCard(state, onSend = { showConfirm = true })
            }
        }
    }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text(stringResource(R.string.reply_confirm_title)) },
            text = {
                SelectionContainer {
                    Text(
                        text = stringResource(
                            R.string.reply_confirm_body,
                            state.address,
                            state.draft,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConfirm = false
                        viewModel.send()
                    },
                ) {
                    Text(stringResource(R.string.reply_confirm_send))
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) {
                    Text(stringResource(R.string.reply_cancel))
                }
            },
        )
    }
}

@Composable
private fun ContactCard(state: ReplyUiState) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = state.address.ifBlank { stringResource(R.string.inbox_unknown_sender) },
                style = MaterialTheme.typography.titleMedium,
            )
            if (state.latestInboundBody.isNotBlank()) {
                Text(
                    text = stringResource(R.string.reply_latest_inbound, state.latestInboundBody),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ToneCard(state: ReplyUiState, onTone: (ReplyTone) -> Unit) {
    val busy = state.busy
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.reply_tone),
                style = MaterialTheme.typography.titleSmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReplyTone.entries.forEach { tone ->
                    FilterChip(
                        selected = state.tone == tone,
                        onClick = { onTone(tone) },
                        enabled = !busy && !state.sent,
                        label = { Text(toneLabel(tone)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DraftCard(state: ReplyUiState, viewModel: ReplyViewModel) {
    val busy = state.busy
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.reply_draft_label),
                style = MaterialTheme.typography.titleSmall,
            )
            OutlinedTextField(
                value = state.draft,
                onValueChange = viewModel::setDraft,
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy && !state.sent,
                minLines = 4,
                maxLines = 10,
                placeholder = { Text(stringResource(R.string.reply_draft_label)) },
            )
            if (state.generating) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = stringResource(R.string.reply_generating),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = viewModel::generateDraft,
                    enabled = !busy && !state.sent && state.thread != null,
                ) {
                    Text(
                        stringResource(
                            if (state.draft.isBlank()) R.string.reply_generate
                            else R.string.reply_regenerate,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun RevisionCard(state: ReplyUiState, viewModel: ReplyViewModel) {
    val busy = state.busy
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.reply_revise_label),
                style = MaterialTheme.typography.titleSmall,
            )
            OutlinedTextField(
                value = state.instruction,
                onValueChange = viewModel::setInstruction,
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy && !state.sent,
                minLines = 2,
                maxLines = 4,
                placeholder = { Text(stringResource(R.string.reply_revise_hint)) },
            )
            if (state.revising) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = stringResource(R.string.reply_revising),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedButton(
                onClick = viewModel::reviseDraft,
                enabled = !busy && !state.sent &&
                    state.draft.isNotBlank() &&
                    state.instruction.isNotBlank(),
            ) {
                Text(stringResource(R.string.reply_revise_action))
            }
        }
    }
}

@Composable
private fun SendCard(state: ReplyUiState, onSend: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val log = state.sendLog
            when {
                log?.status == SendLogRepository.STATUS_SENDING -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = stringResource(R.string.reply_sending),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                state.sent -> {
                    Text(
                        text = stringResource(R.string.reply_sent),
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                log?.status == SendLogRepository.STATUS_FAILED -> {
                    Text(
                        text = stringResource(
                            R.string.reply_send_failed,
                            log.error ?: "",
                        ),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                else -> Unit
            }

            if (!state.sent) {
                Button(
                    onClick = onSend,
                    enabled = state.draft.isNotBlank() &&
                        state.canSend &&
                        !state.busy &&
                        !state.sent,
                ) {
                    Text(stringResource(R.string.reply_send))
                }
            }
        }
    }
}

@Composable
private fun ReplyMessageCard(message: ReplyMessage, onDismiss: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (message.isError) {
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
            SelectionContainer(modifier = Modifier.weight(1f)) {
                Text(text = message.text, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.reply_dismiss))
            }
        }
    }
}

@Composable
private fun toneLabel(tone: ReplyTone): String = stringResource(
    when (tone) {
        ReplyTone.SHORT -> R.string.reply_tone_short
        ReplyTone.FORMAL -> R.string.reply_tone_formal
        ReplyTone.FRIENDLY -> R.string.reply_tone_friendly
    },
)
