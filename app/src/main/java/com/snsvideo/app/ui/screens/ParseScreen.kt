package com.snsvideo.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import android.content.Intent
import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.snsvideo.app.model.AppSettings
import com.snsvideo.app.model.HistoryItem
import com.snsvideo.app.model.Platform
import com.snsvideo.app.model.toSelectableAssets
import com.snsvideo.app.network.CookieUtils
import com.snsvideo.app.parser.UrlExtractor
import com.snsvideo.app.ui.ClipboardCandidate
import com.snsvideo.app.ui.MainViewModel
import com.snsvideo.app.ui.ParseUiState
import com.snsvideo.app.ui.components.MediaResultCard
import com.snsvideo.app.ui.components.PlatformPill

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ParseScreen(
    inputText: String,
    detectedPlatform: Platform?,
    clipboardCandidate: ClipboardCandidate?,
    parseState: ParseUiState,
    selectedStreamId: String?,
    selectedAssetIds: Set<String>,
    editableTitle: String,
    recentHistory: List<HistoryItem>,
    duplicateHistoryItem: HistoryItem?,
    batchParseProgress: String?,
    settings: AppSettings,
    isBootstrappingGuests: Boolean,
    viewModel: MainViewModel,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current

    Column(modifier = modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Column {
                    Text(
                        text = "SNS Video",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "多平台无水印视频解析",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            actions = {
                if (settings.isProxyEnabled) {
                    AssistChip(
                        onClick = onOpenSettings,
                        label = { Text("${settings.proxyType.label} 代理") },
                        leadingIcon = {
                            Icon(
                                Icons.Outlined.VpnKey,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            labelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        border = null,
                        modifier = Modifier.padding(end = 12.dp)
                    )
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface
            )
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Clipboard Auto-Detect Banner
            item {
                AnimatedVisibility(
                    visible = clipboardCandidate != null,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    clipboardCandidate?.let { candidate ->
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Link,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "检测到剪贴板包含 ${candidate.platform.displayName} 链接",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Text(
                                        text = candidate.url,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                TextButton(onClick = { viewModel.dismissClipboardCandidate() }) {
                                    Text("忽略")
                                }
                                Button(
                                    onClick = {
                                        focusManager.clearFocus()
                                        viewModel.applyClipboardCandidateAndParse()
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text("解析")
                                }
                            }
                        }
                    }
                }
            }

            // Supported platforms indicator row
            item {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(Platform.primaryPlatforms) { platform ->
                        val isActive = detectedPlatform == platform
                        val accent = Color(platform.colorHex)
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (isActive) accent.copy(alpha = 0.18f)
                            else MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.clip(RoundedCornerShape(999.dp))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(if (isActive) accent else accent.copy(alpha = 0.5f))
                                )
                                Text(
                                    text = platform.shortLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isActive) accent else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Hero Input Card (Cobalt minimalism + Seal rounded surface)
            item {
                ElevatedCard(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ),
                    elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = inputText,
                            onValueChange = { viewModel.onInputChanged(it) },
                            placeholder = {
                                Text("粘贴 X / 抖音 / 快手 / 微博 / B站 / 小红书 链接或分享口令…")
                            },
                            minLines = 3,
                            maxLines = 6,
                            shape = RoundedCornerShape(18.dp),
                            trailingIcon = {
                                if (inputText.isNotEmpty()) {
                                    IconButton(onClick = { viewModel.clearInput() }) {
                                        Icon(Icons.Outlined.Clear, contentDescription = "清空")
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    val pasted = clipboard.getText()?.text
                                    if (!pasted.isNullOrBlank()) {
                                        viewModel.onInputChanged(pasted)
                                    } else {
                                        viewModel.emitSnackbar("剪贴板为空")
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.height(48.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.ContentPaste,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("粘贴")
                            }

                            val detectedUrlsCount = UrlExtractor.extractAllUrls(inputText).distinct().size
                            Button(
                                onClick = {
                                    focusManager.clearFocus()
                                    if (detectedUrlsCount >= 2) {
                                        viewModel.startBatchParseAndDownload()
                                    } else {
                                        viewModel.startParse()
                                    }
                                },
                                enabled = parseState !is ParseUiState.Parsing && batchParseProgress == null,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    when {
                                        batchParseProgress != null -> "批量处理中…"
                                        parseState is ParseUiState.Parsing -> "解析中…"
                                        detectedUrlsCount >= 2 -> "批量解析下载 ($detectedUrlsCount)"
                                        else -> "开始解析"
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Batch Progress Card
            if (batchParseProgress != null) {
                item {
                    OutlinedCard(
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = batchParseProgress,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp))
                            )
                        }
                    }
                }
            }

            // Parsing Progress Card
            if (parseState is ParseUiState.Parsing) {
                item {
                    OutlinedCard(
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = parseState.step.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "${(parseState.step.progress * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            LinearProgressIndicator(
                                progress = { parseState.step.progress },
                                strokeCap = StrokeCap.Round,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp))
                            )
                        }
                    }
                }
            }

            // Error Diagnostic Card
            if (parseState is ParseUiState.Error) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = parseState.message,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                if (!parseState.hint.isNullOrBlank()) {
                                    Text(
                                        text = parseState.hint,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
                                    )
                                }
                                val targetPlatform = parseState.failedPlatform
                                if (targetPlatform != null && targetPlatform.supportsCookie) {
                                    val profile = CookieUtils.cookieProfileFor(targetPlatform)
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.padding(top = 4.dp)
                                    ) {
                                        if (targetPlatform != Platform.X_TWITTER) {
                                            FilledTonalButton(
                                                onClick = { viewModel.retryWithPublicApi() },
                                                shape = RoundedCornerShape(12.dp),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                            ) {
                                                Icon(
                                                    Icons.Outlined.AutoAwesome,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(Modifier.width(5.dp))
                                                Text("用公益 API 重试")
                                            }
                                        }
                                        FilledTonalButton(
                                            onClick = { viewModel.openCookieLogin(targetPlatform, autoRetryParse = true) },
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                        ) {
                                            Icon(
                                                Icons.AutoMirrored.Outlined.Login,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(5.dp))
                                            Text("网页登录获取 Cookie")
                                        }
                                        if (profile.supportsAutoGuest) {
                                            OutlinedButton(
                                                onClick = { viewModel.bootstrapGuestCookieForPlatform(targetPlatform, autoRetryParse = true) },
                                                enabled = !isBootstrappingGuests,
                                                shape = RoundedCornerShape(12.dp),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                            ) {
                                                Icon(
                                                    Icons.Outlined.Refresh,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(Modifier.width(5.dp))
                                                Text(if (isBootstrappingGuests) "获取中…" else "自动游客 Cookie 重试")
                                            }
                                        }
                                        if (targetPlatform == Platform.X_TWITTER) {
                                            OutlinedButton(
                                                onClick = onOpenSettings,
                                                shape = RoundedCornerShape(12.dp),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                            ) {
                                                Icon(
                                                    Icons.Outlined.VpnKey,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(Modifier.width(5.dp))
                                                Text("配置代理")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Parsed Result Card
            if (parseState is ParseUiState.Success) {
                item {
                    MediaResultCard(
                        media = parseState.media,
                        selectedStreamId = selectedStreamId,
                        selectedAssetIds = selectedAssetIds,
                        editableTitle = editableTitle,
                        duplicateHistoryItem = duplicateHistoryItem,
                        onOpenDuplicate = { dup ->
                            dup.savedUri?.let { uriStr ->
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(Uri.parse(uriStr), dup.mimeType)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                    )
                                }.onFailure {
                                    viewModel.emitSnackbar("无法直接打开文件，请前往相册查看")
                                }
                            }
                        },
                        onSelectStream = { viewModel.selectStream(it) },
                        onToggleAsset = { viewModel.toggleAssetSelection(it) },
                        onPreviewAssetAt = { idx ->
                            viewModel.openImagePreview(parseState.media.toSelectableAssets(), idx)
                        },
                        onSelectAllAssets = { viewModel.selectAllAssets(parseState.media) },
                        onInvertAssets = { viewModel.invertAssetSelection(parseState.media) },
                        onClearAssets = { viewModel.clearAssetSelection() },
                        onTitleChanged = { viewModel.updateEditableTitle(it) },
                        onDownloadStream = { viewModel.downloadSelectedStream(parseState.media) },
                        onDownloadSelectedAssets = { viewModel.downloadSelectedAssets(parseState.media) },
                        onDownloadAllAssets = { viewModel.downloadAllAssets(parseState.media) },
                        onDownloadGif = { asTrueGif -> viewModel.downloadGif(parseState.media, asTrueGif) },
                        onPreview = { viewModel.openPreview(parseState.media) },
                        onCopyDirectUrl = { url ->
                            clipboard.setText(AnnotatedString(url))
                            viewModel.emitSnackbar("已复制无水印直链")
                        },
                        onCopyCaption = {
                            clipboard.setText(AnnotatedString(parseState.media.title))
                            viewModel.emitSnackbar("已复制原帖文案")
                        },
                        onExtractAudio = { viewModel.extractAudioFromSelectedStream(parseState.media) },
                        onSelectBiliPage = { page -> viewModel.selectBiliPage(page) },
                        onDownloadAllBiliPages = { viewModel.downloadAllBiliPages(parseState.media) },
                        onSaveCover = { viewModel.downloadCover(parseState.media) }
                    )
                }
            }

            // Recent parsed items when idle
            if (parseState is ParseUiState.Idle && recentHistory.isNotEmpty()) {
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(top = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.History,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "最近解析",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                items(recentHistory.take(5), key = { "recent_${it.id}" }) { item ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .clickable { viewModel.reparseFromHistory(item.sourceUrl) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 72.dp, height = 50.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            ) {
                                if (!item.coverUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(context)
                                            .data(item.coverUrl)
                                            .crossfade(true)
                                            .apply { item.coverHeaders.forEach { (k, v) -> addHeader(k, v) } }
                                            .build(),
                                        contentDescription = item.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    PlatformPill(platform = item.platform)
                                    Text(
                                        text = item.author,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}
