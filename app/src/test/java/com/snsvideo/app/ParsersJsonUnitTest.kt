package com.snsvideo.app

import com.snsvideo.app.model.MediaType
import com.snsvideo.app.model.Platform
import com.snsvideo.app.network.NetworkClientProvider
import com.snsvideo.app.parser.BilibiliParser
import com.snsvideo.app.parser.CustomApiParser
import com.snsvideo.app.parser.DouyinParser
import com.snsvideo.app.parser.KuaishouParser
import com.snsvideo.app.parser.WeiboParser
import com.snsvideo.app.parser.XTwitterParser
import com.snsvideo.app.parser.XiaohongshuParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParsersJsonUnitTest {

    @Test
    fun xTwitterSyndicationTokenAndJson() {
        val token = XTwitterParser.computeSyndicationToken("1823456789012345678")
        assertTrue(token.isNotBlank())
        assertFalse(token.contains('.'))
        assertFalse(token.contains('0'))

        val sampleJson = """
            {
              "text": "Sample tweet video https://t.co/abc123",
              "user": { "name": "DemoUser", "screen_name": "demo_user" },
              "mediaDetails": [
                {
                  "type": "video",
                  "media_url_https": "https://pbs.twimg.com/thumb.jpg",
                  "video_info": {
                    "duration_millis": 12500,
                    "variants": [
                      { "content_type": "application/x-mpegURL", "url": "https://video.twimg.com/test.m3u8" },
                      { "content_type": "video/mp4", "bitrate": 832000, "url": "https://video.twimg.com/ext_tw_video/1/pu/vid/avc1/640x360/low.mp4" },
                      { "content_type": "video/mp4", "bitrate": 2176000, "url": "https://video.twimg.com/ext_tw_video/1/pu/vid/avc1/1280x720/hd.mp4" }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val media = XTwitterParser.parseSyndicationJson(
            sampleJson,
            "https://x.com/demo_user/status/1823456789012345678",
            "https://x.com/demo_user/status/1823456789012345678",
            "1823456789012345678"
        )
        assertNotNull(media)
        assertEquals(Platform.X_TWITTER, media!!.platform)
        assertEquals("Sample tweet video", media.title)
        assertEquals(2, media.streams.size)
        assertEquals(720, media.streams[0].height)
        assertEquals(12500L, media.durationMs)
    }

    @Test
    fun xTwitterVxFallbackJson() {
        val sampleVx = """
            {
              "text": "VX tweet GIF",
              "user_name": "VxAuthor",
              "media_extended": [
                {
                  "type": "gif",
                  "url": "https://video.twimg.com/tweet_video/abc.mp4",
                  "thumbnail_url": "https://pbs.twimg.com/tweet_video_thumb/abc.jpg",
                  "size": { "width": 480, "height": 270 }
                }
              ]
            }
        """.trimIndent()

        val media = XTwitterParser.parseVxTwitterJson(sampleVx, "https://x.com/a/status/1", "https://x.com/a/status/1", "1")
        assertNotNull(media)
        assertEquals(MediaType.GIF, media!!.mediaType)
        assertEquals("GIF MP4", media.streams.first().quality)
    }

    @Test
    fun douyinRouterDataAndWatermarkRemoval() {
        assertEquals(
            "https://aweme.snssdk.com/aweme/v1/play/?video_id=123&watermark=0",
            DouyinParser.removeWatermark("https://aweme.snssdk.com/aweme/v1/playwm/?video_id=123&watermark=1")
        )
        assertEquals("7381234567890123456", DouyinParser.extractAwemeId("https://www.douyin.com/video/7381234567890123456"))

        val html = """
            <html><head><script>
            window._ROUTER_DATA = {
              "loaderData": {
                "video_(id)/page": {
                  "videoInfoRes": {
                    "item_list": [{
                      "desc": "抖音无水印测试视频",
                      "author": { "nickname": "测试作者" },
                      "video": {
                        "duration": 15000,
                        "width": 1080,
                        "height": 1920,
                        "cover": { "url_list": ["https://p3.douyinpic.com/cover.jpeg"] },
                        "play_addr": { "url_list": ["https://aweme.snssdk.com/aweme/v1/playwm/?video_id=abc&ratio=1080p"] }
                      },
                      "music": {
                        "play_url": { "url_list": ["https://sf3.douyinmusic.com/bgm.mp3"] }
                      }
                    }]
                  }
                }
              }
            };
            </script></head></html>
        """.trimIndent()

        val media = DouyinParser.parseShareHtml(html, "https://v.douyin.com/test/", "https://www.douyin.com/video/123", "123", true)
        assertNotNull(media)
        assertEquals(Platform.DOUYIN, media!!.platform)
        assertEquals("抖音无水印测试视频", media.title)
        assertEquals("测试作者", media.author)
        assertTrue(media.streams.first().url.contains("/play/"))
        assertFalse(media.streams.first().url.contains("/playwm/"))
        assertTrue(media.streams.any { it.isAudioOnly })
    }

    @Test
    fun kuaishouInitStateAndRestJson() {
        assertEquals("3xabcdefgh123", KuaishouParser.extractPhotoId("https://www.kuaishou.com/short-video/3xabcdefgh123?fid=1"))

        val restJson = """
            {
              "result": 1,
              "photo": {
                "photoId": "3xabc123",
                "caption": "快手测试标题",
                "userName": "快手达人",
                "duration": 9000,
                "coverUrls": [{ "url": "https://tx2.a.kwimgs.com/cover.jpg" }],
                "mainMvUrls": [{ "url": "https://txmov2.a.kwimgs.com/video.mp4" }]
              }
            }
        """.trimIndent()
        val media = KuaishouParser.parsePhotoInfoJson(restJson, "https://v.kuaishou.com/x", "https://c.kuaishou.com/fw/photo/3xabc123", "3xabc123")
        assertNotNull(media)
        assertEquals(Platform.KUAISHOU, media!!.platform)
        assertEquals("快手测试标题", media.title)
        assertEquals("https://txmov2.a.kwimgs.com/video.mp4", media.streams.first().url)
    }

    @Test
    fun weiboComponentAndMobileStatusJson() {
        assertEquals("1034:5012345678901234", WeiboParser.extractObjectId("https://weibo.com/tv/show/1034:5012345678901234"))
        assertEquals("5098765432109876", WeiboParser.extractStatusId("https://m.weibo.cn/status/5098765432109876"))

        val componentJson = """
            {
              "ok": 1,
              "data": {
                "Component_Play_Playinfo": {
                  "title": "微博高清视频测试",
                  "author": "微博大V",
                  "cover_image": "//wx1.sinaimg.cn/cover.jpg",
                  "duration": 42,
                  "urls": {
                    "标清 480P": "//f.video.weibocdn.com/480.mp4",
                    "高清 1080P": "//f.video.weibocdn.com/1080.mp4"
                  }
                }
              }
            }
        """.trimIndent()
        val media = WeiboParser.parseComponentPlayInfo(componentJson, "https://weibo.com/tv/show/1034:1", "https://weibo.com/tv/show/1034:1", "1034:1")
        assertNotNull(media)
        assertEquals(Platform.WEIBO, media!!.platform)
        assertEquals(1080, media.streams.first().height)
        assertTrue(media.streams.first().url.startsWith("https://"))
        assertEquals("https://weibo.com/", media.streams.first().headers["Referer"])
    }

    @Test
    fun bilibiliViewAndPlayUrlJson() {
        val viewJson = """
            {
              "code": 0,
              "data": {
                "bvid": "BV1xx411c7mD",
                "cid": 123456,
                "title": "B站测试稿件",
                "pic": "http://i0.hdslb.com/cover.jpg",
                "duration": 180,
                "owner": { "name": "测试UP主" },
                "pages": [{ "page": 1, "cid": 123456, "part": "P1", "duration": 180 }]
              }
            }
        """.trimIndent()
        val meta = BilibiliParser.parseViewJson(viewJson)
        assertNotNull(meta)
        assertEquals("BV1xx411c7mD", meta!!.bvid)
        assertEquals("https://i0.hdslb.com/cover.jpg", meta.coverUrl)

        val playJson = """
            {
              "code": 0,
              "data": {
                "quality": 80,
                "durl": [{ "url": "https://upos-sz-mirror.bilivideo.com/test.mp4", "size": 5242880 }]
              }
            }
        """.trimIndent()
        val streams = BilibiliParser.parsePlayUrlJson(playJson, mapOf("Referer" to "https://www.bilibili.com/"))
        assertEquals(1, streams.size)
        assertEquals("1080P", streams[0].quality)
        assertEquals(5242880L, streams[0].sizeBytes)
    }

    @Test
    fun xiaohongshuNoteHtmlParsing() {
        val html = """
            <script>
            window.__INITIAL_STATE__ = {
              "note": {
                "noteDetailMap": {
                  "abc123": {
                    "note": {
                      "noteId": "abc123",
                      "title": "小红书无水印测试",
                      "user": { "nickname": "笔记作者" },
                      "video": {
                        "media": {
                          "stream": {
                            "h264": [{ "masterUrl": "http://sns-video-bd.xhscdn.com/stream.mp4", "width": 720, "height": 1280 }]
                          }
                        }
                      },
                      "imageList": [{ "urlDefault": "http://sns-webpic-qc.xhscdn.com/img.jpg", "width": 720, "height": 1280 }],
                      "extra": undefined
                    }
                  }
                }
              }
            };
            </script>
        """.trimIndent()
        val media = XiaohongshuParser.parseNoteHtml(html, "https://xhslink.com/a/1", "https://www.xiaohongshu.com/explore/abc123")
        assertNotNull(media)
        assertEquals(Platform.XIAOHONGSHU, media!!.platform)
        assertEquals("https://sns-video-bd.xhscdn.com/stream.mp4", media.streams.first().url)
        assertEquals(1, media.images.size)
    }

    @Test
    fun cobaltFallbackJsonParsing() {
        val parser = CustomApiParser(NetworkClientProvider())
        val raw = """{"status":"tunnel","url":"https://cobalt.example.com/tunnel/abc","filename":"demo_video.mp4"}"""
        val media = parser.parseCobaltResponse(raw, "https://example.com/v/1", Platform.CUSTOM)
        assertNotNull(media)
        assertEquals("demo_video", media!!.title)
        assertEquals("https://cobalt.example.com/tunnel/abc", media.streams.first().url)
    }
}
