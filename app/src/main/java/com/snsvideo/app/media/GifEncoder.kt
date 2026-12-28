package com.snsvideo.app.media

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream

data class GifFrame(
    val width: Int,
    val height: Int,
    val argbPixels: IntArray,
    val delayMs: Int
)

/**
 * Pure-Kotlin GIF89a animated image encoder with median-cut 256-color quantization and LZW compression.
 * Zero external dependencies — converts X / Twitter animated MP4 loops into real shareable `.gif` files.
 */
object GifEncoder {

    fun encode(frames: List<GifFrame>, output: OutputStream, dither: Boolean = false) {
        require(frames.isNotEmpty()) { "At least one frame is required to encode GIF" }
        val width = frames.first().width
        val height = frames.first().height

        // 1. Header: GIF89a
        output.write("GIF89a".toByteArray(Charsets.US_ASCII))

        // 2. Logical Screen Descriptor (no global color table; each frame uses its own optimal 256-color LCT)
        writeShortLE(output, width)
        writeShortLE(output, height)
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

        // 4. Write each frame
        for (frame in frames) {
            val palette = buildMedianCutPalette(frame.argbPixels)
            val indexed = mapPixelsToPalette(frame.argbPixels, palette, frame.width, frame.height, dither)
            val delayCs = (frame.delayMs / 10).coerceIn(2, 65535)

            // Graphic Control Extension
            output.write(0x21)
            output.write(0xF9)
            output.write(0x04)
            output.write(0x04) // Disposal method = do not dispose
            writeShortLE(output, delayCs)
            output.write(0x00) // No transparent index
            output.write(0x00) // Block terminator

            // Image Descriptor
            output.write(0x2C)
            writeShortLE(output, 0)
            writeShortLE(output, 0)
            writeShortLE(output, frame.width)
            writeShortLE(output, frame.height)
            output.write(0x87) // Local color table flag=1, size=2^(7+1)=256

            // Local Color Table (256 * 3 bytes)
            output.write(palette)

            // LZW-compressed pixel indices (minCodeSize = 8)
            writeLzwData(output, indexed, minCodeSize = 8)
        }

        // 5. GIF Trailer
        output.write(0x3B)
        output.flush()
    }

    private fun writeShortLE(output: OutputStream, value: Int) {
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

    private fun buildMedianCutPalette(argbPixels: IntArray): ByteArray {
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

    private fun mapPixelsToPalette(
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

    private fun writeLzwData(output: OutputStream, pixels: ByteArray, minCodeSize: Int) {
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

object VideoToGifConverter {

    private val wechatPresets = listOf(
        420 to 12,
        320 to 10,
        240 to 8,
        200 to 6
    )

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
        if (maxFileSizeBytes <= 0L) {
            encodePreset(mp4File, outputStream, maxSidePx, fps, maxDurationMs, maxFrames, dither, onProgress)
            return
        }

        val presets = wechatPresets.filter { it.first <= maxSidePx }.ifEmpty { listOf(maxSidePx to fps) }
        var lastBytes = ByteArray(0)
        presets.forEachIndexed { idx, (side, targetFps) ->
            val buf = ByteArrayOutputStream()
            encodePreset(
                mp4File = mp4File,
                outputStream = buf,
                maxSidePx = side,
                fps = targetFps,
                maxDurationMs = maxDurationMs,
                maxFrames = maxFrames,
                dither = dither,
                onProgress = { pct ->
                    onProgress(((idx.toFloat() + pct) / presets.size.toFloat()).coerceIn(0f, 0.99f))
                }
            )
            lastBytes = buf.toByteArray()
            if (lastBytes.size.toLong() <= maxFileSizeBytes) {
                outputStream.write(lastBytes)
                outputStream.flush()
                onProgress(1f)
                return
            }
        }
        outputStream.write(lastBytes)
        outputStream.flush()
        onProgress(1f)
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
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(mp4File.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceIn(200L, maxDurationMs)
                ?: 3000L
            val origW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull()
                ?: 480
            val origH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull()
                ?: 480

            val scale = if (maxOf(origW, origH) > maxSidePx) {
                maxSidePx.toFloat() / maxOf(origW, origH).toFloat()
            } else 1f
            val targetW = (origW * scale).toInt().coerceAtLeast(16)
            val targetH = (origH * scale).toInt().coerceAtLeast(16)

            val stepMs = (1000L / fps.coerceIn(4, 20)).coerceAtLeast(50L)
            val totalFrames = ((durationMs / stepMs).toInt() + 1).coerceIn(1, maxFrames)
            val frames = ArrayList<GifFrame>(totalFrames)

            for (i in 0 until totalFrames) {
                val timeUs = (i * stepMs * 1000L).coerceAtMost(durationMs * 1000L)
                val bmp: Bitmap? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(
                        timeUs,
                        MediaMetadataRetriever.OPTION_CLOSEST,
                        targetW,
                        targetH
                    )
                } else {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)?.let { raw ->
                        if (raw.width != targetW || raw.height != targetH) {
                            val scaled = Bitmap.createScaledBitmap(raw, targetW, targetH, true)
                            if (scaled !== raw) raw.recycle()
                            scaled
                        } else raw
                    }
                }
                if (bmp != null) {
                    val pixels = IntArray(bmp.width * bmp.height)
                    bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                    frames.add(GifFrame(bmp.width, bmp.height, pixels, stepMs.toInt()))
                    bmp.recycle()
                }
                onProgress(((i + 1).toFloat() / totalFrames.toFloat()) * 0.65f)
            }

            if (frames.isEmpty()) {
                throw IllegalStateException("无法从视频中提取有效帧以生成 GIF")
            }
            GifEncoder.encode(frames, outputStream, dither = dither)
            onProgress(1f)
        } finally {
            runCatching { retriever.release() }
        }
    }
}
