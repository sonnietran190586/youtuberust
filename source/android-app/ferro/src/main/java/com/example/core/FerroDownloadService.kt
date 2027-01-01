package com.example.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.HqActivity
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.FerroDatabase
import com.example.data.local.SettingsStore
import com.example.data.model.DownloadStatus
import com.example.data.model.FormatUtils
import com.example.data.model.MediaKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Background-surviving Android ForegroundService driving FerroDL's Rust Tokio downloads,
 * `youtubedl-android` extraction, DASH FFmpeg muxing, and `maxConcurrent` queueing.
 */
class FerroDownloadService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var db: FerroDatabase
    private lateinit var settingsStore: SettingsStore
    private lateinit var downloadEngine: NativeDownloadEngine
    private lateinit var cutterEngine: NativeMediaCutterEngine
    private lateinit var ytDlpExtractor: YtDlpExtractorEngine
    private lateinit var coordinator: DownloadQueueCoordinator
    private lateinit var notificationManager: NotificationManager

    @Volatile
    private var currentActiveTaskId: Long = -1L
    private val pausedOrCancelledTaskIds = ConcurrentHashMap.newKeySet<Long>()

    override fun onCreate() {
        super.onCreate()
        db = FerroDatabase.getInstance(applicationContext)
        settingsStore = SettingsStore(applicationContext)
        downloadEngine = NativeDownloadEngine(applicationContext)
        cutterEngine = NativeMediaCutterEngine()
        ytDlpExtractor = YtDlpExtractorEngine(applicationContext)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureNotificationChannel()

        coordinator = DownloadQueueCoordinator(
            scope = serviceScope,
            initialMaxConcurrent = 2,
            onExecute = { taskId, resume -> executeDownloadTask(taskId, resume) },
            onIdle = {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        )

        serviceScope.launch {
            settingsStore.settingsFlow.collect { settings ->
                coordinator.updateMaxConcurrent(settings.maxConcurrentDownloads)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val taskId = intent?.getLongExtra(EXTRA_TASK_ID, -1L) ?: -1L

        when (action) {
            ACTION_ENQUEUE -> {
                if (taskId > 0L) {
                    val resume = intent.getBooleanExtra(EXTRA_RESUME, false)
                    pausedOrCancelledTaskIds.remove(taskId)
                    currentActiveTaskId = taskId
                    startAsForeground(taskId, AppText.t("Đang chuẩn bị tải xuống…", "Preparing download…"), 0, 0L)
                    coordinator.enqueue(taskId, resume = resume)
                }
            }
            ACTION_PAUSE -> {
                if (taskId > 0L) {
                    pausedOrCancelledTaskIds.add(taskId)
                    if (RustNativeBridge.isRustLoaded) {
                        runCatching { RustNativeBridge.nativePauseDownload("task_$taskId") }
                        runCatching { RustNativeBridge.nativePauseDownload("task_${taskId}_v") }
                        runCatching { RustNativeBridge.nativePauseDownload("task_${taskId}_a") }
                    }
                    serviceScope.launch {
                        runCatching {
                            val existing = db.downloadTaskDao().getTaskById(taskId)
                            if (existing != null && existing.parsedStatus != DownloadStatus.COMPLETED) {
                                db.downloadTaskDao().updateProgress(
                                    id = taskId,
                                    status = DownloadStatus.PAUSED.name,
                                    downloaded = existing.downloadedBytes,
                                    total = existing.totalBytes,
                                    speed = 0L,
                                    error = null
                                )
                            }
                        }
                        // Cancel AFTER persisting PAUSED so onIdle()/stopSelf() cannot abort the DB write
                        coordinator.cancel(taskId)
                    }
                }
            }
            ACTION_CANCEL -> {
                if (taskId > 0L) {
                    pausedOrCancelledTaskIds.add(taskId)
                    if (RustNativeBridge.isRustLoaded) {
                        runCatching { RustNativeBridge.nativePauseDownload("task_$taskId") }
                        runCatching { RustNativeBridge.nativePauseDownload("task_${taskId}_v") }
                        runCatching { RustNativeBridge.nativePauseDownload("task_${taskId}_a") }
                    }
                    serviceScope.launch {
                        runCatching {
                            val existing = db.downloadTaskDao().getTaskById(taskId)
                            if (existing != null && existing.parsedStatus != DownloadStatus.COMPLETED) {
                                if (existing.localPath.isNotBlank()) {
                                    runCatching { File(existing.localPath).delete() }
                                    runCatching { File("${existing.localPath}.ferro.resume.json").delete() }
                                }
                                val dashTmp = File(downloadEngine.downloadsDir(), ".dash_tmp")
                                if (dashTmp.exists()) {
                                    dashTmp.listFiles()?.filter { it.name.startsWith("task_${taskId}_") }?.forEach {
                                        runCatching { it.delete() }
                                    }
                                }
                                db.downloadTaskDao().updateProgress(
                                    id = taskId,
                                    status = DownloadStatus.FAILED.name,
                                    downloaded = 0L,
                                    total = existing.totalBytes,
                                    speed = 0L,
                                    error = AppText.t("Đã hủy tải xuống", "Download cancelled")
                                )
                            }
                        }
                        coordinator.cancel(taskId)
                    }
                }
            }
            ACTION_UPDATE_CONCURRENCY -> {
                val limit = intent.getIntExtra(EXTRA_MAX_CONCURRENT, 2)
                coordinator.updateMaxConcurrent(limit)
            }
            else -> {
                if (coordinator.activeCount() == 0 && coordinator.pendingCount() == 0) {
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun executeDownloadTask(taskId: Long, resume: Boolean) {
        val dao = db.downloadTaskDao()
        val task = dao.getTaskById(taskId) ?: return
        val settings = settingsStore.settingsFlow.first()
        val speedLimit = settings.speedLimitKbps
        currentActiveTaskId = taskId

        dao.updateProgress(
            id = taskId,
            status = DownloadStatus.DOWNLOADING.name,
            downloaded = if (resume) task.downloadedBytes else 0L,
            total = task.totalBytes,
            speed = 0L,
            error = null
        )
        updateNotification(taskId, task.title, 0, 0L)

        try {
            val extractedMedia = resolveStreamViaYtDlpIfNeeded(task)
            val effectiveTitle = when {
                FormatUtils.isGenericFallbackTitle(task.title) && !extractedMedia?.title.isNullOrBlank() ->
                    extractedMedia!!.title
                task.title.isNotBlank() -> task.title
                !extractedMedia?.title.isNullOrBlank() -> extractedMedia!!.title
                else -> "YoutubeRust Media"
            }
            val effectiveAuthor = extractedMedia?.author?.takeIf { it.isNotBlank() && it != "Unknown" } ?: task.author
            val effectiveThumb = extractedMedia?.thumbnailUrl?.takeIf { it.isNotBlank() } ?: task.thumbnailUrl

            val desiredExt = if (task.parsedKind == MediaKind.AUDIO) "m4a" else "mp4"
            val outFile = if (!resume && (task.localPath.isBlank() || FormatUtils.isGenericFallbackTitle(task.title))) {
                val safeName = FormatUtils.sanitizeFileName(
                    title = effectiveTitle,
                    ext = desiredExt,
                    suffix = (System.currentTimeMillis() % 10000).toString()
                )
                File(downloadEngine.downloadsDir(), safeName)
            } else {
                File(task.localPath)
            }

            val updatedTask = task.copy(
                title = effectiveTitle,
                author = effectiveAuthor,
                thumbnailUrl = effectiveThumb,
                localPath = outFile.absolutePath
            )
            if (updatedTask != task) {
                dao.updateTask(updatedTask)
            }

            val ffmpegLoc = ytDlpExtractor.resolveFfmpegBinary()
            val downloadedFile: File

            if (extractedMedia != null && extractedMedia.isDash && updatedTask.parsedKind != MediaKind.AUDIO) {
                val videoFmt = extractedMedia.dashVideoFormat
                val audioFmt = extractedMedia.dashAudioFormat
                if (videoFmt != null && audioFmt != null) {
                    downloadedFile = downloadAndMuxDash(
                        task = updatedTask,
                        videoFmt = videoFmt,
                        audioFmt = audioFmt,
                        outputFile = outFile,
                        speedLimitKbps = speedLimit,
                        resume = resume,
                        ffmpegLocation = ffmpegLoc
                    )
                } else {
                    downloadedFile = downloadSingleOrSegmented(
                        task = updatedTask,
                        streamUrl = extractedMedia.streamUrl.ifBlank { updatedTask.url },
                        headers = extractedMedia.httpHeaders,
                        outputFile = outFile,
                        speedLimitKbps = speedLimit,
                        resume = resume
                    )
                }
            } else {
                val resolvedUrl = extractedMedia?.streamUrl?.takeIf { it.isNotBlank() } ?: updatedTask.url
                val headers = extractedMedia?.httpHeaders.orEmpty()
                downloadedFile = downloadSingleOrSegmented(
                    task = updatedTask,
                    streamUrl = resolvedUrl,
                    headers = headers,
                    outputFile = outFile,
                    speedLimitKbps = speedLimit,
                    resume = resume
                )
            }

            var finalFile = downloadedFile
            if (updatedTask.cutStartMs != null && updatedTask.cutEndMs != null && updatedTask.cutEndMs > updatedTask.cutStartMs) {
                updateNotification(taskId, AppText.t("Đang cắt A–B: $effectiveTitle", "Cutting A–B: $effectiveTitle"), -1, 0L)
                val trimmedFile = File(downloadEngine.downloadsDir(), "cut_${downloadedFile.name}")
                cutterEngine.trimMedia(
                    sourceFile = downloadedFile,
                    outputFile = trimmedFile,
                    startMs = updatedTask.cutStartMs,
                    endMs = updatedTask.cutEndMs,
                    ffmpegLocation = ffmpegLoc
                ).onSuccess { finalFile = it }
            }

            finalFile = downloadEngine.publish(finalFile, FinishedFiles.publicName(finalFile))
            val meta = cutterEngine.inspectFile(finalFile)
            val completedTask = updatedTask.copy(
                status = DownloadStatus.COMPLETED.name,
                downloadedBytes = finalFile.length(),
                totalBytes = finalFile.length(),
                speedBytesPerSec = 0L,
                durationMs = meta.durationMs.coerceAtLeast(extractedMedia?.durationMs ?: 0L),
                localPath = finalFile.absolutePath,
                errorMessage = null
            )
            dao.updateTask(completedTask)
            postCompletionNotification(completedTask, finalFile)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            if (taskId in pausedOrCancelledTaskIds) return
            val current = dao.getTaskById(taskId)
            dao.updateProgress(
                id = taskId,
                status = DownloadStatus.FAILED.name,
                downloaded = current?.downloadedBytes ?: task.downloadedBytes,
                total = current?.totalBytes ?: task.totalBytes,
                speed = 0L,
                error = err.message ?: AppText.t("Lỗi tải xuống", "Download failed")
            )
        }
    }

    private suspend fun resolveStreamViaYtDlpIfNeeded(task: DownloadTaskEntity): ParsedYtDlpMedia? {
        if (YtDlpExtractorEngine.looksLikeDirectMediaUrl(task.url)) {
            return null
        }
        val formatArg = extractFormatFlag(task.ytDlpCommand)
        val items = ytDlpExtractor.extractMedia(
            url = task.url,
            mediaKind = task.parsedKind,
            formatSelector = formatArg,
            forStreaming = false
        ).getOrThrow()
        return items.firstOrNull()
            ?: throw IllegalStateException(AppText.t("yt-dlp không trả về luồng media hợp lệ cho liên kết này", "yt-dlp returned no usable stream for this link"))
    }

    private fun extractFormatFlag(command: String): String? {
        val tokens = command.split(Regex("\\s+"))
        val idx = tokens.indexOf("-f")
        val raw = if (idx >= 0 && idx + 1 < tokens.size) tokens[idx + 1] else null
        // Ignore legacy generic defaults so YtDlpExtractorEngine can choose non-m3u8 HTTP formats for YouTube.
        return raw?.takeIf {
            it.isNotBlank() &&
                it != "bestvideo+bestaudio/best" &&
                it != "bestaudio/best"
        }
    }

    private suspend fun downloadSingleOrSegmented(
        task: DownloadTaskEntity,
        streamUrl: String,
        headers: Map<String, String>,
        outputFile: File,
        speedLimitKbps: Int,
        resume: Boolean
    ): File {
        if (YtDlpExtractorEngine.isM3u8Url(streamUrl)) {
            throw IllegalArgumentException(AppText.t("Không thể tải trực tiếp danh sách phát HLS (m3u8) thành tệp media", "An HLS (m3u8) playlist cannot be saved as a media file"))
        }
        val dao = db.downloadTaskDao()
        return downloadEngine.downloadFile(
            url = streamUrl,
            outputFile = outputFile,
            requestedThreads = task.threadCount,
            speedLimitKbps = speedLimitKbps,
            headers = headers,
            resume = resume,
            jobId = "task_${task.id}"
        ) { progress ->
            if (task.id in pausedOrCancelledTaskIds) return@downloadFile
            dao.updateProgress(
                id = task.id,
                status = DownloadStatus.DOWNLOADING.name,
                downloaded = progress.downloadedBytes,
                total = progress.totalBytes,
                speed = progress.speedBytesPerSec,
                error = null
            )
            val pct = if (progress.totalBytes > 0L) {
                ((progress.downloadedBytes * 100L) / progress.totalBytes).toInt().coerceIn(0, 100)
            } else -1
            updateNotification(task.id, task.title, pct, progress.speedBytesPerSec)
        }.getOrThrow()
    }

    private suspend fun downloadAndMuxDash(
        task: DownloadTaskEntity,
        videoFmt: ParsedYtDlpFormat,
        audioFmt: ParsedYtDlpFormat,
        outputFile: File,
        speedLimitKbps: Int,
        resume: Boolean,
        ffmpegLocation: FfmpegBinaryLocation?
    ): File {
        if (YtDlpExtractorEngine.isM3u8Url(videoFmt.url) || YtDlpExtractorEngine.isM3u8Url(audioFmt.url)) {
            throw IllegalArgumentException(AppText.t("Không thể tải trực tiếp luồng DASH chứa danh sách phát HLS (m3u8)", "A DASH stream with HLS (m3u8) playlists cannot be downloaded"))
        }
        val dao = db.downloadTaskDao()
        val tempDir = File(downloadEngine.downloadsDir(), ".dash_tmp").apply { mkdirs() }
        val videoPart = File(tempDir, "task_${task.id}_video.${safeExtension(videoFmt.ext, "mp4")}")
        val audioPart = File(tempDir, "task_${task.id}_audio.${safeExtension(audioFmt.ext, "m4a")}")
        val estTotal = (videoFmt.filesize ?: 0L) + (audioFmt.filesize ?: 0L)
        var videoDoneBytes = 0L

        downloadEngine.downloadFile(
            url = videoFmt.url,
            outputFile = videoPart,
            requestedThreads = task.threadCount,
            speedLimitKbps = speedLimitKbps,
            headers = videoFmt.httpHeaders,
            resume = resume,
            jobId = "task_${task.id}_v"
        ) { p ->
            if (task.id in pausedOrCancelledTaskIds) return@downloadFile
            videoDoneBytes = p.downloadedBytes
            val total = estTotal.coerceAtLeast(p.totalBytes)
            dao.updateProgress(task.id, DownloadStatus.DOWNLOADING.name, p.downloadedBytes, total, p.speedBytesPerSec, null)
            val pct = if (total > 0L) ((p.downloadedBytes * 100L) / total).toInt().coerceIn(0, 99) else -1
            updateNotification(task.id, "Video DASH: ${task.title}", pct, p.speedBytesPerSec)
        }.getOrThrow()

        downloadEngine.downloadFile(
            url = audioFmt.url,
            outputFile = audioPart,
            requestedThreads = (task.threadCount / 2).coerceAtLeast(1),
            speedLimitKbps = speedLimitKbps,
            headers = audioFmt.httpHeaders,
            resume = resume,
            jobId = "task_${task.id}_a"
        ) { p ->
            if (task.id in pausedOrCancelledTaskIds) return@downloadFile
            val combined = videoDoneBytes + p.downloadedBytes
            val total = estTotal.coerceAtLeast(combined)
            dao.updateProgress(task.id, DownloadStatus.DOWNLOADING.name, combined, total, p.speedBytesPerSec, null)
            val pct = if (total > 0L) ((combined * 100L) / total).toInt().coerceIn(0, 99) else -1
            updateNotification(task.id, "Audio DASH: ${task.title}", pct, p.speedBytesPerSec)
        }.getOrThrow()

        updateNotification(task.id, AppText.t("Đang ghép FFmpeg: ${task.title}", "Merging with FFmpeg: ${task.title}"), -1, 0L)
        val targetOut = if (videoFmt.ext.equals("webm", true) && !outputFile.name.endsWith(".mkv", true)) {
            File(outputFile.parentFile, "${outputFile.nameWithoutExtension}.mkv")
        } else {
            outputFile
        }
        val muxed = cutterEngine.muxDashStreams(
            videoFile = videoPart,
            audioFile = audioPart,
            outputFile = targetOut,
            ffmpegLocation = ffmpegLocation
        ).getOrThrow()

        // Clean up temporary DASH parts and resume sidecars only after muxing succeeds
        // so pausing or transient network errors preserve partial progress for resume.
        runCatching { videoPart.delete() }
        runCatching { File("${videoPart.absolutePath}.ferro.resume.json").delete() }
        runCatching { audioPart.delete() }
        runCatching { File("${audioPart.absolutePath}.ferro.resume.json").delete() }
        return muxed
    }

    private fun startAsForeground(taskId: Long, title: String, progressPercent: Int, speedBytesPerSec: Long) {
        val notification = buildNotification(taskId, title, progressPercent, speedBytesPerSec)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(taskId: Long, title: String, progressPercent: Int, speedBytesPerSec: Long) {
        currentActiveTaskId = taskId
        runCatching {
            notificationManager.notify(
                NOTIFICATION_ID,
                buildNotification(taskId, title, progressPercent, speedBytesPerSec)
            )
        }
    }

    private fun buildNotification(
        taskId: Long,
        title: String,
        progressPercent: Int,
        speedBytesPerSec: Long
    ): Notification {
        val openIntent = Intent(this, HqActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val active = coordinator.activeCount().coerceAtLeast(1)
        val pending = coordinator.pendingCount()
        val statusLine = buildString {
            if (progressPercent in 0..100) append("$progressPercent%") else append(AppText.t("Đang xử lý…", "Processing…"))
            if (speedBytesPerSec > 0L) append(" • ${FormatUtils.formatSpeed(speedBytesPerSec)}")
            if (pending > 0) append(AppText.t(" • +$pending chờ", " • +$pending waiting"))
            else if (active > 1) append(AppText.t(" • $active luồng tải", " • $active downloads"))
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title.ifBlank { AppText.t("YoutubeRust • Đang tải", "YoutubeRust • Downloading") })
            .setContentText(statusLine)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (taskId > 0L) {
            val pauseIntent = Intent(this, FerroDownloadService::class.java).apply {
                action = ACTION_PAUSE
                putExtra(EXTRA_TASK_ID, taskId)
            }
            val pausePi = PendingIntent.getService(
                this,
                (taskId % 10000).toInt() + 1000,
                pauseIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val cancelIntent = Intent(this, FerroDownloadService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_TASK_ID, taskId)
            }
            val cancelPi = PendingIntent.getService(
                this,
                (taskId % 10000).toInt() + 2000,
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(android.R.drawable.ic_media_pause, AppText.t("Tạm dừng", "Pause"), pausePi)
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, AppText.t("Hủy", "Cancel"), cancelPi)
        }

        if (progressPercent in 0..100) {
            builder.setProgress(100, progressPercent, false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun postCompletionNotification(task: DownloadTaskEntity, file: File) {
        runCatching {
            val openIntent = HqActivity.fromNotification(this).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_TASK_ID, task.id)
            }
            val openPi = PendingIntent.getActivity(
                this,
                (task.id % 10000).toInt() + 3000,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val builder = NotificationCompat.Builder(this, CHANNEL_COMPLETE_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(task.title.ifBlank { file.name })
                .setContentText(AppText.t("Hoàn tất • ${FormatUtils.formatBytes(file.length())}", "Done • ${FormatUtils.formatBytes(file.length())}"))
                .setAutoCancel(true)
                .setContentIntent(openPi)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .addAction(android.R.drawable.ic_media_play, AppText.t("Mở", "Open"), openPi)

            if (file.exists()) {
                runCatching {
                    val uri = checkNotNull(MediaShare.uriFor(this, file.absolutePath))
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = task.mimeType.ifBlank { "*/*" }
                        putExtra(Intent.EXTRA_STREAM, uri)
                        clipData = ClipData.newRawUri(task.title.ifBlank { file.name }, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val chooser = Intent.createChooser(shareIntent, AppText.t("Chia sẻ ${task.title}", "Share ${task.title}")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val sharePi = PendingIntent.getActivity(
                        this,
                        (task.id % 10000).toInt() + 4000,
                        chooser,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    builder.addAction(android.R.drawable.ic_menu_share, AppText.t("Chia sẻ", "Share"), sharePi)
                }
            }

            notificationManager.notify(
                completeNotificationId(task.id),
                builder.build()
            )
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val progressChannel = NotificationChannel(
                CHANNEL_ID,
                AppText.t("Tải xuống nền YoutubeRust", "YoutubeRust background downloads"),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = AppText.t("Tiến trình tải đa luồng Rust Tokio & ghép FFmpeg", "Multi-part download and FFmpeg merge progress")
            }
            val completeChannel = NotificationChannel(
                CHANNEL_COMPLETE_ID,
                AppText.t("Hoàn tất tải xuống YoutubeRust", "YoutubeRust finished downloads"),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = AppText.t("Thông báo khi tệp tải xong kèm nút Mở và Chia sẻ", "Tells you when a file is ready, with Open and Share")
            }
            notificationManager.createNotificationChannel(progressChannel)
            notificationManager.createNotificationChannel(completeChannel)
        }
    }

    override fun onDestroy() {
        coordinator.cancelAll()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "ferrodl_downloads"
        const val CHANNEL_COMPLETE_ID = "ferrodl_downloads_complete"
        const val NOTIFICATION_ID = 4108
        /** The site names the extension, and it becomes part of a path. */
        internal fun safeExtension(ext: String, fallback: String) = ext.takeIf { Regex("[A-Za-z0-9]{1,8}").matches(it) } ?: fallback
        const val COMPLETE_NOTIFICATION_BASE_ID = 4200
        fun completeNotificationId(taskId: Long) = COMPLETE_NOTIFICATION_BASE_ID + (taskId % 1000).toInt()
        const val ACTION_ENQUEUE = "com.ferrodl.action.ENQUEUE"
        const val ACTION_PAUSE = "com.ferrodl.action.PAUSE"
        const val ACTION_CANCEL = "com.ferrodl.action.CANCEL"
        const val ACTION_UPDATE_CONCURRENCY = "com.ferrodl.action.UPDATE_CONCURRENCY"
        const val EXTRA_TASK_ID = "extra_task_id"
        const val EXTRA_OPEN_TASK_ID = "extra_open_task_id"
        const val EXTRA_RESUME = "extra_resume"
        const val EXTRA_MAX_CONCURRENT = "extra_max_concurrent"

        fun enqueueDownload(context: Context, taskId: Long, resume: Boolean = false) {
            val intent = Intent(context, FerroDownloadService::class.java).apply {
                action = ACTION_ENQUEUE
                putExtra(EXTRA_TASK_ID, taskId)
                putExtra(EXTRA_RESUME, resume)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun pauseDownload(context: Context, taskId: Long) {
            val intent = Intent(context, FerroDownloadService::class.java).apply {
                action = ACTION_PAUSE
                putExtra(EXTRA_TASK_ID, taskId)
            }
            runCatching { context.startService(intent) }
        }

        fun updateMaxConcurrent(context: Context, maxConcurrent: Int) {
            val intent = Intent(context, FerroDownloadService::class.java).apply {
                action = ACTION_UPDATE_CONCURRENCY
                putExtra(EXTRA_MAX_CONCURRENT, maxConcurrent)
            }
            runCatching { context.startService(intent) }
        }
    }
}
