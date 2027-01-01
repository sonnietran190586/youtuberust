package com.example

import com.example.ui.i18n.LocalPageStrings
import com.example.ui.i18n.pageStringsFor
import android.Manifest
import android.app.Activity
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Rational
import android.view.WindowManager
import kotlin.math.roundToInt
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.ChargingStateMonitor
import com.example.core.AppDestination
import com.example.core.BlackBarState
import com.example.core.FerroDownloadService
import com.example.core.FerroMediaNotificationManager
import com.example.core.FerroViewModel
import com.example.core.SiteAccounts
import com.example.core.PipAspectPolicy
import com.example.core.SoftScreenSleepPolicy
import com.example.ui.components.QuickAddDownloadSheet
import com.example.ui.screens.RustPlayerScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.i18n.LocalFerroStrings
import com.example.ui.i18n.ferroStringsFor
import com.example.ui.theme.FerroDLTheme
import com.example.ui.theme.LocalSavesPower
import com.example.core.HqHost
import com.example.core.PlayerReturn
import com.example.core.QuickAddSheetState
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.LibraryBar
import com.example.ui.screens.LibraryBarHeight
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.LibraryUiState
import com.example.ui.screens.isLibraryPage
import com.example.ui.theme.pageBackdrop
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** The player, the library (history, saved, downloads) and their settings, over the web page in the same task. */
class HqActivity : ComponentActivity() {
    private val viewModel: FerroViewModel by viewModels()
    private var hasLeft = false
    /** Then closing leads back to the app the link was shared from. */
    private var openedFromShare = false
    private val isResumedState = mutableStateOf(true)
    private val isInPipModeState = mutableStateOf(false)
    private val lastUserInteractionElapsedMsState = mutableLongStateOf(SystemClock.elapsedRealtime())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        HqHost.screen = this
        com.example.core.ProblemLog.init(this)
        ContextCompat.registerReceiver(
            this, soundOnlyReceiver, IntentFilter(FerroMediaNotificationManager.ACTION_SOUND_ONLY), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        // Android replays the intent that first opened the app; a shared link must not reopen the sheet
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            handleIncomingIntent(intent)
        } else if (viewModel.uiState.value.destination == AppDestination.HOME) {
            // Reopened from the recent apps after Android ended it: there is nothing left to show here
            leaveToWeb()
            return
        }
        com.example.core.FerroDownloadWorker.enqueueRecovery(this)

        val composeView = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(this@HqActivity))
            setContent {
                FerroSurroundings(viewModel) {
                    FerroDLApp(
                        viewModel = viewModel,
                        activity = this@HqActivity,
                        isResumed = isResumedState.value,
                        isInPipMode = isInPipModeState.value,
                        lastUserInteractionElapsedMs = lastUserInteractionElapsedMsState.longValue,
                        onUserInteraction = { markUserInteraction() },
                        onOpenSource = ::openSource,
                        onOpenWebSheet = ::openWebSheet,
                        onLeave = { leaveToWeb() }
                    )
                }
            }
        }
        setContentView(composeView)
    }

    override fun onResume() {
        super.onResume()
        isResumedState.value = true
        markUserInteraction()
    }

    override fun onPause() {
        isResumedState.value = false
        super.onPause()
    }

    private val soundOnlyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!isInPipModeState.value) return
            viewModel.playerEngine.goSoundOnly()
            moveTaskToBack(true)
        }
    }

    override fun onDestroy() {
        if (HqHost.screen === this) HqHost.screen = null
        unregisterReceiver(soundOnlyReceiver)
        // Swiped away or closed from the small window: the page still learns how far it came
        if (isFinishing && !hasLeft) reportReturn(resume = false)
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        viewModel.playerEngine.setAppVisible(true)
    }

    override fun onStop() {
        super.onStop()
        viewModel.playerEngine.setAppVisible(false)
        com.example.core.ProblemLog.keepEngineLog()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        com.example.core.StreamLog.add("small window=$isInPictureInPictureMode")
        isInPipModeState.value = isInPictureInPictureMode
        viewModel.playerEngine.setInSmallWindow(isInPictureInPictureMode)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.O until Build.VERSION_CODES.S) {
            val state = viewModel.uiState.value
            val shouldPip = state.destination == AppDestination.PLAYER &&
                state.player.isLoaded &&
                state.player.telemetry.hasVideo &&
                state.player.isPlaying
            if (shouldPip) {
                runCatching {
                    enterPictureInPictureMode(
                        buildPipParams(this, state, viewModel.playerEngine.blackBars.value[state.player.mediaKey])
                    )
                }
            }
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        markUserInteraction()
    }

    /** Back to the web page, which goes on where the player stopped. */
    private fun leaveToWeb() {
        if (hasLeft) return
        if (!openedFromShare) HqHost.app?.openWebPage(this)
        // The web page may lie below; whoever shared a link goes back to where they shared it
        else if (!isTaskRoot) moveTaskToBack(true)
        // Alone in its task, it would leave a card among the recent apps that opens the shared video again
        close(resume = viewModel.playerEngine.state.value.isPlaying, dropTask = openedFromShare && isTaskRoot)
    }

    /** The video ends here and now: Android may destroy the screen much later, and the page plays by then. */
    private fun close(resume: Boolean, dropTask: Boolean = isInPipModeState.value) {
        com.example.core.StreamLog.add("player screen closes, web goes on=$resume")
        hasLeft = true
        reportReturn(resume)
        viewModel.closePlayer()
        // Only the small window has a task of its own; the other one holds the web page too
        if (dropTask) finishAndRemoveTask() else finish()
    }

    /** The web page is back in front: nothing plays on here. What played as sound only goes on there, if that is its video. */
    internal fun onWebPageInFront() {
        // Opening the app by its icon already finishes what lies over the web page, so that is no reason to leave
        if (hasLeft) return
        val player = viewModel.playerEngine.state.value
        com.example.core.StreamLog.add("web page in front, small window=${isInPipModeState.value}, playing=${player.isPlaying}")
        close(resume = player.isPlaying && !isInPipModeState.value)
    }

    /** The cover with the link on it: a YouTube video has its page in this app, any other opens where it came from. */
    private fun openSource(url: String): Boolean {
        if (HqHost.app?.openWebPage(this, url) != true) return false
        close(resume = viewModel.playerEngine.state.value.isPlaying)
        return true
    }

    /** A page of the app's menu that only the web side has. */
    private fun openWebSheet(sheet: String) {
        if (sheet == "history") {
            reportReturn(resume = false)
            viewModel.closePlayer()
            viewModel.navigateTo(AppDestination.HISTORY)
            return
        }
        HqHost.app?.openWebSheet(this, sheet)
        close(resume = false)
    }

    private fun reportReturn(resume: Boolean) {
        val player = viewModel.playerEngine.state.value
        if (!player.isLoaded || !player.isLiveStream || player.sourceUrl.isBlank()) return
        HqHost.leave(
            PlayerReturn(player.sourceUrl, player.positionMs, player.playbackSpeed, player.videoRotate, viewModel.uiState.value.settings.videoEffect.name,
                viewModel.uiState.value.settings.ambilight.alEnabled, viewModel.uiState.value.settings.ambilight.autoCropBlackBars, resume)
        )
    }

    private fun markUserInteraction() {
        lastUserInteractionElapsedMsState.longValue = SystemClock.elapsedRealtime()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        openedFromShare = intent.action == ACTION_PLAY_SHEET
        when (intent.action) {
            ACTION_PLAY -> HqHost.video?.let { viewModel.playWebVideo(it) }
            ACTION_PLAY_SHEET -> HqHost.sheet?.let { viewModel.playSharedSheet(it) }
            ACTION_DOWNLOADS -> {
                viewModel.navigateTo(AppDestination.LIBRARY)
                HqHost.video?.let(viewModel::openDownloadForWebVideo)
            }
            ACTION_LIBRARY -> viewModel.navigateTo(
                if (intent.getStringExtra(EXTRA_URL) == "saved") AppDestination.SAVED else AppDestination.HISTORY
            )
            ACTION_SETTINGS -> viewModel.navigateTo(AppDestination.SETTINGS)
        }
        HqHost.video = null
        HqHost.sheet = null
        // Only the alias carries these
        if (intent.component?.className != FROM_NOTIFICATION) return
        val openTaskId = intent.getLongExtra(FerroDownloadService.EXTRA_OPEN_TASK_ID, -1L)
        if (openTaskId > 0L) {
            viewModel.openTaskById(openTaskId)
            return
        }
        if (intent.getBooleanExtra(FerroMediaNotificationManager.EXTRA_OPEN_PLAYER, false)) {
            viewModel.openCurrentPlayer()
        }
    }

    companion object {
        const val ACTION_PLAY = "com.example.hq.PLAY"
        const val ACTION_PLAY_SHEET = "com.example.hq.PLAY_SHEET"
        const val ACTION_DOWNLOADS = "com.example.hq.DOWNLOADS"
        const val ACTION_LIBRARY = "com.example.hq.LIBRARY"
        const val ACTION_SETTINGS = "com.example.hq.SETTINGS"
        const val EXTRA_URL = "url"

        private const val FROM_NOTIFICATION = "com.example.OpenFromNotification"

        fun fromNotification(context: android.content.Context): Intent = Intent().setClassName(context, FROM_NOTIFICATION)
    }
}

@Composable
fun FerroDLApp(
    viewModel: FerroViewModel,
    activity: Activity? = null,
    isResumed: Boolean = true,
    isInPipMode: Boolean = false,
    lastUserInteractionElapsedMs: Long = SystemClock.elapsedRealtime(),
    onUserInteraction: () -> Unit = {},
    onOpenSource: (String) -> Boolean = { false },
    onOpenWebSheet: (String) -> Unit = {},
    onLeave: () -> Unit = {}
) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    // Whatever shows the position reads it from the player engine itself. Passed down from here it
    // would rebuild every screen several times a second.
    val uiState by remember(viewModel) {
        viewModel.uiState.distinctUntilChanged { old, new ->
            old.withoutPosition() == new.withoutPosition()
        }
    }.collectAsStateWithLifecycle(viewModel.uiState.value)
    val context = LocalContext.current
    val blackBars by viewModel.playerEngine.blackBars.collectAsStateWithLifecycle()
    val autoQuality by viewModel.autoQuality.collectAsStateWithLifecycle()
    val currentBars = blackBars[uiState.player.mediaKey]
    val equalizer by viewModel.equalizer.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    // Playing is always fullscreen: there is no page of the player's own to shrink into
    val isPlayerFullscreen = uiState.destination == AppDestination.PLAYER
    var isLandscapeFullscreen by remember { mutableStateOf(false) }
    var gestureBrightness by remember { mutableStateOf<Float?>(null) }
    var forceSoftSleepNow by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* User decision respected for download & media notifications */ }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(uiState.destination) {
        if (uiState.destination != AppDestination.PLAYER) {
            isLandscapeFullscreen = false
            gestureBrightness = null
        }
    }

    LaunchedEffect(uiState.player.videoWidth, uiState.player.videoHeight) {
        val w = uiState.player.videoWidth
        val h = uiState.player.videoHeight
        if (w > 0 && w <= h && isLandscapeFullscreen) {
            isLandscapeFullscreen = false
        }
    }

    // The player stays upright even when Android auto-rotates; sensorLandscape ONLY when horizontal video + Landscape button active in Fullscreen
    LaunchedEffect(
        activity,
        isPlayerFullscreen,
        isLandscapeFullscreen,
        uiState.destination,
        uiState.player.videoWidth,
        uiState.player.videoHeight
    ) {
        val act = activity ?: return@LaunchedEffect
        val isHorizontal = uiState.player.videoWidth > uiState.player.videoHeight && uiState.player.videoWidth > 0
        val wantLandscape = uiState.destination == AppDestination.PLAYER &&
            isPlayerFullscreen &&
            isLandscapeFullscreen &&
            isHorizontal
        val desired = if (wantLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else if (uiState.destination == AppDestination.PLAYER) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        if (act.requestedOrientation != desired) {
            act.requestedOrientation = desired
        }
    }

    // Keep Android PiP params (rotated aspect ratio + auto-enter on Home) synchronized with Player state
    LaunchedEffect(
        activity,
        uiState.destination,
        uiState.player.isLoaded,
        uiState.player.isPlaying,
        uiState.player.telemetry.hasVideo,
        uiState.player.videoWidth,
        uiState.player.videoHeight,
        uiState.player.videoRotate,
        uiState.player.aspectMode,
        uiState.settings.ambilight.autoCropBlackBars,
        uiState.settings.appLanguage,
        currentBars
    ) {
        if (activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                activity.setPictureInPictureParams(buildPipParams(activity, uiState, currentBars))
            }
        }
    }

    // Screen on only while playing, see SoftScreenSleepPolicy
    LaunchedEffect(uiState.player.isPlaying, uiState.player.eofReached, uiState.player.isLoaded) {
        if (uiState.player.isLoaded && uiState.player.isPlaying && !uiState.player.eofReached) {
            forceSoftSleepNow = false
            onUserInteraction()
        }
    }

    LaunchedEffect(lastUserInteractionElapsedMs) {
        forceSoftSleepNow = false
    }

    LaunchedEffect(
        activity,
        isResumed,
        isInPipMode,
        uiState.player.isLoaded,
        uiState.player.isPlaying,
        uiState.player.eofReached,
        forceSoftSleepNow,
        gestureBrightness,
        isPlayerFullscreen
    ) {
        val window = activity?.window ?: return@LaunchedEffect
        val decision = SoftScreenSleepPolicy.evaluate(
            isResumed = isResumed,
            isLoaded = uiState.player.isLoaded,
            isPlaying = uiState.player.isPlaying,
            eofReached = uiState.player.eofReached,
            forceSleepNow = forceSoftSleepNow,
            isInPip = isInPipMode
        )
        com.example.core.StreamLog.add("screen held on=${decision.keepScreenOn}, dimmed=${decision.dimForSoftSleep}")
        if (decision.keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        val targetBrightness = if (decision.dimForSoftSleep) {
            0.01f
        } else {
            (if (isPlayerFullscreen && !isInPipMode) gestureBrightness else null)
                ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        val lp = window.attributes
        if (lp.screenBrightness != targetBrightness) {
            lp.screenBrightness = targetBrightness
            window.attributes = lp
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    // Downloads and settings may be the page this was opened for; the player then lies under nothing
    var wasElsewhere by remember { mutableStateOf(false) }
    LaunchedEffect(uiState.destination) {
        if (uiState.destination != AppDestination.HOME) wasElsewhere = true
        else if (wasElsewhere) onLeave()
    }
    BackHandler(enabled = uiState.destination != AppDestination.HOME) { viewModel.navigateBack() }
    val libraryUi = remember { LibraryUiState() }
    LaunchedEffect(uiState.destination) { if (!uiState.destination.isLibraryPage) libraryUi.isBarInside = true }
    BackHandler(enabled = uiState.destination == AppDestination.SAVED && libraryUi.openList != null) { libraryUi.openList = null }
    BackHandler(enabled = isLandscapeFullscreen) { isLandscapeFullscreen = false }

    val openSettings = { viewModel.navigateTo(AppDestination.SETTINGS) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val isImmersivePlayer = (isPlayerFullscreen || isInPipMode) && uiState.destination == AppDestination.PLAYER
        val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val bottomPadding = when {
            isImmersivePlayer -> 0.dp
            uiState.destination.isLibraryPage -> LibraryBarHeight + 28.dp + navBarBottom
            else -> 16.dp + navBarBottom
        }

        Box(modifier = Modifier.fillMaxSize()) {
                val hazeState = remember { HazeState() }
                // These two mark what the bars blur themselves, see barGlass there: part of them moves all the time
                val backdrop = if (isImmersivePlayer) SolidColor(Color.Black) else pageBackdrop
                val page = Modifier.fillMaxSize()
                Box(modifier = if (uiState.destination == AppDestination.PLAYER) page.background(backdrop)
                    // The page and what is behind it are one source: of two, the bars would show only the backdrop
                    else page.hazeSource(state = hazeState).background(backdrop)) {
                    when (uiState.destination) {
                    AppDestination.PLAYER -> RustPlayerScreen(
                        uiState = uiState,
                        playerEngine = viewModel.playerEngine,
                        isInPipMode = isInPipMode,
                        isLandscapeFullscreen = isLandscapeFullscreen,
                        onLandscapeFullscreenChanged = { isLandscapeFullscreen = it },
                        onNavigateBack = {
                            isLandscapeFullscreen = false
                            viewModel.navigateBack()
                        },
                        onCreateDemoWav = viewModel::createPlayableAudioSample,
                        onToggleBookmarkStream = viewModel::toggleCurrentStreamBookmark,
                        onSwitchQuality = viewModel::switchPlayerQuality,
                        autoQuality = autoQuality,
                        onAutoQuality = viewModel::useAutoQuality,
                        onUpdateAmbilight = viewModel::updateAmbilightConfig,
                        equalizer = equalizer,
                        onUpdateEqualizer = viewModel::updateEqualizer,
                        onForgetOwnEqualizer = { viewModel.forgetOwnEqualizer() },
                        onUseEqualizerForAll = { viewModel.useEqualizerForAll() },
                        onResetAmbilight = viewModel::resetAmbilightConfig,
                        onUserInteraction = onUserInteraction,
                        currentGestureBrightness = gestureBrightness,
                        onGestureBrightnessChange = { gestureBrightness = it },
                        onDownloadStream = viewModel::openDownloadForCurrentPlayerStream,
                        onForceSleepScreen = { forceSoftSleepNow = true },
                        onSetStillWatchingReminder = viewModel::setStillWatchingReminderEnabled,
                        onRetry = viewModel::retryStream,
                        onOpenSource = onOpenSource,
                        onOpenWebSheet = onOpenWebSheet,
                        onUpdateMetadata = viewModel::updateActivePlayerMetadata
                    )

                    AppDestination.LIBRARY -> DownloadsScreen(
                        tasks = uiState.tasks,
                        onBack = { viewModel.navigateBack() },
                        onDownload = {
                            // The video on the web page, or else the link that was copied
                            HqHost.video?.let(viewModel::openDownloadForWebVideo)
                                ?: viewModel.openQuickAddFromClipboard(clipboard.getText()?.text.orEmpty())
                        },
                        onOpenSettings = openSettings,
                        onPlay = {
                            HqHost.app?.pauseWebVideo()
                            viewModel.openTaskInPlayer(it)
                        },
                        onPause = viewModel::pauseDownloadTask,
                        onResume = viewModel::startDownloadTask,
                        onDelete = viewModel::deleteTask,
                        bottomContentPadding = bottomPadding
                    )

                    AppDestination.HISTORY, AppDestination.SAVED -> LibraryScreen(
                        page = uiState.destination,
                        ui = libraryUi,
                        viewModel = viewModel,
                        onOpenPage = onOpenSource,
                        bottomContentPadding = bottomPadding
                    )

                    AppDestination.SETTINGS -> SettingsScreen(
                        uiState = uiState,
                        onBack = { viewModel.navigateBack() },
                        onThreadsChange = viewModel::setDefaultThreads,
                        onMaxConcurrentChange = viewModel::setMaxConcurrent,
                        onSpeedLimitChange = viewModel::setSpeedLimit,
                        onUpdateGestures = viewModel::updateGestureSettings,
                        onVideoEffectChange = viewModel::setVideoEffect,
                        onStreamQualityChange = viewModel::setStreamQuality,
                        signedInAccounts = SiteAccounts.signedIn.collectAsStateWithLifecycle().value,
                        onBackgroundPlayChange = viewModel::setBackgroundPlay,
                        bottomContentPadding = bottomPadding
                    )

                    else -> Unit
                }
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                ) {
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                    if (uiState.destination.isLibraryPage && !isInPipMode) {
                        LibraryBar(uiState.destination, libraryUi, viewModel, hazeState)
                    }
                }
        }

        // Quick Add / Share Sheet
        if (!isInPipMode) {
            val sheet by viewModel.quickAdd.collectAsStateWithLifecycle()
            AddLinkSheet(viewModel, sheet, onPlay = { viewModel.streamQuickAddUrl() })
        }
    }
}

/** The language, colours and battery mode that every screen of this module stands in. */
@Composable
internal fun FerroSurroundings(viewModel: FerroViewModel, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val settings by remember { viewModel.uiState.map { it.settings }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(viewModel.uiState.value.settings)
    val language = settings.appLanguage
    // Remembered: a new object here makes every screen build itself again, at each playback tick
    val ferroStrings = remember(language) { ferroStringsFor(language) }
    val pageStrings = remember(language) { pageStringsFor(language) }
    var charging by remember { mutableStateOf(true) }
    LifecycleStartEffect(Unit) {
        val monitor = ChargingStateMonitor(context) { charging = it }
        monitor.start()
        charging = monitor.isCharging
        onStopOrDispose { monitor.stop() }
    }
    val savesPower = settings.powerMode.saves(charging)
    LaunchedEffect(savesPower) { viewModel.playerEngine.setSavesPower(savesPower) }
    CompositionLocalProvider(
        LocalSavesPower provides savesPower,
        LocalFerroStrings provides ferroStrings,
        LocalPageStrings provides pageStrings
    ) {
        // YoutubeRust has one look, always dark: no theme to choose here
        FerroDLTheme(content = content)
    }
}

@Composable
internal fun AddLinkSheet(viewModel: FerroViewModel, state: QuickAddSheetState, onPlay: () -> Unit) {
    QuickAddDownloadSheet(
        state = state,
        onDismiss = viewModel::dismissQuickAddSheet,
        onUrlChange = viewModel::updateQuickAddUrl,
        onTitleChange = viewModel::updateQuickAddTitle,
        onResetTitle = viewModel::resetQuickAddTitle,
        onDescriptionChange = viewModel::updateQuickAddDescription,
        onFileNameChange = viewModel::updateQuickAddFileName,
        onResetFileName = viewModel::resetQuickAddFileName,
        onProbeClick = viewModel::probeQuickAddUrl,
        onMediaKindChange = viewModel::updateQuickAddMediaKind,
        onSelectFormatId = viewModel::updateQuickAddSelectedFormat,
        onSelectAudioFormatId = viewModel::updateQuickAddSelectedAudioFormat,
        onThreadsChange = viewModel::updateQuickAddThreads,
        onEnableCutChange = viewModel::updateQuickAddEnableCut,
        onCutStartChange = viewModel::updateQuickAddCutStart,
        onCutEndChange = viewModel::updateQuickAddCutEnd,
        onSubmitDownload = viewModel::submitQuickAddDownload,
        onStreamLive = onPlay,
        onSaveLink = viewModel::saveQuickAddUrl,
        onSavedListChange = viewModel::onQuickAddSavedListChange,
        onOpenLocalFileClick = {}
    )
}

private fun buildPipParams(
    context: Context,
    uiState: com.example.core.FerroUiState,
    barState: BlackBarState?
): PictureInPictureParams {
    val ps = uiState.player
    val ratio = PipAspectPolicy.ratio(
        videoW = ps.videoWidth,
        videoH = ps.videoHeight,
        rotationDeg = ps.videoRotate,
        aspectMode = ps.aspectMode,
        autoCropBlackBars = uiState.settings.ambilight.autoCropBlackBars,
        barState = barState ?: BlackBarState()
    )
    val strings = ferroStringsFor(uiState.settings.appLanguage)
    val label = if (ps.isPlaying) strings.pauseAction else strings.playAction
    val playPause = RemoteAction(
        Icon.createWithResource(
            context,
            if (ps.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        ),
        label,
        label,
        FerroMediaNotificationManager.playPausePendingIntent(context)
    )
    val soundOnly = RemoteAction(
        Icon.createWithResource(context, R.drawable.ic_headphones),
        strings.soundOnlyAction,
        strings.soundOnlyAction,
        FerroMediaNotificationManager.soundOnlyPendingIntent(context)
    )
    val shouldAutoPip = uiState.destination == AppDestination.PLAYER &&
        ps.isLoaded &&
        ps.telemetry.hasVideo &&
        ps.isPlaying
    val builder = PictureInPictureParams.Builder()
        .setAspectRatio(Rational((ratio * 1000f).roundToInt(), 1000))
        .setActions(listOf(playPause, soundOnly))
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        builder.setAutoEnterEnabled(shouldAutoPip)
        builder.setSeamlessResizeEnabled(true)
    }
    return builder.build()
}
