package com.snsvideo.app.network

import com.snsvideo.app.model.AppSettings
import com.snsvideo.app.model.Platform
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

enum class CookieStatus(val label: String) {
    NONE("未配置"),
    GUEST("游客态"),
    LOGGED_IN("已登录")
}

data class PlatformCookieProfile(
    val loginUrl: String,
    val cookieDomains: List<String>,
    val authKeyHints: List<String>,
    val guestKeyHints: List<String>,
    val supportsAutoGuest: Boolean,
    val preferDesktopUa: Boolean = false
)

object CookieUtils {
    fun parseCookieString(raw: String?): LinkedHashMap<String, String> {
        val result = linkedMapOf<String, String>()
        if (raw.isNullOrBlank()) return result
        val cleaned = raw.trim()
            .removePrefix("Cookie:")
            .removePrefix("cookie:")
            .replace("\r", "")
            .replace("\n", "; ")
        cleaned.split(";").forEach { segment ->
            val trimmed = segment.trim()
            val eqIdx = trimmed.indexOf('=')
            if (eqIdx > 0) {
                val key = trimmed.substring(0, eqIdx).trim()
                val value = trimmed.substring(eqIdx + 1).trim()
                if (key.isNotBlank() && value.isNotBlank()) {
                    result[key] = value
                }
            }
        }
        return result
    }

    fun mergeCookies(vararg rawStrings: String?): String {
        val merged = linkedMapOf<String, String>()
        rawStrings.forEach { raw ->
            parseCookieString(raw).forEach { (k, v) -> merged[k] = v }
        }
        return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun mergeCookieMap(base: String?, extra: Map<String, String>): String {
        val merged = parseCookieString(base)
        extra.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) {
                merged[k.trim()] = v.trim()
            }
        }
        return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun countPairs(raw: String?): Int = parseCookieString(raw).size

    fun cookieProfileFor(platform: Platform): PlatformCookieProfile {
        return when (platform) {
            Platform.DOUYIN -> PlatformCookieProfile(
                loginUrl = "https://www.douyin.com/",
                cookieDomains = listOf(
                    "https://www.douyin.com",
                    "https://m.douyin.com",
                    "https://www.iesdouyin.com"
                ),
                authKeyHints = listOf("sessionid", "sessionid_ss", "sid_tt"),
                guestKeyHints = listOf("ttwid", "s_v_web_id"),
                supportsAutoGuest = true
            )
            Platform.WEIBO -> PlatformCookieProfile(
                loginUrl = "https://m.weibo.cn/",
                cookieDomains = listOf(
                    "https://m.weibo.cn",
                    "https://weibo.com",
                    "https://passport.weibo.cn"
                ),
                authKeyHints = listOf("SUB", "SSOLoginState"),
                guestKeyHints = listOf("SUB", "SUBP"),
                supportsAutoGuest = true
            )
            Platform.KUAISHOU -> PlatformCookieProfile(
                loginUrl = "https://www.kuaishou.com/",
                cookieDomains = listOf(
                    "https://www.kuaishou.com",
                    "https://m.kuaishou.com",
                    "https://c.kuaishou.com",
                    "https://v.m.chenzhongtech.com"
                ),
                authKeyHints = listOf("kuaishou.server.web_st", "userId", "passToken"),
                guestKeyHints = listOf("did", "didv"),
                supportsAutoGuest = true
            )
            Platform.X_TWITTER -> PlatformCookieProfile(
                loginUrl = "https://x.com/i/flow/login",
                cookieDomains = listOf(
                    "https://x.com",
                    "https://twitter.com"
                ),
                authKeyHints = listOf("auth_token", "ct0"),
                guestKeyHints = listOf("guest_id", "ct0"),
                supportsAutoGuest = false
            )
            Platform.BILIBILI -> PlatformCookieProfile(
                loginUrl = "https://passport.bilibili.com/h5-app/passport/login",
                cookieDomains = listOf(
                    "https://www.bilibili.com",
                    "https://m.bilibili.com",
                    "https://api.bilibili.com"
                ),
                authKeyHints = listOf("SESSDATA", "DedeUserID"),
                guestKeyHints = listOf("buvid3", "buvid4"),
                supportsAutoGuest = true
            )
            Platform.XIAOHONGSHU -> PlatformCookieProfile(
                loginUrl = "https://www.xiaohongshu.com/explore",
                cookieDomains = listOf(
                    "https://www.xiaohongshu.com",
                    "https://edith.xiaohongshu.com"
                ),
                authKeyHints = listOf("web_session"),
                guestKeyHints = listOf("a1", "webId"),
                supportsAutoGuest = false
            )
            Platform.CUSTOM -> PlatformCookieProfile(
                loginUrl = "",
                cookieDomains = emptyList(),
                authKeyHints = emptyList(),
                guestKeyHints = emptyList(),
                supportsAutoGuest = false
            )
        }
    }

    fun classifyCookieStatus(platform: Platform, cookie: String?): CookieStatus {
        val pairs = parseCookieString(cookie)
        if (pairs.isEmpty()) return CookieStatus.NONE
        val profile = cookieProfileFor(platform)
        // Weibo guest visitor cookie sets SUB + SUBP without SSOLoginState; distinguish logged-in when SSOLoginState present
        if (platform == Platform.WEIBO) {
            return when {
                pairs.containsKey("SSOLoginState") -> CookieStatus.LOGGED_IN
                pairs.containsKey("SUB") || pairs.containsKey("SUBP") -> CookieStatus.GUEST
                else -> CookieStatus.GUEST
            }
        }
        return when {
            profile.authKeyHints.any { pairs.containsKey(it) } -> CookieStatus.LOGGED_IN
            profile.guestKeyHints.any { pairs.containsKey(it) } -> CookieStatus.GUEST
            else -> CookieStatus.GUEST
        }
    }
}

class GuestSessionManager(
    private val network: NetworkClientProvider
) {
    private val cache = ConcurrentHashMap<Platform, String>()

    fun invalidateCache(platform: Platform) {
        cache.remove(platform)
    }

    suspend fun getOrFetchGuestCookie(
        platform: Platform,
        settings: AppSettings,
        forceRefresh: Boolean = false
    ): String? {
        if (!forceRefresh) {
            cache[platform]?.takeIf { it.isNotBlank() }?.let { return it }
        }
        val fetched = when (platform) {
            Platform.BILIBILI -> fetchBilibiliGuestCookie(settings)
            Platform.WEIBO -> fetchWeiboGuestCookie(settings)
            Platform.DOUYIN -> fetchDouyinGuestCookie(settings)
            Platform.KUAISHOU -> generateKuaishouGuestCookie()
            else -> null
        }
        if (!fetched.isNullOrBlank()) {
            cache[platform] = fetched
        }
        return fetched
    }

    suspend fun bootstrapAllGuestCookies(settings: AppSettings): Map<Platform, String> = coroutineScope {
        val bili = async { Platform.BILIBILI to runCatching { getOrFetchGuestCookie(Platform.BILIBILI, settings, forceRefresh = true) }.getOrNull() }
        val weibo = async { Platform.WEIBO to runCatching { getOrFetchGuestCookie(Platform.WEIBO, settings, forceRefresh = true) }.getOrNull() }
        val douyin = async { Platform.DOUYIN to runCatching { getOrFetchGuestCookie(Platform.DOUYIN, settings, forceRefresh = true) }.getOrNull() }
        val kuaishou = async { Platform.KUAISHOU to runCatching { getOrFetchGuestCookie(Platform.KUAISHOU, settings, forceRefresh = true) }.getOrNull() }

        buildMap {
            listOf(bili.await(), weibo.await(), douyin.await(), kuaishou.await()).forEach { (platform, cookie) ->
                if (!cookie.isNullOrBlank()) {
                    put(platform, cookie)
                }
            }
        }
    }

    suspend fun fetchBilibiliGuestCookie(settings: AppSettings): String? {
        return runCatching {
            val resp = network.getString(
                url = "https://api.bilibili.com/x/frontend/finger/spi",
                settings = settings,
                headers = mapOf(
                    "User-Agent" to NetworkClientProvider.DESKTOP_CHROME_UA,
                    "Referer" to "https://www.bilibili.com/"
                )
            )
            if (resp.isSuccessful && resp.body.isNotBlank()) {
                parseBilibiliSpiJson(resp.body, System.currentTimeMillis() / 1000L)
            } else {
                null
            }
        }.getOrNull()
    }

    suspend fun fetchWeiboGuestCookie(settings: AppSettings): String? {
        // Primary: modern genvisitor2 endpoint (live-verified HTTP 200 in 1 request, unlocks ajax/statuses/show)
        val modernCookie = runCatching {
            val body = FormBody.Builder()
                .add("cb", "visitor_gray_callback")
                .add("tid", "")
                .add("from", "weibo")
                .build()
            val resp = network.post(
                url = "https://passport.weibo.com/visitor/genvisitor2",
                body = body,
                settings = settings,
                headers = mapOf(
                    "User-Agent" to NetworkClientProvider.DESKTOP_CHROME_UA,
                    "Referer" to "https://passport.weibo.com/"
                )
            )
            parseWeiboIncarnateCookie(resp.body) ?: extractSubFromSetCookie(resp.headers)
        }.getOrNull()
        if (!modernCookie.isNullOrBlank()) return modernCookie

        // Legacy fallback: genvisitor -> incarnate
        return runCatching {
            val genBody = FormBody.Builder()
                .add("cb", "gen_callback")
                .add("fp", """{"os":"1","browser":"Chrome126,0,0,0","fonts":"undefined","screenInfo":"1920*1080*24","plugins":""}""")
                .build()
            val genResp = network.post(
                url = "https://passport.weibo.com/visitor/genvisitor",
                body = genBody,
                settings = settings,
                headers = mapOf("User-Agent" to NetworkClientProvider.DESKTOP_CHROME_UA)
            )
            val tid = Regex(""""tid"\s*:\s*"([^"]+)"""").find(genResp.body)?.groupValues?.getOrNull(1)
                ?: return@runCatching null
            val incarnateUrl =
                "https://passport.weibo.com/visitor/visitor?a=incarnate&t=${URLEncoder.encode(tid, "UTF-8")}&w=2&c=095&gc=&cb=cross_domain&from=weibo"
            val incResp = network.getString(
                url = incarnateUrl,
                settings = settings,
                headers = mapOf("User-Agent" to NetworkClientProvider.DESKTOP_CHROME_UA)
            )
            parseWeiboIncarnateCookie(incResp.body)
        }.getOrNull()
    }

    private fun extractSubFromSetCookie(headers: Map<String, List<String>>): String? {
        val setCookies = headers.entries
            .firstOrNull { it.key.equals("Set-Cookie", ignoreCase = true) }
            ?.value
            .orEmpty()
        var sub: String? = null
        var subp: String? = null
        setCookies.forEach { raw ->
            val pair = raw.substringBefore(";").trim()
            if (pair.startsWith("SUB=")) sub = pair
            if (pair.startsWith("SUBP=")) subp = pair
        }
        return if (sub != null) listOfNotNull(sub, subp).joinToString("; ") else null
    }

    suspend fun fetchDouyinGuestCookie(settings: AppSettings): String? {
        return runCatching {
            val payload = """{"region":"cn","aid":1768,"needFid":false,"service":"www.ixigua.com","migrate_info":{"ticket":"","source":"node"},"cbUrlProtocol":"https","union":true}"""
            val resp = network.postJson(
                url = "https://ttwid.bytedance.com/ttwid/union/register/",
                json = payload,
                settings = settings,
                headers = mapOf("User-Agent" to NetworkClientProvider.DESKTOP_CHROME_UA)
            )
            val setCookies = resp.headers.entries
                .firstOrNull { it.key.equals("Set-Cookie", ignoreCase = true) }
                ?.value
                .orEmpty()
            val ttwid = setCookies
                .map { it.substringBefore(";").trim() }
                .firstOrNull { it.startsWith("ttwid=") }
            val msToken = generateMsToken()
            if (!ttwid.isNullOrBlank()) {
                "$ttwid; msToken=$msToken"
            } else {
                null
            }
        }.getOrNull()
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        private val secureRandom = SecureRandom()
        private const val HEX_CHARS = "0123456789abcdef"
        private const val TOKEN_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

        internal fun parseBilibiliSpiJson(rawJson: String, nowEpochSec: Long): String? {
            val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
            val data = root["data"]?.jsonObject ?: return null
            val b3 = data["b_3"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
            val b4 = data["b_4"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
            return "buvid3=$b3; buvid4=$b4; b_nut=$nowEpochSec"
        }

        internal fun parseWeiboIncarnateCookie(body: String): String? {
            val sub = Regex(""""sub"\s*:\s*"([^"]+)"""").find(body)?.groupValues?.getOrNull(1)
            val subp = Regex(""""subp"\s*:\s*"([^"]+)"""").find(body)?.groupValues?.getOrNull(1)
            if (sub.isNullOrBlank()) return null
            return buildString {
                append("SUB=$sub")
                if (!subp.isNullOrBlank()) append("; SUBP=$subp")
            }
        }

        fun generateKuaishouGuestCookie(nowMs: Long = System.currentTimeMillis()): String {
            val hex = buildString(32) {
                repeat(32) {
                    append(HEX_CHARS[secureRandom.nextInt(HEX_CHARS.length)])
                }
            }
            return "did=web_$hex; didv=$nowMs"
        }

        private fun generateMsToken(length: Int = 107): String {
            return buildString(length) {
                repeat(length) {
                    append(TOKEN_CHARS[secureRandom.nextInt(TOKEN_CHARS.length)])
                }
            }
        }
    }
}
