package com.example.shiftwidget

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
import android.os.IBinder
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private var musicService: MusicPlaybackService? = null
    private var bound = false
    private lateinit var webView: WebView
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val cb = filePathCallback ?: return@registerForActivityResult
        filePathCallback = null
        val data = result.data
        val uris = mutableListOf<Uri>()
        if (result.resultCode == RESULT_OK && data != null) {
            val clip = data.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i).uri?.let { uris.add(it) }
                }
            } else {
                data.data?.let { uris.add(it) }
            }
        }
        cb.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val b = service as MusicPlaybackService.LocalBinder
            musicService = b.getService()
            bound = true
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            bound = false
            musicService = null
        }
    }

    inner class ShiftAndroidBridge {
        @JavascriptInterface
        fun scanDeviceMusic(): String {
            val list = musicService?.scanDeviceMusic() ?: emptyList()
            val arr = JSONArray()
            for (t in list) {
                val obj = JSONObject()
                obj.put("id", t.id)
                obj.put("title", t.title)
                obj.put("artist", t.artist)
                obj.put("uri", t.uri.toString())
                obj.put("size", t.size)
                arr.put(obj)
            }
            return arr.toString()
        }

        @JavascriptInterface
        fun syncPlaylist(json: String) {
            musicService?.updateSyncedPlaylist(json)
        }

        @JavascriptInterface
        fun playUri(uri: String, title: String, idx: Int) {
            musicService?.playDirectUri(uri, title, idx)
        }

        @JavascriptInterface
        fun pauseNative() {
            musicService?.pauseTrack()
        }

        @JavascriptInterface
        fun resumeNative() {
            musicService?.resumeOrStartFirst()
        }

        @JavascriptInterface
        fun setBtAutoPlay(enabled: Boolean) {
            getSharedPreferences("shift_music_prefs", Context.MODE_PRIVATE)
                .edit().putBoolean("bt_auto_play", enabled).apply()
        }

        @JavascriptInterface
        fun getBtAutoPlay(): Boolean {
            return getSharedPreferences("shift_music_prefs", Context.MODE_PRIVATE)
                .getBoolean("bt_auto_play", true)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestAppPermissions()
        ShiftAlarmScheduler.scheduleNextAlarms(this)

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            addJavascriptInterface(ShiftAndroidBridge(), "ShiftAndroid")
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    this@MainActivity.filePathCallback?.onReceiveValue(null)
                    this@MainActivity.filePathCallback = filePathCallback
                    return try {
                        val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                            type = "audio/*"
                            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                        }
                        fileChooserLauncher.launch(intent)
                        true
                    } catch (_: Exception) {
                        this@MainActivity.filePathCallback = null
                        false
                    }
                }
            }
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    view?.evaluateJavascript(
                        "(function(){try{var s=JSON.parse(localStorage.getItem('shift4x2_alarm_app_v4')||'{}');return String(s.myTeam!=null?s.myTeam:1);}catch(e){return '1';}})()"
                    ) { res ->
                        val idx = res?.replace("\"", "")?.trim()?.toIntOrNull() ?: 1
                        val teamLetter = listOf("A", "B", "C", "D").getOrElse(idx) { "B" }
                        getSharedPreferences("shift_prefs", Context.MODE_PRIVATE)
                            .edit().putString("my_team", teamLetter).apply()
                        ShiftWidgetProvider.updateAllWidgets(this@MainActivity)
                    }
                }
            }
            loadUrl("https://turemanz-max.github.io/scmusic/")
        }

        setContentView(webView)
        ShiftWidgetProvider.updateAllWidgets(this)

        val svcIntent = Intent(this, MusicPlaybackService::class.java)
        startService(svcIntent)
        bindService(svcIntent, conn, Context.BIND_AUTO_CREATE)
    }

    private fun requestAppPermissions() {
        val reqs = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            reqs.add(Manifest.permission.POST_NOTIFICATIONS)
            reqs.add(Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            reqs.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            reqs.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        val missing = reqs.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 100)
        }
    }

    override fun onDestroy() {
        if (bound) unbindService(conn)
        super.onDestroy()
    }
}
