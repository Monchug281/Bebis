package com.ciftwidget.cizim

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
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
        val act = intent.action
        if (act == ACTION_REFRESH ||
            act == ACTION_AUTO_REFRESH ||
            act == Intent.ACTION_BOOT_COMPLETED ||
            act == Intent.ACTION_USER_PRESENT
        ) {
            scheduleNextAutoRefresh(context)
            refreshAllWidgets(context)
        }
    }

    companion object {
        const val PREFS_NAME = "cift_widget_prefs"
        const val KEY_DB_URL = "firebase_db_url"
        const val KEY_ROOM_CODE = "room_code"
        const val KEY_MY_ROLE = "my_role"
        const val KEY_LAST_HEART_NOTIFIED = "last_heart_notified_at"
        const val ACTION_REFRESH = "com.ciftwidget.cizim.ACTION_REFRESH"
        const val ACTION_AUTO_REFRESH = "com.ciftwidget.cizim.ACTION_AUTO_REFRESH"

        private const val HEART_CHANNEL_ID = "cift_widget_hearts"
        private const val AUTO_REFRESH_INTERVAL_MS = 60 * 1000L // 1 dakikada bir otomatik güncelleme
        private const val WIDGET_HEART_VISIBLE_MS = 30 * 60 * 1000L // Widget'ta 30 dk görünür
        private const val HEART_NOTIFY_MAX_AGE_MS = 6 * 60 * 60 * 1000L // 6 saatten eski kalplere bildirim atma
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
                val pi = getAutoRefreshPendingIntent(context)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                } else {
                    alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAt, pi)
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

        private fun sendHeartNotification(context: Context, senderName: String) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val channel = NotificationChannel(
                        HEART_CHANNEL_ID,
                        "Seni Düşündüm Bildirimleri",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "Sevgilin Seni Düşündüm butonuna bastığında bildirim gösterir"
                        enableVibration(true)
                        vibrationPattern = longArrayOf(0, 120, 80, 180)
                    }
                    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.createNotificationChannel(channel)
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val granted = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!granted) return
                }

                val openIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val openPending = PendingIntent.getActivity(
                    context,
                    202,
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                val notification = NotificationCompat.Builder(context, HEART_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_launcher_heart)
                    .setContentTitle("💓 $senderName seni düşündü!")
                    .setContentText("Sen de dokunup karşılık olarak kalp veya çizim gönder 💕")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                    .setAutoCancel(true)
                    .setVibrate(longArrayOf(0, 120, 80, 180))
                    .setContentIntent(openPending)
                    .build()

                NotificationManagerCompat.from(context).notify(1001, notification)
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

        fun refreshAllWidgets(context: Context) {
            scheduleNextAutoRefresh(context)
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, DrawingWidgetProvider::class.java))
            if (ids.isEmpty()) {
                checkCloudWithoutWidget(context)
                return
            }
            for (id in ids) {
                updateWidgetAsync(context, manager, id)
            }
        }

        private fun checkCloudWithoutWidget(context: Context) {
            executor.execute {
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val dbUrl = prefs.getString(KEY_DB_URL, "") ?: ""
                val roomCode = prefs.getString(KEY_ROOM_CODE, "ASK-2026") ?: "ASK-2026"
                val myRole = prefs.getString(KEY_MY_ROLE, "p1") ?: "p1"
                val partnerRole = if (myRole == "p1") "p2" else "p1"
                if (dbUrl.isBlank()) return@execute

                try {
                    val encodedRoom = URLEncoder.encode(roomCode, "UTF-8")
                    val conn = (URL("$dbUrl/rooms/$encodedRoom.json").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 9000
                        readTimeout = 9000
                        requestMethod = "GET"
                    }
                    if (conn.responseCode == 200) {
                        val raw = conn.inputStream.bufferedReader().use { it.readText() }.trim()
                        if (raw.isNotBlank() && raw != "null") {
                            val json = JSONObject(raw)
                            processPartnerHeart(context, prefs, json, myRole, partnerRole)
                        }
                    }
                    conn.disconnect()
                } catch (_: Exception) {
                }
            }
        }

        private fun processPartnerHeart(
            context: Context,
            prefs: android.content.SharedPreferences,
            json: JSONObject,
            myRole: String,
            partnerRole: String
        ): Pair<Long, String> {
            val defaultPartnerName = if (partnerRole == "p1") "Kişi 1" else "Kişi 2"
            val partnerName = json.optString("name_$partnerRole", defaultPartnerName).ifBlank { defaultPartnerName }
            val myName = json.optString("name_$myRole", "").trim()

            var heartAt = 0L
            var senderName = partnerName

            val heartObj = json.optJSONObject("heartBy_$partnerRole")
            if (heartObj != null) {
                heartAt = heartObj.optLong("at", 0L)
                val objName = heartObj.optString("name", "").trim()
                if (objName.isNotBlank()) senderName = objName
            } else {
                val fallbackAt = json.optLong("lastHeartAt", 0L)
                val fallbackName = json.optString("lastHeartName", "").trim()
                if (fallbackAt > 0L && fallbackName != myName) {
                    heartAt = fallbackAt
                    if (fallbackName.isNotBlank()) senderName = fallbackName
                }
            }

            val now = System.currentTimeMillis()
            val lastNotified = prefs.getLong(KEY_LAST_HEART_NOTIFIED, 0L)
            if (heartAt > lastNotified && (now - heartAt) in 0..HEART_NOTIFY_MAX_AGE_MS) {
                prefs.edit().putLong(KEY_LAST_HEART_NOTIFIED, heartAt).apply()
                sendHeartNotification(context, senderName)
            }

            return Pair(heartAt, senderName)
        }

        fun updateWidgetAsync(context: Context, manager: AppWidgetManager, widgetId: Int) {
            executor.execute {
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

                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val dbUrl = prefs.getString(KEY_DB_URL, "") ?: ""
                val roomCode = prefs.getString(KEY_ROOM_CODE, "ASK-2026") ?: "ASK-2026"
                val myRole = prefs.getString(KEY_MY_ROLE, "p1") ?: "p1"
                val partnerRole = if (myRole == "p1") "p2" else "p1"

                if (dbUrl.isBlank()) {
                    views.setViewVisibility(R.id.widgetEmptyText, View.VISIBLE)
                    views.setViewVisibility(R.id.widgetMoodPill, View.GONE)
                    views.setViewVisibility(R.id.widgetHeartPill, View.GONE)
                    views.setTextViewText(R.id.widgetEmptyText, "♥ Bağlanmak için dokun")
                    manager.updateAppWidget(widgetId, views)
                    return@execute
                }

                try {
                    val encodedRoom = URLEncoder.encode(roomCode, "UTF-8")
                    val endpoint = "$dbUrl/rooms/$encodedRoom.json"
                    val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 9000
                        readTimeout = 9000
                        requestMethod = "GET"
                    }
                    if (conn.responseCode == 200) {
                        val raw = conn.inputStream.bufferedReader().use { it.readText() }.trim()
                        if (raw.isNotBlank() && raw != "null") {
                            val json = JSONObject(raw)

                            // 1. Canlı duygu durumu
                            val defaultPartnerName = if (partnerRole == "p1") "Kişi 1" else "Kişi 2"
                            val partnerName = json.optString("name_$partnerRole", defaultPartnerName).ifBlank { defaultPartnerName }
                            val partnerMood = json.optString("mood_$partnerRole", "")
                            if (partnerMood.isNotBlank()) {
                                views.setTextViewText(R.id.widgetMoodPill, "$partnerName: $partnerMood")
                                views.setViewVisibility(R.id.widgetMoodPill, View.VISIBLE)
                            } else {
                                views.setViewVisibility(R.id.widgetMoodPill, View.GONE)
                            }

                            // 2. "Seni Düşündüm" kalbi (hem bildirim atar hem 30 dk boyunca widget'ta görünür!)
                            val (heartAt, senderName) = processPartnerHeart(context, prefs, json, myRole, partnerRole)
                            val now = System.currentTimeMillis()
                            if (heartAt > 0L && (now - heartAt) in 0..WIDGET_HEART_VISIBLE_MS) {
                                val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(heartAt))
                                views.setTextViewText(R.id.widgetHeartPill, "💓 $senderName seni düşündü! • $timeStr")
                                views.setViewVisibility(R.id.widgetHeartPill, View.VISIBLE)
                            } else {
                                views.setViewVisibility(R.id.widgetHeartPill, View.GONE)
                            }

                            // 3. Karşı tarafın son çizimi / fotoğrafı
                            val cleanBase64 = json.optString("previewBy_$partnerRole", "").trim()
                            if (cleanBase64.isNotBlank() && cleanBase64 != "null") {
                                val bytes = Base64.decode(cleanBase64, Base64.DEFAULT)
                                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                if (bitmap != null) {
                                    val rounded = roundBitmapCorners(bitmap, bitmap.width * 0.08f)
                                    views.setImageViewBitmap(R.id.widgetImage, rounded)
                                    views.setViewVisibility(R.id.widgetEmptyText, View.GONE)
                                }
                            } else {
                                views.setViewVisibility(R.id.widgetEmptyText, View.VISIBLE)
                                views.setTextViewText(R.id.widgetEmptyText, "♥ Sevgilinin çizimi bekleniyor...")
                            }
                        } else {
                            views.setViewVisibility(R.id.widgetHeartPill, View.GONE)
                            views.setViewVisibility(R.id.widgetEmptyText, View.VISIBLE)
                            views.setTextViewText(R.id.widgetEmptyText, "♥ Sevgilinin çizimi bekleniyor...")
                        }
                    }
                    conn.disconnect()
                } catch (_: Exception) {
                    views.setViewVisibility(R.id.widgetEmptyText, View.VISIBLE)
                    views.setTextViewText(R.id.widgetEmptyText, "↻ Yenilemek için dokun")
                }

                manager.updateAppWidget(widgetId, views)
            }
        }
    }
}
