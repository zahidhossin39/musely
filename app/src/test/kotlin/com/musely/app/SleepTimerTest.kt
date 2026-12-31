package com.musely.app

import androidx.media3.common.Player
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepTimerTest {

    @Test
    fun `computeSleepTimerVolume returns full volume when fade out is disabled`() {
        assertEquals(1f, computeSleepTimerVolume(remainingMs = 10_000L, fadeOutEnabled = false), 0.0001f)
        assertEquals(1f, computeSleepTimerVolume(remainingMs = 5_000L, fadeOutEnabled = false), 0.0001f)
        assertEquals(1f, computeSleepTimerVolume(remainingMs = 0L, fadeOutEnabled = false), 0.0001f)
        assertEquals(1f, computeSleepTimerVolume(remainingMs = -500L, fadeOutEnabled = false), 0.0001f)
    }

    @Test
    fun `computeSleepTimerVolume interpolates linearly across fade window and clamps bounds`() {
        assertEquals(1f, computeSleepTimerVolume(remainingMs = 15_000L, fadeOutEnabled = true), 0.0001f)
        assertEquals(1f, computeSleepTimerVolume(remainingMs = 10_000L, fadeOutEnabled = true), 0.0001f)
        assertEquals(0.75f, computeSleepTimerVolume(remainingMs = 7_500L, fadeOutEnabled = true), 0.0001f)
        assertEquals(0.5f, computeSleepTimerVolume(remainingMs = 5_000L, fadeOutEnabled = true), 0.0001f)
        assertEquals(0.25f, computeSleepTimerVolume(remainingMs = 2_500L, fadeOutEnabled = true), 0.0001f)
        assertEquals(0f, computeSleepTimerVolume(remainingMs = 0L, fadeOutEnabled = true), 0.0001f)
        assertEquals(0f, computeSleepTimerVolume(remainingMs = -2_000L, fadeOutEnabled = true), 0.0001f)
    }

    @Test
    fun `computeSleepTimerVolume handles non-positive fade window safely`() {
        assertEquals(1f, computeSleepTimerVolume(remainingMs = 100L, fadeOutEnabled = true, fadeWindowMs = 0L), 0.0001f)
        assertEquals(0f, computeSleepTimerVolume(remainingMs = 0L, fadeOutEnabled = true, fadeWindowMs = 0L), 0.0001f)
    }

    @Test
    fun `formatSleepTimerPill returns null when off and End for end of track`() {
        assertNull(formatSleepTimerPill(SleepTimerState(mode = SleepTimerMode.Off, remainingMs = 60_000L)))
        assertEquals("End", formatSleepTimerPill(SleepTimerState(mode = SleepTimerMode.EndOfTrack)))
    }

    @Test
    fun `formatSleepTimerPill rounds partial seconds up and formats hours`() {
        assertEquals(
            "15:00",
            formatSleepTimerPill(SleepTimerState(mode = SleepTimerMode.Duration, remainingMs = 14 * 60_000L + 59_200L)),
        )
        assertEquals(
            "15:00",
            formatSleepTimerPill(SleepTimerState(mode = SleepTimerMode.Duration, remainingMs = 15 * 60_000L)),
        )
        assertEquals(
            "0:01",
            formatSleepTimerPill(SleepTimerState(mode = SleepTimerMode.Duration, remainingMs = 1L)),
        )
        assertEquals(
            "0:00",
            formatSleepTimerPill(SleepTimerState(mode = SleepTimerMode.Duration, remainingMs = 0L)),
        )
        assertEquals(
            "1:00:00",
            formatSleepTimerPill(SleepTimerState(mode = SleepTimerMode.Duration, remainingMs = 60 * 60_000L)),
        )
        assertEquals(
            "1:01:02",
            formatSleepTimerPill(
                SleepTimerState(mode = SleepTimerMode.Duration, remainingMs = 3_661_001L),
            ),
        )
    }

    @Test
    fun `formatSleepTimerPill always emits ASCII digits under non-Latin locales`() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))
            assertEquals(
                "14:52",
                formatSleepTimerPill(SleepTimerState(mode = SleepTimerMode.Duration, remainingMs = 14 * 60_000L + 52_000L)),
            )
            assertEquals(
                "1:05:09",
                formatSleepTimerPill(SleepTimerState(mode = SleepTimerMode.Duration, remainingMs = 3_908_100L)),
            )
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun `formatSleepPresetLabel formats minute and hour presets cleanly`() {
        assertEquals("15 minutes", formatSleepPresetLabel(15))
        assertEquals("30 minutes", formatSleepPresetLabel(30))
        assertEquals("45 minutes", formatSleepPresetLabel(45))
        assertEquals("1 hour", formatSleepPresetLabel(60))
        assertEquals("2 hours", formatSleepPresetLabel(120))
        assertEquals("1 minute", formatSleepPresetLabel(1))
        assertEquals("90 minutes", formatSleepPresetLabel(90))
    }

    @Test
    fun `formatSleepInlineNote matches timer mode`() {
        assertNull(formatSleepInlineNote(SleepTimerState(mode = SleepTimerMode.Off)))
        assertEquals("Stops after track", formatSleepInlineNote(SleepTimerState(mode = SleepTimerMode.EndOfTrack)))
        assertEquals(
            "Sleep in 14:52",
            formatSleepInlineNote(SleepTimerState(mode = SleepTimerMode.Duration, remainingMs = 14 * 60_000L + 51_100L)),
        )
    }

    @Test
    fun `shouldPauseForEndOfTrack pauses only on auto and repeat transitions`() {
        assertTrue(shouldPauseForEndOfTrack(SleepTimerMode.EndOfTrack, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO))
        assertTrue(shouldPauseForEndOfTrack(SleepTimerMode.EndOfTrack, Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT))
        assertFalse(shouldPauseForEndOfTrack(SleepTimerMode.EndOfTrack, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK))
        assertFalse(
            shouldPauseForEndOfTrack(
                SleepTimerMode.EndOfTrack,
                Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED,
            ),
        )
        assertFalse(shouldPauseForEndOfTrack(SleepTimerMode.Off, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO))
        assertFalse(shouldPauseForEndOfTrack(SleepTimerMode.Duration, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO))
        assertFalse(shouldPauseForEndOfTrack(SleepTimerMode.Duration, Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT))
    }

    @Test
    fun `extendSleepTimerEnd adds extension from current end or now when expired`() {
        assertEquals(
            1_300_000L,
            extendSleepTimerEnd(currentEndAtMs = 1_000_000L, nowElapsedMs = 400_000L),
        )
        assertEquals(
            1_300_000L,
            extendSleepTimerEnd(currentEndAtMs = 500_000L, nowElapsedMs = 1_000_000L),
        )
        assertEquals(
            1_060_000L,
            extendSleepTimerEnd(currentEndAtMs = 1_000_000L, nowElapsedMs = 900_000L, extensionMs = 60_000L),
        )
    }
}
