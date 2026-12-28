package com.snsvideo.app

import com.snsvideo.app.media.MotionPhotoMuxer
import com.snsvideo.app.model.AssetKind
import com.snsvideo.app.model.LivePhotoBrandProfile
import com.snsvideo.app.model.detectDeviceLivePhotoBrand
import com.snsvideo.app.model.toSelectableAssets
import com.snsvideo.app.parser.BilibiliParser
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class LivePhotoVendorCompatTest {

    private fun minimalJpeg(): ByteArray = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(),
        0xFF.toByte(), 0xE0.toByte(), 0x00, 0x04, 0x01, 0x02,
        0xFF.toByte(), 0xDA.toByte(), 0x00, 0x02, 0xAA.toByte(), 0xBB.toByte(),
        0xFF.toByte(), 0xD9.toByte()
    )

    private fun countOccurrences(haystack: String, needle: String): Int {
        var count = 0
        var idx = 0
        while (true) {
            val found = haystack.indexOf(needle, idx)
            if (found < 0) break
            count++
            idx = found + needle.length
        }
        return count
    }

    @Test
    fun detectDeviceLivePhotoBrandCoversAllMajorVendors() {
        assertEquals(LivePhotoBrandProfile.OPPO, detectDeviceLivePhotoBrand("OPPO", "OPPO"))
        assertEquals(LivePhotoBrandProfile.OPPO, detectDeviceLivePhotoBrand("OnePlus", "OnePlus"))
        assertEquals(LivePhotoBrandProfile.OPPO, detectDeviceLivePhotoBrand("realme", "realme"))
        assertEquals(LivePhotoBrandProfile.XIAOMI, detectDeviceLivePhotoBrand("Xiaomi", "Redmi"))
        assertEquals(LivePhotoBrandProfile.XIAOMI, detectDeviceLivePhotoBrand("Xiaomi", "POCO"))
        assertEquals(LivePhotoBrandProfile.VIVO, detectDeviceLivePhotoBrand("vivo", "vivo"))
        assertEquals(LivePhotoBrandProfile.VIVO, detectDeviceLivePhotoBrand("vivo", "iQOO"))
        assertEquals(LivePhotoBrandProfile.GOOGLE, detectDeviceLivePhotoBrand("Google", "Pixel 8"))
    }

    @Test
    fun oppoProfileInjectsOplusUserCommentAndOpCameraXmp() {
        val mp4 = "OP_MP4_PAYLOAD_987654".toByteArray(Charsets.US_ASCII)
        val muxed = MotionPhotoMuxer.injectMotionPhoto(minimalJpeg(), mp4, LivePhotoBrandProfile.OPPO)
        val latin = String(muxed, Charsets.ISO_8859_1)

        // Valid TIFF Little-Endian header inside APP1 Exif
        assertTrue(latin.contains("Exif\u0000\u0000II*\u0000"))
        // OPPO UserComment marker
        assertTrue(latin.contains("ASCII\u0000\u0000\u0000Oplus_8388608"))
        // OpCamera XMP namespace & attributes
        assertTrue(latin.contains("xmlns:OpCamera=\"http://ns.oplus.com/photos/1.0/camera/\""))
        assertTrue(latin.contains("OpCamera:MotionPhotoOwner=\"oplus\""))
        assertTrue(latin.contains("OpCamera:OLivePhotoVersion=\"2\""))
        assertTrue(latin.contains("OpCamera:VideoLength=\"${mp4.size}\""))
        assertTrue(latin.contains("Container:Directory"))
        assertTrue(latin.contains("Item:Length=\"${mp4.size}\""))
        // Must NOT inject Xiaomi private tag 0x8897
        val xiaomiEntry = byteArrayOf(0x97.toByte(), 0x88.toByte(), 0x01, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00)
        assertFalse(containsBytes(muxed, xiaomiEntry))
        // EOI right before exact MP4 tail
        assertEquals(0xFF.toByte(), muxed[muxed.size - mp4.size - 2])
        assertEquals(0xD9.toByte(), muxed[muxed.size - mp4.size - 1])
        assertArrayEquals(mp4, muxed.copyOfRange(muxed.size - mp4.size, muxed.size))
    }

    @Test
    fun xiaomiProfileInjectsExif0x8897AndMicroVideoTags() {
        val mp4 = "MI_MP4_PAYLOAD_12345".toByteArray(Charsets.US_ASCII)
        val muxed = MotionPhotoMuxer.injectMotionPhoto(minimalJpeg(), mp4, LivePhotoBrandProfile.XIAOMI)
        val latin = String(muxed, Charsets.ISO_8859_1)

        // Exact TIFF ExifIFD entry for 0x8897 (tag=0x8897, type=BYTE(1), count=1, value=1)
        val xiaomiEntry = byteArrayOf(0x97.toByte(), 0x88.toByte(), 0x01, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00)
        assertTrue("Expected Xiaomi EXIF 0x8897 entry in APP1", containsBytes(muxed, xiaomiEntry))
        assertTrue(latin.contains("GCamera:MicroVideo=\"1\""))
        assertTrue(latin.contains("GCamera:MicroVideoOffset=\"${mp4.size}\""))
        assertTrue(latin.contains("GCamera:MotionPhoto=\"1\""))
        assertFalse(latin.contains("Oplus_8388608"))
        assertArrayEquals(mp4, muxed.copyOfRange(muxed.size - mp4.size, muxed.size))
    }

    @Test
    fun stripsStaleExifAndXmpSegmentsBeforeInjectingNewOnes() {
        val staleExifPayload = "Exif\u0000\u0000STALE_EXIF".toByteArray(Charsets.US_ASCII)
        val staleXmpPayload = "http://ns.adobe.com/xap/1.0/\u0000<stale/>".toByteArray(Charsets.US_ASCII)
        val jpegWithStale = ByteArrayOutputStream().apply {
            write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
            // Stale APP1 Exif
            write(byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0x00, (staleExifPayload.size + 2).toByte()))
            write(staleExifPayload)
            // Stale APP1 XMP
            write(byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0x00, (staleXmpPayload.size + 2).toByte()))
            write(staleXmpPayload)
            // SOS + dummy payload + EOI
            write(byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x02, 0x11, 0x22, 0xFF.toByte(), 0xD9.toByte()))
        }.toByteArray()

        val muxed = MotionPhotoMuxer.injectMotionPhoto(jpegWithStale, "VID".toByteArray(), LivePhotoBrandProfile.VIVO)
        val latin = String(muxed, Charsets.ISO_8859_1)
        assertFalse(latin.contains("STALE_EXIF"))
        assertFalse(latin.contains("<stale/>"))
        assertEquals(1, countOccurrences(latin, "Exif\u0000\u0000"))
        assertEquals(1, countOccurrences(latin, "http://ns.adobe.com/xap/1.0/\u0000"))
    }

    @Test
    fun bilibiliDynamicOpusExtractsLivePhotoUrl() {
        val opusJson = """
            {
              "code": 0,
              "data": {
                "item": {
                  "modules": {
                    "module_author": { "name": "B站UP" },
                    "module_dynamic": {
                      "major": {
                        "opus": {
                          "title": "B站实况动态",
                          "pics": [
                            {
                              "url": "http://i0.hdslb.com/bfs/new_dyn/live1.jpg@1080w.webp",
                              "live_url": "http://upos.bilivideo.com/live1.mp4",
                              "width": 1080,
                              "height": 1440
                            }
                          ]
                        }
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val media = BilibiliParser.parseDynamicDetailJson(opusJson, "https://www.bilibili.com/opus/789", "https://www.bilibili.com/opus/789", "789")
        assertNotNull(media)
        val assets = media!!.toSelectableAssets()
        assertEquals(1, assets.size)
        assertEquals(AssetKind.LIVE_PHOTO, assets[0].kind)
        assertEquals("https://upos.bilivideo.com/live1.mp4", assets[0].imageItem!!.liveVideoUrl)
        assertEquals("https://i0.hdslb.com/bfs/new_dyn/live1.jpg", assets[0].imageItem!!.url)
    }

    private fun containsBytes(haystack: ByteArray, needle: ByteArray): Boolean {
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return true
        }
        return false
    }
}
