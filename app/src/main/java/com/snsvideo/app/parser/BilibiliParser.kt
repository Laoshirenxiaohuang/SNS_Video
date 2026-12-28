package com.snsvideo.app.parser

import com.snsvideo.app.model.AppSettings
import com.snsvideo.app.model.ImageItem
import com.snsvideo.app.model.MediaPageItem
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

class BilibiliParser(
    private val network: NetworkClientProvider,
    private val guestSessions: GuestSessionManager
) : PlatformParser {

    override val platform: Platform = Platform.BILIBILI

    override fun canHandle(url: String): Boolean = PlatformDetector.detect(url) == Platform.BILIBILI

    override suspend fun parse(
        sourceUrl: String,
        resolvedUrl: String,
        visitedUrls: List<String>,
        redirectCookies: Map<String, String>,
        settings: AppSettings,
        onProgress: (ParseStep) -> Unit
    ): ParsedMedia {
        var bvid = extractBvid(resolvedUrl)
            ?: visitedUrls.firstNotNullOfOrNull { extractBvid(it) }
            ?: extractBvid(sourceUrl)
        val aid = if (bvid == null) {
            extractAid(resolvedUrl)
                ?: visitedUrls.firstNotNullOfOrNull { extractAid(it) }
                ?: extractAid(sourceUrl)
        } else null
        val dynamicId = if (bvid == null && aid == null) {
            extractDynamicId(resolvedUrl)
                ?: visitedUrls.firstNotNullOfOrNull { extractDynamicId(it) }
                ?: extractDynamicId(sourceUrl)
        } else null

        if (bvid == null && aid == null && dynamicId == null) {
            throw ParseException(
                message = "未在链接中识别到 B站 BV 号、AV 号或动态 ID",
                hint = "请粘贴包含 BV...、av...、b23.tv、opus/... 或 t.bilibili.com/... 的链接",
                platform = Platform.BILIBILI
            )
        }

        val userCookie = network.getCookieFor(Platform.BILIBILI, settings)
        val guestCookie = if (userCookie == null || !userCookie.contains("buvid3=")) {
            onProgress(ParseStep("正在自动获取 B站 游客凭证…", 0.28f))
            guestSessions.getOrFetchGuestCookie(Platform.BILIBILI, settings)
        } else null
        val mergedCookie = CookieUtils.mergeCookieMap(
            CookieUtils.mergeCookies(guestCookie, userCookie),
            redirectCookies
        ).ifBlank { null }

        val headers = buildMap {
            put("User-Agent", NetworkClientProvider.DESKTOP_CHROME_UA)
            put("Referer", "https://www.bilibili.com/")
            put("Origin", "https://www.bilibili.com")
            put("Accept", "application/json, text/plain, */*")
            put("Accept-Language", "zh-CN,zh;q=0.9")
            mergedCookie?.let { put("Cookie", it) }
        }

        // Dynamic / Opus gallery support (and archive video dynamic forwarding)
        if (bvid == null && aid == null && dynamicId != null) {
            onProgress(ParseStep("正在获取 B站 动态图文…", 0.45f))
            val dynResp = network.getString(
                "https://api.bilibili.com/x/polymer/web-dynamic/v1/detail?id=$dynamicId",
                settings,
                headers
            )
            if (dynResp.isSuccessful && dynResp.body.isNotBlank()) {
                val dynMedia = parseDynamicDetailJson(dynResp.body, sourceUrl, resolvedUrl, dynamicId, headers)
                if (dynMedia != null) return dynMedia
                val wrappedBvid = extractArchiveBvidFromDynamic(dynResp.body)
                if (!wrappedBvid.isNullOrBlank()) {
                    bvid = wrappedBvid
                } else {
                    throw ParseException(
                        message = "未在该 B站 动态中找到可下载的原图或视频",
                        platform = Platform.BILIBILI
                    )
                }
            } else {
                throw ParseException(
                    message = "获取 B站 动态详情失败 (HTTP ${dynResp.code})",
                    hint = "可点击下方按钮自动刷新游客 Cookie 或网页登录获取 Cookie。",
                    platform = Platform.BILIBILI
                )
            }
        }

        onProgress(ParseStep("正在获取 B站 视频信息…", 0.45f))
        val viewQuery = if (bvid != null) "bvid=$bvid" else "aid=$aid"
        val viewResp = network.getString(
            "https://api.bilibili.com/x/web-interface/view?$viewQuery",
            settings,
            headers
        )
        if (!viewResp.isSuccessful || viewResp.body.isBlank()) {
            throw ParseException(
                message = "获取 B站 视频信息失败 (HTTP ${viewResp.code})",
                hint = "可点击下方按钮自动刷新游客 Cookie 或网页登录获取 Cookie。",
                platform = Platform.BILIBILI
            )
        }

        val meta = parseViewJson(viewResp.body)
            ?: throw ParseException(
                message = "解析 B站 视频元数据失败，稿件可能已失效",
                platform = Platform.BILIBILI
            )

        val pageIndex = extractPageNumber(resolvedUrl) ?: 1
        val targetPage = meta.pages.getOrNull(pageIndex - 1) ?: meta.pages.firstOrNull()
        val cid = targetPage?.cid ?: meta.cid

        onProgress(ParseStep("正在提取播放直链…", 0.72f))
        val dashQn = if (!userCookie.isNullOrBlank()) 120 else 80
        val dashPlayUrl =
            "https://api.bilibili.com/x/player/playurl?bvid=${meta.bvid}&cid=$cid&qn=$dashQn&fnval=16&fourk=1"
        val dashStreams = runCatching {
            val dashResp = network.getString(dashPlayUrl, settings, headers)
            if (dashResp.isSuccessful && dashResp.body.isNotBlank()) {
                parseDashPlayUrlJson(dashResp.body, headers)
            } else {
                emptyList()
            }
        }.getOrDefault(emptyList())

        val streams = if (dashStreams.any { !it.isAudioOnly }) {
            dashStreams
        } else {
            val qn = if (!userCookie.isNullOrBlank()) 80 else 64
            val playUrl =
                "https://api.bilibili.com/x/player/playurl?bvid=${meta.bvid}&cid=$cid&qn=$qn&fnval=1&platform=html5&high_quality=1"
            val playResp = network.getString(playUrl, settings, headers)
            if (!playResp.isSuccessful || playResp.body.isBlank()) {
                throw ParseException(
                    message = "获取 B站 播放地址失败 (HTTP ${playResp.code})",
                    platform = Platform.BILIBILI
                )
            }
            parsePlayUrlJson(playResp.body, headers)
        }
        if (streams.isEmpty()) {
            throw ParseException(
                message = "未提取到可用的 B站 直链",
                hint = "高画质/会员视频可点击下方按钮通过网页登录自动获取 B站 Cookie。",
                platform = Platform.BILIBILI
            )
        }

        val pageItems = if (meta.pages.size > 1) {
            meta.pages.map { p ->
                MediaPageItem(
                    index = p.page,
                    title = p.part.ifBlank { "P${p.page}" },
                    durationMs = p.durationSec * 1000L,
                    pageUrl = "https://www.bilibili.com/video/${meta.bvid}?p=${p.page}"
                )
            }
        } else {
            emptyList()
        }

        val titleSuffix = if (meta.pages.size > 1 && targetPage != null) " [P${targetPage.page} ${targetPage.part}]" else ""
        return ParsedMedia(
            id = "bili_${meta.bvid}_$cid",
            platform = Platform.BILIBILI,
            sourceUrl = sourceUrl,
            resolvedUrl = resolvedUrl,
            title = meta.title + titleSuffix,
            author = meta.author,
            authorAvatar = meta.authorAvatar,
            coverUrl = meta.coverUrl,
            coverHeaders = headers,
            durationMs = (targetPage?.durationSec ?: meta.durationSec) * 1000L,
            mediaType = MediaType.VIDEO,
            streams = streams,
            pages = pageItems
        )
    }

    internal data class BiliPage(val page: Int, val cid: Long, val part: String, val durationSec: Long)
    internal data class BiliMeta(
        val bvid: String,
        val cid: Long,
        val title: String,
        val author: String,
        val authorAvatar: String?,
        val coverUrl: String?,
        val durationSec: Long,
        val pages: List<BiliPage>
    )

    internal companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val bvidRegex = Regex("""(BV[0-9A-Za-z]{10})""")
        private val aidRegex = Regex("""/av(\d+)""")
        private val dynamicIdRegex = Regex("""(?:t\.bilibili\.com/|/(?:opus|dynamic)/)(\d+)""")
        private val pageRegex = Regex("""[?&]p=(\d+)""")

        fun extractBvid(url: String): String? = bvidRegex.find(url)?.groupValues?.getOrNull(1)
        fun extractAid(url: String): String? = aidRegex.find(url)?.groupValues?.getOrNull(1)
        fun extractDynamicId(url: String): String? = dynamicIdRegex.find(url)?.groupValues?.getOrNull(1)
        fun extractPageNumber(url: String): Int? = pageRegex.find(url)?.groupValues?.getOrNull(1)?.toIntOrNull()

        fun extractArchiveBvidFromDynamic(rawJson: String): String? {
            val root = runCatching { json.parseToJsonElement(rawJson).asObj() }.getOrNull() ?: return null
            if (root["code"].asInt() != 0) return null
            return root["data"].asObj()
                ?.get("item").asObj()
                ?.get("modules").asObj()
                ?.get("module_dynamic").asObj()
                ?.get("major").asObj()
                ?.get("archive").asObj()
                ?.get("bvid").asStr()
                ?.takeIf { it.isNotBlank() }
        }

        fun parseDynamicDetailJson(
            rawJson: String,
            sourceUrl: String,
            resolvedUrl: String,
            dynamicId: String,
            headers: Map<String, String> = mapOf("Referer" to "https://www.bilibili.com/")
        ): ParsedMedia? {
            val root = runCatching { json.parseToJsonElement(rawJson).asObj() }.getOrNull() ?: return null
            if (root["code"].asInt() != 0) return null
            val item = root["data"].asObj()?.get("item").asObj() ?: return null
            val modules = item["modules"].asObj() ?: return null
            val authorObj = modules["module_author"].asObj()
            val author = authorObj?.get("name").asStr() ?: "UP主"
            val avatar = authorObj?.get("face").asStr()?.let {
                WatermarkSanitizer.sanitizeImageUrl(Platform.BILIBILI, it)
            }

            val dynamicMod = modules["module_dynamic"].asObj()
            val major = dynamicMod?.get("major").asObj()
            val opus = major?.get("opus").asObj()
            val draw = major?.get("draw").asObj()

            val images = mutableListOf<ImageItem>()
            val liveStreams = mutableListOf<VideoStream>()
            opus?.get("pics").asArr()?.forEachIndexed { idx, elem ->
                val obj = elem.asObj() ?: return@forEachIndexed
                val rawUrl = obj["url"].asStr()?.takeIf { it.isNotBlank() } ?: return@forEachIndexed
                val liveUrl = obj["live_url"].asStr()?.takeIf { it.isNotBlank() }?.let {
                    WatermarkSanitizer.sanitizeVideoUrl(Platform.BILIBILI, it)
                }
                images.add(
                    ImageItem(
                        url = WatermarkSanitizer.sanitizeImageUrl(Platform.BILIBILI, rawUrl),
                        width = obj["width"].asInt() ?: 0,
                        height = obj["height"].asInt() ?: 0,
                        headers = headers,
                        liveVideoUrl = liveUrl,
                        liveVideoHeaders = if (liveUrl != null) headers else emptyMap()
                    )
                )
                if (!liveUrl.isNullOrBlank()) {
                    liveStreams.add(
                        VideoStream(
                            id = "bili_live_$idx",
                            label = "实况视频 ${idx + 1}",
                            url = liveUrl,
                            quality = "Live",
                            watermarkFree = true,
                            headers = headers
                        )
                    )
                }
            }
            if (images.isEmpty()) {
                draw?.get("items").asArr()?.forEachIndexed { idx, elem ->
                    val obj = elem.asObj() ?: return@forEachIndexed
                    val rawUrl = obj["src"].asStr()?.takeIf { it.isNotBlank() } ?: return@forEachIndexed
                    val liveUrl = obj["live_url"].asStr()?.takeIf { it.isNotBlank() }?.let {
                        WatermarkSanitizer.sanitizeVideoUrl(Platform.BILIBILI, it)
                    }
                    images.add(
                        ImageItem(
                            url = WatermarkSanitizer.sanitizeImageUrl(Platform.BILIBILI, rawUrl),
                            width = obj["width"].asInt() ?: 0,
                            height = obj["height"].asInt() ?: 0,
                            headers = headers,
                            liveVideoUrl = liveUrl,
                            liveVideoHeaders = if (liveUrl != null) headers else emptyMap()
                        )
                    )
                    if (!liveUrl.isNullOrBlank()) {
                        liveStreams.add(
                            VideoStream(
                                id = "bili_live_$idx",
                                label = "实况视频 ${idx + 1}",
                                url = liveUrl,
                                quality = "Live",
                                watermarkFree = true,
                                headers = headers
                            )
                        )
                    }
                }
            }

            if (images.isEmpty()) return null

            val title = opus?.get("title").asStr()?.trim()?.takeIf { it.isNotBlank() }
                ?: opus?.get("summary").asObj()?.get("text").asStr()?.trim()?.takeIf { it.isNotBlank() }
                ?: dynamicMod?.get("desc").asObj()?.get("text").asStr()?.trim()?.takeIf { it.isNotBlank() }
                ?: "B站动态_${author}_$dynamicId"

            return ParsedMedia(
                id = "bili_dyn_$dynamicId",
                platform = Platform.BILIBILI,
                sourceUrl = sourceUrl,
                resolvedUrl = resolvedUrl,
                title = title,
                author = author,
                authorAvatar = avatar,
                coverUrl = images.firstOrNull()?.url,
                coverHeaders = headers,
                mediaType = MediaType.IMAGE_GALLERY,
                streams = liveStreams,
                images = images
            )
        }

        fun parseViewJson(rawJson: String): BiliMeta? {
            val root = runCatching { json.parseToJsonElement(rawJson).asObj() }.getOrNull() ?: return null
            if (root["code"].asInt() != 0) return null
            val data = root["data"].asObj() ?: return null
            val bvid = data["bvid"].asStr() ?: return null
            val cid = data["cid"].asLong() ?: return null
            val title = data["title"].asStr()?.trim().orEmpty()
            val owner = data["owner"].asObj()
            val author = owner?.get("name").asStr() ?: "UP主"
            val avatar = owner?.get("face").asStr()
            val cover = data["pic"].asStr()?.let {
                WatermarkSanitizer.sanitizeImageUrl(Platform.BILIBILI, it)
            }
            val durationSec = data["duration"].asLong() ?: 0L
            val pages = data["pages"].asArr()?.mapNotNull { elem ->
                val p = elem.asObj() ?: return@mapNotNull null
                val pCid = p["cid"].asLong() ?: return@mapNotNull null
                BiliPage(
                    page = p["page"].asInt() ?: 1,
                    cid = pCid,
                    part = p["part"].asStr().orEmpty(),
                    durationSec = p["duration"].asLong() ?: durationSec
                )
            }.orEmpty()

            return BiliMeta(bvid, cid, title, author, avatar, cover, durationSec, pages)
        }

        fun parseDashPlayUrlJson(rawJson: String, headers: Map<String, String>): List<VideoStream> {
            val root = runCatching { json.parseToJsonElement(rawJson).asObj() }.getOrNull() ?: return emptyList()
            if (root["code"].asInt() != 0) return emptyList()
            val data = root["data"].asObj() ?: return emptyList()
            val dash = data["dash"].asObj() ?: return emptyList()

            val bestAudio = dash["audio"].asArr()
                ?.mapNotNull { it.asObj() }
                ?.maxByOrNull { it["bandwidth"].asLong() ?: 0L }
            val bestAudioUrl = (bestAudio?.get("baseUrl").asStr() ?: bestAudio?.get("base_url").asStr())
                ?.takeIf { it.isNotBlank() }

            val videoObjs = dash["video"].asArr()?.mapNotNull { it.asObj() }.orEmpty()
            if (videoObjs.isEmpty()) return emptyList()

            val chosenByQn = linkedMapOf<Int, kotlinx.serialization.json.JsonObject>()
            for (v in videoObjs) {
                val qn = v["id"].asInt() ?: continue
                val url = (v["baseUrl"].asStr() ?: v["base_url"].asStr()).orEmpty()
                if (url.isBlank()) continue
                val codecs = v["codecs"].asStr().orEmpty()
                val existing = chosenByQn[qn]
                if (existing == null) {
                    chosenByQn[qn] = v
                } else {
                    val existingCodecs = existing["codecs"].asStr().orEmpty()
                    val isAvc = codecs.startsWith("avc", ignoreCase = true)
                    val existingIsAvc = existingCodecs.startsWith("avc", ignoreCase = true)
                    val bw = v["bandwidth"].asLong() ?: 0L
                    val existingBw = existing["bandwidth"].asLong() ?: 0L
                    if ((isAvc && !existingIsAvc) || (isAvc == existingIsAvc && bw > existingBw)) {
                        chosenByQn[qn] = v
                    }
                }
            }

            val streams = chosenByQn.entries
                .sortedByDescending { it.key }
                .mapNotNull { (qn, v) ->
                    val url = (v["baseUrl"].asStr() ?: v["base_url"].asStr())?.takeIf { it.isNotBlank() }
                        ?: return@mapNotNull null
                    val width = v["width"].asInt() ?: 0
                    val height = v["height"].asInt() ?: 0
                    val bw = v["bandwidth"].asLong() ?: 0L
                    val qualityName = when (qn) {
                        127 -> "8K"
                        120 -> "4K"
                        116 -> "1080P60"
                        112 -> "1080P+"
                        80 -> "1080P"
                        64 -> "720P"
                        32 -> "480P"
                        16 -> "360P"
                        else -> if (height > 0) "${height}P" else "MP4"
                    }
                    VideoStream(
                        id = "bili_dash_$qn",
                        label = "$qualityName DASH 无水印",
                        url = url,
                        quality = qualityName,
                        mimeType = "video/mp4",
                        bitrate = bw,
                        width = width,
                        height = height,
                        watermarkFree = true,
                        audioUrl = bestAudioUrl,
                        headers = headers
                    )
                }.toMutableList()

            if (!bestAudioUrl.isNullOrBlank()) {
                streams.add(
                    VideoStream(
                        id = "bili_dash_audio",
                        label = "仅音频 (M4A)",
                        url = bestAudioUrl,
                        quality = "音频",
                        mimeType = "audio/mp4",
                        bitrate = bestAudio?.get("bandwidth")?.asLong() ?: 0L,
                        isAudioOnly = true,
                        watermarkFree = true,
                        headers = headers
                    )
                )
            }
            return streams
        }

        fun parsePlayUrlJson(rawJson: String, headers: Map<String, String>): List<VideoStream> {
            val root = runCatching { json.parseToJsonElement(rawJson).asObj() }.getOrNull() ?: return emptyList()
            if (root["code"].asInt() != 0) return emptyList()
            val data = root["data"].asObj() ?: return emptyList()
            val qn = data["quality"].asInt() ?: 0
            val qualityName = when (qn) {
                120 -> "4K"
                116 -> "1080P60"
                112 -> "1080P+"
                80 -> "1080P"
                64 -> "720P"
                32 -> "480P"
                16 -> "360P"
                else -> "MP4"
            }
            val height = when (qn) {
                120 -> 2160
                116, 112, 80 -> 1080
                64 -> 720
                32 -> 480
                16 -> 360
                else -> 0
            }

            val streams = mutableListOf<VideoStream>()
            data["durl"].asArr()?.forEachIndexed { idx, elem ->
                val obj = elem.asObj() ?: return@forEachIndexed
                val url = obj["url"].asStr().orEmpty()
                val size = obj["size"].asLong()
                if (url.isNotBlank()) {
                    streams.add(
                        VideoStream(
                            id = "bili_durl_${qn}_$idx",
                            label = if (idx == 0) "$qualityName 无水印" else "$qualityName 分段${idx + 1}",
                            url = url,
                            quality = qualityName,
                            height = height,
                            sizeBytes = size,
                            watermarkFree = true,
                            headers = headers
                        )
                    )
                }
            }
            return streams
        }
    }
}
