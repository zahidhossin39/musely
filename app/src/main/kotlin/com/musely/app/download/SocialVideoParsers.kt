package com.musely.app.download

import java.net.URL
import java.util.Locale
import kotlin.math.PI
import kotlin.math.floor
import org.json.JSONArray
import org.json.JSONObject

/** Extracted public video details shared by lightweight X, TikTok, and Instagram parsers. */
internal data class SocialVideoMedia(
    val title: String,
    val author: String,
    val durationMs: Long,
    val thumbnailUrl: String?,
    val videoUrl: String,
    val fallbackVideoUrl: String? = null,
)

internal sealed interface TikTokParseResult {
    data class Found(val media: SocialVideoMedia) : TikTokParseResult
    data object PhotoPost : TikTokParseResult
    data object BotCheck : TikTokParseResult
    data object NotFound : TikTokParseResult
}

internal sealed interface InstagramParseResult {
    data class Found(val media: SocialVideoMedia) : InstagramParseResult
    data object LoginRequired : InstagramParseResult
    data object NotVideo : InstagramParseResult
    data object NotFound : InstagramParseResult
}

/** Shared safe helpers for lightweight HTML/JSON social video parsers. */
internal object SocialHtml {
    private val numericEntityRegex = Regex("""&#(x[0-9a-fA-F]+|[0-9]+);""")
    private val trailingTcoRegex = Regex("""\s*https://t\.co/[A-Za-z0-9]+\s*$""")

    fun unescapeJsonText(raw: String): String =
        raw.replace("\\u002F", "/")
            .replace("\\u002f", "/")
            .replace("\\u0026", "&")
            .replace("\\/", "/")

    fun decodeHtmlEntities(raw: String): String {
        val named = raw
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
        return numericEntityRegex.replace(named) { match ->
            val token = match.groupValues[1]
            val code = if (token.startsWith("x", ignoreCase = true)) {
                token.substring(1).toIntOrNull(16)
            } else {
                token.toIntOrNull(10)
            }
            if (code != null && code in 1..0x10FFFF) String(Character.toChars(code)) else match.value
        }
    }

    fun cleanCaption(raw: String?, fallback: String): String {
        val cleaned = decodeHtmlEntities(raw.orEmpty())
            .replace(trailingTcoRegex, "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return when {
            cleaned.isEmpty() -> fallback
            cleaned.length > 100 -> cleaned.take(97).trimEnd() + "…"
            else -> cleaned
        }
    }

    fun safeUrl(candidate: String?, policy: HostPolicy): String? {
        val cleaned = decodeHtmlEntities(unescapeJsonText(candidate.orEmpty())).trim()
        if (!cleaned.startsWith("https://", ignoreCase = true)) return null
        val parsed = runCatching { URL(cleaned) }.getOrNull() ?: return null
        return cleaned.takeIf { policy.allows(parsed) }
    }

    fun videoMimeType(url: String, contentTypeHeader: String?): Pair<String, String> {
        val header = contentTypeHeader?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (header == "video/webm") return "webm" to "video/webm"
        if (header == "video/mp4") return "mp4" to "video/mp4"
        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return when {
            path.endsWith(".webm") -> "webm" to "video/webm"
            else -> "mp4" to "video/mp4"
        }
    }

    fun findMetaTags(html: String): Map<String, String> {
        val metaTagRegex = Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE)
        val attrRegex = Regex("""([a-zA-Z0-9:_-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
        val tags = HashMap<String, String>()
        for (match in metaTagRegex.findAll(html)) {
            var key: String? = null
            var content: String? = null
            for (attr in attrRegex.findAll(match.value)) {
                val name = attr.groupValues[1].lowercase(Locale.ROOT)
                val value = attr.groupValues[2].ifEmpty { attr.groupValues[3] }
                when (name) {
                    "property", "name" -> key = value.lowercase(Locale.ROOT)
                    "content" -> content = value
                }
            }
            if (key != null && !content.isNullOrBlank() && key !in tags) {
                tags[key] = decodeHtmlEntities(content)
            }
        }
        return tags
    }
}

/**
 * Pure parser for X (Twitter) public syndication responses (`cdn.syndication.twimg.com/tweet-result`).
 * Accepts only HTTPS `twimg.com` video and thumbnail URLs.
 */
internal object XVideoParser {
    private const val DIGITS = "0123456789abcdefghijklmnopqrstuvwxyz"

    /**
     * Matches the public syndication token formula:
     * `((Number(id) / 1e15) * Math.PI).toString(36).replace(/(0+|\.)/g, '')`.
     */
    fun syndicationToken(tweetId: String): String {
        val numeric = tweetId.toDoubleOrNull() ?: return ""
        val value = (numeric / 1e15) * PI
        if (!value.isFinite() || value <= 0.0) return ""
        return doubleToBase36(value).replace("0", "").replace(".", "")
    }

    fun syndicationUrl(tweetId: String): String =
        "https://cdn.syndication.twimg.com/tweet-result?id=$tweetId&lang=en&token=${syndicationToken(tweetId)}"

    fun parseSyndicationJson(jsonText: String, tweetId: String): SocialVideoMedia? {
        if (jsonText.isBlank()) return null
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null

        val user = root.optJSONObject("user")
        val authorName = user?.optString("name")?.trim().orEmpty()
        val screenName = user?.optString("screen_name")?.trim().orEmpty()
        val author = when {
            authorName.isNotEmpty() -> authorName
            screenName.isNotEmpty() -> "@$screenName"
            else -> "X"
        }
        val title = SocialHtml.cleanCaption(root.optString("text"), fallback = "X video $tweetId")

        val mediaDetails = root.optJSONArray("mediaDetails")
        if (mediaDetails != null) {
            for (i in 0 until mediaDetails.length()) {
                val item = mediaDetails.optJSONObject(i) ?: continue
                val type = item.optString("type").lowercase(Locale.ROOT)
                if (type != "video" && type != "animated_gif") continue
                val videoInfo = item.optJSONObject("video_info") ?: continue
                val variants = extractMp4Variants(videoInfo.optJSONArray("variants"))
                if (variants.isNotEmpty()) {
                    return SocialVideoMedia(
                        title = title,
                        author = author,
                        durationMs = videoInfo.optLong("duration_millis", 0L).coerceAtLeast(0L),
                        thumbnailUrl = SocialHtml.safeUrl(item.optString("media_url_https"), HostPolicy.XMedia),
                        videoUrl = variants[0],
                        fallbackVideoUrl = variants.getOrNull(1),
                    )
                }
            }
        }

        // Some single-video syndication payloads expose a top-level `video` object instead.
        val videoObj = root.optJSONObject("video")
        if (videoObj != null) {
            val variants = extractMp4Variants(videoObj.optJSONArray("variants"))
            if (variants.isNotEmpty()) {
                val thumb = SocialHtml.safeUrl(videoObj.optString("poster"), HostPolicy.XMedia)
                val durationMs = videoObj.optLong("durationMs", 0L).coerceAtLeast(0L)
                return SocialVideoMedia(
                    title = title,
                    author = author,
                    durationMs = durationMs,
                    thumbnailUrl = thumb,
                    videoUrl = variants[0],
                    fallbackVideoUrl = variants.getOrNull(1),
                )
            }
        }
        return null
    }

    private fun extractMp4Variants(variants: JSONArray?): List<String> {
        if (variants == null) return emptyList()
        data class Candidate(val url: String, val bitrate: Long)
        val found = ArrayList<Candidate>()
        for (i in 0 until variants.length()) {
            val v = variants.optJSONObject(i) ?: continue
            val contentType = v.optString("content_type").ifBlank { v.optString("type") }
            if (!contentType.equals("video/mp4", ignoreCase = true)) continue
            val url = SocialHtml.safeUrl(v.optString("url").ifBlank { v.optString("src") }, HostPolicy.XMedia) ?: continue
            val bitrate = v.optLong("bitrate", 0L)
            found += Candidate(url, bitrate)
        }
        return found.sortedByDescending { it.bitrate }.map { it.url }.distinct()
    }

    /** Shortest base-36 float formatter matching JavaScript `Number.prototype.toString(36)` for positive values. */
    private fun doubleToBase36(value: Double): String {
        val intPart = floor(value).toLong()
        var frac = value - intPart
        val intDigits = intPart.toString(36)
        if (frac == 0.0) return intDigits

        // Stop as soon as the emitted fractional digits stay inside half an IEEE-754 ulp of value.
        var halfUlp = Math.ulp(value) / 2.0
        val out = StringBuilder(intDigits).append('.')
        var steps = 0
        while (steps < 32) {
            steps++
            frac *= 36.0
            halfUlp *= 36.0
            val digit = frac.toInt().coerceIn(0, 35)
            frac -= digit
            if (frac < halfUlp || 1.0 - frac < halfUlp) {
                val rounded = if (frac >= 0.5 && digit < 35) digit + 1 else digit
                out.append(DIGITS[rounded])
                break
            }
            out.append(DIGITS[digit])
        }
        return out.toString().trimEnd('0').trimEnd('.')
    }
}

/**
 * Pure parser for public TikTok video pages (`__UNIVERSAL_DATA_FOR_REHYDRATION__` or `SIGI_STATE`).
 * Detects photo posts and verification pages so the UI can show clear messages without bypassing checks.
 */
internal object TikTokVideoParser {
    private val universalDataRegex = Regex(
        """<script[^>]*id=["']__UNIVERSAL_DATA_FOR_REHYDRATION__["'][^>]*>(.*?)</script>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val sigiStateRegex = Regex(
        """<script[^>]*id=["']SIGI_STATE["'][^>]*>(.*?)</script>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    fun parse(html: String, fallbackId: String): TikTokParseResult {
        if (html.isBlank()) return TikTokParseResult.NotFound

        val item = extractItemStruct(html)
        if (item == null) {
            val lower = html.lowercase(Locale.ROOT)
            val isVerifyPage = lower.contains("captcha_verify_container") ||
                lower.contains("verify-bar-close") ||
                lower.contains("tiktok-verify-page")
            return if (isVerifyPage) TikTokParseResult.BotCheck else TikTokParseResult.NotFound
        }

        val video = item.optJSONObject("video")
        val urls = collectVideoUrls(video)
        if (urls.isEmpty()) {
            return if (item.has("imagePost")) TikTokParseResult.PhotoPost else TikTokParseResult.NotFound
        }

        val authorObj = item.optJSONObject("author")
        val nickname = authorObj?.optString("nickname")?.trim().orEmpty()
        val uniqueId = authorObj?.optString("uniqueId")?.trim().orEmpty()
        val author = when {
            nickname.isNotEmpty() -> nickname
            uniqueId.isNotEmpty() -> "@$uniqueId"
            else -> "TikTok"
        }
        val title = SocialHtml.cleanCaption(item.optString("desc"), fallback = "TikTok video $fallbackId")
        val durationSec = video?.optLong("duration", 0L)?.coerceAtLeast(0L) ?: 0L
        val thumb = SocialHtml.safeUrl(video?.optString("cover"), HostPolicy.TikTokMedia)
            ?: SocialHtml.safeUrl(video?.optString("originCover"), HostPolicy.TikTokMedia)

        return TikTokParseResult.Found(
            SocialVideoMedia(
                title = title,
                author = author,
                durationMs = durationSec * 1000L,
                thumbnailUrl = thumb,
                videoUrl = urls[0],
                fallbackVideoUrl = urls.getOrNull(1),
            ),
        )
    }

    private fun extractItemStruct(html: String): JSONObject? {
        universalDataRegex.find(html)?.groupValues?.getOrNull(1)?.let { jsonText ->
            val root = runCatching { JSONObject(jsonText.trim()) }.getOrNull()
            val item = root
                ?.optJSONObject("__DEFAULT_SCOPE__")
                ?.optJSONObject("webapp.video-detail")
                ?.optJSONObject("itemInfo")
                ?.optJSONObject("itemStruct")
            if (item != null) return item
        }
        sigiStateRegex.find(html)?.groupValues?.getOrNull(1)?.let { jsonText ->
            val root = runCatching { JSONObject(jsonText.trim()) }.getOrNull()
            val module = root?.optJSONObject("ItemModule") ?: return@let
            val firstKey = module.keys().asSequence().firstOrNull() ?: return@let
            module.optJSONObject(firstKey)?.let { return it }
        }
        return null
    }

    private fun collectVideoUrls(video: JSONObject?): List<String> {
        if (video == null) return emptyList()
        data class Candidate(val url: String, val score: Long)
        val candidates = ArrayList<Candidate>()

        val bitrateInfo = video.optJSONArray("bitrateInfo")
        if (bitrateInfo != null) {
            for (i in 0 until bitrateInfo.length()) {
                val entry = bitrateInfo.optJSONObject(i) ?: continue
                val bitrate = entry.optLong("Bitrate", 0L)
                val urlList = entry.optJSONObject("PlayAddr")?.optJSONArray("UrlList") ?: continue
                for (j in 0 until urlList.length()) {
                    val safe = SocialHtml.safeUrl(urlList.optString(j), HostPolicy.TikTokMedia) ?: continue
                    candidates += Candidate(safe, bitrate)
                }
            }
        }
        SocialHtml.safeUrl(video.optString("playAddr"), HostPolicy.TikTokMedia)?.let {
            candidates += Candidate(it, 1L)
        }
        SocialHtml.safeUrl(video.optString("downloadAddr"), HostPolicy.TikTokMedia)?.let {
            candidates += Candidate(it, 0L)
        }
        return candidates.sortedByDescending { it.score }.map { it.url }.distinct()
    }
}

/**
 * Best-effort pure parser for public Instagram `/embed/captioned/` pages without logging in.
 * Reads hydrated `shortcode_media` JSON (when Instagram includes it) or Open Graph / video markup,
 * and reports login walls clearly.
 */
internal object InstagramVideoParser {
    private val escapedVideoUrlRegex = Regex(
        """\\?"video_url\\?"\s*:\s*\\?"([^"\\]+(?:\\u[0-9a-fA-F]{4}[^"\\]*|\\\/[^"\\]*|[^"\\])*)\\?"""",
    )
    private val escapedDisplayUrlRegex = Regex(
        """\\?"display_url\\?"\s*:\s*\\?"([^"\\]+(?:\\u[0-9a-fA-F]{4}[^"\\]*|\\\/[^"\\]*|[^"\\])*)\\?"""",
    )
    private val directVideoTagRegex = Regex(
        """<video[^>]*\bsrc=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )
    private val escapedUsernameRegex = Regex("""\\?"username\\?"\s*:\s*\\?"([A-Za-z0-9._]{1,40})\\?"""")
    private val escapedIsVideoFalseRegex = Regex("""\\?"is_video\\?"\s*:\s*false\b""")
    private val captionDivRegex = Regex(
        """<div[^>]*class=["'][^"']*Caption[^"']*["'][^>]*>(.*?)</div>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val stripTagsRegex = Regex("""<[^>]+>""")

    fun embedUrl(shortcode: String): String = "https://www.instagram.com/p/$shortcode/embed/captioned/"

    fun parseEmbed(html: String, shortcode: String): InstagramParseResult {
        if (html.isBlank()) return InstagramParseResult.NotFound

        val normalized = html
            .replace("""\\\/""", "/")
            .replace("""\/""", "/")
            .replace("""\\u0026""", "&")
            .replace("""\u0026""", "&")
            .replace("""\\u002F""", "/")
            .replace("""\u002F""", "/")
            .replace("""\\u002f""", "/")
            .replace("""\u002f""", "/")
            .replace("""\\"""", "\"")

        var videoUrl = extractSafeFromRegex(escapedVideoUrlRegex, normalized)
        var thumbnailUrl = extractSafeFromRegex(escapedDisplayUrlRegex, normalized)

        val meta = SocialHtml.findMetaTags(html)
        if (videoUrl == null) {
            videoUrl = SocialHtml.safeUrl(meta["og:video:secure_url"] ?: meta["og:video"], HostPolicy.InstagramMedia)
        }
        if (videoUrl == null) {
            val tagSrc = directVideoTagRegex.find(html)?.groupValues?.getOrNull(1)
            videoUrl = SocialHtml.safeUrl(tagSrc, HostPolicy.InstagramMedia)
        }
        if (thumbnailUrl == null) {
            thumbnailUrl = SocialHtml.safeUrl(meta["og:image:secure_url"] ?: meta["og:image"], HostPolicy.InstagramMedia)
        }

        if (videoUrl != null) {
            val username = escapedUsernameRegex.find(normalized)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
            val author = if (username != null) "@$username" else "Instagram"
            val rawCaption = captionDivRegex.find(html)?.groupValues?.getOrNull(1)
                ?.replace(stripTagsRegex, " ")
                ?: meta["og:title"]
            val title = SocialHtml.cleanCaption(rawCaption, fallback = "Instagram video $shortcode")
            return InstagramParseResult.Found(
                SocialVideoMedia(
                    title = title,
                    author = author,
                    durationMs = 0L,
                    thumbnailUrl = thumbnailUrl,
                    videoUrl = videoUrl,
                ),
            )
        }

        if (escapedIsVideoFalseRegex.containsMatchIn(normalized)) {
            return InstagramParseResult.NotVideo
        }
        val lower = html.lowercase(Locale.ROOT)
        val looksLikeLogin = lower.contains("accounts/login") ||
            lower.contains("login_required") ||
            lower.contains("log in to instagram") ||
            lower.contains("login • instagram")
        return if (looksLikeLogin) InstagramParseResult.LoginRequired else InstagramParseResult.NotFound
    }

    private fun extractSafeFromRegex(regex: Regex, input: String): String? {
        for (match in regex.findAll(input)) {
            val safe = SocialHtml.safeUrl(match.groupValues[1], HostPolicy.InstagramMedia)
            if (safe != null) return safe
        }
        return null
    }
}
