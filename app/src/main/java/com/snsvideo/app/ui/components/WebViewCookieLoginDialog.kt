package com.snsvideo.app.ui.components

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.snsvideo.app.model.Platform
import com.snsvideo.app.network.CookieStatus
import com.snsvideo.app.network.CookieUtils
import com.snsvideo.app.network.NetworkClientProvider
import kotlinx.coroutines.delay

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebViewCookieLoginDialog(
    platform: Platform,
    onCookieCaptured: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val profile = remember(platform) { CookieUtils.cookieProfileFor(platform) }
    var desktopMode by remember(platform) { mutableStateOf(profile.preferDesktopUa) }
    var capturedCookie by remember(platform) { mutableStateOf("") }
    var cookieStatus by remember(platform) { mutableStateOf(CookieStatus.NONE) }
    var cookieCount by remember(platform) { mutableIntStateOf(0) }
    var currentUrl by remember(platform) { mutableStateOf(profile.loginUrl) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    fun refreshCapturedCookie(extraUrl: String? = null) {
        runCatching {
            val cm = CookieManager.getInstance()
            cm.flush()
            val domains = buildList {
                addAll(profile.cookieDomains)
                if (!extraUrl.isNullOrBlank() && extraUrl.startsWith("http")) add(extraUrl)
                if (currentUrl.startsWith("http")) add(currentUrl)
            }.distinct()
            val merged = CookieUtils.mergeCookies(
                *domains.map { cm.getCookie(it) }.toTypedArray()
            )
            capturedCookie = merged
            cookieCount = CookieUtils.countPairs(merged)
            cookieStatus = CookieUtils.classifyCookieStatus(platform, merged)
        }
    }

    LaunchedEffect(platform) {
        while (true) {
            refreshCapturedCookie()
            delay(1500L)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                CookieManager.getInstance().flush()
                webViewRef?.stopLoading()
                webViewRef?.destroy()
            }
            webViewRef = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header bar
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 6.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Outlined.Close, contentDescription = "关闭")
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "登录 ${platform.displayName}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = currentUrl,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = {
                                    desktopMode = !desktopMode
                                    webViewRef?.let { wv ->
                                        wv.settings.userAgentString = if (desktopMode) {
                                            NetworkClientProvider.DESKTOP_CHROME_UA
                                        } else {
                                            NetworkClientProvider.MOBILE_ANDROID_UA
                                        }
                                        wv.reload()
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = if (desktopMode) Icons.Outlined.Computer else Icons.Outlined.Smartphone,
                                    contentDescription = "切换桌面/移动 UA"
                                )
                            }
                            IconButton(onClick = { webViewRef?.reload() }) {
                                Icon(Icons.Outlined.Refresh, contentDescription = "刷新")
                            }
                            IconButton(
                                onClick = {
                                    runCatching {
                                        CookieManager.getInstance().removeAllCookies(null)
                                        CookieManager.getInstance().flush()
                                    }
                                    capturedCookie = ""
                                    cookieCount = 0
                                    cookieStatus = CookieStatus.NONE
                                    webViewRef?.loadUrl(profile.loginUrl)
                                }
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "清空重登")
                            }
                            Button(
                                onClick = {
                                    refreshCapturedCookie()
                                    if (capturedCookie.isNotBlank()) {
                                        onCookieCaptured(capturedCookie)
                                    }
                                },
                                enabled = capturedCookie.isNotBlank(),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("保存")
                            }
                        }

                        if (isLoading && loadProgress in 1..99) {
                            LinearProgressIndicator(
                                progress = { loadProgress / 100f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                            )
                        }
                    }
                }

                // Live Cookie Capture Banner
                val bannerBg = when (cookieStatus) {
                    CookieStatus.LOGGED_IN -> Color(0xFF059669).copy(alpha = 0.14f)
                    CookieStatus.GUEST -> MaterialTheme.colorScheme.primaryContainer
                    CookieStatus.NONE -> MaterialTheme.colorScheme.surfaceContainer
                }
                val bannerFg = when (cookieStatus) {
                    CookieStatus.LOGGED_IN -> Color(0xFF047857)
                    CookieStatus.GUEST -> MaterialTheme.colorScheme.onPrimaryContainer
                    CookieStatus.NONE -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                val bannerText = when (cookieStatus) {
                    CookieStatus.LOGGED_IN -> "已自动捕获登录态 Cookie（共 $cookieCount 项），点击右上角「保存」即可生效"
                    CookieStatus.GUEST -> "已捕获游客/验证 Cookie（共 $cookieCount 项），可直接保存或继续登录以解锁高画质"
                    CookieStatus.NONE -> "请在下方网页完成登录或滑块验证，应用将自动提取 Cookie"
                }

                Surface(
                    color = bannerBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (cookieStatus == CookieStatus.LOGGED_IN) {
                                Icons.Outlined.CheckCircle
                            } else {
                                Icons.Outlined.Info
                            },
                            contentDescription = null,
                            tint = bannerFg,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = bannerText,
                            style = MaterialTheme.typography.labelMedium,
                            color = bannerFg
                        )
                    }
                }

                // WebView Container
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                webViewRef = this
                                val cm = CookieManager.getInstance()
                                cm.setAcceptCookie(true)
                                cm.setAcceptThirdPartyCookies(this, true)

                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    databaseEnabled = true
                                    useWideViewPort = true
                                    loadWithOverviewMode = true
                                    builtInZoomControls = true
                                    displayZoomControls = false
                                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                    userAgentString = if (desktopMode) {
                                        NetworkClientProvider.DESKTOP_CHROME_UA
                                    } else {
                                        NetworkClientProvider.MOBILE_ANDROID_UA
                                    }
                                }

                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        loadProgress = newProgress
                                        isLoading = newProgress < 100
                                    }
                                }

                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val scheme = request?.url?.scheme?.lowercase().orEmpty()
                                        // Keep http/https inside WebView; block custom native app deep links
                                        return scheme != "http" && scheme != "https"
                                    }

                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        isLoading = true
                                        if (!url.isNullOrBlank()) currentUrl = url
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        isLoading = false
                                        if (!url.isNullOrBlank()) currentUrl = url
                                        refreshCapturedCookie(url)
                                    }
                                }

                                loadUrl(profile.loginUrl)
                            }
                        }
                    )
                }
            }
        }
    }
}
