package com.ciftwidget.cizim

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.util.Base64
import android.widget.RemoteViews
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
        for (appWidgetId in appWidgetIds) {
            updateWidgetAsync(context, appWidgetManager, appWidgetId)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            refreshAllWidgets(context)
        }
    }

    companion object {
        const val PREFS_NAME = "cift_widget_prefs"
        const val KEY_DB_URL = "firebase_db_url"
        const val KEY_ROOM_CODE = "room_code"
        const val ACTION_REFRESH = "com.ciftwidget.cizim.ACTION_REFRESH"

        private val executor = Executors.newSingleThreadExecutor()

        fun refreshAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, DrawingWidgetProvider::class.java))
            for (id in ids) {
                updateWidgetAsync(context, manager, id)
            }
        }

        fun updateWidgetAsync(context: Context, manager: AppWidgetManager, widgetId: Int) {
            executor.execute {
                val views = RemoteViews(context.packageName, R.layout.widget_drawing)

                // Çizime dokununca uygulamayı aç
                val openIntent = Intent(context, MainActivity::class.java)
                val openPending = PendingIntent.getActivity(
                    context,
                    0,
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widgetImage, openPending)
                views.setOnClickPendingIntent(R.id.widgetTitle, openPending)

                // Yenile butonuna dokununca Firebase'den son çizimi çek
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

                if (dbUrl.isBlank()) {
                    views.setTextViewText(R.id.widgetTitle, "Çift Widget • Bağlan")
                    manager.updateAppWidget(widgetId, views)
                    return@execute
                }

                try {
                    val encodedRoom = URLEncoder.encode(roomCode, "UTF-8")
                    val endpoint = "$dbUrl/rooms/$encodedRoom/previewBase64.json"
                    val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 8000
                        readTimeout = 8000
                        requestMethod = "GET"
                    }
                    if (conn.responseCode == 200) {
                        val raw = conn.inputStream.bufferedReader().use { it.readText() }.trim()
                        val cleanBase64 = raw.removeSurrounding("\"")
                        if (cleanBase64.isNotBlank() && cleanBase64 != "null") {
                            val bytes = Base64.decode(cleanBase64, Base64.DEFAULT)
                            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            if (bitmap != null) {
                                views.setImageViewBitmap(R.id.widgetImage, bitmap)
                                views.setTextViewText(R.id.widgetTitle, "♥ $roomCode")
                            }
                        } else {
                            views.setTextViewText(R.id.widgetTitle, "Çizim bekleniyor...")
                        }
                    }
                    conn.disconnect()
                } catch (_: Exception) {
                    views.setTextViewText(R.id.widgetTitle, "Yenilemek için dokun")
                }

                manager.updateAppWidget(widgetId, views)
            }
        }
    }
}
