package com.snsvideo.app.data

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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.snsvideo.app.MainActivity
import com.snsvideo.app.R
import com.snsvideo.app.SnsVideoApplication
import com.snsvideo.app.model.DownloadStatus
import com.snsvideo.app.model.DownloadTask
import com.snsvideo.app.model.formatFileSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class DownloadForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var lastNotifyMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat(buildNotification("正在准备下载任务…", null, 0, true))
        if (observerJob == null) {
            val downloader = (application as SnsVideoApplication).videoDownloader
            observerJob = serviceScope.launch {
                downloader.tasks.collect { allTasks ->
                    val active = allTasks.filter {
                        it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING
                    }
                    if (active.isEmpty()) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                        return@collect
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastNotifyMs < 400L && active.any { it.downloadedBytes > 0L }) {
                        return@collect
                    }
                    lastNotifyMs = now
                    val primary = active.firstOrNull { it.status == DownloadStatus.DOWNLOADING } ?: active.first()
                    val title = if (active.size == 1) {
                        "正在下载：${primary.title}"
                    } else {
                        "正在下载 ${active.size} 个任务 · ${primary.title}"
                    }
                    val progressPct = (primary.progress * 100).toInt().coerceIn(0, 100)
                    val indeterminate = primary.totalBytes <= 0L && !primary.isBatch && !primary.isGallery
                    val subText = primary.currentItemStatus ?: buildSpeedLine(primary)
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildNotification(title, subText, progressPct, indeterminate))
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun buildSpeedLine(task: DownloadTask): String {
        val parts = mutableListOf<String>()
        if (task.totalBytes > 0L) {
            parts.add("${formatFileSize(task.downloadedBytes)} / ${formatFileSize(task.totalBytes)}")
        } else if (task.downloadedBytes > 0L) {
            parts.add(formatFileSize(task.downloadedBytes))
        }
        if (task.speedBytesPerSec > 0L) {
            parts.add("${formatFileSize(task.speedBytesPerSec)}/s")
        }
        return parts.joinToString(" · ").ifBlank { "排队中…" }
    }

    private fun buildNotification(
        title: String,
        contentText: String?,
        progressPct: Int,
        indeterminate: Boolean
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(contentText)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, progressPct, indeterminate)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "下载进度通知",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "后台下载视频、图集及合成实况照片时显示实时进度"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "sns_video_downloads"
        private const val NOTIFICATION_ID = 2001

        fun start(context: Context) {
            runCatching {
                val intent = Intent(context.applicationContext, DownloadForegroundService::class.java)
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }
        }
    }
}
