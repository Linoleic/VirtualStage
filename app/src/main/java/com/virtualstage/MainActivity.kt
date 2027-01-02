package com.virtualstage

import android.Manifest
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.virtualstage.model.BackendMode
import com.virtualstage.model.RuntimeMode
import com.virtualstage.model.StageConstants
import com.virtualstage.receiver.StageNotificationHelper
import com.virtualstage.ui.AppsTab
import com.virtualstage.ui.ConsoleTab
import com.virtualstage.ui.DiagnosticLogsDialog
import com.virtualstage.ui.MainViewModel
import com.virtualstage.ui.ModuleDiagnosticsOverlay
import com.virtualstage.ui.ModuleStatusButton
import com.virtualstage.ui.RulesTab
import com.virtualstage.ui.theme.VirtualStageTheme
import com.virtualstage.ui.theme.StageDimensions
import com.virtualstage.ui.theme.ThemeSettings
import com.virtualstage.util.AppLocaleHelper
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull

private enum class MainTab(
    val labelRes: Int,
    val icon: ImageVector
) {
    CONSOLE(R.string.tab_console, Icons.Rounded.Dashboard),
    APPS(R.string.tab_apps, Icons.Rounded.Apps),
    RULES(R.string.tab_rules, Icons.Rounded.Settings)
}

private enum class DestinationLayout {
    StandardRail,
    CompactRail,
    BottomBar
}

data class PendingFullscreenPreviewRequest(
    val requestId: Long,
    val taskId: Int,
    val displayId: Int,
    val packageName: String
)

class MainActivity : ComponentActivity() {

    private val pendingFullscreenRequest = mutableStateOf<PendingFullscreenPreviewRequest?>(null)
    private var nextFullscreenReqId = 1L

    override fun attachBaseContext(newBase: Context) {
        val tag = ThemeSettings.readLanguageTag(newBase)
        val overrideConfig = AppLocaleHelper.legacyOverrideConfiguration(newBase, tag)
        super.attachBaseContext(
            if (overrideConfig != null) newBase.createConfigurationContext(overrideConfig) else newBase
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        ThemeSettings.load(this)
        AppLocaleHelper.syncDefaultLocale(ThemeSettings.languageTag)
        super.onCreate(savedInstanceState)
        consumeLaunchIntent(intent)
        setContent {
            VirtualStageTheme {
                VirtualStageScreen(
                    pendingFullscreenRequest = pendingFullscreenRequest.value,
                    onConsumeFullscreenRequest = { pendingFullscreenRequest.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeLaunchIntent(intent)
    }

    private fun consumeLaunchIntent(launchIntent: Intent?) {
        val req = parseFullscreenPreviewRequest(launchIntent, nextFullscreenReqId) ?: return
        nextFullscreenReqId++
        pendingFullscreenRequest.value = req
        launchIntent?.action = null
        launchIntent?.removeExtra(EXTRA_PREVIEW_TASK_ID)
        launchIntent?.removeExtra(EXTRA_PREVIEW_DISPLAY_ID)
        launchIntent?.removeExtra(EXTRA_PREVIEW_PACKAGE_NAME)
    }

    companion object {
        const val ACTION_OPEN_FULLSCREEN_PREVIEW = "com.virtualstage.ACTION_OPEN_FULLSCREEN_PREVIEW"
        private const val EXTRA_PREVIEW_TASK_ID = "preview_task_id"
        private const val EXTRA_PREVIEW_DISPLAY_ID = "preview_display_id"
        private const val EXTRA_PREVIEW_PACKAGE_NAME = "preview_package_name"

        fun buildOpenFullscreenPreviewIntent(
            context: Context,
            taskId: Int,
            displayId: Int,
            packageName: String
        ): Intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_FULLSCREEN_PREVIEW
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_PREVIEW_TASK_ID, taskId)
            putExtra(EXTRA_PREVIEW_DISPLAY_ID, displayId)
            putExtra(EXTRA_PREVIEW_PACKAGE_NAME, packageName)
        }

        internal fun parseFullscreenPreviewRequest(
            intent: Intent?,
            requestId: Long
        ): PendingFullscreenPreviewRequest? {
            if (intent?.action != ACTION_OPEN_FULLSCREEN_PREVIEW) return null
            val taskId = intent.getIntExtra(EXTRA_PREVIEW_TASK_ID, -1)
            val displayId = intent.getIntExtra(EXTRA_PREVIEW_DISPLAY_ID, -1)
            if (taskId <= 0 || displayId <= 0) return null
            return PendingFullscreenPreviewRequest(
                requestId = requestId,
                taskId = taskId,
                displayId = displayId,
                packageName = intent.getStringExtra(EXTRA_PREVIEW_PACKAGE_NAME).orEmpty()
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun VirtualStageScreen(
    pendingFullscreenRequest: PendingFullscreenPreviewRequest? = null,
    onConsumeFullscreenRequest: () -> Unit = {},
    vm: MainViewModel = viewModel()
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    var activeTab by rememberSaveable { mutableStateOf(MainTab.CONSOLE) }
    var showDiagnostics by rememberSaveable { mutableStateOf(false) }
    var showDiagnosticLogs by rememberSaveable { mutableStateOf(false) }

    val state by vm.uiState.collectAsStateWithLifecycle()
    val latestStagedCount by rememberUpdatedState(state.daemonStatus.stagedTasks.size)
    val latestBlackout by rememberUpdatedState(state.beacon?.blackoutActive == true)

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) vm.triggerRefresh()
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !StageNotificationHelper.hasNotificationPermission(context) &&
            !StageNotificationHelper.hasPromptedNotificationPermission(context)
        ) {
            StageNotificationHelper.markNotificationPermissionPrompted(context)
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val pagerState = rememberPagerState(initialPage = activeTab.ordinal) { MainTab.entries.size }
    var programmaticTarget by remember { mutableStateOf<Int?>(null) }
    val latestActiveTab by rememberUpdatedState(activeTab)
    val tabScrollSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()

    LaunchedEffect(pendingFullscreenRequest?.requestId) {
        if (pendingFullscreenRequest != null) {
            showDiagnostics = false
            showDiagnosticLogs = false
            activeTab = MainTab.CONSOLE
        }
    }

    LaunchedEffect(activeTab) {
        val target = activeTab.ordinal
        if (pagerState.currentPage != target) {
            programmaticTarget = target
            try {
                pagerState.animateScrollToPage(page = target, animationSpec = tabScrollSpec)
            } finally {
                if (programmaticTarget == target) {
                    programmaticTarget = null
                }
            }
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow {
            if (programmaticTarget != null) null else pagerState.currentPage
        }
            .filterNotNull()
            .collect { page ->
                val tab = MainTab.entries.getOrNull(page) ?: return@collect
                if (tab != latestActiveTab) {
                    activeTab = tab
                }
            }
    }

    LaunchedEffect(vm) {
        vm.toastEvents.collect { resId ->
            val msg = resources.getString(resId)
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    DisposableEffect(context, vm) {
        val resolver = context.contentResolver
        val uri = Settings.Global.getUriFor(StageConstants.SETTING_BEACON)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                vm.triggerRefresh()
            }
        }
        runCatching { resolver.registerContentObserver(uri, false, observer) }
        onDispose {
            runCatching { resolver.unregisterContentObserver(observer) }
        }
    }

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                vm.refreshAll()
                val intervalMs = if (latestStagedCount > 0 || latestBlackout) 1500L else 3500L
                delay(intervalMs)
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val navigation = when {
            maxWidth >= StageDimensions.standardRailMinWidth && maxHeight >= 480.dp -> DestinationLayout.StandardRail
            maxWidth >= StageDimensions.compactRailMinWidth && maxWidth > maxHeight -> DestinationLayout.CompactRail
            else -> DestinationLayout.BottomBar
        }
        val isWide = navigation != DestinationLayout.BottomBar
        val isShortHeight = maxHeight < 480.dp
        val stagedCount = state.daemonStatus.stagedTasks.size
        val stagedPackages = remember(state.daemonStatus.stagedTasks) {
            state.daemonStatus.stagedTasks.mapTo(mutableSetOf()) { it.packageName }
        }

        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    expandedHeight = if (isShortHeight) 48.dp else TopAppBarDefaults.TopAppBarExpandedHeight,
                    title = {
                        Text(
                            text = stringResource(R.string.app_name),
                            fontWeight = FontWeight.Bold
                        )
                    },
                    actions = {
                        ModuleStatusButton(
                            state = state,
                            onClick = { showDiagnostics = true }
                        )
                    }
                )
            },
            bottomBar = {
                if (navigation == DestinationLayout.BottomBar) {
                    NavigationBar {
                        MainTab.entries.forEach { tab ->
                            val selected = activeTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { activeTab = tab },
                                icon = { TabIcon(tab = tab, stagedCount = stagedCount) },
                                label = { Text(stringResource(tab.labelRes)) }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (navigation != DestinationLayout.BottomBar) {
                    NavigationRail {
                        MainTab.entries.forEach { tab ->
                            val selected = activeTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { activeTab = tab },
                                icon = { TabIcon(tab = tab, stagedCount = stagedCount) },
                                label = if (navigation == DestinationLayout.StandardRail) {
                                    { Text(stringResource(tab.labelRes)) }
                                } else {
                                    null
                                }
                            )
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                }

                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize(),
                    beyondViewportPageCount = 1
                ) { page ->
                    when (MainTab.entries[page]) {
                        MainTab.CONSOLE -> ConsoleTab(
                            isWide = isWide,
                            selfPackage = context.packageName,
                            homePackages = state.homePackages,
                            lsposedActive = state.lsposedActive,
                            rootAvailable = state.rootAvailable,
                            activeRuntimeMode = state.activeRuntimeMode,
                            shizukuAvailable = state.shizukuAvailable,
                            shizukuPermissionGranted = state.shizukuPermissionGranted,
                            beacon = state.beacon,
                            daemonStatus = state.daemonStatus,
                            sessionHistory = state.sessionHistory,
                            config = state.config,
                            installedApps = state.installedApps,
                            automationConfig = state.automationConfig,
                            isBatchStaging = state.isBatchStaging,
                            isStartingDaemon = state.isStartingDaemon,
                            onStartDaemon = vm::startDaemon,
                            onEnsureVd = vm::ensureVd,
                            onReleaseVd = vm::releaseVd,
                            onExitBlackout = vm::exitBlackout,
                            onRequestShizukuPermission = vm::requestShizukuPermission,
                            onStageTask = vm::stageTask,
                            onUnstageTask = { tid, bringToFront -> vm.unstageTask(tid, bringToFront) },
                            onUnstageAll = vm::unstageAll,
                            onResumeTask = vm::resumeStagedTask,
                            onToggleTaskMute = vm::toggleTaskMute,
                            onBindAdbDisplay = { did -> vm.bindAdbBridgeDisplay(did) },
                            onUnbindAdbDisplay = vm::unbindAdbBridgeDisplay,
                            onBatchStage = { pkgs, savePreset -> vm.batchStagePackages(pkgs, savePreset) },
                            onSaveBatchPreset = { pkgs -> vm.updateBatchStagePackages(pkgs, emitFeedback = true) },
                            onClearSessionHistory = vm::clearSessionHistory,
                            onOpenDiagnostics = { showDiagnostics = true },
                            pendingFullscreenRequest = pendingFullscreenRequest,
                            onConsumeFullscreenRequest = onConsumeFullscreenRequest
                        )

                        MainTab.APPS -> AppsTab(
                            isWide = isWide,
                            isShortHeight = isShortHeight,
                            installedApps = state.installedApps,
                            isLoadingApps = state.isLoadingApps,
                            whitelist = state.config.whitelistPackages,
                            stagedPackages = stagedPackages,
                            perAppPolicies = state.config.perAppPolicies,
                            globalConfig = state.config,
                            automationConfig = state.automationConfig,
                            onTogglePackage = vm::togglePackage,
                            onUpdateAppPolicy = { pkg, policy, enableAutoStage ->
                                vm.updateAppPolicy(pkg, policy, enableAutoStage)
                            },
                            onUpdateAppAdbRule = vm::updateAppAdbPortRule,
                            onClearWhitelist = vm::clearWhitelist,
                            isShizukuMode = state.activeRuntimeMode == RuntimeMode.SHIZUKU ||
                                state.config.backendMode == BackendMode.SHIZUKU,
                            onLaunchInVd = vm::launchPackageInVirtualDisplay
                        )

                        MainTab.RULES -> RulesTab(
                            isWide = isWide,
                            config = state.config,
                            automationConfig = state.automationConfig,
                            adbBridgeStatus = state.daemonStatus.adbBridge,
                            activeRuntimeMode = state.activeRuntimeMode,
                            shizukuAvailable = state.shizukuAvailable,
                            shizukuPermissionGranted = state.shizukuPermissionGranted,
                            shizukuBound = state.shizukuBound,
                            stagedTaskCount = stagedCount,
                            rootAvailable = state.rootAvailable == true,
                            isSwitchingBackend = state.isStartingDaemon,
                            blackoutCountdownSec = state.blackoutCountdownSec,
                            onChange = { vm.updateConfig(it) },
                            onImportAutomationConfig = vm::importAutomationConfig,
                            onSwitchBackendMode = vm::switchBackendMode,
                            onResetDefaults = vm::resetRules,
                            onTestBlackout5s = vm::testBlackout5s,
                            onToggleBlackout = vm::toggleBlackout,
                            onRequestShizukuPermission = vm::requestShizukuPermission,
                            onNotificationPermissionGranted = vm::triggerRefresh,
                            onUnbindAdbDisplay = vm::unbindAdbBridgeDisplay
                        )
                    }
                }
            }
        }

        if (showDiagnostics) {
            ModuleDiagnosticsOverlay(
                state = state,
                wide = isWide,
                onRefresh = vm::triggerRefresh,
                onStartDaemon = vm::startDaemon,
                onEnsureVd = vm::ensureVd,
                onReleaseVd = vm::releaseVd,
                onOpenLogs = {
                    showDiagnostics = false
                    vm.loadDiagnosticLogs()
                    showDiagnosticLogs = true
                },
                onDismiss = { showDiagnostics = false }
            )
        }

        if (showDiagnosticLogs) {
            DiagnosticLogsDialog(
                logs = state.diagnosticLogs,
                isLoading = state.isLoadingDiagnostics,
                onDismiss = { showDiagnosticLogs = false }
            )
        }
    }
}

@Composable
private fun TabIcon(tab: MainTab, stagedCount: Int) {
    if (tab == MainTab.CONSOLE && stagedCount > 0) {
        BadgedBox(
            badge = {
                Badge {
                    Text(stagedCount.toString())
                }
            }
        ) {
            Icon(imageVector = tab.icon, contentDescription = stringResource(tab.labelRes))
        }
    } else {
        Icon(imageVector = tab.icon, contentDescription = stringResource(tab.labelRes))
    }
}
