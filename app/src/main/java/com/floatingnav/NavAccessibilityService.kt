package com.floatingnav

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.KeyEvent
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
 * A floating bubble that rests partly hidden on the left or right screen edge.
 * Click it (mouse or touch) and a pill of icon buttons flows out sideways.
 * Drag the bubble to move it; it snaps to the nearest edge.
 *
 * Everything about the look (size, how far it hides, colours, opacity, speed) and which buttons
 * are shown comes from the settings in the app (see [Prefs]).
 *
 * The overlay window is always given an explicit size, and its size and position are changed in
 * ONE update, so the bubble never jumps sideways while opening or closing.
 */
class NavAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private val rebuild = Runnable { recover() }

    private var windowManager: WindowManager? = null
    private var root: LinearLayout? = null
    private var bubble: ImageView? = null
    private var panel: LinearLayout? = null
    private val buttons = mutableListOf<ImageView>()
    private val buttonKeys = mutableListOf<String>()
    private var params: WindowManager.LayoutParams? = null

    // Settings snapshot, read when the bubble is built.
    private var bs = 0                 // bubble size in px
    private var hiddenPct = Prefs.DEF_HIDDEN
    private var restAlpha = 0.85f
    private var btnPx = 0
    private var speed = 1f
    private var autoClose = false
    private var breathe = true
    private var remember = true
    private var theme: Theme = Themes.get(0)

    private var expanded = false
    private var dockRight = false
    private var dragging = false
    private var hiding = false
    private var animToken = 0
    private var idle: ObjectAnimator? = null
    private var mover: ValueAnimator? = null

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        try {
            if (key == Prefs.ENABLED) {
                if (prefs.getBoolean(Prefs.ENABLED, true)) showOverlay() else hideOverlay()
            } else if ((key == null || key !in Prefs.QUIET_KEYS) && prefs.getBoolean(Prefs.ENABLED, true)) {
                // A setting changed: rebuild once things settle (sliders fire many times).
                handler.removeCallbacks(rebuild)
                handler.postDelayed(rebuild, 250)
            }
        } catch (e: Exception) {
            recover()
        }
    }

    private val pressFeedback = View.OnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                v.animate().scaleX(0.8f).scaleY(0.8f).setStartDelay(0).setDuration(90)
                    .setInterpolator(AccelerateDecelerateInterpolator()).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                v.animate().scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(dur(300))
                    .setInterpolator(OvershootInterpolator(3f)).start()
        }
        false
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        val prefs = Prefs.of(this)
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        // Switching the accessibility service on always brings the bubble back.
        prefs.edit().putBoolean(Prefs.ENABLED, true).apply()
        try {
            showOverlay()
        } catch (e: Exception) {
            recover()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Not used: this service never reads the screen.
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        handler.removeCallbacks(rebuild)
        Prefs.of(this).unregisterOnSharedPreferenceChangeListener(prefListener)
        removeOverlay()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        handler.removeCallbacks(rebuild)
        removeOverlay()
        super.onDestroy()
    }

    // ---------- helpers ----------

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /** Animation duration scaled by the speed setting. */
    private fun dur(ms: Long): Long = (ms / speed).toLong().coerceAtLeast(1L)

    @Suppress("DEPRECATION")
    private fun realMetrics(): DisplayMetrics {
        val wm = windowManager ?: (getSystemService(WINDOW_SERVICE) as WindowManager)
        val metrics = DisplayMetrics()
        wm.defaultDisplay.getRealMetrics(metrics)
        return metrics
    }

    private fun screenW(): Int {
        val wm = windowManager
        if (wm != null && Build.VERSION.SDK_INT >= 30) return wm.currentWindowMetrics.bounds.width()
        return realMetrics().widthPixels
    }

    private fun screenH(): Int {
        val wm = windowManager
        if (wm != null && Build.VERSION.SDK_INT >= 30) return wm.currentWindowMetrics.bounds.height()
        return realMetrics().heightPixels
    }

    private fun hiddenPx(): Int = bs * hiddenPct / 100

    /** Window x when the bubble rests: part of it is off the left or right edge. */
    private fun restX(): Int = if (dockRight) screenW() - bs + hiddenPx() else -hiddenPx()

    private fun clampY(y: Int): Int = y.coerceIn(0, maxOf(0, screenH() - bs))

    private fun unspecified(): Int = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)

    private fun loadConfig() {
        val p = Prefs.of(this)
        bs = dp(p.getInt(Prefs.SIZE, Prefs.DEF_SIZE).coerceIn(36, 96))
        hiddenPct = p.getInt(Prefs.HIDDEN, Prefs.DEF_HIDDEN).coerceIn(0, 80)
        restAlpha = p.getInt(Prefs.OPACITY, Prefs.DEF_OPACITY).coerceIn(20, 100) / 100f
        btnPx = minOf(dp(p.getInt(Prefs.BTN, Prefs.DEF_BTN).coerceIn(28, 64)), bs - dp(8))
        speed = p.getInt(Prefs.SPEED, Prefs.DEF_SPEED).coerceIn(40, 250) / 100f
        autoClose = p.getBoolean(Prefs.AUTO_CLOSE, false)
        breathe = p.getBoolean(Prefs.BREATHE, true)
        remember = p.getBoolean(Prefs.REMEMBER, true)
        theme = Themes.get(p.getInt(Prefs.THEME, 0))
    }

    private fun applyLayout() {
        val view = root ?: return
        val lp = params ?: return
        try {
            windowManager?.updateViewLayout(view, lp)
        } catch (e: IllegalArgumentException) {
            // The view is gone.
        }
    }

    /** Smoothly moves the overlay window. Only one move runs at a time. */
    private fun moveWindowTo(
        toX: Int,
        toY: Int,
        duration: Long,
        delay: Long,
        interpolator: TimeInterpolator,
        onEnd: (() -> Unit)? = null
    ) {
        val lp = params ?: return
        val container = root ?: return
        mover?.cancel()
        val fromX = lp.x
        val fromY = lp.y
        mover = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            startDelay = delay
            this.interpolator = interpolator
            addUpdateListener { animator ->
                if (root !== container) return@addUpdateListener
                val t = animator.animatedValue as Float
                lp.x = (fromX + (toX - fromX) * t).toInt()
                lp.y = (fromY + (toY - fromY) * t).toInt()
                applyLayout()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled || root !== container) return
                    lp.x = toX
                    lp.y = toY
                    applyLayout()
                    onEnd?.invoke()
                }
            })
            start()
        }
    }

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
        loadConfig()
        val prefs = Prefs.of(this)

        val bubbleView = ImageView(this).apply {
            setImageResource(R.drawable.ic_menu)
            val pad = bs * 27 / 100
            setPadding(pad, pad, pad, pad)
            contentDescription = "Floating navigation"
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, theme.bubble)
                .apply { setShape(GradientDrawable.OVAL) }
            layoutParams = LinearLayout.LayoutParams(bs, bs)
        }

        val panelView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
            visibility = View.GONE
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, theme.panel)
                .apply { setCornerRadius(bs / 2f) }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, bs)
        }

        buttons.clear()
        buttonKeys.clear()
        for (feature in Prefs.FEATURES) {
            if (!feature.supported || !Prefs.featureOn(prefs, feature)) continue
            val key = feature.key
            val button = ImageView(this).apply {
                setImageResource(feature.icon)
                val pad = btnPx * 24 / 100
                setPadding(pad, pad, pad, pad)
                contentDescription = feature.label
                background = GradientDrawable().apply {
                    setShape(GradientDrawable.OVAL)
                    setColor(0x33FFFFFF)
                }
                layoutParams = LinearLayout.LayoutParams(btnPx, btnPx).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
                setOnClickListener { onButton(key) }
                setOnTouchListener(pressFeedback)
            }
            panelView.addView(button)
            buttons.add(button)
            buttonKeys.add(key)
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        dockRight = remember && prefs.getBoolean(Prefs.DOCK_RIGHT, false)
        val startY = if (remember) prefs.getInt(Prefs.POS_Y, dp(200)) else dp(200)

        val lp = WindowManager.LayoutParams(
            bs,
            bs,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        root = container
        bubble = bubbleView
        panel = panelView
        params = lp
        expanded = false
        dragging = false

        arrange()
        lp.x = restX()
        lp.y = clampY(startY)
        bubbleView.alpha = restAlpha
        bubbleView.setOnTouchListener(DragOrClickListener())
        wm.addView(container, lp)

        // Pop in with a springy overshoot, then start the gentle idle "breathing".
        bubbleView.scaleX = 0f
        bubbleView.scaleY = 0f
        bubbleView.animate().scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(dur(450))
            .setInterpolator(OvershootInterpolator(2.2f))
            .withEndAction { startIdle() }
            .start()
    }

    private fun hideOverlay() {
        val view = root ?: return
        hiding = true
        view.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).setStartDelay(0).setDuration(dur(250))
            .withEndAction { if (hiding) removeOverlay() }
            .start()
    }

    private fun removeOverlay() {
        mover?.cancel()
        mover = null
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
        buttonKeys.clear()
        expanded = false
        dragging = false
        hiding = false
    }

    /** If anything goes wrong while animating or dragging, rebuild the bubble instead of crashing. */
    private fun recover() {
        try {
            removeOverlay()
            if (Prefs.of(this).getBoolean(Prefs.ENABLED, true)) showOverlay()
        } catch (e: Exception) {
            // Nothing more we can do; the service stays alive.
        }
    }

    // ---------- layout ----------

    /** The panel goes on the inner side of the bubble: right of it on the left edge, left of it on the right edge. */
    private fun arrange() {
        val container = root ?: return
        val bubbleView = bubble ?: return
        val panelView = panel ?: return
        // Already in the right order: do nothing. Re-parenting views while a touch is being
        // delivered to them is what used to crash the service.
        val first: View = if (dockRight) panelView else bubbleView
        if (container.childCount == 2 && container.getChildAt(0) === first) return
        container.removeAllViews()
        if (dockRight) {
            container.addView(panelView)
            container.addView(bubbleView)
        } else {
            container.addView(bubbleView)
            container.addView(panelView)
        }
    }

    /** Where the bubble's left edge is on screen right now, from the window position and size. */
    private fun bubbleLeft(lp: WindowManager.LayoutParams): Int =
        if (dockRight) lp.x + lp.width - bs else lp.x

    // ---------- animations ----------

    private fun startIdle() {
        val view = bubble ?: return
        if (!breathe || expanded || dragging) return
        idle?.cancel()
        idle = ObjectAnimator.ofPropertyValuesHolder(
            view,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.07f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.07f)
        ).apply {
            duration = dur(1700)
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
        val container = root ?: return
        val lp = params ?: return
        if (buttons.isEmpty()) return // every button is switched off in the app
        val alreadyWide = panelView.visibility == View.VISIBLE // reopened while still closing
        expanded = true
        animToken++
        stopIdle()
        mover?.cancel()
        bubbleView.animate().cancel()
        arrange()

        panelView.visibility = View.VISIBLE
        container.measure(unspecified(), unspecified())
        val width = container.measuredWidth
        panelView.pivotX = if (dockRight) panelView.measuredWidth.toFloat() else 0f
        panelView.pivotY = panelView.measuredHeight / 2f
        panelView.animate().cancel()
        if (!alreadyWide) {
            panelView.alpha = 0f
            panelView.scaleX = 0.1f
            buttons.forEach {
                it.animate().cancel()
                it.scaleX = 0f
                it.scaleY = 0f
                it.alpha = 0f
            }
            // The window grows to hold the panel. Size and position change in ONE update, with the
            // bubble staying exactly where it is, so nothing jumps.
            lp.width = width
            lp.height = bs
            lp.x = if (dockRight) lp.x + bs - width else lp.x
            applyLayout()
        }
        moveWindowTo(
            toX = if (dockRight) screenW() - width else 0,
            toY = lp.y,
            duration = dur(420),
            delay = 0,
            interpolator = OvershootInterpolator(0.8f)
        )

        bubbleView.animate()
            .alpha(1f).rotation(if (dockRight) -90f else 90f)
            .setStartDelay(0).setDuration(dur(420))
            .setInterpolator(OvershootInterpolator(1.4f))
            .start()
        panelView.animate()
            .alpha(1f).scaleX(1f)
            .setStartDelay(0).setDuration(dur(450))
            .setInterpolator(OvershootInterpolator(1.0f))
            .start()

        val count = buttons.size
        buttons.forEachIndexed { index, button ->
            val order = if (dockRight) count - 1 - index else index
            button.animate()
                .scaleX(1f).scaleY(1f).alpha(1f)
                .setStartDelay(dur(80L + order * 45L)).setDuration(dur(380))
                .setInterpolator(OvershootInterpolator(2.4f))
                .start()
        }
    }

    private fun collapse() {
        val bubbleView = bubble ?: return
        val panelView = panel ?: return
        val lp = params ?: return
        expanded = false
        val token = ++animToken

        val count = buttons.size
        buttons.forEachIndexed { index, button ->
            val order = if (dockRight) index else count - 1 - index
            button.animate()
                .scaleX(0f).scaleY(0f).alpha(0f)
                .setStartDelay(dur(order * 30L)).setDuration(dur(200))
                .setInterpolator(AccelerateInterpolator())
                .start()
        }
        bubbleView.animate()
            .alpha(restAlpha).rotation(0f)
            .setStartDelay(dur(120)).setDuration(dur(380))
            .setInterpolator(OvershootInterpolator(1.2f))
            .start()
        panelView.animate()
            .alpha(0f).scaleX(0.1f)
            .setStartDelay(dur(120)).setDuration(dur(260))
            .setInterpolator(AccelerateDecelerateInterpolator())
            .withEndAction {
                if (token == animToken && !expanded) {
                    // Shrink the window back to just the bubble. Size and position change in one
                    // update with the bubble staying where it is, then it glides to the edge.
                    val left = bubbleLeft(lp)
                    panelView.visibility = View.GONE
                    lp.width = bs
                    lp.height = bs
                    lp.x = left
                    applyLayout()
                    moveWindowTo(restX(), lp.y, dur(420), dur(40), OvershootInterpolator(0.8f)) {
                        startIdle()
                    }
                }
            }
            .start()
    }

    private fun beginDrag() {
        val bubbleView = bubble ?: return
        val panelView = panel ?: return
        val lp = params ?: return
        dragging = true
        animToken++
        mover?.cancel()
        stopIdle()
        bubbleView.animate().cancel()
        panelView.animate().cancel()
        buttons.forEach { it.animate().cancel() }

        // Drop the panel and carry just the bubble, starting exactly where it is now.
        val left = bubbleLeft(lp)
        expanded = false
        panelView.visibility = View.GONE
        bubbleView.rotation = 0f
        bubbleView.alpha = 1f
        lp.width = bs
        lp.height = bs
        lp.x = left
        applyLayout()
    }

    private fun endDrag() {
        val lp = params ?: return
        val bubbleView = bubble ?: return
        val container = root ?: return
        if (!dragging) return

        dockRight = lp.x + bs / 2 > screenW() / 2
        // Re-order the views only after the current touch has finished.
        container.post { if (root === container) arrange() }
        val toY = clampY(lp.y)
        moveWindowTo(restX(), toY, dur(460), 0, OvershootInterpolator(0.8f)) {
            dragging = false
            bubbleView.animate().alpha(restAlpha).setStartDelay(0).setDuration(dur(300)).start()
            if (remember) {
                Prefs.of(this).edit()
                    .putInt(Prefs.POS_Y, toY)
                    .putBoolean(Prefs.DOCK_RIGHT, dockRight)
                    .apply()
            }
            startIdle()
        }
    }

    // ---------- actions ----------

    private fun onButton(key: String) {
        try {
            perform(key)
        } catch (e: Exception) {
            Toast.makeText(this, "That action isn't available on this device.", Toast.LENGTH_SHORT).show()
        }
        val repeatable = key == "volup" || key == "voldown" || key == "mute"
        if (autoClose && !repeatable && key != "hide" && expanded) collapse()
    }

    private fun perform(key: String) {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        when (key) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            "quicksettings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            "screenshot" -> if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
            "lock" -> if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            "powermenu" -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
            "voldown" -> audio.adjustVolume(AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            "volup" -> audio.adjustVolume(AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            "mute" -> {
                if (Build.VERSION.SDK_INT >= 23) {
                    audio.adjustVolume(AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
                } else {
                    audio.adjustVolume(AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                }
            }
            "playpause" -> {
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
            }
            "settings" -> startActivity(
                Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            "hide" -> turnOff()
        }
    }

    private fun turnOff() {
        Prefs.of(this).edit().putBoolean(Prefs.ENABLED, false).apply()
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
            return try {
                handle(event)
            } catch (e: Exception) {
                moved = false
                recover()
                true
            }
        }

        private fun handle(event: MotionEvent): Boolean {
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
                        val hide = hiddenPx()
                        lp.x = (startX + (event.rawX - downX).toInt())
                            .coerceIn(-hide, screenW() - bs + hide)
                        lp.y = clampY(startY + (event.rawY - downY).toInt())
                        applyLayout()
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val wasMoved = moved
                    moved = false
                    if (wasMoved) endDrag() else toggle()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    val wasMoved = moved
                    moved = false
                    if (wasMoved) endDrag()
                    return true
                }
            }
            return false
        }
    }
}
