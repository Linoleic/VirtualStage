package com.virtualstage.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.virtualstage.MainActivity
import com.virtualstage.R
import com.virtualstage.daemon.DaemonClient
import com.virtualstage.receiver.StageNotificationHelper
import com.virtualstage.ui.DirectSurfacePreviewPlayer
import com.virtualstage.ui.H264PreviewPlayer
import com.virtualstage.ui.PointerIdPool
import com.virtualstage.ui.PreviewCoordinateMapper
import com.virtualstage.ui.PreviewFrameAnalyzer
import com.virtualstage.ui.applyTextureTransform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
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
    private enum class FloatingTransport {
        DIRECT_SURFACE,
        H264,
        JPEG
    }

    private var displayW = 0
    private var displayH = 0
    private var displayRotation = 0
    private var directSlotW = 0
    private var directSlotH = 0
    private var measuredFps = 0
    private var transport = FloatingTransport.H264

    private var overlayAdded = false
    private lateinit var layoutParams: WindowManager.LayoutParams
    private lateinit var rootContainer: FrameLayout
    private lateinit var expandedCard: LinearLayout
    private lateinit var cardBackground: GradientDrawable
    private lateinit var collapsedBubble: FrameLayout
    private lateinit var titleView: TextView
    private lateinit var statusBadge: TextView
    private lateinit var btnTouch: ImageButton
    private lateinit var viewport: FrameLayout
    private lateinit var textureView: TextureView
    private lateinit var jpegView: ImageView
    private lateinit var loadingSpinner: ProgressBar
    private lateinit var feedbackPillView: TextView
    private lateinit var protectedHintView: TextView
    private lateinit var bubbleIconView: ImageView

    private val textureSurfaceFlow = MutableStateFlow<Surface?>(null)
    private val surfaceFrameTick = MutableStateFlow(0L)
    private var streamJob: Job? = null
    private var probeJob: Job? = null
    private var feedbackJob: Job? = null
    private var inputSession: DaemonClient.InputSession? = null
    private var hasRenderedFrame = false

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        density = resources.displayMetrics.density.coerceAtLeast(1f)
        touchSlopPx = ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        loadWindowPrefs()
        buildOverlayViews()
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
            displayW = 0
            displayH = 0
            displayRotation = 0
            directSlotW = 0
            directSlotH = 0
            measuredFps = 0
            transport = if (DaemonClient.canUseDirectSurface()) {
                FloatingTransport.DIRECT_SURFACE
            } else {
                FloatingTransport.H264
            }
        }

        collapsed = false
        touchMode.syncForStart(
            defaultInteractive = FloatingPreviewPreferences.touchOnOpen(this),
            overlayAdded = overlayAdded,
            displayChanged = displayChanged
        )
        updateTouchButtonAppearance()
        updateCardBorder()
        updateHeaderTexts()
        updateBubbleIcon()
        attachOrUpdateOverlay()
        applyCollapsedState()
        restartStream()

        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        _activeDisplayId.value = null
        stopStreamAndInput()
        serviceScope.cancel()
        if (overlayAdded) {
            runCatching { windowManager.removeView(rootContainer) }
            overlayAdded = false
        }
        textureSurfaceFlow.value?.release()
        textureSurfaceFlow.value = null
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

    @SuppressLint("ClickableViewAccessibility")
    private fun buildOverlayViews() {
        rootContainer = FrameLayout(this)

        // Expanded card
        cardBackground = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(0xE8141820.toInt())
            setStroke(dp(1), 0x44FFFFFF)
        }
        expandedCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBackground
            elevation = dp(10).toFloat()
            clipToOutline = true
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(2), dp(4), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(34)
            )
        }

        titleView = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        statusBadge = TextView(this).apply {
            textSize = 10f
            setTextColor(0xB3FFFFFF.toInt())
            typeface = Typeface.MONOSPACE
            setPadding(dp(4), 0, dp(4), 0)
        }

        btnTouch = createBarButton(R.drawable.ic_pip_touch, R.string.floating_cd_touch) {
            touchMode.toggle()
            updateTouchButtonAppearance()
            updateHeaderTexts()
            updateCardBorder()
            showFeedbackPill(
                getString(
                    if (touchInteractive) R.string.floating_hint_touch_on else R.string.floating_hint_touch_off
                )
            )
        }
        val btnFullscreen = createBarButton(R.drawable.ic_pip_fullscreen, R.string.preview_fullscreen) {
            expandToFullscreenPreview()
        }
        val btnCollapse = createBarButton(R.drawable.ic_pip_collapse, R.string.floating_cd_collapse) {
            setCollapsed(true)
        }
        val btnReturn = createBarButton(R.drawable.ic_pip_return, R.string.floating_cd_return) {
            returnToMainDisplay()
        }
        val btnClose = createBarButton(R.drawable.ic_pip_close, R.string.floating_cd_close) {
            stopSelf()
        }

        topBar.addView(titleView)
        topBar.addView(statusBadge)
        topBar.addView(btnTouch)
        topBar.addView(btnFullscreen)
        topBar.addView(btnCollapse)
        topBar.addView(btnReturn)
        topBar.addView(btnClose)
        attachDragListener(topBar)

        val divider = View(this).apply {
            setBackgroundColor(0x26FFFFFF)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        }

        viewport = FrameLayout(this).apply {
            setBackgroundColor(0xFF0E1015.toInt())
        }

        textureView = TextureView(this).apply {
            isOpaque = false
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                    if (transport == FloatingTransport.DIRECT_SURFACE && directSlotW > 0 && directSlotH > 0) {
                        st.setDefaultBufferSize(directSlotW, directSlotH)
                    }
                    applyTextureTransform(this@apply, w, h, displayRotation)
                    textureSurfaceFlow.value?.release()
                    textureSurfaceFlow.value = Surface(st)
                }

                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                    if (transport == FloatingTransport.DIRECT_SURFACE && directSlotW > 0 && directSlotH > 0) {
                        st.setDefaultBufferSize(directSlotW, directSlotH)
                    }
                    applyTextureTransform(this@apply, w, h, displayRotation)
                }

                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    val prev = textureSurfaceFlow.value
                    textureSurfaceFlow.value = null
                    prev?.release()
                    return true
                }

                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                    surfaceFrameTick.value += 1L
                }
            }
        }

        jpegView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
        }

        loadingSpinner = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        }

        feedbackPillView = TextView(this).apply {
            textSize = 10f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(0xC80F141D.toInt())
                setStroke(dp(1), 0x44FFFFFF)
            }
            visibility = View.GONE
        }

        protectedHintView = TextView(this).apply {
            text = getString(R.string.floating_protected_hint)
            textSize = 10f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(0xBB000000.toInt())
            }
            visibility = View.GONE
        }

        viewport.addView(
            textureView,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        viewport.addView(
            jpegView,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        viewport.addView(
            loadingSpinner,
            FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER)
        )
        viewport.addView(
            feedbackPillView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                setMargins(dp(8), dp(8), dp(8), 0)
            }
        )
        viewport.addView(
            protectedHintView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                setMargins(dp(8), 0, dp(8), dp(8))
            }
        )

        val handleSizePx = dp(32)
        val leftResizeHandle = CornerArcHandleView(this, isLeft = true).apply {
            contentDescription = getString(R.string.floating_cd_resize)
        }
        val rightResizeHandle = CornerArcHandleView(this, isLeft = false).apply {
            contentDescription = getString(R.string.floating_cd_resize)
        }
        attachCornerResizeListener(leftResizeHandle, ResizeCorner.BOTTOM_LEFT)
        attachCornerResizeListener(rightResizeHandle, ResizeCorner.BOTTOM_RIGHT)
        viewport.addView(
            leftResizeHandle,
            FrameLayout.LayoutParams(handleSizePx, handleSizePx, Gravity.BOTTOM or Gravity.START)
        )
        viewport.addView(
            rightResizeHandle,
            FrameLayout.LayoutParams(handleSizePx, handleSizePx, Gravity.BOTTOM or Gravity.END)
        )

        attachViewportTouchListener(viewport)

        expandedCard.addView(topBar)
        expandedCard.addView(divider)
        expandedCard.addView(viewport)

        // Collapsed bubble
        val bubblePx = dp(52)
        collapsedBubble = FrameLayout(this).apply {
            contentDescription = getString(R.string.floating_cd_expand)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xEB1A1F2A.toInt())
                setStroke(dp(2), 0x66FFFFFF)
            }
            elevation = dp(10).toFloat()
            visibility = View.GONE
        }
        bubbleIconView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val activeDot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF4CAF50.toInt())
                setStroke(dp(1), 0xFF141820.toInt())
            }
        }
        collapsedBubble.addView(
            bubbleIconView,
            FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER)
        )
        collapsedBubble.addView(
            activeDot,
            FrameLayout.LayoutParams(dp(10), dp(10), Gravity.BOTTOM or Gravity.END).apply {
                setMargins(0, 0, dp(4), dp(4))
            }
        )
        attachBubbleTouchListener(collapsedBubble, bubblePx)

        rootContainer.addView(
            expandedCard,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        )
        rootContainer.addView(
            collapsedBubble,
            FrameLayout.LayoutParams(bubblePx, bubblePx)
        )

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

    private fun createBarButton(
        @DrawableRes iconRes: Int,
        cdRes: Int,
        onClick: () -> Unit
    ): ImageButton = ImageButton(this).apply {
        setImageResource(iconRes)
        setColorFilter(0xCCFFFFFF.toInt())
        setBackgroundColor(Color.TRANSPARENT)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(4), dp(4), dp(4), dp(4))
        contentDescription = getString(cdRes)
        layoutParams = LinearLayout.LayoutParams(dp(25), dp(28))
        setOnClickListener { onClick() }
    }

    private fun updateTouchButtonAppearance() {
        btnTouch.setColorFilter(if (touchInteractive) 0xFF64B5F6.toInt() else 0xCCFFFFFF.toInt())
    }

    private fun updateHeaderTexts() {
        titleView.text = appLabel
        statusBadge.text = when {
            touchInteractive -> getString(R.string.floating_touch_on_badge)
            measuredFps > 0 -> "${measuredFps}fps"
            else -> "D#$displayId"
        }
    }

    private fun updateBubbleIcon() {
        val icon = runCatching { packageManager.getApplicationIcon(packageNameTarget) }.getOrNull()
        if (icon != null) {
            bubbleIconView.setImageDrawable(icon)
        } else {
            bubbleIconView.setImageResource(R.drawable.ic_qs_stage)
        }
    }

    private fun attachOrUpdateOverlay() {
        updateViewportDimensions()
        if (!overlayAdded) {
            windowManager.addView(rootContainer, layoutParams)
            overlayAdded = true
        } else {
            windowManager.updateViewLayout(rootContainer, layoutParams)
        }
    }

    private fun updateViewportDimensions() {
        val metrics = resources.displayMetrics
        val box = FloatingPreviewMath.computeVideoBoxForShortEdgeDp(
            displayW = displayW,
            displayH = displayH,
            shortEdgeDp = currentShortEdgeDp,
            density = density,
            screenW = metrics.widthPixels,
            screenH = metrics.heightPixels,
            topBarPx = dp(35)
        )
        viewport.layoutParams = LinearLayout.LayoutParams(box.width, box.height).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        }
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
            windowManager.updateViewLayout(rootContainer, layoutParams)
        }
    }

    private fun updateCardBorder(resizing: Boolean = false, fullscreenArmed: Boolean = false) {
        if (!::cardBackground.isInitialized) return
        when {
            fullscreenArmed -> cardBackground.setStroke(dp(3), 0xFF4CAF50.toInt())
            touchInteractive || resizing -> cardBackground.setStroke(dp(2), 0xFF64B5F6.toInt())
            else -> cardBackground.setStroke(dp(1), 0x44FFFFFF)
        }
    }

    private fun showFeedbackPill(text: String, autoHideMs: Long = 1600L) {
        if (!::feedbackPillView.isInitialized) return
        feedbackJob?.cancel()
        feedbackPillView.text = text
        feedbackPillView.visibility = View.VISIBLE
        if (autoHideMs > 0L) {
            feedbackJob = serviceScope.launch {
                delay(autoHideMs)
                feedbackPillView.visibility = View.GONE
            }
        }
    }

    private var savedWinX: Int? = null
    private var savedWinY: Int? = null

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
        applyCollapsedState()
        if (collapsed) {
            stopStreamAndInput()
            val metrics = resources.displayMetrics
            val snapped = FloatingPreviewMath.snapBubbleToEdge(
                x = layoutParams.x,
                y = layoutParams.y,
                bubblePx = dp(52),
                screenW = metrics.widthPixels,
                screenH = metrics.heightPixels,
                marginPx = dp(10)
            )
            layoutParams.x = snapped.x
            layoutParams.y = snapped.y
            if (overlayAdded) windowManager.updateViewLayout(rootContainer, layoutParams)
        } else {
            updateViewportDimensions()
            restartStream()
        }
    }

    private fun applyCollapsedState() {
        expandedCard.visibility = if (collapsed) View.GONE else View.VISIBLE
        collapsedBubble.visibility = if (collapsed) View.VISIBLE else View.GONE
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragListener(view: View) {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        view.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startX = layoutParams.x
                    startY = layoutParams.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (!moved && FloatingPreviewMath.isDragGesture(dx, dy, touchSlopPx)) {
                        moved = true
                    }
                    if (moved) {
                        moveOverlayWindow(startX + dx.toInt(), startY + dy.toInt())
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (moved) saveWindowPrefs()
                    true
                }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachCornerResizeListener(handle: CornerArcHandleView, corner: ResizeCorner) {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startShortEdgeDp = currentShortEdgeDp
        var fullscreenArmed = false
        var startBox = BoxSizePx(dp(196), dp(348))
        handle.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startX = layoutParams.x
                    startShortEdgeDp = currentShortEdgeDp
                    fullscreenArmed = false
                    startBox = BoxSizePx(
                        viewport.width.coerceAtLeast(dp(112)),
                        viewport.height.coerceAtLeast(dp(112))
                    )
                    handle.setActive(true)
                    updateCardBorder(resizing = true, fullscreenArmed = false)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val metrics = resources.displayMetrics
                    val res = FloatingPreviewMath.computeCornerResize(
                        corner = corner,
                        startX = startX,
                        startBox = startBox,
                        deltaX = ev.rawX - downRawX,
                        deltaY = ev.rawY - downRawY,
                        displayW = displayW,
                        displayH = displayH,
                        density = density,
                        screenW = metrics.widthPixels,
                        screenH = metrics.heightPixels,
                        topBarPx = dp(35),
                        marginPx = dp(8)
                    )
                    val nextArmed = FloatingPreviewMath.resolveFullscreenArmed(fullscreenArmed, res.overDragDp)
                    if (nextArmed != fullscreenArmed) {
                        fullscreenArmed = nextArmed
                        handle.performHapticFeedback(
                            if (nextArmed) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CLOCK_TICK
                        )
                        updateCardBorder(resizing = true, fullscreenArmed = fullscreenArmed)
                    }
                    currentShortEdgeDp = res.shortEdgeDp
                    viewport.layoutParams = LinearLayout.LayoutParams(res.box.width, res.box.height).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                    }
                    val maxY = (metrics.heightPixels - (res.box.height + dp(36)) - dp(8)).coerceAtLeast(dp(8))
                    layoutParams.x = res.windowX
                    layoutParams.y = layoutParams.y.coerceIn(dp(8), maxY)
                    if (overlayAdded) {
                        windowManager.updateViewLayout(rootContainer, layoutParams)
                    }
                    val pillText = if (fullscreenArmed) {
                        getString(R.string.floating_release_for_fullscreen)
                    } else {
                        "${(res.box.width / density).toInt()}×${(res.box.height / density).toInt()} dp"
                    }
                    showFeedbackPill(pillText, autoHideMs = 0L)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    handle.setActive(false)
                    updateCardBorder(resizing = false, fullscreenArmed = false)
                    if (fullscreenArmed) {
                        fullscreenArmed = false
                        currentShortEdgeDp = startShortEdgeDp
                        expandToFullscreenPreview()
                    } else {
                        saveWindowPrefs()
                        feedbackJob?.cancel()
                        feedbackJob = serviceScope.launch {
                            delay(900L)
                            if (::feedbackPillView.isInitialized) {
                                feedbackPillView.visibility = View.GONE
                            }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    fullscreenArmed = false
                    handle.setActive(false)
                    updateCardBorder(resizing = false, fullscreenArmed = false)
                    feedbackJob?.cancel()
                    if (::feedbackPillView.isInitialized) {
                        feedbackPillView.visibility = View.GONE
                    }
                    true
                }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachViewportTouchListener(view: View) {
        val pointerPool = PointerIdPool()
        val gestureDetector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    if (!touchInteractive) {
                        returnToMainDisplay()
                        return true
                    }
                    return false
                }
            }
        )
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragged = false

        view.setOnTouchListener { v, ev ->
            if (!touchInteractive) {
                gestureDetector.onTouchEvent(ev)
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = ev.rawX
                        downRawY = ev.rawY
                        startX = layoutParams.x
                        startY = layoutParams.y
                        dragged = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = ev.rawX - downRawX
                        val dy = ev.rawY - downRawY
                        if (FloatingPreviewMath.isDragGesture(dx, dy, touchSlopPx)) {
                            dragged = true
                            moveOverlayWindow(startX + dx.toInt(), startY + dy.toInt())
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (dragged) saveWindowPrefs()
                    }
                }
                return@setOnTouchListener true
            }

            val session = inputSession ?: return@setOnTouchListener true
            val cw = v.width.toFloat()
            val ch = v.height.toFloat()
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    val idx = ev.actionIndex
                    val rawId = ev.getPointerId(idx).toLong()
                    val mapped = PreviewCoordinateMapper.mapPoint(
                        ev.getX(idx), ev.getY(idx), cw, ch, displayW, displayH, clampToBounds = false
                    )
                    if (mapped != null) {
                        val pid = pointerPool.acquire(rawId)
                        if (pid != null) session.sendTouch('D', pid, mapped.x, mapped.y)
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    for (i in 0 until ev.pointerCount) {
                        val rawId = ev.getPointerId(i).toLong()
                        val pid = pointerPool.get(rawId) ?: continue
                        val mapped = PreviewCoordinateMapper.mapPoint(
                            ev.getX(i), ev.getY(i), cw, ch, displayW, displayH, clampToBounds = true
                        )
                        if (mapped != null) session.sendTouch('M', pid, mapped.x, mapped.y)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                    val idx = ev.actionIndex
                    val rawId = ev.getPointerId(idx).toLong()
                    val pid = pointerPool.release(rawId)
                    if (pid != null) {
                        val mapped = PreviewCoordinateMapper.mapPoint(
                            ev.getX(idx), ev.getY(idx), cw, ch, displayW, displayH, clampToBounds = true
                        )
                        if (mapped != null) session.sendTouch('U', pid, mapped.x, mapped.y)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    pointerPool.clear()
                    session.sendReset()
                }
            }
            true
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachBubbleTouchListener(bubble: View, bubblePx: Int) {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragged = false

        bubble.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startX = layoutParams.x
                    startY = layoutParams.y
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (!dragged && FloatingPreviewMath.isDragGesture(dx, dy, touchSlopPx)) {
                        dragged = true
                    }
                    if (dragged) {
                        val metrics = resources.displayMetrics
                        val clamped = FloatingPreviewMath.clampWindowPosition(
                            x = startX + dx.toInt(),
                            y = startY + dy.toInt(),
                            winW = bubblePx,
                            winH = bubblePx,
                            screenW = metrics.widthPixels,
                            screenH = metrics.heightPixels,
                            marginPx = dp(8)
                        )
                        layoutParams.x = clamped.x
                        layoutParams.y = clamped.y
                        if (overlayAdded) windowManager.updateViewLayout(rootContainer, layoutParams)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) {
                        setCollapsed(false)
                    } else {
                        val metrics = resources.displayMetrics
                        val snapped = FloatingPreviewMath.snapBubbleToEdge(
                            x = layoutParams.x,
                            y = layoutParams.y,
                            bubblePx = bubblePx,
                            screenW = metrics.widthPixels,
                            screenH = metrics.heightPixels,
                            marginPx = dp(10)
                        )
                        layoutParams.x = snapped.x
                        layoutParams.y = snapped.y
                        if (overlayAdded) windowManager.updateViewLayout(rootContainer, layoutParams)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun moveOverlayWindow(targetX: Int, targetY: Int) {
        if (!overlayAdded) return
        val metrics = resources.displayMetrics
        val winW = rootContainer.width.takeIf { it > 0 } ?: dp(200)
        val winH = rootContainer.height.takeIf { it > 0 } ?: dp(340)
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
        windowManager.updateViewLayout(rootContainer, layoutParams)
    }

    private fun restartStream() {
        stopStreamAndInput()
        if (collapsed || displayId <= 0) return

        loadingSpinner.visibility = View.VISIBLE
        protectedHintView.visibility = View.GONE
        hasRenderedFrame = false
        inputSession = DaemonClient.openInputSession(displayId, serviceScope)

        probeJob = serviceScope.launch {
            delay(3500L)
            if (!hasRenderedFrame) {
                protectedHintView.visibility = View.VISIBLE
            }
            var consecutiveDark = 0
            while (isActive) {
                if (transport != FloatingTransport.JPEG && hasRenderedFrame && textureView.isAvailable) {
                    val sample = runCatching { textureView.getBitmap(16, 16) }.getOrNull()
                    if (sample != null) {
                        val dark = PreviewFrameAnalyzer.isLikelyProtectedBlackFrame(sample)
                        sample.recycle()
                        if (dark) {
                            consecutiveDark++
                            if (consecutiveDark >= 2) {
                                protectedHintView.visibility = View.VISIBLE
                            }
                        } else {
                            consecutiveDark = 0
                            protectedHintView.visibility = View.GONE
                        }
                    }
                }
                delay(1500L)
            }
        }

        streamJob = serviceScope.launch {
            if (transport != FloatingTransport.JPEG) {
                textureView.visibility = View.VISIBLE
                jpegView.visibility = View.GONE
                val surface = textureSurfaceFlow.filterNotNull().first()

                if (transport == FloatingTransport.DIRECT_SURFACE) {
                    var fallbackToH264 = false
                    DirectSurfacePreviewPlayer.runSession(
                        displayId = displayId,
                        outputSurface = surface,
                        frameTickFlow = surfaceFrameTick,
                        onConfigureBufferSize = { sw, sh ->
                            directSlotW = sw
                            directSlotH = sh
                            textureView.surfaceTexture?.setDefaultBufferSize(sw, sh)
                        },
                        onHeader = { w, h, rot ->
                            displayW = w
                            displayH = h
                            displayRotation = rot
                            updateViewportDimensions()
                            applyTextureTransform(textureView, textureView.width, textureView.height, rot)
                        },
                        onOrientationChanged = { w, h, rot ->
                            displayW = w
                            displayH = h
                            displayRotation = rot
                            updateViewportDimensions()
                            applyTextureTransform(textureView, textureView.width, textureView.height, rot)
                        },
                        onFrameRendered = { _, fps ->
                            hasRenderedFrame = true
                            loadingSpinner.visibility = View.GONE
                            measuredFps = fps
                            updateHeaderTexts()
                        },
                        onIdle = {
                            measuredFps = 0
                            updateHeaderTexts()
                        },
                        onClosed = {
                            stopSelf()
                        },
                        onFallbackToH264 = {
                            fallbackToH264 = true
                            measuredFps = 0
                            transport = FloatingTransport.H264
                        }
                    )
                    if (!fallbackToH264 || !isActive) {
                        return@launch
                    }
                }

                if (transport == FloatingTransport.H264) {
                    H264PreviewPlayer.runStream(
                        displayId = displayId,
                        outputSurface = surface,
                        maxEdge = 1280,
                        bitrateKbps = 5500,
                        targetFps = 30,
                        onHeader = { w, h ->
                            displayW = w
                            displayH = h
                            updateViewportDimensions()
                        },
                        onOrientationChanged = { w, h, rot ->
                            displayW = w
                            displayH = h
                            displayRotation = rot
                            updateViewportDimensions()
                            applyTextureTransform(textureView, textureView.width, textureView.height, rot)
                        },
                        onFrameRendered = { _, fps ->
                            hasRenderedFrame = true
                            loadingSpinner.visibility = View.GONE
                            measuredFps = fps
                            updateHeaderTexts()
                        },
                        onIdle = {
                            measuredFps = 0
                            updateHeaderTexts()
                        },
                        onClosed = {
                            stopSelf()
                        },
                        onFallbackToJpeg = {
                            transport = FloatingTransport.JPEG
                            startJpegStream()
                        }
                    )
                }
            } else {
                startJpegStream()
            }
        }
    }

    private fun startJpegStream() {
        streamJob?.cancel()
        textureView.visibility = View.GONE
        jpegView.visibility = View.VISIBLE
        streamJob = serviceScope.launch {
            var windowStartMs = System.currentTimeMillis()
            var windowFrames = 0
            DaemonClient.streamPreview(
                displayId = displayId,
                maxEdge = 960,
                quality = 82,
                targetFps = 15
            ).collect { ev ->
                val now = System.currentTimeMillis()
                when (ev) {
                    is DaemonClient.PreviewStreamEvent.Frame -> {
                        hasRenderedFrame = true
                        loadingSpinner.visibility = View.GONE
                        jpegView.setImageBitmap(ev.bitmap)
                        val dark = PreviewFrameAnalyzer.isLikelyProtectedBlackFrame(ev.bitmap)
                        protectedHintView.visibility = if (dark) View.VISIBLE else View.GONE
                        if (ev.displayWidth != displayW || ev.displayHeight != displayH) {
                            displayW = ev.displayWidth
                            displayH = ev.displayHeight
                            updateViewportDimensions()
                        }
                        windowFrames++
                        val elapsed = now - windowStartMs
                        if (elapsed >= 1000L) {
                            measuredFps = ((windowFrames * 1000L) / elapsed).toInt().coerceAtLeast(1)
                            windowStartMs = now
                            windowFrames = 0
                            updateHeaderTexts()
                        }
                    }
                    is DaemonClient.PreviewStreamEvent.Heartbeat -> {
                        if (measuredFps != 0) {
                            measuredFps = 0
                            updateHeaderTexts()
                        }
                    }
                    DaemonClient.PreviewStreamEvent.Closed -> stopSelf()
                    is DaemonClient.PreviewStreamEvent.Error -> Unit
                }
            }
        }
    }

    private fun stopStreamAndInput() {
        probeJob?.cancel()
        probeJob = null
        streamJob?.cancel()
        streamJob = null
        inputSession?.close()
        inputSession = null
        hasRenderedFrame = false
        if (::protectedHintView.isInitialized) {
            protectedHintView.visibility = View.GONE
        }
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

    private inner class CornerArcHandleView(
        context: Context,
        private val isLeft: Boolean
    ) : View(context) {
        private var active = false
        private val arcBounds = RectF()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = density * 2.5f
            color = 0xAAFFFFFF.toInt()
        }

        fun setActive(isActive: Boolean) {
            if (active == isActive) return
            active = isActive
            paint.color = if (isActive) 0xFF64B5F6.toInt() else 0xAAFFFFFF.toInt()
            paint.strokeWidth = density * (if (isActive) 3.5f else 2.5f)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val inset = density * 5f
            val diameter = (minOf(w, h) - inset * 2f).coerceAtLeast(density * 10f)
            if (isLeft) {
                arcBounds.set(inset, h - inset - diameter, inset + diameter, h - inset)
                canvas.drawArc(arcBounds, 90f, 90f, false, paint)
            } else {
                arcBounds.set(w - inset - diameter, h - inset - diameter, w - inset, h - inset)
                canvas.drawArc(arcBounds, 0f, 90f, false, paint)
            }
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
