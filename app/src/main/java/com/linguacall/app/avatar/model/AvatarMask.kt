package com.linguacall.app.avatar.model

/**
 * The face slot: masks and the mustache (they would cover each other, so only
 * one at a time). Combines with [AvatarHair], anything on the head
 * ([AvatarAccessory]) and [AvatarEyewear].
 *
 * Face masks are static prints — the mouth is covered, so they don't show
 * expressions; the fabric only breathes and puffs with the voice. The sleep
 * mask sits on the forehead and slides over the eyes when the avatar sleeps.
 */
enum class AvatarMask(val label: String) {
    NONE("None"),
    MUSTACHE("Mustache"),
    SLEEP("Sleep"),
    MEDICAL("Medical"),
    CAT("Kitty ω"),
    FANG("Fang"),
    BEAR("Bear ears"),
    HEARTS("Hearts"),
    SHY_W("/// w ///");

    companion object {
        fun fromName(name: String?): AvatarMask = values().firstOrNull { it.name == name } ?: NONE

        /** Builds of the lab that stored masks / the mustache as accessories ("MASK_CAT", "MUSTACHE" …). */
        fun fromLegacyAccessory(accessoryName: String?): AvatarMask = when {
            accessoryName == "MUSTACHE" -> MUSTACHE
            accessoryName != null && accessoryName.startsWith("MASK_") -> fromName(accessoryName.removePrefix("MASK_"))
            else -> NONE
        }
    }
}
