package com.virtualstage.service

import android.annotation.SuppressLint
import android.content.Context
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.virtualstage.R
import com.virtualstage.daemon.DaemonClient
import com.virtualstage.ui.PointerIdPool
import com.virtualstage.ui.PreviewCoordinateMapper

internal class FloatingOverlayGestures(
    private val context: Context,
    private val density: Float,
    private val touchSlopPx: Float,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun getLayoutX(): Int
        fun getLayoutY(): Int
        fun setWindowPosition(x: Int, y: Int, updateLayout: Boolean)
        fun moveOverlayWindow(targetX: Int, targetY: Int)
        fun saveWindowPrefs()
        fun getCurrentShortEdgeDp(): Float
        fun setCurrentShortEdgeDp(shortEdgeDp: Float)
        fun getViewportWidth(): Int
        fun getViewportHeight(): Int
        fun setViewportSize(widthPx: Int, heightPx: Int)
        fun getDisplaySize(): Pair<Int, Int>
        fun isTouchInteractive(): Boolean
        fun getInputSession(): DaemonClient.InputSession?
        fun onExpandFromBubble()
        fun onReturnToMain()
        fun onExpandFullscreen()
        fun onResizeVisual(resizing: Boolean, fullscreenArmed: Boolean)
        fun onShowFeedback(text: String, autoHideMs: Long)
        fun onHideFeedbackDelayed(delayMs: Long)
        fun onHideFeedbackNow()
    }

    fun attachAll(views: FloatingOverlayViewHolder) {
        attachDragListener(views.topBar)
        attachCornerResizeListener(views.leftResizeHandle, ResizeCorner.BOTTOM_LEFT)
        attachCornerResizeListener(views.rightResizeHandle, ResizeCorner.BOTTOM_RIGHT)
        attachViewportTouchListener(views.viewport)
        attachBubbleTouchListener(views.collapsedBubble, views.bubblePx)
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
                    startX = callbacks.getLayoutX()
                    startY = callbacks.getLayoutY()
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
                        callbacks.moveOverlayWindow(startX + dx.toInt(), startY + dy.toInt())
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (moved) callbacks.saveWindowPrefs()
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
        var startShortEdgeDp = callbacks.getCurrentShortEdgeDp()
        var fullscreenArmed = false
        var startBox = BoxSizePx(dp(196), dp(348))
        handle.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startX = callbacks.getLayoutX()
                    startShortEdgeDp = callbacks.getCurrentShortEdgeDp()
                    fullscreenArmed = false
                    startBox = BoxSizePx(
                        callbacks.getViewportWidth().coerceAtLeast(dp(112)),
                        callbacks.getViewportHeight().coerceAtLeast(dp(112))
                    )
                    handle.setActive(true)
                    callbacks.onResizeVisual(resizing = true, fullscreenArmed = false)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val metrics = context.resources.displayMetrics
                    val (dispW, dispH) = callbacks.getDisplaySize()
                    val res = FloatingPreviewMath.computeCornerResize(
                        corner = corner,
                        startX = startX,
                        startBox = startBox,
                        deltaX = ev.rawX - downRawX,
                        deltaY = ev.rawY - downRawY,
                        displayW = dispW,
                        displayH = dispH,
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
                        callbacks.onResizeVisual(resizing = true, fullscreenArmed = fullscreenArmed)
                    }
                    callbacks.setCurrentShortEdgeDp(res.shortEdgeDp)
                    callbacks.setViewportSize(res.box.width, res.box.height)
                    val maxY = (metrics.heightPixels - (res.box.height + dp(36)) - dp(8)).coerceAtLeast(dp(8))
                    callbacks.setWindowPosition(
                        x = res.windowX,
                        y = callbacks.getLayoutY().coerceIn(dp(8), maxY),
                        updateLayout = true
                    )
                    val pillText = if (fullscreenArmed) {
                        context.getString(R.string.floating_release_for_fullscreen)
                    } else {
                        "${(res.box.width / density).toInt()}×${(res.box.height / density).toInt()} dp"
                    }
                    callbacks.onShowFeedback(pillText, 0L)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    handle.setActive(false)
                    callbacks.onResizeVisual(resizing = false, fullscreenArmed = false)
                    if (fullscreenArmed) {
                        fullscreenArmed = false
                        callbacks.setCurrentShortEdgeDp(startShortEdgeDp)
                        callbacks.onExpandFullscreen()
                    } else {
                        callbacks.saveWindowPrefs()
                        callbacks.onHideFeedbackDelayed(900L)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    fullscreenArmed = false
                    handle.setActive(false)
                    callbacks.onResizeVisual(resizing = false, fullscreenArmed = false)
                    callbacks.onHideFeedbackNow()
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
            context,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    if (!callbacks.isTouchInteractive()) {
                        callbacks.onReturnToMain()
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
            if (!callbacks.isTouchInteractive()) {
                gestureDetector.onTouchEvent(ev)
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = ev.rawX
                        downRawY = ev.rawY
                        startX = callbacks.getLayoutX()
                        startY = callbacks.getLayoutY()
                        dragged = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = ev.rawX - downRawX
                        val dy = ev.rawY - downRawY
                        if (FloatingPreviewMath.isDragGesture(dx, dy, touchSlopPx)) {
                            dragged = true
                            callbacks.moveOverlayWindow(startX + dx.toInt(), startY + dy.toInt())
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (dragged) callbacks.saveWindowPrefs()
                    }
                }
                return@setOnTouchListener true
            }

            val session = callbacks.getInputSession() ?: return@setOnTouchListener true
            val cw = v.width.toFloat()
            val ch = v.height.toFloat()
            val (dispW, dispH) = callbacks.getDisplaySize()
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    val idx = ev.actionIndex
                    val rawId = ev.getPointerId(idx).toLong()
                    val mapped = PreviewCoordinateMapper.mapPoint(
                        ev.getX(idx), ev.getY(idx), cw, ch, dispW, dispH, clampToBounds = false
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
                            ev.getX(i), ev.getY(i), cw, ch, dispW, dispH, clampToBounds = true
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
                            ev.getX(idx), ev.getY(idx), cw, ch, dispW, dispH, clampToBounds = true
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
                    startX = callbacks.getLayoutX()
                    startY = callbacks.getLayoutY()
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
                        val metrics = context.resources.displayMetrics
                        val clamped = FloatingPreviewMath.clampWindowPosition(
                            x = startX + dx.toInt(),
                            y = startY + dy.toInt(),
                            winW = bubblePx,
                            winH = bubblePx,
                            screenW = metrics.widthPixels,
                            screenH = metrics.heightPixels,
                            marginPx = dp(8)
                        )
                        callbacks.setWindowPosition(clamped.x, clamped.y, updateLayout = true)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) {
                        callbacks.onExpandFromBubble()
                    } else {
                        val metrics = context.resources.displayMetrics
                        val snapped = FloatingPreviewMath.snapBubbleToEdge(
                            x = callbacks.getLayoutX(),
                            y = callbacks.getLayoutY(),
                            bubblePx = bubblePx,
                            screenW = metrics.widthPixels,
                            screenH = metrics.heightPixels,
                            marginPx = dp(10)
                        )
                        callbacks.setWindowPosition(snapped.x, snapped.y, updateLayout = true)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun dp(value: Int): Int = (value * density).toInt()
}
