package com.unremarkable.android.update

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class AppUpdaterTest {

    private val validSha = "a".repeat(64)
    private val otherSha = "b".repeat(64)

    @Test
    fun `parses android-version json and resolves relative apk url`() {
        val raw = """
            {
              "versionCode": 3,
              "versionName": "1.2.0",
              "date": "2026-11-27T19:00:00Z",
              "commit": "abc1234",
              "size": 17540000,
              "sha256": "${validSha.uppercase()}",
              "notes": "Experimental Mac UI + in-app updater",
              "apk": "un-remarkable-debug.apk"
            }
        """.trimIndent()

        val info = AppUpdater.parseReleaseManifest(raw, "https://example.ts.net/pages/unremarkable/")
        assertEquals(3, info.versionCode)
        assertEquals("1.2.0", info.versionName)
        assertEquals(validSha, info.sha256)
        assertEquals("https://example.ts.net/pages/unremarkable/un-remarkable-debug.apk", info.apkUrl)
    }

    @Test
    fun `rejects non-https urls and missing or malformed sha256 manifests`() {
        val httpBaseJson = """{"versionCode":4,"versionName":"1.3.0","sha256":"$validSha","apk":"app.apk"}"""
        assertThrows(IllegalArgumentException::class.java) {
            AppUpdater.parseReleaseManifest(httpBaseJson, "http://example.ts.net/pages/unremarkable/")
        }

        val httpApkJson = """{"versionCode":4,"versionName":"1.3.0","sha256":"$validSha","apk":"http://evil.example/app.apk"}"""
        assertThrows(IllegalArgumentException::class.java) {
            AppUpdater.parseReleaseManifest(httpApkJson, "https://example.ts.net/pages/unremarkable/")
        }

        val blankShaJson = """{"versionCode":4,"versionName":"1.3.0","sha256":"","apk":"app.apk"}"""
        assertThrows(IllegalArgumentException::class.java) {
            AppUpdater.parseReleaseManifest(blankShaJson, "https://example.ts.net/pages/unremarkable/")
        }

        val shortShaJson = """{"versionCode":4,"versionName":"1.3.0","sha256":"abcdef123456","apk":"app.apk"}"""
        assertThrows(IllegalArgumentException::class.java) {
            AppUpdater.parseReleaseManifest(shortShaJson, "https://example.ts.net/pages/unremarkable/")
        }
    }

    @Test
    fun `appendCacheBuster preserves existing query parameters`() {
        val plain = AppUpdater.appendCacheBuster("https://example.ts.net/app.apk", 12345L)
        assertEquals("https://example.ts.net/app.apk?t=12345", plain)

        val withQuery = AppUpdater.appendCacheBuster("https://example.ts.net/app.apk?token=xyz", 67890L)
        assertEquals("https://example.ts.net/app.apk?token=xyz&t=67890", withQuery)
    }

    @Test
    fun `detects versionCode upgrade, same-version new sha256 build, and up-to-date`() {
        val remote = RemoteReleaseInfo(
            versionCode = 2,
            versionName = "1.1.0",
            date = "2026-11-27T19:00:00Z",
            commit = "abc1234",
            size = 17_000_000L,
            sha256 = validSha,
            notes = "Release notes",
            apkUrl = "https://example.ts.net/pages/unremarkable/un-remarkable-debug.apk"
        )

        val higherCode = AppUpdater.evaluateUpdateAvailability(1, "1.0.0", "0".repeat(64), remote)
        assertTrue(higherCode is UpdateCheckResult.UpdateAvailable)
        assertFalse((higherCode as UpdateCheckResult.UpdateAvailable).isNewBuildOfSameVersion)

        val sameCodeNewBuild = AppUpdater.evaluateUpdateAvailability(2, "1.1.0", otherSha, remote)
        assertTrue(sameCodeNewBuild is UpdateCheckResult.UpdateAvailable)
        assertTrue((sameCodeNewBuild as UpdateCheckResult.UpdateAvailable).isNewBuildOfSameVersion)

        val upToDate = AppUpdater.evaluateUpdateAvailability(2, "1.1.0", validSha, remote)
        assertTrue(upToDate is UpdateCheckResult.UpToDate)
    }
}
