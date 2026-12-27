package com.snsvideo.app.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer

/**
 * Pure-Kotlin + Android SDK Motion Photo muxer (Google Motion Photo V2 + MicroVideo V1 dual XMP).
 * Produces `MVIMG_*.jpg` recognized natively as Live / Motion Photos by Xiaomi HyperOS, OPPO,
 * vivo, Honor, Samsung, and Google Photos without bundling FFmpeg.
 */
object MotionPhotoMuxer {

    private val XMP_HEADER = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.US_ASCII)

    internal fun buildMotionPhotoXmp(
        videoByteLength: Int,
        presentationTimestampUs: Long = 0L
    ): ByteArray {
        val xml = """
            <x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="SNSVideo">
              <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                <rdf:Description rdf:about=""
                  xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"
                  xmlns:Container="http://ns.google.com/photos/1.0/container/"
                  xmlns:Item="http://ns.google.com/photos/1.0/container/item/"
                  GCamera:MicroVideo="1"
                  GCamera:MicroVideoVersion="1"
                  GCamera:MicroVideoOffset="$videoByteLength"
                  GCamera:MicroVideoPresentationTimestampUs="$presentationTimestampUs"
                  GCamera:MotionPhoto="1"
                  GCamera:MotionPhotoVersion="1"
                  GCamera:MotionPhotoPresentationTimestampUs="$presentationTimestampUs">
                  <Container:Directory>
                    <rdf:Seq>
                      <rdf:li rdf:parseType="Resource">
                        <Container:Item
                          Item:Mime="image/jpeg"
                          Item:Semantic="Primary"
                          Item:Length="0"
                          Item:Padding="0"/>
                      </rdf:li>
                      <rdf:li rdf:parseType="Resource">
                        <Container:Item
                          Item:Mime="video/mp4"
                          Item:Semantic="MotionPhoto"
                          Item:Length="$videoByteLength"
                          Item:Padding="0"/>
                      </rdf:li>
                    </rdf:Seq>
                  </Container:Directory>
                </rdf:Description>
              </rdf:RDF>
            </x:xmpmeta>
        """.trimIndent()
        return xml.toByteArray(Charsets.UTF_8)
    }

    internal fun injectMotionPhoto(jpegBytes: ByteArray, mp4Bytes: ByteArray): ByteArray {
        require(jpegBytes.size >= 4 && jpegBytes[0] == 0xFF.toByte() && jpegBytes[1] == 0xD8.toByte()) {
            "Input image is not a valid JPEG"
        }
        val xmpBytes = buildMotionPhotoXmp(mp4Bytes.size)
        val segmentLength = 2 + XMP_HEADER.size + xmpBytes.size
        require(segmentLength <= 0xFFFF) { "XMP segment exceeds APP1 max size" }

        // Find insertion point right after SOI (and after leading APP0 JFIF segment if present)
        var insertOffset = 2
        if (jpegBytes.size >= 6 &&
            jpegBytes[2] == 0xFF.toByte() &&
            jpegBytes[3] == 0xE0.toByte()
        ) {
            val app0Len = ((jpegBytes[4].toInt() and 0xFF) shl 8) or (jpegBytes[5].toInt() and 0xFF)
            val candidate = 4 + app0Len
            if (candidate in 6 until jpegBytes.size) {
                insertOffset = candidate
            }
        }

        val hasEoi = jpegBytes[jpegBytes.size - 2] == 0xFF.toByte() &&
            jpegBytes[jpegBytes.size - 1] == 0xD9.toByte()

        val out = ByteArrayOutputStream(jpegBytes.size + 4 + XMP_HEADER.size + xmpBytes.size + mp4Bytes.size + 2)
        // 1. SOI (+ optional APP0)
        out.write(jpegBytes, 0, insertOffset)
        // 2. APP1 XMP segment
        out.write(0xFF)
        out.write(0xE1)
        out.write((segmentLength ushr 8) and 0xFF)
        out.write(segmentLength and 0xFF)
        out.write(XMP_HEADER)
        out.write(xmpBytes)
        // 3. Remaining JPEG payload
        out.write(jpegBytes, insertOffset, jpegBytes.size - insertOffset)
        if (!hasEoi) {
            out.write(0xFF)
            out.write(0xD9)
        }
        // 4. Appended MP4 tail
        out.write(mp4Bytes)
        return out.toByteArray()
    }

    fun ensureJpegBytes(rawImageBytes: ByteArray): ByteArray {
        if (rawImageBytes.size >= 4 &&
            rawImageBytes[0] == 0xFF.toByte() &&
            rawImageBytes[1] == 0xD8.toByte()
        ) {
            return rawImageBytes
        }
        val bitmap = BitmapFactory.decodeByteArray(rawImageBytes, 0, rawImageBytes.size)
            ?: throw IllegalStateException("无法解码实况封面图片")
        return try {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
            out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    private fun isStandardMp4(file: File): Boolean {
        if (!file.exists() || file.length() < 12) return false
        return runCatching {
            val header = ByteArray(12)
            file.inputStream().use { it.read(header) }
            val ftyp = String(header, 4, 4, Charsets.US_ASCII)
            val brand = String(header, 8, 4, Charsets.US_ASCII)
            ftyp == "ftyp" && !brand.equals("qt  ", ignoreCase = true)
        }.getOrDefault(false)
    }

    /**
     * Losslessly remuxes QuickTime `.mov` (common on Weibo Live Photos) into standard `.mp4`
     * using Android's built-in MediaExtractor + MediaMuxer.
     */
    fun remuxToMp4IfNeeded(inputFile: File, outputFile: File): File {
        if (isStandardMp4(inputFile)) return inputFile
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            extractor.setDataSource(inputFile.absolutePath)
            val trackCount = extractor.trackCount
            if (trackCount == 0) return inputFile

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val trackMap = HashMap<Int, Int>()
            var maxBufferSize = 256 * 1024

            for (i in 0 until trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    extractor.selectTrack(i)
                    val dstIndex = muxer.addTrack(format)
                    trackMap[i] = dstIndex
                    if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                        val size = format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
                        if (size > maxBufferSize) maxBufferSize = size
                    }
                }
            }
            if (trackMap.isEmpty()) return inputFile

            muxer.start()
            val buffer = ByteBuffer.allocate(maxBufferSize)
            val bufferInfo = MediaCodec.BufferInfo()
            while (true) {
                bufferInfo.offset = 0
                bufferInfo.size = extractor.readSampleData(buffer, 0)
                if (bufferInfo.size < 0) break
                bufferInfo.presentationTimeUs = extractor.sampleTime
                bufferInfo.flags = extractor.sampleFlags
                val srcTrack = extractor.sampleTrackIndex
                val dstTrack = trackMap[srcTrack]
                if (dstTrack != null) {
                    muxer.writeSampleData(dstTrack, buffer, bufferInfo)
                }
                extractor.advance()
            }
            muxer.stop()
            if (outputFile.exists() && outputFile.length() > 0L) outputFile else inputFile
        } catch (_: Exception) {
            inputFile
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    fun buildMotionPhoto(rawImageBytes: ByteArray, videoFile: File, tempMp4File: File): ByteArray {
        val jpegBytes = ensureJpegBytes(rawImageBytes)
        val mp4File = remuxToMp4IfNeeded(videoFile, tempMp4File)
        val mp4Bytes = mp4File.readBytes()
        return injectMotionPhoto(jpegBytes, mp4Bytes)
    }
}
