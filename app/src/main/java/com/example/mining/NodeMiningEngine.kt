package com.example.mining

import com.example.crypto.Keccak256
import com.example.model.BuiltInChains
import com.example.model.ChainProbeResult
import com.example.model.ChainProfile
import com.example.model.ChainProtocol
import com.example.model.ClaimMode
import com.example.model.HashAlgorithm
import com.example.model.HashrateSample
import com.example.model.LogLevel
import com.example.model.MinerStats
import com.example.model.MiningStatus
import com.example.model.MiningTelemetryState
import com.example.model.NodeLogEntry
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
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * Multi-chain mobile PoW node mining engine.
 * Implements:
 * 1. Exact HIMEX Smart Chain (Chain ID 810161) Mobile Node Miner protocol with stale-epoch protection & auto-claim threshold
 * 2. EVM JSON-RPC (eth_getWork / eth_submitWork / block header sync)
 * 3. Monero Daemon JSON-RPC (get_last_block_header)
 * 4. Stratum v1 TCP Pool Mining (mining.subscribe / mining.authorize / mining.notify / mining.submit)
 */
object NodeMiningEngine {

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json".toMediaType()
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _activeChain = MutableStateFlow(BuiltInChains.himexMainnet)
    val activeChain: StateFlow<ChainProfile> = _activeChain.asStateFlow()

    private val _telemetry = MutableStateFlow(MiningTelemetryState())
    val telemetry: StateFlow<MiningTelemetryState> = _telemetry.asStateFlow()

    private val _minerStats = MutableStateFlow(MinerStats())
    val minerStats: StateFlow<MinerStats> = _minerStats.asStateFlow()

    private val _logs = MutableStateFlow<List<NodeLogEntry>>(emptyList())
    val logs: StateFlow<List<NodeLogEntry>> = _logs.asStateFlow()

    @Volatile
    private var running = false
    private var miningJob: Job? = null
    private var telemetryJob: Job? = null
    private val logSeq = AtomicLong(0L)
    private val sessionTotalHashes = AtomicLong(0L)
    private var threadCounters: Array<AtomicLong> = emptyArray()
    private var sessionStartMs: Long = 0L
    private var lastLoggedHimexEpoch: String? = null

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun selectChain(
        chain: ChainProfile,
        beneficiaryAddress: String,
        resumeIfRunning: Boolean = true,
        threads: Int = 2,
        claimMode: ClaimMode = ClaimMode.MANUAL,
        workerName: String = "himex_mobile",
        autoClaimThresholdHmx: String = ""
    ) {
        val wasRunning = running
        if (wasRunning) {
            stopMining(logStop = false)
        }
        _activeChain.value = chain
        _minerStats.value = MinerStats()
        lastLoggedHimexEpoch = null
        _telemetry.update {
            it.copy(
                activeEpochOrBlock = "--",
                currentBlockReward = "--",
                targetDifficultyHex = "--",
                minerContract = "--",
                relayerEnabled = false,
                hashrateHistory = emptyList(),
                currentHashrateHs = 0.0,
                averageHashrateHs = 0.0
            )
        }
        appendLog(
            chain.symbol,
            LogLevel.INFO,
            "Switched active node chain to ${chain.name} (Chain ID ${chain.chainId}, ${chain.protocol.label})"
        )
        if (isWalletValidForChain(beneficiaryAddress, chain)) {
            refreshStatsAsync(chain, beneficiaryAddress)
        }
        if (wasRunning && resumeIfRunning && isWalletValidForChain(beneficiaryAddress, chain)) {
            startMining(chain, beneficiaryAddress, threads, claimMode, workerName, autoClaimThresholdHmx)
        }
    }

    fun isWalletValidForChain(address: String, chain: ChainProfile): Boolean {
        return when (chain.protocol) {
            ChainProtocol.HIMEX_POOL_V1,
            ChainProtocol.EVM_GETWORK_RPC -> Keccak256.isValidEvmAddress(address.trim())
            ChainProtocol.MONERO_DAEMON_RPC,
            ChainProtocol.STRATUM_V1_TCP -> Keccak256.isValidWalletAddress(address.trim(), allowAnyNonBlank = true)
        }
    }

    fun startMining(
        chain: ChainProfile,
        beneficiaryAddress: String,
        threads: Int,
        claimMode: ClaimMode,
        workerName: String = "himex_mobile",
        autoClaimThresholdHmx: String = ""
    ) {
        if (running) return
        val cleanAddress = beneficiaryAddress.trim()
        if (!isWalletValidForChain(cleanAddress, chain)) {
            val expected = if (chain.protocol == ChainProtocol.HIMEX_POOL_V1 || chain.protocol == ChainProtocol.EVM_GETWORK_RPC) {
                "42-char 0x EVM address"
            } else {
                "valid ${chain.symbol} payout address"
            }
            appendLog(chain.symbol, LogLevel.ERROR, "Invalid payout wallet. Configure a $expected first.")
            _telemetry.update { it.copy(status = MiningStatus.ERROR) }
            return
        }

        _activeChain.value = chain
        running = true
        lastLoggedHimexEpoch = null
        sessionTotalHashes.set(0L)
        val safeThreads = threads.coerceIn(1, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))
        threadCounters = Array(safeThreads) { AtomicLong(0L) }
        sessionStartMs = System.currentTimeMillis()

        _telemetry.value = MiningTelemetryState(
            status = MiningStatus.CONNECTING,
            isRunning = true,
            threadHashratesHs = List(safeThreads) { 0.0 }
        )

        appendLog(
            chain.symbol,
            LogLevel.INFO,
            "Starting ${chain.name} (ID ${chain.chainId}) node miner with $safeThreads threads | Mode: ${claimMode.wireValue}"
        )

        startTelemetryTicker(safeThreads)

        miningJob = engineScope.launch {
            while (running && isActive) {
                try {
                    when (chain.protocol) {
                        ChainProtocol.HIMEX_POOL_V1 -> runHimexMiningCycle(
                            chain = chain,
                            beneficiaryAddress = cleanAddress,
                            threads = safeThreads,
                            claimMode = claimMode,
                            autoClaimThresholdHmx = autoClaimThresholdHmx
                        )
                        ChainProtocol.EVM_GETWORK_RPC -> runEvmRpcMiningCycle(chain, cleanAddress, safeThreads)
                        ChainProtocol.MONERO_DAEMON_RPC -> runMoneroMiningCycle(chain, cleanAddress, safeThreads)
                        ChainProtocol.STRATUM_V1_TCP -> runStratumV1Cycle(chain, cleanAddress, workerName, safeThreads)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    break
                } catch (e: Exception) {
                    _telemetry.update { it.copy(status = MiningStatus.ERROR) }
                    appendLog(chain.symbol, LogLevel.ERROR, "Node error: ${e.message ?: "Connection failed"}")
                    delay(5_000)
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
        _telemetry.update {
            it.copy(
                status = MiningStatus.IDLE,
                isRunning = false,
                currentHashrateHs = 0.0,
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

                _telemetry.update { prev ->
                    val updatedHistory = (prev.hashrateHistory + HashrateSample(now, instantHs)).takeLast(60)
                    prev.copy(
                        currentHashrateHs = instantHs,
                        averageHashrateHs = avgHs,
                        peakHashrateHs = peak,
                        totalHashesSession = currentTotal,
                        uptimeSeconds = totalUptimeSec,
                        threadHashratesHs = perThreadHs,
                        hashrateHistory = updatedHistory
                    )
                }
            }
        }
    }

    private suspend fun runHimexMiningCycle(
        chain: ChainProfile,
        beneficiaryAddress: String,
        threads: Int,
        claimMode: ClaimMode,
        autoClaimThresholdHmx: String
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

        val relayerEnabled = cfg.optBoolean("relayerEnabled", false)
        val relayerAddress = cfg.optString("relayerAddress", "")
        val hashTargetAddress =
            if (claimMode == ClaimMode.MANUAL && relayerEnabled && relayerAddress.startsWith("0x")) {
                relayerAddress
            } else {
                beneficiaryAddress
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

        _telemetry.update {
            it.copy(
                status = MiningStatus.MINING,
                activeEpochOrBlock = "Epoch #$epoch",
                currentBlockReward = "$reward ${chain.symbol}",
                targetDifficultyHex = "0x${target.toString(16).take(12)}...",
                minerContract = minerContract,
                relayerEnabled = relayerEnabled,
                latencyMs = latency
            )
        }

        if (lastLoggedHimexEpoch != epoch) {
            lastLoggedHimexEpoch = epoch
            appendLog(
                chain.symbol,
                LogLevel.INFO,
                "Mining Epoch #$epoch (${claimMode.wireValue} mode) | Reward: $reward ${chain.symbol} | RTT ${latency}ms"
            )
        }

        // Poll fresh epoch config every 15s if not solved yet so we never waste hashes on a stale challenge
        val winnerNonce = mineParallel84(
            challengeHex = challengeHex,
            hashAddress = hashTargetAddress,
            target = target,
            threads = threads,
            algorithm = chain.algorithm,
            maxDurationMs = 15_000L
        )

        if (winnerNonce != null && running) {
            _telemetry.update { it.copy(sharesFound = it.sharesFound + 1) }
            appendLog(chain.symbol, LogLevel.SUCCESS, "Found valid PoW nonce=$winnerNonce! Submitting...")
            val res = withContext(Dispatchers.IO) {
                submitHimexSolution(
                    baseUrl = baseUrl,
                    beneficiary = beneficiaryAddress,
                    nonce = winnerNonce.toString(),
                    poolAddress = minerContract,
                    mode = claimMode.wireValue
                )
            }
            if (claimMode == ClaimMode.MANUAL && res.optBoolean("credited", false)) {
                val creditedAmount = res.optString("rewardHmx", reward)
                val pendingStr = res.optString("pendingRewardHmx", "0")
                _telemetry.update { it.copy(sharesAccepted = it.sharesAccepted + 1) }
                appendLog(
                    chain.symbol,
                    LogLevel.SUCCESS,
                    "REAL REWARD CREDITED +$creditedAmount ${chain.symbol} | Pending Claimable: $pendingStr ${chain.symbol}"
                )
                refreshStatsAsync(chain, beneficiaryAddress)

                // Check Auto-Claim Threshold
                val thresholdDec = autoClaimThresholdHmx.toBigDecimalOrNull()
                val pendingDec = pendingStr.toBigDecimalOrNull()
                if (thresholdDec != null && thresholdDec > BigDecimal.ZERO &&
                    pendingDec != null && pendingDec >= thresholdDec
                ) {
                    appendLog(
                        chain.symbol,
                        LogLevel.INFO,
                        "Pending $pendingStr >= auto-claim threshold $thresholdDec ${chain.symbol}. Claiming to wallet..."
                    )
                    claimPendingRewards(chain, beneficiaryAddress, null)
                }
            } else if (res.has("txHash") || res.optBoolean("success", false)) {
                _telemetry.update { it.copy(sharesAccepted = it.sharesAccepted + 1) }
                val tx = res.optString("txHash", res.optString("message", "Submitted"))
                appendLog(chain.symbol, LogLevel.SUCCESS, "REAL REWARD SENT! Tx: $tx")
                refreshStatsAsync(chain, beneficiaryAddress)
            } else {
                _telemetry.update { it.copy(sharesRejected = it.sharesRejected + 1) }
                val errMsg = res.optString("error", res.optString("message", res.toString()))
                appendLog(chain.symbol, LogLevel.WARN, "Submission response: $errMsg")
            }
            lastLoggedHimexEpoch = null
        }
    }

    private suspend fun runEvmRpcMiningCycle(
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
        if (workArray != null && workArray.length() >= 3) {
            val headerHex = workArray.getString(0)
            val targetHex = workArray.getString(2)
            val target = BigInteger(targetHex.removePrefix("0x"), 16)

            val blockRes = withContext(Dispatchers.IO) {
                postJsonRpc(rpcUrl, "eth_blockNumber", JSONArray())
            }
            val blockNumHex = blockRes.optString("result", "0x0")
            val blockNum = runCatching { BigInteger(blockNumHex.removePrefix("0x"), 16).toString() }.getOrDefault("--")

            _telemetry.update {
                it.copy(
                    status = MiningStatus.MINING,
                    activeEpochOrBlock = "Block #$blockNum",
                    currentBlockReward = "PoW Native",
                    targetDifficultyHex = targetHex.take(14) + "...",
                    minerContract = "RPC eth_getWork",
                    relayerEnabled = false,
                    latencyMs = latency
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
        } else {
            val blockObjRes = withContext(Dispatchers.IO) {
                postJsonRpc(
                    rpcUrl,
                    "eth_getBlockByNumber",
                    JSONArray().put("latest").put(false)
                )
            }
            val blockResult = blockObjRes.optJSONObject("result")
            if (blockResult == null) {
                val err = blockObjRes.optJSONObject("error")?.optString("message")
                    ?: workResponse.optJSONObject("error")?.optString("message")
                    ?: "RPC unreachable"
                _telemetry.update { it.copy(status = MiningStatus.ERROR, latencyMs = latency) }
                appendLog(chain.symbol, LogLevel.ERROR, "RPC error: $err")
                delay(5_000)
                return
            }

            val blockHash = blockResult.optString("hash", "0x" + "0".repeat(64))
            val blockNumHex = blockResult.optString("number", "0x0")
            val blockNum = runCatching { BigInteger(blockNumHex.removePrefix("0x"), 16).toString() }.getOrDefault("--")
            val diffHex = blockResult.optString("difficulty", "0x1")
            val shareTarget = BigInteger("00000fffffffffffffffffffffffffffffffffffffffffffffffffffffffffff", 16)

            _telemetry.update {
                it.copy(
                    status = MiningStatus.MINING,
                    activeEpochOrBlock = "Block #$blockNum",
                    currentBlockReward = "Read-Only RPC",
                    targetDifficultyHex = diffHex.take(14),
                    minerContract = "No eth_getWork (Add Pool)",
                    relayerEnabled = false,
                    latencyMs = latency
                )
            }
            appendLog(
                chain.symbol,
                LogLevel.WARN,
                "${chain.name} Block #$blockNum synced (${latency}ms). Public RPC is read-only; edit endpoint to an eth_getWork node or Stratum pool for real ${chain.symbol} payouts."
            )
            refreshStatsAsync(chain, beneficiaryAddress)

            val shareNonce = mineParallel84(
                challengeHex = blockHash,
                hashAddress = beneficiaryAddress,
                target = shareTarget,
                threads = threads,
                algorithm = chain.algorithm,
                maxDurationMs = 15_000L
            )
            if (shareNonce != null && running) {
                _telemetry.update { it.copy(sharesFound = it.sharesFound + 1) }
                appendLog(
                    chain.symbol,
                    LogLevel.INFO,
                    "Local PoW hash matched on Block #$blockNum (nonce=$shareNonce)."
                )
            }
        }
    }

    private suspend fun runMoneroMiningCycle(
        chain: ChainProfile,
        beneficiaryAddress: String,
        threads: Int
    ) {
        val rpcUrl = chain.endpointUrl.trim()
        val t0 = System.currentTimeMillis()
        val headerRes = withContext(Dispatchers.IO) {
            postJsonRpcObjectParams(rpcUrl, "get_last_block_header", JSONObject())
        }
        val latency = System.currentTimeMillis() - t0
        val header = headerRes.optJSONObject("result")?.optJSONObject("block_header")
        if (header == null) {
            val err = headerRes.optJSONObject("error")?.optString("message") ?: "Monero RPC unreachable"
            _telemetry.update { it.copy(status = MiningStatus.ERROR, latencyMs = latency) }
            appendLog(chain.symbol, LogLevel.ERROR, "Monero node error: $err")
            delay(5_000)
            return
        }

        val height = header.optLong("height", 0L)
        val blockHash = header.optString("hash", "0".repeat(64))
        val diff = header.optLong("difficulty", 0L)
        val rewardAtomic = header.optLong("reward", 0L)
        val rewardXmr = BigDecimal(rewardAtomic)
            .divide(BigDecimal("1000000000000"), 4, RoundingMode.DOWN)
            .toPlainString()

        val shareTarget = BigInteger("00000fffffffffffffffffffffffffffffffffffffffffffffffffffffffffff", 16)

        _telemetry.update {
            it.copy(
                status = MiningStatus.MINING,
                activeEpochOrBlock = "Block #$height",
                currentBlockReward = "$rewardXmr XMR",
                targetDifficultyHex = "Diff $diff",
                minerContract = "Monero JSON-RPC",
                relayerEnabled = false,
                latencyMs = latency
            )
        }
        appendLog(
            chain.symbol,
            LogLevel.INFO,
            "Synced Monero Block #$height | Reward: $rewardXmr XMR | Diff: $diff | RTT ${latency}ms"
        )

        val shareNonce = mineParallel84(
            challengeHex = blockHash,
            hashAddress = beneficiaryAddress,
            target = shareTarget,
            threads = threads,
            algorithm = chain.algorithm,
            maxDurationMs = 15_000L
        )
        if (shareNonce != null && running) {
            _telemetry.update { it.copy(sharesFound = it.sharesFound + 1) }
            appendLog(
                chain.symbol,
                LogLevel.INFO,
                "Monero Block #$height local PoW share hashed (nonce=$shareNonce)."
            )
        }
    }

    /**
     * Real Stratum v1 TCP Pool Mining Client:
     * Connects to stratum+tcp://host:port, subscribes, authorizes wallet.worker,
     * receives mining.set_difficulty & mining.notify jobs, hashes 80-byte headers,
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
        socket.connect(InetSocketAddress(host, port), 15_000)
        socket.soTimeout = 30_000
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

            val fullUser = if (workerName.isBlank()) beneficiaryAddress else "$beneficiaryAddress.$workerName"
            sendJson(
                JSONObject()
                    .put("id", authId)
                    .put("method", "mining.authorize")
                    .put("params", JSONArray().put(fullUser).put("x"))
            )

            appendLog(chain.symbol, LogLevel.INFO, "Connected Stratum TCP $host:$port (${latency}ms). Authorizing $fullUser...")

            var extraNonce1 = ""
            var extraNonce2Size = 4
            var currentDifficulty = 1.0
            var activeMiningJob: Job? = null

            while (running && isActive) {
                val line = reader.readLine() ?: throw IllegalStateException("Stratum connection closed by pool")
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
                        appendLog(chain.symbol, LogLevel.SUCCESS, "Stratum worker authorized on $host:$port!")
                    } else {
                        val err = msg.opt("error")?.toString() ?: "Authorization rejected"
                        appendLog(chain.symbol, LogLevel.WARN, "Stratum auth: $err")
                    }
                } else if (id >= 10) {
                    val accepted = msg.optBoolean("result", false)
                    if (accepted) {
                        _telemetry.update { it.copy(sharesAccepted = it.sharesAccepted + 1) }
                        appendLog(chain.symbol, LogLevel.SUCCESS, "Stratum SHARE ACCEPTED by pool! (#$id)")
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

                        _telemetry.update {
                            it.copy(
                                status = MiningStatus.MINING,
                                activeEpochOrBlock = "Job $jobId",
                                currentBlockReward = "Stratum Pool",
                                targetDifficultyHex = "Diff $currentDifficulty",
                                minerContract = "$host:$port",
                                latencyMs = latency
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
                                jobId = jobId,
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
                                    sendJson(
                                        JSONObject()
                                            .put("id", submitId)
                                            .put("method", "mining.submit")
                                            .put("params", submitParams)
                                    )
                                }
                            )
                        }
                    }
                }
            }
            activeMiningJob?.cancel()
        }
    }

    private suspend fun mineStratumJob(
        chain: ChainProfile,
        jobId: String,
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
            .divide(BigDecimal.valueOf(difficulty.coerceAtLeast(0.0001)), 0, RoundingMode.DOWN)
            .toBigInteger()
        val target32 = Keccak256.bigIntToTarget32(target)

        val jobs = (0 until threads).map { t ->
            launch(Dispatchers.Default) {
                val en2Bytes = ByteArray(extraNonce2Size)
                en2Bytes[0] = (t and 0xFF).toByte()
                val en2Hex = Keccak256.bytesToHex(en2Bytes, withPrefix = false)

                val coinbaseBytes = Keccak256.hexStringToByteArray(coinb1 + extraNonce1 + en2Hex + coinb2)
                val sha = MessageDigest.getInstance("SHA-256")
                var merkleRoot = ByteArray(32)
                Keccak256.doubleSha256Into(coinbaseBytes, coinbaseBytes.size, merkleRoot, sha)

                val branchBuf = ByteArray(64)
                for (i in 0 until merkleBranch.length()) {
                    val branchBytes = Keccak256.hexToFixedBytes(merkleBranch.getString(i), 32)
                    System.arraycopy(merkleRoot, 0, branchBuf, 0, 32)
                    System.arraycopy(branchBytes, 0, branchBuf, 32, 32)
                    Keccak256.doubleSha256Into(branchBuf, 64, merkleRoot, sha)
                }

                // 80-byte Stratum block header
                val header = ByteArray(80)
                val verBytes = Keccak256.hexToFixedBytes(versionHex, 4).reversedArray()
                val prevBytes = Keccak256.hexToFixedBytes(prevHash, 32)
                val ntimeBytes = Keccak256.hexToFixedBytes(ntimeHex, 4).reversedArray()
                val nbitsBytes = Keccak256.hexToFixedBytes(nbitsHex, 4).reversedArray()

                System.arraycopy(verBytes, 0, header, 0, 4)
                System.arraycopy(prevBytes, 0, header, 4, 32)
                System.arraycopy(merkleRoot, 0, header, 36, 32)
                System.arraycopy(ntimeBytes, 0, header, 68, 4)
                System.arraycopy(nbitsBytes, 0, header, 72, 4)

                val digestOut = ByteArray(32)
                val scratch = Keccak256.Scratch()
                var nonce = Random.nextInt().toLong() and 0xFFFFFFFFL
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

                    // Stratum compares little-endian digest reversed to big-endian against target32
                    val reversedDigest = digestOut.reversedArray()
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

    /**
     * Exact 84-byte packed PoW solver matching HimexMobileNodeMiner:
     * [0..31]  = challengeNumber (32 bytes)
     * [32..51] = hashTargetAddress (20 bytes)
     * [52..83] = nonce (32-byte big-endian unsigned integer)
     */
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
        engineScope.launch {
            _minerStats.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val updated = withContext(Dispatchers.IO) {
                    when (chain.protocol) {
                        ChainProtocol.HIMEX_POOL_V1 -> fetchHimexStats(chain.endpointUrl.trimEnd('/'), beneficiaryAddress.trim())
                        ChainProtocol.EVM_GETWORK_RPC -> fetchEvmBalanceStats(chain.endpointUrl.trim(), beneficiaryAddress.trim())
                        ChainProtocol.MONERO_DAEMON_RPC -> MinerStats(
                            pendingReward = "0.0000",
                            totalClaimed = "0.0000",
                            walletBalance = "Daemon Sync",
                            lastUpdatedMs = System.currentTimeMillis(),
                            isLoading = false
                        )
                        ChainProtocol.STRATUM_V1_TCP -> MinerStats(
                            pendingReward = "Pool Tracked",
                            totalClaimed = "--",
                            walletBalance = "Stratum Live",
                            lastUpdatedMs = System.currentTimeMillis(),
                            isLoading = false
                        )
                    }
                }
                _minerStats.value = updated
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

    suspend fun claimPendingRewards(
        chain: ChainProfile,
        beneficiaryAddress: String,
        amountHmx: String? = null
    ): Result<String> {
        if (chain.protocol != ChainProtocol.HIMEX_POOL_V1) {
            return Result.failure(IllegalStateException("Direct /mining/claim is supported on HIMEX Pool v1 chains."))
        }
        if (!Keccak256.isValidEvmAddress(beneficiaryAddress.trim())) {
            return Result.failure(IllegalArgumentException("Enter a valid 0x wallet address first."))
        }
        return withContext(Dispatchers.IO) {
            try {
                val baseUrl = chain.endpointUrl.trimEnd('/')
                val bodyJson = JSONObject().put("beneficiary", beneficiaryAddress.trim())
                if (!amountHmx.isNullOrBlank()) {
                    bodyJson.put("amountHmx", amountHmx.trim())
                }
                val req = Request.Builder()
                    .url("$baseUrl/mining/claim")
                    .post(bodyJson.toString().toRequestBody(jsonMediaType))
                    .build()

                val resJson = http.newCall(req).execute().use { res ->
                    val raw = res.body?.string().orEmpty()
                    val parsed = runCatching { JSONObject(raw) }.getOrElse {
                        JSONObject().put("error", "HTTP ${res.code}: ${raw.take(120)}")
                    }
                    if (!res.isSuccessful && !parsed.has("error")) {
                        parsed.put("error", "HTTP ${res.code}")
                    }
                    parsed
                }
                if (resJson.has("error") && !resJson.optBoolean("success", false)) {
                    val err = resJson.optString("error", "Claim failed")
                    appendLog(chain.symbol, LogLevel.ERROR, "Claim failed: $err")
                    Result.failure(IllegalStateException(err))
                } else {
                    val tx = resJson.optString("txHash", resJson.optString("message", "Claim submitted"))
                    appendLog(chain.symbol, LogLevel.SUCCESS, "Claim dispatched on-chain: $tx")
                    refreshStatsAsync(chain, beneficiaryAddress)
                    Result.success(tx)
                }
            } catch (e: Exception) {
                appendLog(chain.symbol, LogLevel.ERROR, "Claim error: ${e.message}")
                Result.failure(e)
            }
        }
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
                        detail = if (ready) "Real Rewards Ready • Epoch #$epoch • $reward ${chain.symbol}" else "Pool Paused • Epoch #$epoch"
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
                ChainProtocol.MONERO_DAEMON_RPC -> {
                    val res = postJsonRpcObjectParams(chain.endpointUrl.trim(), "get_last_block_header", JSONObject())
                    val rtt = System.currentTimeMillis() - t0
                    val header = res.optJSONObject("result")?.optJSONObject("block_header")
                    if (header != null) {
                        val height = header.optLong("height", 0L)
                        ChainProbeResult(
                            chainId = chain.id,
                            online = true,
                            latencyMs = rtt,
                            detail = "Monero Online • Block #$height"
                        )
                    } else {
                        val err = res.optJSONObject("error")?.optString("message") ?: "Invalid Monero RPC"
                        ChainProbeResult(chain.id, online = false, latencyMs = rtt, detail = err)
                    }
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
                        detail = "Stratum TCP Online • $host:$port"
                    )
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

    private fun postJsonRpcObjectParams(rpcUrl: String, method: String, params: JSONObject): JSONObject {
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", "0")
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
