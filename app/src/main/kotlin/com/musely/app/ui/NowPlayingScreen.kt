package com.musely.app.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.musely.app.AlbumArt
import com.musely.app.MainViewModel
import com.musely.app.PlaybackState
import com.musely.app.R
import com.musely.app.SleepTimerController
import com.musely.app.SleepTimerMode
import com.musely.app.SleepTimerState
import com.musely.app.Song
import com.musely.app.VideoPlaybackMode
import com.musely.app.formatSleepInlineNote
import com.musely.app.formatSleepTimerPill
import com.musely.app.shouldExitFullscreen
import com.musely.app.ui.theme.LocalSpotlight

private const val PAUSED_ART_SCALE = 0.88f

@Composable
fun NowPlayingScreen(vm: MainViewModel, songActions: SongActionsUi, onClose: () -> Unit) {
    val state by vm.playback.collectAsStateWithLifecycle()
    val starredIds by vm.starredIds.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val appContext = context.applicationContext ?: context
    SideEffect { SleepTimerController.init(appContext) }
    val sleepState by SleepTimerController.state.collectAsStateWithLifecycle()
    val skipIntervalSeconds by rememberSkipIntervalSeconds()
    val latestSkipIntervalSeconds by rememberUpdatedState(skipIntervalSeconds)
    val song = state.song ?: return
    val isStarred = song.id in starredIds
    val colors = MaterialTheme.colorScheme
    val spotlight = LocalSpotlight.current
    var isFullscreen by rememberSaveable { mutableStateOf(false) }
    var showQueueSheet by rememberSaveable { mutableStateOf(false) }
    var showSleepTimerSheet by rememberSaveable { mutableStateOf(false) }
    val skipFeedbackState = rememberSkipFeedback(song.id)

    val showInlineVideo = song.isVideo && state.videoMode == VideoPlaybackMode.Video

    LaunchedEffect(isFullscreen, song.isVideo, state.videoMode) {
        if (isFullscreen) {
            showSleepTimerSheet = false
        }
        if (shouldExitFullscreen(isFullscreen, song.isVideo, state.videoMode)) {
            isFullscreen = false
        }
    }

    // Pressing Back in fullscreen returns to portrait Now Playing rather than closing the player.
    BackHandler(enabled = isFullscreen) { isFullscreen = false }

    if (isFullscreen && showInlineVideo) {
        FullscreenVideoPlayer(
            vm = vm,
            state = state,
            song = song,
            onExitFullscreen = { isFullscreen = false },
            onSwitchToAudioOnly = {
                isFullscreen = false
                vm.setVideoMode(VideoPlaybackMode.AudioOnly)
            },
        )
        return
    }

    // The cover breathes: full size while playing, settles back when paused.
    val artScale by animateFloatAsState(
        if (state.isPlaying) 1f else PAUSED_ART_SCALE,
        spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessLow),
        label = "artScale",
    )
    val artShape = RoundedCornerShape(28.dp)

    Box(
        Modifier
            .fillMaxSize()
            // Swallow touches so taps on empty areas never reach the library underneath.
            .pointerInput(Unit) {}
            .background(colors.surface)
            .background(Brush.verticalGradient(0f to colors.primaryContainer.copy(alpha = 0.65f), 0.75f to Color.Transparent)),
    ) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TopBar(
                album = song.album,
                isVideo = song.isVideo,
                videoMode = state.videoMode,
                sleepState = sleepState,
                onSelectVideoMode = vm::setVideoMode,
                onOpenSleepTimer = { showSleepTimerSheet = true },
                onClose = onClose,
            )
            Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                AnimatedContent(
                    targetState = showInlineVideo,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "nowPlayingMedia",
                ) { videoVisible ->
                    if (videoVisible) {
                        InlineVideoViewport(
                            vm = vm,
                            state = state,
                            song = song,
                            onEnterFullscreen = { isFullscreen = true },
                        )
                    } else {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .pointerInput(song.id) {
                                    detectTapGestures(
                                        onTap = { offset ->
                                            val direction = if (offset.x < size.width / 2f) -1 else 1
                                            if (shouldSingleTapStackSkip(
                                                    current = skipFeedbackState.value,
                                                    direction = direction,
                                                    nowMs = SystemClock.elapsedRealtime(),
                                                )
                                            ) {
                                                performSkipTap(
                                                    feedbackState = skipFeedbackState,
                                                    direction = direction,
                                                    intervalSeconds = latestSkipIntervalSeconds,
                                                    seekBy = vm::seekBy,
                                                )
                                            }
                                        },
                                        onDoubleTap = { offset ->
                                            val direction = if (offset.x < size.width / 2f) -1 else 1
                                            performSkipTap(
                                                feedbackState = skipFeedbackState,
                                                direction = direction,
                                                intervalSeconds = latestSkipIntervalSeconds,
                                                seekBy = vm::seekBy,
                                            )
                                        },
                                    )
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier
                                    .aspectRatio(1f)
                                    .graphicsLayer { scaleX = artScale; scaleY = artScale },
                            ) {
                                AlbumArt(
                                    song.albumId,
                                    Modifier
                                        .fillMaxSize()
                                        .shadow(32.dp, artShape, ambientColor = colors.primary, spotColor = colors.primary),
                                    songId = song.id,
                                    large = true,
                                    corner = 28.dp,
                                    isVideo = song.isVideo,
                                )
                                SkipFeedbackOverlay(
                                    feedback = skipFeedbackState.value,
                                    cornerRadius = 28.dp,
                                )
                            }
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(song.title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (song.isVideo) {
                            Icon(
                                painterResource(
                                    if (state.videoMode == VideoPlaybackMode.AudioOnly) R.drawable.ic_headphones else R.drawable.ic_video,
                                ),
                                contentDescription = if (state.videoMode == VideoPlaybackMode.AudioOnly) "Audio only" else "Video",
                                modifier = Modifier.size(16.dp),
                                tint = colors.primary,
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        val baseArtist = if (song.isVideo && state.videoMode == VideoPlaybackMode.AudioOnly) {
                            "${song.artist} · Audio only"
                        } else {
                            song.artist
                        }
                        val sleepInlineNote = formatSleepInlineNote(sleepState)
                        Text(
                            baseArtist,
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (sleepInlineNote != null) {
                            Text(
                                " · $sleepInlineNote",
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                color = colors.primary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                Spacer(Modifier.width(4.dp))
                IconButton(onClick = { songActions.toggleStar(song) }) {
                    Icon(
                        painterResource(if (isStarred) R.drawable.ic_star else R.drawable.ic_star_outline),
                        contentDescription = if (isStarred) "Remove from Liked Music" else "Add to Liked Music",
                        tint = if (isStarred) spotlight.container else colors.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { songActions.openAddToPlaylist(song) }) {
                    Icon(
                        painterResource(R.drawable.ic_playlist_add),
                        contentDescription = "Add to playlist",
                        tint = colors.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { songActions.openMenu(song, null) }) {
                    Icon(
                        painterResource(R.drawable.ic_more_vert),
                        contentDescription = "More options",
                        tint = colors.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            SeekBar(vm, state, song)
            Spacer(Modifier.height(8.dp))
            Controls(vm, state)
            Spacer(Modifier.height(24.dp))
            UpNext(
                next = state.nextSong,
                queueSize = state.queue.size,
                onClick = { showQueueSheet = true },
            )
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showQueueSheet && !isFullscreen) {
        QueueSheet(
            state = state,
            onDismiss = { showQueueSheet = false },
            onSkipToIndex = vm::skipToQueueIndex,
            onMoveItem = vm::moveQueueItem,
            onRemoveAt = vm::removeQueueItemAt,
        )
    }

    if (showSleepTimerSheet && !isFullscreen) {
        SleepTimerSheet(
            vm = vm,
            song = song,
            playbackState = state,
            sleepState = sleepState,
            onDismiss = { showSleepTimerSheet = false },
            onSelectDurationMinutes = { minutes -> SleepTimerController.startDuration(minutes, appContext) },
            onSelectEndOfTrack = { SleepTimerController.startEndOfTrack(appContext) },
            onExtend = { SleepTimerController.extend() },
            onCancel = { SleepTimerController.cancel() },
            onToggleFadeOut = { enabled -> SleepTimerController.setFadeOutEnabled(enabled, appContext) },
        )
    }
}

@Composable
private fun TopBar(
    album: String,
    isVideo: Boolean,
    videoMode: VideoPlaybackMode,
    sleepState: SleepTimerState,
    onSelectVideoMode: (VideoPlaybackMode) -> Unit,
    onOpenSleepTimer: () -> Unit,
    onClose: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_down), "Close player") }
        Box(
            Modifier.weight(1f).padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (isVideo) {
                VideoModeSwitch(mode = videoMode, onSelect = onSelectVideoMode)
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "NOW PLAYING",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        letterSpacing = 2.sp,
                    )
                    Text(album, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        SleepTimerTopButton(
            state = sleepState,
            compact = isVideo,
            onClick = onOpenSleepTimer,
        )
    }
}

@Composable
private fun SleepTimerTopButton(
    state: SleepTimerState,
    compact: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val pillLabel = formatSleepTimerPill(state)
    if (pillLabel == null) {
        IconButton(onClick = onClick) {
            Icon(
                painterResource(R.drawable.ic_sleep_timer),
                contentDescription = "Sleep timer",
                tint = colors.onSurfaceVariant,
            )
        }
        return
    }
    val accessibilityLabel = when (state.mode) {
        SleepTimerMode.EndOfTrack -> "Sleep timer, stops after current track"
        SleepTimerMode.Duration -> "Sleep timer, $pillLabel remaining"
        SleepTimerMode.Off -> "Sleep timer"
    }
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = colors.primaryContainer,
        contentColor = colors.onPrimaryContainer,
        modifier = Modifier.semantics { contentDescription = accessibilityLabel },
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 8.dp else 10.dp,
                vertical = 7.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                painterResource(R.drawable.ic_sleep_timer),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = pillLabel,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun SeekBar(vm: MainViewModel, state: PlaybackState, song: Song) {
    val colors = MaterialTheme.colorScheme
    var position by rememberPositionMs(vm, song.id, state.isPlaying)
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val duration = (if (state.durationMs > 0) state.durationMs else song.durationMs).coerceAtLeast(1)

    Slider(
        value = if (dragging) dragValue else position.toFloat().coerceIn(0f, duration.toFloat()),
        onValueChange = { dragging = true; dragValue = it },
        onValueChangeFinished = {
            position = dragValue.toLong()
            vm.seekTo(position)
            dragging = false
        },
        valueRange = 0f..duration.toFloat(),
        colors = SliderDefaults.colors(
            thumbColor = colors.primary,
            activeTrackColor = colors.primary,
            inactiveTrackColor = colors.onSurface.copy(alpha = 0.16f),
        ),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        val shown = if (dragging) dragValue.toLong() else position
        Text(formatTime(shown), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        Text(formatTime(duration), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun Controls(vm: MainViewModel, state: PlaybackState) {
    val colors = MaterialTheme.colorScheme
    val spotlight = LocalSpotlight.current
    // Play is a circle; while music plays it softens into a rounded square (M3 shape morph).
    val corner by animateDpAsState(if (state.isPlaying) 28.dp else 40.dp, label = "playCorner")
    val toggleColors = IconButtonDefaults.filledTonalIconToggleButtonColors(
        containerColor = Color.Transparent,
        contentColor = colors.onSurfaceVariant,
        checkedContainerColor = colors.secondaryContainer,
        checkedContentColor = colors.onSecondaryContainer,
    )
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledTonalIconToggleButton(
            checked = state.shuffle,
            onCheckedChange = { vm.toggleShuffle() },
            colors = toggleColors,
        ) {
            Icon(painterResource(R.drawable.ic_shuffle), if (state.shuffle) "Shuffle on" else "Shuffle off")
        }
        IconButton(onClick = vm::previous, modifier = Modifier.size(56.dp)) {
            Icon(painterResource(R.drawable.ic_prev), "Previous song", Modifier.size(32.dp))
        }
        FilledIconButton(
            onClick = vm::togglePlay,
            modifier = Modifier.size(80.dp),
            shape = RoundedCornerShape(corner),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = spotlight.container,
                contentColor = spotlight.content,
            ),
        ) {
            Icon(
                painterResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                if (state.isPlaying) "Pause" else "Play",
                Modifier.size(36.dp),
            )
        }
        IconButton(onClick = vm::next, modifier = Modifier.size(56.dp)) {
            Icon(painterResource(R.drawable.ic_next), "Next song", Modifier.size(32.dp))
        }
        FilledTonalIconToggleButton(
            checked = state.repeatMode != Player.REPEAT_MODE_OFF,
            onCheckedChange = { vm.cycleRepeat() },
            colors = toggleColors,
        ) {
            Icon(
                painterResource(
                    if (state.repeatMode == Player.REPEAT_MODE_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat,
                ),
                when (state.repeatMode) {
                    Player.REPEAT_MODE_ONE -> "Repeat this song"
                    Player.REPEAT_MODE_ALL -> "Repeat all"
                    else -> "Repeat off"
                },
            )
        }
    }
}

@Composable
private fun UpNext(next: Song?, queueSize: Int, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = colors.surfaceContainerHigh.copy(alpha = 0.8f),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (next == null) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "UP NEXT",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.primary,
                        letterSpacing = 1.5.sp,
                    )
                    Text(
                        if (queueSize > 1) {
                            "That's the end of the queue · Tap to view"
                        } else {
                            "That's the end of the queue. Enjoy the quiet, or hit shuffle."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Icon(
                    painterResource(R.drawable.ic_down),
                    contentDescription = "Open queue",
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { rotationZ = 180f },
                    tint = colors.onSurfaceVariant,
                )
                return@Row
            }
            AlbumArt(next.albumId, Modifier.size(40.dp), songId = next.id, corner = 10.dp, isVideo = next.isVideo)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "UP NEXT",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.primary,
                        letterSpacing = 1.5.sp,
                    )
                    Text(
                        "Tap to edit queue",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    "${next.title} · ${next.artist}",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                painterResource(R.drawable.ic_down),
                contentDescription = "Open queue",
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = 180f },
                tint = colors.onSurfaceVariant,
            )
        }
    }
}
