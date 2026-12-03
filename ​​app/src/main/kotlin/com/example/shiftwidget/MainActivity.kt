package com.example.shiftwidget

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private var musicService: MusicPlaybackService? = null
    private var bound = false
    private lateinit var webView: WebView
    private lateinit var musicPanel: LinearLayout
    private lateinit var nowPlayingTv: TextView
    private lateinit var playPauseBtn: Button
    private lateinit var trackListView: ListView
    private var filteredTracks: List<LocalTrack> = emptyList()
    private var searchQuery: String = ""

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val b = service as MusicPlaybackService.LocalBinder
            musicService = b.getService()
            bound = true
            musicService?.onStateChanged = { runOnUiThread { refreshMusicUI() } }
            musicService?.scanDeviceMusic()
            refreshMusicUI()
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            bound = false
            musicService = null
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestAppPermissions()
        ShiftAlarmScheduler.scheduleNextAlarms(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F8FAFC"))
        }

        // Top Switch Bar: 근무표 vs 차·블루투스 뮤직
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 12, 16, 12)
            setBackgroundColor(Color.WHITE)
        }
        val tabCalBtn = Button(this).apply {
            text = "📅 근무표"
            textSize = 13f
            setBackgroundColor(Color.parseColor("#4F46E5"))
            setTextColor(Color.WHITE)
        }
        val tabMusicBtn = Button(this).apply {
            text = "🎵 블루투스 뮤직"
            textSize = 13f
            setBackgroundColor(Color.parseColor("#E2E8F0"))
            setTextColor(Color.parseColor("#1E293B"))
        }
        val lpBtn = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = 8
        }
        val lpBtn2 = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = 8
        }
        topBar.addView(tabCalBtn, lpBtn)
        topBar.addView(tabMusicBtn, lpBtn2)
        root.addView(topBar)

        // 1) WebView for Shift Schedule
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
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
        root.addView(webView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // 2) Native Background Music + Bluetooth Autoplay Panel
        musicPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(24, 20, 24, 20)
        }

        val prefs = getSharedPreferences("shift_music_prefs", Context.MODE_PRIVATE)
        val btChk = CheckBox(this).apply {
            text = "🚗 자동차 블루투스 연결 시 자동 재생 (화면 꺼도 작동)"
            isChecked = prefs.getBoolean("bt_auto_play", true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("bt_auto_play", checked).apply()
            }
        }
        musicPanel.addView(btChk)

        nowPlayingTv = TextView(this).apply {
            text = "재생 대기 중 (폰 내 MP3 자동 불러오기)"
            textSize = 15f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1E1B4B"))
            setPadding(24, 24, 24, 24)
            gravity = Gravity.CENTER_VERTICAL
        }
        musicPanel.addView(nowPlayingTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = 16
        })

        // Controls row
        val ctrlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 16, 0, 16)
        }
        val prevBtn = Button(this).apply {
            text = "⏮ 이전"
            setOnClickListener { musicService?.prevTrack() }
        }
        playPauseBtn = Button(this).apply {
            text = "▶ 재생"
            setBackgroundColor(Color.parseColor("#4F46E5"))
            setTextColor(Color.WHITE)
            setOnClickListener {
                val svc = musicService ?: return@setOnClickListener
                if (svc.isPlayingState) svc.pauseTrack() else svc.resumeOrStartFirst()
            }
        }
        val nextBtn = Button(this).apply {
            text = "다음 ⏭"
            setOnClickListener { musicService?.nextTrack() }
        }
        val rescanBtn = Button(this).apply {
            text = "🔄 스캔"
            setOnClickListener {
                musicService?.scanDeviceMusic()
                refreshMusicUI()
            }
        }
        ctrlRow.addView(prevBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        ctrlRow.addView(playPauseBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f))
        ctrlRow.addView(nextBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        ctrlRow.addView(rescanBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        musicPanel.addView(ctrlRow)

        // EQ quick presets
        val eqRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("기본", "초저음", "보컬", "록", "재즈").forEachIndexed { idx, label ->
            val b = Button(this).apply {
                text = label
                textSize = 11f
                setOnClickListener { musicService?.applyEqPreset(idx) }
            }
            eqRow.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        musicPanel.addView(eqRow)

        val searchEt = EditText(this).apply {
            hint = "내 휴대폰 음악 파일 검색..."
            textSize = 13f
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString() ?: ""
                    refreshMusicUI()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        musicPanel.addView(searchEt)

        trackListView = ListView(this).apply {
            setOnItemClickListener { _, _, position, _ ->
                val tr = filteredTracks.getOrNull(position) ?: return@setOnItemClickListener
                val realIdx = musicService?.tracks?.indexOfFirst { it.id == tr.id } ?: -1
                if (realIdx >= 0) musicService?.playAt(realIdx)
            }
        }
        musicPanel.addView(trackListView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(musicPanel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        tabCalBtn.setOnClickListener {
            webView.visibility = View.VISIBLE
            musicPanel.visibility = View.GONE
            tabCalBtn.setBackgroundColor(Color.parseColor("#4F46E5"))
            tabCalBtn.setTextColor(Color.WHITE)
            tabMusicBtn.setBackgroundColor(Color.parseColor("#E2E8F0"))
            tabMusicBtn.setTextColor(Color.parseColor("#1E293B"))
        }
        tabMusicBtn.setOnClickListener {
            webView.visibility = View.GONE
            musicPanel.visibility = View.VISIBLE
            tabMusicBtn.setBackgroundColor(Color.parseColor("#4F46E5"))
            tabMusicBtn.setTextColor(Color.WHITE)
            tabCalBtn.setBackgroundColor(Color.parseColor("#E2E8F0"))
            tabCalBtn.setTextColor(Color.parseColor("#1E293B"))
            musicService?.scanDeviceMusic()
            refreshMusicUI()
        }

        setContentView(root)

        ShiftWidgetProvider.updateAllWidgets(this)

        val svcIntent = Intent(this, MusicPlaybackService::class.java)
        startService(svcIntent)
        bindService(svcIntent, conn, Context.BIND_AUTO_CREATE)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getStringExtra("open_tab") == "calendar" || intent.action == "com.example.shiftwidget.OPEN_CALENDAR") {
            webView.visibility = View.VISIBLE
            musicPanel.visibility = View.GONE
        }
    }

    private fun refreshMusicUI() {
        val svc = musicService ?: return
        val cur = svc.tracks.getOrNull(svc.currentIndex)
        nowPlayingTv.text = if (cur != null) {
            "${if (svc.isPlayingState) "▶ 재생중: " else "⏸ 일시정지: "}${cur.title}"
        } else {
            "내 폰 음악 ${svc.tracks.size}곡 준비됨"
        }
        playPauseBtn.text = if (svc.isPlayingState) "⏸ 일시정지" else "▶ 재생"

        val q = searchQuery.trim().lowercase()
        filteredTracks = svc.tracks.filter { q.isEmpty() || it.title.lowercase().contains(q) }
        val titles = filteredTracks.mapIndexed { i, t -> "${i + 1}. ${t.title}" }
        trackListView.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, titles)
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

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        musicService?.scanDeviceMusic()
        refreshMusicUI()
    }

    override fun onDestroy() {
        if (bound) unbindService(conn)
        super.onDestroy()
    }
}
