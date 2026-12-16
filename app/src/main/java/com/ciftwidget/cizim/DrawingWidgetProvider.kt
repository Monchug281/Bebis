package com.ciftwidget.cizim

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.util.Base64
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class DrawingWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        scheduleNextAutoRefresh(context)
        for (appWidgetId in appWidgetIds) {
            updateWidgetAsync(context, appWidgetManager, appWidgetId)
        }
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        scheduleNextAutoRefresh(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        cancelAutoRefresh(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_REFRESH, ACTION_AUTO_REFRESH -> {
                scheduleNextAutoRefresh(context)
                refreshAllWidgets(context)
            }
            ACTION_TOGGLE_LOCK -> {
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val currentlyUnlocked = prefs.getBoolean(KEY_WIDGET_UNLOCKED, false)
                prefs.edit().putBoolean(KEY_WIDGET_UNLOCKED, !currentlyUnlocked).apply()
                renderAllWidgetsFromCache(context)
            }
        }
    }

    companion object {
        const val PREFS_NAME = "cift_widget_prefs"
        const val KEY_DB_URL = "firebase_db_url"
        const val KEY_ROOM_CODE = "room_code"
        const val KEY_MY_ROLE = "my_role"
        const val KEY_WIDGET_UNLOCKED = "widget_unlocked"
        const val KEY_LAST_FETCHED_AT = "last_widget_fetched_updated_at"
        private const val KEY_LAST_PREVIEW_AT = "last_widget_preview_updated_at"
        private const val KEY_CACHED_PARTNER_NAME = "cached_partner_name"
        private const val KEY_CACHED_PARTNER_MOOD = "cached_partner_mood"
        private const val KEY_CACHED_HEART_AT = "cached_heart_at"
        private const val KEY_CACHED_HEART_NAME = "cached_heart_name"
        private const val KEY_CACHED_UPDATED_BY = "cached_updated_by"

        const val ACTION_REFRESH = "com.ciftwidget.cizim.ACTION_REFRESH"
        const val ACTION_AUTO_REFRESH = "com.ciftwidget.cizim.ACTION_AUTO_REFRESH"
        const val ACTION_TOGGLE_LOCK = "com.ciftwidget.cizim.ACTION_TOGGLE_LOCK"
        private const val HEART_CHANNEL_ID = "cift_heart_channel"

        // Doze yedek yenilemesi: 15 dakikada bir (asıl kontrol WidgetSyncService'te 13 byte updatedAt ile yapılır)
        private const val AUTO_REFRESH_INTERVAL_MS = 15 * 60 * 1000L
        private val executor = Executors.newSingleThreadExecutor()

        private fun getAutoRefreshPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, DrawingWidgetProvider::class.java).apply {
                action = ACTION_AUTO_REFRESH
            }
            return PendingIntent.getBroadcast(
                context,
                99,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        fun scheduleNextAutoRefresh(context: Context) {
            try {
                val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val triggerAt = System.currentTimeMillis() + AUTO_REFRESH_INTERVAL_MS
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, getAutoRefreshPendingIntent(context))
                } else {
                    alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAt, getAutoRefreshPendingIntent(context))
                }
            } catch (_: Exception) {
            }
        }

        fun cancelAutoRefresh(context: Context) {
            try {
                val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                alarmManager.cancel(getAutoRefreshPendingIntent(context))
            } catch (_: Exception) {
            }
        }

        private fun sendHeartNotification(context: Context, senderName: String, timeStr: String) {
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val channel = NotificationChannel(
                        HEART_CHANNEL_ID,
                        "Seni Düşündü Bildirimleri",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "Sevgilin kalp gönderdiğinde bildirim alırsın"
                        enableVibration(true)
                    }
                    nm.createNotificationChannel(channel)
                }

                val openIntent = Intent(context, MainActivity::class.java)
                val openPending = PendingIntent.getActivity(
                    context,
                    10,
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                val notification = NotificationCompat.Builder(context, HEART_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_launcher_heart)
                    .setContentTitle("💓 $senderName seni düşündü!")
                    .setContentText("$timeStr • Ana ekran widget'ına kalp gönderdi")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .setContentIntent(openPending)
                    .build()

                nm.notify(2026, notification)
            } catch (_: Exception) {
            }
        }

        private fun roundBitmapCorners(src: Bitmap, radiusPx: Float): Bitmap {
            val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val rect = Rect(0, 0, src.width, src.height)
            val rectF = RectF(rect)
            canvas.drawRoundRect(rectF, radiusPx, radiusPx, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(src, rect, rect, paint)
            return out
        }

        private fun fetchJsonScalar(endpoint: String, timeoutMs: Int = 7000): Any? {
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                requestMethod = "GET"
            }
            return try {
                if (conn.responseCode == 200) {
                    val raw = conn.inputStream.bufferedReader().use { it.readText() }.trim()
                    if (raw.isBlank() || raw == "null") null
                    else JSONObject("{\"v\":$raw}").opt("v")
                } else {
                    null
                }
            } finally {
                conn.disconnect()
            }
        }

        private fun getPreviewCacheFile(context: Context, roomCode: String, partnerRole: String): File {
            val safeRoom = roomCode.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            return File(context.filesDir, "partner_preview_${safeRoom}_${partnerRole}.bin")
        }

        fun refreshAllWidgets(context: Context) {
            scheduleNextAutoRefresh(context)
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, DrawingWidgetProvider::class.java))
            for (id in ids) {
                updateWidgetAsync(context, manager, id)
            }
        }

        fun renderAllWidgetsFromCache(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, DrawingWidgetProvider::class.java))
            executor.execute {
                for (id in ids) {
                    val views = buildBaseViews(context)
                    renderWidgetFromCache(context, views)
                    manager.updateAppWidget(id, views)
                }
            }
        }

        private fun buildBaseViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_drawing)

            val openIntent = Intent(context, MainActivity::class.java)
            val openPending = PendingIntent.getActivity(
                context,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widgetImage, openPending)
            views.setOnClickPendingIntent(R.id.widgetEmptyText, openPending)
            views.setOnClickPendingIntent(R.id.widgetMoodPill, openPending)
            views.setOnClickPendingIntent(R.id.widgetHeartPill, openPending)

            val toggleLockIntent = Intent(context, DrawingWidgetProvider::class.java).apply {
                action = ACTION_TOGGLE_LOCK
            }
            val toggleLockPending = PendingIntent.getBroadcast(
                context,
                2,
                toggleLockIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widgetGiftOverlay, toggleLockPending)
            views.setOnClickPendingIntent(R.id.widgetLockBtn, toggleLockPending)

            val refreshIntent = Intent(context, DrawingWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
            }
            val refreshPending = PendingIntent.getBroadcast(
                context,
                1,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widgetRefreshBtn, refreshPending)
            return views
        }

        private fun renderWidgetFromCache(context: Context, views: RemoteViews) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val roomCode = prefs.getString(KEY_ROOM_CODE, "ASK-2026") ?: "ASK-2026"
            val myRole = prefs.getString(KEY_MY_ROLE, "p1") ?: "p1"
            val partnerRole = if (myRole == "p1") "p2" else "p1"
            val defaultName = if (partnerRole == "p1") "Kişi 1" else "Kişi 2"

            val partnerName = prefs.getString(KEY_CACHED_PARTNER_NAME, defaultName)?.ifBlank { defaultName } ?: defaultName
            val partnerMood = prefs.getString(KEY_CACHED_PARTNER_MOOD, "") ?: ""
            if (partnerMood.isNotBlank()) {
                views.setTextViewText(R.id.widgetMoodPill, "$partnerName: $partnerMood")
                views.setViewVisibility(R.id.widgetMoodPill, View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.widgetMoodPill, View.GONE)
            }

            val heartAt = prefs.getLong(KEY_CACHED_HEART_AT, 0L)
            val heartName = prefs.getString(KEY_CACHED_HEART_NAME, partnerName)?.ifBlank { partnerName } ?: partnerName
            val ageMs = System.currentTimeMillis() - heartAt
            if (heartAt > 0L && ageMs in 0L..(12 * 60 * 60 * 1000L)) {
                val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(heartAt))
                views.setTextViewText(R.id.widgetHeartPill, "💓 $heartName seni düşündü • $timeStr")
                views.setViewVisibility(R.id.widgetHeartPill, View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.widgetHeartPill, View.GONE)
            }

            val cacheFile = getPreviewCacheFile(context, roomCode, partnerRole)
            val bitmap = if (cacheFile.exists()) {
                BitmapFactory.decodeFile(cacheFile.absolutePath)
            } else {
                null
            }

            if (bitmap != null) {
                val rounded = roundBitmapCorners(bitmap, bitmap.width * 0.08f)
                views.setImageViewBitmap(R.id.widgetImage, rounded)
                views.setViewVisibility(R.id.widgetEmptyText, View.GONE)

                val isUnlocked = prefs.getBoolean(KEY_WIDGET_UNLOCKED, false)
                if (isUnlocked) {
                    views.setViewVisibility(R.id.widgetGiftOverlay, View.GONE)
                    views.setTextViewText(R.id.widgetLockBtn, "🔒")
                } else {
                    views.setViewVisibility(R.id.widgetGiftOverlay, View.VISIBLE)
                    views.setTextViewText(R.id.widgetGiftTitle, "$partnerName sana bir sürpriz gönderdi!")
                    views.setTextViewText(R.id.widgetGiftSubtitle, "Açmak için dokun")
                    views.setTextViewText(R.id.widgetLockBtn, "🔓")
                }
            } else {
                views.setViewVisibility(R.id.widgetGiftOverlay, View.GONE)
                views.setViewVisibility(R.id.widgetEmptyText, View.VISIBLE)
                views.setTextViewText(R.id.widgetEmptyText, "♥ Sevgilinin çizimi bekleniyor...")
            }
        }

        fun updateWidgetAsync(context: Context, manager: AppWidgetManager, widgetId: Int) {
            executor.execute {
                val views = buildBaseViews(context)
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val dbUrl = prefs.getString(KEY_DB_URL, "") ?: ""
                val roomCode = prefs.getString(KEY_ROOM_CODE, "ASK-2026") ?: "ASK-2026"
                val myRole = prefs.getString(KEY_MY_ROLE, "p1") ?: "p1"
                val partnerRole = if (myRole == "p1") "p2" else "p1"

                if (dbUrl.isBlank()) {
                    views.setViewVisibility(R.id.widgetEmptyText, View.VISIBLE)
                    views.setViewVisibility(R.id.widgetMoodPill, View.GONE)
                    views.setViewVisibility(R.id.widgetHeartPill, View.GONE)
                    views.setViewVisibility(R.id.widgetGiftOverlay, View.GONE)
                    views.setTextViewText(R.id.widgetEmptyText, "♥ Bağlanmak için dokun")
                    manager.updateAppWidget(widgetId, views)
                    return@execute
                }

                try {
                    val encodedRoom = URLEncoder.encode(roomCode, "UTF-8")
                    val roomBase = "$dbUrl/rooms/$encodedRoom"

                    // 1. Önce sadece 13 byte'lık updatedAt değerini kontrol et
                    val remoteUpdatedAt = (fetchJsonScalar("$roomBase/updatedAt.json") as? Number)?.toLong() ?: 0L
                    val lastFetchedAt = prefs.getLong(KEY_LAST_FETCHED_AT, 0L)
                    val cacheFile = getPreviewCacheFile(context, roomCode, partnerRole)

                    val needsMetadataFetch = remoteUpdatedAt == 0L || remoteUpdatedAt > lastFetchedAt || !cacheFile.exists()

                    if (needsMetadataFetch) {
                        val defaultName = if (partnerRole == "p1") "Kişi 1" else "Kişi 2"
                        val partnerName = (fetchJsonScalar("$roomBase/name_$partnerRole.json") as? String)?.ifBlank { defaultName } ?: defaultName
                        val partnerMood = (fetchJsonScalar("$roomBase/mood_$partnerRole.json") as? String) ?: ""
                        val heartAt = (fetchJsonScalar("$roomBase/heartAt_$partnerRole.json") as? Number)?.toLong() ?: 0L
                        val heartName = (fetchJsonScalar("$roomBase/heartName_$partnerRole.json") as? String)?.ifBlank { partnerName } ?: partnerName
                        val updatedByPartner = (fetchJsonScalar("$roomBase/updatedBy_$partnerRole.json") as? Number)?.toLong() ?: 0L

                        val editor = prefs.edit()
                            .putString(KEY_CACHED_PARTNER_NAME, partnerName)
                            .putString(KEY_CACHED_PARTNER_MOOD, partnerMood)
                            .putLong(KEY_CACHED_HEART_AT, heartAt)
                            .putString(KEY_CACHED_HEART_NAME, heartName)
                            .putLong(KEY_CACHED_UPDATED_BY, updatedByPartner)

                        if (remoteUpdatedAt > 0L) {
                            editor.putLong(KEY_LAST_FETCHED_AT, remoteUpdatedAt)
                        }

                        // Kalp bildirimi kontrolü
                        val ageMs = System.currentTimeMillis() - heartAt
                        if (heartAt > 0L && ageMs in 0L..(12 * 60 * 60 * 1000L)) {
                            val prefKey = "last_notified_heart_$partnerRole"
                            val lastNotified = prefs.getLong(prefKey, 0L)
                            if (heartAt > lastNotified) {
                                editor.putLong(prefKey, heartAt)
                                val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(heartAt))
                                sendHeartNotification(context, heartName, timeStr)
                            }
                        }

                        // Gizlilik: yeni çizim/fotoğraf geldiğinde otomatik hediye paketine sar
                        val lastSeenDrawKey = "last_seen_draw_$partnerRole"
                        val lastSeenDraw = prefs.getLong(lastSeenDrawKey, 0L)
                        if (updatedByPartner > lastSeenDraw && lastSeenDraw > 0L) {
                            editor.putLong(lastSeenDrawKey, updatedByPartner)
                            editor.putBoolean(KEY_WIDGET_UNLOCKED, false)
                        } else if (updatedByPartner > 0L && lastSeenDraw == 0L) {
                            editor.putLong(lastSeenDrawKey, updatedByPartner)
                        }

                        // 2. Sadece partnerin görseli gerçekten değiştiyse previewBy_ alanını indir (anı listesini ve kendi görselini hiç indirme!)
                        val lastPreviewAt = prefs.getLong(KEY_LAST_PREVIEW_AT, 0L)
                        if ((updatedByPartner > lastPreviewAt || !cacheFile.exists()) && updatedByPartner >= 0L) {
                            val cleanBase64 = (fetchJsonScalar("$roomBase/previewBy_$partnerRole.json", 9000) as? String)?.trim() ?: ""
                            if (cleanBase64.isNotBlank() && cleanBase64 != "null") {
                                val bytes = Base64.decode(cleanBase64, Base64.DEFAULT)
                                cacheFile.writeBytes(bytes)
                                if (updatedByPartner > 0L) {
                                    editor.putLong(KEY_LAST_PREVIEW_AT, updatedByPartner)
                                }
                            }
                        }

                        editor.apply()
                    }

                    renderWidgetFromCache(context, views)
                } catch (_: Exception) {
                    if (getPreviewCacheFile(context, roomCode, partnerRole).exists()) {
                        renderWidgetFromCache(context, views)
                    } else {
                        views.setViewVisibility(R.id.widgetGiftOverlay, View.GONE)
                        views.setViewVisibility(R.id.widgetEmptyText, View.VISIBLE)
                        views.setTextViewText(R.id.widgetEmptyText, "↻ Yenilemek için dokun")
                    }
                }

                manager.updateAppWidget(widgetId, views)
            }
        }
    }
}
