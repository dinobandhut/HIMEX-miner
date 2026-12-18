package com.example.model

enum class ChainProtocol(val label: String, val description: String) {
    HIMEX_POOL_V1(
        label = "HIMEX Pool API v1",
        description = "Native HTTP /mining/config, 84-byte Keccak-256 PoW, /mining/submit & /mining/claim"
    ),
    STRATUM_V1_TCP(
        label = "Stratum v1 Pool (TCP)",
        description = "Direct stratum+tcp:// pool mining (mining.subscribe / authorize / submit)"
    ),
    EVM_GETWORK_RPC(
        label = "EVM JSON-RPC (eth_getWork)",
        description = "Standard EVM PoW JSON-RPC (eth_getWork / eth_submitWork)"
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

enum class WalletAddressKind(val hint: String) {
    EVM_0X("42-char 0x EVM address"),
    BTC_BECH32_OR_BASE58("Bitcoin address (bc1..., 1..., or 3...)"),
    MONERO_XMR("Monero XMR address (4... or 8..., 95/106 chars)"),
    COIN_SPECIFIC("Valid native coin payout address")
}

data class ChainProfile(
    val id: String,
    val name: String,
    val chainId: Long,
    val symbol: String,
    val endpointUrl: String,
    val explorerUrl: String = "",
    val statsApiUrl: String = "",
    val payoutDashboardUrl: String = "",
    val stratumPassword: String = "x",
    val walletKind: WalletAddressKind = WalletAddressKind.EVM_0X,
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
        statsApiUrl = "https://explorerhimex.duckdns.org/api/v1/mining/miner/",
        payoutDashboardUrl = "https://explorerhimex.duckdns.org",
        stratumPassword = "x",
        walletKind = WalletAddressKind.EVM_0X,
        protocol = ChainProtocol.HIMEX_POOL_V1,
        algorithm = HashAlgorithm.KECCAK_256,
        isCompulsoryNative = true,
        accentHex = 0xFF00E5FF
    )

    /**
     * Strictly real PoW-mineable and payout/claim-capable networks:
     * - HIMEX Smart Chain (810161) via native Keccak-256 Pool API v1 (/mining/submit + /mining/claim)
     * - Real Stratum v1 Double-SHA256 pools with live wallet stats & automatic/threshold payouts
     */
    val defaults: List<ChainProfile> = listOf(
        himexMainnet,
        ChainProfile(
            id = "btc-public-pool-pplns",
            name = "Bitcoin (Public Pool PPLNS)",
            chainId = 0L,
            symbol = "BTC",
            endpointUrl = "stratum+tcp://public-pool.io:13333",
            explorerUrl = "https://mempool.space",
            statsApiUrl = "https://public-pool.io:40557/api/client/",
            payoutDashboardUrl = "https://web.public-pool.io",
            stratumPassword = "x",
            walletKind = WalletAddressKind.BTC_BECH32_OR_BASE58,
            protocol = ChainProtocol.STRATUM_V1_TCP,
            algorithm = HashAlgorithm.DOUBLE_SHA256,
            isCompulsoryNative = false,
            accentHex = 0xFFF7931A
        ),
        ChainProfile(
            id = "btc-ckpool-solo",
            name = "Bitcoin Solo (CKPool)",
            chainId = 0L,
            symbol = "BTC",
            endpointUrl = "stratum+tcp://solo.ckpool.org:3333",
            explorerUrl = "https://mempool.space",
            statsApiUrl = "",
            payoutDashboardUrl = "https://stats.ckpool.org",
            stratumPassword = "x",
            walletKind = WalletAddressKind.BTC_BECH32_OR_BASE58,
            protocol = ChainProtocol.STRATUM_V1_TCP,
            algorithm = HashAlgorithm.DOUBLE_SHA256,
            isCompulsoryNative = false,
            accentHex = 0xFFF59E0B
        ),
        ChainProfile(
            id = "bnb-zergpool-sha256",
            name = "BNB Smart Chain (Zergpool)",
            chainId = 56L,
            symbol = "BNB",
            endpointUrl = "stratum+tcp://sha256.mine.zergpool.com:3333",
            explorerUrl = "https://bscscan.com",
            statsApiUrl = "https://zergpool.com/api/wallet?address=",
            payoutDashboardUrl = "https://zergpool.com/?address=",
            stratumPassword = "c=BNB",
            walletKind = WalletAddressKind.EVM_0X,
            protocol = ChainProtocol.STRATUM_V1_TCP,
            algorithm = HashAlgorithm.DOUBLE_SHA256,
            isCompulsoryNative = false,
            accentHex = 0xFFF0B90B
        ),
        ChainProfile(
            id = "polygon-zergpool-sha256",
            name = "Polygon (Zergpool)",
            chainId = 137L,
            symbol = "MATIC",
            endpointUrl = "stratum+tcp://sha256.mine.zergpool.com:3333",
            explorerUrl = "https://polygonscan.com",
            statsApiUrl = "https://zergpool.com/api/wallet?address=",
            payoutDashboardUrl = "https://zergpool.com/?address=",
            stratumPassword = "c=MATIC",
            walletKind = WalletAddressKind.EVM_0X,
            protocol = ChainProtocol.STRATUM_V1_TCP,
            algorithm = HashAlgorithm.DOUBLE_SHA256,
            isCompulsoryNative = false,
            accentHex = 0xFF8247E5
        ),
        ChainProfile(
            id = "dgb-zergpool-sha256",
            name = "DigiByte (Zergpool SHA-256)",
            chainId = 20L,
            symbol = "DGB",
            endpointUrl = "stratum+tcp://sha256.mine.zergpool.com:3333",
            explorerUrl = "https://digiexplorer.info",
            statsApiUrl = "https://zergpool.com/api/wallet?address=",
            payoutDashboardUrl = "https://zergpool.com/?address=",
            stratumPassword = "c=DGB",
            walletKind = WalletAddressKind.COIN_SPECIFIC,
            protocol = ChainProtocol.STRATUM_V1_TCP,
            algorithm = HashAlgorithm.DOUBLE_SHA256,
            isCompulsoryNative = false,
            accentHex = 0xFF0066CC
        ),
        ChainProfile(
            id = "bch-zergpool-sha256",
            name = "Bitcoin Cash (Zergpool)",
            chainId = 145L,
            symbol = "BCH",
            endpointUrl = "stratum+tcp://sha256.mine.zergpool.com:3333",
            explorerUrl = "https://blockchair.com/bitcoin-cash",
            statsApiUrl = "https://zergpool.com/api/wallet?address=",
            payoutDashboardUrl = "https://zergpool.com/?address=",
            stratumPassword = "c=BCH",
            walletKind = WalletAddressKind.COIN_SPECIFIC,
            protocol = ChainProtocol.STRATUM_V1_TCP,
            algorithm = HashAlgorithm.DOUBLE_SHA256,
            isCompulsoryNative = false,
            accentHex = 0xFF0AC18E
        ),
        ChainProfile(
            id = "ltc-zergpool-sha256",
            name = "Litecoin (Zergpool)",
            chainId = 2L,
            symbol = "LTC",
            endpointUrl = "stratum+tcp://sha256.mine.zergpool.com:3333",
            explorerUrl = "https://blockchair.com/litecoin",
            statsApiUrl = "https://zergpool.com/api/wallet?address=",
            payoutDashboardUrl = "https://zergpool.com/?address=",
            stratumPassword = "c=LTC",
            walletKind = WalletAddressKind.COIN_SPECIFIC,
            protocol = ChainProtocol.STRATUM_V1_TCP,
            algorithm = HashAlgorithm.DOUBLE_SHA256,
            isCompulsoryNative = false,
            accentHex = 0xFF345D9D
        ),
        ChainProfile(
            id = "doge-zpool-sha256",
            name = "Dogecoin (Zpool)",
            chainId = 3L,
            symbol = "DOGE",
            endpointUrl = "stratum+tcp://sha256.mine.zpool.ca:3333",
            explorerUrl = "https://dogechain.info",
            statsApiUrl = "https://zpool.ca/api/wallet?address=",
            payoutDashboardUrl = "https://zpool.ca/?address=",
            stratumPassword = "c=DOGE",
            walletKind = WalletAddressKind.COIN_SPECIFIC,
            protocol = ChainProtocol.STRATUM_V1_TCP,
            algorithm = HashAlgorithm.DOUBLE_SHA256,
            isCompulsoryNative = false,
            accentHex = 0xFFC2A633
        ),
        ChainProfile(
            id = "xmr-zergpool-sha256",
            name = "Monero (Zergpool)",
            chainId = 0L,
            symbol = "XMR",
            endpointUrl = "stratum+tcp://sha256.mine.zergpool.com:3333",
            explorerUrl = "https://xmrchain.net",
            statsApiUrl = "https://zergpool.com/api/wallet?address=",
            payoutDashboardUrl = "https://zergpool.com/?address=",
            stratumPassword = "c=XMR",
            walletKind = WalletAddressKind.MONERO_XMR,
            protocol = ChainProtocol.STRATUM_V1_TCP,
            algorithm = HashAlgorithm.DOUBLE_SHA256,
            isCompulsoryNative = false,
            accentHex = 0xFFFF6600
        ),
        ChainProfile(
            id = "xmr-zpool-sha256",
            name = "Monero (Zpool)",
            chainId = 0L,
            symbol = "XMR",
            endpointUrl = "stratum+tcp://sha256.mine.zpool.ca:3333",
            explorerUrl = "https://xmrchain.net",
            statsApiUrl = "https://zpool.ca/api/wallet?address=",
            payoutDashboardUrl = "https://zpool.ca/?address=",
            stratumPassword = "c=XMR",
            walletKind = WalletAddressKind.MONERO_XMR,
            protocol = ChainProtocol.STRATUM_V1_TCP,
            algorithm = HashAlgorithm.DOUBLE_SHA256,
            isCompulsoryNative = false,
            accentHex = 0xFFFF8C1A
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
