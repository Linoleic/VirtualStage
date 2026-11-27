package com.phantomstage

import android.content.Context
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Tune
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.Alignment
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
import com.phantomstage.model.StageConstants
import com.phantomstage.ui.AppsTab
import com.phantomstage.ui.ConsoleTab
import com.phantomstage.ui.DiagnosticLogsDialog
import com.phantomstage.ui.MainViewModel
import com.phantomstage.ui.ModuleDiagnosticsOverlay
import com.phantomstage.ui.ModuleStatusButton
import com.phantomstage.ui.RulesTab
import com.phantomstage.ui.theme.PhantomStageTheme
import com.phantomstage.ui.theme.StageDimensions
import com.phantomstage.ui.theme.ThemeSettings
import com.phantomstage.util.AppLocaleHelper
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull

private enum class MainTab(
    val labelRes: Int,
    val icon: ImageVector
) {
    CONSOLE(R.string.tab_console, Icons.Rounded.Dashboard),
    APPS(R.string.tab_apps, Icons.Rounded.Apps),
    RULES(R.string.tab_rules, Icons.Rounded.Tune)
}

private enum class DestinationLayout {
    StandardRail,
    CompactRail,
    BottomBar
}

class MainActivity : ComponentActivity() {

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
        setContent {
            PhantomStageTheme {
                PhantomStageScreen()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PhantomStageScreen(vm: MainViewModel = viewModel()) {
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

    val pagerState = rememberPagerState(initialPage = activeTab.ordinal) { MainTab.entries.size }
    var programmaticTarget by remember { mutableStateOf<Int?>(null) }
    val latestActiveTab by rememberUpdatedState(activeTab)
    val tabScrollSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()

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
        val stagedCount = state.daemonStatus.stagedTasks.size
        val stagedPackages = remember(state.daemonStatus.stagedTasks) {
            state.daemonStatus.stagedTasks.mapTo(mutableSetOf()) { it.packageName }
        }

        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.app_name),
                                fontWeight = FontWeight.Bold
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer
                            ) {
                                Text(
                                    text = BuildConfig.VERSION_NAME,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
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
                            beacon = state.beacon,
                            daemonStatus = state.daemonStatus,
                            config = state.config,
                            isStartingDaemon = state.isStartingDaemon,
                            blackoutCountdownSec = state.blackoutCountdownSec,
                            onStartDaemon = vm::startDaemon,
                            onEnsureVd = vm::ensureVd,
                            onReleaseVd = vm::releaseVd,
                            onTestBlackout5s = vm::testBlackout5s,
                            onToggleBlackout = vm::toggleBlackout,
                            onExitBlackout = vm::exitBlackout,
                            onStageTask = vm::stageTask,
                            onUnstageTask = vm::unstageTask,
                            onUnstageAll = vm::unstageAll,
                            onOpenDiagnostics = { showDiagnostics = true }
                        )

                        MainTab.APPS -> AppsTab(
                            isWide = isWide,
                            installedApps = state.installedApps,
                            isLoadingApps = state.isLoadingApps,
                            whitelist = state.config.whitelistPackages,
                            stagedPackages = stagedPackages,
                            onTogglePackage = vm::togglePackage,
                            onClearWhitelist = vm::clearWhitelist
                        )

                        MainTab.RULES -> RulesTab(
                            isWide = isWide,
                            config = state.config,
                            onChange = { vm.updateConfig(it) },
                            onResetDefaults = vm::resetRules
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
