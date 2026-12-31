package com.musely.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import com.musely.app.AlbumArt
import com.musely.app.PlaybackState
import com.musely.app.R
import com.musely.app.Song
import com.musely.app.VideoPlaybackMode

/**
 * Formats the live queue subtitle shown under the "Up Next" sheet header,
 * e.g. `"5 tracks · Shuffle Off · Repeat Off"`.
 */
internal fun formatQueueSummary(totalTracks: Int, shuffle: Boolean, repeatMode: Int): String {
    val safeTotal = totalTracks.coerceAtLeast(0)
    val shuffleLabel = if (shuffle) "Shuffle On" else "Shuffle Off"
    val repeatLabel = when (repeatMode) {
        Player.REPEAT_MODE_ALL -> "Repeat All"
        Player.REPEAT_MODE_ONE -> "Repeat One"
        else -> "Repeat Off"
    }
    return "${trackCount(safeTotal)} · $shuffleLabel · $repeatLabel"
}

/**
 * Returns the ordered upcoming queue indices relative to [currentIndex].
 *
 * When [repeatAll] is false, only tracks strictly after [currentIndex] are returned so the list
 * matches ExoPlayer's linear playback order. When [repeatAll] is true (e.g. Repeat All or Shuffle
 * mode), indices before [currentIndex] wrap around after the tail so every other queued track is
 * visible.
 */
internal fun upcomingQueueIndices(
    queueSize: Int,
    currentIndex: Int,
    repeatAll: Boolean = false,
): List<Int> {
    if (queueSize <= 1 || currentIndex !in 0 until queueSize) return emptyList()
    val tail = ((currentIndex + 1) until queueSize).toList()
    return if (repeatAll) tail + (0 until currentIndex).toList() else tail
}

/**
 * Computes the adjacent queue index to swap [queueIndex] with inside [upcomingIndices],
 * returning `null` when [queueIndex] is missing, [delta] is zero, or the move would exit bounds.
 */
internal fun computeQueueMoveTarget(
    upcomingIndices: List<Int>,
    queueIndex: Int,
    delta: Int,
): Int? {
    if (delta == 0) return null
    val position = upcomingIndices.indexOf(queueIndex)
    if (position < 0) return null
    val targetPosition = position + delta
    if (targetPosition !in upcomingIndices.indices) return null
    return upcomingIndices[targetPosition]
}

/**
 * Maps an upcoming-row move from [fromIndex] to [toIndex] into the insertion index expected by
 * Media3's `Player.moveMediaItem(currentIndex, newIndex)`.
 *
 * Rejects out-of-bounds indices, no-op moves, and moves touching [currentIndex]. For adjacent
 * moves crossing the Repeat-All wrap boundary (between `0` and `queueSize - 1`), adjusts the
 * insertion index so the two upcoming rows swap visibly without replacing the active track.
 */
internal fun computeMediaItemMoveInsertionIndex(
    queueSize: Int,
    currentIndex: Int,
    fromIndex: Int,
    toIndex: Int,
): Int? {
    if (queueSize <= 1 || currentIndex !in 0 until queueSize) return null
    if (fromIndex !in 0 until queueSize || toIndex !in 0 until queueSize) return null
    if (fromIndex == toIndex || fromIndex == currentIndex || toIndex == currentIndex) return null

    val sameSide = (fromIndex > currentIndex && toIndex > currentIndex) ||
        (fromIndex < currentIndex && toIndex < currentIndex)
    if (sameSide) return toIndex

    val lastIndex = queueSize - 1
    return when {
        fromIndex == lastIndex && toIndex == 0 -> 1
        fromIndex == 0 && toIndex == lastIndex -> lastIndex - 1
        else -> null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QueueSheet(
    state: PlaybackState,
    onDismiss: () -> Unit,
    onSkipToIndex: (Int) -> Unit,
    onMoveItem: (fromIndex: Int, toIndex: Int) -> Unit,
    onRemoveAt: (Int) -> Unit,
) {
    val queue = state.queue
    val currentIndex = state.currentQueueIndex
    val currentSong = queue.getOrNull(currentIndex) ?: state.song ?: return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = MaterialTheme.colorScheme
    val includeWrapped = state.shuffle || state.repeatMode == Player.REPEAT_MODE_ALL
    val upcomingIndices = remember(queue.size, currentIndex, includeWrapped) {
        upcomingQueueIndices(
            queueSize = queue.size,
            currentIndex = currentIndex,
            repeatAll = includeWrapped,
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 20.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Up Next",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = formatQueueSummary(
                            totalTracks = queue.size,
                            shuffle = state.shuffle,
                            repeatMode = state.repeatMode,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Surface(
                    onClick = onDismiss,
                    shape = CircleShape,
                    color = colors.surfaceContainerHigh,
                ) {
                    Text(
                        text = "Done",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurface,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(top = 12.dp),
                color = colors.outlineVariant.copy(alpha = 0.4f),
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 14.dp),
            ) {
                Text(
                    text = "NOW PLAYING",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primary,
                    letterSpacing = 1.4.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                Spacer(Modifier.height(8.dp))
                CurrentQueueCard(
                    song = currentSong,
                    isPlaying = state.isPlaying,
                    videoMode = state.videoMode,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(top = 16.dp, bottom = 8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "COMING UP NEXT",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurfaceVariant,
                        letterSpacing = 1.4.sp,
                    )
                    Text(
                        text = if (state.shuffle) "Tap to play" else "Reorder · Remove · Tap to play",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (state.shuffle && upcomingIndices.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Shuffle is on — tracks play randomly. Turn off shuffle to reorder.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            if (upcomingIndices.isEmpty()) {
                EmptyQueueCard(isSingleTrackQueue = queue.size <= 1)
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(
                        items = upcomingIndices,
                        key = { _, queueIndex -> queueIndex },
                    ) { _, queueIndex ->
                        val song = queue.getOrNull(queueIndex) ?: return@itemsIndexed
                        val moveUpTarget = computeQueueMoveTarget(upcomingIndices, queueIndex, -1)
                        val moveDownTarget = computeQueueMoveTarget(upcomingIndices, queueIndex, 1)
                        UpcomingQueueRow(
                            song = song,
                            canMoveUp = !state.shuffle && moveUpTarget != null,
                            canMoveDown = !state.shuffle && moveDownTarget != null,
                            onPlay = { onSkipToIndex(queueIndex) },
                            onMoveUp = {
                                if (moveUpTarget != null) onMoveItem(queueIndex, moveUpTarget)
                            },
                            onMoveDown = {
                                if (moveDownTarget != null) onMoveItem(queueIndex, moveDownTarget)
                            },
                            onRemove = { onRemoveAt(queueIndex) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CurrentQueueCard(
    song: Song,
    isPlaying: Boolean,
    videoMode: VideoPlaybackMode,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.primaryContainer,
        contentColor = colors.onPrimaryContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlbumArt(
                song.albumId,
                Modifier.size(44.dp),
                songId = song.id,
                corner = 12.dp,
                isVideo = song.isVideo,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (song.isVideo) {
                        val audioOnly = videoMode == VideoPlaybackMode.AudioOnly
                        Icon(
                            painterResource(if (audioOnly) R.drawable.ic_headphones else R.drawable.ic_video),
                            contentDescription = if (audioOnly) "Audio only" else "Video",
                            modifier = Modifier.size(12.dp),
                            tint = colors.onPrimaryContainer.copy(alpha = 0.85f),
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = song.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onPrimaryContainer.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Surface(
                shape = CircleShape,
                color = colors.onPrimaryContainer.copy(alpha = 0.14f),
            ) {
                Text(
                    text = if (isPlaying) "Playing" else "Paused",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
private fun UpcomingQueueRow(
    song: Song,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onPlay: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onPlay)
                    .padding(end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlbumArt(
                    song.albumId,
                    Modifier.size(40.dp),
                    songId = song.id,
                    corner = 10.dp,
                    isVideo = song.isVideo,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (song.isVideo) {
                            Icon(
                                painterResource(R.drawable.ic_video),
                                contentDescription = "Video audio",
                                modifier = Modifier.size(12.dp),
                                tint = colors.primary,
                            )
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            text = "${song.artist} · ${formatTime(song.durationMs)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            IconButton(
                onClick = onMoveUp,
                enabled = canMoveUp,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_up),
                    contentDescription = "Move up",
                    modifier = Modifier.size(18.dp),
                    tint = if (canMoveUp) colors.onSurface else colors.onSurface.copy(alpha = 0.28f),
                )
            }
            IconButton(
                onClick = onMoveDown,
                enabled = canMoveDown,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_down),
                    contentDescription = "Move down",
                    modifier = Modifier.size(18.dp),
                    tint = if (canMoveDown) colors.onSurface else colors.onSurface.copy(alpha = 0.28f),
                )
            }
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = "Remove from queue",
                    modifier = Modifier.size(18.dp),
                    tint = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EmptyQueueCard(isSingleTrackQueue: Boolean) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_playlist_play),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = colors.primary,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = if (isSingleTrackQueue) "Nothing else in the queue" else "End of the queue",
                style = MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (isSingleTrackQueue) {
                    "Play an album or playlist to build an Up Next queue."
                } else {
                    "Turn on Repeat All or Shuffle, or pick another track from your library."
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
