package com.musely.app

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStateStoreTest {

    private fun audioSong(id: Long, durationMs: Long = 180_000L): Song = Song(
        id = id,
        title = "Track $id",
        artist = "Artist",
        album = "Album",
        albumId = 1L,
        durationMs = durationMs,
        track = 1,
        isVideo = false,
    )

    private fun videoSong(mediaId: Long, durationMs: Long = 90_000L): Song = Song(
        id = videoTrackId(mediaId),
        title = "Video $mediaId",
        artist = "Movies",
        album = "Movies",
        albumId = -1L,
        durationMs = durationMs,
        track = 0,
        isVideo = true,
    )

    @Test
    fun encodeAndDecodePlaybackStateJson_roundTripsMixedAudioAndNegativeVideoIds() {
        val v0 = videoTrackId(0L)
        val v5 = videoTrackId(5L)
        val original = SavedPlaybackState(
            queueTrackIds = listOf(0L, 10L, v5, 20L, v0),
            currentTrackId = v5,
            positionMs = 42_500L,
            shuffleEnabled = true,
            repeatMode = Player.REPEAT_MODE_ALL,
            videoMode = VideoPlaybackMode.AudioOnly,
        )

        val json = encodePlaybackStateJson(original)
        val decoded = decodePlaybackStateJson(json)

        assertEquals(original, decoded)
    }

    @Test
    fun encodeAndDecodePlaybackStateJson_handlesEmptyStateAndNullCurrentTrack() {
        val empty = SavedPlaybackState()
        val decoded = decodePlaybackStateJson(encodePlaybackStateJson(empty))

        assertEquals(empty, decoded)
        assertNull(decoded.currentTrackId)
        assertTrue(decoded.queueTrackIds.isEmpty())
        assertEquals(0L, decoded.positionMs)
        assertFalse(decoded.shuffleEnabled)
        assertEquals(Player.REPEAT_MODE_OFF, decoded.repeatMode)
        assertEquals(VideoPlaybackMode.Video, decoded.videoMode)
    }

    @Test
    fun encodePlaybackStateJson_preservesDuplicateQueueEntriesAndIndexAndSanitizesInvalidFields() {
        val v2 = videoTrackId(2L)
        val state = SavedPlaybackState(
            queueTrackIds = listOf(1L, v2, 1L, 3L, v2),
            currentTrackId = v2,
            currentQueueIndex = 4,
            positionMs = -250L,
            shuffleEnabled = false,
            repeatMode = 99,
            videoMode = VideoPlaybackMode.Video,
        )

        val decoded = decodePlaybackStateJson(encodePlaybackStateJson(state))
        assertEquals(listOf(1L, v2, 1L, 3L, v2), decoded.queueTrackIds)
        assertEquals(v2, decoded.currentTrackId)
        assertEquals(4, decoded.currentQueueIndex)
        assertEquals(0L, decoded.positionMs)
        assertEquals(Player.REPEAT_MODE_OFF, decoded.repeatMode)
    }

    @Test
    fun decodePlaybackStateJson_handlesCorruptAndBlankInputsSafely() {
        assertEquals(SavedPlaybackState(), decodePlaybackStateJson(""))
        assertEquals(SavedPlaybackState(), decodePlaybackStateJson("   "))
        assertEquals(SavedPlaybackState(), decodePlaybackStateJson("{not json"))
        assertEquals(SavedPlaybackState(), decodePlaybackStateJson("[]"))
        assertEquals(SavedPlaybackState(), decodePlaybackStateJson("null"))
        assertEquals(SavedPlaybackState(), decodePlaybackStateJson("\"text\""))
    }

    @Test
    fun decodePlaybackStateJson_sanitizesInvalidFieldsAndUnknownModes() {
        val raw = """
            {
              "version": 1,
              "queueTrackKeys": ["a:5", "bad", "a:-1", "v:-3", "x:9", "a:5", 42, 42.5, "v:0", null],
              "currentTrackKey": "v:-1",
              "positionMs": -9000,
              "shuffleEnabled": true,
              "repeatMode": 77,
              "videoMode": "PictureInPicture"
            }
        """.trimIndent()

        val decoded = decodePlaybackStateJson(raw)
        assertEquals(listOf(5L, 5L, 42L, videoTrackId(0L)), decoded.queueTrackIds)
        assertNull(decoded.currentTrackId)
        assertNull(decoded.currentQueueIndex)
        assertEquals(0L, decoded.positionMs)
        assertTrue(decoded.shuffleEnabled)
        assertEquals(Player.REPEAT_MODE_OFF, decoded.repeatMode)
        assertEquals(VideoPlaybackMode.Video, decoded.videoMode)
    }

    @Test
    fun decodePlaybackStateJson_acceptsCaseInsensitiveVideoModeAndValidRepeatModes() {
        val raw = """
            {
              "queueTrackKeys": ["a:1"],
              "currentTrackKey": "a:1",
              "positionMs": 1000,
              "repeatMode": ${Player.REPEAT_MODE_ONE},
              "videoMode": "  audioonly  "
            }
        """.trimIndent()

        val decoded = decodePlaybackStateJson(raw)
        assertEquals(Player.REPEAT_MODE_ONE, decoded.repeatMode)
        assertEquals(VideoPlaybackMode.AudioOnly, decoded.videoMode)
        assertEquals(Player.REPEAT_MODE_OFF, sanitizeRepeatMode(-1))
        assertEquals(Player.REPEAT_MODE_ALL, sanitizeRepeatMode(Player.REPEAT_MODE_ALL))
        assertEquals(Player.REPEAT_MODE_ONE, sanitizeRepeatMode(Player.REPEAT_MODE_ONE))
        assertEquals(VideoPlaybackMode.Video, parseVideoPlaybackMode(null))
        assertEquals(VideoPlaybackMode.Video, parseVideoPlaybackMode(""))
        assertEquals(VideoPlaybackMode.Video, parseVideoPlaybackMode("unknown"))
    }

    @Test
    fun resolveRestoredPlayback_restoresSurvivingQueueCurrentTrackAndPosition() {
        val s1 = audioSong(1L, 100_000L)
        val v3 = videoSong(3L, 80_000L)
        val s2 = audioSong(2L, 200_000L)
        val available = listOf(s1, v3, s2).associateBy { it.id }

        val plan = resolveRestoredPlayback(
            saved = SavedPlaybackState(
                queueTrackIds = listOf(s1.id, v3.id, s2.id),
                currentTrackId = v3.id,
                positionMs = 35_000L,
                shuffleEnabled = true,
                repeatMode = Player.REPEAT_MODE_ALL,
                videoMode = VideoPlaybackMode.AudioOnly,
            ),
            availableTracksById = available,
            hiddenIds = emptySet(),
        )

        assertTrue(plan.hasQueue)
        assertEquals(listOf(s1, v3, s2), plan.queueTracks)
        assertEquals(1, plan.currentIndex)
        assertEquals(35_000L, plan.positionMs)
        assertTrue(plan.shuffleEnabled)
        assertEquals(Player.REPEAT_MODE_ALL, plan.repeatMode)
        assertEquals(VideoPlaybackMode.AudioOnly, plan.videoMode)
    }

    @Test
    fun resolveRestoredPlayback_fallsBackToFirstSurvivingTrackWhenCurrentDeletedOrHidden() {
        val s1 = audioSong(1L)
        val s2 = audioSong(2L)
        val s3 = audioSong(3L)
        val available = mapOf(s1.id to s1, s2.id to s2, s3.id to s3)

        val hiddenPlan = resolveRestoredPlayback(
            saved = SavedPlaybackState(
                queueTrackIds = listOf(s1.id, s2.id, s3.id),
                currentTrackId = s2.id,
                positionMs = 55_000L,
                repeatMode = Player.REPEAT_MODE_ONE,
            ),
            availableTracksById = available,
            hiddenIds = setOf(s1.id, s2.id),
        )

        assertTrue(hiddenPlan.hasQueue)
        assertEquals(listOf(s3), hiddenPlan.queueTracks)
        assertEquals(0, hiddenPlan.currentIndex)
        assertEquals(0L, hiddenPlan.positionMs)
        assertEquals(Player.REPEAT_MODE_ONE, hiddenPlan.repeatMode)

        val deletedPlan = resolveRestoredPlayback(
            saved = SavedPlaybackState(
                queueTrackIds = listOf(999L, s2.id, s3.id),
                currentTrackId = 999L,
                positionMs = 20_000L,
            ),
            availableTracksById = available,
            hiddenIds = emptySet(),
        )

        assertTrue(deletedPlan.hasQueue)
        assertEquals(listOf(s2, s3), deletedPlan.queueTracks)
        assertEquals(0, deletedPlan.currentIndex)
        assertEquals(0L, deletedPlan.positionMs)
    }

    @Test
    fun resolveRestoredPlayback_emptySurvivingQueueStillPreservesModes() {
        val s1 = audioSong(1L)
        val plan = resolveRestoredPlayback(
            saved = SavedPlaybackState(
                queueTrackIds = listOf(s1.id, 99L),
                currentTrackId = s1.id,
                positionMs = 12_000L,
                shuffleEnabled = true,
                repeatMode = Player.REPEAT_MODE_ALL,
                videoMode = VideoPlaybackMode.AudioOnly,
            ),
            availableTracksById = mapOf(s1.id to s1),
            hiddenIds = setOf(s1.id),
        )

        assertFalse(plan.hasQueue)
        assertTrue(plan.queueTracks.isEmpty())
        assertEquals(-1, plan.currentIndex)
        assertEquals(0L, plan.positionMs)
        assertTrue(plan.shuffleEnabled)
        assertEquals(Player.REPEAT_MODE_ALL, plan.repeatMode)
        assertEquals(VideoPlaybackMode.AudioOnly, plan.videoMode)
    }

    @Test
    fun resolveRestoredPlayback_clampsPositionToDurationAndAllowsNonNegativeWhenDurationUnknown() {
        val known = audioSong(1L, durationMs = 60_000L)
        val unknown = audioSong(2L, durationMs = 0L)
        val available = mapOf(known.id to known, unknown.id to unknown)

        val overDuration = resolveRestoredPlayback(
            saved = SavedPlaybackState(
                queueTrackIds = listOf(known.id),
                currentTrackId = known.id,
                positionMs = 120_000L,
            ),
            availableTracksById = available,
            hiddenIds = emptySet(),
        )
        assertEquals(60_000L, overDuration.positionMs)

        val negativeKnown = resolveRestoredPlayback(
            saved = SavedPlaybackState(
                queueTrackIds = listOf(known.id),
                currentTrackId = known.id,
                positionMs = -1_000L,
            ),
            availableTracksById = available,
            hiddenIds = emptySet(),
        )
        assertEquals(0L, negativeKnown.positionMs)

        val positiveUnknown = resolveRestoredPlayback(
            saved = SavedPlaybackState(
                queueTrackIds = listOf(unknown.id),
                currentTrackId = unknown.id,
                positionMs = 45_000L,
            ),
            availableTracksById = available,
            hiddenIds = emptySet(),
        )
        assertEquals(45_000L, positiveUnknown.positionMs)

        val negativeUnknown = resolveRestoredPlayback(
            saved = SavedPlaybackState(
                queueTrackIds = listOf(unknown.id),
                currentTrackId = unknown.id,
                positionMs = -500L,
            ),
            availableTracksById = available,
            hiddenIds = emptySet(),
        )
        assertEquals(0L, negativeUnknown.positionMs)
    }

    @Test
    fun resolveRestoredPlayback_preservesDuplicateQueueEntriesAndAdjustsCurrentIndex() {
        val s1 = audioSong(1L, 100_000L)
        val v4 = videoSong(4L, 100_000L)
        val s2 = audioSong(2L, 100_000L)
        val available = mapOf(s1.id to s1, v4.id to v4, s2.id to s2)

        // Exact duplicate occurrence at raw index 4 survives deletion of hidden track s2 (index 3 -> shifted to 3)
        val plan = resolveRestoredPlayback(
            saved = SavedPlaybackState(
                queueTrackIds = listOf(s1.id, v4.id, s1.id, s2.id, v4.id),
                currentTrackId = v4.id,
                currentQueueIndex = 4,
                positionMs = 15_000L,
                repeatMode = 42,
            ),
            availableTracksById = available,
            hiddenIds = setOf(s2.id),
        )

        assertTrue(plan.hasQueue)
        assertEquals(listOf(s1, v4, s1, v4), plan.queueTracks)
        assertEquals(3, plan.currentIndex)
        assertEquals(15_000L, plan.positionMs)
        assertEquals(Player.REPEAT_MODE_OFF, plan.repeatMode)
    }

    @Test
    fun shouldDeferPlaybackRestore_waitsForPendingOrFailedScansOfMixedQueues() {
        val mixed = listOf(1L, videoTrackId(5L))

        // Before any scan runs
        assertTrue(
            shouldDeferPlaybackRestore(
                savedQueueTrackIds = mixed,
                canReadAudio = true,
                canReadVideos = true,
                audioScanSucceeded = false,
                videoScanSucceeded = false,
                libraryScanAttempted = false,
            ),
        )

        // Mixed queue: audio succeeded, video scan failed transiently while permitted -> defer!
        assertTrue(
            shouldDeferPlaybackRestore(
                savedQueueTrackIds = mixed,
                canReadAudio = true,
                canReadVideos = true,
                audioScanSucceeded = true,
                videoScanSucceeded = false,
                libraryScanAttempted = true,
            ),
        )

        // Mixed queue: video succeeded, audio scan failed transiently while permitted -> defer!
        assertTrue(
            shouldDeferPlaybackRestore(
                savedQueueTrackIds = mixed,
                canReadAudio = true,
                canReadVideos = true,
                audioScanSucceeded = false,
                videoScanSucceeded = true,
                libraryScanAttempted = true,
            ),
        )

        // Mixed queue: both permitted scans succeeded -> proceed!
        assertFalse(
            shouldDeferPlaybackRestore(
                savedQueueTrackIds = mixed,
                canReadAudio = true,
                canReadVideos = true,
                audioScanSucceeded = true,
                videoScanSucceeded = true,
                libraryScanAttempted = true,
            ),
        )

        // Mixed queue: video permission not granted, audio succeeded -> proceed with surviving audio!
        assertFalse(
            shouldDeferPlaybackRestore(
                savedQueueTrackIds = mixed,
                canReadAudio = true,
                canReadVideos = false,
                audioScanSucceeded = true,
                videoScanSucceeded = false,
                libraryScanAttempted = true,
            ),
        )
    }

    @Test
    fun shouldDeferPlaybackRestore_handlesVideoOnlyPermissionAndEmptySavedQueue() {
        val videoOnlyQueue = listOf(videoTrackId(3L))

        // Video-only permission granted and video scan succeeded -> proceed without waiting for audio!
        assertFalse(
            shouldDeferPlaybackRestore(
                savedQueueTrackIds = videoOnlyQueue,
                canReadAudio = false,
                canReadVideos = true,
                audioScanSucceeded = false,
                videoScanSucceeded = true,
                libraryScanAttempted = true,
            ),
        )

        // Empty saved queue with readable permission waits until at least one scan succeeds
        assertTrue(
            shouldDeferPlaybackRestore(
                savedQueueTrackIds = emptyList(),
                canReadAudio = false,
                canReadVideos = true,
                audioScanSucceeded = false,
                videoScanSucceeded = false,
                libraryScanAttempted = true,
            ),
        )
        assertFalse(
            shouldDeferPlaybackRestore(
                savedQueueTrackIds = emptyList(),
                canReadAudio = false,
                canReadVideos = true,
                audioScanSucceeded = false,
                videoScanSucceeded = true,
                libraryScanAttempted = true,
            ),
        )

        // Empty saved queue with neither permission granted after scan attempt does not stall forever
        assertFalse(
            shouldDeferPlaybackRestore(
                savedQueueTrackIds = emptyList(),
                canReadAudio = false,
                canReadVideos = false,
                audioScanSucceeded = false,
                videoScanSucceeded = false,
                libraryScanAttempted = true,
            ),
        )
    }

    @Test
    fun hasMissingPermissionForSavedTracks_detectsRevokedAudioOrVideoAccessOnMixedQueue() {
        val mixed = listOf(10L, videoTrackId(3L))
        val audioOnly = listOf(10L, 11L)
        val videoOnly = listOf(videoTrackId(3L))

        assertTrue(hasMissingPermissionForSavedTracks(mixed, canReadAudio = true, canReadVideos = false))
        assertTrue(hasMissingPermissionForSavedTracks(mixed, canReadAudio = false, canReadVideos = true))
        assertFalse(hasMissingPermissionForSavedTracks(mixed, canReadAudio = true, canReadVideos = true))
        assertFalse(hasMissingPermissionForSavedTracks(audioOnly, canReadAudio = true, canReadVideos = false))
        assertTrue(hasMissingPermissionForSavedTracks(videoOnly, canReadAudio = true, canReadVideos = false))
        assertFalse(hasMissingPermissionForSavedTracks(emptyList(), canReadAudio = false, canReadVideos = false))
    }
}
