package io.sealdrop.app.transfer

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.sealdrop.app.MainActivity
import io.sealdrop.app.R
import io.sealdrop.app.SealDropApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class TransferForegroundService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectorJob: Job? = null
    private var lastStartId: Int = -1
    private var isForeground: Boolean = false
    private var lastNotifyMs: Long = 0L
    private var lastStage: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val app = application as SealDropApp
        val initial = app.transferManager.activeTransfer.value
        val notification = buildNotification(initial)

        if (!isForeground) {
            val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            val started = runCatching {
                ServiceCompat.startForeground(this, NOTIF_ID, notification, fgType)
            }.isSuccess
            if (!started) {
                stopSelfCleanly(startId)
                return START_NOT_STICKY
            }
            isForeground = true
            lastNotifyMs = System.currentTimeMillis()
            lastStage = initial?.stage
        }

        if (intent?.action == ACTION_CANCEL_TRANSFER) {
            app.transferManager.cancelCurrentTransfer()
            stopSelfCleanly(startId)
            return START_NOT_STICKY
        }

        if (collectorJob == null) {
            collectorJob = serviceScope.launch {
                val nm = getSystemService(NotificationManager::class.java)
                app.transferManager.activeTransfer.collect { progress ->
                    if (progress == null) {
                        stopSelfCleanly(lastStartId)
                    } else {
                        val now = System.currentTimeMillis()
                        if (progress.stage != lastStage || now - lastNotifyMs >= NOTIFY_THROTTLE_MS) {
                            lastStage = progress.stage
                            lastNotifyMs = now
                            runCatching { nm?.notify(NOTIF_ID, buildNotification(progress)) }
                        }
                    }
                }
            }
        }

        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        val app = application as SealDropApp
        app.transferManager.cancelCurrentTransfer()
        stopSelfCleanly(startId)
    }

    private fun buildNotification(progress: TransferProgress?): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, TransferForegroundService::class.java).apply {
                action = ACTION_CANCEL_TRANSFER
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = progress?.title ?: getString(R.string.app_name)
        val text = progress?.stage ?: "Working…"
        val fraction = progress?.fraction
        val icon = if (progress?.direction == TransferDirection.DOWNLOAD) {
            android.R.drawable.stat_sys_download_done
        } else {
            android.R.drawable.stat_sys_upload_done
        }

        return NotificationCompat.Builder(this, SealDropApp.TRANSFER_CHANNEL_ID)
            .setSmallIcon(icon)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .setProgress(100, ((fraction ?: 0f) * 100f).toInt().coerceIn(0, 100), fraction == null)
            .addAction(0, getString(R.string.action_cancel), cancelIntent)
            .build()
    }

    private fun stopSelfCleanly(startId: Int) {
        collectorJob?.cancel()
        collectorJob = null
        if (isForeground) {
            runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
            isForeground = false
        }
        if (startId > 0) stopSelf(startId) else stopSelf()
    }

    override fun onDestroy() {
        collectorJob?.cancel()
        collectorJob = null
        isForeground = false
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val NOTIF_ID = 4107
        private const val NOTIFY_THROTTLE_MS = 250L
        const val ACTION_START = "io.sealdrop.app.action.START_TRANSFER"
        const val ACTION_CANCEL_TRANSFER = "io.sealdrop.app.action.CANCEL_TRANSFER"

        fun start(context: Context) {
            val intent = Intent(context, TransferForegroundService::class.java).apply {
                action = ACTION_START
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Throwable) {
                // Background start restrictions handled gracefully; in-app sheet stays visible.
            }
        }
    }
}
