package com.linguacall.app.avatar.model

/**
 * How the avatar's hands are *drawn*, independent of the pose they're
 * held in ([AvatarHands]).
 *
 * The two are deliberately separate axes: the design used to be baked
 * into each pose, so the paw shape was reachable only through the one
 * "Paws" pose and every other pose was stuck with ordinary gloves.
 * Splitting them means any pose — waving, on hips, folded — can be drawn
 * as paws or as gloves.
 */
enum class AvatarHandDesign(val label: String) {
    /** The ordinary cartoon glove each pose was designed around. */
    GLOVES("Gloves"),

    /** Rounded paws with pads, previously only available as a pose. */
    PAWS("Paws");

    companion object {
        fun fromName(name: String?): AvatarHandDesign =
            entries.firstOrNull { it.name == name } ?: GLOVES
    }
}
