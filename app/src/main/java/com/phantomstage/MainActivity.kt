package com.phantomstage

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.phantomstage.daemon.DaemonClient
import com.phantomstage.model.DaemonStatus
import com.phantomstage.model.StageBeacon
import com.phantomstage.model.StageConfig
import com.phantomstage.model.StageConstants
import com.phantomstage.ui.AppEntry
import com.phantomstage.ui.AppMetadataCache
import com.phantomstage.ui.AppsTab
import com.phantomstage.ui.ConsoleTab
import com.phantomstage.ui.RulesTab
import com.phantomstage.ui.theme.PhantomStageTheme
import com.phantomstage.util.SuHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class MainTab(
    val labelRes: Int,
    val icon: ImageVector
) {
    CONSOLE(R.string.tab_console, Icons.Rounded.Dashboard),
    APPS(R.string.tab_apps, Icons.Rounded.Apps),
    RULES(R.string.tab_rules, Icons.Rounded.Tune)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            PhantomStageTheme {
                PhantomStageScreen(activity = this)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhantomStageScreen(activity: ComponentActivity) {
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }

    var activeTab by rememberSaveable { mutableStateOf(MainTab.CONSOLE) }
    var lsposedActive by remember { mutableStateOf(SuHelper.isModuleActiveInLSPosed()) }
    var rootAvailable by remember { mutableStateOf<Boolean?>(null) }
    var beacon by remember { mutableStateOf<StageBeacon?>(null) }
    var daemonStatus by remember { mutableStateOf(DaemonStatus()) }
    var config by remember { mutableStateOf(DaemonClient.readConfig(activity)) }
    var installedApps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var homePackages by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isLoadingApps by remember { mutableStateOf(true) }
    var isStartingDaemon by remember { mutableStateOf(false) }
    var blackoutCountdownSec by remember { mutableIntStateOf(0) }

    fun showToastMessage(resId: Int) {
        val msg = activity.getString(resId)
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    suspend fun refreshAll() {
        withContext(Dispatchers.IO) {
            lsposedActive = SuHelper.isModuleActiveInLSPosed()
            if (rootAvailable == null) {
                rootAvailable = SuHelper.isRootAvailable()
            }
            beacon = DaemonClient.readBeacon(activity)
            daemonStatus = DaemonClient.queryStatus()
        }
    }

    LaunchedEffect(Unit) {
        homePackages = AppMetadataCache.loadHomePackages(activity.packageManager)
        installedApps = AppMetadataCache.loadInstalledApps(activity.packageManager, activity.packageName)
        isLoadingApps = false
    }

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                refreshAll()
                delay(1500L)
            }
        }
    }

    fun updateConfig(newCfg: StageConfig, feedbackRes: Int = R.string.msg_config_saved) {
        config = newCfg
        scope.launch(Dispatchers.IO) {
            val ok = DaemonClient.saveConfig(activity, newCfg)
            showToastMessage(if (ok) feedbackRes else R.string.msg_config_failed)
            refreshAll()
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWide = maxWidth >= 720.dp
        val stagedCount = daemonStatus.stagedTasks.size
        val stagedPackages = remember(daemonStatus.stagedTasks) {
            daemonStatus.stagedTasks.mapTo(mutableSetOf()) { it.packageName }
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
                    }
                )
            },
            bottomBar = {
                if (!isWide) {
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
                if (isWide) {
                    NavigationRail {
                        MainTab.entries.forEach { tab ->
                            val selected = activeTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { activeTab = tab },
                                icon = { TabIcon(tab = tab, stagedCount = stagedCount) },
                                label = { Text(stringResource(tab.labelRes)) }
                            )
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    when (activeTab) {
                        MainTab.CONSOLE -> ConsoleTab(
                            isWide = isWide,
                            selfPackage = activity.packageName,
                            homePackages = homePackages,
                            lsposedActive = lsposedActive,
                            rootAvailable = rootAvailable,
                            beacon = beacon,
                            daemonStatus = daemonStatus,
                            config = config,
                            isStartingDaemon = isStartingDaemon,
                            blackoutCountdownSec = blackoutCountdownSec,
                            onStartDaemon = {
                                if (!isStartingDaemon) {
                                    isStartingDaemon = true
                                    scope.launch {
                                        val started = withContext(Dispatchers.IO) {
                                            DaemonClient.ensureDaemonRunning(activity)
                                        }
                                        isStartingDaemon = false
                                        showToastMessage(
                                            if (started) R.string.msg_daemon_started else R.string.msg_daemon_failed
                                        )
                                        refreshAll()
                                    }
                                }
                            },
                            onEnsureVd = {
                                scope.launch(Dispatchers.IO) {
                                    DaemonClient.ensureDaemonRunning(activity)
                                    DaemonClient.sendCommand("ENSURE_VD")
                                    showToastMessage(R.string.msg_vd_created)
                                    refreshAll()
                                }
                            },
                            onReleaseVd = {
                                scope.launch(Dispatchers.IO) {
                                    DaemonClient.sendCommand("RELEASE_VD")
                                    showToastMessage(R.string.msg_vd_released)
                                    refreshAll()
                                }
                            },
                            onTestBlackout5s = {
                                if (blackoutCountdownSec == 0) {
                                    scope.launch {
                                        DaemonClient.sendBlackoutBroadcast(
                                            activity.applicationContext,
                                            StageConstants.ACTION_BLACKOUT_ON,
                                            "test_5s"
                                        )
                                        showToastMessage(R.string.msg_blackout_5s_start)
                                        try {
                                            for (sec in 5 downTo 1) {
                                                blackoutCountdownSec = sec
                                                delay(1000L)
                                            }
                                        } finally {
                                            withContext(NonCancellable) {
                                                DaemonClient.sendBlackoutBroadcast(
                                                    activity.applicationContext,
                                                    StageConstants.ACTION_BLACKOUT_OFF,
                                                    "test_5s_done"
                                                )
                                                blackoutCountdownSec = 0
                                            }
                                        }
                                        showToastMessage(R.string.msg_blackout_5s_done)
                                        refreshAll()
                                    }
                                }
                            },
                            onToggleBlackout = {
                                scope.launch {
                                    DaemonClient.sendBlackoutBroadcast(
                                        activity.applicationContext,
                                        StageConstants.ACTION_BLACKOUT_TOGGLE,
                                        "ui_toggle"
                                    )
                                    showToastMessage(R.string.msg_blackout_toggled)
                                    delay(250L)
                                    refreshAll()
                                }
                            },
                            onExitBlackout = {
                                scope.launch {
                                    DaemonClient.sendBlackoutBroadcast(
                                        activity.applicationContext,
                                        StageConstants.ACTION_BLACKOUT_OFF,
                                        "ui_exit"
                                    )
                                    delay(200L)
                                    refreshAll()
                                }
                            },
                            onStageTask = { taskId ->
                                scope.launch(Dispatchers.IO) {
                                    DaemonClient.ensureDaemonRunning(activity)
                                    DaemonClient.sendCommand("STAGE_TASK $taskId")
                                    showToastMessage(R.string.msg_task_staged)
                                    refreshAll()
                                }
                            },
                            onUnstageTask = { taskId ->
                                scope.launch(Dispatchers.IO) {
                                    DaemonClient.sendCommand("UNSTAGE $taskId")
                                    showToastMessage(R.string.msg_task_unstaged)
                                    refreshAll()
                                }
                            },
                            onUnstageAll = {
                                scope.launch(Dispatchers.IO) {
                                    DaemonClient.sendCommand("UNSTAGE_ALL")
                                    showToastMessage(R.string.msg_all_unstaged)
                                    refreshAll()
                                }
                            }
                        )

                        MainTab.APPS -> AppsTab(
                            isWide = isWide,
                            installedApps = installedApps,
                            isLoadingApps = isLoadingApps,
                            whitelist = config.whitelistPackages,
                            stagedPackages = stagedPackages,
                            onTogglePackage = { pkg, enable ->
                                val next = config.whitelistPackages.toMutableSet()
                                if (enable) next.add(pkg) else next.remove(pkg)
                                updateConfig(config.copy(whitelistPackages = next))
                            },
                            onClearWhitelist = {
                                updateConfig(config.copy(whitelistPackages = emptySet()))
                            }
                        )

                        MainTab.RULES -> RulesTab(
                            isWide = isWide,
                            config = config,
                            onChange = { updateConfig(it) },
                            onResetDefaults = {
                                updateConfig(
                                    StageConfig(whitelistPackages = config.whitelistPackages),
                                    feedbackRes = R.string.msg_rules_reset
                                )
                            }
                        )
                    }
                }
            }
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
