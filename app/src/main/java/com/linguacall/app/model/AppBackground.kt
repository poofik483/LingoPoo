package com.linguacall.app.model

import android.app.UiModeManager
import androidx.appcompat.app.AppCompatDelegate

/**
 * Light or dark surfaces, independent of which [AccentTheme] is picked —
 * so "white background + red accent" and "dark background + red accent"
 * are both reachable.
 *
 * Implemented with Android's own day/night mode rather than a bespoke
 * palette switch: the light and dark colour sets already exist as
 * `values/` and `values-night/`, so flipping the mode re-resolves every
 * surface, text and stroke colour at once.
 */
enum class AppBackground(
    val labelRes: Int,
    val nightMode: Int,
    /**
     * The same choice expressed for [UiModeManager.setApplicationNightMode]
     * (API 31+). Telling the *system* matters because the launch window is
     * drawn before this process exists: without it the system resolves
     * day/night from the device and the app cold-starts with a flash of
     * the wrong background. [AppCompatDelegate] alone cannot fix that — it
     * only takes effect once our code is already running.
     */
    val systemNightMode: Int
) {
    SYSTEM(
        com.linguacall.app.R.string.background_system_label,
        AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
        UiModeManager.MODE_NIGHT_AUTO
    ),
    LIGHT(
        com.linguacall.app.R.string.background_light_label,
        AppCompatDelegate.MODE_NIGHT_NO,
        UiModeManager.MODE_NIGHT_NO
    ),
    DARK(
        com.linguacall.app.R.string.background_dark_label,
        AppCompatDelegate.MODE_NIGHT_YES,
        UiModeManager.MODE_NIGHT_YES
    );

    companion object {
        fun fromName(name: String?): AppBackground = entries.firstOrNull { it.name == name } ?: DARK
    }
}
