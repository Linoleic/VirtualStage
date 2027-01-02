package com.virtualstage.ui.rules

import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.virtualstage.R
import com.virtualstage.model.StageConfig
import com.virtualstage.service.FloatingPreviewPreferences
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun SafetyCard(
    config: StageConfig,
    onChange: (StageConfig) -> Unit
) {
    val batterySliderState = rememberSliderState(
        value = config.minBatteryPercent.coerceIn(0, 50).toFloat(),
        steps = 9,
        trackRange = 0f..50f
    )
    LaunchedEffect(config.minBatteryPercent) {
        batterySliderState.value = config.minBatteryPercent.coerceIn(0, 50).toFloat()
    }

    val initialThermal = if (config.maxBatteryTempC <= 0) 34f
    else config.maxBatteryTempC.coerceIn(
        StageConfig.MIN_BATTERY_TEMP_C,
        StageConfig.MAX_BATTERY_TEMP_C
    ).toFloat()
    val thermalSliderState = rememberSliderState(
        value = initialThermal,
        steps = 25,
        trackRange = 34f..60f
    )
    LaunchedEffect(config.maxBatteryTempC) {
        thermalSliderState.value = initialThermal
    }

    SettingsCard {
        SettingsSectionHeader(
            icon = Icons.Rounded.Shield,
            title = stringResource(R.string.rules_section_safety),
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            iconTint = MaterialTheme.colorScheme.onTertiaryContainer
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

        SettingsDivider()

        Column {
            val previewBat = ((batterySliderState.value / 5f).roundToInt() * 5).coerceIn(0, 50)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.rule_battery_title),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                ValueBadge(
                    text = if (previewBat == 0) {
                        stringResource(R.string.rule_battery_off)
                    } else {
                        stringResource(R.string.rule_battery_on, previewBat)
                    },
                    active = previewBat > 0
                )
            }
            Slider(
                state = batterySliderState,
                onValueChange = { batterySliderState.value = it },
                onValueChangeFinished = {
                    val snapped = ((batterySliderState.value / 5f).roundToInt() * 5).coerceIn(0, 50)
                    batterySliderState.value = snapped.toFloat()
                    if (snapped != config.minBatteryPercent) {
                        onChange(config.copy(minBatteryPercent = snapped))
                    }
                }
            )
        }

        RuleToggleItem(
            title = stringResource(R.string.rule_low_battery_stop_title),
            description = stringResource(R.string.rule_low_battery_stop_desc),
            checked = config.lowBatteryStopStaged,
            enabled = config.minBatteryPercent > 0,
            onCheckedChange = { onChange(config.copy(lowBatteryStopStaged = it)) }
        )

        SettingsDivider()

        Column {
            val previewTemp = thermalSliderState.value.roundToInt().let { if (it <= 34) 0 else it }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.rule_thermal_title),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                ValueBadge(
                    text = if (previewTemp == 0) {
                        stringResource(R.string.rule_thermal_off)
                    } else {
                        stringResource(R.string.rule_thermal_on, previewTemp)
                    },
                    active = previewTemp > 0
                )
            }
            Text(
                text = stringResource(R.string.rule_thermal_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Slider(
                state = thermalSliderState,
                onValueChange = { thermalSliderState.value = it },
                onValueChangeFinished = {
                    val snapped = thermalSliderState.value.roundToInt()
                    val targetTemp = if (snapped <= 34) 0 else snapped.coerceIn(
                        StageConfig.MIN_BATTERY_TEMP_C,
                        StageConfig.MAX_BATTERY_TEMP_C
                    )
                    thermalSliderState.value = if (targetTemp == 0) 34f else targetTemp.toFloat()
                    if (targetTemp != config.maxBatteryTempC) {
                        onChange(config.copy(maxBatteryTempC = targetTemp))
                    }
                }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VirtualDisplayAndFloatingCard(
    config: StageConfig,
    onChange: (StageConfig) -> Unit
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val (mainShort, mainLong, mainDpi) = remember(context, configuration) {
        val wm = context.getSystemService(WindowManager::class.java)
        val bounds = wm?.maximumWindowMetrics?.bounds
        val rawW = bounds?.width() ?: context.resources.displayMetrics.widthPixels
        val rawH = bounds?.height() ?: context.resources.displayMetrics.heightPixels
        val dpi = configuration.densityDpi
            .takeIf { it > 0 }
            ?: context.resources.displayMetrics.densityDpi
        Triple(minOf(rawW, rawH), maxOf(rawW, rawH), dpi)
    }
    var showCustomDialog by remember { mutableStateOf(false) }
    var touchOnOpen by remember(context) {
        mutableStateOf(FloatingPreviewPreferences.touchOnOpen(context))
    }

    val matchedPreset = VD_PRESETS.any { preset ->
        config.virtualWidth == preset.width &&
            config.virtualHeight == preset.height &&
            config.virtualDpi == preset.dpi
    }
    val isCustomSelected = !config.matchMainDisplay && !matchedPreset

    if (showCustomDialog) {
        CustomVirtualDisplayDialog(
            initialWidth = if (config.matchMainDisplay) mainShort else config.virtualWidth,
            initialHeight = if (config.matchMainDisplay) mainLong else config.virtualHeight,
            initialDpi = if (config.matchMainDisplay) mainDpi else config.virtualDpi,
            mainShort = mainShort,
            mainLong = mainLong,
            mainDpi = mainDpi,
            onDismiss = { showCustomDialog = false },
            onConfirm = { width, height, dpi ->
                showCustomDialog = false
                onChange(
                    config.copy(
                        matchMainDisplay = false,
                        virtualWidth = width,
                        virtualHeight = height,
                        virtualDpi = dpi
                    )
                )
            }
        )
    }

    SettingsCard {
        SettingsSectionHeader(
            icon = Icons.Rounded.PictureInPictureAlt,
            title = stringResource(R.string.rules_section_display_preview),
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            iconTint = MaterialTheme.colorScheme.onSecondaryContainer
        )
        Text(
            text = stringResource(R.string.rules_section_vd),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = if (config.matchMainDisplay) {
                stringResource(R.string.rule_vd_desc_native, mainShort, mainLong, mainDpi)
            } else {
                stringResource(R.string.rule_vd_desc_fixed, config.virtualWidth, config.virtualHeight, config.virtualDpi)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            FilterChip(
                selected = config.matchMainDisplay,
                onClick = { onChange(config.copy(matchMainDisplay = true)) },
                label = { Text(stringResource(R.string.vd_preset_native)) }
            )
            VD_PRESETS.forEach { preset ->
                val selected = !config.matchMainDisplay &&
                    config.virtualWidth == preset.width &&
                    config.virtualHeight == preset.height &&
                    config.virtualDpi == preset.dpi
                FilterChip(
                    selected = selected,
                    onClick = {
                        onChange(
                            config.copy(
                                matchMainDisplay = false,
                                virtualWidth = preset.width,
                                virtualHeight = preset.height,
                                virtualDpi = preset.dpi
                            )
                        )
                    },
                    label = { Text(stringResource(preset.labelRes)) }
                )
            }
            FilterChip(
                selected = isCustomSelected,
                onClick = { showCustomDialog = true },
                label = {
                    Text(
                        if (isCustomSelected) {
                            stringResource(R.string.vd_preset_custom_value, config.virtualWidth, config.virtualHeight, config.virtualDpi)
                        } else {
                            stringResource(R.string.vd_preset_custom)
                        }
                    )
                }
            )
        }
        if (!config.matchMainDisplay && config.virtualDpi != mainDpi) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier
                            .padding(top = 1.dp)
                            .size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.rule_vd_dpi_warning, config.virtualDpi, mainDpi),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        }
        SettingsDivider()
        Text(
            text = stringResource(R.string.rules_section_floating),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
        RuleToggleItem(
            title = stringResource(R.string.rule_floating_touch_on_open_title),
            description = stringResource(R.string.rule_floating_touch_on_open_desc),
            checked = touchOnOpen,
            onCheckedChange = {
                FloatingPreviewPreferences.setTouchOnOpen(context, it)
                touchOnOpen = it
            }
        )
    }
}

@Composable
private fun CustomVirtualDisplayDialog(
    initialWidth: Int,
    initialHeight: Int,
    initialDpi: Int,
    mainShort: Int,
    mainLong: Int,
    mainDpi: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int, Int, Int) -> Unit
) {
    var widthText by remember { mutableStateOf(initialWidth.toString()) }
    var heightText by remember { mutableStateOf(initialHeight.toString()) }
    var dpiText by remember { mutableStateOf(initialDpi.toString()) }
    var hasError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.vd_custom_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.vd_custom_dialog_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = widthText,
                        onValueChange = {
                            widthText = it.filter(Char::isDigit)
                            hasError = false
                        },
                        label = { Text(stringResource(R.string.vd_custom_width_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = heightText,
                        onValueChange = {
                            heightText = it.filter(Char::isDigit)
                            hasError = false
                        },
                        label = { Text(stringResource(R.string.vd_custom_height_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = dpiText,
                    onValueChange = {
                        dpiText = it.filter(Char::isDigit)
                        hasError = false
                    },
                    label = { Text(stringResource(R.string.vd_custom_dpi_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(
                    onClick = {
                        val halfW = StageConfig.sanitizeDimension(mainShort / 2, StageConfig.MIN_VIRTUAL_WIDTH, StageConfig.MAX_VIRTUAL_WIDTH)
                        val halfH = StageConfig.sanitizeDimension(mainLong / 2, StageConfig.MIN_VIRTUAL_HEIGHT, StageConfig.MAX_VIRTUAL_HEIGHT)
                        val halfDpi = (mainDpi / 2).coerceIn(StageConfig.MIN_VIRTUAL_DPI, StageConfig.MAX_VIRTUAL_DPI)
                        widthText = halfW.toString()
                        heightText = halfH.toString()
                        dpiText = halfDpi.toString()
                        hasError = false
                    }
                ) {
                    Text(stringResource(R.string.vd_custom_fill_half))
                }
                if (hasError) {
                    Text(
                        text = stringResource(
                            R.string.vd_custom_invalid_range,
                            StageConfig.MIN_VIRTUAL_WIDTH,
                            StageConfig.MAX_VIRTUAL_WIDTH,
                            StageConfig.MIN_VIRTUAL_DPI,
                            StageConfig.MAX_VIRTUAL_DPI
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val w = widthText.toIntOrNull()
                    val h = heightText.toIntOrNull()
                    val dpi = dpiText.toIntOrNull()
                    if (w == null || h == null || dpi == null ||
                        w !in StageConfig.MIN_VIRTUAL_WIDTH..StageConfig.MAX_VIRTUAL_WIDTH ||
                        h !in StageConfig.MIN_VIRTUAL_HEIGHT..StageConfig.MAX_VIRTUAL_HEIGHT ||
                        dpi !in StageConfig.MIN_VIRTUAL_DPI..StageConfig.MAX_VIRTUAL_DPI
                    ) {
                        hasError = true
                    } else {
                        onConfirm(
                            StageConfig.sanitizeDimension(w, StageConfig.MIN_VIRTUAL_WIDTH, StageConfig.MAX_VIRTUAL_WIDTH),
                            StageConfig.sanitizeDimension(h, StageConfig.MIN_VIRTUAL_HEIGHT, StageConfig.MAX_VIRTUAL_HEIGHT),
                            dpi
                        )
                    }
                }
            ) {
                Text(stringResource(R.string.dialog_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.dialog_cancel))
            }
        }
    )
}
