package com.snsvideo.app.parser

import com.snsvideo.app.model.AppSettings
import com.snsvideo.app.model.ImageItem
import com.snsvideo.app.model.MediaType
import com.snsvideo.app.model.ParseException
import com.snsvideo.app.model.ParseStep
import com.snsvideo.app.model.ParsedMedia
import com.snsvideo.app.model.Platform
import com.snsvideo.app.model.VideoStream
import com.snsvideo.app.network.NetworkClientProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlin.math.PI

class XTwitterParser(
    private val network: NetworkClientProvider
) : PlatformParser {

    override val platform: Platform = Platform.X_TWITTER

    override fun canHandle(url: String): Boolean = PlatformDetector.detect(url) == Platform.X_TWITTER

    override suspend fun parse(
        sourceUrl: String,
        resolvedUrl: String,
        visitedUrls: List<String>,
        redirectCookies: Map<String, String>,
        settings: AppSettings,
        onProgress: (ParseStep) -> Unit
    ): ParsedMedia {
        val directMediaUrl = listOf(resolvedUrl, sourceUrl).firstOrNull { isDirectTwitterGifUrl(it) }
        val tweetId = extractTweetId(resolvedUrl)
            ?: visitedUrls.firstNotNullOfOrNull { extractTweetId(it) }
            ?: extractTweetId(sourceUrl)
        if (tweetId == null && directMediaUrl != null) {
            return buildDirectGifMedia(sourceUrl, resolvedUrl, directMediaUrl)
        }
        if (tweetId == null) {
            throw ParseException(
                message = "未在链接中识别到 X/Twitter 推文 ID",
                hint = "请粘贴包含 /status/数字 的推文分享链接",
                platform = Platform.X_TWITTER
            )
        }

        val apiHeaders = mapOf(
            "User-Agent" to "SNSVideo/1.0",
            "Accept" to "application/json"
        )

        // Strategy 1: fxtwitter API (live-verified HTTP 200 without login cookie)
        onProgress(ParseStep("正在请求 fxtwitter 解析接口…", 0.35f))
        val fxUrl = "https://api.fxtwitter.com/status/$tweetId"
        val fxAttempt = runCatching {
            val resp = network.getString(fxUrl, settings, apiHeaders)
            if (resp.isSuccessful && resp.body.isNotBlank()) {
                parseFxTwitterJson(resp.body, sourceUrl, resolvedUrl, tweetId)
            } else {
                null
            }
        }.getOrNull()
        if (fxAttempt != null && (fxAttempt.streams.isNotEmpty() || fxAttempt.images.isNotEmpty())) {
            return fxAttempt
        }

        // Strategy 2: vxtwitter API (live-verified HTTP 200 with app UA)
        onProgress(ParseStep("切换至 vxtwitter 备用解析…", 0.6f))
        val vxUrl = "https://api.vxtwitter.com/Twitter/status/$tweetId"
        val vxAttempt = runCatching {
            val resp = network.getString(vxUrl, settings, apiHeaders)
            if (resp.isSuccessful && resp.body.isNotBlank()) {
                parseVxTwitterJson(resp.body, sourceUrl, resolvedUrl, tweetId)
            } else {
                null
            }
        }.getOrNull()
        if (vxAttempt != null && (vxAttempt.streams.isNotEmpty() || vxAttempt.images.isNotEmpty())) {
            return vxAttempt
        }

        // Strategy 3: Syndication API fallback
        onProgress(ParseStep("切换至 X Syndication 接口…", 0.8f))
        val syndicationHeaders = buildMap {
            put("User-Agent", NetworkClientProvider.DESKTOP_CHROME_UA)
            put("Accept", "application/json")
            put("Referer", "https://platform.twitter.com/")
            put("Origin", "https://platform.twitter.com/")
            network.getCookieFor(Platform.X_TWITTER, settings)?.let { put("Cookie", it) }
        }
        val token = computeSyndicationToken(tweetId)
        val syndicationUrl = "https://cdn.syndication.twimg.com/tweet-result?id=$tweetId&lang=en&token=$token"
        val syndicationAttempt = runCatching {
            val resp = network.getString(syndicationUrl, settings, syndicationHeaders)
            if (resp.isSuccessful && resp.body.isNotBlank()) {
                parseSyndicationJson(resp.body, sourceUrl, resolvedUrl, tweetId)
            } else {
                null
            }
        }.getOrNull()
        if (syndicationAttempt != null && (syndicationAttempt.streams.isNotEmpty() || syndicationAttempt.images.isNotEmpty())) {
            return syndicationAttempt
        }

        throw ParseException(
            message = "X / Twitter 推文解析失败或不包含视频/图片媒体",
            hint = "若在国内网络环境访问超时，请在「设置 -> 代理配置」中开启 HTTP/SOCKS5 代理；受保护/敏感推文可点击下方按钮网页登录获取 Cookie。",
            platform = Platform.X_TWITTER
        )
    }

    internal companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val statusIdRegex = Regex("""/(?:i/)?status/(\d+)""")
        private val resolutionRegex = Regex("""/vid/(?:avc1/)?(\d+)x(\d+)/""")

        internal val xMediaHeaders = mapOf(
            "User-Agent" to NetworkClientProvider.DESKTOP_CHROME_UA,
            "Referer" to "https://x.com/"
        )

        fun isDirectTwitterGifUrl(url: String): Boolean {
            val lower = url.lowercase()
            val path = lower.substringBefore("?")
            return (lower.contains("twimg.com/") && lower.contains("/tweet_video/")) ||
                (lower.contains("twimg.com/") && path.endsWith(".gif"))
        }

        fun deriveTweetVideoThumb(url: String): String? {
            if (url.contains("/tweet_video/", ignoreCase = true) && url.contains(".mp4", ignoreCase = true)) {
                return url
                    .replace("video.twimg.com/tweet_video/", "pbs.twimg.com/tweet_video_thumb/", ignoreCase = true)
                    .substringBefore("?")
                    .replace(Regex("""\.mp4$""", RegexOption.IGNORE_CASE), ".jpg")
            }
            return null
        }

        private fun buildDirectGifMedia(
            sourceUrl: String,
            resolvedUrl: String,
            mediaUrl: String
        ): ParsedMedia {
            val idSeed = mediaUrl.substringAfterLast('/').substringBefore('.').ifBlank {
                mediaUrl.hashCode().toString()
            }
            val isRealGif = mediaUrl.substringBefore("?").endsWith(".gif", ignoreCase = true)
            val thumbUrl = deriveTweetVideoThumb(mediaUrl)
            return ParsedMedia(
                id = "x_gif_$idSeed",
                platform = Platform.X_TWITTER,
                sourceUrl = sourceUrl,
                resolvedUrl = resolvedUrl,
                title = "X_GIF_$idSeed",
                author = "X User",
                coverUrl = thumbUrl,
                coverHeaders = xMediaHeaders,
                durationMs = 0L,
                mediaType = MediaType.GIF,
                streams = listOf(
                    VideoStream(
                        id = "x_direct_gif_$idSeed",
                        label = if (isRealGif) "GIF 动图" else "GIF MP4",
                        url = mediaUrl,
                        quality = if (isRealGif) "GIF" else "GIF MP4",
                        mimeType = if (isRealGif) "image/gif" else "video/mp4",
                        isGif = true,
                        watermarkFree = true,
                        headers = xMediaHeaders,
                        mediaIndex = 0,
                        thumbnailUrl = thumbUrl
                    )
                )
            )
        }

        fun extractTweetId(url: String): String? {
            return statusIdRegex.find(url)?.groupValues?.getOrNull(1)
        }

        /**
         * Matches Twitter Syndication token calculation:
         * ((Number(id) / 1e15) * Math.PI).toString(36).replace(/(0+|\.)/g, '')
         */
        fun computeSyndicationToken(tweetId: String): String {
            val numeric = tweetId.toDoubleOrNull() ?: return "x"
            val value = (numeric / 1e15) * PI
            val base36 = doubleToBase36(value)
            val cleaned = base36.replace(Regex("(0+|\\.)"), "")
            return cleaned.ifBlank { "x" }
        }

        private fun doubleToBase36(value: Double): String {
            val digits = "0123456789abcdefghijklmnopqrstuvwxyz"
            val intPart = value.toLong()
            var fracPart = value - intPart
            val sb = StringBuilder()
            sb.append(intPart.toString(36))
            sb.append('.')
            repeat(12) {
                fracPart *= 36.0
                val d = fracPart.toInt().coerceIn(0, 35)
                sb.append(digits[d])
                fracPart -= d
                if (fracPart <= 1e-12) return@repeat
            }
            return sb.toString()
        }

        fun parseResolutionFromUrl(url: String): Pair<Int, Int> {
            val match = resolutionRegex.find(url) ?: return 0 to 0
            val w = match.groupValues[1].toIntOrNull() ?: 0
            val h = match.groupValues[2].toIntOrNull() ?: 0
            return w to h
        }

        fun parseSyndicationJson(
            rawJson: String,
            sourceUrl: String,
            resolvedUrl: String,
            tweetId: String
        ): ParsedMedia? {
            val root = runCatching { json.parseToJsonElement(rawJson).asObj() }.getOrNull() ?: return null
            val text = root["text"].asStr()?.trim().orEmpty()
            val userObj = root["user"].asObj()
            val authorName = userObj?.get("name").asStr()
                ?: userObj?.get("screen_name").asStr()
                ?: "X User"
            val avatar = userObj?.get("profile_image_url_https").asStr()

            var result = extractSyndicationMedia(root, sourceUrl, resolvedUrl, tweetId, text, authorName, avatar)
            if (result == null) {
                val quoted = root["quoted_tweet"].asObj()
                if (quoted != null) {
                    val qText = text.ifBlank { quoted["text"].asStr()?.trim().orEmpty() }
                    result = extractSyndicationMedia(quoted, sourceUrl, resolvedUrl, tweetId, qText, authorName, avatar)
                }
            }
            return result
        }

        private fun extractSyndicationMedia(
            node: kotlinx.serialization.json.JsonObject,
            sourceUrl: String,
            resolvedUrl: String,
            tweetId: String,
            text: String,
            authorName: String,
            avatar: String?
        ): ParsedMedia? {
            val streams = mutableListOf<VideoStream>()
            val images = mutableListOf<ImageItem>()
            var coverUrl: String? = null
            var durationMs = 0L

            val mediaDetails = node["mediaDetails"].asArr()
            mediaDetails?.forEachIndexed { idx, elem ->
                val obj = elem.asObj() ?: return@forEachIndexed
                val type = obj["type"].asStr().orEmpty()
                val mediaThumb = obj["media_url_https"].asStr()
                if (coverUrl == null && !mediaThumb.isNullOrBlank()) coverUrl = mediaThumb

                when (type) {
                    "video", "animated_gif" -> {
                        val videoInfo = obj["video_info"].asObj()
                        val dur = videoInfo?.get("duration_millis").asLong() ?: 0L
                        if (dur > durationMs) durationMs = dur
                        val variants = videoInfo?.get("variants").asArr() ?: JsonArray(emptyList())
                        extractMp4Variants(variants, idx, type == "animated_gif", streams, thumbnailUrl = mediaThumb)
                    }
                    "photo" -> {
                        if (!mediaThumb.isNullOrBlank()) {
                            val origUrl = WatermarkSanitizer.sanitizeImageUrl(
                                Platform.X_TWITTER,
                                if (mediaThumb.contains("?")) mediaThumb else "$mediaThumb?format=jpg&name=orig"
                            )
                            val sizes = obj["original_info"].asObj()
                            images.add(
                                ImageItem(
                                    url = origUrl,
                                    width = sizes?.get("width").asInt() ?: 0,
                                    height = sizes?.get("height").asInt() ?: 0,
                                    headers = xMediaHeaders
                                )
                            )
                        }
                    }
                }
            }

            // Fallback: top-level video field used in some syndication responses
            if (streams.isEmpty()) {
                val videoObj = node["video"].asObj()
                val poster = videoObj?.get("poster").asStr()
                if (coverUrl == null && !poster.isNullOrBlank()) coverUrl = poster
                val dur = videoObj?.get("durationMs").asLong() ?: 0L
                if (dur > durationMs) durationMs = dur
                val variants = videoObj?.get("variants").asArr()
                if (variants != null) {
                    extractMp4Variants(variants, 0, false, streams, thumbnailUrl = poster)
                }
            }

            // Fallback: photos array
            if (images.isEmpty()) {
                node["photos"].asArr()?.forEach { elem ->
                    val obj = elem.asObj() ?: return@forEach
                    val pUrl = obj["url"].asStr()
                    if (!pUrl.isNullOrBlank()) {
                        val origUrl = WatermarkSanitizer.sanitizeImageUrl(Platform.X_TWITTER, pUrl)
                        if (coverUrl == null) coverUrl = origUrl
                        images.add(
                            ImageItem(
                                url = origUrl,
                                width = obj["width"].asInt() ?: 0,
                                height = obj["height"].asInt() ?: 0,
                                headers = xMediaHeaders
                            )
                        )
                    }
                }
            }

            val sortedStreams = streams
                .distinctBy { it.url }
                .sortedWith(
                    compareBy<VideoStream> { it.mediaIndex }
                        .thenByDescending { it.height }
                        .thenByDescending { it.bitrate }
                )

            if (sortedStreams.isEmpty() && images.isEmpty()) return null

            val mediaType = when {
                sortedStreams.isNotEmpty() && sortedStreams.all { it.isGif } -> MediaType.GIF
                sortedStreams.isNotEmpty() -> MediaType.VIDEO
                else -> MediaType.IMAGE_GALLERY
            }

            val cleanTitle = text.replace(Regex("""https://t\.co/\S+"""), "").trim()
                .ifBlank { "X_${authorName}_$tweetId" }

            return ParsedMedia(
                id = "x_$tweetId",
                platform = Platform.X_TWITTER,
                sourceUrl = sourceUrl,
                resolvedUrl = resolvedUrl,
                title = cleanTitle,
                author = authorName,
                authorAvatar = avatar,
                coverUrl = coverUrl,
                coverHeaders = xMediaHeaders,
                durationMs = durationMs,
                mediaType = mediaType,
                streams = sortedStreams,
                images = images
            )
        }

        private fun extractMp4Variants(
            variants: JsonArray,
            mediaIndex: Int,
            isGif: Boolean,
            out: MutableList<VideoStream>,
            thumbnailUrl: String? = null
        ) {
            variants.forEach { elem ->
                val v = elem.asObj() ?: return@forEach
                val contentType = v["content_type"].asStr() ?: v["type"].asStr().orEmpty()
                val url = v["url"].asStr() ?: v["src"].asStr().orEmpty()
                val isSupported = contentType.contains("mp4", ignoreCase = true) ||
                    contentType.contains("gif", ignoreCase = true) ||
                    url.contains(".mp4", ignoreCase = true) ||
                    url.contains(".gif", ignoreCase = true)
                if (!isSupported || url.isBlank()) return@forEach

                val isItemGif = isGif ||
                    url.contains("/tweet_video/", ignoreCase = true) ||
                    contentType.contains("gif", ignoreCase = true) ||
                    url.substringBefore("?").endsWith(".gif", ignoreCase = true)
                val bitrate = v["bitrate"].asLong() ?: 0L
                val (w, h) = parseResolutionFromUrl(url)
                val qualityText = when {
                    isItemGif -> "GIF MP4"
                    h > 0 -> "${h}p"
                    bitrate > 0 -> "${bitrate / 1000} kbps"
                    else -> "MP4"
                }
                val prefix = if (mediaIndex > 0) "视频${mediaIndex + 1} · " else ""
                val resSuffix = if (w > 0 && h > 0) " (${w}×${h})" else ""
                val mime = if (url.substringBefore("?").endsWith(".gif", ignoreCase = true)) "image/gif" else "video/mp4"
                val itemThumb = thumbnailUrl?.takeIf { it.isNotBlank() } ?: deriveTweetVideoThumb(url)
                out.add(
                    VideoStream(
                        id = "x_${mediaIndex}_${h}_${bitrate}",
                        label = "$prefix$qualityText$resSuffix",
                        url = url,
                        quality = qualityText,
                        mimeType = mime,
                        bitrate = bitrate,
                        width = w,
                        height = h,
                        isGif = isItemGif,
                        watermarkFree = true,
                        headers = xMediaHeaders,
                        mediaIndex = mediaIndex,
                        thumbnailUrl = itemThumb
                    )
                )
            }
        }

        fun parseVxTwitterJson(
            rawJson: String,
            sourceUrl: String,
            resolvedUrl: String,
            tweetId: String
        ): ParsedMedia? {
            val root = runCatching { json.parseToJsonElement(rawJson).asObj() }.getOrNull() ?: return null
            val text = root["text"].asStr()?.trim().orEmpty()
            val author = root["user_name"].asStr() ?: root["user_screen_name"].asStr() ?: "X User"
            val avatar = root["user_profile_image_url"].asStr()

            var parsed = extractVxMedia(root, sourceUrl, resolvedUrl, tweetId, text, author, avatar)
            if (parsed == null) {
                val qrt = root["qrt"].asObj()
                if (qrt != null) {
                    val qText = text.ifBlank { qrt["text"].asStr()?.trim().orEmpty() }
                    parsed = extractVxMedia(qrt, sourceUrl, resolvedUrl, tweetId, qText, author, avatar)
                }
            }
            return parsed
        }

        private fun extractVxMedia(
            node: kotlinx.serialization.json.JsonObject,
            sourceUrl: String,
            resolvedUrl: String,
            tweetId: String,
            text: String,
            author: String,
            avatar: String?
        ): ParsedMedia? {
            val streams = mutableListOf<VideoStream>()
            val images = mutableListOf<ImageItem>()
            var coverUrl: String? = null
            var durationMs = 0L

            val mediaExt = node["media_extended"].asArr() ?: JsonArray(emptyList())
            mediaExt.forEachIndexed { idx, elem ->
                val obj = elem.asObj() ?: return@forEachIndexed
                val type = obj["type"].asStr().orEmpty()
                val url = obj["url"].asStr().orEmpty()
                val thumb = obj["thumbnail_url"].asStr()
                if (coverUrl == null && !thumb.isNullOrBlank()) coverUrl = thumb
                val sizeObj = obj["size"].asObj()
                val w = sizeObj?.get("width").asInt() ?: 0
                val h = sizeObj?.get("height").asInt() ?: 0
                val isGifItem = type.equals("gif", ignoreCase = true) ||
                    url.contains("/tweet_video/", ignoreCase = true) ||
                    url.substringBefore("?").endsWith(".gif", ignoreCase = true)

                when {
                    type.equals("video", ignoreCase = true) || isGifItem -> {
                        val dur = obj["duration_millis"].asLong() ?: 0L
                        if (dur > durationMs) durationMs = dur
                        if (url.isNotBlank()) {
                            val quality = when {
                                isGifItem -> "GIF MP4"
                                h > 0 -> "${h}p"
                                else -> "高清 MP4"
                            }
                            val mime = if (url.substringBefore("?").endsWith(".gif", ignoreCase = true)) "image/gif" else "video/mp4"
                            val itemThumb = thumb?.takeIf { it.isNotBlank() } ?: deriveTweetVideoThumb(url)
                            streams.add(
                                VideoStream(
                                    id = "vx_${idx}_${h}",
                                    label = if (idx > 0) "视频${idx + 1} · $quality" else quality,
                                    url = url,
                                    quality = quality,
                                    mimeType = mime,
                                    width = w,
                                    height = h,
                                    isGif = isGifItem,
                                    watermarkFree = true,
                                    headers = xMediaHeaders,
                                    mediaIndex = idx,
                                    thumbnailUrl = itemThumb
                                )
                            )
                        }
                    }
                    type.equals("image", ignoreCase = true) || type.equals("photo", ignoreCase = true) -> {
                        if (url.isNotBlank()) {
                            val origUrl = WatermarkSanitizer.sanitizeImageUrl(Platform.X_TWITTER, url)
                            images.add(ImageItem(url = origUrl, width = w, height = h, headers = xMediaHeaders))
                        }
                    }
                }
            }

            val sortedStreams = streams
                .distinctBy { it.url }
                .sortedWith(
                    compareBy<VideoStream> { it.mediaIndex }
                        .thenByDescending { it.height }
                        .thenByDescending { it.bitrate }
                )

            if (sortedStreams.isEmpty() && images.isEmpty()) return null
            val mediaType = when {
                sortedStreams.isNotEmpty() && sortedStreams.all { it.isGif } -> MediaType.GIF
                sortedStreams.isNotEmpty() -> MediaType.VIDEO
                else -> MediaType.IMAGE_GALLERY
            }

            return ParsedMedia(
                id = "x_$tweetId",
                platform = Platform.X_TWITTER,
                sourceUrl = sourceUrl,
                resolvedUrl = resolvedUrl,
                title = text.ifBlank { "X_${author}_$tweetId" },
                author = author,
                authorAvatar = avatar,
                coverUrl = coverUrl ?: images.firstOrNull()?.url,
                coverHeaders = xMediaHeaders,
                durationMs = durationMs,
                mediaType = mediaType,
                streams = sortedStreams,
                images = images
            )
        }

        fun parseFxTwitterJson(
            rawJson: String,
            sourceUrl: String,
            resolvedUrl: String,
            tweetId: String
        ): ParsedMedia? {
            val root = runCatching { json.parseToJsonElement(rawJson).asObj() }.getOrNull() ?: return null
            val tweet = root["tweet"].asObj() ?: return null
            val text = tweet["text"].asStr()?.trim().orEmpty()
            val authorObj = tweet["author"].asObj()
            val author = authorObj?.get("name").asStr() ?: "X User"
            val avatar = authorObj?.get("avatar_url").asStr()

            val primaryMedia = tweet["media"].asObj()
            val quoteObj = tweet["quote"].asObj()
            val quoteMedia = quoteObj?.get("media").asObj()

            val parsedPrimary = primaryMedia?.let {
                extractFxMedia(it, sourceUrl, resolvedUrl, tweetId, text, author, avatar)
            }
            if (parsedPrimary != null) return parsedPrimary

            if (quoteMedia != null) {
                val qText = text.ifBlank { quoteObj?.get("text").asStr()?.trim().orEmpty() }
                return extractFxMedia(quoteMedia, sourceUrl, resolvedUrl, tweetId, qText, author, avatar)
            }
            return null
        }

        private fun extractFxMedia(
            mediaObj: kotlinx.serialization.json.JsonObject,
            sourceUrl: String,
            resolvedUrl: String,
            tweetId: String,
            text: String,
            author: String,
            avatar: String?
        ): ParsedMedia? {
            val streams = mutableListOf<VideoStream>()
            val images = mutableListOf<ImageItem>()
            var coverUrl: String? = null
            var durationMs = 0L

            val seenVideoKeys = mutableSetOf<String>()
            fun fxVideoDedupKey(obj: kotlinx.serialization.json.JsonObject): String? {
                return obj["id"].asStr()?.takeIf { it.isNotBlank() }
                    ?: obj["url"].asStr()?.takeIf { it.isNotBlank() }
                    ?: obj["formats"].asArr()?.firstOrNull()?.asObj()?.get("url").asStr()?.takeIf { it.isNotBlank() }
                    ?: obj["thumbnail_url"].asStr()?.takeIf { it.isNotBlank() }
            }
            val videoElems = buildList {
                mediaObj["videos"].asArr()?.forEach { elem ->
                    val obj = elem.asObj() ?: return@forEach
                    val key = fxVideoDedupKey(obj)
                    if (key == null || seenVideoKeys.add(key)) {
                        add(elem)
                    }
                }
                mediaObj["all"].asArr()?.forEach { elem ->
                    val obj = elem.asObj() ?: return@forEach
                    val t = obj["type"].asStr().orEmpty()
                    if (t.equals("video", ignoreCase = true) || t.equals("gif", ignoreCase = true)) {
                        val key = fxVideoDedupKey(obj)
                        if (key == null || seenVideoKeys.add(key)) {
                            add(elem)
                        }
                    }
                }
            }

            videoElems.forEachIndexed { idx, elem ->
                val v = elem.asObj() ?: return@forEachIndexed
                val vType = v["type"].asStr().orEmpty()
                val rawDirectUrl = v["url"].asStr().orEmpty()
                val vW = v["width"].asInt() ?: 0
                val vH = v["height"].asInt() ?: 0
                val isGifItem = vType.equals("gif", ignoreCase = true) ||
                    rawDirectUrl.contains("/tweet_video/", ignoreCase = true) ||
                    rawDirectUrl.substringBefore("?").endsWith(".gif", ignoreCase = true)

                val thumb = v["thumbnail_url"].asStr()
                val itemThumb = thumb?.takeIf { it.isNotBlank() } ?: deriveTweetVideoThumb(rawDirectUrl)
                if (coverUrl == null && !itemThumb.isNullOrBlank()) coverUrl = itemThumb
                val dur = ((v["duration"].asDouble() ?: v["duration"].asStr()?.toDoubleOrNull() ?: 0.0) * 1000).toLong()
                if (dur > durationMs) durationMs = dur

                val beforeCount = streams.size
                val formats = v["formats"].asArr()
                if (formats != null && formats.isNotEmpty()) {
                    formats.forEach { fElem ->
                        val f = fElem.asObj() ?: return@forEach
                        val url = f["url"].asStr().orEmpty()
                        val container = f["container"].asStr().orEmpty()
                        val isSupported = container.isBlank() ||
                            container.contains("mp4", ignoreCase = true) ||
                            container.contains("gif", ignoreCase = true) ||
                            url.contains(".mp4", ignoreCase = true) ||
                            url.contains(".gif", ignoreCase = true)
                        if (url.isBlank() || !isSupported) return@forEach
                        val bitrate = f["bitrate"].asLong() ?: 0L
                        val (pw, ph) = parseResolutionFromUrl(url)
                        val w = if (pw > 0) pw else vW
                        val h = if (ph > 0) ph else vH
                        val isFmtGif = isGifItem ||
                            container.contains("gif", ignoreCase = true) ||
                            url.contains("/tweet_video/", ignoreCase = true) ||
                            url.substringBefore("?").endsWith(".gif", ignoreCase = true)
                        val quality = if (isFmtGif) "GIF 动图" else if (h > 0) "${h}p" else "MP4"
                        val mime = if (url.substringBefore("?").endsWith(".gif", ignoreCase = true)) "image/gif" else "video/mp4"
                        streams.add(
                            VideoStream(
                                id = "fx_${idx}_${h}_$bitrate",
                                label = if (idx > 0) "视频${idx + 1} · $quality" else quality,
                                url = url,
                                quality = quality,
                                mimeType = mime,
                                bitrate = bitrate,
                                width = w,
                                height = h,
                                isGif = isFmtGif,
                                watermarkFree = true,
                                headers = xMediaHeaders,
                                mediaIndex = idx,
                                thumbnailUrl = itemThumb ?: deriveTweetVideoThumb(url)
                            )
                        )
                    }
                }

                if (streams.size == beforeCount) {
                    val variants = v["variants"].asArr()
                    if (variants != null && variants.isNotEmpty()) {
                        extractMp4Variants(variants, idx, isGifItem, streams, thumbnailUrl = itemThumb)
                    }
                }

                if (streams.size == beforeCount && rawDirectUrl.isNotBlank()) {
                    val quality = if (isGifItem) "GIF 动图" else if (vH > 0) "${vH}p" else "高清 MP4"
                    val mime = if (rawDirectUrl.substringBefore("?").endsWith(".gif", ignoreCase = true)) "image/gif" else "video/mp4"
                    streams.add(
                        VideoStream(
                            id = "fx_direct_$idx",
                            label = if (idx > 0) "视频${idx + 1} · $quality" else quality,
                            url = rawDirectUrl,
                            quality = quality,
                            mimeType = mime,
                            width = vW,
                            height = vH,
                            isGif = isGifItem,
                            watermarkFree = true,
                            headers = xMediaHeaders,
                            mediaIndex = idx,
                            thumbnailUrl = itemThumb
                        )
                    )
                }
            }

            mediaObj["photos"].asArr()?.forEachIndexed { idx, elem ->
                val p = elem.asObj() ?: return@forEachIndexed
                val pType = p["type"].asStr().orEmpty()
                val transcodeUrl = p["transcode_url"].asStr().orEmpty()
                val rawPhotoUrl = p["url"].asStr().orEmpty()
                val w = p["width"].asInt() ?: 0
                val h = p["height"].asInt() ?: 0
                val isGifPhoto = pType.equals("gif", ignoreCase = true) ||
                    transcodeUrl.isNotBlank() ||
                    rawPhotoUrl.substringBefore("?").endsWith(".gif", ignoreCase = true)
                if (isGifPhoto) {
                    val gifUrl = transcodeUrl.ifBlank { rawPhotoUrl }
                    if (gifUrl.isNotBlank()) {
                        val photoThumb = rawPhotoUrl.takeIf { it.isNotBlank() && it != gifUrl }
                            ?: deriveTweetVideoThumb(gifUrl)
                        if (coverUrl == null && !photoThumb.isNullOrBlank()) {
                            coverUrl = photoThumb
                        }
                        val isRealGif = gifUrl.substringBefore("?").endsWith(".gif", ignoreCase = true)
                        val photoMediaIdx = videoElems.size + idx
                        streams.add(
                            VideoStream(
                                id = "fx_photo_gif_$idx",
                                label = if (photoMediaIdx > 0) "视频${photoMediaIdx + 1} · GIF 动图" else "GIF 动图",
                                url = gifUrl,
                                quality = if (isRealGif) "GIF" else "GIF 动图",
                                mimeType = if (isRealGif) "image/gif" else "video/mp4",
                                width = w,
                                height = h,
                                isGif = true,
                                watermarkFree = true,
                                headers = xMediaHeaders,
                                mediaIndex = photoMediaIdx,
                                thumbnailUrl = photoThumb
                            )
                        )
                    }
                } else if (rawPhotoUrl.isNotBlank()) {
                    val url = WatermarkSanitizer.sanitizeImageUrl(Platform.X_TWITTER, rawPhotoUrl)
                    if (coverUrl == null) coverUrl = url
                    images.add(
                        ImageItem(
                            url = url,
                            width = w,
                            height = h,
                            headers = xMediaHeaders
                        )
                    )
                }
            }

            val sorted = streams.distinctBy { it.url }
                .sortedWith(
                    compareBy<VideoStream> { it.mediaIndex }
                        .thenByDescending { it.height }
                        .thenByDescending { it.bitrate }
                )

            if (sorted.isEmpty() && images.isEmpty()) return null
            val mediaType = when {
                sorted.isNotEmpty() && sorted.all { it.isGif } -> MediaType.GIF
                sorted.isNotEmpty() -> MediaType.VIDEO
                else -> MediaType.IMAGE_GALLERY
            }
            return ParsedMedia(
                id = "x_$tweetId",
                platform = Platform.X_TWITTER,
                sourceUrl = sourceUrl,
                resolvedUrl = resolvedUrl,
                title = text.ifBlank { "X_${author}_$tweetId" },
                author = author,
                authorAvatar = avatar,
                coverUrl = coverUrl,
                coverHeaders = xMediaHeaders,
                durationMs = durationMs,
                mediaType = mediaType,
                streams = sorted,
                images = images
            )
        }
    }
}
