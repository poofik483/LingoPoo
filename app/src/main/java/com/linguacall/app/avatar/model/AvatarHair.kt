package com.linguacall.app.avatar.model

/**
 * Hairstyle — its own cosmetic slot, so hair combines with anything worn on the
 * head ([AvatarAccessory]: hats, ears, horns…), a [AvatarMask] and [AvatarEyewear].
 * Hats and headphones sit a little higher/wider when hair is worn.
 */
enum class AvatarHair(val label: String) {
    NONE("No hair"),
    LONG("Long"),
    WAVY("Wavy"),
    PIGTAILS("Pigtails"),
    BRAIDS("Braids"),
    PONYTAIL("Ponytail"),
    BUN("Bun"),
    TWIN_BUNS("Twin buns"),
    SIDE_BRAID("Side braid"),
    RINGLETS("Ringlets"),
    LAYERED("Layered"),
    BOB("Bob"),
    LOB("Long bob"),
    DREADS("Dreadlocks"),
    MOHAWK("Mohawk");

    companion object {
        fun fromName(name: String?): AvatarHair = values().firstOrNull { it.name == name } ?: NONE

        /** Builds of the lab that stored hair as an accessory ("HAIR_LONG" …). */
        fun fromLegacyAccessory(accessoryName: String?): AvatarHair =
            if (accessoryName != null && accessoryName.startsWith("HAIR_")) fromName(accessoryName.removePrefix("HAIR_")) else NONE
    }
}
