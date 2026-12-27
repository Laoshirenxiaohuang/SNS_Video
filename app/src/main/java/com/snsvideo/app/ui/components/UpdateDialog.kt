package com.snsvideo.app.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.snsvideo.app.BuildConfig
import com.snsvideo.app.model.formatFileSize
import com.snsvideo.app.update.ReleaseInfo
import com.snsvideo.app.update.UpdateState

@Composable
fun UpdateDialog(
    state: UpdateState,
    onStartDownload: (ReleaseInfo) -> Unit,
    onCancelDownload: () -> Unit,
    onInstallApk: (String) -> Unit,
    onIgnoreVersion: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current

    when (state) {
        UpdateState.Idle, UpdateState.Checking -> Unit

        is UpdateState.Available -> {
            val release = state.release
            AlertDialog(
                onDismissRequest = onDismiss,
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "发现新版本 ${release.tagName}",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        val sizePart = if (release.apkSizeBytes > 0L) {
                            " · ${formatFileSize(release.apkSizeBytes)}"
                        } else ""
                        Text(
                            text = "当前版本 v${BuildConfig.VERSION_NAME}$sizePart",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = release.changelog.ifBlank { "性能优化与问题修复。" },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { onStartDownload(release) },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("立即更新")
                    }
                },
                dismissButton = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { onIgnoreVersion(release.versionName) }) {
                            Text("忽略此版本")
                        }
                        Spacer(Modifier.width(4.dp))
                        TextButton(onClick = onDismiss) {
                            Text("稍后")
                        }
                    }
                }
            )
        }

        is UpdateState.Downloading -> {
            val progress = if (state.totalBytes > 0L) {
                (state.downloadedBytes.toFloat() / state.totalBytes.toFloat()).coerceIn(0f, 1f)
            } else -1f
            AlertDialog(
                onDismissRequest = {},
                title = {
                    Text(
                        text = "正在下载 ${state.release.tagName}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (progress >= 0f) {
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            val sizeText = if (state.totalBytes > 0L) {
                                "${formatFileSize(state.downloadedBytes)} / ${formatFileSize(state.totalBytes)}"
                            } else {
                                formatFileSize(state.downloadedBytes)
                            }
                            Text(
                                text = sizeText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val speedText = if (state.speedBytesPerSec > 0L) {
                                "${formatFileSize(state.speedBytesPerSec)}/s"
                            } else if (progress >= 0f) {
                                "${(progress * 100).toInt()}%"
                            } else ""
                            Text(
                                text = speedText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            text = "如直连较慢会自动切换国内加速镜像重试。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = onCancelDownload) {
                        Text("取消")
                    }
                }
            )
        }

        is UpdateState.ReadyToInstall -> {
            LaunchedEffect(state.apkPath) {
                onInstallApk(state.apkPath)
            }
            AlertDialog(
                onDismissRequest = onDismiss,
                title = {
                    Text(
                        text = "${state.release.tagName} 下载完成",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Text(
                        text = if (state.needsPermissionHint) {
                            "请在系统设置中允许 SNS Video 安装未知应用，返回后点击「立即安装」。"
                        } else {
                            "安装包已准备就绪。若系统未自动弹出安装界面，请点击「立即安装」。"
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                confirmButton = {
                    Button(
                        onClick = { onInstallApk(state.apkPath) },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("立即安装")
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) {
                        Text("关闭")
                    }
                }
            )
        }

        is UpdateState.Error -> {
            val release = state.release
            AlertDialog(
                onDismissRequest = onDismiss,
                title = {
                    Text(
                        text = "更新下载失败",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                confirmButton = {
                    if (release != null) {
                        Button(
                            onClick = { onStartDownload(release) },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("重试")
                        }
                    } else {
                        TextButton(onClick = onDismiss) { Text("确定") }
                    }
                },
                dismissButton = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (release != null && release.htmlUrl.isNotBlank()) {
                            TextButton(onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(release.htmlUrl))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            }) {
                                Text("浏览器下载")
                            }
                        }
                        TextButton(onClick = onDismiss) {
                            Text("关闭")
                        }
                    }
                }
            )
        }
    }
}
