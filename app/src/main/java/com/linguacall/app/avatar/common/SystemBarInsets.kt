package com.linguacall.app.avatar.common

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding

/**
 * Standalone copy of the main LinguaCall project's
 * `com.linguacall.app.ui.common.SystemBarInsets.kt`, unchanged — Android
 * 15+ (targetSdk 36) forces edge-to-edge on every Activity, so content
 * draws behind the status/navigation bars by default, and this screen
 * needs the same top-bar-clear-of-status-bar /
 * bottom-content-clear-of-navigation-bar handling the real app's
 * screens get, or the top bar and the bottom of the controls panel
 * would sit under the system bars here specifically (this is the
 * "отступы" that was missing before).
 *
 * [topInsetTarget] gets the status bar's height added to its top
 * padding; [bottomInsetTarget] gets the navigation bar's height added
 * to its bottom padding. Pass the same view for both if a screen has a
 * single scrolling root.
 */
fun applySystemBarInsets(
    topInsetTarget: View,
    bottomInsetTarget: View = topInsetTarget
) {
    val topBasePadding = topInsetTarget.paddingTop
    val bottomBasePadding = bottomInsetTarget.paddingBottom

    ViewCompat.setOnApplyWindowInsetsListener(topInsetTarget) { _, insets ->
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
        topInsetTarget.updatePadding(top = topBasePadding + bars.top)
        if (bottomInsetTarget !== topInsetTarget) {
            bottomInsetTarget.updatePadding(bottom = bottomBasePadding + bars.bottom)
        } else {
            topInsetTarget.updatePadding(bottom = bottomBasePadding + bars.bottom)
        }
        insets
    }
    topInsetTarget.requestApplyInsets()
}
