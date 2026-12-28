package com.snsvideo.app

import com.snsvideo.app.media.GifEncoder
import com.snsvideo.app.media.GifFrame
import com.snsvideo.app.model.Platform
import com.snsvideo.app.model.formatDownloadFilename
import com.snsvideo.app.parser.BilibiliParser
import com.snsvideo.app.parser.UrlExtractor
import com.snsvideo.app.update.AppUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class V110FeaturesTest {

    @Test
    fun bilibiliDashPlayUrlPairsVideoWithBestAudio() {
        val dashJson = """
            {
              "code": 0,
              "data": {
                "dash": {
                  "video": [
                    {
                      "id": 120,
                      "baseUrl": "https://upos.bilivideo.com/4k_hevc.m4s",
                      "bandwidth": 8000000,
                      "width": 3840,
                      "height": 2160,
                      "codecs": "hev1.1.6.L150.90"
                    },
                    {
                      "id": 80,
                      "baseUrl": "https://upos.bilivideo.com/1080_hevc.m4s",
                      "bandwidth": 2000000,
                      "width": 1920,
                      "height": 1080,
                      "codecs": "hev1.1.6.L120.90"
                    },
                    {
                      "id": 80,
                      "baseUrl": "https://upos.bilivideo.com/1080_avc.m4s",
                      "bandwidth": 1800000,
                      "width": 1920,
                      "height": 1080,
                      "codecs": "avc1.640032"
                    }
                  ],
                  "audio": [
                    { "id": 30216, "baseUrl": "https://upos.bilivideo.com/audio_64k.m4s", "bandwidth": 64000 },
                    { "id": 30280, "baseUrl": "https://upos.bilivideo.com/audio_192k.m4s", "bandwidth": 192000 }
                  ]
                }
              }
            }
        """.trimIndent()
        val streams = BilibiliParser.parseDashPlayUrlJson(dashJson, mapOf("Referer" to "https://www.bilibili.com/"))
        assertEquals(3, streams.size) // 4K + 1080P (avc preferred) + audio-only
        assertEquals("4K", streams[0].quality)
        assertEquals("https://upos.bilivideo.com/audio_192k.m4s", streams[0].audioUrl)
        assertEquals("1080P", streams[1].quality)
        assertEquals("https://upos.bilivideo.com/1080_avc.m4s", streams[1].url)
        assertTrue(streams[2].isAudioOnly)
        assertEquals("https://upos.bilivideo.com/audio_192k.m4s", streams[2].url)
    }

    @Test
    fun formatDownloadFilenameAppliesAllPlaceholdersAndSanitizes() {
        val name = formatDownloadFilename(
            template = "{platform}_{date}_{author}_{title}_{id}",
            title = "测试/标题:特殊*字符?",
            author = "博主A",
            platform = Platform.DOUYIN,
            id = "dy_123",
            dateStr = "20261228"
        )
        assertEquals("抖音_20261228_博主A_测试_标题_特殊_字符_dy_123", name)
        assertFalse(name.contains("/"))
        assertFalse(name.contains(":"))
        assertFalse(name.contains("*"))
        assertFalse(name.contains("?"))

        assertEquals(
            "纯标题",
            formatDownloadFilename("", "纯标题", "作者", Platform.WEIBO, "wb_1")
        )
    }

    @Test
    fun gifEncoderWithFloydSteinbergDitheringProducesValidGif89a() {
        val w = 16
        val h = 16
        val pixels1 = IntArray(w * h) { idx ->
            val r = (idx % w) * 16
            val g = (idx / w) * 16
            (0xFF shl 24) or (r shl 16) or (g shl 8) or 128
        }
        val pixels2 = IntArray(w * h) { idx ->
            val b = (idx % w) * 16
            (0xFF shl 24) or (200 shl 16) or (50 shl 8) or b
        }
        val out = ByteArrayOutputStream()
        GifEncoder.encode(
            frames = listOf(
                GifFrame(w, h, pixels1, 80),
                GifFrame(w, h, pixels2, 80)
            ),
            output = out,
            dither = true
        )
        val bytes = out.toByteArray()
        assertTrue("Encoded GIF must be non-empty", bytes.size > 600)
        assertEquals("GIF89a", String(bytes, 0, 6, Charsets.US_ASCII))
        assertEquals(0x3B.toByte(), bytes.last())
    }

    @Test
    fun urlExtractorExtractsMultipleUniqueUrlsForBatchParsing() {
        val batchText = """
            第一条 https://v.douyin.com/abc123/ 复制打开抖音
            第二条 https://x.com/user/status/1234567890
            重复 https://v.douyin.com/abc123/
            第三条 https://www.bilibili.com/video/BV1GJ411x7h7
        """.trimIndent()
        val urls = UrlExtractor.extractAllUrls(batchText).distinct()
        assertEquals(3, urls.size)
        assertEquals("https://v.douyin.com/abc123/", urls[0])
        assertEquals("https://x.com/user/status/1234567890", urls[1])
        assertEquals("https://www.bilibili.com/video/BV1GJ411x7h7", urls[2])
    }

    @Test
    fun bilibiliViewMetadataIncludesMultiplePages() {
        val viewJson = """
            {
              "code": 0,
              "data": {
                "bvid": "BV1MultiPage",
                "cid": 1001,
                "title": "教程合集",
                "pic": "http://i0.hdslb.com/cover.jpg",
                "duration": 600,
                "owner": { "name": "UP主" },
                "pages": [
                  { "page": 1, "cid": 1001, "part": "入门", "duration": 200 },
                  { "page": 2, "cid": 1002, "part": "进阶", "duration": 400 }
                ]
              }
            }
        """.trimIndent()
        val meta = BilibiliParser.parseViewJson(viewJson)
        assertNotNull(meta)
        assertEquals(2, meta!!.pages.size)
        assertEquals("进阶", meta.pages[1].part)
        assertTrue(AppUpdater.isNewerVersion("v1.1.0", "1.0.1"))
    }
}
