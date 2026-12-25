package io.sealdrop.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.sealdrop.app.BuildConfig
import io.sealdrop.app.R
import io.sealdrop.app.SealDropViewModel
import io.sealdrop.app.theme.Formatters
import io.sealdrop.app.theme.GlassIconBadge
import io.sealdrop.app.theme.GlowPrimaryButton
import io.sealdrop.app.theme.SealCard
import io.sealdrop.app.theme.SealChip
import io.sealdrop.app.theme.SealColors
import io.sealdrop.app.theme.SealSectionLabel
import io.sealdrop.app.theme.SealStatusBanner
import io.sealdrop.app.theme.SubtleDivider
import io.sealdrop.core.api.SealDropClient

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsModalSheet(viewModel: SealDropViewModel) {
    val vaultState by viewModel.vaultState.collectAsState()
    val vaultLoadFailed by viewModel.vaultLoadFailed.collectAsState()
    val plusStatus by viewModel.plusStatus.collectAsState()
    val feedback by viewModel.settingsFeedback.collectAsState()
    val busy by viewModel.settingsBusy.collectAsState()

    var serverDraft by remember(vaultState.serverUrl) { mutableStateOf(vaultState.serverUrl) }
    var tokenDraft by remember { mutableStateOf("") }
    var confirmWipe by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = viewModel::closeSettings,
        sheetState = sheetState,
        containerColor = SealColors.BgDeep,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.tab_settings), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = viewModel::closeSettings) {
                    Text(stringResource(R.string.action_close), color = SealColors.Accent, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                }
            }

            if (vaultLoadFailed) {
                SealStatusBanner(
                    icon = Icons.Rounded.DeleteForever,
                    text = "Encrypted vault could not be unlocked. Existing data was preserved — wipe vault below only if you want to reset.",
                    tint = SealColors.ErrorRed,
                )
            }

            feedback?.let { msg ->
                SealStatusBanner(
                    icon = Icons.Rounded.Security,
                    text = msg,
                    tint = SealColors.Cyan,
                )
            }

            // SealDrop Plus section
            SealCard(tint = SealColors.Cyan, contentPadding = 15.dp) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val hasToken = !vaultState.plusToken.isNullOrBlank()
                    GlassIconBadge(
                        icon = if (hasToken) Icons.Rounded.VerifiedUser else Icons.Rounded.WorkspacePremium,
                        tint = if (hasToken) SealColors.Success else SealColors.Cyan,
                        size = 40.dp,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("SealDrop Plus", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text(
                            text = if (hasToken) "Token stored in Keystore" else "Paste your sdp_v1 token for 25 GB limits",
                            color = SealColors.TextSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    if (hasToken) SealChip("Stored", tint = SealColors.Success)
                }

                plusStatus?.let { status ->
                    SealStatusBanner(
                        icon = Icons.Rounded.VerifiedUser,
                        text = if (status.active) {
                            "Active (${status.plan ?: "Plus"}) · max ${Formatters.formatBytes(status.limits.maxFileSizeBytes)}"
                        } else {
                            "Token is not active."
                        },
                        tint = if (status.active) SealColors.Success else SealColors.WarningAmber,
                    )
                }

                SealGlassTextField(
                    value = tokenDraft,
                    onValueChange = { tokenDraft = it },
                    placeholder = "sdp_v1.…",
                    tint = SealColors.Cyan,
                    monospace = true,
                    masked = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                )
                GlowPrimaryButton(
                    text = "Verify & save token",
                    loading = busy,
                    enabled = tokenDraft.isNotBlank(),
                    onClick = {
                        viewModel.verifyAndSavePlusToken(tokenDraft) {
                            tokenDraft = ""
                        }
                    },
                )
                if (!vaultState.plusToken.isNullOrBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .border(1.dp, SealColors.Border, RoundedCornerShape(14.dp))
                            .clickable(onClick = viewModel::clearPlusToken)
                            .padding(vertical = 11.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text("Clear stored token", color = SealColors.TextSecondary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (vaultState.pairedTargets.isNotEmpty()) {
                val removedMsg = stringResource(R.string.settings_paired_removed)
                SealCard(tint = SealColors.Cyan, contentPadding = 15.dp) {
                    SealSectionLabel(stringResource(R.string.settings_paired_devices_title), Icons.Rounded.Devices, tint = SealColors.Cyan)
                    Text(
                        stringResource(R.string.settings_paired_devices_subtitle),
                        color = SealColors.TextTertiary,
                        fontSize = 12.sp,
                    )
                    vaultState.pairedTargets.forEachIndexed { idx, target ->
                        if (idx > 0) SubtleDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    target.displayName,
                                    color = SealColors.TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${target.fingerprint.take(8)}…${target.fingerprint.takeLast(6)}",
                                    color = SealColors.TextTertiary,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                            TextButton(onClick = {
                                viewModel.removePairedTarget(target.inboxId)
                                viewModel.showMessage(removedMsg)
                            }) {
                                Text(stringResource(R.string.settings_paired_remove), color = SealColors.ErrorRed, fontSize = 12.5.sp)
                            }
                        }
                    }
                }
            }

            // Security & Privacy
            SealCard(contentPadding = 15.dp) {
                SealSectionLabel("Security & privacy", Icons.Rounded.Security, tint = SealColors.Accent)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    GlassIconBadge(Icons.Rounded.Security, tint = SealColors.Accent, size = 38.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Block screenshots", color = SealColors.TextPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                        Text("FLAG_SECURE hides screens from recents & captures", color = SealColors.TextTertiary, fontSize = 12.sp)
                    }
                    Switch(
                        checked = vaultState.flagSecure,
                        onCheckedChange = viewModel::setFlagSecure,
                        colors = SwitchDefaults.colors(checkedTrackColor = SealColors.Accent, checkedThumbColor = Color.White),
                    )
                }

                SubtleDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    GlassIconBadge(Icons.Rounded.History, tint = SealColors.Indigo, size = 38.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Remember sent files", color = SealColors.TextPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                        Text("Keep recent share & revoke links in Keystore", color = SealColors.TextTertiary, fontSize = 12.sp)
                    }
                    Switch(
                        checked = vaultState.rememberRecentSends,
                        onCheckedChange = viewModel::setRememberRecentSends,
                        colors = SwitchDefaults.colors(checkedTrackColor = SealColors.Indigo, checkedThumbColor = Color.White),
                    )
                }

                SubtleDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    GlassIconBadge(Icons.Rounded.Wifi, tint = SealColors.Cyan, size = 38.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.lan_discovery_title), color = SealColors.TextPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                        Text(stringResource(R.string.lan_discovery_subtitle), color = SealColors.TextTertiary, fontSize = 12.sp)
                    }
                    Switch(
                        checked = vaultState.lanDiscoveryEnabled,
                        onCheckedChange = viewModel::setLanDiscoveryEnabled,
                        colors = SwitchDefaults.colors(checkedTrackColor = SealColors.Cyan, checkedThumbColor = Color.White),
                    )
                }

                SubtleDivider()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(SealColors.ErrorRed.copy(alpha = 0.10f))
                        .border(1.dp, SealColors.ErrorRed.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
                        .clickable { confirmWipe = true }
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Wipe encrypted vault", color = SealColors.ErrorRed, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
            }

            // Server Origin
            SealCard(contentPadding = 15.dp) {
                SealSectionLabel("Server", Icons.Rounded.Cloud, tint = SealColors.Accent)
                Text(
                    text = vaultState.serverUrl,
                    color = SealColors.TextPrimary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.5.sp,
                )
                SealGlassTextField(
                    value = serverDraft,
                    onValueChange = { serverDraft = it },
                    placeholder = "https://sealdrop.io",
                    monospace = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(13.dp))
                            .background(SealColors.Accent.copy(alpha = 0.14f))
                            .border(1.dp, SealColors.Accent.copy(alpha = 0.30f), RoundedCornerShape(13.dp))
                            .clickable { viewModel.saveServerUrl(serverDraft) }
                            .padding(vertical = 11.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text("Apply URL", color = SealColors.Accent, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(13.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .border(1.dp, SealColors.Border, RoundedCornerShape(13.dp))
                            .clickable {
                                serverDraft = SealDropClient.DEFAULT_BASE_URL
                                viewModel.saveServerUrl(SealDropClient.DEFAULT_BASE_URL)
                            }
                            .padding(vertical = 11.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text("Reset", color = SealColors.TextSecondary, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                    }
                }
            }

            // Architecture summary
            SealCard(tint = SealColors.Success, contentPadding = 15.dp) {
                SealSectionLabel("Zero-knowledge architecture", Icons.Rounded.VerifiedUser, tint = SealColors.Success)
                Text(
                    text = "• AES-256-GCM streaming encryption (stream-v1)\n" +
                        "• Post-quantum X-Wing (ML-KEM-768 + X25519) drops\n" +
                        "• Chained SHA-256 check before saving to Downloads\n" +
                        "• Keys encrypted with hardware-backed Android Keystore\n" +
                        "• 100% FOSS — zero Play Services, ML Kit, or telemetry",
                    color = SealColors.TextSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                )
                Text(
                    text = "SealDrop Android v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    color = SealColors.TextTertiary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Spacer(Modifier.height(4.dp))
        }
    }

    if (confirmWipe) {
        AlertDialog(
            onDismissRequest = { confirmWipe = false },
            containerColor = SealColors.BgRaised,
            title = { Text("Wipe encrypted vault?", color = Color.White) },
            text = {
                Text(
                    "Deletes all stored receive drop owner keys, recent sends, your Plus token, and resets settings.",
                    color = SealColors.TextSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmWipe = false
                    viewModel.wipeVault()
                }) { Text("Wipe", color = SealColors.ErrorRed, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmWipe = false }) { Text("Cancel", color = SealColors.TextSecondary) }
            },
        )
    }
}
