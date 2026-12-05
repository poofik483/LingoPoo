package com.linguacall.app.avatar.model

/**
 * The neck slot: knitwear wrapped around the bottom of the head. Its own slot, so a scarf goes with a
 * pompom hat or with devil horns (see [AvatarAccessory]); combines with everything.
 *
 * Neck items hug the chin and turn with the head; they breathe, puff a little with the voice and their
 * hanging end swings with every hop and tilt — see [com.linguacall.app.avatar.ui.AvatarNeckRenderer].
 */
enum class AvatarNeck(val label: String) {
    NONE("Nothing"),
    SCARF("Scarf"),
    SNOOD("Snood");

    companion object {
        fun fromName(name: String?): AvatarNeck = values().firstOrNull { it.name == name } ?: NONE
    }
}
