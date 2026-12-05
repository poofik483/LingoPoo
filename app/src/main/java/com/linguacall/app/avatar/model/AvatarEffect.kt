package com.linguacall.app.avatar.model

/**
 * Effects around the avatar — their own slot, combine with every other slot.
 *
 * [kind] says which renderer draws the effect: a ring of orbiting sparkles or a particle system.
 */
enum class AvatarEffect(val label: String, val kind: Kind) {
    NONE("No effect", Kind.NONE),
    SPARKLE("Sparkles", Kind.ORBIT),
    HEARTS("Hearts", Kind.PARTICLES),
    SNOW("Snow", Kind.PARTICLES),
    BUBBLES("Bubbles", Kind.PARTICLES),
    FIREFLIES("Fireflies", Kind.PARTICLES),
    PETALS("Petals", Kind.PARTICLES),
    NOTES("Music notes", Kind.PARTICLES);

    enum class Kind { NONE, ORBIT, PARTICLES }

    companion object {
        fun fromName(name: String?): AvatarEffect = values().firstOrNull { it.name == name } ?: NONE

        /** SPARKLE used to be an accessory. */
        fun fromLegacyAccessory(accessoryName: String?): AvatarEffect = if (accessoryName == "SPARKLE") SPARKLE else NONE
    }
}
