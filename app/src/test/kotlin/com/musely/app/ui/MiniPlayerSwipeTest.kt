package com.musely.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MiniPlayerSwipeTest {

    @Test
    fun clampMiniPlayerDrag_clampsWithinBoundsAndGuardsInvalidLimits() {
        assertEquals(0f, clampMiniPlayerDrag(0f, 104f), 0.0001f)
        assertEquals(42.5f, clampMiniPlayerDrag(42.5f, 104f), 0.0001f)
        assertEquals(-42.5f, clampMiniPlayerDrag(-42.5f, 104f), 0.0001f)

        assertEquals(104f, clampMiniPlayerDrag(104f, 104f), 0.0001f)
        assertEquals(104f, clampMiniPlayerDrag(250f, 104f), 0.0001f)
        assertEquals(-104f, clampMiniPlayerDrag(-104f, 104f), 0.0001f)
        assertEquals(-104f, clampMiniPlayerDrag(-250f, 104f), 0.0001f)

        assertEquals(0f, clampMiniPlayerDrag(50f, 0f), 0.0001f)
        assertEquals(0f, clampMiniPlayerDrag(-50f, -10f), 0.0001f)
        assertEquals(0f, clampMiniPlayerDrag(Float.NaN, 104f), 0.0001f)
        assertEquals(0f, clampMiniPlayerDrag(20f, Float.NaN), 0.0001f)
        assertEquals(0f, clampMiniPlayerDrag(20f, Float.POSITIVE_INFINITY), 0.0001f)
    }

    @Test
    fun resolveMiniPlayerSwipe_ignoresSmallSlowDragsAndInvalidInputs() {
        assertEquals(MiniPlayerSwipeAction.None, resolveMiniPlayerSwipe(0f, 0f, 64f))
        assertEquals(MiniPlayerSwipeAction.None, resolveMiniPlayerSwipe(-63.9f, 0f, 64f))
        assertEquals(MiniPlayerSwipeAction.None, resolveMiniPlayerSwipe(63.9f, 0f, 64f))
        assertEquals(MiniPlayerSwipeAction.None, resolveMiniPlayerSwipe(-30f, -799f, 64f))
        assertEquals(MiniPlayerSwipeAction.None, resolveMiniPlayerSwipe(30f, 799f, 64f))

        assertEquals(MiniPlayerSwipeAction.None, resolveMiniPlayerSwipe(-100f, 0f, 0f))
        assertEquals(MiniPlayerSwipeAction.None, resolveMiniPlayerSwipe(-100f, 0f, -10f))
        assertEquals(MiniPlayerSwipeAction.None, resolveMiniPlayerSwipe(Float.NaN, 0f, 64f))
        assertEquals(MiniPlayerSwipeAction.None, resolveMiniPlayerSwipe(-100f, Float.NaN, 64f))
        assertEquals(MiniPlayerSwipeAction.None, resolveMiniPlayerSwipe(-100f, 0f, Float.POSITIVE_INFINITY))
    }

    @Test
    fun resolveMiniPlayerSwipe_commitsPastThresholdInBothDirections() {
        assertEquals(MiniPlayerSwipeAction.Next, resolveMiniPlayerSwipe(-64f, 0f, 64f))
        assertEquals(MiniPlayerSwipeAction.Next, resolveMiniPlayerSwipe(-104f, -150f, 64f))
        // Tiny opposite lift jitter should not cancel a deliberate drag past threshold.
        assertEquals(MiniPlayerSwipeAction.Next, resolveMiniPlayerSwipe(-80f, 120f, 64f))

        assertEquals(MiniPlayerSwipeAction.Previous, resolveMiniPlayerSwipe(64f, 0f, 64f))
        assertEquals(MiniPlayerSwipeAction.Previous, resolveMiniPlayerSwipe(104f, 150f, 64f))
        assertEquals(MiniPlayerSwipeAction.Previous, resolveMiniPlayerSwipe(80f, -120f, 64f))
    }

    @Test
    fun resolveMiniPlayerSwipe_commitsQuickFlicks() {
        assertEquals(MiniPlayerSwipeAction.Next, resolveMiniPlayerSwipe(-12f, -800f, 64f))
        assertEquals(MiniPlayerSwipeAction.Next, resolveMiniPlayerSwipe(0f, -1_200f, 64f))

        assertEquals(MiniPlayerSwipeAction.Previous, resolveMiniPlayerSwipe(12f, 800f, 64f))
        assertEquals(MiniPlayerSwipeAction.Previous, resolveMiniPlayerSwipe(0f, 1_200f, 64f))

        // Non-positive velocity threshold disables velocity triggers while preserving distance commit.
        assertEquals(MiniPlayerSwipeAction.None, resolveMiniPlayerSwipe(-12f, -2_000f, 64f, velocityThresholdPxPerSec = 0f))
        assertEquals(MiniPlayerSwipeAction.Next, resolveMiniPlayerSwipe(-80f, -2_000f, 64f, velocityThresholdPxPerSec = 0f))
    }

    @Test
    fun resolveMiniPlayerSwipe_cancelsWhenReversingDirectionMidGesture() {
        // Past threshold left, then flicked/pulled back right.
        assertEquals(MiniPlayerSwipeAction.None, resolveMiniPlayerSwipe(-80f, 400f, 64f))
        assertEquals(MiniPlayerSwipeAction.None, resolveMiniPlayerSwipe(-80f, 1_000f, 64f))

        // Past threshold right, then flicked/pulled back left.
        assertEquals(MiniPlayerSwipeAction.None, resolveMiniPlayerSwipe(80f, -400f, 64f))
        assertEquals(MiniPlayerSwipeAction.None, resolveMiniPlayerSwipe(80f, -1_000f, 64f))

        // Below threshold in one direction, flicked hard the opposite way.
        assertEquals(MiniPlayerSwipeAction.None, resolveMiniPlayerSwipe(-20f, 1_000f, 64f))
        assertEquals(MiniPlayerSwipeAction.None, resolveMiniPlayerSwipe(20f, -1_000f, 64f))
    }

    @Test
    fun miniPlayerCueAlpha_isZeroAtRestAndRampsOnlyForActiveSide() {
        // Idle: neither cue bleeds behind rounded corners.
        assertEquals(0f, miniPlayerCueAlpha(0f, isPrevCue = true, thresholdPx = 64f), 0.0001f)
        assertEquals(0f, miniPlayerCueAlpha(0f, isPrevCue = false, thresholdPx = 64f), 0.0001f)

        // Dragging right reveals Prev and hides Next.
        assertEquals(0.25f, miniPlayerCueAlpha(16f, isPrevCue = true, thresholdPx = 64f), 0.0001f)
        assertEquals(0.5f, miniPlayerCueAlpha(32f, isPrevCue = true, thresholdPx = 64f), 0.0001f)
        assertEquals(1f, miniPlayerCueAlpha(64f, isPrevCue = true, thresholdPx = 64f), 0.0001f)
        assertEquals(1f, miniPlayerCueAlpha(104f, isPrevCue = true, thresholdPx = 64f), 0.0001f)
        assertEquals(0f, miniPlayerCueAlpha(32f, isPrevCue = false, thresholdPx = 64f), 0.0001f)

        // Dragging left reveals Next and hides Prev.
        assertEquals(0.25f, miniPlayerCueAlpha(-16f, isPrevCue = false, thresholdPx = 64f), 0.0001f)
        assertEquals(0.5f, miniPlayerCueAlpha(-32f, isPrevCue = false, thresholdPx = 64f), 0.0001f)
        assertEquals(1f, miniPlayerCueAlpha(-64f, isPrevCue = false, thresholdPx = 64f), 0.0001f)
        assertEquals(1f, miniPlayerCueAlpha(-104f, isPrevCue = false, thresholdPx = 64f), 0.0001f)
        assertEquals(0f, miniPlayerCueAlpha(-32f, isPrevCue = true, thresholdPx = 64f), 0.0001f)

        // Invalid thresholds/offsets stay hidden.
        assertEquals(0f, miniPlayerCueAlpha(40f, isPrevCue = true, thresholdPx = 0f), 0.0001f)
        assertEquals(0f, miniPlayerCueAlpha(-40f, isPrevCue = false, thresholdPx = -10f), 0.0001f)
        assertEquals(0f, miniPlayerCueAlpha(Float.NaN, isPrevCue = true, thresholdPx = 64f), 0.0001f)
        assertEquals(0f, miniPlayerCueAlpha(40f, isPrevCue = true, thresholdPx = Float.POSITIVE_INFINITY), 0.0001f)
    }
}
