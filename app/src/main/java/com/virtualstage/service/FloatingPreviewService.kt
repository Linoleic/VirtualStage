package com.virtualstage.service

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.virtualstage.MainActivity
import com.virtualstage.R
import com.virtualstage.daemon.DaemonClient
import com.virtualstage.receiver.StageNotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class FloatingPreviewService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private var density: Float = 1f
    private var touchSlopPx: Float = 12f

    private var taskId: Int = -1
    private var displayId: Int = -1
    private var packageNameTarget: String = ""
    private var appLabel: String = ""

    private var currentShortEdgeDp = FloatingPreviewMath.DEFAULT_SHORT_EDGE_DP
    private var collapsed = false
    private val touchMode = FloatingPreviewTouchMode()
    private val touchInteractive: Boolean
        get() = touchMode.interactive

    private var overlayAdded = false
    private var savedWinX: Int? = null
    private var savedWinY: Int? = null
    private lateinit var layoutParams: WindowManager.LayoutParams
    private lateinit var views: FloatingOverlayViewHolder
    private lateinit var streamController: FloatingPreviewStreamController

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        density = resources.displayMetrics.density.coerceAtLeast(1f)
        touchSlopPx = ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        loadWindowPrefs()

        streamController = FloatingPreviewStreamController(
            scope = serviceScope,
            listener = object : FloatingPreviewStreamController.Listener {
                override fun onGeometryChanged(width: Int, height: Int, rotation: Int) {
                    updateViewportDimensions()
                }

                override fun onFpsChanged(fps: Int) {
                    updateHeaderTexts()
                }

                override fun onStreamClosed() {
                    stopSelf()
                }
            }
        )

        views = FloatingOverlayViewHolder(
            context = this,
            density = density,
            callbacks = object : FloatingOverlayViewHolder.Callbacks {
                override fun onToggleTouch() {
                    touchMode.toggle()
                    views.updateTouchButtonAppearance(touchInteractive)
                    updateHeaderTexts()
                    views.updateCardBorder(touchInteractive)
                    views.showFeedbackPill(
                        text = getString(
                            if (touchInteractive) R.string.floating_hint_touch_on else R.string.floating_hint_touch_off
                        ),
                        scope = serviceScope
                    )
                }

                override fun onExpandFullscreen() {
                    expandToFullscreenPreview()
                }

                override fun onCollapse() {
                    setCollapsed(true)
                }

                override fun onReturnToMain() {
                    returnToMainDisplay()
                }

                override fun onClose() {
                    stopSelf()
                }
            }
        )

        views.textureView.surfaceTextureListener = streamController.createSurfaceTextureListener(views.textureView)

        val gestures = FloatingOverlayGestures(
            context = this,
            density = density,
            touchSlopPx = touchSlopPx,
            callbacks = object : FloatingOverlayGestures.Callbacks {
                override fun getLayoutX(): Int = layoutParams.x
                override fun getLayoutY(): Int = layoutParams.y
                override fun setWindowPosition(x: Int, y: Int, updateLayout: Boolean) {
                    layoutParams.x = x
                    layoutParams.y = y
                    if (updateLayout && overlayAdded) {
                        windowManager.updateViewLayout(views.rootContainer, layoutParams)
                    }
                }
                override fun moveOverlayWindow(targetX: Int, targetY: Int) = this@FloatingPreviewService.moveOverlayWindow(targetX, targetY)
                override fun saveWindowPrefs() = this@FloatingPreviewService.saveWindowPrefs()
                override fun getCurrentShortEdgeDp(): Float = currentShortEdgeDp
                override fun setCurrentShortEdgeDp(shortEdgeDp: Float) {
                    currentShortEdgeDp = shortEdgeDp
                }
                override fun getViewportWidth(): Int = views.viewport.width
                override fun getViewportHeight(): Int = views.viewport.height
                override fun setViewportSize(widthPx: Int, heightPx: Int) = views.setViewportSize(widthPx, heightPx)
                override fun getDisplaySize(): Pair<Int, Int> = streamController.displayW to streamController.displayH
                override fun isTouchInteractive(): Boolean = touchInteractive
                override fun getInputSession(): DaemonClient.InputSession? = streamController.inputSession
                override fun onExpandFromBubble() = setCollapsed(false)
                override fun onReturnToMain() = returnToMainDisplay()
                override fun onExpandFullscreen() = expandToFullscreenPreview()
                override fun onResizeVisual(resizing: Boolean, fullscreenArmed: Boolean) {
                    views.updateCardBorder(touchInteractive, resizing = resizing, fullscreenArmed = fullscreenArmed)
                }
                override fun onShowFeedback(text: String, autoHideMs: Long) {
                    views.showFeedbackPill(text, autoHideMs, serviceScope)
                }
                override fun onHideFeedbackDelayed(delayMs: Long) {
                    views.hideFeedbackDelayed(delayMs, serviceScope)
                }
                override fun onHideFeedbackNow() {
                    views.hideFeedbackPill()
                }
            }
        )
        gestures.attachAll(views)

        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = savedWinX ?: dp(16)
            y = savedWinY ?: dp(96)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val nextTaskId = intent?.getIntExtra(EXTRA_TASK_ID, -1) ?: -1
        val nextDisplayId = intent?.getIntExtra(EXTRA_DISPLAY_ID, -1) ?: -1
        val nextPkg = intent?.getStringExtra(EXTRA_PACKAGE_NAME).orEmpty()
        val nextLabel = intent?.getStringExtra(EXTRA_APP_LABEL).orEmpty().ifBlank { nextPkg }

        promoteToForeground(nextLabel.ifBlank { getString(R.string.app_name) }, nextDisplayId.coerceAtLeast(0))

        if (nextTaskId <= 0 || nextDisplayId <= 0 || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        val displayChanged = nextDisplayId != displayId
        taskId = nextTaskId
        displayId = nextDisplayId
        packageNameTarget = nextPkg
        appLabel = nextLabel
        _activeDisplayId.value = displayId

        if (displayChanged) {
            streamController.resetForNewDisplay()
        }

        collapsed = false
        touchMode.syncForStart(
            defaultInteractive = FloatingPreviewPreferences.touchOnOpen(this),
            overlayAdded = overlayAdded,
            displayChanged = displayChanged
        )
        views.updateTouchButtonAppearance(touchInteractive)
        views.updateCardBorder(touchInteractive)
        updateHeaderTexts()
        views.updateBubbleIcon(packageNameTarget)
        attachOrUpdateOverlay()
        views.applyCollapsedState(collapsed)
        restartStream()

        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        _activeDisplayId.value = null
        stopStreamAndInput()
        serviceScope.cancel()
        if (overlayAdded) {
            runCatching { windowManager.removeView(views.rootContainer) }
            overlayAdded = false
        }
        streamController.releaseSurface()
        super.onDestroy()
    }

    private fun promoteToForeground(label: String, dId: Int) {
        val stopIntent = Intent(this, FloatingPreviewService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = StageNotificationHelper.buildFloatingPreviewNotification(
            context = this,
            appLabel = label,
            displayId = dId,
            stopPendingIntent = stopPending
        )
        val fgsType = if (Build.VERSION.SDK_INT >= 34) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, StageNotificationHelper.NOTIF_ID_FLOATING, notif, fgsType)
    }

    private fun updateHeaderTexts() {
        views.updateHeaderTexts(appLabel, displayId, touchInteractive, streamController.measuredFps)
    }

    private fun attachOrUpdateOverlay() {
        updateViewportDimensions()
        if (!overlayAdded) {
            windowManager.addView(views.rootContainer, layoutParams)
            overlayAdded = true
        } else {
            windowManager.updateViewLayout(views.rootContainer, layoutParams)
        }
    }

    private fun updateViewportDimensions() {
        val metrics = resources.displayMetrics
        val box = FloatingPreviewMath.computeVideoBoxForShortEdgeDp(
            displayW = streamController.displayW,
            displayH = streamController.displayH,
            shortEdgeDp = currentShortEdgeDp,
            density = density,
            screenW = metrics.widthPixels,
            screenH = metrics.heightPixels,
            topBarPx = dp(35)
        )
        views.setViewportSize(box.width, box.height)
        if (overlayAdded && !collapsed) {
            val clamped = FloatingPreviewMath.clampWindowPosition(
                x = layoutParams.x,
                y = layoutParams.y,
                winW = box.width,
                winH = box.height + dp(36),
                screenW = metrics.widthPixels,
                screenH = metrics.heightPixels,
                marginPx = dp(8)
            )
            layoutParams.x = clamped.x
            layoutParams.y = clamped.y
            windowManager.updateViewLayout(views.rootContainer, layoutParams)
        }
    }

    private fun loadWindowPrefs() {
        val prefs = getSharedPreferences(FloatingPreviewPreferences.FILE_NAME, MODE_PRIVATE)
        val storedShort = prefs.getFloat(KEY_SHORT_EDGE_DP, FloatingPreviewMath.DEFAULT_SHORT_EDGE_DP)
        currentShortEdgeDp = storedShort.coerceAtLeast(FloatingPreviewMath.MIN_SHORT_EDGE_DP)
        if (prefs.contains(KEY_WIN_X) && prefs.contains(KEY_WIN_Y)) {
            savedWinX = prefs.getInt(KEY_WIN_X, dp(16))
            savedWinY = prefs.getInt(KEY_WIN_Y, dp(96))
        }
    }

    private fun saveWindowPrefs() {
        if (!::layoutParams.isInitialized) return
        getSharedPreferences(FloatingPreviewPreferences.FILE_NAME, MODE_PRIVATE)
            .edit()
            .putFloat(KEY_SHORT_EDGE_DP, currentShortEdgeDp)
            .putInt(KEY_WIN_X, layoutParams.x)
            .putInt(KEY_WIN_Y, layoutParams.y)
            .apply()
    }

    private fun setCollapsed(nextCollapsed: Boolean) {
        if (collapsed == nextCollapsed) return
        collapsed = nextCollapsed
        views.applyCollapsedState(collapsed)
        if (collapsed) {
            stopStreamAndInput()
            val metrics = resources.displayMetrics
            val snapped = FloatingPreviewMath.snapBubbleToEdge(
                x = layoutParams.x,
                y = layoutParams.y,
                bubblePx = views.bubblePx,
                screenW = metrics.widthPixels,
                screenH = metrics.heightPixels,
                marginPx = dp(10)
            )
            layoutParams.x = snapped.x
            layoutParams.y = snapped.y
            if (overlayAdded) windowManager.updateViewLayout(views.rootContainer, layoutParams)
        } else {
            updateViewportDimensions()
            restartStream()
        }
    }

    private fun moveOverlayWindow(targetX: Int, targetY: Int) {
        if (!overlayAdded) return
        val metrics = resources.displayMetrics
        val winW = views.rootContainer.width.takeIf { it > 0 } ?: dp(200)
        val winH = views.rootContainer.height.takeIf { it > 0 } ?: dp(340)
        val clamped = FloatingPreviewMath.clampWindowPosition(
            x = targetX,
            y = targetY,
            winW = winW,
            winH = winH,
            screenW = metrics.widthPixels,
            screenH = metrics.heightPixels,
            marginPx = dp(8)
        )
        layoutParams.x = clamped.x
        layoutParams.y = clamped.y
        windowManager.updateViewLayout(views.rootContainer, layoutParams)
    }

    private fun restartStream() {
        if (collapsed || displayId <= 0) {
            stopStreamAndInput()
            return
        }
        streamController.start(
            displayId = displayId,
            textureView = views.textureView,
            jpegView = views.jpegView,
            loadingSpinner = views.loadingSpinner,
            protectedHintView = views.protectedHintView
        )
    }

    private fun stopStreamAndInput() {
        streamController.stop(if (::views.isInitialized) views.protectedHintView else null)
    }

    private fun expandToFullscreenPreview() {
        val targetTaskId = taskId
        val targetDisplayId = displayId
        val targetPkg = packageNameTarget
        stopStreamAndInput()
        if (targetTaskId > 0 && targetDisplayId > 0) {
            val intent = MainActivity.buildOpenFullscreenPreviewIntent(
                context = this,
                taskId = targetTaskId,
                displayId = targetDisplayId,
                packageName = targetPkg
            )
            runCatching { startActivity(intent) }
        }
        stopSelf()
    }

    private fun returnToMainDisplay() {
        val targetTaskId = taskId
        stopStreamAndInput()
        if (targetTaskId > 0) {
            serviceScope.launch(Dispatchers.IO) {
                DaemonClient.sendCommand("UNSTAGE $targetTaskId")
            }.invokeOnCompletion {
                serviceScope.launch { stopSelf() }
            }
        } else {
            stopSelf()
        }
    }

    private fun dp(value: Int): Int = (value * density).toInt()

    companion object {
        private const val KEY_SHORT_EDGE_DP = "short_edge_dp"
        private const val KEY_WIN_X = "win_x"
        private const val KEY_WIN_Y = "win_y"
        const val ACTION_START = "com.virtualstage.ACTION_FLOATING_START"
        const val ACTION_STOP = "com.virtualstage.ACTION_FLOATING_STOP"
        private const val EXTRA_TASK_ID = "task_id"
        private const val EXTRA_DISPLAY_ID = "display_id"
        private const val EXTRA_PACKAGE_NAME = "package_name"
        private const val EXTRA_APP_LABEL = "app_label"

        private val _activeDisplayId = MutableStateFlow<Int?>(null)
        val activeDisplayId: StateFlow<Int?> = _activeDisplayId.asStateFlow()

        fun buildStartIntent(
            context: Context,
            taskId: Int,
            displayId: Int,
            packageName: String,
            appLabel: String
        ): Intent = Intent(context, FloatingPreviewService::class.java).apply {
            action = ACTION_START
            putExtra(EXTRA_TASK_ID, taskId)
            putExtra(EXTRA_DISPLAY_ID, displayId)
            putExtra(EXTRA_PACKAGE_NAME, packageName)
            putExtra(EXTRA_APP_LABEL, appLabel)
        }

        fun start(
            context: Context,
            taskId: Int,
            displayId: Int,
            packageName: String,
            appLabel: String
        ) {
            ContextCompat.startForegroundService(
                context,
                buildStartIntent(context, taskId, displayId, packageName, appLabel)
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingPreviewService::class.java))
        }
    }
}
