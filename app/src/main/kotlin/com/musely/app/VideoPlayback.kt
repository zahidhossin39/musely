package com.musely.app

/** How local videos are presented in Now Playing: full video or audio-only. */
enum class VideoPlaybackMode {
    Video,
    AudioOnly,
}

/** Intrinsic video frame dimensions reported by the player. */
data class VideoDimensions(
    val width: Int = 0,
    val height: Int = 0,
    val pixelWidthHeightRatio: Float = 1f,
) {
    val hasSize: Boolean get() = width > 0 && height > 0

    /** Display aspect ratio (width / height), falling back to 16:9 until known. */
    val aspectRatio: Float
        get() {
            if (!hasSize) return DEFAULT_ASPECT_RATIO
            val ratio = if (pixelWidthHeightRatio.isFinite() && pixelWidthHeightRatio > 0f) {
                pixelWidthHeightRatio
            } else {
                1f
            }
            val computed = (width * ratio) / height
            return if (computed.isFinite() && computed > 0f) computed else DEFAULT_ASPECT_RATIO
        }

    /** Aspect ratio clamped for inline portrait framing so tall or ultra-wide clips stay balanced. */
    val inlineAspectRatio: Float
        get() = aspectRatio.coerceIn(MIN_INLINE_ASPECT_RATIO, MAX_INLINE_ASPECT_RATIO)

    companion object {
        const val DEFAULT_ASPECT_RATIO = 16f / 9f
        const val MIN_INLINE_ASPECT_RATIO = 0.75f
        const val MAX_INLINE_ASPECT_RATIO = 2.2f
    }
}

/**
 * Video frames are only decoded when a video track is active in Video mode with the player on
 * screen and the app in the foreground; otherwise ExoPlayer disables the video track to save
 * battery while keeping audio playing smoothly.
 */
internal fun shouldRenderVideo(
    isVideoTrack: Boolean,
    mode: VideoPlaybackMode,
    isPlayerVisible: Boolean,
    isAppInForeground: Boolean,
): Boolean = isVideoTrack &&
    mode == VideoPlaybackMode.Video &&
    isPlayerVisible &&
    isAppInForeground

/** Keep the screen awake only while video frames are actively playing on screen. */
internal fun shouldKeepScreenOn(isRenderingVideo: Boolean, isPlaying: Boolean): Boolean =
    isRenderingVideo && isPlaying

/** Fullscreen landscape only applies while watching a video track in Video mode. */
internal fun shouldExitFullscreen(
    isFullscreen: Boolean,
    isVideoTrack: Boolean,
    mode: VideoPlaybackMode,
): Boolean = isFullscreen && (!isVideoTrack || mode != VideoPlaybackMode.Video)

/** Computes a bounded seek target when jumping forward or backward by [deltaMs]. */
internal fun clampedSeekPosition(currentMs: Long, deltaMs: Long, durationMs: Long): Long {
    val raw = currentMs + deltaMs
    return if (durationMs > 0L) raw.coerceIn(0L, durationMs) else raw.coerceAtLeast(0L)
}
