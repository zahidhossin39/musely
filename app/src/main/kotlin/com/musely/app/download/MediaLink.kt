package com.musely.app.download

import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder

/** Where a link points. Drives labels, badges and how a link is resolved. */
enum class MediaSource(val label: String) {
    YouTube("YouTube"),
    YouTubeMusic("YouTube Music"),
    Spotify("Spotify"),
    Pinterest("Pinterest"),
    X("X"),
    TikTok("TikTok"),
    Instagram("Instagram"),
}

/** A link Musely knows how to download from, normalised to the parts that matter. */
sealed interface MediaLink {
    val source: MediaSource

    /** Canonical URL used for extraction and display. */
    val url: String

    data class YouTubeVideo(val videoId: String, val music: Boolean) : MediaLink {
        override val source get() = if (music) MediaSource.YouTubeMusic else MediaSource.YouTube
        override val url get() = "https://www.youtube.com/watch?v=$videoId"
    }

    data class YouTubePlaylist(val playlistId: String, val music: Boolean) : MediaLink {
        override val source get() = if (music) MediaSource.YouTubeMusic else MediaSource.YouTube
        override val url get() = "https://www.youtube.com/playlist?list=$playlistId"
    }

    data class SpotifyTrack(val id: String) : MediaLink {
        override val source get() = MediaSource.Spotify
        override val url get() = "https://open.spotify.com/track/$id"
    }

    data class SpotifyAlbum(val id: String) : MediaLink {
        override val source get() = MediaSource.Spotify
        override val url get() = "https://open.spotify.com/album/$id"
    }

    data class SpotifyPlaylist(val id: String) : MediaLink {
        override val source get() = MediaSource.Spotify
        override val url get() = "https://open.spotify.com/playlist/$id"
    }

    /** `spotify.link` / `spoti.fi` share links; they must be followed to learn what they point at. */
    data class SpotifyShortLink(override val url: String) : MediaLink {
        override val source get() = MediaSource.Spotify
    }

    data class PinterestPin(val pinId: String, override val url: String) : MediaLink {
        override val source get() = MediaSource.Pinterest
    }

    /** `pin.it` share links; followed to discover the canonical Pinterest pin URL. */
    data class PinterestShortLink(override val url: String) : MediaLink {
        override val source get() = MediaSource.Pinterest
    }

    data class XPost(val tweetId: String, override val url: String) : MediaLink {
        override val source get() = MediaSource.X
    }

    /** `t.co` short links; followed to discover the canonical X post URL. */
    data class XShortLink(override val url: String) : MediaLink {
        override val source get() = MediaSource.X
    }

    data class TikTokVideo(val videoId: String, override val url: String) : MediaLink {
        override val source get() = MediaSource.TikTok
    }

    /** `vm.tiktok.com` / `vt.tiktok.com` / `tiktok.com/t/...` share links. */
    data class TikTokShortLink(override val url: String) : MediaLink {
        override val source get() = MediaSource.TikTok
    }

    data class InstagramReel(val shortcode: String, val isReel: Boolean, override val url: String) : MediaLink {
        override val source get() = MediaSource.Instagram
    }
}

/** Outcome of reading pasted or shared text. */
sealed interface ParsedLink {
    data class Supported(val link: MediaLink) : ParsedLink
    data class Unsupported(val reason: String) : ParsedLink
    data object NoLink : ParsedLink
}

/** Turns pasted text or a share-sheet payload into a [ParsedLink]. Pure, so it is unit tested. */
object MediaLinkParser {

    private val urlPattern = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val spotifyUriPattern = Regex("""spotify:(track|album|playlist):([A-Za-z0-9]{22})""")
    private val videoIdPattern = Regex("""^[A-Za-z0-9_-]{11}$""")
    private val playlistIdPattern = Regex("""^[A-Za-z0-9_-]{10,64}$""")
    private val spotifyIdPattern = Regex("""^[A-Za-z0-9]{22}$""")
    private val trailingJunk = charArrayOf('.', ',', ';', ':', '!', '?', ')', ']', '}', '»', '"', '\'')

    private val youtubeHosts = setOf("youtube.com", "www.youtube.com", "m.youtube.com")
    private val youtubeMusicHosts = setOf("music.youtube.com")
    private val spotifyHosts = setOf("open.spotify.com", "play.spotify.com")
    private val spotifyShortHosts = setOf("spotify.link", "spoti.fi")
    private val pinterestShortHosts = setOf("pin.it")
    private val pinterestHostPattern = Regex("""^(?:[a-z0-9-]+\.)?pinterest\.[a-z.]{2,6}$""")
    private val pinterestPinIdPattern = Regex("""([0-9A-Za-z_-]{5,})$""")
    private val xHosts = setOf("x.com", "www.x.com", "mobile.x.com", "twitter.com", "www.twitter.com", "mobile.twitter.com")
    private val xShortHosts = setOf("t.co")
    private val numericIdPattern = Regex("""^[0-9]{5,25}$""")
    private val tiktokHosts = setOf("tiktok.com", "www.tiktok.com", "m.tiktok.com")
    private val tiktokShortHosts = setOf("vm.tiktok.com", "vt.tiktok.com")
    private val instagramHosts = setOf("instagram.com", "www.instagram.com", "m.instagram.com")
    private val instagramShortcodePattern = Regex("""^[A-Za-z0-9_-]{5,32}$""")

    const val UNSUPPORTED_SITE = "Only YouTube, YouTube Music, Spotify, Pinterest, X, TikTok and Instagram links are supported."
    const val UNSUPPORTED_MIX = "YouTube Mixes are endless radios and can't be downloaded. Share a regular playlist instead."
    const val UNSUPPORTED_YTM_PAGE = "Open the album or playlist in YouTube Music and share it from there."
    const val UNSUPPORTED_SPOTIFY_PAGE = "Share a Spotify track, album or playlist."
    const val UNSUPPORTED_PINTEREST_PAGE = "Share a Pinterest pin link (for example pinterest.com/pin/… or pin.it/…)."
    const val UNSUPPORTED_X_PAGE = "Share an X (Twitter) post link that contains a video."
    const val UNSUPPORTED_TIKTOK_PAGE = "Share a TikTok video link (for example tiktok.com/@user/video/… or vm.tiktok.com/…)."
    const val UNSUPPORTED_TIKTOK_PHOTO = "TikTok photo slideshows aren't supported yet—only TikTok videos."
    const val UNSUPPORTED_INSTAGRAM_PAGE = "Share a public Instagram Reel or video post link (Stories and profiles aren't supported)."

    /** The first http(s) URL in [text], with trailing sentence punctuation removed. */
    fun extractUrl(text: String): String? =
        urlPattern.find(text)?.value?.trimEnd(*trailingJunk)?.takeIf { it.length > "https://".length }

    fun parse(text: String): ParsedLink {
        spotifyUriPattern.find(text)?.let { match ->
            return ParsedLink.Supported(spotifyLink(match.groupValues[1], match.groupValues[2]))
        }
        val raw = extractUrl(text) ?: return ParsedLink.NoLink
        val uri = try {
            URI(raw)
        } catch (_: URISyntaxException) {
            return ParsedLink.Unsupported(UNSUPPORTED_SITE)
        }
        val host = uri.host?.lowercase() ?: return ParsedLink.Unsupported(UNSUPPORTED_SITE)
        val segments = uri.rawPath.orEmpty().split('/').filter { it.isNotEmpty() }
        val query = parseQuery(uri.rawQuery)
        return when {
            host == "youtu.be" -> segments.firstOrNull()?.let(::videoOrNull)
                ?.let { ParsedLink.Supported(MediaLink.YouTubeVideo(it, music = false)) }
                ?: ParsedLink.Unsupported(UNSUPPORTED_SITE)
            host in youtubeHosts -> parseYouTube(segments, query, music = false)
            host in youtubeMusicHosts -> parseYouTube(segments, query, music = true)
            host in spotifyHosts -> parseSpotify(segments)
            host in spotifyShortHosts && segments.isNotEmpty() ->
                ParsedLink.Supported(MediaLink.SpotifyShortLink(raw))
            host in pinterestShortHosts && segments.isNotEmpty() ->
                ParsedLink.Supported(MediaLink.PinterestShortLink(raw))
            pinterestHostPattern.matches(host) -> parsePinterest(segments, host)
            host in xShortHosts && segments.isNotEmpty() ->
                ParsedLink.Supported(MediaLink.XShortLink(raw))
            host in xHosts -> parseX(segments)
            host in tiktokShortHosts && segments.isNotEmpty() ->
                ParsedLink.Supported(MediaLink.TikTokShortLink(raw))
            host in tiktokHosts -> parseTikTok(segments, raw)
            host in instagramHosts -> parseInstagram(segments)
            else -> ParsedLink.Unsupported(UNSUPPORTED_SITE)
        }
    }

    private fun parsePinterest(segments: List<String>, host: String): ParsedLink {
        val pinKeywordIndex = segments.indexOfFirst { it.equals("pin", ignoreCase = true) }
        val rawId = if (pinKeywordIndex >= 0) segments.getOrNull(pinKeywordIndex + 1) else null
        if (rawId.isNullOrBlank()) return ParsedLink.Unsupported(UNSUPPORTED_PINTEREST_PAGE)
        val afterSlug = rawId.substringAfterLast("--")
        val pinId = pinterestPinIdPattern.find(afterSlug)?.groupValues?.getOrNull(1)
            ?: return ParsedLink.Unsupported(UNSUPPORTED_PINTEREST_PAGE)
        val canonicalUrl = "https://$host/pin/$pinId/"
        return ParsedLink.Supported(MediaLink.PinterestPin(pinId = pinId, url = canonicalUrl))
    }

    private fun parseX(segments: List<String>): ParsedLink {
        val statusIndex = segments.indexOfFirst { it.equals("status", ignoreCase = true) || it.equals("statuses", ignoreCase = true) }
        val tweetId = if (statusIndex >= 0) segments.getOrNull(statusIndex + 1)?.takeIf { numericIdPattern.matches(it) } else null
        return if (tweetId != null) {
            ParsedLink.Supported(MediaLink.XPost(tweetId = tweetId, url = "https://x.com/i/status/$tweetId"))
        } else {
            ParsedLink.Unsupported(UNSUPPORTED_X_PAGE)
        }
    }

    private fun parseTikTok(segments: List<String>, rawUrl: String): ParsedLink {
        if (segments.size >= 2 && segments[0].equals("t", ignoreCase = true)) {
            return ParsedLink.Supported(MediaLink.TikTokShortLink(rawUrl))
        }
        val photoIndex = segments.indexOfFirst { it.equals("photo", ignoreCase = true) }
        if (photoIndex >= 0 && segments.getOrNull(photoIndex + 1)?.let { numericIdPattern.matches(it) } == true) {
            return ParsedLink.Unsupported(UNSUPPORTED_TIKTOK_PHOTO)
        }
        val videoIndex = segments.indexOfFirst { it.equals("video", ignoreCase = true) }
        if (videoIndex >= 0) {
            val videoId = segments.getOrNull(videoIndex + 1)?.takeIf { numericIdPattern.matches(it) }
                ?: return ParsedLink.Unsupported(UNSUPPORTED_TIKTOK_PAGE)
            val user = segments.getOrNull(videoIndex - 1)?.takeIf { it.startsWith("@") }
            val canonical = if (user != null) {
                "https://www.tiktok.com/$user/video/$videoId"
            } else {
                "https://www.tiktok.com/video/$videoId"
            }
            return ParsedLink.Supported(MediaLink.TikTokVideo(videoId = videoId, url = canonical))
        }
        if (segments.size >= 2 && segments[0].equals("v", ignoreCase = true)) {
            val id = segments[1].substringBefore('.').takeIf { numericIdPattern.matches(it) }
                ?: return ParsedLink.Unsupported(UNSUPPORTED_TIKTOK_PAGE)
            return ParsedLink.Supported(MediaLink.TikTokVideo(videoId = id, url = "https://www.tiktok.com/v/$id"))
        }
        return ParsedLink.Unsupported(UNSUPPORTED_TIKTOK_PAGE)
    }

    private fun parseInstagram(segments: List<String>): ParsedLink {
        if (segments.firstOrNull()?.equals("stories", ignoreCase = true) == true) {
            return ParsedLink.Unsupported(UNSUPPORTED_INSTAGRAM_PAGE)
        }
        val mediaKinds = setOf("reel", "reels", "p", "tv")
        val kindIndex = segments.indexOfFirst { it.lowercase() in mediaKinds }
        if (kindIndex !in 0..1) return ParsedLink.Unsupported(UNSUPPORTED_INSTAGRAM_PAGE)
        val kind = segments[kindIndex].lowercase()
        val shortcode = segments.getOrNull(kindIndex + 1)?.takeIf { instagramShortcodePattern.matches(it) }
            ?: return ParsedLink.Unsupported(UNSUPPORTED_INSTAGRAM_PAGE)
        val isReel = kind == "reel" || kind == "reels"
        val canonical = if (isReel) {
            "https://www.instagram.com/reel/$shortcode/"
        } else {
            "https://www.instagram.com/p/$shortcode/"
        }
        return ParsedLink.Supported(MediaLink.InstagramReel(shortcode = shortcode, isReel = isReel, url = canonical))
    }

    private fun parseYouTube(segments: List<String>, query: Map<String, String>, music: Boolean): ParsedLink {
        val first = segments.firstOrNull()
        val videoId = query["v"]?.let(::videoOrNull)
        val listId = query["list"]?.takeIf { playlistIdPattern.matches(it) }
        return when {
            // A song shared from a playlist or radio carries both; the user meant the song.
            first == "watch" && videoId != null -> ParsedLink.Supported(MediaLink.YouTubeVideo(videoId, music))
            first in setOf("shorts", "live", "embed", "v") ->
                segments.getOrNull(1)?.let(::videoOrNull)
                    ?.let { ParsedLink.Supported(MediaLink.YouTubeVideo(it, music)) }
                    ?: ParsedLink.Unsupported(UNSUPPORTED_SITE)
            (first == "playlist" || first == "watch") && listId != null -> playlistOrMix(listId, music)
            music && first == "browse" -> ParsedLink.Unsupported(UNSUPPORTED_YTM_PAGE)
            else -> ParsedLink.Unsupported(UNSUPPORTED_SITE)
        }
    }

    private fun playlistOrMix(listId: String, music: Boolean): ParsedLink =
        if (isMixId(listId)) {
            ParsedLink.Unsupported(UNSUPPORTED_MIX)
        } else {
            ParsedLink.Supported(MediaLink.YouTubePlaylist(listId, music))
        }

    /** Auto-generated radios ("RD…") never end, so they are not offered for download. */
    internal fun isMixId(listId: String): Boolean = listId.startsWith("RD")

    private fun parseSpotify(segments: List<String>): ParsedLink {
        // Localised links look like /intl-de/track/<id>.
        val parts = if (segments.firstOrNull()?.startsWith("intl-") == true) segments.drop(1) else segments
        val kind = parts.getOrNull(0)
        val id = parts.getOrNull(1)?.takeIf { spotifyIdPattern.matches(it) }
        return if (kind != null && kind in setOf("track", "album", "playlist") && id != null) {
            ParsedLink.Supported(spotifyLink(kind, id))
        } else {
            ParsedLink.Unsupported(UNSUPPORTED_SPOTIFY_PAGE)
        }
    }

    private fun spotifyLink(kind: String, id: String): MediaLink = when (kind) {
        "track" -> MediaLink.SpotifyTrack(id)
        "album" -> MediaLink.SpotifyAlbum(id)
        else -> MediaLink.SpotifyPlaylist(id)
    }

    private fun videoOrNull(candidate: String): String? = candidate.takeIf { videoIdPattern.matches(it) }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrEmpty()) return emptyMap()
        return rawQuery.split('&').mapNotNull { pair ->
            val key = pair.substringBefore('=', missingDelimiterValue = "")
            if (key.isEmpty()) return@mapNotNull null
            val value = pair.substringAfter('=', missingDelimiterValue = "")
            runCatching { URLDecoder.decode(key, "UTF-8") to URLDecoder.decode(value, "UTF-8") }.getOrNull()
        }.toMap()
    }
}
