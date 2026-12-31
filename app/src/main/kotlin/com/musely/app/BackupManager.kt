package com.musely.app

import android.content.Context
import android.net.Uri
import com.musely.app.download.DownloadFormat
import com.musely.app.download.VideoQuality
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private const val BACKUP_VERSION = 1
private const val MAX_BACKUP_BYTES = 8 * 1024 * 1024
private const val DURATION_MATCH_TOLERANCE_MS = 3_000L

/** Metadata saved per track inside a backup so tracks still match after reinstalling or moving phones. */
data class BackupTrackRef(
    val trackKey: String,
    val isVideo: Boolean,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
)

data class BackupPlaylist(
    val id: String,
    val name: String,
    val createdAtMs: Long,
    val tracks: List<BackupTrackRef>,
)

data class BackupSettings(
    val skipIntervalSeconds: Int = 10,
    val sleepTimerFadeOut: Boolean = true,
    val defaultDownloadFormat: String = DownloadFormat.Audio.name,
    val videoQuality: String = VideoQuality.P720.name,
)

data class MuselyBackup(
    val version: Int = BACKUP_VERSION,
    val exportedAtMs: Long = 0L,
    val playlists: List<BackupPlaylist> = emptyList(),
    val starred: List<BackupTrackRef> = emptyList(),
    val hidden: List<BackupTrackRef> = emptyList(),
    val settings: BackupSettings = BackupSettings(),
)

data class BackupMergeResult(
    val nextState: LibraryUserState,
    val playlistsMerged: Int,
    val starredAdded: Int,
    val hiddenAdded: Int,
    val matchedTracks: Int,
    val skippedTracks: Int,
)

data class BackupRestoreSummary(
    val playlistsMerged: Int,
    val starredAdded: Int,
    val hiddenAdded: Int,
    val matchedTracks: Int,
    val skippedTracks: Int,
) {
    fun toMessage(): String {
        val parts = mutableListOf<String>()
        if (playlistsMerged > 0) parts += if (playlistsMerged == 1) "1 playlist" else "$playlistsMerged playlists"
        if (starredAdded > 0) parts += "$starredAdded starred"
        if (hiddenAdded > 0) parts += "$hiddenAdded hidden"
        val base = if (parts.isEmpty()) "Backup restored (already up to date)" else "Restored ${parts.joinToString(" · ")}"
        return if (skippedTracks > 0) "$base ($skippedTracks not found on device)" else base
    }
}

fun defaultBackupFileName(date: LocalDate = LocalDate.now()): String =
    "musely-backup-$date.json"

private fun normalizeText(raw: String): String =
    raw.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")

private fun Song.toBackupTrackRef(): BackupTrackRef = BackupTrackRef(
    trackKey = encodeTrackKey(id),
    isVideo = isVideo,
    title = title,
    artist = artist,
    album = album,
    durationMs = durationMs.coerceAtLeast(0L),
)

/** Builds a portable [MuselyBackup] from the current library state and preferences. */
fun createMuselyBackup(
    userState: LibraryUserState,
    allTracks: List<Song>,
    settings: BackupSettings,
    nowMs: Long = System.currentTimeMillis(),
): MuselyBackup {
    val tracksById = allTracks.associateBy { it.id }
    fun refOf(id: Long): BackupTrackRef =
        tracksById[id]?.toBackupTrackRef()
            ?: BackupTrackRef(
                trackKey = encodeTrackKey(id),
                isVideo = isVideoTrackId(id),
                title = "",
                artist = "",
                album = "",
                durationMs = 0L,
            )

    val customPlaylists = userState.playlists
        .filterNot { it.isSystem || it.id == PlaylistStore.STARRED_PLAYLIST_ID }
        .map { playlist ->
            BackupPlaylist(
                id = playlist.id,
                name = playlist.name,
                createdAtMs = playlist.createdAtMs,
                tracks = playlist.songIds.distinct().map(::refOf),
            )
        }
    return MuselyBackup(
        version = BACKUP_VERSION,
        exportedAtMs = nowMs,
        playlists = customPlaylists,
        starred = userState.starredSongIds.distinct().map(::refOf),
        hidden = userState.hiddenSongIds.map(::refOf),
        settings = settings,
    )
}

/** Encodes [backup] as readable UTF-8 JSON. */
fun encodeMuselyBackupJson(backup: MuselyBackup): String {
    val root = JSONObject()
    root.put("format", "musely-backup")
    root.put("version", backup.version)
    root.put("exportedAtMs", backup.exportedAtMs)

    val playlistsArray = JSONArray()
    for (playlist in backup.playlists) {
        val obj = JSONObject()
        obj.put("id", playlist.id)
        obj.put("name", playlist.name)
        obj.put("createdAtMs", playlist.createdAtMs)
        obj.put("tracks", encodeTrackRefs(playlist.tracks))
        playlistsArray.put(obj)
    }
    root.put("playlists", playlistsArray)
    root.put("starred", encodeTrackRefs(backup.starred))
    root.put("hidden", encodeTrackRefs(backup.hidden))

    val settingsObj = JSONObject()
    settingsObj.put("skipIntervalSeconds", backup.settings.skipIntervalSeconds)
    settingsObj.put("sleepTimerFadeOut", backup.settings.sleepTimerFadeOut)
    settingsObj.put("defaultDownloadFormat", backup.settings.defaultDownloadFormat)
    settingsObj.put("videoQuality", backup.settings.videoQuality)
    root.put("settings", settingsObj)
    return root.toString(2)
}

private fun encodeTrackRefs(refs: List<BackupTrackRef>): JSONArray {
    val array = JSONArray()
    for (ref in refs) {
        array.put(
            JSONObject()
                .put("trackKey", ref.trackKey)
                .put("isVideo", ref.isVideo)
                .put("title", ref.title)
                .put("artist", ref.artist)
                .put("album", ref.album)
                .put("durationMs", ref.durationMs.coerceAtLeast(0L)),
        )
    }
    return array
}

/** Decodes a backup JSON document, returning `null` if invalid or unreadable. */
fun decodeMuselyBackupJson(raw: String): MuselyBackup? {
    if (raw.isBlank()) return null
    return try {
        val root = JSONObject(raw)
        val hasExpectedShape = root.has("playlists") || root.has("starred") || root.has("hidden") || root.has("settings")
        if (!hasExpectedShape) return null

        val playlists = ArrayList<BackupPlaylist>()
        val playlistsArray = root.optJSONArray("playlists")
        if (playlistsArray != null) {
            for (i in 0 until playlistsArray.length()) {
                val obj = playlistsArray.optJSONObject(i) ?: continue
                val name = obj.optString("name", "").trim()
                if (name.isEmpty()) continue
                val id = obj.optString("id", "").trim().ifEmpty { "restored-$i" }
                if (id == PlaylistStore.STARRED_PLAYLIST_ID) continue
                playlists += BackupPlaylist(
                    id = id,
                    name = name,
                    createdAtMs = obj.optLong("createdAtMs", 0L).coerceAtLeast(0L),
                    tracks = decodeTrackRefs(obj.optJSONArray("tracks")),
                )
            }
        }

        val settingsObj = root.optJSONObject("settings")
        val settings = if (settingsObj != null) {
            BackupSettings(
                skipIntervalSeconds = settingsObj.optInt("skipIntervalSeconds", 10),
                sleepTimerFadeOut = settingsObj.optBoolean("sleepTimerFadeOut", true),
                defaultDownloadFormat = settingsObj.optString("defaultDownloadFormat", DownloadFormat.Audio.name),
                videoQuality = settingsObj.optString("videoQuality", VideoQuality.P720.name),
            )
        } else {
            BackupSettings()
        }

        MuselyBackup(
            version = root.optInt("version", BACKUP_VERSION),
            exportedAtMs = root.optLong("exportedAtMs", 0L).coerceAtLeast(0L),
            playlists = playlists,
            starred = decodeTrackRefs(root.optJSONArray("starred")),
            hidden = decodeTrackRefs(root.optJSONArray("hidden")),
            settings = settings,
        )
    } catch (_: Exception) {
        null
    }
}

private fun decodeTrackRefs(array: JSONArray?): List<BackupTrackRef> {
    if (array == null) return emptyList()
    val result = ArrayList<BackupTrackRef>(array.length())
    for (i in 0 until array.length()) {
        val obj = array.optJSONObject(i) ?: continue
        val key = obj.optString("trackKey", "").trim()
        val isVideo = obj.optBoolean("isVideo", key.startsWith("v:"))
        val title = obj.optString("title", "").trim()
        if (key.isEmpty() && title.isEmpty()) continue
        result += BackupTrackRef(
            trackKey = key,
            isVideo = isVideo,
            title = title,
            artist = obj.optString("artist", "").trim(),
            album = obj.optString("album", "").trim(),
            durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
        )
    }
    return result
}

/**
 * Matches a backed-up track against the current device library:
 * 1. Exact `trackKey` when type and (if recorded) title match.
 * 2. Normalized `(isVideo, title, artist)` choosing the closest duration within ±3s.
 * 3. Unique normalized `(isVideo, title)` within ±3s (or when duration wasn't recorded).
 */
fun matchBackupTrack(ref: BackupTrackRef, allTracks: List<Song>): Song? {
    val wantedTitle = normalizeText(ref.title)
    val wantedArtist = normalizeText(ref.artist)

    val decodedId = decodeTrackKey(ref.trackKey)
    if (decodedId != null) {
        val exact = allTracks.firstOrNull { it.id == decodedId && it.isVideo == ref.isVideo }
        if (exact != null && (wantedTitle.isEmpty() || normalizeText(exact.title) == wantedTitle)) {
            return exact
        }
    }

    if (wantedTitle.isEmpty()) return null

    if (wantedArtist.isNotEmpty()) {
        val titleArtistMatches = allTracks.filter {
            it.isVideo == ref.isVideo &&
                normalizeText(it.title) == wantedTitle &&
                normalizeText(it.artist) == wantedArtist
        }
        pickByDuration(titleArtistMatches, ref.durationMs)?.let { return it }
    }

    val titleOnlyMatches = allTracks.filter {
        it.isVideo == ref.isVideo && normalizeText(it.title) == wantedTitle
    }
    if (titleOnlyMatches.size == 1) {
        val candidate = titleOnlyMatches[0]
        if (ref.durationMs <= 0L || candidate.durationMs <= 0L ||
            abs(candidate.durationMs - ref.durationMs) <= DURATION_MATCH_TOLERANCE_MS
        ) {
            return candidate
        }
    }
    return null
}

private fun pickByDuration(candidates: List<Song>, targetDurationMs: Long): Song? {
    if (candidates.isEmpty()) return null
    if (candidates.size == 1) return candidates[0]
    if (targetDurationMs <= 0L) return candidates[0]
    return candidates
        .filter { it.durationMs <= 0L || abs(it.durationMs - targetDurationMs) <= DURATION_MATCH_TOLERANCE_MS }
        .minByOrNull { if (it.durationMs <= 0L) Long.MAX_VALUE else abs(it.durationMs - targetDurationMs) }
}

/** Merges [backup] into [current] without losing existing playlists, stars, or hidden items. */
fun mergeBackupIntoState(
    current: LibraryUserState,
    backup: MuselyBackup,
    allTracks: List<Song>,
): BackupMergeResult {
    var matchedTracks = 0
    var skippedTracks = 0

    fun resolveIds(refs: List<BackupTrackRef>): List<Long> {
        val ids = ArrayList<Long>(refs.size)
        for (ref in refs) {
            val match = matchBackupTrack(ref, allTracks)
            if (match != null) {
                matchedTracks++
                if (match.id !in ids) ids += match.id
            } else {
                skippedTracks++
            }
        }
        return ids
    }

    val updatedPlaylists = current.playlists
        .filterNot { it.isSystem || it.id == PlaylistStore.STARRED_PLAYLIST_ID }
        .toMutableList()
    var playlistsMerged = 0

    for (backupPlaylist in backup.playlists) {
        val resolvedIds = resolveIds(backupPlaylist.tracks)
        val existingIndex = updatedPlaylists.indexOfFirst {
            it.id == backupPlaylist.id ||
                normalizeText(it.name) == normalizeText(backupPlaylist.name)
        }
        if (existingIndex >= 0) {
            val existing = updatedPlaylists[existingIndex]
            val mergedIds = (existing.songIds + resolvedIds).distinct()
            if (mergedIds.size != existing.songIds.size) {
                updatedPlaylists[existingIndex] = existing.copy(songIds = mergedIds)
                playlistsMerged++
            }
        } else {
            updatedPlaylists += Playlist(
                id = backupPlaylist.id,
                name = backupPlaylist.name,
                songIds = resolvedIds,
                isSystem = false,
                createdAtMs = backupPlaylist.createdAtMs,
            )
            playlistsMerged++
        }
    }

    val resolvedStarred = resolveIds(backup.starred)
    val mergedStarred = (current.starredSongIds + resolvedStarred).distinct()
    val starredAdded = mergedStarred.size - current.starredSongIds.distinct().size

    val resolvedHidden = resolveIds(backup.hidden)
    val mergedHidden = current.hiddenSongIds + resolvedHidden
    val hiddenAdded = mergedHidden.size - current.hiddenSongIds.size

    return BackupMergeResult(
        nextState = LibraryUserState(
            playlists = updatedPlaylists,
            starredSongIds = mergedStarred,
            hiddenSongIds = mergedHidden,
        ),
        playlistsMerged = playlistsMerged,
        starredAdded = starredAdded,
        hiddenAdded = hiddenAdded,
        matchedTracks = matchedTracks,
        skippedTracks = skippedTracks,
    )
}

internal object BackupIo {
    suspend fun exportToUri(context: Context, uri: Uri, backup: MuselyBackup): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val json = encodeMuselyBackupJson(backup)
                val out = context.contentResolver.openOutputStream(uri, "wt")
                    ?: throw IOException("Couldn't open the selected file for writing.")
                out.bufferedWriter(Charsets.UTF_8).use { it.write(json) }
            }
        }

    suspend fun importFromUri(context: Context, uri: Uri): Result<MuselyBackup> =
        withContext(Dispatchers.IO) {
            runCatching {
                val input = context.contentResolver.openInputStream(uri)
                    ?: throw IOException("Couldn't open the selected backup file.")
                val bytes = input.use { stream ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = stream.read(buf)
                        if (read < 0) break
                        if (out.size() + read > MAX_BACKUP_BYTES) {
                            throw IOException("Backup file is too large.")
                        }
                        out.write(buf, 0, read)
                    }
                    out.toByteArray()
                }
                decodeMuselyBackupJson(String(bytes, Charsets.UTF_8))
                    ?: throw IOException("This doesn't look like a valid Musely backup file.")
            }
        }
}
