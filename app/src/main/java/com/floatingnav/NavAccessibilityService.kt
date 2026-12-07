package com.floatingnav

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.AccelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import kotlin.math.abs

/**
 * A floating bubble that rests half-hidden on the left or right screen edge.
 * Click it (mouse or touch) and a smoothie-coloured pill of icon buttons flows out sideways:
 * Back, Home, Recents, Volume down, Volume up and Power (turns the bubble off).
 * Drag the bubble to move it; it snaps to the nearest edge with a springy motion.
 *
 * Back / Home / Recents use accessibility global actions. Volume uses AudioManager.
 * The bubble can be switched on and off from the app screen or with the power icon.
 */
class NavAccessibilityService : AccessibilityService() {

    companion object {
        const val PREFS = "floatingnav"
        const val KEY_ENABLED = "enabled"
        const val FEATURE_PREFIX = "feature_"

        /** key, label shown in the app. Every feature is on by default. */
        val FEATURES = listOf(
            "back" to "Back",
            "home" to "Home",
            "recents" to "Recent apps",
            "voldown" to "Volume down",
            "volup" to "Volume up",
            "power" to "Power (turn the button off)"
        )
    }

    private var windowManager: WindowManager? = null
    private var root: LinearLayout? = null
    private var bubble: ImageView? = null
    private var panel: LinearLayout? = null
    private val buttons = mutableListOf<ImageView>()
    private var params: WindowManager.LayoutParams? = null

    private var expanded = false
    private var dockRight = false
    private var dragging = false
    private var hiding = false
    private var animToken = 0
    private var idle: ObjectAnimator? = null
    private var snap: ValueAnimator? = null

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        if (key == KEY_ENABLED) {
            if (prefs.getBoolean(KEY_ENABLED, true)) showOverlay() else hideOverlay()
        } else if (key != null && key.startsWith(FEATURE_PREFIX) && prefs.getBoolean(KEY_ENABLED, true)) {
            // A feature was switched on or off: rebuild the bubble with the new set of buttons.
            removeOverlay()
            showOverlay()
        }
    }

    private fun featureOn(key: String): Boolean =
        getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(FEATURE_PREFIX + key, true)

    private val pressFeedback = View.OnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                v.animate().scaleX(0.8f).scaleY(0.8f).setStartDelay(0).setDuration(90)
                    .setInterpolator(AccelerateDecelerateInterpolator()).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                v.animate().scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(300)
                    .setInterpolator(OvershootInterpolator(3f)).start()
        }
        false
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        if (prefs.getBoolean(KEY_ENABLED, true)) showOverlay()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Not used: this service never reads the screen.
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        getSharedPreferences(PREFS, MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(prefListener)
        removeOverlay()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        removeOverlay()
        super.onDestroy()
    }

    // ---------- helpers ----------

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun screenW(): Int = resources.displayMetrics.widthPixels

    private fun screenH(): Int = resources.displayMetrics.heightPixels

    private fun bubbleSize(): Int = dp(56)

    /** How far the bubble is pushed off the screen edge while resting (half of it). */
    private fun restingShift(): Float = if (dockRight) bubbleSize() / 2f else -bubbleSize() / 2f

    private fun unspecified(): Int = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)

    // ---------- overlay lifecycle ----------

    private fun showOverlay() {
        hiding = false
        val existing = root
        if (existing != null) {
            existing.animate().cancel()
            existing.alpha = 1f
            existing.scaleX = 1f
            existing.scaleY = 1f
            return
        }

        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager = wm
        val bs = bubbleSize()

        val bubbleView = ImageView(this).apply {
            setImageResource(R.drawable.ic_menu)
            setPadding(dp(15), dp(15), dp(15), dp(15))
            contentDescription = "Floating navigation"
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFFFF5E9C.toInt(), 0xFFFF9A62.toInt())
            ).apply { setShape(GradientDrawable.OVAL) }
            layoutParams = LinearLayout.LayoutParams(bs, bs)
        }

        val panelView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            visibility = View.GONE
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xF2FF7EB3.toInt(), 0xF2FF9F6B.toInt(), 0xF2B58CFF.toInt())
            ).apply { setCornerRadius(dp(40).toFloat()) }
        }

        buttons.clear()
        fun addButton(key: String, icon: Int, description: String, action: () -> Unit) {
            if (!featureOn(key)) return
            val button = ImageView(this).apply {
                setImageResource(icon)
                setPadding(dp(9), dp(9), dp(9), dp(9))
                contentDescription = description
                background = GradientDrawable().apply {
                    setShape(GradientDrawable.OVAL)
                    setColor(0x33FFFFFF)
                }
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
                setOnClickListener { action() }
                setOnTouchListener(pressFeedback)
            }
            panelView.addView(button)
            buttons.add(button)
        }
        addButton("back", R.drawable.ic_back, "Back") { performGlobalAction(GLOBAL_ACTION_BACK) }
        addButton("home", R.drawable.ic_home, "Home") { performGlobalAction(GLOBAL_ACTION_HOME) }
        addButton("recents", R.drawable.ic_recents, "Recent apps") { performGlobalAction(GLOBAL_ACTION_RECENTS) }
        addButton("voldown", R.drawable.ic_vol_down, "Volume down") { changeVolume(AudioManager.ADJUST_LOWER) }
        addButton("volup", R.drawable.ic_vol_up, "Volume up") { changeVolume(AudioManager.ADJUST_RAISE) }
        addButton("power", R.drawable.ic_power, "Turn off") { turnOff() }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = dp(200)
        }

        root = container
        bubble = bubbleView
        panel = panelView
        params = lp
        expanded = false
        dockRight = false
        dragging = false

        arrange()
        bubbleView.translationX = restingShift()
        bubbleView.alpha = 0.75f
        bubbleView.setOnTouchListener(DragOrClickListener())
        wm.addView(container, lp)

        // Pop in with a springy overshoot, then start the gentle idle "breathing".
        bubbleView.scaleX = 0f
        bubbleView.scaleY = 0f
        bubbleView.animate().scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(450)
            .setInterpolator(OvershootInterpolator(2.2f))
            .withEndAction { startIdle() }
            .start()
    }

    private fun hideOverlay() {
        val view = root ?: return
        hiding = true
        view.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).setStartDelay(0).setDuration(250)
            .withEndAction { if (hiding) removeOverlay() }
            .start()
    }

    private fun removeOverlay() {
        snap?.cancel()
        snap = null
        idle?.cancel()
        idle = null
        root?.let { view ->
            view.animate().cancel()
            try {
                windowManager?.removeView(view)
            } catch (e: IllegalArgumentException) {
                // Already removed.
            }
        }
        root = null
        bubble = null
        panel = null
        params = null
        buttons.clear()
        expanded = false
        dragging = false
        hiding = false
    }

    // ---------- layout ----------

    /** The panel goes on the inner side of the bubble: right of it on the left edge, left of it on the right edge. */
    private fun arrange() {
        val container = root ?: return
        val bubbleView = bubble ?: return
        val panelView = panel ?: return
        container.removeAllViews()
        if (dockRight) {
            container.addView(panelView)
            container.addView(bubbleView)
        } else {
            container.addView(bubbleView)
            container.addView(panelView)
        }
    }

    /** Sizes and places the window so it hugs the docked edge in its current state. */
    private fun layoutWindow() {
        val container = root ?: return
        val lp = params ?: return
        container.measure(unspecified(), unspecified())
        lp.x = if (dockRight) screenW() - container.measuredWidth else 0
        lp.y = lp.y.coerceIn(0, maxOf(0, screenH() - container.measuredHeight))
        windowManager?.updateViewLayout(container, lp)
    }

    // ---------- animations ----------

    private fun startIdle() {
        val view = bubble ?: return
        if (expanded || dragging) return
        idle?.cancel()
        idle = ObjectAnimator.ofPropertyValuesHolder(
            view,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.07f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.07f)
        ).apply {
            duration = 1700
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            start()
        }
    }

    private fun stopIdle() {
        idle?.cancel()
        idle = null
        bubble?.let {
            it.scaleX = 1f
            it.scaleY = 1f
        }
    }

    private fun toggle() {
        if (expanded) collapse() else expand()
    }

    private fun expand() {
        val bubbleView = bubble ?: return
        val panelView = panel ?: return
        if (buttons.isEmpty()) return // every feature is switched off in the app
        expanded = true
        animToken++
        stopIdle()
        bubbleView.animate().cancel()
        arrange()

        panelView.visibility = View.VISIBLE
        panelView.measure(unspecified(), unspecified())
        panelView.pivotX = if (dockRight) panelView.measuredWidth.toFloat() else 0f
        panelView.pivotY = panelView.measuredHeight / 2f
        panelView.animate().cancel()
        panelView.alpha = 0f
        panelView.scaleX = 0.1f
        buttons.forEach {
            it.animate().cancel()
            it.scaleX = 0f
            it.scaleY = 0f
            it.alpha = 0f
        }
        layoutWindow()

        bubbleView.animate()
            .translationX(0f).alpha(1f).rotation(if (dockRight) -90f else 90f)
            .setStartDelay(0).setDuration(420)
            .setInterpolator(OvershootInterpolator(1.6f))
            .start()
        panelView.animate()
            .alpha(1f).scaleX(1f)
            .setStartDelay(0).setDuration(450)
            .setInterpolator(OvershootInterpolator(1.15f))
            .start()

        val count = buttons.size
        buttons.forEachIndexed { index, button ->
            val order = if (dockRight) count - 1 - index else index
            button.animate()
                .scaleX(1f).scaleY(1f).alpha(1f)
                .setStartDelay(80L + order * 45L).setDuration(380)
                .setInterpolator(OvershootInterpolator(2.6f))
                .start()
        }
    }

    private fun collapse() {
        val bubbleView = bubble ?: return
        val panelView = panel ?: return
        expanded = false
        val token = ++animToken

        val count = buttons.size
        buttons.forEachIndexed { index, button ->
            val order = if (dockRight) index else count - 1 - index
            button.animate()
                .scaleX(0f).scaleY(0f).alpha(0f)
                .setStartDelay(order * 30L).setDuration(200)
                .setInterpolator(AccelerateInterpolator())
                .start()
        }
        panelView.animate()
            .alpha(0f).scaleX(0.1f)
            .setStartDelay(120).setDuration(260)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .withEndAction {
                if (token == animToken && !expanded) {
                    panelView.visibility = View.GONE
                    layoutWindow()
                    startIdle()
                }
            }
            .start()
        bubbleView.animate()
            .translationX(restingShift()).alpha(0.75f).rotation(0f)
            .setStartDelay(160).setDuration(420)
            .setInterpolator(OvershootInterpolator(1.3f))
            .start()
    }

    private fun beginDrag() {
        val bubbleView = bubble ?: return
        val panelView = panel ?: return
        val container = root ?: return
        val lp = params ?: return
        dragging = true
        animToken++
        snap?.cancel()
        stopIdle()
        bubbleView.animate().cancel()
        panelView.animate().cancel()
        buttons.forEach { it.animate().cancel() }

        // Take the bubble's real on-screen position, then show it fully while it is carried.
        val location = IntArray(2)
        bubbleView.getLocationOnScreen(location)
        expanded = false
        panelView.visibility = View.GONE
        bubbleView.translationX = 0f
        bubbleView.alpha = 1f
        bubbleView.rotation = 0f
        lp.x = location[0]
        lp.y = location[1]
        windowManager?.updateViewLayout(container, lp)
    }

    private fun endDrag() {
        val lp = params ?: return
        val container = root ?: return
        val bubbleView = bubble ?: return
        val bs = bubbleSize()

        dockRight = lp.x + bs / 2 > screenW() / 2
        arrange()
        val fromX = lp.x
        val fromY = lp.y
        val toX = if (dockRight) screenW() - bs else 0
        val toY = lp.y.coerceIn(0, maxOf(0, screenH() - bs))

        snap?.cancel()
        snap = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 460
            interpolator = OvershootInterpolator(1.4f)
            addUpdateListener { animator ->
                if (root !== container) return@addUpdateListener
                val t = animator.animatedValue as Float
                lp.x = (fromX + (toX - fromX) * t).toInt()
                lp.y = (fromY + (toY - fromY) * t).toInt()
                windowManager?.updateViewLayout(container, lp)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled || root !== container) return
                    dragging = false
                    bubbleView.animate()
                        .translationX(restingShift()).alpha(0.75f)
                        .setStartDelay(450).setDuration(420)
                        .setInterpolator(OvershootInterpolator(1.3f))
                        .withEndAction { startIdle() }
                        .start()
                }
            })
            start()
        }
    }

    // ---------- actions ----------

    private fun changeVolume(direction: Int) {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        audio.adjustVolume(direction, AudioManager.FLAG_SHOW_UI)
    }

    private fun turnOff() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, false).apply()
        Toast.makeText(
            this,
            "Floating button is off. Turn it back on in the Floating Nav app.",
            Toast.LENGTH_LONG
        ).show()
    }

    // ---------- touch ----------

    /** Dragging moves the bubble; a short press without movement opens or closes the panel. */
    private inner class DragOrClickListener : View.OnTouchListener {
        private val slop = ViewConfiguration.get(this@NavAccessibilityService).scaledTouchSlop
        private var startX = 0
        private var startY = 0
        private var downX = 0f
        private var downY = 0f
        private var moved = false

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            val lp = params ?: return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    moved = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!moved) {
                        if (abs(event.rawX - downX) > slop || abs(event.rawY - downY) > slop) {
                            moved = true
                            beginDrag()
                            startX = lp.x
                            startY = lp.y
                            downX = event.rawX
                            downY = event.rawY
                        }
                    } else {
                        lp.x = startX + (event.rawX - downX).toInt()
                        lp.y = (startY + (event.rawY - downY).toInt())
                            .coerceIn(0, maxOf(0, screenH() - bubbleSize()))
                        root?.let { windowManager?.updateViewLayout(it, lp) }
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) endDrag() else toggle()
                    moved = false
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (moved) endDrag()
                    moved = false
                    return true
                }
            }
            return false
        }
    }
}
