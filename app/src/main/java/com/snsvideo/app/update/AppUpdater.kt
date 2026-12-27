package com.snsvideo.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.snsvideo.app.BuildConfig
import com.snsvideo.app.model.AppSettings
import com.snsvideo.app.network.NetworkClientProvider
import com.snsvideo.app.parser.asArr
import com.snsvideo.app.parser.asLong
import com.snsvideo.app.parser.asObj
import com.snsvideo.app.parser.asStr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseName: String,
    val changelog: String,
    val htmlUrl: String,
    val apkName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val publishedAt: String = ""
)

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val release: ReleaseInfo) : UpdateCheckResult
    data class UpToDate(val currentVersion: String, val latestTag: String?) : UpdateCheckResult
    data class Failed(val message: String) : UpdateCheckResult
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class Available(val release: ReleaseInfo) : UpdateState
    data class Downloading(
        val release: ReleaseInfo,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val speedBytesPerSec: Long
    ) : UpdateState
    data class ReadyToInstall(
        val release: ReleaseInfo,
        val apkPath: String,
        val needsPermissionHint: Boolean = false
    ) : UpdateState
    data class Error(
        val message: String,
        val release: ReleaseInfo? = null
    ) : UpdateState
}

enum class InstallLaunchResult {
    LAUNCHED,
    NEEDS_UNKNOWN_SOURCES_PERMISSION,
    FILE_MISSING,
    FAILED
}

class AppUpdater(
    private val context: Context,
    private val networkProvider: NetworkClientProvider
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private var downloadJob: Job? = null

    fun setChecking() {
        _state.value = UpdateState.Checking
    }

    fun setAvailable(release: ReleaseInfo) {
        _state.value = UpdateState.Available(release)
    }

    fun setIdle() {
        _state.value = UpdateState.Idle
    }

    fun setNeedsPermissionHint() {
        val current = _state.value
        if (current is UpdateState.ReadyToInstall) {
            _state.value = current.copy(needsPermissionHint = true)
        }
    }

    fun dismiss() {
        if (_state.value !is UpdateState.Downloading) {
            _state.value = UpdateState.Idle
        }
    }

    suspend fun checkForUpdate(
        settings: AppSettings,
        currentVersion: String = BuildConfig.VERSION_NAME,
        owner: String = BuildConfig.GITHUB_OWNER,
        repo: String = BuildConfig.GITHUB_REPO
    ): UpdateCheckResult {
        val apiUrl = "https://api.github.com/repos/$owner/$repo/releases/latest"
        val headers = mapOf(
            "Accept" to "application/vnd.github+json",
            "User-Agent" to "SNSVideo/$currentVersion"
        )

        val apiResult = runCatching {
            networkProvider.getStringFast(apiUrl, settings, headers)
        }

        val response = apiResult.getOrNull()
        if (response != null) {
            when {
                response.isSuccessful -> {
                    val release = parseLatestReleaseJson(response.body)
                        ?: return UpdateCheckResult.UpToDate(currentVersion, null)
                    return if (isNewerVersion(release.tagName, currentVersion)) {
                        UpdateCheckResult.UpdateAvailable(release)
                    } else {
                        UpdateCheckResult.UpToDate(currentVersion, release.tagName)
                    }
                }
                response.code == 404 -> {
                    return UpdateCheckResult.UpToDate(currentVersion, null)
                }
                response.code == 403 -> {
                    // Rate-limited on api.github.com: fall through to redirect fallback
                }
                else -> {
                    // Try redirect fallback below before failing
                }
            }
        }

        // Redirect fallback avoids GitHub API rate limits
        val fallbackRelease = runCatching {
            checkViaLatestRedirect(settings, owner, repo, currentVersion)
        }.getOrNull()

        if (fallbackRelease != null) {
            return if (isNewerVersion(fallbackRelease.tagName, currentVersion)) {
                UpdateCheckResult.UpdateAvailable(fallbackRelease)
            } else {
                UpdateCheckResult.UpToDate(currentVersion, fallbackRelease.tagName)
            }
        }

        val errorMsg = when {
            response != null -> "GitHub 返回 HTTP ${response.code}"
            else -> apiResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() } ?: "网络请求失败"
        }
        return UpdateCheckResult.Failed(errorMsg)
    }

    private suspend fun checkViaLatestRedirect(
        settings: AppSettings,
        owner: String,
        repo: String,
        currentVersion: String
    ): ReleaseInfo? = withContext(Dispatchers.IO) {
        val url = "https://github.com/$owner/$repo/releases/latest"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "SNSVideo/$currentVersion")
            .get()
            .build()
        networkProvider.fastNoRedirectClient(settings).newCall(req).execute().use { resp ->
            val location = resp.header("Location").orEmpty()
            val marker = "/releases/tag/"
            val idx = location.indexOf(marker)
            if (idx < 0) return@use null
            val tag = location.substring(idx + marker.length)
                .substringBefore("?")
                .substringBefore("#")
                .trim('/')
            if (tag.isBlank()) return@use null
            val versionName = normalizeVersion(tag)
            val apkName = "SNS_Video-$tag-release.apk"
            ReleaseInfo(
                tagName = tag,
                versionName = versionName,
                releaseName = "SNS Video $tag",
                changelog = "检测到新版本 $tag，请前往发布页查看完整更新说明。",
                htmlUrl = "https://github.com/$owner/$repo/releases/tag/$tag",
                apkName = apkName,
                apkDownloadUrl = "https://github.com/$owner/$repo/releases/download/$tag/$apkName",
                apkSizeBytes = -1L
            )
        }
    }

    fun startDownload(
        scope: CoroutineScope,
        release: ReleaseInfo,
        settings: AppSettings
    ) {
        downloadJob?.cancel()
        downloadJob = scope.launch(Dispatchers.IO) {
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            updatesDir.listFiles()?.forEach { old ->
                if (old.isFile && (old.name.endsWith(".apk") || old.name.endsWith(".part"))) {
                    old.delete()
                }
            }
            val safeVer = release.versionName.replace(Regex("[^0-9A-Za-z._-]"), "_")
            val targetFile = File(updatesDir, "SNS_Video_$safeVer.apk")
            val partFile = File(updatesDir, "update.apk.part")

            val candidates = buildDownloadCandidates(
                directUrl = release.apkDownloadUrl,
                customMirrorPrefix = settings.githubMirrorPrefix,
                proxyEnabled = settings.isProxyEnabled
            )
            val client = networkProvider.downloadClient(settings)
            var lastError = "下载失败"

            for (candidateUrl in candidates) {
                try {
                    if (partFile.exists()) partFile.delete()
                    _state.value = UpdateState.Downloading(
                        release = release,
                        downloadedBytes = 0L,
                        totalBytes = release.apkSizeBytes,
                        speedBytesPerSec = 0L
                    )
                    val request = Request.Builder()
                        .url(candidateUrl)
                        .header("User-Agent", "SNSVideo/${BuildConfig.VERSION_NAME}")
                        .get()
                        .build()

                    client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            throw IOException("HTTP ${response.code}")
                        }
                        val body = response.body ?: throw IOException("响应内容为空")
                        val contentLength = body.contentLength()
                        val expectedTotal = when {
                            contentLength > 0L -> contentLength
                            release.apkSizeBytes > 0L -> release.apkSizeBytes
                            else -> -1L
                        }

                        var downloaded = 0L
                        var lastEmitTime = System.currentTimeMillis()
                        var lastEmitBytes = 0L
                        val buffer = ByteArray(16 * 1024)

                        body.byteStream().use { input ->
                            FileOutputStream(partFile).use { output ->
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    output.write(buffer, 0, read)
                                    downloaded += read

                                    val now = System.currentTimeMillis()
                                    val elapsed = now - lastEmitTime
                                    if (elapsed >= 150L) {
                                        val speed = if (elapsed > 0L) {
                                            ((downloaded - lastEmitBytes) * 1000L) / elapsed
                                        } else {
                                            0L
                                        }
                                        lastEmitTime = now
                                        lastEmitBytes = downloaded
                                        _state.value = UpdateState.Downloading(
                                            release = release,
                                            downloadedBytes = downloaded,
                                            totalBytes = expectedTotal,
                                            speedBytesPerSec = speed
                                        )
                                    }
                                }
                                output.flush()
                            }
                        }

                        if (downloaded <= 0L) {
                            throw IOException("下载文件为空")
                        }
                        if (contentLength > 0L && downloaded != contentLength) {
                            throw IOException("文件大小不完整（$downloaded / $contentLength）")
                        }
                    }

                    if (targetFile.exists()) targetFile.delete()
                    if (!partFile.renameTo(targetFile)) {
                        partFile.copyTo(targetFile, overwrite = true)
                        partFile.delete()
                    }
                    _state.value = UpdateState.ReadyToInstall(release, targetFile.absolutePath)
                    return@launch
                } catch (e: CancellationException) {
                    partFile.delete()
                    throw e
                } catch (e: Exception) {
                    partFile.delete()
                    lastError = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                }
            }

            _state.value = UpdateState.Error(
                message = "所有下载源均失败：$lastError",
                release = release
            )
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        _state.value = UpdateState.Idle
    }

    fun launchInstall(context: Context, apkPath: String): InstallLaunchResult {
        val file = File(apkPath)
        if (!file.exists() || file.length() <= 0L) {
            return InstallLaunchResult.FILE_MISSING
        }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !context.packageManager.canRequestPackageInstalls()
            ) {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(permIntent)
                return InstallLaunchResult.NEEDS_UNKNOWN_SOURCES_PERMISSION
            }

            val apkUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(installIntent)
            InstallLaunchResult.LAUNCHED
        } catch (_: Exception) {
            InstallLaunchResult.FAILED
        }
    }

    companion object {
        val DEFAULT_MIRRORS = listOf(
            "https://gh-proxy.com/",
            "https://ghfast.top/"
        )

        private val json = Json { ignoreUnknownKeys = true }

        fun normalizeVersion(raw: String): String {
            return raw.trim().removePrefix("v").removePrefix("V").trim()
        }

        fun compareVersions(v1: String, v2: String): Int {
            val clean1 = normalizeVersion(v1)
            val clean2 = normalizeVersion(v2)
            if (clean1 == clean2) return 0

            val core1 = clean1.substringBefore("-").substringBefore("+")
            val core2 = clean2.substringBefore("-").substringBefore("+")
            val pre1 = clean1.substringAfter("-", "").substringBefore("+")
            val pre2 = clean2.substringAfter("-", "").substringBefore("+")

            val parts1 = core1.split(".").map { it.toIntOrNull() ?: 0 }
            val parts2 = core2.split(".").map { it.toIntOrNull() ?: 0 }
            val maxLen = maxOf(parts1.size, parts2.size)
            for (i in 0 until maxLen) {
                val p1 = parts1.getOrElse(i) { 0 }
                val p2 = parts2.getOrElse(i) { 0 }
                if (p1 != p2) return p1.compareTo(p2)
            }

            // Release version (no pre-release tag) is newer than pre-release
            if (pre1.isEmpty() && pre2.isNotEmpty()) return 1
            if (pre1.isNotEmpty() && pre2.isEmpty()) return -1
            if (pre1 == pre2) return 0

            val ids1 = pre1.split(".")
            val ids2 = pre2.split(".")
            val maxPreLen = maxOf(ids1.size, ids2.size)
            for (i in 0 until maxPreLen) {
                val a = ids1.getOrNull(i) ?: return -1
                val b = ids2.getOrNull(i) ?: return 1
                val numA = a.toIntOrNull()
                val numB = b.toIntOrNull()
                val cmp = when {
                    numA != null && numB != null -> numA.compareTo(numB)
                    numA != null -> -1
                    numB != null -> 1
                    else -> a.compareTo(b)
                }
                if (cmp != 0) return cmp
            }
            return 0
        }

        fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
            return compareVersions(remoteTag, currentVersion) > 0
        }

        fun parseLatestReleaseJson(jsonText: String): ReleaseInfo? {
            if (jsonText.isBlank()) return null
            val root = runCatching { json.parseToJsonElement(jsonText).asObj() }.getOrNull() ?: return null
            val isDraft = root["draft"]?.asStr()?.equals("true", ignoreCase = true) == true
            if (isDraft) return null

            val tagName = root["tag_name"]?.asStr()?.trim().orEmpty()
            if (tagName.isBlank()) return null

            val assets = root["assets"]?.asArr() ?: return null
            val apkAssets = assets.mapNotNull { elem ->
                val obj = elem.asObj() ?: return@mapNotNull null
                val name = obj["name"]?.asStr()?.trim().orEmpty()
                val url = obj["browser_download_url"]?.asStr()?.trim().orEmpty()
                val size = obj["size"]?.asLong() ?: -1L
                if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                    Triple(name, url, size)
                } else {
                    null
                }
            }
            if (apkAssets.isEmpty()) return null

            val chosen = apkAssets.firstOrNull {
                val lower = it.first.lowercase()
                lower.contains("release") && lower.contains("universal")
            } ?: apkAssets.firstOrNull {
                it.first.contains("release", ignoreCase = true)
            } ?: apkAssets.first()

            return ReleaseInfo(
                tagName = tagName,
                versionName = normalizeVersion(tagName),
                releaseName = root["name"]?.asStr()?.takeIf { it.isNotBlank() } ?: "SNS Video $tagName",
                changelog = root["body"]?.asStr()?.trim().orEmpty(),
                htmlUrl = root["html_url"]?.asStr().orEmpty(),
                apkName = chosen.first,
                apkDownloadUrl = chosen.second,
                apkSizeBytes = chosen.third,
                publishedAt = root["published_at"]?.asStr().orEmpty()
            )
        }

        fun applyMirrorPrefix(url: String, mirrorPrefix: String): String {
            val trimmedPrefix = mirrorPrefix.trim()
            if (trimmedPrefix.isEmpty()) return url
            if (trimmedPrefix.contains("{url}")) {
                return trimmedPrefix.replace("{url}", url)
            }
            val normalizedPrefix = if (trimmedPrefix.endsWith("/")) trimmedPrefix else "$trimmedPrefix/"
            return if (url.startsWith(normalizedPrefix, ignoreCase = true)) {
                url
            } else {
                normalizedPrefix + url
            }
        }

        fun buildDownloadCandidates(
            directUrl: String,
            customMirrorPrefix: String,
            proxyEnabled: Boolean
        ): List<String> {
            val result = LinkedHashSet<String>()
            val trimmedCustom = customMirrorPrefix.trim()
            if (trimmedCustom.isNotEmpty()) {
                result.add(applyMirrorPrefix(directUrl, trimmedCustom))
                result.add(directUrl)
                DEFAULT_MIRRORS.forEach { result.add(applyMirrorPrefix(directUrl, it)) }
            } else if (proxyEnabled) {
                result.add(directUrl)
                DEFAULT_MIRRORS.forEach { result.add(applyMirrorPrefix(directUrl, it)) }
            } else {
                result.add(directUrl)
                DEFAULT_MIRRORS.forEach { result.add(applyMirrorPrefix(directUrl, it)) }
            }
            return result.toList()
        }
    }
}
