package com.musely.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.musely.app.AlbumArt
import com.musely.app.MainViewModel
import com.musely.app.PlaybackState
import com.musely.app.R
import com.musely.app.VideoPlaybackMode
import com.musely.app.ui.theme.LocalSpotlight
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Height the library reserves at the bottom so the floating mini player never hides a row. */
val MiniPlayerReserve = 112.dp

private class MiniPlayerDragState {
    var isDragging: Boolean by mutableStateOf(false)
    var dragOffsetX: Float by mutableFloatStateOf(0f)
    var crossedThreshold: Boolean = false
    var animJob: Job? = null
}

/** Floating "now playing" card; tap to open the full player or swipe left/right to change tracks. */
@Composable
fun MiniPlayer(vm: MainViewModel, state: PlaybackState, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val song = state.song ?: return
    val colors = MaterialTheme.colorScheme
    val spotlight = LocalSpotlight.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val position by rememberPositionMs(vm, song.id, state.isPlaying)
    val duration = (if (state.durationMs > 0) state.durationMs else song.durationMs).coerceAtLeast(1)
    val progress = (position.toFloat() / duration).coerceIn(0f, 1f)

    val cardShape = RoundedCornerShape(24.dp)
    val maxDragPx = with(density) { MINI_PLAYER_MAX_DRAG_DP.dp.toPx() }
    val thresholdPx = with(density) { MINI_PLAYER_THRESHOLD_DP.dp.toPx() }
    val currentMaxDragPx by rememberUpdatedState(maxDragPx)
    val currentThresholdPx by rememberUpdatedState(thresholdPx)
    val currentVm by rememberUpdatedState(vm)

    val offsetX = remember { Animatable(0f) }
    val dragState = remember { MiniPlayerDragState() }
    val displayOffsetX by remember {
        derivedStateOf { if (dragState.isDragging) dragState.dragOffsetX else offsetX.value }
    }
    val isTrackVisible by remember { derivedStateOf { abs(displayOffsetX) > 0.5f } }

    val draggableState = rememberDraggableState { delta ->
        val next = clampMiniPlayerDrag(dragState.dragOffsetX + delta, currentMaxDragPx)
        dragState.dragOffsetX = next
        val crossed = abs(next) >= currentThresholdPx
        if (crossed && !dragState.crossedThreshold) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        dragState.crossedThreshold = crossed
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(12.dp)
            .shadow(elevation = 8.dp, shape = cardShape, clip = true),
    ) {
        if (isTrackVisible) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(colors.primaryContainer)
                    .clearAndSetSemantics {},
            ) {
                Row(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 14.dp)
                        .graphicsLayer {
                            alpha = miniPlayerCueAlpha(displayOffsetX, isPrevCue = true, thresholdPx = currentThresholdPx)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_prev),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = colors.onPrimaryContainer,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Prev",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onPrimaryContainer,
                    )
                }
                Row(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 14.dp)
                        .graphicsLayer {
                            alpha = miniPlayerCueAlpha(displayOffsetX, isPrevCue = false, thresholdPx = currentThresholdPx)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Next",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onPrimaryContainer,
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        painterResource(R.drawable.ic_next),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = colors.onPrimaryContainer,
                    )
                }
            }
        }

        Surface(
            onClick = onOpen,
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    onClick(label = "Open now playing", action = null)
                    customActions = listOf(
                        CustomAccessibilityAction("Previous song") {
                            currentVm.previous()
                            true
                        },
                        CustomAccessibilityAction("Next song") {
                            currentVm.next()
                            true
                        },
                    )
                }
                .graphicsLayer { translationX = displayOffsetX }
                .draggable(
                    state = draggableState,
                    orientation = Orientation.Horizontal,
                    onDragStarted = {
                        dragState.animJob?.cancel()
                        dragState.animJob = null
                        dragState.dragOffsetX = displayOffsetX
                        dragState.isDragging = true
                        dragState.crossedThreshold = abs(dragState.dragOffsetX) >= currentThresholdPx
                    },
                    onDragStopped = { velocity ->
                        val finalOffset = dragState.dragOffsetX
                        dragState.crossedThreshold = false
                        when (resolveMiniPlayerSwipe(finalOffset, velocity, currentThresholdPx)) {
                            MiniPlayerSwipeAction.Next -> currentVm.next()
                            MiniPlayerSwipeAction.Previous -> currentVm.previous()
                            MiniPlayerSwipeAction.None -> Unit
                        }
                        dragState.animJob?.cancel()
                        dragState.animJob = scope.launch {
                            offsetX.snapTo(finalOffset)
                            dragState.isDragging = false
                            dragState.dragOffsetX = 0f
                            offsetX.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMedium,
                                ),
                            )
                        }
                    },
                ),
            shape = cardShape,
            color = colors.surfaceContainerHighest,
            shadowElevation = 0.dp,
        ) {
            Column {
                Row(
                    Modifier.padding(start = 10.dp, end = 6.dp, top = 10.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AlbumArt(song.albumId, Modifier.size(48.dp), songId = song.id, corner = 14.dp, isVideo = song.isVideo)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(song.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (song.isVideo) {
                                val audioOnly = state.videoMode == VideoPlaybackMode.AudioOnly
                                Icon(
                                    painterResource(if (audioOnly) R.drawable.ic_headphones else R.drawable.ic_video),
                                    contentDescription = if (audioOnly) "Audio only" else "Video",
                                    modifier = Modifier.size(12.dp),
                                    tint = colors.primary,
                                )
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(
                                song.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    FilledIconButton(
                        onClick = vm::togglePlay,
                        modifier = Modifier.size(44.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = spotlight.container,
                            contentColor = spotlight.content,
                        ),
                    ) {
                        Icon(
                            painterResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                            if (state.isPlaying) "Pause" else "Play",
                            Modifier.size(22.dp),
                        )
                    }
                    IconButton(onClick = vm::next) { Icon(painterResource(R.drawable.ic_next), "Next song") }
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(colors.onSurface.copy(alpha = 0.12f)),
                ) {
                    Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(colors.primary))
                }
            }
        }
    }
}
