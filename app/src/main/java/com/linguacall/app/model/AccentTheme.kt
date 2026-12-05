package com.linguacall.app.model

import com.linguacall.app.R

/**
 * The colour family used by the app's three "lit" surfaces: the call
 * button's animated halo, the orb inside it, and the avatar's glow.
 *
 * Those three were independently hardcoded before — the button and orb
 * mixed violet/magenta/blue/cyan while the avatar glowed magenta over
 * violet — which is why the app read as blue everywhere except a
 * purple-gradient call button and a purple avatar. Routing all three
 * through one choice is the whole point of this enum: picking a theme
 * re-tints them together instead of leaving them to drift apart.
 *
 * Each theme is four stops, deep to light. [DEFAULT] reproduces the
 * original mixed palette exactly, so choosing it is genuinely "leave it
 * as it was" rather than an approximation of it.
 */
enum class AccentTheme(
    val labelRes: Int,
    /** Deep -> light. The halo's comet runs through all four in order. */
    val deepRes: Int,
    val midRes: Int,
    val brightRes: Int,
    val lightRes: Int,
    /** Top of the Call tab's hero wash, fading down into the dark canvas. */
    val heroRes: Int,
    /** Overlay applied per-Activity so dialogs and Material widgets follow too. */
    val overlayStyleRes: Int,
    /** Base tone for the avatar's gloves when none was picked by hand. */
    val gloveRes: Int,
    /**
     * The avatar's glow, given explicitly rather than reused from
     * [brightRes]/[deepRes]: Default's glow is magenta-over-violet, and
     * deriving it from the palette turned the avatar blue, which is not
     * what "leave it as it was" means.
     */
    val avatarGlowBrightRes: Int,
    val avatarGlowSoftRes: Int,
    /**
     * Launcher-icon alias this theme uses — see
     * `Context.applyLauncherIconIfNeeded`. Themes can share one (Default and
     * Purple both use the original purple icon).
     */
    val launcherAlias: String,
    /**
     * Whether the call button is a flat colour rather than a gradient.
     * [DEFAULT] keeps its blue-to-violet gradient (that IS the "leave it
     * alone" option); a single-hue theme reads as a muddy wash when it
     * ramps through three stops of the same colour, so those are flat.
     */
    val solidOrb: Boolean
) {
    DEFAULT(
        labelRes = R.string.theme_default_label,
        deepRes = R.color.accent_violet,
        midRes = R.color.accent_magenta,
        brightRes = R.color.accent,
        lightRes = R.color.accent_cyan,
        heroRes = R.color.theme_default_hero,
        overlayStyleRes = R.style.ThemeOverlay_LinguaCall_Accent_Default,
        gloveRes = R.color.theme_default_glove,
        avatarGlowBrightRes = R.color.accent_magenta,
        avatarGlowSoftRes = R.color.accent_violet,
        launcherAlias = ".LauncherPurple",
        solidOrb = false
    ),
    BLUE(
        labelRes = R.string.theme_blue_label,
        deepRes = R.color.theme_blue_deep,
        midRes = R.color.theme_blue_mid,
        brightRes = R.color.theme_blue_bright,
        lightRes = R.color.theme_blue_light,
        heroRes = R.color.theme_blue_hero,
        overlayStyleRes = R.style.ThemeOverlay_LinguaCall_Accent_Blue,
        gloveRes = R.color.theme_blue_glove,
        avatarGlowBrightRes = R.color.theme_blue_bright,
        avatarGlowSoftRes = R.color.theme_blue_deep,
        launcherAlias = ".LauncherBlue",
        solidOrb = true
    ),
    PURPLE(
        labelRes = R.string.theme_purple_label,
        deepRes = R.color.theme_purple_deep,
        midRes = R.color.theme_purple_mid,
        brightRes = R.color.theme_purple_bright,
        lightRes = R.color.theme_purple_light,
        heroRes = R.color.theme_purple_hero,
        overlayStyleRes = R.style.ThemeOverlay_LinguaCall_Accent_Purple,
        gloveRes = R.color.theme_purple_glove,
        avatarGlowBrightRes = R.color.theme_purple_bright,
        avatarGlowSoftRes = R.color.theme_purple_deep,
        launcherAlias = ".LauncherPurple",
        solidOrb = true
    ),
    GREEN(
        labelRes = R.string.theme_green_label,
        deepRes = R.color.theme_green_deep,
        midRes = R.color.theme_green_mid,
        brightRes = R.color.theme_green_bright,
        lightRes = R.color.theme_green_light,
        heroRes = R.color.theme_green_hero,
        overlayStyleRes = R.style.ThemeOverlay_LinguaCall_Accent_Green,
        gloveRes = R.color.theme_green_glove,
        avatarGlowBrightRes = R.color.theme_green_bright,
        avatarGlowSoftRes = R.color.theme_green_deep,
        launcherAlias = ".LauncherGreen",
        solidOrb = true
    ),
    RED(
        labelRes = R.string.theme_red_label,
        deepRes = R.color.theme_red_deep,
        midRes = R.color.theme_red_mid,
        brightRes = R.color.theme_red_bright,
        lightRes = R.color.theme_red_light,
        heroRes = R.color.theme_red_hero,
        overlayStyleRes = R.style.ThemeOverlay_LinguaCall_Accent_Red,
        gloveRes = R.color.theme_red_glove,
        avatarGlowBrightRes = R.color.theme_red_bright,
        avatarGlowSoftRes = R.color.theme_red_deep,
        launcherAlias = ".LauncherRed",
        solidOrb = true
    );

    /**
     * The orb's own highlight. [DEFAULT] keeps the pale blue it always
     * had; the themed variants reuse their lightest stop so the orb can't
     * end up brighter than the halo around it.
     */
    val orbHighlightRes: Int
        get() = if (this == DEFAULT) R.color.theme_default_light else lightRes

    companion object {
        fun fromName(name: String?): AccentTheme =
            entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}
