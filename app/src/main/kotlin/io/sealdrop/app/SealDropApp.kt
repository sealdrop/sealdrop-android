package io.sealdrop.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import io.sealdrop.app.security.KeystoreVault
import io.sealdrop.app.transfer.TransferManager

class SealDropApp : Application() {
    lateinit var vault: KeystoreVault
        private set

    lateinit var transferManager: TransferManager
        private set

    override fun onCreate() {
        super.onCreate()
        vault = KeystoreVault.create(this)
        transferManager = TransferManager(this)
        createNotificationChannel()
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
