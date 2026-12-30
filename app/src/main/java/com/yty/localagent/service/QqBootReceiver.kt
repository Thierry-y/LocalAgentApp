package com.yty.localagent.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 开机后按持久化开关尝试拉起前台服务。部分 ROM 还需要用户手动允许自启动；
 * 即使这里被拦截，打开 App 时 MainActivity 也会再次尝试。
 */
class QqBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        QqBotService.startIfEnabled(context)
    }
}
