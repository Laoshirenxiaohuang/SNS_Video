package com.snsvideo.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.GifBox
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MotionPhotosOn
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.snsvideo.app.model.AssetKind
import com.snsvideo.app.model.HistoryItem
import com.snsvideo.app.model.MediaAsset
import com.snsvideo.app.model.MediaPageItem
import com.snsvideo.app.model.MediaType
import com.snsvideo.app.model.ParsedMedia
import com.snsvideo.app.model.formatDuration
import com.snsvideo.app.model.formatFileSize
import com.snsvideo.app.model.toSelectableAssets

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MediaResultCard(
    media: ParsedMedia,
    selectedStreamId: String?,
    selectedAssetIds: Set<String>,
    editableTitle: String,
    duplicateHistoryItem: HistoryItem? = null,
    onOpenDuplicate: (HistoryItem) -> Unit = {},
    onSelectStream: (String) -> Unit,
    onToggleAsset: (String) -> Unit,
    onPreviewAssetAt: (Int) -> Unit = {},
    onSelectAllAssets: () -> Unit,
    onInvertAssets: () -> Unit,
    onClearAssets: () -> Unit,
    onTitleChanged: (String) -> Unit,
    onDownloadStream: () -> Unit,
    onDownloadSelectedAssets: () -> Unit,
    onDownloadAllAssets: () -> Unit,
    onDownloadGif: (Boolean) -> Unit,
    onPreview: () -> Unit,
    onCopyDirectUrl: (String) -> Unit,
    onCopyCaption: () -> Unit = {},
    onExtractAudio: () -> Unit = {},
    onSelectBiliPage: (MediaPageItem) -> Unit = {},
    onDownloadAllBiliPages: () -> Unit = {},
    onSaveCover: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val selectedStream = media.streams.firstOrNull { it.id == selectedStreamId }
        ?: media.streams.firstOrNull()
    val selectableAssets = remember(media) { media.toSelectableAssets() }
    val selectedCount = selectableAssets.count { it.id in selectedAssetIds }
    val isSingleGif = media.mediaType == MediaType.GIF && selectableAssets.size <= 1
    val isSingleLivePhoto = selectableAssets.size == 1 && selectableAssets[0].kind == AssetKind.LIVE_PHOTO
    val hasMultiGrid = selectableAssets.size > 1

    ElevatedCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 16:9 Thumbnail Header
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            ) {
                if (!media.coverUrl.isNullOrBlank()) {
                    val req = ImageRequest.Builder(context)
                        .data(media.coverUrl)
                        .crossfade(true)
                        .apply {
                            media.coverHeaders.forEach { (k, v) -> addHeader(k, v) }
                        }
                        .build()
                    AsyncImage(
                        model = req,
                        contentDescription = media.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f))
                            )
                        )
                )

                PlatformPill(
                    platform = media.platform,
                    onDarkOverlay = true,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp)
                )

                val badgeLabel = when {
                    isSingleLivePhoto -> "实况"
                    selectableAssets.any { it.kind == AssetKind.LIVE_PHOTO } ->
                        "含 ${selectableAssets.count { it.kind == AssetKind.LIVE_PHOTO }} 张实况"
                    isSingleGif -> "GIF 动图"
                    else -> media.mediaType.label
                }
                StatusTag(
                    text = badgeLabel,
                    containerColor = Color.Black.copy(alpha = 0.62f),
                    contentColor = Color.White,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                )

                Text(
                    text = "@${media.author}",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                )

                val durationLabel = formatDuration(media.durationMs)
                if (durationLabel.isNotBlank()) {
                    StatusTag(
                        text = durationLabel,
                        containerColor = Color.Black.copy(alpha = 0.72f),
                        contentColor = Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (duplicateHistoryItem != null && !duplicateHistoryItem.savedUri.isNullOrBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "已下载过此作品 · ${duplicateHistoryItem.qualityLabel}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            TextButton(
                                onClick = { onOpenDuplicate(duplicateHistoryItem) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("打开")
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = editableTitle,
                    onValueChange = onTitleChanged,
                    label = { Text("文件名 / 标题") },
                    singleLine = false,
                    maxLines = 3,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                // Bilibili multi-P episode selector
                if (media.pages.size > 1) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Outlined.PlaylistPlay,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "分 P 选集（共 ${media.pages.size} 集）",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            TextButton(
                                onClick = onDownloadAllBiliPages,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text("全部入队", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            media.pages.take(20).forEach { p ->
                                val isCurrent = media.title.contains("[P${p.index} ")
                                FilterChip(
                                    selected = isCurrent,
                                    onClick = { onSelectBiliPage(p) },
                                    label = {
                                        Text(
                                            text = "P${p.index} ${p.title}",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    shape = RoundedCornerShape(10.dp)
                                )
                            }
                        }
                    }
                }

                // Stream quality selector chips (for normal single video/audio or X GIF)
                if (media.streams.isNotEmpty() && !hasMultiGrid && !isSingleLivePhoto) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "选择画质 / 格式",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            media.streams.forEach { stream ->
                                val isSelected = stream.id == selectedStream?.id
                                FilterChip(
                                    selected = isSelected,
                                    onClick = { onSelectStream(stream.id) },
                                    label = {
                                        val sizeSuffix = stream.sizeBytes?.takeIf { it > 0 }
                                            ?.let { " · ${formatFileSize(it)}" }.orEmpty()
                                        Text(stream.label + sizeSuffix)
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = when {
                                                stream.isAudioOnly -> Icons.Outlined.AudioFile
                                                stream.isGif -> Icons.Outlined.GifBox
                                                stream.watermarkFree -> Icons.Outlined.Verified
                                                else -> Icons.Outlined.PlayArrow
                                            },
                                            contentDescription = null,
                                            modifier = Modifier.size(FilterChipDefaults.IconSize)
                                        )
                                    },
                                    shape = RoundedCornerShape(12.dp)
                                )
                            }
                        }
                    }
                }

                // Multi-select 3-column grid (images, Live Photos, mixed video+images, multi-videos)
                if (hasMultiGrid) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Collections,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "已选 $selectedCount / ${selectableAssets.size} 项",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                                TextButton(
                                    onClick = onSelectAllAssets,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                ) { Text("全选", style = MaterialTheme.typography.labelMedium) }
                                TextButton(
                                    onClick = onInvertAssets,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                ) { Text("反选", style = MaterialTheme.typography.labelMedium) }
                                TextButton(
                                    onClick = onClearAssets,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                ) { Text("清空", style = MaterialTheme.typography.labelMedium) }
                            }
                        }

                        val rows = selectableAssets.chunked(3)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            rows.forEachIndexed { rowIdx, rowItems ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    rowItems.forEachIndexed { colIdx, asset ->
                                        val flatIndex = rowIdx * 3 + colIdx
                                        SelectableAssetTile(
                                            asset = asset,
                                            isSelected = asset.id in selectedAssetIds,
                                            onPreview = { onPreviewAssetAt(flatIndex) },
                                            onToggle = { onToggleAsset(asset.id) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat(3 - rowItems.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onDownloadSelectedAssets,
                            enabled = selectedCount > 0,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1.25f)
                                .height(48.dp)
                        ) {
                            Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("保存已选 ($selectedCount)")
                        }
                        FilledTonalButton(
                            onClick = onDownloadAllAssets,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("全部保存 (${selectableAssets.size})")
                        }
                    }

                    // Audio-only extra chip if BGM exists alongside gallery
                    val audioStream = media.streams.firstOrNull { it.isAudioOnly }
                    if (audioStream != null) {
                        OutlinedButton(
                            onClick = {
                                onSelectStream(audioStream.id)
                                onDownloadStream()
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Outlined.AudioFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("同时保存背景音乐 (${audioStream.label})")
                        }
                    }
                } else if (isSingleLivePhoto) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onDownloadAllAssets,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1.4f)
                                .height(48.dp)
                        ) {
                            Icon(Icons.Outlined.MotionPhotosOn, contentDescription = null, modifier = Modifier.size(19.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("保存为实况照片")
                        }
                        FilledTonalButton(
                            onClick = onPreview,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(19.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("预览")
                        }
                    }
                } else if (isSingleGif) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { onDownloadGif(true) },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1.4f)
                                .height(48.dp)
                        ) {
                            Icon(Icons.Outlined.GifBox, contentDescription = null, modifier = Modifier.size(19.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("保存为真 GIF")
                        }
                        FilledTonalButton(
                            onClick = { onDownloadGif(false) },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("存为 MP4")
                        }
                    }
                    OutlinedButton(
                        onClick = onPreview,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("预览动图")
                    }
                } else if (media.streams.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onDownloadStream,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1.4f)
                                .height(48.dp)
                        ) {
                            Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(19.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (selectedStream?.isAudioOnly == true) "保存音频" else "下载到相册")
                        }
                        FilledTonalButton(
                            onClick = onPreview,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(19.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("预览")
                        }
                    }
                } else if (selectableAssets.isNotEmpty()) {
                    Button(
                        onClick = onDownloadAllAssets,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("保存到相册")
                    }
                }

                // Secondary utility actions
                val copyTarget = selectedStream?.url ?: media.images.firstOrNull()?.url
                val canExtractAudio = media.streams.any { !it.isAudioOnly } && media.streams.none { it.isAudioOnly }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!copyTarget.isNullOrBlank()) {
                        OutlinedButton(
                            onClick = { onCopyDirectUrl(copyTarget) },
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("复制直链", maxLines = 1)
                        }
                    }
                    if (media.title.isNotBlank()) {
                        OutlinedButton(
                            onClick = onCopyCaption,
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("复制文案", maxLines = 1)
                        }
                    }
                    if (canExtractAudio) {
                        OutlinedButton(
                            onClick = onExtractAudio,
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Outlined.AudioFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("提取音频", maxLines = 1)
                        }
                    }
                    if (!media.coverUrl.isNullOrBlank() && media.mediaType != MediaType.IMAGE_GALLERY) {
                        OutlinedButton(
                            onClick = onSaveCover,
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("保存封面", maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectableAssetTile(
    asset: MediaAsset,
    isSelected: Boolean,
    onPreview: () -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(14.dp)
    val borderColor = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent

    Box(
        modifier = modifier
            .aspectRatio(0.85f)
            .clip(shape)
            .border(width = if (isSelected) 2.5.dp else 0.dp, color = borderColor, shape = shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(onClick = onPreview)
    ) {
        if (!asset.thumbnailUrl.isNullOrBlank()) {
            val req = ImageRequest.Builder(context)
                .data(asset.thumbnailUrl)
                .crossfade(true)
                .apply { asset.thumbnailHeaders.forEach { (k, v) -> addHeader(k, v) } }
                .build()
            AsyncImage(
                model = req,
                contentDescription = asset.label,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        if (isSelected) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
            )
        }

        // Top-right selection badge with generous touch target
        Box(
            contentAlignment = Alignment.TopEnd,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(40.dp)
                .clickable(onClick = onToggle)
                .padding(6.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) Color.White else Color.Black.copy(alpha = 0.35f))
                    .border(
                        width = if (isSelected) 0.dp else 1.5.dp,
                        color = if (isSelected) Color.Transparent else Color.White,
                        shape = CircleShape
                    )
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "已选",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        // Bottom-left type badge
        val badgeColor = when (asset.kind) {
            AssetKind.LIVE_PHOTO -> MaterialTheme.colorScheme.primary.copy(alpha = 0.9f)
            AssetKind.GIF -> Color(0xFF0EA5E9).copy(alpha = 0.9f)
            AssetKind.VIDEO -> Color(0xFF7C3AED).copy(alpha = 0.9f)
            else -> Color.Black.copy(alpha = 0.62f)
        }
        Surface(
            color = badgeColor,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(6.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (asset.kind == AssetKind.LIVE_PHOTO) {
                    Icon(
                        imageVector = Icons.Outlined.MotionPhotosOn,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(11.dp)
                    )
                }
                Text(
                    text = asset.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White
                )
            }
        }
    }
}
