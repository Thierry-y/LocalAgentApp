package com.yty.localagent.ui

import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.yty.localagent.R
import com.yty.localagent.ui.components.AppIcons

enum class HomeTab { INBOX, CHAT, GMAIL, QQ, SETTINGS }

/**
 * 底部导航把「短信 / 对话 / 邮件 / QQ / 设置」五个入口放在拇指区，
 * 替代原来收件箱顶部一整排文字按钮。
 */
@Composable
fun AppBottomBar(
    selected: HomeTab,
    onSelect: (HomeTab) -> Unit,
) {
    NavigationBar {
        HomeTab.entries.forEach { tab ->
            val label = stringResource(tabLabelRes(tab))
            NavigationBarItem(
                selected = selected == tab,
                onClick = { onSelect(tab) },
                icon = { Icon(imageVector = tabIcon(tab), contentDescription = label) },
                label = { Text(label) },
            )
        }
    }
}

private fun tabLabelRes(tab: HomeTab): Int = when (tab) {
    HomeTab.INBOX -> R.string.nav_inbox
    HomeTab.CHAT -> R.string.nav_chat
    HomeTab.GMAIL -> R.string.nav_gmail
    HomeTab.QQ -> R.string.nav_qq
    HomeTab.SETTINGS -> R.string.nav_settings
}

private fun tabIcon(tab: HomeTab) = when (tab) {
    HomeTab.INBOX -> AppIcons.Inbox
    HomeTab.CHAT -> AppIcons.Chat
    HomeTab.GMAIL -> AppIcons.Mail
    HomeTab.QQ -> AppIcons.Qq
    HomeTab.SETTINGS -> AppIcons.Settings
}
