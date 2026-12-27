package com.snsvideo.app.parser

import com.snsvideo.app.model.AppSettings
import com.snsvideo.app.model.ImageItem
import com.snsvideo.app.model.MediaType
import com.snsvideo.app.model.ParseException
import com.snsvideo.app.model.ParseStep
import com.snsvideo.app.model.ParsedMedia
import com.snsvideo.app.model.Platform
import com.snsvideo.app.model.VideoStream
import com.snsvideo.app.network.CookieUtils
import com.snsvideo.app.network.NetworkClientProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

class XiaohongshuParser(
    private val network: NetworkClientProvider
) : PlatformParser {

    override val platform: Platform = Platform.XIAOHONGSHU

    override fun canHandle(url: String): Boolean = PlatformDetector.detect(url) == Platform.XIAOHONGSHU

    override suspend fun parse(
        sourceUrl: String,
        resolvedUrl: String,
        visitedUrls: List<String>,
        redirectCookies: Map<String, String>,
        settings: AppSettings,
        onProgress: (ParseStep) -> Unit
    ): ParsedMedia {
        val userCookie = network.getCookieFor(Platform.XIAOHONGSHU, settings)
        val mergedCookie = CookieUtils.mergeCookieMap(userCookie, redirectCookies).ifBlank { null }

        val targetUrl = resolvedUrl.replace("xhs.com/", "xhslink.com/")
        val noteId = extractNoteId(targetUrl)
            ?: visitedUrls.firstNotNullOfOrNull { extractNoteId(it) }
            ?: extractNoteId(sourceUrl)

        val uaAttempts = listOf(
            NetworkClientProvider.DESKTOP_CHROME_UA,
            "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36",
            NetworkClientProvider.MOBILE_SAFARI_UA
        )

        var lastHtml = ""
        for ((idx, ua) in uaAttempts.withIndex()) {
            onProgress(
                ParseStep(
                    message = if (idx == 0) "正在拉取小红书笔记数据…" else "正在切换 UA 重试小红书 (${idx + 1}/${uaAttempts.size})…",
                    progress = 0.38f + idx * 0.14f
                )
            )
            val headers = buildMap {
                put("User-Agent", ua)
                put("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                put("Accept-Language", "zh-CN,zh;q=0.9")
                put("Referer", "https://www.xiaohongshu.com/")
                mergedCookie?.let { put("Cookie", it) }
            }
            val resp = runCatching { network.getString(targetUrl, settings, headers) }.getOrNull()
            if (resp != null && resp.isSuccessful && resp.body.isNotBlank()) {
                lastHtml = resp.body
                val parsed = parseNoteHtml(resp.body, sourceUrl, targetUrl, noteId)
                if (parsed != null) return parsed
            }
        }

        // Advanced strategy: extract xsec_token and retry discovery/item endpoint
        val token = extractXsecToken(targetUrl)
            ?: visitedUrls.firstNotNullOfOrNull { extractXsecToken(it) }
            ?: extractXsecToken(lastHtml)
        if (!noteId.isNullOrBlank() && !token.isNullOrBlank()) {
            onProgress(ParseStep("正在使用 xsec_token 重试小红书…", 0.78f))
            val apiUrl =
                "https://www.xiaohongshu.com/discovery/item/$noteId?app_platform=android&ignoreEngage=true&app_version=8.69.5&share_from_user_hidden=true&xsec_source=app_share&type=video&xsec_token=$token"
            val headers = buildMap {
                put("User-Agent", NetworkClientProvider.MOBILE_ANDROID_UA)
                put("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                put("Accept-Language", "zh-CN,zh;q=0.9")
                mergedCookie?.let { put("Cookie", it) }
            }
            val resp = runCatching { network.getString(apiUrl, settings, headers) }.getOrNull()
            if (resp != null && resp.isSuccessful && resp.body.isNotBlank()) {
                val parsed = parseNoteHtml(resp.body, sourceUrl, apiUrl, noteId)
                if (parsed != null) return parsed
            }
        }

        throw ParseException(
            message = "未解析到小红书视频或图集内容",
            hint = "小红书部分链接需要网页版 Cookie 或包含 xsec_token 的完整分享链接；可点击「网页登录获取 Cookie」或「用公益 API 重试」。",
            platform = Platform.XIAOHONGSHU
        )
    }

    internal companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val noteIdRegex = Regex("""/(?:discovery/item|explore|item|notes?)/([0-9a-zA-Z]+)""")
        private val xsecTokenQueryRegex = Regex("""[?&]xsec_token=([^&]+)""")
        private val xsecTokenJsonRegex = Regex(""""xsec_token"\s*:\s*"([^"]+)"""")
        private val ossSgRegex = Regex("""/oss-sg/([a-zA-Z0-9_]+)/([a-zA-Z0-9]+)!""")
        private val dirBangRegex = Regex("""/([a-zA-Z0-9_]+)/([a-zA-Z0-9]+)!""")
        private val knownDirRegex = Regex("""(notes_pre_post|spectrum|notes_uhdr)/([a-zA-Z0-9]+)""")
        private val singleBangRegex = Regex("""/([a-zA-Z0-9]+)!""")

        fun extractNoteId(url: String): String? = noteIdRegex.find(url)?.groupValues?.getOrNull(1)

        fun extractXsecToken(text: String): String? {
            if (text.isBlank()) return null
            return xsecTokenQueryRegex.find(text)?.groupValues?.getOrNull(1)
                ?: xsecTokenJsonRegex.find(text)?.groupValues?.getOrNull(1)
        }

        /**
         * Strips Xiaohongshu watermark/resize suffixes (`!...`) and returns a clean high-res URL.
         */
        fun cleanXhsImageUrl(rawUrl: String): String {
            val url = rawUrl.trim().replaceFirst("http://", "https://")
            if (url.isBlank()) return ""
            ossSgRegex.find(url)?.let { m ->
                val dir = m.groupValues[1]
                if (!dir.matches(Regex("^[a-f0-9]{32}$")) && dir.toLongOrNull() == null) {
                    return "https://sns-img-hw.xhscdn.com/oss-sg/$dir/${m.groupValues[2]}?imageView2/2/w/0/format/jpg"
                }
            }
            dirBangRegex.find(url)?.let { m ->
                val dir = m.groupValues[1]
                if (!dir.matches(Regex("^[a-f0-9]{32}$")) && dir.toLongOrNull() == null) {
                    return "https://sns-img-hw.xhscdn.com/$dir/${m.groupValues[2]}?imageView2/2/w/0/format/jpg"
                }
            }
            knownDirRegex.find(url)?.let { m ->
                return "https://sns-img-hw.xhscdn.com/${m.groupValues[1]}/${m.groupValues[2]}?imageView2/2/w/0/format/jpg"
            }
            singleBangRegex.find(url)?.let { m ->
                return "https://ci.xiaohongshu.com/${m.groupValues[1]}?imageView2/2/w/0/format/jpg"
            }
            return url
        }

        fun parseNoteHtml(
            html: String,
            sourceUrl: String,
            resolvedUrl: String,
            expectedId: String? = null
        ): ParsedMedia? {
            val rawState = JsonExtractionUtils.extractBalancedJson(html, "window.__INITIAL_STATE__")
                ?: return null
            val sanitized = rawState
                .replace(Regex(""":\s*undefined\b"""), ":null")
                .replace(Regex(""",\s*undefined\b"""), ",null")
            val root = runCatching { json.parseToJsonElement(sanitized).asObj() }.getOrNull() ?: return null

            // Path 1: note.noteDetailMap[id].note
            val detailMap = root["note"].asObj()?.get("noteDetailMap").asObj()
            var noteObj: JsonObject? = if (detailMap != null) {
                (if (!expectedId.isNullOrBlank()) detailMap[expectedId].asObj()?.get("note").asObj() else null)
                    ?: detailMap.values.firstNotNullOfOrNull { it.asObj()?.get("note").asObj() }
            } else null

            // Path 2: noteData.data.noteData (mobile SSR format)
            if (noteObj == null) {
                noteObj = root["noteData"].asObj()?.get("data").asObj()?.get("noteData").asObj()
            }

            // Path 3: recursive fallback
            if (noteObj == null) {
                noteObj = findNoteObject(root)
            }
            if (noteObj == null) return null

            val noteId = noteObj["noteId"].asStr()
                ?: expectedId
                ?: extractNoteId(resolvedUrl)
                ?: "xhs_${System.currentTimeMillis()}"
            val title = noteObj["title"].asStr()?.trim().orEmpty()
                .ifBlank { noteObj["desc"].asStr()?.trim().orEmpty() }
                .ifBlank { "小红书_$noteId" }
            val userObj = noteObj["user"].asObj()
            val author = userObj?.get("nickname").asStr()
                ?: userObj?.get("nickName").asStr()
                ?: "小红书用户"
            val avatar = userObj?.get("avatar").asStr()?.replaceFirst("http://", "https://")

            val streamHeaders = mapOf(
                "User-Agent" to NetworkClientProvider.DESKTOP_CHROME_UA,
                "Referer" to "https://www.xiaohongshu.com/"
            )

            // Video streams: prioritize h265 then h264, sorted by bitrate descending
            val streams = mutableListOf<VideoStream>()
            val videoObj = noteObj["video"].asObj()
            val mediaStreamObj = videoObj?.get("media").asObj()?.get("stream").asObj()
            listOf("h265" to "H.265", "h264" to "H.264").forEach { (codecKey, codecLabel) ->
                val list = mediaStreamObj?.get(codecKey).asArr() ?: return@forEach
                list.forEachIndexed { idx, elem ->
                    val obj = elem.asObj() ?: return@forEachIndexed
                    val masterUrl = obj["masterUrl"].asStr().orEmpty()
                    if (masterUrl.isNotBlank()) {
                        val w = obj["width"].asInt() ?: 0
                        val h = obj["height"].asInt() ?: 0
                        val size = obj["size"].asLong()
                        val bitrate = obj["avgBitrate"].asLong() ?: obj["videoBitrate"].asLong() ?: 0L
                        val quality = if (h > 0) "${h}p" else codecLabel
                        streams.add(
                            VideoStream(
                                id = "xhs_${codecKey}_$idx",
                                label = "$quality $codecLabel 无水印",
                                url = masterUrl.replaceFirst("http://", "https://"),
                                quality = quality,
                                bitrate = bitrate,
                                width = w,
                                height = h,
                                sizeBytes = size,
                                watermarkFree = true,
                                headers = streamHeaders
                            )
                        )
                    }
                }
            }

            if (streams.isEmpty()) {
                val originKey = videoObj?.get("consumer").asObj()
                    ?.get("originVideoKey").asStr()
                if (!originKey.isNullOrBlank()) {
                    streams.add(
                        VideoStream(
                            id = "xhs_origin",
                            label = "原画无水印",
                            url = "https://sns-video-bd.xhscdn.com/$originKey",
                            quality = "原画",
                            watermarkFree = true,
                            headers = streamHeaders
                        )
                    )
                }
            }

            // Images + Live Photo videos inside imageList
            val images = mutableListOf<ImageItem>()
            noteObj["imageList"].asArr()?.forEachIndexed { idx, elem ->
                val obj = elem.asObj() ?: return@forEachIndexed
                val rawImg = obj["urlDefault"].asStr()
                    ?: obj["urlPre"].asStr()
                    ?: obj["url"].asStr()
                    ?: obj["infoList"].asArr()?.lastOrNull().asObj()?.get("url").asStr()
                val liveStreamObj = obj["stream"].asObj()
                val liveVideoUrl = (liveStreamObj?.get("h264").asArr()?.firstOrNull().asObj()?.get("masterUrl").asStr()
                    ?: liveStreamObj?.get("h265").asArr()?.firstOrNull().asObj()?.get("masterUrl").asStr())
                    ?.takeIf { it.isNotBlank() }
                    ?.replaceFirst("http://", "https://")
                if (!rawImg.isNullOrBlank()) {
                    images.add(
                        ImageItem(
                            url = cleanXhsImageUrl(rawImg),
                            width = obj["width"].asInt() ?: 0,
                            height = obj["height"].asInt() ?: 0,
                            headers = streamHeaders,
                            liveVideoUrl = liveVideoUrl,
                            liveVideoHeaders = if (liveVideoUrl != null) streamHeaders else emptyMap()
                        )
                    )
                }
                if (!liveVideoUrl.isNullOrBlank()) {
                    streams.add(
                        VideoStream(
                            id = "xhs_live_$idx",
                            label = "实况视频 ${idx + 1}",
                            url = liveVideoUrl,
                            quality = "Live",
                            watermarkFree = true,
                            headers = streamHeaders
                        )
                    )
                }
            }

            val noteType = noteObj["type"].asStr().orEmpty()
            val coverUrl = images.firstOrNull()?.url
                ?: videoObj?.get("image").asObj()?.get("thumbnailFileid").asStr()
                    ?.takeIf { it.isNotBlank() }
                    ?.let { "https://sns-img-hw.xhscdn.com/$it" }
                ?: noteObj["cover"].asObj()?.get("url").asStr()?.let { cleanXhsImageUrl(it) }

            val sortedStreams = streams.distinctBy { it.url }
                .sortedWith(compareByDescending<VideoStream> { it.height }.thenByDescending { it.bitrate })

            if (sortedStreams.isEmpty() && images.isEmpty()) return null

            val isVideoNote = noteType == "video" || (sortedStreams.any { !it.id.startsWith("xhs_live_") })
            return ParsedMedia(
                id = "xhs_$noteId",
                platform = Platform.XIAOHONGSHU,
                sourceUrl = sourceUrl,
                resolvedUrl = resolvedUrl,
                title = title,
                author = author,
                authorAvatar = avatar,
                coverUrl = coverUrl,
                coverHeaders = streamHeaders,
                mediaType = if (isVideoNote) MediaType.VIDEO else MediaType.IMAGE_GALLERY,
                streams = sortedStreams,
                images = images
            )
        }

        private fun findNoteObject(element: JsonElement): JsonObject? {
            when (element) {
                is JsonObject -> {
                    val note = element["note"].asObj()
                    if (note != null && (note.containsKey("video") || note.containsKey("imageList"))) {
                        return note
                    }
                    if (element.containsKey("imageList") && (element.containsKey("title") || element.containsKey("desc") || element.containsKey("video"))) {
                        return element
                    }
                    for ((_, value) in element) {
                        val found = findNoteObject(value)
                        if (found != null) return found
                    }
                }
                is JsonArray -> {
                    for (item in element) {
                        val found = findNoteObject(item)
                        if (found != null) return found
                    }
                }
                else -> Unit
            }
            return null
        }
    }
}
