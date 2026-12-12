package com.itsaky.androidide.dialogs.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppCoderUpdateCheckerTest {

    @Test
    fun isRemoteVersionNewer_comparesStableAndPrereleaseVersionsAccurately() {
        // Stable is newer than alpha/beta/rc of same version
        assertTrue(AppCoderUpdateChecker.isRemoteVersionNewer("2.0.0_alpha", "v2.0.0"))
        assertTrue(AppCoderUpdateChecker.isRemoteVersionNewer("2.0.0-alpha", "v2.0.0-beta"))
        assertTrue(AppCoderUpdateChecker.isRemoteVersionNewer("2.0.0_alpha", "v2.0.0_alpha2"))
        assertTrue(AppCoderUpdateChecker.isRemoteVersionNewer("2.0.0", "v2.0.1"))
        assertTrue(AppCoderUpdateChecker.isRemoteVersionNewer("2.2.0", "v2.10.0"))

        // Equal or older must return false
        assertFalse(AppCoderUpdateChecker.isRemoteVersionNewer("2.0.0_alpha", "v2.0.0-alpha"))
        assertFalse(AppCoderUpdateChecker.isRemoteVersionNewer("v2.0.0", "v2.0.0_alpha"))
        assertFalse(AppCoderUpdateChecker.isRemoteVersionNewer("2.1.0", "v2.0.9"))
    }

    @Test
    fun parseReleases_skipsDraftsAndPicksNewestReleaseWithAssets() {
        val sampleJson = """
            [
              {
                "tag_name": "v2.1.0",
                "name": "Draft Release",
                "draft": true,
                "prerelease": false,
                "body": "Not published yet",
                "html_url": "https://github.com/ChristophGeske/AppCoder/releases/tag/v2.1.0",
                "assets": []
              },
              {
                "tag_name": "v2.0.0",
                "name": "AppCoder v2.0.0",
                "draft": false,
                "prerelease": false,
                "body": "Full v2.0.0 release notes",
                "html_url": "https://github.com/ChristophGeske/AppCoder/releases/tag/v2.0.0",
                "assets": [
                  {
                    "name": "app-arm64-v8a-dev.apk",
                    "browser_download_url": "https://example.com/app-arm64-v8a-dev.apk",
                    "size": 88700000
                  },
                  {
                    "name": "app-x86_64-dev.apk",
                    "browser_download_url": "https://example.com/app-x86_64-dev.apk",
                    "size": 89600000
                  }
                ]
              },
              {
                "tag_name": "v2.0.0_alpha",
                "name": "AppCoder v2.0.0_alpha",
                "draft": false,
                "prerelease": true,
                "body": "Alpha notes",
                "html_url": "https://github.com/ChristophGeske/AppCoder/releases/tag/v2.0.0_alpha",
                "assets": [
                  {
                    "name": "app-arm64-v8a-dev.apk",
                    "browser_download_url": "https://example.com/alpha-arm64.apk",
                    "size": 88000000
                  }
                ]
              }
            ]
        """.trimIndent()

        val releases = AppCoderUpdateChecker.parseReleases(sampleJson)
        assertEquals(2, releases.size)

        val latest = AppCoderUpdateChecker.pickLatestRelease(releases)
        assertNotNull(latest)
        assertEquals("v2.0.0", latest!!.tagName)
        assertEquals("Full v2.0.0 release notes", latest.releaseNotes)

        val matchedAlpha = AppCoderUpdateChecker.findReleaseForVersion(releases, "2.0.0_alpha")
        assertNotNull(matchedAlpha)
        assertEquals("Alpha notes", matchedAlpha!!.releaseNotes)
    }

    @Test
    fun selectBestApkAsset_matchesPhoneAbiAndPrefersReleaseOverDev() {
        val assets = listOf(
            ReleaseAsset("app-x86_64-dev.apk", "https://example.com/x86_64.apk", 100),
            ReleaseAsset("app-arm64-v8a-dev.apk", "https://example.com/arm64-dev.apk", 100),
            ReleaseAsset("app-arm64-v8a-release.apk", "https://example.com/arm64-rel.apk", 100),
            ReleaseAsset("app-armeabi-v7a-dev.apk", "https://example.com/v7a.apk", 100)
        )

        val arm64 = AppCoderUpdateChecker.selectBestApkAsset(assets, listOf("arm64-v8a", "armeabi-v7a"))
        assertEquals("app-arm64-v8a-release.apk", arm64?.name)

        val x86 = AppCoderUpdateChecker.selectBestApkAsset(assets, listOf("x86_64"))
        assertEquals("app-x86_64-dev.apk", x86?.name)
    }

    @Test
    fun updateSettingsAndAssetSerialization_roundTripCleanly() {
        val store = AppCoderSettingsStore(InMemorySharedPreferences())
        val assets = listOf(ReleaseAsset("app-arm64-v8a-dev.apk", "https://example.com/a.apk", 12345L))

        val encoded = AppCoderUpdateChecker.serializeAssets(assets)
        val decoded = AppCoderUpdateChecker.deserializeAssets(encoded)
        assertEquals(assets, decoded)

        store.pendingWhatsNewVersion = "v2.0.1"
        store.pendingWhatsNewNotes = "Bug fixes"
        store.cachedLatestReleaseTag = "v2.0.1"
        assertEquals("v2.0.1", store.pendingWhatsNewVersion)
        assertEquals("Bug fixes", store.pendingWhatsNewNotes)
        assertEquals("v2.0.1", store.cachedLatestReleaseTag)
    }
}