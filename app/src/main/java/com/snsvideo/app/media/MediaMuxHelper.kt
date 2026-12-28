package com.snsvideo.app.media

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * Zero-FFmpeg Android MediaExtractor + MediaMuxer helper for:
 * 1. Lossless DASH video + audio muxing (Bilibili 1080P60 / 4K)
 * 2. Lossless audio-only extraction into `.m4a` from any MP4/MOV video
 */
object MediaMuxHelper {

    fun muxVideoAndAudio(videoFile: File, audioFile: File, outputFile: File) {
        require(videoFile.exists() && videoFile.length() > 0L) { "视频轨道文件为空" }
        require(audioFile.exists() && audioFile.length() > 0L) { "音频轨道文件为空" }

        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)

            val srcVideoTrack = findTrackIndex(videoExtractor, "video/")
            require(srcVideoTrack >= 0) { "未在视频轨中找到 video 媒体流" }
            val srcAudioTrack = findTrackIndex(audioExtractor, "audio/")

            videoExtractor.selectTrack(srcVideoTrack)
            val videoFormat = videoExtractor.getTrackFormat(srcVideoTrack)

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outVideoTrack = muxer.addTrack(videoFormat)
            val outAudioTrack = if (srcAudioTrack >= 0) {
                audioExtractor.selectTrack(srcAudioTrack)
                muxer.addTrack(audioExtractor.getTrackFormat(srcAudioTrack))
            } else {
                -1
            }

            var maxBufSize = 512 * 1024
            if (videoFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                maxBufSize = maxOf(maxBufSize, videoFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
            }
            if (srcAudioTrack >= 0) {
                val aFmt = audioExtractor.getTrackFormat(srcAudioTrack)
                if (aFmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    maxBufSize = maxOf(maxBufSize, aFmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                }
            }

            muxer.start()
            muxerStarted = true

            val buffer = ByteBuffer.allocate(maxBufSize)
            val bufferInfo = MediaCodec.BufferInfo()
            copyTrack(videoExtractor, muxer, outVideoTrack, buffer, bufferInfo)
            if (outAudioTrack >= 0) {
                copyTrack(audioExtractor, muxer, outAudioTrack, buffer, bufferInfo)
            }
        } finally {
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
        }
    }

    /**
     * Extracts the first audio track into a standard `.m4a` file.
     * Returns `false` if the input video has no audio track.
     */
    fun extractAudioToM4a(inputVideoFile: File, outputM4aFile: File): Boolean {
        if (!inputVideoFile.exists() || inputVideoFile.length() == 0L) return false
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        return try {
            extractor.setDataSource(inputVideoFile.absolutePath)
            val audioTrack = findTrackIndex(extractor, "audio/")
            if (audioTrack < 0) return false

            extractor.selectTrack(audioTrack)
            val audioFormat = extractor.getTrackFormat(audioTrack)
            val maxBufSize = if (audioFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                maxOf(256 * 1024, audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
            } else {
                256 * 1024
            }

            muxer = MediaMuxer(outputM4aFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outTrack = muxer.addTrack(audioFormat)
            muxer.start()
            muxerStarted = true

            val buffer = ByteBuffer.allocate(maxBufSize)
            val info = MediaCodec.BufferInfo()
            copyTrack(extractor, muxer, outTrack, buffer, info)
            true
        } catch (_: Exception) {
            runCatching { outputM4aFile.delete() }
            false
        } finally {
            runCatching { extractor.release() }
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
        }
    }

    private fun findTrackIndex(extractor: MediaExtractor, mimePrefix: String): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith(mimePrefix)) return i
        }
        return -1
    }

    private fun copyTrack(
        extractor: MediaExtractor,
        muxer: MediaMuxer,
        outputTrackIndex: Int,
        buffer: ByteBuffer,
        info: MediaCodec.BufferInfo
    ) {
        var lastPts = -1L
        while (true) {
            info.offset = 0
            info.size = extractor.readSampleData(buffer, 0)
            if (info.size < 0) break
            var pts = extractor.sampleTime
            if (pts < 0L) pts = (lastPts + 1L).coerceAtLeast(0L)
            if (pts < lastPts) pts = lastPts
            lastPts = pts
            info.presentationTimeUs = pts
            info.flags = extractor.sampleFlags
            muxer.writeSampleData(outputTrackIndex, buffer, info)
            extractor.advance()
        }
    }
}
