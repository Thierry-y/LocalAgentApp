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
    var replyThreadId by rememberSaveable { mutableStateOf<String?>(null) }

    when {
        replyThreadId != null -> ReplyScreen(
            threadId = replyThreadId.orEmpty(),
            onBack = { replyThreadId = null },
        )
        showGmail -> GmailScreen(onBack = { showGmail = false })
        showProbe -> ProbeScreen(onBack = { showProbe = false })
        else -> InboxScreen(
            onOpenProbe = { showProbe = true },
            onOpenGmail = { showGmail = true },
            onOpenReply = { threadId -> replyThreadId = threadId },
        )
    }
}
