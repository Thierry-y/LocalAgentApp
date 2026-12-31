package com.yty.localagent.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.yty.localagent.LocalAgentApplication
import com.yty.localagent.MainActivity
import com.yty.localagent.R
import com.yty.localagent.data.qq.QqBotRuntime
import com.yty.localagent.data.qq.QqBotStatus
import com.yty.localagent.data.qq.QqConnectionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * QQ 机器人的常驻前台服务。只负责生命周期/通知；连接与推理在 QqBotRuntime。
 * 通知不显示消息内容，只显示连接/错误状态。
 */
class QqBotService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runtime: QqBotRuntime? = null
    private var statusJob: Job? = null
    private var serviceWakeLock: PowerManager.WakeLock? = null
    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_ON ||
                intent?.action == Intent.ACTION_USER_PRESENT
            ) {
                runtime?.requestReconnect()
            }
        }
    }

    private val container get() = (application as LocalAgentApplication).container

    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "created")
        createNotificationChannel()
        if (!startForegroundSafely()) {
            stopSelf()
            return
        }
        val enabled = container.qqSettings.enabled() && container.qqCredentials.hasSecret()
        if (!enabled) {
            stopSelf()
            return
        }
        container.qqStatus.update {
            QqBotStatus(running = true, connection = QqConnectionState.CONNECTING)
        }
        acquireServiceWakeLock()
        val rt = QqBotRuntime(
            context = this,
            scope = scope,
            settings = container.qqSettings,
            credentials = container.qqCredentials,
            repository = container.qqRepository,
            imageStore = container.chatImageStore,
            localLlm = container.localLlm,
            modelStore = container.modelStore,
            statusStore = container.qqStatus,
        )
        runtime = rt
        rt.start()
        statusJob = scope.launch {
            container.qqStatus.status.collectLatest { status ->
                updateNotification(status)
            }
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                screenOnReceiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_USER_PRESENT)
                },
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }.onFailure {
            Log.w(TAG, "screen receiver registration failed (${it.javaClass.simpleName})")
        }
        Log.i(TAG, "started")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!container.qqSettings.enabled() || !container.qqCredentials.hasSecret()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RECONNECT) {
            runtime?.requestReconnect()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenOnReceiver) }
        statusJob?.cancel()
        statusJob = null
        runtime?.stop()
        runtime = null
        releaseServiceWakeLock()
        scope.cancel()
        container.qqStatus.update {
            it.copy(running = false, connection = QqConnectionState.STOPPED)
        }
        // 大退/停止服务时必须移除前台通知；不能依赖 OEM 自动清理。
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        runCatching {
            getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        }
        Log.i(TAG, "destroyed")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafely(): Boolean = try {
        val notification = buildNotification(container.qqStatus.status.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        true
    } catch (e: Exception) {
        Log.w(TAG, "startForeground failed (${e.javaClass.simpleName})")
        false
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.qq_notification_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.qq_notification_channel_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun updateNotification(status: QqBotStatus) {
        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.notify(NOTIFICATION_ID, buildNotification(status))
        }
    }

    private fun acquireServiceWakeLock() {
        if (serviceWakeLock?.isHeld == true) return
        val powerManager = getSystemService(PowerManager::class.java) ?: return
        runCatching {
            serviceWakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                SERVICE_WAKE_LOCK_TAG,
            ).apply {
                setReferenceCounted(false)
                acquire()
            }
        }.onSuccess {
            Log.i(TAG, "service wake lock acquired")
        }.onFailure {
            Log.w(TAG, "service wake lock failed (${it.javaClass.simpleName})")
        }
    }

    private fun releaseServiceWakeLock() {
        val lock = serviceWakeLock
        serviceWakeLock = null
        runCatching {
            if (lock?.isHeld == true) lock.release()
        }
    }

    private fun buildNotification(status: QqBotStatus): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = when (status.connection) {
            QqConnectionState.CONNECTED -> getString(R.string.qq_notification_connected)
            QqConnectionState.CONNECTING -> getString(R.string.qq_notification_connecting)
            QqConnectionState.ERROR -> getString(
                R.string.qq_notification_error,
                (status.lastError ?: getString(R.string.qq_notification_unknown)).take(80),
            )
            QqConnectionState.STOPPED -> getString(R.string.qq_notification_stopped)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_qq_notify)
            .setContentTitle(getString(R.string.qq_notification_title))
            .setContentText(text)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        private const val TAG = "QqBotService"
        private const val CHANNEL_ID = "qq_bot"
        private const val NOTIFICATION_ID = 7001
        private const val SERVICE_WAKE_LOCK_TAG = "localagent:qq:service"
        private const val ACTION_RECONNECT = "com.yty.localagent.action.QQ_RECONNECT"

        fun start(context: Context): Boolean = runCatching {
            ContextCompat.startForegroundService(
                context,
                Intent(context, QqBotService::class.java),
            )
        }.onFailure {
            Log.w(TAG, "startForegroundService failed (${it.javaClass.simpleName})")
        }.isSuccess

        fun stop(context: Context) {
            context.stopService(Intent(context, QqBotService::class.java))
        }

        /** 手动打断重连退避；服务未运行时按当前开关/凭据重新拉起。 */
        fun reconnect(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, QqBotService::class.java).setAction(ACTION_RECONNECT),
                )
            }.onFailure {
                Log.w(TAG, "reconnect failed (${it.javaClass.simpleName})")
            }
        }

        /** App 启动/开机时用：只按持久化开关和凭据恢复，不凭内存状态。 */
        fun startIfEnabled(context: Context) {
            val app = context.applicationContext as? LocalAgentApplication ?: return
            if (app.container.qqSettings.enabled() && app.container.qqCredentials.hasSecret()) {
                start(context)
            }
        }
    }
}
