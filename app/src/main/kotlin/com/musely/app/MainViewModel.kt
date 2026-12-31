package com.musely.app

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.TextureView
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.musely.app.download.DownloadCenter
import com.musely.app.download.DownloadEvent
import com.musely.app.ui.computeMediaItemMoveInsertionIndex
import java.lang.ref.WeakReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

data class PlaybackState(
    val song: Song? = null,
    val isPlaying: Boolean = false,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val durationMs: Long = 0,
    /** The song that plays after the current one, if the queue has one. */
    val nextSong: Song? = null,
    val queue: List<Song> = emptyList(),
    val currentQueueIndex: Int = -1,
    val videoMode: VideoPlaybackMode = VideoPlaybackMode.Video,
    val videoDimensions: VideoDimensions = VideoDimensions(),
    val videoFrameRendered: Boolean = false,
    val isRenderingVideo: Boolean = false,
)

private const val UPDATER_PREFS_NAME = "musely_updater_prefs"
private const val KEY_LAST_UPDATE_CHECK_MS = "last_update_check_ms"
private const val PERIODIC_SAVE_INTERVAL_MS = 10_000L

/**
 * Maps drag-and-drop indices from a hidden-filtered [visibleSongIds] list into raw indices
 * within [rawSongIds] so hidden tracks never misalign swaps.
 */
internal fun mapVisibleMoveToRawIndices(
    rawSongIds: List<Long>,
    visibleSongIds: List<Long>,
    fromIndex: Int,
    toIndex: Int,
): Pair<Int, Int>? {
    if (fromIndex !in visibleSongIds.indices || toIndex !in visibleSongIds.indices || fromIndex == toIndex) {
        return null
    }
    val fromId = visibleSongIds[fromIndex]
    val toId = visibleSongIds[toIndex]
    val rawFrom = rawSongIds.indexOf(fromId)
    val rawTo = rawSongIds.indexOf(toId)
    if (rawFrom < 0 || rawTo < 0 || rawFrom == rawTo) return null
    return rawFrom to rawTo
}

/** Returns queue indices matching [songId] in descending order for safe removal. */
internal fun findMatchingQueueIndicesDescending(mediaIds: List<String>, songId: Long): List<Int> {
    val target = songId.toString()
    val indices = ArrayList<Int>()
    for (i in mediaIds.lastIndex downTo 0) {
        if (mediaIds[i] == target) {
            indices += i
        }
    }
    return indices
}

/**
 * Resolves the next [UpdateStatus] after a check completes, preserving [UpdateStatus.Available]
 * when a background check encounters a transient error.
 */
internal fun resolveUpdateStatusAfterCheck(
    current: UpdateStatus,
    result: UpdateStatus,
    isManual: Boolean,
): UpdateStatus {
    if (isManual) return result
    if (result is UpdateStatus.Available) return result
    if (result is UpdateStatus.Error) return current
    return if (current is UpdateStatus.Available) current else result
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val store = PlaylistStore.shared(app)
    private val playbackStateStore = PlaybackStateStore(app)
    private var savedPlaybackState: SavedPlaybackState = playbackStateStore.load()
    private var lastSavedState: SavedPlaybackState? = null
    private val pendingStateSaves = Channel<Pair<Long, SavedPlaybackState>>(Channel.CONFLATED)
    private val savedWriteLock = Any()
    private var nextSaveSeq: Long = 0L
    private var lastCommittedSaveSeq: Long = 0L
    private val _userState = MutableStateFlow(store.loadState())

    private val _allSongs = MutableStateFlow<List<Song>>(emptyList())
    val allSongs: StateFlow<List<Song>> = _allSongs

    private val _allVideos = MutableStateFlow<List<Song>>(emptyList())
    val allVideos: StateFlow<List<Song>> = _allVideos

    val hiddenIds: StateFlow<Set<Long>> = _userState
        .map { it.hiddenSongIds }
        .stateIn(viewModelScope, SharingStarted.Eagerly, _userState.value.hiddenSongIds)

    private val starredOrder: StateFlow<List<Long>> = _userState
        .map { it.starredSongIds }
        .stateIn(viewModelScope, SharingStarted.Eagerly, _userState.value.starredSongIds)

    val songs: StateFlow<List<Song>> = combine(_allSongs, hiddenIds, starredOrder) { all, hidden, order ->
        val visible = if (hidden.isEmpty()) all else all.filterNot { it.id in hidden }
        visible.sortStarredFirst(order)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val videos: StateFlow<List<Song>> = combine(_allVideos, hiddenIds, starredOrder) { all, hidden, order ->
        val visible = if (hidden.isEmpty()) all else all.filterNot { it.id in hidden }
        visible.sortStarredFirst(order)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val allVisibleTracks: StateFlow<List<Song>> = combine(songs, videos) { s, v -> s + v }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val hiddenSongs: StateFlow<List<Song>> = combine(_allSongs, _allVideos, hiddenIds) { s, v, hidden ->
        if (hidden.isEmpty()) emptyList() else (s + v).filter { it.id in hidden }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val starredIds: StateFlow<Set<Long>> = _userState
        .map { it.starredSongIds.toSet() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, _userState.value.starredSongIds.toSet())

    val playlists: StateFlow<List<Playlist>> = _userState
        .map { buildPlaylistsWithStarred(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, buildPlaylistsWithStarred(_userState.value))

    private val _loaded = MutableStateFlow(false)
    /** False until the first library scan has finished. */
    val loaded: StateFlow<Boolean> = _loaded

    val query = MutableStateFlow("")

    val results: StateFlow<List<Song>> = combine(allVisibleTracks, query, starredOrder) { tracks, q, order ->
        tracks.search(q).sortStarredFirst(order)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val albums: StateFlow<List<Album>> = songs.map { it.toAlbums() }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val artists: StateFlow<List<Artist>> = songs.map { it.toArtists() }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _playback = MutableStateFlow(
        PlaybackState(
            shuffle = savedPlaybackState.shuffleEnabled,
            repeatMode = sanitizeRepeatMode(savedPlaybackState.repeatMode),
            videoMode = savedPlaybackState.videoMode,
        ),
    )
    val playback: StateFlow<PlaybackState> = _playback

    private val _playbackMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val playbackMessages: SharedFlow<String> = _playbackMessages

    private val _openPlayerEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val openPlayerEvents: SharedFlow<Unit> = _openPlayerEvents

    val installedVersion: String = getAppVersion(app)
    private val _updateStatus = MutableStateFlow<UpdateStatus>(UpdateStatus.Idle)
    val updateStatus: StateFlow<UpdateStatus> = _updateStatus
    private val updaterPrefs = app.getSharedPreferences(UPDATER_PREFS_NAME, Context.MODE_PRIVATE)
    private var startupUpdateChecked = false
    private var updateJob: Job? = null

    private var songsById: Map<Long, Song> = emptyMap()
    private var queueMediaIndices: List<Int> = emptyList()
    private var controller: MediaController? = null
    private val controllerFuture: ListenableFuture<MediaController>
    private var loadJob: Job? = null
    private var periodicSaveJob: Job? = null
    private var lastWarnedMediaId: String? = null
    private var videoMode: VideoPlaybackMode = savedPlaybackState.videoMode
    private var isPlayerVisible: Boolean = false
    private var isAppInForeground: Boolean = true
    private var videoDimensions: VideoDimensions = VideoDimensions()
    private var videoFrameRendered: Boolean = false
    private var attachedTextureView: WeakReference<TextureView>? = null
    private var modesRestored: Boolean = false
    private var restoreCompleted: Boolean = false
    private var isApplyingRestore: Boolean = false
    private var userChangedVideoMode: Boolean = false
    private var libraryScanAttempted: Boolean = false
    private var audioScanSucceeded: Boolean = false
    private var videoScanSucceeded: Boolean = false
    private var pendingRestoredTrackId: Long? = null
    private var pendingRestoredPositionMs: Long = 0L
    private var preservedUnpermittedSavedState: SavedPlaybackState? = null

    internal object PlaybackMessages {
        fun videoTrackAudioWarning(
            song: Song?,
            hasGroups: Boolean,
            hasAudioGroup: Boolean,
            hasSupportedAudio: Boolean,
            audioOnly: Boolean = true,
        ): String? {
            if (song == null || !song.isVideo || !hasGroups) return null
            return when {
                !hasAudioGroup -> if (audioOnly) "\"${song.title}\" has no audio track" else null
                !hasSupportedAudio -> "Audio format in \"${song.title}\" is not supported"
                else -> null
            }
        }

        fun playbackErrorMessage(song: Song?, videoMode: Boolean = false): String = when {
            song == null -> "Unable to play this track"
            song.isVideo && !videoMode -> "Unable to play audio from \"${song.title}\""
            else -> "Unable to play \"${song.title}\""
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = syncPlayback()

        override fun onMediaItemTransition(
            mediaItem: MediaItem?,
            reason: Int,
        ) {
            if (mediaItem?.mediaId != lastWarnedMediaId) {
                lastWarnedMediaId = null
            }
            val newTrackId = mediaItem?.mediaId?.toLongOrNull()
            if (pendingRestoredTrackId != null && newTrackId != pendingRestoredTrackId) {
                pendingRestoredTrackId = null
                pendingRestoredPositionMs = 0L
            }
            videoFrameRendered = false
            videoDimensions = VideoDimensions()
            applyVideoRenderingState()
            syncPlayback()
            if (restoreCompleted && !isApplyingRestore &&
                reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED
            ) {
                savePlaybackState()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                pendingRestoredTrackId = null
                pendingRestoredPositionMs = 0L
            }
            updatePeriodicSaveLoop(isPlaying)
            if (!isPlaying && restoreCompleted && !isApplyingRestore) {
                savePlaybackState()
            }
            syncPlayback()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) {
                pendingRestoredTrackId = null
                pendingRestoredPositionMs = 0L
            } else if (restoreCompleted && !isApplyingRestore) {
                savePlaybackState()
            }
            syncPlayback()
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            if (restoreCompleted && !isApplyingRestore) {
                savePlaybackState(shuffleOverride = shuffleModeEnabled)
            }
            syncPlayback()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            if (restoreCompleted && !isApplyingRestore) {
                savePlaybackState(repeatModeOverride = repeatMode)
            }
            syncPlayback()
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            videoDimensions = if (videoSize.width > 0 && videoSize.height > 0) {
                VideoDimensions(
                    width = videoSize.width,
                    height = videoSize.height,
                    pixelWidthHeightRatio = videoSize.pixelWidthHeightRatio,
                )
            } else {
                VideoDimensions()
            }
            syncPlayback()
        }

        override fun onRenderedFirstFrame() {
            if (!videoFrameRendered) {
                videoFrameRendered = true
                syncPlayback()
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            checkVideoTrackAudioWarning(tracks)
        }

        override fun onPlayerError(error: PlaybackException) {
            val song = controller?.currentMediaItem?.let(::songFor)
            _playbackMessages.tryEmit(
                PlaybackMessages.playbackErrorMessage(
                    song = song,
                    videoMode = videoMode == VideoPlaybackMode.Video,
                ),
            )
            syncPlayback()
        }
    }

    private fun checkVideoTrackAudioWarning(tracks: Tracks) {
        val c = controller ?: return
        val currentItem = c.currentMediaItem ?: return
        if (currentItem.mediaId != lastWarnedMediaId) {
            lastWarnedMediaId = null
        }
        val song = songFor(currentItem) ?: return
        val audioGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        val message = PlaybackMessages.videoTrackAudioWarning(
            song = song,
            hasGroups = tracks.groups.isNotEmpty(),
            hasAudioGroup = audioGroups.isNotEmpty(),
            hasSupportedAudio = audioGroups.any { it.isSupported },
            audioOnly = videoMode == VideoPlaybackMode.AudioOnly,
        )
        if (message != null && lastWarnedMediaId != currentItem.mediaId) {
            lastWarnedMediaId = currentItem.mediaId
            _playbackMessages.tryEmit(message)
        }
    }

    /** Rescans when audio or video files are added or removed while the app is open. */
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = loadLibrary(debounceMs = 800)
    }

    init {
        viewModelScope.launch(Dispatchers.IO) {
            for ((seq, state) in pendingStateSaves) {
                commitPlaybackState(seq, state)
            }
        }
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(app, token).buildAsync()
        controllerFuture.addListener({
            controller = runCatching { controllerFuture.get() }.getOrNull()
            controller?.let { c ->
                c.addListener(playerListener)
                val size = c.videoSize
                if (size.width > 0 && size.height > 0) {
                    videoDimensions = VideoDimensions(
                        width = size.width,
                        height = size.height,
                        pixelWidthHeightRatio = size.pixelWidthHeightRatio,
                    )
                }
                if (c.mediaItemCount == 0) {
                    if (!modesRestored) {
                        modesRestored = true
                        c.shuffleModeEnabled = savedPlaybackState.shuffleEnabled
                        c.repeatMode = sanitizeRepeatMode(savedPlaybackState.repeatMode)
                    }
                    applyVideoRenderingState()
                    syncPlayback()
                    maybeRestoreQueue()
                } else {
                    // An active PlaybackService already owns the queue and modes.
                    modesRestored = true
                    restoreCompleted = true
                    applyVideoRenderingState()
                    syncPlayback()
                    updatePeriodicSaveLoop(c.isPlaying)
                }
            }
        }, ContextCompat.getMainExecutor(app))
        app.contentResolver.registerContentObserver(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer,
        )
        app.contentResolver.registerContentObserver(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer,
        )
        checkForUpdatesOnStartup()
        DownloadCenter.init(app)
        viewModelScope.launch {
            // Finished downloads may have been added to playlists by the download queue.
            DownloadCenter.events.collect { event ->
                val touchedPlaylists = when (event) {
                    is DownloadEvent.Completed -> event.item.request.playlistId != null
                    is DownloadEvent.BatchFinished -> event.playlistId != null
                }
                if (touchedPlaylists) refreshUserState()
            }
        }
    }

    fun loadLibrary(debounceMs: Long = 0) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            delay(debounceMs)
            ArtCache.clearMissing()
            val app = getApplication<Application>()
            val canReadAudio = hasAudioAccess(app)
            val canReadVideos = hasVideoAccess(app)
            val canPruneVideos = hasFullVideoAccess(app)

            val audioResult = withContext(Dispatchers.IO) {
                if (canReadAudio) runCatching { loadSongs(app) } else Result.failure(SecurityException())
            }
            val videoResult = withContext(Dispatchers.IO) {
                if (canReadVideos) runCatching { loadVideos(app) } else Result.failure(SecurityException())
            }

            val audioList = audioResult.getOrDefault(emptyList())
            val videoList = videoResult.getOrDefault(emptyList())
            val existingIds = buildSet(audioList.size + videoList.size) {
                audioList.forEach { add(it.id) }
                videoList.forEach { add(it.id) }
            }

            withContext(Dispatchers.IO) {
                store.pruneSongs(
                    // A download saved during this scan isn't in the snapshot; keep its playlist entries.
                    existingSongIds = existingIds + DownloadCenter.recentlySavedTrackIds(),
                    pruneAudio = canReadAudio && audioResult.isSuccess,
                    pruneVideos = canPruneVideos && videoResult.isSuccess,
                )
            }
            songsById = (audioList + videoList).associateBy { it.id }
            _allSongs.value = audioList
            _allVideos.value = videoList
            refreshUserState()
            audioScanSucceeded = canReadAudio && audioResult.isSuccess
            videoScanSucceeded = canReadVideos && videoResult.isSuccess
            libraryScanAttempted = true
            _loaded.value = true
            applyVideoRenderingState()
            syncPlayback()
            maybeRestoreQueue()
        }
    }

    private fun refreshUserState() {
        _userState.value = store.loadState()
    }

    fun createPlaylist(name: String): Playlist? =
        store.createPlaylist(name)?.also { refreshUserState() }

    fun renamePlaylist(playlistId: String, newName: String): Boolean =
        store.renamePlaylist(playlistId, newName).also { if (it) refreshUserState() }

    fun deletePlaylist(playlistId: String): Boolean =
        store.deletePlaylist(playlistId).also { if (it) refreshUserState() }

    fun addSongToPlaylist(playlistId: String, songId: Long): Boolean =
        store.addSongToPlaylist(playlistId, songId).also { if (it) refreshUserState() }

    fun addSongsToPlaylist(playlistId: String, songIds: List<Long>): Boolean =
        store.addSongsToPlaylist(playlistId, songIds).also { if (it) refreshUserState() }

    fun removeSongFromPlaylist(playlistId: String, index: Int): Boolean =
        store.removeSongFromPlaylist(playlistId, index).also { if (it) refreshUserState() }

    fun removeSongIdFromPlaylist(playlistId: String, songId: Long): Boolean =
        store.removeSongIdFromPlaylist(playlistId, songId).also { if (it) refreshUserState() }

    fun moveSongInPlaylist(
        playlistId: String,
        visibleSongIds: List<Long>,
        fromIndex: Int,
        toIndex: Int,
    ): Boolean {
        val state = _userState.value
        val rawSongIds = if (playlistId == PlaylistStore.STARRED_PLAYLIST_ID) {
            state.starredSongIds
        } else {
            state.playlists.firstOrNull { it.id == playlistId }?.songIds ?: return false
        }
        val (rawFrom, rawTo) = mapVisibleMoveToRawIndices(
            rawSongIds = rawSongIds,
            visibleSongIds = visibleSongIds,
            fromIndex = fromIndex,
            toIndex = toIndex,
        ) ?: return false
        return store.moveSongInPlaylist(playlistId, rawFrom, rawTo).also {
            if (it) refreshUserState()
        }
    }

    fun toggleStar(songId: Long): Boolean =
        store.toggleStar(songId).also { refreshUserState() }

    fun setStarred(songId: Long, starred: Boolean) {
        store.setStarred(songId, starred)
        refreshUserState()
    }

    fun hideSong(songId: Long) {
        store.hideSong(songId)
        refreshUserState()
        if (_playback.value.song?.id == songId) {
            removeSongFromQueue(songId)
        }
    }

    fun unhideSong(songId: Long) {
        store.unhideSong(songId)
        refreshUserState()
    }

    fun unhideAll() {
        store.unhideAll()
        refreshUserState()
    }

    fun buildBackup(settings: BackupSettings): MuselyBackup =
        createMuselyBackup(
            userState = store.loadState(),
            allTracks = _allSongs.value + _allVideos.value,
            settings = settings,
        )

    fun restoreBackup(backup: MuselyBackup): BackupRestoreSummary {
        val current = store.loadState()
        val result = mergeBackupIntoState(
            current = current,
            backup = backup,
            allTracks = _allSongs.value + _allVideos.value,
        )
        store.replaceState(result.nextState)
        refreshUserState()
        return BackupRestoreSummary(
            playlistsMerged = result.playlistsMerged,
            starredAdded = result.starredAdded,
            hiddenAdded = result.hiddenAdded,
            matchedTracks = result.matchedTracks,
            skippedTracks = result.skippedTracks,
        )
    }

    suspend fun loadFileInfo(song: Song): SongFileInfo = withContext(Dispatchers.IO) {
        loadSongFileInfo(getApplication(), song)
    }

    suspend fun requestDeleteSong(song: Song): DeleteSongOutcome {
        val outcome = withContext(Dispatchers.IO) {
            deleteSongFromDevice(getApplication(), song)
        }
        if (outcome is DeleteSongOutcome.Deleted) {
            onSongDeleted(song.id)
        }
        return outcome
    }

    fun onSongDeleted(songId: Long) {
        store.removeDeletedSong(songId)
        refreshUserState()
        val remainingSongs = _allSongs.value.filterNot { it.id == songId }
        val remainingVideos = _allVideos.value.filterNot { it.id == songId }
        songsById = (remainingSongs + remainingVideos).associateBy { it.id }
        _allSongs.value = remainingSongs
        _allVideos.value = remainingVideos
        removeSongFromQueue(songId)
        loadLibrary()
    }

    fun checkForUpdatesOnStartup() {
        if (startupUpdateChecked) return
        startupUpdateChecked = true
        launchUpdateCheck(isManual = false)
    }

    fun checkForUpdatesOnResume() {
        val nowMs = System.currentTimeMillis()
        val lastCheckedMs = updaterPrefs.getLong(KEY_LAST_UPDATE_CHECK_MS, 0L)
        if (!shouldCheckThrottled(nowMs, lastCheckedMs)) return
        launchUpdateCheck(isManual = false)
    }

    fun checkForUpdatesManually() {
        launchUpdateCheck(isManual = true)
    }

    fun openUpdateUrl(url: String): Boolean = com.musely.app.openUrl(getApplication(), url)

    private fun launchUpdateCheck(isManual: Boolean) {
        if (updateJob?.isActive == true && !isManual) return
        updateJob?.cancel()
        updateJob = viewModelScope.launch {
            if (isManual) {
                _updateStatus.value = UpdateStatus.Checking
            }
            val result = checkForUpdate(getApplication())
            if (result !is UpdateStatus.Error) {
                updaterPrefs.edit()
                    .putLong(KEY_LAST_UPDATE_CHECK_MS, System.currentTimeMillis())
                    .apply()
            }
            _updateStatus.value = resolveUpdateStatusAfterCheck(
                current = _updateStatus.value,
                result = result,
                isManual = isManual,
            )
        }
    }

    private fun removeSongFromQueue(songId: Long) {
        val c = controller ?: return
        val mediaIds = (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId }
        val indices = findMatchingQueueIndicesDescending(mediaIds, songId)
        if (indices.isEmpty()) return
        if (pendingRestoredTrackId == songId) {
            pendingRestoredTrackId = null
            pendingRestoredPositionMs = 0L
        }
        for (index in indices) {
            c.removeMediaItem(index)
        }
        syncPlayback()
        savePlaybackState()
    }

    private fun maybeRestoreQueue() {
        if (restoreCompleted) return
        val c = controller ?: return
        if (c.mediaItemCount > 0) {
            restoreCompleted = true
            updatePeriodicSaveLoop(c.isPlaying)
            return
        }
        val app = getApplication<Application>()
        val canReadAudio = hasAudioAccess(app)
        val canReadVideos = hasVideoAccess(app)
        if (shouldDeferPlaybackRestore(
                savedQueueTrackIds = savedPlaybackState.queueTrackIds,
                canReadAudio = canReadAudio,
                canReadVideos = canReadVideos,
                audioScanSucceeded = audioScanSucceeded,
                videoScanSucceeded = videoScanSucceeded,
                libraryScanAttempted = libraryScanAttempted,
            )
        ) {
            return
        }
        val plan = resolveRestoredPlayback(
            saved = savedPlaybackState,
            availableTracksById = songsById,
            hiddenIds = _userState.value.hiddenSongIds,
        )
        val missingPermissionForSavedTracks = hasMissingPermissionForSavedTracks(
            savedQueueTrackIds = savedPlaybackState.queueTrackIds,
            canReadAudio = canReadAudio,
            canReadVideos = canReadVideos,
        )
        if (!plan.hasQueue) {
            if (!missingPermissionForSavedTracks) {
                restoreCompleted = true
            }
            return
        }

        val currentTrack = plan.queueTracks[plan.currentIndex]
        isApplyingRestore = true
        try {
            restoreCompleted = true
            preservedUnpermittedSavedState = if (missingPermissionForSavedTracks) savedPlaybackState else null
            pendingRestoredTrackId = currentTrack.id
            pendingRestoredPositionMs = plan.positionMs
            if (!userChangedVideoMode) {
                videoMode = plan.videoMode
            }
            videoFrameRendered = false
            videoDimensions = VideoDimensions()
            c.playWhenReady = false
            c.setMediaItems(
                plan.queueTracks.map { it.toMediaItem() },
                plan.currentIndex,
                plan.positionMs,
            )
            applyVideoRenderingState()
            c.prepare()
        } finally {
            isApplyingRestore = false
        }
        syncPlayback()
    }

    private fun persistExplicitModeChange(
        shuffleEnabled: Boolean? = null,
        repeatMode: Int? = null,
        videoMode: VideoPlaybackMode? = null,
    ) {
        val nextSaved = savedPlaybackState.copy(
            shuffleEnabled = shuffleEnabled ?: savedPlaybackState.shuffleEnabled,
            repeatMode = sanitizeRepeatMode(repeatMode ?: savedPlaybackState.repeatMode),
            videoMode = videoMode ?: savedPlaybackState.videoMode,
        )
        savedPlaybackState = nextSaved
        if (!restoreCompleted) {
            writePlaybackState(nextSaved)
        } else {
            savePlaybackState(
                shuffleOverride = shuffleEnabled,
                repeatModeOverride = repeatMode,
                videoModeOverride = videoMode,
            )
        }
    }

    private fun savePlaybackState(
        shuffleOverride: Boolean? = null,
        repeatModeOverride: Int? = null,
        videoModeOverride: VideoPlaybackMode? = null,
        positionOverrideMs: Long? = null,
        flushImmediately: Boolean = false,
    ) {
        if (!restoreCompleted || isApplyingRestore) return
        val c = controller ?: return
        val queueIds = (0 until c.mediaItemCount)
            .mapNotNull { c.getMediaItemAt(it).mediaId.toLongOrNull() }
        val rawCurrentIndex = c.currentMediaItemIndex.takeIf { it in 0 until c.mediaItemCount }
        val rawCurrentId = c.currentMediaItem?.mediaId?.toLongOrNull()
        val currentId = rawCurrentId?.takeIf { it in queueIds }
        val savedQueueIndex = rawCurrentIndex?.takeIf {
            currentId != null && queueIds.getOrNull(it) == currentId
        }
        val positionMs = when {
            currentId == null -> 0L
            positionOverrideMs != null -> positionOverrideMs.coerceAtLeast(0L)
            pendingRestoredTrackId != null && currentId == pendingRestoredTrackId ->
                pendingRestoredPositionMs.coerceAtLeast(0L)
            else -> c.currentPosition.coerceAtLeast(0L)
        }
        val preserved = preservedUnpermittedSavedState
        val snapshot = if (preserved != null) {
            // Keep unpermitted tracks intact until permission returns or the user replaces/edits the queue.
            preserved.copy(
                shuffleEnabled = shuffleOverride ?: c.shuffleModeEnabled,
                repeatMode = sanitizeRepeatMode(repeatModeOverride ?: c.repeatMode),
                videoMode = videoModeOverride ?: videoMode,
            )
        } else {
            SavedPlaybackState(
                queueTrackIds = queueIds,
                currentTrackId = currentId,
                currentQueueIndex = savedQueueIndex,
                positionMs = positionMs,
                shuffleEnabled = shuffleOverride ?: c.shuffleModeEnabled,
                repeatMode = sanitizeRepeatMode(repeatModeOverride ?: c.repeatMode),
                videoMode = videoModeOverride ?: videoMode,
            )
        }
        if (preserved != null) {
            preservedUnpermittedSavedState = snapshot
        }
        savedPlaybackState = snapshot
        writePlaybackState(snapshot, flushImmediately = flushImmediately)
    }

    private fun writePlaybackState(state: SavedPlaybackState, flushImmediately: Boolean = false) {
        if (state == lastSavedState) return
        lastSavedState = state
        val seq = ++nextSaveSeq
        if (flushImmediately) {
            commitPlaybackState(seq, state)
        } else {
            pendingStateSaves.trySend(seq to state)
        }
    }

    private fun commitPlaybackState(seq: Long, state: SavedPlaybackState) {
        synchronized(savedWriteLock) {
            if (seq < lastCommittedSaveSeq) return
            lastCommittedSaveSeq = seq
            playbackStateStore.save(state)
        }
    }

    private fun updatePeriodicSaveLoop(isPlaying: Boolean) {
        if (isPlaying) {
            if (periodicSaveJob?.isActive == true) return
            periodicSaveJob = viewModelScope.launch {
                while (true) {
                    delay(PERIODIC_SAVE_INTERVAL_MS)
                    savePlaybackState()
                }
            }
        } else {
            periodicSaveJob?.cancel()
            periodicSaveJob = null
        }
    }

    private fun syncPlayback() {
        val c = controller ?: return
        val rawCount = c.mediaItemCount
        val rawCurrent = c.currentMediaItemIndex
        val queueEntries = ArrayList<Song>(rawCount)
        val rawIndices = ArrayList<Int>(rawCount)
        var resolvedCurrentIndex = -1
        for (i in 0 until rawCount) {
            val song = songFor(c.getMediaItemAt(i)) ?: continue
            if (i == rawCurrent) {
                resolvedCurrentIndex = queueEntries.size
            }
            queueEntries += song
            rawIndices += i
        }
        queueMediaIndices = rawIndices
        val currentSong = c.currentMediaItem?.let(::songFor)
        val nextIndex = c.nextMediaItemIndex
        val renderingVideo = shouldRenderVideo(
            isVideoTrack = currentSong?.isVideo == true,
            mode = videoMode,
            isPlayerVisible = isPlayerVisible,
            isAppInForeground = isAppInForeground,
        )
        _playback.value = PlaybackState(
            song = currentSong,
            isPlaying = c.isPlaying,
            shuffle = c.shuffleModeEnabled,
            repeatMode = c.repeatMode,
            durationMs = c.duration.coerceAtLeast(0),
            nextSong = if (nextIndex == C.INDEX_UNSET) null else songFor(c.getMediaItemAt(nextIndex)),
            queue = queueEntries,
            currentQueueIndex = resolvedCurrentIndex,
            videoMode = videoMode,
            videoDimensions = videoDimensions,
            videoFrameRendered = videoFrameRendered && renderingVideo,
            isRenderingVideo = renderingVideo,
        )
    }

    private fun resolveControllerQueueIndex(index: Int, controller: MediaController): Int? {
        val rawIndex = queueMediaIndices.getOrNull(index) ?: return null
        return rawIndex.takeIf { it in 0 until controller.mediaItemCount }
    }

    private fun isVideoRenderingDesired(): Boolean {
        val currentSong = controller?.currentMediaItem?.let(::songFor)
        return shouldRenderVideo(
            isVideoTrack = currentSong?.isVideo == true,
            mode = videoMode,
            isPlayerVisible = isPlayerVisible,
            isAppInForeground = isAppInForeground,
        )
    }

    private fun applyVideoRenderingState() {
        val c = controller ?: return
        val renderVideo = isVideoRenderingDesired()
        val params = c.trackSelectionParameters
        val currentlyDisabled = C.TRACK_TYPE_VIDEO in params.disabledTrackTypes
        if (currentlyDisabled == renderVideo) {
            c.trackSelectionParameters = params.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !renderVideo)
                .build()
        }
        if (renderVideo) {
            attachedTextureView?.get()?.let { c.setVideoTextureView(it) }
        } else {
            videoFrameRendered = false
            c.clearVideoSurface()
        }
    }

    fun setVideoMode(mode: VideoPlaybackMode) {
        userChangedVideoMode = true
        if (videoMode == mode) return
        videoMode = mode
        if (mode == VideoPlaybackMode.AudioOnly) {
            videoFrameRendered = false
            controller?.currentTracks?.let(::checkVideoTrackAudioWarning)
        }
        applyVideoRenderingState()
        syncPlayback()
        persistExplicitModeChange(videoMode = mode)
    }

    fun setPlayerVisible(visible: Boolean) {
        if (isPlayerVisible == visible) return
        isPlayerVisible = visible
        applyVideoRenderingState()
        syncPlayback()
    }

    fun setAppInForeground(inForeground: Boolean) {
        if (isAppInForeground == inForeground) return
        isAppInForeground = inForeground
        if (!inForeground) {
            savePlaybackState()
        }
        applyVideoRenderingState()
        syncPlayback()
    }

    fun attachVideoTextureView(textureView: TextureView) {
        attachedTextureView = WeakReference(textureView)
        if (isVideoRenderingDesired()) {
            applyVideoRenderingState()
            syncPlayback()
        }
    }

    fun detachVideoTextureView(textureView: TextureView) {
        if (attachedTextureView?.get() === textureView) {
            attachedTextureView = null
            controller?.clearVideoTextureView(textureView)
            videoFrameRendered = false
        }
    }

    private fun songFor(item: MediaItem): Song? = item.mediaId.toLongOrNull()?.let { songsById[it] }

    /** Replaces the queue with [queue] and starts playing at [index]. */
    fun play(queue: List<Song>, index: Int) {
        if (queue.isEmpty() || index !in queue.indices) return
        val c = controller ?: return
        val target = queue[index]
        restoreCompleted = true
        preservedUnpermittedSavedState = null
        pendingRestoredTrackId = null
        pendingRestoredPositionMs = 0L
        lastWarnedMediaId = null
        if (target.isVideo) {
            userChangedVideoMode = true
            videoMode = VideoPlaybackMode.Video
            videoFrameRendered = false
            videoDimensions = VideoDimensions()
            _openPlayerEvents.tryEmit(Unit)
        }
        c.setMediaItems(queue.map { it.toMediaItem() }, index, 0L)
        applyVideoRenderingState()
        c.prepare()
        c.play()
        syncPlayback()
        savePlaybackState(positionOverrideMs = 0L)
    }

    /** Plays [queue] in order from the top, turning shuffle off. */
    fun playAll(queue: List<Song>) {
        if (queue.isEmpty()) return
        controller?.shuffleModeEnabled = false
        play(queue, 0)
    }

    /** Plays [queue] shuffled, starting from a random song. */
    fun shuffle(queue: List<Song>) {
        if (queue.isEmpty()) return
        controller?.shuffleModeEnabled = true
        play(queue, Random.nextInt(queue.size))
    }

    fun togglePlay() {
        val c = controller ?: return
        if (c.isPlaying) {
            c.pause()
        } else {
            when (c.playbackState) {
                Player.STATE_ENDED -> {
                    lastWarnedMediaId = null
                    pendingRestoredTrackId = null
                    pendingRestoredPositionMs = 0L
                    c.seekTo(0)
                    c.play()
                }
                Player.STATE_IDLE -> if (c.mediaItemCount > 0) {
                    lastWarnedMediaId = null
                    c.prepare()
                    c.play()
                }
                else -> c.play()
            }
        }
    }

    fun next() {
        val c = controller ?: return
        pendingRestoredTrackId = null
        pendingRestoredPositionMs = 0L
        c.seekToNextMediaItem()
    }

    fun previous() {
        val c = controller ?: return
        pendingRestoredTrackId = null
        pendingRestoredPositionMs = 0L
        c.seekToPrevious()
    }

    fun skipToQueueIndex(index: Int) {
        val c = controller ?: return
        val rawIndex = resolveControllerQueueIndex(index, c) ?: return
        if (rawIndex == c.currentMediaItemIndex) {
            if (!c.isPlaying) togglePlay()
            return
        }
        pendingRestoredTrackId = null
        pendingRestoredPositionMs = 0L
        lastWarnedMediaId = null
        c.seekTo(rawIndex, 0L)
        if (c.playbackState == Player.STATE_IDLE) {
            c.prepare()
        }
        c.play()
        syncPlayback()
        savePlaybackState(positionOverrideMs = 0L)
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val c = controller ?: return
        if (c.shuffleModeEnabled) return
        val rawFrom = resolveControllerQueueIndex(fromIndex, c) ?: return
        val rawTo = resolveControllerQueueIndex(toIndex, c) ?: return
        val insertIndex = computeMediaItemMoveInsertionIndex(
            queueSize = c.mediaItemCount,
            currentIndex = c.currentMediaItemIndex,
            fromIndex = rawFrom,
            toIndex = rawTo,
        ) ?: return
        c.moveMediaItem(rawFrom, insertIndex)
        preservedUnpermittedSavedState = null
        syncPlayback()
        savePlaybackState()
    }

    fun removeQueueItemAt(index: Int) {
        val c = controller ?: return
        val rawIndex = resolveControllerQueueIndex(index, c) ?: return
        if (c.mediaItemCount <= 1 || rawIndex == c.currentMediaItemIndex) return
        c.removeMediaItem(rawIndex)
        preservedUnpermittedSavedState = null
        syncPlayback()
        savePlaybackState()
    }

    fun seekTo(positionMs: Long) {
        val c = controller ?: return
        val duration = c.duration.coerceAtLeast(0L)
        val target = clampedSeekPosition(0L, positionMs, duration)
        pendingRestoredTrackId = null
        pendingRestoredPositionMs = 0L
        c.seekTo(target)
        savePlaybackState(positionOverrideMs = target)
    }

    fun seekBy(deltaMs: Long) {
        val c = controller ?: return
        val currentId = c.currentMediaItem?.mediaId?.toLongOrNull()
        val basePosition = if (pendingRestoredTrackId != null && currentId == pendingRestoredTrackId) {
            pendingRestoredPositionMs
        } else {
            c.currentPosition
        }
        val duration = c.duration.coerceAtLeast(0L)
        val target = clampedSeekPosition(basePosition, deltaMs, duration)
        pendingRestoredTrackId = null
        pendingRestoredPositionMs = 0L
        c.seekTo(target)
        savePlaybackState(positionOverrideMs = target)
    }

    fun positionMs(): Long {
        val c = controller ?: return 0L
        val currentId = c.currentMediaItem?.mediaId?.toLongOrNull()
        if (pendingRestoredTrackId != null && currentId == pendingRestoredTrackId) {
            return pendingRestoredPositionMs.coerceAtLeast(0L)
        }
        return c.currentPosition.coerceAtLeast(0L)
    }

    fun toggleShuffle() {
        val c = controller ?: return
        val next = !c.shuffleModeEnabled
        c.shuffleModeEnabled = next
        persistExplicitModeChange(shuffleEnabled = next)
    }

    fun cycleRepeat() {
        val c = controller ?: return
        val next = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        c.repeatMode = next
        persistExplicitModeChange(repeatMode = next)
    }

    override fun onCleared() {
        periodicSaveJob?.cancel()
        periodicSaveJob = null
        savePlaybackState(flushImmediately = true)
        pendingStateSaves.close()
        getApplication<Application>().contentResolver.unregisterContentObserver(observer)
        isPlayerVisible = false
        attachedTextureView = null
        applyVideoRenderingState()
        controller?.removeListener(playerListener)
        MediaController.releaseFuture(controllerFuture)
    }

    private fun Song.toMediaItem(): MediaItem = MediaItem.Builder()
        .setMediaId(id.toString())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setArtworkUri(uri)
                .build(),
        )
        .build()
}
