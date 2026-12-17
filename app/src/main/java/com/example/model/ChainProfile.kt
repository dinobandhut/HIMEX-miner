package com.example.model

enum class ChainProtocol(val label: String, val description: String) {
    HIMEX_POOL_V1(
        label = "HIMEX Pool API v1",
        description = "Native HTTP /mining/config, 84-byte Keccak-256 PoW, /mining/submit & /mining/claim"
    ),
    EVM_GETWORK_RPC(
        label = "EVM JSON-RPC (eth_getWork)",
        description = "Standard EVM JSON-RPC (eth_getWork / eth_submitWork / eth_getBlockByNumber)"
    ),
    MONERO_DAEMON_RPC(
        label = "Monero Daemon JSON-RPC",
        description = "CryptoNote / Monero JSON-RPC (get_last_block_header / get_block_template)"
    ),
    STRATUM_V1_TCP(
        label = "Stratum v1 Pool (TCP)",
        description = "Direct stratum+tcp:// pool mining (mining.subscribe / authorize / submit)"
    )
}

enum class HashAlgorithm(val label: String) {
    KECCAK_256("Keccak-256"),
    DOUBLE_SHA256("Double SHA-256")
}

enum class ClaimMode(val wireValue: String, val displayLabel: String) {
    MANUAL("manual", "Manual Claim"),
    AUTO("auto", "Auto Per Block")
}

data class ChainProfile(
    val id: String,
    val name: String,
    val chainId: Long,
    val symbol: String,
    val endpointUrl: String,
    val explorerUrl: String = "",
    val protocol: ChainProtocol,
    val algorithm: HashAlgorithm = HashAlgorithm.KECCAK_256,
    val isCompulsoryNative: Boolean = false,
    val accentHex: Long = 0xFF00E5FF
)

object BuiltInChains {
    const val HIMEX_MAINNET_ID = "himex-810161"

    val himexMainnet = ChainProfile(
        id = HIMEX_MAINNET_ID,
        name = "HIMEX Smart Chain",
        chainId = 810161L,
        symbol = "HMX",
        endpointUrl = "https://explorerhimex.duckdns.org/api/v1",
        explorerUrl = "https://explorerhimex.duckdns.org",
        protocol = ChainProtocol.HIMEX_POOL_V1,
        algorithm = HashAlgorithm.KECCAK_256,
        isCompulsoryNative = true,
        accentHex = 0xFF00E5FF
    )

    val defaults: List<ChainProfile> = listOf(
        himexMainnet,
        ChainProfile(
            id = "himex-testnet-810162",
            name = "HIMEX DevNet / Mirror",
            chainId = 810162L,
            symbol = "tHMX",
            endpointUrl = "https://explorerhimex.duckdns.org/api/v1",
            explorerUrl = "https://explorerhimex.duckdns.org",
            protocol = ChainProtocol.HIMEX_POOL_V1,
            algorithm = HashAlgorithm.KECCAK_256,
            isCompulsoryNative = false,
            accentHex = 0xFF10B981
        ),
        ChainProfile(
            id = "bnb-smart-chain-56",
            name = "BNB Smart Chain",
            chainId = 56L,
            symbol = "BNB",
            endpointUrl = "https://bsc-dataseed.binance.org",
            explorerUrl = "https://bscscan.com",
            protocol = ChainProtocol.EVM_GETWORK_RPC,
            algorithm = HashAlgorithm.KECCAK_256,
            isCompulsoryNative = false,
            accentHex = 0xFFF0B90B
        ),
        ChainProfile(
            id = "polygon-pos-137",
            name = "Polygon PoS",
            chainId = 137L,
            symbol = "POL",
            endpointUrl = "https://polygon-bor-rpc.publicnode.com",
            explorerUrl = "https://polygonscan.com",
            protocol = ChainProtocol.EVM_GETWORK_RPC,
            algorithm = HashAlgorithm.KECCAK_256,
            isCompulsoryNative = false,
            accentHex = 0xFF8247E5
        ),
        ChainProfile(
            id = "moonriver-1285",
            name = "Moonriver",
            chainId = 1285L,
            symbol = "MOVR",
            endpointUrl = "https://rpc.api.moonriver.moonbeam.network",
            explorerUrl = "https://moonriver.moonscan.io",
            protocol = ChainProtocol.EVM_GETWORK_RPC,
            algorithm = HashAlgorithm.KECCAK_256,
            isCompulsoryNative = false,
            accentHex = 0xFF53CBC9
        ),
        ChainProfile(
            id = "monero-xmr-mainnet",
            name = "Monero (XMR Node)",
            chainId = 18089L,
            symbol = "XMR",
            endpointUrl = "https://xmr.nodely.dev:18089/json_rpc",
            explorerUrl = "https://xmrchain.net",
            protocol = ChainProtocol.MONERO_DAEMON_RPC,
            algorithm = HashAlgorithm.KECCAK_256,
            isCompulsoryNative = false,
            accentHex = 0xFFFF6600
        ),
        ChainProfile(
            id = "ethereum-mainnet-1",
            name = "Ethereum Mainnet",
            chainId = 1L,
            symbol = "ETH",
            endpointUrl = "https://ethereum-rpc.publicnode.com",
            explorerUrl = "https://etherscan.io",
            protocol = ChainProtocol.EVM_GETWORK_RPC,
            algorithm = HashAlgorithm.KECCAK_256,
            isCompulsoryNative = false,
            accentHex = 0xFF627EEA
        ),
        ChainProfile(
            id = "avalanche-c-43114",
            name = "Avalanche C-Chain",
            chainId = 43114L,
            symbol = "AVAX",
            endpointUrl = "https://api.avax.network/ext/bc/C/rpc",
            explorerUrl = "https://snowtrace.io",
            protocol = ChainProtocol.EVM_GETWORK_RPC,
            algorithm = HashAlgorithm.KECCAK_256,
            isCompulsoryNative = false,
            accentHex = 0xFFE84142
        ),
        ChainProfile(
            id = "arbitrum-one-42161",
            name = "Arbitrum One",
            chainId = 42161L,
            symbol = "ARB",
            endpointUrl = "https://arb1.arbitrum.io/rpc",
            explorerUrl = "https://arbiscan.io",
            protocol = ChainProtocol.EVM_GETWORK_RPC,
            algorithm = HashAlgorithm.KECCAK_256,
            isCompulsoryNative = false,
            accentHex = 0xFF28A0F0
        ),
        ChainProfile(
            id = "base-mainnet-8453",
            name = "Base Mainnet",
            chainId = 8453L,
            symbol = "ETH",
            endpointUrl = "https://mainnet.base.org",
            explorerUrl = "https://basescan.org",
            protocol = ChainProtocol.EVM_GETWORK_RPC,
            algorithm = HashAlgorithm.KECCAK_256,
            isCompulsoryNative = false,
            accentHex = 0xFF3B82F6
        ),
        ChainProfile(
            id = "etc-mainnet-61",
            name = "Ethereum Classic (PoW RPC)",
            chainId = 61L,
            symbol = "ETC",
            endpointUrl = "https://etc.rivet.link",
            explorerUrl = "https://blockscout.com/etc/mainnet",
            protocol = ChainProtocol.EVM_GETWORK_RPC,
            algorithm = HashAlgorithm.KECCAK_256,
            isCompulsoryNative = false,
            accentHex = 0xFF34D399
        ),
        ChainProfile(
            id = "ethw-mainnet-10001",
            name = "EthereumPoW (ETHW RPC)",
            chainId = 10001L,
            symbol = "ETHW",
            endpointUrl = "https://mainnet.ethereumpow.org",
            explorerUrl = "https://www.oklink.com/ethw",
            protocol = ChainProtocol.EVM_GETWORK_RPC,
            algorithm = HashAlgorithm.KECCAK_256,
            isCompulsoryNative = false,
            accentHex = 0xFFF59E0B
        )
    )
}

enum class MiningStatus(val label: String) {
    IDLE("STANDBY"),
    CONNECTING("SYNCING POOL"),
    MINING("MINING ACTIVE"),
    PAUSED_POOL("POOL PAUSED"),
    ERROR("NODE ERROR")
}

data class MinerStats(
    val pendingReward: String = "0.0000",
    val totalClaimed: String = "0.0000",
    val walletBalance: String = "0.0000",
    val lastUpdatedMs: Long = 0L,
    val isLoading: Boolean = false,
    val errorMessage: String? = null
)

data class HashrateSample(
    val timestampMs: Long,
    val hashesPerSec: Double
)

enum class LogLevel {
    INFO,
    SUCCESS,
    WARN,
    ERROR
}

data class NodeLogEntry(
    val id: Long,
    val timestamp: String,
    val chainSymbol: String,
    val level: LogLevel,
    val message: String
)

data class ChainProbeResult(
    val chainId: String,
    val online: Boolean,
    val latencyMs: Long,
    val detail: String
)

data class MiningTelemetryState(
    val status: MiningStatus = MiningStatus.IDLE,
    val isRunning: Boolean = false,
    val currentHashrateHs: Double = 0.0,
    val averageHashrateHs: Double = 0.0,
    val peakHashrateHs: Double = 0.0,
    val totalHashesSession: Long = 0L,
    val sharesFound: Int = 0,
    val sharesAccepted: Int = 0,
    val sharesRejected: Int = 0,
    val activeEpochOrBlock: String = "--",
    val currentBlockReward: String = "--",
    val targetDifficultyHex: String = "--",
    val minerContract: String = "--",
    val relayerEnabled: Boolean = false,
    val uptimeSeconds: Long = 0L,
    val latencyMs: Long = 0L,
    val threadHashratesHs: List<Double> = emptyList(),
    val hashrateHistory: List<HashrateSample> = emptyList()
)
