package com.musely.app.download

import java.net.URL
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** Extracted media details for a single public Pinterest pin. */
internal data class PinterestPinMedia(
    val title: String,
    val author: String,
    val thumbnailUrl: String?,
    val videoUrl: String?,
    val imageUrl: String?,
    val imageFallbackUrl: String? = null,
)

/**
 * Pure parser for public Pinterest pin HTML pages.
 * Checks JSON-LD (`VideoObject` / `ImageObject`), embedded `video_list` / `images.orig` JSON,
 * and Open Graph tags, allowing only HTTPS `pinimg.com` media URLs.
 */
internal object PinterestParser {

    private val ldJsonRegex = Regex(
        """<script[^>]*type=["']application/ld\+json["'][^>]*>(.*?)</script>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val metaTagRegex = Regex(
        """<meta\b[^>]*>""",
        RegexOption.IGNORE_CASE,
    )
    private val attrRegex = Regex(
        """([a-zA-Z0-9:_-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""",
    )
    private val directMp4Regex = Regex(
        """https://v[0-9]*\.pinimg\.com/[^\s"'<>\\]+\.mp4(?:\?[^\s"'<>\\]*)?""",
        RegexOption.IGNORE_CASE,
    )
    private val directImageRegex = Regex(
        """https://i\.pinimg\.com/(?:originals|[0-9]+x)/[^\s"'<>\\]+\.(?:jpe?g|png|webp|gif)(?:\?[^\s"'<>\\]*)?""",
        RegexOption.IGNORE_CASE,
    )
    private val sizedSegmentRegex = Regex("""/(?:236x|474x|564x|736x|1200x)/""", RegexOption.IGNORE_CASE)

    fun parse(html: String, pinId: String): PinterestPinMedia? {
        if (html.isBlank()) return null
        val unescapedHtml = html.replace("\\u002F", "/").replace("\\u0026", "&").replace("\\/", "/")

        var title: String? = null
        var author: String? = null
        var videoUrl: String? = null
        var imageUrl: String? = null
        var thumbUrl: String? = null

        // 1. JSON-LD blocks (cleanest metadata when Pinterest includes them)
        for (match in ldJsonRegex.findAll(html)) {
            val rawJson = match.groupValues[1].trim()
            if (rawJson.isEmpty()) continue
            val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: continue
            if (title.isNullOrBlank()) {
                title = obj.optString("headline").ifBlank { obj.optString("name") }.takeIf { it.isNotBlank() }
            }
            if (author.isNullOrBlank()) {
                author = when (val auth = obj.opt("author")) {
                    is JSONObject -> auth.optString("name").takeIf { it.isNotBlank() }
                    is String -> auth.takeIf { it.isNotBlank() }
                    else -> null
                }
            }
            val type = obj.optString("@type")
            val contentUrl = safePinMediaUrl(obj.optString("contentUrl"))
            if (type.equals("VideoObject", ignoreCase = true) && videoUrl == null && isDirectMp4(contentUrl)) {
                videoUrl = contentUrl
            }
            val ldImage = extractImageUrlFromJsonValue(obj.opt("image"))
                ?: extractImageUrlFromJsonValue(obj.opt("thumbnailUrl"))
            if (imageUrl == null && ldImage != null) {
                imageUrl = ldImage
            }
            if (thumbUrl == null && ldImage != null) {
                thumbUrl = ldImage
            }
            if (videoUrl == null && contentUrl != null && isImageUrl(contentUrl) && imageUrl == null) {
                imageUrl = contentUrl
            }
        }

        // 2. Open Graph meta tags
        val meta = extractMetaTags(html)
        if (title.isNullOrBlank()) {
            title = meta["og:title"] ?: meta["twitter:title"]
        }
        if (videoUrl == null) {
            val ogVideo = safePinMediaUrl(meta["og:video:secure_url"] ?: meta["og:video"])
            if (isDirectMp4(ogVideo)) videoUrl = ogVideo
        }
        val ogImage = safePinMediaUrl(meta["og:image:secure_url"] ?: meta["og:image"] ?: meta["twitter:image"])
        if (imageUrl == null && ogImage != null && isImageUrl(ogImage)) {
            imageUrl = ogImage
        }
        if (thumbUrl == null && ogImage != null && isImageUrl(ogImage)) {
            thumbUrl = ogImage
        }

        // 3. Embedded JSON / CDN URLs fallback (prefer highest-res progressive MP4 and /originals/ image)
        if (videoUrl == null) {
            videoUrl = directMp4Regex.findAll(unescapedHtml)
                .mapNotNull { safePinMediaUrl(it.value) }
                .filter { isDirectMp4(it) }
                .sortedByDescending { mp4QualityScore(it) }
                .firstOrNull()
        }
        if (imageUrl == null) {
            val candidates = directImageRegex.findAll(unescapedHtml)
                .mapNotNull { safePinMediaUrl(it.value) }
                .toList()
            imageUrl = candidates.firstOrNull { it.contains("/originals/", ignoreCase = true) }
                ?: candidates.firstOrNull { it.contains("/736x/", ignoreCase = true) }
                ?: candidates.firstOrNull()
        }
        if (thumbUrl == null) {
            thumbUrl = imageUrl
        }

        if (videoUrl == null && imageUrl == null) return null

        val upgradedOriginal = imageUrl?.let(::upgradeToOriginalImage)
        val finalImage = upgradedOriginal ?: imageUrl
        val fallbackImage = if (upgradedOriginal != null && upgradedOriginal != imageUrl) imageUrl else null

        val cleanTitle = decodeHtmlEntities(title.orEmpty())
            .removeSuffix(" | Pinterest")
            .removeSuffix(" - Pinterest")
            .trim()
            .ifEmpty { "Pinterest Pin $pinId" }
        val cleanAuthor = decodeHtmlEntities(author.orEmpty()).trim().ifEmpty { "Pinterest" }

        return PinterestPinMedia(
            title = cleanTitle,
            author = cleanAuthor,
            thumbnailUrl = thumbUrl ?: fallbackImage ?: finalImage,
            videoUrl = videoUrl,
            imageUrl = finalImage,
            imageFallbackUrl = fallbackImage,
        )
    }

    /** Upgrades sized `i.pinimg.com` URLs like `/736x/` to `/originals/` for full quality. */
    internal fun upgradeToOriginalImage(url: String): String {
        if (!url.contains("i.pinimg.com/", ignoreCase = true)) return url
        if (url.contains("/originals/", ignoreCase = true)) return url
        return sizedSegmentRegex.replace(url, "/originals/")
    }

    /** Extracts a single Pinterest image URL or infers extension-based MIME type. */
    internal fun mimeTypeForUrl(url: String, contentTypeHeader: String? = null, isImage: Boolean): Pair<String, String> {
        val header = contentTypeHeader?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (!isImage) {
            return "mp4" to "video/mp4"
        }
        val path = runCatching { URL(url).path.lowercase(Locale.ROOT) }.getOrDefault(url.lowercase(Locale.ROOT))
        return when {
            path.endsWith(".png") || header == "image/png" -> "png" to "image/png"
            path.endsWith(".webp") || header == "image/webp" -> "webp" to "image/webp"
            path.endsWith(".gif") || header == "image/gif" -> "gif" to "image/gif"
            else -> "jpg" to "image/jpeg"
        }
    }

    private fun mp4QualityScore(url: String): Int = when {
        url.contains("1080") -> 1080
        url.contains("720") -> 720
        url.contains("expMp4") -> 600
        url.contains("480") -> 480
        else -> 360
    }

    private fun extractImageUrlFromJsonValue(value: Any?): String? = when (value) {
        is String -> safePinMediaUrl(value)?.takeIf(::isImageUrl)
        is JSONObject -> safePinMediaUrl(value.optString("contentUrl"))?.takeIf(::isImageUrl)
            ?: safePinMediaUrl(value.optString("url"))?.takeIf(::isImageUrl)
        is JSONArray -> (0 until value.length()).firstNotNullOfOrNull { extractImageUrlFromJsonValue(value.opt(it)) }
        else -> null
    }

    private fun extractMetaTags(html: String): Map<String, String> {
        val result = HashMap<String, String>()
        for (match in metaTagRegex.findAll(html)) {
            val attrs = HashMap<String, String>()
            for (attr in attrRegex.findAll(match.value)) {
                val key = attr.groupValues[1].lowercase(Locale.ROOT)
                val value = attr.groupValues[2].ifEmpty { attr.groupValues[3] }
                attrs[key] = value
            }
            val prop = attrs["property"] ?: attrs["name"] ?: continue
            val content = attrs["content"]?.takeIf { it.isNotBlank() } ?: continue
            result.putIfAbsent(prop.lowercase(Locale.ROOT), content)
        }
        return result
    }

    private fun safePinMediaUrl(raw: String?): String? {
        val trimmed = decodeHtmlEntities(raw.orEmpty()).trim()
        if (trimmed.isEmpty()) return null
        val parsed = runCatching { URL(trimmed) }.getOrNull() ?: return null
        if (!HostPolicy.PinterestMedia.allows(parsed)) return null
        return trimmed
    }

    private fun isDirectMp4(url: String?): Boolean {
        if (url == null) return false
        val path = runCatching { URL(url).path.lowercase(Locale.ROOT) }.getOrDefault("")
        return path.endsWith(".mp4")
    }

    private fun isImageUrl(url: String): Boolean {
        val path = runCatching { URL(url).path.lowercase(Locale.ROOT) }.getOrDefault("")
        return path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png") ||
            path.endsWith(".webp") || path.endsWith(".gif")
    }

    private fun decodeHtmlEntities(raw: String): String =
        raw.replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
}
