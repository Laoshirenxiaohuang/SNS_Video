package com.snsvideo.app

import com.snsvideo.app.model.Platform
import com.snsvideo.app.network.CookieStatus
import com.snsvideo.app.network.CookieUtils
import com.snsvideo.app.network.GuestSessionManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestSessionAndCookieTest {

    @Test
    fun parseAndMergeCookieStrings() {
        val raw1 = "Cookie: a=1; b=2\r\nc=3"
        val raw2 = "b=20; d=4"
        val merged = CookieUtils.mergeCookies(raw1, raw2)
        val parsed = CookieUtils.parseCookieString(merged)
        assertEquals(4, parsed.size)
        assertEquals("1", parsed["a"])
        assertEquals("20", parsed["b"])
        assertEquals("3", parsed["c"])
        assertEquals("4", parsed["d"])
    }

    @Test
    fun classifyCookieStatusAcrossPlatforms() {
        assertEquals(CookieStatus.NONE, CookieUtils.classifyCookieStatus(Platform.DOUYIN, ""))
        assertEquals(CookieStatus.GUEST, CookieUtils.classifyCookieStatus(Platform.DOUYIN, "ttwid=abc; msToken=xyz"))
        assertEquals(CookieStatus.LOGGED_IN, CookieUtils.classifyCookieStatus(Platform.DOUYIN, "ttwid=abc; sessionid=sec"))

        assertEquals(CookieStatus.GUEST, CookieUtils.classifyCookieStatus(Platform.WEIBO, "SUB=guest123; SUBP=0033"))
        assertEquals(CookieStatus.LOGGED_IN, CookieUtils.classifyCookieStatus(Platform.WEIBO, "SUB=user123; SSOLoginState=1700000000"))

        assertEquals(CookieStatus.GUEST, CookieUtils.classifyCookieStatus(Platform.BILIBILI, "buvid3=xxx; buvid4=yyy; b_nut=123"))
        assertEquals(CookieStatus.LOGGED_IN, CookieUtils.classifyCookieStatus(Platform.BILIBILI, "buvid3=xxx; SESSDATA=secret"))

        assertEquals(CookieStatus.LOGGED_IN, CookieUtils.classifyCookieStatus(Platform.X_TWITTER, "auth_token=tok; ct0=csrf"))
    }

    @Test
    fun parseBilibiliSpiJsonProducesValidGuestCookie() {
        val sample = """{"code":0,"message":"0","data":{"b_3":"AC23D77E-TEST","b_4":"693C8280-TEST"}}"""
        val cookie = GuestSessionManager.parseBilibiliSpiJson(sample, 1766120000L)
        assertEquals("buvid3=AC23D77E-TEST; buvid4=693C8280-TEST; b_nut=1766120000", cookie)
    }

    @Test
    fun parseWeiboIncarnateExtractsSubAndSubp() {
        val body = """window.cross_domain && cross_domain({"retcode":20000000,"data":{"sub":"_2AkMTest","subp":"0033WrSX"}});"""
        val cookie = GuestSessionManager.parseWeiboIncarnateCookie(body)
        assertNotNull(cookie)
        assertEquals("SUB=_2AkMTest; SUBP=0033WrSX", cookie)
    }

    @Test
    fun generateKuaishouGuestCookieFormat() {
        val cookie = GuestSessionManager.generateKuaishouGuestCookie(1700000000000L)
        assertTrue(cookie.startsWith("did=web_"))
        assertTrue(cookie.contains("; didv=1700000000000"))
        val didVal = CookieUtils.parseCookieString(cookie)["did"].orEmpty()
        assertEquals(36, didVal.length) // "web_" + 32 hex chars
    }
}
