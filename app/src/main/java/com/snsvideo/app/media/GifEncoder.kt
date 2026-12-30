package com.snsvideo.app.media

import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Build
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer

data class GifFrame(
    val width: Int,
    val height: Int,
    val argbPixels: IntArray,
    val delayMs: Int
)

/**
 * Streaming pure-Kotlin GIF89a animated image encoder with median-cut 256-color quantization,
 * optional Floyd-Steinberg error-diffusion dithering, and LZW compression.
 * Encodes one frame at a time to keep peak RAM minimal on Android devices.
 */
class GifStreamEncoder(
    private val output: OutputStream,
    private val width: Int,
    private val height: Int,
    private val dither: Boolean = false
) {
    private var headerWritten = false
    private var finished = false

    fun writeHeader() {
        if (headerWritten) return
        headerWritten = true

        // 1. Header: GIF89a
        output.write("GIF89a".toByteArray(Charsets.US_ASCII))

        // 2. Logical Screen Descriptor (no global color table; each frame uses its own optimal 256-color LCT)
        GifEncoder.writeShortLE(output, width)
        GifEncoder.writeShortLE(output, height)
        output.write(0x70) // 8-bit color resolution, no global color table
        output.write(0x00) // Background color index
        output.write(0x00) // Pixel aspect ratio

        // 3. Netscape 2.0 Application Extension for infinite loop
        output.write(
            byteArrayOf(
                0x21, 0xFF.toByte(), 0x0B,
                'N'.code.toByte(), 'E'.code.toByte(), 'T'.code.toByte(), 'S'.code.toByte(),
                'C'.code.toByte(), 'A'.code.toByte(), 'P'.code.toByte(), 'E'.code.toByte(),
                '2'.code.toByte(), '.'.code.toByte(), '0'.code.toByte(),
                0x03, 0x01, 0x00, 0x00, 0x00
            )
        )
    }

    fun addFrame(argbPixels: IntArray, delayMs: Int) {
        require(argbPixels.size == width * height) {
            "Frame pixel count ${argbPixels.size} does not match ${width}x${height}"
        }
        if (!headerWritten) writeHeader()

        val palette = GifEncoder.buildMedianCutPalette(argbPixels)
        val indexed = GifEncoder.mapPixelsToPalette(argbPixels, palette, width, height, dither)
        val delayCs = (delayMs / 10).coerceIn(2, 65535)

        // Graphic Control Extension
        output.write(0x21)
        output.write(0xF9)
        output.write(0x04)
        output.write(0x04) // Disposal method = do not dispose
        GifEncoder.writeShortLE(output, delayCs)
        output.write(0x00) // No transparent index
        output.write(0x00) // Block terminator

        // Image Descriptor
        output.write(0x2C)
        GifEncoder.writeShortLE(output, 0)
        GifEncoder.writeShortLE(output, 0)
        GifEncoder.writeShortLE(output, width)
        GifEncoder.writeShortLE(output, height)
        output.write(0x87) // Local color table flag=1, size=2^(7+1)=256

        // Local Color Table (256 * 3 bytes)
        output.write(palette)

        // LZW-compressed pixel indices (minCodeSize = 8)
        GifEncoder.writeLzwData(output, indexed, minCodeSize = 8)
    }

    fun finish() {
        if (finished) return
        finished = true
        if (!headerWritten) writeHeader()
        // GIF Trailer
        output.write(0x3B)
        output.flush()
    }
}

/**
 * Pure-Kotlin GIF89a animated image encoder with median-cut 256-color quantization and LZW compression.
 * Zero external dependencies — converts X / Twitter animated MP4 loops into real shareable `.gif` files.
 */
object GifEncoder {

    fun encode(frames: List<GifFrame>, output: OutputStream, dither: Boolean = false) {
        require(frames.isNotEmpty()) { "At least one frame is required to encode GIF" }
        val width = frames.first().width
        val height = frames.first().height
        val stream = GifStreamEncoder(output, width, height, dither = dither)
        stream.writeHeader()
        for (frame in frames) {
            stream.addFrame(frame.argbPixels, frame.delayMs)
        }
        stream.finish()
    }

    internal fun writeShortLE(output: OutputStream, value: Int) {
        output.write(value and 0xFF)
        output.write((value ushr 8) and 0xFF)
    }

    private class ColorBox(val pixels: IntArray, val start: Int, val end: Int) {
        val count: Int get() = end - start
        var minR = 0; var maxR = 0
        var minG = 0; var maxG = 0
        var minB = 0; var maxB = 0

        init {
            recomputeBounds()
        }

        private fun recomputeBounds() {
            var r0 = 255; var r1 = 0
            var g0 = 255; var g1 = 0
            var b0 = 255; var b1 = 0
            for (i in start until end) {
                val c = pixels[i]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                if (r < r0) r0 = r; if (r > r1) r1 = r
                if (g < g0) g0 = g; if (g > g1) g1 = g
                if (b < b0) b0 = b; if (b > b1) b1 = b
            }
            minR = r0; maxR = r1
            minG = g0; maxG = g1
            minB = b0; maxB = b1
        }

        fun maxRange(): Int {
            val dr = maxR - minR
            val dg = maxG - minG
            val db = maxB - minB
            return maxOf(dr, maxOf(dg, db))
        }

        fun split(): Pair<ColorBox, ColorBox> {
            val dr = maxR - minR
            val dg = maxG - minG
            val db = maxB - minB
            val channelShift = when {
                dg >= dr && dg >= db -> 8
                dr >= db -> 16
                else -> 0
            }
            // Bucket sort by selected channel (0..255) for O(n) median split
            val hist = IntArray(256)
            for (i in start until end) {
                hist[(pixels[i] ushr channelShift) and 0xFF]++
            }
            val half = count / 2
            var acc = 0
            var medianVal = 128
            for (v in 0..255) {
                acc += hist[v]
                if (acc >= half) {
                    medianVal = v
                    break
                }
            }
            var lo = start
            var hi = end - 1
            while (lo <= hi) {
                while (lo <= hi && ((pixels[lo] ushr channelShift) and 0xFF) <= medianVal) lo++
                while (lo <= hi && ((pixels[hi] ushr channelShift) and 0xFF) > medianVal) hi--
                if (lo < hi) {
                    val tmp = pixels[lo]
                    pixels[lo] = pixels[hi]
                    pixels[hi] = tmp
                    lo++
                    hi--
                }
            }
            val splitIdx = lo.coerceIn(start + 1, end - 1)
            return ColorBox(pixels, start, splitIdx) to ColorBox(pixels, splitIdx, end)
        }

        fun averageRgb(): Triple<Int, Int, Int> {
            if (count <= 0) return Triple(0, 0, 0)
            var sr = 0L; var sg = 0L; var sb = 0L
            for (i in start until end) {
                val c = pixels[i]
                sr += (c ushr 16) and 0xFF
                sg += (c ushr 8) and 0xFF
                sb += c and 0xFF
            }
            return Triple((sr / count).toInt(), (sg / count).toInt(), (sb / count).toInt())
        }
    }

    internal fun buildMedianCutPalette(argbPixels: IntArray): ByteArray {
        val targetSamples = 4096
        val step = (argbPixels.size / targetSamples).coerceAtLeast(1)
        val sampleCount = (argbPixels.size + step - 1) / step
        val samples = IntArray(sampleCount)
        var si = 0
        var i = 0
        while (i < argbPixels.size && si < sampleCount) {
            samples[si++] = argbPixels[i]
            i += step
        }

        val boxes = mutableListOf(ColorBox(samples, 0, si))
        while (boxes.size < 256) {
            var bestIdx = -1
            var bestScore = -1
            for (bi in boxes.indices) {
                val b = boxes[bi]
                if (b.count > 1) {
                    val score = b.maxRange()
                    if (score > bestScore) {
                        bestScore = score
                        bestIdx = bi
                    }
                }
            }
            if (bestIdx < 0 || bestScore <= 0) break
            val target = boxes.removeAt(bestIdx)
            val (left, right) = target.split()
            boxes.add(left)
            boxes.add(right)
        }

        val palette = ByteArray(256 * 3)
        for (idx in boxes.indices.take(256)) {
            val (r, g, b) = boxes[idx].averageRgb()
            palette[idx * 3] = r.toByte()
            palette[idx * 3 + 1] = g.toByte()
            palette[idx * 3 + 2] = b.toByte()
        }
        return palette
    }

    internal fun mapPixelsToPalette(
        argbPixels: IntArray,
        palette: ByteArray,
        width: Int,
        height: Int,
        dither: Boolean
    ): ByteArray {
        val cache = IntArray(32768) { -1 } // 5-bit per channel lookup cache
        val out = ByteArray(argbPixels.size)
        val palR = IntArray(256) { palette[it * 3].toInt() and 0xFF }
        val palG = IntArray(256) { palette[it * 3 + 1].toInt() and 0xFF }
        val palB = IntArray(256) { palette[it * 3 + 2].toInt() and 0xFF }

        fun nearestColorIndex(r: Int, g: Int, b: Int): Int {
            val key = ((r ushr 3) shl 10) or ((g ushr 3) shl 5) or (b ushr 3)
            var idx = cache[key]
            if (idx < 0) {
                var bestDist = Int.MAX_VALUE
                var bestIdx = 0
                for (p in 0 until 256) {
                    val dr = r - palR[p]
                    val dg = g - palG[p]
                    val db = b - palB[p]
                    val dist = dr * dr + dg * dg + db * db
                    if (dist < bestDist) {
                        bestDist = dist
                        bestIdx = p
                        if (dist == 0) break
                    }
                }
                idx = bestIdx
                cache[key] = idx
            }
            return idx
        }

        if (!dither) {
            for (i in argbPixels.indices) {
                val c = argbPixels[i]
                out[i] = nearestColorIndex(
                    (c ushr 16) and 0xFF,
                    (c ushr 8) and 0xFF,
                    c and 0xFF
                ).toByte()
            }
            return out
        }

        // Lightweight Floyd-Steinberg error diffusion to eliminate banding in gradients
        val workR = IntArray(argbPixels.size) { (argbPixels[it] ushr 16) and 0xFF }
        val workG = IntArray(argbPixels.size) { (argbPixels[it] ushr 8) and 0xFF }
        val workB = IntArray(argbPixels.size) { argbPixels[it] and 0xFF }

        for (y in 0 until height) {
            val rowOff = y * width
            for (x in 0 until width) {
                val i = rowOff + x
                val r = workR[i].coerceIn(0, 255)
                val g = workG[i].coerceIn(0, 255)
                val b = workB[i].coerceIn(0, 255)
                val idx = nearestColorIndex(r, g, b)
                out[i] = idx.toByte()

                val er = r - palR[idx]
                val eg = g - palG[idx]
                val eb = b - palB[idx]
                if (x + 1 < width) {
                    val j = i + 1
                    workR[j] += (er * 7) / 16
                    workG[j] += (eg * 7) / 16
                    workB[j] += (eb * 7) / 16
                }
                if (y + 1 < height) {
                    if (x > 0) {
                        val j = i + width - 1
                        workR[j] += (er * 3) / 16
                        workG[j] += (eg * 3) / 16
                        workB[j] += (eb * 3) / 16
                    }
                    run {
                        val j = i + width
                        workR[j] += (er * 5) / 16
                        workG[j] += (eg * 5) / 16
                        workB[j] += (eb * 5) / 16
                    }
                    if (x + 1 < width) {
                        val j = i + width + 1
                        workR[j] += er / 16
                        workG[j] += eg / 16
                        workB[j] += eb / 16
                    }
                }
            }
        }
        return out
    }

    internal fun writeLzwData(output: OutputStream, pixels: ByteArray, minCodeSize: Int) {
        output.write(minCodeSize)

        val clearCode = 1 shl minCodeSize
        val eofCode = clearCode + 1
        val maxTableSize = 4096
        val hashSize = 5003
        val hashKeys = IntArray(hashSize) { -1 }
        val hashVals = IntArray(hashSize)

        var nextCode = eofCode + 1
        var codeSize = minCodeSize + 1

        val subBlock = ByteArray(255)
        var subBlockLen = 0
        var bitBuffer = 0
        var bitCount = 0

        fun emitByte(b: Int) {
            subBlock[subBlockLen++] = b.toByte()
            if (subBlockLen == 255) {
                output.write(255)
                output.write(subBlock, 0, 255)
                subBlockLen = 0
            }
        }

        fun emitCode(code: Int) {
            bitBuffer = bitBuffer or (code shl bitCount)
            bitCount += codeSize
            while (bitCount >= 8) {
                emitByte(bitBuffer and 0xFF)
                bitBuffer = bitBuffer ushr 8
                bitCount -= 8
            }
        }

        fun clearTable() {
            hashKeys.fill(-1)
            nextCode = eofCode + 1
            codeSize = minCodeSize + 1
        }

        if (pixels.isEmpty()) {
            emitCode(clearCode)
            emitCode(eofCode)
            if (bitCount > 0) emitByte(bitBuffer and 0xFF)
            if (subBlockLen > 0) {
                output.write(subBlockLen)
                output.write(subBlock, 0, subBlockLen)
            }
            output.write(0x00)
            return
        }

        emitCode(clearCode)
        var prefix = pixels[0].toInt() and 0xFF

        for (i in 1 until pixels.size) {
            val k = pixels[i].toInt() and 0xFF
            val key = (prefix shl 8) or k
            var slot = (key % hashSize)
            var found = -1
            while (true) {
                val existing = hashKeys[slot]
                if (existing == -1) break
                if (existing == key) {
                    found = hashVals[slot]
                    break
                }
                slot = (slot + 1) % hashSize
            }
            if (found >= 0) {
                prefix = found
            } else {
                emitCode(prefix)
                if (nextCode < maxTableSize) {
                    hashKeys[slot] = key
                    hashVals[slot] = nextCode
                    if (nextCode >= (1 shl codeSize) && codeSize < 12) {
                        codeSize++
                    }
                    nextCode++
                } else {
                    emitCode(clearCode)
                    clearTable()
                }
                prefix = k
            }
        }

        emitCode(prefix)
        if (nextCode >= (1 shl codeSize) && codeSize < 12) {
            codeSize++
        }
        emitCode(eofCode)

        if (bitCount > 0) {
            emitByte(bitBuffer and 0xFF)
        }
        if (subBlockLen > 0) {
            output.write(subBlockLen)
            output.write(subBlock, 0, subBlockLen)
        }
        output.write(0x00) // Block terminator
    }
}

internal object YuvToArgbConverter {

    fun yuv420PlanesToScaledArgb(
        yBytes: ByteArray,
        yRowStride: Int,
        yPixelStride: Int,
        uBytes: ByteArray,
        uRowStride: Int,
        uPixelStride: Int,
        vBytes: ByteArray,
        vRowStride: Int,
        vPixelStride: Int,
        cropLeft: Int,
        cropTop: Int,
        cropWidth: Int,
        cropHeight: Int,
        rotationDegrees: Int,
        targetWidth: Int,
        targetHeight: Int,
        outPixels: IntArray
    ) {
        if (cropWidth <= 0 || cropHeight <= 0 || targetWidth <= 0 || targetHeight <= 0) return
        if (yBytes.isEmpty() || uBytes.isEmpty() || vBytes.isEmpty()) return
        val yMax = yBytes.size - 1
        val uMax = uBytes.size - 1
        val vMax = vBytes.size - 1
        val rot = ((rotationDegrees % 360) + 360) % 360

        for (dy in 0 until targetHeight) {
            val outRow = dy * targetWidth
            for (dx in 0 until targetWidth) {
                val sx: Int
                val sy: Int
                when (rot) {
                    90 -> {
                        sx = (dy * cropWidth) / targetHeight
                        sy = (cropHeight - 1) - ((dx * cropHeight) / targetWidth)
                    }
                    180 -> {
                        sx = (cropWidth - 1) - ((dx * cropWidth) / targetWidth)
                        sy = (cropHeight - 1) - ((dy * cropHeight) / targetHeight)
                    }
                    270 -> {
                        sx = (cropWidth - 1) - ((dy * cropWidth) / targetHeight)
                        sy = (dx * cropHeight) / targetWidth
                    }
                    else -> {
                        sx = (dx * cropWidth) / targetWidth
                        sy = (dy * cropHeight) / targetHeight
                    }
                }
                val px = cropLeft + sx.coerceIn(0, cropWidth - 1)
                val py = cropTop + sy.coerceIn(0, cropHeight - 1)
                val uvX = px ushr 1
                val uvY = py ushr 1

                val yIdx = (py * yRowStride + px * yPixelStride).coerceIn(0, yMax)
                val uIdx = (uvY * uRowStride + uvX * uPixelStride).coerceIn(0, uMax)
                val vIdx = (uvY * vRowStride + uvX * vPixelStride).coerceIn(0, vMax)

                outPixels[outRow + dx] = yuvToArgb(
                    y = yBytes[yIdx].toInt() and 0xFF,
                    u = uBytes[uIdx].toInt() and 0xFF,
                    v = vBytes[vIdx].toInt() and 0xFF
                )
            }
        }
    }

    fun yuv420ByteBuffersToScaledArgb(
        yBuffer: ByteBuffer,
        yOffset: Int,
        yRowStride: Int,
        yPixelStride: Int,
        uBuffer: ByteBuffer,
        uOffset: Int,
        uRowStride: Int,
        uPixelStride: Int,
        vBuffer: ByteBuffer,
        vOffset: Int,
        vRowStride: Int,
        vPixelStride: Int,
        cropLeft: Int,
        cropTop: Int,
        cropWidth: Int,
        cropHeight: Int,
        rotationDegrees: Int,
        targetWidth: Int,
        targetHeight: Int,
        outPixels: IntArray
    ) {
        if (cropWidth <= 0 || cropHeight <= 0 || targetWidth <= 0 || targetHeight <= 0) return
        val yLimit = yBuffer.limit()
        val uLimit = uBuffer.limit()
        val vLimit = vBuffer.limit()
        if (yOffset >= yLimit || uOffset >= uLimit || vOffset >= vLimit) return
        val yMax = yLimit - 1
        val uMax = uLimit - 1
        val vMax = vLimit - 1
        val rot = ((rotationDegrees % 360) + 360) % 360

        for (dy in 0 until targetHeight) {
            val outRow = dy * targetWidth
            for (dx in 0 until targetWidth) {
                val sx: Int
                val sy: Int
                when (rot) {
                    90 -> {
                        sx = (dy * cropWidth) / targetHeight
                        sy = (cropHeight - 1) - ((dx * cropHeight) / targetWidth)
                    }
                    180 -> {
                        sx = (cropWidth - 1) - ((dx * cropWidth) / targetWidth)
                        sy = (cropHeight - 1) - ((dy * cropHeight) / targetHeight)
                    }
                    270 -> {
                        sx = (cropWidth - 1) - ((dy * cropWidth) / targetHeight)
                        sy = (dx * cropHeight) / targetWidth
                    }
                    else -> {
                        sx = (dx * cropWidth) / targetWidth
                        sy = (dy * cropHeight) / targetHeight
                    }
                }
                val px = cropLeft + sx.coerceIn(0, cropWidth - 1)
                val py = cropTop + sy.coerceIn(0, cropHeight - 1)
                val uvX = px ushr 1
                val uvY = py ushr 1

                val yIdx = (yOffset + py * yRowStride + px * yPixelStride).coerceIn(yOffset, yMax)
                val uIdx = (uOffset + uvY * uRowStride + uvX * uPixelStride).coerceIn(uOffset, uMax)
                val vIdx = (vOffset + uvY * vRowStride + uvX * vPixelStride).coerceIn(vOffset, vMax)

                outPixels[outRow + dx] = yuvToArgb(
                    y = yBuffer.get(yIdx).toInt() and 0xFF,
                    u = uBuffer.get(uIdx).toInt() and 0xFF,
                    v = vBuffer.get(vIdx).toInt() and 0xFF
                )
            }
        }
    }

    fun nv12OrI420BufferToScaledArgb(
        buffer: ByteBuffer,
        baseOffset: Int,
        colorFormat: Int,
        stride: Int,
        sliceHeight: Int,
        cropLeft: Int,
        cropTop: Int,
        cropWidth: Int,
        cropHeight: Int,
        rotationDegrees: Int,
        targetWidth: Int,
        targetHeight: Int,
        outPixels: IntArray
    ) {
        val safeStride = if (stride > 0) stride else cropWidth
        val safeSliceHeight = if (sliceHeight > 0) sliceHeight else cropHeight
        val ySize = safeStride * safeSliceHeight
        val isPlanar = colorFormat == 19 /* COLOR_FormatYUV420Planar */ ||
            colorFormat == 20 /* COLOR_FormatYUV420PackedPlanar */

        if (isPlanar) {
            val uvRowStride = (safeStride + 1) ushr 1
            val uvSliceHeight = (safeSliceHeight + 1) ushr 1
            val uOffset = baseOffset + ySize
            val vOffset = uOffset + uvRowStride * uvSliceHeight
            yuv420ByteBuffersToScaledArgb(
                yBuffer = buffer,
                yOffset = baseOffset,
                yRowStride = safeStride,
                yPixelStride = 1,
                uBuffer = buffer,
                uOffset = uOffset,
                uRowStride = uvRowStride,
                uPixelStride = 1,
                vBuffer = buffer,
                vOffset = vOffset,
                vRowStride = uvRowStride,
                vPixelStride = 1,
                cropLeft = cropLeft,
                cropTop = cropTop,
                cropWidth = cropWidth,
                cropHeight = cropHeight,
                rotationDegrees = rotationDegrees,
                targetWidth = targetWidth,
                targetHeight = targetHeight,
                outPixels = outPixels
            )
        } else {
            // NV12 / semi-planar layout (COLOR_FormatYUV420SemiPlanar=21, PackedSemiPlanar=39, QCOM, etc.)
            val uOffset = baseOffset + ySize
            val vOffset = uOffset + 1
            yuv420ByteBuffersToScaledArgb(
                yBuffer = buffer,
                yOffset = baseOffset,
                yRowStride = safeStride,
                yPixelStride = 1,
                uBuffer = buffer,
                uOffset = uOffset,
                uRowStride = safeStride,
                uPixelStride = 2,
                vBuffer = buffer,
                vOffset = vOffset,
                vRowStride = safeStride,
                vPixelStride = 2,
                cropLeft = cropLeft,
                cropTop = cropTop,
                cropWidth = cropWidth,
                cropHeight = cropHeight,
                rotationDegrees = rotationDegrees,
                targetWidth = targetWidth,
                targetHeight = targetHeight,
                outPixels = outPixels
            )
        }
    }

    private fun yuvToArgb(y: Int, u: Int, v: Int): Int {
        val c = (y - 16).coerceAtLeast(0)
        val d = u - 128
        val e = v - 128
        val r = ((298 * c + 409 * e + 128) shr 8).coerceIn(0, 255)
        val g = ((298 * c - 100 * d - 208 * e + 128) shr 8).coerceIn(0, 255)
        val b = ((298 * c + 516 * d + 128) shr 8).coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}

object VideoToGifConverter {

    private class SizeLimitExceededException : RuntimeException()

    private class SizeLimitedOutputStream(
        private val delegate: OutputStream,
        private val maxBytes: Long
    ) : OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            bytesWritten++
            if (bytesWritten > maxBytes) throw SizeLimitExceededException()
            delegate.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            bytesWritten += len
            if (bytesWritten > maxBytes) throw SizeLimitExceededException()
            delegate.write(b, off, len)
        }

        override fun flush() = delegate.flush()
    }

    private val wechatPresets = listOf(
        420 to 12,
        320 to 10,
        240 to 8,
        200 to 6
    )

    fun isGifFile(file: File): Boolean {
        if (!file.exists() || file.length() < 6L) return false
        return runCatching {
            val header = ByteArray(6)
            FileInputStream(file).use { input ->
                val read = input.read(header)
                if (read < 6) return false
            }
            val sig = String(header, Charsets.US_ASCII)
            sig == "GIF87a" || sig == "GIF89a"
        }.getOrDefault(false)
    }

    fun convertMp4ToGif(
        mp4File: File,
        outputStream: OutputStream,
        maxSidePx: Int = 420,
        fps: Int = 12,
        maxDurationMs: Long = 15_000L,
        maxFrames: Int = 140,
        maxFileSizeBytes: Long = 0L,
        dither: Boolean = true,
        onProgress: (Float) -> Unit = {}
    ) {
        if (isGifFile(mp4File)) {
            mp4File.inputStream().use { it.copyTo(outputStream) }
            outputStream.flush()
            onProgress(1f)
            return
        }

        if (maxFileSizeBytes <= 0L) {
            encodePreset(mp4File, outputStream, maxSidePx, fps, maxDurationMs, maxFrames, dither, onProgress)
            return
        }

        val presets = wechatPresets.filter { it.first <= maxSidePx }.ifEmpty { listOf(maxSidePx to fps) }
        val tempDir = mp4File.parentFile?.takeIf { it.exists() }
        var winningFile: File? = null
        try {
            presets.forEachIndexed { idx, (side, targetFps) ->
                val isLast = idx == presets.lastIndex
                val tempOut = File.createTempFile("gif_pass_", ".gif", tempDir)
                val exceeded = try {
                    FileOutputStream(tempOut).use { fos ->
                        val targetOut: OutputStream = if (isLast) {
                            fos
                        } else {
                            SizeLimitedOutputStream(fos, maxFileSizeBytes)
                        }
                        encodePreset(
                            mp4File = mp4File,
                            outputStream = targetOut,
                            maxSidePx = side,
                            fps = targetFps,
                            maxDurationMs = maxDurationMs,
                            maxFrames = maxFrames,
                            dither = dither,
                            onProgress = { pct ->
                                onProgress(((idx.toFloat() + pct) / presets.size.toFloat()).coerceIn(0f, 0.99f))
                            }
                        )
                    }
                    false
                } catch (_: SizeLimitExceededException) {
                    true
                }

                if (!exceeded && tempOut.length() > 0L && (tempOut.length() <= maxFileSizeBytes || isLast)) {
                    winningFile?.delete()
                    winningFile = tempOut
                    if (tempOut.length() <= maxFileSizeBytes) {
                        tempOut.inputStream().use { it.copyTo(outputStream) }
                        outputStream.flush()
                        onProgress(1f)
                        return
                    }
                } else {
                    if (isLast && tempOut.length() > 0L) {
                        winningFile?.delete()
                        winningFile = tempOut
                    } else {
                        tempOut.delete()
                    }
                }
            }

            val finalFile = winningFile ?: throw IllegalStateException("GIF 编码失败：未生成有效文件")
            finalFile.inputStream().use { it.copyTo(outputStream) }
            outputStream.flush()
            onProgress(1f)
        } finally {
            runCatching { winningFile?.delete() }
        }
    }

    private fun encodePreset(
        mp4File: File,
        outputStream: OutputStream,
        maxSidePx: Int,
        fps: Int,
        maxDurationMs: Long,
        maxFrames: Int,
        dither: Boolean,
        onProgress: (Float) -> Unit
    ) {
        var lastError: Throwable? = null

        // Engine 1: Linear MediaExtractor + Software MediaCodec (CDD-guaranteed across Android vendors)
        val swFrames = try {
            decodeWithMediaCodec(
                mp4File = mp4File,
                outputStream = outputStream,
                maxSidePx = maxSidePx,
                fps = fps,
                maxDurationMs = maxDurationMs,
                maxFrames = maxFrames,
                dither = dither,
                preferSoftware = true,
                onProgress = onProgress
            )
        } catch (e: SizeLimitExceededException) {
            throw e
        } catch (t: Throwable) {
            lastError = t
            0
        }
        if (swFrames > 0) return

        // Engine 2: Linear MediaExtractor + System Default (HW/SW) MediaCodec
        val hwFrames = try {
            decodeWithMediaCodec(
                mp4File = mp4File,
                outputStream = outputStream,
                maxSidePx = maxSidePx,
                fps = fps,
                maxDurationMs = maxDurationMs,
                maxFrames = maxFrames,
                dither = dither,
                preferSoftware = false,
                onProgress = onProgress
            )
        } catch (e: SizeLimitExceededException) {
            throw e
        } catch (t: Throwable) {
            lastError = t
            0
        }
        if (hwFrames > 0) return

        // Engine 3: MediaMetadataRetriever fallback (FD-first + multi-option seek + frame index)
        val mmrFrames = try {
            decodeWithMetadataRetriever(
                mp4File = mp4File,
                outputStream = outputStream,
                maxSidePx = maxSidePx,
                fps = fps,
                maxDurationMs = maxDurationMs,
                maxFrames = maxFrames,
                dither = dither,
                onProgress = onProgress
            )
        } catch (e: SizeLimitExceededException) {
            throw e
        } catch (t: Throwable) {
            lastError = t
            0
        }
        if (mmrFrames > 0) return

        val errSuffix = lastError?.let { ", cause=${it.javaClass.simpleName}: ${it.message}" }.orEmpty()
        throw IllegalStateException(
            "无法从视频中提取有效帧以生成 GIF (size=${mp4File.length()}B, head=${fileHeadHex(mp4File)}$errSuffix)"
        )
    }

    private fun computeEvenTargetSize(
        origW: Int,
        origH: Int,
        rotation: Int,
        maxSidePx: Int
    ): Pair<Int, Int> {
        val rot = ((rotation % 360) + 360) % 360
        val (dispW, dispH) = if (rot == 90 || rot == 270) origH to origW else origW to origH
        val safeW = dispW.coerceAtLeast(16)
        val safeH = dispH.coerceAtLeast(16)
        val scale = if (maxOf(safeW, safeH) > maxSidePx) {
            maxSidePx.toFloat() / maxOf(safeW, safeH).toFloat()
        } else 1f
        val targetW = ((safeW * scale).toInt() and 1.inv()).coerceAtLeast(16)
        val targetH = ((safeH * scale).toInt() and 1.inv()).coerceAtLeast(16)
        return targetW to targetH
    }

    private fun findSoftwareDecoderName(mime: String): String? {
        return runCatching {
            val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            codecList.codecInfos.firstOrNull { info ->
                if (info.isEncoder) return@firstOrNull false
                if (!info.supportedTypes.any { it.equals(mime, ignoreCase = true) }) return@firstOrNull false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    info.isSoftwareOnly
                } else {
                    val lower = info.name.lowercase()
                    lower.startsWith("omx.google.") || lower.startsWith("c2.android.") || lower.contains(".sw.")
                }
            }?.name
        }.getOrNull()
    }

    private fun decodeWithMediaCodec(
        mp4File: File,
        outputStream: OutputStream,
        maxSidePx: Int,
        fps: Int,
        maxDurationMs: Long,
        maxFrames: Int,
        dither: Boolean,
        preferSoftware: Boolean,
        onProgress: (Float) -> Unit
    ): Int {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            var opened = false
            runCatching {
                FileInputStream(mp4File).use { fis ->
                    extractor.setDataSource(fis.fd)
                }
                opened = true
            }
            if (!opened) {
                extractor.setDataSource(mp4File.absolutePath)
            }

            var videoTrackIdx = -1
            var trackFormat: MediaFormat? = null
            var mime = ""
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val m = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (m.startsWith("video/", ignoreCase = true)) {
                    videoTrackIdx = i
                    trackFormat = fmt
                    mime = m
                    break
                }
            }
            if (videoTrackIdx < 0 || trackFormat == null) return 0

            extractor.selectTrack(videoTrackIdx)
            val durationUs = if (trackFormat.containsKey(MediaFormat.KEY_DURATION)) {
                trackFormat.getLong(MediaFormat.KEY_DURATION).coerceIn(200_000L, maxDurationMs * 1000L)
            } else {
                maxDurationMs * 1000L
            }
            val rotation = if (trackFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                trackFormat.getInteger(MediaFormat.KEY_ROTATION)
            } else {
                readRotationFallback(mp4File)
            }

            val swName = if (preferSoftware) findSoftwareDecoderName(mime) else null
            if (preferSoftware && swName == null) return 0
            codec = if (swName != null) {
                MediaCodec.createByCodecName(swName)
            } else {
                MediaCodec.createDecoderByType(mime)
            }

            val configured = runCatching {
                trackFormat.setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
                )
                codec!!.configure(trackFormat, null, null, 0)
                true
            }.getOrDefault(false)
            if (!configured) {
                codec.reset()
                val retryFormat = extractor.getTrackFormat(videoTrackIdx)
                codec.configure(retryFormat, null, null, 0)
            }
            codec.start()

            val stepMs = (1000L / fps.coerceIn(4, 20)).coerceAtLeast(50L)
            val stepUs = stepMs * 1000L
            val maxPtsUs = maxDurationMs * 1000L
            val bufferInfo = MediaCodec.BufferInfo()

            var outputFormat: MediaFormat = codec.outputFormat
            var encoder: GifStreamEncoder? = null
            var pixelBuffer: IntArray? = null
            var targetW = 0
            var targetH = 0

            var inputDone = false
            var outputDone = false
            var writtenFrames = 0
            var rawDecodedCount = 0
            var consecutiveTryAgainAfterEos = 0
            var nextSampleUs = 0L
            var lastPtsUs = Long.MIN_VALUE
            var constantPtsCount = 0

            while (!outputDone && writtenFrames < maxFrames) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inIdx, 0, 0, 0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                val ptsUs = extractor.sampleTime.coerceAtLeast(0L)
                                codec.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, 0)
                                extractor.advance()
                            }
                        } else {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        outputFormat = codec.outputFormat
                    }
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (inputDone) {
                            consecutiveTryAgainAfterEos++
                            if (consecutiveTryAgainAfterEos >= 60) {
                                outputDone = true
                            }
                        }
                    }
                    outIdx >= 0 -> {
                        consecutiveTryAgainAfterEos = 0
                        val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        val hasFrame = bufferInfo.size > 0
                        var image: Image? = null
                        try {
                            if (hasFrame) {
                                val ptsUs = bufferInfo.presentationTimeUs
                                if (ptsUs > maxPtsUs && writtenFrames > 0) {
                                    outputDone = true
                                } else {
                                    rawDecodedCount++
                                    if (ptsUs == lastPtsUs) {
                                        constantPtsCount++
                                    } else {
                                        lastPtsUs = ptsUs
                                    }
                                    val brokenPts = constantPtsCount >= 3
                                    val shouldTake = when {
                                        writtenFrames == 0 -> true
                                        brokenPts -> (rawDecodedCount % 2 == 1)
                                        else -> ptsUs >= nextSampleUs
                                    }
                                    if (shouldTake) {
                                        image = runCatching { codec.getOutputImage(outIdx) }.getOrNull()
                                        if (image != null && image.format == ImageFormat.YUV_420_888 && image.planes.size >= 3) {
                                            val crop = image.cropRect
                                            val cropLeft = crop.left.coerceAtLeast(0)
                                            val cropTop = crop.top.coerceAtLeast(0)
                                            val cropW = crop.width().takeIf { it > 0 } ?: image.width
                                            val cropH = crop.height().takeIf { it > 0 } ?: image.height

                                            if (encoder == null) {
                                                val (tw, th) = computeEvenTargetSize(cropW, cropH, rotation, maxSidePx)
                                                targetW = tw
                                                targetH = th
                                                pixelBuffer = IntArray(tw * th)
                                                encoder = GifStreamEncoder(outputStream, tw, th, dither = dither)
                                                encoder.writeHeader()
                                            }
                                            val p0 = image.planes[0]
                                            val p1 = image.planes[1]
                                            val p2 = image.planes[2]
                                            YuvToArgbConverter.yuv420ByteBuffersToScaledArgb(
                                                yBuffer = p0.buffer,
                                                yOffset = 0,
                                                yRowStride = p0.rowStride,
                                                yPixelStride = p0.pixelStride,
                                                uBuffer = p1.buffer,
                                                uOffset = 0,
                                                uRowStride = p1.rowStride,
                                                uPixelStride = p1.pixelStride,
                                                vBuffer = p2.buffer,
                                                vOffset = 0,
                                                vRowStride = p2.rowStride,
                                                vPixelStride = p2.pixelStride,
                                                cropLeft = cropLeft,
                                                cropTop = cropTop,
                                                cropWidth = cropW,
                                                cropHeight = cropH,
                                                rotationDegrees = rotation,
                                                targetWidth = targetW,
                                                targetHeight = targetH,
                                                outPixels = pixelBuffer!!
                                            )
                                            encoder.addFrame(pixelBuffer, stepMs.toInt())
                                            writtenFrames++
                                            nextSampleUs = if (writtenFrames == 1) ptsUs + stepUs else nextSampleUs + stepUs
                                            onProgress((ptsUs.toFloat() / durationUs.toFloat()).coerceIn(0f, 0.99f))
                                        } else {
                                            val outBuf = runCatching { codec.getOutputBuffer(outIdx) }.getOrNull()
                                            if (outBuf != null) {
                                                val rawW = if (outputFormat.containsKey(MediaFormat.KEY_WIDTH)) outputFormat.getInteger(MediaFormat.KEY_WIDTH) else 0
                                                val rawH = if (outputFormat.containsKey(MediaFormat.KEY_HEIGHT)) outputFormat.getInteger(MediaFormat.KEY_HEIGHT) else 0
                                                val cropLeft = if (outputFormat.containsKey("crop-left")) outputFormat.getInteger("crop-left") else 0
                                                val cropTop = if (outputFormat.containsKey("crop-top")) outputFormat.getInteger("crop-top") else 0
                                                val cropRight = if (outputFormat.containsKey("crop-right")) outputFormat.getInteger("crop-right") else rawW - 1
                                                val cropBottom = if (outputFormat.containsKey("crop-bottom")) outputFormat.getInteger("crop-bottom") else rawH - 1
                                                val cropW = (cropRight - cropLeft + 1).takeIf { it > 0 } ?: rawW
                                                val cropH = (cropBottom - cropTop + 1).takeIf { it > 0 } ?: rawH
                                                if (cropW > 0 && cropH > 0) {
                                                    if (encoder == null) {
                                                        val (tw, th) = computeEvenTargetSize(cropW, cropH, rotation, maxSidePx)
                                                        targetW = tw
                                                        targetH = th
                                                        pixelBuffer = IntArray(tw * th)
                                                        encoder = GifStreamEncoder(outputStream, tw, th, dither = dither)
                                                        encoder.writeHeader()
                                                    }
                                                    val stride = if (outputFormat.containsKey(MediaFormat.KEY_STRIDE)) outputFormat.getInteger(MediaFormat.KEY_STRIDE) else rawW
                                                    val sliceH = if (outputFormat.containsKey(MediaFormat.KEY_SLICE_HEIGHT)) outputFormat.getInteger(MediaFormat.KEY_SLICE_HEIGHT) else rawH
                                                    val colorFmt = if (outputFormat.containsKey(MediaFormat.KEY_COLOR_FORMAT)) outputFormat.getInteger(MediaFormat.KEY_COLOR_FORMAT) else 21
                                                    YuvToArgbConverter.nv12OrI420BufferToScaledArgb(
                                                        buffer = outBuf,
                                                        baseOffset = bufferInfo.offset,
                                                        colorFormat = colorFmt,
                                                        stride = stride,
                                                        sliceHeight = sliceH,
                                                        cropLeft = cropLeft,
                                                        cropTop = cropTop,
                                                        cropWidth = cropW,
                                                        cropHeight = cropH,
                                                        rotationDegrees = rotation,
                                                        targetWidth = targetW,
                                                        targetHeight = targetH,
                                                        outPixels = pixelBuffer!!
                                                    )
                                                    encoder.addFrame(pixelBuffer, stepMs.toInt())
                                                    writtenFrames++
                                                    nextSampleUs = if (writtenFrames == 1) ptsUs + stepUs else nextSampleUs + stepUs
                                                    onProgress((ptsUs.toFloat() / durationUs.toFloat()).coerceIn(0f, 0.99f))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } finally {
                            runCatching { image?.close() }
                            runCatching { codec.releaseOutputBuffer(outIdx, false) }
                        }
                        if (isEos) outputDone = true
                    }
                }
            }

            if (writtenFrames > 0) {
                encoder?.finish()
                onProgress(1f)
            }
            return writtenFrames
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun readRotationFallback(mp4File: File): Int {
        val retriever = MediaMetadataRetriever()
        return try {
            FileInputStream(mp4File).use { fis -> retriever.setDataSource(fis.fd) }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
        } catch (_: Throwable) {
            0
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun decodeWithMetadataRetriever(
        mp4File: File,
        outputStream: OutputStream,
        maxSidePx: Int,
        fps: Int,
        maxDurationMs: Long,
        maxFrames: Int,
        dither: Boolean,
        onProgress: (Float) -> Unit
    ): Int {
        val retriever = MediaMetadataRetriever()
        try {
            var opened = false
            runCatching {
                FileInputStream(mp4File).use { fis ->
                    retriever.setDataSource(fis.fd)
                }
                opened = true
            }
            if (!opened) {
                retriever.setDataSource(mp4File.absolutePath)
            }

            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceIn(200L, maxDurationMs)
                ?: 3000L
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 480
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 480
            val (targetW, targetH) = computeEvenTargetSize(rawW, rawH, rotation, maxSidePx)

            val stepMs = (1000L / fps.coerceIn(4, 20)).coerceAtLeast(50L)
            val maxSeekUs = (durationMs - 15L).coerceAtLeast(0L) * 1000L
            val totalFrames = ((durationMs / stepMs).toInt() + 1).coerceIn(1, maxFrames)

            var encoder: GifStreamEncoder? = null
            val pixelBuffer = IntArray(targetW * targetH)
            var writtenFrames = 0

            for (i in 0 until totalFrames) {
                val timeUs = (i * stepMs * 1000L).coerceAtMost(maxSeekUs)
                val raw = decodeFrame(retriever, timeUs, targetW, targetH)
                if (raw != null) {
                    val readable = toReadableArgbBitmap(raw, targetW, targetH)
                    try {
                        if (encoder == null) {
                            encoder = GifStreamEncoder(outputStream, targetW, targetH, dither = dither)
                            encoder.writeHeader()
                        }
                        readable.getPixels(pixelBuffer, 0, targetW, 0, 0, targetW, targetH)
                        encoder.addFrame(pixelBuffer, stepMs.toInt())
                        writtenFrames++
                    } finally {
                        readable.recycle()
                    }
                }
                onProgress(((i + 1).toFloat() / totalFrames.toFloat()) * 0.9f)
            }

            if (writtenFrames <= 1 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val frameCount = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)
                    ?.toIntOrNull() ?: 0
                if (frameCount > 1) {
                    val targetCount = minOf(frameCount, totalFrames).coerceAtLeast(2)
                    val idxDelayMs = (durationMs / targetCount).toInt().coerceIn(20, 500)
                    for (j in 0 until targetCount) {
                        val frameIdx = ((j.toLong() * (frameCount - 1)) / (targetCount - 1)).toInt()
                        val raw = runCatching { retriever.getFrameAtIndex(frameIdx) }.getOrNull()
                        if (raw != null) {
                            val readable = toReadableArgbBitmap(raw, targetW, targetH)
                            try {
                                if (encoder == null) {
                                    encoder = GifStreamEncoder(outputStream, targetW, targetH, dither = dither)
                                    encoder.writeHeader()
                                }
                                readable.getPixels(pixelBuffer, 0, targetW, 0, 0, targetW, targetH)
                                encoder.addFrame(pixelBuffer, idxDelayMs)
                                writtenFrames++
                            } finally {
                                readable.recycle()
                            }
                        }
                        onProgress(0.9f + ((j + 1).toFloat() / targetCount.toFloat()) * 0.09f)
                    }
                }
            }

            if (writtenFrames > 0) {
                encoder?.finish()
                onProgress(1f)
            }
            return writtenFrames
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun fileHeadHex(file: File): String {
        return runCatching {
            val head = ByteArray(12)
            val read = FileInputStream(file).use { it.read(head) }
            if (read <= 0) return "empty"
            head.take(read).joinToString("") { "%02X".format(it) }
        }.getOrDefault("err")
    }

    private fun decodeFrame(
        retriever: MediaMetadataRetriever,
        timeUs: Long,
        targetW: Int,
        targetH: Int
    ): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            runCatching {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST,
                    targetW,
                    targetH
                )
            }.getOrNull()?.let { return it }
        }
        runCatching {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
        }.getOrNull()?.let { return it }
        runCatching {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }.getOrNull()?.let { return it }
        runCatching {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_PREVIOUS_SYNC)
        }.getOrNull()?.let { return it }
        return runCatching {
            retriever.getFrameAtTime()
        }.getOrNull()
    }

    private fun toReadableArgbBitmap(raw: Bitmap, targetW: Int, targetH: Int): Bitmap {
        var current = raw
        if (current.config != Bitmap.Config.ARGB_8888) {
            val copied = current.copy(Bitmap.Config.ARGB_8888, false)
            current.recycle()
            if (copied == null) {
                throw IllegalStateException("无法将视频帧转换为 ARGB_8888 位图")
            }
            current = copied
        }
        if (current.width != targetW || current.height != targetH) {
            val scaled = Bitmap.createScaledBitmap(current, targetW, targetH, true)
            if (scaled !== current) {
                current.recycle()
            }
            current = scaled
        }
        return current
    }
}
