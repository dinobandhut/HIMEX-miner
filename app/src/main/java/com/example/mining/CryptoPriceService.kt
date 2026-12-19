package com.example.mining

import com.example.model.CoinFiatPrice
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Fetches real live spot prices (BDT, INR, USD) from the public CoinGecko API.
 * Returns only verified market prices; never fabricates placeholder prices.
 */
object CryptoPriceService {

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private const val COINGECKO_URL =
        "https://api.coingecko.com/api/v3/simple/price" +
            "?ids=bitcoin,binancecoin,polygon-ecosystem-token,matic-network,digibyte,bitcoin-cash,litecoin,dogecoin,monero,ethereum,ethereum-classic,ravencoin,zcash,dash,bitcoin-gold" +
            "&vs_currencies=bdt,inr,usd"

    private val symbolToIds: Map<String, List<String>> = mapOf(
        "BTC" to listOf("bitcoin"),
        "BNB" to listOf("binancecoin"),
        "POL" to listOf("polygon-ecosystem-token", "matic-network"),
        "DGB" to listOf("digibyte"),
        "BCH" to listOf("bitcoin-cash"),
        "LTC" to listOf("litecoin"),
        "DOGE" to listOf("dogecoin"),
        "XMR" to listOf("monero"),
        "ETH" to listOf("ethereum"),
        "ETC" to listOf("ethereum-classic"),
        "RVN" to listOf("ravencoin"),
        "ZEC" to listOf("zcash"),
        "DASH" to listOf("dash"),
        "BTG" to listOf("bitcoin-gold")
    )

    fun fetchPrices(): Map<String, CoinFiatPrice> {
        val req = Request.Builder()
            .url(COINGECKO_URL)
            .header("Accept", "application/json")
            .get()
            .build()

        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                throw IllegalStateException("Price API HTTP ${res.code}")
            }
            val raw = res.body?.string().orEmpty()
            if (raw.isBlank()) return emptyMap()
            val json = JSONObject(raw)

            return buildMap {
                symbolToIds.forEach { (symbol, ids) ->
                    val entry = ids.firstNotNullOfOrNull { id -> json.optJSONObject(id) }
                    if (entry != null) {
                        val bdt = entry.optDouble("bdt", Double.NaN).takeIf { it.isFinite() && it > 0.0 }
                        val inr = entry.optDouble("inr", Double.NaN).takeIf { it.isFinite() && it > 0.0 }
                        val usd = entry.optDouble("usd", Double.NaN).takeIf { it.isFinite() && it > 0.0 }
                        if (bdt != null || inr != null || usd != null) {
                            put(symbol, CoinFiatPrice(bdt = bdt, inr = inr, usd = usd))
                        }
                    }
                }
            }
        }
    }

    /**
     * Reads an optional real market price if the HIMEX backend publishes one in /mining/config,
     * and converts USD to BDT/INR using CoinGecko's live BTC FX ratio.
     */
    fun extractHimexPriceFromConfig(cfg: JSONObject, btcFx: CoinFiatPrice?): CoinFiatPrice? {
        fun positiveOpt(vararg keys: String): Double? {
            for (k in keys) {
                if (cfg.has(k)) {
                    val v = cfg.optDouble(k, Double.NaN)
                    if (v.isFinite() && v > 0.0) return v
                }
            }
            return null
        }

        val usd = positiveOpt("priceUsd", "hmxPriceUsd", "tokenPriceUsd", "usdPrice")
        var bdt = positiveOpt("priceBdt", "hmxPriceBdt", "tokenPriceBdt", "bdtPrice")
        var inr = positiveOpt("priceInr", "hmxPriceInr", "tokenPriceInr", "inrPrice")

        if (usd != null && btcFx != null && btcFx.usd != null && btcFx.usd > 0.0) {
            if (bdt == null && btcFx.bdt != null && btcFx.bdt > 0.0) {
                bdt = usd * (btcFx.bdt / btcFx.usd)
            }
            if (inr == null && btcFx.inr != null && btcFx.inr > 0.0) {
                inr = usd * (btcFx.inr / btcFx.usd)
            }
        }

        return if (bdt != null || inr != null || usd != null) {
            CoinFiatPrice(bdt = bdt, inr = inr, usd = usd)
        } else {
            null
        }
    }
}
