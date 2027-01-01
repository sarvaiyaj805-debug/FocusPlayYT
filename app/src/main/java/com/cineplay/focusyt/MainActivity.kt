package com.cineplay.focusyt

import android.content.Context

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : AppCompatActivity() {

    private var currentTab = 0 // 0=YT Music, 1=YouTube, 2=Settings
    private var ytMusicLoaded = false
    private var youtubeLoaded = false

    private var adBlockEnabled = true
    private var bgPlayEnabled = true
    private var hideShortsEnabled = true
    private var isCurrentlyPlaying = false
    private var lastBgUpdateMs = 0L
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null

    private lateinit var mainContent: LinearLayout
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var tvTopTitle: TextView
    private lateinit var btnTopBgToggle: ImageView

    private lateinit var webYtMusic: BackgroundWebView
    private lateinit var webYoutube: BackgroundWebView
    private lateinit var settingsContainer: ScrollView

    private lateinit var ivTabYtMusic: ImageView
    private lateinit var tvTabYtMusic: TextView
    private lateinit var ivTabYoutube: ImageView
    private lateinit var tvTabYoutube: TextView
    private lateinit var ivTabSettings: ImageView
    private lateinit var tvTabSettings: TextView

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val handler = Handler(Looper.getMainLooper())
    private val sleepTimerRunnable = Runnable {
        pauseBothWebViews()
        stopBgServiceIfRunning()
        Toast.makeText(this, "Sleep Timer Ended - Paused", Toast.LENGTH_SHORT).show()
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!DeviceGuard.enforceOrExit(this)) return

        setContentView(R.layout.activity_main)
        findViewById<android.view.View>(R.id.btnClearCache)?.setOnClickListener { clearAppCache() }
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        val sp = getSharedPreferences("focusyt_settings", MODE_PRIVATE)
        adBlockEnabled = sp.getBoolean("yt_adblock", true)
        bgPlayEnabled = sp.getBoolean("yt_bg_play", true)
        hideShortsEnabled = sp.getBoolean("yt_hide_shorts", true)

        bindViews()
        setupWebView(webYtMusic, isMusic = true)
        setupWebView(webYoutube, isMusic = false)
        setupControls()
        setupSettings()
        wireBgBridge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        handleIncomingIntent(intent)
        if (!ytMusicLoaded && !youtubeLoaded) {
            switchTab(0)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(src: Intent?) {
        val url = src?.dataString ?: return
        if (url.contains("music.youtube.com")) {
            switchTab(0)
            webYtMusic.loadUrl(url)
            ytMusicLoaded = true
        } else if (url.contains("youtube.com") || url.contains("youtu.be")) {
            switchTab(1)
            webYoutube.loadUrl(url)
            youtubeLoaded = true
        }
    }

    private fun bindViews() {
        mainContent = findViewById(R.id.mainContent)
        fullscreenContainer = findViewById(R.id.fullscreenContainer)
        tvTopTitle = findViewById(R.id.tvTopTitle)
        btnTopBgToggle = findViewById(R.id.btnTopBgToggle)

        webYtMusic = findViewById(R.id.webYtMusic)
        webYoutube = findViewById(R.id.webYoutube)
        settingsContainer = findViewById(R.id.settingsContainer)

        ivTabYtMusic = findViewById(R.id.ivTabYtMusic)
        tvTabYtMusic = findViewById(R.id.tvTabYtMusic)
        ivTabYoutube = findViewById(R.id.ivTabYoutube)
        tvTabYoutube = findViewById(R.id.tvTabYoutube)
        ivTabSettings = findViewById(R.id.ivTabSettings)
        tvTabSettings = findViewById(R.id.tvTabSettings)

        updateBgToggleIcon()
    }

    private fun activeWebView(): BackgroundWebView {
        return if (currentTab == 1) webYoutube else webYtMusic
    }

    private fun wireBgBridge() {
        YtBgBridge.onTogglePlayPause = {
            runOnUiThread {
                activeWebView().evaluateJavascript("if(window.focusPlayToggle){focusPlayToggle();}", null)
            }
        }
        YtBgBridge.onResumeOnly = {
            runOnUiThread {
                requestMediaFocus()
                activeWebView().evaluateJavascript("var v=document.querySelector('video,audio');if(v){v.play();}", null)
            }
        }
        YtBgBridge.onPauseOnly = {
            runOnUiThread { pauseBothWebViews() }
        }
        YtBgBridge.onStopAndClose = {
            runOnUiThread {
                pauseBothWebViews()
                abandonMediaFocus()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView(wv: BackgroundWebView, isMusic: Boolean) {
        wv.setBackgroundColor(Color.BLACK)
        wv.allowBackgroundPlay = bgPlayEnabled

        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(wv, true)

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
            useWideViewPort = true
            loadWithOverviewMode = true
            // Desktop-friendly Chrome UA on YT Music unlocks full player without "Open in App" nag;
            // Mobile Chrome UA on YouTube gives smooth mobile layout.
            userAgentString = if (isMusic) {
                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
            } else {
                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
            }
        }

        wv.isFocusable = true
        wv.isFocusableInTouchMode = true
        wv.setOnTouchListener { v, event ->
            when (event?.action) {
                android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP -> {
                    if (v != null && !v.hasFocus()) v.requestFocus()
                }
            }
            false
        }
        wv.addJavascriptInterface(WebBridge(), "AndroidBridge")

        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                if (adBlockEnabled && AdBlocker.isAdUrl(request?.url)) {
                    return AdBlocker.emptyResponse()
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                // Block intent:// links that try to kick user out to Play Store or official YouTube app
                if (url.startsWith("intent://") || url.startsWith("vnd.youtube:")) {
                    return true
                }
                return false
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                super.onPageCommitVisible(view, url)
                injectInto(wv)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                injectInto(wv)
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun getDefaultVideoPoster(): android.graphics.Bitmap? {
                return android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
            }
            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                fullscreenContainer.addView(
                    view,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
                fullscreenContainer.visibility = View.VISIBLE
                mainContent.visibility = View.GONE
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                hideSystemBars(true)
            }

            override fun onHideCustomView() {
                if (customView == null) return
                fullscreenContainer.removeView(customView)
                fullscreenContainer.visibility = View.GONE
                mainContent.visibility = View.VISIBLE
                customView = null
                customViewCallback?.onCustomViewHidden()
                customViewCallback = null
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                hideSystemBars(false)
            }
        }
    }

    private fun injectInto(wv: WebView) {
        val script = AdBlocker.buildInjectionScript(
            adBlockEnabled = adBlockEnabled,
            bgPlayEnabled = bgPlayEnabled,
            hideShortsEnabled = hideShortsEnabled
        )
        try {
            wv.evaluateJavascript(script, null)
        } catch (_: Exception) {}
    }

    private fun setupControls() {
        findViewById<View>(R.id.btnWebBack).setOnClickListener {
            val wv = activeWebView()
            if (currentTab != 2 && wv.canGoBack()) wv.goBack()
        }

        findViewById<View>(R.id.btnWebReload).setOnClickListener {
            if (currentTab != 2) activeWebView().reload()
        }

        findViewById<View>(R.id.btnTopSleep).setOnClickListener { showSleepTimerDialog() }

        btnTopBgToggle.setOnClickListener {
            bgPlayEnabled = !bgPlayEnabled
            webYtMusic.allowBackgroundPlay = bgPlayEnabled
            webYoutube.allowBackgroundPlay = bgPlayEnabled
            getSharedPreferences("focusyt_settings", MODE_PRIVATE)
                .edit().putBoolean("yt_bg_play", bgPlayEnabled).apply()
            findViewById<SwitchCompat>(R.id.swBgPlay).isChecked = bgPlayEnabled
            updateBgToggleIcon()
            injectInto(webYtMusic)
            injectInto(webYoutube)
            if (!bgPlayEnabled) stopBgServiceIfRunning()
            Toast.makeText(
                this,
                if (bgPlayEnabled) "Screen-Off Background Play: ON" else "Background Play: OFF",
                Toast.LENGTH_SHORT
            ).show()
        }

        findViewById<View>(R.id.tabYtMusic).setOnClickListener { switchTab(0) }
        findViewById<View>(R.id.tabYoutube).setOnClickListener { switchTab(1) }
        findViewById<View>(R.id.tabSettings).setOnClickListener { switchTab(2) }
    }

    private fun switchTab(tab: Int) {
        // Pause the other WebView when switching between YT Music and YouTube so both don't overlap!
        if (tab == 0 && currentTab == 1) {
            webYoutube.evaluateJavascript("if(window.focusPlayPause){focusPlayPause();}", null)
        } else if (tab == 1 && currentTab == 0) {
            webYtMusic.evaluateJavascript("if(window.focusPlayPause){focusPlayPause();}", null)
        }

        currentTab = tab
        val active = 0xFFFFFFFF.toInt()
        val inactive = 0xFF7A7A84.toInt()

        ivTabYtMusic.setColorFilter(if (tab == 0) 0xFFFF3B30.toInt() else inactive)
        tvTabYtMusic.setTextColor(if (tab == 0) active else inactive)
        ivTabYoutube.setColorFilter(if (tab == 1) 0xFFFF3B30.toInt() else inactive)
        tvTabYoutube.setTextColor(if (tab == 1) active else inactive)
        ivTabSettings.setColorFilter(if (tab == 2) 0xFFFF3B30.toInt() else inactive)
        tvTabSettings.setTextColor(if (tab == 2) active else inactive)

        webYtMusic.visibility = if (tab == 0) View.VISIBLE else View.GONE
        webYoutube.visibility = if (tab == 1) View.VISIBLE else View.GONE
        settingsContainer.visibility = if (tab == 2) View.VISIBLE else View.GONE

        when (tab) {
            0 -> {
                tvTopTitle.text = "YouTube Music"
                if (!ytMusicLoaded) {
                    ytMusicLoaded = true
                    webYtMusic.loadUrl("https://music.youtube.com")
                }
            }
            1 -> {
                tvTopTitle.text = "YouTube"
                if (!youtubeLoaded) {
                    youtubeLoaded = true
                    webYoutube.loadUrl("https://m.youtube.com")
                }
            }
            2 -> {
                tvTopTitle.text = "Settings"
            }
        }
    }

    private fun setupSettings() {
        val sp = getSharedPreferences("focusyt_settings", MODE_PRIVATE)
        val swAdBlock = findViewById<SwitchCompat>(R.id.swAdBlock)
        val swBgPlay = findViewById<SwitchCompat>(R.id.swBgPlay)
        val swHideShorts = findViewById<SwitchCompat>(R.id.swHideShorts)

        findViewById<TextView>(R.id.tvDeviceLockStatus).text = DeviceGuard.getStatusLabel()

        swAdBlock.isChecked = adBlockEnabled
        swBgPlay.isChecked = bgPlayEnabled
        swHideShorts.isChecked = hideShortsEnabled

        swAdBlock.setOnCheckedChangeListener { _, checked ->
            adBlockEnabled = checked
            sp.edit().putBoolean("yt_adblock", checked).apply()
            injectInto(webYtMusic)
            injectInto(webYoutube)
        }

        swBgPlay.setOnCheckedChangeListener { _, checked ->
            bgPlayEnabled = checked
            webYtMusic.allowBackgroundPlay = checked
            webYoutube.allowBackgroundPlay = checked
            sp.edit().putBoolean("yt_bg_play", checked).apply()
            updateBgToggleIcon()
            injectInto(webYtMusic)
            injectInto(webYoutube)
            if (!checked) stopBgServiceIfRunning()
        }

        swHideShorts.setOnCheckedChangeListener { _, checked ->
            hideShortsEnabled = checked
            sp.edit().putBoolean("yt_hide_shorts", checked).apply()
            injectInto(webYoutube)
        }

        findViewById<View>(R.id.rowClearCache).setOnClickListener {
            webYtMusic.clearCache(true)
            webYoutube.clearCache(true)
            Toast.makeText(this, "Web cache cleared", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showSleepTimerDialog() {
        val labels = arrayOf("Off", "15 Minutes", "30 Minutes", "45 Minutes", "60 Minutes")
        val mins = intArrayOf(0, 15, 30, 45, 60)
        AlertDialog.Builder(this, R.style.Theme_FocusPlay_Dialog)
            .setTitle("Sleep Timer")
            .setItems(labels) { _, which ->
                handler.removeCallbacks(sleepTimerRunnable)
                val m = mins[which]
                if (m == 0) Toast.makeText(this, "Sleep Timer Off", Toast.LENGTH_SHORT).show()
                else {
                    handler.postDelayed(sleepTimerRunnable, m * 60_000L)
                    Toast.makeText(this, "Auto-Pause in $m min", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun updateBgToggleIcon() {
        btnTopBgToggle.setColorFilter(if (bgPlayEnabled) 0xFFFF3B30.toInt() else 0xFF888890.toInt())
    }

    private fun pauseBothWebViews() {
        try { webYtMusic.evaluateJavascript("if(window.focusPlayPause){focusPlayPause();}", null) } catch (_: Exception) {}
        try { webYoutube.evaluateJavascript("if(window.focusPlayPause){focusPlayPause();}", null) } catch (_: Exception) {}
    }

    private fun requestMediaFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .build()
            focusRequest = req
            am.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }
    }

    private fun abandonMediaFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(null)
        }
    }

    private fun scheduleBgUpdate() {
        if (!YtBgBridge.isServiceRunning) return
        val now = System.currentTimeMillis()
        if (now - lastBgUpdateMs < 1000L) return
        lastBgUpdateMs = now
        startService(Intent(this@MainActivity, YtBackgroundService::class.java).apply {
            action = YtBackgroundService.ACTION_UPDATE
        })
    }

    private fun startBgServiceIfNeeded() {
        if (!bgPlayEnabled) return
        requestMediaFocus()
        val activePlaying = if (isCurrentlyPlaying) true else (ytMusicLoaded || youtubeLoaded)
        YtBgBridge.isPlaying = activePlaying
        val svcIntent = Intent(this, YtBackgroundService::class.java).apply {
            action = YtBackgroundService.ACTION_START
        }
        ContextCompat.startForegroundService(this, svcIntent)
    }

    private fun clearAppCache() {
        try {
            webYtMusic.clearCache(true)
            webYoutube.clearCache(true)
            cacheDir.deleteRecursively()
            codeCacheDir.deleteRecursively()
            android.widget.Toast.makeText(this, "Cache cleared", android.widget.Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {}
    }

    private fun stopBgServiceIfRunning() {
        if (YtBgBridge.isServiceRunning) {
            try { stopService(Intent(this, YtBackgroundService::class.java)) } catch (_: Exception) {}
            YtBgBridge.isServiceRunning = false
        }
    }

    inner class WebBridge {
        @JavascriptInterface
        fun onTitle(title: String?) {
            if (title.isNullOrBlank()) return
            runOnUiThread {
                YtBgBridge.currentTitle = title
                scheduleBgUpdate()
            }
        }

        @JavascriptInterface
        fun onPlayStateChanged(playing: Boolean) {
            runOnUiThread {
                isCurrentlyPlaying = playing
                YtBgBridge.isPlaying = playing
                scheduleBgUpdate()
            }
        }
    }

    private fun hideSystemBars(hide: Boolean) {
        WindowCompat.setDecorFitsSystemWindows(window, !hide)
        val ctrl = WindowInsetsControllerCompat(window, window.decorView)
        if (hide) {
            ctrl.hide(WindowInsetsCompat.Type.systemBars())
            ctrl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            ctrl.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            customView != null -> activeWebView().webChromeClient?.onHideCustomView()
            currentTab != 2 && activeWebView().canGoBack() -> activeWebView().goBack()
            else -> super.onBackPressed()
        }
    }

    override fun onResume() {
        super.onResume()
        webYtMusic.onResume()
        webYoutube.onResume()
        if (YtBgBridge.isServiceRunning) {
            scheduleBgUpdate()
        }
    }

    override fun onPause() {
        super.onPause()
        if (bgPlayEnabled && !isFinishing) {
            startBgServiceIfNeeded()
        } else {
            pauseBothWebViews()
            webYtMusic.onPause()
            webYoutube.onPause()
            abandonMediaFocus()
            stopBgServiceIfRunning()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        stopBgServiceIfRunning()
        YtBgBridge.onTogglePlayPause = null
        YtBgBridge.onPauseOnly = null
        YtBgBridge.onResumeOnly = null
        YtBgBridge.onStopAndClose = null
        abandonMediaFocus()
        try {
            webYtMusic.allowBackgroundPlay = false
            webYtMusic.destroy()
            webYoutube.allowBackgroundPlay = false
            webYoutube.destroy()
        } catch (_: Exception) {}
    }
}
