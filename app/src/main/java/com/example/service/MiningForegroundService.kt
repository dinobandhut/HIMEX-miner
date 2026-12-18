package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.mining.NodeMiningEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.Locale

class MiningForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var updateJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            NodeMiningEngine.stopMining()
            stopSelf()
            return START_NOT_STICKY
        }

        val initialNotification = buildNotification("HIMEX Smart Chain", "Starting node...", "0 H/s")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                initialNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, initialNotification)
        }

        updateJob?.cancel()
        updateJob = serviceScope.launch {
            combine(NodeMiningEngine.activeChain, NodeMiningEngine.telemetry) { chain, telemetry ->
                chain to telemetry
            }.collect { (chain, telemetry) ->
                if (!telemetry.isRunning) {
                    stopSelf()
                } else {
                    val manager = getSystemService(NotificationManager::class.java)
                    val rateStr = formatHashrateCompact(telemetry.currentHashrateHs)
                    val coinRateText = if (telemetry.liveCoinPerSec > 0.0) {
                        " • ${formatCoinPerSec(telemetry.liveCoinPerSec, chain.symbol)}"
                    } else ""
                    manager.notify(
                        NOTIFICATION_ID,
                        buildNotification(
                            chainTitle = "${chain.name} (${chain.symbol})",
                            statusLine = "${telemetry.status.label} • ${telemetry.activeEpochOrBlock}$coinRateText",
                            hashrate = rateStr
                        )
                    )
                }
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        updateJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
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

        fun start(context: Context) {
            val intent = Intent(context, MiningForegroundService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MiningForegroundService::class.java))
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
