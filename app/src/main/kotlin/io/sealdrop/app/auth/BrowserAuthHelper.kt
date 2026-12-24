package io.sealdrop.app.auth

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import io.sealdrop.core.api.BrowserAuthGrant
import io.sealdrop.core.api.CliConfigResponse
import io.sealdrop.core.api.SealDropApiException
import io.sealdrop.core.api.SealDropClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException

object BrowserAuthHelper {
    private const val POLL_INTERVAL_MS = 1_500L
    private const val MAX_WAIT_MS = 5 * 60 * 1_000L

    fun openAuthorizationUrl(context: Context, url: String) {
        val uri = Uri.parse(url)
        val launched = runCatching {
            CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
                .apply { intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                .launchUrl(context, uri)
        }.isSuccess
        if (!launched) {
            val fallback = runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            if (fallback.isFailure) {
                throw IllegalStateException("No browser available to complete human verification.")
            }
        }
    }

    suspend fun authorizeInBrowser(
        client: SealDropClient,
        context: Context,
        sizeBytes: Long,
        expiryPreset: String,
        plusToken: String?,
        prefetchedConfig: CliConfigResponse? = null,
        onWaiting: (String) -> Unit,
    ): BrowserAuthGrant? = withContext(Dispatchers.IO) {
        val config = prefetchedConfig ?: client.getCliConfig(plusToken)
        if (!config.uploadAuthorizationRequired) return@withContext null

        val (requestNonce, deviceSecret) = client.newAuthNonce()
        val authUrl = client.buildBrowserAuthUrl(
            config = config,
            requestNonce = requestNonce,
            deviceSecret = deviceSecret,
            sizeBytes = sizeBytes,
            expiryPreset = expiryPreset,
            plusToken = plusToken,
        )
        onWaiting(authUrl)
        withContext(Dispatchers.Main) {
            openAuthorizationUrl(context, authUrl)
        }

        val deadline = System.currentTimeMillis() + MAX_WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            delay(POLL_INTERVAL_MS)
            val status = try {
                client.pollAuthStatus(requestNonce, deviceSecret)
            } catch (_: IOException) {
                continue
            } catch (err: SealDropApiException) {
                if (err.statusCode in 500..599) continue
                throw err
            }
            when (status.status) {
                "approved" -> {
                    val grantId = status.grantId
                        ?: throw IllegalStateException("Server approved auth without a grant ID.")
                    return@withContext BrowserAuthGrant(grantId, deviceSecret)
                }
                "expired", "rejected", "denied" -> {
                    throw IllegalStateException("Browser verification was ${status.status}.")
                }
            }
        }
        throw IllegalStateException("Timed out waiting for browser verification.")
    }
}
