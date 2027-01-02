package com.yty.localagent.ui.probe

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import com.yty.localagent.core.llm.LlmLimits
import com.yty.localagent.core.llm.LlmState
import com.yty.localagent.core.llm.ModelFile
import com.yty.localagent.core.llm.ModelInspection
import com.yty.localagent.core.settings.ThemeMode
import com.yty.localagent.ui.components.ModelStatusStrip

/**
 * 设置页：外观主题 + 模型文件管理 + 加载设置（后端 / 上下文长度 / 加载释放）+ 生成与工具调用测试。
 * 模型只在这里或各功能页的「加载模型」按钮手动加载，不自动加载。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProbeScreen(
    viewModel: ProbeViewModel = viewModel(),
) {
    val state by viewModel.ui.collectAsStateWithLifecycle()
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.importModel(uri)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        // 底部导航由 App 外壳统一处理；只避让横向系统栏/刘海与输入法，不重复加底部导航栏 inset。
        contentWindowInsets = WindowInsets.safeDrawing
            .only(WindowInsetsSides.Horizontal)
            .union(WindowInsets.ime),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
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

            ModelStatusStrip(
                llm = state.llm,
                selectedModelName = state.selected?.name,
                onLoad = viewModel::load,
                onOpenSettings = {},
                showActions = false,
            )

            ModelCard(
                state = state,
                onImport = { importLauncher.launch(arrayOf("*/*")) },
                onVerify = viewModel::verifySelected,
                onSelect = viewModel::selectModel,
            )

            LoadSettingsCard(
                state = state,
                onBackend = viewModel::setBackend,
                onContextTokens = viewModel::setContextTokens,
                onLoad = viewModel::load,
                onRelease = viewModel::release,
            )

            AppearanceCard(
                mode = state.themeMode,
                onMode = viewModel::setThemeMode,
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
        colors = androidx.compose.material3.CardDefaults.cardColors(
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
    val locked = state.llm is LlmState.Ready || state.llm is LlmState.Loading ||
        state.generating || state.toolTesting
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
                    enabled = !locked && !state.importing,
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
                enabled = !state.importing && !state.generating && !locked,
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
private fun LoadSettingsCard(
    state: ProbeUiState,
    onBackend: (BackendKind) -> Unit,
    onContextTokens: (Int) -> Unit,
    onLoad: () -> Unit,
    onRelease: () -> Unit,
) {
    val locked = state.llm is LlmState.Ready || state.llm is LlmState.Loading ||
        state.generating || state.toolTesting
    val modelMaxContext = state.inspection?.maxContextTokens ?: 0
    SectionCard(title = stringResource(R.string.settings_load_title)) {
        Text(
            text = stringResource(R.string.probe_backend),
            style = MaterialTheme.typography.titleSmall,
        )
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
        Text(
            text = stringResource(R.string.settings_backend_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        HorizontalDivider()

        Text(
            text = stringResource(R.string.settings_context_title),
            style = MaterialTheme.typography.titleSmall,
        )
        // 模型不支持的档位直接不显示，避免出现一个灰掉的 8192 让用户误以为能选。
        val contextOptions = LlmLimits.CONTEXT_TOKEN_OPTIONS.filter { tokens ->
            modelMaxContext <= 0 || tokens <= modelMaxContext
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            contextOptions.forEach { tokens ->
                FilterChip(
                    selected = state.contextTokens == tokens,
                    onClick = { onContextTokens(tokens) },
                    enabled = !locked,
                    label = {
                        Text(stringResource(R.string.settings_context_option, tokens))
                    },
                )
            }
        }
        if (modelMaxContext > 0) {
            Text(
                text = stringResource(R.string.settings_context_limited, modelMaxContext),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = stringResource(R.string.settings_context_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (locked) {
            Text(
                text = stringResource(R.string.settings_locked_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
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
                enabled = state.llm is LlmState.Ready && !state.generating && !state.toolTesting,
            ) {
                Text(stringResource(R.string.probe_release))
            }
        }
    }
}

@Composable
private fun AppearanceCard(mode: ThemeMode, onMode: (ThemeMode) -> Unit) {
    SectionCard(title = stringResource(R.string.settings_appearance_title)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.entries.forEach { option ->
                FilterChip(
                    selected = mode == option,
                    onClick = { onMode(option) },
                    label = { Text(themeLabel(option)) },
                )
            }
        }
        Text(
            text = stringResource(R.string.settings_appearance_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun themeLabel(mode: ThemeMode): String = stringResource(
    when (mode) {
        ThemeMode.SYSTEM -> R.string.settings_theme_system
        ThemeMode.LIGHT -> R.string.settings_theme_light
        ThemeMode.DARK -> R.string.settings_theme_dark
    },
)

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
private fun GenerationCard(
    state: ProbeUiState,
    onPromptChange: (String) -> Unit,
    onGenerate: () -> Unit,
    onCancel: () -> Unit,
) {
    SectionCard(title = stringResource(R.string.settings_probe_section)) {
        OutlinedTextField(
            value = state.prompt,
            onValueChange = onPromptChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = !state.generating,
            minLines = 2,
            maxLines = 5,
            label = { Text(stringResource(R.string.probe_prompt)) },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onGenerate, enabled = state.canGenerate) {
                Text(stringResource(R.string.probe_generate))
            }
            OutlinedButton(onClick = onCancel, enabled = state.generating) {
                Text(stringResource(R.string.probe_cancel))
            }
        }
        val scrollState = rememberScrollState()
        LaunchedEffect(state.output.length) {
            if (state.output.isNotEmpty()) scrollState.animateScrollTo(scrollState.maxValue)
        }
        Text(
            text = stringResource(R.string.probe_output),
            style = MaterialTheme.typography.titleSmall,
        )
        SelectionContainer {
            Text(
                text = state.output.ifEmpty { stringResource(R.string.probe_output_empty) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 100.dp, max = 320.dp)
                    .verticalScroll(scrollState),
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.output.isEmpty()) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
        }
        state.stats?.let { stats -> StatsContent(stats) }
    }
}

@Composable
private fun StatsContent(stats: GenerationStats) {
    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
    Text(
        text = stringResource(R.string.probe_stats),
        style = MaterialTheme.typography.titleSmall,
    )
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
    StatRow(stringResource(R.string.probe_stats_tokens, stats.conversationTokenCount))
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
