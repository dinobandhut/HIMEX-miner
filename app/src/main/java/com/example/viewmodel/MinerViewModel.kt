package com.example.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.MinerPreferencesRepository
import com.example.data.MinerSettings
import com.example.mining.NodeMiningEngine
import com.example.model.BuiltInChains
import com.example.model.ChainProbeResult
import com.example.model.ChainProfile
import com.example.model.ChainProtocol
import com.example.model.ClaimMode
import com.example.model.HashAlgorithm
import com.example.model.LogLevel
import com.example.model.MinerStats
import com.example.model.MiningTelemetryState
import com.example.model.NodeLogEntry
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
    val telemetry: MiningTelemetryState = MiningTelemetryState(),
    val stats: MinerStats = MinerStats(),
    val logs: List<NodeLogEntry> = emptyList(),
    val probeResults: Map<String, ChainProbeResult> = emptyMap(),
    val isProbingChains: Boolean = false,
    val isClaiming: Boolean = false,
    val claimResultMessage: String? = null,
    val claimResultSuccess: Boolean = false,
    val needsWalletPrompt: Boolean = false,
    val maxCores: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
)

class MinerViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = MinerPreferencesRepository(application.applicationContext)
    private val probeResultsFlow = MutableStateFlow<Map<String, ChainProbeResult>>(emptyMap())
    private val isProbingFlow = MutableStateFlow(false)
    private val isClaimingFlow = MutableStateFlow(false)
    private val claimFeedbackFlow = MutableStateFlow<Pair<String?, Boolean>>(null to false)
    private val needsWalletPromptFlow = MutableStateFlow(false)

    val uiState: StateFlow<MinerUiState> = combine(
        repository.settingsFlow,
        NodeMiningEngine.activeChain,
        NodeMiningEngine.telemetry,
        NodeMiningEngine.minerStats,
        NodeMiningEngine.logs
    ) { settings, activeChain, telemetry, stats, logs ->
        val resolvedChain = settings.chains.find { it.id == settings.selectedChainId }
            ?: activeChain
        MinerUiState(
            settings = settings,
            activeChain = resolvedChain,
            telemetry = telemetry,
            stats = stats,
            logs = logs
        )
    }.combine(probeResultsFlow) { state, probes ->
        state.copy(probeResults = probes)
    }.combine(isProbingFlow) { state, probing ->
        state.copy(isProbingChains = probing)
    }.combine(isClaimingFlow) { state, claiming ->
        state.copy(isClaiming = claiming)
    }.combine(claimFeedbackFlow) { state, (msg, ok) ->
        state.copy(claimResultMessage = msg, claimResultSuccess = ok)
    }.combine(needsWalletPromptFlow) { state, prompt ->
        state.copy(needsWalletPrompt = prompt)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MinerUiState()
    )

    init {
        viewModelScope.launch {
            val initial = repository.settingsFlow.first()
            val chain = initial.chains.find { it.id == initial.selectedChainId } ?: BuiltInChains.himexMainnet
            NodeMiningEngine.selectChain(
                chain = chain,
                beneficiaryAddress = initial.beneficiaryAddress,
                resumeIfRunning = false,
                threads = initial.threadCount,
                claimMode = initial.claimMode,
                workerName = initial.workerName,
                autoClaimThresholdHmx = initial.autoClaimThresholdHmx
            )
            probeAllChains()
        }
    }

    fun toggleMining() {
        val current = uiState.value
        if (current.telemetry.isRunning) {
            NodeMiningEngine.stopMining()
            MiningForegroundService.stop(getApplication())
            return
        }

        val addr = current.settings.beneficiaryAddress.trim()
        if (!NodeMiningEngine.isWalletValidForChain(addr, current.activeChain)) {
            needsWalletPromptFlow.value = true
            NodeMiningEngine.appendLog(
                current.activeChain.symbol,
                LogLevel.WARN,
                "Cannot start node: please configure a valid ${current.activeChain.symbol} payout wallet address."
            )
            return
        }

        NodeMiningEngine.startMining(
            chain = current.activeChain,
            beneficiaryAddress = addr,
            threads = current.settings.threadCount,
            claimMode = current.settings.claimMode,
            workerName = current.settings.workerName,
            autoClaimThresholdHmx = current.settings.autoClaimThresholdHmx
        )
        if (current.settings.foregroundServiceEnabled) {
            MiningForegroundService.start(getApplication())
        }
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
            repository.setBeneficiaryAddress(trimmed)
            needsWalletPromptFlow.value = false
            NodeMiningEngine.appendLog(
                chain.symbol,
                LogLevel.INFO,
                "Payout wallet updated: ${trimmed.take(10)}...${trimmed.takeLast(6)}"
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

    fun setAutoClaimThresholdHmx(threshold: String) {
        viewModelScope.launch {
            repository.setAutoClaimThresholdHmx(threshold)
            val current = uiState.value
            val label = if (threshold.isBlank()) "Off" else "$threshold HMX"
            NodeMiningEngine.appendLog(current.activeChain.symbol, LogLevel.INFO, "Auto-claim threshold set to: $label")
            if (current.telemetry.isRunning && NodeMiningEngine.isWalletValidForChain(current.settings.beneficiaryAddress, current.activeChain)) {
                NodeMiningEngine.stopMining(logStop = false)
                NodeMiningEngine.startMining(
                    chain = current.activeChain,
                    beneficiaryAddress = current.settings.beneficiaryAddress,
                    threads = current.settings.threadCount,
                    claimMode = current.settings.claimMode,
                    workerName = current.settings.workerName,
                    autoClaimThresholdHmx = threshold
                )
            }
        }
    }

    fun selectChain(chain: ChainProfile) {
        viewModelScope.launch {
            repository.setSelectedChainId(chain.id)
            val current = uiState.value
            NodeMiningEngine.selectChain(
                chain = chain,
                beneficiaryAddress = current.settings.beneficiaryAddress,
                resumeIfRunning = true,
                threads = current.settings.threadCount,
                claimMode = current.settings.claimMode,
                workerName = current.settings.workerName,
                autoClaimThresholdHmx = current.settings.autoClaimThresholdHmx
            )
        }
    }

    fun updateChainEndpoint(chainId: String, endpointUrl: String, protocol: ChainProtocol) {
        viewModelScope.launch {
            repository.updateChainEndpoint(chainId, endpointUrl, protocol)
            val updatedSettings = repository.settingsFlow.first()
            val updatedChain = updatedSettings.chains.find { it.id == chainId } ?: return@launch
            if (uiState.value.activeChain.id == chainId) {
                NodeMiningEngine.selectChain(
                    chain = updatedChain,
                    beneficiaryAddress = updatedSettings.beneficiaryAddress,
                    resumeIfRunning = uiState.value.telemetry.isRunning,
                    threads = updatedSettings.threadCount,
                    claimMode = updatedSettings.claimMode,
                    workerName = updatedSettings.workerName,
                    autoClaimThresholdHmx = updatedSettings.autoClaimThresholdHmx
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
            if (current.telemetry.isRunning && NodeMiningEngine.isWalletValidForChain(current.settings.beneficiaryAddress, current.activeChain)) {
                NodeMiningEngine.stopMining(logStop = false)
                NodeMiningEngine.startMining(
                    chain = current.activeChain,
                    beneficiaryAddress = current.settings.beneficiaryAddress,
                    threads = clamped,
                    claimMode = current.settings.claimMode,
                    workerName = current.settings.workerName,
                    autoClaimThresholdHmx = current.settings.autoClaimThresholdHmx
                )
            }
        }
    }

    fun setClaimMode(mode: ClaimMode) {
        viewModelScope.launch {
            repository.setClaimMode(mode)
            val current = uiState.value
            NodeMiningEngine.appendLog(
                current.activeChain.symbol,
                LogLevel.INFO,
                "Claim mode switched to ${mode.displayLabel} (${mode.wireValue})"
            )
            if (current.telemetry.isRunning && NodeMiningEngine.isWalletValidForChain(current.settings.beneficiaryAddress, current.activeChain)) {
                NodeMiningEngine.stopMining(logStop = false)
                NodeMiningEngine.startMining(
                    chain = current.activeChain,
                    beneficiaryAddress = current.settings.beneficiaryAddress,
                    threads = current.settings.threadCount,
                    claimMode = mode,
                    workerName = current.settings.workerName,
                    autoClaimThresholdHmx = current.settings.autoClaimThresholdHmx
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
        NodeMiningEngine.refreshStatsAsync(current.activeChain, current.settings.beneficiaryAddress)
    }

    fun claimRewards(amountHmx: String?) {
        val current = uiState.value
        if (isClaimingFlow.value) return
        viewModelScope.launch {
            isClaimingFlow.value = true
            claimFeedbackFlow.value = null to false
            val res = NodeMiningEngine.claimPendingRewards(
                chain = current.activeChain,
                beneficiaryAddress = current.settings.beneficiaryAddress,
                amountHmx = amountHmx
            )
            res.onSuccess { msg ->
                claimFeedbackFlow.value = "Claim submitted: $msg" to true
            }.onFailure { err ->
                claimFeedbackFlow.value = (err.message ?: "Claim failed") to false
            }
            isClaimingFlow.value = false
        }
    }

    fun clearClaimFeedback() {
        claimFeedbackFlow.value = null to false
    }

    fun addCustomChain(
        name: String,
        chainId: Long,
        symbol: String,
        endpointUrl: String,
        explorerUrl: String,
        protocol: ChainProtocol,
        algorithm: HashAlgorithm,
        accentHex: Long,
        switchImmediately: Boolean
    ) {
        viewModelScope.launch {
            val profile = ChainProfile(
                id = "custom-${chainId}-${UUID.randomUUID().toString().take(6)}",
                name = name.trim(),
                chainId = chainId,
                symbol = symbol.trim().uppercase(),
                endpointUrl = endpointUrl.trim(),
                explorerUrl = explorerUrl.trim(),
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
