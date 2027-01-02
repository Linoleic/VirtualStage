package com.virtualstage.ui.rules

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.virtualstage.BuildConfig
import com.virtualstage.R
import com.virtualstage.model.AppAutomationConfig
import com.virtualstage.model.ConfigBackupCodec
import com.virtualstage.model.StageConfig
import com.virtualstage.ui.theme.ThemeSettings
import com.virtualstage.util.AppLocaleHelper
import com.virtualstage.util.UpdateChecker
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val GITHUB_REPO_URL = "https://github.com/Linoleic/VirtualStage"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppearanceCard() {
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

    SettingsCard {
        SettingsSectionHeader(
            icon = Icons.Rounded.Palette,
            title = stringResource(R.string.rules_section_appearance),
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            iconTint = MaterialTheme.colorScheme.onPrimaryContainer
        )

        Text(
            text = stringResource(R.string.appearance_theme_title),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            themeOptions.forEachIndexed { index, (value, labelRes) ->
                SegmentedButton(
                    selected = themeMode == value,
                    onClick = { ThemeSettings.setMode(context, value) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = themeOptions.size),
                    label = {
                        Text(
                            text = stringResource(labelRes),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SettingsDivider()
            RuleToggleItem(
                title = stringResource(R.string.appearance_dynamic_title),
                description = stringResource(R.string.appearance_dynamic_desc),
                checked = dynamicColor,
                onCheckedChange = { ThemeSettings.setDynamicColor(context, it) }
            )
        }

        SettingsDivider()
        Text(
            text = stringResource(R.string.appearance_language_title),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            languageOptions.forEachIndexed { index, (tag, labelRes) ->
                SegmentedButton(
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
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = languageOptions.size),
                    label = {
                        Text(
                            text = stringResource(labelRes),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
        }
    }
}

@Composable
internal fun ConfigManagementCard(
    config: StageConfig,
    automationConfig: AppAutomationConfig = AppAutomationConfig(),
    onImportConfig: (StageConfig) -> Unit,
    onImportAutomationConfig: (AppAutomationConfig) -> Unit = {},
    onRequestReset: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingImport by remember { mutableStateOf<ConfigBackupCodec.DecodedBackup?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val encoded = ConfigBackupCodec.encode(
                        config = config,
                        appVersion = BuildConfig.VERSION_NAME,
                        automationConfig = automationConfig
                    )
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(encoded.toByteArray(Charsets.UTF_8))
                    } ?: error("Cannot open output stream")
                }.isSuccess
            }
            Toast.makeText(
                context,
                if (ok) R.string.msg_backup_exported else R.string.msg_backup_export_failed,
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val decoded = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(4096)
                        var total = 0
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > 512 * 1024) {
                                return@use ConfigBackupCodec.DecodeResult.Error("Backup file exceeds 512 KB")
                            }
                            out.write(buf, 0, n)
                        }
                        ConfigBackupCodec.decode(out.toString(Charsets.UTF_8.name()))
                    } ?: ConfigBackupCodec.DecodeResult.Error("Cannot open file")
                }.getOrElse { ConfigBackupCodec.DecodeResult.Error(it.message ?: "Read failed") }
            }
            when (decoded) {
                is ConfigBackupCodec.DecodeResult.Success -> pendingImport = decoded.backup
                is ConfigBackupCodec.DecodeResult.Error -> {
                    Toast.makeText(context, R.string.msg_backup_invalid, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    pendingImport?.let { backup ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text(stringResource(R.string.backup_import_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.backup_import_confirm_desc,
                        backup.config.whitelistPackages.size,
                        backup.config.perAppPolicies.size
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingImport = null
                        onImportConfig(backup.config)
                        onImportAutomationConfig(backup.automationConfig)
                        Toast.makeText(context, R.string.msg_backup_imported, Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Text(stringResource(R.string.dialog_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }

    SettingsCard {
        SettingsSectionHeader(
            icon = Icons.Rounded.Tune,
            title = stringResource(R.string.rules_section_backup),
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            iconTint = MaterialTheme.colorScheme.onSecondaryContainer
        )
        Text(
            text = stringResource(R.string.backup_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val btnPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalButton(
                onClick = {
                    val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                    exportLauncher.launch("virtualstage-backup-$stamp.json")
                },
                contentPadding = btnPadding,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Upload,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.size(6.dp))
                Text(
                    text = stringResource(R.string.action_export_config),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            OutlinedButton(
                onClick = {
                    importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                },
                contentPadding = btnPadding,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.size(6.dp))
                Text(
                    text = stringResource(R.string.action_import_config),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        SettingsDivider()
        OutlinedButton(
            onClick = onRequestReset,
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.error
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = Icons.Rounded.RestartAlt,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.size(8.dp))
            Text(
                text = stringResource(R.string.action_reset_defaults),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AboutCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checkingUpdate by remember { mutableStateOf(false) }
    var availableManifest by remember { mutableStateOf<UpdateChecker.UpdateManifest?>(null) }
    val upToDateMsg = stringResource(R.string.update_up_to_date, BuildConfig.VERSION_NAME)
    val checkFailedFmt = stringResource(R.string.update_check_failed, "__ERR__")
    val versionLabel = stringResource(R.string.about_version_label)
    val licenseLabel = stringResource(R.string.about_license_label)

    availableManifest?.let { manifest ->
        AlertDialog(
            onDismissRequest = { availableManifest = null },
            title = { Text(stringResource(R.string.update_dialog_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.update_dialog_body,
                        BuildConfig.VERSION_NAME,
                        manifest.version,
                        manifest.versionCode
                    )
                )
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { availableManifest = null }) {
                        Text(stringResource(R.string.update_action_later))
                    }
                    if (manifest.changelogUrl.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(manifest.changelogUrl)))
                                }
                            }
                        ) {
                            Text(stringResource(R.string.update_action_changelog))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        availableManifest = null
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(manifest.downloadUrl)))
                        }
                    }
                ) {
                    Text(stringResource(R.string.update_action_download))
                }
            }
        )
    }

    SettingsCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colorResource(R.color.ic_launcher_background),
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_launcher_foreground),
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(scaleX = 1.45f, scaleY = 1.45f)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = stringResource(R.string.about_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ValueBadge(
                        text = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        active = true,
                        modifier = Modifier.semantics {
                            contentDescription = "$versionLabel: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
                        }
                    )
                    ValueBadge(
                        text = "GPL-3.0",
                        active = false,
                        modifier = Modifier.semantics {
                            contentDescription = "$licenseLabel: GPL-3.0"
                        }
                    )
                }
            }
        }

        Text(
            text = stringResource(R.string.about_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 18.sp
        )

        SettingsDivider()

        Surface(
            onClick = {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_REPO_URL)))
                }
            },
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Code,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.about_github_title),
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = "github.com/Linoleic/VirtualStage",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = stringResource(R.string.about_open_link_cd),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        FilledTonalButton(
            onClick = {
                if (checkingUpdate) return@FilledTonalButton
                checkingUpdate = true
                scope.launch {
                    val res = UpdateChecker.checkLatest()
                    checkingUpdate = false
                    when (res) {
                        is UpdateChecker.UpdateCheckResult.UpdateAvailable -> {
                            availableManifest = res.manifest
                        }
                        is UpdateChecker.UpdateCheckResult.UpToDate -> {
                            Toast.makeText(
                                context,
                                upToDateMsg,
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        is UpdateChecker.UpdateCheckResult.Failed -> {
                            Toast.makeText(
                                context,
                                checkFailedFmt.replace("__ERR__", res.message),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            },
            enabled = !checkingUpdate,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (checkingUpdate) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp
                )
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.update_checking))
            } else {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.action_check_update))
            }
        }
    }
}
