package com.snsvideo.app.ui.screens

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.outlined.Api
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Cookie
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GifBox
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MotionPhotosOn
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.snsvideo.app.BuildConfig
import com.snsvideo.app.media.MotionPhotoMuxer
import com.snsvideo.app.model.AccentPalette
import com.snsvideo.app.model.AppSettings
import com.snsvideo.app.model.LivePhotoBrandProfile
import com.snsvideo.app.model.Platform
import com.snsvideo.app.model.ProxyType
import com.snsvideo.app.model.ThemeMode
import com.snsvideo.app.network.CookieStatus
import com.snsvideo.app.network.CookieUtils
import com.snsvideo.app.ui.MainViewModel
import com.snsvideo.app.ui.components.PlatformPill
import com.snsvideo.app.ui.components.StatusTag
import com.snsvideo.app.update.AppUpdater
import com.snsvideo.app.update.UpdateState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    isBootstrappingGuests: Boolean,
    updateState: UpdateState,
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val clipboardManager = LocalClipboardManager.current
    var showProxyDialog by remember { mutableStateOf(false) }
    var showCookieDialog by remember { mutableStateOf(false) }
    var showApiDialog by remember { mutableStateOf(false) }
    var showMirrorDialog by remember { mutableStateOf(false) }
    var showTemplateDialog by remember { mutableStateOf(false) }
    var showLivePhotoProfileDialog by remember { mutableStateOf(false) }
    var showClearHistoryDialog by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Text(
                    text = "设置",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface
            )
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Appearance Group
            item {
                PreferenceGroup(title = "外观与主题") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("主题模式", style = MaterialTheme.typography.titleSmall)
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            ThemeMode.entries.forEachIndexed { idx, mode ->
                                SegmentedButton(
                                    selected = settings.themeMode == mode,
                                    onClick = { viewModel.setThemeMode(mode) },
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = idx,
                                        count = ThemeMode.entries.size
                                    )
                                ) {
                                    Text(mode.label, maxLines = 1)
                                }
                            }
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)

                    // Palette swatches
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Outlined.Palette,
                                contentDescription = null,
                                modifier = Modifier.size(19.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text("配色方案", style = MaterialTheme.typography.titleSmall)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            AccentPalette.entries.forEach { palette ->
                                val selected = !settings.dynamicColor && settings.accentPalette == palette
                                val color = Color(palette.seedHex)
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            viewModel.setDynamicColor(false)
                                            viewModel.setAccentPalette(palette)
                                        }
                                        .padding(8.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(color)
                                            .then(
                                                if (selected) Modifier.border(
                                                    3.dp,
                                                    MaterialTheme.colorScheme.onSurface,
                                                    CircleShape
                                                ) else Modifier
                                            )
                                    ) {
                                        if (selected) {
                                            Icon(
                                                Icons.Outlined.Check,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = palette.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                        SwitchPreferenceRow(
                            title = "Material You 动态取色",
                            subtitle = "跟随系统壁纸自动生成主题色",
                            checked = settings.dynamicColor,
                            onCheckedChange = { viewModel.setDynamicColor(it) }
                        )
                    }

                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    SwitchPreferenceRow(
                        title = "AMOLED 纯黑深色",
                        subtitle = "深色模式下使用纯黑背景以节省电量",
                        checked = settings.amoledDark,
                        onCheckedChange = { viewModel.setAmoledDark(it) }
                    )
                }
            }

            // Parser & Network Group
            item {
                PreferenceGroup(title = "解析与网络") {
                    SwitchPreferenceRow(
                        icon = Icons.Outlined.ContentPaste,
                        title = "自动识别剪贴板链接",
                        subtitle = "返回应用时提示一键解析已复制的平台分享链接",
                        checked = settings.autoDetectClipboard,
                        onCheckedChange = { viewModel.setAutoDetectClipboard(it) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    SwitchPreferenceRow(
                        icon = Icons.Outlined.Verified,
                        title = "优先提取无水印源",
                        subtitle = "抖音/快手/小红书等平台自动去除水印参数",
                        checked = settings.preferNoWatermark,
                        onCheckedChange = { viewModel.setPreferNoWatermark(it) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    SwitchPreferenceRow(
                        icon = Icons.Outlined.AutoAwesome,
                        title = "内置公益 API 自动兜底",
                        subtitle = "原生解析受风控时自动调用 api.bugpk.com 公益接口，免 Cookie",
                        checked = settings.enablePublicApiFallback,
                        onCheckedChange = { viewModel.setEnablePublicApiFallback(it) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    SwitchPreferenceRow(
                        icon = Icons.Outlined.Api,
                        title = "优先使用公益 API 解析",
                        subtitle = "跳过本地直连，优先走公益接口（适合抖音/快手/小红书）",
                        checked = settings.preferPublicApi,
                        onCheckedChange = { viewModel.setPreferPublicApi(it) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    ClickPreferenceRow(
                        icon = Icons.Outlined.VpnKey,
                        title = "代理配置",
                        subtitle = if (settings.isProxyEnabled) {
                            "${settings.proxyType.label} · ${settings.proxyHost}:${settings.proxyPort}"
                        } else {
                            "直连（解析 X / Twitter 建议开启代理）"
                        },
                        onClick = { showProxyDialog = true }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    ClickPreferenceRow(
                        icon = Icons.Outlined.Cookie,
                        title = "平台 Cookie 配置（支持免登录自动获取）",
                        subtitle = run {
                            val configured = settings.cookies.count { it.value.isNotBlank() }
                            if (configured > 0) "已配置 $configured 个平台 Cookie（点击一键管理或网页登录）"
                            else "点击进入：一键自动配置游客 Cookie 或应用内网页登录提取"
                        },
                        onClick = { showCookieDialog = true }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    ClickPreferenceRow(
                        icon = Icons.Outlined.Api,
                        title = "自定义备用解析 API",
                        subtitle = settings.customFallbackApiUrl.ifBlank { "可选：支持 GET {url} 模板或 Cobalt POST 接口" },
                        onClick = { showApiDialog = true }
                    )
                }
            }

            // Downloads Group
            item {
                PreferenceGroup(title = "下载管理") {
                    ClickPreferenceRow(
                        icon = Icons.Outlined.Folder,
                        title = "默认保存目录",
                        subtitle = "Movies/SNS_Video · Pictures/SNS_Video · Music/SNS_Video",
                        onClick = { viewModel.emitSnackbar("媒体文件将通过 MediaStore 自动写入系统相册") }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    SwitchPreferenceRow(
                        icon = Icons.Outlined.MotionPhotosOn,
                        title = "实况视频合成为相册实况",
                        subtitle = "按 OPPO / 小米 / vivo 专属 EXIF + XMP 协议封装单文件实况照片",
                        checked = settings.saveLivePhotoAsMotionPhoto,
                        onCheckedChange = { viewModel.setSaveLivePhotoAsMotionPhoto(it) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    ClickPreferenceRow(
                        icon = Icons.Outlined.MotionPhotosOn,
                        title = "实况照片机型兼容模式",
                        subtitle = if (settings.livePhotoBrandProfile == LivePhotoBrandProfile.AUTO) {
                            val detected = MotionPhotoMuxer.resolveEffectiveProfile(LivePhotoBrandProfile.AUTO)
                            "自动识别本机（当前：${detected.label}）"
                        } else {
                            "${settings.livePhotoBrandProfile.label} · ${settings.livePhotoBrandProfile.subtitle}"
                        },
                        onClick = { showLivePhotoProfileDialog = true }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    SwitchPreferenceRow(
                        title = "实况照片直存 DCIM/Camera",
                        subtitle = "提升 OPPO / vivo / 小米原生相册的实况自动识别率",
                        checked = settings.livePhotoSaveToCameraDir,
                        onCheckedChange = { viewModel.setLivePhotoSaveToCameraDir(it) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    SwitchPreferenceRow(
                        title = "vivo 旧版 OriginOS 双文件兼容",
                        subtitle = "在 vivo 机型额外保存同名 .mp4，兼容早期双文件版相册配对",
                        checked = settings.vivoLegacyDualFileMode,
                        onCheckedChange = { viewModel.setVivoLegacyDualFileMode(it) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    SwitchPreferenceRow(
                        title = "实况同时另存独立 MP4",
                        subtitle = "若旧机型相册不识别实况照片，可额外保留一份视频原件",
                        checked = settings.alsoSaveLivePhotoVideo,
                        onCheckedChange = { viewModel.setAlsoSaveLivePhotoVideo(it) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    SwitchPreferenceRow(
                        icon = Icons.Outlined.GifBox,
                        title = "X 平台 GIF 转为真 GIF 动图",
                        subtitle = "本地纯 Kotlin GIF89a 编码保存，含抖动优化渐变画质",
                        checked = settings.saveXAnimatedGifAsGif,
                        onCheckedChange = { viewModel.setSaveXAnimatedGifAsGif(it) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    SwitchPreferenceRow(
                        title = "GIF 微信表情体积优化（< 5 MB）",
                        subtitle = "自动降级分辨率与帧率，确保可直接添加为微信表情包",
                        checked = settings.gifWechatOptimize,
                        onCheckedChange = { viewModel.setGifWechatOptimize(it) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    SwitchPreferenceRow(
                        title = "按平台自动分子目录保存",
                        subtitle = "如 Pictures/SNS_Video/小红书、Movies/SNS_Video/抖音",
                        checked = settings.organizeByPlatformFolder,
                        onCheckedChange = { viewModel.setOrganizeByPlatformFolder(it) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    ClickPreferenceRow(
                        icon = Icons.Outlined.Edit,
                        title = "自定义文件命名模板",
                        subtitle = "当前：${settings.filenameTemplate}（支持 {title}/{author}/{platform}/{date}/{id}）",
                        onClick = { showTemplateDialog = true }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("最大并发下载数", style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            listOf(1, 2, 3).forEach { count ->
                                FilterChip(
                                    selected = settings.maxConcurrentDownloads == count,
                                    onClick = { viewModel.setMaxConcurrentDownloads(count) },
                                    label = { Text("$count 个任务") },
                                    shape = RoundedCornerShape(12.dp)
                                )
                            }
                        }
                    }
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    ClickPreferenceRow(
                        icon = Icons.Outlined.DeleteForever,
                        title = "清空解析历史",
                        subtitle = "不会删除已保存到相册的媒体文件",
                        onClick = { showClearHistoryDialog = true }
                    )
                }
            }

            // Updates & About Group
            item {
                val repoUrl = "https://github.com/${BuildConfig.GITHUB_OWNER}/${BuildConfig.GITHUB_REPO}"
                PreferenceGroup(title = "更新与关于") {
                    ClickPreferenceRow(
                        icon = Icons.Outlined.SystemUpdate,
                        title = "检查更新",
                        subtitle = if (updateState is UpdateState.Checking) {
                            "正在检查 GitHub 最新版本…"
                        } else {
                            "当前版本 v${BuildConfig.VERSION_NAME} · 点击检查 GitHub Releases"
                        },
                        onClick = { viewModel.checkForUpdates(manual = true) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    SwitchPreferenceRow(
                        title = "启动时自动检查更新",
                        subtitle = "每 12 小时静默检查一次新版本并弹窗提醒",
                        checked = settings.autoCheckUpdate,
                        onCheckedChange = { viewModel.setAutoCheckUpdate(it) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    ClickPreferenceRow(
                        icon = Icons.Outlined.Speed,
                        title = "GitHub 下载加速镜像",
                        subtitle = settings.githubMirrorPrefix.ifBlank {
                            "自动默认（直连优先，失败自动回退 gh-proxy / ghfast）"
                        },
                        onClick = { showMirrorDialog = true }
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.5.dp)
                    ClickPreferenceRow(
                        icon = Icons.Outlined.Info,
                        title = "SNS Video v${BuildConfig.VERSION_NAME}",
                        subtitle = "GitHub: ${BuildConfig.GITHUB_OWNER}/${BuildConfig.GITHUB_REPO}\n支持 X、抖音、快手、微博、B站、小红书（点击复制仓库地址）",
                        onClick = {
                            clipboardManager.setText(AnnotatedString(repoUrl))
                            viewModel.emitSnackbar("已复制仓库地址：$repoUrl")
                        }
                    )
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    if (showProxyDialog) {
        ProxyConfigDialog(
            settings = settings,
            onDismiss = { showProxyDialog = false },
            onSave = { type, host, port ->
                viewModel.setProxy(type, host, port)
                showProxyDialog = false
            }
        )
    }

    if (showCookieDialog) {
        CookieConfigDialog(
            cookies = settings.cookies,
            isBootstrappingGuests = isBootstrappingGuests,
            onDismiss = { showCookieDialog = false },
            onBootstrapAllGuests = { viewModel.bootstrapAllGuestCookies() },
            onOpenWebLogin = { platform ->
                showCookieDialog = false
                viewModel.openCookieLogin(platform)
            },
            onSave = { platform, value ->
                viewModel.setCookie(platform, value)
            },
            onClear = { platform ->
                viewModel.clearCookie(platform)
            }
        )
    }

    if (showApiDialog) {
        FallbackApiDialog(
            currentUrl = settings.customFallbackApiUrl,
            onDismiss = { showApiDialog = false },
            onSave = { url ->
                viewModel.setCustomFallbackApiUrl(url)
                showApiDialog = false
            }
        )
    }

    if (showMirrorDialog) {
        GithubMirrorDialog(
            currentPrefix = settings.githubMirrorPrefix,
            onDismiss = { showMirrorDialog = false },
            onSave = { prefix ->
                viewModel.setGithubMirrorPrefix(prefix)
                showMirrorDialog = false
            }
        )
    }

    if (showTemplateDialog) {
        FilenameTemplateDialog(
            currentTemplate = settings.filenameTemplate,
            onDismiss = { showTemplateDialog = false },
            onSave = { tpl ->
                viewModel.setFilenameTemplate(tpl)
                showTemplateDialog = false
            }
        )
    }

    if (showLivePhotoProfileDialog) {
        LivePhotoProfileDialog(
            selected = settings.livePhotoBrandProfile,
            onDismiss = { showLivePhotoProfileDialog = false },
            onSelect = { profile ->
                viewModel.setLivePhotoBrandProfile(profile)
                showLivePhotoProfileDialog = false
            }
        )
    }

    if (showClearHistoryDialog) {
        AlertDialog(
            onDismissRequest = { showClearHistoryDialog = false },
            title = { Text("确认清空历史？") },
            text = { Text("将清除所有解析与下载历史记录，但已保存到手机相册的视频和图片不会被删除。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearHistory()
                        showClearHistoryDialog = false
                    }
                ) {
                    Text("清空")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryDialog = false }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun PreferenceGroup(
    title: String,
    content: @Composable () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 6.dp)
        )
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
    }
}

@Composable
private fun SwitchPreferenceRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    icon: ImageVector? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun ClickPreferenceRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProxyConfigDialog(
    settings: AppSettings,
    onDismiss: () -> Unit,
    onSave: (ProxyType, String, Int) -> Unit
) {
    var selectedType by remember { mutableStateOf(settings.proxyType) }
    var host by remember { mutableStateOf(settings.proxyHost) }
    var portText by remember { mutableStateOf(settings.proxyPort.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("代理配置") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    ProxyType.entries.forEachIndexed { idx, type ->
                        SegmentedButton(
                            selected = selectedType == type,
                            onClick = { selectedType = type },
                            shape = SegmentedButtonDefaults.itemShape(idx, ProxyType.entries.size)
                        ) {
                            Text(type.label)
                        }
                    }
                }
                if (selectedType != ProxyType.NONE) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it },
                        label = { Text("主机地址") },
                        placeholder = { Text("127.0.0.1") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("端口") },
                        placeholder = { Text("7890") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Text(
                        text = "当前为直连模式。若需要解析 X / Twitter 等海外平台，请切换到 HTTP 或 SOCKS5 代理。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val port = portText.toIntOrNull()?.coerceIn(1, 65535) ?: 7890
                onSave(selectedType, host.trim(), port)
            }) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun CookieConfigDialog(
    cookies: Map<String, String>,
    isBootstrappingGuests: Boolean,
    onDismiss: () -> Unit,
    onBootstrapAllGuests: () -> Unit,
    onOpenWebLogin: (Platform) -> Unit,
    onSave: (Platform, String) -> Unit,
    onClear: (Platform) -> Unit
) {
    var editingPlatform by remember { mutableStateOf<Platform?>(null) }
    var cookieDraft by remember(editingPlatform) {
        mutableStateOf(editingPlatform?.let { cookies[it.name].orEmpty() }.orEmpty())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("平台 Cookie 一键配置") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "无需电脑 F12：可一键自动配置游客 Cookie（免登录），或点击「网页登录」在应用内登录后自动提取并保存。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Button(
                    onClick = onBootstrapAllGuests,
                    enabled = !isBootstrappingGuests,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isBootstrappingGuests) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Icon(
                            Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(if (isBootstrappingGuests) "正在自动获取…" else "一键自动配置游客 Cookie（B站/微博/抖音/快手）")
                }

                Platform.primaryPlatforms.forEach { platform ->
                    val rawCookie = cookies[platform.name].orEmpty()
                    val status = CookieUtils.classifyCookieStatus(platform, rawCookie)
                    val pairCount = CookieUtils.countPairs(rawCookie)
                    val isExpanded = editingPlatform == platform

                    val tagBg = when (status) {
                        CookieStatus.LOGGED_IN -> Color(0xFF059669).copy(alpha = 0.16f)
                        CookieStatus.GUEST -> MaterialTheme.colorScheme.primaryContainer
                        CookieStatus.NONE -> MaterialTheme.colorScheme.surfaceContainerHighest
                    }
                    val tagFg = when (status) {
                        CookieStatus.LOGGED_IN -> Color(0xFF047857)
                        CookieStatus.GUEST -> MaterialTheme.colorScheme.onPrimaryContainer
                        CookieStatus.NONE -> MaterialTheme.colorScheme.onSurfaceVariant
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    PlatformPill(platform = platform)
                                    StatusTag(
                                        text = if (pairCount > 0) "${status.label} ($pairCount)" else status.label,
                                        containerColor = tagBg,
                                        contentColor = tagFg
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = {
                                            editingPlatform = if (isExpanded) null else platform
                                        },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(
                                            Icons.Outlined.Edit,
                                            contentDescription = "手动编辑",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    if (rawCookie.isNotBlank()) {
                                        IconButton(
                                            onClick = { onClear(platform) },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(
                                                Icons.Outlined.DeleteOutline,
                                                contentDescription = "清空",
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            FilledTonalButton(
                                onClick = { onOpenWebLogin(platform) },
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Outlined.Login,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(if (status == CookieStatus.LOGGED_IN) "重新网页登录更新" else "网页登录自动获取")
                            }

                            if (isExpanded) {
                                OutlinedTextField(
                                    value = cookieDraft,
                                    onValueChange = { cookieDraft = it },
                                    label = { Text("手动粘贴 ${platform.shortLabel} Cookie") },
                                    placeholder = { Text("k1=v1; k2=v2") },
                                    minLines = 2,
                                    maxLines = 4,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            onSave(platform, cookieDraft)
                                            editingPlatform = null
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)
                                    ) {
                                        Text("保存")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成") }
        }
    )
}

@Composable
private fun FallbackApiDialog(
    currentUrl: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var apiUrl by remember { mutableStateOf(currentUrl) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("备用解析 API") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "支持两种格式：\n1. GET 模板（含 {url} 占位符），如自建 jiuhunwl/short_videos：\n   https://your-host/api/sv.php?url={url}\n2. 自建 Cobalt API v10 地址（POST JSON）：\n   https://your-cobalt.example.com/",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = apiUrl,
                    onValueChange = { apiUrl = it },
                    label = { Text("接口地址") },
                    placeholder = { Text("https://...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(apiUrl.trim()) }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun GithubMirrorDialog(
    currentPrefix: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var mirrorPrefix by remember { mutableStateOf(currentPrefix) }
    val presets = listOf(
        "自动默认" to "",
        "gh-proxy" to AppUpdater.DEFAULT_MIRRORS[0],
        "ghfast" to AppUpdater.DEFAULT_MIRRORS[1]
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("GitHub 下载加速镜像") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "可选择内置镜像前缀，或填入自定义加速地址（支持前缀拼接或 {url} 占位符）。留空则直连优先并自动兜底。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    presets.forEach { (label, value) ->
                        FilterChip(
                            selected = mirrorPrefix.trim() == value,
                            onClick = { mirrorPrefix = value },
                            label = { Text(label) },
                            shape = RoundedCornerShape(10.dp)
                        )
                    }
                }
                OutlinedTextField(
                    value = mirrorPrefix,
                    onValueChange = { mirrorPrefix = it },
                    label = { Text("镜像前缀（可选）") },
                    placeholder = { Text("https://gh-proxy.com/") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(mirrorPrefix.trim()) }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun FilenameTemplateDialog(
    currentTemplate: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var template by remember { mutableStateOf(currentTemplate) }
    val presets = listOf(
        "仅标题" to "{title}",
        "作者_标题" to "{author}_{title}",
        "平台_日期_标题" to "{platform}_{date}_{title}"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自定义文件命名模板") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "可用占位符：{title} 标题、{author} 作者、{platform} 平台、{date} 日期、{id} 作品 ID。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.forEach { (label, value) ->
                        FilterChip(
                            selected = template.trim() == value,
                            onClick = { template = value },
                            label = { Text(label, maxLines = 1) },
                            shape = RoundedCornerShape(10.dp)
                        )
                    }
                }
                OutlinedTextField(
                    value = template,
                    onValueChange = { template = it },
                    label = { Text("命名模板") },
                    placeholder = { Text("{author}_{title}") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(template.trim().ifBlank { "{title}" }) }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun LivePhotoProfileDialog(
    selected: LivePhotoBrandProfile,
    onDismiss: () -> Unit,
    onSelect: (LivePhotoBrandProfile) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("实况照片机型兼容模式") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LivePhotoBrandProfile.entries.forEach { profile ->
                    val isSelected = profile == selected
                    Surface(
                        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onSelect(profile) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = profile.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = profile.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    Icons.Outlined.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}
