package com.virtualstage.ui

import com.virtualstage.model.AppAdbPortRule
import com.virtualstage.model.AppStagePolicy
import com.virtualstage.model.StageConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class AppPolicySummaryFormatterTest {

    private val labels = PolicySummaryLabels(
        muteOn = "Mute",
        muteOff = "Unmuted",
        autoStageOn = "Auto-leave",
        autoStageOff = "No auto-leave",
        matchMain = "Main size"
    )

    @Test
    fun `format returns empty for null or default policy`() {
        val global = StageConfig()
        assertEquals("", AppPolicySummaryFormatter.format(null, global, labels))
        assertEquals("", AppPolicySummaryFormatter.format(AppStagePolicy(), global, labels))
    }

    @Test
    fun `format renders single override`() {
        val global = StageConfig()
        assertEquals(
            "Mute",
            AppPolicySummaryFormatter.format(AppStagePolicy(muteOverride = true), global, labels)
        )
        assertEquals(
            "Main size",
            AppPolicySummaryFormatter.format(AppStagePolicy(matchMainDisplayOverride = true), global, labels)
        )
    }

    @Test
    fun `format renders combined overrides with custom resolution`() {
        val global = StageConfig(virtualWidth = 1080, virtualHeight = 2400)
        val policy = AppStagePolicy(
            muteOverride = false,
            autoStageOnLeaveOverride = true,
            matchMainDisplayOverride = false,
            virtualWidth = 720,
            virtualHeight = 1280,
            virtualDpi = 320
        )
        assertEquals(
            "Unmuted · Auto-leave · 720×1280",
            AppPolicySummaryFormatter.format(policy, global, labels)
        )
    }

    @Test
    fun `format appends fixed and auto ADB port rules`() {
        val global = StageConfig()
        assertEquals(
            "ADB :5557",
            AppPolicySummaryFormatter.format(
                policy = null,
                globalConfig = global,
                labels = labels,
                adbRule = AppAdbPortRule(autoBind = true, preferredPort = 5557)
            )
        )
        assertEquals(
            "Mute · ADB Auto",
            AppPolicySummaryFormatter.format(
                policy = AppStagePolicy(muteOverride = true),
                globalConfig = global,
                labels = labels.copy(adbAuto = "ADB Auto"),
                adbRule = AppAdbPortRule(autoBind = true, preferredPort = 0)
            )
        )
    }
}
