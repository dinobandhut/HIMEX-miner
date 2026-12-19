package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.crypto.Keccak256
import com.example.model.BuiltInChains
import com.example.model.ChainProfile
import com.example.model.ChainProtocol
import com.example.model.CoinFiatPrice
import com.example.model.FiatCurrency
import com.example.model.HashAlgorithm
import com.example.model.WalletAddressKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.minerDataStore: DataStore<Preferences> by preferencesDataStore(name = "himex_miner_prefs")

data class MinerSettings(
    val beneficiaryAddress: String = "",
    val chainWallets: Map<String, String> = emptyMap(),
    val workerName: String = "himex_mobile",
    val selectedChainId: String = BuiltInChains.HIMEX_MAINNET_ID,
    val threadCount: Int = 2,
    val foregroundServiceEnabled: Boolean = true,
    val selectedFiatCurrency: FiatCurrency = FiatCurrency.BDT,
    val wasMiningActive: Boolean = false,
    val cachedCoinPrices: Map<String, CoinFiatPrice> = emptyMap(),
    val chains: List<ChainProfile> = BuiltInChains.defaults
) {
    fun walletForChain(chain: ChainProfile): String {
        val specific = chainWallets[chain.id]?.trim().orEmpty()
        if (specific.isNotBlank()) return specific
        if (chain.walletKind == WalletAddressKind.EVM_0X && Keccak256.isValidEvmAddress(beneficiaryAddress)) {
            return beneficiaryAddress
        }
        if (chain.walletKind == WalletAddressKind.BTC_BECH32_OR_BASE58) {
            val anyBtc = chainWallets.values.firstOrNull { Keccak256.isValidBitcoinAddress(it) }
            if (!anyBtc.isNullOrBlank()) return anyBtc
        }
        if (chain.walletKind == WalletAddressKind.MONERO_XMR) {
            val anyXmr = chainWallets.values.firstOrNull { Keccak256.isValidMoneroAddress(it) }
            if (!anyXmr.isNullOrBlank()) return anyXmr
        }
        return if (chain.walletKind == WalletAddressKind.EVM_0X) beneficiaryAddress else ""
    }
}

class MinerPreferencesRepository(private val context: Context) {

    private object Keys {
        val BENEFICIARY_ADDRESS = stringPreferencesKey("beneficiary_address")
        val CHAIN_WALLETS_JSON = stringPreferencesKey("chain_wallets_json")
        val WORKER_NAME = stringPreferencesKey("worker_name")
        val SELECTED_CHAIN_ID = stringPreferencesKey("selected_chain_id")
        val THREAD_COUNT = intPreferencesKey("thread_count")
        val FOREGROUND_SERVICE = booleanPreferencesKey("foreground_service")
        val FIAT_CURRENCY = stringPreferencesKey("fiat_currency")
        val WAS_MINING_ACTIVE = booleanPreferencesKey("was_mining_active")
        val CACHED_PRICES_JSON = stringPreferencesKey("cached_prices_json")
        val CUSTOM_CHAINS_JSON = stringPreferencesKey("custom_chains_json")
        val OVERRIDE_ENDPOINTS_JSON = stringPreferencesKey("override_endpoints_json")
    }

    val settingsFlow: Flow<MinerSettings> = context.minerDataStore.data.map { prefs ->
        val savedCustom = decodeChains(prefs[Keys.CUSTOM_CHAINS_JSON])
        val overrides = decodeOverrides(prefs[Keys.OVERRIDE_ENDPOINTS_JSON])
        val chainWallets = decodeWalletsMap(prefs[Keys.CHAIN_WALLETS_JSON])

        val mergedChains = buildList {
            add(BuiltInChains.himexMainnet)
            BuiltInChains.defaults
                .filter { it.id != BuiltInChains.HIMEX_MAINNET_ID }
                .forEach { base ->
                    val override = overrides[base.id]
                    if (override != null) {
                        add(
                            base.copy(
                                endpointUrl = override.first,
                                protocol = override.second ?: base.protocol
                            )
                        )
                    } else {
                        add(base)
                    }
                }
            savedCustom
                .filter { custom -> none { it.id == custom.id } }
                .forEach { add(it) }
        }

        val rawSelectedId = prefs[Keys.SELECTED_CHAIN_ID].orEmpty()
        val migratedSelectedId = when (rawSelectedId) {
            "xmr-zpool-sha256", "xmr-zergpool-sha256" -> "xmr-unmineable-sha256"
            "bnb-zergpool-sha256" -> "bnb-unmineable-sha256"
            "polygon-zergpool-sha256" -> "polygon-unmineable-sha256"
            "dgb-zergpool-sha256" -> "dgb-zpool-sha256"
            "bch-zergpool-sha256" -> "bch-unmineable-sha256"
            "ltc-zergpool-sha256" -> "ltc-zpool-sha256"
            else -> rawSelectedId
        }
        val selectedId = migratedSelectedId
            .takeIf { id -> mergedChains.any { it.id == id } }
            ?: BuiltInChains.HIMEX_MAINNET_ID

        val maxCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val threads = (prefs[Keys.THREAD_COUNT] ?: 2).coerceIn(1, maxCores)

        val fiat = runCatching {
            FiatCurrency.valueOf(prefs[Keys.FIAT_CURRENCY].orEmpty())
        }.getOrDefault(FiatCurrency.BDT)

        MinerSettings(
            beneficiaryAddress = prefs[Keys.BENEFICIARY_ADDRESS].orEmpty(),
            chainWallets = chainWallets,
            workerName = prefs[Keys.WORKER_NAME]?.takeIf { it.isNotBlank() } ?: "himex_mobile",
            selectedChainId = selectedId,
            threadCount = threads,
            foregroundServiceEnabled = prefs[Keys.FOREGROUND_SERVICE] ?: true,
            selectedFiatCurrency = fiat,
            wasMiningActive = prefs[Keys.WAS_MINING_ACTIVE] ?: false,
            cachedCoinPrices = decodePricesMap(prefs[Keys.CACHED_PRICES_JSON]),
            chains = mergedChains
        )
    }

    suspend fun setWalletForChain(chain: ChainProfile, address: String) {
        val clean = address.trim()
        context.minerDataStore.edit { prefs ->
            val currentMap = decodeWalletsMap(prefs[Keys.CHAIN_WALLETS_JSON]).toMutableMap()
            currentMap[chain.id] = clean
            prefs[Keys.CHAIN_WALLETS_JSON] = encodeWalletsMap(currentMap)
            if (chain.walletKind == WalletAddressKind.EVM_0X && Keccak256.isValidEvmAddress(clean)) {
                prefs[Keys.BENEFICIARY_ADDRESS] = clean
            }
        }
    }

    suspend fun setWorkerName(worker: String) {
        val clean = worker.trim().ifBlank { "himex_mobile" }
        context.minerDataStore.edit { it[Keys.WORKER_NAME] = clean }
    }

    suspend fun setSelectedChainId(chainId: String) {
        context.minerDataStore.edit { it[Keys.SELECTED_CHAIN_ID] = chainId }
    }

    suspend fun setThreadCount(threads: Int) {
        val maxCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        context.minerDataStore.edit { it[Keys.THREAD_COUNT] = threads.coerceIn(1, maxCores) }
    }

    suspend fun setForegroundServiceEnabled(enabled: Boolean) {
        context.minerDataStore.edit { it[Keys.FOREGROUND_SERVICE] = enabled }
    }

    suspend fun setFiatCurrency(currency: FiatCurrency) {
        context.minerDataStore.edit { it[Keys.FIAT_CURRENCY] = currency.name }
    }

    suspend fun setWasMiningActive(active: Boolean) {
        context.minerDataStore.edit { it[Keys.WAS_MINING_ACTIVE] = active }
    }

    suspend fun saveCachedPrices(prices: Map<String, CoinFiatPrice>) {
        if (prices.isEmpty()) return
        context.minerDataStore.edit { it[Keys.CACHED_PRICES_JSON] = encodePricesMap(prices) }
    }

    suspend fun updateChainEndpoint(chainId: String, endpointUrl: String, protocol: ChainProtocol) {
        if (chainId == BuiltInChains.HIMEX_MAINNET_ID) return
        context.minerDataStore.edit { prefs ->
            val customList = decodeChains(prefs[Keys.CUSTOM_CHAINS_JSON]).toMutableList()
            val idx = customList.indexOfFirst { it.id == chainId }
            if (idx >= 0) {
                customList[idx] = customList[idx].copy(endpointUrl = endpointUrl.trim(), protocol = protocol)
                prefs[Keys.CUSTOM_CHAINS_JSON] = encodeChains(customList)
            } else {
                val map = decodeOverrides(prefs[Keys.OVERRIDE_ENDPOINTS_JSON]).toMutableMap()
                map[chainId] = endpointUrl.trim() to protocol
                prefs[Keys.OVERRIDE_ENDPOINTS_JSON] = encodeOverrides(map)
            }
        }
    }

    suspend fun addCustomChain(chain: ChainProfile) {
        context.minerDataStore.edit { prefs ->
            val current = decodeChains(prefs[Keys.CUSTOM_CHAINS_JSON]).toMutableList()
            current.removeAll { it.id == chain.id }
            current.add(chain.copy(isCompulsoryNative = false))
            prefs[Keys.CUSTOM_CHAINS_JSON] = encodeChains(current)
        }
    }

    suspend fun removeCustomChain(chainId: String) {
        if (BuiltInChains.defaults.any { it.id == chainId }) return
        context.minerDataStore.edit { prefs ->
            val current = decodeChains(prefs[Keys.CUSTOM_CHAINS_JSON]).toMutableList()
            current.removeAll { it.id == chainId }
            prefs[Keys.CUSTOM_CHAINS_JSON] = encodeChains(current)
            if (prefs[Keys.SELECTED_CHAIN_ID] == chainId) {
                prefs[Keys.SELECTED_CHAIN_ID] = BuiltInChains.HIMEX_MAINNET_ID
            }
        }
    }

    private fun encodeWalletsMap(map: Map<String, String>): String {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        return obj.toString()
    }

    private fun decodeWalletsMap(json: String?): Map<String, String> {
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            val obj = JSONObject(json)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "")
                    if (v.isNotBlank()) put(k, v)
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun encodePricesMap(map: Map<String, CoinFiatPrice>): String {
        val obj = JSONObject()
        map.forEach { (symbol, price) ->
            val item = JSONObject()
            price.bdt?.let { item.put("bdt", it) }
            price.inr?.let { item.put("inr", it) }
            price.usd?.let { item.put("usd", it) }
            obj.put(symbol, item)
        }
        return obj.toString()
    }

    private fun decodePricesMap(json: String?): Map<String, CoinFiatPrice> {
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            val obj = JSONObject(json)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val sym = keys.next()
                    val item = obj.optJSONObject(sym) ?: continue
                    val bdt = item.optDouble("bdt", Double.NaN).takeIf { it.isFinite() && it > 0.0 }
                    val inr = item.optDouble("inr", Double.NaN).takeIf { it.isFinite() && it > 0.0 }
                    val usd = item.optDouble("usd", Double.NaN).takeIf { it.isFinite() && it > 0.0 }
                    if (bdt != null || inr != null || usd != null) {
                        put(sym, CoinFiatPrice(bdt = bdt, inr = inr, usd = usd))
                    }
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun encodeOverrides(map: Map<String, Pair<String, ChainProtocol?>>): String {
        val obj = JSONObject()
        map.forEach { (id, pair) ->
            obj.put(
                id,
                JSONObject()
                    .put("url", pair.first)
                    .put("protocol", pair.second?.name.orEmpty())
            )
        }
        return obj.toString()
    }

    private fun decodeOverrides(json: String?): Map<String, Pair<String, ChainProtocol?>> {
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            val obj = JSONObject(json)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val item = obj.optJSONObject(key) ?: continue
                    val url = item.optString("url", "")
                    if (url.isNotBlank()) {
                        val proto = runCatching {
                            ChainProtocol.valueOf(item.optString("protocol", ""))
                        }.getOrNull()
                        put(key, url to proto)
                    }
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun encodeChains(chains: List<ChainProfile>): String {
        val arr = JSONArray()
        chains.forEach { c ->
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("name", c.name)
                    .put("chainId", c.chainId)
                    .put("symbol", c.symbol)
                    .put("endpointUrl", c.endpointUrl)
                    .put("explorerUrl", c.explorerUrl)
                    .put("statsApiUrl", c.statsApiUrl)
                    .put("payoutDashboardUrl", c.payoutDashboardUrl)
                    .put("stratumPassword", c.stratumPassword)
                    .put("walletKind", c.walletKind.name)
                    .put("protocol", c.protocol.name)
                    .put("algorithm", c.algorithm.name)
                    .put("accentHex", c.accentHex)
            )
        }
        return arr.toString()
    }

    private fun decodeChains(json: String?): List<ChainProfile> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val protocol = runCatching {
                        ChainProtocol.valueOf(obj.optString("protocol", ChainProtocol.STRATUM_V1_TCP.name))
                    }.getOrDefault(ChainProtocol.STRATUM_V1_TCP)
                    val algo = runCatching {
                        HashAlgorithm.valueOf(obj.optString("algorithm", HashAlgorithm.DOUBLE_SHA256.name))
                    }.getOrDefault(HashAlgorithm.DOUBLE_SHA256)
                    val walletKind = runCatching {
                        WalletAddressKind.valueOf(obj.optString("walletKind", WalletAddressKind.COIN_SPECIFIC.name))
                    }.getOrDefault(WalletAddressKind.COIN_SPECIFIC)
                    add(
                        ChainProfile(
                            id = obj.getString("id"),
                            name = obj.getString("name"),
                            chainId = obj.getLong("chainId"),
                            symbol = obj.getString("symbol"),
                            endpointUrl = obj.getString("endpointUrl"),
                            explorerUrl = obj.optString("explorerUrl", ""),
                            statsApiUrl = obj.optString("statsApiUrl", ""),
                            payoutDashboardUrl = obj.optString("payoutDashboardUrl", ""),
                            stratumPassword = obj.optString("stratumPassword", "x"),
                            walletKind = walletKind,
                            protocol = protocol,
                            algorithm = algo,
                            isCompulsoryNative = false,
                            accentHex = obj.optLong("accentHex", 0xFF00E5FF)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
