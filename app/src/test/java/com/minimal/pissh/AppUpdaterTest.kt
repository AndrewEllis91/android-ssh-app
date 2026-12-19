package com.minimal.pissh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun `compareVersionNames handles v prefix multi-digit and segment padding`() {
        assertEquals(0, compareVersionNames("v1.0.14", "1.0.14"))
        assertEquals(0, compareVersionNames("V1.1", "1.1.0"))
        assertTrue(isNewerVersion("v1.0.15", "1.0.14"))
        assertTrue(isNewerVersion("1.10.0", "1.9.0"))
        assertTrue(isNewerVersion("2.0", "1.9.9"))
        assertFalse(isNewerVersion("v1.0.14", "1.0.14"))
        assertFalse(isNewerVersion("v1.0.13", "1.0.14"))
    }

    @Test
    fun `compareVersionNames handles prerelease and build metadata`() {
        assertTrue(compareVersionNames("1.0.15-rc1", "1.0.15") < 0)
        assertTrue(compareVersionNames("1.0.15-rc2", "1.0.15-rc1") > 0)
        assertTrue(compareVersionNames("1.0.15-rc.10", "1.0.15-rc.2") > 0)
        assertTrue(compareVersionNames("1.0.15-rc1", "1.0.14") > 0)
        assertEquals(0, compareVersionNames("1.0.15+16", "1.0.15"))
        assertFalse(isNewerVersion("v1.0.15-beta1", "1.0.15"))
    }

    @Test
    fun `isValidGithubRepo validates owner repo slugs and rejects invalid inputs`() {
        assertTrue(isValidGithubRepo("AndrewEllis91/android-ssh-app"))
        assertTrue(isValidGithubRepo("  my_org/my.repo-1  "))
        assertFalse(isValidGithubRepo(""))
        assertFalse(isValidGithubRepo("android-ssh-app"))
        assertFalse(isValidGithubRepo("owner/repo/extra"))
        assertFalse(isValidGithubRepo("owner/my repo"))
        assertFalse(isValidGithubRepo("../secret"))
        assertFalse(isValidGithubRepo("owner/.."))
        assertFalse(isValidGithubRepo("https://github.com/AndrewEllis91/android-ssh-app"))
    }

    @Test
    fun `parseLatestReleaseJson selects non-debug PiSSH apk and captures api url`() {
        val json = """
            {
              "tag_name": "v1.0.15",
              "name": "PiSSH v1.0.15",
              "body": "- Added in-app updater",
              "published_at": "2026-12-18T20:00:00Z",
              "html_url": "https://github.com/AndrewEllis91/android-ssh-app/releases/tag/v1.0.15",
              "assets": [
                {
                  "name": "PiSSH-v1.0.15-debug.apk",
                  "url": "https://api.github.com/repos/AndrewEllis91/android-ssh-app/releases/assets/111",
                  "browser_download_url": "https://github.com/AndrewEllis91/android-ssh-app/releases/download/v1.0.15/PiSSH-v1.0.15-debug.apk",
                  "size": 12000000
                },
                {
                  "name": "other-release.apk",
                  "url": "https://api.github.com/repos/AndrewEllis91/android-ssh-app/releases/assets/222",
                  "browser_download_url": "https://github.com/AndrewEllis91/android-ssh-app/releases/download/v1.0.15/other-release.apk",
                  "size": 5000000
                },
                {
                  "name": "PiSSH-v1.0.15.apk",
                  "url": "https://api.github.com/repos/AndrewEllis91/android-ssh-app/releases/assets/333",
                  "browser_download_url": "https://github.com/AndrewEllis91/android-ssh-app/releases/download/v1.0.15/PiSSH-v1.0.15.apk",
                  "size": 8388608
                }
              ]
            }
        """.trimIndent()

        val result = parseLatestReleaseJson(json)
        assertTrue(result.isSuccess)
        val info = result.getOrThrow()
        assertEquals("v1.0.15", info.tagName)
        assertEquals("PiSSH v1.0.15", info.releaseName)
        assertEquals("- Added in-app updater", info.releaseNotes)
        assertEquals("PiSSH-v1.0.15.apk", info.assetName)
        assertEquals(
            "https://api.github.com/repos/AndrewEllis91/android-ssh-app/releases/assets/333",
            info.assetApiUrl
        )
        assertEquals(8388608L, info.assetSizeBytes)
    }

    @Test
    fun `parseLatestReleaseJson fails when only debug apk or no apk exists`() {
        val debugOnly = """
            {
              "tag_name": "v1.0.15",
              "assets": [
                {
                  "name": "PiSSH-v1.0.15-debug.apk",
                  "url": "https://api.github.com/repos/a/b/releases/assets/1",
                  "size": 100
                }
              ]
            }
        """.trimIndent()
        assertTrue(parseLatestReleaseJson(debugOnly).isFailure)

        val noAssets = """{"tag_name": "v1.0.15", "assets": []}"""
        assertTrue(parseLatestReleaseJson(noAssets).isFailure)
    }

    @Test
    fun `parseLatestReleaseJson rejects non-https asset url and handles missing optional fields`() {
        val httpAsset = """
            {
              "tag_name": "v1.0.15",
              "assets": [
                {
                  "name": "PiSSH-v1.0.15.apk",
                  "url": "http://api.github.com/repos/a/b/releases/assets/1",
                  "size": 100
                }
              ]
            }
        """.trimIndent()
        assertTrue(parseLatestReleaseJson(httpAsset).isFailure)

        val minimal = """
            {
              "tag_name": "v1.0.16",
              "assets": [
                {
                  "name": "PiSSH-v1.0.16.apk",
                  "url": "https://api.github.com/repos/a/b/releases/assets/2",
                  "size": 2048
                }
              ]
            }
        """.trimIndent()
        val parsed = parseLatestReleaseJson(minimal).getOrThrow()
        assertEquals("v1.0.16", parsed.tagName)
        assertEquals("v1.0.16", parsed.releaseName)
        assertEquals("", parsed.releaseNotes)
    }

    @Test
    fun `formatByteSize formats bytes kilobytes and megabytes`() {
        assertEquals("0 B", formatByteSize(0L))
        assertEquals("512 B", formatByteSize(512L))
        assertEquals("1.0 KB", formatByteSize(1024L))
        assertEquals("1.5 MB", formatByteSize(1572864L))
    }
}
