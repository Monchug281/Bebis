package com.ciftwidget.cizim

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    private val photoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        val callback = filePathCallback
        filePathCallback = null
        if (uri != null) {
            callback?.onReceiveValue(arrayOf(uri))
        } else {
            callback?.onReceiveValue(null)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            webViewClient = WebViewClient()
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    this@MainActivity.filePathCallback?.onReceiveValue(null)
                    this@MainActivity.filePathCallback = filePathCallback
                    photoPickerLauncher.launch("image/*")
                    return true
                }
            }
            addJavascriptInterface(AndroidBridge(this@MainActivity), "AndroidBridge")
            loadUrl("file:///android_asset/index.html")
        }
        setContentView(webView)

        scheduleWidgetSync()
    }

    override fun onPause() {
        super.onPause()
        DrawingWidgetProvider.refreshAllWidgets(this)
    }

    private fun scheduleWidgetSync() {
        val work = PeriodicWorkRequestBuilder<WidgetSyncWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "cift_widget_sync",
            ExistingPeriodicWorkPolicy.KEEP,
            work
        )
    }

    class AndroidBridge(private val context: Context) {
        @JavascriptInterface
        fun saveConfig(dbUrl: String, roomCode: String, myRole: String) {
            val cleanRole = if (myRole == "p2") "p2" else "p1"
            val prefs = context.getSharedPreferences(DrawingWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putString(DrawingWidgetProvider.KEY_DB_URL, dbUrl.trim().trimEnd('/'))
                .putString(DrawingWidgetProvider.KEY_ROOM_CODE, roomCode.trim())
                .putString(DrawingWidgetProvider.KEY_MY_ROLE, cleanRole)
                .apply()
            DrawingWidgetProvider.refreshAllWidgets(context)
        }

        @JavascriptInterface
        fun onDrawingUpdated() {
            DrawingWidgetProvider.refreshAllWidgets(context)
        }
    }
}
