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
import kotlinx.serialization.json.JsonObject
import okhttp3.FormBody
import java.net.URLDecoder
import java.net.URLEncoder

class WeiboParser(
    private val network: NetworkClientProvider,
    private val guestSessions: GuestSessionManager
) : PlatformParser {

    override val platform: Platform = Platform.WEIBO

    override fun canHandle(url: String): Boolean = PlatformDetector.detect(url) == Platform.WEIBO

    override suspend fun parse(
        sourceUrl: String,
        resolvedUrl: String,
        visitedUrls: List<String>,
        redirectCookies: Map<String, String>,
        settings: AppSettings,
        onProgress: (ParseStep) -> Unit
    ): ParsedMedia {
        val userCookie = network.getCookieFor(Platform.WEIBO, settings)
        val guestCookie = if (userCookie == null) {
            onProgress(ParseStep("正在自动获取微博访客凭证…", 0.3f))
            guestSessions.getOrFetchGuestCookie(Platform.WEIBO, settings)
        } else null
        val cookie = CookieUtils.mergeCookieMap(
            CookieUtils.mergeCookies(guestCookie, userCookie),
            redirectCookies
        ).ifBlank { null }

        val objectId = extractObjectId(resolvedUrl)
            ?: visitedUrls.firstNotNullOfOrNull { extractObjectId(it) }
            ?: extractObjectId(sourceUrl)

        // Strategy 1: Direct video show component API (1034:...)
        if (!objectId.isNullOrBlank()) {
            onProgress(ParseStep("正在请求微博视频组件接口…", 0.45f))
            val result = fetchPlayInfoByObjectId(objectId, sourceUrl, resolvedUrl, cookie, settings)
            if (result != null) return result
        }

        // Strategy 2: Status/Detail ID via weibo.com ajax API (fast 5s/6s client + auto stale-cookie refresh)
        val statusId = extractStatusId(resolvedUrl)
            ?: visitedUrls.firstNotNullOfOrNull { extractStatusId(it) }
            ?: extractStatusId(sourceUrl)

        if (!statusId.isNullOrBlank()) {
            onProgress(ParseStep("正在高速获取微博动态…", 0.55f))
            var ajaxResp = fetchStatusJson(statusId, cookie, settings)
            // If a stale/v1 cookie triggered Sina Visitor HTML OR JSON auth failure (ok != 1 / login.php),
            // invalidate and refresh genvisitor2 ONCE (~250ms)
            val needsFreshGuest = ajaxResp == null ||
                !ajaxResp.body.trimStart().startsWith("{") ||
                !ajaxResp.body.contains("\"ok\":1") ||
                ajaxResp.body.contains("\"ok\":-100")
            if (needsFreshGuest) {
                onProgress(ParseStep("访客凭证已过期，正在自动续签…", 0.65f))
                guestSessions.invalidateCache(Platform.WEIBO)
                val freshGuest = guestSessions.getOrFetchGuestCookie(Platform.WEIBO, settings, forceRefresh = true)
                val freshCookie = CookieUtils.mergeCookieMap(freshGuest, redirectCookies).ifBlank { null }
                if (!freshCookie.isNullOrBlank()) {
                    ajaxResp = fetchStatusJson(statusId, freshCookie, settings)
                }
            }

            if (ajaxResp != null && ajaxResp.isSuccessful && ajaxResp.body.trimStart().startsWith("{")) {
                val direct = parseMobileStatusJson(ajaxResp.body, sourceUrl, resolvedUrl, statusId, settings.preferNoWatermark)
                if (direct != null && (direct.streams.isNotEmpty() || direct.images.isNotEmpty())) {
                    return direct
                }
                val viaOid = extractNestedObjectId(ajaxResp.body)?.let {
                    fetchPlayInfoByObjectId(it, sourceUrl, resolvedUrl, cookie, settings)
                }
                if (viaOid != null) return viaOid
                // Fast exit when ajax already returned valid ok=1 JSON (no need to stall on m.weibo.cn)
                if (ajaxResp.body.contains("\"ok\":1")) {
                    throw ParseException(
                        message = "该微博未包含可下载的视频或图片",
                        hint = "已快速读取微博动态，未检测到视频或图片附件。",
                        platform = Platform.WEIBO
                    )
                }
            }

            // Fallback: m.weibo.cn (only reached if ajax/statuses/show failed completely)
            onProgress(ParseStep("尝试微博移动端接口…", 0.78f))
            val mobileUrl = "https://m.weibo.cn/statuses/show?id=$statusId"
            val mobileHeaders = buildMap {
                put("User-Agent", NetworkClientProvider.MOBILE_SAFARI_UA)
                put("Referer", "https://m.weibo.cn/status/$statusId")
                put("Accept", "application/json, text/plain, */*")
                if (!cookie.isNullOrBlank()) put("Cookie", cookie)
            }
            val mobileResult = runCatching {
                val resp = network.getStringFast(mobileUrl, settings, mobileHeaders)
                if (resp.isSuccessful && resp.body.trimStart().startsWith("{")) {
                    val direct = parseMobileStatusJson(resp.body, sourceUrl, resolvedUrl, statusId, settings.preferNoWatermark)
                    if (direct != null && (direct.streams.isNotEmpty() || direct.images.isNotEmpty())) {
                        direct
                    } else {
                        extractNestedObjectId(resp.body)?.let {
                            fetchPlayInfoByObjectId(it, sourceUrl, resolvedUrl, cookie, settings)
                        }
                    }
                } else {
                    null
                }
            }.getOrNull()
            if (mobileResult != null) return mobileResult
        }

        throw ParseException(
            message = "微博视频或图片解析失败，可能需要访客验证或登录 Cookie",
            hint = "可点击下方「用公益 API 重试」或通过网页登录自动获取微博 Cookie。",
            platform = Platform.WEIBO
        )
    }

    private suspend fun fetchStatusJson(
        statusId: String,
        cookie: String?,
        settings: AppSettings
    ) = runCatching {
        val ajaxUrl = "https://weibo.com/ajax/statuses/show?id=$statusId"
        val ajaxHeaders = buildMap {
            put("User-Agent", NetworkClientProvider.DESKTOP_CHROME_UA)
            put("Referer", "https://weibo.com/")
            put("X-Requested-With", "XMLHttpRequest")
            put("Accept", "application/json, text/plain, */*")
            if (!cookie.isNullOrBlank()) put("Cookie", cookie)
        }
        network.getStringFast(ajaxUrl, settings, ajaxHeaders)
    }.getOrNull()

    private suspend fun fetchPlayInfoByObjectId(
        oid: String,
        sourceUrl: String,
        resolvedUrl: String,
        cookie: String?,
        settings: AppSettings
    ): ParsedMedia? {
        val encodedOid = URLEncoder.encode(oid, "UTF-8")
        val apiUrl = "https://weibo.com/tv/api/component?page=/tv/show/$encodedOid"
        val formBody = FormBody.Builder()
            .add("data", """{"Component_Play_Playinfo":{"oid":"$oid"}}""")
            .build()
        val headers = buildMap {
            put("User-Agent", NetworkClientProvider.DESKTOP_CHROME_UA)
            put("Referer", "https://weibo.com/tv/show/$oid")
            put("Origin", "https://weibo.com")
            put("X-Requested-With", "XMLHttpRequest")
            if (!cookie.isNullOrBlank()) put("Cookie", cookie)
        }
        return runCatching {
            val resp = network.post(apiUrl, formBody, settings, headers)
            if (resp.isSuccessful && resp.body.trimStart().startsWith("{")) {
                parseComponentPlayInfo(resp.body, sourceUrl, resolvedUrl, oid, settings.preferNoWatermark)
            } else {
                null
            }
        }.getOrNull()
    }

    internal companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val oidRegex = Regex("""(1034:[0-9A-Za-z]+)""")
        private val shareRegex = Regex("""share\.api\.weibo\.cn/share/\d+,([0-9A-Za-z]+)\.html""")
        private val statusRegex = Regex("""/(?:status|detail)/([0-9A-Za-z]+)|(?:m\.)?weibo\.(?:com|cn)/\d+/([0-9A-Za-z]+)""")

        fun extractObjectId(url: String): String? {
            val decoded = runCatching { URLDecoder.decode(url, "UTF-8") }.getOrDefault(url)
            return oidRegex.find(decoded)?.groupValues?.getOrNull(1)
        }

        fun extractStatusId(url: String): String? {
            shareRegex.find(url)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { return it }
            val match = statusRegex.find(url) ?: return null
            return match.groupValues[1].ifBlank { match.groupValues[2] }.takeIf { it.isNotBlank() }
        }

        fun extractNestedObjectId(rawJson: String): String? {
            return oidRegex.find(rawJson)?.groupValues?.getOrNull(1)
        }

        private fun normalizeWeiboUrl(url: String): String {
            return when {
                url.startsWith("//") -> "https:$url"
                url.startsWith("http://") -> url.replaceFirst("http://", "https://")
                else -> url
            }
        }

        private fun parseQualityScore(label: String): Int {
            return when {
                label.contains("2160") || label.contains("4K", true) -> 2160
                label.contains("1080") -> 1080
                label.contains("720") -> 720
                label.contains("480") -> 480
                label.contains("360") -> 360
                else -> 0
            }
        }

        fun parseComponentPlayInfo(
            rawJson: String,
            sourceUrl: String,
            resolvedUrl: String,
            oid: String,
            preferNoWatermark: Boolean = true
        ): ParsedMedia? {
            val root = runCatching { json.parseToJsonElement(rawJson).asObj() }.getOrNull() ?: return null
            val playInfo = root["data"].asObj()?.get("Component_Play_Playinfo").asObj() ?: return null

            val title = playInfo["title"].asStr()?.trim().orEmpty()
            val author = playInfo["author"].asStr() ?: "微博用户"
            val avatar = playInfo["avatar"].asStr()?.let { normalizeWeiboUrl(it) }
            val cover = playInfo["cover_image"].asStr()?.let {
                val norm = normalizeWeiboUrl(it)
                if (preferNoWatermark) WatermarkSanitizer.sanitizeImageUrl(Platform.WEIBO, norm) else norm
            }
            val durationSec = playInfo["duration"].asDouble()
                ?: playInfo["duration"].asStr()?.toDoubleOrNull()
                ?: 0.0

            val streamHeaders = mapOf(
                "User-Agent" to NetworkClientProvider.DESKTOP_CHROME_UA,
                "Referer" to "https://weibo.com/"
            )

            val streams = mutableListOf<VideoStream>()
            playInfo["urls"].asObj()?.forEach { (label, elem) ->
                val rawUrl = elem.asStr().orEmpty()
                if (rawUrl.isNotBlank()) {
                    val url = normalizeWeiboUrl(rawUrl)
                    val score = parseQualityScore(label)
                    streams.add(
                        VideoStream(
                            id = "wb_$label",
                            label = label,
                            url = url,
                            quality = label,
                            height = score,
                            watermarkFree = true,
                            headers = streamHeaders
                        )
                    )
                }
            }

            if (streams.isEmpty()) return null
            val sorted = streams.distinctBy { it.url }.sortedByDescending { it.height }

            return ParsedMedia(
                id = "wb_$oid",
                platform = Platform.WEIBO,
                sourceUrl = sourceUrl,
                resolvedUrl = resolvedUrl,
                title = title.ifBlank { "微博_${author}_$oid" },
                author = author,
                authorAvatar = avatar,
                coverUrl = cover,
                coverHeaders = streamHeaders,
                durationMs = (durationSec * 1000).toLong(),
                mediaType = MediaType.VIDEO,
                streams = sorted
            )
        }

        fun parseMobileStatusJson(
            rawJson: String,
            sourceUrl: String,
            resolvedUrl: String,
            statusId: String,
            preferNoWatermark: Boolean = true
        ): ParsedMedia? {
            val root = runCatching { json.parseToJsonElement(rawJson).asObj() }.getOrNull() ?: return null
            val outer = root["data"].asObj() ?: root
            val parsedOuter = extractMediaFromStatusObj(outer, sourceUrl, resolvedUrl, statusId, preferNoWatermark)
            if (parsedOuter != null) return parsedOuter

            // Repost fallback: extract media from retweeted_status if outer tweet has none
            val retweet = outer["retweeted_status"].asObj() ?: return null
            return extractMediaFromStatusObj(retweet, sourceUrl, resolvedUrl, statusId, preferNoWatermark)
        }

        private fun extractMediaFromStatusObj(
            data: JsonObject,
            sourceUrl: String,
            resolvedUrl: String,
            statusId: String,
            preferNoWatermark: Boolean
        ): ParsedMedia? {
            val rawText = data["text_raw"].asStr() ?: data["text"].asStr().orEmpty()
            val cleanText = rawText.replace(Regex("<[^>]+>"), "").trim()
            val userObj = data["user"].asObj()
            val author = userObj?.get("screen_name").asStr() ?: "微博用户"
            val avatar = userObj?.get("profile_image_url").asStr()?.let { normalizeWeiboUrl(it) }

            val streamHeaders = mapOf(
                "User-Agent" to NetworkClientProvider.DESKTOP_CHROME_UA,
                "Referer" to "https://weibo.com/"
            )

            val streams = mutableListOf<VideoStream>()
            val images = mutableListOf<ImageItem>()
            var coverUrl: String? = null
            var durationMs = 0L

            val pageInfo = data["page_info"].asObj()
            val mediaInfo = pageInfo?.get("media_info").asObj()
            val urlsMap = pageInfo?.get("urls").asObj()
            coverUrl = pageInfo?.get("page_pic")?.let { elem ->
                elem.asObj()?.get("url").asStr() ?: elem.asStr()
            }?.let {
                val norm = normalizeWeiboUrl(it)
                if (preferNoWatermark) WatermarkSanitizer.sanitizeImageUrl(Platform.WEIBO, norm) else norm
            }

            val dur = mediaInfo?.get("duration").asDouble()
                ?: mediaInfo?.get("duration").asStr()?.toDoubleOrNull()
                ?: 0.0
            if (dur > 0) durationMs = (dur * 1000).toLong()

            // playback_list (modern multi-resolution format)
            mediaInfo?.get("playback_list").asArr()?.forEachIndexed { idx, elem ->
                val playInfo = elem.asObj()?.get("play_info").asObj() ?: return@forEachIndexed
                val url = playInfo["url"].asStr() ?: return@forEachIndexed
                val mime = playInfo["mime"].asStr().orEmpty()
                if (mime.isNotBlank() && !mime.contains("mp4", true)) return@forEachIndexed
                val label = playInfo["quality_desc"].asStr()
                    ?: playInfo["label"].asStr()
                    ?: "清晰度${idx + 1}"
                val w = playInfo["width"].asInt() ?: 0
                val h = playInfo["height"].asInt() ?: parseQualityScore(label)
                streams.add(
                    VideoStream(
                        id = "wb_pb_${idx}_$h",
                        label = label,
                        url = normalizeWeiboUrl(url),
                        quality = label,
                        width = w,
                        height = h,
                        watermarkFree = true,
                        headers = streamHeaders
                    )
                )
            }

            // Legacy direct mp4 fields
            val legacyCandidates = listOf(
                Triple("1080P", mediaInfo?.get("mp4_1080p_mp4").asStr(), 1080),
                Triple(
                    "720P",
                    mediaInfo?.get("mp4_720p_mp4").asStr() ?: urlsMap?.get("mp4_720p_mp4").asStr(),
                    720
                ),
                Triple(
                    "高清",
                    mediaInfo?.get("mp4_hd_url").asStr() ?: urlsMap?.get("mp4_hd_mp4").asStr(),
                    540
                ),
                Triple(
                    "标清",
                    mediaInfo?.get("stream_url_hd").asStr()
                        ?: mediaInfo?.get("stream_url").asStr()
                        ?: urlsMap?.get("mp4_ld_mp4").asStr(),
                    480
                )
            )
            legacyCandidates.forEach { (label, rawUrl, height) ->
                if (!rawUrl.isNullOrBlank()) {
                    streams.add(
                        VideoStream(
                            id = "wb_legacy_$height",
                            label = label,
                            url = normalizeWeiboUrl(rawUrl),
                            quality = label,
                            height = height,
                            watermarkFree = true,
                            headers = streamHeaders
                        )
                    )
                }
            }

            // Modern pic_infos map (ordered by pic_ids when present) + Live Photo video support
            val picInfos = data["pic_infos"].asObj()
            if (picInfos != null && picInfos.isNotEmpty()) {
                val orderedKeys = data["pic_ids"].asArr()?.mapNotNull { it.asStr() }
                    ?.takeIf { it.isNotEmpty() }
                    ?: picInfos.keys.toList()
                orderedKeys.forEachIndexed { idx, pid ->
                    val entry = picInfos[pid].asObj() ?: return@forEachIndexed
                    val bestPic = entry["largest"].asObj()
                        ?: entry["original"].asObj()
                        ?: entry["mw2000"].asObj()
                        ?: entry["large"].asObj()
                        ?: entry["bmiddle"].asObj()
                        ?: entry["thumbnail"].asObj()
                    val picUrl = bestPic?.get("url").asStr()
                    val liveVideoUrl = entry["video"].asStr()?.takeIf { it.isNotBlank() }?.let { normalizeWeiboUrl(it) }
                    if (!picUrl.isNullOrBlank()) {
                        val baseNorm = normalizeWeiboUrl(picUrl)
                        val norm = if (preferNoWatermark) {
                            WatermarkSanitizer.sanitizeImageUrl(Platform.WEIBO, baseNorm)
                        } else baseNorm
                        if (coverUrl == null) coverUrl = norm
                        images.add(
                            ImageItem(
                                url = norm,
                                width = bestPic?.get("width").asInt() ?: 0,
                                height = bestPic?.get("height").asInt() ?: 0,
                                headers = streamHeaders,
                                liveVideoUrl = liveVideoUrl,
                                liveVideoHeaders = if (liveVideoUrl != null) streamHeaders else emptyMap()
                            )
                        )
                    }
                    if (!liveVideoUrl.isNullOrBlank()) {
                        streams.add(
                            VideoStream(
                                id = "wb_live_$idx",
                                label = "实况视频 ${idx + 1}",
                                url = liveVideoUrl,
                                quality = "Live",
                                watermarkFree = true,
                                headers = streamHeaders
                            )
                        )
                    }
                }
            }

            // Legacy pics array (m.weibo.cn)
            if (images.isEmpty()) {
                data["pics"].asArr()?.forEach { elem ->
                    val obj = elem.asObj() ?: return@forEach
                    val largeObj = obj["large"].asObj()
                    val largeUrl = largeObj?.get("url").asStr() ?: obj["url"].asStr()
                    if (!largeUrl.isNullOrBlank()) {
                        val baseNorm = normalizeWeiboUrl(largeUrl)
                        val norm = if (preferNoWatermark) {
                            WatermarkSanitizer.sanitizeImageUrl(Platform.WEIBO, baseNorm)
                        } else baseNorm
                        if (coverUrl == null) coverUrl = norm
                        images.add(ImageItem(url = norm, headers = streamHeaders))
                    }
                }
            }

            val sorted = streams.distinctBy { it.url }.sortedByDescending { it.height }
            if (sorted.isEmpty() && images.isEmpty()) return null

            return ParsedMedia(
                id = "wb_$statusId",
                platform = Platform.WEIBO,
                sourceUrl = sourceUrl,
                resolvedUrl = resolvedUrl,
                title = cleanText.ifBlank { "微博_${author}_$statusId" },
                author = author,
                authorAvatar = avatar,
                coverUrl = coverUrl,
                coverHeaders = streamHeaders,
                durationMs = durationMs,
                mediaType = if (sorted.isNotEmpty() && images.isEmpty()) MediaType.VIDEO
                else if (images.isNotEmpty()) MediaType.IMAGE_GALLERY
                else MediaType.VIDEO,
                streams = sorted,
                images = images
            )
        }
    }
}
