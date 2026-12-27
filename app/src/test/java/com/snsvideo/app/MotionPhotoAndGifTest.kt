package com.snsvideo.app

import com.snsvideo.app.media.GifEncoder
import com.snsvideo.app.media.GifFrame
import com.snsvideo.app.media.MotionPhotoMuxer
import com.snsvideo.app.model.AssetKind
import com.snsvideo.app.model.MediaType
import com.snsvideo.app.model.toSelectableAssets
import com.snsvideo.app.parser.DouyinParser
import com.snsvideo.app.parser.WeiboParser
import com.snsvideo.app.parser.XTwitterParser
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class MotionPhotoAndGifTest {

    @Test
    fun motionPhotoMuxerInjectsDualXmpAndMp4Tail() {
        // Minimal valid JPEG SOI + APP0 + payload + EOI
        val fakeJpeg = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xE0.toByte(), 0x00, 0x04, 0x01, 0x02,
            0x01, 0x02, 0x03, 0x04,
            0xFF.toByte(), 0xD9.toByte()
        )
        val fakeMp4 = "FAKE_MP4_BYTES_1234567890".toByteArray(Charsets.US_ASCII)
        val muxed = MotionPhotoMuxer.injectMotionPhoto(fakeJpeg, fakeMp4)

        // Starts with JPEG SOI
        assertEquals(0xFF.toByte(), muxed[0])
        assertEquals(0xD8.toByte(), muxed[1])

        // Contains APP1 XMP marker + dual Google Motion Photo tags
        val asText = String(muxed, Charsets.ISO_8859_1)
        assertTrue(asText.contains("http://ns.adobe.com/xap/1.0/"))
        assertTrue(asText.contains("GCamera:MotionPhoto=\"1\""))
        assertTrue(asText.contains("GCamera:MicroVideo=\"1\""))
        assertTrue(asText.contains("GCamera:MicroVideoOffset=\"${fakeMp4.size}\""))
        assertTrue(asText.contains("Item:Length=\"${fakeMp4.size}\""))

        // Exact MP4 bytes appended at tail
        val tail = muxed.copyOfRange(muxed.size - fakeMp4.size, muxed.size)
        assertArrayEquals(fakeMp4, tail)

        // Right before MP4 tail is JPEG EOI (FF D9)
        assertEquals(0xFF.toByte(), muxed[muxed.size - fakeMp4.size - 2])
        assertEquals(0xD9.toByte(), muxed[muxed.size - fakeMp4.size - 1])
    }

    @Test
    fun gifEncoderProducesValidAnimatedGif89a() {
        val w = 16
        val h = 16
        val frames = listOf(
            GifFrame(w, h, IntArray(w * h) { 0xFFFF0000.toInt() }, 80),
            GifFrame(w, h, IntArray(w * h) { if (it % 2 == 0) 0xFF00FF00.toInt() else 0xFF0000FF.toInt() }, 80),
            GifFrame(w, h, IntArray(w * h) { 0xFFFFFF00.toInt() }, 80)
        )
        val out = ByteArrayOutputStream()
        GifEncoder.encode(frames, out)
        val bytes = out.toByteArray()

        // Valid GIF89a header
        assertEquals("GIF89a", String(bytes, 0, 6, Charsets.US_ASCII))
        // Contains Netscape 2.0 infinite loop extension
        val latin = String(bytes, Charsets.ISO_8859_1)
        assertTrue(latin.contains("NETSCAPE2.0"))
        // Contains at least 3 Graphic Control Extensions (0x21 0xF9 0x04)
        var gceCount = 0
        for (i in 0 until bytes.size - 2) {
            if (bytes[i] == 0x21.toByte() && bytes[i + 1] == 0xF9.toByte() && bytes[i + 2] == 0x04.toByte()) {
                gceCount++
            }
        }
        assertEquals(3, gceCount)
        // Ends with GIF trailer 0x3B
        assertEquals(0x3B.toByte(), bytes.last())
    }

    @Test
    fun xTwitterFxJsonDetectsGifInVideosAndAllArray() {
        val raw = """
            {
              "code": 200,
              "tweet": {
                "text": "Funny GIF",
                "author": { "name": "GifPoster" },
                "media": {
                  "videos": [
                    {
                      "type": "gif",
                      "url": "https://video.twimg.com/tweet_video/AbCdEf.mp4",
                      "thumbnail_url": "https://pbs.twimg.com/tweet_video_thumb/AbCdEf.jpg",
                      "width": 320,
                      "height": 240,
                      "duration": 2.4
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val media = XTwitterParser.parseFxTwitterJson(raw, "https://x.com/u/status/1", "https://x.com/u/status/1", "1")
        assertNotNull(media)
        assertEquals(MediaType.GIF, media!!.mediaType)
        assertTrue(media.streams.first().isGif)
        val assets = media.toSelectableAssets()
        assertEquals(1, assets.size)
        assertEquals(AssetKind.GIF, assets.first().kind)
    }

    @Test
    fun livePhotosPairProperlyIntoSelectableAssetsForDouyinAndWeibo() {
        val dyJson = """
            {
              "status_code": 0,
              "aweme_detail": {
                "aweme_id": "7400000000000000002",
                "desc": "实况混合图集",
                "author": { "nickname": "作者" },
                "images": [
                  {
                    "url_list": ["https://p3.douyinpic.com/1.jpeg"],
                    "video": { "play_addr": { "url_list": ["https://aweme.snssdk.com/aweme/v1/playwm/?video_id=liveA"] } }
                  },
                  {
                    "url_list": ["https://p3.douyinpic.com/2.jpeg"]
                  }
                ]
              }
            }
        """.trimIndent()
        val dy = DouyinParser.parseAwemeDetailJson(dyJson, "https://v.douyin.com/x", "https://v.douyin.com/x", "7400000000000000002")!!
        val dyAssets = dy.toSelectableAssets()
        assertEquals(2, dyAssets.size)
        assertEquals(AssetKind.LIVE_PHOTO, dyAssets[0].kind)
        assertTrue(dyAssets[0].imageItem!!.liveVideoUrl!!.contains("/play/"))
        assertEquals(AssetKind.IMAGE, dyAssets[1].kind)

        val wbJson = """
            {
              "ok": 1,
              "text_raw": "微博实况测试",
              "user": { "screen_name": "博主" },
              "pic_ids": ["p1", "p2"],
              "pic_infos": {
                "p1": { "largest": { "url": "https://wx1.sinaimg.cn/p1.jpg" }, "video": "//f.video.weibocdn.com/p1.mov" },
                "p2": { "largest": { "url": "https://wx2.sinaimg.cn/p2.jpg" } }
              }
            }
        """.trimIndent()
        val wb = WeiboParser.parseMobileStatusJson(wbJson, "https://weibo.com/1/A", "https://weibo.com/1/A", "A")!!
        val wbAssets = wb.toSelectableAssets()
        assertEquals(2, wbAssets.size)
        assertEquals(AssetKind.LIVE_PHOTO, wbAssets[0].kind)
        assertEquals("https://f.video.weibocdn.com/p1.mov", wbAssets[0].imageItem!!.liveVideoUrl)
        assertEquals(AssetKind.IMAGE, wbAssets[1].kind)
    }
}
