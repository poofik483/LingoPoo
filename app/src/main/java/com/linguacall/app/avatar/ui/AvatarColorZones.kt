package com.linguacall.app.avatar.ui

import android.graphics.Color
import com.linguacall.app.avatar.model.AvatarColorMath
import com.linguacall.app.avatar.model.AvatarItemCatalog as K
import com.linguacall.app.avatar.model.AvatarItemCatalog
import com.linguacall.app.avatar.model.AvatarItemSpec
import com.linguacall.app.avatar.model.AvatarItemStyle
import com.linguacall.app.avatar.model.AvatarSlot
import com.linguacall.app.avatar.model.ColorSlot
import com.linguacall.app.avatar.ui.AvatarAccessoryRenderer.Companion as A
import com.linguacall.app.avatar.ui.AvatarEyewearRenderer.Companion as G
import com.linguacall.app.avatar.ui.AvatarHeadwearRenderer.Companion as W
import com.linguacall.app.avatar.ui.AvatarHornRenderer.Companion as H
import com.linguacall.app.avatar.ui.AvatarMaskRenderer.Companion as M

/**
 * Color zones of the items drawn with fixed palettes (ears, horns, headwear, masks, the mustache, glasses).
 * Each zone has a base color from the item's design; the renderers pass every color of that zone through
 * [ZoneColors.k], which moves it with [AvatarColorMath.shift] when the style picks a new color for the zone —
 * so shading, rims and glows are kept and nothing of the old hue is left.
 */
internal object AvatarColorZones {

    private fun z(key: String, label: String, base: Int) = ColorSlot(key, label, base or (0xFF shl 24))
    private fun spec(vararg zones: ColorSlot) = AvatarItemSpec(colors = zones.toList())

    private fun mask(look: AvatarMaskRenderer.Look, vararg print: ColorSlot) =
        spec(z(K.MAIN, "Fabric", look.top), z(K.TRIM, "Trim and bands", look.loop), *print)

    fun spec(slot: AvatarSlot, item: String): AvatarItemSpec? = when (slot) {
        AvatarSlot.HEAD -> when (item) {
            "CAT_EARS", "BUNNY_EARS" -> spec(z(K.MAIN, "Ears", A.EAR_TOP), z(K.ACCENT, "Inside", A.EAR_INNER_TOP))
            "FOX_EARS" -> spec(z(K.MAIN, "Fur", W.FOX_MID), z(K.TRIM, "Tips", W.FOX_TIP), z(K.ACCENT, "Inside", W.FOX_INNER_BASE))
            "BEAR_EARS" -> spec(z(K.MAIN, "Ears", W.BEAR_MID), z(K.ACCENT, "Inside", W.BEAR_INNER))
            "HORNS" -> spec(z(K.MAIN, "Horns", A.HORN_MID))
            "DEVIL_HORNS" -> spec(z(K.MAIN, "Horns", H.DEVIL_MID), z(K.ACCENT, "Glow", H.DEVIL_GLOW))
            "DEMON_HORNS" -> spec(z(K.MAIN, "Horns", H.DEMON_MID), z(K.ACCENT, "Cracks and sparks", H.MAGMA))
            "RAM_HORNS" -> spec(z(K.MAIN, "Horns", H.RAM_MID))
            "FLAME_HORNS" -> spec(z(K.MAIN, "Horns", H.FLAME_HORN_MID), z(K.ACCENT, "Fire", H.FLAME_MID))
            "HEADPHONES" -> spec(z(K.MAIN, "Ear cups", A.SHELL_BOTTOM), z(K.TRIM, "Band", A.BAND_PAD), z(K.ACCENT, "Backlight", A.NEON_CYAN))
            "CAT_HEADPHONES" -> spec(z(K.MAIN, "Ear cups", A.CAT_CUPS), z(K.TRIM, "Band", A.CAT_BAND), z(K.ACCENT, "Backlight", A.CAT_NEON), z(K.EXTRA, "Inside the ears", A.CAT_EAR_INNER))
            "HALO" -> spec(z(K.MAIN, "Halo", A.HALO_GLOW))
            "CROWN" -> spec(z(K.MAIN, "Metal", A.CROWN_MID), z(K.ACCENT, "Gems", A.GEM_MAGENTA))
            "BOW" -> spec(z(K.MAIN, "Bow", A.BOW_MID))
            "SPROUT" -> spec(z(K.MAIN, "Sprout", A.STEM_DARK), z(K.ACCENT, "Flower", A.PETAL))
            "GRAD_CAP" -> spec(z(K.MAIN, "Cap", A.CAP_TOP_B), z(K.ACCENT, "Tassel", A.TASSEL))
            "FLOWER_CROWN" -> spec(z(K.MAIN, "Flowers", W.FLOWER_COLORS[0]), z(K.TRIM, "Leaves", W.VINE), z(K.ACCENT, "Centers", W.CENTER_DARK))
            else -> null
        }
        AvatarSlot.FACE -> when (item) {
            "MUSTACHE" -> spec(z(K.MAIN, "Mustache", A.STACHE_LIGHT))
            "SLEEP" -> spec(z(K.MAIN, "Fabric", M.SLEEP_TOP), z(K.TRIM, "Trim", M.SLEEP_TRIM), z(K.ACCENT, "Lashes", M.SLEEP_STITCH), z(K.EXTRA, "Blush", M.SLEEP_BLUSH))
            "MEDICAL" -> mask(M.LOOK_MEDICAL)
            "CAT" -> mask(M.LOOK_CAT, z(K.ACCENT, "Pattern", M.CAT_INK), z(K.EXTRA, "Nose and cheeks", M.CAT_NOSE))
            "FANG" -> mask(M.LOOK_FANG, z(K.ACCENT, "Pattern", M.FANG_INK))
            "BEAR" -> mask(M.LOOK_BEAR, z(K.EXTRA, "Muzzle", M.BEAR_SNOUT), z(K.ACCENT, "Nose and mouth", M.BEAR_NOSE), z(K.COLOR_2, "Blush", M.BEAR_BLUSH))
            "HEARTS" -> mask(M.LOOK_HEARTS, z(K.ACCENT, "Hearts", M.HEART_B), z(K.EXTRA, "Light hearts", M.HEART_A))
            "SHY_W" -> mask(M.LOOK_SHY_W, z(K.ACCENT, "Cheeks ///", M.SHY_HATCH), z(K.EXTRA, "Mouth w", M.SHY_INK))
            else -> null
        }
        AvatarSlot.EYEWEAR -> when (item) {
            "ROUND_WIRE" -> spec(z(K.MAIN, "Frame", G.GOLD_DARK))
            "HALF_MOON" -> spec(z(K.MAIN, "Frame", G.GOLD_DARK), z(K.TRIM, "Chain", G.GOLD_DARK))
            "RECTANGLE" -> spec(z(K.MAIN, "Frame", G.GUN_DARK))
            "BIG_ROUND" -> spec(z(K.MAIN, "Frame", G.ROSE_DARK))
            "SMALL_OVAL", "RIMLESS" -> spec(z(K.MAIN, "Frame", G.SILVER_DARK))
            "BROWLINE" -> spec(z(K.MAIN, "Frame", G.SILVER_DARK), z(K.TRIM, "Top bar", G.BLACK_FRAME))
            "ROUND" -> spec(z(K.MAIN, "Frame", G.SPEC_ROUND.frameA), z(K.ACCENT, "Lenses", G.SPEC_ROUND.tintTop))
            "HEART" -> spec(z(K.MAIN, "Frame", G.SPEC_HEART.frameB), z(K.ACCENT, "Lenses", G.SPEC_HEART.tintBottom))
            "STAR" -> spec(z(K.MAIN, "Frame", G.SPEC_STAR.frameB), z(K.ACCENT, "Lenses", G.SPEC_STAR.tintBottom))
            "SHADES" -> spec(z(K.MAIN, "Frame", G.SPEC_SHADES.frameB), z(K.ACCENT, "Lenses", G.SPEC_SHADES.tintTop))
            "MONOCLE" -> spec(z(K.MAIN, "Frame", G.GOLD_DARK), z(K.TRIM, "Chain", G.GOLD_DARK), z(K.ACCENT, "Glass", Color.rgb(255, 250, 230)))
            else -> null
        }
        else -> null
    }
}

/**
 * Per-renderer color remapping for the worn item: bind the item + style once per frame, then pass every
 * designed color through [k] with the zone it belongs to.
 */
internal class ZoneColors {
    private var slot: AvatarSlot? = null
    private var item: String? = null
    private var style: AvatarItemStyle = AvatarItemStyle.DEFAULT
    private var bases: Map<String, Int> = emptyMap()
    private val cache = HashMap<String, HashMap<Int, Int>>()

    fun bind(slot: AvatarSlot, item: String, style: AvatarItemStyle) {
        if (slot == this.slot && item == this.item && style === this.style) return
        if (slot != this.slot || item != this.item) {
            bases = AvatarItemCatalog.spec(slot, item).colors.associate { it.key to it.default }
        }
        this.slot = slot
        this.item = item
        this.style = style
        cache.clear()
    }

    /** [c] recolored for [zone] (unchanged when the style doesn't set that zone). */
    fun k(c: Int, zone: String): Int {
        val colors = style.colors
        if (colors.isEmpty()) return c
        val target = colors[zone] ?: return c
        val base = bases[zone] ?: return c
        val perZone = cache.getOrPut(zone) { HashMap() }
        return perZone.getOrPut(c) { AvatarColorMath.shift(c, base, target) }
    }
}
