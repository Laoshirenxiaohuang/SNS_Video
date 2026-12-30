package com.snsvideo.app

import com.snsvideo.app.media.GifEncoder
import com.snsvideo.app.media.GifFrame
import com.snsvideo.app.media.GifStreamEncoder
import com.snsvideo.app.media.MotionPhotoMuxer
import com.snsvideo.app.media.VideoToGifConverter
import com.snsvideo.app.media.YuvToArgbConverter
import com.snsvideo.app.model.AssetKind
import com.snsvideo.app.model.MediaType
import com.snsvideo.app.model.ParsedMedia
import com.snsvideo.app.model.Platform
import com.snsvideo.app.model.VideoStream
import com.snsvideo.app.model.toSelectableAssets
import com.snsvideo.app.parser.DouyinParser
import com.snsvideo.app.parser.PlatformDetector
import com.snsvideo.app.parser.WeiboParser
import com.snsvideo.app.parser.XTwitterParser
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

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

    @Test
    fun xTwitterLiveFxJsonDeduplicatesGifAndPreservesDimensionsAndHeaders() {
        val raw = """
            {
              "code": 200,
              "tweet": {
                "text": "Live GIF test",
                "author": { "name": "Roro" },
                "media": {
                  "all": [
                    {
                      "id": "2031318650284630016",
                      "url": "https://video.twimg.com/tweet_video/HDCxjM_XYAAG6nY.mp4",
                      "thumbnail_url": "https://pbs.twimg.com/tweet_video_thumb/HDCxjM_XYAAG6nY.jpg",
                      "duration": 0,
                      "width": 164,
                      "height": 206,
                      "format": "video/mp4",
                      "type": "gif",
                      "formats": [
                        { "url": "https://video.twimg.com/tweet_video/HDCxjM_XYAAG6nY.mp4", "bitrate": 0, "container": "mp4", "codec": "h264" }
                      ],
                      "variants": [
                        { "url": "https://video.twimg.com/tweet_video/HDCxjM_XYAAG6nY.mp4", "bitrate": 0, "content_type": "video/mp4" }
                      ]
                    }
                  ],
                  "videos": [
                    {
                      "id": "2031318650284630016",
                      "url": "https://video.twimg.com/tweet_video/HDCxjM_XYAAG6nY.mp4",
                      "thumbnail_url": "https://pbs.twimg.com/tweet_video_thumb/HDCxjM_XYAAG6nY.jpg",
                      "duration": 0,
                      "width": 164,
                      "height": 206,
                      "format": "video/mp4",
                      "type": "gif",
                      "formats": [
                        { "url": "https://video.twimg.com/tweet_video/HDCxjM_XYAAG6nY.mp4", "bitrate": 0, "container": "mp4", "codec": "h264" }
                      ],
                      "variants": [
                        { "url": "https://video.twimg.com/tweet_video/HDCxjM_XYAAG6nY.mp4", "bitrate": 0, "content_type": "video/mp4" }
                      ]
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val media = XTwitterParser.parseFxTwitterJson(
            raw,
            "https://x.com/RoRoFli/status/2031318660011188567",
            "https://x.com/RoRoFli/status/2031318660011188567",
            "2031318660011188567"
        )
        assertNotNull(media)
        assertEquals(MediaType.GIF, media!!.mediaType)
        assertEquals(1, media.streams.size)
        val s = media.streams.first()
        assertTrue(s.isGif)
        assertEquals(164, s.width)
        assertEquals(206, s.height)
        assertTrue(s.headers.isNotEmpty())
        assertFalse(s.label.contains("视频2"))
        assertTrue(media.coverHeaders.isNotEmpty())
    }

    @Test
    fun xTwitterParsersSupportQuoteTweetGifFallback() {
        val fxQuote = """
            {
              "code": 200,
              "tweet": {
                "text": "Quoting a GIF",
                "author": { "name": "Quoter" },
                "quote": {
                  "text": "Original GIF",
                  "media": {
                    "videos": [
                      {
                        "id": "q1",
                        "type": "gif",
                        "url": "https://video.twimg.com/tweet_video/QuoteGif.mp4",
                        "width": 320,
                        "height": 240
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()
        val fxMedia = XTwitterParser.parseFxTwitterJson(fxQuote, "https://x.com/a/status/10", "https://x.com/a/status/10", "10")
        assertNotNull(fxMedia)
        assertEquals(MediaType.GIF, fxMedia!!.mediaType)
        assertEquals("https://video.twimg.com/tweet_video/QuoteGif.mp4", fxMedia.streams.first().url)

        val vxQuote = """
            {
              "text": "Quoting vx GIF",
              "user_name": "VxQuoter",
              "media_extended": [],
              "qrt": {
                "text": "Inner",
                "media_extended": [
                  {
                    "type": "gif",
                    "url": "https://video.twimg.com/tweet_video/VxQuoteGif.mp4",
                    "size": { "width": 200, "height": 200 }
                  }
                ]
              }
            }
        """.trimIndent()
        val vxMedia = XTwitterParser.parseVxTwitterJson(vxQuote, "https://x.com/a/status/11", "https://x.com/a/status/11", "11")
        assertNotNull(vxMedia)
        assertEquals(MediaType.GIF, vxMedia!!.mediaType)
        assertTrue(vxMedia.streams.first().isGif)

        val synQuote = """
            {
              "text": "Quoting syn GIF",
              "user": { "name": "SynQuoter" },
              "quoted_tweet": {
                "mediaDetails": [
                  {
                    "type": "animated_gif",
                    "media_url_https": "https://pbs.twimg.com/tweet_video_thumb/SynQ.jpg",
                    "video_info": {
                      "variants": [
                        { "content_type": "video/mp4", "bitrate": 0, "url": "https://video.twimg.com/tweet_video/SynQ.mp4" }
                      ]
                    }
                  }
                ]
              }
            }
        """.trimIndent()
        val synMedia = XTwitterParser.parseSyndicationJson(synQuote, "https://x.com/a/status/12", "https://x.com/a/status/12", "12")
        assertNotNull(synMedia)
        assertEquals(MediaType.GIF, synMedia!!.mediaType)
        assertTrue(synMedia.streams.first().isGif)
    }

    @Test
    fun platformDetectorRecognizesFixvxAndDirectTwimgGif() {
        assertEquals(Platform.X_TWITTER, PlatformDetector.detect("https://fixvx.com/user/status/123456789"))
        assertEquals(Platform.X_TWITTER, PlatformDetector.detect("https://video.twimg.com/tweet_video/HDCxjM_XYAAG6nY.mp4"))
        assertTrue(XTwitterParser.isDirectTwitterGifUrl("https://video.twimg.com/tweet_video/HDCxjM_XYAAG6nY.mp4"))
        assertTrue(XTwitterParser.isDirectTwitterGifUrl("https://pbs.twimg.com/media/abc.gif?format=gif"))
    }

    @Test
    fun gifEncoderAndStreamEncoderHighEntropy164x206ReadableByImageIO() {
        val w = 164
        val h = 206
        fun buildFrame(seed: Int): IntArray {
            val arr = IntArray(w * h)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val r = (x * 3 + y * 5 + seed * 37 + (x xor y)) and 0xFF
                    val g = (x * 7 + y * 2 + seed * 71 + (x * y)) and 0xFF
                    val b = (x * 11 + y * 13 + seed * 19 + (x + y * 3)) and 0xFF
                    arr[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            return arr
        }
        val frames = (0..2).map { GifFrame(w, h, buildFrame(it), 80) }

        val imageIoClass = Class.forName("javax.imageio.ImageIO")
        val readMethod = imageIoClass.getMethod("read", InputStream::class.java)

        listOf(false, true).forEach { useDither ->
            val out = ByteArrayOutputStream()
            GifEncoder.encode(frames, out, dither = useDither)
            val bytes = out.toByteArray()
            val decoded = readMethod.invoke(null, ByteArrayInputStream(bytes))
            assertNotNull("ImageIO failed to decode GifEncoder output (dither=$useDither)", decoded)
            val decW = decoded!!.javaClass.getMethod("getWidth").invoke(decoded) as Int
            val decH = decoded.javaClass.getMethod("getHeight").invoke(decoded) as Int
            assertEquals(w, decW)
            assertEquals(h, decH)

            val streamOut = ByteArrayOutputStream()
            val streamEnc = GifStreamEncoder(streamOut, w, h, dither = useDither)
            streamEnc.writeHeader()
            frames.forEach { streamEnc.addFrame(it.argbPixels, it.delayMs) }
            streamEnc.finish()
            val streamBytes = streamOut.toByteArray()
            val streamDecoded = readMethod.invoke(null, ByteArrayInputStream(streamBytes))
            assertNotNull("ImageIO failed to decode GifStreamEncoder output (dither=$useDither)", streamDecoded)
            val sDecW = streamDecoded!!.javaClass.getMethod("getWidth").invoke(streamDecoded) as Int
            val sDecH = streamDecoded.javaClass.getMethod("getHeight").invoke(streamDecoded) as Int
            assertEquals(w, sDecW)
            assertEquals(h, sDecH)
            assertArrayEquals(bytes, streamBytes)
        }
    }

    @Test
    fun videoToGifConverterDetectsGifMagicHeader() {
        val tempGif = File.createTempFile("magic_test_", ".tmp")
        val tempMp4 = File.createTempFile("magic_test_", ".mp4")
        try {
            tempGif.writeBytes("GIF89a\u0001\u0000\u0001\u0000".toByteArray(Charsets.ISO_8859_1))
            tempMp4.writeBytes(byteArrayOf(0x00, 0x00, 0x00, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()))
            assertTrue(VideoToGifConverter.isGifFile(tempGif))
            assertFalse(VideoToGifConverter.isGifFile(tempMp4))
        } finally {
            tempGif.delete()
            tempMp4.delete()
        }
    }

    @Test
    fun xTwitterMultiGifPreservesOrderAndDistinctThumbnailsAcrossAllParsers() {
        val fxRaw = """
            {
              "code": 200,
              "tweet": {
                "text": "Three GIFs",
                "author": { "name": "MultiGif" },
                "media": {
                  "videos": [
                    {
                      "id": "g1",
                      "type": "gif",
                      "url": "https://video.twimg.com/tweet_video/One.mp4",
                      "thumbnail_url": "https://pbs.twimg.com/tweet_video_thumb/One.jpg",
                      "width": 200,
                      "height": 200,
                      "formats": [{ "url": "https://video.twimg.com/tweet_video/One.mp4", "bitrate": 0, "container": "mp4" }]
                    },
                    {
                      "id": "g2",
                      "type": "gif",
                      "url": "https://video.twimg.com/tweet_video/Two.mp4",
                      "thumbnail_url": "https://pbs.twimg.com/tweet_video_thumb/Two.jpg",
                      "width": 480,
                      "height": 480,
                      "formats": [{ "url": "https://video.twimg.com/tweet_video/Two.mp4", "bitrate": 0, "container": "mp4" }]
                    },
                    {
                      "id": "g3",
                      "type": "gif",
                      "url": "https://video.twimg.com/tweet_video/Three.mp4",
                      "thumbnail_url": "https://pbs.twimg.com/tweet_video_thumb/Three.jpg",
                      "width": 300,
                      "height": 300,
                      "formats": [{ "url": "https://video.twimg.com/tweet_video/Three.mp4", "bitrate": 0, "container": "mp4" }]
                    }
                  ],
                  "all": [
                    { "id": "g1", "type": "gif", "url": "https://video.twimg.com/tweet_video/One.mp4" },
                    { "id": "g2", "type": "gif", "url": "https://video.twimg.com/tweet_video/Two.mp4" },
                    { "id": "g3", "type": "gif", "url": "https://video.twimg.com/tweet_video/Three.mp4" }
                  ]
                }
              }
            }
        """.trimIndent()

        val vxRaw = """
            {
              "text": "Three GIFs",
              "user_name": "MultiGif",
              "media_extended": [
                { "type": "gif", "url": "https://video.twimg.com/tweet_video/One.mp4", "thumbnail_url": "https://pbs.twimg.com/tweet_video_thumb/One.jpg", "size": { "width": 200, "height": 200 } },
                { "type": "gif", "url": "https://video.twimg.com/tweet_video/Two.mp4", "thumbnail_url": "https://pbs.twimg.com/tweet_video_thumb/Two.jpg", "size": { "width": 480, "height": 480 } },
                { "type": "gif", "url": "https://video.twimg.com/tweet_video/Three.mp4", "thumbnail_url": "https://pbs.twimg.com/tweet_video_thumb/Three.jpg", "size": { "width": 300, "height": 300 } }
              ]
            }
        """.trimIndent()

        val synRaw = """
            {
              "text": "Three GIFs",
              "user": { "name": "MultiGif" },
              "mediaDetails": [
                {
                  "type": "animated_gif",
                  "media_url_https": "https://pbs.twimg.com/tweet_video_thumb/One.jpg",
                  "video_info": { "variants": [{ "content_type": "video/mp4", "bitrate": 0, "url": "https://video.twimg.com/tweet_video/One.mp4" }] }
                },
                {
                  "type": "animated_gif",
                  "media_url_https": "https://pbs.twimg.com/tweet_video_thumb/Two.jpg",
                  "video_info": { "variants": [{ "content_type": "video/mp4", "bitrate": 0, "url": "https://video.twimg.com/tweet_video/Two.mp4" }] }
                },
                {
                  "type": "animated_gif",
                  "media_url_https": "https://pbs.twimg.com/tweet_video_thumb/Three.jpg",
                  "video_info": { "variants": [{ "content_type": "video/mp4", "bitrate": 0, "url": "https://video.twimg.com/tweet_video/Three.mp4" }] }
                }
              ]
            }
        """.trimIndent()

        val parsedList = listOf(
            "fx" to XTwitterParser.parseFxTwitterJson(fxRaw, "https://x.com/u/status/99", "https://x.com/u/status/99", "99"),
            "vx" to XTwitterParser.parseVxTwitterJson(vxRaw, "https://x.com/u/status/99", "https://x.com/u/status/99", "99"),
            "syn" to XTwitterParser.parseSyndicationJson(synRaw, "https://x.com/u/status/99", "https://x.com/u/status/99", "99")
        )

        parsedList.forEach { (name, media) ->
            assertNotNull("$name returned null", media)
            assertEquals("$name mediaType", MediaType.GIF, media!!.mediaType)
            assertEquals("$name streams count", 3, media.streams.size)
            assertEquals("$name order", listOf(0, 1, 2), media.streams.map { it.mediaIndex })
            assertEquals(
                "$name stream urls",
                listOf(
                    "https://video.twimg.com/tweet_video/One.mp4",
                    "https://video.twimg.com/tweet_video/Two.mp4",
                    "https://video.twimg.com/tweet_video/Three.mp4"
                ),
                media.streams.map { it.url }
            )
            assertEquals(
                "$name stream thumbs",
                listOf(
                    "https://pbs.twimg.com/tweet_video_thumb/One.jpg",
                    "https://pbs.twimg.com/tweet_video_thumb/Two.jpg",
                    "https://pbs.twimg.com/tweet_video_thumb/Three.jpg"
                ),
                media.streams.map { it.thumbnailUrl }
            )

            val assets = media.toSelectableAssets()
            assertEquals("$name assets count", 3, assets.size)
            assertEquals("$name labels", listOf("GIF 1", "GIF 2", "GIF 3"), assets.map { it.label })
            assertTrue("$name all GIF kind", assets.all { it.kind == AssetKind.GIF })
            assertEquals(
                "$name asset stream urls",
                listOf(
                    "https://video.twimg.com/tweet_video/One.mp4",
                    "https://video.twimg.com/tweet_video/Two.mp4",
                    "https://video.twimg.com/tweet_video/Three.mp4"
                ),
                assets.map { it.stream?.url }
            )
            assertEquals(
                "$name asset distinct thumbs",
                listOf(
                    "https://pbs.twimg.com/tweet_video_thumb/One.jpg",
                    "https://pbs.twimg.com/tweet_video_thumb/Two.jpg",
                    "https://pbs.twimg.com/tweet_video_thumb/Three.jpg"
                ),
                assets.map { it.thumbnailUrl }
            )
        }
    }

    @Test
    fun toSelectableAssetsDoesNotCollapseMultipleGifsWithSameLabelAndDefaultMediaIndex() {
        val media = ParsedMedia(
            id = "x_dup_gif_label",
            platform = Platform.X_TWITTER,
            sourceUrl = "https://x.com/u/status/100",
            resolvedUrl = "https://x.com/u/status/100",
            title = "Two GIFs same label",
            author = "Tester",
            coverUrl = "https://pbs.twimg.com/tweet_video_thumb/A.jpg",
            mediaType = MediaType.GIF,
            streams = listOf(
                VideoStream(
                    id = "s1",
                    label = "GIF 动图",
                    url = "https://video.twimg.com/tweet_video/A.mp4",
                    quality = "GIF",
                    isGif = true,
                    thumbnailUrl = "https://pbs.twimg.com/tweet_video_thumb/A.jpg"
                ),
                VideoStream(
                    id = "s2",
                    label = "GIF 动图",
                    url = "https://video.twimg.com/tweet_video/B.mp4",
                    quality = "GIF",
                    isGif = true,
                    thumbnailUrl = "https://pbs.twimg.com/tweet_video_thumb/B.jpg"
                )
            )
        )

        val assets = media.toSelectableAssets()
        assertEquals(2, assets.size)
        assertEquals(listOf("GIF 1", "GIF 2"), assets.map { it.label })
        assertEquals(
            listOf(
                "https://video.twimg.com/tweet_video/A.mp4",
                "https://video.twimg.com/tweet_video/B.mp4"
            ),
            assets.map { it.stream?.url }
        )
        assertEquals(
            listOf(
                "https://pbs.twimg.com/tweet_video_thumb/A.jpg",
                "https://pbs.twimg.com/tweet_video_thumb/B.jpg"
            ),
            assets.map { it.thumbnailUrl }
        )
    }

    @Test
    fun xTwitterMixedPhotoAndTwoGifsProducesThreeAssetsWithDistinctThumbnails() {
        val raw = """
            {
              "code": 200,
              "tweet": {
                "text": "1 photo + 2 gifs",
                "author": { "name": "Mixer" },
                "media": {
                  "photos": [
                    { "url": "https://pbs.twimg.com/media/Photo1.jpg", "width": 800, "height": 600 }
                  ],
                  "videos": [
                    {
                      "id": "mg1",
                      "type": "gif",
                      "url": "https://video.twimg.com/tweet_video/MG1.mp4",
                      "thumbnail_url": "https://pbs.twimg.com/tweet_video_thumb/MG1.jpg",
                      "width": 240,
                      "height": 240
                    },
                    {
                      "id": "mg2",
                      "type": "gif",
                      "url": "https://video.twimg.com/tweet_video/MG2.mp4",
                      "thumbnail_url": "https://pbs.twimg.com/tweet_video_thumb/MG2.jpg",
                      "width": 320,
                      "height": 320
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val media = XTwitterParser.parseFxTwitterJson(raw, "https://x.com/u/status/101", "https://x.com/u/status/101", "101")
        assertNotNull(media)
        val assets = media!!.toSelectableAssets()
        assertEquals(3, assets.size)
        assertEquals(listOf(AssetKind.IMAGE, AssetKind.GIF, AssetKind.GIF), assets.map { it.kind })
        assertEquals(3, assets.map { it.thumbnailUrl }.distinct().size)
        assertEquals(
            listOf(
                "https://pbs.twimg.com/media/Photo1.jpg?name=orig",
                "https://pbs.twimg.com/tweet_video_thumb/MG1.jpg",
                "https://pbs.twimg.com/tweet_video_thumb/MG2.jpg"
            ),
            assets.map { it.thumbnailUrl }
        )
    }

    @Test
    fun yuvToArgbConverterHandlesRotationsAndEncodesToValidGif() {
        // 4x4 synthetic YUV420 quadrants: TL=Red, TR=Green, BL=Blue, BR=White
        val w = 4
        val h = 4
        // BT.601 limited range approximate Y/U/V values
        val yRed = 81; val uRed = 90; val vRed = 240
        val yGrn = 145; val uGrn = 54; val vGrn = 34
        val yBlu = 41; val uBlu = 240; val vBlu = 110
        val yWht = 235; val uWht = 128; val vWht = 128

        val yPlane = ByteArray(w * h)
        val uPlane = ByteArray((w / 2) * (h / 2))
        val vPlane = ByteArray((w / 2) * (h / 2))
        for (py in 0 until h) {
            for (px in 0 until w) {
                val yy = when {
                    px < 2 && py < 2 -> yRed
                    px >= 2 && py < 2 -> yGrn
                    px < 2 && py >= 2 -> yBlu
                    else -> yWht
                }
                yPlane[py * w + px] = yy.toByte()
            }
        }
        uPlane[0] = uRed.toByte(); vPlane[0] = vRed.toByte()
        uPlane[1] = uGrn.toByte(); vPlane[1] = vGrn.toByte()
        uPlane[2] = uBlu.toByte(); vPlane[2] = vBlu.toByte()
        uPlane[3] = uWht.toByte(); vPlane[3] = vWht.toByte()

        fun isRed(c: Int) = ((c ushr 16) and 0xFF) > 180 && ((c ushr 8) and 0xFF) < 60 && (c and 0xFF) < 60
        fun isGreen(c: Int) = ((c ushr 16) and 0xFF) < 60 && ((c ushr 8) and 0xFF) > 180 && (c and 0xFF) < 60
        fun isBlue(c: Int) = ((c ushr 16) and 0xFF) < 60 && ((c ushr 8) and 0xFF) < 60 && (c and 0xFF) > 180
        fun isWhite(c: Int) = ((c ushr 16) and 0xFF) > 220 && ((c ushr 8) and 0xFF) > 220 && (c and 0xFF) > 220

        val out0 = IntArray(w * h)
        YuvToArgbConverter.yuv420PlanesToScaledArgb(
            yPlane, w, 1, uPlane, 2, 1, vPlane, 2, 1,
            0, 0, w, h, 0, w, h, out0
        )
        assertTrue("rot0 TL red", isRed(out0[0]))
        assertTrue("rot0 TR green", isGreen(out0[3]))
        assertTrue("rot0 BL blue", isBlue(out0[12]))
        assertTrue("rot0 BR white", isWhite(out0[15]))

        val out90 = IntArray(w * h)
        YuvToArgbConverter.yuv420PlanesToScaledArgb(
            yPlane, w, 1, uPlane, 2, 1, vPlane, 2, 1,
            0, 0, w, h, 90, w, h, out90
        )
        assertTrue("rot90 TL blue", isBlue(out90[0]))
        assertTrue("rot90 TR red", isRed(out90[3]))
        assertTrue("rot90 TR? no BR green", isGreen(out90[15]))
        assertTrue("rot90 BL white", isWhite(out90[12]))

        val out180 = IntArray(w * h)
        YuvToArgbConverter.yuv420PlanesToScaledArgb(
            yPlane, w, 1, uPlane, 2, 1, vPlane, 2, 1,
            0, 0, w, h, 180, w, h, out180
        )
        assertTrue("rot180 TL white", isWhite(out180[0]))
        assertTrue("rot180 BR red", isRed(out180[15]))

        val out270 = IntArray(w * h)
        YuvToArgbConverter.yuv420PlanesToScaledArgb(
            yPlane, w, 1, uPlane, 2, 1, vPlane, 2, 1,
            0, 0, w, h, 270, w, h, out270
        )
        assertTrue("rot270 TL green", isGreen(out270[0]))
        assertTrue("rot270 TR white", isWhite(out270[3]))
        assertTrue("rot270 BL red", isRed(out270[12]))

        // Verify scaled 164x206 frame encodes into a valid GIF readable by ImageIO
        val tw = 164
        val th = 206
        val scaled = IntArray(tw * th)
        YuvToArgbConverter.yuv420PlanesToScaledArgb(
            yPlane, w, 1, uPlane, 2, 1, vPlane, 2, 1,
            0, 0, w, h, 0, tw, th, scaled
        )
        val gifOut = ByteArrayOutputStream()
        val enc = GifStreamEncoder(gifOut, tw, th, dither = true)
        enc.writeHeader()
        enc.addFrame(scaled, 80)
        enc.finish()
        val imageIoClass = Class.forName("javax.imageio.ImageIO")
        val readMethod = imageIoClass.getMethod("read", InputStream::class.java)
        val decoded = readMethod.invoke(null, ByteArrayInputStream(gifOut.toByteArray()))
        assertNotNull(decoded)
    }

    @Test
    fun yuvToArgbConverterHandlesSemiPlanarNv12AndPlanarI420WithCropAndPadding() {
        val rawW = 8
        val rawH = 6
        val stride = 12 // padded rowStride > width
        val sliceHeight = 8
        val ySize = stride * sliceHeight
        // Fill crop region [2..5] x [2..5] with solid blue
        val yBlue = 41; val uBlue = 240; val vBlue = 110
        val nv12 = ByteArray(ySize + stride * (sliceHeight / 2))
        for (py in 2 until 6) {
            for (px in 2 until 6) {
                nv12[py * stride + px] = yBlue.toByte()
            }
        }
        for (uvY in 1 until 3) {
            for (uvX in 1 until 3) {
                val off = ySize + uvY * stride + uvX * 2
                nv12[off] = uBlue.toByte()
                nv12[off + 1] = vBlue.toByte()
            }
        }
        val outNv12 = IntArray(4 * 4)
        val nv12Buf = java.nio.ByteBuffer.wrap(nv12)
        YuvToArgbConverter.nv12OrI420BufferToScaledArgb(
            buffer = nv12Buf,
            baseOffset = 0,
            colorFormat = 21,
            stride = stride,
            sliceHeight = sliceHeight,
            cropLeft = 2,
            cropTop = 2,
            cropWidth = 4,
            cropHeight = 4,
            rotationDegrees = 0,
            targetWidth = 4,
            targetHeight = 4,
            outPixels = outNv12
        )
        assertTrue(outNv12.all { (it and 0xFF) > 180 && ((it ushr 16) and 0xFF) < 60 })

        // Planar I420 with padded stride
        val uvRowStride = stride / 2
        val uvSliceHeight = sliceHeight / 2
        val i420 = ByteArray(ySize + uvRowStride * uvSliceHeight * 2)
        for (py in 2 until 6) {
            for (px in 2 until 6) {
                i420[py * stride + px] = yBlue.toByte()
            }
        }
        val uBase = ySize
        val vBase = uBase + uvRowStride * uvSliceHeight
        for (uvY in 1 until 3) {
            for (uvX in 1 until 3) {
                i420[uBase + uvY * uvRowStride + uvX] = uBlue.toByte()
                i420[vBase + uvY * uvRowStride + uvX] = vBlue.toByte()
            }
        }
        val outI420 = IntArray(4 * 4)
        YuvToArgbConverter.nv12OrI420BufferToScaledArgb(
            buffer = java.nio.ByteBuffer.wrap(i420),
            baseOffset = 0,
            colorFormat = 19,
            stride = stride,
            sliceHeight = sliceHeight,
            cropLeft = 2,
            cropTop = 2,
            cropWidth = 4,
            cropHeight = 4,
            rotationDegrees = 0,
            targetWidth = 4,
            targetHeight = 4,
            outPixels = outI420
        )
        assertTrue(outI420.all { (it and 0xFF) > 180 && ((it ushr 16) and 0xFF) < 60 })
        // Avoid unused warnings for rawW / rawH sanity assertion
        assertTrue(stride > rawW && sliceHeight > rawH)
    }

    @Test
    fun rgbaBottomUpToArgbTopDownFlipsVerticallyAndEncodesToValidGif() {
        val w = 2
        val h = 2
        // OpenGL bottom-up rows: row0(bottom)=[Blue, White], row1(top)=[Red, Green]
        val rgba = byteArrayOf(
            0, 0, 255.toByte(), 255.toByte(),
            255.toByte(), 255.toByte(), 255.toByte(), 255.toByte(),
            255.toByte(), 0, 0, 255.toByte(),
            0, 255.toByte(), 0, 255.toByte()
        )
        val argb = IntArray(w * h)
        YuvToArgbConverter.rgbaBottomUpToArgbTopDown(rgba, w, h, argb)
        assertEquals(0xFFFF0000.toInt(), argb[0]) // TL = Red
        assertEquals(0xFF00FF00.toInt(), argb[1]) // TR = Green
        assertEquals(0xFF0000FF.toInt(), argb[2]) // BL = Blue
        assertEquals(0xFFFFFFFF.toInt(), argb[3]) // BR = White

        val out = ByteArrayOutputStream()
        val enc = GifStreamEncoder(out, w, h, dither = false)
        enc.writeHeader()
        enc.addFrame(argb, 80)
        enc.finish()
        val imageIoClass = Class.forName("javax.imageio.ImageIO")
        val readMethod = imageIoClass.getMethod("read", InputStream::class.java)
        val decoded = readMethod.invoke(null, ByteArrayInputStream(out.toByteArray()))
        assertNotNull(decoded)
    }
}
