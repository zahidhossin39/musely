package com.musely.app.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musely.app.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal const val DEFAULT_SKIP_INTERVAL_SECONDS = 10
internal const val SKIP_STACK_WINDOW_MS = 1_200L
internal val SKIP_INTERVAL_OPTIONS = listOf(5, 10, 15, 30)

internal fun sanitizeSkipIntervalSeconds(seconds: Int): Int =
    if (seconds in SKIP_INTERVAL_OPTIONS) seconds else DEFAULT_SKIP_INTERVAL_SECONDS

internal fun skipIntervalLabel(seconds: Int): String =
    "${sanitizeSkipIntervalSeconds(seconds)} seconds"

/** Single-tap signed seek delta in milliseconds (`direction < 0` seeks backward, else forward). */
internal fun skipStepMs(direction: Int, intervalSeconds: Int): Long {
    val sign = if (direction < 0) -1L else 1L
    return sanitizeSkipIntervalSeconds(intervalSeconds) * 1_000L * sign
}

internal data class SkipFeedbackState(
    val direction: Int,
    val totalDeltaMs: Long,
    val tick: Int,
    val lastTapMs: Long,
)

/**
 * Returns true when a single tap on [direction] arrives within [windowMs] of an active skip badge
 * on the same side, letting users stack skips with 1 extra tap (`+10s -> +20s`) like YouTube/VLC.
 */
internal fun shouldSingleTapStackSkip(
    current: SkipFeedbackState?,
    direction: Int,
    nowMs: Long,
    windowMs: Long = SKIP_STACK_WINDOW_MS,
): Boolean {
    if (current == null) return false
    val normalizedDirection = if (direction < 0) -1 else 1
    return current.direction == normalizedDirection &&
        nowMs >= current.lastTapMs &&
        (nowMs - current.lastTapMs) <= windowMs
}

/**
 * Records a skip tap and accumulates consecutive taps in the same direction within [windowMs].
 * Switching sides, exceeding [windowMs], or a backward clock jump resets to a single step.
 */
internal fun registerSkipTap(
    current: SkipFeedbackState?,
    direction: Int,
    intervalSeconds: Int,
    nowMs: Long,
    windowMs: Long = SKIP_STACK_WINDOW_MS,
): SkipFeedbackState {
    val normalizedDirection = if (direction < 0) -1 else 1
    val stepMs = skipStepMs(normalizedDirection, intervalSeconds)
    val canStack = shouldSingleTapStackSkip(current, normalizedDirection, nowMs, windowMs)
    val totalDeltaMs = if (current != null && canStack) current.totalDeltaMs + stepMs else stepMs
    val nextTick = (current?.tick ?: 0) + 1
    return SkipFeedbackState(
        direction = normalizedDirection,
        totalDeltaMs = totalDeltaMs,
        tick = nextTick,
        lastTapMs = nowMs,
    )
}

internal fun formatSkipBadge(deltaMs: Long): String {
    val totalSeconds = deltaMs / 1_000L
    return when {
        totalSeconds > 0L -> "+${totalSeconds}s"
        totalSeconds < 0L -> "${totalSeconds}s"
        else -> "0s"
    }
}

/** SharedPreferences-backed skip interval setting shared between Settings and players. */
internal object SkipIntervalPrefs {
    private const val PREFS_NAME = "musely_playback_ui_prefs"
    private const val KEY_SKIP_INTERVAL_SECONDS = "skip_interval_seconds"

    @Volatile
    private var prefs: SharedPreferences? = null
    private val _intervalSeconds = MutableStateFlow(DEFAULT_SKIP_INTERVAL_SECONDS)
    val intervalSeconds: StateFlow<Int> = _intervalSeconds.asStateFlow()

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val appContext = context.applicationContext ?: context
            val store = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = store
            val saved = store.getInt(KEY_SKIP_INTERVAL_SECONDS, DEFAULT_SKIP_INTERVAL_SECONDS)
            _intervalSeconds.value = sanitizeSkipIntervalSeconds(saved)
        }
    }

    fun setIntervalSeconds(seconds: Int, context: Context? = null) {
        if (context != null) init(context)
        val sanitized = sanitizeSkipIntervalSeconds(seconds)
        _intervalSeconds.value = sanitized
        prefs?.edit { putInt(KEY_SKIP_INTERVAL_SECONDS, sanitized) }
    }
}

@Composable
internal fun rememberSkipIntervalSeconds(): State<Int> {
    val context = LocalContext.current
    val appContext = context.applicationContext ?: context
    SideEffect {
        SkipIntervalPrefs.init(appContext)
    }
    return SkipIntervalPrefs.intervalSeconds.collectAsStateWithLifecycle()
}

@Composable
internal fun rememberSkipFeedback(songId: Long): MutableState<SkipFeedbackState?> {
    val state = remember(songId) { mutableStateOf<SkipFeedbackState?>(null) }
    val current = state.value
    LaunchedEffect(current?.tick, songId) {
        if (current != null) {
            delay(SKIP_STACK_WINDOW_MS)
            if (state.value?.tick == current.tick) {
                state.value = null
            }
        }
    }
    return state
}

internal fun performSkipTap(
    feedbackState: MutableState<SkipFeedbackState?>,
    direction: Int,
    intervalSeconds: Int,
    seekBy: (Long) -> Unit,
    nowMs: Long = SystemClock.elapsedRealtime(),
) {
    seekBy(skipStepMs(direction, intervalSeconds))
    feedbackState.value = registerSkipTap(
        current = feedbackState.value,
        direction = direction,
        intervalSeconds = intervalSeconds,
        nowMs = nowMs,
    )
}

/**
 * Non-interactive left/right overlay that displays a soft scrim, replay/forward icon,
 * and stacked delta badge (e.g. "-10s", "+20s") over album art or a video viewport.
 */
@Composable
internal fun SkipFeedbackOverlay(
    feedback: SkipFeedbackState?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 0.dp,
    large: Boolean = false,
    edgeAligned: Boolean = false,
) {
    var lastBackward by remember { mutableStateOf<SkipFeedbackState?>(null) }
    var lastForward by remember { mutableStateOf<SkipFeedbackState?>(null) }
    val backwardToShow = if (feedback != null && feedback.direction < 0) feedback else lastBackward
    val forwardToShow = if (feedback != null && feedback.direction > 0) feedback else lastForward

    SideEffect {
        if (feedback != null) {
            if (feedback.direction < 0) lastBackward = feedback else lastForward = feedback
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(cornerRadius)),
    ) {
        AnimatedVisibility(
            visible = feedback != null && feedback.direction < 0,
            enter = fadeIn(tween(90)),
            exit = fadeOut(tween(220)),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxWidth(0.5f)
                .fillMaxHeight(),
        ) {
            backwardToShow?.let { shown ->
                SkipSideBadge(
                    feedback = shown,
                    isBackward = true,
                    activeTick = if (feedback != null && feedback.direction < 0) feedback.tick else null,
                    large = large,
                    edgeAligned = edgeAligned,
                )
            }
        }

        AnimatedVisibility(
            visible = feedback != null && feedback.direction > 0,
            enter = fadeIn(tween(90)),
            exit = fadeOut(tween(220)),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxWidth(0.5f)
                .fillMaxHeight(),
        ) {
            forwardToShow?.let { shown ->
                SkipSideBadge(
                    feedback = shown,
                    isBackward = false,
                    activeTick = if (feedback != null && feedback.direction > 0) feedback.tick else null,
                    large = large,
                    edgeAligned = edgeAligned,
                )
            }
        }
    }
}

@Composable
private fun SkipSideBadge(
    feedback: SkipFeedbackState,
    isBackward: Boolean,
    activeTick: Int?,
    large: Boolean,
    edgeAligned: Boolean,
) {
    val popScale = remember { Animatable(1f) }
    LaunchedEffect(activeTick) {
        if (activeTick != null) {
            popScale.snapTo(1.12f)
            popScale.animateTo(1f, animationSpec = tween(180))
        }
    }

    val scrimStart = if (isBackward) Color.Black.copy(alpha = 0.34f) else Color.Transparent
    val scrimEnd = if (isBackward) Color.Transparent else Color.Black.copy(alpha = 0.34f)
    val contentAlignment = when {
        edgeAligned && isBackward -> Alignment.CenterStart
        edgeAligned -> Alignment.CenterEnd
        else -> Alignment.Center
    }
    val horizontalPad = if (edgeAligned) 40.dp else 12.dp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.horizontalGradient(0f to scrimStart, 1f to scrimEnd))
            .padding(horizontal = horizontalPad),
        contentAlignment = contentAlignment,
    ) {
        Surface(
            shape = RoundedCornerShape(if (large) 28.dp else 22.dp),
            color = Color.Black.copy(alpha = 0.62f),
            modifier = Modifier.graphicsLayer {
                scaleX = popScale.value
                scaleY = popScale.value
            },
        ) {
            Column(
                modifier = Modifier.padding(
                    horizontal = if (large) 20.dp else 16.dp,
                    vertical = if (large) 12.dp else 10.dp,
                ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Icon(
                    painter = painterResource(if (isBackward) R.drawable.ic_replay else R.drawable.ic_forward),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(if (large) 28.dp else 24.dp),
                )
                Text(
                    text = formatSkipBadge(feedback.totalDeltaMs),
                    style = if (large) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
                    color = Color.White,
                )
            }
        }
    }
}
