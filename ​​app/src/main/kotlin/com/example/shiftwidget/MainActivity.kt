package com.example.shiftwidget

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.MediaStore
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.media.RingtoneManager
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

    private val ringtonePickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val pickedUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            }
            val uriStr = pickedUri?.toString() ?: ""
            val title = if (pickedUri != null) {
                RingtoneManager.getRingtone(this, pickedUri)?.getTitle(this) ?: "선택한 알람음"
            } else ""
            getSharedPreferences("shift_prefs", Context.MODE_PRIVATE)
                .edit().putString("alarm_sound_uri", uriStr).apply()
            val safeUri = uriStr.replace("'", "\\'")
            val safeTitle = title.replace("'", "\\'")
            webView.post {
                webView.evaluateJavascript("if(window.onAndroidRingtonePicked)window.onAndroidRingtonePicked('$safeUri','$safeTitle');", null)
            }
        }
    }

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

    private fun directScanFallback(): List<LocalTrack> {
        val list = mutableListOf<LocalTrack>()
        val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val pathColName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.RELATIVE_PATH
        } else {
            @Suppress("DEPRECATION")
            MediaStore.Audio.Media.DATA
        }
        val proj = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.IS_MUSIC,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.SIZE,
            pathColName
        )
        val junkKeywords = listOf(
            "call", "record", "voice", "sound", "notification", "ringtone",
            "alarm", "kakaotalk", "whatsapp", "telegram", "통화", "녹음", "음성"
        )
        try {
            contentResolver.query(uri, proj, "${MediaStore.Audio.Media.IS_MUSIC} != 0", null, "${MediaStore.Audio.Media.TITLE} ASC")?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val sizeCol = c.getColumnIndex(MediaStore.Audio.Media.SIZE)
                val pathCol = c.getColumnIndex(pathColName)
                while (c.moveToNext()) {
                    if (c.getLong(durCol) < 30000) continue
                    val relPath = (if (pathCol >= 0) c.getString(pathCol) else "")?.lowercase() ?: ""
                    val title = c.getString(titleCol) ?: "Unknown"
                    val titleLower = title.lowercase()
                    if (junkKeywords.any { relPath.contains(it) || titleLower.startsWith(it) }) continue
                    val id = c.getLong(idCol)
                    val artist = c.getString(artistCol) ?: ""
                    val sz = if (sizeCol >= 0) c.getLong(sizeCol) else 0L
                    val contentUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                    list.add(LocalTrack(id, title, artist, contentUri, sz))
                }
            }
        } catch (_: Exception) {}
        return list
    }

    inner class ShiftAndroidBridge {
        @JavascriptInterface
        fun scanDeviceMusic(): String {
            val audioPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.READ_MEDIA_AUDIO
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }
            if (ContextCompat.checkSelfPermission(this@MainActivity, audioPerm) != PackageManager.PERMISSION_GRANTED) {
                runOnUiThread { requestAppPermissions() }
                return "[]"
            }
            val list = musicService?.scanDeviceMusic() ?: directScanFallback()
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
            getSharedPreferences("shift_music_prefs", Context.MODE_PRIVATE)
                .edit().putString("synced_playlist_json", json).apply()
            musicService?.updateSyncedPlaylist(json)
        }

        @JavascriptInterface
        fun playUri(uri: String, title: String, idx: Int) {
            try {
                val fgIntent = Intent(this@MainActivity, MusicPlaybackService::class.java)
                ContextCompat.startForegroundService(this@MainActivity, fgIntent)
            } catch (_: Exception) {}
            val svc = musicService
            if (svc != null) {
                svc.playDirectUri(uri, title, idx)
            } else {
                val i = Intent(this@MainActivity, MusicPlaybackService::class.java).apply {
                    action = MusicPlaybackService.ACTION_PLAY_PAUSE
                }
                ContextCompat.startForegroundService(this@MainActivity, i)
            }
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

        @JavascriptInterface
        fun saveAlarmSound(uriStr: String) {
            getSharedPreferences("shift_prefs", Context.MODE_PRIVATE)
                .edit().putString("alarm_sound_uri", uriStr).apply()
        }

        @JavascriptInterface
        fun pickAlarmRingtone(currentUriStr: String) {
            runOnUiThread {
                try {
                    val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                        putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                        putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                        putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                        if (currentUriStr.isNotBlank()) {
                            putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(currentUriStr))
                        }
                    }
                    ringtonePickerLauncher.launch(intent)
                } catch (_: Exception) {}
            }
        }

        @JavascriptInterface
        fun getPlaybackStatus(): String {
            val svc = musicService ?: return "{}"
            val obj = JSONObject()
            obj.put("index", svc.currentIndex)
            obj.put("playing", svc.isPlayingState)
            obj.put("positionMs", svc.getPositionMs())
            obj.put("durationMs", svc.getDurationMs())
            return obj.toString()
        }

        @JavascriptInterface
        fun seekToMs(ms: Int) {
            musicService?.seekToMs(ms)
        }

        @JavascriptInterface
        fun setNativeVolume(vol: Float) {
            musicService?.setPlayerVolume(vol)
        }

        @JavascriptInterface
        fun setNativeEq(csv: String) {
            musicService?.applyCustomEqCsv(csv)
        }

        @JavascriptInterface
        fun saveAlarmConfig(enabled: Boolean, dayTime: String, nightTime: String, eveTime: String) {
            getSharedPreferences("shift_prefs", Context.MODE_PRIVATE).edit()
                .putBoolean("alarm_enabled", enabled)
                .putString("alarm_day_time", dayTime)
                .putString("alarm_night_time", nightTime)
                .putString("alarm_eve_time", eveTime)
                .apply()
            ShiftAlarmScheduler.scheduleNextAlarms(this@MainActivity)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestAppPermissions()
        ShiftAlarmScheduler.scheduleNextAlarms(this)

        webView = WebView(this).apply {
            clearCache(true)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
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
                        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "audio/*"
                            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                        }
                        fileChooserLauncher.launch(Intent.createChooser(intent, "음악 파일 선택"))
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
