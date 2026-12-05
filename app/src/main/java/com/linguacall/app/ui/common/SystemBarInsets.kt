package com.linguacall.app.ui.common

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding

/**
 * Android 15+ (targetSdk 36) forces edge-to-edge on every Activity —
 * content draws behind the status and navigation bars by default. This
 * app leans into that (immersive call/avatar screens) but every screen
 * still needs to keep its own header clear of the status bar and its
 * own bottom content clear of the navigation bar, so this one helper
 * is applied consistently everywhere instead of solving it per screen.
 *
 * [topInsetTarget] gets the status bar's height added to its top
 * padding; [bottomInsetTarget] gets the navigation bar's height added
 * to its bottom padding. Pass the same view for both if a screen has
 * a single scrolling root.
 */
fun applySystemBarInsets(
    topInsetTarget: View,
    bottomInsetTarget: View = topInsetTarget
) {
    val topBasePadding = topInsetTarget.paddingTop
    val bottomBasePadding = bottomInsetTarget.paddingBottom

    ViewCompat.setOnApplyWindowInsetsListener(topInsetTarget) { _, insets ->
        topInsetTarget.updatePadding(top = topBasePadding + insets.statusBarTop())
        val bottom = bottomBasePadding + insets.navBarBottomBehindKeyboard()
        if (bottomInsetTarget !== topInsetTarget) {
            bottomInsetTarget.updatePadding(bottom = bottom)
        } else {
            topInsetTarget.updatePadding(bottom = bottom)
        }
        insets
    }
    topInsetTarget.requestApplyInsets()
}

/** For screens where only the bottom nav (not the whole root) should absorb the bottom inset. */
fun applyBottomInsetOnly(view: View) {
    val basePadding = view.paddingBottom
    ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
        view.updatePadding(bottom = basePadding + insets.navBarBottomBehindKeyboard())
        insets
    }
    view.requestApplyInsets()
}

private fun WindowInsetsCompat.statusBarTop() =
    getInsets(WindowInsetsCompat.Type.systemBars()).top

/**
 * The navigation bar's height, but zero once the keyboard has swallowed
 * it. [applyImeResize] lifts the whole screen to sit on top of the
 * keyboard, and the nav bar is below that — so still reserving space for
 * it would strand a nav-bar-sized empty band above the keyboard.
 */
private fun WindowInsetsCompat.navBarBottomBehindKeyboard(): Int {
    val navBar = getInsets(WindowInsetsCompat.Type.systemBars()).bottom
    val ime = getInsets(WindowInsetsCompat.Type.ime()).bottom
    return (navBar - ime).coerceAtLeast(0)
}

/** For a single header/toolbar-like view that should absorb only the top inset. */
fun applyTopInsetOnly(view: View) {
    val basePadding = view.paddingTop
    ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
        view.updatePadding(top = basePadding + bars.top)
        insets
    }
    view.requestApplyInsets()
}

/**
 * Shrinks this Activity's whole layout to sit on top of the keyboard,
 * for screens with EditText fields (the exam, practice exercises).
 * Call it after the content view exists.
 *
 * This is `windowSoftInputMode="adjustResize"` done by hand, and it has
 * to be, because edge-to-edge is platform-forced on Android 15+ (see the
 * class doc above): the window is deliberately laid out behind the
 * system UI, so the framework never resizes it for the keyboard and
 * declaring `adjustResize` in the manifest does nothing at all.
 *
 * Padding the *scrolling container* instead is the obvious-looking fix
 * and is wrong: the container still spans the full window height, ending
 * up behind the keyboard, so keyboard-height padding only bolts dead
 * scroll space onto the bottom of the list. Resizing the root is what
 * actually moves the content up, and it leaves the normal
 * focus-follows-into-view behaviour (`requestRectangleOnScreen`, fired
 * when an EditText gains focus) able to reveal the focused field.
 */
fun Activity.applyImeResize() {
    val content = findViewById<ViewGroup>(android.R.id.content)
    val root = content.getChildAt(0) ?: return
    ViewCompat.setOnApplyWindowInsetsListener(content) { _, insets ->
        val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
        root.updateLayoutParams<ViewGroup.MarginLayoutParams> { bottomMargin = ime }
        // Returned unconsumed on purpose: ViewGroup.dispatchApplyWindowInsets
        // only passes insets down to children while they're unconsumed, and
        // the system-bar padding inside this screen depends on receiving them.
        insets
    }
    content.requestApplyInsets()
}
