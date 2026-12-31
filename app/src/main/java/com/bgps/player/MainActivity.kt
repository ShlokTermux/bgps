package com.bgps.player

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.DocumentsContract
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_NAME = "bgps_prefs"
        private const val KEY_TREE_URI = "saf_tree_uri"
    }

    private lateinit var webView: WebView
    private var audioService: AudioPlaybackService? = null
    private var isBound = false
    private var hasAutoPlayedThisLaunch = false
    private var statusMessage = "Tap 'Grant BGPS Folder Access' once to select your BGPS folder."
    private var folderDisplayName = "Not connected yet"
    private var hasFolderAccess = false

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val progressRunnable = object : Runnable {
        override fun run() {
            pushStateToWeb()
            mainHandler.postDelayed(this, 500L)
        }
    }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* Optional for notification */ }

    private val openFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                try {
                    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                    contentResolver.takePersistableUriPermission(uri, flags)
                } catch (_: SecurityException) {
                    // Some providers ignore persist flag; we still try reading
                }
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_TREE_URI, uri.toString())
                    .apply()
                hasAutoPlayedThisLaunch = false
                scanSavedFolder(autoPlayRandom = true)
            } else {
                statusMessage = "Folder selection cancelled. Tap 'Grant BGPS Folder Access' to try again."
                pushStateToWeb()
            }
        }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as AudioPlaybackService.LocalBinder
            audioService = binder.getService().also { svc ->
                svc.setStateListener {
                    mainHandler.post { pushStateToWeb() }
                }
            }
            isBound = true
            checkAndScanOnStart()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            audioService?.setStateListener(null)
            audioService = null
            isBound = false
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestNotificationPermissionIfNeeded()

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    pushStateToWeb()
                }
            }
            addJavascriptInterface(WebBridge(), "AndroidBGPS")
            loadUrl("file:///android_asset/www/index.html")
        }
        setContentView(webView)

        val serviceIntent = Intent(this, AudioPlaybackService::class.java)
        startService(serviceIntent)
        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    override fun onResume() {
        super.onResume()
        mainHandler.post(progressRunnable)
    }

    override fun onPause() {
        mainHandler.removeCallbacks(progressRunnable)
        super.onPause()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(progressRunnable)
        if (isBound) {
            audioService?.setStateListener(null)
            unbindService(serviceConnection)
            isBound = false
        }
        ioExecutor.shutdownNow()
        super.onDestroy()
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

    private fun getPersistedTreeUri(): Uri? {
        val raw = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_TREE_URI, null) ?: return null
        val uri = Uri.parse(raw)
        val hasPerm = contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission
        }
        return if (hasPerm) uri else null
    }

    private fun checkAndScanOnStart() {
        val svc = audioService ?: return
        val savedUri = getPersistedTreeUri()
        if (savedUri == null) {
            hasFolderAccess = false
            folderDisplayName = "No SAF folder granted"
            statusMessage = "Tap 'Grant BGPS Folder Access' once and choose your BGPS folder."
            pushStateToWeb()
            return
        }

        hasFolderAccess = true
        // If already playing from earlier in this process, just refresh UI; otherwise scan & play random
        if (svc.tracks.isNotEmpty() && svc.isPlaying() && hasAutoPlayedThisLaunch) {
            pushStateToWeb()
        } else {
            scanSavedFolder(autoPlayRandom = true)
        }
    }

    private fun launchSafFolderPicker() {
        val initialUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                DocumentsContract.buildDocumentUri(
                    "com.android.externalstorage.documents",
                    "primary:BGPS"
                )
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
        // ActivityResultContracts.OpenDocumentTree accepts initialUri directly
        openFolderLauncher.launch(initialUri)
    }

    private fun scanSavedFolder(autoPlayRandom: Boolean) {
        val treeUri = getPersistedTreeUri()
        if (treeUri == null) {
            hasFolderAccess = false
            folderDisplayName = "No SAF folder granted"
            statusMessage = "Tap 'Grant BGPS Folder Access' once and choose your BGPS folder."
            pushStateToWeb()
            return
        }

        hasFolderAccess = true
        statusMessage = "Scanning BGPS folder via SAF…"
        pushStateToWeb()

        ioExecutor.execute {
            val rootDoc = DocumentFile.fromTreeUri(this, treeUri)
            val rootName = rootDoc?.name ?: "BGPS"
            val collected = mutableListOf<TrackItem>()

            if (rootDoc != null && rootDoc.exists() && rootDoc.isDirectory) {
                collectMp3sRecursively(rootDoc, collected)
            }

            collected.sortWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.displayName })

            mainHandler.post {
                folderDisplayName = "SAF: $rootName"
                if (collected.isEmpty()) {
                    statusMessage = "No .mp3 files found inside $rootName."
                } else {
                    statusMessage = "Found ${collected.size} MP3 files. Playing randomly."
                }
                hasAutoPlayedThisLaunch = autoPlayRandom && collected.isNotEmpty()
                audioService?.setTrackListAndAutoPlayRandom(collected, autoPlayRandom)
                pushStateToWeb()
            }
        }
    }

    private fun collectMp3sRecursively(dir: DocumentFile, out: MutableList<TrackItem>) {
        val children = dir.listFiles()
        for (doc in children) {
            if (doc.isDirectory) {
                collectMp3sRecursively(doc, out)
            } else if (doc.isFile) {
                val fileName = doc.name ?: continue
                val isMp3 = fileName.endsWith(".mp3", ignoreCase = true) ||
                    doc.type.equals("audio/mpeg", ignoreCase = true)
                if (isMp3) {
                    val display = fileName.replace(Regex("\\.mp3$", RegexOption.IGNORE_CASE), "").trim()
                        .ifEmpty { fileName }
                    out.add(TrackItem(fileName, display, doc.uri.toString()))
                }
            }
        }
    }

    private fun pushStateToWeb() {
        val svc = audioService
        val json = JSONObject().apply {
            put("hasFolderAccess", hasFolderAccess)
            put("folderName", folderDisplayName)
            put("statusMessage", if (svc?.lastError?.isNotEmpty() == true) svc.lastError else statusMessage)
            put("isPlaying", svc?.isPlaying() ?: false)
            put("currentIndex", svc?.currentIndex ?: -1)
            put("userSelected", svc?.userSelectedCurrent ?: false)
            put("positionMs", svc?.currentPositionMs() ?: 0)
            put("durationMs", svc?.durationMs() ?: 0)

            val arr = JSONArray()
            svc?.tracks?.forEach { t ->
                arr.put(JSONObject().apply {
                    put("name", t.name)
                    put("displayName", t.displayName)
                })
            }
            put("tracks", arr)
        }

        val escaped = json.toString()
        mainHandler.post {
            webView.evaluateJavascript("window.onNativeState($escaped);", null)
        }
    }

    inner class WebBridge {
        @JavascriptInterface
        fun pickFolder() {
            mainHandler.post { launchSafFolderPicker() }
        }

        @JavascriptInterface
        fun rescan() {
            mainHandler.post { scanSavedFolder(autoPlayRandom = false) }
        }

        @JavascriptInterface
        fun playTrack(index: Int) {
            mainHandler.post { audioService?.playTrack(index, userSelected = true) }
        }

        @JavascriptInterface
        fun togglePlayPause() {
            mainHandler.post { audioService?.togglePlayPause() }
        }

        @JavascriptInterface
        fun restart() {
            mainHandler.post { audioService?.restartCurrent() }
        }

        @JavascriptInterface
        fun nextRandom() {
            mainHandler.post { audioService?.playRandom(excludeCurrent = true) }
        }

        @JavascriptInterface
        fun seekTo(ms: Int) {
            mainHandler.post { audioService?.seekToMs(ms) }
        }
    }
}
