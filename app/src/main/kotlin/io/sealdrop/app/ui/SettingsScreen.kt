package io.sealdrop.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.sealdrop.app.BuildConfig
import io.sealdrop.app.R
import io.sealdrop.app.SealDropViewModel
import io.sealdrop.app.theme.Formatters
import io.sealdrop.app.theme.GlowPrimaryButton
import io.sealdrop.app.theme.SealBadge
import io.sealdrop.app.theme.SealCard
import io.sealdrop.app.theme.SealColors
import io.sealdrop.app.theme.SealScreenHeader
import io.sealdrop.app.theme.SealSectionLabel
import io.sealdrop.core.api.SealDropClient

@Composable
fun SettingsScreen(viewModel: SealDropViewModel) {
    val vaultState by viewModel.vaultState.collectAsState()
    val plusStatus by viewModel.plusStatus.collectAsState()
    val busy by viewModel.settingsBusy.collectAsState()

    var serverDraft by remember(vaultState.serverUrl) { mutableStateOf(vaultState.serverUrl) }
    var tokenDraft by remember { mutableStateOf("") }
    var confirmWipe by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SealScreenHeader(
            title = stringResource(R.string.tab_settings),
            subtitle = stringResource(R.string.settings_subtitle),
        )

        SealCard {
            SealSectionLabel("Server Origin", Icons.Filled.Cloud)
            OutlinedTextField(
                value = serverDraft,
                onValueChange = { serverDraft = it },
                label = { Text("SealDrop server URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { viewModel.saveServerUrl(serverDraft) },
                    modifier = Modifier.weight(1f),
                ) { Text("Save") }
                OutlinedButton(
                    onClick = {
                        serverDraft = SealDropClient.DEFAULT_BASE_URL
                        viewModel.saveServerUrl(SealDropClient.DEFAULT_BASE_URL)
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("Reset") }
            }
        }

        SealCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SealSectionLabel("SealDrop Plus Token", Icons.Filled.WorkspacePremium, tint = SealColors.Cyan)
                if (!vaultState.plusToken.isNullOrBlank()) {
                    SealBadge("Stored", tint = SealColors.Success)
                }
            }
            plusStatus?.let { status ->
                Text(
                    text = if (status.active) {
                        "Active (${status.plan ?: "Plus"}) — max ${Formatters.formatBytes(status.limits.maxFileSizeBytes)}"
                    } else {
                        "Inactive token"
                    },
                    color = if (status.active) SealColors.Success else SealColors.WarningAmber,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            OutlinedTextField(
                value = tokenDraft,
                onValueChange = { tokenDraft = it },
                label = { Text("sdp_v1 token") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            GlowPrimaryButton(
                text = "Verify & Save Token",
                loading = busy,
                enabled = tokenDraft.isNotBlank(),
                onClick = {
                    viewModel.verifyAndSavePlusToken(tokenDraft)
                    tokenDraft = ""
                },
            )
            if (!vaultState.plusToken.isNullOrBlank()) {
                OutlinedButton(
                    onClick = viewModel::clearPlusToken,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Clear Stored Token") }
            }
        }

        SealCard {
            SealSectionLabel("Device Security", Icons.Filled.Security)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Block screenshots (FLAG_SECURE)", color = SealColors.TextPrimary)
                    Text(
                        "Hides keys and screens from screenshots and recents.",
                        color = SealColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = vaultState.flagSecure, onCheckedChange = viewModel::setFlagSecure)
            }
            OutlinedButton(
                onClick = { confirmWipe = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Wipe Encrypted Vault", color = SealColors.ErrorRed)
            }
        }

        SealCard {
            SealSectionLabel("Zero-Knowledge Architecture", Icons.Filled.Security, tint = SealColors.Success)
            Text(
                text = "• AES-256-GCM streaming encryption (stream-v1)\n" +
                    "• Post-quantum X-Wing (ML-KEM-768 + X25519) receive drops\n" +
                    "• Chained SHA-256 integrity check before saving\n" +
                    "• Keys stored only in hardware-backed Android Keystore\n" +
                    "• 100% FOSS — zero Google Play Services, ML Kit, or telemetry",
                color = SealColors.TextSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = "SealDrop Android v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                color = SealColors.TextTertiary,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        Spacer(Modifier.height(16.dp))
    }

    if (confirmWipe) {
        AlertDialog(
            onDismissRequest = { confirmWipe = false },
            containerColor = SealColors.BgRaised,
            title = { Text("Wipe encrypted vault?", color = SealColors.TextPrimary) },
            text = {
                Text(
                    "Deletes all stored receive drop owner keys, your Plus token, and resets settings.",
                    color = SealColors.TextSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmWipe = false
                    viewModel.wipeVault()
                }) { Text("Wipe", color = SealColors.ErrorRed) }
            },
            dismissButton = {
                TextButton(onClick = { confirmWipe = false }) { Text("Cancel") }
            },
        )
    }
}
