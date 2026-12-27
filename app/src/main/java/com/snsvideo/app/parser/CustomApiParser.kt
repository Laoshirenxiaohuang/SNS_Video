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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URLEncoder

/**
 * Supports both:
 * 1. GET URL templates containing `{url}` (e.g. self-hosted `jiuhunwl/short_videos` or ALAPI)
 * 2. Cobalt-compatible JSON API endpoints (POST {"url": "..."} with Accept: application/json)
 */
class CustomApiParser(
    private val network: NetworkClientProvider
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun parse(
        sourceUrl: String,
        detectedPlatform: Platform,
        endpointUrl: String,
        settings: AppSettings,
        onProgress: (ParseStep) -> Unit
    ): ParsedMedia {
        val cleanEndpoint = endpointUrl.trim()
        if (cleanEndpoint.isBlank()) {
            throw ParseException(
                message = "暂不支持直接解析此平台",
                hint = "可在「设置 -> 备用解析 API」填入 Cobalt v10 等兼容接口地址后重试。"
            )
        }

        onProgress(ParseStep("正在调用备用解析接口…", 0.6f))
        if (cleanEndpoint.contains("{url}")) {
            val encoded = URLEncoder.encode(sourceUrl, "UTF-8")
            val getUrl = cleanEndpoint.replace("{url}", encoded)
            val resp = network.getString(
                url = getUrl,
                settings = settings,
                headers = mapOf(
                    "Accept" to "application/json",
                    "User-Agent" to "SNSVideo/1.0"
                )
            )
            if (!resp.isSuccessful || resp.body.isBlank()) {
                throw ParseException("备用解析接口请求失败 (HTTP ${resp.code})")
            }
            return PublicApiParser.parseGenericPublicApiJson(resp.body, sourceUrl, sourceUrl, detectedPlatform)
                ?: throw ParseException("备用解析接口未返回可用的媒体直链")
        }

        val requestJson = buildJsonObject {
            put("url", sourceUrl)
            put("downloadMode", "auto")
        }.toString()

        val resp = network.postJson(
            url = cleanEndpoint,
            json = requestJson,
            settings = settings,
            headers = mapOf(
                "Accept" to "application/json",
                "User-Agent" to NetworkClientProvider.DESKTOP_CHROME_UA
            )
        )
        if (!resp.isSuccessful || resp.body.isBlank()) {
            throw ParseException("备用解析接口请求失败 (HTTP ${resp.code})")
        }

        return parseCobaltResponse(resp.body, sourceUrl, detectedPlatform)
            ?: throw ParseException("备用解析接口未返回可用的媒体直链")
    }

    internal fun parseCobaltResponse(
        rawJson: String,
        sourceUrl: String,
        platform: Platform
    ): ParsedMedia? {
        val root = runCatching { json.parseToJsonElement(rawJson).asObj() }.getOrNull() ?: return null
        val status = root["status"].asStr().orEmpty()
        val streams = mutableListOf<VideoStream>()
        val images = mutableListOf<ImageItem>()

        when (status) {
            "tunnel", "redirect", "stream" -> {
                val url = root["url"].asStr() ?: return null
                val filename = root["filename"].asStr() ?: "${platform.shortLabel}_video"
                streams.add(
                    VideoStream(
                        id = "cobalt_main",
                        label = "备用直链 MP4",
                        url = url,
                        quality = "原画",
                        watermarkFree = true
                    )
                )
                return ParsedMedia(
                    id = "cobalt_${sourceUrl.hashCode()}",
                    platform = platform,
                    sourceUrl = sourceUrl,
                    resolvedUrl = sourceUrl,
                    title = filename.substringBeforeLast("."),
                    author = platform.displayName,
                    mediaType = MediaType.VIDEO,
                    streams = streams
                )
            }
            "picker" -> {
                val picker = root["picker"].asArr() ?: return null
                picker.forEachIndexed { idx, elem ->
                    val item = elem.asObj() ?: return@forEachIndexed
                    val type = item["type"].asStr().orEmpty()
                    val url = item["url"].asStr().orEmpty()
                    if (url.isBlank()) return@forEachIndexed
                    if (type == "photo") {
                        images.add(ImageItem(url = url))
                    } else {
                        streams.add(
                            VideoStream(
                                id = "cobalt_pick_$idx",
                                label = if (type == "gif") "动图 ${idx + 1}" else "视频 ${idx + 1}",
                                url = url,
                                quality = if (type == "gif") "GIF" else "MP4",
                                watermarkFree = true
                            )
                        )
                    }
                }
                if (streams.isEmpty() && images.isEmpty()) return null
                return ParsedMedia(
                    id = "cobalt_${sourceUrl.hashCode()}",
                    platform = platform,
                    sourceUrl = sourceUrl,
                    resolvedUrl = sourceUrl,
                    title = "${platform.shortLabel}_media_${System.currentTimeMillis() / 1000}",
                    author = platform.displayName,
                    coverUrl = images.firstOrNull()?.url,
                    mediaType = if (streams.isNotEmpty()) MediaType.VIDEO else MediaType.IMAGE_GALLERY,
                    streams = streams,
                    images = images
                )
            }
            else -> return null
        }
    }
}
