package com.snsvideo.app.parser

import com.snsvideo.app.model.ParsedMedia
import com.snsvideo.app.model.Platform

/**
 * Unified exit-layer sanitizer that strips platform-added watermark parameters,
 * upgrades CDN URLs to HTTPS, removes resize/compression suffixes, and selects
 * original unwatermarked image/video variants across all supported platforms.
 */
object WatermarkSanitizer {

    private val httpsCdnHosts = listOf(
        "douyinvod.com",
        "snssdk.com",
        "amemv.com",
        "douyinpic.com",
        "byteimg.com",
        "kwimgs.com",
        "yximgs.com",
        "kuaishou.com",
        "weibocdn.com",
        "sinaimg.cn",
        "xhscdn.com",
        "bilivideo.com",
        "hdslb.com",
        "twimg.com"
    )

    private val weiboSizePathRegex = Regex(
        """/(?:thumbnail|bmiddle|mw690|mw1024|mw2000|orj360|orj480|orj1080|wap180|wap360|wap720|large)/"""
    )

    private val xhsOssSgRegex = Regex("""/oss-sg/([a-zA-Z0-9_-]+)/([a-zA-Z0-9_-]+)(?:!|\?|$)""")
    private val xhsKnownDirRegex = Regex("""/(notes_pre_post|spectrum|notes_uhdr)/([a-zA-Z0-9_-]+)(?:!|\?|$)""")
    private val xhsDirBangRegex = Regex("""/([a-zA-Z0-9_-]+)/([a-zA-Z0-9_-]+)!""")
    private val xhsTrace1040gRegex = Regex("""/(1040g[a-zA-Z0-9_-]+)(?:!|\?|$)""")
    private val xhsSingleBangRegex = Regex("""/([a-zA-Z0-9_-]+)!""")
    private val hex32Regex = Regex("""^[a-fA-F0-9]{32}$""")
    private val digitsRegex = Regex("""^\d+$""")

    private val bilibiliResizeSuffixRegex = Regex("""@[^/?#]+(?=[?#]|$)""")
    private val douyinWaterTplRegex = Regex("""~tplv-dy-water[^?#]*""", RegexOption.IGNORE_CASE)
    private val twitterNameParamRegex = Regex("""([?&])name=[^&]*""")

    fun sanitizeMedia(media: ParsedMedia, preferNoWatermark: Boolean = true): ParsedMedia {
        if (!preferNoWatermark) return media
        val platform = media.platform
        val cleanCover = media.coverUrl?.takeIf { it.isNotBlank() }?.let { sanitizeImageUrl(platform, it) }
        val cleanImages = media.images.map { img ->
            val cleanImgUrl = sanitizeImageUrl(platform, img.url)
            val cleanLiveUrl = img.liveVideoUrl?.takeIf { it.isNotBlank() }?.let { sanitizeVideoUrl(platform, it) }
            img.copy(
                url = cleanImgUrl,
                liveVideoUrl = cleanLiveUrl
            )
        }.distinctBy { it.url }

        val cleanStreams = media.streams.map { stream ->
            val cleanUrl = if (stream.isAudioOnly) {
                normalizeHttp(stream.url)
            } else {
                sanitizeVideoUrl(platform, stream.url)
            }
            val cleanAudioUrl = stream.audioUrl?.takeIf { it.isNotBlank() }?.let { normalizeHttp(it) }
            val cleanThumbUrl = stream.thumbnailUrl?.takeIf { it.isNotBlank() }?.let { sanitizeImageUrl(platform, it) }
            stream.copy(
                url = cleanUrl,
                audioUrl = cleanAudioUrl,
                thumbnailUrl = cleanThumbUrl,
                watermarkFree = true
            )
        }.distinctBy { "${it.url}|${it.audioUrl.orEmpty()}" }

        return media.copy(
            coverUrl = cleanCover,
            images = cleanImages,
            streams = cleanStreams
        )
    }

    fun sanitizeVideoUrl(platform: Platform, rawUrl: String): String {
        var url = normalizeHttp(rawUrl)
        if (url.isBlank()) return url

        when (platform) {
            Platform.DOUYIN -> {
                url = url
                    .replace("/playwm/", "/play/")
                    .replace("watermark=1", "watermark=0")
                url = stripDouyinLogoParams(url)
            }
            Platform.KUAISHOU -> {
                url = collapsePathSlashes(url)
                    .replace("watermark=1", "watermark=0")
            }
            Platform.WEIBO,
            Platform.XIAOHONGSHU,
            Platform.BILIBILI,
            Platform.X_TWITTER,
            Platform.CUSTOM -> {
                url = collapsePathSlashes(url)
            }
        }
        return url
    }

    fun sanitizeImageUrl(platform: Platform, rawUrl: String): String {
        var url = normalizeHttp(rawUrl)
        if (url.isBlank()) return url

        return when (platform) {
            Platform.WEIBO -> {
                if (url.contains("sinaimg.cn", ignoreCase = true)) {
                    url.replaceFirst(weiboSizePathRegex, "/oslarge/")
                } else {
                    url
                }
            }
            Platform.XIAOHONGSHU -> cleanXhsImageUrl(url)
            Platform.DOUYIN -> {
                url = url
                    .replace("watermark=1", "watermark=0")
                    .replace(douyinWaterTplRegex, "~noop.jpeg")
                url
            }
            Platform.X_TWITTER -> ensureTwitterOrigImage(url)
            Platform.BILIBILI -> {
                if (url.contains("hdslb.com", ignoreCase = true)) {
                    url.replace(bilibiliResizeSuffixRegex, "")
                } else {
                    url
                }
            }
            Platform.KUAISHOU -> {
                collapsePathSlashes(url).replace("watermark=1", "watermark=0")
            }
            Platform.CUSTOM -> url
        }
    }

    /**
     * Strips Xiaohongshu watermark/resize suffixes (`!...` or `?imageView2/.../watermark/...`)
     * while supporting trace IDs containing hyphens and underscores.
     */
    fun cleanXhsImageUrl(rawUrl: String, traceId: String? = null): String {
        val url = normalizeHttp(rawUrl)
        val cleanTrace = traceId?.trim()?.trimStart('/')?.takeIf { it.isNotBlank() }

        if (cleanTrace != null) {
            val alreadyClean = url.contains("sns-img-hw.xhscdn.com/", ignoreCase = true) ||
                url.contains("ci.xiaohongshu.com/", ignoreCase = true)
            val hasWatermark = url.contains("!") ||
                url.contains("watermark", ignoreCase = true) ||
                url.contains("imageMogr2", ignoreCase = true)
            val hasCleanQuery = url.contains("?imageView2/2/w/0/format/jpg")
            if (!alreadyClean || hasWatermark || !hasCleanQuery) {
                val traceWithDir = when {
                    cleanTrace.contains("/") -> cleanTrace
                    else -> {
                        val dirMatch = Regex("""/(notes_pre_post|spectrum|notes_uhdr|oss-sg/[a-zA-Z0-9_-]+)/""").find(url)
                        if (dirMatch != null) "${dirMatch.groupValues[1]}/$cleanTrace" else cleanTrace
                    }
                }
                return "https://sns-img-hw.xhscdn.com/$traceWithDir?imageView2/2/w/0/format/jpg"
            }
        }

        if (url.isBlank()) return ""

        xhsOssSgRegex.find(url)?.let { m ->
            val dir = m.groupValues[1]
            if (!hex32Regex.matches(dir) && !digitsRegex.matches(dir)) {
                return "https://sns-img-hw.xhscdn.com/oss-sg/$dir/${m.groupValues[2]}?imageView2/2/w/0/format/jpg"
            }
        }

        xhsKnownDirRegex.find(url)?.let { m ->
            return "https://sns-img-hw.xhscdn.com/${m.groupValues[1]}/${m.groupValues[2]}?imageView2/2/w/0/format/jpg"
        }

        xhsTrace1040gRegex.find(url)?.let { m ->
            return "https://sns-img-hw.xhscdn.com/${m.groupValues[1]}?imageView2/2/w/0/format/jpg"
        }

        xhsDirBangRegex.find(url)?.let { m ->
            val dir = m.groupValues[1]
            if (!hex32Regex.matches(dir) && !digitsRegex.matches(dir)) {
                return "https://sns-img-hw.xhscdn.com/$dir/${m.groupValues[2]}?imageView2/2/w/0/format/jpg"
            }
        }

        xhsSingleBangRegex.find(url)?.let { m ->
            return "https://ci.xiaohongshu.com/${m.groupValues[1]}?imageView2/2/w/0/format/jpg"
        }

        if (url.contains("watermark", ignoreCase = true) || url.contains("imageMogr2", ignoreCase = true)) {
            return url.substringBefore("?") + "?imageView2/2/w/0/format/jpg"
        }

        return url
    }

    /**
     * Fallback URL for rare legacy Weibo images where `/oslarge/` returns HTTP 404/403.
     */
    fun weiboOslargeFallbackUrl(url: String): String? {
        return if (url.contains("sinaimg.cn", ignoreCase = true) && url.contains("/oslarge/")) {
            url.replaceFirst("/oslarge/", "/large/")
        } else {
            null
        }
    }

    fun isLikelyWatermarkedDouyinUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("/playwm/") ||
            lower.contains("watermark=1") ||
            lower.contains("logo_type=") ||
            lower.contains("logo_name=") ||
            lower.contains("tplv-dy-water")
    }

    private fun ensureTwitterOrigImage(url: String): String {
        if (!url.contains("pbs.twimg.com/media/", ignoreCase = true)) return url
        return when {
            twitterNameParamRegex.containsMatchIn(url) ->
                url.replace(twitterNameParamRegex, "$1name=orig")
            url.contains("?") -> "$url&name=orig"
            else -> "$url?name=orig"
        }
    }

    private fun normalizeHttp(raw: String): String {
        var url = raw.trim()
        if (url.isBlank()) return ""
        if (url.startsWith("//")) url = "https:$url"
        if (url.startsWith("http://") && httpsCdnHosts.any { url.contains(it, ignoreCase = true) }) {
            url = "https://" + url.removePrefix("http://")
        }
        return url
    }

    private fun collapsePathSlashes(url: String): String {
        val schemeIdx = url.indexOf("://")
        if (schemeIdx < 0) return url
        val scheme = url.substring(0, schemeIdx + 3)
        val rest = url.substring(schemeIdx + 3)
        val queryIdx = rest.indexOf('?')
        val pathPart = if (queryIdx >= 0) rest.substring(0, queryIdx) else rest
        val queryPart = if (queryIdx >= 0) rest.substring(queryIdx) else ""
        return scheme + pathPart.replace(Regex("/{2,}"), "/") + queryPart
    }

    private fun stripDouyinLogoParams(url: String): String {
        val qIdx = url.indexOf('?')
        if (qIdx < 0) return url
        val base = url.substring(0, qIdx)
        val fragmentIdx = url.indexOf('#', qIdx)
        val query = if (fragmentIdx >= 0) url.substring(qIdx + 1, fragmentIdx) else url.substring(qIdx + 1)
        val fragment = if (fragmentIdx >= 0) url.substring(fragmentIdx) else ""

        val kept = query.split("&").filter { segment ->
            segment.isNotBlank() &&
                !segment.startsWith("logo_type=", ignoreCase = true) &&
                !segment.startsWith("logo_name=", ignoreCase = true)
        }
        return if (kept.isEmpty()) base + fragment else "$base?${kept.joinToString("&")}$fragment"
    }
}
