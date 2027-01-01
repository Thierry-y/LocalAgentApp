package com.yty.localagent.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yty.localagent.R
import com.yty.localagent.core.llm.LlmLoadPhase
import com.yty.localagent.core.llm.LlmState
import kotlin.math.roundToInt

/**
 * 每个功能页顶部的模型状态条：
 * - 已加载：展示当前模型与上下文长度；
 * - 未加载：提示需要模型，并给「加载模型」按钮（用户手动触发，不自动加载）；
 * - 加载中：带估算进度的进度条；
 * - 失败：展示错误 + 重试 / 去设置。
 *
 * 这是「使用功能前提示加载模型、可直接点击加载」的统一入口。
 */
@Composable
fun ModelStatusStrip(
    llm: LlmState,
    selectedModelName: String?,
    onLoad: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    featureLabel: String? = null,
    selectionLoaded: Boolean = true,
    /** 设置页自己提供加载/释放按钮时只展示状态和进度，避免出现两个加载按钮。 */
    showActions: Boolean = true,
) {
    if (!selectionLoaded && llm is LlmState.Idle && selectedModelName == null) return

    val container = when (llm) {
        is LlmState.Ready -> MaterialTheme.colorScheme.surfaceContainer
        is LlmState.Loading -> MaterialTheme.colorScheme.surfaceContainerHigh
        is LlmState.Failed -> MaterialTheme.colorScheme.errorContainer
        LlmState.Idle -> if (selectedModelName != null) {
            MaterialTheme.colorScheme.tertiaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        }
    }
    val content = when (llm) {
        is LlmState.Ready -> MaterialTheme.colorScheme.onSurfaceVariant
        is LlmState.Loading -> MaterialTheme.colorScheme.onSurfaceVariant
        is LlmState.Failed -> MaterialTheme.colorScheme.onErrorContainer
        LlmState.Idle -> if (selectedModelName != null) {
            MaterialTheme.colorScheme.onTertiaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = container,
        contentColor = content,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when (llm) {
                LlmState.Idle -> {
                    if (selectedModelName == null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.model_status_no_model),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                if (featureLabel != null) {
                                    Text(
                                        text = stringResource(
                                            R.string.model_required_for,
                                            featureLabel,
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                            if (showActions) {
                                TextButton(onClick = onOpenSettings) {
                                    Text(stringResource(R.string.model_status_open_settings))
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.model_status_idle),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    text = if (featureLabel != null) {
                                        stringResource(R.string.model_required_for, featureLabel)
                                    } else {
                                        selectedModelName
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (showActions) {
                                Button(onClick = onLoad) {
                                    Text(stringResource(R.string.model_status_load))
                                }
                            }
                        }
                    }
                }

                is LlmState.Loading -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(
                                R.string.model_status_loading,
                                llm.modelName,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(
                                R.string.model_status_percent,
                                (llm.progress * 100f).roundToInt().coerceIn(0, 100),
                            ),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { llm.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = stringResource(
                            if (llm.phase == LlmLoadPhase.PREPARING) {
                                R.string.model_phase_preparing
                            } else {
                                R.string.model_phase_loading
                            },
                        ),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }

                is LlmState.Ready -> {
                    Text(
                        text = stringResource(
                            R.string.model_status_ready,
                            llm.modelName,
                            llm.backend.label,
                            llm.contextTokens,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                is LlmState.Failed -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.model_status_failed, llm.message),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (selectedModelName != null && showActions) {
                            Button(onClick = onLoad) {
                                Text(stringResource(R.string.model_status_retry))
                            }
                        }
                        if (showActions) {
                            TextButton(onClick = onOpenSettings) {
                                Text(stringResource(R.string.model_status_open_settings))
                            }
                        }
                    }
                }
            }
        }
    }
}
