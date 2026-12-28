package com.snsvideo.app

import com.snsvideo.app.model.AppSettings
import com.snsvideo.app.model.MediaType
import com.snsvideo.app.model.Platform
import com.snsvideo.app.network.GuestSessionManager
import com.snsvideo.app.network.NetworkClientProvider
import com.snsvideo.app.parser.VideoParseEngine
import com.snsvideo.app.parser.WatermarkSanitizer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Live end-to-end integration tests that run the REAL VideoParseEngine against live domestic platforms
 * and verify that the returned media URLs actually respond HTTP 200/206 with valid media content types.
 *
 * Skipped during normal offline builds; run explicitly with:
 *   gradle testDebugUnitTest --tests "com.snsvideo.app.LiveDomesticPlatformsIntegrationTest" -DrunLiveTests=true
 */
class LiveDomesticPlatformsIntegrationTest {

    private fun checkLiveEnabled() {
        assumeTrue(
            "Skipping live network test (pass -DrunLiveTests=true to enable)",
            System.getProperty("runLiveTests") == "true"
        )
    }

    private fun assertDownloadable(
        network: NetworkClientProvider,
        settings: AppSettings,
        url: String,
        headers: Map<String, String>,
        expectedTypePrefix: String
    ) {
        val reqBuilder = Request.Builder()
            .url(url)
            .get()
            .header("Range", "bytes=0-1023")
        headers.forEach { (k, v) ->
            if (v.isNotBlank()) reqBuilder.header(k, v)
        }
        network.downloadClient(settings).newCall(reqBuilder.build()).execute().use { resp ->
            val ct = resp.header("Content-Type").orEmpty()
            println("  DOWNLOAD_CHECK code=${resp.code} content-type=$ct url=${url.take(90)}...")
            assertTrue("Expected HTTP 200/206 for $url but got ${resp.code}", resp.code == 200 || resp.code == 206)
            assertTrue(
                "Expected Content-Type starting with $expectedTypePrefix but got '$ct'",
                ct.startsWith(expectedTypePrefix, ignoreCase = true) || ct.contains("octet-stream", ignoreCase = true)
            )
        }
    }

    @Test
    fun liveDouyinVideoParsesAndDownloads() = runBlocking {
        checkLiveEnabled()
        val network = NetworkClientProvider()
        val guest = GuestSessionManager(network)
        val engine = VideoParseEngine(network, guest)
        // Public API disabled to prove native zero-cookie parser works directly!
        val settings = AppSettings(enablePublicApiFallback = false)

        val media = engine.parseFromInput("https://www.douyin.com/video/7372484719365098803", settings)
        println("LIVE_DOUYIN: title=${media.title} author=${media.author} streams=${media.streams.size}")
        assertEquals(Platform.DOUYIN, media.platform)
        assertTrue("Douyin streams must not be empty", media.streams.isNotEmpty())
        val videoStream = media.streams.first { !it.isAudioOnly }
        assertTrue("Douyin stream must not contain /playwm/", !videoStream.url.contains("/playwm/"))
        assertTrue("Douyin stream must not contain watermark=1", !videoStream.url.contains("watermark=1"))
        assertTrue("Douyin stream must not contain logo_type=", !videoStream.url.contains("logo_type="))
        assertDownloadable(network, settings, videoStream.url, videoStream.headers, "video/")
    }

    @Test
    fun liveWeiboOslargeImageDownloadsWatermarkFree() = runBlocking {
        checkLiveEnabled()
        val network = NetworkClientProvider()
        val guest = GuestSessionManager(network)
        val settings = AppSettings(enablePublicApiFallback = false)

        val cookie = guest.getOrFetchGuestCookie(Platform.WEIBO, settings, forceRefresh = true)
        assertTrue("Weibo genvisitor2 guest cookie required", cookie?.contains("SUB=") == true)

        val headers = mapOf(
            "User-Agent" to NetworkClientProvider.DESKTOP_CHROME_UA,
            "Referer" to "https://weibo.com/",
            "X-Requested-With" to "XMLHttpRequest",
            "Cookie" to cookie!!
        )
        val feedResp = network.getString(
            url = "https://weibo.com/ajax/feed/hottimeline?since_id=0&refresh=0&group_id=102803&containerid=102803&extparam=discover%7Cnew_feed&max_id=0&count=15",
            settings = settings,
            headers = headers
        )
        assertEquals(200, feedResp.code)
        val json = Json { ignoreUnknownKeys = true }
        val statuses = json.parseToJsonElement(feedResp.body).jsonObject["statuses"]?.jsonArray
        assertTrue("Weibo hottimeline statuses must not be empty", !statuses.isNullOrEmpty())

        var rawLargeUrl: String? = null
        for (elem in statuses!!) {
            val status = elem.jsonObject
            val picInfos = status["pic_infos"]?.jsonObject ?: continue
            val firstEntry = picInfos.values.firstOrNull()?.jsonObject ?: continue
            val candidate = firstEntry["largest"]?.jsonObject?.get("url")?.jsonPrimitive?.content
            if (!candidate.isNullOrBlank()) {
                rawLargeUrl = candidate
                break
            }
        }
        assertTrue("Expected at least one image post in Weibo hottimeline", !rawLargeUrl.isNullOrBlank())
        val oslargeUrl = WatermarkSanitizer.sanitizeImageUrl(Platform.WEIBO, rawLargeUrl!!)
        println("LIVE_WEIBO_WATERMARK_FREE: raw=$rawLargeUrl -> clean=$oslargeUrl")
        assertTrue("Expected /oslarge/ rewrite, got $oslargeUrl", oslargeUrl.contains("/oslarge/"))
        assertDownloadable(
            network,
            settings,
            oslargeUrl,
            mapOf("User-Agent" to NetworkClientProvider.DESKTOP_CHROME_UA, "Referer" to "https://weibo.com/"),
            "image/"
        )
    }

    @Test
    fun liveKuaishouGalleryParsesAndDownloads() = runBlocking {
        checkLiveEnabled()
        val network = NetworkClientProvider()
        val guest = GuestSessionManager(network)
        val engine = VideoParseEngine(network, guest)
        val settings = AppSettings(enablePublicApiFallback = false)

        val media = engine.parseFromInput("https://v.kuaishou.com/2DM5HN6", settings)
        println("LIVE_KUAISHOU: type=${media.mediaType} title=${media.title} author=${media.author} images=${media.images.size} streams=${media.streams.size}")
        assertEquals(Platform.KUAISHOU, media.platform)
        assertEquals(MediaType.IMAGE_GALLERY, media.mediaType)
        assertTrue("Kuaishou gallery should contain >=10 images, got ${media.images.size}", media.images.size >= 10)
        val firstImg = media.images.first()
        assertDownloadable(network, settings, firstImg.url, firstImg.headers, "image/")
    }

    @Test
    fun liveBilibiliVideoParsesAndDownloads() = runBlocking {
        checkLiveEnabled()
        val network = NetworkClientProvider()
        val guest = GuestSessionManager(network)
        val engine = VideoParseEngine(network, guest)
        val settings = AppSettings(enablePublicApiFallback = false)

        val media = engine.parseFromInput("https://www.bilibili.com/video/BV1GJ411x7h7", settings)
        println("LIVE_BILIBILI: title=${media.title} author=${media.author} streams=${media.streams.size}")
        assertEquals(Platform.BILIBILI, media.platform)
        assertTrue("Bilibili streams must not be empty", media.streams.isNotEmpty())
        val stream = media.streams.first()
        assertDownloadable(network, settings, stream.url, stream.headers, "video/")
    }

    @Test
    fun liveWeiboGuestCookieAndAjaxReachable() = runBlocking {
        checkLiveEnabled()
        val network = NetworkClientProvider()
        val guest = GuestSessionManager(network)
        val settings = AppSettings(enablePublicApiFallback = false)

        val cookie = guest.getOrFetchGuestCookie(Platform.WEIBO, settings, forceRefresh = true)
        println("LIVE_WEIBO_COOKIE: len=${cookie?.length ?: 0} hasSub=${cookie?.contains("SUB=") == true}")
        assertTrue("Weibo genvisitor2 guest cookie must contain SUB=", cookie?.contains("SUB=") == true)

        val resp = network.getString(
            url = "https://weibo.com/ajax/statuses/show?id=RxIUc9zk2",
            settings = settings,
            headers = mapOf(
                "User-Agent" to NetworkClientProvider.DESKTOP_CHROME_UA,
                "Referer" to "https://weibo.com/",
                "X-Requested-With" to "XMLHttpRequest",
                "Cookie" to cookie!!
            )
        )
        println("LIVE_WEIBO_AJAX: code=${resp.code} isJson=${resp.body.trimStart().startsWith("{")} ok=${resp.body.contains("\"ok\":1")}")
        assertEquals(200, resp.code)
        assertTrue("Weibo ajax/statuses/show should return JSON ok=1", resp.body.contains("\"ok\":1"))
    }

    @Test
    fun liveWeiboStaleCookieAutoRefreshesFast() = runBlocking {
        checkLiveEnabled()
        val network = NetworkClientProvider()
        val guest = GuestSessionManager(network)
        val engine = VideoParseEngine(network, guest)
        // Intentionally inject a stale/invalid Weibo cookie and disable public API fallback
        val settings = AppSettings(
            enablePublicApiFallback = false,
            cookies = mapOf(Platform.WEIBO.name to "SUB=stale_expired_cookie_value")
        )
        val start = System.currentTimeMillis()
        val err = try {
            engine.parseFromInput("https://weibo.com/1784473157/RxIUc9zk2", settings)
            null
        } catch (e: Exception) {
            e
        }
        val elapsedMs = System.currentTimeMillis() - start
        println("LIVE_WEIBO_SPEED: elapsed=${elapsedMs}ms result=${err?.message ?: "MEDIA_PARSED"}")
        // Must recover fast (< 4 seconds) and recognize the post (no timeout hang)
        assertTrue("Weibo parse with stale cookie took too long: ${elapsedMs}ms", elapsedMs < 4000L)
        if (err != null) {
            assertTrue(
                "Expected valid auto-refreshed post recognition ('未包含可下载'), got: ${err.message}",
                err.message?.contains("未包含可下载") == true
            )
        }
    }
}
