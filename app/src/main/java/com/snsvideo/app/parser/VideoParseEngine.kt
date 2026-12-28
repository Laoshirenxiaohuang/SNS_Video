package com.snsvideo.app.parser

import com.snsvideo.app.model.AppSettings
import com.snsvideo.app.model.ParseException
import com.snsvideo.app.model.ParseStep
import com.snsvideo.app.model.ParsedMedia
import com.snsvideo.app.model.Platform
import com.snsvideo.app.network.GuestSessionManager
import com.snsvideo.app.network.NetworkClientProvider
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class VideoParseEngine(
    private val network: NetworkClientProvider,
    private val guestSessions: GuestSessionManager
) {
    private val parsers: List<PlatformParser> = listOf(
        XTwitterParser(network),
        DouyinParser(network, guestSessions),
        KuaishouParser(network, guestSessions),
        WeiboParser(network, guestSessions),
        BilibiliParser(network, guestSessions),
        XiaohongshuParser(network)
    )

    private val publicApiParser = PublicApiParser(network)
    private val customApiParser = CustomApiParser(network)

    suspend fun parseFromInput(
        rawInput: String,
        settings: AppSettings,
        onProgress: (ParseStep) -> Unit = {}
    ): ParsedMedia {
        onProgress(ParseStep("正在提取链接…", 0.08f))
        val extractedUrl = UrlExtractor.extractFirstUrl(rawInput)
            ?: throw ParseException(
                message = "未在输入内容中找到有效链接",
                hint = "支持粘贴包含 http:// 或 https:// 的完整分享文案"
            )

        var resolvedUrl = extractedUrl
        val visitedUrls = mutableListOf(extractedUrl)
        var detectedPlatform = PlatformDetector.detect(extractedUrl)

        var redirectCookies: Map<String, String> = emptyMap()

        if (PlatformDetector.isShortLink(extractedUrl) || detectedPlatform == Platform.CUSTOM) {
            onProgress(ParseStep("正在展开短链接跳转…", 0.2f))
            val redirectResult = network.resolveRedirects(
                url = extractedUrl,
                settings = settings,
                headers = mapOf("User-Agent" to NetworkClientProvider.MOBILE_SAFARI_UA)
            )
            resolvedUrl = redirectResult.finalUrl
            visitedUrls.addAll(redirectResult.visitedUrls)
            redirectCookies = redirectResult.cookies
            detectedPlatform = PlatformDetector.detect(resolvedUrl)
        }

        val targetParser = parsers.firstOrNull { it.platform == detectedPlatform }
        var nativeError: Throwable? = null
        val canUsePublicApi = settings.enablePublicApiFallback && detectedPlatform != Platform.X_TWITTER

        // Option A: User enabled "prefer public API first"
        if (settings.preferPublicApi && canUsePublicApi) {
            val publicResult = runCatching {
                publicApiParser.parse(extractedUrl, resolvedUrl, detectedPlatform, settings, onProgress)
            }.getOrNull()
            if (publicResult != null) {
                onProgress(ParseStep("已通过内置公益 API 完成解析", 1f))
                return WatermarkSanitizer.sanitizeMedia(publicResult, settings.preferNoWatermark)
            }
        }

        // Primary native parser (includes live-verified Douyin amemv, Bilibili SPI, Weibo visitor, X fxtwitter/vxtwitter)
        if (targetParser != null) {
            try {
                val result = targetParser.parse(
                    sourceUrl = extractedUrl,
                    resolvedUrl = resolvedUrl,
                    visitedUrls = visitedUrls.distinct(),
                    redirectCookies = redirectCookies,
                    settings = settings,
                    onProgress = onProgress
                )
                onProgress(ParseStep("解析完成", 1f))
                return WatermarkSanitizer.sanitizeMedia(result, settings.preferNoWatermark)
            } catch (e: Throwable) {
                nativeError = e
            }
        }

        // Automatic fallback to built-in free public API (api.bugpk.com)
        if (!settings.preferPublicApi && canUsePublicApi) {
            val publicResult = runCatching {
                publicApiParser.parse(extractedUrl, resolvedUrl, detectedPlatform, settings, onProgress)
            }.getOrNull()
            if (publicResult != null) {
                onProgress(ParseStep("已通过内置公益 API 完成解析", 1f))
                return WatermarkSanitizer.sanitizeMedia(publicResult, settings.preferNoWatermark)
            }
        }

        // Fallback to user-configured Cobalt/custom API if available
        val customEndpoint = settings.customFallbackApiUrl.trim()
        if (customEndpoint.isNotBlank()) {
            try {
                val fallback = customApiParser.parse(
                    sourceUrl = extractedUrl,
                    detectedPlatform = detectedPlatform,
                    endpointUrl = customEndpoint,
                    settings = settings,
                    onProgress = onProgress
                )
                onProgress(ParseStep("已通过备用接口完成解析", 1f))
                return WatermarkSanitizer.sanitizeMedia(fallback, settings.preferNoWatermark)
            } catch (fallbackErr: Throwable) {
                throw mapFriendlyException(nativeError ?: fallbackErr, detectedPlatform, settings)
            }
        }

        if (nativeError != null) {
            throw mapFriendlyException(nativeError, detectedPlatform, settings)
        }

        throw ParseException(
            message = "暂不支持直接解析 ${UrlExtractor.safeHost(resolvedUrl).ifBlank { "该链接" }}",
            hint = "目前已内置 X、抖音、快手、微博、B站、小红书原生解析；如需扩展其他平台，请在「设置 -> 备用解析 API」配置 Cobalt 兼容接口。"
        )
    }

    private fun mapFriendlyException(
        error: Throwable,
        platform: Platform,
        settings: AppSettings
    ): ParseException {
        if (error is ParseException) {
            return if (error.platform == null) {
                ParseException(error.message, error.hint, platform, error.cause)
            } else error
        }

        val isNetworkError = error is SocketTimeoutException ||
            error is UnknownHostException ||
            error is IOException

        if (isNetworkError && platform == Platform.X_TWITTER && !settings.isProxyEnabled) {
            return ParseException(
                message = "连接 X / Twitter 超时或网络不可达",
                hint = "请在「设置 -> 代理配置」中填入可用的 HTTP 或 SOCKS5 代理地址后重试。",
                platform = platform,
                cause = error
            )
        }
        if (isNetworkError) {
            return ParseException(
                message = "网络请求失败：${error.message ?: error.javaClass.simpleName}",
                hint = "请检查网络连接或代理设置是否正常。",
                platform = platform,
                cause = error
            )
        }
        return ParseException(
            message = error.message ?: "解析过程中发生未知错误",
            hint = "可尝试一键刷新游客 Cookie、网页登录获取 Cookie 或配置备用解析 API。",
            platform = platform,
            cause = error
        )
    }
}
