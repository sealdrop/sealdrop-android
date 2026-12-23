package io.sealdrop.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import io.sealdrop.app.theme.AuroraBackground
import io.sealdrop.app.theme.SealColors
import io.sealdrop.app.theme.SealDropTheme
import io.sealdrop.app.ui.OpenScreen
import io.sealdrop.app.ui.ReceiveScreen
import io.sealdrop.app.ui.SendScreen
import io.sealdrop.app.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    private val viewModel: SealDropViewModel by viewModels()

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* optional notification permission */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            val vaultState by viewModel.vaultState.collectAsState()
            val selectedTab by viewModel.selectedTab.collectAsState()
            val message by viewModel.message.collectAsState()
            val snackbarHostState = remember { SnackbarHostState() }

            LaunchedEffect(vaultState.flagSecure) {
                if (vaultState.flagSecure) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            LaunchedEffect(message) {
                val text = message ?: return@LaunchedEffect
                snackbarHostState.showSnackbar(text)
                viewModel.consumeMessage()
            }

            SealDropTheme {
                AuroraBackground {
                    Scaffold(
                        containerColor = Color.Transparent,
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        bottomBar = {
                            NavigationBar(
                                containerColor = SealColors.BgDeep.copy(alpha = 0.94f),
                            ) {
                                val navColors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = SealColors.Accent,
                                    selectedTextColor = SealColors.TextPrimary,
                                    unselectedIconColor = SealColors.TextTertiary,
                                    unselectedTextColor = SealColors.TextTertiary,
                                    indicatorColor = SealColors.Accent.copy(alpha = 0.16f),
                                )
                                NavigationBarItem(
                                    selected = selectedTab == SealTab.SEND,
                                    onClick = { viewModel.selectTab(SealTab.SEND) },
                                    icon = { Icon(Icons.Filled.CloudUpload, contentDescription = null) },
                                    label = { Text(stringResource(R.string.tab_send)) },
                                    colors = navColors,
                                )
                                NavigationBarItem(
                                    selected = selectedTab == SealTab.RECEIVE,
                                    onClick = { viewModel.selectTab(SealTab.RECEIVE) },
                                    icon = { Icon(Icons.Filled.Inbox, contentDescription = null) },
                                    label = { Text(stringResource(R.string.tab_receive)) },
                                    colors = navColors,
                                )
                                NavigationBarItem(
                                    selected = selectedTab == SealTab.OPEN,
                                    onClick = { viewModel.selectTab(SealTab.OPEN) },
                                    icon = { Icon(Icons.Filled.LockOpen, contentDescription = null) },
                                    label = { Text(stringResource(R.string.tab_open)) },
                                    colors = navColors,
                                )
                                NavigationBarItem(
                                    selected = selectedTab == SealTab.SETTINGS,
                                    onClick = { viewModel.selectTab(SealTab.SETTINGS) },
                                    icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                                    label = { Text(stringResource(R.string.tab_settings)) },
                                    colors = navColors,
                                )
                            }
                        },
                    ) { innerPadding ->
                        Box(modifier = Modifier.padding(innerPadding)) {
                            when (selectedTab) {
                                SealTab.SEND -> SendScreen(
                                    viewModel = viewModel,
                                    onRequestNotifications = ::maybeRequestNotificationPermission,
                                )
                                SealTab.RECEIVE -> ReceiveScreen(
                                    viewModel = viewModel,
                                    onRequestNotifications = ::maybeRequestNotificationPermission,
                                )
                                SealTab.OPEN -> OpenScreen(
                                    viewModel = viewModel,
                                    onRequestNotifications = ::maybeRequestNotificationPermission,
                                )
                                SealTab.SETTINGS -> SettingsScreen(viewModel = viewModel)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = getStreamExtra(intent)
                if (uri != null) {
                    viewModel.addSendUris(listOf(uri), replace = true)
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = getStreamExtrasList(intent)
                if (uris.isNotEmpty()) {
                    viewModel.addSendUris(uris, replace = true)
                }
            }
            Intent.ACTION_VIEW -> {
                val url = intent.dataString ?: return
                viewModel.handleIncomingUrlOrCode(url)
            }
        }
    }

    private fun getStreamExtra(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }

    private fun getStreamExtrasList(intent: Intent): List<Uri> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        }
}
