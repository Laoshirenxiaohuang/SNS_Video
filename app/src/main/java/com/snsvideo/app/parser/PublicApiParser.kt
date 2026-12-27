package com.snsvideo.app.parser

import com.snsvideo.app.model.AppSettings
import com.snsvideo.app.model.ImageItem
import com.snsvideo.app.model.MediaType
import com.snsvideo.app.model.ParseStep
import com.snsvideo.app.model.ParsedMedia
import com.snsvideo.app.model.Platform
import com.snsvideo.app.model.VideoStream
import com.snsvideo.app.network.NetworkClientProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.net.URLEncoder

/**
 * Built-in free public parsing APIs (no login Cookie required).
 * Primary source: api.bugpk.com (backed by open-source jiuhunwl/short_videos).
 */
class PublicApiParser(
    private val network: NetworkClientProvider
) {
    suspend fun parse(
        sourceUrl: String,
        resolvedUrl: String,
        platform: Platform,
        settings: AppSettings,
        onProgress: (ParseStep) -> Unit
    ): ParsedMedia? {
        val templates = endpointsFor(platform)
        if (templates.isEmpty()) return null

        val encoded = URLEncoder.encode(sourceUrl, "UTF-8")
        val headers = mapOf(
            "User-Agent" to "SNSVideo/1.0",
            "Accept" to "application/json, text/plain, */*"
        )

        templates.forEachIndexed { idx, template ->
            val requestUrl = template.replace("{url}", encoded)
            onProgress(
                ParseStep(
                    message = if (idx == 0) "正在调用内置公益 API 解析…" else "正在切换备用公益 API (${idx + 1}/${templates.size})…",
                    progress = (0.55f + idx * 0.12f).coerceAtMost(0.92f)
                )
            )
            val parsed = runCatching {
                val resp = network.getStringFast(requestUrl, settings, headers)
                if (resp.isSuccessful && resp.body.isNotBlank()) {
                    parseGenericPublicApiJson(resp.body, sourceUrl, resolvedUrl, platform)
                } else {
                    null
                }
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    internal companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val httpsCdnHosts = listOf(
            "hdslb.com",
            "bilivideo.com",
            "sinaimg.cn",
            "weibocdn.com",
            "yximgs.com",
            "kwimgs.com",
            "douyinpic.com",
            "xhscdn.com"
        )

        fun endpointsFor(platform: Platform): List<String> = when (platform) {
            Platform.DOUYIN -> listOf(
                "https://api.bugpk.com/api/douyin?url={url}",
                "https://api.bugpk.com/api/short_videos?url={url}"
            )
            Platform.KUAISHOU -> listOf(
                "https://api.bugpk.com/api/kuaishou?url={url}",
                "https://api.bugpk.com/api/short_videos?url={url}"
            )
            Platform.WEIBO -> listOf(
                "https://api.bugpk.com/api/weibo?url={url}",
                "https://api.bugpk.com/api/short_videos?url={url}"
            )
            Platform.BILIBILI -> listOf(
                "https://api.bugpk.com/api/bilibili?url={url}",
                "https://api.bugpk.com/api/short_videos?url={url}"
            )
            Platform.XIAOHONGSHU -> listOf(
                "https://api.bugpk.com/api/xhsjx?url={url}",
                "https://api.bugpk.com/api/xhs?url={url}",
                "https://api.bugpk.com/api/short_videos?url={url}"
            )
            Platform.CUSTOM -> listOf(
                "https://api.bugpk.com/api/short_videos?url={url}"
            )
            Platform.X_TWITTER -> emptyList() // Handled by fxtwitter / vxtwitter natively in XTwitterParser
        }

        fun headersForPlatform(platform: Platform): Map<String, String> = when (platform) {
            Platform.BILIBILI -> mapOf(
                "User-Agent" to NetworkClientProvider.DESKTOP_CHROME_UA,
                "Referer" to "https://www.bilibili.com/"
            )
            Platform.WEIBO -> mapOf(
                "User-Agent" to NetworkClientProvider.DESKTOP_CHROME_UA,
                "Referer" to "https://weibo.com/"
            )
            Platform.DOUYIN -> mapOf(
                "User-Agent" to NetworkClientProvider.MOBILE_ANDROID_UA,
                "Referer" to "https://www.douyin.com/"
            )
            Platform.KUAISHOU -> mapOf(
                "User-Agent" to NetworkClientProvider.MOBILE_SAFARI_UA,
                "Referer" to "https://www.kuaishou.com/"
            )
            Platform.XIAOHONGSHU -> mapOf(
                "User-Agent" to NetworkClientProvider.MOBILE_SAFARI_UA,
                "Referer" to "https://www.xiaohongshu.com/"
            )
            else -> mapOf("User-Agent" to NetworkClientProvider.DESKTOP_CHROME_UA)
        }

        fun normalizeMediaUrl(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            var url = raw.trim()
            if (url.startsWith("//")) url = "https:$url"
            if (!url.startsWith("http://") && !url.startsWith("https://")) return null

            // Collapse accidental double slashes in the path (e.g. tx2.a.yximgs.com//ufile/...)
            val schemeIdx = url.indexOf("://")
            val scheme = url.substring(0, schemeIdx + 3)
            val rest = url.substring(schemeIdx + 3).replace(Regex("/{2,}"), "/")
            url = scheme + rest

            if (url.startsWith("http://") && httpsCdnHosts.any { url.contains(it, ignoreCase = true) }) {
                url = "https://" + url.removePrefix("http://")
            }
            return url
        }

        fun parseGenericPublicApiJson(
            rawJson: String,
            sourceUrl: String,
            resolvedUrl: String,
            platform: Platform
        ): ParsedMedia? {
            val root = runCatching { json.parseToJsonElement(rawJson).asObj() }.getOrNull() ?: return null
            val code = root["code"].asInt()
            if (code != null && (code in 400..599 || code == 0 || code < 0)) {
                return null
            }

            val dataElem = root["data"]
            val data: JsonObject = when (dataElem) {
                is JsonObject -> dataElem
                is JsonArray -> if (dataElem.isEmpty()) return null else root
                else -> root
            }

            val streamHeaders = headersForPlatform(platform)

            val title = firstNonBlank(data, "title", "desc", "caption", "text")
                ?: "${platform.shortLabel}_media_${System.currentTimeMillis() / 1000}"

            val authorObj = data["author"] as? JsonObject
            val author = firstNonBlank(data, "author", "auther", "nickname", "author_name", "userName")
                ?: firstNonBlank(authorObj, "name", "nickname", "screen_name")
                ?: platform.displayName

            val avatar = normalizeMediaUrl(
                firstNonBlank(data, "avatar", "author_avatar", "headUrl")
                    ?: firstNonBlank(authorObj, "avatar", "headUrl")
            )
            val cover = normalizeMediaUrl(firstNonBlank(data, "cover", "cover_url", "pic", "poster", "thumbnail"))
            val durationMs = parseDurationMs(data["duration"])

            val streams = mutableListOf<VideoStream>()
            val images = mutableListOf<ImageItem>()

            // Direct single video fields
            val primaryVideoKeys = listOf("url", "video", "video_url", "play_url", "downurl", "hd_url")
            primaryVideoKeys.forEachIndexed { idx, key ->
                val url = normalizeMediaUrl(stringValue(data[key]))
                if (url != null && !looksLikeImage(url) && !looksLikeAudio(url)) {
                    streams.add(
                        VideoStream(
                            id = "pub_${key}_$idx",
                            label = if (streams.isEmpty()) "无水印原画" else "备用线路 ${streams.size + 1}",
                            url = url,
                            quality = if (streams.isEmpty()) "原画" else "备用",
                            watermarkFree = true,
                            headers = streamHeaders
                        )
                    )
                }
            }

            // backup_urls array
            (data["backup_urls"] as? JsonArray)?.forEachIndexed { idx, elem ->
                val url = normalizeMediaUrl(stringValue(elem))
                if (url != null) {
                    streams.add(
                        VideoStream(
                            id = "pub_backup_$idx",
                            label = "备用线路 ${idx + 1}",
                            url = url,
                            quality = "备用${idx + 1}",
                            watermarkFree = true,
                            headers = streamHeaders
                        )
                    )
                }
            }

            // urls object map (e.g. {"1080P": "...", "720P": "..."})
            (data["urls"] as? JsonObject)?.forEach { (label, elem) ->
                val url = normalizeMediaUrl(stringValue(elem))
                if (url != null) {
                    val h = guessHeight(label)
                    streams.add(
                        VideoStream(
                            id = "pub_map_$label",
                            label = label,
                            url = url,
                            quality = label,
                            height = h,
                            watermarkFree = true,
                            headers = streamHeaders
                        )
                    )
                }
            }

            // qualities array/object
            when (val qualities = data["qualities"]) {
                is JsonArray -> qualities.forEachIndexed { idx, elem ->
                    val obj = elem as? JsonObject ?: return@forEachIndexed
                    val url = normalizeMediaUrl(firstNonBlank(obj, "url", "video_url", "play_url")) ?: return@forEachIndexed
                    val label = firstNonBlank(obj, "label", "quality", "name") ?: "画质${idx + 1}"
                    val h = guessHeight(label)
                    streams.add(
                        VideoStream(
                            id = "pub_q_$idx",
                            label = label,
                            url = url,
                            quality = label,
                            height = h,
                            watermarkFree = true,
                            headers = streamHeaders
                        )
                    )
                }
                is JsonObject -> qualities.forEach { (label, elem) ->
                    val url = normalizeMediaUrl(stringValue(elem)) ?: return@forEach
                    streams.add(
                        VideoStream(
                            id = "pub_qo_$label",
                            label = label,
                            url = url,
                            quality = label,
                            height = guessHeight(label),
                            watermarkFree = true,
                            headers = streamHeaders
                        )
                    )
                }
                else -> Unit
            }

            // videos array
            (data["videos"] as? JsonArray)?.forEachIndexed { idx, elem ->
                val url = when (elem) {
                    is JsonPrimitive -> normalizeMediaUrl(elem.contentOrNull)
                    is JsonObject -> normalizeMediaUrl(firstNonBlank(elem, "url", "video_url", "play_url"))
                    else -> null
                } ?: return@forEachIndexed
                streams.add(
                    VideoStream(
                        id = "pub_vid_$idx",
                        label = "视频 ${idx + 1}",
                        url = url,
                        quality = "MP4",
                        watermarkFree = true,
                        headers = streamHeaders
                    )
                )
            }

            // images / pics / imgurl arrays
            listOf("images", "pics", "imgurl").forEach { key ->
                (data[key] as? JsonArray)?.forEach { elem ->
                    val url = when (elem) {
                        is JsonPrimitive -> normalizeMediaUrl(elem.contentOrNull)
                        is JsonObject -> normalizeMediaUrl(firstNonBlank(elem, "url", "img", "image", "src"))
                        else -> null
                    }
                    if (url != null) {
                        images.add(ImageItem(url = url, headers = streamHeaders))
                    }
                }
            }

            // live_photo array (pairs of image + optional video)
            (data["live_photo"] as? JsonArray)?.forEachIndexed { idx, elem ->
                val obj = elem as? JsonObject ?: return@forEachIndexed
                val vidUrl = normalizeMediaUrl(firstNonBlank(obj, "video", "video_url"))
                normalizeMediaUrl(firstNonBlank(obj, "image", "url", "img"))?.let { imgUrl ->
                    images.add(
                        ImageItem(
                            url = imgUrl,
                            headers = streamHeaders,
                            liveVideoUrl = vidUrl,
                            liveVideoHeaders = if (vidUrl != null) streamHeaders else emptyMap()
                        )
                    )
                }
                if (vidUrl != null) {
                    streams.add(
                        VideoStream(
                            id = "pub_live_$idx",
                            label = "实况视频 ${idx + 1}",
                            url = vidUrl,
                            quality = "Live",
                            watermarkFree = true,
                            headers = streamHeaders
                        )
                    )
                }
            }

            // music / audio stream
            val musicUrl = when (val music = data["music"]) {
                is JsonPrimitive -> normalizeMediaUrl(music.contentOrNull)
                is JsonObject -> normalizeMediaUrl(firstNonBlank(music, "url", "play_url"))
                else -> null
            } ?: normalizeMediaUrl(firstNonBlank(data, "audio", "music_url"))
            if (musicUrl != null) {
                val mime = if (musicUrl.contains(".m4a", true)) "audio/mp4" else "audio/mpeg"
                val label = if (mime == "audio/mp4") "仅音频 (M4A)" else "仅音频 (MP3)"
                streams.add(
                    VideoStream(
                        id = "pub_audio",
                        label = label,
                        url = musicUrl,
                        quality = "音频",
                        mimeType = mime,
                        isAudioOnly = true,
                        watermarkFree = true,
                        headers = streamHeaders
                    )
                )
            }

            val dedupStreams = streams.distinctBy { it.url }
                .sortedWith(compareBy<VideoStream> { it.isAudioOnly }.thenByDescending { it.height })
            val dedupImages = images.distinctBy { it.url }

            if (dedupStreams.isEmpty() && dedupImages.isEmpty()) return null

            val hasVideo = dedupStreams.any { !it.isAudioOnly }
            val mediaType = when {
                hasVideo -> MediaType.VIDEO
                dedupImages.isNotEmpty() -> MediaType.IMAGE_GALLERY
                else -> MediaType.AUDIO
            }

            return ParsedMedia(
                id = "pub_${platform.name}_${sourceUrl.hashCode()}",
                platform = platform,
                sourceUrl = sourceUrl,
                resolvedUrl = resolvedUrl,
                title = title,
                author = author,
                authorAvatar = avatar,
                coverUrl = cover ?: dedupImages.firstOrNull()?.url,
                coverHeaders = streamHeaders,
                durationMs = durationMs,
                mediaType = mediaType,
                streams = dedupStreams,
                images = dedupImages
            )
        }

        private fun stringValue(element: JsonElement?): String? {
            return (element as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        }

        private fun firstNonBlank(obj: JsonObject?, vararg keys: String): String? {
            if (obj == null) return null
            for (k in keys) {
                val v = stringValue(obj[k])
                if (!v.isNullOrBlank()) return v
            }
            return null
        }

        private fun parseDurationMs(elem: JsonElement?): Long {
            val raw = (elem as? JsonPrimitive)?.longOrNull ?: return 0L
            return if (raw in 1..36000) raw * 1000L else raw
        }

        private fun guessHeight(label: String): Int = when {
            label.contains("2160") || label.contains("4K", true) -> 2160
            label.contains("1080") -> 1080
            label.contains("720") -> 720
            label.contains("540") -> 540
            label.contains("480") -> 480
            label.contains("360") -> 360
            else -> 0
        }

        private fun looksLikeImage(url: String): Boolean {
            val path = url.substringBefore("?").lowercase()
            return path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png") || path.endsWith(".webp")
        }

        private fun looksLikeAudio(url: String): Boolean {
            val path = url.substringBefore("?").lowercase()
            return path.endsWith(".mp3") || path.endsWith(".m4a") || path.endsWith(".aac")
        }
    }
}
