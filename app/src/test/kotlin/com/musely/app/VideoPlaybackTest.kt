package com.musely.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoPlaybackTest {

    @Test
    fun shouldRenderVideoRequiresVideoTrackModeVisibilityAndForeground() {
        assertTrue(
            shouldRenderVideo(
                isVideoTrack = true,
                mode = VideoPlaybackMode.Video,
                isPlayerVisible = true,
                isAppInForeground = true,
            ),
        )
        assertFalse(
            shouldRenderVideo(
                isVideoTrack = false,
                mode = VideoPlaybackMode.Video,
                isPlayerVisible = true,
                isAppInForeground = true,
            ),
        )
        assertFalse(
            shouldRenderVideo(
                isVideoTrack = true,
                mode = VideoPlaybackMode.AudioOnly,
                isPlayerVisible = true,
                isAppInForeground = true,
            ),
        )
        assertFalse(
            shouldRenderVideo(
                isVideoTrack = true,
                mode = VideoPlaybackMode.Video,
                isPlayerVisible = false,
                isAppInForeground = true,
            ),
        )
        assertFalse(
            shouldRenderVideo(
                isVideoTrack = true,
                mode = VideoPlaybackMode.Video,
                isPlayerVisible = true,
                isAppInForeground = false,
            ),
        )
    }

    @Test
    fun shouldKeepScreenOnOnlyWhenRenderingAndPlaying() {
        assertTrue(shouldKeepScreenOn(isRenderingVideo = true, isPlaying = true))
        assertFalse(shouldKeepScreenOn(isRenderingVideo = true, isPlaying = false))
        assertFalse(shouldKeepScreenOn(isRenderingVideo = false, isPlaying = true))
        assertFalse(shouldKeepScreenOn(isRenderingVideo = false, isPlaying = false))
    }

    @Test
    fun shouldExitFullscreenWhenSwitchingToAudioOnlyOrAudioTrack() {
        assertFalse(
            shouldExitFullscreen(
                isFullscreen = false,
                isVideoTrack = false,
                mode = VideoPlaybackMode.AudioOnly,
            ),
        )
        assertFalse(
            shouldExitFullscreen(
                isFullscreen = true,
                isVideoTrack = true,
                mode = VideoPlaybackMode.Video,
            ),
        )
        assertTrue(
            shouldExitFullscreen(
                isFullscreen = true,
                isVideoTrack = true,
                mode = VideoPlaybackMode.AudioOnly,
            ),
        )
        assertTrue(
            shouldExitFullscreen(
                isFullscreen = true,
                isVideoTrack = false,
                mode = VideoPlaybackMode.Video,
            ),
        )
    }

    @Test
    fun videoDimensionsComputesSafeAndClampedAspectRatios() {
        val unknown = VideoDimensions()
        assertFalse(unknown.hasSize)
        assertEquals(VideoDimensions.DEFAULT_ASPECT_RATIO, unknown.aspectRatio, 0.001f)

        val hd = VideoDimensions(width = 1920, height = 1080)
        assertTrue(hd.hasSize)
        assertEquals(16f / 9f, hd.aspectRatio, 0.001f)
        assertEquals(16f / 9f, hd.inlineAspectRatio, 0.001f)

        val anamorphic = VideoDimensions(width = 720, height = 480, pixelWidthHeightRatio = 1.2f)
        assertEquals(1.8f, anamorphic.aspectRatio, 0.001f)

        val tallPortrait = VideoDimensions(width = 1080, height = 1920)
        assertEquals(9f / 16f, tallPortrait.aspectRatio, 0.001f)
        assertEquals(VideoDimensions.MIN_INLINE_ASPECT_RATIO, tallPortrait.inlineAspectRatio, 0.001f)

        val ultraWide = VideoDimensions(width = 3840, height = 1000)
        assertEquals(3.84f, ultraWide.aspectRatio, 0.001f)
        assertEquals(VideoDimensions.MAX_INLINE_ASPECT_RATIO, ultraWide.inlineAspectRatio, 0.001f)

        val invalidPixelRatio = VideoDimensions(width = 1280, height = 720, pixelWidthHeightRatio = Float.NaN)
        assertEquals(16f / 9f, invalidPixelRatio.aspectRatio, 0.001f)
    }

    @Test
    fun clampedSeekPositionRespectsZeroAndDurationBounds() {
        assertEquals(0L, clampedSeekPosition(currentMs = 4_000L, deltaMs = -10_000L, durationMs = 60_000L))
        assertEquals(15_000L, clampedSeekPosition(currentMs = 5_000L, deltaMs = 10_000L, durationMs = 60_000L))
        assertEquals(60_000L, clampedSeekPosition(currentMs = 55_000L, deltaMs = 10_000L, durationMs = 60_000L))
        assertEquals(15_000L, clampedSeekPosition(currentMs = 5_000L, deltaMs = 10_000L, durationMs = 0L))
        assertEquals(0L, clampedSeekPosition(currentMs = 2_000L, deltaMs = -10_000L, durationMs = 0L))
    }

    @Test
    fun videoTrackAudioWarningOnlyWarnsMissingAudioInAudioOnlyMode() {
        val video = Song(
            id = videoTrackId(7L),
            title = "Silent Screen Recording",
            artist = "Movies",
            album = "Movies",
            albumId = -1L,
            durationMs = 30_000L,
            track = 0,
            isVideo = true,
        )

        assertNull(
            MainViewModel.PlaybackMessages.videoTrackAudioWarning(
                song = video,
                hasGroups = true,
                hasAudioGroup = false,
                hasSupportedAudio = false,
                audioOnly = false,
            ),
        )
        assertEquals(
            "\"Silent Screen Recording\" has no audio track",
            MainViewModel.PlaybackMessages.videoTrackAudioWarning(
                song = video,
                hasGroups = true,
                hasAudioGroup = false,
                hasSupportedAudio = false,
                audioOnly = true,
            ),
        )
        assertEquals(
            "Audio format in \"Silent Screen Recording\" is not supported",
            MainViewModel.PlaybackMessages.videoTrackAudioWarning(
                song = video,
                hasGroups = true,
                hasAudioGroup = true,
                hasSupportedAudio = false,
                audioOnly = false,
            ),
        )
    }

    @Test
    fun playbackErrorMessageReflectsVideoOrAudioOnlyMode() {
        val video = Song(
            id = videoTrackId(9L),
            title = "Concert",
            artist = "Movies",
            album = "Movies",
            albumId = -1L,
            durationMs = 45_000L,
            track = 0,
            isVideo = true,
        )

        assertEquals(
            "Unable to play \"Concert\"",
            MainViewModel.PlaybackMessages.playbackErrorMessage(video, videoMode = true),
        )
        assertEquals(
            "Unable to play audio from \"Concert\"",
            MainViewModel.PlaybackMessages.playbackErrorMessage(video, videoMode = false),
        )
    }
}
