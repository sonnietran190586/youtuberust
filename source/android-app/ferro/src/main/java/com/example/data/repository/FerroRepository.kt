package com.example.data.repository

import com.example.core.MediaUrlCanonicalizer
import com.example.data.local.AppSettings
import com.example.data.model.AmbilightConfig
import com.example.data.local.DownloadTaskDao
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.MediaChapterDao
import com.example.data.local.MediaChapterEntity
import com.example.data.local.PlaybackHistoryDao
import com.example.data.local.PlaybackHistoryEntity
import com.example.data.local.SettingsStore
import com.example.data.local.StreamBookmarkDao
import com.example.data.local.StreamBookmarkEntity
import com.example.data.local.VideoAlbumDao
import com.example.data.local.VideoAlbumEntity
import com.example.data.local.VideoAlbumMembershipEntity
import com.example.data.local.YtDlpReleaseDao
import com.example.data.local.YtDlpReleaseEntity
import com.example.data.model.FormatUtils
import com.example.data.model.StreamSource
import com.example.data.model.StreamSourceClassifier
import com.example.data.model.YtDlpChannel
import com.example.data.remote.YtDlpGitHubService
import com.example.ui.theme.ThemeMode
import java.net.URLDecoder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

class FerroRepository(
    private val taskDao: DownloadTaskDao,
    private val chapterDao: MediaChapterDao,
    private val releaseDao: YtDlpReleaseDao,
    private val streamBookmarkDao: StreamBookmarkDao,
    private val playbackHistoryDao: PlaybackHistoryDao,
    private val settingsStore: SettingsStore,
    private val ytDlpGitHubService: YtDlpGitHubService,
    private val videoAlbumDao: VideoAlbumDao? = null
) {
    val allTasks: Flow<List<DownloadTaskEntity>> = taskDao.observeAllTasks()
    val allReleases: Flow<List<YtDlpReleaseEntity>> = releaseDao.observeAllReleases()
    val allStreamBookmarks: Flow<List<StreamBookmarkEntity>> = streamBookmarkDao.observeAllBookmarks()
    val bookmarkedStreams: Flow<List<StreamBookmarkEntity>> = streamBookmarkDao.observeBookmarked()
    val continueWatching: Flow<List<PlaybackHistoryEntity>> = playbackHistoryDao.observeContinueWatching()
    val allVideoAlbums: Flow<List<VideoAlbumEntity>> =
        videoAlbumDao?.observeAllAlbums() ?: flowOf(emptyList())
    val allVideoAlbumMemberships: Flow<List<VideoAlbumMembershipEntity>> =
        videoAlbumDao?.observeAllMemberships() ?: flowOf(emptyList())
    val settings: Flow<AppSettings> = settingsStore.settingsFlow

    fun observeChapters(mediaPath: String): Flow<List<MediaChapterEntity>> =
        chapterDao.observeChapters(mediaPath)

    suspend fun insertTask(task: DownloadTaskEntity): Long = taskDao.insertTask(task)

    suspend fun updateTask(task: DownloadTaskEntity) = taskDao.updateTask(task)

    suspend fun getTask(id: Long): DownloadTaskEntity? = taskDao.getTaskById(id)

    suspend fun updateTaskProgress(
        id: Long,
        status: String,
        downloaded: Long,
        total: Long,
        speed: Long,
        error: String? = null
    ) = taskDao.updateProgress(id, status, downloaded, total, speed, error)

    suspend fun deleteTask(id: Long) = taskDao.deleteTaskById(id)

    private fun isExtendedTrackingParam(rawKey: String, isFacebookHost: Boolean): Boolean {
        val rawLower = rawKey.trim().lowercase()
        val decodedLower = runCatching { URLDecoder.decode(rawKey, "UTF-8") }
            .getOrDefault(rawKey)
            .trim()
            .lowercase()
        val keys = listOf(rawLower, decodedLower)
        if (keys.any { key ->
                key in COMMON_SHARE_TRACKING_PARAMS ||
                    key.startsWith("utm_") ||
                    key.startsWith("__cft__[") ||
                    key.startsWith("__cft__%5b") ||
                    key.startsWith("__tn__[") ||
                    key.startsWith("__tn__%5b")
            }
        ) {
            return true
        }
        return isFacebookHost && keys.any { it in FACEBOOK_SHARE_TRACKING_PARAMS }
    }

    private fun normalizeUrlForDedup(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return ""
        val base = MediaUrlCanonicalizer.normalizePlayableUrl(trimmed).ifBlank { trimmed }
        if (!base.startsWith("http://", ignoreCase = true) &&
            !base.startsWith("https://", ignoreCase = true)
        ) {
            return base.trimEnd('/')
        }
        val schemeRaw = base.substringBefore("://").lowercase()
        val afterScheme = base.substringAfter("://").substringBefore("#")
        val authorityAndPath = afterScheme.substringBefore("?")
        val rawQuery = afterScheme.substringAfter("?", missingDelimiterValue = "")
        val authority = authorityAndPath.substringBefore("/")
        if (authority.isBlank()) return base
        val rawPath = if ('/' in authorityAndPath) "/" + authorityAndPath.substringAfter("/") else ""

        val userInfoPrefix = if ('@' in authority) authority.substringBeforeLast("@") + "@" else ""
        val hostPort = if ('@' in authority) authority.substringAfterLast("@") else authority
        val rawHost: String
        val rawPort: String
        if (hostPort.startsWith("[")) {
            val closeIdx = hostPort.indexOf(']')
            if (closeIdx >= 0) {
                rawHost = hostPort.substring(0, closeIdx + 1)
                val afterBracket = hostPort.substring(closeIdx + 1)
                rawPort = if (afterBracket.startsWith(":")) afterBracket.substring(1) else ""
            } else {
                rawHost = hostPort
                rawPort = ""
            }
        } else {
            rawHost = hostPort.substringBefore(":")
            rawPort = if (':' in hostPort) hostPort.substringAfter(":") else ""
        }
        if (rawHost.isBlank()) return base

        val normalizedHost = when (val lowerHost = rawHost.lowercase()) {
            "facebook.com", "www.facebook.com", "m.facebook.com",
            "web.facebook.com", "mbasic.facebook.com", "touch.facebook.com" -> "www.facebook.com"
            "www.fb.watch", "m.fb.watch" -> "fb.watch"
            "www.fb.com", "m.fb.com" -> "fb.com"
            "youtube.com", "www.youtube.com", "m.youtube.com" -> "www.youtube.com"
            "www.youtu.be" -> "youtu.be"
            "youtube-nocookie.com" -> "www.youtube-nocookie.com"
            else -> lowerHost
        }
        val isFacebookHost = normalizedHost == "www.facebook.com" ||
            normalizedHost.endsWith(".facebook.com") ||
            normalizedHost == "fb.watch" ||
            normalizedHost == "fb.com" ||
            normalizedHost.endsWith(".fb.com")
        val isYouTubeHost = normalizedHost == "www.youtube.com" ||
            normalizedHost.endsWith(".youtube.com") ||
            normalizedHost == "youtu.be" ||
            normalizedHost.endsWith(".youtu.be") ||
            normalizedHost == "www.youtube-nocookie.com"
        val isDefaultPort = (schemeRaw == "http" && rawPort == "80") ||
            (schemeRaw == "https" && rawPort == "443")
        val portSuffix = if (rawPort.isNotBlank() && !isDefaultPort) ":$rawPort" else ""
        val normalizedScheme = if ((isFacebookHost || isYouTubeHost) && portSuffix.isEmpty()) {
            "https"
        } else {
            schemeRaw
        }
        val normalizedPath = if (rawPath.length > 1) rawPath.trimEnd('/') else rawPath
        val filteredPairs = if (rawQuery.isBlank()) {
            emptyList()
        } else {
            rawQuery.split('&')
                .map { it.trim() }
                .filter { pair ->
                    pair.isNotEmpty() && !isExtendedTrackingParam(pair.substringBefore('='), isFacebookHost)
                }
                .sortedBy { it.substringBefore('=').lowercase() }
        }
        val querySuffix = if (filteredPairs.isNotEmpty()) {
            "?" + filteredPairs.joinToString("&")
        } else {
            ""
        }
        return "$normalizedScheme://$userInfoPrefix$normalizedHost$portSuffix$normalizedPath$querySuffix"
    }

    private fun extractEmbeddedShareCanonicalKey(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (!trimmed.contains("share_url=", ignoreCase = true)) return null
        // Any other site could name someone else's video here and take over its bookmark
        if (StreamSourceClassifier.classify(trimmed) != StreamSource.FACEBOOK) return null
        val query = trimmed.substringAfter("?", missingDelimiterValue = "").substringBefore("#")
        val encoded = query.split('&')
            .firstOrNull { it.substringBefore('=').equals("share_url", ignoreCase = true) }
            ?.substringAfter("=", missingDelimiterValue = "")
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val decoded = runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrNull()?.trim().orEmpty()
        if (!decoded.startsWith("http://", ignoreCase = true) &&
            !decoded.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }
        return MediaUrlCanonicalizer.extractDirectCanonicalKey(decoded)
    }

    private fun buildDedupKeys(rawUrl: String): Set<String> {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return emptySet()
        return buildSet {
            add(trimmed)
            MediaUrlCanonicalizer.normalizePlayableUrl(trimmed).takeIf { it.isNotBlank() }?.let { add(it) }
            MediaUrlCanonicalizer.canonicalizeUrl(trimmed).takeIf { it.isNotBlank() }?.let { add(it) }
            MediaUrlCanonicalizer.extractDirectCanonicalKey(trimmed)?.takeIf { it.isNotBlank() }?.let { add(it) }
            extractEmbeddedShareCanonicalKey(trimmed)?.let { add(it) }
            val strictNormalized = normalizeUrlForDedup(trimmed)
            if (strictNormalized.isNotBlank()) {
                add(strictNormalized)
                MediaUrlCanonicalizer.extractDirectCanonicalKey(strictNormalized)?.let { add(it) }
                MediaUrlCanonicalizer.canonicalizeUrl(strictNormalized).takeIf { it.isNotBlank() }?.let { add(it) }
            }
        }
    }

    private suspend fun findMatchingStreamBookmark(
        candidateUrls: List<String>,
        canonicalKey: String? = null
    ): StreamBookmarkEntity? {
        val cleanCandidates = candidateUrls.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val targetKeys = buildSet {
            canonicalKey?.trim()?.takeIf { it.isNotBlank() }?.let { key ->
                add(key)
                if (key.startsWith("http://", ignoreCase = true) ||
                    key.startsWith("https://", ignoreCase = true)
                ) {
                    addAll(buildDedupKeys(key))
                }
            }
            cleanCandidates.forEach { addAll(buildDedupKeys(it)) }
        }
        if (targetKeys.isEmpty()) return null

        val all = streamBookmarkDao.getAllBookmarks()
        if (all.isNotEmpty()) {
            val matches = all.filter { existing ->
                val existingKeys = buildDedupKeys(existing.url)
                existingKeys.any { it in targetKeys }
            }
            if (matches.isNotEmpty()) {
                return matches.firstOrNull { it.isBookmarked } ?: matches.first()
            }
        }

        for (candidate in cleanCandidates) {
            streamBookmarkDao.getByUrl(candidate)?.let { return it }
        }
        return null
    }

    suspend fun upsertStreamBookmark(
        url: String,
        title: String,
        author: String,
        thumbnailUrl: String,
        durationMs: Long,
        isBroken: Boolean = false,
        lastError: String? = null,
        canonicalKey: String? = null,
        alternateUrls: List<String> = emptyList(),
        existingIdHint: Long? = null,
        description: String? = null,
        isUserEdit: Boolean = false
    ): Long {
        val rawTrimmed = url.trim()
        val normalizedUrl = normalizeUrlForDedup(rawTrimmed)
        val cleanUrl = normalizedUrl.ifBlank {
            MediaUrlCanonicalizer.normalizePlayableUrl(rawTrimmed).ifBlank { rawTrimmed }
        }
        val existing = existingIdHint?.takeIf { it > 0L }?.let { streamBookmarkDao.getById(it) }
            ?: findMatchingStreamBookmark(listOf(cleanUrl, rawTrimmed) + alternateUrls, canonicalKey)
        val effectiveUrl = when {
            existing == null -> cleanUrl
            MediaUrlCanonicalizer.extractDirectCanonicalKey(existing.url) != null &&
                MediaUrlCanonicalizer.extractDirectCanonicalKey(cleanUrl) == null -> existing.url
            !isBroken -> cleanUrl
            MediaUrlCanonicalizer.extractDirectCanonicalKey(existing.url) != null -> existing.url
            else -> cleanUrl
        }
        val sourceName = StreamSourceClassifier.classify(effectiveUrl).name
        return if (existing != null) {
            val protectUserMeta = existing.isMetadataUserEdited && !isUserEdit
            val effectiveTitle = when {
                protectUserMeta -> existing.title
                isBroken &&
                    FormatUtils.isGenericFallbackTitle(title) &&
                    !FormatUtils.isGenericFallbackTitle(existing.title) -> existing.title
                else -> title.ifBlank { existing.title }
            }
            val effectiveAuthor = if (protectUserMeta) existing.author else author.ifBlank { existing.author }
            val effectiveThumb = if (protectUserMeta) existing.thumbnailUrl else thumbnailUrl.ifBlank { existing.thumbnailUrl }
            val effectiveDesc = if (protectUserMeta) existing.description else (description ?: existing.description)
            streamBookmarkDao.updateBookmark(
                existing.copy(
                    url = effectiveUrl,
                    title = effectiveTitle,
                    author = effectiveAuthor,
                    thumbnailUrl = effectiveThumb,
                    durationMs = if (durationMs > 0L) durationMs else existing.durationMs,
                    source = sourceName,
                    isBroken = isBroken,
                    lastError = lastError,
                    createdAtMillis = System.currentTimeMillis(),
                    description = effectiveDesc,
                    isMetadataUserEdited = existing.isMetadataUserEdited || isUserEdit
                )
            )
            existing.id
        } else {
            streamBookmarkDao.insertBookmark(
                StreamBookmarkEntity(
                    url = effectiveUrl,
                    title = title.ifBlank { effectiveUrl },
                    author = author.ifBlank { com.example.core.AppText.t("Trực tuyến", "Stream") },
                    thumbnailUrl = thumbnailUrl,
                    durationMs = durationMs,
                    source = sourceName,
                    isBroken = isBroken,
                    lastError = lastError,
                    description = description.orEmpty(),
                    isMetadataUserEdited = isUserEdit
                )
            )
        }
    }

    suspend fun updateStreamBookmarkBroken(id: Long, isBroken: Boolean, lastError: String?) =
        streamBookmarkDao.updateBrokenState(id, isBroken, lastError)

    suspend fun getStreamBookmarkByUrl(url: String, canonicalKey: String? = null): StreamBookmarkEntity? {
        val clean = url.trim()
        if (clean.isBlank() && canonicalKey.isNullOrBlank()) return null
        val candidates = if (clean.isNotBlank()) {
            listOf(clean, MediaUrlCanonicalizer.normalizePlayableUrl(clean))
        } else {
            emptyList()
        }
        val effectiveKey = canonicalKey?.trim()?.takeIf { it.isNotBlank() }
            ?: clean.takeIf { it.isNotBlank() }?.let { MediaUrlCanonicalizer.canonicalizeUrl(it) }
        return findMatchingStreamBookmark(
            candidateUrls = candidates,
            canonicalKey = effectiveKey
        )
    }

    suspend fun setStreamBookmarkSaved(id: Long, isBookmarked: Boolean) =
        streamBookmarkDao.setBookmarked(id, isBookmarked)

    suspend fun toggleStreamBookmarkSaved(
        url: String,
        title: String,
        author: String,
        thumbnailUrl: String,
        durationMs: Long,
        canonicalKey: String? = null,
        alternateUrls: List<String> = emptyList()
    ): Boolean {
        val cleanUrl = MediaUrlCanonicalizer.normalizePlayableUrl(url).ifBlank { url.trim() }
        if (cleanUrl.isBlank()) return false
        val existing = findMatchingStreamBookmark(
            candidateUrls = listOf(cleanUrl, url.trim()) + alternateUrls,
            canonicalKey = canonicalKey
        )
        return if (existing != null) {
            val next = !existing.isBookmarked
            streamBookmarkDao.setBookmarked(existing.id, next)
            next
        } else {
            val sourceName = StreamSourceClassifier.classify(cleanUrl).name
            streamBookmarkDao.insertBookmark(
                StreamBookmarkEntity(
                    url = cleanUrl,
                    title = title.ifBlank { cleanUrl },
                    author = author.ifBlank { "Stream" },
                    thumbnailUrl = thumbnailUrl,
                    durationMs = durationMs,
                    source = sourceName,
                    isBroken = false,
                    lastError = null,
                    isBookmarked = true
                )
            )
            true
        }
    }

    suspend fun deleteStreamBookmark(id: Long) = streamBookmarkDao.deleteById(id)

    suspend fun upsertPlaybackHistory(entry: PlaybackHistoryEntity) =
        playbackHistoryDao.upsert(entry)

    suspend fun getPlaybackHistory(mediaKey: String): PlaybackHistoryEntity? =
        playbackHistoryDao.getByKey(mediaKey)

    suspend fun deletePlaybackHistory(mediaKey: String) =
        playbackHistoryDao.deleteByKey(mediaKey)

    suspend fun purgeStreamMetadata(
        urlsAndKeys: Collection<String>,
        bookmarkId: Long? = null
    ): List<String> {
        val candidateKeys = buildList {
            urlsAndKeys.forEach { raw ->
                val trimmed = raw.trim()
                if (trimmed.isNotBlank()) {
                    add(trimmed)
                    addAll(MediaUrlCanonicalizer.candidateLookupKeys(trimmed))
                }
            }
        }.distinct()

        val thumbs = mutableSetOf<String>()
        bookmarkId?.takeIf { it > 0L }?.let { id ->
            streamBookmarkDao.getById(id)?.let { bm ->
                if (bm.thumbnailUrl.isNotBlank()) thumbs.add(bm.thumbnailUrl)
                streamBookmarkDao.deleteById(bm.id)
            }
        }
        for (key in candidateKeys) {
            streamBookmarkDao.getByUrl(key)?.let { bm ->
                if (bm.thumbnailUrl.isNotBlank()) thumbs.add(bm.thumbnailUrl)
                streamBookmarkDao.deleteById(bm.id)
            }
            playbackHistoryDao.getByKey(key)?.let { hist ->
                if (hist.thumbnailUrl.isNotBlank()) thumbs.add(hist.thumbnailUrl)
            }
            playbackHistoryDao.deleteByKey(key)
            chapterDao.deleteByMediaPath(key)
            videoAlbumDao?.deleteMembershipsForMediaKey(key)
        }
        return thumbs.toList()
    }

    suspend fun deletePlaybackHistoryAndMatchingStream(entry: PlaybackHistoryEntity): List<String> {
        val isStreamEntry = entry.isStream ||
            entry.mediaKey.startsWith("http://") ||
            entry.mediaKey.startsWith("https://") ||
            entry.uriOrUrl.startsWith("http://") ||
            entry.uriOrUrl.startsWith("https://")
        if (isStreamEntry) {
            val thumbs = purgeStreamMetadata(listOf(entry.mediaKey, entry.uriOrUrl))
            return buildList {
                addAll(thumbs)
                if (entry.thumbnailUrl.isNotBlank()) add(entry.thumbnailUrl)
            }.distinct()
        }
        playbackHistoryDao.deleteByKey(entry.mediaKey)
        return emptyList()
    }

    suspend fun createVideoAlbum(rawName: String): Long {
        val dao = videoAlbumDao ?: return -1L
        val cleanName = rawName.trim().removePrefix("#").trim()
        if (cleanName.isBlank()) return -1L
        val existing = dao.getAlbumByNameIgnoreCase(cleanName)
        if (existing != null) return existing.id
        return dao.insertAlbum(VideoAlbumEntity(name = cleanName))
    }

    suspend fun deleteVideoAlbum(albumId: Long) {
        val dao = videoAlbumDao ?: return
        dao.deleteMembershipsForAlbum(albumId)
        dao.deleteAlbumById(albumId)
    }

    suspend fun setVideoAlbumMembership(albumId: Long, mediaKey: String, assign: Boolean) {
        val dao = videoAlbumDao ?: return
        val cleanKey = mediaKey.trim()
        if (albumId <= 0L || cleanKey.isBlank()) return
        if (assign) {
            dao.insertMembership(VideoAlbumMembershipEntity(albumId = albumId, mediaKey = cleanKey))
        } else {
            dao.deleteMembership(albumId, cleanKey)
        }
    }

    suspend fun addChapter(mediaPath: String, title: String, startMs: Long, endMs: Long): Long =
        chapterDao.insertChapter(
            MediaChapterEntity(
                mediaPath = mediaPath,
                title = title,
                startMs = startMs,
                endMs = endMs
            )
        )

    suspend fun checkYtDlpRelease(channel: YtDlpChannel): Result<YtDlpReleaseEntity> {
        val result = ytDlpGitHubService.fetchLatestRelease(channel)
        result.onSuccess { entity ->
            releaseDao.upsertRelease(entity)
        }
        return result
    }

    suspend fun markYtDlpVersionSynced(tag: String) = settingsStore.updateTrackedYtDlpTag(tag)
    suspend fun setDefaultThreads(threads: Int) = settingsStore.updateThreads(threads)
    suspend fun setMaxConcurrent(count: Int) = settingsStore.updateMaxConcurrent(count)
    suspend fun setSpeedLimit(kbps: Int) = settingsStore.updateSpeedLimit(kbps)
    suspend fun setYtDlpChannel(channel: YtDlpChannel) = settingsStore.updateYtDlpChannel(channel)
    suspend fun setAutoCheckYtDlp(enabled: Boolean) = settingsStore.updateAutoCheckYtDlp(enabled)
    suspend fun setThemeMode(mode: ThemeMode) = settingsStore.updateThemeMode(mode)
    suspend fun setPowerMode(mode: com.example.data.model.PowerMode) = settingsStore.updatePowerMode(mode)
    suspend fun setDynamicColor(enabled: Boolean) = settingsStore.updateDynamicColor(enabled)
    suspend fun updateAmbilight(config: AmbilightConfig) = settingsStore.updateAmbilight(config)
    suspend fun updateEqualizer(config: com.example.data.model.EqualizerConfig) = settingsStore.updateEqualizer(config)
    suspend fun updateGestures(config: com.example.data.local.GestureSettings) = settingsStore.updateGestures(config)
    suspend fun setVideoEffect(effect: com.example.data.model.VideoEffect) = settingsStore.setVideoEffect(effect)
    suspend fun setBackgroundPlay(on: Boolean) = settingsStore.setBackgroundPlay(on)
    suspend fun setBackgroundSaveMode(on: Boolean) = settingsStore.setBackgroundSaveMode(on)
    suspend fun setStreamQuality(quality: com.example.data.local.StreamQuality) = settingsStore.setStreamQuality(quality)
    suspend fun setStillWatchingReminderEnabled(enabled: Boolean) = settingsStore.setStillWatchingReminderEnabled(enabled)

    private companion object {
        val COMMON_SHARE_TRACKING_PARAMS = setOf(
            "si",
            "fbclid",
            "share",
            "share_url",
            "shared",
            "mibextid",
            "rdid",
            "sfnsn",
            "_rdr",
            "ref",
            "ref_source",
            "ref_type",
            "feature",
            "ab_channel",
            "pp",
            "app",
            "locale",
            "source",
            "sub_confirmation",
            "igshid",
            "igsh",
            "is_from_webapp",
            "sender_device",
            "sender_web_id",
            "sttick",
            "__cft__",
            "__tn__"
        )

        val FACEBOOK_SHARE_TRACKING_PARAMS = setOf(
            "s",
            "fs",
            "eav",
            "paipv",
            "notif_id",
            "notif_t",
            "comment_tracking",
            "action_history"
        )
    }
}
