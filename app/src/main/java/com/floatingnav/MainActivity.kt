package com.floatingnav

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var mainSwitch: Switch
    private val featureSwitches = mutableMapOf<String, Switch>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val pad = (32 * resources.displayMetrics.density).toInt()
        val prefs = getSharedPreferences(NavAccessibilityService.PREFS, MODE_PRIVATE)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        fun text(content: String, size: Float, bold: Boolean = false) = TextView(this).apply {
            text = content
            textSize = size
            setTextColor(Color.WHITE)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, pad / 2)
        }

        column.addView(text("Floating Nav", 28f, bold = true))
        column.addView(
            text(
                "A floating button with icon controls, made to be clicked with a mouse.\n\n" +
                    "1. Tap the button below to open Accessibility settings.\n" +
                    "2. Find \"Floating Nav\" and turn it on.\n" +
                    "3. A bubble rests half-hidden on the screen edge. " +
                    "Click it and the buttons slide out sideways. " +
                    "Drag the bubble to move it; it snaps to the nearest edge.",
                18f
            )
        )

        status = text("", 20f, bold = true)
        column.addView(status)

        mainSwitch = Switch(this).apply {
            text = "Show floating button"
            textSize = 20f
            setTextColor(Color.WHITE)
            setPadding(0, pad / 2, 0, pad / 2)
            isChecked = prefs.getBoolean(NavAccessibilityService.KEY_ENABLED, true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(NavAccessibilityService.KEY_ENABLED, checked).apply()
                if (checked && !isServiceEnabled()) {
                    // The bubble can only show while the accessibility service is running.
                    Toast.makeText(
                        this@MainActivity,
                        "Turn Floating Nav on in Accessibility settings first (switch it off and on again if it is already on).",
                        Toast.LENGTH_LONG
                    ).show()
                    try {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    } catch (e: ActivityNotFoundException) {
                        // No settings screen on this device; the README has the adb command.
                    }
                }
            }
        }
        column.addView(mainSwitch)

        column.addView(text("Features (switch on the ones you need)", 20f, bold = true).apply {
            setPadding(0, pad / 2, 0, pad / 4)
        })
        for ((key, label) in NavAccessibilityService.FEATURES) {
            val featureSwitch = Switch(this).apply {
                text = label
                textSize = 18f
                setTextColor(Color.WHITE)
                setPadding(0, pad / 4, 0, pad / 4)
                isChecked = prefs.getBoolean(NavAccessibilityService.FEATURE_PREFIX + key, true)
                setOnCheckedChangeListener { _, checked ->
                    prefs.edit()
                        .putBoolean(NavAccessibilityService.FEATURE_PREFIX + key, checked)
                        .apply()
                }
            }
            featureSwitches[key] = featureSwitch
            column.addView(featureSwitch)
        }

        val open = Button(this).apply {
            text = "Open Accessibility settings"
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } catch (e: ActivityNotFoundException) {
                    Toast.makeText(
                        this@MainActivity,
                        "This device has no Accessibility settings screen. See the README for the adb command.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
        column.addView(open)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#121212"))
            addView(column)
        })
    }

    override fun onResume() {
        super.onResume()
        // The power icon on the bubble can change this setting while the app is closed.
        val prefs = getSharedPreferences(NavAccessibilityService.PREFS, MODE_PRIVATE)
        mainSwitch.isChecked = prefs.getBoolean(NavAccessibilityService.KEY_ENABLED, true)

        if (isServiceEnabled()) {
            status.text = "Accessibility service: ON"
            status.setTextColor(Color.parseColor("#66BB6A"))
        } else {
            status.text = "Accessibility service: OFF (turn it on in Accessibility settings)"
            status.setTextColor(Color.parseColor("#FFA726"))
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
