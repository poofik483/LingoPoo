package com.linguacall.app.ui.common

import android.app.Activity
import android.app.UiModeManager
import android.os.Build
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import com.linguacall.app.R
import com.linguacall.app.data.SettingsRepository
import com.linguacall.app.model.AccentTheme
import com.linguacall.app.model.AppBackground
import androidx.appcompat.app.AppCompatDelegate

/**
 * Runtime plumbing for [com.linguacall.app.model.AccentTheme].
 *
 * The accent is a theme *attribute* (`?attr/appAccent`) rather than a
 * fixed colour resource, so one overlay applied to an Activity re-tints
 * everything inside it at once — including dialogs, which build their
 * own windows from the Activity's theme and would otherwise keep the
 * original blue.
 */

/**
 * Layers the learner's chosen accent onto this Activity's theme. Must
 * run before the content view is inflated, so call it as the first line
 * of `onCreate` — before `super.onCreate` for Activities that pass their
 * layout to the `AppCompatActivity(layoutRes)` constructor, since that
 * inflates during super.
 */
fun Activity.applyAccentThemeOverlay() {
    theme.applyStyle(SettingsRepository(this).accentTheme.overlayStyleRes, true)
}

/**
 * The resolved `?attr/appAccent` for this context, for the places that
 * set a colour in code rather than XML. Falls back to the base accent if
 * the attribute is somehow missing from the theme.
 */
@ColorInt
fun Context.appAccentColor(): Int {
    val value = TypedValue()
    if (!theme.resolveAttribute(R.attr.appAccent, value, true)) {
        return ContextCompat.getColor(this, R.color.accent)
    }
    // resolveAttribute leaves a literal colour in `data`, but a colour
    // *resource* reference in `resourceId` — handle both rather than
    // assuming which form the theme happened to use.
    return if (value.resourceId != 0) {
        ContextCompat.getColor(this, value.resourceId)
    } else {
        value.data
    }
}

/**
 * Points the launcher at the icon matching the saved accent theme, by
 * enabling that theme's `<activity-alias>` and disabling the others.
 *
 * **Only safe to call while no Activity is in the foreground.** Android
 * has no API for swapping a launcher icon, so aliases are the standard
 * trick — but disabling the alias the current task was launched from
 * tears that task down, which is what crashed the app when this ran
 * straight from the theme picker. Calling it once the app is backgrounded
 * (see `LinguaCallApplication`) makes the same teardown invisible: there
 * is no visible Activity left to lose.
 *
 * A no-op when the right alias is already active, so backgrounding the
 * app normally costs nothing.
 */
fun Context.applyLauncherIconIfNeeded() {
    val desired = SettingsRepository(this).accentTheme.launcherAlias
    val aliases = AccentTheme.entries.map { it.launcherAlias }.distinct()
    if (aliases.firstOrNull { isAliasEnabled(it) } == desired) return

    val pm = packageManager
    // Enable the new one first: never leave the app with no launcher entry.
    pm.setComponentEnabledSetting(
        aliasComponent(desired),
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
        PackageManager.DONT_KILL_APP
    )
    aliases.filter { it != desired }.forEach {
        pm.setComponentEnabledSetting(
            aliasComponent(it),
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP
        )
    }
}

/**
 * The gradient-or-flat "orb" fill shared by every lit circular button
 * (the Call tab's call button, the Listening exercise's play button, …)
 * — see [AccentTheme.solidOrb]: only [AccentTheme.DEFAULT] keeps the
 * blue-to-violet gradient, every other theme is a flat colour so it
 * doesn't read as a muddy single-hue wash.
 */
fun Context.buildOrbBackground(theme: AccentTheme): GradientDrawable {
    fun color(res: Int) = ContextCompat.getColor(this, res)
    return GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        if (theme.solidOrb) {
            setColor(color(theme.brightRes))
        } else {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = 44 * resources.displayMetrics.density
            setGradientCenter(0.34f, 0.26f)
            colors = intArrayOf(color(theme.orbHighlightRes), color(theme.brightRes), color(theme.deepRes))
        }
    }
}

private fun Context.aliasComponent(alias: String) = ComponentName(packageName, packageName + alias)

/**
 * COMPONENT_ENABLED_STATE_DEFAULT means "whatever the manifest declared",
 * which is only true for the alias marked `enabled="true"` there — so the
 * default case has to be resolved against that rather than assumed false.
 */
private fun Context.isAliasEnabled(alias: String): Boolean =
    when (packageManager.getComponentEnabledSetting(aliasComponent(alias))) {
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED -> false
        else -> alias == DEFAULT_ENABLED_ALIAS
    }

/** The one alias declared `enabled="true"` in the manifest. */
private const val DEFAULT_ENABLED_ALIAS = ".LauncherPurple"

/**
 * Applies the light/dark choice to this process *and* registers it with
 * the system.
 *
 * Both halves are needed and they do different jobs:
 *  - [AppCompatDelegate.setDefaultNightMode] re-resolves resources for
 *    Activities we create, which is what actually recolours the app;
 *  - [UiModeManager.setApplicationNightMode] tells the platform, so the
 *    launch window — drawn before this process starts, and therefore
 *    beyond AppCompat's reach — is already the right colour. Without it
 *    a cold start flashes whatever the *device* theme is.
 *
 * The system half only exists from API 31; below that the launch window
 * is suppressed instead (`windowDisablePreview`).
 */
fun Context.applyAppBackground(background: AppBackground) {
    AppCompatDelegate.setDefaultNightMode(background.nightMode)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        getSystemService(UiModeManager::class.java)
            ?.setApplicationNightMode(background.systemNightMode)
    }
}
