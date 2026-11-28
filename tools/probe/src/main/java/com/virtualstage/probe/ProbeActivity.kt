package com.virtualstage.probe

import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.KeyEvent
import android.view.MotionEvent
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ProbeActivity : Activity() {
    companion object {
        private const val TAG = "PhantomProbe"
    }

    private lateinit var statusView: TextView
    private lateinit var metricsView: TextView
    private lateinit var logView: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val events = ArrayDeque<String>(32)

    private var lifecycleState = "CREATED"
    private var hasFocus = false
    private var frameCount = 0L
    private var timerTicks = 0L
    private var pauseCount = 0
    private var stopCount = 0
    private var touchCount = 0
    private var backCount = 0
    private var lastTouchSummary = "none"
    private val startElapsed = SystemClock.elapsedRealtime()
    private var running = false

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            frameCount++
            if (frameCount % 15L == 0L) {
                refreshUi()
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            timerTicks++
            if (timerTicks % 10L == 0L) {
                Log.i(TAG, "heartbeat tick=$timerTicks frames=$frameCount state=$lifecycleState focus=$hasFocus display=${display?.displayId}")
            }
            refreshUi()
            handler.postDelayed(this, 100L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#11161C"))
            setPadding(40, 80, 40, 40)
            isFocusableInTouchMode = true
            requestFocus()
        }
        val topMarker = TextView(this).apply {
            text = "TOP-EDGE-MARKER"
            textSize = 14f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(Color.parseColor("#38BDF8"))
        }
        statusView = TextView(this).apply {
            textSize = 24f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(Color.parseColor("#4ADE80"))
        }
        val toggleOrientationBtn = Button(this).apply {
            text = "Toggle Landscape / Portrait"
            setOnClickListener {
                val isLand = resources.displayMetrics.widthPixels > resources.displayMetrics.heightPixels
                val next = if (isLand) {
                    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                }
                requestedOrientation = next
                val msg = "orientation_toggle requested=$next display=${display?.displayId}"
                Log.i(TAG, msg)
                appendEvent(msg)
            }
        }
        metricsView = TextView(this).apply {
            textSize = 15f
            setTypeface(Typeface.MONOSPACE, Typeface.NORMAL)
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(0, 24, 0, 24)
        }
        val probeInput = EditText(this).apply {
            hint = "Probe IME input (tap to test focus)"
            setTextColor(Color.parseColor("#F8FAFC"))
            setHintTextColor(Color.parseColor("#64748B"))
            setBackgroundColor(Color.parseColor("#1E293B"))
            setPadding(24, 20, 24, 20)
            isSingleLine = true
        }
        logView = TextView(this).apply {
            textSize = 12f
            setTypeface(Typeface.MONOSPACE, Typeface.NORMAL)
            setTextColor(Color.parseColor("#94A3B8"))
        }
        val scroll = ScrollView(this).apply { addView(logView) }
        root.addView(topMarker)
        root.addView(statusView)
        root.addView(toggleOrientationBtn)
        root.addView(metricsView)
        root.addView(probeInput)
        root.addView(scroll)
        setContentView(root)

        running = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
        handler.postDelayed(tickRunnable, 100L)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                OnBackInvokedCallback {
                    backCount++
                    val msg = "keyBack onBackInvoked (#$backCount) display=${display?.displayId}"
                    Log.i(TAG, msg)
                    appendEvent(msg)
                }
            )
        }
        appendEvent("onCreate display=${display?.displayId}")
    }

    override fun onStart() {
        super.onStart()
        lifecycleState = "STARTED"
        appendEvent("onStart display=${display?.displayId}")
    }

    override fun onResume() {
        super.onResume()
        lifecycleState = "RESUMED"
        appendEvent("onResume display=${display?.displayId}")
    }

    override fun onPause() {
        super.onPause()
        lifecycleState = "PAUSED"
        pauseCount++
        appendEvent("onPause (#$pauseCount) display=${display?.displayId}")
    }

    override fun onStop() {
        super.onStop()
        lifecycleState = "STOPPED"
        stopCount++
        appendEvent("onStop (#$stopCount) display=${display?.displayId}")
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        this.hasFocus = hasFocus
        appendEvent("onWindowFocusChanged($hasFocus) display=${display?.displayId}")
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val actionName = MotionEvent.actionToString(ev.actionMasked)
        touchCount++
        lastTouchSummary = String.format(Locale.US, "%s(%.0f,%.0f)", actionName, ev.x, ev.y)
        val msg = "touch $actionName x=${String.format(Locale.US, "%.1f", ev.x)} y=${String.format(Locale.US, "%.1f", ev.y)} ptrs=${ev.pointerCount} display=${display?.displayId}"
        Log.i(TAG, msg)
        if (ev.actionMasked != MotionEvent.ACTION_MOVE || touchCount % 10 == 0) {
            appendEvent(msg)
        } else {
            refreshUi()
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            backCount++
            val msg = "keyBack DOWN (#$backCount) display=${display?.displayId}"
            Log.i(TAG, msg)
            appendEvent(msg)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            val msg = "keyBack UP (#$backCount) display=${display?.displayId}"
            Log.i(TAG, msg)
            appendEvent(msg)
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        super.onDestroy()
    }

    private fun appendEvent(msg: String) {
        val line = "${fmt.format(Date())} | $msg"
        Log.i(TAG, line)
        events.addFirst(line)
        while (events.size > 30) events.removeLast()
        refreshUi()
    }

    private fun refreshUi() {
        val sec = (SystemClock.elapsedRealtime() - startElapsed) / 1000.0
        statusView.text = "STATE: $lifecycleState (D#${display?.displayId ?: -1})"
        statusView.setTextColor(
            when (lifecycleState) {
                "RESUMED" -> Color.parseColor("#4ADE80")
                "PAUSED" -> Color.parseColor("#FACC15")
                else -> Color.parseColor("#F87171")
            }
        )
        val dm = resources.displayMetrics
        val rot = display?.rotation ?: 0
        metricsView.text = buildString {
            appendLine("Focus: $hasFocus | Size: ${dm.widthPixels}x${dm.heightPixels} rot=$rot | Elapsed: ${String.format(Locale.US, "%.1fs", sec)}")
            appendLine("Frames (Choreographer): $frameCount")
            appendLine("Ticks (100ms timer):    $timerTicks")
            appendLine("onPause count: $pauseCount | onStop count: $stopCount")
            appendLine("Touch: $touchCount ($lastTouchSummary) | Back: $backCount")
        }
        logView.text = events.joinToString("\n")
    }
}
