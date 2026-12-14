package com.ciftwidget.cizim

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.util.Base64
import android.view.View
import android.widget.RemoteViews
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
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

        private const val AUTO_REFRESH_INTERVAL_MS = 2 * 60 * 1000L // 2 dakikada bir otomatik güncelleme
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
                alarmManager.set(AlarmManager.RTC, triggerAt, getAutoRefreshPendingIntent(context))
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

                            // 1. Canlı duygu durumu (her zaman en güncel Firebase verisinden okunur!)
                            val partnerName = json.optString("name_$partnerRole", if (partnerRole == "p1") "Kişi 1" else "Kişi 2")
                            val partnerMood = json.optString("mood_$partnerRole", "")
                            if (partnerMood.isNotBlank()) {
                                views.setTextViewText(R.id.widgetMoodPill, "$partnerName: $partnerMood")
                                views.setViewVisibility(R.id.widgetMoodPill, View.VISIBLE)
                            } else {
                                views.setViewVisibility(R.id.widgetMoodPill, View.GONE)
                            }

                            // 2. Karşı tarafın son çizimi / fotoğrafı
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
