package com.snsvideo.app

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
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
import com.snsvideo.app.model.toSelectableAssets
import com.snsvideo.app.ui.components.PlatformPill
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
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                media.streams.take(4).forEach { s ->
                                    FilterChip(
                                        selected = s.id == selectedStreamId,
                                        onClick = { onSelectStream(s.id) },
                                        label = { Text(s.label, maxLines = 1) },
                                        shape = RoundedCornerShape(10.dp)
                                    )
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
