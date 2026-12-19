package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.ChainProfile
import com.example.ui.components.AddCustomChainDialog
import com.example.ui.components.EditChainEndpointDialog
import com.example.ui.components.PoolPayoutDialog
import com.example.ui.components.QuickChainSwitcherSheet
import com.example.ui.components.WalletSetupDialog
import com.example.ui.screens.MultiChainScreen
import com.example.ui.screens.NodeConsoleScreen
import com.example.ui.screens.TerminalSetupScreen
import com.example.ui.theme.HimexCyan
import com.example.ui.theme.HimexCyanContainer
import com.example.ui.theme.HimexMinerTheme
import com.example.ui.theme.MiningEmerald
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.viewmodel.MinerViewModel

private enum class MinerTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    CONSOLE("console", "Node", Icons.Filled.Speed, Icons.Outlined.Speed),
    CHAINS("chains", "Chains", Icons.Filled.Hub, Icons.Outlined.Hub),
    TERMINAL("terminal", "Setup & Logs", Icons.Filled.Terminal, Icons.Outlined.Terminal)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HimexMinerTheme {
                HimexMinerApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HimexMinerApp(viewModel: MinerViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var currentTab by rememberSaveable { mutableStateOf(MinerTab.CONSOLE) }
    var showChainSwitcher by rememberSaveable { mutableStateOf(false) }
    var showWalletDialog by rememberSaveable { mutableStateOf(false) }
    var showPoolPayoutDialog by rememberSaveable { mutableStateOf(false) }
    var showAddChainDialog by rememberSaveable { mutableStateOf(false) }
    var chainToEditEndpoint by remember { mutableStateOf<ChainProfile?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshBatteryOptimizationState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(state.needsWalletPrompt) {
        if (state.needsWalletPrompt) {
            showWalletDialog = true
            viewModel.dismissWalletPrompt()
        }
    }

    BackHandler(enabled = currentTab != MinerTab.CONSOLE) {
        currentTab = MinerTab.CONSOLE
    }

    val accent = Color(state.activeChain.accentHex)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = ObsidianBg,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = ObsidianSurface,
                        titleContentColor = TextPrimary
                    ),
                    modifier = Modifier.statusBarsPadding(),
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(if (state.telemetry.isRunning) MiningEmerald else HimexCyan)
                            )
                            Text(
                                text = "HIMEX NODE",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    },
                    actions = {
                        Surface(
                            onClick = { showChainSwitcher = true },
                            shape = RoundedCornerShape(50),
                            color = ObsidianSurfaceHigh,
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(50))
                                .testTag("topbar_chain_switcher")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = if (state.activeChain.chainId > 0L) {
                                        "${state.activeChain.symbol} • ${state.activeChain.chainId}"
                                    } else {
                                        state.activeChain.symbol
                                    },
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = accent
                                )
                                Icon(
                                    Icons.Default.KeyboardArrowDown,
                                    contentDescription = "Switch active blockchain",
                                    tint = accent,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                )
            },
            bottomBar = {
                if (!useNavigationRail) {
                    NavigationBar(
                        containerColor = ObsidianSurface,
                        modifier = Modifier
                            .navigationBarsPadding()
                            .border(1.dp, ObsidianBorder.copy(alpha = 0.6f))
                    ) {
                        MinerTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label, style = MaterialTheme.typography.labelMedium) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = HimexCyan,
                                    selectedTextColor = HimexCyan,
                                    indicatorColor = HimexCyanContainer,
                                    unselectedIconColor = TextMuted,
                                    unselectedTextColor = TextMuted
                                ),
                                modifier = Modifier.testTag("nav_${tab.route}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavigationRail) {
                    NavigationRail(
                        containerColor = ObsidianSurface,
                        modifier = Modifier.navigationBarsPadding()
                    ) {
                        MinerTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = HimexCyan,
                                    selectedTextColor = HimexCyan,
                                    indicatorColor = HimexCyanContainer,
                                    unselectedIconColor = TextMuted,
                                    unselectedTextColor = TextMuted
                                ),
                                modifier = Modifier.testTag("rail_${tab.route}")
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (currentTab) {
                        MinerTab.CONSOLE -> NodeConsoleScreen(
                            state = state,
                            onToggleMining = { viewModel.toggleMining() },
                            onOpenChainSwitcher = { showChainSwitcher = true },
                            onOpenWalletDialog = { showWalletDialog = true },
                            onOpenPoolPayoutDialog = { showPoolPayoutDialog = true },
                            onRefreshStats = { viewModel.refreshStats() },
                            onThreadCountChange = { viewModel.setThreadCount(it) },
                            onFiatCurrencyChange = { viewModel.setFiatCurrency(it) }
                        )

                        MinerTab.CHAINS -> MultiChainScreen(
                            state = state,
                            onSelectChain = { chain ->
                                viewModel.selectChain(chain)
                                currentTab = MinerTab.CONSOLE
                            },
                            onProbeAll = { viewModel.probeAllChains() },
                            onProbeSingle = { viewModel.probeSingleChain(it) },
                            onEditChainEndpoint = { chain -> chainToEditEndpoint = chain },
                            onDeleteChain = { viewModel.removeCustomChain(it) },
                            onOpenAddChain = { showAddChainDialog = true }
                        )

                        MinerTab.TERMINAL -> TerminalSetupScreen(
                            state = state,
                            onSaveWallet = { viewModel.saveBeneficiaryAddress(it) },
                            onSaveWorkerName = { viewModel.setWorkerName(it) },
                            onToggleForegroundService = { viewModel.setForegroundServiceEnabled(it) },
                            onFiatCurrencyChange = { viewModel.setFiatCurrency(it) },
                            onClearLogs = { viewModel.clearLogs() }
                        )
                    }
                }
            }
        }
    }

    if (showChainSwitcher) {
        QuickChainSwitcherSheet(
            chains = state.settings.chains,
            activeChainId = state.activeChain.id,
            probeResults = state.probeResults,
            onSelectChain = { viewModel.selectChain(it) },
            onAddCustomClick = { showAddChainDialog = true },
            onDismiss = { showChainSwitcher = false }
        )
    }

    if (showWalletDialog) {
        WalletSetupDialog(
            initialAddress = state.activeWalletAddress,
            activeChain = state.activeChain,
            onDismiss = { showWalletDialog = false },
            onSave = { addr ->
                val ok = viewModel.saveBeneficiaryAddress(addr)
                if (ok) showWalletDialog = false
                ok
            }
        )
    }

    if (showPoolPayoutDialog) {
        PoolPayoutDialog(
            chain = state.activeChain,
            walletAddress = state.activeWalletAddress,
            stats = state.stats,
            liveCoinPerSec = state.telemetry.liveCoinPerSec,
            estCoinPerSec = state.telemetry.estCoinPerSec,
            sessionEarnedCoin = state.telemetry.sessionEarnedCoin,
            fiatCurrency = state.settings.selectedFiatCurrency,
            spotPriceInFiat = state.telemetry.coinPriceInSelectedFiat,
            liveFiatPerSec = state.telemetry.liveFiatPerSec,
            estFiatPerSec = state.telemetry.estFiatPerSec,
            sessionEarnedFiat = state.telemetry.sessionEarnedFiat,
            onRefresh = { viewModel.refreshStats() },
            onDismiss = { showPoolPayoutDialog = false }
        )
    }

    chainToEditEndpoint?.let { targetChain ->
        EditChainEndpointDialog(
            chain = targetChain,
            onDismiss = { chainToEditEndpoint = null },
            onSave = { url, protocol ->
                viewModel.updateChainEndpoint(targetChain.id, url, protocol)
                chainToEditEndpoint = null
            }
        )
    }

    if (showAddChainDialog) {
        AddCustomChainDialog(
            onDismiss = { showAddChainDialog = false },
            onAdd = { name, chainId, symbol, endpointUrl, explorerUrl, stratumPassword, protocol, algo, accentHex, switchNow ->
                viewModel.addCustomChain(
                    name = name,
                    chainId = chainId,
                    symbol = symbol,
                    endpointUrl = endpointUrl,
                    explorerUrl = explorerUrl,
                    stratumPassword = stratumPassword,
                    protocol = protocol,
                    algorithm = algo,
                    accentHex = accentHex,
                    switchImmediately = switchNow
                )
                showAddChainDialog = false
            }
        )
    }
}
