package com.example.service

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.MinerPreferencesRepository
import com.example.mining.NetworkMonitor
import com.example.mining.NodeMiningEngine
import com.example.model.FiatCurrency
import com.example.model.MiningStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale

class MiningForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var updateJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    @Volatile
    private var stoppedByUser = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        NetworkMonitor.register(applicationContext)
        NodeMiningEngine.attachNetworkMonitor()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stoppedByUser = true
            NodeMiningEngine.stopMining()
            serviceScope.launch {
                runCatching { MinerPreferencesRepository(applicationContext).setWasMiningActive(false) }
            }
            releaseLocks()
            stopSelf()
            return START_NOT_STICKY
        }

        stoppedByUser = false
        val initialNotification = buildNotification("HIMEX Smart Chain", "Keeping node active in background...", "0 H/s")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                initialNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, initialNotification)
        }

        acquireLocks()

        // If the OS restarted this sticky service after killing the app process, auto-resume mining
        if (!NodeMiningEngine.isRunning()) {
            serviceScope.launch {
                val repo = MinerPreferencesRepository(applicationContext)
                val settings = runCatching { repo.settingsFlow.first() }.getOrNull() ?: return@launch
                if (settings.wasMiningActive && !NodeMiningEngine.isRunning()) {
                    val chain = settings.chains.find { it.id == settings.selectedChainId }
                        ?: settings.chains.firstOrNull()
                        ?: return@launch
                    val wallet = settings.walletForChain(chain)
                    if (NodeMiningEngine.isWalletValidForChain(wallet, chain)) {
                        NodeMiningEngine.seedCachedPrices(settings.cachedCoinPrices)
                        NodeMiningEngine.setFiatCurrency(settings.selectedFiatCurrency)
                        NodeMiningEngine.startMining(
                            chain = chain,
                            beneficiaryAddress = wallet,
                            threads = settings.threadCount,
                            workerName = settings.workerName
                        )
                    } else {
                        stopSelf()
                    }
                } else if (!settings.wasMiningActive && !NodeMiningEngine.isRunning()) {
                    stopSelf()
                }
            }
        }

        updateJob?.cancel()
        updateJob = serviceScope.launch {
            combine(
                NodeMiningEngine.activeChain,
                NodeMiningEngine.telemetry,
                NodeMiningEngine.selectedFiat
            ) { chain, telemetry, fiat ->
                Triple(chain, telemetry, fiat)
            }.collect { (chain, telemetry, fiat) ->
                if (!telemetry.isRunning && stoppedByUser) {
                    releaseLocks()
                    stopSelf()
                } else if (telemetry.isRunning) {
                    val manager = getSystemService(NotificationManager::class.java)
                    val rateStr = formatHashrateCompact(telemetry.currentHashrateHs)
                    val coinRateText = if (telemetry.liveCoinPerSec > 0.0) {
                        " • ${formatCoinPerSec(telemetry.liveCoinPerSec, chain.symbol)}"
                    } else ""
                    val fiatRateText = if (telemetry.liveFiatPerSec != null && telemetry.liveFiatPerSec > 0.0) {
                        " (${formatFiatPerSec(telemetry.liveFiatPerSec, fiat)})"
                    } else ""
                    val statusHead = when (telemetry.status) {
                        MiningStatus.RECONNECTING -> "WAITING FOR NET (Retry #${telemetry.reconnectAttempt})"
                        else -> "${telemetry.status.label} • ${telemetry.activeEpochOrBlock}"
                    }
                    manager.notify(
                        NOTIFICATION_ID,
                        buildNotification(
                            chainTitle = "${chain.name} (${chain.symbol})",
                            statusLine = "$statusHead$coinRateText$fiatRateText",
                            hashrate = rateStr
                        )
                    )
                }
            }
        }

        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // When user swipes the app away from Recents, keep mining running in background
        if (!stoppedByUser && NodeMiningEngine.isRunning()) {
            scheduleRestart()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        if (!stoppedByUser && NodeMiningEngine.isRunning()) {
            scheduleRestart()
        }
        releaseLocks()
        updateJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun scheduleRestart() {
        runCatching {
            val restartIntent = Intent(applicationContext, MiningForegroundService::class.java).apply {
                action = ACTION_RESUME
            }
            val flags = PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
            val pendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(applicationContext, 8102, restartIntent, flags)
            } else {
                PendingIntent.getService(applicationContext, 8102, restartIntent, flags)
            }
            val alarm = getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            alarm.set(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + 1_500L,
                pendingIntent
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        runCatching {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HIMEX:NodeMiningWakeLock")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(12 * 60 * 60 * 1000L) // 12h renewable while mining
            }
        }
        runCatching {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm?.createWifiLock(mode, "HIMEX:NodeMiningWifiLock")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld == false) {
                wifiLock?.acquire()
            }
        }
    }

    private fun releaseLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
    }

    private fun buildNotification(chainTitle: String, statusLine: String, hashrate: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, MiningForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher_round)
            .setContentTitle("$chainTitle — $hashrate")
            .setContentText(statusLine)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPending)
            .addAction(0, getString(R.string.stop_mining), stopPending)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val CHANNEL_ID = "himex_mining_telemetry"
        private const val NOTIFICATION_ID = 810161
        const val ACTION_STOP = "com.example.action.STOP_MINING"
        const val ACTION_RESUME = "com.example.action.RESUME_MINING"

        fun start(context: Context) {
            val intent = Intent(context, MiningForegroundService::class.java).apply {
                action = ACTION_RESUME
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            runCatching {
                val intent = Intent(context, MiningForegroundService::class.java).apply {
                    action = ACTION_STOP
                }
                context.startService(intent)
            }
        }
    }
}

fun formatHashrateCompact(hs: Double): String {
    return when {
        hs >= 1_000_000_000.0 -> String.format(Locale.US, "%.2f GH/s", hs / 1_000_000_000.0)
        hs >= 1_000_000.0 -> String.format(Locale.US, "%.2f MH/s", hs / 1_000_000.0)
        hs >= 1_000.0 -> String.format(Locale.US, "%.2f KH/s", hs / 1_000.0)
        else -> String.format(Locale.US, "%.0f H/s", hs)
    }
}

fun formatCoinPerSec(rate: Double, symbol: String): String {
    val num = when {
        !rate.isFinite() || rate <= 0.0 -> "0.00000000"
        rate >= 0.01 -> String.format(Locale.US, "%.6f", rate)
        rate >= 0.00000001 -> String.format(Locale.US, "%.8f", rate)
        else -> String.format(Locale.US, "%.2e", rate)
    }
    return "$num $symbol/s"
}

fun formatCoinAmountCompact(amount: Double): String {
    return when {
        !amount.isFinite() || amount <= 0.0 -> "0.000000"
        amount >= 1.0 -> String.format(Locale.US, "%.4f", amount)
        amount >= 0.0001 -> String.format(Locale.US, "%.6f", amount)
        amount >= 0.00000001 -> String.format(Locale.US, "%.8f", amount)
        else -> String.format(Locale.US, "%.2e", amount)
    }
}

fun formatFiatPerSec(amount: Double?, currency: FiatCurrency): String {
    if (amount == null || !amount.isFinite()) return "--"
    val num = when {
        amount <= 0.0 -> "0.000000"
        amount >= 1.0 -> String.format(Locale.US, "%.4f", amount)
        amount >= 0.0001 -> String.format(Locale.US, "%.6f", amount)
        amount >= 0.00000001 -> String.format(Locale.US, "%.8f", amount)
        else -> String.format(Locale.US, "%.2e", amount)
    }
    return "${currency.symbol}$num/s"
}

fun formatFiatAmount(amount: Double?, currency: FiatCurrency): String {
    if (amount == null || !amount.isFinite()) return "--"
    val num = when {
        amount <= 0.0 -> "0.0000"
        amount >= 100.0 -> String.format(Locale.US, "%,.2f", amount)
        amount >= 1.0 -> String.format(Locale.US, "%.4f", amount)
        amount >= 0.0001 -> String.format(Locale.US, "%.6f", amount)
        amount >= 0.00000001 -> String.format(Locale.US, "%.8f", amount)
        else -> String.format(Locale.US, "%.2e", amount)
    }
    return "${currency.symbol}$num"
}

fun formatFiatSpotPrice(price: Double?, currency: FiatCurrency): String {
    if (price == null || !price.isFinite() || price <= 0.0) return "N/A"
    val num = when {
        price >= 1_000.0 -> String.format(Locale.US, "%,.0f", price)
        price >= 1.0 -> String.format(Locale.US, "%,.2f", price)
        price >= 0.01 -> String.format(Locale.US, "%.4f", price)
        else -> String.format(Locale.US, "%.6f", price)
    }
    return "${currency.symbol}$num"
}
