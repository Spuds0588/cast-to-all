package dev.casttoall.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test
    fun comparesVersions() {
        assertTrue(UpdateVersion.isNewer("v1.0.1", "1.0.0"))
        assertTrue(UpdateVersion.isNewer("1.1", "1.0.9"))
        assertTrue(UpdateVersion.isNewer("v2.0.0", "1.9.9"))
        assertFalse(UpdateVersion.isNewer("v1.0.0", "1.0.0"))
        assertFalse(UpdateVersion.isNewer("v0.9.0", "1.0.0"))
        assertFalse(UpdateVersion.isNewer("1.0.0-mvp", "1.0.0"))
        assertFalse(UpdateVersion.isNewer("not-a-version", "1.0.0"))
        assertFalse(UpdateVersion.isNewer("v1.0.1", "bad"))
    }

    @Test
    fun parsesGithubReleaseJsonAndPicksApk() {
        val json = """
            {
              "tag_name": "v1.2.0",
              "html_url": "https://github.com/Spuds0588/cast-to-all/releases/tag/v1.2.0",
              "assets": [
                {"name": "notes.txt", "browser_download_url": "https://github.com/x/notes.txt"},
                {"name": "cast-to-all-v1.2.0.apk", "browser_download_url": "https://github.com/Spuds0588/cast-to-all/releases/download/v1.2.0/cast-to-all-v1.2.0.apk"}
              ]
            }
        """.trimIndent()
        val info = GitHubReleaseParser.parse(json)
        assertEquals("v1.2.0", info?.tag)
        assertEquals("1.2.0", info?.versionLabel)
        assertEquals(
            "https://github.com/Spuds0588/cast-to-all/releases/download/v1.2.0/cast-to-all-v1.2.0.apk",
            info?.downloadUrl,
        )
    }

    @Test
    fun fallsBackToReleasePageWithoutApk() {
        val info = GitHubReleaseParser.parse(
            """{"tag_name":"v1.0.1","html_url":"https://github.com/Spuds0588/cast-to-all/releases/tag/v1.0.1","assets":[]}""",
        )
        assertEquals("https://github.com/Spuds0588/cast-to-all/releases/tag/v1.0.1", info?.downloadUrl)
        assertNull(GitHubReleaseParser.parse("{}"))
        assertNull(GitHubReleaseParser.parse("not json"))
    }
}
