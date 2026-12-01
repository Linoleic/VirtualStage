package com.virtualstage.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    @Test
    fun parseAndCompareDetectsUpdateAndUpToDate() {
        val json = """
            {
              "version": "0.2.0-beta",
              "versionCode": 120,
              "zipUrl": "https://github.com/Linoleic/VirtualStage/releases/download/120/VirtualStage.apk",
              "changelog": "https://raw.githubusercontent.com/Linoleic/VirtualStage/main/CHANGELOG.md"
            }
        """.trimIndent()

        val newer = UpdateChecker.parseAndCompare(json, 115, "0.1.0-beta")
        assertTrue(newer is UpdateChecker.UpdateCheckResult.UpdateAvailable)
        val manifest = (newer as UpdateChecker.UpdateCheckResult.UpdateAvailable).manifest
        assertEquals("0.2.0-beta", manifest.version)
        assertEquals(120, manifest.versionCode)

        val same = UpdateChecker.parseAndCompare(json, 120, "0.2.0-beta")
        assertTrue(same is UpdateChecker.UpdateCheckResult.UpToDate)
    }

    @Test
    fun parseAndCompareRejectsInsecureOrMalformedManifest() {
        val insecure = """
            {
              "version": "0.2.0",
              "versionCode": 120,
              "zipUrl": "http://example.com/app.apk"
            }
        """.trimIndent()
        assertTrue(UpdateChecker.parseAndCompare(insecure, 115, "0.1.0") is UpdateChecker.UpdateCheckResult.Failed)
        assertTrue(UpdateChecker.parseAndCompare("bad-json", 115, "0.1.0") is UpdateChecker.UpdateCheckResult.Failed)
    }
}
