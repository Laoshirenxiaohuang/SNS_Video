package com.snsvideo.app.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.snsvideo.app.media.MediaMuxHelper
import com.snsvideo.app.media.MotionPhotoMuxer
import com.snsvideo.app.media.VideoToGifConverter
import com.snsvideo.app.model.AppSettings
import com.snsvideo.app.model.AssetKind
import com.snsvideo.app.model.DownloadStatus
import com.snsvideo.app.model.DownloadTask
import com.snsvideo.app.model.HistoryItem
import com.snsvideo.app.model.ImageItem
import com.snsvideo.app.model.LivePhotoBrandProfile
import com.snsvideo.app.model.MediaAsset
import com.snsvideo.app.model.MediaType
import com.snsvideo.app.model.ParsedMedia
import com.snsvideo.app.model.Platform
import com.snsvideo.app.model.VideoStream
import com.snsvideo.app.model.formatDownloadFilename
import com.snsvideo.app.model.formatFileSize
import com.snsvideo.app.model.sanitizeFileName
import com.snsvideo.app.network.NetworkClientProvider
import com.snsvideo.app.parser.WatermarkSanitizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class VideoDownloader(
    private val context: Context,
    private val network: NetworkClientProvider,
    private val historyRepository: HistoryRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()

    @Volatile
    private var currentMaxConcurrent = 2
    @Volatile
    private var semaphore = Semaphore(2)

    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    fun updateMaxConcurrent(limit: Int) {
        val clamped = limit.coerceIn(1, 3)
        if (clamped != currentMaxConcurrent) {
            currentMaxConcurrent = clamped
            semaphore = Semaphore(clamped)
        }
    }

    fun enqueueStream(
        media: ParsedMedia,
        stream: VideoStream,
        customTitle: String,
        settings: AppSettings
    ): DownloadTask {
        updateMaxConcurrent(settings.maxConcurrentDownloads)
        val taskId = UUID.randomUUID().toString()
        val formattedTitle = formatDownloadFilename(
            template = settings.filenameTemplate,
            title = customTitle.ifBlank { media.title },
            author = media.author,
            platform = media.platform,
            id = media.id
        )
        val task = DownloadTask(
            id = taskId,
            mediaId = media.id,
            platform = media.platform,
            title = formattedTitle,
            qualityLabel = stream.quality,
            coverUrl = media.coverUrl,
            coverHeaders = media.coverHeaders,
            sourceUrl = media.sourceUrl,
            targetUrl = stream.url,
            audioTargetUrl = stream.audioUrl,
            headers = stream.headers,
            mimeType = stream.mimeType,
            status = DownloadStatus.QUEUED
        )
        _tasks.update { listOf(task) + it }
        launchTask(task, settings, media.author, if (stream.isAudioOnly) MediaType.AUDIO else media.mediaType)
        return task
    }

    fun enqueueAudioExtract(
        media: ParsedMedia,
        stream: VideoStream,
        customTitle: String,
        settings: AppSettings
    ): DownloadTask {
        updateMaxConcurrent(settings.maxConcurrentDownloads)
        val taskId = UUID.randomUUID().toString()
        val formattedTitle = formatDownloadFilename(
            template = settings.filenameTemplate,
            title = customTitle.ifBlank { media.title },
            author = media.author,
            platform = media.platform,
            id = media.id
        )
        val task = DownloadTask(
            id = taskId,
            mediaId = "${media.id}_audio_ext",
            platform = media.platform,
            title = formattedTitle,
            qualityLabel = "提取纯音频 (M4A)",
            coverUrl = media.coverUrl,
            coverHeaders = media.coverHeaders,
            sourceUrl = media.sourceUrl,
            targetUrl = stream.audioUrl ?: stream.url,
            extractAudioOnly = stream.audioUrl.isNullOrBlank(),
            headers = stream.headers,
            mimeType = "audio/mp4",
            status = DownloadStatus.QUEUED
        )
        _tasks.update { listOf(task) + it }
        launchTask(task, settings, media.author, MediaType.AUDIO)
        return task
    }

    fun enqueueGifStream(
        media: ParsedMedia,
        stream: VideoStream,
        customTitle: String,
        saveAsTrueGif: Boolean,
        settings: AppSettings
    ): DownloadTask {
        if (!saveAsTrueGif) {
            return enqueueStream(media, stream.copy(mimeType = "video/mp4", quality = "GIF MP4"), customTitle, settings)
        }
        updateMaxConcurrent(settings.maxConcurrentDownloads)
        val taskId = UUID.randomUUID().toString()
        val formattedTitle = formatDownloadFilename(
            template = settings.filenameTemplate,
            title = customTitle.ifBlank { media.title },
            author = media.author,
            platform = media.platform,
            id = media.id
        )
        val task = DownloadTask(
            id = taskId,
            mediaId = "${media.id}_gif",
            platform = media.platform,
            title = formattedTitle,
            qualityLabel = "真 GIF 动图",
            coverUrl = media.coverUrl,
            coverHeaders = media.coverHeaders,
            sourceUrl = media.sourceUrl,
            targetUrl = stream.url,
            headers = stream.headers,
            mimeType = "image/gif",
            status = DownloadStatus.QUEUED
        )
        _tasks.update { listOf(task) + it }
        launchTask(task, settings, media.author, MediaType.GIF)
        return task
    }

    fun enqueueCover(
        media: ParsedMedia,
        customTitle: String,
        settings: AppSettings
    ): DownloadTask? {
        val cover = media.coverUrl?.takeIf { it.isNotBlank() } ?: return null
        updateMaxConcurrent(settings.maxConcurrentDownloads)
        val taskId = UUID.randomUUID().toString()
        val task = DownloadTask(
            id = taskId,
            mediaId = "${media.id}_cover",
            platform = media.platform,
            title = "${customTitle.ifBlank { media.title }}_封面",
            qualityLabel = "封面图",
            coverUrl = cover,
            coverHeaders = media.coverHeaders,
            sourceUrl = media.sourceUrl,
            targetUrl = cover,
            headers = media.coverHeaders,
            mimeType = "image/jpeg",
            status = DownloadStatus.QUEUED
        )
        _tasks.update { listOf(task) + it }
        launchTask(task, settings, media.author, MediaType.IMAGE_GALLERY)
        return task
    }

    fun enqueueGallery(
        media: ParsedMedia,
        images: List<ImageItem>,
        customTitle: String,
        settings: AppSettings
    ): DownloadTask? {
        if (images.isEmpty()) return null
        val assets = images.mapIndexed { idx, img ->
            val isLive = !img.liveVideoUrl.isNullOrBlank()
            MediaAsset(
                id = if (isLive) "live_$idx" else "img_$idx",
                kind = if (isLive) AssetKind.LIVE_PHOTO else AssetKind.IMAGE,
                label = if (isLive) "实况 ${idx + 1}" else "图片 ${idx + 1}",
                thumbnailUrl = img.url,
                thumbnailHeaders = img.headers,
                imageItem = img
            )
        }
        return enqueueBatchAssets(media, assets, customTitle, settings)
    }

    fun enqueueBatchAssets(
        media: ParsedMedia,
        assets: List<MediaAsset>,
        customTitle: String,
        settings: AppSettings
    ): DownloadTask? {
        if (assets.isEmpty()) return null
        updateMaxConcurrent(settings.maxConcurrentDownloads)
        val taskId = UUID.randomUUID().toString()
        val liveCount = assets.count { it.kind == AssetKind.LIVE_PHOTO }
        val label = when {
            assets.size == 1 && liveCount == 1 -> "实况照片"
            liveCount > 0 -> "批量 (${assets.size}项，含${liveCount}实况)"
            else -> "批量 (${assets.size}项)"
        }
        val task = DownloadTask(
            id = taskId,
            mediaId = "${media.id}_batch_${assets.size}",
            platform = media.platform,
            title = customTitle.ifBlank { media.title },
            qualityLabel = label,
            coverUrl = assets.firstOrNull()?.thumbnailUrl ?: media.coverUrl,
            coverHeaders = assets.firstOrNull()?.thumbnailHeaders ?: media.coverHeaders,
            sourceUrl = media.sourceUrl,
            targetUrl = assets.first().imageItem?.url ?: assets.first().stream?.url.orEmpty(),
            headers = assets.first().imageItem?.headers ?: assets.first().stream?.headers.orEmpty(),
            mimeType = if (assets.first().kind == AssetKind.VIDEO) "video/mp4" else "image/jpeg",
            isBatch = true,
            batchAssets = assets,
            status = DownloadStatus.QUEUED
        )
        _tasks.update { listOf(task) + it }
        launchTask(task, settings, media.author, media.mediaType)
        return task
    }

    fun cancel(taskId: String) {
        activeJobs.remove(taskId)?.cancel()
        updateTask(taskId) {
            if (it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING) {
                it.copy(status = DownloadStatus.CANCELLED, speedBytesPerSec = 0L, currentItemStatus = null)
            } else it
        }
    }

    fun retry(taskId: String, settings: AppSettings) {
        val existing = _tasks.value.firstOrNull { it.id == taskId } ?: return
        val reset = existing.copy(
            status = DownloadStatus.QUEUED,
            downloadedBytes = 0L,
            totalBytes = -1L,
            galleryCompletedCount = 0,
            batchCompletedCount = 0,
            currentItemStatus = null,
            speedBytesPerSec = 0L,
            errorMessage = null
        )
        updateTask(taskId) { reset }
        val mt = when {
            existing.mimeType == "image/gif" -> MediaType.GIF
            existing.isBatch || existing.isGallery -> MediaType.IMAGE_GALLERY
            existing.mimeType.startsWith("audio/") -> MediaType.AUDIO
            else -> MediaType.VIDEO
        }
        launchTask(reset, settings, existing.platform.displayName, mt)
    }

    fun removeTask(taskId: String) {
        activeJobs.remove(taskId)?.cancel()
        _tasks.update { list -> list.filterNot { it.id == taskId } }
    }

    fun clearFinished() {
        _tasks.update { list ->
            list.filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING }
        }
    }

    private fun launchTask(
        task: DownloadTask,
        settings: AppSettings,
        author: String,
        mediaType: MediaType
    ) {
        DownloadForegroundService.start(context)
        val job = scope.launch {
            semaphore.withPermit {
                try {
                    updateTask(task.id) { it.copy(status = DownloadStatus.DOWNLOADING, errorMessage = null) }
                    when {
                        task.isBatch -> executeBatchDownload(task, settings, author)
                        task.isGallery -> executeGalleryDownload(task, settings, author)
                        task.extractAudioOnly -> executeAudioExtractDownload(task, settings, author)
                        task.mimeType == "image/gif" -> executeGifConversionDownload(task, settings, author)
                        !task.audioTargetUrl.isNullOrBlank() -> executeDashMuxDownload(task, settings, author)
                        else -> executeSingleDownload(task, settings, author, mediaType)
                    }
                } catch (_: CancellationException) {
                    updateTask(task.id) {
                        it.copy(
                            status = DownloadStatus.CANCELLED,
                            speedBytesPerSec = 0L,
                            currentItemStatus = null
                        )
                    }
                } catch (t: Throwable) {
                    updateTask(task.id) {
                        it.copy(
                            status = DownloadStatus.FAILED,
                            speedBytesPerSec = 0L,
                            currentItemStatus = null,
                            errorMessage = t.message ?: t.javaClass.simpleName
                        )
                    }
                } finally {
                    activeJobs.remove(task.id)
                }
            }
        }
        activeJobs[task.id] = job
    }

    private suspend fun executeGifConversionDownload(
        task: DownloadTask,
        settings: AppSettings,
        author: String
    ) {
        val tempMp4 = File(context.cacheDir, "gif_${task.id}.mp4")
        val tempGif = File(context.cacheDir, "gif_out_${task.id}_${System.nanoTime()}.gif")
        val safeBase = sanitizeFileName(task.title, maxLength = 60)
        val fileName = "${safeBase}_${System.currentTimeMillis() % 100000}.gif"
        try {
            updateTask(task.id) { it.copy(currentItemStatus = "正在下载 GIF 视频源…") }
            downloadUrlToFile(task.targetUrl, task.headers, settings, tempMp4) { dl, total ->
                updateTask(task.id) {
                    it.copy(downloadedBytes = dl, totalBytes = total)
                }
            }

            if (VideoToGifConverter.isGifFile(tempMp4)) {
                tempMp4.inputStream().use { input ->
                    FileOutputStream(tempGif).use { out -> input.copyTo(out) }
                }
            } else {
                updateTask(task.id) { it.copy(currentItemStatus = "正在编码为真 GIF 动图…") }
                val maxGifBytes = if (settings.gifWechatOptimize) 4_800_000L else 0L
                FileOutputStream(tempGif).use { out ->
                    VideoToGifConverter.convertMp4ToGif(
                        mp4File = tempMp4,
                        outputStream = out,
                        maxFileSizeBytes = maxGifBytes,
                        onProgress = { pct ->
                            updateTask(task.id) {
                                it.copy(currentItemStatus = "正在编码真 GIF 动图 ${(pct * 100).toInt()}%")
                            }
                        }
                    )
                }
            }

            if (!tempGif.exists() || tempGif.length() <= 0L) {
                throw IllegalStateException("GIF 编码结果为空")
            }

            val saved = writeToMediaStore(fileName, "image/gif", platformSubfolder(task.platform, settings)) { out ->
                tempGif.inputStream().use { it.copyTo(out) }
            }

            updateTask(task.id) {
                it.copy(
                    status = DownloadStatus.COMPLETED,
                    downloadedBytes = saved.bytesWritten,
                    totalBytes = saved.bytesWritten,
                    speedBytesPerSec = 0L,
                    currentItemStatus = null,
                    savedUri = saved.uri.toString(),
                    savedDisplayPath = saved.displayPath,
                    mimeType = "image/gif"
                )
            }

            historyRepository.upsert(
                HistoryItem(
                    id = "${task.mediaId}_gif",
                    platform = task.platform,
                    sourceUrl = task.sourceUrl,
                    title = task.title,
                    author = author,
                    coverUrl = task.coverUrl,
                    coverHeaders = task.coverHeaders,
                    mediaType = MediaType.GIF,
                    qualityLabel = "真 GIF 动图",
                    sizeBytes = saved.bytesWritten,
                    savedUri = saved.uri.toString(),
                    savedDisplayPath = saved.displayPath,
                    mimeType = "image/gif",
                    downloaded = true
                )
            )
        } finally {
            runCatching { tempMp4.delete() }
            runCatching { tempGif.delete() }
        }
    }

    private suspend fun executeBatchDownload(
        task: DownloadTask,
        settings: AppSettings,
        author: String
    ) {
        val safeBase = sanitizeFileName(task.title, maxLength = 55)
        var totalWritten = 0L
        var lastUri: Uri? = null
        var lastDisplayPath: String? = null
        var lastMime = "image/jpeg"

        task.batchAssets.forEachIndexed { idx, asset ->
            if (!scope.isActive) throw CancellationException()
            val seq = idx + 1
            val totalCount = task.batchAssets.size

            when (asset.kind) {
                AssetKind.LIVE_PHOTO -> {
                    val img = asset.imageItem ?: return@forEachIndexed
                    val liveUrl = img.liveVideoUrl ?: return@forEachIndexed
                    updateTask(task.id) {
                        it.copy(currentItemStatus = "[$seq/$totalCount] 正在下载实况照片资源…")
                    }
                    val tempVideo = File(context.cacheDir, "live_${task.id}_$seq.tmp")
                    val tempMp4 = File(context.cacheDir, "live_${task.id}_$seq.mp4")
                    try {
                        val imgBytes = downloadUrlToBytes(img.url, img.headers, settings)
                        downloadUrlToFile(liveUrl, img.liveVideoHeaders.ifEmpty { img.headers }, settings, tempVideo)

                        if (settings.saveLivePhotoAsMotionPhoto) {
                            val effectiveProfile = MotionPhotoMuxer.resolveEffectiveProfile(settings.livePhotoBrandProfile)
                            val ts = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
                            val liveBaseName = when (effectiveProfile) {
                                LivePhotoBrandProfile.XIAOMI, LivePhotoBrandProfile.GOOGLE -> "MVIMG_${ts}_${safeBase}_${seq}"
                                else -> "IMG_${ts}_${safeBase}_${seq}"
                            }
                            val useCameraDir = settings.livePhotoSaveToCameraDir
                            updateTask(task.id) {
                                it.copy(currentItemStatus = "[$seq/$totalCount] 正在合成 ${effectiveProfile.label} 实况照片…")
                            }
                            val motionBytes = MotionPhotoMuxer.buildMotionPhoto(imgBytes, tempVideo, tempMp4, effectiveProfile)
                            val saved = writeToMediaStore(
                                fileName = "$liveBaseName.jpg",
                                mimeType = "image/jpeg",
                                subfolder = if (useCameraDir) null else platformSubfolder(task.platform, settings),
                                saveToCameraDir = useCameraDir
                            ) { out ->
                                out.write(motionBytes)
                                motionBytes.size.toLong()
                            }
                            totalWritten += saved.bytesWritten
                            lastUri = saved.uri
                            lastDisplayPath = saved.displayPath
                            lastMime = "image/jpeg"

                            val savePairedMp4 = (effectiveProfile == LivePhotoBrandProfile.VIVO && settings.vivoLegacyDualFileMode) ||
                                settings.alsoSaveLivePhotoVideo
                            if (savePairedMp4) {
                                val readyMp4 = MotionPhotoMuxer.remuxToMp4IfNeeded(tempVideo, tempMp4)
                                val vidSaved = writeToMediaStore(
                                    fileName = "$liveBaseName.mp4",
                                    mimeType = "video/mp4",
                                    subfolder = if (useCameraDir) null else platformSubfolder(task.platform, settings),
                                    saveToCameraDir = useCameraDir
                                ) { out ->
                                    readyMp4.inputStream().use { input -> input.copyTo(out) }
                                }
                                totalWritten += vidSaved.bytesWritten
                            }
                        } else {
                            val ext = guessExtension(img.url, "image/jpeg")
                            val imgSaved = writeToMediaStore("${safeBase}_${seq}.$ext", "image/jpeg", platformSubfolder(task.platform, settings)) { out ->
                                out.write(imgBytes)
                                imgBytes.size.toLong()
                            }
                            totalWritten += imgSaved.bytesWritten
                            lastUri = imgSaved.uri
                            lastDisplayPath = imgSaved.displayPath
                            lastMime = "image/jpeg"

                            val readyMp4 = MotionPhotoMuxer.remuxToMp4IfNeeded(tempVideo, tempMp4)
                            val vidSaved = writeToMediaStore("${safeBase}_live_${seq}.mp4", "video/mp4", platformSubfolder(task.platform, settings)) { out ->
                                readyMp4.inputStream().use { input -> input.copyTo(out) }
                            }
                            totalWritten += vidSaved.bytesWritten
                            lastUri = vidSaved.uri
                            lastDisplayPath = vidSaved.displayPath
                            lastMime = "video/mp4"
                        }
                    } finally {
                        runCatching { tempVideo.delete() }
                        runCatching { tempMp4.delete() }
                    }
                }

                AssetKind.GIF -> {
                    val stream = asset.stream ?: return@forEachIndexed
                    val tempMp4 = File(context.cacheDir, "batch_gif_${task.id}_$seq.mp4")
                    val tempGif = File(context.cacheDir, "batch_gif_out_${task.id}_${seq}_${System.nanoTime()}.gif")
                    try {
                        updateTask(task.id) {
                            it.copy(currentItemStatus = "[$seq/$totalCount] 正在下载 GIF…")
                        }
                        downloadUrlToFile(stream.url, stream.headers, settings, tempMp4)
                        val isAlreadyGif = VideoToGifConverter.isGifFile(tempMp4)
                        if (settings.saveXAnimatedGifAsGif || isAlreadyGif) {
                            if (isAlreadyGif) {
                                tempMp4.inputStream().use { input ->
                                    FileOutputStream(tempGif).use { out -> input.copyTo(out) }
                                }
                            } else {
                                updateTask(task.id) {
                                    it.copy(currentItemStatus = "[$seq/$totalCount] 正在编码真 GIF 动图…")
                                }
                                val maxGifBytes = if (settings.gifWechatOptimize) 4_800_000L else 0L
                                FileOutputStream(tempGif).use { out ->
                                    VideoToGifConverter.convertMp4ToGif(tempMp4, out, maxFileSizeBytes = maxGifBytes)
                                }
                            }
                            if (!tempGif.exists() || tempGif.length() <= 0L) {
                                throw IllegalStateException("GIF 编码结果为空")
                            }
                            val saved = writeToMediaStore("${safeBase}_${seq}.gif", "image/gif", platformSubfolder(task.platform, settings)) { out ->
                                tempGif.inputStream().use { it.copyTo(out) }
                            }
                            totalWritten += saved.bytesWritten
                            lastUri = saved.uri
                            lastDisplayPath = saved.displayPath
                            lastMime = "image/gif"
                        } else {
                            val saved = writeToMediaStore("${safeBase}_${seq}.mp4", "video/mp4", platformSubfolder(task.platform, settings)) { out ->
                                tempMp4.inputStream().use { it.copyTo(out) }
                            }
                            totalWritten += saved.bytesWritten
                            lastUri = saved.uri
                            lastDisplayPath = saved.displayPath
                            lastMime = "video/mp4"
                        }
                    } finally {
                        runCatching { tempMp4.delete() }
                        runCatching { tempGif.delete() }
                    }
                }

                AssetKind.IMAGE -> {
                    val img = asset.imageItem ?: return@forEachIndexed
                    updateTask(task.id) {
                        it.copy(currentItemStatus = "[$seq/$totalCount] 正在保存图片…")
                    }
                    val saved = saveUrlDirectly(img.url, img.headers, settings, "${safeBase}_${seq}", "image/jpeg", platformSubfolder(task.platform, settings))
                    totalWritten += saved.bytesWritten
                    lastUri = saved.uri
                    lastDisplayPath = saved.displayPath
                    lastMime = saved.mimeType
                }

                AssetKind.VIDEO, AssetKind.AUDIO -> {
                    val stream = asset.stream ?: return@forEachIndexed
                    updateTask(task.id) {
                        it.copy(currentItemStatus = "[$seq/$totalCount] 正在下载${asset.kind.label}…")
                    }
                    val saved = saveUrlDirectly(stream.url, stream.headers, settings, "${safeBase}_${seq}", stream.mimeType, platformSubfolder(task.platform, settings))
                    totalWritten += saved.bytesWritten
                    lastUri = saved.uri
                    lastDisplayPath = saved.displayPath
                    lastMime = saved.mimeType
                }
            }

            updateTask(task.id) {
                it.copy(
                    batchCompletedCount = seq,
                    downloadedBytes = totalWritten
                )
            }
        }

        val summaryPath = if (task.batchAssets.size == 1 && lastDisplayPath != null) {
            lastDisplayPath!!
        } else {
            "已保存 ${task.batchAssets.size} 项至相册 SNS_Video"
        }

        updateTask(task.id) {
            it.copy(
                status = DownloadStatus.COMPLETED,
                speedBytesPerSec = 0L,
                currentItemStatus = null,
                savedUri = lastUri?.toString(),
                savedDisplayPath = summaryPath,
                mimeType = lastMime
            )
        }

        historyRepository.upsert(
            HistoryItem(
                id = "${task.mediaId}_batch",
                platform = task.platform,
                sourceUrl = task.sourceUrl,
                title = task.title,
                author = author,
                coverUrl = task.coverUrl,
                coverHeaders = task.coverHeaders,
                mediaType = if (task.batchAssets.any { it.kind == AssetKind.VIDEO }) MediaType.VIDEO else MediaType.IMAGE_GALLERY,
                qualityLabel = task.qualityLabel,
                sizeBytes = totalWritten,
                savedUri = lastUri?.toString(),
                savedDisplayPath = summaryPath,
                mimeType = lastMime,
                downloaded = true
            )
        )
    }

    private suspend fun executeAudioExtractDownload(
        task: DownloadTask,
        settings: AppSettings,
        author: String
    ) {
        val tempVideo = File(context.cacheDir, "aext_src_${task.id}.mp4")
        val tempM4a = File(context.cacheDir, "aext_out_${task.id}.m4a")
        val fileName = "${sanitizeFileName(task.title)}_${System.currentTimeMillis() % 100000}.m4a"
        try {
            updateTask(task.id) { it.copy(currentItemStatus = "正在下载视频以提取音轨…") }
            downloadUrlToFile(task.targetUrl, task.headers, settings, tempVideo) { dl, total ->
                updateTask(task.id) { it.copy(downloadedBytes = dl, totalBytes = total) }
            }
            updateTask(task.id) { it.copy(currentItemStatus = "正在无损提取纯音频…") }
            val ok = MediaMuxHelper.extractAudioToM4a(tempVideo, tempM4a)
            if (!ok) {
                throw IllegalStateException("该视频不包含可提取的音轨")
            }
            val saved = writeToMediaStore(fileName, "audio/mp4", platformSubfolder(task.platform, settings)) { out ->
                tempM4a.inputStream().use { it.copyTo(out) }
            }
            updateTask(task.id) {
                it.copy(
                    status = DownloadStatus.COMPLETED,
                    downloadedBytes = saved.bytesWritten,
                    totalBytes = saved.bytesWritten,
                    speedBytesPerSec = 0L,
                    currentItemStatus = null,
                    savedUri = saved.uri.toString(),
                    savedDisplayPath = saved.displayPath,
                    mimeType = "audio/mp4"
                )
            }
            historyRepository.upsert(
                HistoryItem(
                    id = "${task.mediaId}_m4a",
                    platform = task.platform,
                    sourceUrl = task.sourceUrl,
                    title = task.title,
                    author = author,
                    coverUrl = task.coverUrl,
                    coverHeaders = task.coverHeaders,
                    mediaType = MediaType.AUDIO,
                    qualityLabel = "提取纯音频 (M4A)",
                    sizeBytes = saved.bytesWritten,
                    savedUri = saved.uri.toString(),
                    savedDisplayPath = saved.displayPath,
                    mimeType = "audio/mp4",
                    downloaded = true
                )
            )
        } finally {
            runCatching { tempVideo.delete() }
            runCatching { tempM4a.delete() }
        }
    }

    private suspend fun executeDashMuxDownload(
        task: DownloadTask,
        settings: AppSettings,
        author: String
    ) {
        val audioUrl = task.audioTargetUrl ?: return executeSingleDownload(task, settings, author, MediaType.VIDEO)
        val tempVideo = File(context.cacheDir, "dash_v_${task.id}.m4s")
        val tempAudio = File(context.cacheDir, "dash_a_${task.id}.m4s")
        val tempOut = File(context.cacheDir, "dash_out_${task.id}.mp4")
        val fileName = "${sanitizeFileName(task.title)}_${System.currentTimeMillis() % 100000}.mp4"
        try {
            updateTask(task.id) { it.copy(currentItemStatus = "正在下载 DASH 视频轨…") }
            var videoDownloaded = 0L
            var videoTotal = -1L
            downloadUrlToFile(task.targetUrl, task.headers, settings, tempVideo) { dl, total ->
                videoDownloaded = dl
                videoTotal = total
                updateTask(task.id) { it.copy(downloadedBytes = dl, totalBytes = total) }
            }
            updateTask(task.id) { it.copy(currentItemStatus = "正在下载 DASH 音频轨…") }
            downloadUrlToFile(audioUrl, task.headers, settings, tempAudio) { dl, total ->
                updateTask(task.id) {
                    it.copy(
                        downloadedBytes = videoDownloaded + dl,
                        totalBytes = if (videoTotal > 0 && total > 0) videoTotal + total else -1L
                    )
                }
            }
            updateTask(task.id) { it.copy(currentItemStatus = "正在无损混流音视频…") }
            MediaMuxHelper.muxVideoAndAudio(tempVideo, tempAudio, tempOut)
            val saved = writeToMediaStore(fileName, "video/mp4", platformSubfolder(task.platform, settings)) { out ->
                tempOut.inputStream().use { it.copyTo(out) }
            }
            updateTask(task.id) {
                it.copy(
                    status = DownloadStatus.COMPLETED,
                    downloadedBytes = saved.bytesWritten,
                    totalBytes = saved.bytesWritten,
                    speedBytesPerSec = 0L,
                    currentItemStatus = null,
                    savedUri = saved.uri.toString(),
                    savedDisplayPath = saved.displayPath,
                    mimeType = "video/mp4"
                )
            }
            historyRepository.upsert(
                HistoryItem(
                    id = "${task.mediaId}_${task.qualityLabel}",
                    platform = task.platform,
                    sourceUrl = task.sourceUrl,
                    title = task.title,
                    author = author,
                    coverUrl = task.coverUrl,
                    coverHeaders = task.coverHeaders,
                    mediaType = MediaType.VIDEO,
                    qualityLabel = task.qualityLabel,
                    sizeBytes = saved.bytesWritten,
                    savedUri = saved.uri.toString(),
                    savedDisplayPath = saved.displayPath,
                    mimeType = "video/mp4",
                    downloaded = true
                )
            )
        } finally {
            runCatching { tempVideo.delete() }
            runCatching { tempAudio.delete() }
            runCatching { tempOut.delete() }
        }
    }

    private suspend fun executeSingleDownload(
        task: DownloadTask,
        settings: AppSettings,
        author: String,
        mediaType: MediaType
    ) {
        val ext = guessExtension(task.targetUrl, task.mimeType)
        val fileName = "${sanitizeFileName(task.title)}_${System.currentTimeMillis() % 100000}.$ext"
        val partFile = File(context.cacheDir, "dl_${task.mediaId.hashCode()}_${task.qualityLabel.hashCode()}.part")
        val existingBytes = if (partFile.exists()) partFile.length() else 0L

        val headersWithRange = if (existingBytes > 0L) {
            task.headers + ("Range" to "bytes=$existingBytes-")
        } else {
            task.headers
        }

        val response = executeWithWeiboFallback(task.targetUrl, headersWithRange, settings)
        response.use { resp ->
            if (resp.code == 416 && existingBytes > 0L) {
                // Already fully downloaded in partFile
            } else if (!resp.isSuccessful) {
                throw IllegalStateException("服务器返回错误 (HTTP ${resp.code})")
            } else {
                val body = resp.body ?: throw IllegalStateException("响应体为空")
                val isResumed = resp.code == 206 && existingBytes > 0L
                val contentLength = body.contentLength()
                val totalBytes = when {
                    isResumed && contentLength > 0L -> existingBytes + contentLength
                    contentLength > 0L -> contentLength
                    else -> -1L
                }
                val startOffset = if (isResumed) existingBytes else 0L
                updateTask(task.id) {
                    it.copy(
                        downloadedBytes = startOffset,
                        totalBytes = totalBytes,
                        currentItemStatus = if (isResumed) "已从 ${formatFileSize(startOffset)} 断点续传…" else null
                    )
                }

                val buffer = ByteArray(16 * 1024)
                var downloaded = startOffset
                var lastReportTime = System.currentTimeMillis()
                var lastReportBytes = startOffset
                var smoothedSpeed = 0.0

                FileOutputStream(partFile, isResumed).use { fos ->
                    body.byteStream().use { input ->
                        while (true) {
                            if (!scope.isActive) throw CancellationException()
                            val read = input.read(buffer)
                            if (read == -1) break
                            fos.write(buffer, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            val elapsed = now - lastReportTime
                            if (elapsed >= 250L) {
                                val instantSpeed = ((downloaded - lastReportBytes) * 1000.0) / elapsed.coerceAtLeast(1L)
                                smoothedSpeed = if (smoothedSpeed == 0.0) instantSpeed else (smoothedSpeed * 0.65 + instantSpeed * 0.35)
                                lastReportTime = now
                                lastReportBytes = downloaded
                                updateTask(task.id) {
                                    it.copy(
                                        downloadedBytes = downloaded,
                                        totalBytes = totalBytes,
                                        speedBytesPerSec = smoothedSpeed.toLong()
                                    )
                                }
                            }
                        }
                    }
                    fos.flush()
                }
            }

            val serverMime = resp.header("Content-Type")?.substringBefore(";")?.trim()
            val effectiveMime = normalizeMimeType(serverMime, task.mimeType, ext)
            val savedTarget = writeToMediaStore(fileName, effectiveMime, platformSubfolder(task.platform, settings)) { out ->
                partFile.inputStream().use { it.copyTo(out) }
            }
            runCatching { partFile.delete() }

            updateTask(task.id) {
                it.copy(
                    status = DownloadStatus.COMPLETED,
                    downloadedBytes = savedTarget.bytesWritten,
                    totalBytes = savedTarget.bytesWritten,
                    speedBytesPerSec = 0L,
                    currentItemStatus = null,
                    savedUri = savedTarget.uri.toString(),
                    savedDisplayPath = savedTarget.displayPath,
                    mimeType = effectiveMime
                )
            }

            historyRepository.upsert(
                HistoryItem(
                    id = "${task.mediaId}_${task.qualityLabel}",
                    platform = task.platform,
                    sourceUrl = task.sourceUrl,
                    title = task.title,
                    author = author,
                    coverUrl = task.coverUrl,
                    coverHeaders = task.coverHeaders,
                    mediaType = mediaType,
                    qualityLabel = task.qualityLabel,
                    sizeBytes = savedTarget.bytesWritten,
                    savedUri = savedTarget.uri.toString(),
                    savedDisplayPath = savedTarget.displayPath,
                    mimeType = effectiveMime,
                    downloaded = true
                )
            )
        }
    }

    private suspend fun executeGalleryDownload(
        task: DownloadTask,
        settings: AppSettings,
        author: String
    ) {
        val safeBase = sanitizeFileName(task.title, maxLength = 60)
        var totalWritten = 0L
        var lastUri: Uri? = null
        var lastDisplayPath: String? = null

        task.galleryImages.forEachIndexed { index, img ->
            val saved = saveUrlDirectly(img.url, img.headers, settings, "${safeBase}_${index + 1}", "image/jpeg", platformSubfolder(task.platform, settings))
            totalWritten += saved.bytesWritten
            lastUri = saved.uri
            lastDisplayPath = saved.displayPath
            updateTask(task.id) {
                it.copy(
                    galleryCompletedCount = index + 1,
                    downloadedBytes = totalWritten
                )
            }
        }

        updateTask(task.id) {
            it.copy(
                status = DownloadStatus.COMPLETED,
                speedBytesPerSec = 0L,
                savedUri = lastUri?.toString(),
                savedDisplayPath = lastDisplayPath ?: "Pictures/SNS_Video"
            )
        }

        historyRepository.upsert(
            HistoryItem(
                id = "${task.mediaId}_gallery",
                platform = task.platform,
                sourceUrl = task.sourceUrl,
                title = task.title,
                author = author,
                coverUrl = task.coverUrl,
                coverHeaders = task.coverHeaders,
                mediaType = MediaType.IMAGE_GALLERY,
                qualityLabel = "${task.galleryImages.size}张图集",
                sizeBytes = totalWritten,
                savedUri = lastUri?.toString(),
                savedDisplayPath = "Pictures/SNS_Video",
                mimeType = "image/jpeg",
                downloaded = true
            )
        )
    }

    private data class SavedResult(
        val uri: Uri,
        val displayPath: String,
        val bytesWritten: Long,
        val mimeType: String = "video/mp4"
    )

    private fun executeWithWeiboFallback(
        url: String,
        headers: Map<String, String>,
        settings: AppSettings
    ): okhttp3.Response {
        val client = network.downloadClient(settings)
        val reqBuilder = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> if (v.isNotBlank()) reqBuilder.header(k, v) }
        val response = client.newCall(reqBuilder.build()).execute()
        if (!response.isSuccessful && (response.code == 404 || response.code == 403)) {
            val fallbackUrl = WatermarkSanitizer.weiboOslargeFallbackUrl(url)
            if (fallbackUrl != null) {
                response.close()
                val fbBuilder = Request.Builder().url(fallbackUrl).get()
                headers.forEach { (k, v) -> if (v.isNotBlank()) fbBuilder.header(k, v) }
                return client.newCall(fbBuilder.build()).execute()
            }
        }
        return response
    }

    private fun platformSubfolder(platform: Platform, settings: AppSettings): String? {
        return if (settings.organizeByPlatformFolder) sanitizeFileName(platform.shortLabel, maxLength = 20) else null
    }

    private suspend fun saveUrlDirectly(
        url: String,
        headers: Map<String, String>,
        settings: AppSettings,
        baseName: String,
        fallbackMime: String,
        subfolder: String? = null
    ): SavedResult {
        executeWithWeiboFallback(url, headers, settings).use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("下载失败 (HTTP ${response.code})")
            }
            val body = response.body ?: throw IllegalStateException("响应体为空")
            val serverMime = response.header("Content-Type")?.substringBefore(";")?.trim()
            val ext = guessExtension(url, serverMime ?: fallbackMime)
            val mime = normalizeMimeType(serverMime, fallbackMime, ext)
            val fileName = "${baseName}_${System.currentTimeMillis() % 10000}.$ext"
            val result = writeToMediaStore(fileName, mime, subfolder) { out ->
                val buffer = ByteArray(16 * 1024)
                var written = 0L
                body.byteStream().use { input ->
                    while (true) {
                        if (!scope.isActive) throw CancellationException()
                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        written += read
                    }
                }
                written
            }
            return result.copy(mimeType = mime)
        }
    }

    private fun downloadUrlToBytes(
        url: String,
        headers: Map<String, String>,
        settings: AppSettings
    ): ByteArray {
        executeWithWeiboFallback(url, headers, settings).use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("下载失败 (HTTP ${resp.code})")
            return resp.body?.bytes() ?: throw IllegalStateException("响应体为空")
        }
    }

    private fun downloadUrlToFile(
        url: String,
        headers: Map<String, String>,
        settings: AppSettings,
        destFile: File,
        onProgress: ((Long, Long) -> Unit)? = null
    ) {
        val reqBuilder = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> if (v.isNotBlank()) reqBuilder.header(k, v) }
        network.downloadClient(settings).newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("下载失败 (HTTP ${resp.code})")
            val body = resp.body ?: throw IllegalStateException("响应体为空")
            val total = body.contentLength()
            var written = 0L
            val buffer = ByteArray(16 * 1024)
            FileOutputStream(destFile).use { out ->
                body.byteStream().use { input ->
                    while (true) {
                        if (!scope.isActive) throw CancellationException()
                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        written += read
                        onProgress?.invoke(written, total)
                    }
                }
            }
        }
    }

    private suspend fun writeToMediaStore(
        fileName: String,
        mimeType: String,
        subfolder: String? = null,
        saveToCameraDir: Boolean = false,
        writer: suspend (OutputStream) -> Long
    ): SavedResult {
        val isAudio = mimeType.startsWith("audio/")
        val isImage = mimeType.startsWith("image/")

        val folderName = when {
            saveToCameraDir && !isAudio -> "DCIM/Camera"
            else -> {
                val baseFolder = when {
                    isAudio -> "Music/SNS_Video"
                    isImage -> "Pictures/SNS_Video"
                    else -> "Movies/SNS_Video"
                }
                if (!subfolder.isNullOrBlank()) "$baseFolder/$subfolder" else baseFolder
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = when {
                isAudio -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                isImage -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                else -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, folderName)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(collection, values)
                ?: throw IllegalStateException("无法创建媒体库文件：$fileName")
            return try {
                val bytes = resolver.openOutputStream(uri)?.use { out ->
                    writer(out)
                } ?: throw IllegalStateException("无法打开输出流")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                SavedResult(uri, "$folderName/$fileName", bytes, mimeType)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            val dirType = when {
                isAudio -> Environment.DIRECTORY_MUSIC
                isImage -> Environment.DIRECTORY_PICTURES
                else -> Environment.DIRECTORY_MOVIES
            }
            val targetDir = if (saveToCameraDir && !isAudio) {
                File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), "Camera")
            } else {
                val sub = if (!subfolder.isNullOrBlank()) "SNS_Video/$subfolder" else "SNS_Video"
                File(Environment.getExternalStoragePublicDirectory(dirType), sub)
            }
            if (!targetDir.exists()) targetDir.mkdirs()
            val outFile = File(targetDir, fileName)
            val bytes = FileOutputStream(outFile).use { out -> writer(out) }
            MediaScannerConnection.scanFile(
                context,
                arrayOf(outFile.absolutePath),
                arrayOf(mimeType),
                null
            )
            return SavedResult(Uri.fromFile(outFile), "$folderName/$fileName", bytes, mimeType)
        }
    }

    private fun updateTask(taskId: String, transform: (DownloadTask) -> DownloadTask) {
        _tasks.update { list -> list.map { if (it.id == taskId) transform(it) else it } }
    }

    private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            delegate.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            bytesWritten += len
        }

        override fun flush() = delegate.flush()
    }

    companion object {
        fun guessExtension(url: String, mimeType: String): String {
            val lowerMime = mimeType.lowercase()
            return when {
                lowerMime.contains("mpeg") || lowerMime.contains("mp3") -> "mp3"
                lowerMime.contains("aac") || lowerMime.contains("mp4a") -> "m4a"
                lowerMime.contains("png") -> "png"
                lowerMime.contains("webp") -> "webp"
                lowerMime.contains("gif") -> "gif"
                lowerMime.contains("jpeg") || lowerMime.contains("jpg") -> "jpg"
                url.contains(".mp3", true) -> "mp3"
                url.contains(".png", true) -> "png"
                url.contains(".webp", true) -> "webp"
                url.contains(".gif", true) -> "gif"
                url.contains(".jpg", true) || url.contains(".jpeg", true) -> "jpg"
                else -> "mp4"
            }
        }

        private fun normalizeMimeType(serverMime: String?, fallbackMime: String, ext: String): String {
            if (!serverMime.isNullOrBlank() && serverMime != "application/octet-stream") {
                return serverMime
            }
            return when (ext) {
                "mp3" -> "audio/mpeg"
                "m4a" -> "audio/mp4"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "jpg" -> "image/jpeg"
                else -> fallbackMime.ifBlank { "video/mp4" }
            }
        }
    }
}
