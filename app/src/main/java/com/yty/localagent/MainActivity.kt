package com.yty.localagent

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yty.localagent.core.llm.LlmState
import com.yty.localagent.service.QqBotService
import com.yty.localagent.ui.AppBottomBar
import com.yty.localagent.ui.HomeTab
import com.yty.localagent.ui.RootUiState
import com.yty.localagent.ui.RootViewModel
import com.yty.localagent.ui.chat.ChatScreen
import com.yty.localagent.ui.gmail.GmailScreen
import com.yty.localagent.ui.inbox.InboxScreen
import com.yty.localagent.ui.onboarding.ModelInstallGuide
import com.yty.localagent.ui.probe.ProbeScreen
import com.yty.localagent.ui.qq.QqScreen
import com.yty.localagent.ui.reply.ReplyScreen
import com.yty.localagent.ui.theme.LocalAgentTheme
import kotlin.math.roundToInt

/** 首次安装引导指向 Hugging Face 的 Gemma 4 E4B 模型页面（需在浏览器里接受许可）。 */
private const val MODEL_DOWNLOAD_URL =
    "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/blob/main/gemma-4-E4B-it.litertlm"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val rootViewModel: RootViewModel = viewModel()
            val themeMode by rootViewModel.themeMode.collectAsStateWithLifecycle()
            LocalAgentTheme(themeMode) {
                LocalAgentRoot(rootViewModel)
            }
        }
        // 开关仍为开时，用户重新打开 App（或服务被系统回收后）自动恢复常驻服务。
        // QQ 服务启动不再自动加载模型；模型要在 QQ 页或设置页手动加载。
        QqBotService.startIfEnabled(this)
    }
}

@Composable
private fun LocalAgentRoot(rootViewModel: RootViewModel) {
    val rootState by rootViewModel.ui.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(HomeTab.CHAT) }
    var replyThreadId by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) rootViewModel.importModel(uri)
    }

    // 首次使用/还没有任何模型：先给出下载与安装引导，不直接进入功能页。
    if (rootState.showModelPrompt && rootState.selectedModelName == null) {
        ModelInstallGuide(
            importing = rootState.importing,
            importProgress = rootState.importProgress,
            error = rootState.importError,
            onOpenDownloadPage = {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(MODEL_DOWNLOAD_URL)),
                    )
                }.onFailure {
                    Toast.makeText(
                        context,
                        R.string.onboarding_open_browser_failed,
                        Toast.LENGTH_LONG,
                    ).show()
                }
            },
            onPickFile = { importLauncher.launch(arrayOf("*/*")) },
            onLater = rootViewModel::dismissPrompt,
        )
        return
    }

    if (rootState.showModelPrompt) {
        ModelEntryDialog(
            state = rootState,
            onLoad = rootViewModel::loadSelectedModel,
            onDismiss = rootViewModel::dismissPrompt,
        )
    }

    if (replyThreadId != null) {
        ReplyScreen(
            threadId = replyThreadId.orEmpty(),
            onBack = { replyThreadId = null },
            onOpenSettings = {
                replyThreadId = null
                tab = HomeTab.SETTINGS
            },
        )
        return
    }

    BackHandler(enabled = tab == HomeTab.SETTINGS) { tab = HomeTab.INBOX }

    val density = LocalDensity.current
    // 输入法打开时隐藏底部导航，让输入框能贴着键盘；否则底部导航会占掉一块高度。
    val keyboardVisible = WindowInsets.ime.getBottom(density) > 0

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        // 各功能页的 TopAppBar 自己处理状态栏 inset；底部导航已在这里统一处理。
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            if (!keyboardVisible) {
                AppBottomBar(selected = tab, onSelect = { tab = it })
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (tab) {
                HomeTab.INBOX -> InboxScreen(
                    onOpenReply = { threadId -> replyThreadId = threadId },
                    onOpenSettings = { tab = HomeTab.SETTINGS },
                )
                HomeTab.CHAT -> ChatScreen(
                    onBack = { tab = HomeTab.INBOX },
                    onOpenProbe = { tab = HomeTab.SETTINGS },
                )
                HomeTab.GMAIL -> GmailScreen(
                    onBack = { tab = HomeTab.INBOX },
                    onOpenSettings = { tab = HomeTab.SETTINGS },
                )
                HomeTab.QQ -> QqScreen(
                    onBack = { tab = HomeTab.INBOX },
                    onOpenSettings = { tab = HomeTab.SETTINGS },
                )
                HomeTab.SETTINGS -> ProbeScreen()
            }
        }
    }
}

/**
 * 进入 App 时的模型询问。加载后弹窗就地显示进度，完成后点开始使用；
 * 选「稍后」或「后台加载」不会阻止加载继续，也不会再重复询问。
 */
@Composable
private fun ModelEntryDialog(
    state: RootUiState,
    onLoad: () -> Unit,
    onDismiss: () -> Unit,
) {
    // 没有模型的情况由上面的 ModelInstallGuide 处理；走到这里时选中模型一定存在。
    val selected = state.selectedModelName ?: return

    when (val llm = state.llm) {
        is LlmState.Loading -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.entry_model_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.entry_model_loading, llm.modelName))
                    LinearProgressIndicator(
                        progress = { llm.progress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                    )
                    Text(
                        text = stringResource(
                            R.string.model_status_percent,
                            (llm.progress * 100f).roundToInt().coerceIn(0, 100),
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.entry_model_background))
                }
            },
        )

        is LlmState.Ready -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.entry_model_ready)) },
            text = {
                Text(
                    stringResource(
                        R.string.model_status_ready,
                        llm.modelName,
                        llm.backend.label,
                        llm.contextTokens,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.entry_model_start))
                }
            },
        )

        is LlmState.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.entry_model_title)) },
            text = { Text(stringResource(R.string.model_status_failed, llm.message)) },
            confirmButton = {
                TextButton(onClick = onLoad) {
                    Text(stringResource(R.string.entry_model_retry))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.entry_model_close))
                }
            },
        )

        LlmState.Idle -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.entry_model_title)) },
            text = { Text(stringResource(R.string.entry_model_body, selected)) },
            confirmButton = {
                Button(onClick = onLoad) {
                    Text(stringResource(R.string.entry_model_load))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.entry_model_later))
                }
            },
        )
    }
}
