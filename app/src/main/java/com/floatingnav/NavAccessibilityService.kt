package com.floatingnav

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * Draws a draggable floating bubble on top of every app. Clicking the bubble
 * (with a mouse or touch) expands a panel with Back, Home, Recents, Vol + and Vol -.
 *
 * Back / Home / Recents use the accessibility global actions. Volume uses AudioManager.
 */
class NavAccessibilityService : AccessibilityService() {

    private var windowManager: WindowManager? = null
    private var root: LinearLayout? = null
    private var panel: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var expanded = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        showOverlay()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Not used: this service never reads the screen.
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        removeOverlay()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        removeOverlay()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showOverlay() {
        if (root != null) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val bubble = TextView(this).apply {
            text = "≡"
            textSize = 26f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            contentDescription = "Floating navigation"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E61E88E5"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56))
        }

        val panelView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        panelView.addView(makeButton("BACK") { performGlobalAction(GLOBAL_ACTION_BACK) })
        panelView.addView(makeButton("HOME") { performGlobalAction(GLOBAL_ACTION_HOME) })
        panelView.addView(makeButton("RECENTS") { performGlobalAction(GLOBAL_ACTION_RECENTS) })
        panelView.addView(makeButton("VOL +") { adjustVolume(AudioManager.ADJUST_RAISE) })
        panelView.addView(makeButton("VOL −") { adjustVolume(AudioManager.ADJUST_LOWER) })
        panel = panelView

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(bubble)
            addView(panelView)
        }
        root = container

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(24)
            y = dp(200)
        }
        params = lp

        bubble.setOnTouchListener(DragOrClickListener())
        wm.addView(container, lp)
    }

    private fun makeButton(label: String, action: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 16f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            isClickable = true
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#E6212121"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(120), dp(48)).apply {
                topMargin = dp(6)
            }
            setOnClickListener { action() }
        }
    }

    private fun adjustVolume(direction: Int) {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        audio.adjustVolume(direction, AudioManager.FLAG_SHOW_UI)
    }

    private fun toggle() {
        expanded = !expanded
        panel?.visibility = if (expanded) View.VISIBLE else View.GONE
        keepOnScreen()
    }

    /** Keeps the whole bubble + panel inside the screen after it grows or is dragged. */
    private fun keepOnScreen() {
        val view = root ?: return
        val lp = params ?: return
        val dm = resources.displayMetrics
        view.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        lp.x = lp.x.coerceIn(0, maxOf(0, dm.widthPixels - view.measuredWidth))
        lp.y = lp.y.coerceIn(0, maxOf(0, dm.heightPixels - view.measuredHeight))
        windowManager?.updateViewLayout(view, lp)
    }

    private fun removeOverlay() {
        root?.let { view ->
            try {
                windowManager?.removeView(view)
            } catch (_: IllegalArgumentException) {
                // Already removed.
            }
        }
        root = null
        panel = null
        params = null
        expanded = false
    }

    /** Dragging moves the bubble; a short press without movement toggles the panel. */
    private inner class DragOrClickListener : View.OnTouchListener {
        private val slop = ViewConfiguration.get(this@NavAccessibilityService).scaledTouchSlop
        private var startX = 0
        private var startY = 0
        private var downRawX = 0f
        private var downRawY = 0f
        private var moved = false

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            val lp = params ?: return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x
                    startY = lp.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    moved = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!moved && (abs(dx) > slop || abs(dy) > slop)) moved = true
                    if (moved) {
                        lp.x = startX + dx.toInt()
                        lp.y = startY + dy.toInt()
                        root?.let { windowManager?.updateViewLayout(it, lp) }
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) keepOnScreen() else toggle()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> return true
            }
            return false
        }
    }
}
