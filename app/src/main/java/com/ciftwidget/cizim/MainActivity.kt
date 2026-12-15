package com.ciftwidget.cizim

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.io.File
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingCameraUri: Uri? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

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

    private val cameraCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success: Boolean ->
        val callback = filePathCallback
        val uri = pendingCameraUri
        filePathCallback = null
        pendingCameraUri = null
        if (success && uri != null) {
            callback?.onReceiveValue(arrayOf(uri))
        } else {
            callback?.onReceiveValue(null)
        }
    }

    private fun createTempCameraUri(): Uri {
        val dir = File(cacheDir, "camera_photos").apply { mkdirs() }
        dir.listFiles()?.forEach { oldFile ->
            if (System.currentTimeMillis() - oldFile.lastModified() > 3600_000L) {
                oldFile.delete()
            }
        }
        val photoFile = File(dir, "capture_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(
            this,
            "${packageName}.fileprovider",
            photoFile
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestNotificationPermissionIfNeeded()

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

                    val wantsCamera = fileChooserParams?.isCaptureEnabled == true
                    if (wantsCamera) {
                        try {
                            val uri = createTempCameraUri()
                            pendingCameraUri = uri
                            cameraCaptureLauncher.launch(uri)
                        } catch (_: Exception) {
                            pendingCameraUri = null
                            photoPickerLauncher.launch("image/*")
                        }
                    } else {
                        photoPickerLauncher.launch("image/*")
                    }
                    return true
                }
            }
            addJavascriptInterface(AndroidBridge(this@MainActivity), "AndroidBridge")
            loadUrl("file:///android_asset/index.html")
        }
        setContentView(webView)

        scheduleWidgetSync()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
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
