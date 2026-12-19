package com.example.mining

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Monitors real Android network connectivity and wakes up paused mining loops
 * immediately when internet returns so mining resumes without manual restart.
 */
object NetworkMonitor {
    private val registered = AtomicBoolean(false)
    private var connectivityManager: ConnectivityManager? = null

    private val _isOnline = MutableStateFlow(true)
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    @Volatile
    private var reconnectSignal: CompletableDeferred<Boolean>? = null

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            updateOnlineState(hasUsableInternet())
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            val usable = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ||
                    networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                    networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
            updateOnlineState(usable)
        }

        override fun onLost(network: Network) {
            updateOnlineState(hasUsableInternet())
        }

        override fun onUnavailable() {
            updateOnlineState(false)
        }
    }

    fun register(context: Context) {
        val appContext = context.applicationContext
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        connectivityManager = cm
        _isOnline.value = hasUsableInternet()

        if (registered.compareAndSet(false, true)) {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            runCatching {
                cm.registerNetworkCallback(request, callback)
            }.onFailure {
                registered.set(false)
            }
        }
    }

    fun checkOnlineNow(): Boolean {
        val online = hasUsableInternet()
        updateOnlineState(online)
        return online
    }

    /**
     * Suspends until either internet returns or [timeoutMs] elapses.
     * Returns true if network is currently online when resuming.
     */
    suspend fun awaitReconnect(timeoutMs: Long): Boolean {
        if (checkOnlineNow()) return true
        val signal = CompletableDeferred<Boolean>()
        reconnectSignal = signal
        val result = withTimeoutOrNull(timeoutMs) {
            signal.await()
        }
        if (reconnectSignal === signal) {
            reconnectSignal = null
        }
        return result == true || checkOnlineNow()
    }

    private fun updateOnlineState(online: Boolean) {
        _isOnline.value = online
        if (online) {
            reconnectSignal?.complete(true)
        }
    }

    private fun hasUsableInternet(): Boolean {
        val cm = connectivityManager ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
    }
}
