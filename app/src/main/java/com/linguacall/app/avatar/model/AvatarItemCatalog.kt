package com.linguacall.app.avatar.model

/** A named, editable color of an item. */
data class ColorSlot(val key: String, val label: String, val default: Int)

/** A part ("layer") of an item that can be switched off — or, when [defaultOn] is false, an optional one that can be switched on. */
data class PartSlot(val key: String, val label: String, val defaultOn: Boolean = true)

/** What the editor can change on an item beyond the generic filter/size controls. */
data class AvatarItemSpec(
    val colors: List<ColorSlot> = emptyList(),
    val parts: List<PartSlot> = emptyList()
) {
    /** The item's colors in [colors] order with the [style]'s overrides applied. */
    fun resolve(style: AvatarItemStyle): IntArray = IntArray(colors.size) { style.color(colors[it].key, colors[it].default) }

    companion object {
        val EMPTY = AvatarItemSpec()
    }
}

/**
 * Everything the editor needs to know about the base items: their slot, label and the named colors /
 * parts each renderer reads through [AvatarItemStyle]. Items not listed here still get the generic
 * controls (hue, saturation, brightness, recolor, size, position).
 *
 * Renderers use the same keys: `HAIR`, `ACCENT`, `MAIN`, `TRIM` … below.
 */
object AvatarItemCatalog {

    // color keys
    const val HAIR = "hair"
    const val ACCENT = "accent"
    const val MAIN = "main"
    const val TRIM = "trim"
    const val EXTRA = "extra"
    const val COLOR_2 = "color2"
    const val COLOR_3 = "color3"

    // part keys
    const val BANGS = "bangs"
    const val LOCKS = "locks"
    const val DECOR = "decor"
    const val SHINE = "shine"
    const val BAND = "band"
    const val EARS = "ears"
    const val FLAPS = "flaps"
    const val BADGE = "badge"
    const val BACK = "back"
    const val FRONT = "front"
    const val TAIL = "tail"
    const val STRIPES = "stripes"
    const val POMPOM = "pompom"
    const val STRINGS = "strings"
    const val HORNS = "horns"
    const val CUFF = "cuff"

    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private val hairParts = listOf(PartSlot(BANGS, "Bangs"), PartSlot(LOCKS, "Face-framing locks"), PartSlot(SHINE, "Shine"))
    private val hairPartsDecor = hairParts + PartSlot(DECOR, "Decorations")

    private fun hair(color: Int, accent: Int? = null) = AvatarItemSpec(
        colors = listOfNotNull(ColorSlot(HAIR, "Hair", color), accent?.let { ColorSlot(ACCENT, "Decorations", it) }),
        parts = if (accent != null) hairPartsDecor else hairParts
    )

    private val effectLayers = listOf(PartSlot(BACK, "Behind avatar"), PartSlot(FRONT, "In front of avatar"))

    fun spec(slot: AvatarSlot, base: String): AvatarItemSpec {
        val own = ownSpec(slot, base)
        if (own !== AvatarItemSpec.EMPTY) return own
        // items drawn with fixed palettes get their color zones from the renderers' table
        return com.linguacall.app.avatar.ui.AvatarColorZones.spec(slot, base) ?: AvatarItemSpec.EMPTY
    }

    private fun ownSpec(slot: AvatarSlot, base: String): AvatarItemSpec = when (slot) {
        AvatarSlot.HAIR -> when (base) {
            "LONG" -> hair(rgb(100, 80, 194))
            "WAVY" -> hair(rgb(240, 148, 142), rgb(236, 90, 160))
            "PIGTAILS" -> hair(rgb(50, 186, 196), rgb(236, 72, 153))
            "BRAIDS" -> hair(rgb(214, 150, 70), rgb(236, 110, 170))
            "PONYTAIL" -> hair(rgb(226, 78, 120), rgb(196, 176, 250))
            "BUN" -> hair(rgb(156, 98, 60), rgb(34, 211, 238))
            "TWIN_BUNS" -> hair(rgb(228, 152, 222), rgb(250, 236, 255))
            "SIDE_BRAID" -> hair(rgb(76, 196, 156), rgb(255, 170, 206))
            "RINGLETS" -> hair(rgb(244, 196, 72))
            "LAYERED" -> hair(rgb(190, 188, 224))
            "BOB" -> hair(rgb(86, 96, 158))
            "LOB" -> hair(rgb(196, 134, 74), rgb(255, 150, 190))
            "DREADS" -> hair(rgb(110, 74, 52), rgb(236, 110, 150))
            "MOHAWK" -> hair(rgb(226, 52, 138), rgb(52, 232, 180))
            else -> AvatarItemSpec.EMPTY
        }
        AvatarSlot.HEAD -> when (base) {
            "CAT_BEANIE" -> AvatarItemSpec(
                listOf(ColorSlot(MAIN, "Knit", rgb(250, 196, 214)), ColorSlot(TRIM, "Band", rgb(236, 150, 184)), ColorSlot(ACCENT, "Ear inner", rgb(255, 128, 170))),
                listOf(PartSlot(EARS, "Ears"), PartSlot(TRIM, "Band"), PartSlot(BADGE, "Muzzle"))
            )
            "BUCKET_HAT" -> AvatarItemSpec(
                listOf(ColorSlot(MAIN, "Fabric", rgb(255, 214, 102)), ColorSlot(TRIM, "Ribbon", rgb(120, 96, 220)), ColorSlot(ACCENT, "Stitching", rgb(200, 150, 40))),
                listOf(PartSlot(BAND, "Ribbon"), PartSlot(DECOR, "Stitching"))
            )
            "WINTER_HAT" -> AvatarItemSpec(
                listOf(ColorSlot(MAIN, "Knit", rgb(150, 196, 255)), ColorSlot(TRIM, "Cuff", rgb(118, 166, 246)), ColorSlot(ACCENT, "Pompom and snowflake", rgb(246, 250, 255))),
                listOf(PartSlot(POMPOM, "Pompom"), PartSlot(TRIM, "Cuff"), PartSlot(BADGE, "Snowflake"))
            )
            "BERET" -> AvatarItemSpec(
                listOf(ColorSlot(MAIN, "Felt", rgb(46, 38, 68)), ColorSlot(TRIM, "Ribbon", rgb(238, 92, 172)), ColorSlot(ACCENT, "Heart pin", rgb(255, 110, 186))),
                listOf(PartSlot(BAND, "Ribbon"), PartSlot(DECOR, "Pins"))
            )
            "WITCH_HAT" -> AvatarItemSpec(
                listOf(ColorSlot(MAIN, "Hat", rgb(62, 42, 108)), ColorSlot(TRIM, "Band and bow", rgb(236, 72, 153)), ColorSlot(ACCENT, "Moon and star", rgb(255, 212, 102))),
                listOf(PartSlot(BAND, "Band and bow"), PartSlot(DECOR, "Moon, star and twinkles"))
            )
            "BUNNY_CAP" -> AvatarItemSpec(
                listOf(ColorSlot(MAIN, "Cap", rgb(240, 232, 252)), ColorSlot(ACCENT, "Inner ears and print", rgb(255, 150, 200)), ColorSlot(TRIM, "Visor", rgb(222, 210, 248))),
                listOf(PartSlot(EARS, "Ears"), PartSlot(BADGE, "Bunny print"))
            )
            "USHANKA" -> AvatarItemSpec(
                listOf(ColorSlot(MAIN, "Fur", rgb(150, 112, 86)), ColorSlot(TRIM, "Top", rgb(70, 60, 90)), ColorSlot(ACCENT, "Badge", rgb(120, 220, 255))),
                listOf(PartSlot(FLAPS, "Hat ears"), PartSlot(BADGE, "Badge"))
            )
            else -> AvatarItemSpec.EMPTY
        }
        AvatarSlot.EFFECT -> when (base) {
            "SPARKLE" -> AvatarItemSpec(
                listOf(ColorSlot(MAIN, "Color 1", rgb(255, 204, 92)), ColorSlot(COLOR_2, "Color 2", rgb(103, 232, 249)), ColorSlot(COLOR_3, "Color 3", rgb(249, 138, 212))),
                effectLayers
            )
            "HEARTS" -> AvatarItemSpec(listOf(ColorSlot(MAIN, "Hearts", rgb(255, 92, 150)), ColorSlot(COLOR_2, "Secondary", rgb(255, 170, 206))), effectLayers)
            "SNOW" -> AvatarItemSpec(listOf(ColorSlot(MAIN, "Snowflakes", rgb(236, 246, 255)), ColorSlot(COLOR_2, "Glow", rgb(150, 210, 255))), effectLayers)
            "BUBBLES" -> AvatarItemSpec(listOf(ColorSlot(MAIN, "Iridescence 1", rgb(120, 230, 255)), ColorSlot(COLOR_2, "Iridescence 2", rgb(255, 150, 230))), effectLayers)
            "FIREFLIES" -> AvatarItemSpec(listOf(ColorSlot(MAIN, "Light", rgb(214, 255, 110)), ColorSlot(COLOR_2, "Aura", rgb(255, 220, 90))), effectLayers)
            "PETALS" -> AvatarItemSpec(listOf(ColorSlot(MAIN, "Petals", rgb(255, 176, 210)), ColorSlot(COLOR_2, "Center", rgb(255, 240, 246))), effectLayers)
            "NOTES" -> AvatarItemSpec(listOf(ColorSlot(MAIN, "Notes", rgb(168, 190, 255)), ColorSlot(COLOR_2, "Secondary", rgb(255, 160, 226))), effectLayers)
            else -> AvatarItemSpec.EMPTY
        }
        AvatarSlot.HANDS -> hands(base)
        AvatarSlot.NECK -> when (base) {
            "SCARF" -> AvatarItemSpec(
                listOf(ColorSlot(MAIN, "Knit", rgb(132, 182, 255)), ColorSlot(TRIM, "Stripes", rgb(236, 244, 255))),
                listOf(PartSlot(TAIL, "Hanging end"), PartSlot(STRIPES, "Stripes", defaultOn = false))
            )
            "SNOOD" -> AvatarItemSpec(
                listOf(ColorSlot(MAIN, "Knit", rgb(204, 192, 248)), ColorSlot(ACCENT, "Patch", rgb(112, 72, 196))),
                listOf(PartSlot(BADGE, "Cat patch"))
            )
            else -> AvatarItemSpec.EMPTY
        }
        else -> AvatarItemSpec.EMPTY
    }

    /** Default colors of the hands slot; the renderer reads the same keys. */
    val GLOVE_COLOR = rgb(255, 255, 255)
    val CUFF_COLOR = rgb(176, 164, 226)
    val PAD_COLOR = rgb(255, 146, 190)

    private fun hands(base: String): AvatarItemSpec {
        if (base == "NONE") return AvatarItemSpec.EMPTY
        val prop = if (base == "PAWS") ColorSlot(ACCENT, "Paw pads", PAD_COLOR) else null
        return AvatarItemSpec(
            colors = listOfNotNull(ColorSlot(MAIN, "Gloves", GLOVE_COLOR), ColorSlot(TRIM, "Cuffs", CUFF_COLOR), prop),
            parts = listOf(PartSlot(TRIM, "Cuffs"))
        )
    }

    /** Base items of a slot as (enum name, label), in picker order; NONE excluded. */
    fun items(slot: AvatarSlot): List<Pair<String, String>> = when (slot) {
        AvatarSlot.HAIR -> AvatarHair.values().filter { it != AvatarHair.NONE }.map { it.name to it.label }
        AvatarSlot.HEAD -> AvatarAccessory.values().filter { it != AvatarAccessory.NONE }.map { it.name to it.label }
        AvatarSlot.FACE -> AvatarMask.values().filter { it != AvatarMask.NONE }.map { it.name to it.label }
        AvatarSlot.EYEWEAR -> AvatarEyewear.values().filter { it != AvatarEyewear.NONE }.map { it.name to it.label }
        AvatarSlot.EFFECT -> AvatarEffect.values().filter { it != AvatarEffect.NONE }.map { it.name to it.label }
        AvatarSlot.HANDS -> AvatarHands.values().filter { it != AvatarHands.NONE }.map { it.name to it.label }
        AvatarSlot.NECK -> AvatarNeck.values().filter { it != AvatarNeck.NONE }.map { it.name to it.label }
    }

    fun label(slot: AvatarSlot, base: String): String = items(slot).firstOrNull { it.first == base }?.second ?: base
}
