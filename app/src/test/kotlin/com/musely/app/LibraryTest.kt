package com.musely.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryTest {

    private fun song(
        id: Long,
        title: String = "Track $id",
        artist: String = "Artist",
        album: String = "Album",
        albumId: Long = 10L,
        durationMs: Long = 180_000L,
        track: Int = 1,
        isVideo: Boolean = false,
    ) = Song(
        id = id,
        title = title,
        artist = artist,
        album = album,
        albumId = albumId,
        durationMs = durationMs,
        track = track,
        isVideo = isVideo,
    )

    @Test
    fun toAlbums_emptyListReturnsEmpty() {
        assertTrue(emptyList<Song>().toAlbums().isEmpty())
    }

    @Test
    fun toAlbums_collectsAllSongIdsPerAlbumAndSortsCaseInsensitively() {
        val songs = listOf(
            song(id = 101L, album = "zeta", artist = "Band Z", albumId = 1L),
            song(id = 102L, album = "Alpha", artist = "Band A", albumId = 2L),
            song(id = 103L, album = "zeta", artist = "Band Z", albumId = 1L),
            song(id = 104L, album = "zeta", artist = "Band Z", albumId = 1L),
        )

        val albums = songs.toAlbums()

        assertEquals(2, albums.size)
        assertEquals(2L, albums[0].id)
        assertEquals("Alpha", albums[0].title)
        assertEquals(listOf(102L), albums[0].songIds)

        assertEquals(1L, albums[1].id)
        assertEquals("zeta", albums[1].title)
        assertEquals(3, albums[1].songCount)
        assertEquals(listOf(101L, 103L, 104L), albums[1].songIds)
    }

    @Test
    fun toArtists_emptyListAndCountingAndSorting() {
        assertTrue(emptyList<Song>().toArtists().isEmpty())

        val songs = listOf(
            song(id = 1L, artist = "zoe"),
            song(id = 2L, artist = "Alice"),
            song(id = 3L, artist = "zoe"),
        )
        val artists = songs.toArtists()

        assertEquals(listOf(Artist("Alice", 1), Artist("zoe", 2)), artists)
    }

    @Test
    fun search_matchesMultiWordAcrossFieldsAndHandlesBlankQuery() {
        val songs = listOf(
            song(id = 1L, title = "Midnight Echo", artist = "Luna", album = "Nightfall"),
            song(id = 2L, title = "Daybreak", artist = "Sol", album = "Morning"),
        )

        assertEquals(songs, songs.search(""))
        assertEquals(songs, songs.search("   "))
        assertEquals(songs, songs.search("\t \n "))
        assertEquals(listOf(songs[0]), songs.search("luna nightfall"))
        assertEquals(listOf(songs[0]), songs.search("  luna\t\nnightfall  "))
        assertEquals(listOf(songs[0]), songs.search("ECHO"))
        assertTrue(songs.search("luna morning").isEmpty())
    }

    @Test
    fun search_isLocaleIndependentForCaseFolding() {
        val songs = listOf(
            song(id = 1L, title = "Midnight", artist = "Iris", album = "Night"),
        )
        val original = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"))
            assertEquals(listOf(songs[0]), songs.search("IRIS"))
            assertEquals(listOf(songs[0]), songs.search("midnight"))
        } finally {
            java.util.Locale.setDefault(original)
        }
    }

    @Test
    fun videoTrackId_andMediaStoreId_areBijectiveAndSeparateFromAudioIds() {
        val sampleIds = listOf(0L, 1L, 42L, 999_999L, Long.MAX_VALUE)
        for (mediaId in sampleIds) {
            val encoded = videoTrackId(mediaId)
            assertTrue("Expected negative track ID for $mediaId", encoded < 0L)
            assertTrue(isVideoTrackId(encoded))
            assertFalse(isVideoTrackId(mediaId))
            assertEquals(mediaId, mediaStoreIdFromTrackId(encoded))
            assertEquals(mediaId, mediaStoreIdFromTrackId(mediaId))
        }
        assertThrows(IllegalArgumentException::class.java) {
            videoTrackId(-1L)
        }
    }

    @Test
    fun resolveVideoMetadata_handlesBlankAndUnknownValues() {
        assertEquals("Concert Clip", resolveVideoTitle(null, "Concert Clip.mp4"))
        assertEquals("Live Session", resolveVideoTitle("  Live Session  ", "clip.mp4"))
        assertEquals("Unknown video", resolveVideoTitle("", "   "))
        assertEquals(".hidden", resolveVideoTitle(null, ".hidden"))

        assertEquals("Camera", resolveVideoArtist("<unknown>", "Camera"))
        assertEquals("Artist X", resolveVideoArtist("  Artist X ", "Downloads"))
        assertEquals("Video audio", resolveVideoArtist(null, " "))

        assertEquals("Movies", resolveVideoAlbum(null, "Movies"))
        assertEquals("Custom Album", resolveVideoAlbum("Custom Album", "Movies"))
        assertEquals("Video Audio", resolveVideoAlbum("<unknown>", ""))
    }

    @Test
    fun toAlbums_andToArtists_excludeVideos_whileSearchIncludesVideos() {
        val tracks = listOf(
            song(id = 1L, title = "Audio Track", artist = "Band A", album = "Record 1", albumId = 10L),
            song(
                id = videoTrackId(5L),
                title = "Live Encore",
                artist = "Camera",
                album = "Movies",
                albumId = 20L,
                isVideo = true,
            ),
        )

        val albums = tracks.toAlbums()
        assertEquals(1, albums.size)
        assertEquals(10L, albums.single().id)

        val artists = tracks.toArtists()
        assertEquals(listOf(Artist("Band A", 1)), artists)

        assertEquals(listOf(tracks[1]), tracks.search("encore movies"))
    }

    @Test
    fun sortStarredFirst_pinsStarredTracksInFirstComeFirstServedOrder() {
        val alpha = song(id = 1L, title = "Alpha")
        val beta = song(id = 2L, title = "Beta")
        val gamma = song(id = 3L, title = "Gamma")
        val video = song(id = videoTrackId(9L), title = "Live Clip", isVideo = true)
        val all = listOf(alpha, beta, gamma, video)

        assertEquals(all, all.sortStarredFirst(emptyList()))
        assertEquals(
            listOf(gamma, video, alpha, beta),
            all.sortStarredFirst(listOf(gamma.id, 999L, video.id, gamma.id)),
        )
    }
}
