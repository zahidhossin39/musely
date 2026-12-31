package com.musely.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SkipSeekTest {

    @Test
    fun sanitizeSkipIntervalSeconds_acceptsSupportedAndRejectsInvalid() {
        assertEquals(listOf(5, 10, 15, 30), SKIP_INTERVAL_OPTIONS)
        assertEquals(5, sanitizeSkipIntervalSeconds(5))
        assertEquals(10, sanitizeSkipIntervalSeconds(10))
        assertEquals(15, sanitizeSkipIntervalSeconds(15))
        assertEquals(30, sanitizeSkipIntervalSeconds(30))

        assertEquals(DEFAULT_SKIP_INTERVAL_SECONDS, sanitizeSkipIntervalSeconds(0))
        assertEquals(DEFAULT_SKIP_INTERVAL_SECONDS, sanitizeSkipIntervalSeconds(-10))
        assertEquals(DEFAULT_SKIP_INTERVAL_SECONDS, sanitizeSkipIntervalSeconds(7))
        assertEquals(DEFAULT_SKIP_INTERVAL_SECONDS, sanitizeSkipIntervalSeconds(60))
        assertEquals(DEFAULT_SKIP_INTERVAL_SECONDS, sanitizeSkipIntervalSeconds(Int.MAX_VALUE))
    }

    @Test
    fun skipIntervalLabel_andSkipStepMs_sanitizeAndSignProperly() {
        assertEquals("5 seconds", skipIntervalLabel(5))
        assertEquals("10 seconds", skipIntervalLabel(99))
        assertEquals(-15_000L, skipStepMs(-1, 15))
        assertEquals(15_000L, skipStepMs(1, 15))
        assertEquals(-10_000L, skipStepMs(-5, 999))
        assertEquals(10_000L, skipStepMs(0, 999))
    }

    @Test
    fun registerSkipTap_stacksConsecutiveTapsInSameDirectionWithinWindow() {
        val first = registerSkipTap(
            current = null,
            direction = 1,
            intervalSeconds = 10,
            nowMs = 1_000L,
        )
        assertEquals(SkipFeedbackState(direction = 1, totalDeltaMs = 10_000L, tick = 1, lastTapMs = 1_000L), first)

        val second = registerSkipTap(
            current = first,
            direction = 1,
            intervalSeconds = 10,
            nowMs = 1_600L,
        )
        assertEquals(SkipFeedbackState(direction = 1, totalDeltaMs = 20_000L, tick = 2, lastTapMs = 1_600L), second)

        val atBoundary = registerSkipTap(
            current = second,
            direction = 1,
            intervalSeconds = 10,
            nowMs = 1_600L + SKIP_STACK_WINDOW_MS,
        )
        assertEquals(30_000L, atBoundary.totalDeltaMs)
        assertEquals(3, atBoundary.tick)
        assertEquals(1_600L + SKIP_STACK_WINDOW_MS, atBoundary.lastTapMs)
    }

    @Test
    fun registerSkipTap_stacksBackwardTapsAndUsesSanitizedInterval() {
        val first = registerSkipTap(
            current = null,
            direction = -1,
            intervalSeconds = 5,
            nowMs = 2_000L,
        )
        val second = registerSkipTap(
            current = first,
            direction = -1,
            intervalSeconds = 5,
            nowMs = 2_400L,
        )
        val thirdWithInvalidInterval = registerSkipTap(
            current = second,
            direction = -1,
            intervalSeconds = -3,
            nowMs = 2_800L,
        )
        assertEquals(-5_000L, first.totalDeltaMs)
        assertEquals(-10_000L, second.totalDeltaMs)
        assertEquals(-20_000L, thirdWithInvalidInterval.totalDeltaMs)
        assertEquals(3, thirdWithInvalidInterval.tick)
    }

    @Test
    fun registerSkipTap_resetsWhenSwitchingDirection() {
        val forward = registerSkipTap(
            current = null,
            direction = 1,
            intervalSeconds = 15,
            nowMs = 1_000L,
        )
        val stackedForward = registerSkipTap(
            current = forward,
            direction = 1,
            intervalSeconds = 15,
            nowMs = 1_500L,
        )
        assertEquals(30_000L, stackedForward.totalDeltaMs)

        val switchedBackward = registerSkipTap(
            current = stackedForward,
            direction = -1,
            intervalSeconds = 15,
            nowMs = 1_700L,
        )
        assertEquals(
            SkipFeedbackState(direction = -1, totalDeltaMs = -15_000L, tick = 3, lastTapMs = 1_700L),
            switchedBackward,
        )
    }

    @Test
    fun registerSkipTap_resetsAfterWindowExpiresOrClockMovesBackward() {
        val first = registerSkipTap(
            current = null,
            direction = 1,
            intervalSeconds = 30,
            nowMs = 5_000L,
        )
        val expired = registerSkipTap(
            current = first,
            direction = 1,
            intervalSeconds = 30,
            nowMs = 5_000L + SKIP_STACK_WINDOW_MS + 1L,
        )
        assertEquals(30_000L, expired.totalDeltaMs)
        assertEquals(2, expired.tick)
        assertEquals(5_000L + SKIP_STACK_WINDOW_MS + 1L, expired.lastTapMs)

        val backwardClock = registerSkipTap(
            current = expired,
            direction = 1,
            intervalSeconds = 30,
            nowMs = 1_000L,
        )
        assertEquals(30_000L, backwardClock.totalDeltaMs)
        assertEquals(3, backwardClock.tick)
        assertEquals(1_000L, backwardClock.lastTapMs)
    }

    @Test
    fun formatSkipBadge_formatsNegativePositiveAndZeroLabels() {
        assertEquals("-30s", formatSkipBadge(-30_000L))
        assertEquals("-10s", formatSkipBadge(-10_000L))
        assertEquals("-5s", formatSkipBadge(-5_000L))
        assertEquals("0s", formatSkipBadge(0L))
        assertEquals("0s", formatSkipBadge(500L))
        assertEquals("0s", formatSkipBadge(-500L))
        assertEquals("+5s", formatSkipBadge(5_000L))
        assertEquals("+20s", formatSkipBadge(20_000L))
        assertEquals("+60s", formatSkipBadge(60_000L))
    }

    @Test
    fun shouldSingleTapStackSkip_onlyStacksOnSameActiveSideWithinWindow() {
        val activeForward = registerSkipTap(current = null, direction = 1, intervalSeconds = 10, nowMs = 1_000L)
        assertEquals(false, shouldSingleTapStackSkip(null, direction = 1, nowMs = 1_000L))
        assertEquals(true, shouldSingleTapStackSkip(activeForward, direction = 1, nowMs = 1_500L))
        assertEquals(true, shouldSingleTapStackSkip(activeForward, direction = 1, nowMs = 1_000L + SKIP_STACK_WINDOW_MS))
        assertEquals(false, shouldSingleTapStackSkip(activeForward, direction = -1, nowMs = 1_500L))
        assertEquals(false, shouldSingleTapStackSkip(activeForward, direction = 1, nowMs = 1_000L + SKIP_STACK_WINDOW_MS + 1L))
        assertEquals(false, shouldSingleTapStackSkip(activeForward, direction = 1, nowMs = 999L))
    }
}
