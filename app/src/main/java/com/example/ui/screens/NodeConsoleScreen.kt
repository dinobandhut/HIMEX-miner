package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Redeem
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mining.NodeMiningEngine
import com.example.model.ChainProtocol
import com.example.model.MiningStatus
import com.example.model.WalletAddressKind
import com.example.service.formatCoinAmountCompact
import com.example.service.formatCoinPerSec
import com.example.service.formatHashrateCompact
import com.example.ui.components.HashrateChart
import com.example.ui.components.PerThreadLoadStrip
import com.example.ui.theme.AlertCoral
import com.example.ui.theme.AlertCoralContainer
import com.example.ui.theme.HimexCyan
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MiningEmerald
import com.example.ui.theme.MiningEmeraldContainer
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.RewardAmber
import com.example.ui.theme.RewardAmberContainer
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.viewmodel.MinerUiState
import java.util.Locale

@Composable
fun NodeConsoleScreen(
    state: MinerUiState,
    onToggleMining: () -> Unit,
    onOpenChainSwitcher: () -> Unit,
    onOpenWalletDialog: () -> Unit,
    onOpenPoolPayoutDialog: () -> Unit,
    onRefreshStats: () -> Unit,
    onThreadCountChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val chain = state.activeChain
    val walletAddr = state.activeWalletAddress
    val telemetry = state.telemetry
    val accent = Color(chain.accentHex)
    val hasValidWallet = NodeMiningEngine.isWalletValidForChain(walletAddr, chain)

    val statusColor by animateColorAsState(
        targetValue = when (telemetry.status) {
            MiningStatus.MINING -> MiningEmerald
            MiningStatus.CONNECTING -> HimexCyan
            MiningStatus.PAUSED_POOL -> RewardAmber
            MiningStatus.ERROR -> AlertCoral
            MiningStatus.IDLE -> TextMuted
        },
        label = "statusColor"
    )

    val pulseTransition = rememberInfiniteTransition(label = "pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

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
            // 1. Hero Hashrate & Telemetry Card
            item {
                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = ObsidianSurface),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, ObsidianBorder, RoundedCornerShape(22.dp))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        accent.copy(alpha = 0.12f),
                                        ObsidianSurface
                                    )
                                )
                            )
                            .padding(18.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(statusColor.copy(alpha = 0.14f))
                                        .border(1.dp, statusColor.copy(alpha = 0.45f), RoundedCornerShape(50))
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .alpha(if (telemetry.isRunning) pulseAlpha else 1f)
                                            .clip(CircleShape)
                                            .background(statusColor)
                                    )
                                    Text(
                                        text = telemetry.status.label,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = statusColor
                                    )
                                }

                                Surface(
                                    onClick = onOpenChainSwitcher,
                                    shape = RoundedCornerShape(50),
                                    color = ObsidianSurfaceHigh,
                                    modifier = Modifier
                                        .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(50))
                                        .testTag("switch_chain_hero_button")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = if (chain.chainId > 0L) "${chain.symbol} • ${chain.chainId}" else chain.symbol,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = accent
                                        )
                                        Icon(
                                            Icons.Default.SwapHoriz,
                                            contentDescription = "Switch Chain",
                                            tint = accent,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }

                            // Verified Real Mining & Claim Readiness Banner
                            val isErrorState = telemetry.status == MiningStatus.ERROR && !telemetry.lastErrorMessage.isNullOrBlank()
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (isErrorState) AlertCoralContainer else MiningEmeraldContainer.copy(alpha = 0.7f)
                                    )
                                    .border(
                                        1.dp,
                                        if (isErrorState) AlertCoral.copy(alpha = 0.45f) else MiningEmerald.copy(alpha = 0.35f),
                                        RoundedCornerShape(10.dp)
                                    )
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = if (isErrorState) Icons.Default.ErrorOutline else Icons.Default.Verified,
                                    contentDescription = null,
                                    tint = if (isErrorState) AlertCoral else MiningEmerald,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = if (isErrorState) {
                                        "Node Error: ${telemetry.lastErrorMessage}"
                                    } else {
                                        when (chain.protocol) {
                                            ChainProtocol.HIMEX_POOL_V1 ->
                                                "Real ${chain.symbol} PoW • Direct auto-payout to wallet"
                                            ChainProtocol.STRATUM_V1_TCP -> {
                                                val poolTag = if (chain.endpointUrl.contains("unmineable", ignoreCase = true)) {
                                                    "unMineable ${chain.symbol} payout"
                                                } else {
                                                    chain.stratumPassword
                                                }
                                                "Real ${chain.algorithm.label} Stratum ($poolTag) • Auto-payout"
                                            }
                                            ChainProtocol.EVM_GETWORK_RPC ->
                                                "Real EVM eth_getWork PoW • Auto-payout"
                                        }
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isErrorState) AlertCoral else MiningEmerald
                                )
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "${chain.name} (${chain.algorithm.label})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextSecondary
                                )
                                Row(
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text(
                                        text = formatHashrateCompact(telemetry.currentHashrateHs),
                                        style = MaterialTheme.typography.displaySmall.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontSize = 34.sp,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = TextPrimary,
                                        modifier = Modifier.testTag("live_hashrate_text")
                                    )
                                    if (telemetry.isRunning) {
                                        Text(
                                            text = "AVG ${formatHashrateCompact(telemetry.averageHashrateHs)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = accent,
                                            modifier = Modifier.padding(bottom = 6.dp)
                                        )
                                    }
                                }
                            }

                            HashrateChart(
                                samples = telemetry.hashrateHistory,
                                accentColor = accent,
                                isRunning = telemetry.isRunning
                            )

                            if (telemetry.threadHashratesHs.isNotEmpty()) {
                                PerThreadLoadStrip(
                                    threadHashratesHs = telemetry.threadHashratesHs,
                                    accentColor = accent
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                TelemetryChip(
                                    label = "WORK",
                                    value = telemetry.activeEpochOrBlock,
                                    modifier = Modifier.weight(1f)
                                )
                                TelemetryChip(
                                    label = "REWARD",
                                    value = telemetry.currentBlockReward,
                                    modifier = Modifier.weight(1f)
                                )
                                TelemetryChip(
                                    label = "SHARES",
                                    value = "${telemetry.sharesAccepted}/${telemetry.sharesFound}",
                                    modifier = Modifier.weight(1f)
                                )
                                TelemetryChip(
                                    label = "UPTIME",
                                    value = formatUptime(telemetry.uptimeSeconds),
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            Button(
                                onClick = onToggleMining,
                                shape = RoundedCornerShape(14.dp),
                                colors = if (telemetry.isRunning) {
                                    ButtonDefaults.buttonColors(
                                        containerColor = AlertCoralContainer,
                                        contentColor = AlertCoral
                                    )
                                } else {
                                    ButtonDefaults.buttonColors(
                                        containerColor = accent,
                                        contentColor = ObsidianBg
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(54.dp)
                                    .testTag("start_stop_mining_button")
                            ) {
                                Icon(
                                    imageVector = if (telemetry.isRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (telemetry.isRunning) {
                                        "STOP ${chain.symbol} NODE"
                                    } else {
                                        "START ${chain.symbol} MINING NODE"
                                    },
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                                )
                            }
                        }
                    }
                }
            }

            // 2. Rewards & Payout Wallet Card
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
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(RewardAmberContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Default.AccountBalanceWallet,
                                        contentDescription = null,
                                        tint = RewardAmber,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Column {
                                    Text("${chain.symbol} Auto Payout & Rate", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = if (hasValidWallet) {
                                            "${walletAddr.take(10)}...${walletAddr.takeLast(8)}"
                                        } else {
                                            "Configure ${chain.walletKind.hint}"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (hasValidWallet) accent else RewardAmber,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = onRefreshStats,
                                    enabled = hasValidWallet && !state.stats.isLoading,
                                    modifier = Modifier.testTag("refresh_stats_button")
                                ) {
                                    Icon(
                                        Icons.Default.Refresh,
                                        contentDescription = "Refresh miner stats",
                                        tint = TextSecondary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                IconButton(
                                    onClick = onOpenWalletDialog,
                                    modifier = Modifier.testTag("edit_wallet_button")
                                ) {
                                    Icon(
                                        Icons.Default.Edit,
                                        contentDescription = "Edit payout wallet",
                                        tint = accent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }

                        if (!hasValidWallet) {
                            OutlinedButton(
                                onClick = onOpenWalletDialog,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("configure_wallet_cta")
                            ) {
                                Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Set ${chain.symbol} Payout Wallet")
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                BalanceTile(
                                    title = if (chain.protocol == ChainProtocol.HIMEX_POOL_V1) "PENDING" else "UNPAID",
                                    amount = state.stats.pendingReward,
                                    symbol = chain.symbol,
                                    color = RewardAmber,
                                    modifier = Modifier.weight(1f)
                                )
                                BalanceTile(
                                    title = if (chain.protocol == ChainProtocol.HIMEX_POOL_V1) "CLAIMED" else "PAID",
                                    amount = state.stats.totalClaimed,
                                    symbol = chain.symbol,
                                    color = MiningEmerald,
                                    modifier = Modifier.weight(1f)
                                )
                                BalanceTile(
                                    title = if (chain.protocol == ChainProtocol.HIMEX_POOL_V1) "WALLET" else "BALANCE",
                                    amount = state.stats.walletBalance,
                                    symbol = chain.symbol,
                                    color = accent,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            if (state.stats.errorMessage != null) {
                                Text(
                                    text = "Stats sync note: ${state.stats.errorMessage}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = RewardAmber
                                )
                            }

                            // Live Coin Claim Per Second readout (all blockchains)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MiningEmeraldContainer.copy(alpha = 0.55f))
                                    .border(1.dp, MiningEmerald.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Bolt,
                                            contentDescription = null,
                                            tint = MiningEmerald,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = "LIVE COIN CLAIM / SEC",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = MiningEmerald
                                        )
                                    }
                                    Text(
                                        text = "AUTO PAYOUT",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = accent
                                    )
                                }

                                Text(
                                    text = formatCoinPerSec(telemetry.liveCoinPerSec, chain.symbol),
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = TextPrimary,
                                    modifier = Modifier.testTag("live_coin_per_sec_text")
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Session: +${formatCoinAmountCompact(telemetry.sessionEarnedCoin)} ${chain.symbol}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = RewardAmber
                                    )
                                    val perHour = telemetry.liveCoinPerSec * 3600.0
                                    Text(
                                        text = "${formatCoinAmountCompact(perHour)}/hr",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = TextSecondary
                                    )
                                }

                                if (telemetry.estCoinPerSec != null && telemetry.estCoinPerSec > 0.0) {
                                    Text(
                                        text = "Est. from live hashrate: ${formatCoinPerSec(telemetry.estCoinPerSec, chain.symbol)}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = HimexCyan
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = onOpenPoolPayoutDialog,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = RewardAmberContainer,
                                        contentColor = RewardAmber
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .border(1.dp, RewardAmber.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                        .testTag("auto_payouts_button")
                                ) {
                                    Icon(Icons.Default.Redeem, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Auto Payouts")
                                }

                                if (chain.explorerUrl.isNotBlank()) {
                                    OutlinedButton(
                                        onClick = {
                                            val url = if (chain.walletKind == WalletAddressKind.MONERO_XMR) {
                                                chain.explorerUrl.trimEnd('/')
                                            } else {
                                                "${chain.explorerUrl.trimEnd('/')}/address/$walletAddr"
                                            }
                                            runCatching {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                            }
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                    ) {
                                        Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Explorer")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Worker Threads, Claim Mode & Auto-Claim Threshold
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
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Default.Memory, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                                Column {
                                    Text("CPU Worker Threads", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Allocates ${state.settings.threadCount} of ${state.maxCores} device cores",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = TextSecondary
                                    )
                                }
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { onThreadCountChange(state.settings.threadCount - 1) },
                                    enabled = state.settings.threadCount > 1
                                ) {
                                    Icon(Icons.Default.Remove, contentDescription = "Decrease threads")
                                }
                                Text(
                                    text = "${state.settings.threadCount}",
                                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = accent,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                                IconButton(
                                    onClick = { onThreadCountChange(state.settings.threadCount + 1) },
                                    enabled = state.settings.threadCount < state.maxCores
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "Increase threads")
                                }
                            }
                        }

                        if (state.maxCores > 1) {
                            Slider(
                                value = state.settings.threadCount.toFloat(),
                                onValueChange = { onThreadCountChange(it.toInt()) },
                                valueRange = 1f..state.maxCores.toFloat(),
                                steps = (state.maxCores - 2).coerceAtLeast(0),
                                colors = SliderDefaults.colors(
                                    thumbColor = accent,
                                    activeTrackColor = accent,
                                    inactiveTrackColor = ObsidianBorder
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryChip(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(ObsidianBg.copy(alpha = 0.7f))
            .border(1.dp, ObsidianBorder.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextMuted, maxLines = 1)
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold
            ),
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun BalanceTile(
    title: String,
    amount: String,
    symbol: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(ObsidianBg.copy(alpha = 0.72f))
            .border(1.dp, color.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(title, style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Text(
            text = amount,
            style = MaterialTheme.typography.titleMedium.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold
            ),
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(symbol, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
    }
}

private fun formatUptime(seconds: Long): String {
    val hrs = seconds / 3600
    val mins = (seconds % 3600) / 60
    val secs = seconds % 60
    return if (hrs > 0) {
        String.format(Locale.US, "%02d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}
