package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.crypto.Keccak256
import com.example.model.FiatCurrency
import com.example.model.LogLevel
import com.example.ui.theme.AlertCoral
import com.example.ui.theme.HimexCyan
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MiningEmerald
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.RewardAmber
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.viewmodel.MinerUiState

private enum class LogFilter(val label: String) {
    ALL("All"),
    SUCCESS("Rewards & Shares"),
    ALERTS("Warn / Errors")
}

@Composable
fun TerminalSetupScreen(
    state: MinerUiState,
    onSaveWallet: (String) -> Boolean,
    onSaveWorkerName: (String) -> Unit,
    onToggleForegroundService: (Boolean) -> Unit,
    onFiatCurrencyChange: (FiatCurrency) -> Unit,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var walletInput by remember(state.activeWalletAddress, state.activeChain.id) {
        mutableStateOf(state.activeWalletAddress)
    }
    var workerInput by remember(state.settings.workerName) {
        mutableStateOf(state.settings.workerName)
    }
    var walletStatusMsg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var activeFilter by remember { mutableStateOf(LogFilter.ALL) }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        onToggleForegroundService(granted)
    }

    val filteredLogs = remember(state.logs, activeFilter) {
        when (activeFilter) {
            LogFilter.ALL -> state.logs
            LogFilter.SUCCESS -> state.logs.filter { it.level == LogLevel.SUCCESS }
            LogFilter.ALERTS -> state.logs.filter { it.level == LogLevel.WARN || it.level == LogLevel.ERROR }
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, ObsidianBorder, RoundedCornerShape(20.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("Node Wallet & Service Setup", style = MaterialTheme.typography.titleLarge)

                        OutlinedTextField(
                            value = walletInput,
                            onValueChange = {
                                walletInput = it.trim()
                                walletStatusMsg = null
                            },
                            label = { Text("${state.activeChain.symbol} Payout Wallet") },
                            placeholder = { Text(state.activeChain.walletKind.hint) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                            trailingIcon = {
                                IconButton(onClick = {
                                    clipboard.getText()?.text?.let {
                                        walletInput = it.trim()
                                        walletStatusMsg = null
                                    }
                                }) {
                                    Icon(Icons.Default.ContentPaste, contentDescription = "Paste wallet address")
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("setup_wallet_input")
                        )

                        OutlinedTextField(
                            value = workerInput,
                            onValueChange = { workerInput = it.trim() },
                            label = { Text("Worker Name (for Stratum Pools)") },
                            placeholder = { Text("himex_mobile") },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (walletStatusMsg != null) {
                            val (msg, ok) = walletStatusMsg!!
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (ok) MiningEmerald else AlertCoral
                            )
                        }

                        Button(
                            onClick = {
                                onSaveWorkerName(workerInput)
                                if (onSaveWallet(walletInput)) {
                                    walletStatusMsg = "${state.activeChain.symbol} payout wallet & worker saved." to true
                                } else {
                                    walletStatusMsg = "Must be a valid ${state.activeChain.walletKind.hint}." to false
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("setup_save_wallet_button")
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Save ${state.activeChain.symbol} Wallet & Worker")
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(ObsidianBg.copy(alpha = 0.7f))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Background Mining Service", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Keeps PoW node running after exiting app (WakeLock + WiFiLock + auto-restart)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextSecondary
                                )
                            }
                            Switch(
                                checked = state.settings.foregroundServiceEnabled,
                                onCheckedChange = { enable ->
                                    if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        val granted = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.POST_NOTIFICATIONS
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (!granted) {
                                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                            return@Switch
                                        }
                                    }
                                    onToggleForegroundService(enable)
                                }
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(ObsidianBg.copy(alpha = 0.7f))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Battery Restriction", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = if (state.isIgnoringBatteryOptimizations) {
                                        "Unrestricted — Android will not kill background mining"
                                    } else {
                                        "Optimized — allow Unrestricted so mining stays alive 24/7"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (state.isIgnoringBatteryOptimizations) MiningEmerald else RewardAmber
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    val opened = runCatching {
                                        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                    }.isSuccess
                                    if (!opened) {
                                        runCatching {
                                            context.startActivity(
                                                Intent(
                                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                    Uri.parse("package:${context.packageName}")
                                                )
                                            )
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.height(48.dp)
                            ) {
                                Text(if (state.isIgnoringBatteryOptimizations) "Manage" else "Allow")
                            }
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(ObsidianBg.copy(alpha = 0.7f))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Reward Currency", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = if (state.telemetry.isNetworkOnline) "NET ONLINE • AUTO-RESUME" else "WAITING FOR NET",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (state.telemetry.isNetworkOnline) MiningEmerald else RewardAmber
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FiatCurrency.entries.forEach { cur ->
                                    FilterChip(
                                        selected = state.settings.selectedFiatCurrency == cur,
                                        onClick = { onFiatCurrencyChange(cur) },
                                        label = { Text("${cur.symbol} ${cur.code}") }
                                    )
                                }
                            }
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(ObsidianBg.copy(alpha = 0.65f))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                "ACTIVE NODE ENDPOINT",
                                style = MaterialTheme.typography.labelSmall,
                                color = HimexCyan
                            )
                            Text(
                                text = "${state.activeChain.name} (${state.activeChain.symbol})",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = TextPrimary
                            )
                            Text(
                                text = state.activeChain.endpointUrl,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = TextMuted
                            )
                            if (Keccak256.isValidEvmAddress(state.telemetry.minerContract)) {
                                Text(
                                    text = "Miner Contract: ${state.telemetry.minerContract}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = TextSecondary
                                )
                            }
                        }
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Terminal, contentDescription = null, tint = HimexCyan)
                            Text("Node Console Logs", style = MaterialTheme.typography.titleLarge)
                        }
                        Row {
                            IconButton(
                                onClick = {
                                    val text = state.logs.joinToString("\n") {
                                        "[${it.timestamp}] [${it.chainSymbol}] ${it.message}"
                                    }
                                    clipboard.setText(AnnotatedString(text))
                                }
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy logs", tint = TextSecondary)
                            }
                            IconButton(onClick = onClearLogs) {
                                Icon(Icons.Default.DeleteSweep, contentDescription = "Clear logs", tint = TextSecondary)
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LogFilter.entries.forEach { filter ->
                            FilterChip(
                                selected = activeFilter == filter,
                                onClick = { activeFilter = filter },
                                label = { Text(filter.label) }
                            )
                        }
                    }
                }
            }

            if (filteredLogs.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(ObsidianSurface)
                            .border(1.dp, ObsidianBorder, RoundedCornerShape(16.dp))
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No node telemetry logs yet. Start mining or switch chains to inspect live protocol output.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextMuted
                        )
                    }
                }
            } else {
                items(filteredLogs, key = { it.id }) { entry ->
                    val logColor = when (entry.level) {
                        LogLevel.INFO -> HimexCyan
                        LogLevel.SUCCESS -> MiningEmerald
                        LogLevel.WARN -> RewardAmber
                        LogLevel.ERROR -> AlertCoral
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(ObsidianSurface)
                            .border(1.dp, ObsidianBorder.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = entry.timestamp,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = TextMuted
                        )
                        Text(
                            text = "[${entry.chainSymbol}]",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold
                            ),
                            color = logColor
                        )
                        Text(
                            text = entry.message,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}
