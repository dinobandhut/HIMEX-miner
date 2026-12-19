package com.example.mining

import com.example.crypto.Keccak256
import com.example.model.BuiltInChains
import com.example.model.ChainProbeResult
import com.example.model.ChainProfile
import com.example.model.ChainProtocol
import com.example.model.CoinFiatPrice
import com.example.model.FiatCurrency
import com.example.model.HashAlgorithm
import com.example.model.HashrateSample
import com.example.model.LogLevel
import com.example.model.MinerStats
import com.example.model.MiningStatus
import com.example.model.MiningTelemetryState
import com.example.model.NodeLogEntry
import com.example.model.WalletAddressKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * Real multi-chain mobile PoW node mining engine.
 * Supports only real mineable & payout-ready networks:
 * 1. HIMEX Smart Chain (810161) via HIMEX Pool API v1 (/mining/config, 84-byte Keccak-256 PoW, /mining/submit, /mining/claim)
 * 2. Stratum v1 TCP Mining Pools (Double SHA-256 / Keccak-256) with live pool stats & payouts
 * 3. Custom EVM JSON-RPC eth_getWork / eth_submitWork nodes
 */
object NodeMiningEngine {

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val jsonMediaType = "application/json".toMediaType()
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private data class CachedHimexWork(
        val baseUrl: String,
        val challengeHex: String,
        val target: BigInteger,
        val epoch: String,
        val reward: String,
        val minerContract: String,
        val fetchedAtMs: Long
    )

    private data class PendingHimexSubmission(
        val baseUrl: String,
        val beneficiary: String,
        val nonce: String,
        val poolAddress: String,
        val rewardHint: Double
    )

    private val _activeChain = MutableStateFlow(BuiltInChains.himexMainnet)
    val activeChain: StateFlow<ChainProfile> = _activeChain.asStateFlow()

    private val _telemetry = MutableStateFlow(MiningTelemetryState())
    val telemetry: StateFlow<MiningTelemetryState> = _telemetry.asStateFlow()

    private val _minerStats = MutableStateFlow(MinerStats())
    val minerStats: StateFlow<MinerStats> = _minerStats.asStateFlow()

    private val _logs = MutableStateFlow<List<NodeLogEntry>>(emptyList())
    val logs: StateFlow<List<NodeLogEntry>> = _logs.asStateFlow()

    private val _selectedFiat = MutableStateFlow(FiatCurrency.BDT)
    val selectedFiat: StateFlow<FiatCurrency> = _selectedFiat.asStateFlow()

    private val _coinPrices = MutableStateFlow<Map<String, CoinFiatPrice>>(emptyMap())
    val coinPrices: StateFlow<Map<String, CoinFiatPrice>> = _coinPrices.asStateFlow()

    @Volatile
    private var running = false
    @Volatile
    private var isNetworkObserverStarted = false
    private var miningJob: Job? = null
    private var telemetryJob: Job? = null
    private var networkObserverJob: Job? = null
    private var priceFetchJob: Job? = null
    private val logSeq = AtomicLong(0L)
    private val sessionTotalHashes = AtomicLong(0L)
    private var threadCounters: Array<AtomicLong> = emptyArray()
    private var sessionStartMs: Long = 0L
    private var lastLoggedHimexEpoch: String? = null
    @Volatile
    private var activeBeneficiary: String = ""
    @Volatile
    private var himexCurrentReward: Double = 0.0
    @Volatile
    private var himexCurrentTarget: BigInteger? = null
    @Volatile
    private var lastHimexWork: CachedHimexWork? = null
    private val pendingHimexSubmissions = ConcurrentLinkedQueue<PendingHimexSubmission>()
    @Volatile
    private var sessionBaselineTotal: Double? = null
    @Volatile
    private var sessionBalanceDeltaEarned: Double = 0.0
    @Volatile
    private var sessionDirectRewardEarned: Double = 0.0
    @Volatile
    private var lastPriceFetchMs: Long = 0L
    @Volatile
    private var offlineSinceMs: Long = 0L
    @Volatile
    private var reconnectAttempt: Int = 0
    @Volatile
    private var lastOnlineState: Boolean = true
    private val twoPow256 = BigDecimal(BigInteger.ONE.shiftLeft(256))

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun isRunning(): Boolean = running

    fun attachNetworkMonitor() {
        if (isNetworkObserverStarted) return
        isNetworkObserverStarted = true
        lastOnlineState = NetworkMonitor.checkOnlineNow()
        _telemetry.update { it.copy(isNetworkOnline = lastOnlineState) }

        networkObserverJob?.cancel()
        networkObserverJob = engineScope.launch {
            NetworkMonitor.isOnline.collect { online ->
                val changed = online != lastOnlineState
                lastOnlineState = online
                _telemetry.update { it.copy(isNetworkOnline = online) }

                if (!online) {
                    if (offlineSinceMs == 0L) offlineSinceMs = System.currentTimeMillis()
                    if (running && changed) {
                        _telemetry.update {
                            it.copy(
                                status = MiningStatus.RECONNECTING,
                                lastErrorMessage = "Internet disconnected — auto-resume armed (progress saved)"
                            )
                        }
                        appendLog(
                            _activeChain.value.symbol,
                            LogLevel.WARN,
                            "Internet disconnected. Node stays alive and will auto-resume from checkpoint once online."
                        )
                    }
                } else {
                    offlineSinceMs = 0L
                    if (changed) {
                        if (running) {
                            appendLog(
                                _activeChain.value.symbol,
                                LogLevel.SUCCESS,
                                "Internet restored! Resuming ${_activeChain.value.symbol} mining from checkpoint..."
                            )
                            flushPendingHimexSubmissionsAsync()
                            val chain = _activeChain.value
                            if (isWalletValidForChain(activeBeneficiary, chain)) {
                                refreshStatsAsync(chain, activeBeneficiary)
                            }
                        }
                        refreshPricesAsync(force = true)
                    }
                }
            }
        }
    }

    fun seedCachedPrices(prices: Map<String, CoinFiatPrice>) {
        if (prices.isEmpty()) return
        val merged = prices + _coinPrices.value // prefer fresher in-memory prices
        _coinPrices.value = merged
        recomputeFiatTelemetry()
    }

    fun setFiatCurrency(currency: FiatCurrency) {
        if (_selectedFiat.value == currency) return
        _selectedFiat.value = currency
        recomputeFiatTelemetry()
    }

    fun refreshPricesAsync(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastPriceFetchMs < 30_000L && _coinPrices.value.isNotEmpty()) return
        if (priceFetchJob?.isActive == true) return
        if (!NetworkMonitor.checkOnlineNow()) return

        priceFetchJob = engineScope.launch {
            try {
                val fresh = withContext(Dispatchers.IO) { CryptoPriceService.fetchPrices() }
                if (fresh.isNotEmpty()) {
                    lastPriceFetchMs = System.currentTimeMillis()
                    val merged = _coinPrices.value + fresh
                    _coinPrices.value = merged
                    _telemetry.update {
                        it.copy(
                            coinPricesMap = merged,
                            priceLastUpdatedMs = lastPriceFetchMs
                        )
                    }
                    recomputeFiatTelemetry()
                }
            } catch (_: Exception) {
                // Keep last verified real cached prices quietly on transient price API errors
            }
        }
    }

    private fun recomputeFiatTelemetry() {
        val active = _activeChain.value
        val currency = _selectedFiat.value
        val prices = _coinPrices.value
        val spot = prices[active.symbol.uppercase(Locale.US)]?.rateFor(currency)
        _telemetry.update { prev ->
            val liveFiat = if (spot != null) prev.liveCoinPerSec * spot else null
            val estFiat = if (spot != null && prev.estCoinPerSec != null) prev.estCoinPerSec * spot else null
            val earnedFiat = if (spot != null) prev.sessionEarnedCoin * spot else null
            prev.copy(
                coinPriceInSelectedFiat = spot,
                liveFiatPerSec = liveFiat,
                estFiatPerSec = estFiat,
                sessionEarnedFiat = earnedFiat,
                coinPricesMap = prices
            )
        }
    }

    private fun flushPendingHimexSubmissionsAsync() {
        if (pendingHimexSubmissions.isEmpty() || !NetworkMonitor.checkOnlineNow()) return
        engineScope.launch {
            val active = _activeChain.value
            while (pendingHimexSubmissions.isNotEmpty() && NetworkMonitor.checkOnlineNow()) {
                val item = pendingHimexSubmissions.poll() ?: break
                _telemetry.update { it.copy(pendingOfflineSubmissions = pendingHimexSubmissions.size) }
                try {
                    val res = withContext(Dispatchers.IO) {
                        submitHimexSolution(
                            baseUrl = item.baseUrl,
                            beneficiary = item.beneficiary,
                            nonce = item.nonce,
                            poolAddress = item.poolAddress,
                            mode = "auto"
                        )
                    }
                    if (res.has("txHash") || res.optBoolean("success", false)) {
                        val paid = res.optString("rewardHmx", item.rewardHint.toString())
                            .toDoubleOrNull() ?: item.rewardHint
                        if (paid > 0.0) sessionDirectRewardEarned += paid
                        _telemetry.update { it.copy(sharesAccepted = it.sharesAccepted + 1) }
                        appendLog(
                            active.symbol,
                            LogLevel.SUCCESS,
                            "Queued offline PoW accepted (+$paid ${active.symbol})! Tx: ${res.optString("txHash", "Submitted")}"
                        )
                    } else {
                        _telemetry.update { it.copy(sharesRejected = it.sharesRejected + 1) }
                        appendLog(
                            active.symbol,
                            LogLevel.WARN,
                            "Queued offline PoW response: ${res.optString("error", res.optString("message", "Rejected"))}"
                        )
                    }
                } catch (_: IOException) {
                    // Put back at queue head/tail if network blinked again
                    pendingHimexSubmissions.offer(item)
                    _telemetry.update { it.copy(pendingOfflineSubmissions = pendingHimexSubmissions.size) }
                    break
                } catch (_: Exception) {
                    _telemetry.update { it.copy(sharesRejected = it.sharesRejected + 1) }
                }
            }
        }
    }

    fun selectChain(
        chain: ChainProfile,
        beneficiaryAddress: String,
        resumeIfRunning: Boolean = true,
        threads: Int = 2,
        workerName: String = "himex_mobile"
    ) {
        val wasRunning = running
        if (wasRunning && chain.id == _activeChain.value.id && chain.endpointUrl == _activeChain.value.endpointUrl) {
            // Never disrupt an already-running node on the exact same chain/endpoint
            activeBeneficiary = beneficiaryAddress.trim()
            return
        }
        if (wasRunning) {
            stopMining(logStop = false)
        }
        _activeChain.value = chain
        activeBeneficiary = beneficiaryAddress.trim()
        _minerStats.value = MinerStats()
        lastLoggedHimexEpoch = null
        himexCurrentReward = 0.0
        himexCurrentTarget = null
        lastHimexWork = null
        pendingHimexSubmissions.clear()
        sessionBaselineTotal = null
        sessionBalanceDeltaEarned = 0.0
        sessionDirectRewardEarned = 0.0
        reconnectAttempt = 0
        val spot = _coinPrices.value[chain.symbol.uppercase(Locale.US)]?.rateFor(_selectedFiat.value)
        _telemetry.update {
            val savedRate = it.chainCoinPerSecMap[chain.id] ?: 0.0
            val savedEarned = it.chainEarnedMap[chain.id] ?: 0.0
            it.copy(
                activeEpochOrBlock = "--",
                currentBlockReward = "--",
                targetDifficultyHex = "--",
                minerContract = "--",
                relayerEnabled = false,
                reconnectAttempt = 0,
                pendingOfflineSubmissions = 0,
                cachedWorkActive = false,
                hashrateHistory = emptyList(),
                currentHashrateHs = 0.0,
                averageHashrateHs = 0.0,
                liveCoinPerSec = savedRate,
                estCoinPerSec = null,
                sessionEarnedCoin = savedEarned,
                coinPriceInSelectedFiat = spot,
                liveFiatPerSec = spot?.let { p -> savedRate * p },
                estFiatPerSec = null,
                sessionEarnedFiat = spot?.let { p -> savedEarned * p },
                lastErrorMessage = null
            )
        }
        appendLog(
            chain.symbol,
            LogLevel.INFO,
            "Switched active node chain to ${chain.name} (${chain.protocol.label})"
        )
        refreshPricesAsync(force = false)
        if (isWalletValidForChain(beneficiaryAddress, chain)) {
            refreshStatsAsync(chain, beneficiaryAddress)
        }
        if (wasRunning && resumeIfRunning && isWalletValidForChain(beneficiaryAddress, chain)) {
            startMining(chain, beneficiaryAddress, threads, workerName)
        }
    }

    fun isWalletValidForChain(address: String, chain: ChainProfile): Boolean {
        val trimmed = address.trim()
        return when (chain.walletKind) {
            WalletAddressKind.EVM_0X -> Keccak256.isValidEvmAddress(trimmed)
            WalletAddressKind.BTC_BECH32_OR_BASE58 -> Keccak256.isValidBitcoinAddress(trimmed)
            WalletAddressKind.MONERO_XMR -> Keccak256.isValidMoneroAddress(trimmed)
            WalletAddressKind.COIN_SPECIFIC -> Keccak256.isValidWalletAddress(trimmed, allowAnyNonBlank = true)
        }
    }

    fun startMining(
        chain: ChainProfile,
        beneficiaryAddress: String,
        threads: Int,
        workerName: String = "himex_mobile"
    ) {
        if (running) return
        val cleanAddress = beneficiaryAddress.trim()
        if (!isWalletValidForChain(cleanAddress, chain)) {
            val msg = "Invalid payout wallet. Configure a ${chain.walletKind.hint} first."
            appendLog(chain.symbol, LogLevel.ERROR, msg)
            _telemetry.update { it.copy(status = MiningStatus.ERROR, lastErrorMessage = msg) }
            return
        }

        attachNetworkMonitor()
        _activeChain.value = chain
        activeBeneficiary = cleanAddress
        running = true
        lastLoggedHimexEpoch = null
        reconnectAttempt = 0
        offlineSinceMs = if (NetworkMonitor.checkOnlineNow()) 0L else System.currentTimeMillis()
        sessionTotalHashes.set(0L)
        sessionBaselineTotal = null
        sessionBalanceDeltaEarned = 0.0
        sessionDirectRewardEarned = 0.0
        val safeThreads = threads.coerceIn(1, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))
        threadCounters = Array(safeThreads) { AtomicLong(0L) }
        sessionStartMs = System.currentTimeMillis()

        val prevCoinPerSecMap = _telemetry.value.chainCoinPerSecMap
        val prevEarnedMap = _telemetry.value.chainEarnedMap
        val prevPrices = _coinPrices.value
        val onlineNow = NetworkMonitor.checkOnlineNow()
        val spot = prevPrices[chain.symbol.uppercase(Locale.US)]?.rateFor(_selectedFiat.value)

        _telemetry.value = MiningTelemetryState(
            status = if (onlineNow) MiningStatus.CONNECTING else MiningStatus.RECONNECTING,
            isRunning = true,
            isNetworkOnline = onlineNow,
            chainCoinPerSecMap = prevCoinPerSecMap,
            chainEarnedMap = prevEarnedMap,
            coinPricesMap = prevPrices,
            coinPriceInSelectedFiat = spot,
            priceLastUpdatedMs = lastPriceFetchMs,
            threadHashratesHs = List(safeThreads) { 0.0 }
        )

        refreshPricesAsync(force = true)
        if (onlineNow) {
            refreshStatsAsync(chain, cleanAddress)
        }

        appendLog(
            chain.symbol,
            LogLevel.INFO,
            "Starting ${chain.name} (${chain.symbol}) auto-payout node with $safeThreads threads | Auto-reconnect enabled"
        )

        startTelemetryTicker(safeThreads)

        miningJob = engineScope.launch {
            while (running && isActive) {
                if (!NetworkMonitor.checkOnlineNow()) {
                    if (offlineSinceMs == 0L) offlineSinceMs = System.currentTimeMillis()
                    val offlineDurationMs = System.currentTimeMillis() - offlineSinceMs
                    val cached = lastHimexWork

                    // For HIMEX, keep hashing cached epoch for up to 60s during brief network blips
                    if (chain.protocol == ChainProtocol.HIMEX_POOL_V1 && cached != null && offlineDurationMs < 60_000L) {
                        _telemetry.update {
                            it.copy(
                                status = MiningStatus.RECONNECTING,
                                isNetworkOnline = false,
                                cachedWorkActive = true,
                                lastErrorMessage = "Offline — hashing cached Epoch #${cached.epoch} (queued auto-submit)"
                            )
                        }
                        val offlineNonce = mineParallel84(
                            challengeHex = cached.challengeHex,
                            hashAddress = cleanAddress,
                            target = cached.target,
                            threads = safeThreads,
                            algorithm = chain.algorithm,
                            maxDurationMs = 10_000L
                        )
                        if (offlineNonce != null && running) {
                            _telemetry.update { it.copy(sharesFound = it.sharesFound + 1) }
                            pendingHimexSubmissions.offer(
                                PendingHimexSubmission(
                                    baseUrl = cached.baseUrl,
                                    beneficiary = cleanAddress,
                                    nonce = offlineNonce.toString(),
                                    poolAddress = cached.minerContract,
                                    rewardHint = cached.reward.toDoubleOrNull() ?: himexCurrentReward
                                )
                            )
                            _telemetry.update { it.copy(pendingOfflineSubmissions = pendingHimexSubmissions.size) }
                            appendLog(
                                chain.symbol,
                                LogLevel.WARN,
                                "Offline valid PoW found! Queued nonce=$offlineNonce for auto-submit on reconnect."
                            )
                        }
                        continue
                    }

                    // Otherwise pause cleanly without dropping session state until internet returns
                    _telemetry.update {
                        it.copy(
                            status = MiningStatus.RECONNECTING,
                            isNetworkOnline = false,
                            cachedWorkActive = false,
                            lastErrorMessage = "Waiting for internet — will auto-resume from checkpoint"
                        )
                    }
                    NetworkMonitor.awaitReconnect(timeoutMs = 10_000L)
                    continue
                }

                // Online: flush any queued offline submissions first
                if (pendingHimexSubmissions.isNotEmpty()) {
                    flushPendingHimexSubmissionsAsync()
                }

                try {
                    when (chain.protocol) {
                        ChainProtocol.HIMEX_POOL_V1 -> runHimexMiningCycle(
                            chain = chain,
                            beneficiaryAddress = cleanAddress,
                            threads = safeThreads
                        )
                        ChainProtocol.STRATUM_V1_TCP -> runStratumV1Cycle(chain, cleanAddress, workerName, safeThreads)
                        ChainProtocol.EVM_GETWORK_RPC -> runEvmGetWorkCycle(chain, cleanAddress, safeThreads)
                    }
                    reconnectAttempt = 0
                    _telemetry.update { it.copy(reconnectAttempt = 0, cachedWorkActive = false) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    break
                } catch (e: Exception) {
                    val isTransientNetwork = e is IOException ||
                        e is SocketTimeoutException ||
                        !NetworkMonitor.checkOnlineNow() ||
                        e.message?.contains("closed", ignoreCase = true) == true ||
                        e.message?.contains("reset", ignoreCase = true) == true ||
                        e.message?.contains("timed out", ignoreCase = true) == true

                    reconnectAttempt++
                    val errText = e.message?.takeIf { it.isNotBlank() } ?: "Connection interrupted"
                    val backoffMs = (minOf(reconnectAttempt, 5) * 2_000L).coerceIn(2_000L, 10_000L)

                    if (isTransientNetwork) {
                        _telemetry.update {
                            it.copy(
                                status = MiningStatus.RECONNECTING,
                                isNetworkOnline = NetworkMonitor.checkOnlineNow(),
                                reconnectAttempt = reconnectAttempt,
                                cachedWorkActive = false,
                                lastErrorMessage = "Auto-reconnecting (#$reconnectAttempt): $errText"
                            )
                        }
                        appendLog(
                            chain.symbol,
                            LogLevel.WARN,
                            "Connection dropped ($errText). Staying alive & reconnecting (#$reconnectAttempt)..."
                        )
                        NetworkMonitor.awaitReconnect(timeoutMs = backoffMs)
                    } else {
                        _telemetry.update {
                            it.copy(
                                status = MiningStatus.ERROR,
                                reconnectAttempt = reconnectAttempt,
                                lastErrorMessage = errText
                            )
                        }
                        appendLog(chain.symbol, LogLevel.ERROR, "Node error: $errText (retrying in ${backoffMs / 1000}s)")
                        delay(backoffMs)
                    }
                }
            }
        }
    }

    fun stopMining(logStop: Boolean = true) {
        running = false
        miningJob?.cancel()
        telemetryJob?.cancel()
        miningJob = null
        telemetryJob = null
        reconnectAttempt = 0
        offlineSinceMs = 0L
        _telemetry.update {
            it.copy(
                status = MiningStatus.IDLE,
                isRunning = false,
                reconnectAttempt = 0,
                cachedWorkActive = false,
                currentHashrateHs = 0.0,
                estCoinPerSec = null,
                estFiatPerSec = null,
                lastErrorMessage = null,
                threadHashratesHs = emptyList()
            )
        }
        if (logStop) {
            appendLog(_activeChain.value.symbol, LogLevel.WARN, "Node miner stopped by operator.")
        }
    }

    private fun startTelemetryTicker(threadCount: Int) {
        telemetryJob?.cancel()
        telemetryJob = engineScope.launch {
            var lastTotal = 0L
            val lastPerThread = LongArray(threadCount)
            var lastTickMs = System.currentTimeMillis()
            var peak = 0.0

            while (running && isActive) {
                delay(1_000)
                val now = System.currentTimeMillis()
                val elapsedSec = ((now - lastTickMs).coerceAtLeast(1L)) / 1000.0
                lastTickMs = now

                val currentTotal = sessionTotalHashes.get()
                val deltaTotal = (currentTotal - lastTotal).coerceAtLeast(0L)
                lastTotal = currentTotal

                val instantHs = deltaTotal / elapsedSec
                if (instantHs > peak) peak = instantHs

                val totalUptimeSec = ((now - sessionStartMs).coerceAtLeast(1000L)) / 1000L
                val avgHs = currentTotal.toDouble() / totalUptimeSec.toDouble()

                val perThreadHs = List(threadCounters.size) { idx ->
                    val cur = threadCounters[idx].get()
                    val delta = (cur - lastPerThread[idx]).coerceAtLeast(0L)
                    lastPerThread[idx] = cur
                    delta / elapsedSec
                }

                val active = _activeChain.value
                val earnedTotal = maxOf(sessionBalanceDeltaEarned, sessionDirectRewardEarned)
                val liveRatePerSec = if (totalUptimeSec > 0L && earnedTotal > 0.0) {
                    earnedTotal / totalUptimeSec.toDouble()
                } else {
                    0.0
                }
                val estRatePerSec = if (active.protocol == ChainProtocol.HIMEX_POOL_V1) {
                    computeHimexEstimatedCoinPerSec(instantHs)
                } else {
                    null
                }

                // Poll live pool/wallet balance every 15s and fiat prices every 60s when online
                if (NetworkMonitor.checkOnlineNow()) {
                    if (totalUptimeSec % 15L == 0L && isWalletValidForChain(activeBeneficiary, active)) {
                        refreshStatsAsync(active, activeBeneficiary)
                    }
                    if (totalUptimeSec % 60L == 0L) {
                        refreshPricesAsync(force = false)
                    }
                }

                val prices = _coinPrices.value
                val spot = prices[active.symbol.uppercase(Locale.US)]?.rateFor(_selectedFiat.value)
                val liveFiat = spot?.let { liveRatePerSec * it }
                val estFiat = if (spot != null && estRatePerSec != null) estRatePerSec * spot else null
                val earnedFiat = spot?.let { earnedTotal * it }

                _telemetry.update { prev ->
                    val updatedHistory = (prev.hashrateHistory + HashrateSample(now, instantHs)).takeLast(60)
                    val updatedCoinRates = prev.chainCoinPerSecMap + (active.id to liveRatePerSec)
                    val updatedEarned = prev.chainEarnedMap + (active.id to earnedTotal)
                    prev.copy(
                        currentHashrateHs = instantHs,
                        averageHashrateHs = avgHs,
                        peakHashrateHs = peak,
                        totalHashesSession = currentTotal,
                        uptimeSeconds = totalUptimeSec,
                        liveCoinPerSec = liveRatePerSec,
                        estCoinPerSec = estRatePerSec,
                        sessionEarnedCoin = earnedTotal,
                        chainCoinPerSecMap = updatedCoinRates,
                        chainEarnedMap = updatedEarned,
                        lastCoinRateUpdateMs = now,
                        coinPriceInSelectedFiat = spot,
                        liveFiatPerSec = liveFiat,
                        estFiatPerSec = estFiat,
                        sessionEarnedFiat = earnedFiat,
                        coinPricesMap = prices,
                        priceLastUpdatedMs = lastPriceFetchMs,
                        threadHashratesHs = perThreadHs,
                        hashrateHistory = updatedHistory
                    )
                }
            }
        }
    }

    private fun computeHimexEstimatedCoinPerSec(hashrateHs: Double): Double? {
        val target = himexCurrentTarget ?: return null
        val reward = himexCurrentReward
        if (target <= BigInteger.ZERO || reward <= 0.0 || hashrateHs <= 0.0) return null
        return try {
            val expectedHashesPerBlock = twoPow256.divide(BigDecimal(target), 8, RoundingMode.HALF_UP)
            if (expectedHashesPerBlock <= BigDecimal.ZERO) null
            else {
                val blocksPerSec = BigDecimal.valueOf(hashrateHs)
                    .divide(expectedHashesPerBlock, 16, RoundingMode.HALF_UP)
                blocksPerSec.multiply(BigDecimal.valueOf(reward)).toDouble()
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun runHimexMiningCycle(
        chain: ChainProfile,
        beneficiaryAddress: String,
        threads: Int
    ) {
        val baseUrl = chain.endpointUrl.trimEnd('/')
        val t0 = System.currentTimeMillis()
        val cfg = withContext(Dispatchers.IO) { fetchHimexConfig(baseUrl) }
        val latency = System.currentTimeMillis() - t0

        if (!cfg.optBoolean("ready", false)) {
            _telemetry.update {
                it.copy(status = MiningStatus.PAUSED_POOL, latencyMs = latency)
            }
            appendLog(chain.symbol, LogLevel.WARN, "Pool paused or waiting for deployment...")
            delay(10_000)
            return
        }

        val challengeHex = cfg.getString("challengeNumber")
        val targetStr = cfg.getString("miningTarget").trim()
        val target = if (targetStr.startsWith("0x", ignoreCase = true)) {
            BigInteger(targetStr.substring(2), 16)
        } else {
            BigInteger(targetStr)
        }
        val epoch = cfg.optString("epochCount", "--")
        val reward = cfg.optString("currentRewardHmx", "--")
        val minerContract = cfg.optString("minerContract", "--")

        himexCurrentTarget = target
        himexCurrentReward = reward.toDoubleOrNull() ?: 0.0
        lastHimexWork = CachedHimexWork(
            baseUrl = baseUrl,
            challengeHex = challengeHex,
            target = target,
            epoch = epoch,
            reward = reward,
            minerContract = minerContract,
            fetchedAtMs = System.currentTimeMillis()
        )

        // Read optional market price if HIMEX backend includes it in /mining/config
        CryptoPriceService.extractHimexPriceFromConfig(cfg, _coinPrices.value["BTC"])?.let { hmxPrice ->
            _coinPrices.value = _coinPrices.value + (chain.symbol.uppercase(Locale.US) to hmxPrice)
            recomputeFiatTelemetry()
        }

        _telemetry.update {
            it.copy(
                status = MiningStatus.MINING,
                isNetworkOnline = true,
                reconnectAttempt = 0,
                cachedWorkActive = false,
                activeEpochOrBlock = "Epoch #$epoch",
                currentBlockReward = "$reward ${chain.symbol}",
                targetDifficultyHex = "0x${target.toString(16).take(12)}...",
                minerContract = minerContract,
                relayerEnabled = false,
                latencyMs = latency,
                lastErrorMessage = null
            )
        }

        if (lastLoggedHimexEpoch != epoch) {
            lastLoggedHimexEpoch = epoch
            appendLog(
                chain.symbol,
                LogLevel.INFO,
                "Mining Epoch #$epoch (auto payout) | Reward: $reward ${chain.symbol} | RTT ${latency}ms"
            )
        }

        // Refresh epoch every 15s to prevent mining on stale challenges
        val winnerNonce = mineParallel84(
            challengeHex = challengeHex,
            hashAddress = beneficiaryAddress,
            target = target,
            threads = threads,
            algorithm = chain.algorithm,
            maxDurationMs = 15_000L
        )

        if (winnerNonce != null && running) {
            _telemetry.update { it.copy(sharesFound = it.sharesFound + 1) }
            appendLog(chain.symbol, LogLevel.SUCCESS, "Found valid PoW nonce=$winnerNonce! Submitting (auto payout)...")
            val res = try {
                withContext(Dispatchers.IO) {
                    submitHimexSolution(
                        baseUrl = baseUrl,
                        beneficiary = beneficiaryAddress,
                        nonce = winnerNonce.toString(),
                        poolAddress = minerContract,
                        mode = "auto"
                    )
                }
            } catch (io: IOException) {
                pendingHimexSubmissions.offer(
                    PendingHimexSubmission(
                        baseUrl = baseUrl,
                        beneficiary = beneficiaryAddress,
                        nonce = winnerNonce.toString(),
                        poolAddress = minerContract,
                        rewardHint = reward.toDoubleOrNull() ?: himexCurrentReward
                    )
                )
                _telemetry.update {
                    it.copy(
                        pendingOfflineSubmissions = pendingHimexSubmissions.size,
                        status = MiningStatus.RECONNECTING,
                        lastErrorMessage = "Submit queued offline — will send automatically on reconnect"
                    )
                }
                appendLog(chain.symbol, LogLevel.WARN, "Network dropped during submit. Queued nonce=$winnerNonce for auto-submit!")
                return
            }
            if (res.has("txHash") || res.optBoolean("success", false)) {
                val paidAmount = res.optString("rewardHmx", reward).toDoubleOrNull() ?: himexCurrentReward
                if (paidAmount > 0.0) {
                    sessionDirectRewardEarned += paidAmount
                }
                _telemetry.update { it.copy(sharesAccepted = it.sharesAccepted + 1) }
                val tx = res.optString("txHash", res.optString("message", "Submitted"))
                appendLog(chain.symbol, LogLevel.SUCCESS, "AUTO PAYOUT SENT (+$paidAmount ${chain.symbol})! Tx: $tx")
                refreshStatsAsync(chain, beneficiaryAddress)
            } else {
                _telemetry.update { it.copy(sharesRejected = it.sharesRejected + 1) }
                val errMsg = res.optString("error", res.optString("message", res.toString()))
                appendLog(chain.symbol, LogLevel.WARN, "Submission response: $errMsg")
            }
            lastLoggedHimexEpoch = null
        }
    }

    private suspend fun runEvmGetWorkCycle(
        chain: ChainProfile,
        beneficiaryAddress: String,
        threads: Int
    ) {
        val rpcUrl = chain.endpointUrl.trim()
        val t0 = System.currentTimeMillis()
        val workResponse = withContext(Dispatchers.IO) {
            postJsonRpc(rpcUrl, "eth_getWork", JSONArray())
        }
        val latency = System.currentTimeMillis() - t0

        val workArray = workResponse.optJSONArray("result")
        if (workArray == null || workArray.length() < 3) {
            val err = workResponse.optJSONObject("error")?.optString("message")
                ?: "eth_getWork not supported by this node endpoint"
            _telemetry.update {
                it.copy(
                    status = MiningStatus.ERROR,
                    latencyMs = latency,
                    lastErrorMessage = err
                )
            }
            appendLog(chain.symbol, LogLevel.ERROR, "EVM PoW error: $err")
            delay(5_000)
            return
        }

        val headerHex = workArray.getString(0)
        val targetHex = workArray.getString(2)
        val target = BigInteger(targetHex.removePrefix("0x"), 16)

        val blockRes = withContext(Dispatchers.IO) {
            postJsonRpc(rpcUrl, "eth_blockNumber", JSONArray())
        }
        val blockNumHex = blockRes.optString("result", "0x0")
        val blockNum = runCatching { BigInteger(blockNumHex.removePrefix("0x"), 16).toString() }.getOrDefault("--")

        reconnectAttempt = 0
        _telemetry.update {
            it.copy(
                status = MiningStatus.MINING,
                isNetworkOnline = true,
                reconnectAttempt = 0,
                cachedWorkActive = false,
                activeEpochOrBlock = "Block #$blockNum",
                currentBlockReward = "PoW Native",
                targetDifficultyHex = targetHex.take(14) + "...",
                minerContract = "RPC eth_getWork",
                relayerEnabled = false,
                latencyMs = latency,
                lastErrorMessage = null
            )
        }
        appendLog(chain.symbol, LogLevel.INFO, "Mining ${chain.name} Block #$blockNum via eth_getWork | RTT ${latency}ms")

        val winnerNonce = mineParallel84(
            challengeHex = headerHex,
            hashAddress = beneficiaryAddress,
            target = target,
            threads = threads,
            algorithm = chain.algorithm,
            maxDurationMs = 15_000L
        )
        if (winnerNonce != null && running) {
            _telemetry.update { it.copy(sharesFound = it.sharesFound + 1) }
            val nonceHex = "0x" + winnerNonce.toString(16).padStart(16, '0').takeLast(16)
            val params = JSONArray().put(nonceHex).put(headerHex).put(headerHex)
            val submitRes = withContext(Dispatchers.IO) {
                postJsonRpc(rpcUrl, "eth_submitWork", params)
            }
            if (submitRes.optBoolean("result", false)) {
                _telemetry.update { it.copy(sharesAccepted = it.sharesAccepted + 1) }
                appendLog(chain.symbol, LogLevel.SUCCESS, "eth_submitWork accepted! Nonce $nonceHex")
                refreshStatsAsync(chain, beneficiaryAddress)
            } else {
                _telemetry.update { it.copy(sharesRejected = it.sharesRejected + 1) }
                val err = submitRes.optJSONObject("error")?.optString("message") ?: "Rejected"
                appendLog(chain.symbol, LogLevel.WARN, "eth_submitWork: $err")
            }
        }
    }

    /**
     * Real Stratum v1 TCP Pool Mining Client:
     * Connects to stratum+tcp://host:port, subscribes, authorizes wallet.worker + coin password (e.g. c=BNB),
     * receives mining.set_difficulty & mining.notify jobs, hashes 80-byte Bitcoin/SHA256d block headers,
     * and submits real shares via mining.submit!
     */
    private suspend fun runStratumV1Cycle(
        chain: ChainProfile,
        beneficiaryAddress: String,
        workerName: String,
        threads: Int
    ) = withContext(Dispatchers.IO) {
        val (host, port) = parseHostPort(chain.endpointUrl)
        val t0 = System.currentTimeMillis()
        val socket = Socket()
        socket.keepAlive = true
        socket.tcpNoDelay = true
        socket.connect(InetSocketAddress(host, port), 15_000)
        socket.soTimeout = 120_000
        val latency = System.currentTimeMillis() - t0

        socket.use { sock ->
            val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
            val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream()))

            val msgId = AtomicInteger(1)
            val subId = msgId.getAndIncrement()
            val authId = msgId.getAndIncrement()

            fun sendJson(obj: JSONObject) {
                synchronized(writer) {
                    writer.write(obj.toString())
                    writer.write("\n")
                    writer.flush()
                }
            }

            sendJson(
                JSONObject()
                    .put("id", subId)
                    .put("method", "mining.subscribe")
                    .put("params", JSONArray().put("HIMEX-Miner/1.0"))
            )

            val cleanWorker = workerName.trim()
            val isUnmineable = chain.endpointUrl.contains("unmineable", ignoreCase = true)
            val isYiimpCoinPool = chain.statsApiUrl.contains("zpool", ignoreCase = true) ||
                chain.stratumPassword.startsWith("c=", ignoreCase = true)

            val fullUser = when {
                isUnmineable -> {
                    val base = "${chain.symbol}:$beneficiaryAddress"
                    if (cleanWorker.isNotBlank()) "$base.$cleanWorker" else base
                }
                isYiimpCoinPool || cleanWorker.isBlank() -> beneficiaryAddress
                else -> "$beneficiaryAddress.$cleanWorker"
            }
            val basePass = chain.stratumPassword.ifBlank { "x" }
            val poolPass = if (isYiimpCoinPool && cleanWorker.isNotBlank() && !basePass.contains("ID=", ignoreCase = true)) {
                "$basePass,ID=$cleanWorker"
            } else {
                basePass
            }
            sendJson(
                JSONObject()
                    .put("id", authId)
                    .put("method", "mining.authorize")
                    .put("params", JSONArray().put(fullUser).put(poolPass))
            )

            appendLog(
                chain.symbol,
                LogLevel.INFO,
                "Connected Stratum TCP $host:$port (${latency}ms) | Worker: $fullUser | Pass: $poolPass"
            )

            var extraNonce1 = ""
            var extraNonce2Size = 4
            var currentDifficulty = 1.0
            var activeMiningJob: Job? = null

            try {
                while (running && isActive) {
                    val line = reader.readLine() ?: throw IOException("Stratum connection closed by $host:$port")
                    if (line.isBlank()) continue
                    val msg = runCatching { JSONObject(line) }.getOrNull() ?: continue

                val id = msg.optInt("id", -1)
                val method = msg.optString("method", "")

                if (id == subId && msg.has("result")) {
                    val res = msg.optJSONArray("result")
                    if (res != null && res.length() >= 3) {
                        extraNonce1 = res.optString(1, "")
                        extraNonce2Size = res.optInt(2, 4).coerceIn(1, 8)
                    }
                } else if (id == authId) {
                    val ok = msg.optBoolean("result", false)
                    if (ok) {
                        reconnectAttempt = 0
                        _telemetry.update {
                            it.copy(
                                isNetworkOnline = true,
                                reconnectAttempt = 0,
                                cachedWorkActive = false,
                                lastErrorMessage = null
                            )
                        }
                        appendLog(chain.symbol, LogLevel.SUCCESS, "Authorized on $host:$port for real ${chain.symbol} payouts!")
                        refreshStatsAsync(chain, beneficiaryAddress)
                    } else {
                        val err = msg.opt("error")?.toString() ?: "Authorization rejected by pool"
                        throw IllegalStateException("Pool auth rejected: $err")
                    }
                } else if (id >= 10) {
                    val accepted = msg.optBoolean("result", false)
                    if (accepted) {
                        _telemetry.update { it.copy(sharesAccepted = it.sharesAccepted + 1) }
                        appendLog(chain.symbol, LogLevel.SUCCESS, "Stratum SHARE ACCEPTED by $host! (#$id)")
                        refreshStatsAsync(chain, beneficiaryAddress)
                    } else {
                        _telemetry.update { it.copy(sharesRejected = it.sharesRejected + 1) }
                        val err = msg.opt("error")?.toString() ?: "Rejected"
                        appendLog(chain.symbol, LogLevel.WARN, "Stratum share rejected: $err")
                    }
                }

                when (method) {
                    "mining.set_difficulty" -> {
                        val params = msg.optJSONArray("params")
                        val newDiff = params?.optDouble(0, 1.0) ?: 1.0
                        if (newDiff > 0.0) {
                            currentDifficulty = newDiff
                            _telemetry.update { it.copy(targetDifficultyHex = "Diff $currentDifficulty") }
                        }
                    }

                    "mining.notify" -> {
                        val params = msg.optJSONArray("params") ?: continue
                        if (params.length() < 8) continue
                        val jobId = params.getString(0)
                        val prevHash = params.getString(1)
                        val coinb1 = params.getString(2)
                        val coinb2 = params.getString(3)
                        val merkleBranch = params.getJSONArray(4)
                        val versionHex = params.getString(5)
                        val nbitsHex = params.getString(6)
                        val ntimeHex = params.getString(7)

                        reconnectAttempt = 0
                        _telemetry.update {
                            it.copy(
                                status = MiningStatus.MINING,
                                isNetworkOnline = true,
                                reconnectAttempt = 0,
                                cachedWorkActive = false,
                                activeEpochOrBlock = "Job $jobId",
                                currentBlockReward = "${chain.symbol} Pool",
                                targetDifficultyHex = "Diff $currentDifficulty",
                                minerContract = "$host:$port",
                                latencyMs = latency,
                                lastErrorMessage = null
                            )
                        }
                        appendLog(chain.symbol, LogLevel.INFO, "New Stratum job=$jobId | Diff=$currentDifficulty")

                        activeMiningJob?.cancel()
                        val diffCopy = currentDifficulty
                        val en1Copy = extraNonce1
                        val en2SizeCopy = extraNonce2Size

                        activeMiningJob = engineScope.launch {
                            mineStratumJob(
                                chain = chain,
                                prevHash = prevHash,
                                coinb1 = coinb1,
                                coinb2 = coinb2,
                                merkleBranch = merkleBranch,
                                versionHex = versionHex,
                                nbitsHex = nbitsHex,
                                ntimeHex = ntimeHex,
                                extraNonce1 = en1Copy,
                                extraNonce2Size = en2SizeCopy,
                                difficulty = diffCopy,
                                threads = threads,
                                onShareFound = { en2Hex, ntimeOut, nonceHex ->
                                    _telemetry.update { it.copy(sharesFound = it.sharesFound + 1) }
                                    val submitId = msgId.getAndIncrement().coerceAtLeast(10)
                                    val submitParams = JSONArray()
                                        .put(fullUser)
                                        .put(jobId)
                                        .put(en2Hex)
                                        .put(ntimeOut)
                                        .put(nonceHex)
                                    try {
                                        sendJson(
                                            JSONObject()
                                                .put("id", submitId)
                                                .put("method", "mining.submit")
                                                .put("params", submitParams)
                                        )
                                    } catch (io: IOException) {
                                        appendLog(
                                            chain.symbol,
                                            LogLevel.WARN,
                                            "Connection dropped during share submit (${io.message}). Reconnecting..."
                                        )
                                        runCatching { sock.close() }
                                    }
                                }
                            )
                        }
                    }
                    }
                }
            } finally {
                activeMiningJob?.cancel()
            }
        }
    }

    private suspend fun mineStratumJob(
        chain: ChainProfile,
        prevHash: String,
        coinb1: String,
        coinb2: String,
        merkleBranch: JSONArray,
        versionHex: String,
        nbitsHex: String,
        ntimeHex: String,
        extraNonce1: String,
        extraNonce2Size: Int,
        difficulty: Double,
        threads: Int,
        onShareFound: (extraNonce2Hex: String, ntimeHex: String, nonceHex: String) -> Unit
    ) = coroutineScope {
        val diff1Target = BigInteger("00000000ffff0000000000000000000000000000000000000000000000000000", 16)
        val target = BigDecimal(diff1Target)
            .divide(BigDecimal.valueOf(difficulty.coerceAtLeast(0.00001)), 0, RoundingMode.DOWN)
            .toBigInteger()
        val target32 = Keccak256.bigIntToTarget32(target)

        val jobs = (0 until threads).map { t ->
            launch(Dispatchers.Default) {
                val en2Bytes = ByteArray(extraNonce2Size)
                en2Bytes[0] = (t and 0xFF).toByte()
                val en2Hex = Keccak256.bytesToHex(en2Bytes, withPrefix = false)

                val coinbaseBytes = Keccak256.hexStringToByteArray(coinb1 + extraNonce1 + en2Hex + coinb2)
                val sha = MessageDigest.getInstance("SHA-256")
                val merkleRoot = ByteArray(32)
                Keccak256.doubleSha256Into(coinbaseBytes, coinbaseBytes.size, merkleRoot, sha)

                val branchBuf = ByteArray(64)
                for (i in 0 until merkleBranch.length()) {
                    val branchBytes = Keccak256.hexToFixedBytes(merkleBranch.getString(i), 32)
                    System.arraycopy(merkleRoot, 0, branchBuf, 0, 32)
                    System.arraycopy(branchBytes, 0, branchBuf, 32, 32)
                    Keccak256.doubleSha256Into(branchBuf, 64, merkleRoot, sha)
                }

                // Exact 80-byte Bitcoin Stratum v1 block header:
                // version (LE) + prevhash (4-byte word-swapped) + merkleRoot + ntime (LE) + nbits (LE) + nonce (LE)
                val header = ByteArray(80)
                val verBytes = Keccak256.hexToFixedBytes(versionHex, 4).reversedArray()
                val rawPrev = Keccak256.hexToFixedBytes(prevHash, 32)
                val prevSwapped = ByteArray(32)
                for (i in 0 until 32 step 4) {
                    prevSwapped[i] = rawPrev[i + 3]
                    prevSwapped[i + 1] = rawPrev[i + 2]
                    prevSwapped[i + 2] = rawPrev[i + 1]
                    prevSwapped[i + 3] = rawPrev[i]
                }
                val ntimeBytes = Keccak256.hexToFixedBytes(ntimeHex, 4).reversedArray()
                val nbitsBytes = Keccak256.hexToFixedBytes(nbitsHex, 4).reversedArray()

                System.arraycopy(verBytes, 0, header, 0, 4)
                System.arraycopy(prevSwapped, 0, header, 4, 32)
                System.arraycopy(merkleRoot, 0, header, 36, 32)
                System.arraycopy(ntimeBytes, 0, header, 68, 4)
                System.arraycopy(nbitsBytes, 0, header, 72, 4)

                val digestOut = ByteArray(32)
                val reversedDigest = ByteArray(32)
                val scratch = Keccak256.Scratch()
                var nonce = (Random.nextInt().toLong() and 0xFFFFFFFFL)
                var localCount = 0L
                val counter = threadCounters.getOrNull(t)

                while (running && isActive) {
                    header[76] = (nonce and 0xFF).toByte()
                    header[77] = ((nonce ushr 8) and 0xFF).toByte()
                    header[78] = ((nonce ushr 16) and 0xFF).toByte()
                    header[79] = ((nonce ushr 24) and 0xFF).toByte()

                    if (chain.algorithm == HashAlgorithm.KECCAK_256) {
                        Keccak256.digestInto(header, 80, digestOut, scratch)
                    } else {
                        Keccak256.doubleSha256Into(header, 80, digestOut, sha)
                    }

                    for (i in 0 until 32) {
                        reversedDigest[i] = digestOut[31 - i]
                    }

                    localCount++
                    if (localCount >= 256L) {
                        sessionTotalHashes.addAndGet(localCount)
                        counter?.addAndGet(localCount)
                        localCount = 0L
                    }

                    if (Keccak256.isLessOrEqualUnsigned32(reversedDigest, target32)) {
                        val nonceHex = String.format(Locale.US, "%08x", nonce)
                        onShareFound(en2Hex, ntimeHex, nonceHex)
                    }
                    nonce = (nonce + 1L) and 0xFFFFFFFFL
                }
            }
        }
        jobs.forEach { it.join() }
    }

    private suspend fun mineParallel84(
        challengeHex: String,
        hashAddress: String,
        target: BigInteger,
        threads: Int,
        algorithm: HashAlgorithm,
        maxDurationMs: Long? = null
    ): BigInteger? = coroutineScope {
        val challengeBytes = Keccak256.hexToFixedBytes(challengeHex, 32)
        val addrBytes = Keccak256.addressTo20Bytes(hashAddress)
        val target32 = Keccak256.bigIntToTarget32(target)

        val result = CompletableDeferred<BigInteger?>()
        val deadlineMs = maxDurationMs?.let { System.currentTimeMillis() + it }

        val jobs = (0 until threads).map { t ->
            launch(Dispatchers.Default) {
                val packed = ByteArray(84)
                System.arraycopy(challengeBytes, 0, packed, 0, 32)
                System.arraycopy(addrBytes, 0, packed, 32, 20)

                val digestOut = ByteArray(32)
                val scratch = Keccak256.Scratch()
                val sha256 = if (algorithm == HashAlgorithm.DOUBLE_SHA256) MessageDigest.getInstance("SHA-256") else null

                var nonce = BigInteger.valueOf(Random.nextLong().and(Long.MAX_VALUE))
                    .add(BigInteger.valueOf(t.toLong() * 1_000_000_000L))

                var localCount = 0L
                val counter = threadCounters.getOrNull(t)

                while (running && isActive && !result.isCompleted) {
                    if (deadlineMs != null && System.currentTimeMillis() >= deadlineMs) {
                        result.complete(null)
                        return@launch
                    }

                    val nBytes = nonce.toByteArray()
                    packed.fill(0, 52, 84)
                    val copyLen = minOf(nBytes.size, 32)
                    System.arraycopy(nBytes, nBytes.size - copyLen, packed, 84 - copyLen, copyLen)

                    if (algorithm == HashAlgorithm.KECCAK_256) {
                        Keccak256.digestInto(packed, 84, digestOut, scratch)
                    } else {
                        Keccak256.doubleSha256Into(packed, 84, digestOut, sha256!!)
                    }

                    localCount++
                    if (localCount >= 256L) {
                        sessionTotalHashes.addAndGet(localCount)
                        counter?.addAndGet(localCount)
                        localCount = 0L
                    }

                    if (Keccak256.isLessOrEqualUnsigned32(digestOut, target32)) {
                        if (localCount > 0L) {
                            sessionTotalHashes.addAndGet(localCount)
                            counter?.addAndGet(localCount)
                        }
                        result.complete(nonce)
                        return@launch
                    }

                    nonce = nonce.add(BigInteger.ONE)
                }

                if (localCount > 0L) {
                    sessionTotalHashes.addAndGet(localCount)
                    counter?.addAndGet(localCount)
                }
            }
        }

        val found = result.await()
        jobs.forEach { it.cancel() }
        found
    }

    fun refreshStatsAsync(chain: ChainProfile, beneficiaryAddress: String) {
        if (!isWalletValidForChain(beneficiaryAddress, chain)) return
        if (!NetworkMonitor.checkOnlineNow()) return
        engineScope.launch {
            _minerStats.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val updated = withContext(Dispatchers.IO) {
                    when (chain.protocol) {
                        ChainProtocol.HIMEX_POOL_V1 -> fetchHimexStats(chain.endpointUrl.trimEnd('/'), beneficiaryAddress.trim())
                        ChainProtocol.STRATUM_V1_TCP -> fetchStratumPoolStats(chain, beneficiaryAddress.trim())
                        ChainProtocol.EVM_GETWORK_RPC -> fetchEvmBalanceStats(chain.endpointUrl.trim(), beneficiaryAddress.trim())
                    }
                }
                _minerStats.value = updated
                if (running && chain.id == _activeChain.value.id) {
                    val observedTotal = extractObservedRewardTotal(chain, updated)
                    if (observedTotal != null) {
                        val baseline = sessionBaselineTotal
                        if (baseline == null) {
                            sessionBaselineTotal = observedTotal
                        } else if (observedTotal > baseline) {
                            sessionBalanceDeltaEarned = observedTotal - baseline
                        }
                    }
                }
            } catch (e: Exception) {
                _minerStats.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "Failed to fetch stats"
                    )
                }
            }
        }
    }

    private fun extractObservedRewardTotal(chain: ChainProfile, stats: MinerStats): Double? {
        fun parse(s: String): Double? = s.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
        return when (chain.protocol) {
            ChainProtocol.HIMEX_POOL_V1 -> {
                val wallet = parse(stats.walletBalance)
                val claimed = parse(stats.totalClaimed) ?: 0.0
                if (wallet == null && stats.totalClaimed == "0.0000") null else (wallet ?: 0.0) + claimed
            }
            ChainProtocol.STRATUM_V1_TCP -> {
                val unpaid = parse(stats.pendingReward) ?: 0.0
                val bal = parse(stats.walletBalance) ?: 0.0
                val paid = parse(stats.totalClaimed) ?: 0.0
                if (parse(stats.pendingReward) == null && parse(stats.walletBalance) == null && parse(stats.totalClaimed) == null) {
                    null
                } else {
                    unpaid + bal + paid
                }
            }
            ChainProtocol.EVM_GETWORK_RPC -> parse(stats.walletBalance)
        }
    }

    private fun fetchStratumPoolStats(chain: ChainProfile, address: String): MinerStats {
        val apiBase = chain.statsApiUrl.trim()
        if (apiBase.isBlank()) {
            return MinerStats(
                pendingReward = "Solo Block",
                totalClaimed = "0.0000",
                walletBalance = "Direct Payout",
                lastUpdatedMs = System.currentTimeMillis(),
                isLoading = false
            )
        }

        val reqUrl = if (apiBase.contains("unmineable", ignoreCase = true)) {
            "$apiBase$address?coin=${chain.symbol}"
        } else {
            "$apiBase$address"
        }
        val req = Request.Builder().url(reqUrl).get().build()
        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful || raw.isBlank()) {
                return MinerStats(
                    pendingReward = "0.0000",
                    totalClaimed = "0.0000",
                    walletBalance = "Pool Ready",
                    lastUpdatedMs = System.currentTimeMillis(),
                    isLoading = false
                )
            }
            val json = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
            return if (apiBase.contains("zpool", ignoreCase = true)) {
                val unpaid = formatPoolNumber(json.optDouble("unpaid", 0.0))
                val balance = formatPoolNumber(json.optDouble("balance", 0.0))
                val paidTotal = formatPoolNumber(
                    if (json.has("paidtotal")) json.optDouble("paidtotal", 0.0)
                    else json.optDouble("paid24h", 0.0)
                )
                MinerStats(
                    pendingReward = unpaid,
                    totalClaimed = paidTotal,
                    walletBalance = balance,
                    lastUpdatedMs = System.currentTimeMillis(),
                    isLoading = false
                )
            } else if (apiBase.contains("unmineable", ignoreCase = true)) {
                val data = json.optJSONObject("data") ?: json
                val balance = data.optString("balance", "0.0000").ifBlank { "0.0000" }
                val pending = data.optString("balance_payable", "0.0000").ifBlank { "0.0000" }
                val paid = data.optString("total_paid", "0.0000").ifBlank { "0.0000" }
                MinerStats(
                    pendingReward = pending,
                    totalClaimed = paid,
                    walletBalance = balance,
                    lastUpdatedMs = System.currentTimeMillis(),
                    isLoading = false
                )
            } else if (apiBase.contains("public-pool.io")) {
                val workers = json.optInt("workersCount", 0)
                val bestDiff = json.optString("bestDifficulty", "0")
                MinerStats(
                    pendingReward = "Diff $bestDiff",
                    totalClaimed = "$workers Workers",
                    walletBalance = "PPLNS Active",
                    lastUpdatedMs = System.currentTimeMillis(),
                    isLoading = false
                )
            } else {
                MinerStats(
                    pendingReward = json.optString("unpaid", "0.0000"),
                    totalClaimed = json.optString("paid", "0.0000"),
                    walletBalance = json.optString("balance", "0.0000"),
                    lastUpdatedMs = System.currentTimeMillis(),
                    isLoading = false
                )
            }
        }
    }

    private fun formatPoolNumber(value: Double): String {
        if (value <= 0.0) return "0.0000"
        return String.format(Locale.US, "%.6f", value).trimEnd('0').trimEnd('.')
    }

    suspend fun probeChain(chain: ChainProfile): ChainProbeResult = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        try {
            when (chain.protocol) {
                ChainProtocol.HIMEX_POOL_V1 -> {
                    val cfg = fetchHimexConfig(chain.endpointUrl.trimEnd('/'))
                    val rtt = System.currentTimeMillis() - t0
                    val ready = cfg.optBoolean("ready", false)
                    val epoch = cfg.optString("epochCount", "?")
                    val reward = cfg.optString("currentRewardHmx", "?")
                    ChainProbeResult(
                        chainId = chain.id,
                        online = true,
                        latencyMs = rtt,
                        detail = if (ready) "Claimable • Epoch #$epoch • $reward ${chain.symbol}" else "Pool Paused • Epoch #$epoch"
                    )
                }
                ChainProtocol.STRATUM_V1_TCP -> {
                    val (host, port) = parseHostPort(chain.endpointUrl)
                    Socket().use { sock ->
                        sock.connect(InetSocketAddress(host, port), 8_000)
                    }
                    val rtt = System.currentTimeMillis() - t0
                    ChainProbeResult(
                        chainId = chain.id,
                        online = true,
                        latencyMs = rtt,
                        detail = "Stratum Live • $host:$port (${chain.stratumPassword})"
                    )
                }
                ChainProtocol.EVM_GETWORK_RPC -> {
                    val res = postJsonRpc(chain.endpointUrl.trim(), "eth_blockNumber", JSONArray())
                    val rtt = System.currentTimeMillis() - t0
                    val hex = res.optString("result", "")
                    if (hex.startsWith("0x")) {
                        val block = BigInteger(hex.removePrefix("0x"), 16)
                        ChainProbeResult(
                            chainId = chain.id,
                            online = true,
                            latencyMs = rtt,
                            detail = "RPC Online • Block #$block"
                        )
                    } else {
                        val err = res.optJSONObject("error")?.optString("message") ?: "Invalid RPC response"
                        ChainProbeResult(chain.id, online = false, latencyMs = rtt, detail = err)
                    }
                }
            }
        } catch (e: Exception) {
            ChainProbeResult(
                chainId = chain.id,
                online = false,
                latencyMs = System.currentTimeMillis() - t0,
                detail = e.message ?: "Unreachable"
            )
        }
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun appendLog(chainSymbol: String, level: LogLevel, message: String) {
        val entry = NodeLogEntry(
            id = logSeq.incrementAndGet(),
            timestamp = timeFormat.format(Date()),
            chainSymbol = chainSymbol,
            level = level,
            message = message
        )
        _logs.update { current -> (listOf(entry) + current).take(250) }
    }

    private fun parseHostPort(endpoint: String): Pair<String, Int> {
        val clean = endpoint.trim()
            .removePrefix("stratum+tcp://")
            .removePrefix("stratum+ssl://")
            .removePrefix("tcp://")
            .substringBefore("/")
        val parts = clean.split(":")
        val host = parts[0]
        val port = parts.getOrNull(1)?.toIntOrNull() ?: 3333
        return host to port
    }

    private fun fetchHimexConfig(baseUrl: String): JSONObject {
        val req = Request.Builder().url("$baseUrl/mining/config").get().build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                throw IllegalStateException("HTTP ${res.code} from /mining/config")
            }
            return JSONObject(res.body?.string() ?: "{}")
        }
    }

    private fun submitHimexSolution(
        baseUrl: String,
        beneficiary: String,
        nonce: String,
        poolAddress: String,
        mode: String
    ): JSONObject {
        val bodyJson = JSONObject()
            .put("beneficiary", beneficiary)
            .put("nonce", nonce)
            .put("poolAddress", poolAddress)
            .put("claimMode", mode)
        val req = Request.Builder()
            .url("$baseUrl/mining/submit")
            .post(bodyJson.toString().toRequestBody(jsonMediaType))
            .build()
        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            val json = runCatching { JSONObject(raw) }.getOrElse {
                JSONObject().put("error", "HTTP ${res.code}: ${raw.take(140)}")
            }
            if (!res.isSuccessful && !json.has("error")) {
                json.put("error", "HTTP ${res.code}")
            }
            return json
        }
    }

    private fun fetchHimexStats(baseUrl: String, beneficiaryAddress: String): MinerStats {
        val req = Request.Builder().url("$baseUrl/mining/miner/$beneficiaryAddress").get().build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                throw IllegalStateException("HTTP ${res.code} fetching miner stats")
            }
            val json = JSONObject(res.body?.string() ?: "{}")
            return MinerStats(
                pendingReward = json.optString("pendingRewardHmx", "0.0000"),
                totalClaimed = json.optString("totalClaimedHmx", "0.0000"),
                walletBalance = json.optString("walletBalanceHmx", "0.0000"),
                lastUpdatedMs = System.currentTimeMillis(),
                isLoading = false
            )
        }
    }

    private fun fetchEvmBalanceStats(rpcUrl: String, address: String): MinerStats {
        val res = postJsonRpc(rpcUrl, "eth_getBalance", JSONArray().put(address).put("latest"))
        val hexBal = res.optString("result", "0x0")
        val wei = runCatching { BigInteger(hexBal.removePrefix("0x"), 16) }.getOrDefault(BigInteger.ZERO)
        val eth = BigDecimal(wei).divide(BigDecimal("1000000000000000000"), 4, RoundingMode.DOWN)
        return MinerStats(
            pendingReward = "0.0000",
            totalClaimed = "0.0000",
            walletBalance = eth.toPlainString(),
            lastUpdatedMs = System.currentTimeMillis(),
            isLoading = false
        )
    }

    private fun postJsonRpc(rpcUrl: String, method: String, params: JSONArray): JSONObject {
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 1)
            .put("method", method)
            .put("params", params)
        val req = Request.Builder()
            .url(rpcUrl)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        http.newCall(req).execute().use { res ->
            val raw = res.body?.string() ?: "{}"
            return runCatching { JSONObject(raw) }.getOrElse {
                JSONObject().put("error", JSONObject().put("message", "HTTP ${res.code}"))
            }
        }
    }
}
