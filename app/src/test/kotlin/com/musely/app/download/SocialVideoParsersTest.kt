package com.musely.app.download

import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SocialVideoParsersTest {

    @Test
    fun `x syndication token matches JavaScript reference outputs`() {
        assertEquals("3y54libozsy", XVideoParser.syndicationToken("1628832338187636740"))
        assertEquals("4d2v7cbm2xj", XVideoParser.syndicationToken("1800000000000000000"))
        assertEquals("6dq1a2xwd93", XVideoParser.syndicationToken("20"))
    }

    @Test
    fun `x parser selects highest bitrate mp4 with fallback and strips trailing t_co link`() {
        val json = """
            {
              "text": "Rocket launch view &amp; sound https://t.co/abc123",
              "user": { "name": "NASA", "screen_name": "NASA" },
              "mediaDetails": [
                {
                  "type": "video",
                  "media_url_https": "https://pbs.twimg.com/ext_tw_video_thumb/1/pu/img/thumb.jpg",
                  "video_info": {
                    "duration_millis": 15400,
                    "variants": [
                      { "content_type": "application/x-mpegURL", "url": "https://video.twimg.com/ext_tw_video/1/pl.m3u8" },
                      { "content_type": "video/mp4", "bitrate": 832000, "url": "https://video.twimg.com/ext_tw_video/1/low.mp4" },
                      { "content_type": "video/mp4", "bitrate": 2176000, "url": "https://video.twimg.com/ext_tw_video/1/high.mp4" },
                      { "content_type": "video/mp4", "bitrate": 9999999, "url": "https://evil.example.com/fake.mp4" }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val parsed = XVideoParser.parseSyndicationJson(json, tweetId = "1628832338187636740")
        assertNotNull(parsed)
        assertEquals("Rocket launch view & sound", parsed!!.title)
        assertEquals("NASA", parsed.author)
        assertEquals(15_400L, parsed.durationMs)
        assertEquals("https://video.twimg.com/ext_tw_video/1/high.mp4", parsed.videoUrl)
        assertEquals("https://video.twimg.com/ext_tw_video/1/low.mp4", parsed.fallbackVideoUrl)
        assertEquals("https://pbs.twimg.com/ext_tw_video_thumb/1/pu/img/thumb.jpg", parsed.thumbnailUrl)
    }

    @Test
    fun `x parser handles top-level video fallback payload`() {
        val json = """
            {
              "text": "Short clip",
              "user": { "screen_name": "creator" },
              "video": {
                "durationMs": 5200,
                "poster": "https://pbs.twimg.com/media/poster.jpg",
                "variants": [
                  { "type": "video/mp4", "src": "https://video.twimg.com/amplify_video/2/clip.mp4" }
                ]
              }
            }
        """.trimIndent()

        val parsed = XVideoParser.parseSyndicationJson(json, tweetId = "42")
        assertNotNull(parsed)
        assertEquals("@creator", parsed!!.author)
        assertEquals(5_200L, parsed.durationMs)
        assertEquals("https://video.twimg.com/amplify_video/2/clip.mp4", parsed.videoUrl)
        assertNull(parsed.fallbackVideoUrl)
    }

    @Test
    fun `tiktok parser extracts highest bitrate video from universal rehydration JSON`() {
        val html = """
            <html><head></head><body>
              <script id="__UNIVERSAL_DATA_FOR_REHYDRATION__" type="application/json">
                {
                  "__DEFAULT_SCOPE__": {
                    "webapp.video-detail": {
                      "itemInfo": {
                        "itemStruct": {
                          "desc": "Morning latte pour",
                          "author": { "nickname": "Cafe Club", "uniqueId": "cafeclub" },
                          "video": {
                            "duration": 12,
                            "cover": "https://p16-sign.tiktokcdn.com/cover.jpeg",
                            "playAddr": "https://v16-webapp.tiktokcdn.com/play.mp4",
                            "downloadAddr": "https://v16-webapp.tiktokcdn.com/download.mp4",
                            "bitrateInfo": [
                              {
                                "Bitrate": 1500000,
                                "PlayAddr": { "UrlList": ["https://v16-webapp.tiktokcdn-us.com/hd.mp4"] }
                              },
                              {
                                "Bitrate": 9999999,
                                "PlayAddr": { "UrlList": ["https://evil.example.com/bad.mp4"] }
                              }
                            ]
                          }
                        }
                      }
                    }
                  }
                }
              </script>
            </body></html>
        """.trimIndent()

        val result = TikTokVideoParser.parse(html, fallbackId = "7460937381265411370")
        assertTrue(result is TikTokParseResult.Found)
        val media = (result as TikTokParseResult.Found).media
        assertEquals("Morning latte pour", media.title)
        assertEquals("Cafe Club", media.author)
        assertEquals(12_000L, media.durationMs)
        assertEquals("https://v16-webapp.tiktokcdn-us.com/hd.mp4", media.videoUrl)
        assertEquals("https://v16-webapp.tiktokcdn.com/play.mp4", media.fallbackVideoUrl)
    }

    @Test
    fun `tiktok parser detects photo posts and verification pages`() {
        val photoHtml = """
            <script id="__UNIVERSAL_DATA_FOR_REHYDRATION__" type="application/json">
              {"__DEFAULT_SCOPE__":{"webapp.video-detail":{"itemInfo":{"itemStruct":{"desc":"Pics","imagePost":{"images":[]}}}}}}
            </script>
        """.trimIndent()
        assertEquals(TikTokParseResult.PhotoPost, TikTokVideoParser.parse(photoHtml, "1"))

        val verifyHtml = """<html><body><div id="captcha_verify_container">Verify</div></body></html>"""
        assertEquals(TikTokParseResult.BotCheck, TikTokVideoParser.parse(verifyHtml, "2"))
    }

    @Test
    fun `instagram parser decodes escaped embed hydration video_url and login wall`() {
        val embedHtml = """
            <html><body>
              <script>
                new ServerJS().handle({"contextJSON":"{\"gql_data\":{\"shortcode_media\":{\"is_video\":true,\"video_url\":\"https:\/\/scontent.cdninstagram.com\/v\/t50\/clip.mp4?oh=1\u0026oe=2\",\"display_url\":\"https:\/\/scontent.cdninstagram.com\/v\/t51\/thumb.jpg\",\"owner\":{\"username\":\"studio_ig\"}}}}"})
              </script>
              <div class="Caption">Cool reel &amp; edit</div>
            </body></html>
        """.trimIndent()

        val result = InstagramVideoParser.parseEmbed(embedHtml, "C1aB2cD3eF4")
        assertTrue(result is InstagramParseResult.Found)
        val media = (result as InstagramParseResult.Found).media
        assertEquals("Cool reel & edit", media.title)
        assertEquals("@studio_ig", media.author)
        assertEquals("https://scontent.cdninstagram.com/v/t50/clip.mp4?oh=1&oe=2", media.videoUrl)
        assertEquals("https://scontent.cdninstagram.com/v/t51/thumb.jpg", media.thumbnailUrl)

        val photoOnly = """<script>{"shortcode_media":{"is_video":false}}</script>"""
        assertEquals(InstagramParseResult.NotVideo, InstagramVideoParser.parseEmbed(photoOnly, "abc12"))

        val loginWall = """<html><title>Login • Instagram</title></html>"""
        assertEquals(InstagramParseResult.LoginRequired, InstagramVideoParser.parseEmbed(loginWall, "abc12"))
    }

    @Test
    fun `host policies reject lookalike and http domains`() {
        assertTrue(HostPolicy.XMedia.allows(URL("https://video.twimg.com/a.mp4")))
        assertFalse(HostPolicy.XMedia.allows(URL("http://video.twimg.com/a.mp4")))
        assertFalse(HostPolicy.XMedia.allows(URL("https://not-twimg.com/a.mp4")))

        assertTrue(HostPolicy.TikTokMedia.allows(URL("https://v16.tiktokcdn-us.com/a.mp4")))
        assertFalse(HostPolicy.TikTokMedia.allows(URL("https://tiktokcdn.com.evil.com/a.mp4")))

        assertTrue(HostPolicy.InstagramMedia.allows(URL("https://scontent.cdninstagram.com/v.mp4")))
        assertTrue(HostPolicy.InstagramMedia.allows(URL("https://video-lax3-1.xx.fbcdn.net/v.mp4")))
        assertFalse(HostPolicy.InstagramMedia.allows(URL("https://instagram.com.evil.org/v.mp4")))
    }
}
