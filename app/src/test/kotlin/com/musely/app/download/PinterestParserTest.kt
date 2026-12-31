package com.musely.app.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PinterestParserTest {

    @Test
    fun `parses video pin from JSON-LD and keeps cover image fallback`() {
        val html = """
            <html>
              <head>
                <script type="application/ld+json">
                  {
                    "@type": "VideoObject",
                    "name": "Morning Coffee Aesthetic | Pinterest",
                    "author": {"name": "Studio Brew"},
                    "contentUrl": "https://v1.pinimg.com/videos/mc/720p/aa/bb/cc.mp4",
                    "thumbnailUrl": "https://i.pinimg.com/736x/11/22/33/cover.jpg"
                  }
                </script>
              </head>
            </html>
        """.trimIndent()

        val parsed = PinterestParser.parse(html, pinId = "123456")
        assertNotNull(parsed)
        assertEquals("Morning Coffee Aesthetic", parsed!!.title)
        assertEquals("Studio Brew", parsed.author)
        assertEquals("https://v1.pinimg.com/videos/mc/720p/aa/bb/cc.mp4", parsed.videoUrl)
        assertEquals("https://i.pinimg.com/originals/11/22/33/cover.jpg", parsed.imageUrl)
        assertEquals("https://i.pinimg.com/736x/11/22/33/cover.jpg", parsed.imageFallbackUrl)
    }

    @Test
    fun `parses image pin from og tags and upgrades size to originals`() {
        val html = """
            <html>
              <head>
                <meta property="og:title" content="Minimalist Desk Setup &amp; Lighting - Pinterest" />
                <meta property="og:image" content="https://i.pinimg.com/564x/ab/cd/ef/desk.png" />
              </head>
            </html>
        """.trimIndent()

        val parsed = PinterestParser.parse(html, pinId = "999999")
        assertNotNull(parsed)
        assertEquals("Minimalist Desk Setup & Lighting", parsed!!.title)
        assertEquals("Pinterest", parsed.author)
        assertNull(parsed.videoUrl)
        assertEquals("https://i.pinimg.com/originals/ab/cd/ef/desk.png", parsed.imageUrl)
        assertEquals("https://i.pinimg.com/564x/ab/cd/ef/desk.png", parsed.imageFallbackUrl)
    }

    @Test
    fun `rejects non-pinimg media URLs`() {
        val html = """
            <html>
              <head>
                <meta property="og:video" content="https://evil.example.com/payload.mp4" />
                <meta property="og:image" content="https://evil.example.com/pic.jpg" />
              </head>
            </html>
        """.trimIndent()

        assertNull(PinterestParser.parse(html, pinId = "42"))
    }

    @Test
    fun `round trips DirectMedia image download in DownloadHistoryCodec`() {
        val item = DownloadItem(
            request = DownloadRequest(
                id = "11111111-2222-3333-4444-555555555555",
                title = "Desk Setup",
                artist = "Pinterest",
                album = null,
                thumbnailUrl = "https://i.pinimg.com/736x/ab/cd/ef/desk.jpg",
                durationMs = 0L,
                source = DownloadSource.DirectMedia(
                    url = "https://i.pinimg.com/originals/ab/cd/ef/desk.jpg",
                    isImage = true,
                    fallbackUrl = "https://i.pinimg.com/736x/ab/cd/ef/desk.jpg",
                ),
                origin = MediaSource.Pinterest,
                format = DownloadFormat.Image,
                quality = VideoQuality.P720,
            ),
            state = DownloadState.Completed(trackId = 7L, sizeBytes = 204_800L, finishedAtMs = 1_700_000_000L, isImage = true),
            createdAtMs = 1_699_999_000L,
        )

        val decoded = DownloadHistoryCodec.decode(DownloadHistoryCodec.encode(listOf(item)))
        assertEquals(listOf(item), decoded)
    }
}
