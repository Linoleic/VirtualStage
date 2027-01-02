package com.virtualstage.ui

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.virtualstage.R
import com.virtualstage.daemon.BackendSwitchCoordinator
import com.virtualstage.daemon.BackendSwitchOps
import com.virtualstage.daemon.BackendSwitchOutcome
import com.virtualstage.daemon.ConfigSaveStatus
import com.virtualstage.daemon.ConflatedConfigWriter
import com.virtualstage.daemon.ConflatedWriteOutcome
import com.virtualstage.daemon.DaemonClient
import com.virtualstage.daemon.OldBackendCheck
import com.virtualstage.daemon.ShizukuBridge
import com.virtualstage.model.AppAdbPortRule
import com.virtualstage.model.AppAutomationConfig
import com.virtualstage.model.BackendMode
import com.virtualstage.model.DaemonStatus
import com.virtualstage.model.RuntimeMode
import com.virtualstage.model.StageBeacon
import com.virtualstage.model.StageConfig
import com.virtualstage.model.StageConstants
import com.virtualstage.model.StageResult
import com.virtualstage.model.StageResultParser
import com.virtualstage.model.StageSessionRecord
import com.virtualstage.model.UnstageOutcome
import com.virtualstage.util.DiagnosticReportCollector
import com.virtualstage.util.SuHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class MainUiState(
    val lsposedActive: Boolean = false,
    val rootAvailable: Boolean? = null,
    val shizukuAvailable: Boolean = false,
    val shizukuPermissionGranted: Boolean = false,
    val shizukuBound: Boolean = false,
    val shizukuVersion: Int = -1,
    val activeRuntimeMode: RuntimeMode = RuntimeMode.NONE,
    val beacon: StageBeacon? = null,
    val daemonStatus: DaemonStatus = DaemonStatus(),
    val sessionHistory: List<StageSessionRecord> = emptyList(),
    val config: StageConfig = StageConfig(),
    val automationConfig: AppAutomationConfig = AppAutomationConfig(),
    val installedApps: List<AppEntry> = emptyList(),
    val homePackages: Set<String> = emptySet(),
    val isLoadingApps: Boolean = true,
    val isStartingDaemon: Boolean = false,
    val isBatchStaging: Boolean = false,
    val blackoutCountdownSec: Int = 0,
    val diagnosticLogs: String = "",
    val isLoadingDiagnostics: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(
        MainUiState(
            lsposedActive = SuHelper.isModuleActiveInLSPosed(),
            config = DaemonClient.readConfig(application),
            automationConfig = DaemonClient.readAutomationConfig(application)
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val toastChannel = Channel<Int>(Channel.BUFFERED)
    val toastEvents: Flow<Int> = toastChannel.receiveAsFlow()
    private val historyTracker = SessionHistorySyncTracker()
    private val configMutex = Mutex()
    @Volatile
    private var persistedBackendMode: BackendMode = _uiState.value.config.backendMode

    private val refreshRunner = SingleFlightRefreshRunner { doRefreshAll() }

    private val configWriter = ConflatedConfigWriter<StageConfig, ConfigSaveStatus>(
        mutex = configMutex,
        persist = { cfg ->
            val app = getApplication<Application>()
            val rootOk = _uiState.value.rootAvailable == true
            val prevMode = persistedBackendMode
            withContext(Dispatchers.IO) {
                val saveStatus = DaemonClient.saveConfigDetailed(app, cfg)
                persistedBackendMode = cfg.backendMode
                if (prevMode != cfg.backendMode) {
                    DaemonClient.cleanupUnusedBackend(cfg.backendMode, rootOk)
                    DaemonClient.ensureDaemonRunning(app)
                }
                saveStatus
            }
        }
    )

    private val automationWriter = ConflatedConfigWriter<AppAutomationConfig, ConfigSaveStatus>(
        mutex = configMutex,
        persist = { autoCfg ->
            val app = getApplication<Application>()
            val mode = _uiState.value.config.backendMode
            withContext(Dispatchers.IO) {
                DaemonClient.saveAutomationConfigDetailed(app, autoCfg, mode)
            }
        }
    )

    private val backendSwitchCoordinator = BackendSwitchCoordinator(
        ops = object : BackendSwitchOps {
            override suspend fun unstageAllOnCurrentBackend(): StageResult<UnstageOutcome> {
                val resp = DaemonClient.sendCommand("UNSTAGE_ALL")
                return StageResultParser.parseUnstageAllResult(resp)
            }

            override suspend fun queryOldBackendIdle(
                targetMode: BackendMode,
                rootAvailable: Boolean
            ): OldBackendCheck = DaemonClient.queryOldBackendIdle(targetMode, rootAvailable)

            override suspend fun stopUnusedOldBackend(
                targetMode: BackendMode,
                rootAvailable: Boolean
            ): Boolean = DaemonClient.cleanupUnusedBackend(targetMode, rootAvailable)

            override suspend fun persistConfig(config: StageConfig): ConfigSaveStatus {
                val app = getApplication<Application>()
                val status = DaemonClient.saveConfigDetailed(app, config)
                persistedBackendMode = config.backendMode
                return status
            }

            override suspend fun startAndVerifyTargetBackend(targetMode: BackendMode): Boolean {
                val app = getApplication<Application>()
                return DaemonClient.ensureDaemonRunning(app)
            }

            override suspend fun delayMs(ms: Long) {
                delay(ms)
            }
        }
    )

    init {
        viewModelScope.launch {
            ShizukuBridge.status.collect { snap ->
                _uiState.update {
                    it.copy(
                        shizukuAvailable = snap.binderAlive,
                        shizukuPermissionGranted = snap.permissionGranted,
                        shizukuBound = snap.serviceBound,
                        shizukuVersion = snap.shizukuVersion
                    )
                }
            }
        }
        viewModelScope.launch {
            val app = getApplication<Application>()
            val (homes, apps) = withContext(Dispatchers.IO) {
                val h = AppMetadataCache.loadHomePackages(app.packageManager)
                val a = AppMetadataCache.loadInstalledApps(app.packageManager, app.packageName)
                h to a
            }
            _uiState.update {
                it.copy(
                    homePackages = homes,
                    installedApps = apps,
                    isLoadingApps = false
                )
            }
        }
    }

    fun triggerRefresh() {
        refreshRunner.triggerAsync(viewModelScope)
    }

    fun loadDiagnosticLogs() {
        if (_uiState.value.isLoadingDiagnostics) return
        _uiState.update { it.copy(isLoadingDiagnostics = true) }
        val app = getApplication<Application>()
        viewModelScope.launch {
            val report = withContext(Dispatchers.IO) {
                DiagnosticReportCollector.collect(app)
            }
            _uiState.update {
                it.copy(
                    diagnosticLogs = report,
                    isLoadingDiagnostics = false
                )
            }
        }
    }

    suspend fun refreshAll() {
        refreshRunner.refresh()
    }

    private suspend fun doRefreshAll() {
        val app = getApplication<Application>()
        val needRootCheck = _uiState.value.rootAvailable == null
        val currentModePref = _uiState.value.config.backendMode
        val snapshot = withContext(Dispatchers.IO) {
            val ls = SuHelper.isModuleActiveInLSPosed()
            val rt = if (needRootCheck) SuHelper.isRootAvailable() else _uiState.value.rootAvailable
            val sz = ShizukuBridge.refreshStatus()
            val effectiveRoot = rt == true
            val shouldBindShizuku = (currentModePref == BackendMode.SHIZUKU || (currentModePref == BackendMode.AUTO && !effectiveRoot)) &&
                sz.binderAlive && sz.permissionGranted && !sz.serviceBound
            if (shouldBindShizuku) {
                ShizukuBridge.ensureBound(timeoutMs = 3500L)
            }
            val bc = DaemonClient.readBeacon(app)
            val st = DaemonClient.queryStatus()
            val runtimeMode = when {
                st.connected && st.mode.equals("shizuku", ignoreCase = true) -> RuntimeMode.SHIZUKU
                currentModePref == BackendMode.SHIZUKU && ShizukuBridge.isBound() -> RuntimeMode.SHIZUKU
                effectiveRoot && (ls || bc != null) -> RuntimeMode.ROOT_LSPOSED
                effectiveRoot -> RuntimeMode.ROOT_ONLY
                ShizukuBridge.isBound() -> RuntimeMode.SHIZUKU
                else -> RuntimeMode.NONE
            }
            val hist = if (historyTracker.shouldFetch(st.connected, st.sessionHistoryCount, st.sessionHistoryRevision)) {
                val fetched = DaemonClient.fetchSessionHistoryOrNull()
                historyTracker.onFetchResult(st.sessionHistoryCount, st.sessionHistoryRevision, fetched)
            } else {
                null
            }
            RefreshSnapshot(ls, rt, ShizukuBridge.refreshStatus(), runtimeMode, bc, st, hist)
        }
        _uiState.update { prev ->
            prev.copy(
                lsposedActive = snapshot.lsposedActive,
                rootAvailable = snapshot.rootAvailable ?: prev.rootAvailable,
                shizukuAvailable = snapshot.shizuku.binderAlive,
                shizukuPermissionGranted = snapshot.shizuku.permissionGranted,
                shizukuBound = snapshot.shizuku.serviceBound,
                shizukuVersion = snapshot.shizuku.shizukuVersion,
                activeRuntimeMode = snapshot.runtimeMode,
                beacon = snapshot.beacon,
                daemonStatus = snapshot.status,
                sessionHistory = snapshot.history ?: prev.sessionHistory
            )
        }
        if (snapshot.status.connected) {
            if (_uiState.value.config.persistentStageNotification) {
                com.virtualstage.receiver.StageNotificationHelper.syncStagedNotifications(app, snapshot.status)
            } else {
                com.virtualstage.receiver.StageNotificationHelper.cancelAllStagedNotifications(app)
            }
        }
    }

    fun requestShizukuPermission() {
        val ok = ShizukuBridge.requestPermission()
        if (!ok) {
            emitToast(R.string.shizuku_not_running)
        }
    }

    fun startDaemon() {
        if (_uiState.value.isStartingDaemon) return
        _uiState.update { it.copy(isStartingDaemon = true) }
        val app = getApplication<Application>()
        viewModelScope.launch {
            val started = withContext(Dispatchers.IO) {
                DaemonClient.ensureDaemonRunning(app)
            }
            _uiState.update { it.copy(isStartingDaemon = false) }
            emitToast(if (started) R.string.msg_daemon_started else R.string.msg_daemon_failed)
            refreshAll()
        }
    }

    fun ensureVd() {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                DaemonClient.ensureDaemonRunning(app)
                val resp = DaemonClient.sendCommand("ENSURE_VD")
                StageResultParser.parseStageTaskResult(resp, idKey = "vdId", flagKey = "created")
            }
            val outcome = result.getOrNull()
            if (outcome != null && outcome.status.connected) {
                _uiState.update { it.copy(daemonStatus = outcome.status) }
            }
            emitToast(if (outcome?.staged == true) R.string.msg_vd_created else R.string.msg_vd_create_failed)
            refreshAll()
        }
    }

    fun releaseVd() {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val resp = DaemonClient.sendCommand("RELEASE_VD")
                StageResultParser.parseStatusResult(resp)
            }
            val status = result.getOrNull()
            if (status != null && status.connected) {
                _uiState.update { it.copy(daemonStatus = status) }
            }
            emitToast(if (result.isSuccess) R.string.msg_vd_released else R.string.msg_vd_release_failed)
            refreshAll()
        }
    }

    fun testBlackout5s() {
        if (_uiState.value.blackoutCountdownSec != 0) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            DaemonClient.sendBlackoutBroadcast(app, StageConstants.ACTION_BLACKOUT_ON, "test_5s")
            emitToast(R.string.msg_blackout_5s_start)
            try {
                for (sec in 5 downTo 1) {
                    _uiState.update { it.copy(blackoutCountdownSec = sec) }
                    delay(1000L)
                }
            } finally {
                withContext(NonCancellable) {
                    DaemonClient.sendBlackoutBroadcast(app, StageConstants.ACTION_BLACKOUT_OFF, "test_5s_done")
                    _uiState.update { it.copy(blackoutCountdownSec = 0) }
                }
            }
            emitToast(R.string.msg_blackout_5s_done)
            refreshAll()
        }
    }

    fun toggleBlackout() {
        val app = getApplication<Application>()
        viewModelScope.launch {
            DaemonClient.sendBlackoutBroadcast(app, StageConstants.ACTION_BLACKOUT_TOGGLE, "ui_toggle")
            emitToast(R.string.msg_blackout_toggled)
            delay(250L)
            refreshAll()
        }
    }

    fun exitBlackout() {
        val app = getApplication<Application>()
        viewModelScope.launch {
            DaemonClient.sendBlackoutBroadcast(app, StageConstants.ACTION_BLACKOUT_OFF, "ui_exit")
            delay(200L)
            refreshAll()
        }
    }

    fun stageTask(taskId: Int) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                DaemonClient.ensureDaemonRunning(app)
                val resp = DaemonClient.sendCommand("STAGE_TASK $taskId")
                StageResultParser.parseStageTaskResult(resp)
            }
            val outcome = result.getOrNull()
            if (outcome != null && outcome.status.connected) {
                _uiState.update { it.copy(daemonStatus = outcome.status) }
            }
            emitToast(if (outcome?.staged == true) R.string.msg_task_staged else R.string.msg_stage_task_failed)
            refreshAll()
        }
    }

    fun launchPackageInVirtualDisplay(pkg: String) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                DaemonClient.ensureDaemonRunning(app)
                val resp = DaemonClient.sendCommand("LAUNCH_PKG $pkg")
                StageResultParser.parseStageTaskResult(resp, idKey = "launchedTaskId", flagKey = "launched")
            }
            val outcome = result.getOrNull()
            if (outcome != null && outcome.status.connected) {
                _uiState.update { it.copy(daemonStatus = outcome.status) }
            }
            emitToast(if (outcome?.staged == true) R.string.msg_task_staged else R.string.msg_launch_vd_failed)
            refreshAll()
        }
    }

    fun unstageTask(taskId: Int, bringToFront: Boolean = false) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val cmd = if (bringToFront) "UNSTAGE $taskId" else "UNSTAGE_BG $taskId"
                val resp = DaemonClient.sendCommand(cmd)
                StageResultParser.parseUnstageSingleResult(resp, taskId)
            }
            val outcome = result.getOrNull()
            if (outcome != null && outcome.status.connected) {
                _uiState.update { it.copy(daemonStatus = outcome.status) }
            }
            emitToast(if (outcome?.unstagedAll == true) R.string.msg_task_unstaged else R.string.msg_unstage_task_failed)
            refreshAll()
        }
    }

    fun resumeStagedTask(taskId: Int, displayId: Int) {
        viewModelScope.launch {
            val status = withContext(Dispatchers.IO) {
                val resp = DaemonClient.sendCommand("RESUME_TASK $taskId $displayId")
                DaemonStatus.fromJson(resp)
            }
            if (status.connected) {
                _uiState.update { it.copy(daemonStatus = status) }
            }
            refreshAll()
        }
    }

    fun unstageAll() {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val resp = DaemonClient.sendCommand("UNSTAGE_ALL")
                StageResultParser.parseUnstageAllResult(resp)
            }
            val outcome = result.getOrNull()
            if (outcome != null && outcome.status.connected) {
                _uiState.update { it.copy(daemonStatus = outcome.status) }
            }
            val toastRes = when {
                outcome != null && outcome.unstagedAll -> R.string.msg_all_unstaged
                outcome != null -> R.string.msg_unstage_partial_failed
                else -> R.string.msg_unstage_task_failed
            }
            emitToast(toastRes)
            refreshAll()
        }
    }

    fun toggleTaskMute(taskId: Int, muted: Boolean) {
        viewModelScope.launch {
            val status = withContext(Dispatchers.IO) {
                DaemonClient.setTaskMuted(taskId, muted)
            }
            if (status != null && status.connected) {
                _uiState.update { it.copy(daemonStatus = status) }
                emitToast(if (muted) R.string.msg_task_muted else R.string.msg_task_unmuted)
            } else {
                emitToast(R.string.msg_mute_task_failed)
            }
            refreshAll()
        }
    }

    fun bindAdbBridgeDisplay(displayId: Int, port: Int = 0) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val cmd = if (port > 0) "ADB_BIND $displayId $port" else "ADB_BIND $displayId"
                StageResultParser.parseAdbBindResult(DaemonClient.sendCommand(cmd))
            }
            val outcome = result.getOrNull()
            if (outcome != null && outcome.status.connected) {
                _uiState.update { it.copy(daemonStatus = outcome.status) }
            }
            emitToast(if (outcome?.ok == true) R.string.msg_adb_bind_ok else R.string.msg_adb_bind_failed)
            refreshAll()
        }
    }

    fun unbindAdbBridgeDisplay(displayId: Int) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                StageResultParser.parseAdbUnbindResult(DaemonClient.sendCommand("ADB_UNBIND $displayId"))
            }
            val outcome = result.getOrNull()
            if (outcome != null && outcome.status.connected) {
                _uiState.update { it.copy(daemonStatus = outcome.status) }
            }
            emitToast(if (outcome?.ok == true) R.string.msg_adb_unbind_ok else R.string.msg_adb_unbind_failed)
            refreshAll()
        }
    }

    fun clearSessionHistory() {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                DaemonClient.clearSessionHistory()
            }
            if (ok) {
                historyTracker.onCleared()
                _uiState.update { it.copy(sessionHistory = emptyList()) }
                emitToast(R.string.msg_history_cleared)
            } else {
                emitToast(R.string.msg_history_clear_failed)
            }
            refreshAll()
        }
    }

    fun togglePackage(pkg: String, enable: Boolean) {
        val current = _uiState.value.config
        val next = current.whitelistPackages.toMutableSet()
        if (enable) next.add(pkg) else next.remove(pkg)
        updateConfig(current.copy(whitelistPackages = next))
    }

    fun clearWhitelist() {
        updateConfig(_uiState.value.config.copy(whitelistPackages = emptySet()))
    }

    fun updateAppPolicy(
        pkg: String,
        policy: com.virtualstage.model.AppStagePolicy?,
        enableWhitelist: Boolean? = null
    ) {
        val current = _uiState.value.config
        val nextPolicies = current.perAppPolicies.toMutableMap()
        if (policy == null || policy.isDefault()) {
            nextPolicies.remove(pkg)
        } else {
            nextPolicies[pkg] = policy
        }
        val nextWhitelist = when (enableWhitelist) {
            true -> current.whitelistPackages + pkg
            false -> current.whitelistPackages - pkg
            null -> current.whitelistPackages
        }
        updateConfig(current.copy(whitelistPackages = nextWhitelist, perAppPolicies = nextPolicies))
    }

    fun updateAppAdbPortRule(pkg: String, rule: AppAdbPortRule?) {
        val current = _uiState.value.automationConfig
        val nextRules = current.adbPortRules.toMutableMap()
        if (rule == null || rule.isDefault()) {
            nextRules.remove(pkg)
        } else {
            nextRules[pkg] = rule
        }
        if (nextRules == current.adbPortRules) return
        updateAutomationConfig(current.copy(adbPortRules = nextRules), emitFeedback = false)
    }

    fun updateBatchStagePackages(packages: List<String>, emitFeedback: Boolean = true) {
        val current = _uiState.value.automationConfig
        val normalized = packages.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        updateAutomationConfig(
            current.copy(batchStagePackages = normalized),
            feedbackRes = R.string.msg_batch_preset_saved,
            emitFeedback = emitFeedback
        )
    }

    fun importAutomationConfig(autoCfg: AppAutomationConfig) {
        updateAutomationConfig(autoCfg, emitFeedback = false)
    }

    fun batchStagePackages(packages: List<String>, saveAsPreset: Boolean = false) {
        val normalized = packages.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (normalized.isEmpty() || _uiState.value.isBatchStaging) return
        if (saveAsPreset) {
            updateBatchStagePackages(normalized, emitFeedback = false)
        }
        val app = getApplication<Application>()
        _uiState.update { it.copy(isBatchStaging = true) }
        viewModelScope.launch {
            var okCount = 0
            var skippedCount = 0
            var failCount = 0
            try {
                withContext(Dispatchers.IO) {
                    DaemonClient.ensureDaemonRunning(app)
                    val initialStatus = DaemonClient.queryStatus()
                    val alreadyStaged = initialStatus.stagedTasks.map { it.packageName }.toMutableSet()
                    for (pkg in normalized) {
                        if (pkg in alreadyStaged) {
                            skippedCount++
                            continue
                        }
                        val resp = DaemonClient.sendCommand("LAUNCH_PKG $pkg")
                        val outcome = StageResultParser.parseStageTaskResult(
                            resp,
                            idKey = "launchedTaskId",
                            flagKey = "launched"
                        ).getOrNull()
                        if (outcome != null && outcome.status.connected) {
                            _uiState.update { it.copy(daemonStatus = outcome.status) }
                        }
                        if (outcome?.staged == true) {
                            okCount++
                            alreadyStaged.add(pkg)
                        } else {
                            failCount++
                        }
                    }
                }
            } finally {
                _uiState.update { it.copy(isBatchStaging = false) }
            }
            when {
                okCount == 0 && failCount == 0 && skippedCount > 0 ->
                    emitToast(R.string.msg_batch_stage_already_running)
                failCount == 0 && okCount > 0 ->
                    emitToast(R.string.msg_batch_stage_ok)
                okCount > 0 && failCount > 0 ->
                    emitToast(R.string.msg_batch_stage_partial)
                else ->
                    emitToast(R.string.msg_batch_stage_failed)
            }
            refreshAll()
        }
    }

    private fun updateAutomationConfig(
        newAutoCfg: AppAutomationConfig,
        @StringRes feedbackRes: Int = R.string.msg_config_saved,
        emitFeedback: Boolean = true
    ) {
        _uiState.update { it.copy(automationConfig = newAutoCfg) }
        viewModelScope.launch {
            val writeOutcome = automationWriter.submit(newAutoCfg)
            if (writeOutcome is ConflatedWriteOutcome.Applied && emitFeedback) {
                emitToast(feedbackRes)
            }
            refreshAll()
        }
    }

    fun switchBackendMode(targetMode: BackendMode, unstageFirst: Boolean = false) {
        val previousCfg = _uiState.value.config
        if (previousCfg.backendMode == targetMode) return
        val rootOk = _uiState.value.rootAvailable == true
        val optimisticCfg = previousCfg.copy(backendMode = targetMode)
        _uiState.update { it.copy(config = optimisticCfg, isStartingDaemon = true) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                configMutex.withLock {
                    backendSwitchCoordinator.executeSwitch(
                        previousConfig = previousCfg,
                        targetMode = targetMode,
                        unstageFirst = unstageFirst,
                        rootAvailable = rootOk
                    )
                }
            }
            when (outcome) {
                is BackendSwitchOutcome.SwitchedAndReady -> {
                    _uiState.update { it.copy(isStartingDaemon = false) }
                    emitToast(R.string.msg_config_saved)
                }
                is BackendSwitchOutcome.SwitchedPendingTargetSetup -> {
                    _uiState.update { it.copy(isStartingDaemon = false) }
                    emitToast(R.string.msg_backend_switched_pending)
                }
                is BackendSwitchOutcome.RolledBack -> {
                    DaemonClient.setPreferredBackendMode(outcome.restoredMode)
                    _uiState.update {
                        it.copy(
                            config = previousCfg.copy(backendMode = outcome.restoredMode),
                            isStartingDaemon = false
                        )
                    }
                    emitToast(R.string.msg_backend_switch_rollback)
                }
            }
            refreshAll()
        }
    }

    fun updateConfig(newCfg: StageConfig, @StringRes feedbackRes: Int = R.string.msg_config_saved) {
        _uiState.update { it.copy(config = newCfg) }
        val app = getApplication<Application>()
        if (!newCfg.persistentStageNotification) {
            com.virtualstage.receiver.StageNotificationHelper.cancelAllStagedNotifications(app)
        }
        viewModelScope.launch {
            val writeOutcome = configWriter.submit(newCfg)
            if (writeOutcome is ConflatedWriteOutcome.Applied) {
                val toastRes = when (writeOutcome.result) {
                    ConfigSaveStatus.SYNCED,
                    ConfigSaveStatus.APPLIED_SHIZUKU_ONLY -> feedbackRes
                    ConfigSaveStatus.LOCAL_ONLY_PENDING_SYNC -> {
                        val snap = _uiState.value
                        if (snap.activeRuntimeMode == RuntimeMode.NONE &&
                            snap.rootAvailable != true &&
                            !snap.shizukuBound
                        ) {
                            R.string.msg_config_saved_local_pending
                        } else {
                            R.string.msg_config_failed
                        }
                    }
                }
                emitToast(toastRes)
                refreshAll()
            }
        }
    }

    fun resetRules() {
        val current = _uiState.value.config
        updateConfig(
            StageConfig(
                whitelistPackages = current.whitelistPackages,
                perAppPolicies = current.perAppPolicies
            ),
            feedbackRes = R.string.msg_rules_reset
        )
    }

    private fun emitToast(@StringRes resId: Int) {
        toastChannel.trySend(resId)
    }

    private data class RefreshSnapshot(
        val lsposedActive: Boolean,
        val rootAvailable: Boolean?,
        val shizuku: com.virtualstage.daemon.ShizukuStatusSnapshot,
        val runtimeMode: RuntimeMode,
        val beacon: StageBeacon?,
        val status: DaemonStatus,
        val history: List<StageSessionRecord>?
    )
}
