package com.example.core.music

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.example.core.FerroPlayerEngine
import com.example.core.MusicSession
import com.example.core.PlayerUiState
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.FavouriteSongEntity
import com.example.data.local.MusicDao
import com.example.data.local.PlaylistEntity
import com.example.data.local.SongCoverEntity
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaKind
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.plus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.distinctUntilChanged

/** MISSED means an online search found nothing, so it is not repeated. */
enum class CoverSource { ONLINE, MISSED, PICKED, NONE }

data class CoverChoice(val source: CoverSource, val path: String)

data class Playlist(val id: Long, val name: String, val songs: List<Song>)

data class MusicLibrary(
    val songs: List<Song> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val favourites: Set<String> = emptySet(),
    val covers: Map<String, CoverChoice> = emptyMap()
)

data class MusicPlayback(
    val queue: MusicQueue? = null,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
    val isPlayerOpen: Boolean = false
)

private const val MOVED_TO_RECORDINGS = "moved_to_recordings"
private const val MOVED_TO_MUSIC = "moved_to_music"

/** The song list, playlists and play queue. Sound itself comes from [FerroPlayerEngine]. */
class MusicController(
    private val app: Application,
    private val scope: CoroutineScope,
    private val engine: FerroPlayerEngine,
    private val dao: MusicDao,
    tasks: Flow<List<DownloadTaskEntity>>,
    private val beforeLoad: () -> Unit
) : MusicSession {
    private val prefs = app.getSharedPreferences("music", Context.MODE_PRIVATE)
    private val coverSearch = OnlineCoverSearch()

    private var loudnessOf: Song? = null
    private var loudness = SongLoudness(0)
    private var loudnessJob: Job? = null

    /** How loud [song] is all along: read when a page first asks, for one song at a time. Main thread only. */
    fun loudness(song: Song): SongLoudness {
        if (loudnessOf?.key != song.key) {
            loudnessOf = song
            loudnessJob?.cancel()
            val job = Job(scope.coroutineContext[Job])
            loudnessJob = job
            loudness = SongLoudness.read(app, song, scope + job)
        }
        return loudness
    }
    val coverArt = CoverArt(app)
    val editor = SongEditor(app)

    private val deviceSongs = MutableStateFlow<List<Song>>(emptyList())
    private val _playback = MutableStateFlow(
        MusicPlayback(
            shuffle = prefs.getBoolean("shuffle", false),
            repeat = runCatching { RepeatMode.valueOf(prefs.getString("repeat", null)!!) }.getOrDefault(RepeatMode.OFF)
        )
    )
    val playback: StateFlow<MusicPlayback> = _playback.asStateFlow()

    /** Null until the owner has answered whether covers may be looked up online. */
    private val _onlineCovers = MutableStateFlow(if (prefs.contains("online")) prefs.getBoolean("online", false) else null)
    val onlineCovers: StateFlow<Boolean?> = _onlineCovers.asStateFlow()

    private val _nowCover = MutableStateFlow<Cover?>(null)
    val nowCover: StateFlow<Cover?> = _nowCover.asStateFlow()

    /** The files the user moved between the music and the recordings, by path: true for a recording. It wins over [SongFilter]. */
    private val moved = MutableStateFlow(
        prefs.getStringSet(MOVED_TO_MUSIC, null).orEmpty().associateWith { false } + prefs.getStringSet(MOVED_TO_RECORDINGS, null).orEmpty().associateWith { true }
    )

    private val songs = combine(deviceSongs, tasks, moved) { device, all, moves ->
        val downloads = all.filter {
            it.parsedStatus == DownloadStatus.COMPLETED && it.parsedKind == MediaKind.AUDIO && it.localPath.isNotBlank()
        }.distinctBy { it.localPath }
        val downloadPaths = downloads.mapTo(HashSet()) { it.localPath }
        (device.filter { it.filePath !in downloadPaths && moves[it.filePath] != true } + downloads.filter { moves[it.localPath] != true }.map {
            Song(
                key = it.localPath, title = it.title, artist = it.author, durationMs = it.durationMs,
                mimeType = it.mimeType.ifBlank { "audio/*" }, taskId = it.id, thumbnailUrl = it.thumbnailUrl,
                sourceUrl = it.url.takeIf { url -> url.startsWith("http") }.orEmpty(), addedSec = it.createdAtMillis / 1000
            )
        }).sortedBy { it.title.lowercase() }
    }

    val library: StateFlow<MusicLibrary> = combine(
        songs, dao.observePlaylists(), dao.observePlaylistSongs(), dao.observeFavourites(), dao.observeCovers()
    ) { all, lists, members, favourites, covers ->
        val byKey = all.associateBy { it.key }
        val memberKeys = members.groupBy { it.playlistId }
        MusicLibrary(
            songs = all,
            playlists = lists.map { list ->
                Playlist(list.id, list.name, memberKeys[list.id].orEmpty().sortedBy { it.position }.mapNotNull { byKey[it.songKey] })
            },
            favourites = favourites.map { it.songKey }.toSet(),
            covers = covers.associate { row ->
                row.songKey to CoverChoice(runCatching { CoverSource.valueOf(row.source) }.getOrDefault(CoverSource.MISSED), row.path)
            }
        )
    }.stateIn(scope, SharingStarted.Eagerly, MusicLibrary())

    private val loadLock = Mutex()
    private var keyBeforeLoad = ""
    private var reached = false
    private var armed = false
    private var failures = 0
    private var coverJob: Job? = null
    private var searchJob: Job? = null

    init {
        engine.musicSession = this
        scope.launch { engine.state.collect(::onPlayerState) }
    }

    // --- Playing ---------------------------------------------------------------------------

    override val isActive: Boolean get() = _playback.value.queue != null
    override val artwork: Bitmap? get() = _nowCover.value?.image

    /** Only the sound starts: the page stays, and the record player opens from the small player. */
    fun play(list: List<Song>, start: Song, shuffle: Boolean = _playback.value.shuffle) {
        failures = 0
        saveModes(shuffle, _playback.value.repeat)
        _playback.update { it.copy(queue = MusicQueue.of(list, start, shuffle, it.repeat, Random.Default)) }
        loadCurrent()
    }

    /** Whether the current song of the queue sounds right now. */
    val isPlaying: Flow<Boolean> = combine(engine.state, _playback) { player, playback ->
        player.isPlaying && !player.eofReached && player.mediaKey == playback.queue?.current?.key
    }.distinctUntilChanged()

    fun togglePlayPause() = engine.togglePlayPause()

    fun next() {
        val moved = _playback.value.queue?.next(auto = false) ?: return
        moveTo(moved)
    }

    override fun skipNext() = next()

    override fun skipPrevious() {
        val queue = _playback.value.queue ?: return
        if (engine.state.value.positionMs > 3_000L) engine.seekTo(0L) else moveTo(queue.previous())
    }

    fun toggleShuffle() {
        val on = !_playback.value.shuffle
        saveModes(on, _playback.value.repeat)
        _playback.update { it.copy(queue = it.queue?.withShuffle(on, Random.Default)) }
    }

    fun cycleRepeat() {
        val mode = RepeatMode.entries[(_playback.value.repeat.ordinal + 1) % RepeatMode.entries.size]
        saveModes(_playback.value.shuffle, mode)
        _playback.update { it.copy(queue = it.queue?.copy(repeat = mode)) }
    }

    fun setPlayerOpen(open: Boolean) = _playback.update { it.copy(isPlayerOpen = open && it.queue != null) }

    override fun onPlayerClosed() = endSession()

    fun release() = endSession()

    private fun saveModes(shuffle: Boolean, repeat: RepeatMode) {
        prefs.edit().putBoolean("shuffle", shuffle).putString("repeat", repeat.name).apply()
        _playback.update { it.copy(shuffle = shuffle, repeat = repeat) }
    }

    private fun moveTo(queue: MusicQueue) {
        _playback.update { it.copy(queue = queue) }
        loadCurrent()
    }

    private fun loadCurrent(startAtMs: Long = 0L, paused: Boolean = false) {
        val song = _playback.value.queue?.current ?: return
        beforeLoad()
        keyBeforeLoad = engine.state.value.mediaKey
        reached = false
        armed = false
        refreshNowCover()
        scope.launch {
            // One load at a time: quick taps on "next" must not leave two songs sounding together
            loadLock.withLock {
                if (_playback.value.queue?.current?.key != song.key) return@withLock
                if (song.key.startsWith("content://")) {
                    engine.loadUri(
                        uri = Uri.parse(song.key), title = song.title, author = song.artist,
                        durationHintMs = song.durationMs, isVideo = false, initialPositionMs = startAtMs, initialSpeed = 1f
                    )
                } else {
                    engine.loadFile(
                        file = File(song.key), title = song.title, author = song.artist,
                        thumbnailUrl = song.thumbnailUrl, sourceUrl = song.sourceUrl, initialPositionMs = startAtMs, initialSpeed = 1f
                    )
                }
                if (paused) engine.pause()
            }
        }
    }

    private fun onPlayerState(ps: PlayerUiState) {
        val queue = _playback.value.queue ?: return
        when {
            ps.isLoaded && ps.mediaKey == queue.current.key -> {
                reached = true
                if (ps.errorMessage != null) {
                    if (armed || !ps.isPlaying) onSongFailed()
                    return
                }
                if (ps.isPlaying && ps.positionMs > 1_000L) failures = 0
                if (!ps.eofReached) {
                    armed = true
                } else if (armed) {
                    armed = false
                    onSongEnded(queue)
                }
            }
            ps.isLoaded && ps.mediaKey.isNotBlank() -> {
                val isOurs = queue.source.any { it.key == ps.mediaKey }
                // Something else was opened, for example a video: the queue must not take over when it ends
                if (reached || (!isOurs && ps.mediaKey != keyBeforeLoad)) endSession()
            }
            !ps.isLoaded && ps.errorMessage != null -> onSongFailed()
        }
    }

    private fun onSongEnded(queue: MusicQueue) {
        queue.next(auto = true)?.let(::moveTo)
    }

    private fun onSongFailed() {
        val queue = _playback.value.queue ?: return
        failures++
        armed = false
        val following = queue.next(auto = false)
        if (failures < queue.order.size && following != null) moveTo(following)
    }

    private fun endSession() {
        if (_playback.value.queue == null) return
        _playback.update { it.copy(queue = null, isPlayerOpen = false) }
        _nowCover.value = null
    }

    private fun refreshNowCover() {
        val song = _playback.value.queue?.current ?: return
        coverJob?.cancel()
        coverJob = scope.launch {
            val cover = coverArt.load(song, library.value.covers[song.key], small = false)
            if (_playback.value.queue?.current?.key == song.key) {
                _nowCover.value = cover
                engine.refreshNotification()
            }
        }
    }

    // --- Library ---------------------------------------------------------------------------

    fun scan() {
        scope.launch {
            deviceSongs.value = withContext(Dispatchers.IO) { queryDeviceSongs() }
            startCoverSearch()
        }
    }

    /** Whether the editor lists the file at [path] with the recordings; what this app made is music until the user moves it. */
    fun isRecording(path: String): Boolean =
        moved.value[path] ?: (SongFilter.isRecording(path) && library.value.songs.none { it.key == path })

    fun move(path: String, toRecordings: Boolean) {
        keepMoved(moved.value + (path to toRecordings))
        scope.launch { deviceSongs.value = withContext(Dispatchers.IO) { queryDeviceSongs() } }
    }

    private fun keepMoved(moves: Map<String, Boolean>) {
        moved.value = moves
        prefs.edit()
            .putStringSet(MOVED_TO_RECORDINGS, moves.filterValues { it }.keys)
            .putStringSet(MOVED_TO_MUSIC, moves.filterValues { !it }.keys)
            .apply()
    }

    private fun queryDeviceSongs(): List<Song> = runCatching {
        val columns = buildList {
            add(MediaStore.Audio.Media._ID)
            add(MediaStore.Audio.Media.TITLE)
            add(MediaStore.Audio.Media.ARTIST)
            add(MediaStore.Audio.Media.DURATION)
            add(MediaStore.Audio.Media.MIME_TYPE)
            add(MediaStore.Audio.Media.DATE_ADDED)
            @Suppress("DEPRECATION") add(MediaStore.Audio.Media.DATA)
        }
        val recordings = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) " AND ${MediaStore.Audio.Media.IS_RECORDING} = 0" else ""
        val back = moved.value.filterValues { !it }.keys
        app.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, columns.toTypedArray(),
            @Suppress("DEPRECATION") "(${MediaStore.Audio.Media.IS_MUSIC} != 0$recordings) OR ${MediaStore.Audio.Media.DATA} IN (${back.joinToString { "?" }})", back.toTypedArray(), null
        )?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val path = c.getString(6).orEmpty()
                    if (path !in back && !SongFilter.isMusic(path)) continue
                    add(
                        Song(
                            key = "${MediaStore.Audio.Media.EXTERNAL_CONTENT_URI}/${c.getLong(0)}",
                            title = c.getString(1).orEmpty(),
                            artist = c.getString(2).orEmpty().takeIf { it != MediaStore.UNKNOWN_STRING }.orEmpty(),
                            durationMs = c.getLong(3),
                            mimeType = c.getString(4) ?: "audio/*",
                            addedSec = c.getLong(5),
                            filePath = c.getString(6).orEmpty()
                        )
                    )
                }
            }
        }
    }.getOrNull().orEmpty()

    fun toggleFavourite(song: Song) = scope.launch {
        if (song.key in library.value.favourites) dao.removeFavourite(song.key) else dao.addFavourite(FavouriteSongEntity(song.key))
    }

    fun createPlaylist(name: String, songs: List<Song>) = scope.launch {
        val id = dao.insertPlaylist(PlaylistEntity(name = name.trim()))
        songs.forEach { dao.appendToPlaylist(id, it.key) }
    }

    fun renamePlaylist(id: Long, name: String) = scope.launch { dao.renamePlaylist(id, name.trim()) }
    fun deletePlaylist(id: Long) = scope.launch { dao.deletePlaylist(id) }
    fun addToPlaylist(id: Long, song: Song) = scope.launch { dao.appendToPlaylist(id, song.key) }
    fun removeFromPlaylist(id: Long, song: Song) = scope.launch { dao.removeFromPlaylist(id, song.key) }
    fun reorderPlaylist(id: Long, songs: List<Song>) = scope.launch { dao.reorderPlaylist(id, songs.map { it.key }) }

    /** Null when it worked. */
    suspend fun edit(song: Song, old: SongDetails, new: SongDetails): SongEditProblem? {
        val before = engine.state.value
        val isLoaded = before.isLoaded && before.mediaKey == song.key
        // The file is replaced below: a player still reading it would think the song has ended
        if (isLoaded && before.isPlaying) engine.pause()
        val problem = try {
            val path = editor.apply(song, old, new)
            val edited = song.copy(
                key = if (song.taskId != null) path else song.key,
                title = new.title.trim().ifEmpty { File(path).nameWithoutExtension }, artist = new.artist.trim(),
                filePath = if (song.taskId != null) song.filePath else path
            )
            val oldPath = if (song.taskId != null) song.key else song.filePath
            moved.value[oldPath]?.let { keepMoved(moved.value - oldPath + (path to it)) }
            if (song.taskId != null) dao.downloadEdited(song.taskId, edited.title, edited.artist, song.key, edited.key)
            else deviceSongs.value = withContext(Dispatchers.IO) { queryDeviceSongs() }
            _playback.update { it.copy(queue = it.queue?.withSong(song.key, edited)) }
            null
        } catch (e: SongEditException) {
            e.problem
        }
        if (isLoaded && _playback.value.queue != null) loadCurrent(before.positionMs, paused = !before.isPlaying)
        return problem
    }

    // --- Covers ----------------------------------------------------------------------------

    fun pickCover(song: Song, picture: Uri) = scope.launch {
        val file = File(CoverArt.folder(app), "${UUID.randomUUID()}.img")
        val copied = withContext(Dispatchers.IO) {
            runCatching {
                app.contentResolver.openInputStream(picture)!!.use { input -> file.outputStream().use(input::copyTo) }
            }.onFailure { file.delete() }.isSuccess
        }
        if (copied) chooseCover(song, CoverSource.PICKED, file.path)
    }

    fun removeCover(song: Song) = scope.launch { chooseCover(song, CoverSource.NONE, "") }

    fun restoreCover(song: Song) = scope.launch {
        dropOldFile(song)
        dao.clearCover(song.key)
        refreshAfterChange(song, null)
    }

    private suspend fun chooseCover(song: Song, source: CoverSource, path: String) {
        dropOldFile(song)
        dao.setCover(SongCoverEntity(song.key, source.name, path))
        refreshAfterChange(song, CoverChoice(source, path))
    }

    private fun dropOldFile(song: Song) {
        library.value.covers[song.key]?.path?.takeIf { it.isNotBlank() }?.let { File(it).delete() }
    }

    private suspend fun refreshAfterChange(song: Song, choice: CoverChoice?) {
        if (_playback.value.queue?.current?.key != song.key) return
        _nowCover.value = coverArt.load(song, choice, small = false)
        engine.refreshNotification()
    }

    fun setOnlineCovers(on: Boolean) {
        prefs.edit().putBoolean("online", on).apply()
        _onlineCovers.value = on
        if (on) startCoverSearch() else searchJob?.cancel()
    }

    private fun startCoverSearch() {
        if (_onlineCovers.value != true || searchJob?.isActive == true) return
        searchJob = scope.launch {
            for (song in library.value.songs) {
                if (library.value.covers.containsKey(song.key) || !CoverMatchPolicy.canSearch(song) || coverArt.hasOwnCover(song)) continue
                try {
                    val url = coverSearch.findArtworkUrl(song)
                    if (url == null) {
                        dao.setCover(SongCoverEntity(song.key, CoverSource.MISSED.name))
                    } else {
                        val file = File(CoverArt.folder(app), "${UUID.randomUUID()}.jpg")
                        coverSearch.download(url, file)
                        chooseCover(song, CoverSource.ONLINE, file.path)
                    }
                } catch (_: IOException) {
                    return@launch // No network: tried again at the next scan
                }
                delay(3_500L) // The catalogue allows about 20 requests a minute
            }
        }
    }
}
