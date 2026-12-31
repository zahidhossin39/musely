package com.musely.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.os.SystemClock
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.musely.app.AlbumArt
import com.musely.app.MainViewModel
import com.musely.app.PlaybackState
import com.musely.app.R
import com.musely.app.Song
import com.musely.app.VideoPlaybackMode
import com.musely.app.shouldKeepScreenOn
import com.musely.app.ui.theme.LocalSpotlight
import kotlinx.coroutines.delay

private const val OVERLAY_AUTO_HIDE_MS = 3_500L

/** Pill-shaped Material 3 switch between watching a video and listening to its audio only. */
@Composable
internal fun VideoModeSwitch(
    mode: VideoPlaybackMode,
    onSelect: (VideoPlaybackMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = colors.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ModeChip(
                label = "Video",
                iconRes = R.drawable.ic_video,
                selected = mode == VideoPlaybackMode.Video,
                onClick = { onSelect(VideoPlaybackMode.Video) },
            )
            ModeChip(
                label = "Audio",
                iconRes = R.drawable.ic_headphones,
                selected = mode == VideoPlaybackMode.AudioOnly,
                onClick = { onSelect(VideoPlaybackMode.AudioOnly) },
            )
        }
    }
}

@Composable
private fun ModeChip(
    label: String,
    iconRes: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val container by animateColorAsState(
        targetValue = if (selected) colors.primary else Color.Transparent,
        animationSpec = tween(180),
        label = "modeChipContainer",
    )
    val content by animateColorAsState(
        targetValue = if (selected) colors.onPrimary else colors.onSurfaceVariant,
        animationSpec = tween(180),
        label = "modeChipContent",
    )
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(container)
            .semantics {
                this.selected = selected
                this.role = Role.Tab
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            painterResource(iconRes),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = content,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = content,
            maxLines = 1,
        )
    }
}

/** Hosts the [TextureView] attached to Media3's player so Compose clips and animates it cleanly. */
@Composable
internal fun VideoTextureSurface(
    vm: MainViewModel,
    keepScreenOn: Boolean,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        factory = { context ->
            TextureView(context).apply {
                this.keepScreenOn = keepScreenOn
                vm.attachVideoTextureView(this)
            }
        },
        update = { view ->
            view.keepScreenOn = keepScreenOn
        },
        onRelease = { view ->
            view.keepScreenOn = false
            vm.detachVideoTextureView(view)
        },
        modifier = modifier,
    )
}

/** Inline rounded video viewport displayed inside portrait Now Playing when Video mode is active. */
@Composable
internal fun InlineVideoViewport(
    vm: MainViewModel,
    state: PlaybackState,
    song: Song,
    onEnterFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(24.dp)
    val aspect = state.videoDimensions.inlineAspectRatio
    val posterAlpha by animateFloatAsState(
        targetValue = if (state.videoFrameRendered) 0f else 1f,
        animationSpec = tween(180),
        label = "inlinePosterAlpha",
    )
    val skipIntervalSeconds by rememberSkipIntervalSeconds()
    val latestSkipIntervalSeconds by rememberUpdatedState(skipIntervalSeconds)
    var showOverlay by remember(song.id) { mutableStateOf(false) }
    val skipFeedbackState = rememberSkipFeedback(song.id)

    LaunchedEffect(showOverlay, state.isPlaying) {
        if (showOverlay && state.isPlaying) {
            delay(OVERLAY_AUTO_HIDE_MS)
            showOverlay = false
        }
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val (frameWidth, frameHeight) = fitWithinBounds(maxWidth, maxHeight, aspect)
        Box(
            modifier = Modifier
                .size(width = frameWidth, height = frameHeight)
                .shadow(28.dp, shape, ambientColor = colors.primary, spotColor = colors.primary)
                .clip(shape)
                .background(Color.Black)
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
                            } else {
                                showOverlay = !showOverlay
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
        ) {
            VideoTextureSurface(
                vm = vm,
                keepScreenOn = shouldKeepScreenOn(state.isRenderingVideo, state.isPlaying),
                modifier = Modifier.fillMaxSize(),
            )
            if (posterAlpha > 0.01f) {
                AlbumArt(
                    albumId = song.albumId,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = posterAlpha },
                    songId = song.id,
                    large = true,
                    corner = 0.dp,
                    isVideo = true,
                )
            }
            AnimatedVisibility(
                visible = showOverlay,
                enter = fadeIn(tween(150)),
                exit = fadeOut(tween(180)),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.32f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        onClick = {
                            vm.togglePlay()
                            showOverlay = true
                        },
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.62f),
                        modifier = Modifier.size(56.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painterResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                                contentDescription = if (state.isPlaying) "Pause" else "Play",
                                tint = Color.White,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }
                }
            }
            SkipFeedbackOverlay(
                feedback = skipFeedbackState.value,
                cornerRadius = 24.dp,
            )
            Surface(
                onClick = onEnterFullscreen,
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.58f),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp)
                    .size(38.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painterResource(R.drawable.ic_fullscreen),
                        contentDescription = "Enter fullscreen",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

/** Edge-to-edge landscape video player with auto-hiding controls and a quick Audio-only switch. */
@Composable
internal fun FullscreenVideoPlayer(
    vm: MainViewModel,
    state: PlaybackState,
    song: Song,
    onExitFullscreen: () -> Unit,
    onSwitchToAudioOnly: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val spotlight = LocalSpotlight.current

    // Lock to sensor landscape and hide system bars for immersive playback; always restore on exit.
    DisposableEffect(context, view, lifecycleOwner) {
        val activity = context.findActivity()
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val hideSystemBars = {
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
            Unit
        }
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        hideSystemBars()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hideSystemBars()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            controller?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    val skipIntervalSeconds by rememberSkipIntervalSeconds()
    val latestSkipIntervalSeconds by rememberUpdatedState(skipIntervalSeconds)
    var controlsVisible by remember { mutableStateOf(true) }
    var interactionTick by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val skipFeedbackState = rememberSkipFeedback(song.id)

    var position by rememberPositionMs(vm, song.id, state.isPlaying)
    val duration = (if (state.durationMs > 0) state.durationMs else song.durationMs).coerceAtLeast(1)
    val posterAlpha by animateFloatAsState(
        targetValue = if (state.videoFrameRendered) 0f else 1f,
        animationSpec = tween(180),
        label = "fullscreenPosterAlpha",
    )
    val playCorner by animateDpAsState(if (state.isPlaying) 24.dp else 36.dp, label = "fsPlayCorner")

    LaunchedEffect(controlsVisible, state.isPlaying, dragging, interactionTick) {
        if (controlsVisible && state.isPlaying && !dragging) {
            delay(OVERLAY_AUTO_HIDE_MS)
            controlsVisible = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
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
                        } else {
                            controlsVisible = !controlsVisible
                            interactionTick++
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
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            val (videoWidth, videoHeight) = fitWithinBounds(
                maxWidth = maxWidth,
                maxHeight = maxHeight,
                aspectRatio = state.videoDimensions.aspectRatio,
            )
            Box(modifier = Modifier.size(width = videoWidth, height = videoHeight)) {
                VideoTextureSurface(
                    vm = vm,
                    keepScreenOn = shouldKeepScreenOn(state.isRenderingVideo, state.isPlaying),
                    modifier = Modifier.fillMaxSize(),
                )
                if (posterAlpha > 0.01f) {
                    AlbumArt(
                        albumId = song.albumId,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = posterAlpha },
                        songId = song.id,
                        large = true,
                        corner = 0.dp,
                        isVideo = true,
                    )
                }
            }
        }

        SkipFeedbackOverlay(
            feedback = skipFeedbackState.value,
            large = true,
            edgeAligned = true,
        )

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(220)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(Modifier.fillMaxSize()) {
                // Top scrim & header
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.75f),
                                1f to Color.Transparent,
                            ),
                        )
                        .safeDrawingPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onExitFullscreen) {
                            Icon(
                                painterResource(R.drawable.ic_back),
                                contentDescription = "Exit fullscreen",
                                tint = Color.White,
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = song.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = song.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.78f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Surface(
                            onClick = onSwitchToAudioOnly,
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.18f),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_headphones),
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "Audio only",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White,
                                )
                            }
                        }
                    }
                }

                // Center playback controls
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = {
                            vm.previous()
                            interactionTick++
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_prev),
                            contentDescription = "Previous",
                            tint = Color.White,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    IconButton(
                        onClick = {
                            performSkipTap(
                                feedbackState = skipFeedbackState,
                                direction = -1,
                                intervalSeconds = latestSkipIntervalSeconds,
                                seekBy = vm::seekBy,
                            )
                            interactionTick++
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_replay),
                            contentDescription = "Rewind ${skipIntervalLabel(skipIntervalSeconds)}",
                            tint = Color.White,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    FilledIconButton(
                        onClick = {
                            vm.togglePlay()
                            interactionTick++
                        },
                        modifier = Modifier.size(68.dp),
                        shape = RoundedCornerShape(playCorner),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = spotlight.container,
                            contentColor = spotlight.content,
                        ),
                    ) {
                        Icon(
                            painterResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                            contentDescription = if (state.isPlaying) "Pause" else "Play",
                            modifier = Modifier.size(34.dp),
                        )
                    }
                    IconButton(
                        onClick = {
                            performSkipTap(
                                feedbackState = skipFeedbackState,
                                direction = 1,
                                intervalSeconds = latestSkipIntervalSeconds,
                                seekBy = vm::seekBy,
                            )
                            interactionTick++
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_forward),
                            contentDescription = "Forward ${skipIntervalLabel(skipIntervalSeconds)}",
                            tint = Color.White,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    IconButton(
                        onClick = {
                            vm.next()
                            interactionTick++
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_next),
                            contentDescription = "Next",
                            tint = Color.White,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }

                // Bottom scrim & scrubber
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                1f to Color.Black.copy(alpha = 0.8f),
                            ),
                        )
                        .safeDrawingPadding()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        Slider(
                            value = if (dragging) dragValue else position.toFloat().coerceIn(0f, duration.toFloat()),
                            onValueChange = {
                                dragging = true
                                dragValue = it
                                interactionTick++
                            },
                            onValueChangeFinished = {
                                position = dragValue.toLong()
                                vm.seekTo(position)
                                dragging = false
                                interactionTick++
                            },
                            valueRange = 0f..duration.toFloat(),
                            colors = SliderDefaults.colors(
                                thumbColor = spotlight.container,
                                activeTrackColor = spotlight.container,
                                inactiveTrackColor = Color.White.copy(alpha = 0.28f),
                            ),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val shown = if (dragging) dragValue.toLong() else position
                            Text(
                                text = "${formatTime(shown)} / ${formatTime(duration)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White.copy(alpha = 0.9f),
                            )
                            Spacer(Modifier.weight(1f))
                            IconButton(
                                onClick = onExitFullscreen,
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_fullscreen_exit),
                                    contentDescription = "Exit fullscreen",
                                    tint = Color.White,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun fitWithinBounds(maxWidth: Dp, maxHeight: Dp, aspectRatio: Float): Pair<Dp, Dp> {
    val safeRatio = if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else 16f / 9f
    val widthFromHeight = maxHeight * safeRatio
    return if (widthFromHeight <= maxWidth) {
        widthFromHeight to maxHeight
    } else {
        maxWidth to (maxWidth / safeRatio)
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
