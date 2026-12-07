package com.yty.localagent.data.sms

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 监听 content://sms 的变更（系统短信 App 里已读、删除、或新短信落库）。
 *
 * 只做「补拉最近 2 天」而不是全量，避免每次通知都扫 2000 条；去重交给 raw_hash。
 * 删除同步暂不做：M1 只要求历史 + 实时新短信，避免误删本地已处理状态。
 */
class SmsSyncManager(
    context: Context,
    private val scope: CoroutineScope,
    private val repository: SmsRepository,
) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val handler = Handler(Looper.getMainLooper())

    private var observer: ContentObserver? = null
    private var pendingSync: Job? = null

    fun start() {
        if (observer != null) return
        if (!SmsPermissions.state(appContext).canReadHistory) return
        val newObserver = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                scheduleSync()
            }
        }
        runCatching {
            resolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, newObserver)
        }.onSuccess {
            observer = newObserver
        }.onFailure {
            Log.w(TAG, "registerContentObserver failed: ${it.javaClass.simpleName}")
        }
    }

    fun stop() {
        observer?.let { runCatching { resolver.unregisterContentObserver(it) } }
        observer = null
        pendingSync?.cancel()
        pendingSync = null
    }

    private fun scheduleSync() {
        if (observer == null) return
        pendingSync?.cancel()
        pendingSync = scope.launch {
            // provider 在广播前后可能连续触发几次，合并成一次补拉。
            delay(DEBOUNCE_MILLIS)
            runCatching { repository.importRecent(days = 2, limit = 300) }
                .onFailure { Log.w(TAG, "observer sync failed: ${it.javaClass.simpleName}") }
        }
    }

    private companion object {
        const val TAG = "SmsSyncManager"
        const val DEBOUNCE_MILLIS = 1_500L
    }
}
