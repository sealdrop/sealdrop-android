package io.sealdrop.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import io.sealdrop.app.auth.TurnstileManager
import io.sealdrop.app.inbox.InboxPollScheduler
import io.sealdrop.app.security.KeystoreVault
import io.sealdrop.app.transfer.TransferManager
import io.sealdrop.core.api.SealDropClient
import okhttp3.OkHttpClient
import java.util.concurrent.Executors

class SealDropApp : Application() {
    lateinit var vault: KeystoreVault
        private set

    lateinit var transferManager: TransferManager
        private set

    lateinit var turnstileManager: TurnstileManager
        private set

    val httpClient: OkHttpClient by lazy { SealDropClient.defaultHttpClient() }

    override fun onCreate() {
        super.onCreate()
        vault = KeystoreVault.create(this)
        turnstileManager = TurnstileManager()
        transferManager = TransferManager(this, turnstileManager)
        createNotificationChannel()
        InboxPollScheduler.syncSchedule(this, vault.state.value.personalInboxes.isNotEmpty())
        val cleanupExec = Executors.newSingleThreadExecutor()
        cleanupExec.execute {
            runCatching { transferManager.cleanupStaleCacheFiles() }
            cleanupExec.shutdown()
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val transferChannel = NotificationChannel(
            TRANSFER_CHANNEL_ID,
            getString(R.string.transfer_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.transfer_channel_desc)
            setShowBadge(false)
        }
        val inboxChannel = NotificationChannel(
            INBOX_CHANNEL_ID,
            getString(R.string.inbox_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = getString(R.string.inbox_channel_desc)
            setShowBadge(true)
        }
        manager.createNotificationChannel(transferChannel)
        manager.createNotificationChannel(inboxChannel)
    }

    companion object {
        const val TRANSFER_CHANNEL_ID = "sealdrop_transfers"
        const val INBOX_CHANNEL_ID = "sealdrop_inbox_alerts"
    }
}
