package com.snsvideo.app

import com.snsvideo.app.model.MediaType
import com.snsvideo.app.model.Platform
import com.snsvideo.app.parser.DouyinParser
import com.snsvideo.app.parser.KuaishouParser
import com.snsvideo.app.parser.WeiboParser
import com.snsvideo.app.parser.XiaohongshuParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DomesticRegressionTest {

    @Test
    fun douyinHandlesJsonNullImagesAndBitRateAndLivePhoto() {
        val videoWithNulls = """
            {
              "status_code": 0,
              "aweme_detail": {
                "aweme_id": "7372484719365098803",
                "desc": "null 安全测试",
                "images": null,
                "author": { "nickname": "作者X", "avatar_thumb": null },
                "video": {
                  "width": 1080,
                  "height": 1920,
                  "duration": 10000,
                  "bit_rate": null,
                  "cover": null,
                  "play_addr": { "uri": "v0300test123", "url_list": ["https://aweme.snssdk.com/aweme/v1/playwm/?video_id=v0300test123"] }
                },
                "music": null
              }
            }
        """.trimIndent()
        val media = DouyinParser.parseAwemeDetailJson(
            videoWithNulls,
            "https://www.douyin.com/video/7372484719365098803",
            "https://www.douyin.com/video/7372484719365098803",
            "7372484719365098803"
        )
        assertNotNull(media)
        assertEquals(MediaType.VIDEO, media!!.mediaType)
        assertTrue(media.streams.first().url.contains("video_id=v0300test123"))

        val galleryJson = """
            {
              "status_code": 0,
              "aweme_detail": {
                "aweme_id": "7400000000000000001",
                "desc": "抖音图文测试",
                "author": { "nickname": "图集作者" },
                "video": null,
                "images": [
                  {
                    "width": 1080,
                    "height": 1440,
                    "url_list": ["https://p3.douyinpic.com/img1.webp", "https://p3.douyinpic.com/img1.jpeg"],
                    "video": { "play_addr": { "url_list": ["https://aweme.snssdk.com/aweme/v1/playwm/?video_id=live1"] } }
                  }
                ]
              }
            }
        """.trimIndent()
        val gallery = DouyinParser.parseAwemeDetailJson(
            galleryJson,
            "https://www.douyin.com/note/7400000000000000001",
            "https://www.douyin.com/note/7400000000000000001",
            "7400000000000000001"
        )
        assertNotNull(gallery)
        assertEquals(MediaType.IMAGE_GALLERY, gallery!!.mediaType)
        assertEquals("https://p3.douyinpic.com/img1.jpeg", gallery.images.first().url)
        assertTrue(gallery.streams.any { !it.url.contains("playwm") && it.label.startsWith("实况视频") })
    }

    @Test
    fun kuaishouParsesSiblingAtlasGalleryAndMusic() {
        val html = """
            <html><script>
            window.INIT_STATE = {
              "tusjoh.rest.info": {
                "result": 1,
                "atlas": {
                  "cdnList": [{ "cdn": "p4.a.yximgs.com" }],
                  "musicCdnList": [{ "cdn": "txmov2.a.kwimgs.com" }],
                  "music": "/ufile/atlas/demo.m4a",
                  "size": [{ "w": 1072, "h": 1060 }],
                  "list": ["/ufile/atlas/demo_0.jpg", "/ufile/atlas/demo_1.jpg"]
                },
                "photo": {
                  "photoId": "5255137976719275871",
                  "caption": "快手图集测试",
                  "userName": "樱纷飞",
                  "mainMvUrls": []
                }
              }
            };
            </script></html>
        """.trimIndent()
        val media = KuaishouParser.parseShareHtml(
            html,
            "https://v.kuaishou.com/2DM5HN6",
            "https://v.m.chenzhongtech.com/fw/photo/3x7vtjvam8q6hna",
            "3x7vtjvam8q6hna"
        )
        assertNotNull(media)
        assertEquals(MediaType.IMAGE_GALLERY, media!!.mediaType)
        assertEquals(2, media.images.size)
        assertEquals("https://p4.a.yximgs.com/ufile/atlas/demo_0.jpg", media.images[0].url)
        assertEquals(1072, media.images[0].width)
        assertTrue(media.streams.any { it.isAudioOnly && it.url == "https://txmov2.a.kwimgs.com/ufile/atlas/demo.m4a" })
    }

    @Test
    fun weiboParsesEncodedOidShareUrlAndPicInfosAndJsonNull() {
        assertEquals(
            "1034:5012345678901234",
            WeiboParser.extractObjectId("https://video.weibo.com/show?fid=1034%3A5012345678901234")
        )
        assertEquals(
            "Oabc12345",
            WeiboParser.extractStatusId("https://share.api.weibo.cn/share/123456,Oabc12345.html")
        )

        val ajaxJson = """
            {
              "ok": 1,
              "page_info": null,
              "text_raw": "微博九宫格测试",
              "user": { "screen_name": "测试博主" },
              "pic_ids": ["p1", "p2"],
              "pic_infos": {
                "p2": { "largest": { "url": "//wx2.sinaimg.cn/large/p2.jpg", "width": 1000, "height": 1500 } },
                "p1": {
                  "largest": { "url": "http://wx1.sinaimg.cn/large/p1.jpg", "width": 1200, "height": 1600 },
                  "video": "//f.video.weibocdn.com/live_p1.mov"
                }
              }
            }
        """.trimIndent()
        val media = WeiboParser.parseMobileStatusJson(
            ajaxJson,
            "https://weibo.com/123456/Oabc12345",
            "https://weibo.com/123456/Oabc12345",
            "Oabc12345"
        )
        assertNotNull(media)
        assertEquals(MediaType.IMAGE_GALLERY, media!!.mediaType)
        assertEquals(2, media.images.size)
        // Must respect pic_ids order [p1, p2] and rewrite /large/ -> /oslarge/ for watermark-free Weibo images
        assertEquals("https://wx1.sinaimg.cn/oslarge/p1.jpg", media.images[0].url)
        assertEquals("https://wx2.sinaimg.cn/oslarge/p2.jpg", media.images[1].url)
        assertTrue(media.streams.any { it.label.startsWith("实况视频") })

        val rawWithWatermark = WeiboParser.parseMobileStatusJson(
            ajaxJson,
            "https://weibo.com/123456/Oabc12345",
            "https://weibo.com/123456/Oabc12345",
            "Oabc12345",
            preferNoWatermark = false
        )
        assertEquals("https://wx1.sinaimg.cn/large/p1.jpg", rawWithWatermark!!.images[0].url)
    }

    @Test
    fun xiaohongshuNoteDataAndH265AndCleanImageUrl() {
        val cleaned = XiaohongshuParser.cleanXhsImageUrl("http://sns-webpic-qc.xhscdn.com/20261227/abc123/notes_pre_post/1040g00831xyz!nd_dft_wlteh_webp_3")
        assertEquals("https://sns-img-hw.xhscdn.com/notes_pre_post/1040g00831xyz?imageView2/2/w/0/format/jpg", cleaned)
        assertFalse(cleaned.contains("!"))

        val html = """
            <script>window.__INITIAL_STATE__ = {
              "noteData": {
                "data": {
                  "noteData": {
                    "noteId": "6789abcd",
                    "type": "video",
                    "title": "小红书移动端SSR测试",
                    "user": { "nickName": "薯友" },
                    "video": {
                      "media": {
                        "stream": {
                          "h265": [{ "masterUrl": "http://sns-video-bd.xhscdn.com/h265.mp4", "width": 1080, "height": 1920, "avgBitrate": 2500000 }],
                          "h264": [{ "masterUrl": "http://sns-video-bd.xhscdn.com/h264.mp4", "width": 720, "height": 1280, "avgBitrate": 1500000 }]
                        }
                      }
                    },
                    "imageList": [{ "urlPre": "http://sns-img-bd.xhscdn.com/notes_pre_post/cov123" }]
                  }
                }
              }
            }</script>
        """.trimIndent()
        val media = XiaohongshuParser.parseNoteHtml(
            html,
            "https://xhslink.com/a/xyz",
            "https://www.xiaohongshu.com/explore/6789abcd",
            "6789abcd"
        )
        assertNotNull(media)
        assertEquals(Platform.XIAOHONGSHU, media!!.platform)
        assertEquals("https://sns-video-bd.xhscdn.com/h265.mp4", media.streams.first().url)
        assertEquals(1920, media.streams.first().height)
        assertEquals("https://sns-img-hw.xhscdn.com/notes_pre_post/cov123?imageView2/2/w/0/format/jpg", media.coverUrl)
    }
}
