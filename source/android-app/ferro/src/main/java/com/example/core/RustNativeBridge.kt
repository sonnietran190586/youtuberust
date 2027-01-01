package com.example.core

import android.os.Build
import android.os.Debug
import android.view.Surface
import com.example.data.model.EngineBackend

data class CoreStatusSnapshot(
    val backend: EngineBackend,
    val engineVersion: String,
    val primaryAbi: String,
    val jvmUsedMb: Float,
    val nativeHeapMb: Float,
    val activeThreads: Int,
    val loadError: String?,
    val mpvAvailable: Boolean = false
)

/**
 * JNI bridge to `librustdl_core.so` (built from `rust_core/` via `cargo-ndk`) and `libmpv.so`.
 * Automatically reports `KOTLIN_NATIVE` fallback when the `.so` binary has not yet been compiled.
 */
object RustNativeBridge {
    val isRustLoaded: Boolean
    val isMpvLoaded: Boolean
    val loadErrorMessage: String?

    init {
        var loaded = false
        var mpvPreloaded = false
        var error: String? = null
        // Preload libmpv.so into the process linker namespace so Rust dlopen("libmpv.so") succeeds on Android.
        runCatching {
            System.loadLibrary("mpv")
            mpvPreloaded = true
        }
        try {
            System.loadLibrary("rustdl_core")
            loaded = true
        } catch (t: UnsatisfiedLinkError) {
            error = "Chưa đóng gói thư viện librustdl_core.so (chạy rust_core/build_rust_android.ps1 hoặc build_rust_android.sh để kích hoạt JNI)"
        } catch (t: Throwable) {
            error = t.message
        }
        isRustLoaded = loaded
        isMpvLoaded = loaded && (mpvPreloaded || runCatching { nativeMpvIsAvailable() }.getOrDefault(false))
        loadErrorMessage = error
    }

    external fun nativeEngineVersion(): String
    external fun nativeParseYtDlpJson(rawJson: String): String
    external fun nativePlanCutRange(startMs: Long, endMs: Long, totalMs: Long): String
    external fun nativeProbeUrl(url: String): String
    external fun nativeProbeUrlWithHeaders(url: String, headersJson: String): String
    external fun nativeDownloadSegmented(
        id: String,
        url: String,
        outputPath: String,
        threads: Int,
        speedLimitKbps: Long,
        headersJson: String,
        resume: Boolean
    ): String
    external fun nativePauseDownload(id: String)
    external fun nativeDownloadSnapshot(id: String): String
    external fun nativeBuildDashMuxArgs(videoPath: String, audioPath: String, outputPath: String): String
    external fun nativeBuildCutArgs(
        inputPath: String,
        outputPath: String,
        startMs: Long,
        endMs: Long,
        totalMs: Long
    ): String
    external fun nativePlayerOpen(filePath: String): Long
    external fun nativePlayerTelemetry(handle: Long): String
    external fun nativePlayerReadPcm(handle: Long, destArray: ByteArray): Int
    external fun nativePlayerSeek(handle: Long, positionMs: Long): Boolean
    external fun nativePlayerClose(handle: Long)
    external fun nativeExtractWaveform(filePath: String, bars: Int): String

    // Rust Core + libmpv FFI Video Stream Player JNI exports
    external fun nativeMpvIsAvailable(): Boolean
    external fun nativeMpvCreate(): Long
    external fun nativeMpvAttachSurface(handle: Long, surface: Surface?): Boolean
    external fun nativeMpvSetSurfaceSize(handle: Long, width: Int, height: Int): Boolean
    external fun nativeMpvSetQueue(handle: Long, itemsJson: String, startIndex: Int): String
    external fun nativeMpvNext(handle: Long): Boolean
    external fun nativeMpvPrev(handle: Long): Boolean
    external fun nativeMpvLoadMedia(
        handle: Long,
        url: String,
        audioUrl: String?,
        headersJson: String,
        title: String
    ): String
    external fun nativeMpvPlay(handle: Long): Boolean
    external fun nativeMpvPause(handle: Long): Boolean
    external fun nativeMpvSeek(handle: Long, positionMs: Long): Boolean
    external fun nativeMpvSetSpeed(handle: Long, speed: Double): Boolean
    external fun nativeMpvSetVolume(handle: Long, volume: Double): Boolean
    external fun nativeMpvSetAbLoop(handle: Long, startMs: Long, endMs: Long, enabled: Boolean): Boolean
    external fun nativeMpvSetAspectMode(handle: Long, mode: String): Boolean
    external fun nativeMpvSetVideoShader(handle: Long, path: String): Boolean
    external fun nativeMpvSetBackgroundAudio(handle: Long, on: Boolean)
    external fun nativeMpvSetVideoRotate(handle: Long, degrees: Int): Boolean
    external fun nativeMpvSnapshot(handle: Long): String
    external fun nativeMpvDestroy(handle: Long)

    /** Applies to every mpv player, now and later. [configJson] is the core's `DspConfig`; false if it cannot be read. */
    external fun nativeSetAudioEffects(configJson: String): Boolean

    /** True while an open mpv output passes through the Rust effects. */
    external fun nativeEqualizerActive(): Boolean

    /** Writes tags into the file at [path]; an empty value removes that tag. False if the format is not supported. */
    external fun nativeWriteAudioTags(path: String, title: String, artist: String, album: String): Boolean

    fun snapshot(): CoreStatusSnapshot {
        val runtime = Runtime.getRuntime()
        val jvmUsedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024f * 1024f)
        val nativeHeapMb = Debug.getNativeHeapAllocatedSize() / (1024f * 1024f)
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        val version = if (isRustLoaded) {
            runCatching { nativeEngineVersion() }.getOrDefault("0.2.0-rust-libmpv-symphonia")
        } else {
            "0.2.0-kotlin-native-seam"
        }
        return CoreStatusSnapshot(
            backend = if (isRustLoaded) EngineBackend.RUST_JNI else EngineBackend.KOTLIN_NATIVE,
            engineVersion = version,
            primaryAbi = primaryAbi,
            jvmUsedMb = jvmUsedMb,
            nativeHeapMb = nativeHeapMb,
            activeThreads = Thread.activeCount(),
            loadError = loadErrorMessage,
            mpvAvailable = isMpvLoaded
        )
    }
}
