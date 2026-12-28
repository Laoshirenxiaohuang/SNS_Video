package com.snsvideo.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.snsvideo.app.model.DownloadStatus
import com.snsvideo.app.ui.components.ImagePreviewDialog
import com.snsvideo.app.ui.components.UpdateDialog
import com.snsvideo.app.ui.components.VideoPreviewDialog
import com.snsvideo.app.ui.components.WebViewCookieLoginDialog
import com.snsvideo.app.ui.screens.DownloadsScreen
import com.snsvideo.app.ui.screens.ParseScreen
import com.snsvideo.app.ui.screens.SettingsScreen
import com.snsvideo.app.ui.theme.SnsVideoTheme

private enum class AppTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    PARSE("解析", Icons.Rounded.Link, Icons.Outlined.Link),
    DOWNLOADS("下载", Icons.Rounded.Download, Icons.Outlined.Download),
    SETTINGS("设置", Icons.Rounded.Settings, Icons.Outlined.Settings)
}

@Composable
fun SnsVideoApp(viewModel: MainViewModel) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val inputText by viewModel.inputText.collectAsStateWithLifecycle()
    val detectedPlatform by viewModel.detectedPlatform.collectAsStateWithLifecycle()
    val clipboardCandidate by viewModel.clipboardCandidate.collectAsStateWithLifecycle()
    val parseState by viewModel.parseState.collectAsStateWithLifecycle()
    val selectedStreamId by viewModel.selectedStreamId.collectAsStateWithLifecycle()
    val selectedAssetIds by viewModel.selectedAssetIds.collectAsStateWithLifecycle()
    val editableTitle by viewModel.editableTitle.collectAsStateWithLifecycle()
    val previewRequest by viewModel.previewRequest.collectAsStateWithLifecycle()
    val imagePreviewRequest by viewModel.imagePreviewRequest.collectAsStateWithLifecycle()
    val duplicateHistoryItem by viewModel.duplicateHistoryItem.collectAsStateWithLifecycle()
    val batchParseProgress by viewModel.batchParseProgress.collectAsStateWithLifecycle()
    val cookieLoginPlatform by viewModel.cookieLoginPlatform.collectAsStateWithLifecycle()
    val isBootstrappingGuests by viewModel.isBootstrappingGuests.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val historyFilter by viewModel.historyFilter.collectAsStateWithLifecycle()
    val historyQuery by viewModel.historyQuery.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var currentTab by rememberSaveable { mutableStateOf(AppTab.PARSE) }

    val activeDownloadCount = downloads.count {
        it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING
    }

    LaunchedEffect(viewModel) {
        viewModel.snackbarEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.checkForUpdatesIfNeeded()
    }

    SnsVideoTheme(settings = settings) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                NavigationBar {
                    AppTab.entries.forEach { tab ->
                        val selected = currentTab == tab
                        NavigationBarItem(
                            selected = selected,
                            onClick = { currentTab = tab },
                            icon = {
                                if (tab == AppTab.DOWNLOADS && activeDownloadCount > 0) {
                                    BadgedBox(
                                        badge = {
                                            Badge { Text(activeDownloadCount.toString()) }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.label
                                        )
                                    }
                                } else {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                }
                            },
                            label = { Text(tab.label) }
                        )
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (currentTab) {
                    AppTab.PARSE -> ParseScreen(
                        inputText = inputText,
                        detectedPlatform = detectedPlatform,
                        clipboardCandidate = clipboardCandidate,
                        parseState = parseState,
                        selectedStreamId = selectedStreamId,
                        selectedAssetIds = selectedAssetIds,
                        editableTitle = editableTitle,
                        recentHistory = history,
                        duplicateHistoryItem = duplicateHistoryItem,
                        batchParseProgress = batchParseProgress,
                        settings = settings,
                        isBootstrappingGuests = isBootstrappingGuests,
                        viewModel = viewModel,
                        onOpenSettings = { currentTab = AppTab.SETTINGS }
                    )
                    AppTab.DOWNLOADS -> DownloadsScreen(
                        downloads = downloads,
                        history = history,
                        filterPlatform = historyFilter,
                        searchQuery = historyQuery,
                        viewModel = viewModel,
                        onJumpToParse = { currentTab = AppTab.PARSE }
                    )
                    AppTab.SETTINGS -> SettingsScreen(
                        settings = settings,
                        isBootstrappingGuests = isBootstrappingGuests,
                        updateState = updateState,
                        viewModel = viewModel
                    )
                }
            }
        }

        previewRequest?.let { req ->
            VideoPreviewDialog(
                request = req,
                okHttpClient = viewModel.currentDownloadOkHttpClient(),
                onDismiss = { viewModel.closePreview() }
            )
        }

        imagePreviewRequest?.let { req ->
            ImagePreviewDialog(
                assets = req.assets,
                initialIndex = req.initialIndex,
                selectedAssetIds = selectedAssetIds,
                onToggleAsset = { viewModel.toggleAssetSelection(it) },
                onPlayLiveVideo = { asset -> viewModel.openLiveVideoPreview(asset) },
                onDismiss = { viewModel.closeImagePreview() }
            )
        }

        cookieLoginPlatform?.let { targetPlatform ->
            WebViewCookieLoginDialog(
                platform = targetPlatform,
                onCookieCaptured = { cookie -> viewModel.onWebViewCookieSaved(targetPlatform, cookie) },
                onDismiss = { viewModel.closeCookieLogin() }
            )
        }

        UpdateDialog(
            state = updateState,
            onStartDownload = { release -> viewModel.startUpdateDownload(release) },
            onCancelDownload = { viewModel.cancelUpdateDownload() },
            onInstallApk = { apkPath -> viewModel.installDownloadedApk(context, apkPath) },
            onIgnoreVersion = { ver -> viewModel.ignoreUpdateVersion(ver) },
            onDismiss = { viewModel.dismissUpdateDialog() }
        )
    }
}
