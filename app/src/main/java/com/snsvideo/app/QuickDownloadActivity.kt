package com.snsvideo.app

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.snsvideo.app.model.AppSettings
import com.snsvideo.app.model.AssetKind
import com.snsvideo.app.model.MediaType
import com.snsvideo.app.model.ParsedMedia
import com.snsvideo.app.model.formatFileSize
import com.snsvideo.app.model.toSelectableAssets
import com.snsvideo.app.ui.components.PlatformPill
import com.snsvideo.app.ui.components.StatusTag
import com.snsvideo.app.ui.theme.SnsVideoTheme
import kotlinx.coroutines.flow.first

class QuickDownloadActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sharedText = if (intent?.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
        } else {
            ""
        }

        if (sharedText.isBlank()) {
            finish()
            return
        }

        val app = application as SnsVideoApplication

        setContent {
            var settings by remember { mutableStateOf(AppSettings()) }
            var progressMsg by remember { mutableStateOf("正在解析分享链接…") }
            var progressPct by remember { mutableStateOf(0.15f) }
            var parsedMedia by remember { mutableStateOf<ParsedMedia?>(null) }
            var errorText by remember { mutableStateOf<String?>(null) }
            var selectedStreamId by remember { mutableStateOf<String?>(null) }

            LaunchedEffect(sharedText) {
                settings = app.settingsRepository.settingsFlow.first()
                try {
                    val result = app.parseEngine.parseFromInput(sharedText, settings) { step ->
                        progressMsg = step.message
                        progressPct = step.progress
                    }
                    parsedMedia = result
                    selectedStreamId = result.streams.firstOrNull { !it.isAudioOnly }?.id
                        ?: result.streams.firstOrNull()?.id
                } catch (e: Exception) {
                    errorText = e.message ?: "解析失败"
                }
            }

            SnsVideoTheme(settings = settings) {
                QuickDownloadSheet(
                    progressMsg = progressMsg,
                    progressPct = progressPct,
                    media = parsedMedia,
                    errorText = errorText,
                    selectedStreamId = selectedStreamId,
                    onSelectStream = { selectedStreamId = it },
                    onOpenFullApp = {
                        val mainIntent = Intent(this, MainActivity::class.java).apply {
                            action = Intent.ACTION_SEND
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, sharedText)
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        }
                        startActivity(mainIntent)
                        finish()
                    },
                    onQuickDownload = { media ->
                        val assets = media.toSelectableAssets()
                        when {
                            assets.size > 1 -> {
                                app.videoDownloader.enqueueBatchAssets(media, assets, media.title, settings)
                                toast("已后台开始保存全部 ${assets.size} 项")
                            }
                            assets.size == 1 && assets[0].kind == AssetKind.LIVE_PHOTO -> {
                                app.videoDownloader.enqueueBatchAssets(media, assets, media.title, settings)
                                toast("已后台开始合成并保存实况照片")
                            }
                            media.mediaType == MediaType.GIF -> {
                                val stream = media.streams.firstOrNull { it.id == selectedStreamId }
                                    ?: media.streams.firstOrNull { it.isGif }
                                    ?: media.streams.firstOrNull()
                                if (stream != null) {
                                    app.videoDownloader.enqueueGifStream(media, stream, media.title, true, settings)
                                    toast("已后台开始编码真 GIF")
                                }
                            }
                            else -> {
                                val stream = media.streams.firstOrNull { it.id == selectedStreamId }
                                    ?: media.streams.firstOrNull()
                                if (stream != null) {
                                    app.videoDownloader.enqueueStream(media, stream, media.title, settings)
                                    toast("已加入后台下载队列：${stream.quality}")
                                } else if (assets.isNotEmpty()) {
                                    app.videoDownloader.enqueueBatchAssets(media, assets, media.title, settings)
                                    toast("已加入后台保存队列")
                                }
                            }
                        }
                        finish()
                    },
                    onDismiss = { finish() }
                )
            }
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickDownloadSheet(
    progressMsg: String,
    progressPct: Float,
    media: ParsedMedia?,
    errorText: String?,
    selectedStreamId: String?,
    onSelectStream: (String) -> Unit,
    onOpenFullApp: () -> Unit,
    onQuickDownload: (ParsedMedia) -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onDismiss
            ),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = {}
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "SNS Video 快捷保存",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.Close, contentDescription = "关闭")
                    }
                }

                when {
                    errorText != null -> {
                        Text(
                            text = errorText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            FilledTonalButton(
                                onClick = onOpenFullApp,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("在主界面处理")
                            }
                            TextButton(onClick = onDismiss) { Text("关闭") }
                        }
                    }

                    media == null -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                            Text(progressMsg, style = MaterialTheme.typography.bodyMedium)
                        }
                        LinearProgressIndicator(
                            progress = { progressPct },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp))
                        )
                    }

                    else -> {
                        val assets = remember(media) { media.toSelectableAssets() }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 92.dp, height = 68.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            ) {
                                if (!media.coverUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current)
                                            .data(media.coverUrl)
                                            .apply { media.coverHeaders.forEach { (k, v) -> addHeader(k, v) } }
                                            .build(),
                                        contentDescription = media.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                PlatformPill(platform = media.platform)
                                Text(
                                    text = media.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (assets.size <= 1 && media.streams.isNotEmpty() && media.mediaType != MediaType.GIF) {
                            val selectedStream = media.streams.firstOrNull { it.id == selectedStreamId }
                                ?: media.streams.first()
                            val canExpandPicker = media.streams.size > 1
                            var streamPickerExpanded by remember(media.id) { mutableStateOf(false) }
                            val chevronRotation by animateFloatAsState(
                                targetValue = if (streamPickerExpanded) 180f else 0f,
                                label = "quickStreamChevron"
                            )

                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable(enabled = canExpandPicker) {
                                                streamPickerExpanded = !streamPickerExpanded
                                            }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(
                                                text = "画质：${selectedStream.label}",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            if (canExpandPicker) {
                                                StatusTag(
                                                    text = "共 ${media.streams.size} 项",
                                                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                                )
                                            }
                                        }
                                        if (canExpandPicker) {
                                            Icon(
                                                imageVector = Icons.Outlined.ExpandMore,
                                                contentDescription = if (streamPickerExpanded) "收起" else "展开",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier
                                                    .size(20.dp)
                                                    .rotate(chevronRotation)
                                            )
                                        }
                                    }

                                    AnimatedVisibility(
                                        visible = streamPickerExpanded && canExpandPicker,
                                        enter = expandVertically() + fadeIn(),
                                        exit = shrinkVertically() + fadeOut()
                                    ) {
                                        Column {
                                            HorizontalDivider(
                                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                            )
                                            FlowRow(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(max = 180.dp)
                                                    .verticalScroll(rememberScrollState())
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                media.streams.forEach { s ->
                                                    val suffix = when {
                                                        s.sizeBytes != null && s.sizeBytes > 0L ->
                                                            " · ${formatFileSize(s.sizeBytes)}"
                                                        s.bitrate > 0L ->
                                                            " · ${s.bitrate / 1000} kbps"
                                                        else -> ""
                                                    }
                                                    FilterChip(
                                                        selected = s.id == selectedStream.id,
                                                        onClick = { onSelectStream(s.id) },
                                                        label = { Text(s.label + suffix, maxLines = 1) },
                                                        shape = RoundedCornerShape(10.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        val primaryLabel = when {
                            assets.size > 1 -> "保存全部 ${assets.size} 项"
                            assets.size == 1 && assets[0].kind == AssetKind.LIVE_PHOTO -> "保存为实况照片"
                            media.mediaType == MediaType.GIF -> "保存为真 GIF"
                            else -> "立即下载到相册"
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = { onQuickDownload(media) },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1.35f)
                                    .height(48.dp)
                            ) {
                                Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(primaryLabel)
                            }
                            FilledTonalButton(
                                onClick = onOpenFullApp,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(0.85f)
                                    .height(48.dp)
                            ) {
                                Text("更多选项")
                            }
                        }
                    }
                }
            }
        }
    }
}
