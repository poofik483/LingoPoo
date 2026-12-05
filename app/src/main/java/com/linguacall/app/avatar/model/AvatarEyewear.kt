package com.linguacall.app.avatar.model

/**
 * Eyewear is its own cosmetic slot, separate from [AvatarAccessory], so any
 * pair of glasses can be combined with a hat, ears, a crown, etc.
 *
 * The round glasses used to be `AvatarAccessory.GLASSES`; a persisted
 * "GLASSES" accessory should migrate to [ROUND] (see [fromLegacyAccessory]).
 */
enum class AvatarEyewear(val label: String, val everyday: Boolean) {
    NONE("No glasses", true),

    // everyday frames
    ROUND_WIRE("Round", true),
    RECTANGLE("Narrow", true),
    BIG_ROUND("Big", true),
    SMALL_OVAL("Small", true),
    HALF_MOON("Teacher", true),
    RIMLESS("Rimless", true),
    BROWLINE("Browline", true),

    // fun ones
    ROUND("Neon", false),
    HEART("Hearts", false),
    STAR("Stars", false),
    SHADES("Dark", false),
    MONOCLE("Monocle", false);

    companion object {
        fun fromName(name: String?): AvatarEyewear = values().firstOrNull { it.name == name } ?: NONE

        /** Old builds stored the round glasses as an accessory. */
        fun fromLegacyAccessory(accessoryName: String?): AvatarEyewear = if (accessoryName == "GLASSES") ROUND else NONE
    }
}
