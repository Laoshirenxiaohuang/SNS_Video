package com.snsvideo.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.snsvideo.app.model.AccentPalette
import com.snsvideo.app.model.AppSettings
import com.snsvideo.app.model.LivePhotoBrandProfile
import com.snsvideo.app.model.Platform
import com.snsvideo.app.model.ProxyType
import com.snsvideo.app.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "sns_video_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val AMOLED_DARK = booleanPreferencesKey("amoled_dark")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val ACCENT_PALETTE = stringPreferencesKey("accent_palette")
        val AUTO_DETECT_CLIPBOARD = booleanPreferencesKey("auto_detect_clipboard")
        val PREFER_NO_WATERMARK = booleanPreferencesKey("prefer_no_watermark")
        val PROXY_TYPE = stringPreferencesKey("proxy_type")
        val PROXY_HOST = stringPreferencesKey("proxy_host")
        val PROXY_PORT = intPreferencesKey("proxy_port")
        val MAX_CONCURRENT = intPreferencesKey("max_concurrent_downloads")
        val ENABLE_PUBLIC_API_FALLBACK = booleanPreferencesKey("enable_public_api_fallback")
        val PREFER_PUBLIC_API = booleanPreferencesKey("prefer_public_api")
        val SAVE_LIVE_PHOTO_MOTION = booleanPreferencesKey("save_live_photo_as_motion_photo")
        val LIVE_PHOTO_BRAND_PROFILE = stringPreferencesKey("live_photo_brand_profile")
        val LIVE_PHOTO_SAVE_TO_CAMERA_DIR = booleanPreferencesKey("live_photo_save_to_camera_dir")
        val VIVO_LEGACY_DUAL_FILE_MODE = booleanPreferencesKey("vivo_legacy_dual_file_mode")
        val ALSO_SAVE_LIVE_PHOTO_VIDEO = booleanPreferencesKey("also_save_live_photo_video")
        val SAVE_X_GIF_AS_GIF = booleanPreferencesKey("save_x_gif_as_gif")
        val GIF_WECHAT_OPTIMIZE = booleanPreferencesKey("gif_wechat_optimize")
        val ORGANIZE_BY_PLATFORM_FOLDER = booleanPreferencesKey("organize_by_platform_folder")
        val FILENAME_TEMPLATE = stringPreferencesKey("filename_template")
        val CUSTOM_FALLBACK_API = stringPreferencesKey("custom_fallback_api_url")
        val AUTO_CHECK_UPDATE = booleanPreferencesKey("auto_check_update")
        val IGNORED_UPDATE_VERSION = stringPreferencesKey("ignored_update_version")
        val LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
        val GITHUB_MIRROR_PREFIX = stringPreferencesKey("github_mirror_prefix")

        fun cookieKey(platform: Platform) = stringPreferencesKey("cookie_${platform.name}")
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        val cookies = buildMap {
            Platform.primaryPlatforms.forEach { p ->
                val value = prefs[Keys.cookieKey(p)].orEmpty()
                if (value.isNotBlank()) put(p.name, value)
            }
        }
        AppSettings(
            themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: ThemeMode.SYSTEM,
            amoledDark = prefs[Keys.AMOLED_DARK] ?: false,
            dynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: false,
            accentPalette = prefs[Keys.ACCENT_PALETTE]?.let { runCatching { AccentPalette.valueOf(it) }.getOrNull() }
                ?: AccentPalette.SEAL_INDIGO,
            autoDetectClipboard = prefs[Keys.AUTO_DETECT_CLIPBOARD] ?: true,
            preferNoWatermark = prefs[Keys.PREFER_NO_WATERMARK] ?: true,
            proxyType = prefs[Keys.PROXY_TYPE]?.let { runCatching { ProxyType.valueOf(it) }.getOrNull() }
                ?: ProxyType.NONE,
            proxyHost = prefs[Keys.PROXY_HOST] ?: "127.0.0.1",
            proxyPort = (prefs[Keys.PROXY_PORT] ?: 7890).coerceIn(1, 65535),
            maxConcurrentDownloads = (prefs[Keys.MAX_CONCURRENT] ?: 2).coerceIn(1, 3),
            enablePublicApiFallback = prefs[Keys.ENABLE_PUBLIC_API_FALLBACK] ?: true,
            preferPublicApi = prefs[Keys.PREFER_PUBLIC_API] ?: false,
            saveLivePhotoAsMotionPhoto = prefs[Keys.SAVE_LIVE_PHOTO_MOTION] ?: true,
            livePhotoBrandProfile = prefs[Keys.LIVE_PHOTO_BRAND_PROFILE]
                ?.let { runCatching { LivePhotoBrandProfile.valueOf(it) }.getOrNull() }
                ?: LivePhotoBrandProfile.AUTO,
            livePhotoSaveToCameraDir = prefs[Keys.LIVE_PHOTO_SAVE_TO_CAMERA_DIR] ?: true,
            vivoLegacyDualFileMode = prefs[Keys.VIVO_LEGACY_DUAL_FILE_MODE] ?: false,
            alsoSaveLivePhotoVideo = prefs[Keys.ALSO_SAVE_LIVE_PHOTO_VIDEO] ?: false,
            saveXAnimatedGifAsGif = prefs[Keys.SAVE_X_GIF_AS_GIF] ?: true,
            gifWechatOptimize = prefs[Keys.GIF_WECHAT_OPTIMIZE] ?: true,
            organizeByPlatformFolder = prefs[Keys.ORGANIZE_BY_PLATFORM_FOLDER] ?: false,
            filenameTemplate = prefs[Keys.FILENAME_TEMPLATE]?.takeIf { it.isNotBlank() } ?: "{title}",
            customFallbackApiUrl = prefs[Keys.CUSTOM_FALLBACK_API].orEmpty(),
            autoCheckUpdate = prefs[Keys.AUTO_CHECK_UPDATE] ?: true,
            ignoredUpdateVersion = prefs[Keys.IGNORED_UPDATE_VERSION].orEmpty(),
            lastUpdateCheckMs = prefs[Keys.LAST_UPDATE_CHECK_MS] ?: 0L,
            githubMirrorPrefix = prefs[Keys.GITHUB_MIRROR_PREFIX].orEmpty(),
            cookies = cookies
        )
    }

    suspend fun updateThemeMode(mode: ThemeMode) {
        context.settingsDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun updateAmoledDark(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.AMOLED_DARK] = enabled }
    }

    suspend fun updateDynamicColor(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun updateAccentPalette(palette: AccentPalette) {
        context.settingsDataStore.edit { it[Keys.ACCENT_PALETTE] = palette.name }
    }

    suspend fun updateAutoDetectClipboard(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.AUTO_DETECT_CLIPBOARD] = enabled }
    }

    suspend fun updatePreferNoWatermark(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.PREFER_NO_WATERMARK] = enabled }
    }

    suspend fun updateProxy(type: ProxyType, host: String, port: Int) {
        context.settingsDataStore.edit {
            it[Keys.PROXY_TYPE] = type.name
            it[Keys.PROXY_HOST] = host.trim()
            it[Keys.PROXY_PORT] = port.coerceIn(1, 65535)
        }
    }

    suspend fun updateMaxConcurrentDownloads(count: Int) {
        context.settingsDataStore.edit { it[Keys.MAX_CONCURRENT] = count.coerceIn(1, 3) }
    }

    suspend fun updateEnablePublicApiFallback(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.ENABLE_PUBLIC_API_FALLBACK] = enabled }
    }

    suspend fun updatePreferPublicApi(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.PREFER_PUBLIC_API] = enabled }
    }

    suspend fun updateSaveLivePhotoAsMotionPhoto(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.SAVE_LIVE_PHOTO_MOTION] = enabled }
    }

    suspend fun updateLivePhotoBrandProfile(profile: LivePhotoBrandProfile) {
        context.settingsDataStore.edit { it[Keys.LIVE_PHOTO_BRAND_PROFILE] = profile.name }
    }

    suspend fun updateLivePhotoSaveToCameraDir(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.LIVE_PHOTO_SAVE_TO_CAMERA_DIR] = enabled }
    }

    suspend fun updateVivoLegacyDualFileMode(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.VIVO_LEGACY_DUAL_FILE_MODE] = enabled }
    }

    suspend fun updateAlsoSaveLivePhotoVideo(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.ALSO_SAVE_LIVE_PHOTO_VIDEO] = enabled }
    }

    suspend fun updateSaveXAnimatedGifAsGif(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.SAVE_X_GIF_AS_GIF] = enabled }
    }

    suspend fun updateGifWechatOptimize(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.GIF_WECHAT_OPTIMIZE] = enabled }
    }

    suspend fun updateOrganizeByPlatformFolder(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.ORGANIZE_BY_PLATFORM_FOLDER] = enabled }
    }

    suspend fun updateFilenameTemplate(template: String) {
        context.settingsDataStore.edit { it[Keys.FILENAME_TEMPLATE] = template.trim().ifBlank { "{title}" } }
    }

    suspend fun updateCustomFallbackApiUrl(url: String) {
        context.settingsDataStore.edit { it[Keys.CUSTOM_FALLBACK_API] = url.trim() }
    }

    suspend fun updateAutoCheckUpdate(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.AUTO_CHECK_UPDATE] = enabled }
    }

    suspend fun updateIgnoredUpdateVersion(version: String) {
        context.settingsDataStore.edit { it[Keys.IGNORED_UPDATE_VERSION] = version.trim() }
    }

    suspend fun updateLastUpdateCheckMs(timestampMs: Long) {
        context.settingsDataStore.edit { it[Keys.LAST_UPDATE_CHECK_MS] = timestampMs }
    }

    suspend fun updateGithubMirrorPrefix(prefix: String) {
        context.settingsDataStore.edit { it[Keys.GITHUB_MIRROR_PREFIX] = prefix.trim() }
    }

    suspend fun updateCookie(platform: Platform, cookie: String) {
        context.settingsDataStore.edit { it[Keys.cookieKey(platform)] = cookie.trim() }
    }
}
