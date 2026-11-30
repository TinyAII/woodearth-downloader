package com.woodearth.downloader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.woodearth.downloader.core.TaskManager
import com.woodearth.downloader.core.TaskStatus
import com.woodearth.downloader.ui.formatSize
import com.woodearth.downloader.ui.formatSpeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 下载前台服务。
 *
 * 存在的意义只有一个：**让下载活过 App 切后台 / 息屏**。
 * - 前台服务把进程抬到不容易被回收的优先级；
 * - 只有真有任务在跑时才持 PARTIAL_WAKE_LOCK，空闲立刻释放（不然白耗电）；
 * - 任务全部结束就 stopSelf，通知栏不留常驻项。
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastLine: String = ""

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForegroundNow("准备中…")
        observeTasks()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 被系统杀掉后不要自动重建：任务状态在磁盘上，用户打开 App 再看更可靠
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        releaseLock()
        scope.cancel()
        super.onDestroy()
    }

    /** 这一轮有没有真的下过东西。用来区分「刚启动空转」和「刚下完」。 */
    private var sawWork = false

    private fun observeTasks() {
        scope.launch {
            combine(TaskManager.tasks, TaskManager.speeds) { tasks, speeds -> tasks to speeds }
                .collect { (tasks, speeds) ->
                    val running = tasks.filter { it.status == TaskStatus.Running }
                    val queued = tasks.filter { it.status == TaskStatus.Queued }
                    val speed = speeds.values.sum()

                    if (running.isEmpty() && queued.isEmpty()) {
                        releaseLock()
                        // 没有活干了：撤掉通知并退出，不占着通知栏
                        ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        if (sawWork) notifyAllDone(tasks)
                        sawWork = false
                        stopSelf()
                        return@collect
                    }
                    sawWork = true

                    if (running.isNotEmpty()) acquireLock() else releaseLock()
                    updateNotification(tasks, running, speed)
                }
        }
    }

    private fun updateNotification(
        tasks: List<com.woodearth.downloader.core.DownloadTask>,
        running: List<com.woodearth.downloader.core.DownloadTask>,
        speed: Long,
    ) {
        val totalBytes = running.sumOf { it.totalBytes }
        val doneBytes = running.sumOf { it.downloaded }
        val percent = if (totalBytes > 0) (doneBytes * 100 / totalBytes).toInt() else 0

        val prefs = com.woodearth.downloader.core.loadUiPrefs(this)
        val line = when {
            !prefs.notifyProgress -> if (running.isEmpty()) "排队中…" else "${running.size} 个任务"
            running.isEmpty() -> "排队中…"
            running.size == 1 -> "${running.first().fileName} · ${formatSpeed(speed)} · $percent%"
            else -> "${running.size} 个任务 · ${formatSpeed(speed)} · $percent%"
        }
        // 同样的文字不再重复 notify，省掉无谓的刷新
        if (line == lastLine) return
        lastLine = line

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(if (running.isEmpty()) "准备下载" else "正在下载")
            .setContentText(line)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setContentIntent(openAppIntent())

        // 用户关掉"显示进度"就不画进度条：前台服务本身必须留着，这是系统要求
        if (prefs.notifyProgress) {
            if (running.isNotEmpty() && totalBytes > 0) {
                builder.setProgress(100, percent, false)
            } else {
                builder.setProgress(0, 0, true)
            }
        }

        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIF_ID, builder.build())
    }

    /** 全部下完时的单独一条提醒。用户关掉就跳过。 */
    private fun notifyAllDone(tasks: List<com.woodearth.downloader.core.DownloadTask>) {
        val prefs = com.woodearth.downloader.core.loadUiPrefs(this)
        if (!prefs.notifyDone) return
        val done = tasks.count { it.status == TaskStatus.Done }
        if (done == 0) return
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("全部下载完成")
            .setContentText(if (done == 1) "1 个文件已保存" else "$done 个文件已保存")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()
        runCatching {
            val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIF_ID_DONE, notification)
        }
    }

    private fun startForegroundNow(text: String) {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("宇宙下载器")
            .setContentText(text)
            .setOngoing(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setContentIntent(openAppIntent())
            .build()

        ServiceCompat.startForeground(
            this,
            NOTIF_ID,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
        )
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "下载进度",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "下载进行中的常驻通知"
            setShowBadge(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun acquireLock() {
        val current = wakeLock
        if (current?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "downloader:transfer").apply {
            setReferenceCounted(false)
            acquire(60 * 60 * 1000L)
        }
        wakeLock = lock
    }

    private fun releaseLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    companion object {
        private const val CHANNEL_ID = "download_progress"
        private const val NOTIF_ID = 2101
        private const val NOTIF_ID_DONE = 2102

        fun start(context: Context) {
            val intent = Intent(context, DownloadService::class.java)
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }
    }
}
