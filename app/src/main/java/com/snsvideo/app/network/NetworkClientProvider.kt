package com.snsvideo.app.network

import com.snsvideo.app.model.AppSettings
import com.snsvideo.app.model.Platform
import com.snsvideo.app.model.ProxyType
import com.snsvideo.app.parser.PlatformDetector
import com.snsvideo.app.parser.WatermarkSanitizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

data class RedirectResult(
    val finalUrl: String,
    val visitedUrls: List<String>,
    val cookies: Map<String, String>
)

data class HttpResponseData(
    val code: Int,
    val body: String,
    val finalUrl: String,
    val headers: Map<String, List<String>>
) {
    val isSuccessful: Boolean get() = code in 200..299
}

class NetworkClientProvider {

    @Volatile
    var latestSettings: AppSettings = AppSettings()

    private var cachedProxyKey: String? = null
    private var cachedApiClient: OkHttpClient? = null
    private var cachedFastClient: OkHttpClient? = null
    private var cachedFastNoRedirectClient: OkHttpClient? = null
    private var cachedDownloadClient: OkHttpClient? = null
    private var cachedNoRedirectClient: OkHttpClient? = null
    private var cachedImageClient: OkHttpClient? = null

    @Synchronized
    private fun proxyKey(settings: AppSettings): String {
        return "${settings.proxyType}|${settings.proxyHost.trim()}|${settings.proxyPort}"
    }

    private fun buildBaseBuilder(settings: AppSettings): OkHttpClient.Builder {
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
        if (settings.isProxyEnabled) {
            val type = when (settings.proxyType) {
                ProxyType.HTTP -> Proxy.Type.HTTP
                ProxyType.SOCKS -> Proxy.Type.SOCKS
                ProxyType.NONE -> Proxy.Type.DIRECT
            }
            if (type != Proxy.Type.DIRECT) {
                builder.proxy(Proxy(type, InetSocketAddress(settings.proxyHost.trim(), settings.proxyPort)))
            }
        }
        return builder
    }

    @Synchronized
    private fun ensureClients(settings: AppSettings) {
        val key = proxyKey(settings)
        if (key == cachedProxyKey && cachedApiClient != null) return
        cachedProxyKey = key
        cachedApiClient = buildBaseBuilder(settings)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
        cachedFastClient = buildBaseBuilder(settings)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
        cachedFastNoRedirectClient = buildBaseBuilder(settings)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        cachedDownloadClient = buildBaseBuilder(settings)
            .readTimeout(90, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
        cachedNoRedirectClient = buildBaseBuilder(settings)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        cachedImageClient = buildBaseBuilder(settings)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .addInterceptor { chain ->
                val req = chain.request()
                val resp = chain.proceed(req)
                if (!resp.isSuccessful && (resp.code == 404 || resp.code == 403)) {
                    val fallback = WatermarkSanitizer.weiboOslargeFallbackUrl(req.url.toString())
                    if (fallback != null) {
                        resp.close()
                        val retryReq = req.newBuilder().url(fallback).build()
                        return@addInterceptor chain.proceed(retryReq)
                    }
                }
                resp
            }
            .build()
    }

    fun imageClient(settings: AppSettings = latestSettings): OkHttpClient {
        ensureClients(settings)
        return cachedImageClient!!
    }

    val dynamicImageCallFactory: Call.Factory = Call.Factory { request ->
        imageClient(latestSettings).newCall(request)
    }

    fun apiClient(settings: AppSettings): OkHttpClient {
        ensureClients(settings)
        return cachedApiClient!!
    }

    fun fastClient(settings: AppSettings): OkHttpClient {
        ensureClients(settings)
        return cachedFastClient!!
    }

    fun fastNoRedirectClient(settings: AppSettings): OkHttpClient {
        ensureClients(settings)
        return cachedFastNoRedirectClient!!
    }

    fun downloadClient(settings: AppSettings): OkHttpClient {
        ensureClients(settings)
        return cachedDownloadClient!!
    }

    fun noRedirectClient(settings: AppSettings): OkHttpClient {
        ensureClients(settings)
        return cachedNoRedirectClient!!
    }

    suspend fun getString(
        url: String,
        settings: AppSettings,
        headers: Map<String, String> = emptyMap()
    ): HttpResponseData = executeGet(apiClient(settings), url, headers)

    suspend fun getStringFast(
        url: String,
        settings: AppSettings,
        headers: Map<String, String> = emptyMap()
    ): HttpResponseData = executeGet(fastClient(settings), url, headers)

    private suspend fun executeGet(
        client: OkHttpClient,
        url: String,
        headers: Map<String, String>
    ): HttpResponseData = withContext(Dispatchers.IO) {
        val requestBuilder = Request.Builder().url(url).get()
        headers.forEach { (k, v) ->
            if (v.isNotBlank()) requestBuilder.header(k, v)
        }
        client.newCall(requestBuilder.build()).execute().use { response ->
            val body = response.body?.string().orEmpty()
            HttpResponseData(
                code = response.code,
                body = body,
                finalUrl = response.request.url.toString(),
                headers = response.headers.toMultimap()
            )
        }
    }

    suspend fun post(
        url: String,
        body: RequestBody,
        settings: AppSettings,
        headers: Map<String, String> = emptyMap()
    ): HttpResponseData = withContext(Dispatchers.IO) {
        val requestBuilder = Request.Builder().url(url).post(body)
        headers.forEach { (k, v) ->
            if (v.isNotBlank()) requestBuilder.header(k, v)
        }
        apiClient(settings).newCall(requestBuilder.build()).execute().use { response ->
            val respBody = response.body?.string().orEmpty()
            HttpResponseData(
                code = response.code,
                body = respBody,
                finalUrl = response.request.url.toString(),
                headers = response.headers.toMultimap()
            )
        }
    }

    suspend fun postJson(
        url: String,
        json: String,
        settings: AppSettings,
        headers: Map<String, String> = emptyMap()
    ): HttpResponseData {
        val body = json.toRequestBody("application/json; charset=utf-8".toMediaType())
        return post(url, body, settings, headers)
    }

    suspend fun resolveRedirects(
        url: String,
        settings: AppSettings,
        headers: Map<String, String> = mapOf("User-Agent" to MOBILE_SAFARI_UA),
        maxHops: Int = 6,
        stopOnPlatformUrl: Boolean = true
    ): RedirectResult = withContext(Dispatchers.IO) {
        val client = fastNoRedirectClient(settings)
        val visited = mutableListOf<String>()
        val cookieMap = linkedMapOf<String, String>()
        var current = url

        repeat(maxHops) {
            if (visited.contains(current)) return@repeat
            visited.add(current)

            val requestBuilder = Request.Builder().url(current).get()
            headers.forEach { (k, v) ->
                if (v.isNotBlank()) requestBuilder.header(k, v)
            }
            if (cookieMap.isNotEmpty() && !headers.keys.any { it.equals("Cookie", ignoreCase = true) }) {
                requestBuilder.header("Cookie", cookieMap.entries.joinToString("; ") { "${it.key}=${it.value}" })
            }

            try {
                client.newCall(requestBuilder.build()).execute().use { response ->
                    response.headers("Set-Cookie").forEach { rawCookie ->
                        val pair = rawCookie.substringBefore(";").trim()
                        val eqIdx = pair.indexOf('=')
                        if (eqIdx > 0) {
                            cookieMap[pair.substring(0, eqIdx).trim()] = pair.substring(eqIdx + 1).trim()
                        }
                    }

                    val location = response.header("Location")
                    if (response.code in 300..399 && !location.isNullOrBlank()) {
                        val resolved = response.request.url.resolve(location)?.toString()
                            ?: return@withContext RedirectResult(current, visited, cookieMap)
                        current = resolved
                        // Stop immediately once we land on a full platform URL (saves redundant HTML GET)
                        if (stopOnPlatformUrl &&
                            !PlatformDetector.isShortLink(resolved) &&
                            PlatformDetector.detect(resolved) != Platform.CUSTOM
                        ) {
                            visited.add(resolved)
                            return@withContext RedirectResult(resolved, visited, cookieMap)
                        }
                    } else {
                        return@withContext RedirectResult(current, visited, cookieMap)
                    }
                }
            } catch (_: IOException) {
                return@withContext RedirectResult(current, visited, cookieMap)
            }
        }
        RedirectResult(current, visited, cookieMap)
    }

    fun getCookieFor(platform: Platform, settings: AppSettings): String? {
        return settings.cookies[platform.name]?.trim()?.takeIf { it.isNotBlank() }
    }

    companion object {
        const val MOBILE_SAFARI_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1"
        const val MOBILE_ANDROID_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        const val DESKTOP_CHROME_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    }
}
