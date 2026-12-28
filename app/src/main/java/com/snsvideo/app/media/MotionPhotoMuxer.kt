package com.snsvideo.app.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import com.snsvideo.app.model.LivePhotoBrandProfile
import com.snsvideo.app.model.detectDeviceLivePhotoBrand
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer

/**
 * Pure-Kotlin + Android SDK vendor-aware Motion Photo / Live Photo muxer.
 * Supports:
 * - OPPO / OnePlus / realme (ColorOS): EXIF UserComment `Oplus_8388608` + `OpCamera` XMP (`OLivePhotoVersion=2`)
 * - Xiaomi / Redmi (HyperOS / MIUI): EXIF tag `0x8897` (34967) + `MVIMG_` + `MicroVideo` / `MotionPhoto` XMP
 * - vivo / iQOO (OriginOS): Standard Google MotionPhoto V2 + MicroVideo V1 (plus optional legacy dual-file pairing)
 * - Generic Google standard (Pixel, Samsung, Honor)
 */
object MotionPhotoMuxer {

    private val XMP_HEADER = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.US_ASCII)
    private val EXIF_HEADER = "Exif\u0000\u0000".toByteArray(Charsets.US_ASCII)
    private val OPLUS_USER_COMMENT = "ASCII\u0000\u0000\u0000Oplus_8388608".toByteArray(Charsets.US_ASCII)
    private val EXIF_VERSION_BYTES = "0232".toByteArray(Charsets.US_ASCII)

    fun resolveEffectiveProfile(
        selected: LivePhotoBrandProfile,
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        brand: String = Build.BRAND.orEmpty()
    ): LivePhotoBrandProfile {
        return if (selected == LivePhotoBrandProfile.AUTO) {
            detectDeviceLivePhotoBrand(manufacturer, brand)
        } else {
            selected
        }
    }

    internal fun buildVendorExifApp1(profile: LivePhotoBrandProfile): ByteArray {
        val effective = if (profile == LivePhotoBrandProfile.AUTO) LivePhotoBrandProfile.GOOGLE else profile
        val tiff = ByteArrayOutputStream(128)

        fun writeU16LE(v: Int) {
            tiff.write(v and 0xFF)
            tiff.write((v ushr 8) and 0xFF)
        }

        fun writeU32LE(v: Int) {
            tiff.write(v and 0xFF)
            tiff.write((v ushr 8) and 0xFF)
            tiff.write((v ushr 16) and 0xFF)
            tiff.write((v ushr 24) and 0xFF)
        }

        fun writeEntry(tag: Int, type: Int, count: Int, valueOrOffset: Int) {
            writeU16LE(tag)
            writeU16LE(type)
            writeU32LE(count)
            writeU32LE(valueOrOffset)
        }

        fun writeEntryBytes(tag: Int, type: Int, count: Int, fourBytes: ByteArray) {
            writeU16LE(tag)
            writeU16LE(type)
            writeU32LE(count)
            for (i in 0 until 4) {
                tiff.write(fourBytes.getOrElse(i) { 0 }.toInt() and 0xFF)
            }
        }

        // TIFF Little-Endian Header (8 bytes)
        tiff.write('I'.code)
        tiff.write('I'.code)
        writeU16LE(0x002A)
        writeU32LE(8) // IFD0 offset

        // IFD0 at TIFF offset 8: 2 entries (2 + 24 + 4 = 30 bytes -> ExifIFD starts at offset 38)
        writeU16LE(2)
        writeEntry(tag = 0x0112, type = 3, count = 1, valueOrOffset = 1) // Orientation = Normal
        writeEntry(tag = 0x8769, type = 4, count = 1, valueOrOffset = 38) // ExifIFDPointer = 38
        writeU32LE(0) // Next IFD = none

        // ExifIFD at TIFF offset 38 (entries strictly sorted ascending by tag)
        when (effective) {
            LivePhotoBrandProfile.XIAOMI -> {
                writeU16LE(2)
                writeEntry(tag = 0x8897, type = 1, count = 1, valueOrOffset = 1) // Xiaomi MotionPhoto tag (34967)
                writeEntryBytes(tag = 0x9000, type = 7, count = 4, fourBytes = EXIF_VERSION_BYTES)
                writeU32LE(0)
            }
            LivePhotoBrandProfile.OPPO -> {
                val dataOffset = 38 + 2 + 2 * 12 + 4 // 68
                writeU16LE(2)
                writeEntryBytes(tag = 0x9000, type = 7, count = 4, fourBytes = EXIF_VERSION_BYTES)
                writeEntry(tag = 0x9286, type = 7, count = OPLUS_USER_COMMENT.size, valueOrOffset = dataOffset)
                writeU32LE(0)
                tiff.write(OPLUS_USER_COMMENT)
            }
            LivePhotoBrandProfile.VIVO,
            LivePhotoBrandProfile.GOOGLE,
            LivePhotoBrandProfile.AUTO -> {
                writeU16LE(1)
                writeEntryBytes(tag = 0x9000, type = 7, count = 4, fourBytes = EXIF_VERSION_BYTES)
                writeU32LE(0)
            }
        }

        val tiffBytes = tiff.toByteArray()
        val segmentLength = 2 + EXIF_HEADER.size + tiffBytes.size
        require(segmentLength <= 0xFFFF) { "EXIF segment exceeds APP1 max size" }

        val app1 = ByteArrayOutputStream(2 + segmentLength)
        app1.write(0xFF)
        app1.write(0xE1)
        app1.write((segmentLength ushr 8) and 0xFF)
        app1.write(segmentLength and 0xFF)
        app1.write(EXIF_HEADER)
        app1.write(tiffBytes)
        return app1.toByteArray()
    }

    internal fun buildMotionPhotoXmp(
        videoByteLength: Int,
        profile: LivePhotoBrandProfile = LivePhotoBrandProfile.GOOGLE,
        presentationTimestampUs: Long = 0L
    ): ByteArray {
        val effective = if (profile == LivePhotoBrandProfile.AUTO) LivePhotoBrandProfile.GOOGLE else profile
        val xml = if (effective == LivePhotoBrandProfile.OPPO) {
            """
            <x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="SNSVideo">
              <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                <rdf:Description rdf:about=""
                  xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"
                  xmlns:OpCamera="http://ns.oplus.com/photos/1.0/camera/"
                  xmlns:Container="http://ns.google.com/photos/1.0/container/"
                  xmlns:Item="http://ns.google.com/photos/1.0/container/item/"
                  GCamera:MotionPhoto="1"
                  GCamera:MotionPhotoVersion="1"
                  GCamera:MotionPhotoPresentationTimestampUs="$presentationTimestampUs"
                  OpCamera:MotionPhotoPrimaryPresentationTimestampUs="$presentationTimestampUs"
                  OpCamera:MotionPhotoOwner="oplus"
                  OpCamera:OLivePhotoVersion="2"
                  OpCamera:VideoLength="$videoByteLength">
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
        } else {
            """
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
        }
        return xml.toByteArray(Charsets.UTF_8)
    }

    private fun startsWithAt(data: ByteArray, offset: Int, prefix: ByteArray): Boolean {
        if (offset + prefix.size > data.size) return false
        for (i in prefix.indices) {
            if (data[offset + i] != prefix[i]) return false
        }
        return true
    }

    internal fun injectMotionPhoto(
        jpegBytes: ByteArray,
        mp4Bytes: ByteArray,
        profile: LivePhotoBrandProfile = LivePhotoBrandProfile.GOOGLE
    ): ByteArray {
        require(jpegBytes.size >= 4 && jpegBytes[0] == 0xFF.toByte() && jpegBytes[1] == 0xD8.toByte()) {
            "Input image is not a valid JPEG"
        }
        val effective = if (profile == LivePhotoBrandProfile.AUTO) LivePhotoBrandProfile.GOOGLE else profile
        val exifApp1 = buildVendorExifApp1(effective)
        val xmpBytes = buildMotionPhotoXmp(mp4Bytes.size, effective)
        val xmpSegLen = 2 + XMP_HEADER.size + xmpBytes.size
        require(xmpSegLen <= 0xFFFF) { "XMP segment exceeds APP1 max size" }

        // Parse JPEG markers up to SOS (0xFFDA), preserving APP0/other markers while stripping stale APP1 Exif/XMP
        val leadingApp0 = ByteArrayOutputStream()
        val remainingBody = ByteArrayOutputStream(jpegBytes.size)
        var pos = 2
        while (pos + 1 < jpegBytes.size) {
            if (jpegBytes[pos] != 0xFF.toByte()) {
                remainingBody.write(jpegBytes, pos, jpegBytes.size - pos)
                pos = jpegBytes.size
                break
            }
            // Skip fill 0xFF bytes
            while (pos < jpegBytes.size && jpegBytes[pos] == 0xFF.toByte()) pos++
            if (pos >= jpegBytes.size) break
            val marker = jpegBytes[pos].toInt() and 0xFF
            pos++

            // Stop walking at Start Of Scan (SOS) or EOI
            if (marker == 0xDA || marker == 0xD9) {
                remainingBody.write(0xFF)
                remainingBody.write(marker)
                remainingBody.write(jpegBytes, pos, jpegBytes.size - pos)
                pos = jpegBytes.size
                break
            }
            // Standalone markers without length
            if (marker == 0x01 || marker in 0xD0..0xD8) {
                remainingBody.write(0xFF)
                remainingBody.write(marker)
                continue
            }
            if (pos + 1 >= jpegBytes.size) {
                remainingBody.write(0xFF)
                remainingBody.write(marker)
                remainingBody.write(jpegBytes, pos, jpegBytes.size - pos)
                pos = jpegBytes.size
                break
            }

            val segLen = ((jpegBytes[pos].toInt() and 0xFF) shl 8) or (jpegBytes[pos + 1].toInt() and 0xFF)
            val segEnd = pos + segLen
            if (segLen < 2 || segEnd > jpegBytes.size) {
                remainingBody.write(0xFF)
                remainingBody.write(marker)
                remainingBody.write(jpegBytes, pos, jpegBytes.size - pos)
                pos = jpegBytes.size
                break
            }

            val payloadStart = pos + 2
            val isApp1Exif = marker == 0xE1 && startsWithAt(jpegBytes, payloadStart, EXIF_HEADER)
            val isApp1Xmp = marker == 0xE1 && startsWithAt(jpegBytes, payloadStart, XMP_HEADER)

            when {
                isApp1Exif || isApp1Xmp -> {
                    // Strip stale EXIF/XMP to prevent conflicts with newly injected vendor metadata
                }
                marker == 0xE0 && leadingApp0.size() == 0 -> {
                    leadingApp0.write(0xFF)
                    leadingApp0.write(marker)
                    leadingApp0.write(jpegBytes, pos, segLen)
                }
                else -> {
                    remainingBody.write(0xFF)
                    remainingBody.write(marker)
                    remainingBody.write(jpegBytes, pos, segLen)
                }
            }
            pos = segEnd
        }

        val bodyBytes = remainingBody.toByteArray()
        val hasEoi = bodyBytes.size >= 2 &&
            bodyBytes[bodyBytes.size - 2] == 0xFF.toByte() &&
            bodyBytes[bodyBytes.size - 1] == 0xD9.toByte()

        val out = ByteArrayOutputStream(
            2 + leadingApp0.size() + exifApp1.size + 4 + XMP_HEADER.size + xmpBytes.size + bodyBytes.size + mp4Bytes.size + 2
        )
        // 1. SOI + optional APP0
        out.write(0xFF)
        out.write(0xD8)
        out.write(leadingApp0.toByteArray())
        // 2. Vendor-specific APP1 Exif
        out.write(exifApp1)
        // 3. Vendor-specific APP1 XMP
        out.write(0xFF)
        out.write(0xE1)
        out.write((xmpSegLen ushr 8) and 0xFF)
        out.write(xmpSegLen and 0xFF)
        out.write(XMP_HEADER)
        out.write(xmpBytes)
        // 4. Remaining JPEG payload + EOI
        out.write(bodyBytes)
        if (!hasEoi) {
            out.write(0xFF)
            out.write(0xD9)
        }
        // 5. Appended MP4 tail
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

    fun buildMotionPhoto(
        rawImageBytes: ByteArray,
        videoFile: File,
        tempMp4File: File,
        profile: LivePhotoBrandProfile = LivePhotoBrandProfile.GOOGLE
    ): ByteArray {
        val jpegBytes = ensureJpegBytes(rawImageBytes)
        val mp4File = remuxToMp4IfNeeded(videoFile, tempMp4File)
        val mp4Bytes = mp4File.readBytes()
        return injectMotionPhoto(jpegBytes, mp4Bytes, profile)
    }
}
