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
import android.view.accessibility.AccessibilityNodeInfo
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
 * Two overlay windows are used so that no window is ever resized (resizing was what made the
 * bubble jump sideways):
 *  - the BUBBLE window: always the same size, only ever moved;
 *  - the PANEL window: created when the buttons open, removed when they close.
 * Both have a little extra room around their content so the breathing/overshoot animations are
 * never clipped flat at the window edge.
 */
class NavAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private val rebuild = Runnable { recover() }

    /**
     * Runs shortly after a click outside the open buttons. Clicking the bubble itself also counts
     * as "outside" for the button window, so it is skipped while the bubble is being pressed
     * (the bubble's own click already closes the buttons).
     */
    private val closeAfterOutsideClick = Runnable {
        if (expanded && !touchingBubble && !dragging) collapse()
    }

    private var windowManager: WindowManager? = null
    private var root: LinearLayout? = null
    private var bubble: ImageView? = null
    private var panel: LinearLayout? = null
    private var panelRoot: LinearLayout? = null
    private var panelLp: WindowManager.LayoutParams? = null
    private var panelAttached = false
    private val buttons = mutableListOf<ImageView>()
    private var params: WindowManager.LayoutParams? = null

    // Settings snapshot, read when the bubble is built.
    private var bs = 0                 // bubble size in px
    private var pad = 0                // room around the bubble inside its window, in px
    private var hiddenPct = Prefs.DEF_HIDDEN
    private var restAlpha = 0.85f
    private var btnPx = 0
    private var speed = 1f
    private var autoClose = false
    private var outsideClose = true
    private var touchingBubble = false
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

    /** Size of the bubble window: the bubble plus room all around it. */
    private fun windowSize(): Int = bs + 2 * pad

    /** Window x when the bubble rests: part of the bubble is off the left or right edge. */
    private fun restX(): Int =
        (if (dockRight) screenW() - bs + hiddenPx() else -hiddenPx()) - pad

    /** Window x when the bubble is fully on screen. */
    private fun fullX(): Int = (if (dockRight) screenW() - bs else 0) - pad

    /** Window y limits so the bubble itself stays on screen. */
    private fun clampY(y: Int): Int = y.coerceIn(-pad, maxOf(-pad, screenH() - bs - pad))

    private fun unspecified(): Int = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)

    private fun loadConfig() {
        val p = Prefs.of(this)
        bs = dp(p.getInt(Prefs.SIZE, Prefs.DEF_SIZE).coerceIn(36, 96))
        pad = dp(8)
        hiddenPct = p.getInt(Prefs.HIDDEN, Prefs.DEF_HIDDEN).coerceIn(0, 80)
        restAlpha = p.getInt(Prefs.OPACITY, Prefs.DEF_OPACITY).coerceIn(20, 100) / 100f
        btnPx = minOf(dp(p.getInt(Prefs.BTN, Prefs.DEF_BTN).coerceIn(28, 64)), bs - dp(8))
        speed = p.getInt(Prefs.SPEED, Prefs.DEF_SPEED).coerceIn(40, 250) / 100f
        autoClose = p.getBoolean(Prefs.AUTO_CLOSE, false)
        outsideClose = p.getBoolean(Prefs.OUTSIDE_CLOSE, true)
        breathe = p.getBoolean(Prefs.BREATHE, true)
        remember = p.getBoolean(Prefs.REMEMBER, true)
        theme = Themes.get(p.getInt(Prefs.THEME, 0))
    }

    private fun overlayFlags(): Int =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

    private fun applyLayout() {
        val view = root ?: return
        val lp = params ?: return
        try {
            windowManager?.updateViewLayout(view, lp)
        } catch (e: IllegalArgumentException) {
            // The view is gone.
        }
    }

    /** Smoothly moves the bubble window. Only one move runs at a time. */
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
            val inner = bs * 27 / 100
            setPadding(inner, inner, inner, inner)
            contentDescription = "Floating navigation"
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, theme.bubble)
                .apply { setShape(GradientDrawable.OVAL) }
            layoutParams = LinearLayout.LayoutParams(bs, bs)
        }

        val panelView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, theme.panel)
                .apply { setCornerRadius(bs / 2f) }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, bs)
        }

        buttons.clear()
        val keys = mutableListOf<String>()
        for (feature in Prefs.FEATURES) {
            if (!feature.supported || !Prefs.featureOn(prefs, feature)) continue
            val key = feature.key
            val button = ImageView(this).apply {
                setImageResource(feature.icon)
                val inner = btnPx * 24 / 100
                setPadding(inner, inner, inner, inner)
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
            keys.add(key)
        }

        // Room around the bubble so it can grow (breathing) without being cut off.
        val container = LinearLayout(this).apply {
            setPadding(pad, pad, pad, pad)
            clipToPadding = false
            clipChildren = false
            addView(bubbleView)
        }

        // Holder for the panel; it is only added to the screen while the buttons are open.
        val holder = LinearLayout(this).apply {
            clipToPadding = false
            clipChildren = false
            addView(panelView)
            // Android reports clicks outside this window as ACTION_OUTSIDE.
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_OUTSIDE && outsideClose) {
                    val serviceHandler = this@NavAccessibilityService.handler
                    serviceHandler.removeCallbacks(closeAfterOutsideClick)
                    serviceHandler.postDelayed(closeAfterOutsideClick, 80)
                }
                false
            }
        }

        dockRight = remember && prefs.getBoolean(Prefs.DOCK_RIGHT, false)
        val savedTop = if (remember) prefs.getInt(Prefs.POS_Y, dp(200)) else dp(200)

        val lp = WindowManager.LayoutParams(
            windowSize(),
            windowSize(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            overlayFlags(),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        root = container
        bubble = bubbleView
        panel = panelView
        panelRoot = holder
        panelLp = null
        panelAttached = false
        params = lp
        expanded = false
        dragging = false

        lp.x = restX()
        lp.y = clampY(savedTop - pad)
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
        removePanelWindow()
        view.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).setStartDelay(0).setDuration(dur(250))
            .withEndAction { if (hiding) removeOverlay() }
            .start()
    }

    private fun removeOverlay() {
        handler.removeCallbacks(closeAfterOutsideClick)
        touchingBubble = false
        mover?.cancel()
        mover = null
        idle?.cancel()
        idle = null
        removePanelWindow()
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
        panelRoot = null
        panelLp = null
        params = null
        buttons.clear()
        expanded = false
        dragging = false
        hiding = false
    }

    private fun removePanelWindow() {
        val holder = panelRoot
        if (panelAttached && holder != null) {
            try {
                windowManager?.removeView(holder)
            } catch (e: IllegalArgumentException) {
                // Already removed.
            }
        }
        panelAttached = false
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
        val holder = panelRoot ?: return
        val lp = params ?: return
        val wm = windowManager ?: return
        if (buttons.isEmpty()) return // every button is switched off in the app
        val reopening = panelAttached // reopened while it was still closing
        expanded = true
        animToken++
        stopIdle()
        mover?.cancel()
        bubbleView.animate().cancel()

        // Place the panel window right next to where the bubble will end up. The bubble's own
        // window is never resized; it just slides fully on screen.
        holder.setPadding(if (dockRight) pad else 0, pad, if (dockRight) 0 else pad, pad)
        holder.measure(unspecified(), unspecified())
        val width = holder.measuredWidth
        val finalLeft = if (dockRight) screenW() - bs else 0
        val plp = panelLp ?: WindowManager.LayoutParams(
            width,
            windowSize(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            overlayFlags() or
                (if (outsideClose) WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH else 0),
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }.also { panelLp = it }
        plp.width = width
        plp.height = windowSize()
        plp.x = if (dockRight) finalLeft - width else finalLeft + bs
        plp.y = lp.y

        panelView.pivotX = if (dockRight) panelView.measuredWidth.toFloat() else 0f
        panelView.pivotY = bs / 2f
        if (!reopening) {
            panelView.animate().cancel()
            panelView.alpha = 0f
            panelView.scaleX = 0.1f
            buttons.forEach {
                it.animate().cancel()
                it.scaleX = 0f
                it.scaleY = 0f
                it.alpha = 0f
            }
            wm.addView(holder, plp)
            panelAttached = true
        } else {
            try {
                wm.updateViewLayout(holder, plp)
            } catch (e: IllegalArgumentException) {
                // Not attached any more; it will be added the next time.
                panelAttached = false
            }
        }

        moveWindowTo(
            toX = fullX(),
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
                    removePanelWindow()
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
        dragging = true
        animToken++
        mover?.cancel()
        stopIdle()
        bubbleView.animate().cancel()
        panelView.animate().cancel()
        buttons.forEach { it.animate().cancel() }

        // Drop the panel and carry just the bubble from exactly where it is.
        expanded = false
        removePanelWindow()
        bubbleView.rotation = 0f
        bubbleView.alpha = 1f
    }

    private fun endDrag() {
        val lp = params ?: return
        val bubbleView = bubble ?: return
        if (!dragging) return

        dockRight = lp.x + pad + bs / 2 > screenW() / 2
        val toY = clampY(lp.y)
        moveWindowTo(restX(), toY, dur(460), 0, OvershootInterpolator(0.8f)) {
            dragging = false
            bubbleView.animate().alpha(restAlpha).setStartDelay(0).setDuration(dur(300)).start()
            if (remember) {
                Prefs.of(this).edit()
                    .putInt(Prefs.POS_Y, toY + pad)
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
        val repeatable = key == "volup" || key == "voldown" || key == "mute" || key.startsWith("dpad_")
        if (autoClose && !repeatable && key != "hide" && expanded) collapse()
    }

    private fun perform(key: String) {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        when (key) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "dpad_left" -> dpad(View.FOCUS_LEFT)
            "dpad_up" -> dpad(View.FOCUS_UP)
            "dpad_down" -> dpad(View.FOCUS_DOWN)
            "dpad_right" -> dpad(View.FOCUS_RIGHT)
            "dpad_ok" -> dpadOk()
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

    // ---------- D-pad ----------
    //
    // Android only lets the system inject real remote-control key presses. What an accessibility
    // service can do is move the on-screen focus highlight and click the focused item, which is
    // what a remote does in most TV apps. Apps that handle remote keys themselves (some games and
    // video players) may not react.

    private fun focusedNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)

    private fun firstFocusable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isFocusable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = firstFocusable(child)
            if (found != null) return found
        }
        return null
    }

    private fun dpad(direction: Int) {
        val rootNode = rootInActiveWindow ?: return
        val current = focusedNode(rootNode)
        // Nothing focused yet: start from the first focusable item, like a remote's first press.
        val target = if (current != null) current.focusSearch(direction) else firstFocusable(rootNode)
        target?.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
    }

    private fun dpadOk() {
        val rootNode = rootInActiveWindow ?: return
        focusedNode(rootNode)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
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

    /** Dragging moves the bubble; a short press without movement opens or closes the buttons. */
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
                    touchingBubble = true
                    handler.removeCallbacks(closeAfterOutsideClick)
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
                            .coerceIn(-hide - pad, screenW() - bs + hide - pad)
                        lp.y = clampY(startY + (event.rawY - downY).toInt())
                        applyLayout()
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val wasMoved = moved
                    moved = false
                    touchingBubble = false
                    handler.removeCallbacks(closeAfterOutsideClick)
                    if (wasMoved) endDrag() else toggle()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    val wasMoved = moved
                    moved = false
                    touchingBubble = false
                    if (wasMoved) endDrag()
                    return true
                }
            }
            return false
        }
    }
}
