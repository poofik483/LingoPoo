package com.linguacall.app.avatar.model

/**
 * The "on the head" slot: ears, horns, hats and head decorations — only one at a
 * time, since they occupy the same place (no horns + cat ears).
 *
 * Other things live in their own slots and combine freely with this one:
 * [AvatarHair], the face slot [AvatarMask] (masks, mustache), [AvatarEyewear]
 * and [AvatarEffect] (sparkles).
 *
 * Everything is drawn as part of the avatar rather than pasted on top of it:
 * ears/horns grow from behind the head (through the hair, if any), hats sit on
 * the hair, and each one reacts to the avatar's state — see
 * [com.linguacall.app.avatar.ui.AvatarAccessoryRenderer].
 *
 * Customization (colors, parts, size) is per worn item: see [AvatarItemStyle] and [AvatarItemCatalog].
 *
 * Moved to other slots: HAIR_* → [AvatarHair], MASK_* and MUSTACHE → [AvatarMask],
 * SPARKLE → [AvatarEffect], GLASSES → [AvatarEyewear] (see their
 * `fromLegacyAccessory`). Removed: HEART, ANTENNA, BEANIE, CHICK, SANTA_HAT, ELF_HAT, CAP (WITCH_HAT and BERET are back
 * as new designs). Unknown names fall back to [NONE].
 *
 * Scarves and collars live in their own neck slot ([AvatarNeck]), so they combine with hats and horns.
 */
enum class AvatarAccessory(val label: String, val group: Group = Group.HEADWEAR) {
    NONE("None"),

    CAT_EARS("Cat ears", Group.EARS),
    BUNNY_EARS("Bunny", Group.EARS),
    FOX_EARS("Fox ears", Group.EARS),
    BEAR_EARS("Bear ears", Group.EARS),

    /** The original neon-violet horns (constant name kept for persisted values). */
    HORNS("Neon", Group.HORNS),
    DEVIL_HORNS("Little devil", Group.HORNS),
    DEMON_HORNS("Demon", Group.HORNS),
    RAM_HORNS("Ram horns", Group.HORNS),
    FLAME_HORNS("Flame horns", Group.HORNS),

    CAT_BEANIE("Beanie with ears", Group.HATS),
    BUCKET_HAT("Bucket hat", Group.HATS),
    USHANKA("Ushanka", Group.HATS),
    GRAD_CAP("Graduation cap", Group.HATS),
    WINTER_HAT("Pompom hat", Group.HATS),
    BERET("Beret", Group.HATS),
    WITCH_HAT("Witch hat", Group.HATS),
    BUNNY_CAP("Cap with ears", Group.HATS),

    CROWN("Crown"),
    HEADPHONES("Headphones"),
    CAT_HEADPHONES("Cat headphones"),
    HALO("Halo"),
    BOW("Bow"),
    SPROUT("Sprout"),
    FLOWER_CROWN("Flower crown");

    /** Sections of the picker (all of them are still one slot). */
    enum class Group(val title: String) {
        HATS("Hats"),
        HEADWEAR("Decorations"),
        EARS("Ears"),
        HORNS("Horns")
    }

    companion object {
        /** Tolerant lookup for persisted names (moved/removed ones → [NONE]). */
        fun fromName(name: String?): AvatarAccessory = values().firstOrNull { it.name == name } ?: NONE
    }
}
