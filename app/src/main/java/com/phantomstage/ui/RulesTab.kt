package com.phantomstage.ui

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.phantomstage.R
import com.phantomstage.model.StageConfig
import com.phantomstage.ui.theme.ThemeSettings
import com.phantomstage.util.AppLocaleHelper
import kotlin.math.roundToInt

private data class VdPreset(
    val width: Int,
    val height: Int,
    val dpi: Int,
    val labelRes: Int
)

private val VD_PRESETS = listOf(
    VdPreset(720, 1280, 320, R.string.vd_preset_compact),
    VdPreset(1080, 2400, 420, R.string.vd_preset_phone_hd),
    VdPreset(1920, 1200, 320, R.string.vd_preset_tablet_land),
    VdPreset(1200, 1920, 320, R.string.vd_preset_tablet_port)
)

private val TIMEOUT_PRESETS = listOf(30, 60, 120, 240, 480)

@Composable
fun RulesTab(
    isWide: Boolean,
    config: StageConfig,
    onChange: (StageConfig) -> Unit,
    onResetDefaults: () -> Unit
) {
    var showResetDialog by remember { mutableStateOf(false) }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text(stringResource(R.string.reset_confirm_title)) },
            text = { Text(stringResource(R.string.reset_confirm_desc)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetDialog = false
                        onResetDefaults()
                    }
                ) {
                    Text(stringResource(R.string.dialog_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }

    if (isWide) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item { PowerAndLockCard(config = config, onChange = onChange) }
                item { BlackoutFallbackCard(config = config, onChange = onChange) }
            }
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item { SafetyCard(config = config, onChange = onChange) }
                item { VirtualDisplayCard(config = config, onChange = onChange) }
                item { AppearanceCard() }
                item {
                    OutlinedButton(
                        onClick = { showResetDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.action_reset_defaults))
                    }
                }
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { PowerAndLockCard(config = config, onChange = onChange) }
            item { BlackoutFallbackCard(config = config, onChange = onChange) }
            item { SafetyCard(config = config, onChange = onChange) }
            item { VirtualDisplayCard(config = config, onChange = onChange) }
            item { AppearanceCard() }
            item {
                OutlinedButton(
                    onClick = { showResetDialog = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.action_reset_defaults))
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun PowerAndLockCard(
    config: StageConfig,
    onChange: (StageConfig) -> Unit
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.rules_section_power_lock),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            RuleToggleItem(
                title = stringResource(R.string.rule_lock_keep_alive_title),
                description = stringResource(R.string.rule_lock_keep_alive_desc),
                checked = config.lockScreenKeepAlive,
                onCheckedChange = { onChange(config.copy(lockScreenKeepAlive = it)) }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            RuleToggleItem(
                title = stringResource(R.string.rule_power_stage_lock_title),
                description = stringResource(R.string.rule_power_stage_lock_desc),
                checked = config.powerKeyStageAndLock,
                enabled = config.lockScreenKeepAlive,
                onCheckedChange = { onChange(config.copy(powerKeyStageAndLock = it)) }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            RuleToggleItem(
                title = stringResource(R.string.rule_auto_leave_title),
                description = stringResource(R.string.rule_auto_leave_desc),
                checked = config.autoStageOnLeave,
                onCheckedChange = { onChange(config.copy(autoStageOnLeave = it)) }
            )
        }
    }
}

@Composable
private fun BlackoutFallbackCard(
    config: StageConfig,
    onChange: (StageConfig) -> Unit
) {
    val planAOverridesPowerKey = config.lockScreenKeepAlive && config.powerKeyStageAndLock
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.rules_section_blackout),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            if (planAOverridesPowerKey) {
                Text(
                    text = stringResource(R.string.rules_blackout_overridden_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            RuleToggleItem(
                title = stringResource(R.string.rule_blackout_staged_title),
                description = stringResource(R.string.rule_blackout_staged_desc),
                checked = config.powerKeyBlackoutOnStaged,
                enabled = !planAOverridesPowerKey,
                onCheckedChange = { onChange(config.copy(powerKeyBlackoutOnStaged = it)) }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            RuleToggleItem(
                title = stringResource(R.string.rule_blackout_front_title),
                description = stringResource(R.string.rule_blackout_front_desc),
                checked = config.powerKeyBlackoutOnWhitelistFront,
                enabled = !planAOverridesPowerKey,
                onCheckedChange = { onChange(config.copy(powerKeyBlackoutOnWhitelistFront = it)) }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SafetyCard(
    config: StageConfig,
    onChange: (StageConfig) -> Unit
) {
    var sliderBat by remember { mutableFloatStateOf(config.minBatteryPercent.coerceIn(0, 50).toFloat()) }
    LaunchedEffect(config.minBatteryPercent) {
        sliderBat = config.minBatteryPercent.coerceIn(0, 50).toFloat()
    }

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = stringResource(R.string.rules_section_safety),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.rule_timeout_title),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = stringResource(R.string.rule_timeout_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TIMEOUT_PRESETS.forEach { minutes ->
                        FilterChip(
                            selected = config.blackoutTimeoutMinutes == minutes,
                            onClick = { onChange(config.copy(blackoutTimeoutMinutes = minutes)) },
                            label = { Text(stringResource(R.string.timeout_minutes, minutes)) }
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

            Column {
                val previewBat = ((sliderBat / 5f).roundToInt() * 5).coerceIn(0, 50)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.rule_battery_title),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = if (previewBat == 0) {
                            stringResource(R.string.rule_battery_off)
                        } else {
                            stringResource(R.string.rule_battery_on, previewBat)
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = sliderBat,
                    onValueChange = { sliderBat = it },
                    onValueChangeFinished = {
                        val snapped = ((sliderBat / 5f).roundToInt() * 5).coerceIn(0, 50)
                        sliderBat = snapped.toFloat()
                        if (snapped != config.minBatteryPercent) {
                            onChange(config.copy(minBatteryPercent = snapped))
                        }
                    },
                    valueRange = 0f..50f,
                    steps = 9
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VirtualDisplayCard(
    config: StageConfig,
    onChange: (StageConfig) -> Unit
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.rules_section_vd),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(R.string.rule_vd_desc, config.virtualWidth, config.virtualHeight, config.virtualDpi),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                VD_PRESETS.forEach { preset ->
                    val selected = config.virtualWidth == preset.width &&
                        config.virtualHeight == preset.height &&
                        config.virtualDpi == preset.dpi
                    FilterChip(
                        selected = selected,
                        onClick = {
                            onChange(
                                config.copy(
                                    virtualWidth = preset.width,
                                    virtualHeight = preset.height,
                                    virtualDpi = preset.dpi
                                )
                            )
                        },
                        label = { Text(stringResource(preset.labelRes)) }
                    )
                }
            }
        }
    }
}

@Composable
private fun RuleToggleItem(
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearanceCard() {
    val context = LocalContext.current
    val themeMode = ThemeSettings.mode
    val dynamicColor = ThemeSettings.dynamicColor
    val languageTag = ThemeSettings.languageTag

    val themeOptions = listOf(
        "system" to R.string.appearance_theme_system,
        "light" to R.string.appearance_theme_light,
        "dark" to R.string.appearance_theme_dark
    )
    val languageOptions = listOf(
        "" to R.string.appearance_lang_system,
        "zh-CN" to R.string.appearance_lang_zh,
        "en" to R.string.appearance_lang_en
    )

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = stringResource(R.string.rules_section_appearance),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            Text(
                text = stringResource(R.string.appearance_theme_title),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                themeOptions.forEach { (value, labelRes) ->
                    FilterChip(
                        selected = themeMode == value,
                        onClick = { ThemeSettings.setMode(context, value) },
                        label = { Text(stringResource(labelRes)) }
                    )
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                HorizontalDivider()
                RuleToggleItem(
                    title = stringResource(R.string.appearance_dynamic_title),
                    description = stringResource(R.string.appearance_dynamic_desc),
                    checked = dynamicColor,
                    onCheckedChange = { ThemeSettings.setDynamicColor(context, it) }
                )
            }

            HorizontalDivider()
            Text(
                text = stringResource(R.string.appearance_language_title),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                languageOptions.forEach { (tag, labelRes) ->
                    FilterChip(
                        selected = languageTag == tag,
                        onClick = {
                            if (languageTag != tag) {
                                ThemeSettings.setLanguageTag(context, tag)
                                AppLocaleHelper.applyLanguage(context, tag)
                                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                    (context as? Activity)?.recreate()
                                }
                            }
                        },
                        label = { Text(stringResource(labelRes)) }
                    )
                }
            }
        }
    }
}
