package com.virtualstage.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigBackupCodecTest {

    @Test
    fun encodeAndDecodeRoundTripPreservesAllFields() {
        val original = StageConfig(
            whitelistPackages = setOf("com.example.game", "com.example.chat"),
            muteStagedApps = true,
            maxBatteryTempC = 48,
            lowBatteryStopStaged = false,
            persistentStageNotification = false,
            perAppPolicies = mapOf(
                "com.example.game" to AppStagePolicy(
                    muteOverride = false,
                    autoStageOnLeaveOverride = true,
                    matchMainDisplayOverride = false,
                    virtualWidth = 720,
                    virtualHeight = 1280,
                    virtualDpi = 280
                )
            )
        )
        val automation = AppAutomationConfig(
            adbPortRules = mapOf(
                "com.example.game" to AppAdbPortRule(autoBind = true, preferredPort = 5557)
            ),
            batchStagePackages = listOf("com.example.game", "com.example.chat")
        )
        val encoded = ConfigBackupCodec.encode(original, "0.2.0", 1700000000000L, automation)
        val res = ConfigBackupCodec.decode(encoded)
        assertTrue(res is ConfigBackupCodec.DecodeResult.Success)
        val decoded = (res as ConfigBackupCodec.DecodeResult.Success).backup
        assertEquals(original, decoded.config)
        assertEquals(automation, decoded.automationConfig)
        assertEquals("0.2.0", decoded.appVersion)
        assertEquals(1700000000000L, decoded.exportedAtMs)
    }

    @Test
    fun decodeSupportsRawStageConfigAndRejectsInvalidOrFutureSchema() {
        val raw = StageConfig(whitelistPackages = setOf("com.example.raw"), minBatteryPercent = 25).toJson()
        val rawRes = ConfigBackupCodec.decode(raw)
        assertTrue(rawRes is ConfigBackupCodec.DecodeResult.Success)
        assertEquals(setOf("com.example.raw"), (rawRes as ConfigBackupCodec.DecodeResult.Success).backup.config.whitelistPackages)

        val futureSchema = """{"format":"virtualstage-backup","schemaVersion":99,"config":{}}"""
        assertTrue(ConfigBackupCodec.decode(futureSchema) is ConfigBackupCodec.DecodeResult.Error)

        assertTrue(ConfigBackupCodec.decode("""{"foo":"bar"}""") is ConfigBackupCodec.DecodeResult.Error)
        assertTrue(ConfigBackupCodec.decode("not json") is ConfigBackupCodec.DecodeResult.Error)
    }
}
