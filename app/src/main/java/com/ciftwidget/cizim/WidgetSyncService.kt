package com.ciftwidget.cizim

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
import androidx.core.app.ServiceCompat
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

class WidgetSyncService : Service() {

    private val scheduler = Executors.newSingleThreadScheduledExecutor()
    private var task: ScheduledFuture<*>? = null
    private var lastSeenUpdatedAt: Long = 0L

    override fun onCreate() {
        super.onCreate()
        val prefs = getSharedPreferences(DrawingWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE)
        lastSeenUpdatedAt = prefs.getLong(DrawingWidgetProvider.KEY_LAST_FETCHED_AT, 0L)
        startAsForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startAsForeground()
        startPolling()
        return START_STICKY
    }

    override fun onDestroy() {
        task?.cancel(true)
        scheduler.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                SYNC_CHANNEL_ID,
                "Canlı Senkronizasyon",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "Widget ve kalp bildirimlerinin anında gelmesini sağlar"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }

        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, SYNC_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_heart)
            .setContentTitle("Çift Widget")
            .setContentText("Canlı senkron aktif ♥")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPending)
            .build()

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, SYNC_NOTIF_ID, notification, type)
    }

    private fun startPolling() {
        if (task != null && !task!!.isCancelled) return
        task = scheduler.scheduleWithFixedDelay({
            checkForUpdates()
        }, 3, 20, TimeUnit.SECONDS)
    }

    private fun checkForUpdates() {
        val prefs = getSharedPreferences(DrawingWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE)
        val dbUrl = prefs.getString(DrawingWidgetProvider.KEY_DB_URL, "") ?: ""
        val roomCode = prefs.getString(DrawingWidgetProvider.KEY_ROOM_CODE, "ASK-2026") ?: "ASK-2026"
        if (dbUrl.isBlank()) return

        try {
            val encodedRoom = URLEncoder.encode(roomCode, "UTF-8")
            val endpoint = "$dbUrl/rooms/$encodedRoom/updatedAt.json"
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                requestMethod = "GET"
            }
            if (conn.responseCode == 200) {
                val raw = conn.inputStream.bufferedReader().use { it.readText() }.trim()
                val remoteUpdatedAt = raw.toLongOrNull() ?: 0L
                if (remoteUpdatedAt > lastSeenUpdatedAt) {
                    lastSeenUpdatedAt = remoteUpdatedAt
                    DrawingWidgetProvider.refreshAllWidgets(applicationContext)
                }
            }
            conn.disconnect()
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val SYNC_CHANNEL_ID = "cift_live_sync_channel"
        private const val SYNC_NOTIF_ID = 1001

        fun startIfConfigured(context: Context) {
            val prefs = context.getSharedPreferences(DrawingWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE)
            val dbUrl = prefs.getString(DrawingWidgetProvider.KEY_DB_URL, "") ?: ""
            if (dbUrl.isBlank()) return
            try {
                val intent = Intent(context, WidgetSyncService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
            }
        }
    }
}
