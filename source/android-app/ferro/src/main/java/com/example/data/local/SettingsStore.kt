package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.HqHost
import com.example.data.model.AmbilightConfig
import com.example.data.model.AudioEffects
import com.example.data.model.EqualizerConfig
import com.example.data.model.PowerMode
import com.example.data.model.YtDlpChannel
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import com.example.data.model.VideoEffect
import kotlinx.coroutines.flow.combine

private val Context.ferroDataStore: DataStore<Preferences> by preferencesDataStore(name = "ferrodl_settings")

data class GestureSettings(
    val zonePercent: Int = 35,
    val brightnessEnabled: Boolean = true,
    val volumeEnabled: Boolean = true,
    val topSpeedSwipeEnabled: Boolean = true,
    val topSpeedStep: Float = 0.05f,
    val bottomHoldSpeedEnabled: Boolean = true,
    val bottomHoldBaseSpeed: Float = 2.0f,
    val bottomHoldSwipeStep: Float = 0.5f
) {
    fun clamped(): GestureSettings = copy(
        zonePercent = zonePercent.coerceIn(20, 50),
        topSpeedStep = topSpeedStep.coerceIn(0.05f, 0.50f),
        bottomHoldBaseSpeed = bottomHoldBaseSpeed.coerceIn(1.25f, 4.0f),
        bottomHoldSwipeStep = bottomHoldSwipeStep.coerceIn(0.10f, 1.0f)
    )
}

/** The quality a stream opens in. [sort] is yt-dlp's: the best at or under that height. AUTO then follows [com.example.core.AutoQuality]. */
enum class StreamQuality(val sort: String) {
    AUTO("res"),
    // Then the highest bitrate, but never at the price of the original language (dubbed sound) or of plain sound (DRC)
    HIGHEST("res,fps,lang,quality,vbr,acodec,br"),
    P1080("res:1080"),
    P720("res:720"),
    P480("res:480"),
    P360("res:360")
}

data class AppSettings(
    val defaultThreads: Int = 4,
    val maxConcurrentDownloads: Int = 2,
    val speedLimitKbps: Int = 0,
    val ytDlpChannel: YtDlpChannel = YtDlpChannel.STABLE,
    val autoCheckYtDlp: Boolean = true,
    val trackedYtDlpTag: String = "",
    val themeMode: ThemeMode = ThemeMode.CINEMA_DARK,
    val dynamicColor: Boolean = false,
    val powerMode: PowerMode = PowerMode.AUTO,
    val appLanguage: String = "vi",
    val ambilight: AmbilightConfig = AmbilightConfig(),
    val gestures: GestureSettings = GestureSettings(),
    val equalizer: EqualizerConfig = EqualizerConfig(),
    val stillWatchingReminderEnabled: Boolean = true,
    val streamQuality: StreamQuality = StreamQuality.HIGHEST,
    val videoEffect: VideoEffect = VideoEffect.OFF,
    /** A playing video goes on as sound when the phone's screen goes off. */
    val backgroundPlay: Boolean = true,
    /** On battery, the unseen picture is dropped after a minute; while charging it is kept. */
    val backgroundSaveMode: Boolean = true
)

class SettingsStore(private val context: Context) {
    private object Keys {
        val DEFAULT_THREADS = intPreferencesKey("default_threads")
        val MAX_CONCURRENT = intPreferencesKey("max_concurrent")
        val SPEED_LIMIT_KBPS = intPreferencesKey("speed_limit_kbps")
        val YTDLP_CHANNEL = stringPreferencesKey("ytdlp_channel")
        val AUTO_CHECK_YTDLP = booleanPreferencesKey("auto_check_ytdlp")
        val TRACKED_YTDLP_TAG = stringPreferencesKey("tracked_ytdlp_tag")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val POWER_MODE = stringPreferencesKey("power_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")

        val AL_ENABLED = booleanPreferencesKey("al_enabled")
        val AL_SAVE_MODE = booleanPreferencesKey("al_save_mode")
        val AUTO_CROP_BLACK_BARS = booleanPreferencesKey("auto_crop_black_bars")
        val NEW_UI_PLAYER = booleanPreferencesKey("new_ui_player")
        val VIDEO_SHADOW_SIZE = intPreferencesKey("video_shadow_size")
        val VIDEO_SHADOW_OPACITY = intPreferencesKey("video_shadow_opacity")
        val AL_BLUR = intPreferencesKey("al_blur")
        val AL_EDGE = intPreferencesKey("al_edge")
        val AL_SPREAD = intPreferencesKey("al_spread")
        val AL_SPREAD_FADE_START = intPreferencesKey("al_spread_fade_start")
        val AL_SPREAD_FADE_CURVE = intPreferencesKey("al_spread_fade_curve")
        val AL_FRAME_FADING = intPreferencesKey("al_frame_fading")
        val AL_FLICKER_REDUCTION = intPreferencesKey("al_flicker_reduction")
        val AL_FRAME_BLENDING = booleanPreferencesKey("al_frame_blending")
        val AL_FRAME_BLENDING_SMOOTHNESS = intPreferencesKey("al_frame_blending_smoothness")
        val AL_DIR_TOP = booleanPreferencesKey("al_dir_top")
        val AL_DIR_RIGHT = booleanPreferencesKey("al_dir_right")
        val AL_DIR_BOTTOM = booleanPreferencesKey("al_dir_bottom")
        val AL_DIR_LEFT = booleanPreferencesKey("al_dir_left")
        val AL_BRIGHTNESS = intPreferencesKey("al_brightness")
        val AL_CONTRAST = intPreferencesKey("al_contrast")
        val AL_VIBRANCE = intPreferencesKey("al_vibrance")
        val AL_SATURATION = intPreferencesKey("al_saturation")
        val AL_FPS_LIMIT = intPreferencesKey("al_fps_limit")
        val AL_ENERGY_SAVER = booleanPreferencesKey("al_energy_saver")
        val AL_DEBANDING = intPreferencesKey("al_debanding")

        val GESTURE_ZONE_PERCENT = intPreferencesKey("gesture_zone_percent")
        val GESTURE_BRIGHTNESS_ENABLED = booleanPreferencesKey("gesture_brightness_enabled")
        val GESTURE_VOLUME_ENABLED = booleanPreferencesKey("gesture_volume_enabled")
        val GESTURE_TOP_SPEED_ENABLED = booleanPreferencesKey("gesture_top_speed_enabled")
        val GESTURE_TOP_SPEED_STEP = floatPreferencesKey("gesture_top_speed_step")
        val GESTURE_BOTTOM_HOLD_ENABLED = booleanPreferencesKey("gesture_bottom_hold_enabled")
        val GESTURE_BOTTOM_HOLD_BASE = floatPreferencesKey("gesture_bottom_hold_base")
        val GESTURE_BOTTOM_HOLD_STEP = floatPreferencesKey("gesture_bottom_hold_step")
        val EQ_ENABLED = booleanPreferencesKey("eq_enabled")
        val EQ_GAINS = stringPreferencesKey("eq_gains")
        val EQ_EFFECTS = stringPreferencesKey("eq_effects")
        val VIDEO_EFFECT = stringPreferencesKey("video_effect")
        val STREAM_QUALITY = stringPreferencesKey("stream_quality")
        val BACKGROUND_PLAY = booleanPreferencesKey("background_play")
        val BACKGROUND_SAVE_MODE = booleanPreferencesKey("background_save_mode")
        val STILL_WATCHING_REMINDER = booleanPreferencesKey("still_watching_reminder_enabled")
    }

    val settingsFlow: Flow<AppSettings> = combine(context.ferroDataStore.data, HqHost.english) { prefs, english ->
        AppSettings(
            defaultThreads = (prefs[Keys.DEFAULT_THREADS] ?: 4).coerceIn(1, 8),
            maxConcurrentDownloads = (prefs[Keys.MAX_CONCURRENT] ?: 2).coerceIn(1, 4),
            speedLimitKbps = (prefs[Keys.SPEED_LIMIT_KBPS] ?: 0).coerceAtLeast(0),
            ytDlpChannel = runCatching {
                YtDlpChannel.valueOf(prefs[Keys.YTDLP_CHANNEL] ?: YtDlpChannel.STABLE.name)
            }.getOrDefault(YtDlpChannel.STABLE),
            autoCheckYtDlp = prefs[Keys.AUTO_CHECK_YTDLP] ?: true,
            trackedYtDlpTag = prefs[Keys.TRACKED_YTDLP_TAG] ?: "",
            themeMode = runCatching {
                ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.CINEMA_DARK.name)
            }.getOrDefault(ThemeMode.CINEMA_DARK),
            dynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: false,
            powerMode = PowerMode.entries.firstOrNull { it.name == prefs[Keys.POWER_MODE] } ?: PowerMode.AUTO,
            appLanguage = if (english) "en" else "vi",
            ambilight = AmbilightConfig(
                alEnabled = prefs[Keys.AL_ENABLED] ?: true,
                alSaveMode = prefs[Keys.AL_SAVE_MODE] ?: true,
                autoCropBlackBars = prefs[Keys.AUTO_CROP_BLACK_BARS] ?: true,
                newUiPlayer = prefs[Keys.NEW_UI_PLAYER] ?: true,
                videoShadowSize = prefs[Keys.VIDEO_SHADOW_SIZE] ?: 28,
                videoShadowOpacity = prefs[Keys.VIDEO_SHADOW_OPACITY] ?: 50,
                alBlur = prefs[Keys.AL_BLUR] ?: 30,
                alEdge = prefs[Keys.AL_EDGE] ?: 12,
                alSpread = prefs[Keys.AL_SPREAD] ?: 35,
                alSpreadFadeStart = prefs[Keys.AL_SPREAD_FADE_START] ?: 15,
                alSpreadFadeCurve = prefs[Keys.AL_SPREAD_FADE_CURVE] ?: 35,
                alFrameFading = prefs[Keys.AL_FRAME_FADING] ?: 35,
                alFlickerReduction = prefs[Keys.AL_FLICKER_REDUCTION] ?: 20,
                alFrameBlending = prefs[Keys.AL_FRAME_BLENDING] ?: true,
                alFrameBlendingSmoothness = prefs[Keys.AL_FRAME_BLENDING_SMOOTHNESS] ?: 80,
                alDirTop = prefs[Keys.AL_DIR_TOP] ?: true,
                alDirRight = prefs[Keys.AL_DIR_RIGHT] ?: true,
                alDirBottom = prefs[Keys.AL_DIR_BOTTOM] ?: true,
                alDirLeft = prefs[Keys.AL_DIR_LEFT] ?: true,
                alBrightness = prefs[Keys.AL_BRIGHTNESS] ?: 100,
                alContrast = prefs[Keys.AL_CONTRAST] ?: 100,
                alVibrance = prefs[Keys.AL_VIBRANCE] ?: 100,
                alSaturation = prefs[Keys.AL_SATURATION] ?: 115,
                alFpsLimit = prefs[Keys.AL_FPS_LIMIT] ?: 30,
                alEnergySaver = prefs[Keys.AL_ENERGY_SAVER] ?: true,
                alDebanding = prefs[Keys.AL_DEBANDING] ?: 30
            ).clamped(),
            gestures = GestureSettings(
                zonePercent = prefs[Keys.GESTURE_ZONE_PERCENT] ?: 35,
                brightnessEnabled = prefs[Keys.GESTURE_BRIGHTNESS_ENABLED] ?: true,
                volumeEnabled = prefs[Keys.GESTURE_VOLUME_ENABLED] ?: true,
                topSpeedSwipeEnabled = prefs[Keys.GESTURE_TOP_SPEED_ENABLED] ?: true,
                topSpeedStep = prefs[Keys.GESTURE_TOP_SPEED_STEP] ?: 0.05f,
                bottomHoldSpeedEnabled = prefs[Keys.GESTURE_BOTTOM_HOLD_ENABLED] ?: true,
                bottomHoldBaseSpeed = prefs[Keys.GESTURE_BOTTOM_HOLD_BASE] ?: 2.0f,
                bottomHoldSwipeStep = prefs[Keys.GESTURE_BOTTOM_HOLD_STEP] ?: 0.5f
            ).clamped(),
            equalizer = EqualizerConfig(
                enabled = prefs[Keys.EQ_ENABLED] ?: false,
                gainsDb = EqualizerConfig.decodeGains(prefs[Keys.EQ_GAINS]),
                effects = AudioEffects.decode(prefs[Keys.EQ_EFFECTS])
            ),
            stillWatchingReminderEnabled = prefs[Keys.STILL_WATCHING_REMINDER] ?: true,
            streamQuality = (StreamQuality.entries.firstOrNull { it.name == prefs[Keys.STREAM_QUALITY] } ?: StreamQuality.HIGHEST)
                .also { com.example.core.YtDlpExtractorEngine.streamQuality = it },
            videoEffect = VideoEffect.entries.firstOrNull { it.name == prefs[Keys.VIDEO_EFFECT] } ?: VideoEffect.OFF,
            backgroundPlay = prefs[Keys.BACKGROUND_PLAY] ?: true,
            backgroundSaveMode = prefs[Keys.BACKGROUND_SAVE_MODE] ?: true
        )
    }

    suspend fun updateGestures(config: GestureSettings) {
        val g = config.clamped()
        context.ferroDataStore.edit { prefs ->
            prefs[Keys.GESTURE_ZONE_PERCENT] = g.zonePercent
            prefs[Keys.GESTURE_BRIGHTNESS_ENABLED] = g.brightnessEnabled
            prefs[Keys.GESTURE_VOLUME_ENABLED] = g.volumeEnabled
            prefs[Keys.GESTURE_TOP_SPEED_ENABLED] = g.topSpeedSwipeEnabled
            prefs[Keys.GESTURE_TOP_SPEED_STEP] = g.topSpeedStep
            prefs[Keys.GESTURE_BOTTOM_HOLD_ENABLED] = g.bottomHoldSpeedEnabled
            prefs[Keys.GESTURE_BOTTOM_HOLD_BASE] = g.bottomHoldBaseSpeed
            prefs[Keys.GESTURE_BOTTOM_HOLD_STEP] = g.bottomHoldSwipeStep
        }
    }

    suspend fun updateEqualizer(config: EqualizerConfig) {
        context.ferroDataStore.edit { prefs ->
            prefs[Keys.EQ_ENABLED] = config.enabled
            prefs[Keys.EQ_GAINS] = config.encodeGains()
            prefs[Keys.EQ_EFFECTS] = config.effects.encode()
        }
    }

    suspend fun updateAmbilight(config: AmbilightConfig) {
        val c = config.clamped()
        context.ferroDataStore.edit { prefs ->
            prefs[Keys.AL_ENABLED] = c.alEnabled
            prefs[Keys.AL_SAVE_MODE] = c.alSaveMode
            prefs[Keys.AUTO_CROP_BLACK_BARS] = c.autoCropBlackBars
            prefs[Keys.NEW_UI_PLAYER] = c.newUiPlayer
            prefs[Keys.VIDEO_SHADOW_SIZE] = c.videoShadowSize
            prefs[Keys.VIDEO_SHADOW_OPACITY] = c.videoShadowOpacity
            prefs[Keys.AL_BLUR] = c.alBlur
            prefs[Keys.AL_EDGE] = c.alEdge
            prefs[Keys.AL_SPREAD] = c.alSpread
            prefs[Keys.AL_SPREAD_FADE_START] = c.alSpreadFadeStart
            prefs[Keys.AL_SPREAD_FADE_CURVE] = c.alSpreadFadeCurve
            prefs[Keys.AL_FRAME_FADING] = c.alFrameFading
            prefs[Keys.AL_FLICKER_REDUCTION] = c.alFlickerReduction
            prefs[Keys.AL_FRAME_BLENDING] = c.alFrameBlending
            prefs[Keys.AL_FRAME_BLENDING_SMOOTHNESS] = c.alFrameBlendingSmoothness
            prefs[Keys.AL_DIR_TOP] = c.alDirTop
            prefs[Keys.AL_DIR_RIGHT] = c.alDirRight
            prefs[Keys.AL_DIR_BOTTOM] = c.alDirBottom
            prefs[Keys.AL_DIR_LEFT] = c.alDirLeft
            prefs[Keys.AL_BRIGHTNESS] = c.alBrightness
            prefs[Keys.AL_CONTRAST] = c.alContrast
            prefs[Keys.AL_VIBRANCE] = c.alVibrance
            prefs[Keys.AL_SATURATION] = c.alSaturation
            prefs[Keys.AL_FPS_LIMIT] = c.alFpsLimit
            prefs[Keys.AL_ENERGY_SAVER] = c.alEnergySaver
            prefs[Keys.AL_DEBANDING] = c.alDebanding
        }
    }

    suspend fun updateThreads(threads: Int) {
        context.ferroDataStore.edit { it[Keys.DEFAULT_THREADS] = threads.coerceIn(1, 8) }
    }

    suspend fun updateMaxConcurrent(count: Int) {
        context.ferroDataStore.edit { it[Keys.MAX_CONCURRENT] = count.coerceIn(1, 4) }
    }

    suspend fun updateSpeedLimit(kbps: Int) {
        context.ferroDataStore.edit { it[Keys.SPEED_LIMIT_KBPS] = kbps.coerceAtLeast(0) }
    }

    suspend fun updateYtDlpChannel(channel: YtDlpChannel) {
        context.ferroDataStore.edit { it[Keys.YTDLP_CHANNEL] = channel.name }
    }

    suspend fun updateAutoCheckYtDlp(enabled: Boolean) {
        context.ferroDataStore.edit { it[Keys.AUTO_CHECK_YTDLP] = enabled }
    }

    suspend fun updateTrackedYtDlpTag(tag: String) {
        context.ferroDataStore.edit { it[Keys.TRACKED_YTDLP_TAG] = tag }
    }

    suspend fun updateThemeMode(mode: ThemeMode) {
        context.ferroDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun updatePowerMode(mode: PowerMode) {
        context.ferroDataStore.edit { it[Keys.POWER_MODE] = mode.name }
    }

    suspend fun updateDynamicColor(enabled: Boolean) {
        context.ferroDataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun setVideoEffect(effect: VideoEffect) {
        context.ferroDataStore.edit { it[Keys.VIDEO_EFFECT] = effect.name }
    }

    suspend fun setBackgroundPlay(on: Boolean) {
        context.ferroDataStore.edit { it[Keys.BACKGROUND_PLAY] = on }
    }

    suspend fun setBackgroundSaveMode(on: Boolean) {
        context.ferroDataStore.edit { it[Keys.BACKGROUND_SAVE_MODE] = on }
    }

    suspend fun setStreamQuality(quality: StreamQuality) {
        context.ferroDataStore.edit { it[Keys.STREAM_QUALITY] = quality.name }
    }

    suspend fun setStillWatchingReminderEnabled(enabled: Boolean) {
        context.ferroDataStore.edit { it[Keys.STILL_WATCHING_REMINDER] = enabled }
    }
}
