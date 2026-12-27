package com.yty.localagent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.yty.localagent.ui.chat.ChatScreen
import com.yty.localagent.ui.gmail.GmailScreen
import com.yty.localagent.ui.inbox.InboxScreen
import com.yty.localagent.ui.probe.ProbeScreen
import com.yty.localagent.ui.reply.ReplyScreen
import com.yty.localagent.ui.theme.LocalAgentTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LocalAgentTheme {
                LocalAgentRoot()
            }
        }
    }
}

@Composable
private fun LocalAgentRoot() {
    var showProbe by rememberSaveable { mutableStateOf(false) }
    var showGmail by rememberSaveable { mutableStateOf(false) }
    var showChat by rememberSaveable { mutableStateOf(false) }
    var probeReturnToChat by rememberSaveable { mutableStateOf(false) }
    var replyThreadId by rememberSaveable { mutableStateOf<String?>(null) }

    when {
        replyThreadId != null -> ReplyScreen(
            threadId = replyThreadId.orEmpty(),
            onBack = { replyThreadId = null },
        )
        showGmail -> GmailScreen(onBack = { showGmail = false })
        showChat -> ChatScreen(
            onBack = { showChat = false },
            onOpenProbe = {
                // 从聊天页去模型页后，返回时直接回到对话，省掉再点一次入口。
                probeReturnToChat = true
                showChat = false
                showProbe = true
            },
        )
        showProbe -> ProbeScreen(
            onBack = {
                showProbe = false
                if (probeReturnToChat) {
                    probeReturnToChat = false
                    showChat = true
                }
            },
        )
        else -> InboxScreen(
            onOpenProbe = { showProbe = true },
            onOpenGmail = { showGmail = true },
            onOpenChat = { showChat = true },
            onOpenReply = { threadId -> replyThreadId = threadId },
        )
    }
}
