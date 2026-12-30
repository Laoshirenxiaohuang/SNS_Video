package com.snsvideo.app.model

import kotlinx.serialization.Serializable

@Serializable
enum class Platform(
    val displayName: String,
    val shortLabel: String,
    val colorHex: Long,
    val sampleDomains: List<String>,
    val supportsCookie: Boolean = true
) {
    X_TWITTER(
        displayName = "X / Twitter",
        shortLabel = "X",
        colorHex = 0xFF1D9BF0,
        sampleDomains = listOf("x.com", "twitter.com", "t.co", "fxtwitter.com", "vxtwitter.com")
    ),
    DOUYIN(
        displayName = "抖音",
        shortLabel = "抖音",
        colorHex = 0xFFFE2C55,
        sampleDomains = listOf("douyin.com", "v.douyin.com", "iesdouyin.com")
    ),
    KUAISHOU(
        displayName = "快手",
        shortLabel = "快手",
        colorHex = 0xFFFF6E00,
        sampleDomains = listOf("kuaishou.com", "v.kuaishou.com", "chenzhongtech.com", "gifshow.com")
    ),
    WEIBO(
        displayName = "微博",
        shortLabel = "微博",
        colorHex = 0xFFE6162D,
        sampleDomains = listOf("weibo.com", "weibo.cn", "m.weibo.cn", "video.weibo.com", "t.cn")
    ),
    BILIBILI(
        displayName = "B站",
        shortLabel = "B站",
        colorHex = 0xFFFB7299,
        sampleDomains = listOf("bilibili.com", "b23.tv", "m.bilibili.com")
    ),
    XIAOHONGSHU(
        displayName = "小红书",
        shortLabel = "小红书",
        colorHex = 0xFFFF2442,
        sampleDomains = listOf("xiaohongshu.com", "xhslink.com")
    ),
    CUSTOM(
        displayName = "通用/其他",
        shortLabel = "通用",
        colorHex = 0xFF6366F1,
        sampleDomains = emptyList(),
        supportsCookie = false
    );

    companion object {
        val primaryPlatforms = listOf(
            X_TWITTER, DOUYIN, KUAISHOU, WEIBO, BILIBILI, XIAOHONGSHU
        )
    }
}

@Serializable
enum class MediaType(val label: String) {
    VIDEO("视频"),
    IMAGE_GALLERY("图集"),
    GIF("动图"),
    AUDIO("音频")
}

@Serializable
data class VideoStream(
    val id: String,
    val label: String,
    val url: String,
    val quality: String,
    val mimeType: String = "video/mp4",
    val bitrate: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val sizeBytes: Long? = null,
    val isAudioOnly: Boolean = false,
    val isGif: Boolean = false,
    val watermarkFree: Boolean = true,
    val audioUrl: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val mediaIndex: Int = 0,
    val thumbnailUrl: String? = null
)

@Serializable
data class MediaPageItem(
    val index: Int,
    val title: String,
    val durationMs: Long = 0L,
    val pageUrl: String
)

@Serializable
data class ImageItem(
    val url: String,
    val width: Int = 0,
    val height: Int = 0,
    val headers: Map<String, String> = emptyMap(),
    val liveVideoUrl: String? = null,
    val liveVideoHeaders: Map<String, String> = emptyMap()
)

enum class AssetKind(val label: String) {
    VIDEO("视频"),
    LIVE_PHOTO("实况"),
    IMAGE("图片"),
    GIF("GIF"),
    AUDIO("音频")
}

data class MediaAsset(
    val id: String,
    val kind: AssetKind,
    val label: String,
    val thumbnailUrl: String?,
    val thumbnailHeaders: Map<String, String> = emptyMap(),
    val imageItem: ImageItem? = null,
    val stream: VideoStream? = null
)

@Serializable
data class ParsedMedia(
    val id: String,
    val platform: Platform,
    val sourceUrl: String,
    val resolvedUrl: String,
    val title: String,
    val author: String,
    val authorAvatar: String? = null,
    val coverUrl: String? = null,
    val coverHeaders: Map<String, String> = emptyMap(),
    val durationMs: Long = 0L,
    val mediaType: MediaType = MediaType.VIDEO,
    val streams: List<VideoStream> = emptyList(),
    val images: List<ImageItem> = emptyList(),
    val pages: List<MediaPageItem> = emptyList(),
    val parsedAt: Long = System.currentTimeMillis()
)

/**
 * Unifies images, paired Live Photos, and distinct video/GIF streams into a selectable asset list
 * for single-tap save, multi-select, or Save All.
 */
fun ParsedMedia.toSelectableAssets(): List<MediaAsset> {
    val result = mutableListOf<MediaAsset>()
    images.forEachIndexed { idx, img ->
        val isLive = !img.liveVideoUrl.isNullOrBlank()
        result.add(
            MediaAsset(
                id = if (isLive) "live_$idx" else "img_$idx",
                kind = if (isLive) AssetKind.LIVE_PHOTO else AssetKind.IMAGE,
                label = if (isLive) "实况 ${idx + 1}" else "图片 ${idx + 1}",
                thumbnailUrl = img.url,
                thumbnailHeaders = img.headers,
                imageItem = img
            )
        )
    }

    val nonLiveVideoStreams = streams.filter { !it.isAudioOnly && !it.id.contains("_live_") }
    val hasDistinctMediaIndices = nonLiveVideoStreams.map { it.mediaIndex }.distinct().size > 1
    // Group distinct video items (e.g. X multi-video / multi-GIF tweets)
    val groupedVideos = linkedMapOf<String, VideoStream>()
    nonLiveVideoStreams.forEach { s ->
        val groupKey = when {
            hasDistinctMediaIndices -> "media_${s.mediaIndex}"
            s.label.contains(" · ") -> s.label.substringBefore(" · ").trim()
            s.isGif -> "gif_${s.url}"
            images.isNotEmpty() -> s.id
            else -> "video_0"
        }
        val existing = groupedVideos[groupKey]
        if (existing == null || s.height > existing.height || (s.height == existing.height && s.bitrate > existing.bitrate)) {
            groupedVideos[groupKey] = s
        }
    }

    val shouldIncludeVideos = images.isNotEmpty() || groupedVideos.size > 1 ||
        (mediaType == MediaType.GIF && groupedVideos.isNotEmpty())
    if (shouldIncludeVideos) {
        groupedVideos.entries.forEachIndexed { idx, (_, s) ->
            val kind = if (s.isGif || mediaType == MediaType.GIF) AssetKind.GIF else AssetKind.VIDEO
            val baseLabel = if (kind == AssetKind.GIF) "GIF" else "视频"
            result.add(
                MediaAsset(
                    id = "vid_${idx}_${s.id}",
                    kind = kind,
                    label = if (groupedVideos.size > 1) "$baseLabel ${idx + 1}" else baseLabel,
                    thumbnailUrl = s.thumbnailUrl?.takeIf { it.isNotBlank() } ?: coverUrl,
                    thumbnailHeaders = s.headers.ifEmpty { coverHeaders },
                    stream = s
                )
            )
        }
    }
    return result
}

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class DownloadTask(
    val id: String,
    val mediaId: String,
    val platform: Platform,
    val title: String,
    val qualityLabel: String,
    val coverUrl: String?,
    val coverHeaders: Map<String, String> = emptyMap(),
    val sourceUrl: String,
    val targetUrl: String,
    val audioTargetUrl: String? = null,
    val extractAudioOnly: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
    val mimeType: String = "video/mp4",
    val isGallery: Boolean = false,
    val galleryImages: List<ImageItem> = emptyList(),
    val galleryCompletedCount: Int = 0,
    val isBatch: Boolean = false,
    val batchAssets: List<MediaAsset> = emptyList(),
    val batchCompletedCount: Int = 0,
    val currentItemStatus: String? = null,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val speedBytesPerSec: Long = 0L,
    val savedUri: String? = null,
    val savedDisplayPath: String? = null,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    val progress: Float
        get() = when {
            status == DownloadStatus.COMPLETED -> 1f
            isBatch && batchAssets.isNotEmpty() ->
                (batchCompletedCount.toFloat() / batchAssets.size.toFloat()).coerceIn(0f, 1f)
            isGallery && galleryImages.isNotEmpty() ->
                (galleryCompletedCount.toFloat() / galleryImages.size.toFloat()).coerceIn(0f, 1f)
            totalBytes > 0L -> (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
}

@Serializable
data class HistoryItem(
    val id: String,
    val platform: Platform,
    val sourceUrl: String,
    val title: String,
    val author: String,
    val coverUrl: String? = null,
    val coverHeaders: Map<String, String> = emptyMap(),
    val mediaType: MediaType = MediaType.VIDEO,
    val qualityLabel: String = "",
    val sizeBytes: Long = 0L,
    val savedUri: String? = null,
    val savedDisplayPath: String? = null,
    val mimeType: String = "video/mp4",
    val downloaded: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色")
}

enum class AccentPalette(val label: String, val seedHex: Long) {
    SEAL_INDIGO("靛蓝", 0xFF4F46E5),
    SAKURA_CORAL("绯樱", 0xFFE11D48),
    EMERALD_MINT("翠羽", 0xFF059669),
    AMBER_GOLD("琥珀", 0xFFD97706)
}

enum class ProxyType(val label: String) {
    NONE("直连"),
    HTTP("HTTP"),
    SOCKS("SOCKS5")
}

enum class LivePhotoBrandProfile(val label: String, val subtitle: String) {
    AUTO("自动识别本机", "按本机品牌自动匹配 OPPO / 小米 / vivo / 通用标准"),
    OPPO("OPPO / 一加 / 真我", "注入 EXIF Oplus_8388608 + OpCamera XMP"),
    XIAOMI("小米 / 红米", "注入 EXIF 0x8897 + MVIMG_ + MicroVideo/MotionPhoto"),
    VIVO("vivo / iQOO", "标准 MotionPhoto 存入 DCIM/Camera（可选旧版双文件）"),
    GOOGLE("通用 Google 标准", "标准 MotionPhoto V2 + MicroVideo V1（Pixel/三星/荣耀）")
}

fun detectDeviceLivePhotoBrand(manufacturer: String, brand: String): LivePhotoBrandProfile {
    val combined = "$manufacturer $brand".lowercase()
    return when {
        combined.contains("oppo") ||
            combined.contains("oneplus") ||
            combined.contains("realme") ||
            combined.contains("oplus") -> LivePhotoBrandProfile.OPPO
        combined.contains("xiaomi") ||
            combined.contains("redmi") ||
            combined.contains("poco") ||
            combined.contains("blackshark") -> LivePhotoBrandProfile.XIAOMI
        combined.contains("vivo") ||
            combined.contains("iqoo") -> LivePhotoBrandProfile.VIVO
        else -> LivePhotoBrandProfile.GOOGLE
    }
}

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val amoledDark: Boolean = false,
    val dynamicColor: Boolean = false,
    val accentPalette: AccentPalette = AccentPalette.SEAL_INDIGO,
    val autoDetectClipboard: Boolean = true,
    val preferNoWatermark: Boolean = true,
    val proxyType: ProxyType = ProxyType.NONE,
    val proxyHost: String = "127.0.0.1",
    val proxyPort: Int = 7890,
    val maxConcurrentDownloads: Int = 2,
    val enablePublicApiFallback: Boolean = true,
    val preferPublicApi: Boolean = false,
    val saveLivePhotoAsMotionPhoto: Boolean = true,
    val livePhotoBrandProfile: LivePhotoBrandProfile = LivePhotoBrandProfile.AUTO,
    val livePhotoSaveToCameraDir: Boolean = true,
    val vivoLegacyDualFileMode: Boolean = false,
    val alsoSaveLivePhotoVideo: Boolean = false,
    val saveXAnimatedGifAsGif: Boolean = true,
    val gifWechatOptimize: Boolean = true,
    val organizeByPlatformFolder: Boolean = false,
    val filenameTemplate: String = "{title}",
    val customFallbackApiUrl: String = "",
    val autoCheckUpdate: Boolean = true,
    val ignoredUpdateVersion: String = "",
    val lastUpdateCheckMs: Long = 0L,
    val githubMirrorPrefix: String = "",
    val cookies: Map<String, String> = emptyMap()
) {
    val isProxyEnabled: Boolean
        get() = proxyType != ProxyType.NONE && proxyHost.isNotBlank() && proxyPort in 1..65535
}

data class ParseStep(
    val message: String,
    val progress: Float
)

class ParseException(
    override val message: String,
    val hint: String? = null,
    val platform: Platform? = null,
    cause: Throwable? = null
) : Exception(message, cause)

fun sanitizeFileName(raw: String, maxLength: Int = 80): String {
    val cleaned = raw
        .replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]+"), "_")
        .replace(Regex("[\\p{Cntrl}]"), "")
        .replace(Regex("_+"), "_")
        .trim(' ', '.', '_')
    val fallback = if (cleaned.isBlank()) "sns_video_${System.currentTimeMillis()}" else cleaned
    return if (fallback.length > maxLength) fallback.substring(0, maxLength).trim(' ', '.', '_') else fallback
}

fun formatDownloadFilename(
    template: String,
    title: String,
    author: String,
    platform: Platform,
    id: String,
    dateStr: String = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date()),
    maxLength: Int = 80
): String {
    val effectiveTemplate = template.trim().ifBlank { "{title}" }
    val raw = effectiveTemplate
        .replace("{title}", title.ifBlank { id })
        .replace("{author}", author.ifBlank { platform.shortLabel })
        .replace("{platform}", platform.shortLabel)
        .replace("{date}", dateStr)
        .replace("{id}", id)
    return sanitizeFileName(raw, maxLength)
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "未知大小"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> String.format("%.2f GB", bytes / gb)
        bytes >= mb -> String.format("%.2f MB", bytes / mb)
        bytes >= kb -> String.format("%.1f KB", bytes / kb)
        else -> "$bytes B"
    }
}

fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0L) return ""
    val totalSeconds = durationMs / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format("%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format("%02d:%02d", minutes, seconds)
    }
}
