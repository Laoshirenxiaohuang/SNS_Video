package com.snsvideo.app.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.snsvideo.app.model.DownloadStatus
import com.snsvideo.app.model.DownloadTask
import com.snsvideo.app.model.HistoryItem
import com.snsvideo.app.model.Platform
import com.snsvideo.app.model.formatFileSize
import com.snsvideo.app.ui.MainViewModel
import com.snsvideo.app.ui.components.PlatformPill
import com.snsvideo.app.ui.components.StatusTag
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    downloads: List<DownloadTask>,
    history: List<HistoryItem>,
    filterPlatform: Platform?,
    searchQuery: String,
    viewModel: MainViewModel,
    onJumpToParse: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    val filteredHistory = history.filter { item ->
        val matchPlatform = filterPlatform == null || item.platform == filterPlatform
        val matchQuery = searchQuery.isBlank() ||
            item.title.contains(searchQuery, ignoreCase = true) ||
            item.author.contains(searchQuery, ignoreCase = true)
        matchPlatform && matchQuery
    }

    Column(modifier = modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Text(
                    text = "下载与历史",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            },
            actions = {
                if (downloads.isNotEmpty()) {
                    IconButton(onClick = { viewModel.clearFinishedDownloads() }) {
                        Icon(Icons.Outlined.DeleteSweep, contentDescription = "清理已结束任务")
                    }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface
            )
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Search box
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { viewModel.setHistoryQuery(it) },
                    placeholder = { Text("搜索标题或作者…") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { viewModel.setHistoryQuery("") }) {
                                Icon(Icons.Outlined.Close, contentDescription = "清除")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Platform Filter Row
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(
                            selected = filterPlatform == null,
                            onClick = { viewModel.setHistoryFilter(null) },
                            label = { Text("全部") },
                            shape = RoundedCornerShape(12.dp)
                        )
                    }
                    items(Platform.primaryPlatforms) { p ->
                        FilterChip(
                            selected = filterPlatform == p,
                            onClick = {
                                viewModel.setHistoryFilter(if (filterPlatform == p) null else p)
                            },
                            label = { Text(p.shortLabel) },
                            shape = RoundedCornerShape(12.dp)
                        )
                    }
                }
            }

            // Active / Recent Download Queue
            if (downloads.isNotEmpty()) {
                item {
                    Text(
                        text = "下载队列 (${downloads.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                items(downloads, key = { "task_${it.id}" }) { task ->
                    DownloadTaskCard(
                        task = task,
                        onCancel = { viewModel.cancelDownload(task.id) },
                        onRetry = { viewModel.retryDownload(task.id) },
                        onRemove = { viewModel.removeDownloadTask(task.id) },
                        onOpen = {
                            task.savedUri?.let { openMediaUri(context, it, task.mimeType, viewModel) }
                        }
                    )
                }
            }

            // History Section
            item {
                Text(
                    text = "历史记录 (${filteredHistory.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            if (filteredHistory.isEmpty() && downloads.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 56.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Inbox,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(56.dp)
                        )
                        Text(
                            text = "暂无下载或解析记录",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(filteredHistory, key = { "hist_${it.id}" }) { item ->
                    HistoryItemCard(
                        item = item,
                        onClick = {
                            if (item.downloaded && !item.savedUri.isNullOrBlank()) {
                                openMediaUri(context, item.savedUri, item.mimeType, viewModel)
                            } else {
                                viewModel.reparseFromHistory(item.sourceUrl)
                                onJumpToParse()
                            }
                        },
                        onCopyLink = {
                            clipboard.setText(AnnotatedString(item.sourceUrl))
                            viewModel.emitSnackbar("已复制原始链接")
                        },
                        onShare = {
                            shareHistoryItem(context, item)
                        },
                        onDelete = { viewModel.deleteHistoryItem(item.id) }
                    )
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun DownloadTaskCard(
    task: DownloadTask,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onRemove: () -> Unit,
    onOpen: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(enabled = task.status == DownloadStatus.COMPLETED, onClick = onOpen)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    PlatformPill(platform = task.platform)
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                when (task.status) {
                    DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> {
                        IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Outlined.Close, contentDescription = "取消", modifier = Modifier.size(18.dp))
                        }
                    }
                    DownloadStatus.FAILED, DownloadStatus.CANCELLED -> {
                        Row {
                            IconButton(onClick = onRetry, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Outlined.Refresh, contentDescription = "重试", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "移除", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    DownloadStatus.COMPLETED -> {
                        IconButton(onClick = onOpen, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Outlined.FolderOpen, contentDescription = "打开", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            if (task.status == DownloadStatus.DOWNLOADING || task.status == DownloadStatus.QUEUED) {
                if (task.progress > 0f) {
                    LinearProgressIndicator(
                        progress = { task.progress },
                        strokeCap = StrokeCap.Round,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp))
                    )
                } else {
                    LinearProgressIndicator(
                        strokeCap = StrokeCap.Round,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp))
                    )
                }
            }

            val statusText = when (task.status) {
                DownloadStatus.QUEUED -> "等待下载…"
                DownloadStatus.DOWNLOADING -> {
                    when {
                        !task.currentItemStatus.isNullOrBlank() -> task.currentItemStatus!!
                        task.isBatch -> "正在批量保存 ${task.batchCompletedCount}/${task.batchAssets.size} 项"
                        task.isGallery -> "正在保存图集 ${task.galleryCompletedCount}/${task.galleryImages.size} 张"
                        else -> {
                            val dl = formatFileSize(task.downloadedBytes)
                            val total = if (task.totalBytes > 0) " / ${formatFileSize(task.totalBytes)}" else ""
                            val speed = if (task.speedBytesPerSec > 0) " · ${formatFileSize(task.speedBytesPerSec)}/s" else ""
                            "$dl$total$speed"
                        }
                    }
                }
                DownloadStatus.COMPLETED -> "已保存：${task.savedDisplayPath ?: "相册"} (${formatFileSize(task.downloadedBytes)})"
                DownloadStatus.FAILED -> "失败：${task.errorMessage ?: "未知错误"}"
                DownloadStatus.CANCELLED -> "已取消"
            }
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = if (task.status == DownloadStatus.FAILED) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun HistoryItemCard(
    item: HistoryItem,
    onClick: () -> Unit,
    onCopyLink: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val timeText = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(item.timestamp))

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(width = 86.dp, height = 60.dp)
                    .clip(RoundedCornerShape(12.dp))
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
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PlatformPill(platform = item.platform)
                    if (item.downloaded) {
                        StatusTag(
                            text = "已保存",
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    if (item.qualityLabel.isNotBlank()) {
                        Text(
                            text = item.qualityLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = buildString {
                        append(timeText)
                        if (item.sizeBytes > 0) {
                            append(" · ")
                            append(formatFileSize(item.sizeBytes))
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Column(horizontalAlignment = Alignment.End) {
                Row {
                    IconButton(onClick = onCopyLink, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = "复制链接", modifier = Modifier.size(17.dp))
                    }
                    IconButton(onClick = onShare, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.Share, contentDescription = "分享", modifier = Modifier.size(17.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "删除", modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
    }
}

private fun openMediaUri(context: Context, uriString: String, mimeType: String, viewModel: MainViewModel) {
    try {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(uriString), mimeType.ifBlank { "video/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "选择打开方式"))
    } catch (_: Exception) {
        viewModel.emitSnackbar("未找到可打开此文件的应用")
    }
}

private fun shareHistoryItem(context: Context, item: HistoryItem) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        if (item.downloaded && !item.savedUri.isNullOrBlank()) {
            type = item.mimeType.ifBlank { "video/*" }
            putExtra(Intent.EXTRA_STREAM, Uri.parse(item.savedUri))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "${item.title}\n${item.sourceUrl}")
        }
    }
    context.startActivity(Intent.createChooser(intent, "分享内容"))
}
