package com.example.ui.screens

import com.example.ui.components.FerroSheet
import com.example.ui.components.RMenuButton
import com.example.ui.components.RLogoLoader
import com.example.ui.theme.FerroGlassTextField
import androidx.compose.foundation.layout.imePadding
import com.example.core.VideoAspectMode
import androidx.compose.foundation.lazy.rememberLazyListState
import com.example.ui.components.ferroGlass
import com.example.ui.components.FerroIcons
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.platform.LocalConfiguration
import com.example.core.vault.VaultPaths
import com.example.ui.i18n.LocalPageStrings
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Outline
import android.graphics.drawable.BitmapDrawable
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewOutlineProvider
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import coil.Coil
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.HqActivity
import com.example.core.AmbilightShaderMath
import com.example.core.BlackBarScanPolicy
import com.example.core.BlackBarState
import com.example.data.model.PowerMode
import com.example.ui.theme.LocalSavesPower
import com.example.core.CroppedSurfaceLayout
import com.example.core.DecoupledAmbilightBackdrop
import com.example.core.DecoupledAmbilightPolicy
import com.example.core.FerroPlayerEngine
import com.example.core.FerroUiState
import com.example.core.HoldSpeedSwipeCalculator
import com.example.core.LoadingStreamPreview
import com.example.core.ParsedYtDlpFormat
import com.example.core.PlayerUiState
import com.example.core.RustNativeBridge
import com.example.data.local.GestureSettings
import com.example.data.model.AmbilightConfig
import com.example.data.model.CutRangeValidator
import com.example.ui.components.AmbilightSettingsSheet
import com.example.ui.components.EqualizerSheet
import com.example.data.model.ActiveEqualizer
import com.example.data.model.EqualizerConfig
import com.example.ui.components.FerroRoundedSlider
import com.example.ui.i18n.LocalFerroStrings
import com.example.ui.theme.AmberScheduled
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.FerroGlass
import com.example.ui.theme.FerroRadius
import com.example.ui.theme.FerroSpace
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.BrownSurfaceHigh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import com.example.ui.theme.themed
import com.example.ui.theme.ObsidianSurfaceHigh

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Opens the original page. This app also takes links, so it is kept out of the choices. */
private fun openSourceLink(context: Context, url: String) {
    val view = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
    val handler = view.resolveActivity(context.packageManager)?.packageName
    val target = if (handler == null || handler == context.packageName || handler == "android") {
        Intent.createChooser(view, null).putExtra(
            Intent.EXTRA_EXCLUDE_COMPONENTS,
            arrayOf(ComponentName(context, HqActivity::class.java))
        )
    } else {
        view
    }
    runCatching { context.startActivity(target) }
}

private enum class FullscreenHudKind { BRIGHTNESS, VOLUME, SPEED }

private data class FullscreenHudState(
    val kind: FullscreenHudKind,
    val label: String,
    val fraction: Float
)

private enum class SeekFlashSide { LEFT, RIGHT }

private enum class ActiveTouchGesture { NONE, BRIGHTNESS, VOLUME, TOP_SPEED, HOLD_SPEED }

private val HudGoldYellow = Color(0xFFF5C842)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun RustPlayerScreen(
    uiState: FerroUiState,
    playerEngine: FerroPlayerEngine,
    isInPipMode: Boolean = false,
    isLandscapeFullscreen: Boolean = false,
    onLandscapeFullscreenChanged: (Boolean) -> Unit = {},
    onNavigateBack: () -> Unit,
    onCreateDemoWav: () -> Unit,
    onToggleBookmarkStream: () -> Unit,
    onSwitchQuality: (ParsedYtDlpFormat) -> Unit = {},
    autoQuality: Boolean = false,
    onAutoQuality: () -> Unit = {},
    onUpdateAmbilight: (AmbilightConfig) -> Unit = {},
    equalizer: ActiveEqualizer = ActiveEqualizer(uiState.settings.equalizer),
    onUpdateEqualizer: (EqualizerConfig) -> Unit = {},
    onForgetOwnEqualizer: () -> Unit = {},
    onUseEqualizerForAll: () -> Unit = {},
    onResetAmbilight: () -> Unit = {},
    onUserInteraction: () -> Unit = {},
    currentGestureBrightness: Float? = null,
    onGestureBrightnessChange: (Float?) -> Unit = {},
    onDownloadStream: () -> Unit = {},
    onEditVideo: () -> Unit = {},
    onForceSleepScreen: () -> Unit = {},
    onSetStillWatchingReminder: (Boolean) -> Unit = {},
    onRetry: () -> Unit = {},
    onOpenSource: (String) -> Boolean = { false },
    onOpenWebSheet: (String) -> Unit = {},
    onUpdateMetadata: (String, String, String, String) -> Unit = { _, _, _, _ -> }
) {
    val pageStrings = LocalPageStrings.current
    val strings = LocalFerroStrings.current
    val player = uiState.player
    val context = LocalContext.current
    val density = LocalDensity.current
    var showTelemetry by remember { mutableStateOf(false) }
    var showControls by remember { mutableStateOf(true) }
    var controlInteractionTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(showControls) {
        playerEngine.setPositionShown(showControls)
    }
    DisposableEffect(playerEngine) {
        onDispose { playerEngine.setPositionShown(false) }
    }

    var showSpeedSheet by remember { mutableStateOf(false) }
    var showQualitySheet by remember { mutableStateOf(false) }
    var showAlSheet by remember { mutableStateOf(false) }
    var showEditMetadataSheet by remember { mutableStateOf(false) }
    var showEqSheet by remember { mutableStateOf(false) }
    val equalizerActive = remember(showEqSheet, player.isPlaying) {
        RustNativeBridge.isRustLoaded && RustNativeBridge.nativeEqualizerActive()
    }
    var showSleepDialog by remember { mutableStateOf(false) }
    var sleepTimerTargetElapsedMs by remember { mutableStateOf<Long?>(null) }
    var sleepTimerRemainingSec by remember { mutableStateOf<Long?>(null) }
    var continuousFullscreenPlaySec by remember { mutableLongStateOf(0L) }
    var showStillWatchingDialog by remember { mutableStateOf(false) }
    var dontRemindAgainChecked by remember { mutableStateOf(false) }
    var cachedTopInsetDp by remember { mutableStateOf(28.dp) }

    val isVaultVideo = VaultPaths.isInVault(context, player.filePath)
    // The video editor stayed in FerroDL
    val canOpenVideoEditor = false

    LaunchedEffect(sleepTimerTargetElapsedMs, player.eofReached, player.isPlaying) {
        val target = sleepTimerTargetElapsedMs
        if (target == null) {
            sleepTimerRemainingSec = null
            return@LaunchedEffect
        }
        if (target == Long.MAX_VALUE) {
            sleepTimerRemainingSec = null
            if (player.eofReached) {
                sleepTimerTargetElapsedMs = null
                onForceSleepScreen()
            }
            return@LaunchedEffect
        }
        while (true) {
            val rem = ((target - SystemClock.elapsedRealtime()) / 1_000L).coerceAtLeast(0L)
            sleepTimerRemainingSec = rem
            if (rem <= 0L) {
                if (player.isPlaying) {
                    playerEngine.togglePlayPause()
                }
                sleepTimerTargetElapsedMs = null
                sleepTimerRemainingSec = null
                onForceSleepScreen()
                break
            }
            delay(1_000L)
        }
    }

    LaunchedEffect(
        player.isLoaded,
        player.isPlaying,
        player.eofReached,
        uiState.settings.stillWatchingReminderEnabled,
        showStillWatchingDialog
    ) {
        if (!uiState.settings.stillWatchingReminderEnabled || showStillWatchingDialog) {
            return@LaunchedEffect
        }
        while (player.isLoaded && player.isPlaying && !player.eofReached) {
            delay(1_000L)
            continuousFullscreenPlaySec += 1L
            if (continuousFullscreenPlaySec >= 3_600L) {
                continuousFullscreenPlaySec = 0L
                dontRemindAgainChecked = false
                showStillWatchingDialog = true
                break
            }
        }
    }

    val minuteMark = LocalPageStrings.current.minuteMark
    val sleepTimerBadgeText: String? = when (sleepTimerTargetElapsedMs) {
        null -> null
        Long.MAX_VALUE -> LocalPageStrings.current.timerDone
        else -> sleepTimerRemainingSec?.let { rem ->
            "${((rem + 59L) / 60L).coerceAtLeast(1L)}${minuteMark}"
        }
    }

    val savesPower = LocalSavesPower.current
    // Where the owner wants power saved whatever the charger, the light does not go its own way
    val lights = uiState.settings.ambilight.let { if (uiState.settings.powerMode == PowerMode.SAVE) it.copy(alSaveMode = true) else it }

    // Load artwork Bitmap once per mediaKey for Ambilight Save Mode + Fullscreen bottom-right thumbnail
    var thumbBitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(player.mediaKey, player.thumbnailUrl, player.filePath, player.telemetry.hasVideo) {
        if (!player.isLoaded) {
            thumbBitmap = null
            return@LaunchedEffect
        }
        val bmp = withContext(Dispatchers.IO) {
            var loaded: Bitmap? = null
            if (player.thumbnailUrl.startsWith("http")) {
                loaded = runCatching {
                    val loader = Coil.imageLoader(context)
                    val req = ImageRequest.Builder(context)
                        .data(player.thumbnailUrl)
                        .allowHardware(false)
                        .size(512)
                        .build()
                    val res = loader.execute(req)
                    (res as? SuccessResult)?.drawable?.let { (it as? BitmapDrawable)?.bitmap }
                }.getOrNull()
            }
            if (loaded == null && player.telemetry.hasVideo && player.filePath.isNotBlank() &&
                !player.filePath.startsWith("http", ignoreCase = true)
            ) {
                loaded = runCatching {
                    val retriever = MediaMetadataRetriever()
                    try {
                        if (player.filePath.startsWith("content://")) {
                            retriever.setDataSource(context, Uri.parse(player.filePath))
                        } else if (File(player.filePath).exists()) {
                            retriever.setDataSource(player.filePath)
                        }
                        retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?: retriever.getFrameAtTime(0L)
                    } finally {
                        runCatching { retriever.release() }
                    }
                }.getOrNull()
            }
            loaded
        }
        thumbBitmap = bmp
    }

    // Exit fullscreen cleanly on system Back gesture/button
    BackHandler {
        onNavigateBack()
    }

    // Apply Android immersive system bars via window.decorView and cache top inset BEFORE hiding
    DisposableEffect(Unit) {
        val window = context.findActivity()?.window
        if (window != null) {
            runCatching {
                val decor = window.decorView
                val insets = ViewCompat.getRootWindowInsets(decor)
                val statusTop = insets?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
                val cutoutTop = insets?.displayCutout?.safeInsetTop ?: 0
                val maxTopPx = max(statusTop, cutoutTop)
                if (maxTopPx > 0) {
                    cachedTopInsetDp = with(density) { maxTopPx.toDp() }
                }
                val controller = WindowCompat.getInsetsController(window, decor)
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            if (window != null) {
                runCatching {
                    WindowCompat.getInsetsController(window, window.decorView)
                        .show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
    }

    val anySheetOpen = showSpeedSheet || showQualitySheet || showAlSheet || showEqSheet

    // Auto-hide Cinema player controls after 5,000 ms of inactivity while playing and no modal/sheet is open
    LaunchedEffect(showControls, player.isPlaying, player.telemetry.hasVideo, controlInteractionTick, anySheetOpen) {
        if (showControls && player.isLoaded && player.telemetry.hasVideo && player.isPlaying && !anySheetOpen) {
            delay(5_000L)
            showControls = false
        }
    }

    val isBookmarked = uiState.isCurrentPlayerStreamBookmarked
    // A downloaded file opened from the library carries no source, so look it up in its download record
    val sourceLink = remember(player.sourceUrl, player.filePath, uiState.tasks) {
        sequenceOf(
            player.sourceUrl,
            uiState.tasks.firstOrNull { player.filePath.isNotBlank() && it.localPath == player.filePath }?.url
        ).filterNotNull().firstOrNull { it.startsWith("http", ignoreCase = true) }
    }
    val playerHazeState = remember { HazeState() }

    // The small window shrinks this same box. One of its own would mean a new video surface: sound and picture stop for it
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .testTag("rust_player_fullscreen_stage")
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(state = playerHazeState)
            ) {
                PlayerVideoOrWaveformStage(
                    player = player,
                    playerEngine = playerEngine,
                    ambilightConfig = lights,
                    gestures = uiState.settings.gestures,
                    savesPower = savesPower,
                    isLoadingStream = uiState.isLoadingStream,
                    loadingPreview = uiState.loadingStreamPreview,
                    thumbBitmap = thumbBitmap,
                    isBookmarked = isBookmarked,
                    sourceLink = sourceLink,
                    onOpenSource = onOpenSource,
                    onOpenWebSheet = onOpenWebSheet,
                    onEditMetadata = { showEditMetadataSheet = true },
                    equalizerOn = equalizer.config.enabled,
                    isFullscreen = true,
                    isInPip = isInPipMode,
                    isLandscapeFullscreen = isLandscapeFullscreen,
                    cachedTopInsetDp = cachedTopInsetDp,
                    showControls = showControls,
                    onToggleControls = {
                        onUserInteraction()
                        showControls = !showControls
                        controlInteractionTick++
                    },
                    onControlInteracted = {
                        onUserInteraction()
                        showControls = true
                        controlInteractionTick++
                    },
                    onUserInteraction = onUserInteraction,
                    onCollapseOrExitFullscreen = { onNavigateBack() },
                    onToggleTelemetry = {
                        showSleepDialog = false
                        showTelemetry = !showTelemetry
                    },
                    sleepTimerActive = sleepTimerTargetElapsedMs != null,
                    sleepTimerBadgeText = sleepTimerBadgeText,
                    onOpenSleepTimer = {
                        showTelemetry = false
                        showSleepDialog = true
                    },
                    onToggleFullscreen = { onNavigateBack() },
                    onToggleLandscapeFullscreen = { onLandscapeFullscreenChanged(!isLandscapeFullscreen) },
                    onToggleBookmarkStream = onToggleBookmarkStream,
                    onDownloadStream = {
                        onDownloadStream()
                    },
                    onOpenSpeedSheet = { showSpeedSheet = true },
                    onOpenQualitySheet = { showQualitySheet = true },
                    onOpenAlSheet = { showAlSheet = true },
                    onOpenEqSheet = { showEqSheet = true },
                    onOpenEditor = {
                        onEditVideo()
                    },
                    onRotateClockwise = {
                        playerEngine.rotateVideoClockwise()
                    },
                    currentGestureBrightness = currentGestureBrightness,
                    onGestureBrightnessChange = onGestureBrightnessChange,
                    onCycleAspectMode = {
                        playerEngine.cycleAspectMode()
                        controlInteractionTick++
                    },
                    onToggleAutoCropBlackBars = {
                        onUpdateAmbilight(
                            uiState.settings.ambilight.copy(
                                autoCropBlackBars = !uiState.settings.ambilight.autoCropBlackBars
                            )
                        )
                    },
                    onCreateDemoWav = onCreateDemoWav,
                    modifier = Modifier.fillMaxSize()
                )
            }
            if (isInPipMode) return@Box

            // The old picture is still there while an expired link is replaced
            if (uiState.isLoadingStream && player.isLoaded) RLogoLoader(Modifier.size(64.dp).align(Alignment.Center))

            if (!uiState.isLoadingStream && !player.errorMessage.isNullOrBlank()) {
                PlayFailed(player.errorMessage, onRetry, Modifier.align(Alignment.Center))
            }

            if (showTelemetry) {
                PlayerSettingsGlassOverlay(
                    player = player,
                    thumbBitmap = thumbBitmap,
                    ambilightEnabled = uiState.settings.ambilight.alEnabled,
                    hazeState = playerHazeState,
                    topPadding = maxOf(cachedTopInsetDp, if (isLandscapeFullscreen) 8.dp else 28.dp) + 52.dp,
                    useCutoutPadding = false,
                    onDismiss = { showTelemetry = false },
                    onOpenQuality = { showTelemetry = false; showQualitySheet = true },
                    onOpenSpeed = { showTelemetry = false; showSpeedSheet = true },
                    onOpenAmbilight = { showTelemetry = false; showAlSheet = true },
                    onCycleAspect = {
                        playerEngine.cycleAspectMode()
                        controlInteractionTick++
                    }
                )
            }

            if (showSleepDialog) {
                SleepTimerGlassDialog(
                    isActive = sleepTimerTargetElapsedMs != null,
                    isEndOfVideo = sleepTimerTargetElapsedMs == Long.MAX_VALUE,
                    remainingSec = sleepTimerRemainingSec,
                    onDismiss = {
                        showSleepDialog = false
                        controlInteractionTick++
                    },
                    onSelectMinutes = { minutes ->
                        sleepTimerTargetElapsedMs = SystemClock.elapsedRealtime() + minutes * 60_000L
                        sleepTimerRemainingSec = minutes * 60L
                        onUserInteraction()
                        showSleepDialog = false
                        controlInteractionTick++
                    },
                    onSelectEndOfVideo = {
                        sleepTimerTargetElapsedMs = Long.MAX_VALUE
                        sleepTimerRemainingSec = null
                        onUserInteraction()
                        showSleepDialog = false
                        controlInteractionTick++
                    },
                    onCancelTimer = {
                        sleepTimerTargetElapsedMs = null
                        sleepTimerRemainingSec = null
                        onUserInteraction()
                        showSleepDialog = false
                        controlInteractionTick++
                    }
                )
            }

            if (showStillWatchingDialog) {
                StillWatchingGlassDialog(
                    dontRemindChecked = dontRemindAgainChecked,
                    onDontRemindCheckedChange = { dontRemindAgainChecked = it },
                    onContinueWatching = {
                        if (dontRemindAgainChecked) {
                            onSetStillWatchingReminder(false)
                        }
                        continuousFullscreenPlaySec = 0L
                        showStillWatchingDialog = false
                        onUserInteraction()
                        controlInteractionTick++
                    },
                    onPause = {
                        if (dontRemindAgainChecked) {
                            onSetStillWatchingReminder(false)
                        }
                        if (player.isPlaying) {
                            playerEngine.togglePlayPause()
                        }
                        continuousFullscreenPlaySec = 0L
                        showStillWatchingDialog = false
                        controlInteractionTick++
                    },
                    onTimeoutPauseAndSleep = {
                        if (player.isPlaying) {
                            playerEngine.togglePlayPause()
                        }
                        continuousFullscreenPlaySec = 0L
                        showStillWatchingDialog = false
                        onForceSleepScreen()
                    }
                )
            }

            SpeedPickerBottomSheet(
                visible = showSpeedSheet,
                currentSpeed = player.playbackSpeed,
                onDismiss = { showSpeedSheet = false; controlInteractionTick++ },
                onSpeedChange = { speed ->
                    onUserInteraction()
                    playerEngine.setPlaybackSpeed(speed)
                    controlInteractionTick++
                }
            )

            QualityPickerBottomSheet(
                visible = showQualitySheet,
                page = if (player.isLiveStream) "stream, fullscreen" else "video, fullscreen",
                formats = player.availableFormats,
                activeFormatId = player.activeFormatId,
                aspectMode = player.aspectMode,
                playingNow = playingNowLabel(player),
                onDismiss = { showQualitySheet = false; controlInteractionTick++ },
                onSelectFormat = { fmt ->
                    onUserInteraction()
                    showQualitySheet = false
                    onSwitchQuality(fmt)
                },
                autoQuality = autoQuality,
                onAuto = {
                    onUserInteraction()
                    showQualitySheet = false
                    onAutoQuality()
                },
                onCycleAspectMode = {
                    onUserInteraction()
                    playerEngine.cycleAspectMode()
                }
            )

            EqualizerSheet(
                visible = showEqSheet,
                page = if (player.isLiveStream) "stream, fullscreen" else "video, fullscreen",
                equalizer = equalizer,
                active = equalizerActive,
                onDismiss = { showEqSheet = false; controlInteractionTick++ },
                onConfigChange = {
                    onUserInteraction()
                    onUpdateEqualizer(it)
                },
                onForgetOwn = onForgetOwnEqualizer,
                onUseForAll = onUseEqualizerForAll
            )

            AmbilightSettingsSheet(
                visible = showAlSheet,
                config = uiState.settings.ambilight,
                savesPower = savesPower,
                onDismiss = { showAlSheet = false; controlInteractionTick++ },
                onConfigChange = {
                    onUserInteraction()
                    onUpdateAmbilight(it)
                },
                onResetDefaults = {
                    onUserInteraction()
                    onResetAmbilight()
                }
            )
        }

    if (showEditMetadataSheet) {
        var titleDraft by remember(player.mediaKey, player.title) { mutableStateOf(player.title) }
        var authorDraft by remember(player.mediaKey, player.author) { mutableStateOf(player.author) }
        var thumbDraft by remember(player.mediaKey, player.thumbnailUrl) { mutableStateOf(player.thumbnailUrl) }
        var descDraft by remember(player.mediaKey, player.description) { mutableStateOf(player.description) }
        FerroSheet(
            name = "video info",
            onDismiss = { showEditMetadataSheet = false },
            containerColor = themed(Color(0xFF3D2C20), Color(0xFF1A1A1A))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .sheetScroll()
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(horizontal = FerroSpace.ScreenHorizontal)
                    .padding(bottom = FerroSpace.Xl),
                verticalArrangement = Arrangement.spacedBy(FerroSpace.Lg)
            ) {
                Text(
                    text = LocalPageStrings.current.editVideoInfo,
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White
                )
                FerroGlassTextField(
                    value = titleDraft,
                    onValueChange = { titleDraft = it },
                    label = { Text(LocalPageStrings.current.titleField) },
                    wraps = true,
                    shape = FerroRadius.MdShape,
                    modifier = Modifier.fillMaxWidth().testTag("player_meta_title_input")
                )
                FerroGlassTextField(
                    value = authorDraft,
                    onValueChange = { authorDraft = it },
                    label = { Text(LocalPageStrings.current.authorField) },
                    wraps = true,
                    shape = FerroRadius.MdShape,
                    modifier = Modifier.fillMaxWidth().testTag("player_meta_author_input")
                )
                FerroGlassTextField(
                    value = thumbDraft,
                    onValueChange = { thumbDraft = it },
                    label = { Text(LocalPageStrings.current.coverUrlField) },
                    wraps = true,
                    shape = FerroRadius.MdShape,
                    modifier = Modifier.fillMaxWidth().testTag("player_meta_thumb_input")
                )
                FerroGlassTextField(
                    value = descDraft,
                    onValueChange = { descDraft = it },
                    label = { Text(LocalPageStrings.current.description) },
                    singleLine = false,
                    maxLines = 3,
                    shape = FerroRadius.MdShape,
                    modifier = Modifier.fillMaxWidth().testTag("player_meta_description_input")
                )
                Button(
                    onClick = {
                        showEditMetadataSheet = false
                        onUpdateMetadata(titleDraft, authorDraft, thumbDraft, descDraft)
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary),
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("player_meta_save_button")
                ) {
                    Text(LocalPageStrings.current.saveChanges, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/** Said over the empty stage; there is no page below that could say it. */
@Composable
private fun PlayFailed(message: String, onRetry: () -> Unit, modifier: Modifier) {
    Column(
        modifier.padding(horizontal = 32.dp).testTag("player_failed"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            com.example.core.AppText.t("Không phát được video này", "This video could not be played"),
            color = Color.White, style = MaterialTheme.typography.titleMedium
        )
        Text(message, color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Button(onRetry, Modifier.testTag("player_retry_button")) { Text(com.example.core.AppText.t("Thử lại", "Try again")) }
    }
}

@Composable
private fun LiveText(text: () -> String, fontFamily: FontFamily, style: TextStyle, color: Color, modifier: Modifier) =
    Text(text = text(), fontFamily = fontFamily, style = style, color = color, modifier = modifier)

@Composable
private fun LiveSlider(
    value: () -> Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    modifier: Modifier
) = FerroRoundedSlider(
    value = value(),
    onValueChange = onValueChange,
    onValueChangeFinished = onValueChangeFinished,
    valueRange = valueRange,
    enabled = enabled,
    activeTrackColor = MaterialTheme.colorScheme.primary,
    inactiveTrackColor = Color.White.copy(alpha = 0.25f),
    thumbColor = MaterialTheme.colorScheme.primary,
    modifier = modifier
)

@Composable
private fun PlayerVideoOrWaveformStage(
    player: PlayerUiState,
    playerEngine: FerroPlayerEngine,
    ambilightConfig: AmbilightConfig,
    gestures: GestureSettings = GestureSettings(),
    savesPower: Boolean,
    isLoadingStream: Boolean,
    loadingPreview: LoadingStreamPreview? = null,
    thumbBitmap: Bitmap?,
    isBookmarked: Boolean,
    sourceLink: String? = null,
    onOpenSource: (String) -> Boolean = { false },
    onOpenWebSheet: (String) -> Unit = {},
    onEditMetadata: () -> Unit = {},
    equalizerOn: Boolean = false,
    isFullscreen: Boolean,
    isInPip: Boolean,
    isLandscapeFullscreen: Boolean,
    cachedTopInsetDp: Dp,
    showControls: Boolean,
    onToggleControls: () -> Unit,
    onControlInteracted: () -> Unit,
    onUserInteraction: () -> Unit,
    onCollapseOrExitFullscreen: () -> Unit,
    onToggleTelemetry: () -> Unit,
    sleepTimerActive: Boolean = false,
    sleepTimerBadgeText: String? = null,
    onOpenSleepTimer: () -> Unit = {},
    onToggleFullscreen: () -> Unit,
    onToggleLandscapeFullscreen: () -> Unit,
    onToggleBookmarkStream: () -> Unit,
    onDownloadStream: () -> Unit = {},
    onOpenSpeedSheet: () -> Unit,
    onOpenQualitySheet: () -> Unit,
    onOpenAlSheet: () -> Unit,
    onOpenEqSheet: () -> Unit = {},
    onOpenEditor: () -> Unit = {},
    onRotateClockwise: () -> Unit = {},
    currentGestureBrightness: Float?,
    onGestureBrightnessChange: (Float?) -> Unit,
    onCycleAspectMode: () -> Unit,
    onToggleAutoCropBlackBars: () -> Unit = {},
    onCreateDemoWav: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalFerroStrings.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val viewConfig = LocalViewConfiguration.current
    val scope = rememberCoroutineScope()
    val controlsVisible = showControls || !player.isLoaded || !player.telemetry.hasVideo
    val isHorizontalVideo = player.videoWidth > player.videoHeight && player.videoWidth > 0
    // The video editor stayed in FerroDL
    val canOpenVideoEditor = false

    var hudState by remember { mutableStateOf<FullscreenHudState?>(null) }
    var hudHideJob by remember { mutableStateOf<Job?>(null) }
    var seekFlashSide by remember { mutableStateOf<SeekFlashSide?>(null) }
    var seekFlashJob by remember { mutableStateOf<Job?>(null) }

    // While the bar is dragged only this moves; each real seek restarts the download of a stream
    var scrubMs by remember { mutableStateOf<Long?>(null) }
    // Read only inside the small pieces that show it, so a tick redraws them and nothing else
    val livePlayer = playerEngine.state.collectAsState()
    val shownMs = { scrubMs ?: livePlayer.value.positionMs }
    val hasStarted by remember { derivedStateOf { livePlayer.value.positionMs > 0L } }
    // The bar can fade out under the finger, and then never reports the release
    LaunchedEffect(controlsVisible) { if (!controlsVisible) scrubMs = null }
    val latestControlsVisible by rememberUpdatedState(controlsVisible)
    val latestPlayer by rememberUpdatedState(player)
    val latestGestureBrightness by rememberUpdatedState(currentGestureBrightness)
    val latestOnToggleControls by rememberUpdatedState(onToggleControls)
    val latestOnUserInteraction by rememberUpdatedState(onUserInteraction)
    val latestOnBrightnessChange by rememberUpdatedState(onGestureBrightnessChange)

    val audioManager = remember(context) {
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    fun triggerSeekFlash(side: SeekFlashSide) {
        seekFlashJob?.cancel()
        seekFlashSide = side
        seekFlashJob = scope.launch {
            delay(750L)
            seekFlashSide = null
        }
    }

    val topBarTopPadding = if (isFullscreen) {
        maxOf(cachedTopInsetDp, if (isLandscapeFullscreen) 8.dp else 28.dp) + 4.dp
    } else 6.dp

    val navBarBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val latestGestures by rememberUpdatedState(gestures)
    val gestureModifier = if (isFullscreen && player.isLoaded && player.telemetry.hasVideo) {
        val topProtectedPx = with(density) { (topBarTopPadding + 56.dp).toPx() }
        val bottomProtectedPx = with(density) { (132.dp + navBarBottomDp).toPx() }
        val stepPx = with(density) { 40.dp.toPx() }
        val topStepPx = with(density) { 26.dp.toPx() }
        val touchSlop = viewConfig.touchSlop

        Modifier.pointerInput(topProtectedPx, bottomProtectedPx, stepPx, topStepPx) {
            var lastTapUpAt = 0L
            var lastTapX = 0f
            var pendingSingleTapJob: Job? = null

            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (down.isConsumed) return@awaitEachGesture

                latestOnUserInteraction()
                val g = latestGestures
                val zoneFrac = (g.zonePercent / 100f).coerceIn(0.20f, 0.50f)
                val downPos = down.position
                val ctrlsOpen = latestControlsVisible
                val inProtectedBand = ctrlsOpen &&
                    (downPos.y < topProtectedPx || downPos.y > size.height - bottomProtectedPx)
                val inLeftZone = downPos.x < size.width * zoneFrac
                val inRightZone = downPos.x > size.width * (1f - zoneFrac)
                val inTopZone = downPos.y < size.height * zoneFrac
                val inBottomZone = downPos.y > size.height * (1f - zoneFrac)
                val isLowerHoldZone = !inProtectedBand && g.bottomHoldSpeedEnabled && inBottomZone

                var mode = ActiveTouchGesture.NONE
                var savedUserSpeed = latestPlayer.playbackSpeed
                var topAnchorSpeed = latestPlayer.playbackSpeed
                var lastAppliedTopSpeed = latestPlayer.playbackSpeed
                var lastAppliedHoldSpeed = g.bottomHoldBaseSpeed
                var holdAnchorX = downPos.x
                var latestX = downPos.x
                var releasedCleanly = false

                val baselineBrightness = latestGestureBrightness ?: run {
                    val sys = runCatching {
                        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
                    }.getOrDefault(128)
                    (sys / 255f).coerceIn(0.01f, 1f)
                }
                val baselineVol = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                var lastAppliedVol = baselineVol

                val holdJob: Job? = if (isLowerHoldZone) {
                    scope.launch {
                        delay(380L)
                        if (mode == ActiveTouchGesture.NONE) {
                            mode = ActiveTouchGesture.HOLD_SPEED
                            savedUserSpeed = latestPlayer.playbackSpeed
                            val base = g.bottomHoldBaseSpeed.coerceIn(HoldSpeedSwipeCalculator.MIN_SPEED, HoldSpeedSwipeCalculator.MAX_SPEED)
                            lastAppliedHoldSpeed = base
                            holdAnchorX = latestX
                            playerEngine.setPlaybackSpeed(base)
                            hudHideJob?.cancel()
                            hudState = FullscreenHudState(
                                kind = FullscreenHudKind.SPEED,
                                label = String.format(Locale.US, "%.2f×", base),
                                fraction = (base - 0.25f) / 3.75f
                            )
                        }
                    }
                } else null

                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                        if (change == null || !change.pressed) {
                            releasedCleanly = true
                            holdJob?.cancel()
                            when (mode) {
                                ActiveTouchGesture.HOLD_SPEED -> {
                                    playerEngine.setPlaybackSpeed(savedUserSpeed)
                                    hudHideJob?.cancel()
                                    hudHideJob = scope.launch {
                                        delay(350L)
                                        hudState = null
                                    }
                                }
                                ActiveTouchGesture.TOP_SPEED, ActiveTouchGesture.BRIGHTNESS, ActiveTouchGesture.VOLUME -> {
                                    hudHideJob?.cancel()
                                    hudHideJob = scope.launch {
                                        delay(900L)
                                        hudState = null
                                    }
                                }
                                ActiveTouchGesture.NONE -> {
                                    if (change != null && !change.isConsumed) {
                                        val now = SystemClock.uptimeMillis()
                                        if (now - lastTapUpAt <= 270L && abs(downPos.x - lastTapX) < 200f) {
                                            pendingSingleTapJob?.cancel()
                                            lastTapUpAt = 0L
                                            if (downPos.x < size.width / 2f) {
                                                playerEngine.skipBy(-5_000L)
                                                triggerSeekFlash(SeekFlashSide.LEFT)
                                            } else {
                                                playerEngine.skipBy(5_000L)
                                                triggerSeekFlash(SeekFlashSide.RIGHT)
                                            }
                                        } else {
                                            lastTapUpAt = now
                                            lastTapX = downPos.x
                                            pendingSingleTapJob?.cancel()
                                            pendingSingleTapJob = scope.launch {
                                                delay(275L)
                                                latestOnToggleControls()
                                            }
                                        }
                                    }
                                }
                            }
                            break
                        }

                        if (change.isConsumed && mode == ActiveTouchGesture.NONE) {
                            holdJob?.cancel()
                            continue
                        }

                        latestX = change.position.x
                        val dx = change.position.x - downPos.x
                        val dy = change.position.y - downPos.y

                        if (mode == ActiveTouchGesture.HOLD_SPEED) {
                            change.consume()
                            val holdDx = change.position.x - holdAnchorX
                            val steps = (holdDx / stepPx).roundToInt()
                            val raw = g.bottomHoldBaseSpeed + steps * g.bottomHoldSwipeStep
                            val nextSpeed = ((raw * 20f).roundToInt() / 20f)
                                .coerceIn(HoldSpeedSwipeCalculator.MIN_SPEED, HoldSpeedSwipeCalculator.MAX_SPEED)
                            if (abs(nextSpeed - lastAppliedHoldSpeed) >= 0.001f) {
                                lastAppliedHoldSpeed = nextSpeed
                                playerEngine.setPlaybackSpeed(nextSpeed)
                            }
                            hudHideJob?.cancel()
                            hudState = FullscreenHudState(
                                kind = FullscreenHudKind.SPEED,
                                label = String.format(Locale.US, "%.2f×", nextSpeed),
                                fraction = (nextSpeed - 0.25f) / 3.75f
                            )
                        } else if (mode == ActiveTouchGesture.TOP_SPEED) {
                            change.consume()
                            val steps = (dx / topStepPx).roundToInt()
                            val raw = topAnchorSpeed + steps * g.topSpeedStep
                            val nextSpeed = ((raw * 20f).roundToInt() / 20f)
                                .coerceIn(HoldSpeedSwipeCalculator.MIN_SPEED, HoldSpeedSwipeCalculator.MAX_SPEED)
                            if (abs(nextSpeed - lastAppliedTopSpeed) >= 0.001f) {
                                lastAppliedTopSpeed = nextSpeed
                                playerEngine.setPlaybackSpeed(nextSpeed)
                            }
                            hudHideJob?.cancel()
                            hudState = FullscreenHudState(
                                kind = FullscreenHudKind.SPEED,
                                label = String.format(Locale.US, "%.2f×", nextSpeed),
                                fraction = (nextSpeed - 0.25f) / 3.75f
                            )
                        } else if (mode == ActiveTouchGesture.NONE) {
                            if (abs(dy) > touchSlop && abs(dy) > abs(dx) * 1.15f && !inProtectedBand) {
                                if (inLeftZone && g.brightnessEnabled) {
                                    holdJob?.cancel()
                                    mode = ActiveTouchGesture.BRIGHTNESS
                                    change.consume()
                                } else if (inRightZone && g.volumeEnabled) {
                                    holdJob?.cancel()
                                    mode = ActiveTouchGesture.VOLUME
                                    change.consume()
                                }
                            } else if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.15f && !inProtectedBand) {
                                holdJob?.cancel()
                                if (inTopZone && g.topSpeedSwipeEnabled) {
                                    mode = ActiveTouchGesture.TOP_SPEED
                                    topAnchorSpeed = latestPlayer.playbackSpeed
                                    lastAppliedTopSpeed = topAnchorSpeed
                                    change.consume()
                                }
                            }
                        }

                        if (mode == ActiveTouchGesture.BRIGHTNESS) {
                            change.consume()
                            val span = (size.height * 0.55f).coerceAtLeast(180f)
                            val target = (baselineBrightness + (downPos.y - change.position.y) / span)
                                .coerceIn(0.01f, 1.0f)
                            latestOnBrightnessChange(target)
                            val pct = (target * 100f).roundToInt().coerceIn(1, 100)
                            hudHideJob?.cancel()
                            hudState = FullscreenHudState(
                                kind = FullscreenHudKind.BRIGHTNESS,
                                label = "$pct%",
                                fraction = target
                            )
                        } else if (mode == ActiveTouchGesture.VOLUME) {
                            change.consume()
                            val am = audioManager
                            if (am != null) {
                                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                val minVol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                    am.getStreamMinVolume(AudioManager.STREAM_MUSIC)
                                } else 0
                                val span = (size.height * 0.55f).coerceAtLeast(180f)
                                val delta = ((downPos.y - change.position.y) / span) * (maxVol - minVol)
                                val targetVol = (baselineVol + delta).roundToInt().coerceIn(minVol, maxVol)
                                if (targetVol != lastAppliedVol) {
                                    am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                    lastAppliedVol = targetVol
                                }
                                val frac = ((targetVol - minVol).toFloat() / (maxVol - minVol).coerceAtLeast(1))
                                    .coerceIn(0f, 1f)
                                val pct = (frac * 100f).roundToInt().coerceIn(0, 100)
                                hudHideJob?.cancel()
                                hudState = FullscreenHudState(
                                    kind = FullscreenHudKind.VOLUME,
                                    label = "$pct%",
                                    fraction = frac
                                )
                            }
                        }
                    }
                } finally {
                    holdJob?.cancel()
                    if (!releasedCleanly && mode == ActiveTouchGesture.HOLD_SPEED) {
                        playerEngine.setPlaybackSpeed(savedUserSpeed)
                        hudState = null
                    }
                }
            }
        }
    } else {
        Modifier.pointerInput(player.telemetry.hasVideo, player.isLoaded) {
            detectTapGestures(
                onTap = {
                    if (player.isLoaded && player.telemetry.hasVideo) {
                        latestOnToggleControls()
                    }
                }
            )
        }
    }

    Box(
        modifier = modifier
            .background(
                if (isFullscreen || isInPip) {
                    Brush.verticalGradient(listOf(Color.Black, Color.Black))
                } else {
                    Brush.verticalGradient(listOf(themed(Color(0xFF3A2719), Color(0xFF1A1A1A)), themed(Color(0xFF21160E), Color(0xFF111115))))
                }
            )
            .then(gestureModifier)
            .testTag("rust_player_stage")
    ) {
        if (player.isLoaded && player.telemetry.hasVideo) {
            var surfaceViewRef by remember { mutableStateOf<SurfaceView?>(null) }
            val blackBars by playerEngine.blackBars.collectAsState()
            val blackBarState = blackBars[player.mediaKey] ?: BlackBarState()
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val containerWPx = constraints.maxWidth
                val containerHPx = constraints.maxHeight
                val croppedLayout = DecoupledAmbilightPolicy.computeCroppedSurfaceLayout(
                    containerW = containerWPx,
                    containerH = containerHPx,
                    videoW = player.videoWidth,
                    videoH = player.videoHeight,
                    aspectMode = player.aspectMode,
                    ambilightEnabled = ambilightConfig.alEnabled && !isInPip,
                    newUiPlayer = ambilightConfig.newUiPlayer && !isInPip,
                    isFullscreen = isFullscreen && !isInPip,
                    rotationDeg = player.videoRotate,
                    autoCropBlackBars = ambilightConfig.autoCropBlackBars,
                    barState = blackBarState
                )
                val videoRectNorm = AmbilightShaderMath.computeVideoRectNorm(
                    containerW = containerWPx,
                    containerH = containerHPx,
                    surfaceW = croppedLayout.frameW,
                    surfaceH = croppedLayout.frameH
                )

                DecoupledAmbilightBackdrop(
                    surfaceViewProvider = { surfaceViewRef },
                    thumbnailBitmap = thumbBitmap,
                    config = if (isInPip) ambilightConfig.copy(alEnabled = false) else ambilightConfig,
                    savesPower = savesPower,
                    isPlaying = player.isPlaying,
                    hasVideoFrame = player.videoWidth > 0 && player.videoHeight > 0 && hasStarted,
                    videoRectNorm = videoRectNorm,
                    mediaKey = player.mediaKey,
                    barState = BlackBarScanPolicy.mapAxes(blackBarState, player.videoRotate),
                    modifier = Modifier.fillMaxSize()
                )

                CroppedVideoSurface(
                    layout = croppedLayout,
                    cornerRadius = if (isInPip) 0.dp else if (isFullscreen) 12.dp else 10.dp,
                    playerEngine = playerEngine,
                    onSurfaceView = { surfaceViewRef = it },
                    modifier = Modifier.align(Alignment.Center)
                )
            }
        } else if (isLoadingStream) {
            val previewThumbUrl = loadingPreview?.thumbnailUrl?.takeIf { it.startsWith("http", ignoreCase = true) }
                ?: player.thumbnailUrl.takeIf { it.startsWith("http", ignoreCase = true) }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(themed(Color(0xFF1E140D), Color(0xFF0F0F0F)))
                    .testTag("player_loading_stream_indicator"),
                contentAlignment = Alignment.Center
            ) {
                if (previewThumbUrl != null) {
                    AsyncImage(
                        model = previewThumbUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .blur(22.dp)
                    )
                } else if (thumbBitmap != null) {
                    Image(
                        bitmap = thumbBitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .blur(22.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.58f))
                )
                RLogoLoader(Modifier.size(64.dp))
            }
        } else {
            InteractiveWaveformCanvas(
                bars = player.waveformBars.ifEmpty {
                    List(48) { idx -> 0.2f + 0.55f * kotlin.math.abs(kotlin.math.sin(idx * 0.35)).toFloat() }
                },
                progressFraction = {
                    if (player.durationMs > 0L) (livePlayer.value.positionMs.toFloat() / player.durationMs).coerceIn(0f, 1f) else 0f
                },
                loopStartFraction = if (player.durationMs > 0L && player.loopStartMs != null) {
                    (player.loopStartMs.toFloat() / player.durationMs.toFloat()).coerceIn(0f, 1f)
                } else null,
                loopEndFraction = if (player.durationMs > 0L && player.loopEndMs != null) {
                    (player.loopEndMs.toFloat() / player.durationMs.toFloat()).coerceIn(0f, 1f)
                } else null,
                onSeekFraction = { frac ->
                    if (player.durationMs > 0L) {
                        playerEngine.seekTo((frac * player.durationMs).toLong())
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp, vertical = 44.dp)
            )
        }

        // The small window has its own buttons
        if (isInPip) return@Box

        // Double-tap -10s / +10s seek flash badge
        if (isFullscreen && seekFlashSide != null) {
            val isLeft = seekFlashSide == SeekFlashSide.LEFT
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.72f),
                border = FerroGlass.hairline(Color.White.copy(alpha = 0.22f)),
                modifier = Modifier
                    .align(if (isLeft) Alignment.CenterStart else Alignment.CenterEnd)
                    .padding(horizontal = 36.dp)
                    .testTag(if (isLeft) "fs_seek_back_badge" else "fs_seek_fwd_badge")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (isLeft) Icons.Filled.FastRewind else Icons.Filled.FastForward,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = if (isLeft) "-10s" else "+10s",
                        fontFamily = MonoFontFamily,
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Top-centered YoutubeRustAndroid-style Gesture HUD Pill (Brightness / Volume / Hold Speed)
        if (isFullscreen && hudState != null) {
            val hud = hudState!!
            Surface(
                shape = CircleShape,
                color = themed(Color(0xE22C1F16), Color(0xE2121212)),
                border = FerroGlass.hairline(),
                shadowElevation = 10.dp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = maxOf(cachedTopInsetDp, 16.dp) + 12.dp)
                    .testTag("fs_gesture_hud_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = when (hud.kind) {
                            FullscreenHudKind.BRIGHTNESS -> Icons.Filled.WbSunny
                            FullscreenHudKind.VOLUME -> Icons.AutoMirrored.Filled.VolumeUp
                            FullscreenHudKind.SPEED -> Icons.Filled.Speed
                        },
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Box(
                        modifier = Modifier
                            .width(116.dp)
                            .height(3.5.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.28f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(hud.fraction.coerceIn(0.02f, 1f))
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(HudGoldYellow)
                        )
                    }
                    Text(
                        text = hud.label,
                        fontFamily = MonoFontFamily,
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        modifier = Modifier.widthIn(min = 42.dp)
                    )
                }
            }
        }

        // Auto-hiding Cinema controls overlay
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        if (player.isLoaded && player.telemetry.hasVideo) {
                            Color.Black.copy(alpha = 0.34f)
                        } else Color.Transparent
                    )
            ) {
                // Top bar:
                // - In inline mode: Back arrow + engine pill + telemetry gear
                // - In fullscreen mode: NO duplicate top-left FullscreenExit! Cached cutout/status inset padding so never trapped under noti bar.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(
                            start = 10.dp,
                            end = 10.dp,
                            top = topBarTopPadding,
                            bottom = 6.dp
                        ),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!isFullscreen) {
                        IconButton(
                            onClick = onCollapseOrExitFullscreen,
                            modifier = Modifier.testTag("player_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = strings.playerCollapseDesc,
                                tint = Color.White
                            )
                        }
                    } else Row(verticalAlignment = Alignment.CenterVertically) {
                        RMenuButton(
                            sourceLink = sourceLink,
                            isBookmarked = isBookmarked,
                            autoCrop = ambilightConfig.autoCropBlackBars,
                            onInteracted = onControlInteracted,
                            onOpenSource = onOpenSource,
                            onToggleBookmark = onToggleBookmarkStream,
                            onDownload = onDownloadStream,
                            onToggleAutoCrop = onToggleAutoCropBlackBars,
                            onOpenWebSheet = onOpenWebSheet
                        )
                        if (isLandscapeFullscreen) Surface(
                            onClick = {
                                onControlInteracted()
                                onToggleLandscapeFullscreen()
                            },
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.58f),
                            modifier = Modifier.testTag("fs_top_portrait_button")
                        ) {
                            Text(
                                LocalPageStrings.current.portrait,
                                color = Color.White,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                            )
                        }
                    }

                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.58f),
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        val reallyLive = player.isLiveStream && player.durationMs <= 0L
                        val badgeLabel = buildString {
                            if (!player.isLoaded && isLoadingStream) {
                                append(strings.playerLoadingStreamLabel)
                            } else if (reallyLive) {
                                append("LIVE")
                            }
                        }
                        if (badgeLabel.isNotBlank()) {
                            Text(
                                text = badgeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (player.telemetry.hasVideo) {
                            IconButton(
                                onClick = {
                                    onControlInteracted()
                                    onToggleAutoCropBlackBars()
                                },
                                modifier = Modifier.testTag("player_auto_crop_toggle")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Crop,
                                    contentDescription = if (ambilightConfig.autoCropBlackBars) {
                                        LocalPageStrings.current.blackBarsOn
                                    } else {
                                        LocalPageStrings.current.blackBarsOff
                                    },
                                    tint = if (ambilightConfig.autoCropBlackBars) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        Color.White.copy(alpha = 0.55f)
                                    }
                                )
                            }
                        }
                        if (isFullscreen) {
                            if (sleepTimerBadgeText != null) {
                                Surface(
                                    shape = CircleShape,
                                    color = HudGoldYellow.copy(alpha = 0.22f),
                                    border = BorderStroke(0.75.dp, HudGoldYellow.copy(alpha = 0.55f)),
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable {
                                            onControlInteracted()
                                            onOpenSleepTimer()
                                        }
                                        .testTag("fs_sleep_timer_button")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Bedtime,
                                            contentDescription = LocalPageStrings.current.sleepTimer,
                                            tint = HudGoldYellow,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = sleepTimerBadgeText,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = HudGoldYellow,
                                            fontFamily = MonoFontFamily
                                        )
                                    }
                                }
                            } else {
                                IconButton(
                                    onClick = {
                                        onControlInteracted()
                                        onOpenSleepTimer()
                                    },
                                    modifier = Modifier.testTag("fs_sleep_timer_button")
                                ) {
                                    Icon(
                                        imageVector = if (sleepTimerActive) Icons.Filled.Bedtime else Icons.Outlined.Bedtime,
                                        contentDescription = LocalPageStrings.current.sleepTimer,
                                        tint = if (sleepTimerActive) HudGoldYellow else Color.White
                                    )
                                }
                            }
                        }
                        if (isFullscreen) {
                            IconButton(
                                onClick = { onControlInteracted(); onOpenEqSheet() },
                                modifier = Modifier.testTag("fs_equalizer_button")
                            ) {
                                Icon(FerroIcons.Equalizer, LocalPageStrings.current.eqTitle, tint = if (equalizerOn) MaterialTheme.colorScheme.primary else Color.White)
                            }
                        }
                        IconButton(
                            onClick = {
                                onControlInteracted()
                                onToggleTelemetry()
                            },
                            modifier = Modifier.testTag("player_telemetry_gear")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Settings,
                                contentDescription = strings.playerTelemetryDesc,
                                tint = Color.White
                            )
                        }
                    }
                }

                // Centered transport overlay (`⏮ ▶ ⏭`)
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(26.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            onControlInteracted()
                            playerEngine.skipBy(if (isFullscreen) -5_000L else -10_000L)
                        },
                        enabled = player.isLoaded,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.38f))
                    ) {
                        if (isFullscreen) {
                            Text(
                                text = "-5s",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = MonoFontFamily,
                                color = Color.White
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Filled.SkipPrevious,
                                contentDescription = strings.playerSkipBackDesc,
                                tint = Color.White
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            onControlInteracted()
                            if (player.isLoaded) playerEngine.togglePlayPause() else if (!isLoadingStream) onCreateDemoWav()
                        },
                        enabled = player.isLoaded || !isLoadingStream,
                        modifier = Modifier
                            .size(62.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.52f))
                            .testTag("player_play_pause_button")
                    ) {
                        Icon(
                            imageVector = if (player.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (player.isPlaying) strings.pauseAction else strings.playAction,
                            tint = Color.White,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            onControlInteracted()
                            playerEngine.skipBy(if (isFullscreen) 5_000L else 10_000L)
                        },
                        enabled = player.isLoaded,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.38f))
                    ) {
                        if (isFullscreen) {
                            Text(
                                text = "+5s",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = MonoFontFamily,
                                color = Color.White
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Filled.SkipNext,
                                contentDescription = strings.playerSkipForwardDesc,
                                tint = Color.White
                            )
                        }
                    }
                }

                // Bottom timestamps + aspect ratio pill + seek slider + (if Fullscreen) Action Row
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .then(
                            if (isFullscreen) {
                                Modifier
                                    .navigationBarsPadding()
                                    .displayCutoutPadding()
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            } else {
                                Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                            }
                        )
                ) {
                    if (isFullscreen) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = FerroSpace.Sm),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = FerroSpace.Md)
                                    .clickable(enabled = player.isLoaded) {
                                        onControlInteracted()
                                        onEditMetadata()
                                    }
                                    .testTag("fs_edit_metadata"),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                if (player.title.isNotBlank()) {
                                    Text(
                                        text = player.title,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }
                                if (player.description.isNotBlank()) {
                                    Text(
                                        text = player.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White.copy(alpha = 0.82f)
                                    )
                                }
                            }
                            // Square artwork; the link badge shows only when the video has a web source
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(RoundedCornerShape(FerroRadius.Md))
                                    .background(themed(Color(0xFF4B3728), Color(0xFF242424)))
                                    .border(FerroGlass.BorderWidth, FerroGlass.BorderColor, RoundedCornerShape(FerroRadius.Md))
                                    .then(
                                        if (sourceLink != null) {
                                            Modifier
                                                .clickable {
                                                    onControlInteracted()
                                                    if (!onOpenSource(sourceLink)) openSourceLink(context, sourceLink)
                                                }
                                                .testTag("fs_source_link_button")
                                        } else {
                                            Modifier.testTag("fs_thumbnail")
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (thumbBitmap != null) {
                                    Image(
                                        bitmap = thumbBitmap.asImageBitmap(),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else if (player.thumbnailUrl.startsWith("http")) {
                                    AsyncImage(
                                        model = player.thumbnailUrl,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else if (sourceLink == null) {
                                    Icon(
                                        imageVector = Icons.Outlined.Videocam,
                                        contentDescription = null,
                                        tint = Color.White.copy(alpha = 0.8f),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                if (sourceLink != null) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.55f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Link,
                                            contentDescription = strings.playerOpenSourceLinkDesc,
                                            tint = Color.White,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        // Inline: timestamp + fullscreen icon tucked close above progress bar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(30.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom
                        ) {
                            LiveText(
                                text = { "${CutRangeValidator.formatTimestamp(shownMs())} / ${CutRangeValidator.formatTimestamp(player.durationMs)}" },
                                fontFamily = MonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                modifier = Modifier.padding(bottom = 2.dp)
                            )
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clickable {
                                        onControlInteracted()
                                        onToggleFullscreen()
                                    }
                                    .testTag("player_fullscreen_button"),
                                contentAlignment = Alignment.BottomEnd
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Fullscreen,
                                    contentDescription = strings.playerFullscreenDesc,
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }

                    // Decided once each time the controls come up: the count never pops in under the finger
                    val showCountdown = remember(player.sourceUrl, isFullscreen) {
                        isFullscreen && player.durationMs - playerEngine.state.value.positionMs in 1L until 3_600_000L
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LiveSlider(
                            value = { if (player.durationMs > 0L) shownMs().toFloat() else 0f },
                            onValueChange = {
                                onControlInteracted()
                                scrubMs = it.toLong()
                            },
                            onValueChangeFinished = {
                                scrubMs?.let(playerEngine::seekTo)
                                scrubMs = null
                            },
                            valueRange = 0f..player.durationMs.coerceAtLeast(1L).toFloat(),
                            enabled = player.isLoaded,
                            modifier = Modifier.weight(1f)
                        )
                        if (showCountdown) {
                            LiveText(
                                text = { "-" + CutRangeValidator.formatTimestamp((player.durationMs - shownMs()).coerceAtLeast(0L)) },
                                fontFamily = MonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                modifier = Modifier.padding(start = FerroSpace.Sm).testTag("fs_countdown")
                            )
                        }
                    }

                    // Fullscreen Bottom Row: time pill (left) + icon-only circular action buttons (right)
                    if (isFullscreen) {
                        Spacer(modifier = Modifier.height(FerroSpace.Xs))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.56f),
                                border = FerroGlass.hairline()
                            ) {
                                LiveText(
                                    text = { "${CutRangeValidator.formatTimestamp(shownMs())} / ${CutRangeValidator.formatTimestamp(player.durationMs)}" },
                                    fontFamily = MonoFontFamily,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = FerroSpace.Md, vertical = 6.dp)
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .padding(start = FerroSpace.Sm)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(FerroSpace.Sm),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                FullscreenIconCircle(
                                    icon = if (isBookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                                    contentDescription = if (isBookmarked) strings.playerBookmarkSaved else strings.playerBookmarkSave,
                                    filled = isBookmarked,
                                    testTag = "fs_bookmark_button",
                                    onClick = {
                                        onControlInteracted()
                                        onToggleBookmarkStream()
                                    }
                                )
                                if (player.isLiveStream && player.sourceUrl.startsWith("http", ignoreCase = true)) {
                                    FullscreenIconCircle(
                                        icon = Icons.Filled.Download,
                                        contentDescription = strings.streamDownloadAction,
                                        testTag = "fs_download_button",
                                        onClick = {
                                            onControlInteracted()
                                            onDownloadStream()
                                        }
                                    )
                                }
                                FullscreenIconCircle(
                                    icon = FerroIcons.Rotate,
                                    contentDescription = LocalPageStrings.current.rotate,
                                    testTag = "fs_rotate_video_button",
                                    onClick = {
                                        onControlInteracted()
                                        onRotateClockwise()
                                    }
                                )
                                if (canOpenVideoEditor) {
                                    FullscreenIconCircle(
                                        icon = Icons.Filled.ContentCut,
                                        contentDescription = LocalPageStrings.current.editVideo,
                                        testTag = "fs_editor_button",
                                        onClick = {
                                            onControlInteracted()
                                            onOpenEditor()
                                        }
                                    )
                                }
                                FullscreenIconCircle(
                                    icon = Icons.Filled.FullscreenExit,
                                    contentDescription = strings.playerExitFullscreenDesc,
                                    testTag = "fs_exit_button",
                                    onClick = onToggleFullscreen
                                )
                            }
                        }
                    }
                }
            }
        }

        // Sits just under the picture while a wide video is held upright
        if (isFullscreen && !isLandscapeFullscreen && isHorizontalVideo && !BlackBarScanPolicy.isQuarterTurn(player.videoRotate)) {
            val halfPicture = LocalConfiguration.current.screenWidthDp.dp * player.videoHeight / player.videoWidth / 2
            AnimatedVisibility(
                visible = controlsVisible,
                modifier = Modifier.align(Alignment.Center).offset(y = halfPicture + 28.dp),
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Surface(
                    onClick = { onControlInteracted(); onToggleLandscapeFullscreen() },
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.58f),
                    modifier = Modifier.testTag("fs_landscape_button")
                ) {
                    Text(
                        LocalPageStrings.current.landscape,
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }
}

/** The native video surface at its full size, clipped to the part left after hiding black bars. */
@Composable
private fun CroppedVideoSurface(
    layout: CroppedSurfaceLayout,
    cornerRadius: Dp,
    playerEngine: FerroPlayerEngine,
    onSurfaceView: (SurfaceView) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val cornerRadiusPx = with(density) { cornerRadius.toPx() }
    Box(
        modifier = modifier.size(
            width = with(density) { layout.frameW.toDp() },
            height = with(density) { layout.frameH.toDp() }
        ),
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    clipToOutline = true
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            playerEngine.attachVideoSurface(holder)
                        }

                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
                            playerEngine.updateVideoSurfaceSize(w, h)
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            playerEngine.detachVideoSurface(holder)
                        }
                    })
                }
            },
            update = { sv ->
                onSurfaceView(sv)
                sv.outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        val left = ((view.width - layout.frameW) / 2).coerceAtLeast(0)
                        val top = ((view.height - layout.frameH) / 2).coerceAtLeast(0)
                        val right = (left + layout.frameW).coerceAtMost(view.width)
                        val bottom = (top + layout.frameH).coerceAtMost(view.height)
                        outline.setRoundRect(left, top, right, bottom, cornerRadiusPx)
                    }
                }
                sv.invalidateOutline()
            },
            modifier = Modifier
                .requiredSize(
                    width = with(density) { layout.surfaceW.toDp() },
                    height = with(density) { layout.surfaceH.toDp() }
                )
                .testTag("ferro_video_surface_view")
        )
    }
}

@Composable
private fun FullscreenIconCircle(
    icon: ImageVector,
    contentDescription: String,
    testTag: String,
    filled: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = themed(Color(0x66453226), FerroGlass.TintPill),
        border = FerroGlass.hairline(),
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (filled) Color.White else Color.White.copy(alpha = 0.92f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun PlayerSettingsGlassOverlay(
    player: PlayerUiState,
    thumbBitmap: Bitmap?,
    ambilightEnabled: Boolean,
    hazeState: HazeState,
    topPadding: Dp,
    useCutoutPadding: Boolean,
    onDismiss: () -> Unit,
    onOpenQuality: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenAmbilight: () -> Unit,
    onCycleAspect: () -> Unit
) {
    val strings = LocalFerroStrings.current
    val activeQualityLabel = remember(player.availableFormats, player.activeFormatId, player.videoHeight) {
        val active = player.availableFormats.firstOrNull { it.formatId == player.activeFormatId }
        when {
            active?.height != null && active.height > 0 -> "${active.height}p"
            player.videoHeight > 0 -> "${player.videoHeight}p"
            else -> strings.playerQualityAuto
        }
    }
    val thumbUrl = player.thumbnailUrl.takeIf { it.startsWith("http", ignoreCase = true) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .testTag("player_settings_scrim")
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .then(if (useCutoutPadding) Modifier.displayCutoutPadding() else Modifier)
                .padding(top = topPadding, end = FerroSpace.ScreenHorizontal)
                .widthIn(min = 216.dp, max = 256.dp)
                .shadow(18.dp, FerroRadius.LgShape)
                .clip(FerroRadius.LgShape)
                .ferroGlass(hazeState, surface = themed(Color(0xFF33251B), Color(0xFF141414)))
                .border(
                    width = 0.75.dp,
                    brush = Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = 0.34f),
                            Color.White.copy(alpha = 0.08f)
                        )
                    ),
                    shape = FerroRadius.LgShape
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .testTag("player_settings_menu")
        ) {
            // Internal frosted diffused backdrop so glass reads richly even over hardware SurfaceView video
            if (thumbBitmap != null) {
                Image(
                    bitmap = thumbBitmap.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .matchParentSize()
                        .alpha(0.28f)
                        .blur(32.dp)
                )
            } else if (thumbUrl != null) {
                AsyncImage(
                    model = thumbUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .matchParentSize()
                        .alpha(0.28f)
                        .blur(32.dp)
                )
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                themed(Color(0xC24B3728), Color(0xC2242424)),
                                themed(Color(0xD633251B), Color(0xD6141414))
                            )
                        )
                    )
            )
            Column(
                modifier = Modifier.padding(horizontal = FerroSpace.Lg, vertical = FerroSpace.Md),
                verticalArrangement = Arrangement.spacedBy(FerroSpace.Lg)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenQuality),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(LocalPageStrings.current.quality, style = MaterialTheme.typography.bodyMedium, color = Color.White)
                    Text("$activeQualityLabel ›", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.72f))
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenSpeed),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(LocalPageStrings.current.playbackSpeed, style = MaterialTheme.typography.bodyMedium, color = Color.White)
                    Text("${String.format(Locale.US, "%.2f", player.playbackSpeed)}× ›", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.72f))
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenAmbilight),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Ambient Light", style = MaterialTheme.typography.bodyMedium, color = Color.White)
                    Text(
                        if (ambilightEnabled) LocalPageStrings.current.on else LocalPageStrings.current.off,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (ambilightEnabled) EmeraldSuccess else Color.White.copy(alpha = 0.58f)
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onCycleAspect),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(LocalPageStrings.current.frameMode, style = MaterialTheme.typography.bodyMedium, color = Color.White)
                    Text(strings.aspectModeLabel(player.aspectMode), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.72f))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpeedPickerBottomSheet(
    visible: Boolean,
    currentSpeed: Float,
    onDismiss: () -> Unit,
    onSpeedChange: (Float) -> Unit
) {
    if (!visible) return
    val strings = LocalFerroStrings.current
    val presets = remember { listOf(0.50f, 0.75f, 1.00f, 1.25f, 1.50f, 2.00f, 3.00f, 4.00f) }

    FerroSheet("speed", onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 8.dp)
                .testTag("speed_picker_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.playerSpeedSheetTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = { onSpeedChange(1.00f) }) {
                    Text(strings.playerSpeedReset, color = MaterialTheme.colorScheme.primary)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        onSpeedChange(
                            HoldSpeedSwipeCalculator.snapPickerSpeed(currentSpeed - HoldSpeedSwipeCalculator.PICKER_STEP)
                        )
                    },
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(themed(BrownSurfaceHigh, ObsidianSurfaceHigh))
                ) {
                    Icon(Icons.Filled.Remove, contentDescription = "-0.05x")
                }
                Text(
                    text = String.format(Locale.US, "%.2f×", currentSpeed),
                    fontFamily = MonoFontFamily,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
                IconButton(
                    onClick = {
                        onSpeedChange(
                            HoldSpeedSwipeCalculator.snapPickerSpeed(currentSpeed + HoldSpeedSwipeCalculator.PICKER_STEP)
                        )
                    },
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(themed(BrownSurfaceHigh, ObsidianSurfaceHigh))
                ) {
                    Icon(Icons.Filled.Add, contentDescription = "+0.05x")
                }
            }

            FerroRoundedSlider(
                value = currentSpeed.coerceIn(HoldSpeedSwipeCalculator.MIN_SPEED, HoldSpeedSwipeCalculator.MAX_SPEED),
                onValueChange = { raw ->
                    onSpeedChange(HoldSpeedSwipeCalculator.snapPickerSpeed(raw))
                },
                valueRange = HoldSpeedSwipeCalculator.MIN_SPEED..HoldSpeedSwipeCalculator.MAX_SPEED
            )

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(presets) { preset ->
                    FilterChip(
                        selected = abs(currentSpeed - preset) < 0.01f,
                        onClick = { onSpeedChange(preset) },
                        label = {
                            Text(
                                text = String.format(Locale.US, "%.2f×", preset),
                                fontFamily = MonoFontFamily
                            )
                        }
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

private fun playingNowLabel(player: PlayerUiState): String = if (player.videoWidth > 0 && player.videoHeight > 0) {
    "${player.videoWidth}×${player.videoHeight} • ${player.telemetry.codecLabel}"
} else {
    player.telemetry.codecLabel
}

/** Takes no [PlayerUiState]: that changes five times a second with the position, and the sheet was redrawn each time. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QualityPickerBottomSheet(
    visible: Boolean,
    page: String,
    formats: List<ParsedYtDlpFormat>,
    activeFormatId: String?,
    aspectMode: VideoAspectMode,
    playingNow: String,
    onDismiss: () -> Unit,
    onSelectFormat: (ParsedYtDlpFormat) -> Unit,
    autoQuality: Boolean,
    onAuto: () -> Unit,
    onCycleAspectMode: () -> Unit
) {
    if (!visible) return
    val strings = LocalFerroStrings.current

    FerroSheet("quality on $page", onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 8.dp)
                .testTag("quality_picker_sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.playerQualitySheetTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                FilterChip(
                    selected = true,
                    onClick = onCycleAspectMode,
                    label = { Text(strings.aspectModeLabel(aspectMode)) }
                )
            }

            if (formats.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = themed(BrownSurfaceHigh, ObsidianSurfaceHigh),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = playingNow,
                            fontFamily = MonoFontFamily,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = strings.playerQualityNoFormats,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                val list = rememberLazyListState()
                LazyColumn(
                    state = list,
                    modifier = Modifier
                        .sheetList(list)
                        .fillMaxWidth()
                        .height(280.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // The list is sorted best first
                    item(key = "highest") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = autoQuality,
                                onClick = onAuto,
                                label = { Text(LocalPageStrings.current.qualityAuto) },
                                modifier = Modifier.testTag("quality_auto")
                            )
                            FilterChip(
                                selected = !autoQuality && activeFormatId == formats.first().formatId,
                                onClick = { onSelectFormat(formats.first()) },
                                label = { Text(LocalPageStrings.current.qualityHighest) },
                                modifier = Modifier.testTag("quality_highest")
                            )
                        }
                    }
                    items(formats.distinctBy { it.formatId }, key = { "format_${it.formatId}" }) { fmt ->
                        val isSelected = fmt.formatId == activeFormatId
                        Surface(
                            shape = FerroRadius.MdShape,
                            color = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else themed(BrownSurfaceHigh, ObsidianSurfaceHigh),
                            border = FerroGlass.hairline(
                                if (isSelected) MaterialTheme.colorScheme.primary else FerroGlass.BorderColor
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onSelectFormat(fmt) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = fmt.displayLabel,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    val detail = buildString {
                                        if (fmt.vcodec != "none") append(fmt.vcodec.substringBefore('.').uppercase())
                                        if (fmt.fps != null && fmt.fps > 0) {
                                            if (isNotEmpty()) append(" • ")
                                            append("${fmt.fps.toInt()}fps")
                                        }
                                        if (fmt.tbr != null && fmt.tbr > 0) {
                                            if (isNotEmpty()) append(" • ")
                                            append("${fmt.tbr.toInt()} kbps")
                                        }
                                    }
                                    if (detail.isNotBlank()) {
                                        Text(
                                            text = detail,
                                            fontFamily = MonoFontFamily,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun InteractiveWaveformCanvas(
    bars: List<Float>,
    progressFraction: () -> Float,
    loopStartFraction: Float?,
    loopEndFraction: Float?,
    onSeekFraction: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val played = MaterialTheme.colorScheme.primary
    Canvas(
        modifier = modifier.pointerInput(bars) {
            detectTapGestures { offset ->
                val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                onSeekFraction(frac)
            }
        }
    ) {
        val progress = progressFraction()
        val count = bars.size.coerceAtLeast(1)
        val slotWidth = size.width / count
        val barWidth = (slotWidth * 0.58f).coerceAtLeast(3f)
        val centerY = size.height / 2f

        if (loopStartFraction != null && loopEndFraction != null && loopEndFraction > loopStartFraction) {
            val leftX = size.width * loopStartFraction
            val rightX = size.width * loopEndFraction
            drawRoundRect(
                color = played.copy(alpha = 0.18f),
                topLeft = Offset(leftX, 4f),
                size = Size((rightX - leftX).coerceAtLeast(4f), size.height - 8f),
                cornerRadius = CornerRadius(12f, 12f)
            )
        }

        bars.forEachIndexed { idx, amp ->
            val fraction = idx.toFloat() / count.toFloat()
            val barHeight = (amp.coerceIn(0.1f, 1f) * size.height * 0.85f).coerceAtLeast(10f)
            val x = idx * slotWidth + (slotWidth - barWidth) / 2f
            val color = when {
                fraction <= progress -> played
                loopStartFraction != null && loopEndFraction != null &&
                    fraction in loopStartFraction..loopEndFraction -> AmberScheduled.copy(alpha = 0.7f)
                else -> Color.White.copy(alpha = 0.24f)
            }
            drawRoundRect(
                color = color,
                topLeft = Offset(x, centerY - barHeight / 2f),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

@Composable
private fun SleepTimerGlassDialog(
    isActive: Boolean,
    isEndOfVideo: Boolean,
    remainingSec: Long?,
    onDismiss: () -> Unit,
    onSelectMinutes: (Long) -> Unit,
    onSelectEndOfVideo: () -> Unit,
    onCancelTimer: () -> Unit
) {
    val presetMinutes = listOf(15L, 30L, 45L, 60L, 90L)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.56f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .testTag("fs_sleep_timer_dialog"),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = FerroRadius.LgShape,
            color = themed(Color(0xE833251B), Color(0xE8141414)),
            border = FerroGlass.hairline(),
            shadowElevation = 20.dp,
            modifier = Modifier
                .widthIn(min = 272.dp, max = 324.dp)
                .padding(horizontal = 20.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Bedtime,
                        contentDescription = null,
                        tint = HudGoldYellow,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = LocalPageStrings.current.sleepTimer,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold
                        )
                        val subtitle = when {
                            isActive && isEndOfVideo -> LocalPageStrings.current.sleepAtEnd
                            isActive && remainingSec != null -> {
                                val mm = remainingSec / 60L
                                val ss = remainingSec % 60L
                                LocalPageStrings.current.timeLeft(String.format(Locale.US, "%02d:%02d", mm, ss))
                            }
                            else -> LocalPageStrings.current.sleepAuto
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isActive) HudGoldYellow else Color.White.copy(alpha = 0.7f)
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val rows = listOf(
                        listOf(presetMinutes[0], presetMinutes[1]),
                        listOf(presetMinutes[2], presetMinutes[3]),
                        listOf(presetMinutes[4], -1L)
                    )
                    rows.forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            pair.forEach { value ->
                                val isEnd = value == -1L
                                val label = if (isEnd) LocalPageStrings.current.endOfThisVideo else LocalPageStrings.current.minutes(value)
                                Surface(
                                    shape = FerroRadius.MdShape,
                                    color = if (isEnd && isActive && isEndOfVideo) {
                                        HudGoldYellow.copy(alpha = 0.2f)
                                    } else {
                                        Color.White.copy(alpha = 0.08f)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(FerroRadius.MdShape)
                                        .clickable {
                                            if (isEnd) onSelectEndOfVideo() else onSelectMinutes(value)
                                        }
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (isEnd && isActive && isEndOfVideo) HudGoldYellow else Color.White,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (isActive) {
                    TextButton(
                        onClick = onCancelTimer,
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text(
                            text = LocalPageStrings.current.sleepOff,
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StillWatchingGlassDialog(
    dontRemindChecked: Boolean,
    onDontRemindCheckedChange: (Boolean) -> Unit,
    onContinueWatching: () -> Unit,
    onPause: () -> Unit,
    onTimeoutPauseAndSleep: () -> Unit
) {
    var countdownSec by remember { mutableIntStateOf(60) }
    LaunchedEffect(Unit) {
        while (countdownSec > 0) {
            delay(1_000L)
            countdownSec -= 1
        }
        onTimeoutPauseAndSleep()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f))
            .testTag("fs_still_watching_dialog"),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = FerroRadius.LgShape,
            color = themed(Color(0xEC33251B), Color(0xEC141414)),
            border = FerroGlass.hairline(),
            shadowElevation = 20.dp,
            modifier = Modifier
                .widthIn(min = 280.dp, max = 336.dp)
                .padding(horizontal = 20.dp)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = LocalPageStrings.current.stillWatching,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = LocalPageStrings.current.stillWatchingBody(countdownSec.toString()),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.8f)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(FerroRadius.SmShape)
                        .clickable { onDontRemindCheckedChange(!dontRemindChecked) }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = dontRemindChecked,
                        onCheckedChange = onDontRemindCheckedChange,
                        colors = CheckboxDefaults.colors(
                            checkedColor = MaterialTheme.colorScheme.primary,
                            uncheckedColor = Color.White.copy(alpha = 0.6f),
                            checkmarkColor = Color.White
                        )
                    )
                    Text(
                        text = LocalPageStrings.current.dontRemind,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.9f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onPause,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = LocalPageStrings.current.pause,
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                    Button(
                        onClick = onContinueWatching,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = LocalPageStrings.current.keepWatching,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

