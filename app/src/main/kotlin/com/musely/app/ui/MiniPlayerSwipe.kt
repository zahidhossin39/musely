package com.musely.app.ui

internal const val MINI_PLAYER_MAX_DRAG_DP = 104f
internal const val MINI_PLAYER_THRESHOLD_DP = 64f
internal const val MINI_PLAYER_VELOCITY_THRESHOLD_PX_PER_SEC = 800f

/** Outcome of releasing a horizontal drag on the Mini Player. */
enum class MiniPlayerSwipeAction {
    None,
    Previous,
    Next,
}

/** Clamps horizontal Mini Player drag offset to `[-maxDragPx, maxDragPx]`. */
internal fun clampMiniPlayerDrag(rawOffsetPx: Float, maxDragPx: Float): Float {
    if (!maxDragPx.isFinite() || maxDragPx <= 0f || rawOffsetPx.isNaN()) return 0f
    return rawOffsetPx.coerceIn(-maxDragPx, maxDragPx)
}

/**
 * Resolves a released horizontal swipe into track navigation.
 *
 * Swiping left (negative offset/velocity) advances to [MiniPlayerSwipeAction.Next];
 * swiping right (positive offset/velocity) goes to [MiniPlayerSwipeAction.Previous].
 * Deliberately reversing direction mid-gesture cancels instead of accidentally skipping.
 */
internal fun resolveMiniPlayerSwipe(
    offsetPx: Float,
    velocityPxPerSec: Float,
    thresholdPx: Float,
    velocityThresholdPxPerSec: Float = MINI_PLAYER_VELOCITY_THRESHOLD_PX_PER_SEC,
): MiniPlayerSwipeAction {
    if (!thresholdPx.isFinite() || thresholdPx <= 0f || !offsetPx.isFinite() || !velocityPxPerSec.isFinite()) {
        return MiniPlayerSwipeAction.None
    }
    val effectiveVelocityThreshold =
        if (velocityThresholdPxPerSec.isFinite() && velocityThresholdPxPerSec > 0f) {
            velocityThresholdPxPerSec
        } else {
            Float.POSITIVE_INFINITY
        }
    val reversalCancelVelocity = effectiveVelocityThreshold * 0.5f

    return when {
        offsetPx < 0f -> when {
            velocityPxPerSec >= reversalCancelVelocity -> MiniPlayerSwipeAction.None
            offsetPx <= -thresholdPx || velocityPxPerSec <= -effectiveVelocityThreshold -> MiniPlayerSwipeAction.Next
            else -> MiniPlayerSwipeAction.None
        }
        offsetPx > 0f -> when {
            velocityPxPerSec <= -reversalCancelVelocity -> MiniPlayerSwipeAction.None
            offsetPx >= thresholdPx || velocityPxPerSec >= effectiveVelocityThreshold -> MiniPlayerSwipeAction.Previous
            else -> MiniPlayerSwipeAction.None
        }
        velocityPxPerSec <= -effectiveVelocityThreshold -> MiniPlayerSwipeAction.Next
        velocityPxPerSec >= effectiveVelocityThreshold -> MiniPlayerSwipeAction.Previous
        else -> MiniPlayerSwipeAction.None
    }
}

/**
 * Opacity (`0f..1f`) for the behind-card swipe cue.
 *
 * Returns `0f` at rest and for the opposite cue so nothing bleeds behind rounded corners,
 * ramping smoothly to `1f` once drag distance reaches [thresholdPx].
 */
internal fun miniPlayerCueAlpha(
    offsetPx: Float,
    isPrevCue: Boolean,
    thresholdPx: Float,
): Float {
    if (!thresholdPx.isFinite() || thresholdPx <= 0f || !offsetPx.isFinite()) return 0f
    val directionalOffset = if (isPrevCue) offsetPx else -offsetPx
    if (directionalOffset <= 0f) return 0f
    return (directionalOffset / thresholdPx).coerceIn(0f, 1f)
}
