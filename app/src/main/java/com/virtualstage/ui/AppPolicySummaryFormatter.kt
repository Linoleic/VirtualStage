package com.virtualstage.ui

import com.virtualstage.model.AppAdbPortRule
import com.virtualstage.model.AppStagePolicy
import com.virtualstage.model.StageConfig

data class PolicySummaryLabels(
    val muteOn: String,
    val muteOff: String,
    val autoStageOn: String,
    val autoStageOff: String,
    val matchMain: String,
    val adbAuto: String = ""
)

object AppPolicySummaryFormatter {

    fun format(
        policy: AppStagePolicy?,
        globalConfig: StageConfig,
        labels: PolicySummaryLabels,
        adbRule: AppAdbPortRule? = null
    ): String {
        val hasPolicy = policy != null && !policy.isDefault()
        val hasAdb = adbRule?.autoBind == true
        if (!hasPolicy && !hasAdb) return ""
        val parts = ArrayList<String>(4)
        if (policy != null) {
            when (policy.muteOverride) {
                true -> parts.add(labels.muteOn)
                false -> parts.add(labels.muteOff)
                null -> Unit
            }
            when (policy.autoStageOnLeaveOverride) {
                true -> parts.add(labels.autoStageOn)
                false -> parts.add(labels.autoStageOff)
                null -> Unit
            }
            when (policy.matchMainDisplayOverride) {
                true -> parts.add(labels.matchMain)
                false -> {
                    val w = policy.virtualWidth ?: globalConfig.virtualWidth
                    val h = policy.virtualHeight ?: globalConfig.virtualHeight
                    parts.add("${w}×${h}")
                }
                null -> Unit
            }
        }
        if (adbRule?.autoBind == true) {
            parts.add(
                if (adbRule.preferredPort > 0) {
                    "ADB :${adbRule.preferredPort}"
                } else {
                    labels.adbAuto.ifEmpty { "ADB Auto" }
                }
            )
        }
        return parts.joinToString(" · ")
    }
}
