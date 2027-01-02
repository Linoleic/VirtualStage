package com.virtualstage.service

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.annotation.DrawableRes
import com.virtualstage.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class CornerArcHandleView(
    context: Context,
    private val isLeft: Boolean,
    private val density: Float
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

internal class FloatingOverlayViewHolder(
    private val context: Context,
    private val density: Float,
    callbacks: Callbacks
) {
    interface Callbacks {
        fun onToggleTouch()
        fun onExpandFullscreen()
        fun onCollapse()
        fun onReturnToMain()
        fun onClose()
    }

    val rootContainer: FrameLayout = FrameLayout(context)
    val expandedCard: LinearLayout
    val topBar: LinearLayout
    val viewport: FrameLayout
    val textureView: TextureView
    val jpegView: ImageView
    val loadingSpinner: ProgressBar
    val protectedHintView: TextView
    val collapsedBubble: FrameLayout
    val leftResizeHandle: CornerArcHandleView
    val rightResizeHandle: CornerArcHandleView
    val bubblePx: Int = dp(52)

    private val cardBackground: GradientDrawable
    private val titleView: TextView
    private val statusBadge: TextView
    private val btnTouch: ImageButton
    private val feedbackPillView: TextView
    private val bubbleIconView: ImageView
    private var feedbackJob: Job? = null

    init {
        cardBackground = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(0xE8141820.toInt())
            setStroke(dp(1), 0x44FFFFFF)
        }
        expandedCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBackground
            elevation = dp(10).toFloat()
            clipToOutline = true
        }

        topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(2), dp(4), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(34)
            )
        }

        titleView = TextView(context).apply {
            textSize = 11f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        statusBadge = TextView(context).apply {
            textSize = 10f
            setTextColor(0xB3FFFFFF.toInt())
            typeface = Typeface.MONOSPACE
            setPadding(dp(4), 0, dp(4), 0)
        }

        btnTouch = createBarButton(R.drawable.ic_pip_touch, R.string.floating_cd_touch) {
            callbacks.onToggleTouch()
        }
        val btnFullscreen = createBarButton(R.drawable.ic_pip_fullscreen, R.string.preview_fullscreen) {
            callbacks.onExpandFullscreen()
        }
        val btnCollapse = createBarButton(R.drawable.ic_pip_collapse, R.string.floating_cd_collapse) {
            callbacks.onCollapse()
        }
        val btnReturn = createBarButton(R.drawable.ic_pip_return, R.string.floating_cd_return) {
            callbacks.onReturnToMain()
        }
        val btnClose = createBarButton(R.drawable.ic_pip_close, R.string.floating_cd_close) {
            callbacks.onClose()
        }

        topBar.addView(titleView)
        topBar.addView(statusBadge)
        topBar.addView(btnTouch)
        topBar.addView(btnFullscreen)
        topBar.addView(btnCollapse)
        topBar.addView(btnReturn)
        topBar.addView(btnClose)

        val divider = View(context).apply {
            setBackgroundColor(0x26FFFFFF)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        }

        viewport = FrameLayout(context).apply {
            setBackgroundColor(0xFF0E1015.toInt())
        }

        textureView = TextureView(context).apply {
            isOpaque = false
        }

        jpegView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
        }

        loadingSpinner = ProgressBar(context).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(Color.WHITE)
        }

        feedbackPillView = TextView(context).apply {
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

        protectedHintView = TextView(context).apply {
            text = context.getString(R.string.floating_protected_hint)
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
        leftResizeHandle = CornerArcHandleView(context, isLeft = true, density = density).apply {
            contentDescription = context.getString(R.string.floating_cd_resize)
        }
        rightResizeHandle = CornerArcHandleView(context, isLeft = false, density = density).apply {
            contentDescription = context.getString(R.string.floating_cd_resize)
        }
        viewport.addView(
            leftResizeHandle,
            FrameLayout.LayoutParams(handleSizePx, handleSizePx, Gravity.BOTTOM or Gravity.START)
        )
        viewport.addView(
            rightResizeHandle,
            FrameLayout.LayoutParams(handleSizePx, handleSizePx, Gravity.BOTTOM or Gravity.END)
        )

        expandedCard.addView(topBar)
        expandedCard.addView(divider)
        expandedCard.addView(viewport)

        collapsedBubble = FrameLayout(context).apply {
            contentDescription = context.getString(R.string.floating_cd_expand)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xEB1A1F2A.toInt())
                setStroke(dp(2), 0x66FFFFFF)
            }
            elevation = dp(10).toFloat()
            visibility = View.GONE
        }
        bubbleIconView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val activeDot = View(context).apply {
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

        rootContainer.addView(
            expandedCard,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        )
        rootContainer.addView(
            collapsedBubble,
            FrameLayout.LayoutParams(bubblePx, bubblePx)
        )
    }

    private fun createBarButton(
        @DrawableRes iconRes: Int,
        cdRes: Int,
        onClick: () -> Unit
    ): ImageButton = ImageButton(context).apply {
        setImageResource(iconRes)
        setColorFilter(0xCCFFFFFF.toInt())
        setBackgroundColor(Color.TRANSPARENT)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(4), dp(4), dp(4), dp(4))
        contentDescription = context.getString(cdRes)
        layoutParams = LinearLayout.LayoutParams(dp(25), dp(28))
        setOnClickListener { onClick() }
    }

    fun updateTouchButtonAppearance(interactive: Boolean) {
        btnTouch.setColorFilter(if (interactive) 0xFF64B5F6.toInt() else 0xCCFFFFFF.toInt())
    }

    fun updateHeaderTexts(appLabel: String, displayId: Int, interactive: Boolean, measuredFps: Int) {
        titleView.text = appLabel
        statusBadge.text = when {
            interactive -> context.getString(R.string.floating_touch_on_badge)
            measuredFps > 0 -> "${measuredFps}fps"
            else -> "D#$displayId"
        }
    }

    fun updateBubbleIcon(packageNameTarget: String) {
        val icon = runCatching { context.packageManager.getApplicationIcon(packageNameTarget) }.getOrNull()
        if (icon != null) {
            bubbleIconView.setImageDrawable(icon)
        } else {
            bubbleIconView.setImageResource(R.drawable.ic_qs_stage)
        }
    }

    fun updateCardBorder(interactive: Boolean, resizing: Boolean = false, fullscreenArmed: Boolean = false) {
        when {
            fullscreenArmed -> cardBackground.setStroke(dp(3), 0xFF4CAF50.toInt())
            interactive || resizing -> cardBackground.setStroke(dp(2), 0xFF64B5F6.toInt())
            else -> cardBackground.setStroke(dp(1), 0x44FFFFFF)
        }
    }

    fun applyCollapsedState(collapsed: Boolean) {
        expandedCard.visibility = if (collapsed) View.GONE else View.VISIBLE
        collapsedBubble.visibility = if (collapsed) View.VISIBLE else View.GONE
    }

    fun setViewportSize(widthPx: Int, heightPx: Int) {
        viewport.layoutParams = LinearLayout.LayoutParams(widthPx, heightPx).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        }
    }

    fun showFeedbackPill(text: String, autoHideMs: Long = 1600L, scope: CoroutineScope) {
        feedbackJob?.cancel()
        feedbackPillView.text = text
        feedbackPillView.visibility = View.VISIBLE
        if (autoHideMs > 0L) {
            feedbackJob = scope.launch {
                delay(autoHideMs)
                feedbackPillView.visibility = View.GONE
            }
        }
    }

    fun hideFeedbackDelayed(delayMs: Long, scope: CoroutineScope) {
        feedbackJob?.cancel()
        feedbackJob = scope.launch {
            delay(delayMs)
            feedbackPillView.visibility = View.GONE
        }
    }

    fun hideFeedbackPill() {
        feedbackJob?.cancel()
        feedbackJob = null
        feedbackPillView.visibility = View.GONE
    }

    private fun dp(value: Int): Int = (value * density).toInt()
}
