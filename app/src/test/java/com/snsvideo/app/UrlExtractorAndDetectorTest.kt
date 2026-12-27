package com.snsvideo.app

import com.snsvideo.app.model.Platform
import com.snsvideo.app.model.sanitizeFileName
import com.snsvideo.app.parser.PlatformDetector
import com.snsvideo.app.parser.UrlExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlExtractorAndDetectorTest {

    @Test
    fun extractDouyinShareCopy() {
        val copy = "4.89 复制打开抖音，看看【测试作品】 https://v.douyin.com/iY8AbCdE/ 复制此链接，打开Dou音搜索，直接观看视频！"
        val url = UrlExtractor.extractFirstUrl(copy)
        assertEquals("https://v.douyin.com/iY8AbCdE/", url)
        assertEquals(Platform.DOUYIN, PlatformDetector.detect(url!!))
        assertTrue(PlatformDetector.isShortLink(url))
    }

    @Test
    fun extractDouyinGluedChineseText() {
        val copy = "https://v.douyin.com/abcDEF1/复制打开抖音"
        val url = UrlExtractor.extractFirstUrl(copy)
        assertEquals("https://v.douyin.com/abcDEF1/", url)
    }

    @Test
    fun extractKuaishouShareCopy() {
        val copy = "看看这个视频 https://v.kuaishou.com/xyz123，很有意思！"
        val url = UrlExtractor.extractFirstUrl(copy)
        assertEquals("https://v.kuaishou.com/xyz123", url)
        assertEquals(Platform.KUAISHOU, PlatformDetector.detect(url!!))
        assertTrue(PlatformDetector.isShortLink(url))
    }

    @Test
    fun extractXTwitterUrl() {
        val copy = "Check this out: https://x.com/jack/status/1823456789012345678?s=20)"
        val url = UrlExtractor.extractFirstUrl(copy)
        assertEquals("https://x.com/jack/status/1823456789012345678?s=20", url)
        assertEquals(Platform.X_TWITTER, PlatformDetector.detect(url!!))
    }

    @Test
    fun extractWeiboUrl() {
        val url1 = "https://weibo.com/tv/show/1034:5012345678901234"
        val url2 = "https://m.weibo.cn/status/5098765432109876"
        assertEquals(Platform.WEIBO, PlatformDetector.detect(url1))
        assertEquals(Platform.WEIBO, PlatformDetector.detect(url2))
        assertEquals(Platform.WEIBO, PlatformDetector.detect("https://t.cn/A6AbCdEf"))
    }

    @Test
    fun extractBilibiliAndXiaohongshu() {
        assertEquals(Platform.BILIBILI, PlatformDetector.detect("https://www.bilibili.com/video/BV1xx411c7mD/"))
        assertEquals(Platform.BILIBILI, PlatformDetector.detect("https://b23.tv/AbCdEfG"))
        assertEquals(Platform.XIAOHONGSHU, PlatformDetector.detect("http://xhslink.com/a/123456"))
        assertEquals(Platform.XIAOHONGSHU, PlatformDetector.detect("https://www.xiaohongshu.com/explore/65a1b2c3d4e5f60001020304"))
    }

    @Test
    fun extractReturnsNullOnPlainText() {
        assertNull(UrlExtractor.extractFirstUrl("这里没有任何链接"))
        assertNull(PlatformDetector.detectFromText("纯文本"))
    }

    @Test
    fun sanitizeFileNameStripsIllegalChars() {
        val raw = "  test:video/name*with?illegal<chars>|\r\n..  "
        val sanitized = sanitizeFileName(raw)
        assertEquals("test_video_name_with_illegal_chars", sanitized)
    }
}
