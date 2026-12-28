package com.snsvideo.app

import com.snsvideo.app.model.MediaType
import com.snsvideo.app.model.Platform
import com.snsvideo.app.parser.BilibiliParser
import com.snsvideo.app.parser.DouyinParser
import com.snsvideo.app.parser.PublicApiParser
import com.snsvideo.app.parser.WatermarkSanitizer
import com.snsvideo.app.parser.XTwitterParser
import com.snsvideo.app.parser.XiaohongshuParser
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatermarkSanitizerTest {

    @Test
    fun douyinStripsPlaywmWatermarkAndLogoParams() {
        val raw = "http://v26-web.douyinvod.com/abc/playwm/video.mp4?video_id=123&watermark=1&logo_type=aweme_search_suffix&logo_name=dy&ratio=1080p"
        val clean = WatermarkSanitizer.sanitizeVideoUrl(Platform.DOUYIN, raw)
        assertTrue(clean.startsWith("https://"))
        assertTrue(clean.contains("/play/"))
        assertFalse(clean.contains("/playwm/"))
        assertTrue(clean.contains("watermark=0"))
        assertFalse(clean.contains("logo_type="))
        assertFalse(clean.contains("logo_name="))
        assertTrue(clean.contains("ratio=1080p"))

        val dirtyImg = "http://p3.douyinpic.com/tos-cn-i-0813/abc~tplv-dy-water-v1:1080:1440.jpeg?watermark=1"
        val cleanImg = WatermarkSanitizer.sanitizeImageUrl(Platform.DOUYIN, dirtyImg)
        assertEquals("https://p3.douyinpic.com/tos-cn-i-0813/abc~noop.jpeg?watermark=0", cleanImg)

        val candidates = JsonArray(
            listOf(
                JsonPrimitive("https://p3.douyinpic.com/a~tplv-dy-water-v1.jpeg"),
                JsonPrimitive("https://p3.douyinpic.com/a~noop.jpeg")
            )
        )
        assertEquals("https://p3.douyinpic.com/a~noop.jpeg", DouyinParser.pickBestImageUrl(candidates, true))
    }

    @Test
    fun weiboRewritesSizeSegmentsToOslargeAndProvidesFallback() {
        listOf("large", "mw2000", "orj1080", "bmiddle", "thumbnail", "wap720").forEach { seg ->
            val raw = "http://wx3.sinaimg.cn/$seg/001PQmVogy1ikglredo42j60j60eegpk02.jpg"
            val clean = WatermarkSanitizer.sanitizeImageUrl(Platform.WEIBO, raw)
            assertEquals("https://wx3.sinaimg.cn/oslarge/001PQmVogy1ikglredo42j60j60eegpk02.jpg", clean)
        }
        assertEquals(
            "https://wx3.sinaimg.cn/large/001PQmVogy1ikglredo42j60j60eegpk02.jpg",
            WatermarkSanitizer.weiboOslargeFallbackUrl("https://wx3.sinaimg.cn/oslarge/001PQmVogy1ikglredo42j60j60eegpk02.jpg")
        )
        assertNull(WatermarkSanitizer.weiboOslargeFallbackUrl("https://wx3.sinaimg.cn/large/abc.jpg"))
    }

    @Test
    fun xiaohongshuCleansHyphenUnderscoreTraceIdsAndPrioritizesOriginVideoKey() {
        val cleanedDir = XiaohongshuParser.cleanXhsImageUrl(
            "http://sns-webpic-qc.xhscdn.com/20261228/abcdef0123456789abcdef0123456789/notes_pre_post/1040g2sg-abc_123!nd_dft_wlteh_webp_3"
        )
        assertEquals("https://sns-img-hw.xhscdn.com/notes_pre_post/1040g2sg-abc_123?imageView2/2/w/0/format/jpg", cleanedDir)

        val cleanedOssSg = XiaohongshuParser.cleanXhsImageUrl(
            "https://sns-webpic-qc.xhscdn.com/oss-sg/custom_dir/1040g-id_99!nd_dft_wlteh_jpg_3"
        )
        assertEquals("https://sns-img-hw.xhscdn.com/oss-sg/custom_dir/1040g-id_99?imageView2/2/w/0/format/jpg", cleanedOssSg)

        val cleanedBare = XiaohongshuParser.cleanXhsImageUrl(
            "https://sns-webpic-qc.xhscdn.com/20261228/30ab6/1040g00830t2hgqelk-4005o_49b!nd_dft_wlteh_webp_3"
        )
        assertEquals("https://sns-img-hw.xhscdn.com/1040g00830t2hgqelk-4005o_49b?imageView2/2/w/0/format/jpg", cleanedBare)

        val cleanedQuery = XiaohongshuParser.cleanXhsImageUrl(
            "https://ci.xiaohongshu.com/img-123_abc?imageView2/2/w/1080/watermark/1"
        )
        assertEquals("https://ci.xiaohongshu.com/img-123_abc?imageView2/2/w/0/format/jpg", cleanedQuery)

        val cleanedWithTrace = XiaohongshuParser.cleanXhsImageUrl(
            "https://sns-webpic-qc.xhscdn.com/20261228/notes_pre_post/file123!nd_dft_wlteh_webp_3",
            traceId = "trace-clean_01"
        )
        assertEquals("https://sns-img-hw.xhscdn.com/notes_pre_post/trace-clean_01?imageView2/2/w/0/format/jpg", cleanedWithTrace)

        val html = """
            <script>window.__INITIAL_STATE__ = {
              "note": {
                "noteDetailMap": {
                  "n1": {
                    "note": {
                      "noteId": "n1",
                      "type": "video",
                      "title": "原画优先测试",
                      "user": { "nickname": "小红书测试" },
                      "video": {
                        "consumer": { "originVideoKey": "spectrum/origin_clean_key.mp4" },
                        "media": {
                          "stream": {
                            "h265": [{ "masterUrl": "http://sns-video-bd.xhscdn.com/transcoded_h265.mp4", "width": 1080, "height": 1920, "avgBitrate": 3000000 }],
                            "h264": [{ "masterUrl": "http://sns-video-bd.xhscdn.com/transcoded_h264.mp4", "width": 720, "height": 1280, "avgBitrate": 1500000 }]
                          }
                        }
                      },
                      "imageList": [{ "urlDefault": "http://sns-webpic-qc.xhscdn.com/notes_pre_post/1040g-cov_1!nd_dft_wlteh_webp_3" }]
                    }
                  }
                }
              }
            }</script>
        """.trimIndent()
        val media = XiaohongshuParser.parseNoteHtml(html, "https://xhslink.com/a/n1", "https://www.xiaohongshu.com/explore/n1", "n1")
        assertNotNull(media)
        assertEquals("xhs_origin", media!!.streams.first().id)
        assertEquals("https://sns-video-bd.xhscdn.com/spectrum/origin_clean_key.mp4", media.streams.first().url)
        assertEquals(3, media.streams.size)
        assertFalse(media.images.first().url.contains("wlteh"))
    }

    @Test
    fun xTwitterForcesOrigImageAcrossParsers() {
        assertEquals(
            "https://pbs.twimg.com/media/AbcDef.jpg?name=orig",
            WatermarkSanitizer.sanitizeImageUrl(Platform.X_TWITTER, "https://pbs.twimg.com/media/AbcDef.jpg")
        )
        assertEquals(
            "https://pbs.twimg.com/media/AbcDef.jpg?format=jpg&name=orig",
            WatermarkSanitizer.sanitizeImageUrl(Platform.X_TWITTER, "https://pbs.twimg.com/media/AbcDef.jpg?format=jpg&name=large")
        )

        val fxJson = """
            {
              "tweet": {
                "text": "multi image orig",
                "author": { "name": "XAuthor" },
                "media": {
                  "photos": [{ "url": "https://pbs.twimg.com/media/FxImg.jpg?format=png&name=medium", "width": 1200, "height": 800 }]
                }
              }
            }
        """.trimIndent()
        val fx = XTwitterParser.parseFxTwitterJson(fxJson, "https://x.com/a/status/1", "https://x.com/a/status/1", "1")
        assertEquals("https://pbs.twimg.com/media/FxImg.jpg?format=png&name=orig", fx!!.images.first().url)

        val vxJson = """
            {
              "text": "vx image",
              "user_name": "VxAuthor",
              "media_extended": [{ "type": "image", "url": "https://pbs.twimg.com/media/VxImg.jpg", "size": { "width": 1000, "height": 1000 } }]
            }
        """.trimIndent()
        val vx = XTwitterParser.parseVxTwitterJson(vxJson, "https://x.com/a/status/2", "https://x.com/a/status/2", "2")
        assertEquals("https://pbs.twimg.com/media/VxImg.jpg?name=orig", vx!!.images.first().url)
    }

    @Test
    fun bilibiliStripsResizeSuffixAndParsesOpusAndDrawDynamics() {
        assertEquals(
            "https://i0.hdslb.com/bfs/new_dyn/abc123.jpg",
            WatermarkSanitizer.sanitizeImageUrl(
                Platform.BILIBILI,
                "http://i0.hdslb.com/bfs/new_dyn/abc123.jpg@1052w_!web-dynamic.avif"
            )
        )
        assertEquals("998877665544332211", BilibiliParser.extractDynamicId("https://www.bilibili.com/opus/998877665544332211"))
        assertEquals("998877665544332211", BilibiliParser.extractDynamicId("https://t.bilibili.com/998877665544332211"))

        val opusJson = """
            {
              "code": 0,
              "data": {
                "item": {
                  "modules": {
                    "module_author": { "name": "画师UP", "face": "http://i0.hdslb.com/bfs/face/u.jpg@96w.webp" },
                    "module_dynamic": {
                      "major": {
                        "opus": {
                          "title": "插画合集",
                          "pics": [
                            { "url": "http://i0.hdslb.com/bfs/new_dyn/pic1.png@1200w_1e_1c.webp", "width": 2000, "height": 3000 }
                          ]
                        }
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val opus = BilibiliParser.parseDynamicDetailJson(opusJson, "https://www.bilibili.com/opus/123", "https://www.bilibili.com/opus/123", "123")
        assertNotNull(opus)
        assertEquals(MediaType.IMAGE_GALLERY, opus!!.mediaType)
        assertEquals("https://i0.hdslb.com/bfs/new_dyn/pic1.png", opus.images.first().url)
        assertEquals("https://i0.hdslb.com/bfs/face/u.jpg", opus.authorAvatar)

        val drawJson = """
            {
              "code": 0,
              "data": {
                "item": {
                  "modules": {
                    "module_author": { "name": "摄影UP" },
                    "module_dynamic": {
                      "desc": { "text": "老动态图集" },
                      "major": {
                        "draw": {
                          "items": [
                            { "src": "http://i1.hdslb.com/bfs/album/old1.jpg@500w.avif", "width": 1920, "height": 1080 }
                          ]
                        }
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val draw = BilibiliParser.parseDynamicDetailJson(drawJson, "https://t.bilibili.com/456", "https://t.bilibili.com/456", "456")
        assertNotNull(draw)
        assertEquals("https://i1.hdslb.com/bfs/album/old1.jpg", draw!!.images.first().url)
    }

    @Test
    fun kuaishouAndPublicApiExitLayerAreSanitized() {
        assertEquals(
            "https://tx2.a.yximgs.com/ufile/atlas/demo.jpg?watermark=0",
            WatermarkSanitizer.sanitizeImageUrl(
                Platform.KUAISHOU,
                "http://tx2.a.yximgs.com//ufile//atlas/demo.jpg?watermark=1"
            )
        )

        val pubJson = """
            {
              "code": 200,
              "data": {
                "title": "公益接口透传测试",
                "url": "http://v26.douyinvod.com/playwm/a.mp4?watermark=1&logo_type=aweme_search_suffix",
                "pics": ["http://p3.douyinpic.com/pic1~tplv-dy-water-v1.jpeg"]
              }
            }
        """.trimIndent()
        val parsed = PublicApiParser.parseGenericPublicApiJson(pubJson, "https://v.douyin.com/x/", "https://v.douyin.com/x/", Platform.DOUYIN)
        assertNotNull(parsed)
        val sanitized = WatermarkSanitizer.sanitizeMedia(parsed!!, preferNoWatermark = true)
        assertFalse(sanitized.streams.first().url.contains("/playwm/"))
        assertFalse(sanitized.streams.first().url.contains("logo_type="))
        assertTrue(sanitized.streams.first().url.contains("watermark=0"))
        assertEquals("https://p3.douyinpic.com/pic1~noop.jpeg", sanitized.images.first().url)
    }
}
