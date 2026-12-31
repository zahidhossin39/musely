package com.musely.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupManagerTest {

    private fun song(
        id: Long,
        title: String,
        artist: String = "Artist",
        album: String = "Album",
        durationMs: Long = 180_000L,
        isVideo: Boolean = false,
    ) = Song(
        id = id,
        title = title,
        artist = artist,
        album = album,
        albumId = 1L,
        durationMs = durationMs,
        track = 1,
        isVideo = isVideo,
    )

    @Test
    fun `encode and decode MuselyBackup round trips playlists, starred FIFO order, hidden, and settings`() {
        val s1 = song(10L, "Neon Rain", "Luna", "Night", 240_000L)
        val v2 = song(videoTrackId(5L), "Live Clip", "Camera", "Movies", 120_000L, isVideo = true)
        val s3 = song(30L, "Afterglow", "Sol", "Quiet", 190_000L)

        val state = LibraryUserState(
            playlists = listOf(
                Playlist("pl-1", "Late Night", listOf(s1.id, v2.id), isSystem = false, createdAtMs = 5000L),
            ),
            starredSongIds = listOf(s3.id, s1.id, v2.id),
            hiddenSongIds = setOf(s3.id),
        )
        val settings = BackupSettings(
            skipIntervalSeconds = 15,
            sleepTimerFadeOut = false,
            defaultDownloadFormat = "Video",
            videoQuality = "P1080",
        )
        val backup = createMuselyBackup(state, listOf(s1, v2, s3), settings, nowMs = 1_700_000_000_000L)
        val json = encodeMuselyBackupJson(backup)
        val decoded = decodeMuselyBackupJson(json)

        assertNotNull(decoded)
        assertEquals(backup, decoded)
    }

    @Test
    fun `decodeMuselyBackupJson rejects invalid or unrelated JSON`() {
        assertNull(decodeMuselyBackupJson(""))
        assertNull(decodeMuselyBackupJson("{broken"))
        assertNull(decodeMuselyBackupJson("""{"hello":"world"}"""))
    }

    @Test
    fun `matchBackupTrack handles exact key, factory-reset ID shift, wrong reused ID, and audio vs video`() {
        val newS1 = song(900L, "Midnight Echo", "Luna", "Nightfall", 200_000L)
        val otherTrackWithOldId = song(10L, "Completely Different Song", "Someone Else", "Other", 200_000L)
        val videoWithSameTitle = song(videoTrackId(4L), "Midnight Echo", "Luna", "Movies", 200_000L, isVideo = true)
        val shortDup = song(901L, "Remix", "DJ", "Club", 120_000L)
        val longDup = song(902L, "Remix", "DJ", "Club", 300_000L)
        val library = listOf(newS1, otherTrackWithOldId, videoWithSameTitle, shortDup, longDup)

        // Old ID 10 now belongs to a different song -> matches newS1 by metadata instead!
        val shiftedRef = BackupTrackRef("a:10", isVideo = false, "  midnight  echo ", "luna", "Old Album", 201_000L)
        assertEquals(newS1, matchBackupTrack(shiftedRef, library))

        // Video ref must never match audio track
        val videoRef = BackupTrackRef("v:99", isVideo = true, "Midnight Echo", "Luna", "Movies", 200_000L)
        assertEquals(videoWithSameTitle, matchBackupTrack(videoRef, library))

        // Ambiguous title+artist picks closest duration within tolerance
        val dupRef = BackupTrackRef("a:55", isVideo = false, "Remix", "DJ", "Club", 299_000L)
        assertEquals(longDup, matchBackupTrack(dupRef, library))

        // Missing song returns null
        val missingRef = BackupTrackRef("a:777", isVideo = false, "Ghost Song", "Nobody", "None", 180_000L)
        assertNull(matchBackupTrack(missingRef, library))
    }

    @Test
    fun `mergeBackupIntoState preserves existing data, keeps starred FIFO order, and counts skipped`() {
        val s1 = song(1L, "First")
        val s2 = song(2L, "Second")
        val s3 = song(3L, "Third")
        val library = listOf(s1, s2, s3)

        val current = LibraryUserState(
            playlists = listOf(Playlist("existing-id", "Road Trip", listOf(s1.id), createdAtMs = 1L)),
            starredSongIds = listOf(s1.id),
            hiddenSongIds = setOf(s2.id),
        )
        val backup = MuselyBackup(
            playlists = listOf(
                BackupPlaylist(
                    id = "other-id",
                    name = "road trip", // same name case-insensitively -> merges!
                    createdAtMs = 2L,
                    tracks = listOf(
                        BackupTrackRef("a:1", false, "First", "Artist", "Album", 180_000L),
                        BackupTrackRef("a:2", false, "Second", "Artist", "Album", 180_000L),
                        BackupTrackRef("a:99", false, "Deleted Song", "Artist", "Album", 180_000L),
                    ),
                ),
                BackupPlaylist(
                    id = "new-pl",
                    name = "Focus",
                    createdAtMs = 3L,
                    tracks = listOf(BackupTrackRef("a:3", false, "Third", "Artist", "Album", 180_000L)),
                ),
            ),
            starred = listOf(
                BackupTrackRef("a:2", false, "Second", "Artist", "Album", 180_000L),
                BackupTrackRef("a:1", false, "First", "Artist", "Album", 180_000L), // already starred
                BackupTrackRef("a:3", false, "Third", "Artist", "Album", 180_000L),
            ),
            hidden = listOf(BackupTrackRef("a:3", false, "Third", "Artist", "Album", 180_000L)),
        )

        val result = mergeBackupIntoState(current, backup, library)
        assertEquals(2, result.nextState.playlists.size)
        assertEquals(listOf(s1.id, s2.id), result.nextState.playlists[0].songIds)
        assertEquals(listOf(s3.id), result.nextState.playlists[1].songIds)
        assertEquals(listOf(s1.id, s2.id, s3.id), result.nextState.starredSongIds)
        assertEquals(setOf(s2.id, s3.id), result.nextState.hiddenSongIds)
        assertEquals(2, result.playlistsMerged)
        assertEquals(2, result.starredAdded)
        assertEquals(1, result.hiddenAdded)
        assertEquals(1, result.skippedTracks)
        assertTrue(BackupRestoreSummary(2, 2, 1, 6, 1).toMessage().contains("1 not found on device"))
    }
}
