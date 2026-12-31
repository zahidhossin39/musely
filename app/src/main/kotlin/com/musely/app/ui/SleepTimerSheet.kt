package com.musely.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musely.app.MainViewModel
import com.musely.app.PlaybackState
import com.musely.app.SLEEP_TIMER_PRESET_MINUTES
import com.musely.app.SleepTimerMode
import com.musely.app.SleepTimerState
import com.musely.app.Song
import com.musely.app.formatSleepCountdown
import com.musely.app.formatSleepPresetLabel
import com.musely.app.formatSleepTimerPill

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SleepTimerSheet(
    vm: MainViewModel,
    song: Song,
    playbackState: PlaybackState,
    sleepState: SleepTimerState,
    onDismiss: () -> Unit,
    onSelectDurationMinutes: (Int) -> Unit,
    onSelectEndOfTrack: () -> Unit,
    onExtend: () -> Unit,
    onCancel: () -> Unit,
    onToggleFadeOut: (Boolean) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = MaterialTheme.colorScheme
    val positionMs by rememberPositionMs(vm, song.id, playbackState.isPlaying)
    val durationMs = if (playbackState.durationMs > 0L) playbackState.durationMs else song.durationMs
    val trackRemainingText = if (durationMs > 0L) {
        formatSleepCountdown((durationMs - positionMs).coerceAtLeast(0L))
    } else {
        null
    }

    val subtitle = when (sleepState.mode) {
        SleepTimerMode.Off -> "Pause playback automatically"
        SleepTimerMode.EndOfTrack -> "Stops when this song finishes"
        SleepTimerMode.Duration -> if (sleepState.fadeOutEnabled) {
            "Fades out gently in the last 10s"
        } else {
            "Pauses when countdown ends"
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Sleep timer",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                Surface(
                    onClick = onDismiss,
                    shape = CircleShape,
                    color = colors.surfaceContainerHighest,
                ) {
                    Text(
                        text = "Done",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }

            if (sleepState.mode != SleepTimerMode.Off) {
                val activeLabel = when (sleepState.mode) {
                    SleepTimerMode.Duration -> formatSleepTimerPill(sleepState).orEmpty()
                    SleepTimerMode.EndOfTrack -> if (trackRemainingText != null) {
                        "End of track · $trackRemainingText left"
                    } else {
                        "End of track"
                    }
                    SleepTimerMode.Off -> ""
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.primaryContainer,
                    contentColor = colors.onPrimaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "ACTIVE TIMER",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onPrimaryContainer.copy(alpha = 0.8f),
                                letterSpacing = 1.sp,
                            )
                            Text(
                                text = activeLabel,
                                style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (sleepState.mode == SleepTimerMode.Duration) {
                            Surface(
                                onClick = onExtend,
                                shape = CircleShape,
                                color = colors.onPrimaryContainer.copy(alpha = 0.16f),
                                contentColor = colors.onPrimaryContainer,
                            ) {
                                Text(
                                    text = "+5 min",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        }
                        Surface(
                            onClick = onCancel,
                            shape = CircleShape,
                            color = colors.onPrimaryContainer.copy(alpha = 0.16f),
                            contentColor = colors.onPrimaryContainer,
                        ) {
                            Text(
                                text = "Cancel",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SLEEP_TIMER_PRESET_MINUTES.chunked(2).forEach { rowPresets ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        rowPresets.forEach { minutes ->
                            Surface(
                                onClick = {
                                    onSelectDurationMinutes(minutes)
                                    onDismiss()
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(16.dp),
                                color = colors.surfaceContainerHighest,
                            ) {
                                Text(
                                    text = formatSleepPresetLabel(minutes),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                )
                            }
                        }
                        if (rowPresets.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            val isEndOfTrack = sleepState.mode == SleepTimerMode.EndOfTrack
            Surface(
                onClick = {
                    onSelectEndOfTrack()
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = if (isEndOfTrack) colors.primaryContainer else colors.surfaceContainerHighest,
                contentColor = if (isEndOfTrack) colors.onPrimaryContainer else colors.onSurface,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "End of current track",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    if (trackRemainingText != null) {
                        Text(
                            text = "$trackRemainingText left",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = if (isEndOfTrack) {
                                colors.onPrimaryContainer.copy(alpha = 0.85f)
                            } else {
                                colors.onSurfaceVariant
                            },
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .toggleable(
                        value = sleepState.fadeOutEnabled,
                        role = Role.Switch,
                        onValueChange = onToggleFadeOut,
                    )
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                ) {
                    Text(
                        text = "Fade out before pausing",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "Gently lowers volume during the final 10 seconds",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = sleepState.fadeOutEnabled,
                    onCheckedChange = null,
                )
            }
        }
    }
}
