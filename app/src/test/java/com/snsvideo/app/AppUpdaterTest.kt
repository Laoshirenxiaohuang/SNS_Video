package com.snsvideo.app

import com.snsvideo.app.update.AppUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun compareVersionsAndIsNewerVersion() {
        assertTrue(AppUpdater.isNewerVersion("1.0.1", "1.0.0"))
        assertTrue(AppUpdater.isNewerVersion("v1.2.0", "1.1.9"))
        assertTrue(AppUpdater.isNewerVersion("v1.10.0", "1.2.9"))
        assertTrue(AppUpdater.isNewerVersion("2.0.0", "1.9.9"))
        assertFalse(AppUpdater.isNewerVersion("1.0.0", "1.0.0"))
        assertFalse(AppUpdater.isNewerVersion("v1.0.0", "1.0.0"))
        assertFalse(AppUpdater.isNewerVersion("0.9.9", "1.0.0"))
        assertFalse(AppUpdater.isNewerVersion("1.0.0-beta.1", "1.0.0"))
        assertTrue(AppUpdater.isNewerVersion("1.0.0", "1.0.0-beta.1"))
        assertTrue(AppUpdater.isNewerVersion("1.0.0-beta.2", "1.0.0-beta.1"))
        assertEquals(0, AppUpdater.compareVersions("v1.2", "1.2.0"))
    }

    @Test
    fun parseLatestReleaseJsonSelectsApkAndSkipsDraft() {
        val sampleJson = """
            {
              "tag_name": "v1.2.3",
              "name": "SNS Video v1.2.3",
              "draft": false,
              "html_url": "https://github.com/Laoshirenxiaohuang/SNS_Video/releases/tag/v1.2.3",
              "body": "1. 优化微博解析速度\n2. 新增自动更新",
              "published_at": "2026-12-27T10:00:00Z",
              "assets": [
                {
                  "name": "checksums.sha256",
                  "size": 128,
                  "browser_download_url": "https://github.com/Laoshirenxiaohuang/SNS_Video/releases/download/v1.2.3/checksums.sha256"
                },
                {
                  "name": "SNS_Video-v1.2.3-debug.apk",
                  "size": 21000000,
                  "browser_download_url": "https://github.com/Laoshirenxiaohuang/SNS_Video/releases/download/v1.2.3/SNS_Video-v1.2.3-debug.apk"
                },
                {
                  "name": "SNS_Video-v1.2.3-release.apk",
                  "size": 16543210,
                  "browser_download_url": "https://github.com/Laoshirenxiaohuang/SNS_Video/releases/download/v1.2.3/SNS_Video-v1.2.3-release.apk"
                }
              ]
            }
        """.trimIndent()

        val release = AppUpdater.parseLatestReleaseJson(sampleJson)
        assertNotNull(release)
        assertEquals("v1.2.3", release!!.tagName)
        assertEquals("1.2.3", release.versionName)
        assertEquals("SNS_Video-v1.2.3-release.apk", release.apkName)
        assertEquals(16543210L, release.apkSizeBytes)
        assertTrue(release.changelog.contains("自动更新"))

        val draftJson = sampleJson.replace("\"draft\": false", "\"draft\": true")
        assertNull(AppUpdater.parseLatestReleaseJson(draftJson))
    }

    @Test
    fun applyMirrorPrefixAndBuildDownloadCandidates() {
        val raw = "https://github.com/Laoshirenxiaohuang/SNS_Video/releases/download/v1.0.0/SNS_Video-v1.0.0-release.apk"

        assertEquals(raw, AppUpdater.applyMirrorPrefix(raw, ""))
        assertEquals("https://gh-proxy.com/$raw", AppUpdater.applyMirrorPrefix(raw, "https://gh-proxy.com"))
        assertEquals("https://gh-proxy.com/$raw", AppUpdater.applyMirrorPrefix(raw, "https://gh-proxy.com/"))
        assertEquals("https://custom.mirror/?target=$raw", AppUpdater.applyMirrorPrefix(raw, "https://custom.mirror/?target={url}"))

        val defaultCandidates = AppUpdater.buildDownloadCandidates(raw, "", proxyEnabled = false)
        assertEquals(raw, defaultCandidates.first())
        assertTrue(defaultCandidates.contains("https://gh-proxy.com/$raw"))
        assertTrue(defaultCandidates.contains("https://ghfast.top/$raw"))
        assertEquals(defaultCandidates.size, defaultCandidates.distinct().size)

        val customCandidates = AppUpdater.buildDownloadCandidates(raw, "https://ghfast.top/", proxyEnabled = false)
        assertEquals("https://ghfast.top/$raw", customCandidates.first())
        assertEquals(raw, customCandidates[1])
        assertEquals(customCandidates.size, customCandidates.distinct().size)
    }
}
