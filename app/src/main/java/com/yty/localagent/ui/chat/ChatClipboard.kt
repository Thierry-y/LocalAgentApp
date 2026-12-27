package com.yty.localagent.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

/** 消息/代码复制走系统剪贴板；不用已经废弃的 Compose LocalClipboardManager。 */
fun copyPlainText(context: Context, text: String, label: String = "LocalAgent") {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}
