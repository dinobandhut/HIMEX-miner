package com.example.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.model.ChainProbeResult
import com.example.model.ChainProfile
import com.example.model.ChainProtocol
import com.example.model.HashAlgorithm
import com.example.model.MinerStats
import com.example.model.WalletAddressKind
import com.example.ui.theme.AlertCoral
import com.example.ui.theme.HimexCyan
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MiningEmerald
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.RewardAmber
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun WalletSetupDialog(
    initialAddress: String,
    activeChain: ChainProfile,
    onDismiss: () -> Unit,
    onSave: (String) -> Boolean
) {
    var input by remember(initialAddress, activeChain.id) { mutableStateOf(initialAddress) }
    var errorText by remember { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current

    val placeholderText = when (activeChain.walletKind) {
        WalletAddressKind.EVM_0X -> "0x0000...0000"
        WalletAddressKind.BTC_BECH32_OR_BASE58 -> "bc1q..."
        WalletAddressKind.MONERO_XMR -> "4... or 8..."
        WalletAddressKind.COIN_SPECIFIC -> "Your ${activeChain.symbol} address..."
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ObsidianSurface,
        title = {
            Text("Payout Wallet (${activeChain.symbol})", style = MaterialTheme.typography.titleLarge)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Enter your real ${activeChain.name} payout address (${activeChain.walletKind.hint}) to receive mined ${activeChain.symbol}.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = {
                        input = it.trim()
                        errorText = null
                    },
                    label = { Text("${activeChain.symbol} Payout Address") },
                    placeholder = { Text(placeholderText) },
                    singleLine = true,
                    isError = errorText != null,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                    trailingIcon = {
                        IconButton(onClick = {
                            clipboard.getText()?.text?.let {
                                input = it.trim()
                                errorText = null
                            }
                        }) {
                            Icon(Icons.Default.ContentPaste, contentDescription = "Paste wallet address")
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wallet_dialog_input")
                )
                if (errorText != null) {
                    Text(
                        text = errorText!!,
                        style = MaterialTheme.typography.labelMedium,
                        color = AlertCoral
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (!onSave(input)) {
                        errorText = "Must be a valid ${activeChain.walletKind.hint}."
                    }
                },
                modifier = Modifier.testTag("wallet_dialog_save_button")
            ) {
                Text("Save Wallet")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun ClaimRewardDialog(
    chainSymbol: String,
    pendingBalance: String,
    isClaiming: Boolean,
    onDismiss: () -> Unit,
    onClaim: (String?) -> Unit
) {
    var claimFull by remember { mutableStateOf(true) }
    var customAmount by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!isClaiming) onDismiss() },
        containerColor = ObsidianSurface,
        title = {
            Text("Claim $chainSymbol Rewards", style = MaterialTheme.typography.titleLarge)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    color = ObsidianSurfaceHigh,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Pending Claimable", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                        Text(
                            text = "$pendingBalance $chainSymbol",
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = RewardAmber
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = claimFull,
                        onClick = { claimFull = true },
                        label = { Text("Full Balance") }
                    )
                    FilterChip(
                        selected = !claimFull,
                        onClick = { claimFull = false },
                        label = { Text("Custom Amount") }
                    )
                }

                if (!claimFull) {
                    OutlinedTextField(
                        value = customAmount,
                        onValueChange = { customAmount = it },
                        label = { Text("Amount ($chainSymbol)") },
                        placeholder = { Text("e.g. 50.0") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isClaiming && (claimFull || customAmount.isNotBlank()),
                onClick = { onClaim(if (claimFull) null else customAmount.trim()) },
                colors = ButtonDefaults.buttonColors(containerColor = RewardAmber, contentColor = ObsidianBg)
            ) {
                if (isClaiming) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = ObsidianBg)
                    Spacer(Modifier.width(8.dp))
                }
                Text("Submit Claim")
            }
        },
        dismissButton = {
            TextButton(enabled = !isClaiming, onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

@Composable
fun PoolPayoutDialog(
    chain: ChainProfile,
    walletAddress: String,
    stats: MinerStats,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val trackerUrl = remember(chain, walletAddress) {
        val base = chain.payoutDashboardUrl.trim()
        when {
            base.endsWith("address=") || base.endsWith("address/") -> "$base$walletAddress"
            base.isNotBlank() -> base
            else -> chain.explorerUrl
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ObsidianSurface,
        title = {
            Text("${chain.symbol} Pool Payouts", style = MaterialTheme.typography.titleLarge)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Stratum pools automatically send ${chain.symbol} payouts to your wallet once minimum pool threshold is reached (coin flag: ${chain.stratumPassword}).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                Surface(color = ObsidianSurfaceHigh, shape = RoundedCornerShape(12.dp)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Unpaid / Pending", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                            Text("${stats.pendingReward} ${chain.symbol}", fontFamily = JetBrainsMonoFontFamily, color = RewardAmber)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Confirmed Balance", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                            Text("${stats.walletBalance} ${chain.symbol}", fontFamily = JetBrainsMonoFontFamily, color = HimexCyan)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Total Paid", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                            Text("${stats.totalClaimed} ${chain.symbol}", fontFamily = JetBrainsMonoFontFamily, color = MiningEmerald)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (trackerUrl.isNotBlank()) {
                Button(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(trackerUrl)))
                        }
                    }
                ) {
                    Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Pool Tracker")
                }
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onRefresh) { Text("Refresh") }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    )
}

@Composable
fun EditChainEndpointDialog(
    chain: ChainProfile,
    onDismiss: () -> Unit,
    onSave: (endpointUrl: String, protocol: ChainProtocol) -> Unit
) {
    var endpoint by remember(chain.id) { mutableStateOf(chain.endpointUrl) }
    var protocol by remember(chain.id) { mutableStateOf(chain.protocol) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ObsidianSurface,
        title = { Text("Configure ${chain.name} Pool / RPC", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Set a Stratum v1 TCP pool (stratum+tcp://host:port) or eth_getWork / HIMEX Pool v1 endpoint.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                OutlinedTextField(
                    value = endpoint,
                    onValueChange = { endpoint = it.trim(); errorMsg = null },
                    label = { Text("Pool / RPC Endpoint") },
                    placeholder = { Text("stratum+tcp://host:3333 or https://...") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Protocol", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ChainProtocol.entries.forEach { p ->
                        val shortLabel = when (p) {
                            ChainProtocol.HIMEX_POOL_V1 -> "HIMEX API"
                            ChainProtocol.STRATUM_V1_TCP -> "Stratum TCP"
                            ChainProtocol.EVM_GETWORK_RPC -> "EVM getWork"
                        }
                        FilterChip(
                            selected = protocol == p,
                            onClick = { protocol = p },
                            label = { Text(shortLabel) }
                        )
                    }
                }
                if (errorMsg != null) {
                    Text(errorMsg!!, color = AlertCoral, style = MaterialTheme.typography.labelMedium)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val valid = if (protocol == ChainProtocol.STRATUM_V1_TCP) {
                        endpoint.contains(":") && endpoint.length >= 5
                    } else {
                        endpoint.startsWith("http://") || endpoint.startsWith("https://")
                    }
                    if (!valid) {
                        errorMsg = if (protocol == ChainProtocol.STRATUM_V1_TCP) {
                            "Enter host:port or stratum+tcp://host:port"
                        } else {
                            "URL must start with http:// or https://"
                        }
                    } else {
                        onSave(endpoint, protocol)
                    }
                }
            ) {
                Text("Save Endpoint")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun AddCustomChainDialog(
    onDismiss: () -> Unit,
    onAdd: (
        name: String,
        chainId: Long,
        symbol: String,
        endpointUrl: String,
        explorerUrl: String,
        stratumPassword: String,
        protocol: ChainProtocol,
        algorithm: HashAlgorithm,
        accentHex: Long,
        switchImmediately: Boolean
    ) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var chainIdText by remember { mutableStateOf("") }
    var symbol by remember { mutableStateOf("") }
    var endpointUrl by remember { mutableStateOf("") }
    var explorerUrl by remember { mutableStateOf("") }
    var stratumPassword by remember { mutableStateOf("x") }
    var protocol by remember { mutableStateOf(ChainProtocol.STRATUM_V1_TCP) }
    var algorithm by remember { mutableStateOf(HashAlgorithm.DOUBLE_SHA256) }
    var selectedAccent by remember { mutableLongStateOf(0xFF00E5FF) }
    var switchImmediately by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val accents = listOf(0xFF00E5FFL, 0xFF10B981L, 0xFFF59E0BL, 0xFF38BDF8L, 0xFFA855F7L)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ObsidianSurface,
        title = { Text("Add Mineable Pool / Chain", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; errorMsg = null },
                    label = { Text("Chain / Pool Name") },
                    placeholder = { Text("e.g. Custom SHA-256 Pool") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = chainIdText,
                        onValueChange = { chainIdText = it.filter { c -> c.isDigit() }; errorMsg = null },
                        label = { Text("Chain ID") },
                        placeholder = { Text("56") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = symbol,
                        onValueChange = { symbol = it.uppercase().take(10); errorMsg = null },
                        label = { Text("Symbol") },
                        placeholder = { Text("COIN") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = endpointUrl,
                    onValueChange = { endpointUrl = it.trim(); errorMsg = null },
                    label = { Text("Pool / RPC Endpoint") },
                    placeholder = {
                        Text(
                            if (protocol == ChainProtocol.STRATUM_V1_TCP) "stratum+tcp://pool.host:3333" else "https://..."
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (protocol == ChainProtocol.STRATUM_V1_TCP) {
                    OutlinedTextField(
                        value = stratumPassword,
                        onValueChange = { stratumPassword = it.trim() },
                        label = { Text("Stratum Password / Coin Flag") },
                        placeholder = { Text("x or c=BNB") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = explorerUrl,
                    onValueChange = { explorerUrl = it.trim() },
                    label = { Text("Block Explorer URL (Optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Mining Protocol", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ChainProtocol.entries.forEach { p ->
                        val shortLabel = when (p) {
                            ChainProtocol.HIMEX_POOL_V1 -> "HIMEX API"
                            ChainProtocol.STRATUM_V1_TCP -> "Stratum TCP"
                            ChainProtocol.EVM_GETWORK_RPC -> "EVM getWork"
                        }
                        FilterChip(
                            selected = protocol == p,
                            onClick = { protocol = p },
                            label = { Text(shortLabel) }
                        )
                    }
                }

                Text("PoW Hash Algorithm", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HashAlgorithm.entries.forEach { alg ->
                        FilterChip(
                            selected = algorithm == alg,
                            onClick = { algorithm = alg },
                            label = { Text(alg.label) }
                        )
                    }
                }

                Text("Accent Color", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    accents.forEach { hex ->
                        val color = Color(hex)
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(color)
                                .border(
                                    width = if (selectedAccent == hex) 3.dp else 1.dp,
                                    color = if (selectedAccent == hex) TextPrimary else ObsidianBorder,
                                    shape = CircleShape
                                )
                                .clickable { selectedAccent = hex }
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { switchImmediately = !switchImmediately }
                ) {
                    Checkbox(
                        checked = switchImmediately,
                        onCheckedChange = { switchImmediately = it }
                    )
                    Text("Switch active miner to this chain", style = MaterialTheme.typography.bodyMedium)
                }

                if (errorMsg != null) {
                    Text(errorMsg!!, color = AlertCoral, style = MaterialTheme.typography.labelMedium)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cid = chainIdText.toLongOrNull() ?: 0L
                    val validEndpoint = if (protocol == ChainProtocol.STRATUM_V1_TCP) {
                        endpointUrl.contains(":") && endpointUrl.length >= 5
                    } else {
                        endpointUrl.startsWith("http://") || endpointUrl.startsWith("https://")
                    }
                    when {
                        name.isBlank() -> errorMsg = "Enter a chain name."
                        symbol.isBlank() -> errorMsg = "Enter native coin symbol."
                        !validEndpoint -> errorMsg = if (protocol == ChainProtocol.STRATUM_V1_TCP) {
                            "Stratum endpoint must be host:port or stratum+tcp://host:port"
                        } else {
                            "Endpoint must start with http:// or https://"
                        }
                        else -> {
                            onAdd(
                                name,
                                cid,
                                symbol,
                                endpointUrl,
                                explorerUrl,
                                stratumPassword,
                                protocol,
                                algorithm,
                                selectedAccent,
                                switchImmediately
                            )
                        }
                    }
                }
            ) {
                Text("Add Chain")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickChainSwitcherSheet(
    chains: List<ChainProfile>,
    activeChainId: String,
    probeResults: Map<String, ChainProbeResult>,
    onSelectChain: (ChainProfile) -> Unit,
    onAddCustomClick: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = ObsidianSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Switch Mining Network", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Only real PoW-mineable & payout-ready networks are listed",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                }
            }

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
            ) {
                items(chains, key = { it.id }) { chain ->
                    val isSelected = chain.id == activeChainId
                    val accent = Color(chain.accentHex)
                    val probe = probeResults[chain.id]

                    Surface(
                        onClick = {
                            onSelectChain(chain)
                            onDismiss()
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = if (isSelected) ObsidianSurfaceHigh else ObsidianBg.copy(alpha = 0.7f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) accent else ObsidianBorder,
                                shape = RoundedCornerShape(16.dp)
                            )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(accent.copy(alpha = 0.16f))
                                        .border(1.dp, accent.copy(alpha = 0.5f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = chain.symbol.take(4),
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = accent
                                    )
                                }
                                Column {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(chain.name, style = MaterialTheme.typography.titleMedium)
                                        if (chain.isCompulsoryNative) {
                                            Icon(
                                                imageVector = Icons.Default.Lock,
                                                contentDescription = "Compulsory Native Chain",
                                                tint = HimexCyan,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = "${chain.algorithm.label} • ${chain.protocol.label}" +
                                            if (probe != null) " • ${probe.latencyMs}ms" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary
                                    )
                                }
                            }

                            if (isSelected) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(MiningEmerald.copy(alpha = 0.2f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = "Active chain",
                                        tint = MiningEmerald,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = {
                    onDismiss()
                    onAddCustomClick()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Add Custom Stratum / PoW Chain")
            }
        }
    }
}
