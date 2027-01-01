package com.yty.localagent.ui.inbox

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.provider.Telephony
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yty.localagent.R
import com.yty.localagent.data.sms.RomHint
import com.yty.localagent.data.sms.SmsPermissions
import com.yty.localagent.data.sms.SmsReadProbe
import com.yty.localagent.domain.summary.ConversationThread
import com.yty.localagent.domain.summary.SummaryCategory
import com.yty.localagent.domain.summary.ThreadSummary
import com.yty.localagent.domain.summary.SummaryUrgency
import com.yty.localagent.ui.components.ModelStatusStrip
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(
    onOpenReply: (String) -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: InboxViewModel = viewModel(),
) {
    val state by viewModel.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showPermissionWizard by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        viewModel.onPermissionResult()
    }

    // 底部导航切回本页时也刷新一次（Tab 切换不一定触发 Activity resume）。
    LaunchedEffect(Unit) {
        viewModel.refreshPermissions(autoSync = true)
    }
    LifecycleResumeEffect(Unit) {
        // 从「应用信息 / 允许受限设置」返回后自动重查，避免用户手动找「重新检查」。
        viewModel.refreshPermissions(autoSync = true)
        onPauseOrDispose { }
    }

    val wizardVisible = !state.canReadHistory || showPermissionWizard

    BackHandler(enabled = showPermissionWizard) { showPermissionWizard = false }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        // 底部导航由 App 外壳统一处理；内容只避让横向系统栏/刘海，竖屏键盘由页面自己处理。
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.inbox_title)) },
                actions = {
                    TextButton(onClick = { showPermissionWizard = true }) {
                        Text(stringResource(R.string.inbox_permissions))
                    }
                },
            )
        },
    ) { innerPadding ->
        if (wizardVisible) {
            PermissionWizard(
                modifier = Modifier.padding(innerPadding),
                state = state,
                onRequest = { permissionLauncher.launch(SmsPermissions.required) },
                onOpenAppInfo = {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        ),
                    )
                },
                onRecheck = { viewModel.refreshPermissions(autoSync = true) },
                onProbe = viewModel::probeRead,
                onClose = { showPermissionWizard = false },
                onDismissMessage = viewModel::dismissMessage,
            )
        } else {
            InboxContent(
                modifier = Modifier.padding(innerPadding),
                state = state,
                onSync = viewModel::syncNow,
                onImportHistory = viewModel::importHistory,
                onClear = { showClearDialog = true },
                onDismissMessage = viewModel::dismissMessage,
                onSummarize = viewModel::summarizePending,
                onCancelSummary = viewModel::cancelSummarizing,
                onClearSummaries = viewModel::clearSummaries,
                onOpenReply = onOpenReply,
                onLoadModel = viewModel::loadModel,
                onOpenSettings = onOpenSettings,
            )
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text(stringResource(R.string.inbox_clear_title)) },
            text = { Text(stringResource(R.string.inbox_clear_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDialog = false
                        viewModel.clearAll()
                    },
                ) {
                    Text(stringResource(R.string.inbox_clear_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text(stringResource(R.string.inbox_cancel))
                }
            },
        )
    }
}

@Composable
private fun PermissionWizard(
    modifier: Modifier,
    state: InboxUiState,
    onRequest: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onRecheck: () -> Unit,
    onProbe: () -> Unit,
    onClose: () -> Unit,
    onDismissMessage: () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        state.message?.let { message ->
            MessageCard(message = message, onDismiss = onDismissMessage)
        }

        Text(
            text = stringResource(R.string.perm_intro),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = stringResource(R.string.perm_scope_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        StepCard(
            step = 1,
            title = stringResource(R.string.perm_step1_title),
            body = stringResource(R.string.perm_step1_body),
        ) {
            PermissionRow(
                label = stringResource(R.string.perm_read),
                granted = state.permissions.readSms,
                note = stringResource(R.string.perm_m1_required),
            )
            PermissionRow(
                label = stringResource(R.string.perm_send),
                granted = state.permissions.sendSms,
                note = stringResource(R.string.perm_m3_required),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onRequest,
                    enabled = !(state.permissions.readSms && state.permissions.sendSms),
                ) {
                    Text(stringResource(R.string.perm_request))
                }
                OutlinedButton(onClick = onRecheck) {
                    Text(stringResource(R.string.perm_recheck))
                }
            }
            if (state.permissions.readSms && state.permissions.sendSms) {
                Text(
                    text = stringResource(R.string.perm_ready_all),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else if (state.permissions.readSms) {
                Text(
                    text = stringResource(R.string.perm_read_ready_send_missing),
                    color = MaterialTheme.colorScheme.tertiary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        StepCard(
            step = 2,
            title = stringResource(R.string.perm_probe_title),
            body = stringResource(R.string.perm_probe_body),
        ) {
            OutlinedButton(onClick = onProbe) {
                Text(stringResource(R.string.inbox_read_probe))
            }
            when (val probe = state.readProbe) {
                is SmsReadProbe.Ok -> Text(
                    text = stringResource(R.string.inbox_read_ok, probe.count),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall,
                )
                is SmsReadProbe.Failed -> Text(
                    text = stringResource(R.string.inbox_read_failed, probe.reason),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                null -> Unit
            }
        }

        if (!state.permissions.canReadHistory || state.readProbe is SmsReadProbe.Failed) {
            TroubleshootCard(state.romHint, onOpenAppInfo)
        }

        if (state.canReadHistory) {
            OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.perm_back_to_list))
            }
        }
    }
}

@Composable
private fun TroubleshootCard(hint: RomHint?, onOpenAppInfo: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.perm_troubleshoot_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = stringResource(R.string.perm_troubleshoot_body),
                style = MaterialTheme.typography.bodySmall,
            )
            hint?.let {
                Text(
                    text = stringResource(
                        when (it) {
                            RomHint.MIUI -> R.string.perm_rom_miui
                            RomHint.COLOR_OS -> R.string.perm_rom_coloros
                            else -> R.string.perm_rom_other
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Button(onClick = onOpenAppInfo) {
                Text(stringResource(R.string.perm_open_app_info))
            }
        }
    }
}

@Composable
private fun StepCard(
    step: Int,
    title: String,
    body: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.perm_step_label, step),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            content()
        }
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, note: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = if (granted) "✓" else "—",
            color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.titleMedium,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = stringResource(if (granted) R.string.perm_granted else R.string.perm_denied),
            style = MaterialTheme.typography.bodySmall,
            color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun InboxContent(
    modifier: Modifier,
    state: InboxUiState,
    onSync: () -> Unit,
    onImportHistory: () -> Unit,
    onClear: () -> Unit,
    onDismissMessage: () -> Unit,
    onSummarize: () -> Unit,
    onCancelSummary: () -> Unit,
    onClearSummaries: () -> Unit,
    onOpenReply: (String) -> Unit,
    onLoadModel: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        state.message?.let { message ->
            item(key = "message") {
                MessageCard(message = message, onDismiss = onDismissMessage)
            }
        }

        item(key = "model") {
            ModelStatusStrip(
                llm = state.llm,
                selectedModelName = state.selectedModelName,
                selectionLoaded = state.selectionLoaded,
                featureLabel = stringResource(R.string.feature_sms_summary),
                onLoad = onLoadModel,
                onOpenSettings = onOpenSettings,
            )
        }

        if (state.importing) {
            item(key = "importing") {
                ImportProgressCard(state)
            }
        }

        item(key = "status") {
            StatusCard(
                state = state,
                onSync = onSync,
                onImportHistory = onImportHistory,
                onClear = onClear,
            )
        }

        item(key = "summary-action") {
            SummaryActionCard(
                state = state,
                onSummarize = onSummarize,
                onCancel = onCancelSummary,
                onClear = onClearSummaries,
            )
        }

        if (state.threads.isEmpty() && !state.importing) {
            item(key = "empty") {
                EmptyCard(onImportHistory)
            }
        }

        items(state.threads, key = { it.threadId }) { thread ->
            ThreadCard(thread, onReply = { onOpenReply(thread.threadId) })
        }

        item(key = "privacy") {
            Text(
                text = stringResource(R.string.inbox_privacy_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun StatusCard(
    state: InboxUiState,
    onSync: () -> Unit,
    onImportHistory: () -> Unit,
    onClear: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.inbox_count, state.totalCount),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(
                    R.string.inbox_count_breakdown,
                    state.inboxCount,
                    state.sentCount,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.inbox_thread_count, state.threads.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            state.lastSyncAt?.let { timestamp ->
                Text(
                    text = stringResource(R.string.inbox_last_sync, formatTimestamp(timestamp)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = stringResource(R.string.inbox_sync_mode),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.sentCount == 0) {
                Text(
                    text = stringResource(R.string.inbox_sent_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onSync, enabled = !state.importing) {
                    Text(stringResource(R.string.inbox_sync))
                }
                OutlinedButton(onClick = onImportHistory, enabled = !state.importing) {
                    Text(stringResource(R.string.inbox_import_history))
                }
            }
            TextButton(
                onClick = onClear,
                enabled = !state.importing && !state.summarizing && state.totalCount > 0,
            ) {
                Text(
                    text = stringResource(R.string.inbox_clear),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun ImportProgressCard(state: InboxUiState) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.inbox_importing),
                style = MaterialTheme.typography.titleSmall,
            )
            if (state.importTotal > 0) {
                LinearProgressIndicator(
                    progress = {
                        (state.importProcessed.toFloat() / state.importTotal).coerceIn(0f, 1f)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(
                        R.string.inbox_import_progress,
                        state.importProcessed,
                        state.importTotal,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun EmptyCard(onImportHistory: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.inbox_empty),
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(onClick = onImportHistory) {
                Text(stringResource(R.string.inbox_empty_action))
            }
        }
    }
}

@Composable
private fun ThreadCard(thread: ConversationThread, onReply: () -> Unit) {
    val latest = thread.latestMessage
    val isSent = latest.type == Telephony.Sms.MESSAGE_TYPE_SENT
    val unread = thread.pendingInbound.any { !it.read }
    val summary = thread.summary

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (unread) {
                    Text(
                        text = "●",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                Text(
                    text = thread.address.ifBlank {
                        stringResource(R.string.inbox_unknown_sender)
                    },
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatTimestamp(latest.receivedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            val noReplyNeeded = thread.summaryVisible &&
                summary?.actionRequired == false &&
                summary.category in setOf(
                    SummaryCategory.VERIFICATION,
                    SummaryCategory.MARKETING,
                    SummaryCategory.SPAM,
                )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SummaryBadge(
                    text = stringResource(
                        when {
                            noReplyNeeded -> R.string.thread_no_reply_needed
                            thread.needsReply -> R.string.thread_needs_reply
                            else -> R.string.thread_replied
                        },
                    ),
                    container = if (thread.needsReply && !noReplyNeeded) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                )
                if (thread.pendingInbound.size > 1) {
                    Text(
                        text = stringResource(
                            R.string.thread_pending_inbound,
                            thread.pendingInbound.size,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (unread) {
                    Text(
                        text = stringResource(R.string.inbox_unread),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            val localReply = thread.lastLocalReplyBody
            val displayBody = when {
                !thread.needsReply && !localReply.isNullOrBlank() ->
                    stringResource(R.string.thread_me_prefix) + " " + localReply
                isSent -> stringResource(R.string.thread_me_prefix) + " " + latest.body
                else -> latest.body
            }
            SelectionContainer {
                Text(
                    text = displayBody,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (thread.summaryVisible) 3 else 6,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (thread.summaryVisible && summary != null) {
                SummarySection(summary)
            } else if (thread.needsReply) {
                Text(
                    text = stringResource(R.string.thread_needs_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            } else {
                Text(
                    text = stringResource(R.string.thread_no_summary_needed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (thread.needsReply && !noReplyNeeded) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    OutlinedButton(onClick = onReply) {
                        Text(stringResource(R.string.reply_thread))
                    }
                }
            }
        }
    }
}

@Composable
private fun SummarySection(summary: ThreadSummary) {
    HorizontalDivider()
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SummaryBadge(
            text = categoryLabel(summary.category),
            container = categoryColor(summary.category),
        )
        SummaryBadge(
            text = urgencyLabel(summary.urgency),
            container = urgencyColor(summary.urgency),
        )
        if (summary.actionRequired) {
            SummaryBadge(
                text = stringResource(R.string.summary_action_required),
                container = MaterialTheme.colorScheme.primaryContainer,
            )
        }
    }
    Text(
        text = summary.summary,
        style = MaterialTheme.typography.titleSmall,
    )
    summary.keyPoints.take(3).forEach { point ->
        Text(
            text = "• $point",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    summary.deadline?.let { deadline ->
        Text(
            text = stringResource(R.string.summary_deadline, formatTimestamp(deadline)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun SummaryActionCard(
    state: InboxUiState,
    onSummarize: () -> Unit,
    onCancel: () -> Unit,
    onClear: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.summary_section_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(R.string.summary_pending, state.pendingSummaryCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = stringResource(R.string.summary_action_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.summarizing) {
                if (state.summaryTotal > 0) {
                    LinearProgressIndicator(
                        progress = {
                            (state.summaryProcessed.toFloat() / state.summaryTotal).coerceIn(0f, 1f)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = stringResource(
                            R.string.summary_progress,
                            state.summaryProcessed,
                            state.summaryTotal,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                if (state.llm is com.yty.localagent.core.llm.LlmState.Loading) {
                    Text(
                        text = stringResource(R.string.summary_loading_model),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                OutlinedButton(onClick = onCancel) {
                    Text(stringResource(R.string.summary_cancel))
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onSummarize,
                        enabled = state.pendingSummaryCount > 0 && !state.importing,
                    ) {
                        Text(stringResource(R.string.summary_generate))
                    }
                    if (state.hasSummaries) {
                        TextButton(onClick = onClear) {
                            Text(stringResource(R.string.summary_clear))
                        }
                    }
                }
                if (state.pendingSummaryCount == 0 && state.inboxCount > 0) {
                    Text(
                        text = stringResource(R.string.summary_all_done),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryBadge(text: String, container: androidx.compose.ui.graphics.Color) {
    Surface(
        color = container,
        shape = MaterialTheme.shapes.small,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun categoryLabel(category: SummaryCategory): String = stringResource(
    when (category) {
        SummaryCategory.WORK -> R.string.summary_category_work
        SummaryCategory.PERSONAL -> R.string.summary_category_personal
        SummaryCategory.MARKETING -> R.string.summary_category_marketing
        SummaryCategory.VERIFICATION -> R.string.summary_category_verification
        SummaryCategory.SPAM -> R.string.summary_category_spam
        SummaryCategory.OTHER -> R.string.summary_category_other
    },
)

@Composable
private fun urgencyLabel(urgency: SummaryUrgency): String = stringResource(
    when (urgency) {
        SummaryUrgency.LOW -> R.string.summary_urgency_low
        SummaryUrgency.MEDIUM -> R.string.summary_urgency_medium
        SummaryUrgency.HIGH -> R.string.summary_urgency_high
    },
)

@Composable
private fun categoryColor(category: SummaryCategory) = when (category) {
    SummaryCategory.WORK -> MaterialTheme.colorScheme.primaryContainer
    SummaryCategory.PERSONAL -> MaterialTheme.colorScheme.secondaryContainer
    SummaryCategory.VERIFICATION -> MaterialTheme.colorScheme.tertiaryContainer
    SummaryCategory.SPAM -> MaterialTheme.colorScheme.errorContainer
    SummaryCategory.MARKETING -> MaterialTheme.colorScheme.surfaceVariant
    SummaryCategory.OTHER -> MaterialTheme.colorScheme.surfaceVariant
}

@Composable
private fun urgencyColor(urgency: SummaryUrgency) = when (urgency) {
    SummaryUrgency.HIGH -> MaterialTheme.colorScheme.errorContainer
    SummaryUrgency.MEDIUM -> MaterialTheme.colorScheme.tertiaryContainer
    SummaryUrgency.LOW -> MaterialTheme.colorScheme.surfaceVariant
}

@Composable
private fun MessageCard(message: InboxMessage, onDismiss: () -> Unit) {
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
                Text(stringResource(R.string.inbox_dismiss))
            }
        }
    }
}

private fun formatTimestamp(timestamp: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        .format(Date(timestamp))
