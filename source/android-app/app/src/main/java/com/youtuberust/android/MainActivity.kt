package com.youtuberust.android

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Rational
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import com.example.core.HqHost
import com.example.core.LinkLookups
import com.example.core.WebVideo
import com.example.core.YtDlpUpdates
import com.example.data.model.YtDlpChannel
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    companion object {
        private const val YOUTUBE_MOBILE_URL = "https://m.youtube.com/"
        const val EXTRA_SHEET = "sheet"
        const val EXTRA_KEEP_OPEN_PAGE = "keep_open_page"
        private const val PREFS_NAME = "youtuberust_prefs"
        private const val KEY_APP_SETTINGS = "app_settings_json"
        private var open = java.lang.ref.WeakReference<MainActivity>(null)

        /** The page's own player gives way to one the page did not open. */
        fun pauseForHqPlayer() {
            val page = open.get() ?: return
            page.runOnUiThread {
                if (!page.isDestroyed) page.webView.evaluateJavascript("window.__yrGoToHqPlayer && window.__yrGoToHqPlayer();", null)
            }
        }

        private const val KEY_RESUME_BAR_VIDEO_ID = "resume_bar_video_id"
        private const val KEY_RESUME_BAR_JSON = "resume_bar_json"
        private const val ACTION_PIP_PLAY = "com.youtuberust.android.PIP_PLAY"
        private const val ACTION_PIP_PAUSE = "com.youtuberust.android.PIP_PAUSE"
        private const val REQ_NOTIF_PERM = 2001
    }

    private lateinit var rootContainer: FrameLayout
    private lateinit var fullscreenContainer: FullscreenGestureFrameLayout
    private lateinit var startupSkeleton: StartupSkeletonOverlay
    private lateinit var errorOverlay: LinearLayout
    private lateinit var errorDetailText: TextView
    private lateinit var webView: BackgroundWebView
    private var initialSkeletonDismissed: Boolean = false
    private var headerCapturedThisSession: Boolean = false

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    @Volatile
    private var currentPageUrl: String = YOUTUBE_MOBILE_URL
    @Volatile
    private var lastMainFrameRequestUrl: String = YOUTUBE_MOBILE_URL
    private var authChallengeWarningAccepted: Boolean = false
    private var authChallengeWarningDialog: AlertDialog? = null
    private var authChallengeCountDownTimer: CountDownTimer? = null
    private var lastOopsDialogUrl: String = ""

    @Volatile
    private var isVideoPlaying: Boolean = false

    @Volatile
    private var videoWidth: Int = 16

    @Volatile
    private var videoHeight: Int = 9

    @Volatile
    private var videoRotationDeg: Int = 0

    @Volatile
    private var currentTitle: String = "YoutubeRust"

    @Volatile
    private var currentAuthor: String = "YouTube"

    @Volatile
    private var currentVideoId: String = ""

    @Volatile
    private var currentThumbUrl: String = ""

    private var isLandscapeFullscreen: Boolean = false
    @Volatile
    private var fullscreenVideoTopPx: Int = -1
    @Volatile
    private var lastStatusBarTopPx: Int = 0
    private var suppressAutoPipOnce: Boolean = false
    @Volatile
    private var isActivityResumed: Boolean = false
    @Volatile
    private var cachedVideoEffect: String = "off"
    @Volatile
    private var cachedAlEnabled: Boolean = true
    @Volatile
    private var cachedAlSaveMode: Boolean = true
    @Volatile
    private var lastCosmeticKey: String = ""
    private var resyncPlayerAfterPipExit: Boolean = false
    @Volatile
    private var lastAppliedWebPipMode: Boolean = false
    @Volatile
    private var pipEntryGraceUntilElapsedMs: Long = 0L
    private var lastPipResyncScheduledElapsedMs: Long = 0L
    @Volatile
    private var lastFailedMainFrameUrl: String? = null
    @Volatile
    private var mainFrameErrorOnCurrentLoad: Boolean = false
    private var lastAutoReconnectElapsedMs: Long = 0L
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile
    private var isWebOverlayOpen: Boolean = false
    @Volatile
    private var pendingStartupPage: String = ""
    @Volatile
    private var currentVideoPosMs: Long = 0L
    @Volatile
    private var currentVideoDurMs: Long = 0L
    private var wasInPipMode: Boolean = false
    private var pendingNavigateHomeAfterPipClose: Boolean = false
    private var playbackServiceStarted: Boolean = false
    private var lastServiceSyncElapsedMs: Long = 0L
    private var lastPipRotDeg: Int = 0
    private var currentPlaybackRate: Float = 1.0f
    private var sleepScreenDimmed: Boolean = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var sleepTimerEndElapsedMs: Long = 0L
    private var sleepOnVideoEnd: Boolean = false
    private val sleepTimerRunnable = Runnable { executeSleepTimerExpiry() }

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private lateinit var thermalLogger: ThermalTelemetryLogger
    private val diagnosticEventLock = Any()
    private val diagnosticEvents = ArrayDeque<String>()

    private fun recordDiagnosticEvent(type: String, detail: String = "") {
        val event = JSONObject().put("at", System.currentTimeMillis()).put("type", type).put("detail", detail).toString()
        synchronized(diagnosticEventLock) {
            diagnosticEvents.addLast(event)
            while (diagnosticEvents.size > 240) diagnosticEvents.removeFirst()
        }
    }

    private fun diagnosticLifecycleDetail(): String {
        val webViewState = if (::webView.isInitialized) {
            "webViewVisible=${webView.visibility == View.VISIBLE},webViewShown=${webView.isShown}," +
                "webViewAttached=${webView.isAttachedToWindow},webViewFocused=${webView.hasWindowFocus()}," +
                "webViewSize=${webView.width}x${webView.height},webViewAlpha=${webView.alpha}"
        } else {
            "webView=uninitialized"
        }
        return "pip=$isInPictureInPictureMode,effPip=${isEffectivelyInPipMode()},multiWin=$isInMultiWindowMode,resumed=$isActivityResumed,videoPlaying=$isVideoPlaying," +
            "webOverlay=$isWebOverlayOpen,fullscreen=${customView != null}," +
            "windowFocus=${window.decorView.hasWindowFocus()},$webViewState"
    }

    private fun diagnosticEventsJson(): String = synchronized(diagnosticEventLock) {
        org.json.JSONArray(diagnosticEvents.toList()).toString()
    }

    private lateinit var scriptBackgroundPlay: String
    private lateinit var scriptAdblockCleaner: String
    private lateinit var scriptSponsorBlock: String
    private lateinit var scriptAmbilight: String
    private lateinit var scriptPlayerTools: String
    private lateinit var scriptAppUi: String

    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_PIP_PLAY -> {
                    isVideoPlaying = true
                    if (isEffectivelyInPipMode()) {
                        runCatching {
                            setPictureInPictureParams(buildPipParams(videoWidth, videoHeight, videoRotationDeg))
                        }
                    }
                    setWebVideoPlaying(true)
                }
                ACTION_PIP_PAUSE -> {
                    isVideoPlaying = false
                    if (isEffectivelyInPipMode()) {
                        runCatching {
                            setPictureInPictureParams(buildPipParams(videoWidth, videoHeight, videoRotationDeg))
                        }
                    }
                    setWebVideoPlaying(false)
                }
            }
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> pushWebBackgroundState(true)
                Intent.ACTION_SCREEN_ON -> {
                    if (!isEffectivelyInPipMode() &&
                        lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                    ) {
                        pushWebBackgroundState(false)
                    }
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = AudioManager.STREAM_MUSIC
        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true)
        }

        val filtersDir = File(filesDir, "filters").apply { mkdirs() }
        RustBridge.nativeInit(filtersDir.absolutePath)
        syncNativeAdblockFlagFromPrefs()
        thermalLogger = ThermalTelemetryLogger(this, ioExecutor) { buildThermalSnapshot() }
        thermalLogger.start()

        scriptBackgroundPlay = readAsset("scripts/background_play.js")
        scriptAdblockCleaner = readAsset("scripts/adblock_cleaner.js")
        scriptSponsorBlock = readAsset("scripts/sponsorblock.js")
        scriptAmbilight = readAsset("scripts/ambilight.js")
        scriptPlayerTools = readAsset("scripts/player_tools.js")
        scriptAppUi = readAsset("scripts/app_ui.js")

        PlaybackService.onSetPlayingCallback = { play ->
            setWebVideoPlaying(play)
        }
        PlaybackService.onSeekToCallback = { posMs ->
            runOnUiThread {
                webView.evaluateJavascript(
                    "window.__yrSeekVideoTo && window.__yrSeekVideoTo(${posMs / 1000.0});",
                    null
                )
            }
        }
        PlaybackService.onStoppedCallback = {
            playbackServiceStarted = false
            isVideoPlaying = false
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    REQ_NOTIF_PERM
                )
            }
        }

        val pipFilter = IntentFilter().apply {
            addAction(ACTION_PIP_PLAY)
            addAction(ACTION_PIP_PAUSE)
        }
        val screenFilter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(pipReceiver, pipFilter, RECEIVER_NOT_EXPORTED)
            registerReceiver(screenReceiver, screenFilter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(pipReceiver, pipFilter)
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(screenReceiver, screenFilter)
        }

        rootContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0F0F0F"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        fullscreenContainer = FullscreenGestureFrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            canInterceptGesture = { !isWebOverlayOpen }
            onTouchDiagnostic = { action, x, y, detail ->
                recordDiagnosticEvent("native-touch:fullscreen-$action", "x=${(x * 100).toInt()}%,y=${(y * 100).toInt()}%,$detail")
            }
            currentBrightnessProvider = { window.attributes.screenBrightness }
            onBrightnessChange = { value ->
                sleepScreenDimmed = false
                window.attributes = window.attributes.apply {
                    screenBrightness = value.coerceIn(0.01f, 1f)
                }
            }
            currentPlaybackRateProvider = { currentPlaybackRate }
            videoTopPxProvider = { fullscreenVideoTopPx }
            isLandscapeProvider = { isLandscapeFullscreen }
            onSpeedChange = { rate ->
                currentPlaybackRate = rate
                val rStr = String.format(java.util.Locale.US, "%.2f", rate)
                webView.evaluateJavascript(
                    "window.__yrSetPlaybackRate && window.__yrSetPlaybackRate($rStr, false);",
                    null
                )
            }
            onSpeedCommit = { rate ->
                currentPlaybackRate = rate
                val rStr = String.format(java.util.Locale.US, "%.2f", rate)
                webView.evaluateJavascript(
                    "window.__yrSetPlaybackRate && window.__yrSetPlaybackRate($rStr, true);",
                    null
                )
            }
        }

        webView = BackgroundWebView(this).apply {
            setBackgroundColor(Color.parseColor("#0F0F0F"))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        configureWebView(webView)
        var nativeTapDownX = 0f
        var nativeTapDownY = 0f
        var nativeTapDownAt = 0L
        var nativeTapCandidate = false
        val nativeTapSlop = ViewConfiguration.get(this).scaledTouchSlop
        webView.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    nativeTapDownX = event.x
                    nativeTapDownY = event.y
                    nativeTapDownAt = SystemClock.uptimeMillis()
                    nativeTapCandidate = true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - nativeTapDownX
                    val dy = event.y - nativeTapDownY
                    if (kotlin.math.abs(dx) > nativeTapSlop || kotlin.math.abs(dy) > nativeTapSlop) {
                        nativeTapCandidate = false
                    }
                }
                android.view.MotionEvent.ACTION_POINTER_DOWN,
                android.view.MotionEvent.ACTION_CANCEL -> nativeTapCandidate = false
                android.view.MotionEvent.ACTION_UP -> {
                    val elapsed = SystemClock.uptimeMillis() - nativeTapDownAt
                    if (nativeTapCandidate && elapsed <= 500L && view.width > 0 && view.height > 0) {
                        val nx = (event.x / view.width).coerceIn(0f, 1f)
                        val ny = (event.y / view.height).coerceIn(0f, 1f)
                        recordDiagnosticEvent("native-touch:webview-tap", "x=${(nx * 100).toInt()}%,y=${(ny * 100).toInt()}")
                        val jsX = String.format(java.util.Locale.US, "%.5f", nx)
                        val jsY = String.format(java.util.Locale.US, "%.5f", ny)
                        webView.evaluateJavascript(
                            "(() => { if (typeof window.__yrOnNativePlayerTap !== 'function') return 'missing'; return window.__yrOnNativePlayerTap($jsX,$jsY); })();"
                        ) { result ->
                            recordDiagnosticEvent("native-touch:webview-tap-result", result?.take(120) ?: "null")
                        }
                    }
                    nativeTapCandidate = false
                }
            }
            false
        }
        rootContainer.addView(webView)
        startupSkeleton = StartupSkeletonOverlay(this)
        rootContainer.addView(
            startupSkeleton,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        errorOverlay = buildErrorOverlay()
        rootContainer.addView(errorOverlay)
        rootContainer.addView(fullscreenContainer)
        setContentView(rootContainer)
        registerNetworkRecoveryCallback()
        mainHandler.postDelayed({
            if (!isFinishing && !isDestroyed && ::webView.isInitialized) {
                lastCosmeticKey = ""
                injectRustCosmeticCss(webView, webView.url ?: currentPageUrl)
            }
        }, 4800L)

        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = false
        insetsController.isAppearanceLightNavigationBars = false

        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { _, insets ->
            val statusTop = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or
                    WindowInsetsCompat.Type.displayCutout()
            ).top
            if (statusTop > 0) {
                lastStatusBarTopPx = statusTop
            }
            val lp = webView.layoutParams as FrameLayout.LayoutParams
            var left = 0
            var top = 0
            var right = 0
            var bottom = 0
            if (customView == null && !isEffectivelyInPipMode()) {
                val bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or
                        WindowInsetsCompat.Type.displayCutout() or
                        WindowInsetsCompat.Type.ime()
                )
                left = bars.left
                top = bars.top
                right = bars.right
                bottom = bars.bottom
            }
            if (lp.leftMargin != left || lp.topMargin != top || lp.rightMargin != right || lp.bottomMargin != bottom) {
                lp.setMargins(left, top, right, bottom)
                webView.layoutParams = lp
            }
            if (::startupSkeleton.isInitialized) {
                val slp = startupSkeleton.layoutParams as FrameLayout.LayoutParams
                if (slp.leftMargin != left || slp.topMargin != top || slp.rightMargin != right || slp.bottomMargin != bottom) {
                    slp.setMargins(left, top, right, bottom)
                    startupSkeleton.layoutParams = slp
                }
            }
            val safeTopDp = if (top == 0 && lastStatusBarTopPx > 0) {
                kotlin.math.round(lastStatusBarTopPx / resources.displayMetrics.density).toInt()
            } else {
                0
            }
            if (::webView.isInitialized) {
                webView.evaluateJavascript(
                    "document.documentElement.style.setProperty('--yr-fs-safe-top','${safeTopDp}px');",
                    null
                )
            }
            insets
        }
        ViewCompat.requestApplyInsets(rootContainer)
        YouTubeNotificationJobService.syncSchedule(this, YouTubeNotificationPoller.isEnabled(this))

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (::webView.isInitialized) {
                    webView.evaluateJavascript(
                        "window.__yrHandleBackPress ? window.__yrHandleBackPress() : false;"
                    ) { handled ->
                        if (handled?.trim() == "true") return@evaluateJavascript
                        saveVideoStateThen {
                            if (customView != null) {
                                exitHtmlFullscreen()
                            } else if (webView.canGoBack()) {
                                webView.goBack()
                            } else {
                                finish()
                            }
                        }
                    }
                    return
                }
                saveVideoStateThen {
                    if (customView != null) {
                        exitHtmlFullscreen()
                    } else if (webView.canGoBack()) {
                        webView.goBack()
                    } else {
                        finish()
                    }
                }
            }
        })

        val incomingUrl = resolveIncomingYouTubeUrl(intent)
        val initialUrl = if (incomingUrl != null) {
            setIntent(Intent(Intent.ACTION_MAIN))
            pendingStartupPage = ""
            incomingUrl
        } else {
            resolveStartupUrl()
        }
        intent.getStringExtra(EXTRA_SHEET)?.let {
            setIntent(Intent(Intent.ACTION_MAIN))
            pendingStartupPage = it
        }
        startupSkeleton.show(watchMode = isWatchOrShortsUrl(initialUrl))
        mainHandler.postDelayed({ dismissStartupSkeleton() }, 6500L)
        webView.loadUrl(initialUrl)
        open = java.lang.ref.WeakReference(this)
        mainHandler.postDelayed({ AppUpdater.checkOnStartup(this, ioExecutor) }, 2200L)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_SHEET)?.let { sheet ->
            webView.evaluateJavascript("window.__yrOpenSheet && window.__yrOpenSheet(${JSONObject.quote(sheet)});", null)
            return
        }
        val url = resolveIncomingYouTubeUrl(intent) ?: return
        setIntent(Intent(Intent.ACTION_MAIN))
        pendingStartupPage = ""
        // Back from HQ Player to the video whose page is still open
        if (intent.getBooleanExtra(EXTRA_KEEP_OPEN_PAGE, false) &&
            YoutubeRustApp.youTubeId(url) == YoutubeRustApp.youTubeId(webView.url.orEmpty())
        ) return
        saveVideoStateThen { webView.loadUrl(url) }
    }

    private fun resolveStartupUrl(): String {
        val raw = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(KEY_APP_SETTINGS, null)
        val startupPage = runCatching {
            if (raw.isNullOrBlank()) "home" else JSONObject(raw).optString("startupPage", "home")
        }.getOrDefault("home")
        return when (startupPage) {
            "last_watched" -> {
                pendingStartupPage = ""
                resolveLatestWatchedVideoUrl() ?: YOUTUBE_MOBILE_URL
            }
            "saved" -> {
                pendingStartupPage = "saved"
                YOUTUBE_MOBILE_URL
            }
            else -> {
                pendingStartupPage = ""
                YOUTUBE_MOBILE_URL
            }
        }
    }

    private fun resolveLatestWatchedVideoUrl(): String? {
        return runCatching {
            val arr = org.json.JSONArray(RustBridge.nativeListVideoHistory())
            // The list also holds videos of other sites, which this page cannot open
            val first = (0 until arr.length()).firstNotNullOfOrNull { i ->
                arr.optJSONObject(i)?.takeIf { it.optString("site", "").isEmpty() }
            } ?: return null
            val savedUrl = first.optString("url", "").trim()
            if (savedUrl.isNotEmpty() && isYouTubeHostUrl(savedUrl)) {
                return savedUrl
            }
            val videoId = first.optString("videoId", "").trim()
            if (videoId.isNotEmpty()) {
                "https://m.youtube.com/watch?v=${Uri.encode(videoId)}"
            } else {
                null
            }
        }.getOrNull()
    }

    private fun saveVideoStateThen(action: () -> Unit) {
        if (!::webView.isInitialized) {
            ioExecutor.execute { RustBridge.nativeFlushVideoState() }
            action()
            return
        }
        webView.evaluateJavascript(
            "window.__yrSaveVideoStateNow ? window.__yrSaveVideoStateNow() : false;"
        ) {
            ioExecutor.execute { RustBridge.nativeFlushVideoState() }
            action()
        }
    }

    private fun resolveIncomingYouTubeUrl(intent: Intent?): String? {
        if (intent == null) return null
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return null
        if (intent.action != Intent.ACTION_VIEW) return null
        val uri = intent.data ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host == "youtu.be") {
            val id = uri.pathSegments.firstOrNull()?.takeIf { it.isNotBlank() } ?: return null
            val t = uri.getQueryParameter("t")
            val builder = Uri.Builder()
                .scheme("https")
                .authority("m.youtube.com")
                .path("/watch")
                .appendQueryParameter("v", id)
            if (!t.isNullOrBlank()) {
                builder.appendQueryParameter("t", t)
            }
            return builder.build().toString()
        }
        if (host == "youtube.com" || host.endsWith(".youtube.com")) {
            return uri.buildUpon().scheme("https").authority("m.youtube.com").build().toString()
        }
        return null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(wv: BackgroundWebView) {
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            allowFileAccess = false
            allowContentAccess = false
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = userAgentString
                .replace("; wv", "")
                .replace(Regex("\\s*Version/\\d+\\.\\d+"), "")
        }

        wv.addJavascriptInterface(AndroidJsBridge(), "AndroidBridge")

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString() ?: return false
                if (RustBridge.nativeIsAllowedInApp(url)) {
                    if (isAuthChallengeWarningUrl(url) && !authChallengeWarningAccepted) {
                        showAuthChallengeWarningDialog(pendingUrl = url)
                        return true
                    }
                    return false
                }
                if (url.startsWith("https://") || url.startsWith("http://")) {
                    if (isFinishing || isDestroyed) return true
                    val parsedUri = runCatching { Uri.parse(url) }.getOrNull() ?: return true
                    val host = parsedUri.host?.takeIf { it.isNotBlank() } ?: url
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle(AppLang.t(this@MainActivity, "Mở liên kết ngoài", "Open external link"))
                        .setMessage(
                            AppLang.t(
                                this@MainActivity,
                                "Bạn sắp rời YouTube để mở \"$host\" bằng trình duyệt ngoài trên điện thoại.",
                                "You are leaving YouTube to open \"$host\" in your phone's external browser."
                            )
                        )
                        .setPositiveButton(AppLang.t(this@MainActivity, "Tiếp tục", "Continue")) { _, _ ->
                            suppressAutoPipOnce = true
                            runCatching {
                                startActivity(Intent(Intent.ACTION_VIEW, parsedUri))
                            }
                        }
                        .setNegativeButton(AppLang.t(this@MainActivity, "Hủy", "Cancel"), null)
                        .show()
                }
                return true
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val req = request ?: return null
                if (req.isForMainFrame) {
                    req.url?.toString()?.let {
                        if (it.startsWith("https://") || it.startsWith("http://")) {
                            lastMainFrameRequestUrl = it
                        }
                    }
                    return null
                }
                val url = req.url?.toString() ?: return null
                if (!url.startsWith("https://") && !url.startsWith("http://")) {
                    return null
                }
                val referer = req.requestHeaders["Referer"] ?: req.requestHeaders["referer"] ?: ""
                if (RustBridge.nativeIsGoogleAuthUrl(url) ||
                    RustBridge.nativeIsGoogleAuthUrl(currentPageUrl) ||
                    RustBridge.nativeIsGoogleAuthUrl(lastMainFrameRequestUrl) ||
                    (referer.isNotEmpty() && RustBridge.nativeIsGoogleAuthUrl(referer))
                ) {
                    return null
                }
                if (isFastAllowCdnRequest(url)) {
                    return null
                }

                val resourceType = inferResourceType(req)
                val sourceUrl = currentPageUrl
                if (RustBridge.nativeShouldBlockUrl(url, sourceUrl, resourceType)) {
                    return WebResourceResponse(
                        "text/plain",
                        "utf-8",
                        403,
                        "Blocked by YoutubeRust",
                        emptyMap(),
                        ByteArrayInputStream(ByteArray(0))
                    )
                }
                return null
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: android.webkit.RenderProcessGoneDetail?
            ): Boolean {
                recordDiagnosticEvent(
                    "webview:render-process-gone",
                    "didCrash=${detail?.didCrash()},rendererPriority=${detail?.rendererPriorityAtExit()},${diagnosticLifecycleDetail()}"
                )
                return super.onRenderProcessGone(view, detail)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                recordDiagnosticEvent("webview:navigation-start", runCatching { Uri.parse(url.orEmpty()).path.orEmpty() }.getOrDefault(""))
                mainFrameErrorOnCurrentLoad = false
                lastCosmeticKey = ""
                isWebOverlayOpen = false
                if (!url.isNullOrBlank()) {
                    currentPageUrl = url
                    if (isAuthChallengeWarningUrl(url) && !authChallengeWarningAccepted) {
                        showAuthChallengeWarningDialog(pendingUrl = null)
                    }
                }
                injectEarlyScripts(view, url)
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                if (!url.isNullOrBlank()) {
                    currentPageUrl = url
                    if (isAuthChallengeWarningUrl(url) && !authChallengeWarningAccepted) {
                        showAuthChallengeWarningDialog(pendingUrl = null)
                    }
                }
                injectRustCosmeticCss(view, url)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame != true) return
                val desc = error?.description?.toString().orEmpty()
                if (desc.contains("ERR_ABORTED", ignoreCase = true)) return
                mainFrameErrorOnCurrentLoad = true
                val rawUrl = request.url?.toString()
                val targetUrl = rawUrl?.takeIf { isYouTubeHostUrl(it) } ?: YOUTUBE_MOBILE_URL
                lastFailedMainFrameUrl = targetUrl
                recordDiagnosticEvent("webview:mainframe-error", "$desc:${targetUrl.take(80)}")
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        showErrorOverlay(desc)
                    }
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                recordDiagnosticEvent("webview:navigation-finished", runCatching { Uri.parse(url.orEmpty()).path.orEmpty() }.getOrDefault(""))
                if (!url.isNullOrBlank() && !url.startsWith("chrome-error://")) {
                    currentPageUrl = url
                    if (!mainFrameErrorOnCurrentLoad) {
                        lastFailedMainFrameUrl = null
                        hideErrorOverlay()
                    }
                    if (RustBridge.nativeIsGoogleAuthUrl(url)) {
                        runCatching { CookieManager.getInstance().flush() }
                        maybeShowYouTubeOopsRecoveryDialog(url)
                    } else if (isYouTubeHostUrl(url)) {
                        authChallengeWarningAccepted = false
                        lastOopsDialogUrl = ""
                    }
                }
                injectDeferredScripts(view, url)
                if (!initialSkeletonDismissed) {
                    mainHandler.postDelayed({ dismissStartupSkeleton() }, 450L)
                }
                if (isHomeUrl(url)) {
                    scheduleHeaderCaptureIfEligible()
                }
                thermalLogger.onStateUpdated("activity_change")
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun getDefaultVideoPoster(): Bitmap {
                return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) return
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                isLandscapeFullscreen = false

                fullscreenContainer.addView(
                    view,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
                fullscreenContainer.visibility = View.VISIBLE

                // Lock fullscreen in portrait mode by default, ignoring Android auto-rotation
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                setSystemBarsHidden(true)
                ViewCompat.requestApplyInsets(rootContainer)

                webView.evaluateJavascript(
                    "window.__yrOnFullscreenChanged && window.__yrOnFullscreenChanged(true, false);",
                    null
                )
                thermalLogger.onStateUpdated("activity_change")
            }

            override fun onHideCustomView() {
                exitHtmlFullscreen()
            }
        }
    }

    private fun exitHtmlFullscreen() {
        val view = customView ?: return
        fullscreenContainer.removeView(view)
        fullscreenContainer.visibility = View.GONE
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        isLandscapeFullscreen = false
        fullscreenVideoTopPx = -1
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        setSystemBarsHidden(false)
        ViewCompat.requestApplyInsets(rootContainer)
        webView.evaluateJavascript(
            "window.__yrOnFullscreenChanged && window.__yrOnFullscreenChanged(false, false);",
            null
        )
        thermalLogger.onStateUpdated("activity_change")
    }

    private fun setSystemBarsHidden(hidden: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hidden) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun injectEarlyScripts(view: WebView?, url: String?) {
        val wv = view ?: return
        val u = url ?: return
        if (RustBridge.nativeIsGoogleAuthUrl(u)) return
        if (!isYouTubeHostUrl(u)) return

        wv.evaluateJavascript(scriptBackgroundPlay, null)
        val isBg = !isActivityResumed || isEffectivelyInPipMode()
        wv.evaluateJavascript(
            "window.__yrSetBackgroundState && window.__yrSetBackgroundState($isBg);",
            null
        )
        wv.evaluateJavascript(scriptAdblockCleaner, null)
    }

    private fun injectDeferredScripts(view: WebView?, url: String?) {
        val wv = view ?: return
        val u = url ?: return
        if (RustBridge.nativeIsGoogleAuthUrl(u)) return
        if (!isYouTubeHostUrl(u)) return

        val isBg = !isActivityResumed || isEffectivelyInPipMode()
        wv.evaluateJavascript(
            "[(window.__yrDeferredScriptsInstalled?1:0),(window.__yrBgPlayInstalled?1:0),(window.__youtubeRustAdCleanerInstalled?1:0)].join(',')"
        ) { raw ->
            if (isFinishing || isDestroyed) return@evaluateJavascript
            val parts = raw?.trim()?.trim('"')?.split(',') ?: emptyList()
            val defInstalled = parts.getOrNull(0) == "1"
            val bgInstalled = parts.getOrNull(1) == "1"
            val adInstalled = parts.getOrNull(2) == "1"
            if (!bgInstalled) {
                wv.evaluateJavascript(scriptBackgroundPlay, null)
            }
            if (!adInstalled) {
                wv.evaluateJavascript(scriptAdblockCleaner, null)
            }
            if (!defInstalled) {
                wv.evaluateJavascript("window.__yrDeferredScriptsInstalled = true;", null)
                wv.evaluateJavascript(scriptSponsorBlock, null)
                wv.evaluateJavascript(scriptPlayerTools, null)
                wv.evaluateJavascript(scriptAppUi, null)
                wv.postDelayed({
                    if (!isFinishing && !isDestroyed) {
                        wv.evaluateJavascript(scriptAmbilight, null)
                    }
                }, 350L)
            }
            wv.evaluateJavascript(
                "window.__yrSetBackgroundState && window.__yrSetBackgroundState($isBg);",
                null
            )
            injectRustCosmeticCss(wv, u)
        }
    }

    private fun setWebVideoPlaying(play: Boolean) {
        runOnUiThread {
            webView.evaluateJavascript(
                "window.__yrSetVideoPlaying && window.__yrSetVideoPlaying($play);",
                null
            )
        }
    }

    private fun pushWebBackgroundState(bg: Boolean) {
        runOnUiThread {
            webView.evaluateJavascript(
                "window.__yrSetBackgroundState && window.__yrSetBackgroundState($bg);",
                null
            )
        }
    }

    private fun isYouTubeHostUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase() ?: return false
        return host == "youtube.com" ||
            host.endsWith(".youtube.com") ||
            host == "youtube-nocookie.com" ||
            host.endsWith(".youtube-nocookie.com")
    }

    private fun isAuthChallengeWarningUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        if (!RustBridge.nativeIsGoogleAuthUrl(url)) return false
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase() ?: return false
        if (host != "accounts.google.com" && !host.startsWith("accounts.google.")) return false
        val path = uri.path?.lowercase() ?: return false
        return path.contains("/challenge/selection") ||
            path.contains("/challenge/pk") ||
            path.contains("/challenge/sk") ||
            path.contains("/challenge/dp") ||
            path.contains("/challenge/az")
    }

    private fun showAuthChallengeWarningDialog(pendingUrl: String?) {
        runOnUiThread {
            if (isFinishing || isDestroyed || authChallengeWarningAccepted) return@runOnUiThread
            if (authChallengeWarningDialog?.isShowing == true) return@runOnUiThread

            authChallengeCountDownTimer?.cancel()
            authChallengeCountDownTimer = null

            val title = AppLang.t(
                this,
                "Lưu ý khi chọn cách đăng nhập khác",
                "Important note before trying another sign-in method"
            )
            val message = AppLang.t(
                this,
                "Cách ổn định nhất trong ứng dụng là đăng nhập bằng mật khẩu, mã SMS, Google Authenticator, mã email khôi phục hoặc mã dự phòng 8 số.\n\nLưu ý giới hạn nền tảng: Nếu bạn chọn Passkey / Khóa màn hình hoặc lời nhắc xác nhận trên thiết bị, Google có thể chặn xác thực bên trong WebView và báo lỗi \"There was an issue signing you into YouTube\".\n\nVui lòng đọc kỹ lưu ý — nút Chuyển tiếp sẽ mở khóa sau 15 giây.",
                "The most reliable methods inside the app are password, SMS code, Google Authenticator, recovery email code, or 8-digit backup codes.\n\nPlatform limitation: Choosing Passkey / Screen lock or a device prompt may be blocked by Google inside Android WebView and trigger \"There was an issue signing you into YouTube\".\n\nPlease review this carefully — Continue unlocks in 15 seconds."
            )
            val backLabel = AppLang.t(this, "Quay lại", "Go back")
            val continueBase = AppLang.t(this, "Chuyển tiếp", "Continue")

            val dialog = AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setCancelable(false)
                .setPositiveButton("$continueBase (15s)", null)
                .setNegativeButton(backLabel) { d, _ ->
                    d.dismiss()
                    if (pendingUrl == null && ::webView.isInitialized && webView.canGoBack()) {
                        webView.goBack()
                    }
                }
                .create()

            dialog.setOnShowListener {
                val posBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                posBtn.isEnabled = false
                posBtn.text = "$continueBase (15s)"
                posBtn.setOnClickListener {
                    if (!posBtn.isEnabled) return@setOnClickListener
                    authChallengeWarningAccepted = true
                    dialog.dismiss()
                    if (pendingUrl != null && ::webView.isInitialized) {
                        webView.loadUrl(pendingUrl)
                    }
                }
                authChallengeCountDownTimer = object : CountDownTimer(15_000L, 1_000L) {
                    override fun onTick(millisUntilFinished: Long) {
                        if (isFinishing || isDestroyed || !dialog.isShowing) return
                        val sec = ((millisUntilFinished + 999L) / 1_000L).coerceAtLeast(1L)
                        posBtn.text = "$continueBase (${sec}s)"
                    }

                    override fun onFinish() {
                        if (isFinishing || isDestroyed || !dialog.isShowing) return
                        posBtn.isEnabled = true
                        posBtn.text = continueBase
                    }
                }.start()
            }

            dialog.setOnDismissListener {
                authChallengeCountDownTimer?.cancel()
                authChallengeCountDownTimer = null
                if (authChallengeWarningDialog === dialog) {
                    authChallengeWarningDialog = null
                }
            }

            authChallengeWarningDialog = dialog
            dialog.show()
        }
    }

    private fun maybeShowYouTubeOopsRecoveryDialog(url: String?) {
        if (url.isNullOrBlank()) return
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return
        if (!uri.scheme.equals("https", ignoreCase = true)) return
        val host = uri.host?.lowercase() ?: return
        if (host != "youtube.com" && !host.endsWith(".youtube.com")) return
        val path = uri.path?.lowercase() ?: return
        if (path != "/oops" && !path.startsWith("/oops/")) return
        if (url == lastOopsDialogUrl) return
        lastOopsDialogUrl = url

        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            AlertDialog.Builder(this)
                .setTitle(AppLang.t(this, "Không thể hoàn tất đăng nhập YouTube", "Could not finish YouTube sign-in"))
                .setMessage(
                    AppLang.t(
                        this,
                        "Phiên đăng nhập vừa bị Google chặn hoặc đứt khi chuyển giao (thường gặp khi dùng Passkey trong WebView). Bạn hãy thử đăng nhập lại bằng mật khẩu, mã SMS hoặc Authenticator.",
                        "Google interrupted the sign-in handoff (commonly triggered by Passkey inside WebView). Try signing in again using password, SMS code, or Authenticator."
                    )
                )
                .setPositiveButton(AppLang.t(this, "Thử đăng nhập lại", "Try sign in again")) { _, _ ->
                    authChallengeWarningAccepted = false
                    lastOopsDialogUrl = ""
                    if (::webView.isInitialized) {
                        webView.loadUrl("https://accounts.google.com/ServiceLogin?service=youtube&uilel=3&continue=https%3A%2F%2Fm.youtube.com%2F")
                    }
                }
                .setNegativeButton(AppLang.t(this, "Về trang chủ", "Home")) { _, _ ->
                    lastOopsDialogUrl = ""
                    if (::webView.isInitialized) {
                        webView.loadUrl(YOUTUBE_MOBILE_URL)
                    }
                }
                .show()
        }
    }

    private fun isTrustedYouTubeOrigin(): Boolean {
        val uri = runCatching { Uri.parse(currentPageUrl) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase() ?: return false
        if (host == "accounts.youtube.com" || host == "consent.youtube.com") return false
        return host == "youtube.com" ||
            host.endsWith(".youtube.com") ||
            host == "youtube-nocookie.com" ||
            host.endsWith(".youtube-nocookie.com")
    }

    private fun isFastAllowCdnRequest(url: String): Boolean {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        val path = uri.path ?: ""
        if ((host == "m.youtube.com" || host == "www.youtube.com") &&
            (path.startsWith("/s/_/ytmweb/") ||
                path.startsWith("/s/player/") ||
                path.startsWith("/static/") ||
                path.startsWith("/youtubei/v1/browse") ||
                path.startsWith("/youtubei/v1/player") ||
                path.startsWith("/youtubei/v1/next") ||
                path.startsWith("/youtubei/v1/search") ||
                path.startsWith("/youtubei/v1/guide") ||
                path.startsWith("/youtubei/v1/reel/") ||
                path.startsWith("/youtubei/v1/get_transcript"))
        ) {
            return true
        }
        if (host == "i.ytimg.com" ||
            host == "yt3.ggpht.com" ||
            host == "yt3.googleusercontent.com" ||
            host == "fonts.gstatic.com" ||
            host == "fonts.googleapis.com"
        ) {
            return true
        }
        if (host.endsWith(".googlevideo.com") || host == "googlevideo.com") {
            if (path.contains("/videoplayback") &&
                !url.contains("&oad=", ignoreCase = true) &&
                !url.contains("&ctier=l", ignoreCase = true)
            ) {
                return true
            }
        }
        return false
    }

    private fun injectRustCosmeticCss(view: WebView?, url: String?) {
        val wv = view ?: return
        val u = url ?: return
        if (RustBridge.nativeIsGoogleAuthUrl(u) || !isYouTubeHostUrl(u)) return
        val uriKey = runCatching {
            val parsed = Uri.parse(u)
            "${parsed.host.orEmpty()}${parsed.path.orEmpty()}"
        }.getOrDefault(u)
        if (uriKey == lastCosmeticKey) return
        lastCosmeticKey = uriKey

        ioExecutor.execute {
            val css = RustBridge.nativeGetCosmeticCss(u)
            if (css.isEmpty()) return@execute
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val quoted = JSONObject.quote(css)
                wv.evaluateJavascript(
                    "window.__yrApplyRustCosmeticCss && window.__yrApplyRustCosmeticCss($quoted);",
                    null
                )
            }
        }
    }

    private fun inferResourceType(req: WebResourceRequest): String {
        if (req.isForMainFrame) return "document"
        val url = req.url?.toString()?.lowercase() ?: ""
        val accept = (req.requestHeaders["Accept"] ?: "").lowercase()
        return when {
            accept.contains("text/css") || url.endsWith(".css") -> "stylesheet"
            accept.contains("image/") || url.contains(".png") || url.contains(".jpg") || url.contains(".webp") -> "image"
            accept.contains("javascript") || url.endsWith(".js") -> "script"
            url.contains("videoplayback") -> "media"
            accept.contains("application/json") || url.contains("/youtubei/") || url.contains("/api/") -> "xmlhttprequest"
            else -> "other"
        }
    }

    private fun buildPipParams(vw: Int, vh: Int, rotDeg: Int): PictureInPictureParams {
        val swapped = (rotDeg % 180) != 0
        val w = (if (swapped) vh else vw).coerceAtLeast(1)
        val h = (if (swapped) vw else vh).coerceAtLeast(1)
        val ratio = (w.toDouble() / h.toDouble()).coerceIn(0.45, 2.35)
        val rational = Rational((ratio * 1000).toInt(), 1000)

        val pipAction = if (isVideoPlaying) ACTION_PIP_PAUSE else ACTION_PIP_PLAY
        val pipReqCode = if (isVideoPlaying) 102 else 101
        val toggleIntent = Intent(pipAction).setPackage(packageName)
        val togglePi = PendingIntent.getBroadcast(
            this,
            pipReqCode,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val icon = Icon.createWithResource(
            this,
            if (isVideoPlaying) R.drawable.ic_pause else R.drawable.ic_play
        )
        val title = if (isVideoPlaying) {
            AppLang.t(this, "Tạm dừng", "Pause")
        } else {
            AppLang.t(this, "Phát", "Play")
        }
        val action = RemoteAction(icon, title, title, togglePi)

        return PictureInPictureParams.Builder()
            .setAspectRatio(rational)
            .setActions(listOf(action))
            .build()
    }

    private fun isEffectivelyInPipMode(): Boolean {
        if (!isInPictureInPictureMode) return false
        if (SystemClock.elapsedRealtime() < pipEntryGraceUntilElapsedMs) return true
        if (!isActivityResumed) return true
        val (curW, curH, dispW, dispH) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val cur = windowManager.currentWindowMetrics.bounds
            val max = windowManager.maximumWindowMetrics.bounds
            intArrayOf(cur.width(), cur.height(), max.width(), max.height())
        } else {
            val cfg = resources.configuration
            val dm = resources.displayMetrics
            val curWpx = (cfg.screenWidthDp * dm.density).toInt()
            val curHpx = (cfg.screenHeightDp * dm.density).toInt()
            intArrayOf(curWpx, curHpx, dm.widthPixels, dm.heightPixels)
        }
        if (curW > 0 && curH > 0 && dispW > 0 && dispH > 0) {
            if (curW >= (dispW * 0.85f).toInt() && curH >= (dispH * 0.85f).toInt()) {
                return false
            }
        }
        return true
    }

    private fun schedulePipExitResync() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastPipResyncScheduledElapsedMs < 500L) return
        lastPipResyncScheduledElapsedMs = now
        webView.postDelayed({
            if (isFinishing || isDestroyed || isEffectivelyInPipMode()) return@postDelayed
            recordDiagnosticEvent("pip:resync-request", diagnosticLifecycleDetail())
            webView.evaluateJavascript(
                "window.__yrResyncPlayerAfterPipExit && window.__yrResyncPlayerAfterPipExit();"
            ) { result ->
                recordDiagnosticEvent("pip:resync-result", "result=${result?.take(120)},${diagnosticLifecycleDetail()}")
            }
        }, 180L)
    }

    private fun reconcilePipState(source: String) {
        val effectivePip = isEffectivelyInPipMode()
        if (lastAppliedWebPipMode && !effectivePip && isActivityResumed) {
            recordDiagnosticEvent(
                "pip:reconcile-exit",
                "source=$source,rawPip=$isInPictureInPictureMode,${diagnosticLifecycleDetail()}"
            )
            lastAppliedWebPipMode = false
            resyncPlayerAfterPipExit = false
            pushWebBackgroundState(false)
            syncKeepScreenOn()
            ViewCompat.requestApplyInsets(rootContainer)
            webView.evaluateJavascript("window.__yrSetPipMode && window.__yrSetPipMode(false);", null)
            thermalLogger.onStateUpdated("activity_change")
            schedulePipExitResync()
        } else if (!lastAppliedWebPipMode && effectivePip) {
            lastAppliedWebPipMode = true
        }
    }

    private fun enterNativePip(vw: Int = videoWidth, vh: Int = videoHeight, rotDeg: Int = videoRotationDeg) {
        recordDiagnosticEvent("pip:enter-request", "video=${vw}x$vh,rotation=$rotDeg,${diagnosticLifecycleDetail()}")
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            recordDiagnosticEvent("pip:unsupported", diagnosticLifecycleDetail())
            return
        }
        if (customView != null) {
            exitHtmlFullscreen()
        }
        pipEntryGraceUntilElapsedMs = SystemClock.elapsedRealtime() + 1500L
        lastAppliedWebPipMode = true
        webView.evaluateJavascript("window.__yrSetPipMode && window.__yrSetPipMode(true);") { result ->
            recordDiagnosticEvent("pip:web-mode-enter-result", "result=${result?.take(200)},${diagnosticLifecycleDetail()}")
        }
        runCatching {
            val entered = enterPictureInPictureMode(buildPipParams(vw, vh, rotDeg))
            recordDiagnosticEvent("pip:enter-result", "entered=$entered,${diagnosticLifecycleDetail()}")
        }.onFailure { error ->
            pipEntryGraceUntilElapsedMs = 0L
            lastAppliedWebPipMode = false
            recordDiagnosticEvent("pip:enter-error", "${error.javaClass.simpleName}:${error.message},${diagnosticLifecycleDetail()}")
            webView.evaluateJavascript("window.__yrSetPipMode && window.__yrSetPipMode(false);", null)
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        recordDiagnosticEvent("activity:user-leave-hint", "suppressAutoPip=$suppressAutoPipOnce,${diagnosticLifecycleDetail()}")
        if (suppressAutoPipOnce) {
            suppressAutoPipOnce = false
            return
        }
        if (isVideoPlaying && !isEffectivelyInPipMode()) {
            enterNativePip()
        }
    }

    override fun onPause() {
        recordDiagnosticEvent("activity:pause", diagnosticLifecycleDetail())
        isActivityResumed = false
        syncKeepScreenOn()
        pushWebBackgroundState(true)
        thermalLogger.onStateUpdated("activity_change")
        runCatching { CookieManager.getInstance().flush() }
        if (::webView.isInitialized) {
            webView.evaluateJavascript(
                "window.__yrSaveVideoStateNow && window.__yrSaveVideoStateNow();"
            ) {
                ioExecutor.execute { RustBridge.nativeFlushVideoState() }
            }
        } else {
            ioExecutor.execute { RustBridge.nativeFlushVideoState() }
        }
        super.onPause()
    }

    override fun onStop() {
        recordDiagnosticEvent("activity:stop", diagnosticLifecycleDetail())
        isActivityResumed = false
        if (!isInPictureInPictureMode) {
            recordResumeBarCandidateIfEligible()
            if (wasInPipMode) {
                pendingNavigateHomeAfterPipClose = true
                wasInPipMode = false
            }
        }
        syncKeepScreenOn()
        pushWebBackgroundState(true)
        thermalLogger.onStateUpdated("activity_change")
        runCatching { CookieManager.getInstance().flush() }
        ioExecutor.execute { RustBridge.nativeFlushVideoState() }
        super.onStop()
    }

    private fun isWatchOrShortsUrl(url: String?): Boolean {
        val path = runCatching { Uri.parse(url.orEmpty()).path.orEmpty() }.getOrDefault("")
        return path.startsWith("/watch") || path.startsWith("/shorts/")
    }

    private fun resolveVideoUrlForResume(vid: String, curWebUrl: String): String {
        if (curWebUrl.contains(vid) && isYouTubeHostUrl(curWebUrl) && isWatchOrShortsUrl(curWebUrl)) {
            return curWebUrl
        }
        return "https://m.youtube.com/watch?v=${Uri.encode(vid)}"
    }

    private fun recordResumeBarCandidateIfEligible() {
        val vid = currentVideoId.trim()
        if (vid.isEmpty()) return
        val dur = currentVideoDurMs
        val pos = currentVideoPosMs
        val completed = dur > 0L && (pos.toDouble() / dur.toDouble()) >= 0.99
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        if (completed) {
            val prevJson = prefs.getString(KEY_RESUME_BAR_JSON, "") ?: ""
            val prevId = runCatching {
                if (prevJson.isNotEmpty()) JSONObject(prevJson).optString("videoId", "") else ""
            }.getOrDefault("")
            if (prevId == vid || prefs.getString(KEY_RESUME_BAR_VIDEO_ID, "") == vid) {
                prefs.edit()
                    .remove(KEY_RESUME_BAR_JSON)
                    .remove(KEY_RESUME_BAR_VIDEO_ID)
                    .commit()
            }
        } else {
            val curWebUrl = if (::webView.isInitialized) webView.url.orEmpty() else ""
            val title = currentTitle.takeIf { it.isNotBlank() && it != "YoutubeRust" } ?: vid
            val thumb = currentThumbUrl.takeIf { it.startsWith("https://") }
                ?: "https://i.ytimg.com/vi/${Uri.encode(vid)}/hqdefault.jpg"
            val payload = JSONObject().apply {
                put("videoId", vid)
                put("title", title)
                put("author", currentAuthor)
                put("thumbUrl", thumb)
                put("url", resolveVideoUrlForResume(vid, curWebUrl))
                put("positionSec", pos / 1000.0)
                put("durationSec", dur / 1000.0)
            }.toString()
            prefs.edit()
                .putString(KEY_RESUME_BAR_VIDEO_ID, vid)
                .putString(KEY_RESUME_BAR_JSON, payload)
                .commit()
        }
    }

    private fun clearResumeBarCandidate() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .remove(KEY_RESUME_BAR_JSON)
            .remove(KEY_RESUME_BAR_VIDEO_ID)
            .commit()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        restoreSleepBrightnessIfNeeded()
    }

    override fun onResume() {
        recordDiagnosticEvent("activity:resume-start", diagnosticLifecycleDetail())
        super.onResume()
        isActivityResumed = true
        restoreSleepBrightnessIfNeeded()
        webView.onResume()
        webView.resumeTimers()
        val effectivePip = isEffectivelyInPipMode()
        if (!effectivePip) {
            pushWebBackgroundState(false)
        }
        val shouldResyncAfterPipExit = resyncPlayerAfterPipExit && !effectivePip
        if (shouldResyncAfterPipExit) resyncPlayerAfterPipExit = false
        syncKeepScreenOn()
        thermalLogger.onStateUpdated("activity_change")
        recordDiagnosticEvent("activity:resume-complete", diagnosticLifecycleDetail())
        reconcilePipState("resume")
        rootContainer.postDelayed({
            if (!isFinishing && !isDestroyed) {
                reconcilePipState("resume-settled")
            }
        }, 180L)
        if (shouldResyncAfterPipExit) {
            schedulePipExitResync()
        }
        if (pendingNavigateHomeAfterPipClose && !effectivePip) {
            pendingNavigateHomeAfterPipClose = false
            wasInPipMode = false
            if (::webView.isInitialized) {
                webView.loadUrl(YOUTUBE_MOBILE_URL)
            }
        } else if (wasInPipMode && !effectivePip) {
            wasInPipMode = false
            clearResumeBarCandidate()
        }
        AppUpdater.resumePendingInstallIfPermitted(this)
        if (!effectivePip) HqHost.webPageInFront()
        takeBackFromHqPlayer()
    }

    /** The page's video goes on where, and as, HQ Player left it. */
    private fun takeBackFromHqPlayer() {
        if (!::webView.isInitialized) return
        val back = HqHost.takeReturn()
        val state = back?.let {
            JSONObject()
                .put("videoId", YoutubeRustApp.youTubeId(it.url).orEmpty())
                .put("positionSec", it.positionMs / 1000.0)
                .put("playbackRate", it.speed.toDouble())
                .put("rotationDeg", it.rotate)
                .put("videoEffect", if (it.effect == "ENHANCE_MEDIUM") "enhance_med" else it.effect.lowercase())
                .put("alEnabled", it.ambilight)
                .put("autoCropBlackBars", it.cropBlackBars)
                .put("resume", it.resume)
        }
        webView.evaluateJavascript("window.__yrHqReturned && window.__yrHqReturned(${state ?: "null"});", null)
    }

    private fun webVideoFrom(json: String): WebVideo? = runCatching {
        val o = JSONObject(json)
        val url = o.getString("url")
        if (Uri.parse(url).scheme !in setOf("http", "https")) return null
        val effect = o.optString("videoEffect", "")
        val duration = (o.optDouble("durationSec", 0.0) * 1000).toLong()
        val onPage = YoutubeRustApp.youTubeId(url) != null
        // A saved link was saved at its start; the history knows how far it came
        val position = HqHost.app?.lastPositionMs(url)?.takeIf { !onPage }
            ?: (o.optDouble("positionSec", 0.0) * 1000).toLong().coerceAtLeast(0L)
        WebVideo(
            url = YoutubeRustApp.youTubeId(url)?.let(::hqUrl) ?: url,
            title = o.optString("title", ""),
            author = o.optString("author", ""),
            description = o.optString("description", ""),
            thumbnailUrl = o.optString("thumbUrl", "").takeIf { it.startsWith("https://") }.orEmpty(),
            positionMs = if (duration > 0L && position > duration - 3_000L) 0L else position,
            durationMs = duration,
            speed = o.optDouble("playbackRate", 1.0).toFloat().coerceIn(0.25f, 3f),
            rotate = o.optInt("rotationDeg", 0).takeIf { it in setOf(0, 90, 180, 270) } ?: 0,
            effect = if (effect == "enhance_med") "ENHANCE_MEDIUM" else effect.uppercase(),
            ambilight = if (o.has("alEnabled")) o.getBoolean("alEnabled") else null,
            cropBlackBars = if (o.has("autoCropBlackBars")) o.getBoolean("autoCropBlackBars") else null
        )
    }.getOrNull()

    /** One spelling, so that the lookup made ahead is found again. */
    private fun hqUrl(videoId: String) = "https://www.youtube.com/watch?v=$videoId"

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        recordDiagnosticEvent("activity:window-focus", "hasFocus=$hasFocus,${diagnosticLifecycleDetail()}")
        if (hasFocus) {
            reconcilePipState("window-focus")
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        reconcilePipState("config-changed")
        rootContainer.post {
            if (!isFinishing && !isDestroyed) {
                reconcilePipState("config-layout")
            }
        }
    }

    private fun performHardReload() {
        lastCosmeticKey = ""
        hideErrorOverlay()
        val currentUrl = webView.url
        val target = currentUrl?.takeIf { isYouTubeHostUrl(it) } ?: lastFailedMainFrameUrl ?: currentPageUrl
        recordDiagnosticEvent("webview:hard-reload", Uri.parse(target).path.orEmpty())
        Toast.makeText(this, AppLang.t(this, "Đang tải lại trang…", "Reloading page…"), Toast.LENGTH_SHORT).show()
        if (isYouTubeHostUrl(currentUrl)) {
            webView.reload()
        } else {
            webView.loadUrl(target)
        }
    }

    private fun buildErrorOverlay(): LinearLayout {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0F0F0F"))
            val padH = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 28f, resources.displayMetrics).toInt()
            setPadding(padH, padH, padH, padH)
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            isClickable = true
            isFocusable = true
        }
        val title = TextView(this).apply {
            text = AppLang.t(this@MainActivity, "Không thể tải YouTube", "Unable to load YouTube")
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            gravity = Gravity.CENTER
        }
        errorDetailText = TextView(this).apply {
            setTextColor(Color.parseColor("#AAAAAA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            val topMargin = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 8f, resources.displayMetrics).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, topMargin, 0, topMargin * 2) }
        }
        val retryBtn = Button(this).apply {
            text = AppLang.t(this@MainActivity, "Tải lại", "Retry")
            setTextColor(Color.WHITE)
            isAllCaps = false
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FF2D20"))
                cornerRadius = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 22f, resources.displayMetrics)
            }
            val ph = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 28f, resources.displayMetrics).toInt()
            val pv = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 10f, resources.displayMetrics).toInt()
            setPadding(ph, pv, ph, pv)
            setOnClickListener { retryFailedNavigation() }
        }
        container.addView(title)
        container.addView(errorDetailText)
        container.addView(retryBtn)
        return container
    }

    private fun isHomeUrl(url: String?): Boolean {
        if (!isYouTubeHostUrl(url)) return false
        val path = runCatching { Uri.parse(url.orEmpty()).path.orEmpty() }.getOrDefault("")
        return path.isEmpty() || path == "/"
    }

    private fun dismissStartupSkeleton() {
        if (initialSkeletonDismissed) return
        initialSkeletonDismissed = true
        if (::startupSkeleton.isInitialized) {
            startupSkeleton.dismiss()
        }
    }

    private fun scheduleHeaderCaptureIfEligible() {
        if (headerCapturedThisSession) return
        mainHandler.postDelayed({
            if (headerCapturedThisSession || isFinishing || isDestroyed) return@postDelayed
            if (!::webView.isInitialized || !::startupSkeleton.isInitialized) return@postDelayed
            if (customView != null || isEffectivelyInPipMode() || isWebOverlayOpen) return@postDelayed
            if (startupSkeleton.isShowing() || webView.scrollY > 2) return@postDelayed
            val u = webView.url ?: currentPageUrl
            if (!isHomeUrl(u)) return@postDelayed
            headerCapturedThisSession = true
            startupSkeleton.captureHeaderFromWebView(this, webView, ioExecutor)
        }, 1400L)
    }

    private fun showErrorOverlay(detail: String) {
        dismissStartupSkeleton()
        if (!::errorOverlay.isInitialized) return
        val hint = detail.ifBlank { AppLang.t(this, "Kết nối mạng bị gián đoạn", "Network connection interrupted") }
        errorDetailText.text = AppLang.t(
            this,
            "Lỗi kết nối ($hint). Kiểm tra mạng rồi bấm Tải lại.",
            "Connection error ($hint). Check your network and tap Retry."
        )
        errorOverlay.visibility = View.VISIBLE
    }

    private fun hideErrorOverlay() {
        if (::errorOverlay.isInitialized && errorOverlay.visibility != View.GONE) {
            errorOverlay.visibility = View.GONE
        }
    }

    private fun retryFailedNavigation() {
        val target = lastFailedMainFrameUrl?.takeIf { isYouTubeHostUrl(it) }
            ?: currentPageUrl.takeIf { isYouTubeHostUrl(it) }
            ?: YOUTUBE_MOBILE_URL
        lastCosmeticKey = ""
        mainFrameErrorOnCurrentLoad = false
        hideErrorOverlay()
        if (::webView.isInitialized) {
            webView.loadUrl(target)
        }
    }

    private fun registerNetworkRecoveryCallback() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return
                if (lastFailedMainFrameUrl == null) return
                val now = SystemClock.elapsedRealtime()
                if (now - lastAutoReconnectElapsedMs < 3000L) return
                lastAutoReconnectElapsedMs = now
                mainHandler.post {
                    if (!isFinishing && !isDestroyed && isActivityResumed && lastFailedMainFrameUrl != null) {
                        retryFailedNavigation()
                    }
                }
            }
        }
        networkCallback = cb
        runCatching { cm.registerDefaultNetworkCallback(cb) }
    }

    private fun syncKeepScreenOn() {
        val shouldKeepOn = isVideoPlaying && isActivityResumed && !isEffectivelyInPipMode()
        if (shouldKeepOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun restoreSleepBrightnessIfNeeded() {
        if (!sleepScreenDimmed) return
        sleepScreenDimmed = false
        window.attributes = window.attributes.apply {
            screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
    }

    private fun sleepAdminComponent(): ComponentName =
        ComponentName(this, SleepAdminReceiver::class.java)

    private fun isSleepAdminActive(): Boolean {
        val dpm = getSystemService(DevicePolicyManager::class.java) ?: return false
        return dpm.isAdminActive(sleepAdminComponent())
    }

    private fun requestSleepAdmin() {
        suppressAutoPipOnce = true
        runCatching {
            startActivity(
                Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                    .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, sleepAdminComponent())
                    .putExtra(
                        DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                        AppLang.t(
                            this,
                            "Cho phép YoutubeRust tự động tắt màn hình khi hẹn giờ ngủ hoặc tạm dừng quá 1 phút.",
                            "Allow YoutubeRust to turn off the screen automatically for Sleep Timer or after 1 minute paused."
                        )
                    )
            )
        }
    }

    private fun lockScreenNow() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val dpm = getSystemService(DevicePolicyManager::class.java)
        if (dpm != null && dpm.isAdminActive(sleepAdminComponent())) {
            dpm.lockNow()
            return
        }
        sleepScreenDimmed = true
        window.attributes = window.attributes.apply { screenBrightness = 0.01f }
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        if (!prefs.getBoolean("sleep_admin_asked", false)) {
            prefs.edit().putBoolean("sleep_admin_asked", true).apply()
            requestSleepAdmin()
        }
    }

    private fun executeSleepTimerExpiry() {
        sleepTimerEndElapsedMs = 0L
        sleepOnVideoEnd = false
        webView.evaluateJavascript(
            "window.__yrOnSleepTimerExpired && window.__yrOnSleepTimerExpired();",
            null
        )
        setWebVideoPlaying(false)
        stopService(Intent(this, PlaybackService::class.java))
        playbackServiceStarted = false
        isVideoPlaying = false
        lockScreenNow()
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        recordDiagnosticEvent(
            "activity:pip-mode-changed",
            "callbackPip=$isInPictureInPictureMode,configOrientation=${newConfig.orientation}," +
                "configSize=${newConfig.screenWidthDp}x${newConfig.screenHeightDp},${diagnosticLifecycleDetail()}"
        )
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (!isInPictureInPictureMode) {
            pipEntryGraceUntilElapsedMs = 0L
            if (isActivityResumed) {
                pendingNavigateHomeAfterPipClose = false
                wasInPipMode = false
                clearResumeBarCandidate()
            } else if (lifecycle.currentState == androidx.lifecycle.Lifecycle.State.CREATED) {
                recordResumeBarCandidateIfEligible()
                pendingNavigateHomeAfterPipClose = true
                wasInPipMode = false
            }
        } else {
            wasInPipMode = true
            pendingNavigateHomeAfterPipClose = false
        }
        lastAppliedWebPipMode = isInPictureInPictureMode
        resyncPlayerAfterPipExit = !isInPictureInPictureMode
        pushWebBackgroundState(isInPictureInPictureMode)
        syncKeepScreenOn()
        thermalLogger.onStateUpdated("activity_change")
        ViewCompat.requestApplyInsets(rootContainer)
        webView.evaluateJavascript(
            "window.__yrSetPipMode && window.__yrSetPipMode($isInPictureInPictureMode);",
        ) { result ->
            recordDiagnosticEvent(
                "pip:web-mode-callback",
                "callbackPip=$isInPictureInPictureMode,result=${result?.take(200)},${diagnosticLifecycleDetail()}"
            )
        }
        recordDiagnosticEvent("activity:pip-mode-applied", "callbackPip=$isInPictureInPictureMode,${diagnosticLifecycleDetail()}")
    }

    private fun applyCachedSettingsFromJson(obj: JSONObject) {
        if (obj.has("adblockEnabled")) {
            RustBridge.nativeSetAdblockEnabled(obj.getBoolean("adblockEnabled"))
        }
        if (obj.has("videoEffect")) {
            cachedVideoEffect = obj.optString("videoEffect", "off").ifBlank { "off" }
        }
        if (obj.has("alEnabled")) {
            cachedAlEnabled = obj.optBoolean("alEnabled", true)
        }
        if (obj.has("alSaveMode")) {
            cachedAlSaveMode = obj.optBoolean("alSaveMode", true)
        }
    }

    private fun buildThermalSnapshot(): ThermalTelemetryLogger.ActivitySnapshot {
        val pip = isEffectivelyInPipMode()
        val fg = isActivityResumed && !pip
        val act = when {
            customView != null -> "fullscreen"
            pip -> "pip"
            !isActivityResumed && isVideoPlaying -> "bg_audio"
            !isActivityResumed -> "paused"
            else -> {
                val path = runCatching { Uri.parse(currentPageUrl).path.orEmpty() }.getOrDefault("")
                when {
                    path.startsWith("/watch") -> "fg_watch"
                    path.startsWith("/shorts") -> "fg_shorts"
                    else -> "fg_browse"
                }
            }
        }
        return ThermalTelemetryLogger.ActivitySnapshot(
            activity = act,
            isPlaying = isVideoPlaying,
            isForeground = fg,
            isPip = pip,
            videoEffect = cachedVideoEffect,
            ambilightEnabled = cachedAlEnabled,
            ambilightSaveMode = cachedAlSaveMode
        )
    }

    private fun syncNativeAdblockFlagFromPrefs() {
        val raw = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(KEY_APP_SETTINGS, null) ?: return
        runCatching {
            applyCachedSettingsFromJson(JSONObject(raw))
        }
    }

    private fun readAsset(assetPath: String): String {
        return assets.open(assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(sleepTimerRunnable)
        authChallengeCountDownTimer?.cancel()
        authChallengeCountDownTimer = null
        authChallengeWarningDialog?.dismiss()
        authChallengeWarningDialog = null
        networkCallback?.let { cb ->
            runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
        }
        networkCallback = null
        runCatching { unregisterReceiver(pipReceiver) }
        runCatching { unregisterReceiver(screenReceiver) }
        PlaybackService.onSetPlayingCallback = null
        PlaybackService.onSeekToCallback = null
        PlaybackService.onStoppedCallback = null
        if (::thermalLogger.isInitialized) {
            thermalLogger.stop()
        }
        if (::startupSkeleton.isInitialized) {
            startupSkeleton.destroyOverlay()
        }
        ioExecutor.shutdown()
        webView.destroy()
        super.onDestroy()
    }

    inner class AndroidJsBridge {
        @JavascriptInterface
        fun getBlockedCount(): Long = if (!isTrustedYouTubeOrigin()) 0L else RustBridge.nativeGetBlockedCount()

        @JavascriptInterface
        fun setAdblockEnabled(enabled: Boolean) {
            if (!isTrustedYouTubeOrigin()) return
            RustBridge.nativeSetAdblockEnabled(enabled)
            lastCosmeticKey = ""
            runOnUiThread { injectRustCosmeticCss(webView, currentPageUrl) }
        }

        @JavascriptInterface
        fun getAdblockStatusJson(): String = if (!isTrustedYouTubeOrigin()) "{}" else RustBridge.nativeGetStatusJson()

        @JavascriptInterface
        fun setFilterListEnabled(listId: String, enabled: Boolean): String {
            if (!isTrustedYouTubeOrigin()) return "error:untrusted_origin"
            val res = RustBridge.nativeSetListEnabled(listId, enabled)
            lastCosmeticKey = ""
            runOnUiThread { injectRustCosmeticCss(webView, currentPageUrl) }
            return res
        }

        @JavascriptInterface
        fun addCustomFilterList(url: String, label: String): String {
            if (!isTrustedYouTubeOrigin()) return "error:untrusted_origin"
            val res = RustBridge.nativeAddCustomFilterList(url, label)
            lastCosmeticKey = ""
            runOnUiThread { injectRustCosmeticCss(webView, currentPageUrl) }
            return res
        }

        @JavascriptInterface
        fun removeCustomFilterList(listId: String): String {
            if (!isTrustedYouTubeOrigin()) return "error:untrusted_origin"
            val res = RustBridge.nativeRemoveCustomFilterList(listId)
            lastCosmeticKey = ""
            runOnUiThread { injectRustCosmeticCss(webView, currentPageUrl) }
            return res
        }

        @JavascriptInterface
        fun updateFiltersNowAsync() {
            if (!isTrustedYouTubeOrigin()) return
            ioExecutor.execute {
                val resultJson = RustBridge.nativeUpdateFiltersNow()
                lastCosmeticKey = ""
                val quoted = JSONObject.quote(resultJson)
                runOnUiThread {
                    injectRustCosmeticCss(webView, currentPageUrl)
                    webView.evaluateJavascript(
                        "window.__yrOnFiltersUpdated && window.__yrOnFiltersUpdated($quoted);",
                        null
                    )
                }
            }
        }

        @JavascriptInterface
        fun getSystemLanguage(): String = AppLang.systemLang()

        @JavascriptInterface
        fun getStatusBarTopDp(): Int {
            val px = lastStatusBarTopPx
            if (px <= 0) return 0
            return kotlin.math.round(px / resources.displayMetrics.density).toInt().coerceAtLeast(0)
        }

        @JavascriptInterface
        fun getAppSettingsJson(): String {
            if (!isTrustedYouTubeOrigin()) return "{}"
            return getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getString(KEY_APP_SETTINGS, "{}") ?: "{}"
        }

        @JavascriptInterface
        fun saveAppSettingsJson(json: String) {
            if (!isTrustedYouTubeOrigin()) return
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putString(KEY_APP_SETTINGS, json)
                .apply()
            (application as YoutubeRustApp).syncLanguage()
            runCatching {
                applyCachedSettingsFromJson(JSONObject(json))
            }
            thermalLogger.onStateUpdated("settings_change")
        }

        @JavascriptInterface
        fun saveVideoState(videoId: String, stateJson: String): String {
            if (!isTrustedYouTubeOrigin()) return "error:untrusted_origin"
            ioExecutor.execute {
                RustBridge.nativeSaveVideoState(videoId, stateJson)
            }
            return "ok"
        }

        @JavascriptInterface
        fun loadVideoState(videoId: String): String =
            if (!isTrustedYouTubeOrigin()) "" else RustBridge.nativeLoadVideoState(videoId)

        @JavascriptInterface
        fun listVideoHistory(): String =
            if (!isTrustedYouTubeOrigin()) "[]" else RustBridge.nativeListVideoHistory()

        @JavascriptInterface
        fun removeVideoHistory(videoId: String): String =
            if (!isTrustedYouTubeOrigin()) "error:untrusted_origin" else RustBridge.nativeRemoveVideoHistory(videoId)

        @JavascriptInterface
        fun clearVideoHistory(): String =
            if (!isTrustedYouTubeOrigin()) "error:untrusted_origin" else RustBridge.nativeClearVideoHistory()

        @JavascriptInterface
        fun listSavedVideos(): String =
            if (!isTrustedYouTubeOrigin()) "[]" else RustBridge.nativeListSavedVideos()

        @JavascriptInterface
        fun saveVideoBookmark(videoId: String, payload: String): String =
            if (!isTrustedYouTubeOrigin()) "error:untrusted_origin" else RustBridge.nativeSaveVideoBookmark(videoId, payload)

        @JavascriptInterface
        fun removeVideoBookmark(videoId: String): String =
            if (!isTrustedYouTubeOrigin()) "error:untrusted_origin" else {
                savedLists.put(videoId, "")
                RustBridge.nativeRemoveVideoBookmark(videoId)
            }

        private val savedLists get() = (application as YoutubeRustApp).savedLists

        /** {"names": [...], "of": {videoId: name}} */
        @JavascriptInterface
        fun savedLists(): String = if (!isTrustedYouTubeOrigin()) "{}" else savedLists.toJson()

        @JavascriptInterface
        fun createSavedList(name: String) {
            if (isTrustedYouTubeOrigin()) savedLists.create(name)
        }

        @JavascriptInterface
        fun putInSavedList(videoId: String, name: String) {
            if (isTrustedYouTubeOrigin()) savedLists.put(videoId, name)
        }

        @JavascriptInterface
        fun renameSavedList(from: String, to: String): String =
            if (!isTrustedYouTubeOrigin()) from else savedLists.rename(from, to)

        @JavascriptInterface
        fun deleteSavedList(name: String) {
            if (isTrustedYouTubeOrigin()) savedLists.delete(name)
        }

        @JavascriptInterface
        fun isVideoSaved(videoId: String): Boolean =
            if (!isTrustedYouTubeOrigin()) false else RustBridge.nativeIsVideoSaved(videoId)

        @JavascriptInterface
        fun getAppVersionName(): String =
            if (!isTrustedYouTubeOrigin()) "" else AppUpdater.installedVersionName(this@MainActivity)

        /** {"version","channel","busy","message"}; an empty version means it is still being read. */
        @JavascriptInterface
        fun ytDlpStatus(): String {
            if (!isTrustedYouTubeOrigin()) return "{}"
            val status = YtDlpUpdates.status
            if (status == null) runOnUiThread { YtDlpUpdates.refresh(this@MainActivity) }
            return JSONObject()
                .put("version", status?.version.orEmpty())
                .put("channel", status?.channel?.name.orEmpty())
                .put("busy", status?.busy ?: false)
                .put("message", status?.message.orEmpty())
                .toString()
        }

        @JavascriptInterface
        fun updateYtDlp(channel: String) {
            if (!isTrustedYouTubeOrigin()) return
            val chosen = YtDlpChannel.entries.firstOrNull { it.name == channel } ?: return
            runOnUiThread { YtDlpUpdates.update(this@MainActivity, chosen) }
        }

        @JavascriptInterface
        fun checkForUpdatesNow() {
            if (!isTrustedYouTubeOrigin()) return
            runOnUiThread { AppUpdater.checkManual(this@MainActivity, ioExecutor) }
        }

        @JavascriptInterface
        fun consumePendingStartupPage(): String {
            if (!isTrustedYouTubeOrigin()) return ""
            val page = pendingStartupPage
            pendingStartupPage = ""
            return page
        }

        @JavascriptInterface
        fun notifyInitialContentReady() {
            if (!isTrustedYouTubeOrigin()) return
            runOnUiThread {
                dismissStartupSkeleton()
                val u = if (::webView.isInitialized) (webView.url ?: currentPageUrl) else currentPageUrl
                if (isHomeUrl(u)) {
                    scheduleHeaderCaptureIfEligible()
                }
            }
        }

        @JavascriptInterface
        fun getPendingResumeVideoId(): String {
            if (!isTrustedYouTubeOrigin()) return ""
            return getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getString(KEY_RESUME_BAR_VIDEO_ID, "") ?: ""
        }

        @JavascriptInterface
        fun getPendingResumeVideoJson(): String {
            if (!isTrustedYouTubeOrigin()) return ""
            return getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getString(KEY_RESUME_BAR_JSON, "") ?: ""
        }

        @JavascriptInterface
        fun clearPendingResumeVideo() {
            if (!isTrustedYouTubeOrigin()) return
            clearResumeBarCandidate()
        }

        @JavascriptInterface
        fun saveDiagnosticReport(reportJson: String): String =
            if (!isTrustedYouTubeOrigin()) "error:untrusted_origin" else RustBridge.nativeSaveDiagnosticReport(reportJson)

        @JavascriptInterface
        fun reloadPage() {
            if (!isTrustedYouTubeOrigin()) return
            runOnUiThread {
                saveVideoStateThen { performHardReload() }
            }
        }

        @JavascriptInterface
        fun getNativeDiagnosticEvents(): String =
            if (!isTrustedYouTubeOrigin()) "[]" else diagnosticEventsJson()

        @JavascriptInterface
        fun enterPip(vw: Int, vh: Int, rotDeg: Int) {
            if (!isTrustedYouTubeOrigin()) return
            runOnUiThread {
                enterNativePip(vw, vh, rotDeg)
            }
        }

        @JavascriptInterface
        fun setLandscapeFullscreen(landscape: Boolean) {
            if (!isTrustedYouTubeOrigin()) return
            runOnUiThread {
                if (customView == null) return@runOnUiThread
                isLandscapeFullscreen = landscape
                requestedOrientation = if (landscape) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
                webView.evaluateJavascript(
                    "window.__yrOnFullscreenChanged && window.__yrOnFullscreenChanged(true, $landscape);",
                    null
                )
            }
        }

        @JavascriptInterface
        fun isSleepAdminActive(): Boolean =
            if (!isTrustedYouTubeOrigin()) false else this@MainActivity.isSleepAdminActive()

        @JavascriptInterface
        fun requestSleepAdmin() {
            if (!isTrustedYouTubeOrigin()) return
            runOnUiThread { this@MainActivity.requestSleepAdmin() }
        }

        @JavascriptInterface
        fun isDefaultLinkHandlerEnabled(): Boolean {
            if (!isTrustedYouTubeOrigin()) return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val dvm = getSystemService(DomainVerificationManager::class.java) ?: return false
                val state = runCatching { dvm.getDomainVerificationUserState(packageName) }.getOrNull()
                return state?.isLinkHandlingAllowed == true
            }
            return false
        }

        @JavascriptInterface
        fun openDefaultLinksSettings() {
            if (!isTrustedYouTubeOrigin()) return
            runOnUiThread {
                suppressAutoPipOnce = true
                val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Intent(
                        Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS,
                        Uri.parse("package:$packageName")
                    )
                } else {
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName")
                    )
                }
                runCatching { startActivity(intent) }.onFailure {
                    runCatching {
                        startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:$packageName")
                            )
                        )
                    }
                }
            }
        }

        @JavascriptInterface
        fun setFullscreenGesturesEnabled(enabled: Boolean) {
            if (!isTrustedYouTubeOrigin()) return
            runOnUiThread {
                fullscreenContainer.gesturesEnabled = enabled
            }
        }

        @JavascriptInterface
        fun onPlaybackRateReported(rate: Float) {
            if (!isTrustedYouTubeOrigin()) return
            if (rate in 0.25f..3.0f) {
                currentPlaybackRate = rate
            }
        }

        @JavascriptInterface
        fun onFullscreenVideoTopPx(topPx: Int) {
            if (!isTrustedYouTubeOrigin()) return
            fullscreenVideoTopPx = topPx
        }

        @JavascriptInterface
        fun isDeviceCharging(): Boolean {
            if (!isTrustedYouTubeOrigin()) return false
            val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
            val status = intent.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
            val plugged = intent.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0)
            return status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                status == android.os.BatteryManager.BATTERY_STATUS_FULL ||
                plugged != 0
        }

        @JavascriptInterface
        fun triggerPauseToBackgroundPlay() {
            if (!isTrustedYouTubeOrigin()) return
            runOnUiThread {
                val pm = getSystemService(PowerManager::class.java)
                if (!isActivityResumed || pm?.isInteractive != true) {
                    return@runOnUiThread
                }
                pushWebBackgroundState(true)
                setWebVideoPlaying(true)
                lockScreenNow()
            }
        }

        @JavascriptInterface
        fun getNetworkType(): String {
            if (!isTrustedYouTubeOrigin()) return "unknown"
            val cm = getSystemService(ConnectivityManager::class.java) ?: return "unknown"
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "none"
            return when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
                else -> "other"
            }
        }

        @JavascriptInterface
        fun setWebOverlayOpen(open: Boolean) {
            if (!isTrustedYouTubeOrigin()) return
            if (isWebOverlayOpen != open) {
                isWebOverlayOpen = open
                recordDiagnosticEvent(if (open) "web-overlay:open" else "web-overlay:closed", "")
            }
        }

        /** "ready", "loading", or "failed" when only another try can help. */
        @JavascriptInterface
        fun hqPlayerState(videoId: String): String {
            if (!isTrustedYouTubeOrigin()) return "loading"
            val url = hqUrl(videoId)
            return when (LinkLookups.stateOf(url)) {
                LinkLookups.State.READY -> "ready"
                LinkLookups.State.FAILED -> "failed"
                LinkLookups.State.LOADING -> "loading"
                LinkLookups.State.NONE -> {
                    // Never asked, or the links it got have expired
                    runOnUiThread { LinkLookups.prefetch(this@MainActivity, url) }
                    "loading"
                }
            }
        }

        @JavascriptInterface
        fun retryHqPlayer(videoId: String) {
            if (!isTrustedYouTubeOrigin()) return
            runOnUiThread { LinkLookups.retry(this@MainActivity, hqUrl(videoId)) }
        }

        @JavascriptInterface
        fun openHqPlayer(videoJson: String) {
            if (!isTrustedYouTubeOrigin()) return
            val video = webVideoFrom(videoJson) ?: return
            runOnUiThread {
                suppressAutoPipOnce = true
                HqHost.play(this@MainActivity, video)
                // Leaving HQ Player shows the watch page, not the web's own fullscreen
                exitHtmlFullscreen()
            }
        }

        /** Empty when no video is open on the page. */
        @JavascriptInterface
        fun openDownloads(videoJson: String) {
            if (!isTrustedYouTubeOrigin()) return
            val video = webVideoFrom(videoJson)
            runOnUiThread {
                suppressAutoPipOnce = true
                HqHost.openDownloads(this@MainActivity, video)
            }
        }

        /** "history" or "saved". */
        @JavascriptInterface
        fun openLibrary(page: String) {
            if (!isTrustedYouTubeOrigin()) return
            runOnUiThread {
                suppressAutoPipOnce = true
                HqHost.openLibrary(this@MainActivity, page)
            }
        }

        @JavascriptInterface
        fun openSiteAccounts() {
            if (!isTrustedYouTubeOrigin()) return
            runOnUiThread {
                suppressAutoPipOnce = true
                HqHost.openSettings(this@MainActivity)
            }
        }

        @JavascriptInterface
        fun shareText(title: String, url: String) {
            if (!isTrustedYouTubeOrigin()) return
            val cleanUrl = url.trim()
            if (cleanUrl.isBlank()) return
            val cleanTitle = title.trim()
            val text = if (cleanTitle.isNotBlank()) "$cleanTitle\n$cleanUrl" else cleanUrl
            runOnUiThread {
                suppressAutoPipOnce = true
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    if (cleanTitle.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, cleanTitle)
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                runCatching {
                    startActivity(
                        Intent.createChooser(
                            sendIntent,
                            AppLang.t(this@MainActivity, "Chia sẻ qua", "Share via")
                        )
                    )
                }
            }
        }

        @JavascriptInterface
        fun saveYouTubeApiContext(json: String) {
            if (!isTrustedYouTubeOrigin()) return
            YouTubeNotificationPoller.saveApiContext(this@MainActivity, json)
        }

        @JavascriptInterface
        fun setYouTubeNotiEnabled(enabled: Boolean) {
            if (!isTrustedYouTubeOrigin()) return
            YouTubeNotificationPoller.setEnabled(this@MainActivity, enabled)
            YouTubeNotificationJobService.syncSchedule(this@MainActivity, enabled)
        }

        @JavascriptInterface
        fun checkYouTubeNotificationsNowAsync(forceLatest: Boolean) {
            if (!isTrustedYouTubeOrigin()) return
            ioExecutor.execute {
                val res = runCatching {
                    YouTubeNotificationPoller.checkNow(this@MainActivity, forceLatest)
                }.getOrElse { "error:${it.message}" }
                val escaped = JSONObject.quote(res)
                runOnUiThread {
                    webView.evaluateJavascript(
                        "window.__yrOnYtNotiCheckResult && window.__yrOnYtNotiCheckResult($escaped);",
                        null
                    )
                }
            }
        }

        @JavascriptInterface
        fun setSleepTimerMinutes(minutes: Int) {
            if (!isTrustedYouTubeOrigin()) return
            runOnUiThread {
                mainHandler.removeCallbacks(sleepTimerRunnable)
                when {
                    minutes > 0 -> {
                        sleepOnVideoEnd = false
                        val delayMs = minutes * 60_000L
                        sleepTimerEndElapsedMs = SystemClock.elapsedRealtime() + delayMs
                        mainHandler.postDelayed(sleepTimerRunnable, delayMs)
                    }
                    minutes == -1 -> {
                        sleepOnVideoEnd = true
                        sleepTimerEndElapsedMs = 0L
                    }
                    else -> {
                        sleepOnVideoEnd = false
                        sleepTimerEndElapsedMs = 0L
                    }
                }
            }
        }

        @JavascriptInterface
        fun getSleepTimerStateJson(): String {
            if (!isTrustedYouTubeOrigin()) return "{}"
            val mode = when {
                sleepOnVideoEnd -> "end_of_video"
                sleepTimerEndElapsedMs > 0L -> "minutes"
                else -> "off"
            }
            val remSec = if (sleepTimerEndElapsedMs > 0L) {
                ((sleepTimerEndElapsedMs - SystemClock.elapsedRealtime()) / 1000L).coerceAtLeast(0L)
            } else {
                0L
            }
            return JSONObject().apply {
                put("mode", mode)
                put("remainingSec", remSec)
            }.toString()
        }

        @JavascriptInterface
        fun triggerSleepTimerStopAndLock() {
            if (!isTrustedYouTubeOrigin()) return
            runOnUiThread {
                mainHandler.removeCallbacks(sleepTimerRunnable)
                executeSleepTimerExpiry()
            }
        }

        @JavascriptInterface
        fun onPlaybackStateChanged(
            playing: Boolean,
            title: String,
            author: String,
            vw: Int,
            vh: Int,
            rotDeg: Int,
            posMs: Long,
            durMs: Long,
            videoId: String = "",
            thumbUrl: String = ""
        ) {
            if (!isTrustedYouTubeOrigin()) return
            val playToggled = (playing != isVideoPlaying)
            val metaOrStateChanged =
                playToggled || (title != currentTitle) || (author != currentAuthor) || (videoId != currentVideoId)
            val dimsChanged = (vw > 0 && vw != videoWidth) || (vh > 0 && vh != videoHeight)
            val pipChanged = metaOrStateChanged || dimsChanged || (rotDeg != lastPipRotDeg)
            if (playToggled) com.example.core.StreamLog.add("web video playing=$playing at ${posMs.toLong() / 1000}s")
            isVideoPlaying = playing
            currentTitle = title
            currentAuthor = author
            currentVideoId = videoId
            currentThumbUrl = thumbUrl
            if (videoId.isBlank()) {
                currentVideoPosMs = 0L
                currentVideoDurMs = 0L
            } else {
                currentVideoPosMs = posMs.coerceAtLeast(0L)
                currentVideoDurMs = durMs.coerceAtLeast(0L)
            }
            if (metaOrStateChanged) runOnUiThread {
                if (videoId.isBlank()) LinkLookups.forgetWanted()
                else if (playing) LinkLookups.prefetch(this@MainActivity, hqUrl(videoId))
            }
            if (videoId.isNotBlank() && durMs > 0L && (posMs.toDouble() / durMs.toDouble()) >= 0.99) {
                val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                val prevJson = prefs.getString(KEY_RESUME_BAR_JSON, "") ?: ""
                val prevId = runCatching {
                    if (prevJson.isNotEmpty()) JSONObject(prevJson).optString("videoId", "") else ""
                }.getOrDefault("")
                if (prevId == videoId || prefs.getString(KEY_RESUME_BAR_VIDEO_ID, "") == videoId) {
                    prefs.edit()
                        .remove(KEY_RESUME_BAR_JSON)
                        .remove(KEY_RESUME_BAR_VIDEO_ID)
                        .commit()
                }
            }
            if (vw > 0) videoWidth = vw
            if (vh > 0) videoHeight = vh
            videoRotationDeg = rotDeg
            lastPipRotDeg = rotDeg
            if (playToggled) {
                thermalLogger.onStateUpdated("activity_change")
            }
            runOnUiThread { syncKeepScreenOn() }

            val now = android.os.SystemClock.elapsedRealtime()
            val shouldSyncService =
                (playing && !playbackServiceStarted) ||
                    (playbackServiceStarted && metaOrStateChanged) ||
                    (playbackServiceStarted && playing && (now - lastServiceSyncElapsedMs >= 10_000L))

            if (shouldSyncService) {
                playbackServiceStarted = true
                lastServiceSyncElapsedMs = now
                runOnUiThread {
                    PlaybackService.updateState(
                        this@MainActivity,
                        playing,
                        title,
                        author,
                        posMs,
                        durMs,
                        videoId,
                        thumbUrl
                    )
                }
            }

            if (pipChanged && isEffectivelyInPipMode()) {
                runOnUiThread {
                    runCatching {
                        setPictureInPictureParams(buildPipParams(videoWidth, videoHeight, videoRotationDeg))
                    }
                }
            }
        }
    }
}
