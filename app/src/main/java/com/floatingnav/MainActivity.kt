package com.floatingnav

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var statusText: TextView
    private lateinit var statusDot: View
    private lateinit var mainSwitch: Switch
    private val swatches = mutableListOf<View>()

    private val bg = 0xFF0E1016.toInt()
    private val cardColor = 0xFF1A1D28.toInt()
    private val muted = 0xFF9AA3B5.toInt()

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs.of(this)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(32))
        }

        buildHeader(page)
        buildStatusCard(page)
        buildAppearanceCard(page)
        buildButtonsCard(page)
        buildBehaviourCard(page)
        buildFooter(page)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(bg)
            isFillViewport = true
            addView(page)
        })
    }

    override fun onResume() {
        super.onResume()
        mainSwitch.isChecked = prefs.getBoolean(Prefs.ENABLED, true)
        refreshStatus()
    }

    // ---------- sections ----------

    private fun buildHeader(parent: LinearLayout) {
        val theme = Themes.get(prefs.getInt(Prefs.THEME, 0))
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(24), dp(22), dp(24))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, theme.bubble)
                .apply { cornerRadius = dp(24).toFloat() }
        }
        header.addView(label("Floating Nav", 30f, Color.WHITE, bold = true))
        header.addView(
            label(
                "A floating bubble with the buttons you choose. Click it and they slide out. Drag it to move it.",
                15f, 0xFFFFFFFF.toInt()
            ).apply { alpha = 0.92f; setPadding(0, dp(6), 0, 0) }
        )
        parent.addView(header, spaced())
    }

    private fun buildStatusCard(parent: LinearLayout) {
        val card = card()

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(12), dp(12)).apply { rightMargin = dp(10) }
        }
        statusText = label("", 16f, Color.WHITE, bold = true)
        row.addView(statusDot)
        row.addView(statusText)
        card.addView(row)

        card.addView(
            label(
                "The bubble only shows while Floating Nav is switched on in Android's Accessibility settings.",
                13f, muted
            ).apply { setPadding(0, dp(8), 0, dp(12)) }
        )
        card.addView(pill("Open Accessibility settings") { openAccessibility() })

        mainSwitch = Switch(this).apply {
            text = "Show floating button"
            textSize = 17f
            setTextColor(Color.WHITE)
            setPadding(0, dp(16), 0, 0)
            isChecked = prefs.getBoolean(Prefs.ENABLED, true)
            setOnCheckedChangeListener { view, checked ->
                if (!view.isPressed) return@setOnCheckedChangeListener // ignore changes made by the code
                prefs.edit().putBoolean(Prefs.ENABLED, checked).apply()
                if (checked && !isServiceEnabled()) {
                    Toast.makeText(
                        this@MainActivity,
                        "Turn Floating Nav on in Accessibility settings first.",
                        Toast.LENGTH_LONG
                    ).show()
                    openAccessibility()
                }
            }
        }
        card.addView(mainSwitch)
        parent.addView(card, spaced())
    }

    private fun buildAppearanceCard(parent: LinearLayout) {
        val card = card()
        card.addView(sectionTitle("Look"))

        card.addView(label("Colour theme", 14f, Color.WHITE).apply { setPadding(0, 0, 0, dp(8)) })
        val strip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        swatches.clear()
        Themes.ALL.forEachIndexed { index, theme ->
            val swatch = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply { rightMargin = dp(10) }
                contentDescription = theme.name
                isFocusable = true
                isClickable = true
                setOnClickListener {
                    prefs.edit().putInt(Prefs.THEME, index).apply()
                    paintSwatches()
                }
            }
            swatches.add(swatch)
            strip.addView(swatch)
        }
        paintSwatches()
        card.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(strip)
        })

        card.addView(slider("Bubble size", Prefs.SIZE, 36, 96, Prefs.DEF_SIZE, " dp"))
        card.addView(slider("How much hides off the edge", Prefs.HIDDEN, 0, 80, Prefs.DEF_HIDDEN, " %"))
        card.addView(slider("Bubble opacity (when resting)", Prefs.OPACITY, 20, 100, Prefs.DEF_OPACITY, " %"))
        card.addView(slider("Button size", Prefs.BTN, 28, 64, Prefs.DEF_BTN, " dp"))
        parent.addView(card, spaced())
    }

    private fun buildButtonsCard(parent: LinearLayout) {
        val card = card()
        card.addView(sectionTitle("Buttons"))
        card.addView(
            label("Switch on the ones you want in the bubble.", 13f, muted)
                .apply { setPadding(0, 0, 0, dp(6)) }
        )
        for (feature in Prefs.FEATURES) {
            if (!feature.supported) continue
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            row.addView(ImageView(this).apply {
                setImageResource(feature.icon)
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(12) }
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xFF2A2F3E.toInt())
                }
            })
            row.addView(Switch(this).apply {
                text = feature.label
                textSize = 16f
                setTextColor(Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                isChecked = Prefs.featureOn(prefs, feature)
                setOnCheckedChangeListener { view, checked ->
                    if (!view.isPressed) return@setOnCheckedChangeListener
                    prefs.edit().putBoolean(Prefs.FEATURE_PREFIX + feature.key, checked).apply()
                }
            })
            card.addView(row)
        }
        parent.addView(card, spaced())
    }

    private fun buildBehaviourCard(parent: LinearLayout) {
        val card = card()
        card.addView(sectionTitle("Behaviour"))
        card.addView(slider("Animation speed", Prefs.SPEED, 50, 200, Prefs.DEF_SPEED, " %"))
        card.addView(toggleRow("Close the buttons when I click outside", Prefs.OUTSIDE_CLOSE, true))
        card.addView(toggleRow("Close the buttons after pressing one", Prefs.AUTO_CLOSE, false))
        card.addView(toggleRow("Gentle breathing animation", Prefs.BREATHE, true))
        card.addView(toggleRow("Remember where I put the bubble", Prefs.REMEMBER, true))
        parent.addView(card, spaced())
    }

    private fun buildFooter(parent: LinearLayout) {
        parent.addView(pill("Reset all settings", secondary = true) {
            prefs.edit().clear().putBoolean(Prefs.ENABLED, true).apply()
            recreate()
        }, spaced())
        parent.addView(
            label(
                "Back, Home, Recents and the other system buttons use Android's accessibility actions. " +
                    "The D-pad buttons only look at which item is focused so they can move it. " +
                    "Nothing is stored or sent anywhere.",
                12f, muted
            ).apply { gravity = Gravity.CENTER; setPadding(dp(8), dp(4), dp(8), 0) }
        )
    }

    // ---------- building blocks ----------

    private fun spaced(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14) }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(16))
        background = GradientDrawable().apply {
            setColor(cardColor)
            cornerRadius = dp(20).toFloat()
        }
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun sectionTitle(text: String) = label(text.uppercase(), 12f, muted, bold = true).apply {
        letterSpacing = 0.12f
        setPadding(0, 0, 0, dp(10))
    }

    private fun pill(text: String, secondary: Boolean = false, onClick: () -> Unit): TextView {
        val theme = Themes.get(prefs.getInt(Prefs.THEME, 0))
        return TextView(this).apply {
            this.text = text
            textSize = 15f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(13), dp(16), dp(13))
            isClickable = true
            isFocusable = true
            background = if (secondary) {
                GradientDrawable().apply {
                    setColor(0xFF262B3A.toInt())
                    cornerRadius = dp(26).toFloat()
                }
            } else {
                GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, theme.bubble)
                    .apply { cornerRadius = dp(26).toFloat() }
            }
            setOnClickListener { onClick() }
        }
    }

    private fun slider(title: String, key: String, min: Int, max: Int, def: Int, unit: String): View {
        val value = prefs.getInt(key, def).coerceIn(min, max)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(16), 0, 0)
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val name = label(title, 14f, Color.WHITE).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val shown = label("$value$unit", 14f, muted, bold = true)
        head.addView(name)
        head.addView(shown)
        box.addView(head)
        box.addView(SeekBar(this).apply {
            this.max = max - min
            progress = value - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    val v = progress + min
                    shown.text = "$v$unit"
                    if (fromUser) prefs.edit().putInt(key, v).apply()
                }

                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        })
        return box
    }

    private fun toggleRow(title: String, key: String, def: Boolean): View = Switch(this).apply {
        text = title
        textSize = 16f
        setTextColor(Color.WHITE)
        setPadding(0, dp(14), 0, dp(2))
        isChecked = prefs.getBoolean(key, def)
        setOnCheckedChangeListener { view, checked ->
            if (!view.isPressed) return@setOnCheckedChangeListener
            prefs.edit().putBoolean(key, checked).apply()
        }
    }

    private fun paintSwatches() {
        val selected = prefs.getInt(Prefs.THEME, 0).coerceIn(0, Themes.ALL.size - 1)
        swatches.forEachIndexed { index, view ->
            view.background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR, Themes.ALL[index].bubble
            ).apply {
                shape = GradientDrawable.OVAL
                if (index == selected) setStroke(dp(3), Color.WHITE)
            }
        }
    }

    // ---------- accessibility service ----------

    private fun openAccessibility() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(
                this,
                "This device has no Accessibility settings screen. See the README for the adb command.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun refreshStatus() {
        val on = isServiceEnabled()
        statusText.text = if (on) "Accessibility service is ON" else "Accessibility service is OFF"
        statusDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (on) 0xFF4ADE80.toInt() else 0xFFFFA726.toInt())
        }
    }

    private fun isServiceEnabled(): Boolean {
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val component = ComponentName(this, NavAccessibilityService::class.java)
        return enabled.split(':').any {
            it.equals(component.flattenToString(), ignoreCase = true) ||
                it.equals(component.flattenToShortString(), ignoreCase = true)
        }
    }
}
