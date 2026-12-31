package com.musely.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.ListeningExecutorService
import com.google.common.util.concurrent.MoreExecutors
import java.io.FileNotFoundException
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Owns the player so music keeps going when the app's screen is closed. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private val sleepHandler = Handler(Looper.getMainLooper())
    private val artworkExecutor: ListeningExecutorService =
        MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())

    private val sleepTickRunnable = object : Runnable {
        override fun run() {
            onSleepTimerTick()
        }
    }

    private val sleepTimerHost = object : SleepTimerController.Host {
        override fun onTimerUpdated() {
            stopSleepTimerTicks()
            onSleepTimerTick()
        }

        override fun onTimerExtended() {
            session?.player?.volume = 1f
            stopSleepTimerTicks()
            onSleepTimerTick()
        }

        override fun onTimerCanceled() {
            stopSleepTimerTicks()
            session?.player?.volume = 1f
        }

        override fun onFadeOutChanged(enabled: Boolean) {
            if (!enabled) {
                session?.player?.volume = 1f
            }
            if (SleepTimerController.state.value.mode != SleepTimerMode.Off) {
                stopSleepTimerTicks()
                onSleepTimerTick()
            }
        }
    }

    private val sleepPlayerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val sleepState = SleepTimerController.state.value
            if (sleepState.mode != SleepTimerMode.EndOfTrack) return
            val player = session?.player ?: return
            if (shouldPauseForEndOfTrack(sleepState.mode, reason)) {
                finishSleepTimer(player, pausePlayback = true)
            } else {
                player.volume = 1f
                stopSleepTimerTicks()
                onSleepTimerTick()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED &&
                SleepTimerController.state.value.mode == SleepTimerMode.EndOfTrack
            ) {
                session?.player?.let { finishSleepTimer(it, pausePlayback = true) }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val mode = SleepTimerController.state.value.mode
            if (mode == SleepTimerMode.Off) return
            if (!isPlaying) {
                session?.player?.volume = 1f
            }
            if (mode == SleepTimerMode.EndOfTrack) {
                stopSleepTimerTicks()
                if (isPlaying) {
                    onSleepTimerTick()
                }
            } else if (isPlaying) {
                stopSleepTimerTicks()
                onSleepTimerTick()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        SleepTimerController.init(applicationContext)
        // Enable both audio and video pipelines with decoder fallback for local media containers.
        val renderers = DefaultRenderersFactory(this)
            .setEnableDecoderFallback(true)
        val player = ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        // Keep video decoding off until a visible video viewport in the foreground requests it.
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
            .build()

        player.addListener(sleepPlayerListener)

        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .setCallback(SessionCallback())
            .setBitmapLoader(CoverBitmapLoader(applicationContext, artworkExecutor))
            .build()
        SleepTimerController.attachHost(sleepTimerHost)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        stopSleepTimerTicks()
        SleepTimerController.detachHost(sleepTimerHost)
        SleepTimerController.clearActiveTimer()
        session?.run {
            player.removeListener(sleepPlayerListener)
            player.volume = 1f
            player.release()
            release()
        }
        session = null
        artworkExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun stopSleepTimerTicks() {
        sleepHandler.removeCallbacks(sleepTickRunnable)
    }

    private fun finishSleepTimer(player: Player, pausePlayback: Boolean) {
        stopSleepTimerTicks()
        if (pausePlayback) {
            player.pause()
        }
        player.volume = 1f
        SleepTimerController.clearActiveTimer()
    }

    private fun onSleepTimerTick() {
        val player = session?.player ?: return
        val sleepState = SleepTimerController.state.value
        when (sleepState.mode) {
            SleepTimerMode.Off -> {
                stopSleepTimerTicks()
                player.volume = 1f
            }

            SleepTimerMode.Duration -> {
                val now = SystemClock.elapsedRealtime()
                val remainingMs = (sleepState.endAtElapsedMs - now).coerceAtLeast(0L)
                if (remainingMs <= 0L) {
                    finishSleepTimer(player, pausePlayback = true)
                    return
                }
                SleepTimerController.updateDurationRemaining(remainingMs)
                player.volume = if (player.isPlaying) {
                    computeSleepTimerVolume(remainingMs, sleepState.fadeOutEnabled)
                } else {
                    1f
                }
                val nextDelayMs = when {
                    sleepState.fadeOutEnabled && remainingMs <= SLEEP_TIMER_FADE_MS ->
                        minOf(FADE_TICK_MS, remainingMs)
                    sleepState.fadeOutEnabled ->
                        minOf(IDLE_TICK_MS, remainingMs - SLEEP_TIMER_FADE_MS)
                    else ->
                        minOf(IDLE_TICK_MS, remainingMs)
                }.coerceAtLeast(MIN_TICK_MS)
                sleepHandler.postDelayed(sleepTickRunnable, nextDelayMs)
            }

            SleepTimerMode.EndOfTrack -> {
                if (sleepState.fadeOutEnabled && player.isPlaying && player.duration > 0L) {
                    val trackRemainingMs = (player.duration - player.currentPosition).coerceAtLeast(0L)
                    player.volume = computeSleepTimerVolume(trackRemainingMs, fadeOutEnabled = true)
                    val nextDelayMs = if (trackRemainingMs <= SLEEP_TIMER_FADE_MS) {
                        FADE_TICK_MS
                    } else {
                        minOf(IDLE_TICK_MS, trackRemainingMs - SLEEP_TIMER_FADE_MS).coerceAtLeast(MIN_TICK_MS)
                    }
                    sleepHandler.postDelayed(sleepTickRunnable, nextDelayMs)
                } else {
                    player.volume = 1f
                    if (player.isPlaying) {
                        sleepHandler.postDelayed(sleepTickRunnable, IDLE_TICK_MS)
                    }
                }
            }
        }
    }

    companion object {
        private const val FADE_TICK_MS = 250L
        private const val IDLE_TICK_MS = 1_000L
        private const val MIN_TICK_MS = 50L
    }

    private class CoverBitmapLoader(
        private val context: Context,
        private val executor: ListeningExecutorService,
    ) : BitmapLoader {

        override fun supportsMimeType(mimeType: String): Boolean =
            mimeType.startsWith("image/", ignoreCase = true)

        override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
            executor.submit(Callable {
                decodeSampledBitmap(data, NOTIFICATION_ART_PX)
                    ?.downscaleIfNeeded(NOTIFICATION_ART_PX)
                    ?: throw IllegalArgumentException("Could not decode cover image bytes")
            })

        override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> =
            executor.submit(Callable {
                ArtCache.loadFromUri(context, uri, NOTIFICATION_ART_PX)
                    ?: throw FileNotFoundException("No cover art available for $uri")
            })

        companion object {
            private const val NOTIFICATION_ART_PX = 384
        }
    }

    private class SessionCallback : MediaSession.Callback {
        /** Controllers send only the track id; the playable audio or video URI is rebuilt here. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> = Futures.immediateFuture(
            mediaItems.map { item ->
                val id = item.mediaId.toLongOrNull() ?: return@map item
                item.buildUpon()
                    .setUri(trackUri(id))
                    .build()
            },
        )
    }
}
