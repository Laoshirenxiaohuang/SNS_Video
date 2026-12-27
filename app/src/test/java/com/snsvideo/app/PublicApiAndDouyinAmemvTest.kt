package com.snsvideo.app

import com.snsvideo.app.model.MediaType
import com.snsvideo.app.model.Platform
import com.snsvideo.app.parser.DouyinParser
import com.snsvideo.app.parser.PublicApiParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicApiAndDouyinAmemvTest {

    @Test
    fun parseLiveBugpkKuaishouGalleryJson() {
        val raw = """
            {"code":200,"msg":"success","data":{"type":"image","title":"招桃花的女生头像","author":"＠樱&纷飞","avatar":"https:\/\/p66.a.yximgs.com\/uhead\/AB\/test.jpg","count":31,"like":58247,"music":"http:\/\/txmov2.a.kwimgs.com\/ufile\/atlas\/demo.m4a","images":["http:\/\/tx2.a.yximgs.com\/\/ufile\/atlas\/demo_0.webp","http:\/\/tx2.a.yximgs.com\/\/ufile\/atlas\/demo_1.webp"]}}
        """.trimIndent()

        val media = PublicApiParser.parseGenericPublicApiJson(
            rawJson = raw,
            sourceUrl = "https://v.kuaishou.com/2DM5HN6",
            resolvedUrl = "https://v.kuaishou.com/2DM5HN6",
            platform = Platform.KUAISHOU
        )
        assertNotNull(media)
        assertEquals(MediaType.IMAGE_GALLERY, media!!.mediaType)
        assertEquals("招桃花的女生头像", media.title)
        assertEquals("＠樱&纷飞", media.author)
        assertEquals(2, media.images.size)
        // Double slash in path must be normalized and http upgraded to https
        assertEquals("https://tx2.a.yximgs.com/ufile/atlas/demo_0.webp", media.images[0].url)
        assertTrue(media.streams.any { it.isAudioOnly && it.url == "https://txmov2.a.kwimgs.com/ufile/atlas/demo.m4a" })
    }

    @Test
    fun parseLiveBugpkBilibiliJsonWithAutherTypo() {
        val raw = """
            {"code":200,"msg":"解析成功！","data":{"title":"【官方 MV】Never Gonna Give You Up - Rick Astley","cover":"http:\/\/i1.hdslb.com\/bfs\/archive\/test.jpg","auther":"索尼音乐中国","avatar":"https:\/\/i2.hdslb.com\/bfs\/face\/test.jpg","description":"-","url":"https:\/\/upos-sz-mirrorhw.bilivideo.com\/upgcxcode\/test.mp4"}}
        """.trimIndent()

        val media = PublicApiParser.parseGenericPublicApiJson(
            rawJson = raw,
            sourceUrl = "https://www.bilibili.com/video/BV1GJ411x7h7",
            resolvedUrl = "https://www.bilibili.com/video/BV1GJ411x7h7",
            platform = Platform.BILIBILI
        )
        assertNotNull(media)
        assertEquals(MediaType.VIDEO, media!!.mediaType)
        assertEquals("索尼音乐中国", media.author)
        assertEquals("https://i1.hdslb.com/bfs/archive/test.jpg", media.coverUrl)
        assertEquals("https://upos-sz-mirrorhw.bilivideo.com/upgcxcode/test.mp4", media.streams.first().url)
        assertEquals("https://www.bilibili.com/", media.streams.first().headers["Referer"])
    }

    @Test
    fun parsePublicApiDouyinAndWeiboFormats() {
        val dyRaw = """
            {"code":200,"msg":"ok","data":{"title":"抖音公益测试","author":"作者A","cover":"https://p3.douyinpic.com/c.jpg","url":"https://v26.douyinvod.com/main.mp4","backup_urls":["https://v26.douyinvod.com/bak1.mp4"]}}
        """.trimIndent()
        val dy = PublicApiParser.parseGenericPublicApiJson(dyRaw, "https://v.douyin.com/abc", "https://v.douyin.com/abc", Platform.DOUYIN)
        assertNotNull(dy)
        assertEquals(2, dy!!.streams.size)

        val wbRaw = """
            {"code":200,"msg":"ok","data":{"title":"微博公益测试","author":"博主B","urls":{"标清 480P":"//f.video.weibocdn.com/480.mp4","高清 1080P":"//f.video.weibocdn.com/1080.mp4"}}}
        """.trimIndent()
        val wb = PublicApiParser.parseGenericPublicApiJson(wbRaw, "https://weibo.com/tv/show/1034:1", "https://weibo.com/tv/show/1034:1", Platform.WEIBO)
        assertNotNull(wb)
        assertEquals(1080, wb!!.streams.first().height)
        assertTrue(wb.streams.first().url.startsWith("https://"))
    }

    @Test
    fun parsePublicApiRejectsErrorPayloads() {
        assertNull(
            PublicApiParser.parseGenericPublicApiJson(
                """{"code":502,"msg":"第三方解析接口暂不可用","data":[],"platform":"douyin"}""",
                "https://v.douyin.com/x",
                "https://v.douyin.com/x",
                Platform.DOUYIN
            )
        )
        assertNull(
            PublicApiParser.parseGenericPublicApiJson(
                """{"code":0,"msg":"解析失败！","platform":"bilibili"}""",
                "https://www.bilibili.com/video/BV1",
                "https://www.bilibili.com/video/BV1",
                Platform.BILIBILI
            )
        )
    }

    @Test
    fun douyinAmemvDetailPrependsOriginalVidPlayUrl() {
        val raw = """
            {
              "status_code": 0,
              "aweme_detail": {
                "aweme_id": "7372484719365098803",
                "desc": "amemv 免 Cookie 测试",
                "author": { "nickname": "抖音创作者" },
                "video": {
                  "width": 1080,
                  "height": 1920,
                  "duration": 12000,
                  "play_addr": {
                    "uri": "v0300fg10000cp123456",
                    "url_list": ["https://aweme.snssdk.com/aweme/v1/playwm/?video_id=v0300fg10000cp123456"]
                  }
                }
              }
            }
        """.trimIndent()
        val media = DouyinParser.parseAwemeDetailJson(
            rawJson = raw,
            sourceUrl = "https://www.douyin.com/video/7372484719365098803",
            resolvedUrl = "https://www.douyin.com/video/7372484719365098803",
            awemeId = "7372484719365098803",
            preferNoWatermark = true
        )
        assertNotNull(media)
        val first = media!!.streams.first()
        assertEquals("https://aweme.snssdk.com/aweme/v1/play/?video_id=v0300fg10000cp123456&ratio=1080p&line=0", first.url)
        assertFalse(first.url.contains("playwm"))
        assertEquals("原画", first.quality)
    }
}
