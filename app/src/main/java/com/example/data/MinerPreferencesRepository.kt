package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.BuiltInChains
import com.example.model.ChainProfile
import com.example.model.ChainProtocol
import com.example.model.ClaimMode
import com.example.model.HashAlgorithm
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.minerDataStore: DataStore<Preferences> by preferencesDataStore(name = "himex_miner_prefs")

data class MinerSettings(
    val beneficiaryAddress: String = "",
    val workerName: String = "himex_mobile",
    val autoClaimThresholdHmx: String = "", // Blank = off, e.g. "10" = auto-claim when pending >= 10 HMX
    val selectedChainId: String = BuiltInChains.HIMEX_MAINNET_ID,
    val threadCount: Int = 2,
    val claimMode: ClaimMode = ClaimMode.MANUAL,
    val foregroundServiceEnabled: Boolean = true,
    val chains: List<ChainProfile> = BuiltInChains.defaults
)

class MinerPreferencesRepository(private val context: Context) {

    private object Keys {
        val BENEFICIARY_ADDRESS = stringPreferencesKey("beneficiary_address")
        val WORKER_NAME = stringPreferencesKey("worker_name")
        val AUTO_CLAIM_THRESHOLD = stringPreferencesKey("auto_claim_threshold")
        val SELECTED_CHAIN_ID = stringPreferencesKey("selected_chain_id")
        val THREAD_COUNT = intPreferencesKey("thread_count")
        val CLAIM_MODE = stringPreferencesKey("claim_mode")
        val FOREGROUND_SERVICE = booleanPreferencesKey("foreground_service")
        val CUSTOM_CHAINS_JSON = stringPreferencesKey("custom_chains_json")
        val OVERRIDE_ENDPOINTS_JSON = stringPreferencesKey("override_endpoints_json")
    }

    val settingsFlow: Flow<MinerSettings> = context.minerDataStore.data.map { prefs ->
        val savedCustom = decodeChains(prefs[Keys.CUSTOM_CHAINS_JSON])
        val overrides = decodeOverrides(prefs[Keys.OVERRIDE_ENDPOINTS_JSON])

        val mergedChains = buildList {
            // Compulsory HIMEX Smart Chain (810161) is always pinned first with canonical endpoint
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

        val selectedId = prefs[Keys.SELECTED_CHAIN_ID]
            ?.takeIf { id -> mergedChains.any { it.id == id } }
            ?: BuiltInChains.HIMEX_MAINNET_ID

        val maxCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val threads = (prefs[Keys.THREAD_COUNT] ?: 2).coerceIn(1, maxCores)
        val mode = if (prefs[Keys.CLAIM_MODE] == ClaimMode.AUTO.wireValue) {
            ClaimMode.AUTO
        } else {
            ClaimMode.MANUAL
        }

        MinerSettings(
            beneficiaryAddress = prefs[Keys.BENEFICIARY_ADDRESS].orEmpty(),
            workerName = prefs[Keys.WORKER_NAME]?.takeIf { it.isNotBlank() } ?: "himex_mobile",
            autoClaimThresholdHmx = prefs[Keys.AUTO_CLAIM_THRESHOLD].orEmpty(),
            selectedChainId = selectedId,
            threadCount = threads,
            claimMode = mode,
            foregroundServiceEnabled = prefs[Keys.FOREGROUND_SERVICE] ?: true,
            chains = mergedChains
        )
    }

    suspend fun setBeneficiaryAddress(address: String) {
        context.minerDataStore.edit { it[Keys.BENEFICIARY_ADDRESS] = address.trim() }
    }

    suspend fun setWorkerName(worker: String) {
        val clean = worker.trim().ifBlank { "himex_mobile" }
        context.minerDataStore.edit { it[Keys.WORKER_NAME] = clean }
    }

    suspend fun setAutoClaimThresholdHmx(threshold: String) {
        context.minerDataStore.edit { it[Keys.AUTO_CLAIM_THRESHOLD] = threshold.trim() }
    }

    suspend fun setSelectedChainId(chainId: String) {
        context.minerDataStore.edit { it[Keys.SELECTED_CHAIN_ID] = chainId }
    }

    suspend fun setThreadCount(threads: Int) {
        val maxCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        context.minerDataStore.edit { it[Keys.THREAD_COUNT] = threads.coerceIn(1, maxCores) }
    }

    suspend fun setClaimMode(mode: ClaimMode) {
        context.minerDataStore.edit { it[Keys.CLAIM_MODE] = mode.wireValue }
    }

    suspend fun setForegroundServiceEnabled(enabled: Boolean) {
        context.minerDataStore.edit { it[Keys.FOREGROUND_SERVICE] = enabled }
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
                        ChainProtocol.valueOf(obj.optString("protocol", ChainProtocol.HIMEX_POOL_V1.name))
                    }.getOrDefault(ChainProtocol.HIMEX_POOL_V1)
                    val algo = runCatching {
                        HashAlgorithm.valueOf(obj.optString("algorithm", HashAlgorithm.KECCAK_256.name))
                    }.getOrDefault(HashAlgorithm.KECCAK_256)
                    add(
                        ChainProfile(
                            id = obj.getString("id"),
                            name = obj.getString("name"),
                            chainId = obj.getLong("chainId"),
                            symbol = obj.getString("symbol"),
                            endpointUrl = obj.getString("endpointUrl"),
                            explorerUrl = obj.optString("explorerUrl", ""),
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
