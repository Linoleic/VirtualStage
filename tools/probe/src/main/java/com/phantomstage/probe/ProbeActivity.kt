package com.phantomstage.probe

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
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
        }
        statusView = TextView(this).apply {
            textSize = 24f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(Color.parseColor("#4ADE80"))
        }
        metricsView = TextView(this).apply {
            textSize = 15f
            setTypeface(Typeface.MONOSPACE, Typeface.NORMAL)
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(0, 24, 0, 24)
        }
        logView = TextView(this).apply {
            textSize = 12f
            setTypeface(Typeface.MONOSPACE, Typeface.NORMAL)
            setTextColor(Color.parseColor("#94A3B8"))
        }
        val scroll = ScrollView(this).apply { addView(logView) }
        root.addView(statusView)
        root.addView(metricsView)
        root.addView(scroll)
        setContentView(root)

        running = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
        handler.postDelayed(tickRunnable, 100L)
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
        metricsView.text = buildString {
            appendLine("Focus: $hasFocus | Elapsed: ${String.format(Locale.US, "%.1fs", sec)}")
            appendLine("Frames (Choreographer): $frameCount")
            appendLine("Ticks (100ms timer):    $timerTicks")
            appendLine("onPause count: $pauseCount | onStop count: $stopCount")
        }
        logView.text = events.joinToString("\n")
    }
}
