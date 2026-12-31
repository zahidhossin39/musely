package com.musely.app

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.core.content.edit
import androidx.media3.common.Player
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

val SLEEP_TIMER_PRESET_MINUTES: List<Int> = listOf(15, 30, 45, 60)
const val SLEEP_TIMER_FADE_MS: Long = 10_000L
const val SLEEP_TIMER_EXTENSION_MS: Long = 5 * 60_000L

enum class SleepTimerMode {
    Off,
    Duration,
    EndOfTrack,
}

data class SleepTimerState(
    val mode: SleepTimerMode = SleepTimerMode.Off,
    val endAtElapsedMs: Long = 0L,
    val remainingMs: Long = 0L,
    val fadeOutEnabled: Boolean = true,
    val targetTrackId: String? = null,
)

/**
 * Returns the player volume multiplier for the given remaining time.
 * Smoothly ramps linearly across `(0, fadeWindowMs)` when fade-out is enabled,
 * and always clamps the result to `0f..1f`.
 */
fun computeSleepTimerVolume(
    remainingMs: Long,
    fadeOutEnabled: Boolean,
    fadeWindowMs: Long = SLEEP_TIMER_FADE_MS,
): Float {
    if (!fadeOutEnabled) return 1f
    if (fadeWindowMs <= 0L) return if (remainingMs <= 0L) 0f else 1f
    if (remainingMs >= fadeWindowMs) return 1f
    if (remainingMs <= 0L) return 0f
    return (remainingMs.toFloat() / fadeWindowMs.toFloat()).coerceIn(0f, 1f)
}

/** Formats milliseconds as ASCII `M:SS` or `H:MM:SS`, rounding partial seconds up so live countdowns never sit at `0:00`. */
fun formatSleepCountdown(ms: Long): String {
    val safeMs = ms.coerceAtLeast(0L)
    val totalSeconds = (safeMs / 1000L) + if (safeMs % 1000L != 0L) 1L else 0L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

/** Compact top-bar pill label: `null` when Off, `"End"` for End of Track, or ceiling countdown. */
fun formatSleepTimerPill(state: SleepTimerState): String? = when (state.mode) {
    SleepTimerMode.Off -> null
    SleepTimerMode.EndOfTrack -> "End"
    SleepTimerMode.Duration -> formatSleepCountdown(state.remainingMs)
}

/** Human-readable preset label, e.g. `"15 minutes"` or `"1 hour"`. */
fun formatSleepPresetLabel(minutes: Int): String = when {
    minutes == 60 -> "1 hour"
    minutes > 60 && minutes % 60 == 0 -> "${minutes / 60} hours"
    minutes == 1 -> "1 minute"
    else -> "$minutes minutes"
}

/** Inline artist-row status hint shown on Now Playing while the timer is active. */
fun formatSleepInlineNote(state: SleepTimerState): String? = when (state.mode) {
    SleepTimerMode.Off -> null
    SleepTimerMode.EndOfTrack -> "Stops after track"
    SleepTimerMode.Duration -> "Sleep in ${formatSleepCountdown(state.remainingMs)}"
}

/**
 * Returns `true` only when Media3 automatically advances or repeats at the end of a track
 * while [SleepTimerMode.EndOfTrack] is armed, ignoring manual skips and playlist edits.
 */
fun shouldPauseForEndOfTrack(mode: SleepTimerMode, transitionReason: Int): Boolean =
    mode == SleepTimerMode.EndOfTrack && (
        transitionReason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
            transitionReason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
        )

/** Extends a duration timer from whichever is later: the existing deadline or [nowElapsedMs]. */
fun extendSleepTimerEnd(
    currentEndAtMs: Long,
    nowElapsedMs: Long,
    extensionMs: Long = SLEEP_TIMER_EXTENSION_MS,
): Long = maxOf(currentEndAtMs, nowElapsedMs) + extensionMs.coerceAtLeast(0L)

/** Process-wide state and persistence bridge between Compose UI and [PlaybackService]. */
object SleepTimerController {
    private const val PREFS_NAME = "musely_sleep_timer_prefs"
    private const val KEY_FADE_OUT_ENABLED = "fade_out_enabled"

    internal interface Host {
        fun currentTrackId(): String?
        fun onTimerUpdated()
        fun onTimerExtended()
        fun onTimerCanceled()
        fun onFadeOutChanged(enabled: Boolean)
    }

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var host: Host? = null

    private val _state = MutableStateFlow(SleepTimerState())
    val state: StateFlow<SleepTimerState> = _state.asStateFlow()

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val appContext = context.applicationContext ?: context
            val store = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = store
            val savedFadeOut = store.getBoolean(KEY_FADE_OUT_ENABLED, true)
            _state.update { it.copy(fadeOutEnabled = savedFadeOut) }
        }
    }

    internal fun attachHost(newHost: Host) {
        host = newHost
        if (_state.value.mode != SleepTimerMode.Off) {
            newHost.onTimerUpdated()
        }
    }

    internal fun detachHost(existingHost: Host) {
        if (host === existingHost) {
            host = null
        }
    }

    fun startDuration(minutes: Int, context: Context? = null) {
        if (context != null) init(context)
        if (minutes <= 0) return
        val durationMs = minutes.toLong() * 60_000L
        val now = SystemClock.elapsedRealtime()
        _state.update {
            SleepTimerState(
                mode = SleepTimerMode.Duration,
                endAtElapsedMs = now + durationMs,
                remainingMs = durationMs,
                fadeOutEnabled = it.fadeOutEnabled,
                targetTrackId = null,
            )
        }
        host?.onTimerUpdated()
    }

    fun startEndOfTrack(context: Context? = null) {
        if (context != null) init(context)
        val trackId = host?.currentTrackId()
        _state.update {
            SleepTimerState(
                mode = SleepTimerMode.EndOfTrack,
                endAtElapsedMs = 0L,
                remainingMs = 0L,
                fadeOutEnabled = it.fadeOutEnabled,
                targetTrackId = trackId,
            )
        }
        host?.onTimerUpdated()
    }

    fun extend(extensionMs: Long = SLEEP_TIMER_EXTENSION_MS) {
        val current = _state.value
        if (current.mode != SleepTimerMode.Duration) return
        val now = SystemClock.elapsedRealtime()
        val newEnd = extendSleepTimerEnd(current.endAtElapsedMs, now, extensionMs)
        val newRemaining = (newEnd - now).coerceAtLeast(0L)
        _state.update {
            if (it.mode != SleepTimerMode.Duration) {
                it
            } else {
                it.copy(endAtElapsedMs = newEnd, remainingMs = newRemaining)
            }
        }
        host?.onTimerExtended()
    }

    fun cancel() {
        _state.update { SleepTimerState(fadeOutEnabled = it.fadeOutEnabled) }
        host?.onTimerCanceled()
    }

    fun setFadeOutEnabled(enabled: Boolean, context: Context? = null) {
        if (context != null) init(context)
        prefs?.edit { putBoolean(KEY_FADE_OUT_ENABLED, enabled) }
        _state.update { it.copy(fadeOutEnabled = enabled) }
        host?.onFadeOutChanged(enabled)
    }

    internal fun updateDurationRemaining(remainingMs: Long) {
        _state.update {
            if (it.mode == SleepTimerMode.Duration) it.copy(remainingMs = remainingMs.coerceAtLeast(0L)) else it
        }
    }

    internal fun updateTargetTrackId(trackId: String?) {
        _state.update {
            if (it.mode == SleepTimerMode.EndOfTrack) it.copy(targetTrackId = trackId) else it
        }
    }

    internal fun clearActiveTimer() {
        _state.update { SleepTimerState(fadeOutEnabled = it.fadeOutEnabled) }
    }
}
