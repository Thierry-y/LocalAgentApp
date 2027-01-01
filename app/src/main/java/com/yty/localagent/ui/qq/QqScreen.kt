package com.yty.localagent.ui.qq

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.ime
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yty.localagent.R
import com.yty.localagent.core.llm.LlmState
import com.yty.localagent.data.qq.QqConnectionState
import com.yty.localagent.data.qq.QqSettingsStore
import com.yty.localagent.data.qq.QqSkipReason
import com.yty.localagent.domain.chat.ChatRole
import com.yty.localagent.domain.qq.QqConversationSummary
import com.yty.localagent.domain.qq.QqPrompt
import com.yty.localagent.domain.qq.QqScene
import com.yty.localagent.ui.components.ModelStatusStrip
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QqScreen(
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: QqViewModel = viewModel(),
) {
    val state by viewModel.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showClearDialog by remember { mutableStateOf(false) }
    var notificationsAllowed by remember {
        mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled())
    }
    val powerManager = remember { context.getSystemService(PowerManager::class.java) }
    var ignoringBatteryOptimization by remember {
        mutableStateOf(powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true)
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        notificationsAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    // 底部导航切回 QQ 页时也检查一次服务状态/模型选择。
    LaunchedEffect(Unit) { viewModel.refresh() }
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        notificationsAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
        ignoringBatteryOptimization =
            powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
        onPauseOrDispose { }
    }

    BackHandler(enabled = !showClearDialog) { onBack() }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        // 底部导航由 App 外壳统一处理；只避让横向系统栏/刘海与输入法，不重复加底部导航栏 inset。
        contentWindowInsets = WindowInsets.safeDrawing
            .only(WindowInsetsSides.Horizontal)
            .union(WindowInsets.ime),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.qq_title)) },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.error != null || state.message != null) {
                item {
                    Text(
                        text = state.error ?: state.message.orEmpty(),
                        color = if (state.error != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            item {
                ModelStatusStrip(
                    llm = state.llm,
                    selectedModelName = state.selectedModelName,
                    selectionLoaded = state.selectionLoaded,
                    featureLabel = stringResource(R.string.feature_qq),
                    onLoad = viewModel::loadModel,
                    onOpenSettings = onOpenSettings,
                )
            }
            item { ModelCard(state = state) }
            item {
                CredentialsCard(
                    state = state,
                    onAppId = viewModel::updateAppId,
                    onSecret = viewModel::updateSecret,
                    onSave = viewModel::saveCredentials,
                )
            }
            item {
                PersonaCard(
                    state = state,
                    onPersona = viewModel::updatePersona,
                    onSave = viewModel::savePersona,
                    onReset = viewModel::resetPersona,
                )
            }
            item {
                ServiceCard(
                    state = state,
                    notificationsAllowed = notificationsAllowed,
                    ignoringBatteryOptimization = ignoringBatteryOptimization,
                    onToggle = { enabled ->
                        if (enabled && Build.VERSION.SDK_INT >= 33 &&
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.POST_NOTIFICATIONS,
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        viewModel.setEnabled(enabled)
                    },
                    onOpenNotificationSettings = {
                        openNotificationSettings(context)
                    },
                    onRequestIgnoreBatteryOptimization = {
                        requestIgnoreBatteryOptimization(context)
                    },
                    onOpenAppInfo = { openAppInfo(context) },
                )
            }
            item {
                RateCard(state = state, onChange = viewModel::changeLimit)
            }
            item {
                StatusCard(
                    state = state,
                    ignoringBatteryOptimization = ignoringBatteryOptimization,
                    onRequestIgnoreBatteryOptimization = {
                        requestIgnoreBatteryOptimization(context)
                    },
                    onReconnect = viewModel::reconnect,
                )
            }
            item {
                Text(
                    text = stringResource(R.string.qq_conversations_title),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            if (state.summaries.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.qq_conversations_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(state.summaries, key = { it.id }) { summary ->
                    ConversationCard(summary)
                }
            }
            item {
                ClearCard(
                    state = state,
                    onAskClear = { showClearDialog = true },
                )
            }
            item {
                Text(
                    text = stringResource(R.string.qq_privacy_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text(stringResource(R.string.qq_clear_confirm_title)) },
            text = { Text(stringResource(R.string.qq_clear_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDialog = false
                        viewModel.clearHistory()
                    },
                ) {
                    Text(stringResource(R.string.qq_clear_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text(stringResource(R.string.qq_cancel))
                }
            },
        )
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun CredentialsCard(
    state: QqUiState,
    onAppId: (String) -> Unit,
    onSecret: (String) -> Unit,
    onSave: () -> Unit,
) {
    SectionCard(stringResource(R.string.qq_credentials_title)) {
        OutlinedTextField(
            value = state.appIdInput,
            onValueChange = onAppId,
            label = { Text(stringResource(R.string.qq_app_id_label)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.secretInput,
            onValueChange = onSecret,
            label = { Text(stringResource(R.string.qq_secret_label)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = stringResource(
                if (state.hasSecret) R.string.qq_secret_saved_hint else R.string.qq_secret_required_hint,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = onSave,
            enabled = !state.saving,
        ) {
            Text(stringResource(R.string.qq_save))
        }
    }
}

@Composable
private fun PersonaCard(
    state: QqUiState,
    onPersona: (String) -> Unit,
    onSave: () -> Unit,
    onReset: () -> Unit,
) {
    SectionCard(stringResource(R.string.qq_persona_title)) {
        OutlinedTextField(
            value = state.personaInput,
            onValueChange = onPersona,
            label = { Text(stringResource(R.string.qq_persona_label)) },
            modifier = Modifier.fillMaxWidth(),
            minLines = 4,
            maxLines = 8,
        )
        Text(
            text = stringResource(R.string.qq_persona_hint, QqPrompt.MAX_PERSONA_CHARS),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!QqPrompt.isDefaultPersona(state.personaInput) &&
            QqPrompt.customIdentity(state.personaInput) == null
        ) {
            Text(
                text = stringResource(R.string.qq_persona_identity_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Text(
            text = stringResource(
                R.string.qq_persona_count,
                state.personaInput.length,
                QqPrompt.MAX_PERSONA_CHARS,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val personaDirty = state.personaInput.trim() != state.personaSaved.trim()
        val personaStatus = when {
            personaDirty -> R.string.qq_persona_unsaved
            state.personaSaved == QqPrompt.DEFAULT_PERSONA -> R.string.qq_persona_current_default
            else -> R.string.qq_persona_current_custom
        }
        Text(
            text = stringResource(personaStatus),
            style = MaterialTheme.typography.bodySmall,
            color = if (personaDirty) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.primary
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onSave) {
                Text(stringResource(R.string.qq_persona_save))
            }
            OutlinedButton(onClick = onReset) {
                Text(stringResource(R.string.qq_persona_reset))
            }
        }
    }
}

@Composable
private fun ServiceCard(
    state: QqUiState,
    notificationsAllowed: Boolean,
    ignoringBatteryOptimization: Boolean,
    onToggle: (Boolean) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onRequestIgnoreBatteryOptimization: () -> Unit,
    onOpenAppInfo: () -> Unit,
) {
    SectionCard(stringResource(R.string.qq_service_title)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.qq_service_switch),
                modifier = Modifier.weight(1f),
            )
            Switch(checked = state.enabled, onCheckedChange = onToggle)
        }
        if (!notificationsAllowed) {
            Text(
                text = stringResource(R.string.qq_notifications_off),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            TextButton(onClick = onOpenNotificationSettings) {
                Text(stringResource(R.string.qq_notifications_settings))
            }
        }
        if (!ignoringBatteryOptimization) {
            Text(
                text = stringResource(R.string.qq_battery_restricted),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            TextButton(onClick = onRequestIgnoreBatteryOptimization) {
                Text(stringResource(R.string.qq_battery_request))
            }
        }
        TextButton(onClick = onOpenAppInfo) {
            Text(stringResource(R.string.qq_open_app_info))
        }
        Text(
            text = stringResource(R.string.qq_service_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.qq_battery_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RateCard(state: QqUiState, onChange: (Int) -> Unit) {
    val decrease = stringResource(R.string.qq_rate_decrease)
    val increase = stringResource(R.string.qq_rate_increase)
    SectionCard(stringResource(R.string.qq_rate_title)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = { onChange(-1) },
                enabled = state.limitPerMinute > QqSettingsStore.MIN_REPLY_LIMIT,
                modifier = Modifier.semantics { contentDescription = decrease },
            ) {
                Text("−")
            }
            Text(
                text = stringResource(R.string.qq_rate_value, state.limitPerMinute),
                style = MaterialTheme.typography.titleLarge,
            )
            OutlinedButton(
                onClick = { onChange(1) },
                enabled = state.limitPerMinute < QqSettingsStore.MAX_REPLY_LIMIT,
                modifier = Modifier.semantics { contentDescription = increase },
            ) {
                Text("+")
            }
        }
        Text(
            text = stringResource(R.string.qq_rate_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ModelCard(state: QqUiState) {
    SectionCard(stringResource(R.string.qq_model_title)) {
        val selected = state.selectedModelName
        if (selected == null) {
            Text(
                text = stringResource(R.string.qq_model_none),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            Text(stringResource(R.string.qq_model_selected, selected))
        }
        Text(llmStateText(state.llm), style = MaterialTheme.typography.bodyMedium)
        state.modelCapabilities?.let { capabilities ->
            Text(
                text = stringResource(
                    R.string.qq_model_vision,
                    stringResource(
                        if (capabilities.vision) {
                            R.string.qq_model_vision_yes
                        } else {
                            R.string.qq_model_vision_no
                        },
                    ),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun llmStateText(state: LlmState): String = when (state) {
    LlmState.Idle -> stringResource(R.string.qq_model_idle)
    is LlmState.Loading -> stringResource(R.string.qq_model_loading, state.modelName)
    is LlmState.Ready -> stringResource(R.string.qq_model_ready, state.modelName, state.backend.name)
    is LlmState.Failed -> stringResource(R.string.qq_model_failed, state.message)
}

@Composable
private fun StatusCard(
    state: QqUiState,
    ignoringBatteryOptimization: Boolean,
    onRequestIgnoreBatteryOptimization: () -> Unit,
    onReconnect: () -> Unit,
) {
    SectionCard(stringResource(R.string.qq_status_title)) {
        val status = state.status
        Text(
            stringResource(
                R.string.qq_status_service,
                stringResource(
                    if (status.running) R.string.qq_service_running else R.string.qq_service_stopped,
                ),
            ),
        )
        Text(
            stringResource(
                R.string.qq_status_connection,
                stringResource(connectionTextRes(status.connection)),
            ),
        )
        if (state.enabled) {
            TextButton(onClick = onReconnect) {
                Text(stringResource(R.string.qq_reconnect))
            }
        }
        if (!ignoringBatteryOptimization) {
            Text(
                text = stringResource(R.string.qq_battery_restricted),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            TextButton(onClick = onRequestIgnoreBatteryOptimization) {
                Text(stringResource(R.string.qq_battery_request))
            }
        }
        status.lastError?.takeIf { it.isNotBlank() }?.let {
            Text(
                text = stringResource(R.string.qq_status_last_error, it),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        status.modelError?.takeIf { it.isNotBlank() }?.let {
            Text(
                text = stringResource(R.string.qq_status_model_error, it),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Text(
            stringResource(
                R.string.qq_status_last_event,
                formatTime(status.lastEventAt) ?: stringResource(R.string.qq_unknown_time),
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            stringResource(
                R.string.qq_status_last_reply,
                formatTime(status.lastReplyAt) ?: stringResource(R.string.qq_unknown_time),
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        if (status.duplicates > 0 || status.droppedRateLimit > 0 || status.droppedQueueFull > 0) {
            Text(
                stringResource(
                    R.string.qq_status_counts,
                    status.droppedRateLimit,
                    status.droppedQueueFull,
                    status.duplicates,
                ),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        status.lastSkip?.let { skip ->
            Text(
                stringResource(
                    R.string.qq_status_last_skip,
                    stringResource(skipTextRes(skip)),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ConversationCard(summary: QqConversationSummary) {
    val tail = summary.targetOpenId.takeLast(4)
    val title = when (summary.scene) {
        QqScene.GROUP -> stringResource(R.string.qq_conversation_group, tail)
        QqScene.C2C -> summary.peerNickname?.takeIf { it.isNotBlank() }?.let {
            stringResource(R.string.qq_conversation_c2c_named, it)
        } ?: stringResource(R.string.qq_conversation_c2c, tail)
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatTime(summary.updatedAt).orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val last = summary.lastText?.takeIf { it.isNotBlank() }
            if (last != null) {
                val preview = when (summary.lastRole) {
                    ChatRole.USER -> stringResource(R.string.qq_conversation_user, last)
                    ChatRole.ASSISTANT -> stringResource(R.string.qq_conversation_bot, last)
                    null -> last
                }
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ClearCard(state: QqUiState, onAskClear: () -> Unit) {
    SectionCard(stringResource(R.string.qq_clear_title)) {
        Text(
            text = stringResource(R.string.qq_clear_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
            onClick = onAskClear,
            enabled = !state.enabled && !state.status.running && !state.clearing,
        ) {
            Text(stringResource(R.string.qq_clear_button))
        }
    }
}

private fun connectionTextRes(state: QqConnectionState): Int = when (state) {
    QqConnectionState.CONNECTED -> R.string.qq_connection_connected
    QqConnectionState.CONNECTING -> R.string.qq_connection_connecting
    QqConnectionState.ERROR -> R.string.qq_connection_error
    QqConnectionState.STOPPED -> R.string.qq_connection_stopped
}

private fun skipTextRes(reason: QqSkipReason): Int = when (reason) {
    QqSkipReason.DUPLICATE -> R.string.qq_skip_duplicate
    QqSkipReason.RATE_LIMIT -> R.string.qq_skip_rate_limit
    QqSkipReason.QUEUE_FULL -> R.string.qq_skip_queue_full
    QqSkipReason.MODEL_UNAVAILABLE -> R.string.qq_skip_model_unavailable
    QqSkipReason.MODEL_BUSY -> R.string.qq_skip_model_busy
    QqSkipReason.GENERATION_FAILED -> R.string.qq_skip_generation_failed
    QqSkipReason.EMPTY_REPLY -> R.string.qq_skip_empty_reply
    QqSkipReason.SEND_FAILED -> R.string.qq_skip_send_failed
    QqSkipReason.TOO_LONG -> R.string.qq_skip_too_long
}

private fun formatTime(timestamp: Long?): String? = timestamp?.let {
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it))
}

private fun openNotificationSettings(context: android.content.Context) {
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    } else {
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        )
    }
    runCatching { context.startActivity(intent) }
}

private fun requestIgnoreBatteryOptimization(context: android.content.Context) {
    val direct = Intent(
        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        Uri.parse("package:${context.packageName}"),
    )
    if (runCatching { context.startActivity(direct) }.isFailure) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }
}

private fun openAppInfo(context: android.content.Context) {
    runCatching {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            ),
        )
    }
}
