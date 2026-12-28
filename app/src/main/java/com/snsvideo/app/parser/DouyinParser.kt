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
import com.snsvideo.app.network.GuestSessionManager
import com.snsvideo.app.network.NetworkClientProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.net.URLDecoder

class DouyinParser(
    private val network: NetworkClientProvider,
    private val guestSessions: GuestSessionManager
) : PlatformParser {

    override val platform: Platform = Platform.DOUYIN

    override fun canHandle(url: String): Boolean = PlatformDetector.detect(url) == Platform.DOUYIN

    override suspend fun parse(
        sourceUrl: String,
        resolvedUrl: String,
        visitedUrls: List<String>,
        redirectCookies: Map<String, String>,
        settings: AppSettings,
        onProgress: (ParseStep) -> Unit
    ): ParsedMedia {
        val awemeId = extractAwemeId(resolvedUrl)
            ?: visitedUrls.firstNotNullOfOrNull { extractAwemeId(it) }
            ?: extractAwemeId(sourceUrl)
            ?: throw ParseException(
                message = "未在链接中识别到抖音作品 ID",
                hint = "请粘贴抖音 App 复制的完整分享口令或 v.douyin.com 短链",
                platform = Platform.DOUYIN
            )

        val userCookie = network.getCookieFor(Platform.DOUYIN, settings)
        val guestCookie = if (userCookie == null || !userCookie.contains("ttwid=")) {
            guestSessions.getOrFetchGuestCookie(Platform.DOUYIN, settings)
        } else null
        val mergedCookie = CookieUtils.mergeCookieMap(
            CookieUtils.mergeCookies(guestCookie, userCookie),
            redirectCookies
        ).ifBlank { null }

        // Strategy 1: Zero-cookie amemv detail API (live-verified HTTP 200)
        onProgress(ParseStep("正在调用抖音免登录详情接口…", 0.35f))
        val amemvUrl =
            "https://api.amemv.com/aweme/v1/aweme/detail/?aweme_id=$awemeId&aid=6383&device_platform=web&version_code=190500&version_name=19.5.0"
        val amemvHeaders = mapOf(
            "User-Agent" to AMEMV_MOBILE_UA,
            "Accept" to "application/json, text/plain, */*"
        )
        val amemvAttempt = runCatching {
            val resp = network.getString(amemvUrl, settings, amemvHeaders)
            if (resp.isSuccessful && resp.body.isNotBlank()) {
                parseAwemeDetailJson(resp.body, sourceUrl, resolvedUrl, awemeId, settings.preferNoWatermark)
            } else {
                null
            }
        }.getOrNull()

        if (amemvAttempt != null) {
            onProgress(ParseStep("正在提取原画无水印直链…", 0.78f))
            val resolvedStreams = amemvAttempt.streams.mapIndexed { idx, stream ->
                if (!stream.isAudioOnly && idx < 2) {
                    val finalUrl = resolvePlayUrl(stream.url, settings, mergedCookie)
                    stream.copy(url = finalUrl)
                } else {
                    stream
                }
            }
            return amemvAttempt.copy(streams = resolvedStreams)
        }

        val mobileHeaders = buildMap {
            put("User-Agent", NetworkClientProvider.MOBILE_SAFARI_UA)
            put("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            put("Accept-Language", "zh-CN,zh;q=0.9")
            mergedCookie?.let { put("Cookie", it) }
        }

        // Strategy 2: Mobile share HTML (_ROUTER_DATA / RENDER_DATA)
        onProgress(ParseStep("正在拉取抖音分享页数据…", 0.52f))
        val shareUrl = "https://www.iesdouyin.com/share/video/$awemeId/"
        val htmlAttempt = runCatching {
            val resp = network.getString(shareUrl, settings, mobileHeaders)
            if (resp.isSuccessful && resp.body.isNotBlank()) {
                parseShareHtml(resp.body, sourceUrl, resolvedUrl, awemeId, settings.preferNoWatermark)
            } else {
                null
            }
        }.getOrNull()

        if (htmlAttempt != null) {
            onProgress(ParseStep("正在提取无水印直链…", 0.78f))
            val resolvedStreams = htmlAttempt.streams.mapIndexed { idx, stream ->
                if (!stream.isAudioOnly && idx < 2) {
                    val finalUrl = resolvePlayUrl(stream.url, settings, mergedCookie)
                    stream.copy(url = finalUrl)
                } else {
                    stream
                }
            }
            return htmlAttempt.copy(streams = resolvedStreams)
        }

        // Strategy 3: Web detail API (works best when user provides Douyin Cookie)
        if (!mergedCookie.isNullOrBlank()) {
            onProgress(ParseStep("尝试使用 Cookie 请求抖音详情接口…", 0.68f))
            val apiUrl = "https://www.douyin.com/aweme/v1/web/aweme/detail/?aweme_id=$awemeId"
            val apiHeaders = mapOf(
                "User-Agent" to NetworkClientProvider.DESKTOP_CHROME_UA,
                "Referer" to "https://www.douyin.com/",
                "Cookie" to mergedCookie
            )
            val apiAttempt = runCatching {
                val resp = network.getString(apiUrl, settings, apiHeaders)
                if (resp.isSuccessful && resp.body.isNotBlank()) {
                    parseAwemeDetailJson(resp.body, sourceUrl, resolvedUrl, awemeId, settings.preferNoWatermark)
                } else {
                    null
                }
            }.getOrNull()
            if (apiAttempt != null) return apiAttempt
        }

        throw ParseException(
            message = "抖音作品解析失败，可能触发了风控校验或作品已被删除",
            hint = "可点击下方「用公益 API 重试」，或通过网页登录自动捕获抖音 Cookie。",
            platform = Platform.DOUYIN
        )
    }

    private suspend fun resolvePlayUrl(url: String, settings: AppSettings, cookie: String?): String {
        val headers = buildMap {
            put("User-Agent", NetworkClientProvider.DESKTOP_CHROME_UA)
            cookie?.let { put("Cookie", it) }
        }
        return runCatching {
            val result = network.resolveRedirects(url, settings, headers, maxHops = 3)
            result.finalUrl.ifBlank { url }
        }.getOrDefault(url)
    }

    internal companion object {
        private const val AMEMV_MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 13; 2210132C Build/TKQ1.220829.002) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/123.0.0.0 Mobile Safari/537.36"
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val awemeIdRegex = Regex("""/(?:share/)?(?:video|note|slides)/(\d+)""")
        private val queryIdRegex = Regex("""[?&](?:modal_id|item_ids|aweme_id)=(\d+)""")
        private val bareIdRegex = Regex("""(?:douyin\.com|iesdouyin\.com)[^\s]*?/([1-9]\d{15,19})(?:[/?#]|$)""")
        private val renderDataRegex = Regex("""<script[^>]*id="RENDER_DATA"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

        fun extractAwemeId(url: String): String? {
            return awemeIdRegex.find(url)?.groupValues?.getOrNull(1)
                ?: queryIdRegex.find(url)?.groupValues?.getOrNull(1)
                ?: bareIdRegex.find(url)?.groupValues?.getOrNull(1)
        }

        fun buildOriginalPlayUrl(vid: String): String {
            return "https://aweme.snssdk.com/aweme/v1/play/?video_id=$vid&ratio=1080p&line=0"
        }

        fun removeWatermark(url: String): String {
            return WatermarkSanitizer.sanitizeVideoUrl(Platform.DOUYIN, url)
        }

        internal fun pickBestVideoUrl(urlList: JsonArray?, preferNoWatermark: Boolean): String? {
            val urls = urlList?.mapNotNull { it.asStr() }?.filter { it.isNotBlank() }.orEmpty()
            if (urls.isEmpty()) return null
            val chosen = if (preferNoWatermark) {
                urls.firstOrNull { !WatermarkSanitizer.isLikelyWatermarkedDouyinUrl(it) } ?: urls.first()
            } else {
                urls.first()
            }
            return if (preferNoWatermark) removeWatermark(chosen) else chosen
        }

        fun parseShareHtml(
            html: String,
            sourceUrl: String,
            resolvedUrl: String,
            awemeId: String,
            preferNoWatermark: Boolean = true
        ): ParsedMedia? {
            val routerJson = JsonExtractionUtils.extractBalancedJson(html, "window._ROUTER_DATA")
                ?: JsonExtractionUtils.extractBalancedJson(html, "_ROUTER_DATA =")
            if (routerJson != null) {
                val root = runCatching { json.parseToJsonElement(routerJson).asObj() }.getOrNull()
                val item = root?.let { findAwemeItem(it) }
                if (item != null) {
                    val parsed = buildMediaFromItem(item, sourceUrl, resolvedUrl, awemeId, preferNoWatermark)
                    if (parsed != null) return parsed
                }
            }

            val renderMatch = renderDataRegex.find(html)?.groupValues?.getOrNull(1)?.trim()
            if (!renderMatch.isNullOrBlank()) {
                val decoded = runCatching { URLDecoder.decode(renderMatch, "UTF-8") }.getOrNull()
                if (decoded != null) {
                    val root = runCatching { json.parseToJsonElement(decoded).asObj() }.getOrNull()
                    val item = root?.let { findAwemeItem(it) }
                    if (item != null) {
                        return buildMediaFromItem(item, sourceUrl, resolvedUrl, awemeId, preferNoWatermark)
                    }
                }
            }
            return null
        }

        fun parseAwemeDetailJson(
            rawJson: String,
            sourceUrl: String,
            resolvedUrl: String,
            awemeId: String,
            preferNoWatermark: Boolean = true
        ): ParsedMedia? {
            val root = runCatching { json.parseToJsonElement(rawJson).asObj() }.getOrNull() ?: return null
            val statusCode = root["status_code"].asInt()
            if (statusCode != null && statusCode != 0) return null
            val item = root["aweme_detail"].asObj() ?: return null
            return buildMediaFromItem(item, sourceUrl, resolvedUrl, awemeId, preferNoWatermark)
        }

        private fun findAwemeItem(element: JsonElement): JsonObject? {
            when (element) {
                is JsonObject -> {
                    val itemList = element["item_list"].asArr()
                    if (!itemList.isNullOrEmpty()) {
                        val first = itemList[0].asObj()
                        if (first != null && (first.containsKey("video") || first.containsKey("images"))) {
                            return first
                        }
                    }
                    val detail = element["aweme_detail"].asObj()
                    if (detail != null && (detail.containsKey("video") || detail.containsKey("images"))) {
                        return detail
                    }
                    for ((_, value) in element) {
                        val found = findAwemeItem(value)
                        if (found != null) return found
                    }
                }
                is JsonArray -> {
                    for (item in element) {
                        val found = findAwemeItem(item)
                        if (found != null) return found
                    }
                }
                else -> Unit
            }
            return null
        }

        internal fun pickBestImageUrl(urlList: JsonArray?, preferNoWatermark: Boolean = true): String? {
            val urls = urlList?.mapNotNull { it.asStr() }?.filter { it.isNotBlank() }.orEmpty()
            if (urls.isEmpty()) return null
            val pool = if (preferNoWatermark) {
                urls.filterNot { WatermarkSanitizer.isLikelyWatermarkedDouyinUrl(it) }.ifEmpty { urls }
            } else {
                urls
            }
            val chosen = pool.firstOrNull { it.contains("~noop", ignoreCase = true) }
                ?: pool.firstOrNull {
                    !it.contains(".webp", ignoreCase = true) && !it.contains(".heic", ignoreCase = true)
                }
                ?: pool.lastOrNull()
                ?: return null
            return if (preferNoWatermark) WatermarkSanitizer.sanitizeImageUrl(Platform.DOUYIN, chosen) else chosen
        }

        private fun buildMediaFromItem(
            item: JsonObject,
            sourceUrl: String,
            resolvedUrl: String,
            awemeId: String,
            preferNoWatermark: Boolean
        ): ParsedMedia? {
            val desc = item["desc"].asStr()?.trim().orEmpty()
            val authorObj = item["author"].asObj()
            val author = authorObj?.get("nickname").asStr() ?: "抖音用户"
            val avatar = authorObj?.get("avatar_thumb").asObj()
                ?.get("url_list").asArr()?.firstOrNull().asStr()

            val streamHeaders = mapOf(
                "User-Agent" to NetworkClientProvider.DESKTOP_CHROME_UA,
                "Referer" to "https://www.douyin.com/"
            )

            // Images (图文作品 + 实况 Live Photo)
            val images = mutableListOf<ImageItem>()
            val liveStreams = mutableListOf<VideoStream>()
            val rawImageArr = item["images"].asArr() ?: item["image_infos"].asArr()
            rawImageArr?.forEachIndexed { idx, elem ->
                val obj = elem.asObj() ?: return@forEachIndexed
                val bestUrl = pickBestImageUrl(obj["url_list"].asArr(), preferNoWatermark)
                    ?: pickBestImageUrl(obj["label_large"].asObj()?.get("url_list").asArr(), preferNoWatermark)
                val liveUrl = pickBestVideoUrl(
                    obj["video"].asObj()?.get("play_addr").asObj()?.get("url_list").asArr(),
                    preferNoWatermark
                )
                if (!bestUrl.isNullOrBlank()) {
                    images.add(
                        ImageItem(
                            url = bestUrl,
                            width = obj["width"].asInt() ?: 0,
                            height = obj["height"].asInt() ?: 0,
                            headers = streamHeaders,
                            liveVideoUrl = liveUrl,
                            liveVideoHeaders = if (liveUrl != null) streamHeaders else emptyMap()
                        )
                    )
                }
                if (!liveUrl.isNullOrBlank()) {
                    liveStreams.add(
                        VideoStream(
                            id = "dy_live_$idx",
                            label = "实况视频 ${idx + 1}",
                            url = liveUrl,
                            quality = "Live",
                            watermarkFree = preferNoWatermark,
                            headers = streamHeaders
                        )
                    )
                }
            }

            // Video streams
            val streams = mutableListOf<VideoStream>()
            val videoObj = item["video"].asObj()
            val rawCoverUrl = videoObj?.get("cover").asObj()
                ?.get("url_list").asArr()?.firstOrNull().asStr()
                ?: videoObj?.get("origin_cover").asObj()
                    ?.get("url_list").asArr()?.firstOrNull().asStr()
                ?: images.firstOrNull()?.url
            val coverUrl = rawCoverUrl?.let {
                if (preferNoWatermark) WatermarkSanitizer.sanitizeImageUrl(Platform.DOUYIN, it) else it
            }

            val durationRaw = videoObj?.get("duration").asLong() ?: 0L
            val durationMs = if (durationRaw in 1..1000) durationRaw * 1000L else durationRaw

            val playAddrObj = videoObj?.get("play_addr").asObj()
            val playAddrUrls = playAddrObj?.get("url_list").asArr()
            val playUri = playAddrObj?.get("uri").asStr()?.takeIf { it.isNotBlank() }
            val defaultWidth = videoObj?.get("width").asInt() ?: 0
            val defaultHeight = videoObj?.get("height").asInt() ?: 0

            // Check bit_rate array for higher quality options first
            videoObj?.get("bit_rate").asArr()?.forEachIndexed { idx, elem ->
                val brObj = elem.asObj() ?: return@forEachIndexed
                val playAddr = brObj["play_addr"].asObj() ?: return@forEachIndexed
                val finalUrl = pickBestVideoUrl(playAddr["url_list"].asArr(), preferNoWatermark)
                    ?: return@forEachIndexed
                val bitrate = brObj["bit_rate"].asLong() ?: 0L
                val w = playAddr["width"].asInt() ?: defaultWidth
                val h = playAddr["height"].asInt() ?: defaultHeight
                val dataSize = playAddr["data_size"].asLong()
                val gear = brObj["gear_name"].asStr().orEmpty()
                val quality = when {
                    gear.contains("1080") -> "1080p"
                    gear.contains("720") -> "720p"
                    gear.contains("540") -> "540p"
                    h > 0 -> "${h}p"
                    else -> "清晰度${idx + 1}"
                }
                streams.add(
                    VideoStream(
                        id = "dy_br_${idx}_$bitrate",
                        label = if (preferNoWatermark) "$quality 无水印" else quality,
                        url = finalUrl,
                        quality = quality,
                        bitrate = bitrate,
                        width = w,
                        height = h,
                        sizeBytes = dataSize,
                        watermarkFree = preferNoWatermark,
                        headers = streamHeaders
                    )
                )
            }

            // Primary play_addr stream
            val cleanPrimaryUrl = pickBestVideoUrl(playAddrUrls, preferNoWatermark)
            if (!cleanPrimaryUrl.isNullOrBlank() && images.isEmpty()) {
                streams.add(
                    0,
                    VideoStream(
                        id = "dy_main",
                        label = if (preferNoWatermark) "原画无水印" else "默认视频",
                        url = cleanPrimaryUrl,
                        quality = if (defaultHeight > 0) "${defaultHeight}p" else "原画",
                        width = defaultWidth,
                        height = defaultHeight,
                        watermarkFree = preferNoWatermark,
                        headers = streamHeaders
                    )
                )
            }

            // Prepend original 1080P stream built from vid (live-verified HTTP 200 video/mp4)
            if (preferNoWatermark && playUri != null && images.isEmpty()) {
                streams.add(
                    0,
                    VideoStream(
                        id = "dy_orig_vid",
                        label = "原画无水印 (1080P)",
                        url = buildOriginalPlayUrl(playUri),
                        quality = "原画",
                        width = defaultWidth,
                        height = if (defaultHeight > 0) defaultHeight else 1080,
                        watermarkFree = true,
                        headers = streamHeaders
                    )
                )
            }

            streams.addAll(liveStreams)

            // Audio track (BGM)
            val musicUrl = item["music"].asObj()
                ?.get("play_url").asObj()
                ?.get("url_list").asArr()?.firstOrNull().asStr()
            if (!musicUrl.isNullOrBlank()) {
                streams.add(
                    VideoStream(
                        id = "dy_audio",
                        label = "仅音频 (MP3)",
                        url = musicUrl,
                        quality = "音频",
                        mimeType = "audio/mpeg",
                        isAudioOnly = true,
                        watermarkFree = true,
                        headers = streamHeaders
                    )
                )
            }

            val dedupStreams = streams.distinctBy { it.url }
            if (dedupStreams.isEmpty() && images.isEmpty()) return null

            val mediaType = when {
                images.isNotEmpty() -> MediaType.IMAGE_GALLERY
                dedupStreams.any { !it.isAudioOnly } -> MediaType.VIDEO
                else -> MediaType.AUDIO
            }

            return ParsedMedia(
                id = "dy_$awemeId",
                platform = Platform.DOUYIN,
                sourceUrl = sourceUrl,
                resolvedUrl = resolvedUrl,
                title = desc.ifBlank { "抖音_${author}_$awemeId" },
                author = author,
                authorAvatar = avatar,
                coverUrl = coverUrl,
                coverHeaders = streamHeaders,
                durationMs = durationMs,
                mediaType = mediaType,
                streams = dedupStreams,
                images = images
            )
        }
    }
}
