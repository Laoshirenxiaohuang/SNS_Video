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

class KuaishouParser(
    private val network: NetworkClientProvider,
    private val guestSessions: GuestSessionManager
) : PlatformParser {

    override val platform: Platform = Platform.KUAISHOU

    override fun canHandle(url: String): Boolean = PlatformDetector.detect(url) == Platform.KUAISHOU

    override suspend fun parse(
        sourceUrl: String,
        resolvedUrl: String,
        visitedUrls: List<String>,
        redirectCookies: Map<String, String>,
        settings: AppSettings,
        onProgress: (ParseStep) -> Unit
    ): ParsedMedia {
        val photoId = extractPhotoId(resolvedUrl)
            ?: visitedUrls.firstNotNullOfOrNull { extractPhotoId(it) }
            ?: extractPhotoId(sourceUrl)

        val userCookie = network.getCookieFor(Platform.KUAISHOU, settings)
        // Do NOT inject a synthetic fake did cookie on the HTML share page (live-verified zero-cookie works cleanly)
        val htmlCookie = CookieUtils.mergeCookieMap(userCookie, redirectCookies).ifBlank { null }

        val mobileHeaders = buildMap {
            put("User-Agent", NetworkClientProvider.MOBILE_SAFARI_UA)
            put("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            put("Accept-Language", "zh-CN,zh;q=0.9")
            htmlCookie?.let { put("Cookie", it) }
        }

        // Strategy 1: Mobile share page INIT_STATE / __APOLLO_STATE__
        onProgress(ParseStep("正在解析快手分享页…", 0.4f))
        val targetPageUrl = if (resolvedUrl.contains("kuaishou.com") || resolvedUrl.contains("chenzhongtech.com")) {
            resolvedUrl
        } else if (!photoId.isNullOrBlank()) {
            "https://c.kuaishou.com/fw/photo/$photoId"
        } else {
            sourceUrl
        }

        val htmlAttempt = runCatching {
            val resp = network.getString(targetPageUrl, settings, mobileHeaders)
            if (resp.isSuccessful && resp.body.isNotBlank()) {
                parseShareHtml(resp.body, sourceUrl, resolvedUrl, photoId ?: "ks_${System.currentTimeMillis()}")
            } else {
                null
            }
        }.getOrNull()
        if (htmlAttempt != null) return htmlAttempt

        // Strategy 2: Mobile REST endpoint (uses guest did cookie only here as fallback)
        if (!photoId.isNullOrBlank()) {
            onProgress(ParseStep("尝试快手备用数据接口…", 0.7f))
            val guestCookie = if (userCookie == null || !userCookie.contains("did=")) {
                guestSessions.getOrFetchGuestCookie(Platform.KUAISHOU, settings)
            } else null
            val apiCookie = CookieUtils.mergeCookieMap(
                CookieUtils.mergeCookies(guestCookie, userCookie),
                redirectCookies
            ).ifBlank { null }
            val apiUrl = "https://m.gifshow.com/rest/wd/photo/info"
            val payload = """{"photoId":"$photoId","isLongVideo":false}"""
            val apiHeaders = buildMap {
                put("User-Agent", NetworkClientProvider.MOBILE_SAFARI_UA)
                put("Content-Type", "application/json")
                put("Referer", "https://v.m.chenzhongtech.com/fw/photo/$photoId")
                apiCookie?.let { put("Cookie", it) }
            }
            val apiAttempt = runCatching {
                val resp = network.postJson(apiUrl, payload, settings, apiHeaders)
                if (resp.isSuccessful && resp.body.isNotBlank()) {
                    parsePhotoInfoJson(resp.body, sourceUrl, resolvedUrl, photoId)
                } else {
                    null
                }
            }.getOrNull()
            if (apiAttempt != null) return apiAttempt
        }

        throw ParseException(
            message = "快手视频解析失败，可能触发了验证码或作品受限",
            hint = "可点击下方「用公益 API 重试」，或通过网页登录自动获取快手 Cookie。",
            platform = Platform.KUAISHOU
        )
    }

    internal companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val pathPhotoRegex = Regex("""/(?:fw/photo|short-video)/([A-Za-z0-9_-]+)""")
        private val queryPhotoRegex = Regex("""[?&]photoId=([A-Za-z0-9_-]+)""")
        private val initStateScriptRegex = Regex(
            """window\.INIT_STATE\s*=\s*(\{.*?\})\s*;?\s*</script>""",
            setOf(RegexOption.DOT_MATCHES_ALL)
        )
        private val apolloStateScriptRegex = Regex(
            """window\.__APOLLO_STATE__\s*=\s*(\{.*?\})\s*;?\s*</script>""",
            setOf(RegexOption.DOT_MATCHES_ALL)
        )

        fun extractPhotoId(url: String): String? {
            return pathPhotoRegex.find(url)?.groupValues?.getOrNull(1)
                ?: queryPhotoRegex.find(url)?.groupValues?.getOrNull(1)
        }

        fun parseShareHtml(
            html: String,
            sourceUrl: String,
            resolvedUrl: String,
            fallbackId: String
        ): ParsedMedia? {
            val rawStateJson = JsonExtractionUtils.extractBalancedJson(html, "window.INIT_STATE")
                ?: initStateScriptRegex.find(html)?.groupValues?.getOrNull(1)
                ?: JsonExtractionUtils.extractBalancedJson(html, "window.__APOLLO_STATE__")
                ?: apolloStateScriptRegex.find(html)?.groupValues?.getOrNull(1)
                ?: return null

            val sanitized = rawStateJson
                .replace(Regex(""":\s*undefined\b"""), ":null")
                .replace(Regex(""",\s*undefined\b"""), ",null")
            val root = runCatching { json.parseToJsonElement(sanitized).asObj() }.getOrNull() ?: return null
            val (photoObj, containerObj) = findPhotoContainer(root) ?: return null
            return buildMediaFromPhoto(photoObj, containerObj, sourceUrl, resolvedUrl, fallbackId)
        }

        fun parsePhotoInfoJson(
            rawJson: String,
            sourceUrl: String,
            resolvedUrl: String,
            fallbackId: String
        ): ParsedMedia? {
            val root = runCatching { json.parseToJsonElement(rawJson).asObj() }.getOrNull() ?: return null
            val photoObj = root["photo"].asObj() ?: return null
            return buildMediaFromPhoto(photoObj, root, sourceUrl, resolvedUrl, fallbackId)
        }

        /**
         * Returns Pair(photoObject, parentContainerObject) so sibling fields like `atlas` and `mp4Url`
         * (live-verified on v.kuaishou.com/2DM5HN6) are never lost.
         */
        private fun findPhotoContainer(element: JsonElement): Pair<JsonObject, JsonObject?>? {
            when (element) {
                is JsonObject -> {
                    val photo = element["photo"].asObj()
                    if (photo != null) {
                        val hasMediaHint = photo.containsKey("mainMvUrls") ||
                            photo.containsKey("manifest") ||
                            photo.containsKey("photoUrl") ||
                            photo.containsKey("coverUrls") ||
                            photo.containsKey("photoId") ||
                            element.containsKey("atlas") ||
                            element.containsKey("mp4Url")
                        if (hasMediaHint) {
                            return photo to element
                        }
                    }
                    if (element.containsKey("mainMvUrls") || (element.containsKey("photoUrl") && element.containsKey("caption"))) {
                        return element to null
                    }
                    for ((_, v) in element) {
                        val found = findPhotoContainer(v)
                        if (found != null) return found
                    }
                }
                is JsonArray -> {
                    for (item in element) {
                        val found = findPhotoContainer(item)
                        if (found != null) return found
                    }
                }
                else -> Unit
            }
            return null
        }

        private fun normalizeCdnPath(host: String?, path: String, defaultHost: String): String {
            val trimmed = path.trim()
            if (trimmed.startsWith("http://")) return "https://" + trimmed.removePrefix("http://")
            if (trimmed.startsWith("https://")) return trimmed
            if (trimmed.startsWith("//")) return "https:$trimmed"
            val cleanHost = (host?.takeIf { it.isNotBlank() } ?: defaultHost)
                .removePrefix("https://")
                .removePrefix("http://")
                .trimEnd('/')
            return "https://$cleanHost/${trimmed.trimStart('/')}"
        }

        private fun buildMediaFromPhoto(
            photo: JsonObject,
            container: JsonObject?,
            sourceUrl: String,
            resolvedUrl: String,
            fallbackId: String
        ): ParsedMedia? {
            val id = photo["photoId"].asStr()
                ?: photo["id"].asStr()
                ?: fallbackId
            val caption = photo["caption"].asStr()?.trim().orEmpty()
            val author = photo["userName"].asStr()
                ?: photo["authorName"].asStr()
                ?: "快手用户"
            val avatar = photo["headUrl"].asStr()
            val durationMs = photo["duration"].asLong() ?: 0L
            val coverUrl = photo["coverUrls"].asArr()?.firstOrNull().asObj()
                ?.get("url").asStr()
                ?: photo["coverUrl"].asStr()

            val streamHeaders = mapOf(
                "User-Agent" to NetworkClientProvider.MOBILE_SAFARI_UA,
                "Referer" to "https://www.kuaishou.com/"
            )

            val streams = mutableListOf<VideoStream>()

            // Manifest adaptationSet representations (multi-quality)
            photo["manifest"].asObj()?.get("adaptationSet").asArr()?.forEach { setElem ->
                val reps = setElem.asObj()?.get("representation").asArr() ?: return@forEach
                reps.forEachIndexed { idx, repElem ->
                    val rep = repElem.asObj() ?: return@forEachIndexed
                    val url = WatermarkSanitizer.sanitizeVideoUrl(Platform.KUAISHOU, rep["url"].asStr().orEmpty())
                    if (url.isBlank()) return@forEachIndexed
                    val qualityLabel = rep["qualityLabel"].asStr()
                        ?: rep["qualityType"].asStr()
                        ?: ""
                    val w = rep["width"].asInt() ?: 0
                    val h = rep["height"].asInt() ?: 0
                    val bitrate = rep["maxBitrate"].asLong() ?: rep["avgBitrate"].asLong() ?: 0L
                    val qText = when {
                        qualityLabel.isNotBlank() -> qualityLabel
                        h > 0 -> "${h}p"
                        else -> "清晰度${idx + 1}"
                    }
                    streams.add(
                        VideoStream(
                            id = "ks_rep_${idx}_$h",
                            label = "$qText 无水印",
                            url = url,
                            quality = qText,
                            bitrate = bitrate,
                            width = w,
                            height = h,
                            watermarkFree = true,
                            headers = streamHeaders
                        )
                    )
                }
            }

            // mainMvUrls fallback
            photo["mainMvUrls"].asArr()?.forEachIndexed { idx, elem ->
                val url = WatermarkSanitizer.sanitizeVideoUrl(Platform.KUAISHOU, elem.asObj()?.get("url").asStr().orEmpty())
                if (url.isNotBlank() && streams.none { it.url == url }) {
                    streams.add(
                        VideoStream(
                            id = "ks_main_$idx",
                            label = if (idx == 0) "原画无水印" else "备用线路${idx + 1}",
                            url = url,
                            quality = "原画",
                            watermarkFree = true,
                            headers = streamHeaders
                        )
                    )
                }
            }

            // Single photoUrl or sibling mp4Url fallback
            val directPhotoUrl = (photo["photoUrl"].asStr()
                ?: container?.get("mp4Url").asStr())
                ?.let { WatermarkSanitizer.sanitizeVideoUrl(Platform.KUAISHOU, it) }
            if (!directPhotoUrl.isNullOrBlank() && streams.none { it.url == directPhotoUrl }) {
                streams.add(
                    VideoStream(
                        id = "ks_direct",
                        label = "原画无水印",
                        url = directPhotoUrl,
                        quality = "原画",
                        watermarkFree = true,
                        headers = streamHeaders
                    )
                )
            }

            // Atlas image gallery support: check BOTH sibling container.atlas AND photo.ext_params.atlas
            val images = mutableListOf<ImageItem>()
            val atlas = container?.get("atlas").asObj()
                ?: photo["ext_params"].asObj()?.get("atlas").asObj()
            if (atlas != null) {
                val cdnHost = atlas["cdnList"].asArr()?.firstOrNull().asObj()?.get("cdn").asStr()
                    ?: atlas["cdn"].asArr()?.firstOrNull().asStr()
                val sizes = atlas["size"].asArr()
                atlas["list"].asArr()?.forEachIndexed { idx, elem ->
                    val path = elem.asStr().orEmpty()
                    if (path.isNotBlank()) {
                        val imgUrl = WatermarkSanitizer.sanitizeImageUrl(
                            Platform.KUAISHOU,
                            normalizeCdnPath(cdnHost, path, "p4.a.yximgs.com")
                        )
                        val sizeObj = sizes?.getOrNull(idx).asObj()
                        images.add(
                            ImageItem(
                                url = imgUrl,
                                width = sizeObj?.get("w").asInt() ?: 0,
                                height = sizeObj?.get("h").asInt() ?: 0,
                                headers = streamHeaders
                            )
                        )
                    }
                }
                val musicPath = atlas["music"].asStr()
                if (!musicPath.isNullOrBlank()) {
                    val musicCdn = atlas["musicCdnList"].asArr()?.firstOrNull().asObj()?.get("cdn").asStr()
                    val musicUrl = normalizeCdnPath(musicCdn, musicPath, "txmov2.a.kwimgs.com")
                    val isM4a = musicUrl.contains(".m4a", ignoreCase = true)
                    streams.add(
                        VideoStream(
                            id = "ks_atlas_music",
                            label = if (isM4a) "仅音频 (M4A)" else "仅音频 (MP3)",
                            url = musicUrl,
                            quality = "音频",
                            mimeType = if (isM4a) "audio/mp4" else "audio/mpeg",
                            isAudioOnly = true,
                            watermarkFree = true,
                            headers = streamHeaders
                        )
                    )
                }
            }

            val sortedStreams = streams.distinctBy { it.url }
                .sortedWith(
                    compareBy<VideoStream> { it.isAudioOnly }
                        .thenByDescending { it.height }
                        .thenByDescending { it.bitrate }
                )

            val hasVideo = sortedStreams.any { !it.isAudioOnly }
            if (!hasVideo && images.isEmpty() && sortedStreams.isEmpty()) return null

            val mediaType = when {
                hasVideo -> MediaType.VIDEO
                images.isNotEmpty() -> MediaType.IMAGE_GALLERY
                else -> MediaType.AUDIO
            }

            return ParsedMedia(
                id = "ks_$id",
                platform = Platform.KUAISHOU,
                sourceUrl = sourceUrl,
                resolvedUrl = resolvedUrl,
                title = caption.ifBlank { "快手_${author}_$id" },
                author = author,
                authorAvatar = avatar,
                coverUrl = coverUrl ?: images.firstOrNull()?.url,
                coverHeaders = streamHeaders,
                durationMs = durationMs,
                mediaType = mediaType,
                streams = sortedStreams,
                images = images
            )
        }
    }
}
