package com.snsvideo.app.parser

import com.snsvideo.app.model.AppSettings
import com.snsvideo.app.model.ParseStep
import com.snsvideo.app.model.ParsedMedia
import com.snsvideo.app.model.Platform
import java.net.URI

interface PlatformParser {
    val platform: Platform
    fun canHandle(url: String): Boolean
    suspend fun parse(
        sourceUrl: String,
        resolvedUrl: String,
        visitedUrls: List<String>,
        redirectCookies: Map<String, String> = emptyMap(),
        settings: AppSettings,
        onProgress: (ParseStep) -> Unit
    ): ParsedMedia
}

object UrlExtractor {
    private val urlRegex = Regex("""https?://[^\s\u3000<>"{}|\\^`\[\]]+""")
    private val trailingPunctuation = charArrayOf(
        ',', '.', ';', ':', '!', '?', ')', ']', '}', '\'', '"',
        '，', '。', '；', '：', '！', '？', '）', '】', '」', '』', '”', '’', '、'
    )

    fun extractFirstUrl(text: String): String? {
        val match = urlRegex.find(text.trim()) ?: return null
        return cleanTrailing(match.value)
    }

    fun extractAllUrls(text: String): List<String> {
        return urlRegex.findAll(text).map { cleanTrailing(it.value) }.filter { it.isNotBlank() }.toList()
    }

    private fun cleanTrailing(raw: String): String {
        var result = raw.trim()
        while (result.isNotEmpty() && result.last() in trailingPunctuation) {
            result = result.dropLast(1)
        }
        // Handle Chinese text immediately glued after short links like https://v.douyin.com/abc/复制打开抖音
        val cjkIdx = result.indexOfFirst { it.code in 0x4E00..0x9FFF }
        if (cjkIdx > 0) {
            result = result.substring(0, cjkIdx)
            while (result.isNotEmpty() && result.last() in trailingPunctuation) {
                result = result.dropLast(1)
            }
        }
        return result
    }

    fun safeHost(url: String): String {
        return try {
            URI(url).host?.lowercase()?.removePrefix("www.").orEmpty()
        } catch (_: Exception) {
            ""
        }
    }
}

object PlatformDetector {
    fun detect(url: String): Platform {
        val host = UrlExtractor.safeHost(url)
        return when {
            host == "x.com" || host.endsWith(".x.com") ||
                host == "twitter.com" || host.endsWith(".twitter.com") ||
                host == "fxtwitter.com" || host.endsWith(".fxtwitter.com") ||
                host == "vxtwitter.com" || host.endsWith(".vxtwitter.com") ||
                host == "fixvx.com" || host.endsWith(".fixvx.com") ||
                host == "girlcockx.com" || host.endsWith(".girlcockx.com") ||
                host == "twimg.com" || host.endsWith(".twimg.com") ||
                host == "fixupx.com" || host == "t.co" -> Platform.X_TWITTER

            host == "douyin.com" || host.endsWith(".douyin.com") ||
                host == "iesdouyin.com" || host.endsWith(".iesdouyin.com") -> Platform.DOUYIN

            host == "kuaishou.com" || host.endsWith(".kuaishou.com") ||
                host == "chenzhongtech.com" || host.endsWith(".chenzhongtech.com") ||
                host == "gifshow.com" || host.endsWith(".gifshow.com") ||
                host == "kwai.com" || host.endsWith(".kwai.com") -> Platform.KUAISHOU

            host == "weibo.com" || host.endsWith(".weibo.com") ||
                host == "weibo.cn" || host.endsWith(".weibo.cn") ||
                host == "t.cn" -> Platform.WEIBO

            host == "bilibili.com" || host.endsWith(".bilibili.com") ||
                host == "b23.tv" || host.endsWith(".b23.tv") -> Platform.BILIBILI

            host == "xiaohongshu.com" || host.endsWith(".xiaohongshu.com") ||
                host == "xhslink.com" || host.endsWith(".xhslink.com") ||
                host == "xhs.com" || host.endsWith(".xhs.com") -> Platform.XIAOHONGSHU

            else -> Platform.CUSTOM
        }
    }

    fun detectFromText(text: String): Platform? {
        val url = UrlExtractor.extractFirstUrl(text) ?: return null
        return detect(url)
    }

    fun isShortLink(url: String): Boolean {
        val host = UrlExtractor.safeHost(url)
        return host in setOf(
            "v.douyin.com",
            "v.kuaishou.com",
            "v.m.chenzhongtech.com",
            "t.cn",
            "t.co",
            "b23.tv",
            "xhslink.com",
            "dwz.cn"
        )
    }
}

internal object JsonExtractionUtils {
    /**
     * Extracts a balanced JSON object starting right after `marker` inside HTML/JS text.
     */
    fun extractBalancedJson(source: String, marker: String): String? {
        val markerIdx = source.indexOf(marker)
        if (markerIdx < 0) return null
        val start = source.indexOf('{', markerIdx + marker.length)
        if (start < 0) return null

        var depth = 0
        var inString = false
        var stringQuote = '"'
        var escaped = false

        for (i in start until source.length) {
            val ch = source[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == stringQuote) {
                    inString = false
                }
            } else {
                when (ch) {
                    '"', '\'' -> {
                        inString = true
                        stringQuote = ch
                    }
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            return source.substring(start, i + 1)
                        }
                    }
                }
            }
        }
        return null
    }
}
