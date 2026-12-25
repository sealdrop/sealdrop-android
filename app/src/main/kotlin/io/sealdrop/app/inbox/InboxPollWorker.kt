package io.sealdrop.app.inbox

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.sealdrop.app.MainActivity
import io.sealdrop.app.R
import io.sealdrop.app.SealDropApp
import io.sealdrop.core.api.SealDropApiException
import io.sealdrop.core.api.SealDropClient
import java.io.IOException
import java.util.concurrent.TimeUnit

class InboxPollWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? SealDropApp ?: return Result.failure()
        val inboxes = app.vault.state.value.personalInboxes
        if (inboxes.isEmpty()) {
            InboxPollScheduler.syncSchedule(app, hasInboxes = false)
            return Result.success()
        }

        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        var succeededAny = false
        var hadTransientFailure = false

        for (entry in inboxes) {
            try {
                val client = SealDropClient(baseUrl = entry.origin, http = app.httpClient)
                val summary = client.getInboxOwnerSummary(entry.inboxId, entry.ownerToken)
                succeededAny = true
                val key = countPrefKey(entry.inboxId)
                val lastKnown = prefs.getInt(key, entry.pendingFileCount)
                if (summary.fileCount > lastKnown) {
                    val delta = summary.fileCount - lastKnown
                    prefs.edit().putInt(key, summary.fileCount).apply()
                    postInboxArrivedNotification(
                        context = app,
                        inboxId = entry.inboxId,
                        inboxName = entry.displayName,
                        delta = delta,
                    )
                } else if (summary.fileCount < lastKnown) {
                    prefs.edit().putInt(key, summary.fileCount.coerceAtLeast(0)).apply()
                }
            } catch (err: SealDropApiException) {
                if (err.statusCode in 500..599 || err.statusCode == 429) {
                    hadTransientFailure = true
                }
            } catch (_: IOException) {
                hadTransientFailure = true
            } catch (_: Throwable) {
                // Skip malformed or revoked entry without blocking other inboxes.
            }
        }

        return if (!succeededAny && hadTransientFailure && runAttemptCount < MAX_RETRIES) {
            Result.retry()
        } else {
            Result.success()
        }
    }

    companion object {
        const val PREFS_NAME = "sealdrop_inbox_poll"
        private const val MAX_RETRIES = 3

        fun countPrefKey(inboxId: String): String = "count_$inboxId"

        fun postInboxArrivedNotification(
            context: Context,
            inboxId: String,
            inboxName: String,
            delta: Int,
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            runCatching {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
                val openIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(MainActivity.EXTRA_OPEN_INBOX_ID, inboxId)
                }
                val pendingIntent = PendingIntent.getActivity(
                    context,
                    inboxId.hashCode(),
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val text = if (delta == 1) {
                    context.getString(R.string.inbox_notif_one)
                } else {
                    context.getString(R.string.inbox_notif_many, delta)
                }
                val notif = NotificationCompat.Builder(context, SealDropApp.INBOX_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(inboxName)
                    .setContentText(text)
                    .setContentIntent(pendingIntent)
                    .setAutoCancel(true)
                    .build()
                nm.notify(inboxId.hashCode(), notif)
            }
        }
    }
}

object InboxPollScheduler {
    const val UNIQUE_WORK_NAME = "sealdrop_inbox_poll"

    fun syncSchedule(context: Context, hasInboxes: Boolean) {
        runCatching {
            val wm = WorkManager.getInstance(context)
            if (hasInboxes) {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val request = PeriodicWorkRequestBuilder<InboxPollWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(constraints)
                    .build()
                wm.enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request,
                )
            } else {
                wm.cancelUniqueWork(UNIQUE_WORK_NAME)
            }
        }
    }
}
