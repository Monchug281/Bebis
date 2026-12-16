package com.ciftwidget.cizim

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingCameraFilePath: String? = null
    private var pendingCameraUri: Uri? = null
    private var pendingDirectCameraBridge: Boolean = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    private val galleryPickerLauncher = registerForActivityResult(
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
        val rawPath = pendingCameraFilePath
        val rawUri = pendingCameraUri
        val isDirectBridge = pendingDirectCameraBridge
        filePathCallback = null
        pendingCameraFilePath = null
        pendingCameraUri = null
        pendingDirectCameraBridge = false

        if (success && rawPath != null && File(rawPath).exists()) {
            if (isDirectBridge) {
                val dataUrl = downscaleCameraPhotoToDataUrl(rawPath)
                if (dataUrl != null) {
                    webView.post {
                        webView.evaluateJavascript("window.onNativeCameraPhoto && window.onNativeCameraPhoto(${JSONObject.quote(dataUrl)})", null)
                    }
                }
            } else {
                val optimizedUri = downscaleCameraPhoto(rawPath) ?: rawUri
                if (optimizedUri != null) {
                    callback?.onReceiveValue(arrayOf(optimizedUri))
                } else {
                    callback?.onReceiveValue(null)
                }
            }
        } else {
            callback?.onReceiveValue(null)
        }
    }

    fun launchNativeCamera(isDirectBridge: Boolean) {
        pendingDirectCameraBridge = isDirectBridge
        val photoFile = File(cacheDir, "cam_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(
            this,
            "${packageName}.fileprovider",
            photoFile
        )
        pendingCameraFilePath = photoFile.absolutePath
        pendingCameraUri = uri
        cameraCaptureLauncher.launch(uri)
    }

    private fun decodeAndRotateBitmap(path: String): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val maxDim = 1080
        var sampleSize = 1
        while ((bounds.outWidth / sampleSize) > maxDim * 2 || (bounds.outHeight / sampleSize) > maxDim * 2) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = BitmapFactory.decodeFile(path, opts) ?: return null

        val exif = ExifInterface(path)
        val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }

        return if (degrees != 0f) {
            val matrix = Matrix().apply { postRotate(degrees) }
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also {
                if (it != decoded) decoded.recycle()
            }
        } else {
            decoded
        }
    }

    private fun downscaleCameraPhoto(path: String): Uri? {
        return try {
            val finalBitmap = decodeAndRotateBitmap(path) ?: return null
            val outFile = File(cacheDir, "cam_opt_${System.currentTimeMillis()}.jpg")
            FileOutputStream(outFile).use { fos ->
                finalBitmap.compress(Bitmap.CompressFormat.JPEG, 86, fos)
            }
            finalBitmap.recycle()
            FileProvider.getUriForFile(this, "${packageName}.fileprovider", outFile)
        } catch (_: Exception) {
            null
        }
    }

    private fun downscaleCameraPhotoToDataUrl(path: String): String? {
        return try {
            val finalBitmap = decodeAndRotateBitmap(path) ?: return null
            val baos = ByteArrayOutputStream()
            finalBitmap.compress(Bitmap.CompressFormat.JPEG, 84, baos)
            finalBitmap.recycle()
            val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
            "data:image/jpeg;base64,$b64"
        } catch (_: Exception) {
            null
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            pendingCameraFilePath = savedInstanceState.getString("pending_cam_path")
            pendingDirectCameraBridge = savedInstanceState.getBoolean("pending_cam_bridge", false)
        }

        requestNotificationPermissionIfNeeded()
        WidgetSyncService.startIfConfigured(this)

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

                    if (fileChooserParams?.isCaptureEnabled == true) {
                        launchNativeCamera(isDirectBridge = false)
                    } else {
                        galleryPickerLauncher.launch("image/*")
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

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (pendingCameraFilePath != null) {
            outState.putString("pending_cam_path", pendingCameraFilePath)
            outState.putBoolean("pending_cam_bridge", pendingDirectCameraBridge)
        }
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

    class AndroidBridge(private val activity: MainActivity) {
        @JavascriptInterface
        fun saveConfig(dbUrl: String, roomCode: String, myRole: String) {
            val cleanRole = if (myRole == "p2") "p2" else "p1"
            val prefs = activity.getSharedPreferences(DrawingWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putString(DrawingWidgetProvider.KEY_DB_URL, dbUrl.trim().trimEnd('/'))
                .putString(DrawingWidgetProvider.KEY_ROOM_CODE, roomCode.trim())
                .putString(DrawingWidgetProvider.KEY_MY_ROLE, cleanRole)
                .apply()
            WidgetSyncService.startIfConfigured(activity)
            DrawingWidgetProvider.refreshAllWidgets(activity)
        }

        @JavascriptInterface
        fun onDrawingUpdated() {
            DrawingWidgetProvider.refreshAllWidgets(activity)
        }

        @JavascriptInterface
        fun openCamera() {
            activity.runOnUiThread {
                activity.launchNativeCamera(isDirectBridge = true)
            }
        }
    }
}
