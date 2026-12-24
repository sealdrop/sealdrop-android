package io.sealdrop.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import io.sealdrop.app.auth.TurnstileManager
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
        val cleanupExec = Executors.newSingleThreadExecutor()
        cleanupExec.execute {
            runCatching { transferManager.cleanupStaleCacheFiles() }
            cleanupExec.shutdown()
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            TRANSFER_CHANNEL_ID,
            getString(R.string.transfer_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.transfer_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val TRANSFER_CHANNEL_ID = "sealdrop_transfers"
    }
}
