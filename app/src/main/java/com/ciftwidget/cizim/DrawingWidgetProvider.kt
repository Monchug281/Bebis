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
        if (intent.action == ACTION_REFRESH || intent.action == ACTION_AUTO_REFRESH) {
            scheduleNextAutoRefresh(context)
            refreshAllWidgets(context)
        }
    }

    companion object {
        const val PREFS_NAME = "cift_widget_prefs"
        const val KEY_DB_URL = "firebase_db_url"
        const val KEY_ROOM_CODE = "room_code"
        const val KEY_MY_ROLE = "my_role"
        const val ACTION_REFRESH = "com.ciftwidget.cizim.ACTION_REFRESH"
        const val ACTION_AUTO_REFRESH = "com.ciftwidget.cizim.ACTION_AUTO_REFRESH"
        private const val HEART_CHANNEL_ID = "cift_heart_channel"

        private const val AUTO_REFRESH_INTERVAL_MS = 2 * 60 * 1000L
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

        fun refreshAllWidgets(context: Context) {
            scheduleNextAutoRefresh(context)
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, DrawingWidgetProvider::class.java))
            for (id in ids) {
                updateWidgetAsync(context, manager, id)
            }
        }

        private fun handlePartnerHeart(
            context: Context,
            prefs: SharedPreferences,
            views: RemoteViews,
            json: JSONObject,
            partnerRole: String,
            partnerName: String
        ) {
            val heartAt = json.optLong("heartAt_$partnerRole", 0L)
            val heartName = json.optString("heartName_$partnerRole", partnerName).ifBlank { partnerName }
            val ageMs = System.currentTimeMillis() - heartAt

            if (heartAt > 0L && ageMs in 0L..(12 * 60 * 60 * 1000L)) {
                val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(heartAt))
                views.setTextViewText(R.id.widgetHeartPill, "💓 $heartName seni düşündü • $timeStr")
                views.setViewVisibility(R.id.widgetHeartPill, View.VISIBLE)

                val prefKey = "last_notified_heart_$partnerRole"
                val lastNotified = prefs.getLong(prefKey, 0L)
                if (heartAt > lastNotified) {
                    prefs.edit().putLong(prefKey, heartAt).apply()
                    sendHeartNotification(context, heartName, timeStr)
                }
            } else {
                views.setViewVisibility(R.id.widgetHeartPill, View.GONE)
            }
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

                            val partnerName = json.optString("name_$partnerRole", if (partnerRole == "p1") "Kişi 1" else "Kişi 2")
                            val partnerMood = json.optString("mood_$partnerRole", "")
                            if (partnerMood.isNotBlank()) {
                                views.setTextViewText(R.id.widgetMoodPill, "$partnerName: $partnerMood")
                                views.setViewVisibility(R.id.widgetMoodPill, View.VISIBLE)
                            } else {
                                views.setViewVisibility(R.id.widgetMoodPill, View.GONE)
                            }

                            handlePartnerHeart(context, prefs, views, json, partnerRole, partnerName)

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
