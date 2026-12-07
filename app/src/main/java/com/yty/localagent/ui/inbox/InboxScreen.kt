package com.yty.localagent.ui.inbox

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.provider.Telephony
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yty.localagent.R
import com.yty.localagent.data.db.MessageEntity
import com.yty.localagent.data.sms.RomHint
import com.yty.localagent.data.sms.SmsPermissions
import com.yty.localagent.data.sms.SmsReadProbe
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(
    onOpenProbe: () -> Unit,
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

    LifecycleResumeEffect(Unit) {
        // 从「应用信息 / 允许受限设置」返回后自动重查，避免用户手动找「重新检查」。
        viewModel.refreshPermissions(autoImport = true)
        onPauseOrDispose { }
    }

    val wizardVisible = !state.canReadHistory || showPermissionWizard

    BackHandler(enabled = showPermissionWizard) { showPermissionWizard = false }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.inbox_title)) },
                actions = {
                    TextButton(onClick = { showPermissionWizard = true }) {
                        Text(stringResource(R.string.inbox_permissions))
                    }
                    TextButton(onClick = onOpenProbe) {
                        Text(stringResource(R.string.inbox_open_probe))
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
                onRecheck = { viewModel.refreshPermissions(autoImport = true) },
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

        if (state.restrictedSettingsStep) {
            StepCard(
                step = 1,
                title = stringResource(R.string.perm_step1_title),
                body = stringResource(R.string.perm_step1_body),
            ) {
                Button(onClick = onOpenAppInfo) {
                    Text(stringResource(R.string.perm_open_app_info))
                }
            }
        }

        StepCard(
            step = if (state.restrictedSettingsStep) 2 else 1,
            title = stringResource(R.string.perm_step2_title),
            body = stringResource(R.string.perm_step2_body),
        ) {
            PermissionRow(
                label = stringResource(R.string.perm_read),
                granted = state.permissions.readSms,
                note = stringResource(R.string.perm_m1_required),
            )
            PermissionRow(
                label = stringResource(R.string.perm_receive),
                granted = state.permissions.receiveSms,
                note = stringResource(R.string.perm_m1_realtime),
            )
            PermissionRow(
                label = stringResource(R.string.perm_send),
                granted = state.permissions.sendSms,
                note = stringResource(R.string.perm_m3_required),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onRequest,
                    enabled = !(state.permissions.readSms &&
                        state.permissions.receiveSms &&
                        state.permissions.sendSms),
                ) {
                    Text(stringResource(R.string.perm_request))
                }
                OutlinedButton(onClick = onRecheck) {
                    Text(stringResource(R.string.perm_recheck))
                }
            }
            if (state.permissions.canReadHistory) {
                Text(
                    text = stringResource(R.string.perm_ready),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        state.romHint?.let { hint ->
            RomHintCard(hint)
        }

        StepCard(
            step = if (state.restrictedSettingsStep) 3 else 2,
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

        if (state.canReadHistory) {
            OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.perm_back_to_list))
            }
        }
    }
}

@Composable
private fun RomHintCard(hint: RomHint) {
    val text = when (hint) {
        RomHint.MIUI -> stringResource(R.string.perm_rom_miui)
        RomHint.COLOR_OS -> stringResource(R.string.perm_rom_coloros)
        else -> stringResource(R.string.perm_rom_other)
    }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(R.string.perm_rom_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(text = text, style = MaterialTheme.typography.bodySmall)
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

        if (!state.permissions.canReceiveLive) {
            item(key = "realtime-warning") {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                    ),
                ) {
                    Text(
                        text = stringResource(R.string.inbox_realtime_off),
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        if (state.messages.isEmpty() && !state.importing) {
            item(key = "empty") {
                EmptyCard(onImportHistory)
            }
        }

        items(state.messages, key = { it.id }) { message ->
            MessageCard(message)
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
            state.lastSyncAt?.let { timestamp ->
                Text(
                    text = stringResource(R.string.inbox_last_sync, formatTimestamp(timestamp)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = stringResource(
                    if (state.permissions.canReceiveLive) {
                        R.string.inbox_realtime_on
                    } else {
                        R.string.inbox_realtime_off_short
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = if (state.permissions.canReceiveLive) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
            )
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
                enabled = !state.importing && state.totalCount > 0,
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
private fun MessageCard(message: MessageEntity) {
    val isSent = message.type == Telephony.Sms.MESSAGE_TYPE_SENT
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
                if (!message.read && !isSent) {
                    Text(
                        text = "●",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                Text(
                    text = message.sender.ifBlank { stringResource(R.string.inbox_unknown_sender) },
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (!message.read && !isSent) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatTimestamp(message.receivedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (isSent || !message.read) {
                Text(
                    text = stringResource(
                        if (isSent) R.string.inbox_sent else R.string.inbox_unread,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            SelectionContainer {
                Text(
                    text = message.body,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 8,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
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
