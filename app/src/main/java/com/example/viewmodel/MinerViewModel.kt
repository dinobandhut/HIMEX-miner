package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.os.PowerManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.MinerPreferencesRepository
import com.example.data.MinerSettings
import com.example.mining.NetworkMonitor
import com.example.mining.NodeMiningEngine
import com.example.model.BuiltInChains
import com.example.model.ChainProbeResult
import com.example.model.ChainProfile
import com.example.model.ChainProtocol
import com.example.model.FiatCurrency
import com.example.model.HashAlgorithm
import com.example.model.LogLevel
import com.example.model.MinerStats
import com.example.model.MiningTelemetryState
import com.example.model.NodeLogEntry
import com.example.model.WalletAddressKind
import com.example.service.MiningForegroundService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class MinerUiState(
    val settings: MinerSettings = MinerSettings(),
    val activeChain: ChainProfile = BuiltInChains.himexMainnet,
    val activeWalletAddress: String = "",
    val telemetry: MiningTelemetryState = MiningTelemetryState(),
    val stats: MinerStats = MinerStats(),
    val logs: List<NodeLogEntry> = emptyList(),
    val probeResults: Map<String, ChainProbeResult> = emptyMap(),
    val isProbingChains: Boolean = false,
    val needsWalletPrompt: Boolean = false,
    val isIgnoringBatteryOptimizations: Boolean = false,
    val maxCores: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
)

class MinerViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = MinerPreferencesRepository(application.applicationContext)
    private val probeResultsFlow = MutableStateFlow<Map<String, ChainProbeResult>>(emptyMap())
    private val isProbingFlow = MutableStateFlow(false)
    private val needsWalletPromptFlow = MutableStateFlow(false)
    private val batteryExemptFlow = MutableStateFlow(checkBatteryOptimizationExempt())

    val uiState: StateFlow<MinerUiState> = combine(
        repository.settingsFlow,
        NodeMiningEngine.activeChain,
        NodeMiningEngine.telemetry,
        NodeMiningEngine.minerStats,
        NodeMiningEngine.logs
    ) { settings, activeChain, telemetry, stats, logs ->
        val resolvedChain = if (telemetry.isRunning) {
            activeChain
        } else {
            settings.chains.find { it.id == settings.selectedChainId } ?: activeChain
        }
        MinerUiState(
            settings = settings,
            activeChain = resolvedChain,
            activeWalletAddress = settings.walletForChain(resolvedChain),
            telemetry = telemetry,
            stats = stats,
            logs = logs
        )
    }.combine(probeResultsFlow) { state, probes ->
        state.copy(probeResults = probes)
    }.combine(isProbingFlow) { state, probing ->
        state.copy(isProbingChains = probing)
    }.combine(needsWalletPromptFlow) { state, prompt ->
        state.copy(needsWalletPrompt = prompt)
    }.combine(batteryExemptFlow) { state, exempt ->
        state.copy(isIgnoringBatteryOptimizations = exempt)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MinerUiState()
    )

    init {
        NetworkMonitor.register(application.applicationContext)
        NodeMiningEngine.attachNetworkMonitor()

        viewModelScope.launch {
            val initial = repository.settingsFlow.first()
            NodeMiningEngine.seedCachedPrices(initial.cachedCoinPrices)
            NodeMiningEngine.setFiatCurrency(initial.selectedFiatCurrency)

            val chain = initial.chains.find { it.id == initial.selectedChainId } ?: BuiltInChains.himexMainnet
            val wallet = initial.walletForChain(chain)

            // CRITICAL: Never stop already-running background mining when Activity/ViewModel recreates
            if (!NodeMiningEngine.isRunning()) {
                NodeMiningEngine.selectChain(
                    chain = chain,
                    beneficiaryAddress = wallet,
                    resumeIfRunning = false,
                    threads = initial.threadCount,
                    workerName = initial.workerName
                )
                // If mining was previously left active and user reopened the app, auto-resume seamlessly
                if (initial.wasMiningActive && NodeMiningEngine.isWalletValidForChain(wallet, chain)) {
                    NodeMiningEngine.startMining(
                        chain = chain,
                        beneficiaryAddress = wallet,
                        threads = initial.threadCount,
                        workerName = initial.workerName
                    )
                    if (initial.foregroundServiceEnabled) {
                        MiningForegroundService.start(getApplication())
                    }
                }
            } else if (initial.foregroundServiceEnabled) {
                // Ensure foreground notification stays synced if reopened while running
                MiningForegroundService.start(getApplication())
            }

            NodeMiningEngine.refreshPricesAsync(force = true)
            probeAllChains()
        }

        // Persist freshly fetched real CoinGecko prices so they remain available offline
        viewModelScope.launch {
            NodeMiningEngine.coinPrices.collect { fresh ->
                if (fresh.isNotEmpty()) {
                    repository.saveCachedPrices(fresh)
                }
            }
        }
    }

    fun refreshBatteryOptimizationState() {
        batteryExemptFlow.value = checkBatteryOptimizationExempt()
    }

    private fun checkBatteryOptimizationExempt(): Boolean {
        val pm = getApplication<Application>().getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return false
        return pm.isIgnoringBatteryOptimizations(getApplication<Application>().packageName)
    }

    fun toggleMining() {
        val current = uiState.value
        if (current.telemetry.isRunning) {
            viewModelScope.launch { repository.setWasMiningActive(false) }
            NodeMiningEngine.stopMining()
            MiningForegroundService.stop(getApplication())
            return
        }

        val addr = current.activeWalletAddress.trim()
        if (!NodeMiningEngine.isWalletValidForChain(addr, current.activeChain)) {
            needsWalletPromptFlow.value = true
            NodeMiningEngine.appendLog(
                current.activeChain.symbol,
                LogLevel.WARN,
                "Cannot start node: configure a ${current.activeChain.walletKind.hint} for ${current.activeChain.symbol}."
            )
            return
        }

        viewModelScope.launch { repository.setWasMiningActive(true) }
        NodeMiningEngine.setFiatCurrency(current.settings.selectedFiatCurrency)
        NodeMiningEngine.startMining(
            chain = current.activeChain,
            beneficiaryAddress = addr,
            threads = current.settings.threadCount,
            workerName = current.settings.workerName
        )
        if (current.settings.foregroundServiceEnabled) {
            MiningForegroundService.start(getApplication())
        }
    }

    fun setFiatCurrency(currency: FiatCurrency) {
        NodeMiningEngine.setFiatCurrency(currency)
        viewModelScope.launch {
            repository.setFiatCurrency(currency)
        }
    }

    fun refreshPrices() {
        NodeMiningEngine.refreshPricesAsync(force = true)
    }

    fun dismissWalletPrompt() {
        needsWalletPromptFlow.value = false
    }

    fun saveBeneficiaryAddress(address: String): Boolean {
        val trimmed = address.trim()
        val chain = uiState.value.activeChain
        if (!NodeMiningEngine.isWalletValidForChain(trimmed, chain)) {
            return false
        }
        viewModelScope.launch {
            repository.setWalletForChain(chain, trimmed)
            needsWalletPromptFlow.value = false
            NodeMiningEngine.appendLog(
                chain.symbol,
                LogLevel.INFO,
                "${chain.symbol} payout wallet saved: ${trimmed.take(10)}...${trimmed.takeLast(6)}"
            )
            NodeMiningEngine.refreshStatsAsync(chain, trimmed)
        }
        return true
    }

    fun setWorkerName(worker: String) {
        viewModelScope.launch {
            repository.setWorkerName(worker)
        }
    }

    fun selectChain(chain: ChainProfile) {
        viewModelScope.launch {
            repository.setSelectedChainId(chain.id)
            val latestSettings = repository.settingsFlow.first()
            val wallet = latestSettings.walletForChain(chain)
            NodeMiningEngine.selectChain(
                chain = chain,
                beneficiaryAddress = wallet,
                resumeIfRunning = true,
                threads = latestSettings.threadCount,
                workerName = latestSettings.workerName
            )
            if (NodeMiningEngine.isRunning() && latestSettings.foregroundServiceEnabled) {
                MiningForegroundService.start(getApplication())
            }
        }
    }

    fun updateChainEndpoint(chainId: String, endpointUrl: String, protocol: ChainProtocol) {
        viewModelScope.launch {
            repository.updateChainEndpoint(chainId, endpointUrl, protocol)
            val updatedSettings = repository.settingsFlow.first()
            val updatedChain = updatedSettings.chains.find { it.id == chainId } ?: return@launch
            val wallet = updatedSettings.walletForChain(updatedChain)
            if (uiState.value.activeChain.id == chainId) {
                NodeMiningEngine.selectChain(
                    chain = updatedChain,
                    beneficiaryAddress = wallet,
                    resumeIfRunning = uiState.value.telemetry.isRunning,
                    threads = updatedSettings.threadCount,
                    workerName = updatedSettings.workerName
                )
            }
            probeSingleChain(updatedChain)
        }
    }

    fun setThreadCount(threads: Int) {
        viewModelScope.launch {
            val clamped = threads.coerceIn(1, uiState.value.maxCores)
            repository.setThreadCount(clamped)
            val current = uiState.value
            if (current.telemetry.isRunning && NodeMiningEngine.isWalletValidForChain(current.activeWalletAddress, current.activeChain)) {
                NodeMiningEngine.stopMining(logStop = false)
                NodeMiningEngine.startMining(
                    chain = current.activeChain,
                    beneficiaryAddress = current.activeWalletAddress,
                    threads = clamped,
                    workerName = current.settings.workerName
                )
            }
        }
    }

    fun setForegroundServiceEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setForegroundServiceEnabled(enabled)
            if (!enabled) {
                MiningForegroundService.stop(getApplication())
            } else if (uiState.value.telemetry.isRunning) {
                MiningForegroundService.start(getApplication())
            }
        }
    }

    fun refreshStats() {
        val current = uiState.value
        NodeMiningEngine.refreshStatsAsync(current.activeChain, current.activeWalletAddress)
        NodeMiningEngine.refreshPricesAsync(force = true)
    }

    fun addCustomChain(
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
    ) {
        viewModelScope.launch {
            val walletKind = if (protocol == ChainProtocol.HIMEX_POOL_V1 || protocol == ChainProtocol.EVM_GETWORK_RPC) {
                WalletAddressKind.EVM_0X
            } else {
                WalletAddressKind.COIN_SPECIFIC
            }
            val profile = ChainProfile(
                id = "custom-${chainId}-${UUID.randomUUID().toString().take(6)}",
                name = name.trim(),
                chainId = chainId,
                symbol = symbol.trim().uppercase(),
                endpointUrl = endpointUrl.trim(),
                explorerUrl = explorerUrl.trim(),
                stratumPassword = stratumPassword.trim().ifBlank { "x" },
                walletKind = walletKind,
                protocol = protocol,
                algorithm = algorithm,
                isCompulsoryNative = false,
                accentHex = accentHex
            )
            repository.addCustomChain(profile)
            if (switchImmediately) {
                selectChain(profile)
            }
            probeSingleChain(profile)
        }
    }

    fun removeCustomChain(chainId: String) {
        viewModelScope.launch {
            if (uiState.value.activeChain.id == chainId) {
                selectChain(BuiltInChains.himexMainnet)
            }
            repository.removeCustomChain(chainId)
        }
    }

    fun probeAllChains() {
        viewModelScope.launch {
            isProbingFlow.value = true
            val chains = repository.settingsFlow.first().chains
            chains.forEach { chain ->
                launch {
                    val result = NodeMiningEngine.probeChain(chain)
                    probeResultsFlow.update { it + (chain.id to result) }
                }
            }
            isProbingFlow.value = false
        }
    }

    fun probeSingleChain(chain: ChainProfile) {
        viewModelScope.launch {
            val result = NodeMiningEngine.probeChain(chain)
            probeResultsFlow.update { it + (chain.id to result) }
        }
    }

    fun clearLogs() {
        NodeMiningEngine.clearLogs()
    }
}
