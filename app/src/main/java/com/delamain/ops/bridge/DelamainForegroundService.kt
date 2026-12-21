package com.delamain.ops.bridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.delamain.ops.MainActivity
import com.delamain.ops.R

class DelamainForegroundService : Service() {

    private val keeper = android.os.Handler(android.os.Looper.getMainLooper())
    private val keepAlive = object : Runnable {
        override fun run() {
            // Every minute: if screen control dropped, switch it back on (when allowed) or warn once.
            runCatching {
                if (BridgeStatus.accessibility(this@DelamainForegroundService) != BridgeStatus.Level.ON) {
                    if (!BridgeKeeper.heal(this@DelamainForegroundService) && !warned) {
                        warned = true
                        com.delamain.ops.data.Routines.notifySettings(
                            this@DelamainForegroundService, "Del's screen control switched off",
                            "Turn on Delamain App Automation Bridge in Accessibility (Del → Brain shows the steps)."
                        )
                    }
                } else warned = false
                // Held routines run as soon as the phone is unlocked, whether or not screen control is on.
                com.delamain.ops.data.RoutineReceiver.runPendingAfterUnlock(this@DelamainForegroundService)
            }
            keeper.postDelayed(this, 60_000)
        }
    }
    private var warned = false

    private val unlock = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: android.content.Intent) {
            com.delamain.ops.data.RoutineReceiver.runPendingAfterUnlock(c)
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(unlock) }
        keeper.removeCallbacks(keepAlive)
        super.onDestroy()
    }

    override fun onCreate() {
        super.onCreate()
        keeper.postDelayed(keepAlive, 5_000)
        // Unlock → run held routines right away (works even when screen control is off).
        runCatching { registerReceiver(unlock, android.content.IntentFilter(android.content.Intent.ACTION_USER_PRESENT)) }
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildStatusNotification())
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Delamain Operations Core",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps Delamain responsive for SMS, RCS, and voice operations."
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildStatusNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Delamain Ops Online")
            .setContentText("Multi-AI Council & S25 Ultra bridge standing by.")
            .setSmallIcon(R.drawable.ic_delamain_core)
            .setOngoing(true)
            .setContentIntent(pending)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "delamain_ops_core_channel"
        private const val NOTIFICATION_ID = 2077

        fun start(context: Context) {
            val intent = Intent(context, DelamainForegroundService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
