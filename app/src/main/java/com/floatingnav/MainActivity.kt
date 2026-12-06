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
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val pad = (32 * resources.displayMetrics.density).toInt()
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
                "A floating button with Back, Home, Recents and volume controls, " +
                    "made to be clicked with a mouse.\n\n" +
                    "1. Tap the button below to open Accessibility settings.\n" +
                    "2. Find \"Floating Nav\" and turn it on.\n" +
                    "3. A blue ≡ bubble appears on top of every screen. " +
                    "Click it to open the controls, drag it to move it.",
                18f
            )
        )

        status = text("", 20f, bold = true)
        column.addView(status)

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
        if (isServiceEnabled()) {
            status.text = "Status: ON"
            status.setTextColor(Color.parseColor("#66BB6A"))
        } else {
            status.text = "Status: OFF (turn it on in Accessibility settings)"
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
