package com.floatingnav

import android.content.Context
import android.content.SharedPreferences
import android.os.Build

/** One button that can appear in the bubble's panel. */
class Feature(
    val key: String,
    val label: String,
    val icon: Int,
    val defaultOn: Boolean,
    val minSdk: Int = 21
) {
    val supported: Boolean get() = Build.VERSION.SDK_INT >= minSdk
}

object Prefs {
    const val FILE = "floatingnav"

    // On / off
    const val ENABLED = "enabled"
    const val FEATURE_PREFIX = "feature_"

    // Appearance
    const val SIZE = "size"          // bubble size in dp
    const val HIDDEN = "hidden"      // how much of the bubble hides off the screen edge, in percent
    const val OPACITY = "opacity"    // resting opacity in percent
    const val BTN = "btn"            // button size in dp
    const val THEME = "theme"        // index into Themes.ALL

    // Behaviour
    const val SPEED = "speed"        // animation speed in percent (100 = normal)
    const val AUTO_CLOSE = "auto_close"
    const val OUTSIDE_CLOSE = "outside_close"
    const val BREATHE = "breathe"
    const val REMEMBER = "remember"

    // Saved position (written by the service while you drag; does not rebuild the bubble)
    const val POS_Y = "pos_y"
    const val DOCK_RIGHT = "dock_right"

    const val DEF_SIZE = 52
    const val DEF_HIDDEN = 30
    const val DEF_OPACITY = 85
    const val DEF_BTN = 40
    const val DEF_SPEED = 100

    /** Keys that must NOT cause the bubble to be rebuilt when they change. */
    val QUIET_KEYS = setOf(ENABLED, POS_Y, DOCK_RIGHT)

    /** In the order they appear in the panel. */
    val FEATURES = listOf(
        Feature("back", "Back", R.drawable.ic_back, true),
        Feature("home", "Home", R.drawable.ic_home, true),
        Feature("recents", "Recent apps", R.drawable.ic_recents, true),
        Feature("dpad_left", "D-pad left", R.drawable.ic_dpad_left, false),
        Feature("dpad_up", "D-pad up", R.drawable.ic_dpad_up, false),
        Feature("dpad_down", "D-pad down", R.drawable.ic_dpad_down, false),
        Feature("dpad_right", "D-pad right", R.drawable.ic_dpad_right, false),
        Feature("dpad_ok", "D-pad OK (select)", R.drawable.ic_dpad_ok, false),
        Feature("notifications", "Notifications", R.drawable.ic_notifications, false),
        Feature("quicksettings", "Quick settings", R.drawable.ic_quick_settings, false),
        Feature("screenshot", "Screenshot (Android 9+)", R.drawable.ic_screenshot, false, 28),
        Feature("lock", "Lock screen (Android 9+)", R.drawable.ic_lock, false, 28),
        Feature("powermenu", "Power menu", R.drawable.ic_power_menu, false),
        Feature("playpause", "Play / pause media", R.drawable.ic_play_pause, false),
        Feature("mute", "Mute", R.drawable.ic_mute, false),
        Feature("voldown", "Volume down", R.drawable.ic_vol_down, true),
        Feature("volup", "Volume up", R.drawable.ic_vol_up, true),
        Feature("settings", "Android settings", R.drawable.ic_settings, false),
        Feature("hide", "Hide the floating button", R.drawable.ic_close, true)
    )

    fun of(context: Context): SharedPreferences =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun featureOn(prefs: SharedPreferences, feature: Feature): Boolean =
        prefs.getBoolean(FEATURE_PREFIX + feature.key, feature.defaultOn)
}

/** A colour scheme for the bubble and the panel. */
class Theme(val name: String, val bubble: IntArray, val panel: IntArray)

object Themes {
    val ALL = listOf(
        Theme(
            "Smoothie",
            intArrayOf(0xFFFF5E9C.toInt(), 0xFFFF9A62.toInt()),
            intArrayOf(0xF2FF7EB3.toInt(), 0xF2FF9F6B.toInt(), 0xF2B58CFF.toInt())
        ),
        Theme(
            "Ocean",
            intArrayOf(0xFF2979FF.toInt(), 0xFF00B8D4.toInt()),
            intArrayOf(0xF22979FF.toInt(), 0xF200B0FF.toInt(), 0xF200C9B7.toInt())
        ),
        Theme(
            "Mint",
            intArrayOf(0xFF00B894.toInt(), 0xFF55E6A5.toInt()),
            intArrayOf(0xF200B894.toInt(), 0xF23DDC97.toInt(), 0xF27BE495.toInt())
        ),
        Theme(
            "Sunset",
            intArrayOf(0xFFFF512F.toInt(), 0xFFF09819.toInt()),
            intArrayOf(0xF2FF512F.toInt(), 0xF2F5761A.toInt(), 0xF2F2B01E.toInt())
        ),
        Theme(
            "Grape",
            intArrayOf(0xFF8E2DE2.toInt(), 0xFF4A00E0.toInt()),
            intArrayOf(0xF28E2DE2.toInt(), 0xF26A3DE8.toInt(), 0xF23B82F6.toInt())
        ),
        Theme(
            "Rose",
            intArrayOf(0xFFFF416C.toInt(), 0xFFFF4B2B.toInt()),
            intArrayOf(0xF2FF416C.toInt(), 0xF2FF5E62.toInt(), 0xF2FF8A5B.toInt())
        ),
        Theme(
            "Midnight",
            intArrayOf(0xFF3A3F4F.toInt(), 0xFF5A6175.toInt()),
            intArrayOf(0xF2262A36.toInt(), 0xF2343A4B.toInt(), 0xF2262A36.toInt())
        )
    )

    fun get(index: Int): Theme = ALL[index.coerceIn(0, ALL.size - 1)]
}
