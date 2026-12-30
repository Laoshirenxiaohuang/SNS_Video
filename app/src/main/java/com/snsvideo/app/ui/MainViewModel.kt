package com.snsvideo.app.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.snsvideo.app.BuildConfig
import com.snsvideo.app.data.HistoryRepository
import com.snsvideo.app.data.SettingsRepository
import com.snsvideo.app.data.VideoDownloader
import com.snsvideo.app.model.AccentPalette
import com.snsvideo.app.model.AppSettings
import com.snsvideo.app.model.DownloadTask
import com.snsvideo.app.model.HistoryItem
import com.snsvideo.app.model.LivePhotoBrandProfile
import com.snsvideo.app.model.MediaAsset
import com.snsvideo.app.model.MediaPageItem
import com.snsvideo.app.model.ParseException
import com.snsvideo.app.model.ParseStep
import com.snsvideo.app.model.ParsedMedia
import com.snsvideo.app.model.Platform
import com.snsvideo.app.model.ProxyType
import com.snsvideo.app.model.ThemeMode
import com.snsvideo.app.model.VideoStream
import com.snsvideo.app.model.toSelectableAssets
import com.snsvideo.app.network.CookieStatus
import com.snsvideo.app.network.CookieUtils
import com.snsvideo.app.network.GuestSessionManager
import com.snsvideo.app.network.NetworkClientProvider
import okhttp3.OkHttpClient
import com.snsvideo.app.parser.PlatformDetector
import com.snsvideo.app.parser.UrlExtractor
import com.snsvideo.app.parser.VideoParseEngine
import com.snsvideo.app.update.AppUpdater
import com.snsvideo.app.update.InstallLaunchResult
import com.snsvideo.app.update.ReleaseInfo
import com.snsvideo.app.update.UpdateCheckResult
import com.snsvideo.app.update.UpdateState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface ParseUiState {
    data object Idle : ParseUiState
    data class Parsing(val step: ParseStep) : ParseUiState
    data class Success(val media: ParsedMedia) : ParseUiState
    data class Error(
        val message: String,
        val hint: String? = null,
        val failedPlatform: Platform? = null
    ) : ParseUiState
}

data class ClipboardCandidate(
    val rawText: String,
    val url: String,
    val platform: Platform
)

data class PreviewRequest(
    val title: String,
    val stream: VideoStream
)

data class ImagePreviewRequest(
    val assets: List<MediaAsset>,
    val initialIndex: Int
)

class MainViewModel(
    private val parseEngine: VideoParseEngine,
    private val guestSessionManager: GuestSessionManager,
    private val settingsRepository: SettingsRepository,
    private val historyRepository: HistoryRepository,
    private val videoDownloader: VideoDownloader,
    private val appUpdater: AppUpdater,
    private val networkProvider: NetworkClientProvider = NetworkClientProvider()
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val downloads: StateFlow<List<DownloadTask>> = videoDownloader.tasks
    val history: StateFlow<List<HistoryItem>> = historyRepository.history
    val updateState: StateFlow<UpdateState> = appUpdater.state

    private var hasAutoCheckedUpdate = false

    private val _inputText = MutableStateFlow("")
    val inputText: StateFlow<String> = _inputText.asStateFlow()

    private val _detectedPlatform = MutableStateFlow<Platform?>(null)
    val detectedPlatform: StateFlow<Platform?> = _detectedPlatform.asStateFlow()

    private val _clipboardCandidate = MutableStateFlow<ClipboardCandidate?>(null)
    val clipboardCandidate: StateFlow<ClipboardCandidate?> = _clipboardCandidate.asStateFlow()

    private var lastIgnoredClipboardUrl: String? = null

    private val _parseState = MutableStateFlow<ParseUiState>(ParseUiState.Idle)
    val parseState: StateFlow<ParseUiState> = _parseState.asStateFlow()

    private val _selectedStreamId = MutableStateFlow<String?>(null)
    val selectedStreamId: StateFlow<String?> = _selectedStreamId.asStateFlow()

    private val _selectedAssetIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedAssetIds: StateFlow<Set<String>> = _selectedAssetIds.asStateFlow()

    private val _editableTitle = MutableStateFlow("")
    val editableTitle: StateFlow<String> = _editableTitle.asStateFlow()

    private val _previewRequest = MutableStateFlow<PreviewRequest?>(null)
    val previewRequest: StateFlow<PreviewRequest?> = _previewRequest.asStateFlow()

    private val _imagePreviewRequest = MutableStateFlow<ImagePreviewRequest?>(null)
    val imagePreviewRequest: StateFlow<ImagePreviewRequest?> = _imagePreviewRequest.asStateFlow()

    private val _duplicateHistoryItem = MutableStateFlow<HistoryItem?>(null)
    val duplicateHistoryItem: StateFlow<HistoryItem?> = _duplicateHistoryItem.asStateFlow()

    private val _batchParseProgress = MutableStateFlow<String?>(null)
    val batchParseProgress: StateFlow<String?> = _batchParseProgress.asStateFlow()

    fun currentDownloadOkHttpClient(): OkHttpClient = networkProvider.downloadClient(settings.value)

    private val _cookieLoginPlatform = MutableStateFlow<Platform?>(null)
    val cookieLoginPlatform: StateFlow<Platform?> = _cookieLoginPlatform.asStateFlow()

    private var autoRetryParseAfterLogin = false

    private val _isBootstrappingGuests = MutableStateFlow(false)
    val isBootstrappingGuests: StateFlow<Boolean> = _isBootstrappingGuests.asStateFlow()

    private val _historyFilter = MutableStateFlow<Platform?>(null)
    val historyFilter: StateFlow<Platform?> = _historyFilter.asStateFlow()

    private val _historyQuery = MutableStateFlow("")
    val historyQuery: StateFlow<String> = _historyQuery.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarEvents = _snackbarEvents.asSharedFlow()

    init {
        viewModelScope.launch {
            historyRepository.load()
        }
    }

    fun onInputChanged(text: String) {
        _inputText.value = text
        _detectedPlatform.value = PlatformDetector.detectFromText(text)
    }

    fun clearInput() {
        _inputText.value = ""
        _detectedPlatform.value = null
        if (_parseState.value is ParseUiState.Error) {
            _parseState.value = ParseUiState.Idle
        }
    }

    fun onClipboardTextChecked(text: String?) {
        if (!settings.value.autoDetectClipboard || text.isNullOrBlank()) return
        val url = UrlExtractor.extractFirstUrl(text) ?: return
        if (url == lastIgnoredClipboardUrl) return
        val currentUrl = UrlExtractor.extractFirstUrl(_inputText.value)
        if (url == currentUrl) return
        val platform = PlatformDetector.detect(url)
        if (platform != Platform.CUSTOM) {
            _clipboardCandidate.value = ClipboardCandidate(text.trim(), url, platform)
        }
    }

    fun dismissClipboardCandidate() {
        lastIgnoredClipboardUrl = _clipboardCandidate.value?.url
        _clipboardCandidate.value = null
    }

    fun applyClipboardCandidateAndParse() {
        val candidate = _clipboardCandidate.value ?: return
        lastIgnoredClipboardUrl = candidate.url
        _clipboardCandidate.value = null
        onInputChanged(candidate.rawText)
        startParse(candidate.rawText)
    }

    fun handleSharedText(sharedText: String) {
        if (sharedText.isBlank()) return
        onInputChanged(sharedText)
        startParse(sharedText)
    }

    fun startParse(overrideInput: String? = null, forcePublicApi: Boolean = false) {
        val raw = (overrideInput ?: _inputText.value).trim()
        if (raw.isBlank()) {
            _parseState.value = ParseUiState.Error(
                message = "请先粘贴需要解析的视频链接",
                hint = "支持 X、抖音、快手、微博、B站、小红书分享口令"
            )
            return
        }
        _detectedPlatform.value = PlatformDetector.detectFromText(raw)
        _parseState.value = ParseUiState.Parsing(
            ParseStep(if (forcePublicApi) "正在使用内置公益 API 解析…" else "准备解析…", 0.05f)
        )

        val effectiveSettings = if (forcePublicApi) {
            settings.value.copy(enablePublicApiFallback = true, preferPublicApi = true)
        } else {
            settings.value
        }

        viewModelScope.launch {
            try {
                val media = parseEngine.parseFromInput(raw, effectiveSettings) { step ->
                    _parseState.value = ParseUiState.Parsing(step)
                }
                _parseState.value = ParseUiState.Success(media)
                _editableTitle.value = media.title
                _selectedStreamId.value = media.streams.firstOrNull { !it.isAudioOnly }?.id
                    ?: media.streams.firstOrNull()?.id
                _selectedAssetIds.value = media.toSelectableAssets().map { it.id }.toSet()
                _duplicateHistoryItem.value = history.value.firstOrNull {
                    it.downloaded && !it.savedUri.isNullOrBlank() &&
                        (it.sourceUrl == media.sourceUrl || it.id.startsWith(media.id))
                }

                historyRepository.upsert(
                    HistoryItem(
                        id = media.id,
                        platform = media.platform,
                        sourceUrl = media.sourceUrl,
                        title = media.title,
                        author = media.author,
                        coverUrl = media.coverUrl,
                        coverHeaders = media.coverHeaders,
                        mediaType = media.mediaType,
                        qualityLabel = media.streams.firstOrNull()?.quality
                            ?: if (media.images.isNotEmpty()) "${media.images.size}张图集" else "",
                        downloaded = false
                    )
                )
            } catch (e: ParseException) {
                _parseState.value = ParseUiState.Error(e.message, e.hint, e.platform ?: _detectedPlatform.value)
            } catch (e: Exception) {
                _parseState.value = ParseUiState.Error(
                    message = e.message ?: "解析失败",
                    hint = "请检查网络连接、代理或 Cookie 设置",
                    failedPlatform = _detectedPlatform.value
                )
            }
        }
    }

    fun selectStream(streamId: String) {
        _selectedStreamId.value = streamId
    }

    fun updateEditableTitle(title: String) {
        _editableTitle.value = title
    }

    fun downloadSelectedStream(media: ParsedMedia) {
        val stream = media.streams.firstOrNull { it.id == _selectedStreamId.value }
            ?: media.streams.firstOrNull()
            ?: return
        videoDownloader.enqueueStream(media, stream, _editableTitle.value, settings.value)
        emitSnackbar("已加入下载队列：${stream.quality}")
    }

    fun downloadGallery(media: ParsedMedia) {
        if (media.images.isEmpty()) return
        videoDownloader.enqueueGallery(media, media.images, _editableTitle.value, settings.value)
        emitSnackbar("已开始下载全部 ${media.images.size} 项")
    }

    fun toggleAssetSelection(assetId: String) {
        val current = _selectedAssetIds.value
        _selectedAssetIds.value = if (assetId in current) current - assetId else current + assetId
    }

    fun selectAllAssets(media: ParsedMedia) {
        _selectedAssetIds.value = media.toSelectableAssets().map { it.id }.toSet()
    }

    fun invertAssetSelection(media: ParsedMedia) {
        val allIds = media.toSelectableAssets().map { it.id }.toSet()
        _selectedAssetIds.value = allIds - _selectedAssetIds.value
    }

    fun clearAssetSelection() {
        _selectedAssetIds.value = emptySet()
    }

    fun downloadSelectedAssets(media: ParsedMedia) {
        val assets = media.toSelectableAssets().filter { it.id in _selectedAssetIds.value }
        if (assets.isEmpty()) {
            emitSnackbar("请先勾选要保存的内容")
            return
        }
        videoDownloader.enqueueBatchAssets(media, assets, _editableTitle.value, settings.value)
        emitSnackbar("已加入批量保存队列：${assets.size} 项")
    }

    fun downloadAllAssets(media: ParsedMedia) {
        val assets = media.toSelectableAssets()
        if (assets.isEmpty()) {
            downloadSelectedStream(media)
            return
        }
        videoDownloader.enqueueBatchAssets(media, assets, _editableTitle.value, settings.value)
        emitSnackbar("已开始全部保存：共 ${assets.size} 项")
    }

    fun downloadGif(media: ParsedMedia, saveAsTrueGif: Boolean) {
        val stream = media.streams.firstOrNull { it.id == _selectedStreamId.value }
            ?: media.streams.firstOrNull { it.isGif }
            ?: media.streams.firstOrNull { !it.isAudioOnly }
            ?: return
        videoDownloader.enqueueGifStream(media, stream, _editableTitle.value, saveAsTrueGif, settings.value)
        emitSnackbar(if (saveAsTrueGif) "已加入队列：将本地编码为真 GIF 动图" else "已加入下载队列：GIF MP4")
    }

    fun downloadCover(media: ParsedMedia) {
        val task = videoDownloader.enqueueCover(media, _editableTitle.value, settings.value)
        if (task != null) {
            emitSnackbar("正在保存封面到相册…")
        } else {
            emitSnackbar("当前内容没有可保存的封面图")
        }
    }

    fun openPreview(media: ParsedMedia) {
        val stream = media.streams.firstOrNull { it.id == _selectedStreamId.value }
            ?: media.streams.firstOrNull { !it.isAudioOnly }
            ?: media.streams.firstOrNull()
            ?: return
        _previewRequest.value = PreviewRequest(
            title = _editableTitle.value.ifBlank { media.title },
            stream = stream
        )
    }

    fun closePreview() {
        _previewRequest.value = null
    }

    fun openImagePreview(assets: List<MediaAsset>, initialIndex: Int) {
        if (assets.isEmpty()) return
        _imagePreviewRequest.value = ImagePreviewRequest(assets, initialIndex.coerceIn(0, assets.lastIndex))
    }

    fun closeImagePreview() {
        _imagePreviewRequest.value = null
    }

    fun openLiveVideoPreview(asset: MediaAsset) {
        val liveUrl = asset.imageItem?.liveVideoUrl?.takeIf { it.isNotBlank() }
        if (liveUrl != null) {
            val headers = asset.imageItem.liveVideoHeaders.ifEmpty { asset.imageItem.headers }
            _imagePreviewRequest.value = null
            _previewRequest.value = PreviewRequest(
                title = asset.label,
                stream = VideoStream(
                    id = "live_preview_${asset.id}",
                    label = "实况动态预览",
                    url = liveUrl,
                    quality = "Live",
                    headers = headers
                )
            )
        } else if (asset.stream != null) {
            _imagePreviewRequest.value = null
            _previewRequest.value = PreviewRequest(
                title = asset.label,
                stream = asset.stream
            )
        }
    }

    fun extractAudioFromSelectedStream(media: ParsedMedia) {
        val stream = media.streams.firstOrNull { it.id == _selectedStreamId.value && !it.isAudioOnly }
            ?: media.streams.firstOrNull { !it.isAudioOnly }
            ?: return
        videoDownloader.enqueueAudioExtract(media, stream, _editableTitle.value, settings.value)
        emitSnackbar("已加入队列：将无损提取纯音频 (.m4a)")
    }

    fun startBatchParseAndDownload(rawText: String = _inputText.value) {
        val urls = UrlExtractor.extractAllUrls(rawText).distinct()
        if (urls.size < 2) {
            startParse(rawText)
            return
        }
        if (_batchParseProgress.value != null) return
        viewModelScope.launch {
            var successCount = 0
            var failCount = 0
            try {
                urls.forEachIndexed { idx, url ->
                    _batchParseProgress.value = "批量解析中 (${idx + 1}/${urls.size})…"
                    runCatching {
                        val media = parseEngine.parseFromInput(url, settings.value)
                        val assets = media.toSelectableAssets()
                        when {
                            assets.size > 1 || (assets.size == 1 && assets[0].kind == com.snsvideo.app.model.AssetKind.LIVE_PHOTO) -> {
                                videoDownloader.enqueueBatchAssets(media, assets, media.title, settings.value)
                            }
                            media.mediaType == com.snsvideo.app.model.MediaType.GIF ||
                                (assets.size == 1 && assets[0].kind == com.snsvideo.app.model.AssetKind.GIF) -> {
                                val stream = media.streams.firstOrNull { it.isGif }
                                    ?: media.streams.firstOrNull { !it.isAudioOnly }
                                    ?: media.streams.firstOrNull()
                                if (stream != null) {
                                    videoDownloader.enqueueGifStream(
                                        media = media,
                                        stream = stream,
                                        customTitle = media.title,
                                        saveAsTrueGif = settings.value.saveXAnimatedGifAsGif,
                                        settings = settings.value
                                    )
                                }
                            }
                            else -> {
                                val stream = media.streams.firstOrNull { !it.isAudioOnly } ?: media.streams.firstOrNull()
                                if (stream != null) {
                                    videoDownloader.enqueueStream(media, stream, media.title, settings.value)
                                }
                            }
                        }
                        successCount++
                    }.onFailure {
                        failCount++
                    }
                }
                emitSnackbar("批量入队完成：成功 $successCount 条" + if (failCount > 0) "，失败 $failCount 条" else "")
            } finally {
                _batchParseProgress.value = null
            }
        }
    }

    fun selectBiliPage(page: MediaPageItem) {
        startParse(page.pageUrl)
    }

    fun downloadAllBiliPages(media: ParsedMedia) {
        if (media.pages.size <= 1 || _batchParseProgress.value != null) return
        viewModelScope.launch {
            var ok = 0
            var fail = 0
            try {
                media.pages.forEachIndexed { idx, page ->
                    _batchParseProgress.value = "正在入队分 P (${idx + 1}/${media.pages.size})：${page.title}"
                    runCatching {
                        val pageMedia = parseEngine.parseFromInput(page.pageUrl, settings.value)
                        val stream = pageMedia.streams.firstOrNull { !it.isAudioOnly } ?: pageMedia.streams.firstOrNull()
                            ?: error("无可用流")
                        videoDownloader.enqueueStream(pageMedia, stream, pageMedia.title, settings.value)
                        ok++
                    }.onFailure {
                        fail++
                    }
                }
                emitSnackbar("B站多 P 入队完成：成功 $ok 集" + if (fail > 0) "，失败 $fail 集" else "")
            } finally {
                _batchParseProgress.value = null
            }
        }
    }

    fun cancelDownload(taskId: String) = videoDownloader.cancel(taskId)
    fun retryDownload(taskId: String) = videoDownloader.retry(taskId, settings.value)
    fun removeDownloadTask(taskId: String) = videoDownloader.removeTask(taskId)
    fun clearFinishedDownloads() {
        videoDownloader.clearFinished()
        emitSnackbar("已清理已结束的下载任务")
    }

    fun setHistoryFilter(platform: Platform?) {
        _historyFilter.value = platform
    }

    fun setHistoryQuery(query: String) {
        _historyQuery.value = query
    }

    fun deleteHistoryItem(itemId: String) {
        viewModelScope.launch { historyRepository.delete(itemId) }
    }

    fun clearHistory() {
        viewModelScope.launch {
            historyRepository.clearAll()
            emitSnackbar("已清空解析历史")
        }
    }

    fun reparseFromHistory(url: String) {
        onInputChanged(url)
        startParse(url)
    }

    // Settings mutations
    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { settingsRepository.updateThemeMode(mode) }
    fun setAmoledDark(enabled: Boolean) = viewModelScope.launch { settingsRepository.updateAmoledDark(enabled) }
    fun setDynamicColor(enabled: Boolean) = viewModelScope.launch { settingsRepository.updateDynamicColor(enabled) }
    fun setAccentPalette(palette: AccentPalette) = viewModelScope.launch { settingsRepository.updateAccentPalette(palette) }
    fun setAutoDetectClipboard(enabled: Boolean) = viewModelScope.launch { settingsRepository.updateAutoDetectClipboard(enabled) }
    fun setPreferNoWatermark(enabled: Boolean) = viewModelScope.launch { settingsRepository.updatePreferNoWatermark(enabled) }
    fun setProxy(type: ProxyType, host: String, port: Int) = viewModelScope.launch {
        settingsRepository.updateProxy(type, host, port)
        emitSnackbar(if (type == ProxyType.NONE) "已切换为直连模式" else "已保存代理：${type.label} $host:$port")
    }
    fun setMaxConcurrentDownloads(count: Int) = viewModelScope.launch {
        settingsRepository.updateMaxConcurrentDownloads(count)
        videoDownloader.updateMaxConcurrent(count)
    }
    fun setEnablePublicApiFallback(enabled: Boolean) = viewModelScope.launch {
        settingsRepository.updateEnablePublicApiFallback(enabled)
    }
    fun setPreferPublicApi(enabled: Boolean) = viewModelScope.launch {
        settingsRepository.updatePreferPublicApi(enabled)
    }
    fun setSaveLivePhotoAsMotionPhoto(enabled: Boolean) = viewModelScope.launch {
        settingsRepository.updateSaveLivePhotoAsMotionPhoto(enabled)
    }
    fun setLivePhotoBrandProfile(profile: LivePhotoBrandProfile) = viewModelScope.launch {
        settingsRepository.updateLivePhotoBrandProfile(profile)
        emitSnackbar("已切换实况照片兼容模式：${profile.label}")
    }
    fun setLivePhotoSaveToCameraDir(enabled: Boolean) = viewModelScope.launch {
        settingsRepository.updateLivePhotoSaveToCameraDir(enabled)
    }
    fun setVivoLegacyDualFileMode(enabled: Boolean) = viewModelScope.launch {
        settingsRepository.updateVivoLegacyDualFileMode(enabled)
    }
    fun setAlsoSaveLivePhotoVideo(enabled: Boolean) = viewModelScope.launch {
        settingsRepository.updateAlsoSaveLivePhotoVideo(enabled)
    }
    fun setSaveXAnimatedGifAsGif(enabled: Boolean) = viewModelScope.launch {
        settingsRepository.updateSaveXAnimatedGifAsGif(enabled)
    }
    fun setGifWechatOptimize(enabled: Boolean) = viewModelScope.launch {
        settingsRepository.updateGifWechatOptimize(enabled)
    }
    fun setOrganizeByPlatformFolder(enabled: Boolean) = viewModelScope.launch {
        settingsRepository.updateOrganizeByPlatformFolder(enabled)
    }
    fun setFilenameTemplate(template: String) = viewModelScope.launch {
        settingsRepository.updateFilenameTemplate(template)
        emitSnackbar("已保存文件命名模板")
    }
    fun retryWithPublicApi() {
        if (_inputText.value.isNotBlank()) {
            startParse(forcePublicApi = true)
        }
    }
    fun setCustomFallbackApiUrl(url: String) = viewModelScope.launch {
        settingsRepository.updateCustomFallbackApiUrl(url)
        emitSnackbar(if (url.isBlank()) "已清空备用解析 API" else "已保存备用解析 API")
    }

    fun setAutoCheckUpdate(enabled: Boolean) = viewModelScope.launch {
        settingsRepository.updateAutoCheckUpdate(enabled)
    }

    fun setGithubMirrorPrefix(prefix: String) = viewModelScope.launch {
        settingsRepository.updateGithubMirrorPrefix(prefix)
        emitSnackbar(if (prefix.isBlank()) "已恢复默认自动选择镜像" else "已保存 GitHub 加速镜像")
    }

    fun checkForUpdatesIfNeeded() {
        if (hasAutoCheckedUpdate) return
        hasAutoCheckedUpdate = true
        viewModelScope.launch {
            val currentSettings = settingsRepository.settingsFlow.first()
            if (!currentSettings.autoCheckUpdate) return@launch
            val intervalMs = 12L * 3600L * 1000L
            if (System.currentTimeMillis() - currentSettings.lastUpdateCheckMs < intervalMs) {
                return@launch
            }
            checkForUpdates(manual = false)
        }
    }

    fun checkForUpdates(manual: Boolean) {
        val currentState = updateState.value
        if (currentState is UpdateState.Checking || currentState is UpdateState.Downloading) {
            return
        }
        if (manual) {
            appUpdater.setChecking()
        }
        viewModelScope.launch {
            val currentSettings = settingsRepository.settingsFlow.first()
            when (val result = appUpdater.checkForUpdate(currentSettings)) {
                is UpdateCheckResult.UpdateAvailable -> {
                    settingsRepository.updateLastUpdateCheckMs(System.currentTimeMillis())
                    if (!manual && result.release.versionName == currentSettings.ignoredUpdateVersion) {
                        appUpdater.setIdle()
                    } else {
                        appUpdater.setAvailable(result.release)
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    settingsRepository.updateLastUpdateCheckMs(System.currentTimeMillis())
                    appUpdater.setIdle()
                    if (manual) {
                        emitSnackbar("当前已是最新版本 v${BuildConfig.VERSION_NAME}")
                    }
                }
                is UpdateCheckResult.Failed -> {
                    appUpdater.setIdle()
                    if (manual) {
                        emitSnackbar("检查更新失败：${result.message}")
                    }
                }
            }
        }
    }

    fun startUpdateDownload(release: ReleaseInfo) {
        appUpdater.startDownload(viewModelScope, release, settings.value)
    }

    fun cancelUpdateDownload() {
        appUpdater.cancelDownload()
        emitSnackbar("已取消更新下载")
    }

    fun dismissUpdateDialog() {
        appUpdater.dismiss()
    }

    fun ignoreUpdateVersion(versionName: String) {
        viewModelScope.launch {
            settingsRepository.updateIgnoredUpdateVersion(versionName)
            appUpdater.dismiss()
            emitSnackbar("已忽略版本 v$versionName")
        }
    }

    fun installDownloadedApk(context: Context, apkPath: String) {
        when (appUpdater.launchInstall(context, apkPath)) {
            InstallLaunchResult.LAUNCHED -> Unit
            InstallLaunchResult.NEEDS_UNKNOWN_SOURCES_PERMISSION -> {
                appUpdater.setNeedsPermissionHint()
                emitSnackbar("请先开启「安装未知应用」权限，返回后再点击立即安装")
            }
            InstallLaunchResult.FILE_MISSING -> {
                emitSnackbar("安装包不存在或已清理，请重新下载")
                appUpdater.dismiss()
            }
            InstallLaunchResult.FAILED -> {
                emitSnackbar("无法拉起系统安装器，请手动前往下载页安装")
            }
        }
    }
    fun setCookie(platform: Platform, cookie: String) = viewModelScope.launch {
        settingsRepository.updateCookie(platform, cookie)
        emitSnackbar("已保存 ${platform.displayName} Cookie")
    }

    fun clearCookie(platform: Platform) = viewModelScope.launch {
        settingsRepository.updateCookie(platform, "")
        emitSnackbar("已清空 ${platform.displayName} Cookie")
    }

    fun openCookieLogin(platform: Platform, autoRetryParse: Boolean = false) {
        autoRetryParseAfterLogin = autoRetryParse
        _cookieLoginPlatform.value = platform
    }

    fun closeCookieLogin() {
        autoRetryParseAfterLogin = false
        _cookieLoginPlatform.value = null
    }

    fun onWebViewCookieSaved(platform: Platform, cookie: String) {
        val shouldRetry = autoRetryParseAfterLogin
        autoRetryParseAfterLogin = false
        _cookieLoginPlatform.value = null
        viewModelScope.launch {
            settingsRepository.updateCookie(platform, cookie)
            val count = CookieUtils.countPairs(cookie)
            val status = CookieUtils.classifyCookieStatus(platform, cookie)
            emitSnackbar("已保存 ${platform.displayName} ${status.label} Cookie（$count 项）")
            if (shouldRetry && _inputText.value.isNotBlank()) {
                startParse()
            }
        }
    }

    fun bootstrapAllGuestCookies() {
        if (_isBootstrappingGuests.value) return
        _isBootstrappingGuests.value = true
        viewModelScope.launch {
            try {
                val results = guestSessionManager.bootstrapAllGuestCookies(settings.value)
                val updatedNames = mutableListOf<String>()
                results.forEach { (platform, guestCookie) ->
                    val existing = settings.value.cookies[platform.name]
                    if (CookieUtils.classifyCookieStatus(platform, existing) != CookieStatus.LOGGED_IN) {
                        settingsRepository.updateCookie(platform, guestCookie)
                        updatedNames.add(platform.shortLabel)
                    }
                }
                if (updatedNames.isNotEmpty()) {
                    emitSnackbar("已自动配置 ${updatedNames.size} 个平台游客 Cookie：${updatedNames.joinToString("、")}")
                } else if (results.isNotEmpty()) {
                    emitSnackbar("已保留你已登录的平台 Cookie")
                } else {
                    emitSnackbar("自动获取游客 Cookie 失败，请检查网络连接")
                }
            } finally {
                _isBootstrappingGuests.value = false
            }
        }
    }

    fun bootstrapGuestCookieForPlatform(platform: Platform, autoRetryParse: Boolean = false) {
        if (_isBootstrappingGuests.value) return
        _isBootstrappingGuests.value = true
        viewModelScope.launch {
            try {
                val guestCookie = guestSessionManager.getOrFetchGuestCookie(
                    platform = platform,
                    settings = settings.value,
                    forceRefresh = true
                )
                if (!guestCookie.isNullOrBlank()) {
                    settingsRepository.updateCookie(platform, guestCookie)
                    emitSnackbar("已自动刷新 ${platform.displayName} 游客 Cookie")
                    if (autoRetryParse && _inputText.value.isNotBlank()) {
                        startParse()
                    }
                } else {
                    emitSnackbar("${platform.displayName} 暂不支持免登录游客 Cookie，请点「网页登录」")
                }
            } finally {
                _isBootstrappingGuests.value = false
            }
        }
    }

    fun emitSnackbar(message: String) {
        _snackbarEvents.tryEmit(message)
    }

    class Factory(
        private val parseEngine: VideoParseEngine,
        private val guestSessionManager: GuestSessionManager,
        private val settingsRepository: SettingsRepository,
        private val historyRepository: HistoryRepository,
        private val videoDownloader: VideoDownloader,
        private val appUpdater: AppUpdater,
        private val networkProvider: NetworkClientProvider = NetworkClientProvider()
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(
                parseEngine,
                guestSessionManager,
                settingsRepository,
                historyRepository,
                videoDownloader,
                appUpdater,
                networkProvider
            ) as T
        }
    }
}
