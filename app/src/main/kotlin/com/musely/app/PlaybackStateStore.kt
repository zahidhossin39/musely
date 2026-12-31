package com.musely.app

import android.content.Context
import androidx.media3.common.Player
import org.json.JSONArray
import org.json.JSONObject

private const val PLAYBACK_STATE_JSON_VERSION = 1
internal const val PLAYBACK_STATE_PREFS_NAME = "musely_playback_state"
internal const val KEY_PLAYBACK_STATE_JSON = "saved_playback_state_json"

/** Persisted snapshot of the user's playback queue, position, and modes across app restarts. */
data class SavedPlaybackState(
    val queueTrackIds: List<Long> = emptyList(),
    val currentTrackId: Long? = null,
    val currentQueueIndex: Int? = null,
    val positionMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val videoMode: VideoPlaybackMode = VideoPlaybackMode.Video,
)

/** Sanitized restoration plan produced after matching [SavedPlaybackState] against the device library. */
data class PlaybackRestorePlan(
    val queueTracks: List<Song> = emptyList(),
    val currentIndex: Int = -1,
    val positionMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val videoMode: VideoPlaybackMode = VideoPlaybackMode.Video,
) {
    val hasQueue: Boolean get() = queueTracks.isNotEmpty() && currentIndex in queueTracks.indices
}

/** Clamps any integer into a valid Media3 repeat mode, defaulting unknown values to OFF. */
internal fun sanitizeRepeatMode(repeatMode: Int): Int = when (repeatMode) {
    Player.REPEAT_MODE_OFF,
    Player.REPEAT_MODE_ALL,
    Player.REPEAT_MODE_ONE,
    -> repeatMode
    else -> Player.REPEAT_MODE_OFF
}

/** Parses a persisted [VideoPlaybackMode] name, defaulting unknown values to [VideoPlaybackMode.Video]. */
internal fun parseVideoPlaybackMode(raw: String?): VideoPlaybackMode {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return VideoPlaybackMode.Video
    return VideoPlaybackMode.entries.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }
        ?: VideoPlaybackMode.Video
}

/**
 * Serializes [state] into a UTF-8 JSON string using `org.json` and [encodeTrackKey] so audio and
 * negative video track IDs never collide.
 */
fun encodePlaybackStateJson(state: SavedPlaybackState): String {
    val root = JSONObject()
    root.put("version", PLAYBACK_STATE_JSON_VERSION)

    val queueKeys = JSONArray()
    for (trackId in state.queueTrackIds) {
        queueKeys.put(encodeTrackKey(trackId))
    }
    root.put("queueTrackKeys", queueKeys)

    if (state.currentTrackId != null) {
        root.put("currentTrackKey", encodeTrackKey(state.currentTrackId))
    } else {
        root.put("currentTrackKey", JSONObject.NULL)
    }

    val safeIndex = state.currentQueueIndex?.takeIf { it >= 0 && it in state.queueTrackIds.indices }
    if (safeIndex != null) {
        root.put("currentQueueIndex", safeIndex)
    } else {
        root.put("currentQueueIndex", JSONObject.NULL)
    }

    root.put("positionMs", state.positionMs.coerceAtLeast(0L))
    root.put("shuffleEnabled", state.shuffleEnabled)
    root.put("repeatMode", sanitizeRepeatMode(state.repeatMode))
    root.put("videoMode", state.videoMode.name)
    return root.toString()
}

/**
 * Parses [raw] JSON into a [SavedPlaybackState].
 * Returns default [SavedPlaybackState] when [raw] is blank or malformed.
 */
fun decodePlaybackStateJson(raw: String): SavedPlaybackState {
    if (raw.isBlank()) return SavedPlaybackState()
    return try {
        val root = JSONObject(raw)
        val queueTrackIds = parseTrackKeys(root.optJSONArray("queueTrackKeys"))
        val currentTrackId = decodeTrackKeyValue(root.opt("currentTrackKey"))
        val rawIndex = if (root.isNull("currentQueueIndex")) {
            null
        } else {
            when (val value = root.opt("currentQueueIndex")) {
                is Int -> value.takeIf { it >= 0 && it in queueTrackIds.indices }
                is Long -> value.takeIf { it in 0L..queueTrackIds.lastIndex.toLong() }?.toInt()
                is Short -> value.toInt().takeIf { it >= 0 && it in queueTrackIds.indices }
                is Byte -> value.toInt().takeIf { it >= 0 && it in queueTrackIds.indices }
                else -> null
            }
        }
        val positionMs = root.optLong("positionMs", 0L).coerceAtLeast(0L)
        val shuffleEnabled = root.optBoolean("shuffleEnabled", false)
        val repeatMode = sanitizeRepeatMode(root.optInt("repeatMode", Player.REPEAT_MODE_OFF))
        val rawVideoMode = if (root.isNull("videoMode")) null else root.optString("videoMode", "")
        val videoMode = parseVideoPlaybackMode(rawVideoMode)
        SavedPlaybackState(
            queueTrackIds = queueTrackIds,
            currentTrackId = currentTrackId,
            currentQueueIndex = rawIndex,
            positionMs = positionMs,
            shuffleEnabled = shuffleEnabled,
            repeatMode = repeatMode,
            videoMode = videoMode,
        )
    } catch (_: Exception) {
        SavedPlaybackState()
    }
}

private fun parseTrackKeys(array: JSONArray?): List<Long> {
    if (array == null) return emptyList()
    val result = ArrayList<Long>(array.length())
    for (i in 0 until array.length()) {
        val id = decodeTrackKeyValue(array.opt(i))
        if (id != null) {
            result += id
        }
    }
    return result
}

private fun decodeTrackKeyValue(value: Any?): Long? = when (value) {
    is String -> decodeTrackKey(value)
    is Long -> value.takeIf { it >= 0L }
    is Int -> value.toLong().takeIf { it >= 0L }
    is Short -> value.toLong().takeIf { it >= 0L }
    is Byte -> value.toLong().takeIf { it >= 0L }
    else -> null
}

internal fun hasMissingPermissionForSavedTracks(
    savedQueueTrackIds: List<Long>,
    canReadAudio: Boolean,
    canReadVideos: Boolean,
): Boolean =
    (!canReadAudio && savedQueueTrackIds.any { !isVideoTrackId(it) }) ||
        (!canReadVideos && savedQueueTrackIds.any(::isVideoTrackId))

/**
 * Returns true when queue restoration should wait for a pending or failed media scan rather than
 * partially restoring a mixed queue or prematurely marking restore complete.
 */
internal fun shouldDeferPlaybackRestore(
    savedQueueTrackIds: List<Long>,
    canReadAudio: Boolean,
    canReadVideos: Boolean,
    audioScanSucceeded: Boolean,
    videoScanSucceeded: Boolean,
    libraryScanAttempted: Boolean,
): Boolean {
    if (!libraryScanAttempted) return true
    val hasAudioTracks = savedQueueTrackIds.any { !isVideoTrackId(it) }
    val hasVideoTracks = savedQueueTrackIds.any(::isVideoTrackId)
    val waitingForAudio = canReadAudio && !audioScanSucceeded && hasAudioTracks
    val waitingForVideos = canReadVideos && !videoScanSucceeded && hasVideoTracks
    if (waitingForAudio || waitingForVideos) return true
    if (savedQueueTrackIds.isEmpty()) {
        val canScanAnything = canReadAudio || canReadVideos
        return canScanAnything && !audioScanSucceeded && !videoScanSucceeded
    }
    return false
}

/**
 * Resolves [saved] against [availableTracksById] and [hiddenIds]:
 * - Deduplicates and drops deleted, missing, or hidden queue tracks.
 * - Restores [SavedPlaybackState.currentTrackId] with a clamped position when it survives.
 * - Falls back to the first surviving queue track at `0L` if the current track is gone or hidden.
 * - Always preserves sanitized shuffle, repeat, and video mode even when no queue track survives.
 */
internal fun resolveRestoredPlayback(
    saved: SavedPlaybackState,
    availableTracksById: Map<Long, Song>,
    hiddenIds: Set<Long>,
): PlaybackRestorePlan {
    val safeRepeatMode = sanitizeRepeatMode(saved.repeatMode)
    val survivingTracks = ArrayList<Song>(saved.queueTrackIds.size)
    var matchedByIndex = -1
    for ((rawIndex, trackId) in saved.queueTrackIds.withIndex()) {
        if (trackId in hiddenIds) continue
        val track = availableTracksById[trackId] ?: continue
        if (rawIndex == saved.currentQueueIndex &&
            (saved.currentTrackId == null || saved.currentTrackId == trackId)
        ) {
            matchedByIndex = survivingTracks.size
        }
        survivingTracks += track
    }

    if (survivingTracks.isEmpty()) {
        return PlaybackRestorePlan(
            queueTracks = emptyList(),
            currentIndex = -1,
            positionMs = 0L,
            shuffleEnabled = saved.shuffleEnabled,
            repeatMode = safeRepeatMode,
            videoMode = saved.videoMode,
        )
    }

    val matchedIndex = when {
        matchedByIndex >= 0 -> matchedByIndex
        saved.currentQueueIndex == null -> saved.currentTrackId?.let { targetId ->
            survivingTracks.indexOfFirst { it.id == targetId }
        } ?: -1
        else -> -1
    }

    return if (matchedIndex >= 0) {
        val track = survivingTracks[matchedIndex]
        val clampedPosition = if (track.durationMs > 0L) {
            saved.positionMs.coerceIn(0L, track.durationMs)
        } else {
            saved.positionMs.coerceAtLeast(0L)
        }
        PlaybackRestorePlan(
            queueTracks = survivingTracks,
            currentIndex = matchedIndex,
            positionMs = clampedPosition,
            shuffleEnabled = saved.shuffleEnabled,
            repeatMode = safeRepeatMode,
            videoMode = saved.videoMode,
        )
    } else {
        PlaybackRestorePlan(
            queueTracks = survivingTracks,
            currentIndex = 0,
            positionMs = 0L,
            shuffleEnabled = saved.shuffleEnabled,
            repeatMode = safeRepeatMode,
            videoMode = saved.videoMode,
        )
    }
}

/** SharedPreferences-backed persistence wrapper for [SavedPlaybackState]. */
class PlaybackStateStore(
    context: Context,
    prefsName: String = PLAYBACK_STATE_PREFS_NAME,
    private val key: String = KEY_PLAYBACK_STATE_JSON,
) {
    private val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    fun load(): SavedPlaybackState =
        decodePlaybackStateJson(prefs.getString(key, null).orEmpty())

    fun save(state: SavedPlaybackState) {
        prefs.edit()
            .putString(key, encodePlaybackStateJson(state))
            .apply()
    }
}
