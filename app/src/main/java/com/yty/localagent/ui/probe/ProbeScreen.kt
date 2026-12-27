package com.yty.localagent.ui.probe

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yty.localagent.R
import com.yty.localagent.core.llm.BackendKind
import com.yty.localagent.core.llm.GenerationStats
import com.yty.localagent.core.llm.LlmState
import com.yty.localagent.core.llm.ModelFile
import com.yty.localagent.core.llm.ModelInspection

/**
 * M0 探针页：验证「导入模型 -> 加载引擎 -> 一条流式中文输出 + benchmark」这条链路。
 * UI 不承载业务逻辑，状态全部来自 [ProbeViewModel]。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProbeScreen(
    onBack: () -> Unit = {},
    viewModel: ProbeViewModel = viewModel(),
) {
    val state by viewModel.ui.collectAsStateWithLifecycle()
    BackHandler(onBack = onBack)
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.importModel(uri)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.probe_title)) },
                navigationIcon = {
                    TextButton(onClick = onBack) {
                        Text(stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.message?.let { message ->
                MessageCard(message = message, onDismiss = viewModel::dismissMessage)
            }

            ModelCard(
                state = state,
                onImport = { importLauncher.launch(arrayOf("*/*")) },
                onVerify = viewModel::verifySelected,
                onSelect = viewModel::selectModel,
            )

            BackendCard(
                state = state,
                onBackend = viewModel::setBackend,
                onLoad = viewModel::load,
                onRelease = viewModel::release,
            )

            GenerationCard(
                state = state,
                onPromptChange = viewModel::setPrompt,
                onGenerate = viewModel::generate,
                onCancel = viewModel::cancel,
            )

            ToolTestCard(state = state, onTest = viewModel::testToolCalling)
        }
    }
}

@Composable
private fun MessageCard(message: ProbeMessage, onDismiss: () -> Unit) {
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
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SelectionContainer(modifier = Modifier.weight(1f)) {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.probe_dismiss))
            }
        }
    }
}

@Composable
private fun ModelCard(
    state: ProbeUiState,
    onImport: () -> Unit,
    onVerify: () -> Unit,
    onSelect: (ModelFile) -> Unit,
) {
    val context = LocalContext.current
    SectionCard(title = stringResource(R.string.probe_model_section)) {
        if (state.selected == null) {
            Text(
                text = stringResource(R.string.probe_no_model),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = stringResource(R.string.probe_model_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                text = state.selected.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(
                    R.string.probe_size,
                    Formatter.formatFileSize(context, state.selected.sizeBytes),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            state.inspection?.let { inspection ->
                InspectionRows(inspection)
            }
            if (state.verifying) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = stringResource(R.string.probe_verifying),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (state.models.size > 1) {
                ModelPicker(
                    models = state.models,
                    selected = state.selected,
                    enabled = state.llm !is LlmState.Ready &&
                        state.llm !is LlmState.Loading &&
                        !state.generating &&
                        !state.importing,
                    onSelect = onSelect,
                )
            }
        }

        if (state.importing) {
            if (state.importProgress != null) {
                LinearProgressIndicator(
                    progress = { state.importProgress },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Text(
                text = stringResource(R.string.probe_importing),
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onImport,
                enabled = !state.importing &&
                    !state.generating &&
                    state.llm !is LlmState.Ready &&
                    state.llm !is LlmState.Loading,
            ) {
                Text(stringResource(R.string.probe_import))
            }
            if (state.selected != null) {
                OutlinedButton(
                    onClick = onVerify,
                    enabled = !state.verifying && !state.importing && !state.generating,
                ) {
                    Text(stringResource(R.string.probe_verify))
                }
            }
        }
    }
}

@Composable
private fun ModelPicker(
    models: List<ModelFile>,
    selected: ModelFile,
    enabled: Boolean,
    onSelect: (ModelFile) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, enabled = enabled) {
            Text(stringResource(R.string.probe_switch_model))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            models.forEach { model ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = model.name,
                            fontWeight = if (model.path == selected.path) {
                                MaterialTheme.typography.titleSmall.fontWeight
                            } else {
                                MaterialTheme.typography.bodyMedium.fontWeight
                            },
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelect(model)
                    },
                )
            }
        }
    }
}

@Composable
private fun InspectionRows(inspection: ModelInspection) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = stringResource(R.string.probe_context, inspection.maxContextTokens),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            text = stringResource(
                R.string.probe_tool_calling,
                stringResource(
                    if (inspection.supportsTools) R.string.probe_yes else R.string.probe_no,
                ),
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            text = stringResource(
                R.string.probe_vision,
                stringResource(
                    if (inspection.supportsVision) R.string.probe_yes else R.string.probe_no,
                ),
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            text = stringResource(R.string.probe_sha256),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SelectionContainer {
            Text(
                text = inspection.sha256 ?: stringResource(R.string.probe_sha256_missing),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun BackendCard(
    state: ProbeUiState,
    onBackend: (BackendKind) -> Unit,
    onLoad: () -> Unit,
    onRelease: () -> Unit,
) {
    val locked = state.llm is LlmState.Ready || state.llm is LlmState.Loading || state.generating
    SectionCard(title = stringResource(R.string.probe_backend)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BackendKind.entries.forEach { backend ->
                FilterChip(
                    selected = state.backend == backend,
                    onClick = { onBackend(backend) },
                    enabled = !locked,
                    label = { Text(backend.label) },
                )
            }
        }
        LlmStatus(state.llm)
        (state.llm as? LlmState.Ready)?.fallbackReason?.let { reason ->
            Text(
                text = stringResource(R.string.probe_fallback, reason),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onLoad, enabled = state.canLoad) {
                Text(stringResource(R.string.probe_load))
            }
            OutlinedButton(
                onClick = onRelease,
                enabled = state.llm is LlmState.Ready && !state.generating,
            ) {
                Text(stringResource(R.string.probe_release))
            }
        }
    }
}

@Composable
private fun LlmStatus(llm: LlmState) {
    val color = when (llm) {
        is LlmState.Ready -> MaterialTheme.colorScheme.primary
        is LlmState.Failed -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text = when (llm) {
            LlmState.Idle -> stringResource(R.string.probe_status_idle)
            is LlmState.Loading -> stringResource(
                R.string.probe_status_loading,
                llm.modelName,
                llm.backend.label,
            )
            is LlmState.Ready -> stringResource(
                R.string.probe_status_ready,
                llm.modelName,
                llm.backend.label,
            )
            is LlmState.Failed -> stringResource(R.string.probe_status_failed, llm.message)
        },
        style = MaterialTheme.typography.bodyMedium,
        color = color,
    )
}

@Composable
private fun GenerationCard(
    state: ProbeUiState,
    onPromptChange: (String) -> Unit,
    onGenerate: () -> Unit,
    onCancel: () -> Unit,
) {
    SectionCard(title = stringResource(R.string.probe_prompt)) {
        OutlinedTextField(
            value = state.prompt,
            onValueChange = onPromptChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = !state.generating,
            minLines = 2,
            maxLines = 5,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onGenerate, enabled = state.canGenerate) {
                Text(stringResource(R.string.probe_generate))
            }
            OutlinedButton(onClick = onCancel, enabled = state.generating) {
                Text(stringResource(R.string.probe_cancel))
            }
        }
    }

    SectionCard(title = stringResource(R.string.probe_output)) {
        val scrollState = rememberScrollState()
        LaunchedEffect(state.output.length) {
            if (state.output.isNotEmpty()) scrollState.animateScrollTo(scrollState.maxValue)
        }
        SelectionContainer {
            Text(
                text = state.output.ifEmpty { stringResource(R.string.probe_output_empty) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 360.dp)
                    .verticalScroll(scrollState),
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.output.isEmpty()) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
        }
    }

    state.stats?.let { StatsCard(it) }
}

@Composable
private fun StatsCard(stats: GenerationStats) {
    SectionCard(title = stringResource(R.string.probe_stats)) {
        StatRow(stringResource(R.string.probe_stats_init, stats.engineInitSeconds))
        StatRow(stringResource(R.string.probe_stats_ttft, stats.timeToFirstTokenSeconds))
        StatRow(
            stringResource(
                R.string.probe_stats_prefill,
                stats.prefillTokensPerSecond,
                stats.prefillTokenCount,
            ),
        )
        StatRow(
            stringResource(
                R.string.probe_stats_decode,
                stats.decodeTokensPerSecond,
                stats.decodeTokenCount,
            ),
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        StatRow(stringResource(R.string.probe_stats_tokens, stats.conversationTokenCount))
    }
}

@Composable
private fun ToolTestCard(state: ProbeUiState, onTest: () -> Unit) {
    SectionCard(title = stringResource(R.string.probe_tool_test_title)) {
        Text(
            text = stringResource(R.string.probe_tool_test_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onTest, enabled = state.canToolTest) {
                Text(
                    if (state.toolTesting) {
                        stringResource(R.string.probe_tool_testing)
                    } else {
                        stringResource(R.string.probe_tool_test)
                    },
                )
            }
        }
        if (state.toolTesting) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        if (state.toolTestResult.isNotEmpty()) {
            SelectionContainer {
                Text(
                    text = state.toolTestResult,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun StatRow(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
