package com.example.ui.screens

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.BuiltInChains
import com.example.model.ChainProbeResult
import com.example.model.ChainProfile
import com.example.model.FiatCurrency
import com.example.service.formatCoinPerSec
import com.example.service.formatFiatPerSec
import com.example.service.formatFiatSpotPrice
import com.example.ui.theme.AlertCoral
import com.example.ui.theme.HimexCyan
import com.example.ui.theme.HimexCyanContainer
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MiningEmerald
import com.example.ui.theme.MiningEmeraldContainer
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.RewardAmber
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.viewmodel.MinerUiState

@Composable
fun MultiChainScreen(
    state: MinerUiState,
    onSelectChain: (ChainProfile) -> Unit,
    onProbeAll: () -> Unit,
    onProbeSingle: (ChainProfile) -> Unit,
    onEditChainEndpoint: (ChainProfile) -> Unit,
    onDeleteChain: (String) -> Unit,
    onOpenAddChain: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Mineable Chains", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            "Auto-payout PoW networks with live coin/sec tracking",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }
                    IconButton(
                        onClick = onProbeAll,
                        modifier = Modifier.testTag("probe_all_chains_button")
                    ) {
                        Icon(
                            Icons.Default.NetworkCheck,
                            contentDescription = "Test all node endpoints",
                            tint = HimexCyan
                        )
                    }
                }
            }

            items(state.settings.chains, key = { it.id }) { chain ->
                val isActive = chain.id == state.activeChain.id
                val probe = state.probeResults[chain.id]
                val isBuiltIn = BuiltInChains.defaults.any { it.id == chain.id }

                val liveRate = if (isActive) {
                    state.telemetry.liveCoinPerSec
                } else {
                    state.telemetry.chainCoinPerSecMap[chain.id] ?: 0.0
                }
                val estRate = if (isActive) state.telemetry.estCoinPerSec else null
                val fiat = state.settings.selectedFiatCurrency
                val spotPrice = state.telemetry.coinPricesMap[chain.symbol.uppercase()]?.rateFor(fiat)
                    ?: state.settings.cachedCoinPrices[chain.symbol.uppercase()]?.rateFor(fiat)

                ChainProfileCard(
                    chain = chain,
                    isActive = isActive,
                    isBuiltIn = isBuiltIn,
                    probe = probe,
                    liveCoinPerSec = liveRate,
                    estCoinPerSec = estRate,
                    fiatCurrency = fiat,
                    spotPriceInFiat = spotPrice,
                    onSelect = { onSelectChain(chain) },
                    onProbe = { onProbeSingle(chain) },
                    onEdit = { onEditChainEndpoint(chain) },
                    onDelete = { onDeleteChain(chain.id) }
                )
            }

            item {
                Button(
                    onClick = onOpenAddChain,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HimexCyanContainer,
                        contentColor = HimexCyan
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .border(1.dp, HimexCyan.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .testTag("add_custom_chain_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Add Custom Stratum / PoW Chain", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun ChainProfileCard(
    chain: ChainProfile,
    isActive: Boolean,
    isBuiltIn: Boolean,
    probe: ChainProbeResult?,
    liveCoinPerSec: Double,
    estCoinPerSec: Double?,
    fiatCurrency: FiatCurrency,
    spotPriceInFiat: Double?,
    onSelect: () -> Unit,
    onProbe: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val accent = Color(chain.accentHex)

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isActive) ObsidianSurfaceHigh else ObsidianSurface
        ),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = if (isActive) 1.5.dp else 1.dp,
                color = if (isActive) accent else ObsidianBorder,
                shape = RoundedCornerShape(18.dp)
            )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.16f))
                            .border(1.dp, accent.copy(alpha = 0.55f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Hub,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = chain.name,
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary
                            )
                            if (chain.isCompulsoryNative) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(HimexCyanContainer)
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Lock,
                                        contentDescription = "Compulsory Native Chain",
                                        tint = HimexCyan,
                                        modifier = Modifier.size(11.dp)
                                    )
                                    Text(
                                        text = "COMPULSORY",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = HimexCyan
                                    )
                                }
                            }
                        }
                        Text(
                            text = "${chain.symbol} • ${chain.algorithm.label}" +
                                if (chain.chainId > 0L) " • ID ${chain.chainId}" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!chain.isCompulsoryNative) {
                        IconButton(onClick = onEdit) {
                            Icon(
                                Icons.Default.Edit,
                                contentDescription = "Configure pool or RPC endpoint",
                                tint = TextSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    if (!isBuiltIn && !chain.isCompulsoryNative) {
                        IconButton(onClick = onDelete) {
                            Icon(
                                Icons.Default.DeleteOutline,
                                contentDescription = "Delete custom chain",
                                tint = AlertCoral,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianBg.copy(alpha = 0.65f))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = chain.protocol.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = accent
                    )
                    Text(
                        text = "AUTO PAYOUT",
                        style = MaterialTheme.typography.labelSmall,
                        color = MiningEmerald
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Live Claim / sec",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                    Text(
                        text = formatCoinPerSec(liveCoinPerSec, chain.symbol),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = if (liveCoinPerSec > 0.0) MiningEmerald else TextPrimary
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Live Claim / sec (${fiatCurrency.code})",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                    Text(
                        text = if (spotPriceInFiat != null) {
                            "${formatFiatPerSec(liveCoinPerSec * spotPriceInFiat, fiatCurrency)}  (1=${formatFiatSpotPrice(spotPriceInFiat, fiatCurrency)})"
                        } else {
                            "Market N/A"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = if (spotPriceInFiat != null) RewardAmber else TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (estCoinPerSec != null && estCoinPerSec > 0.0) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Est. (Hashrate)",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                        val estSuffix = if (spotPriceInFiat != null) {
                            " (${formatFiatPerSec(estCoinPerSec * spotPriceInFiat, fiatCurrency)})"
                        } else ""
                        Text(
                            text = "${formatCoinPerSec(estCoinPerSec, chain.symbol)}$estSuffix",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = HimexCyan
                        )
                    }
                }
                Text(
                    text = chain.endpointUrl,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (probe != null) {
                    Text(
                        text = (if (probe.online) "ONLINE" else "OFFLINE") +
                            " (${probe.latencyMs}ms) • ${probe.detail}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (probe.online) MiningEmerald else AlertCoral,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onProbe,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("Ping Node")
                }

                Button(
                    onClick = onSelect,
                    enabled = !isActive,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent,
                        contentColor = ObsidianBg,
                        disabledContainerColor = MiningEmeraldContainer,
                        disabledContentColor = MiningEmerald
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("select_chain_${chain.id}")
                ) {
                    if (isActive) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("ACTIVE NODE", fontWeight = FontWeight.Bold)
                    } else {
                        Text("Switch & Mine ${chain.symbol}", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
