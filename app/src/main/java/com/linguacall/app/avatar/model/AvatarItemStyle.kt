package com.linguacall.app.avatar.model

import kotlin.math.cos
import kotlin.math.sin

/** The cosmetic slots of the avatar; items from different slots combine freely. */
enum class AvatarSlot(val label: String) {
    HAIR("Hair"),
    HEAD("On head"),
    FACE("Face"),
    EYEWEAR("Glasses"),
    EFFECT("Effect"),
    HANDS("Hands"),
    NECK("Neck")
}

/**
 * How one worn item is customized. Everything is optional — [DEFAULT] draws the item exactly as designed.
 *
 * - [colors]: overrides for the item's named colors (keys come from [AvatarItemCatalog]; items without named
 *   colors ignore them);
 * - [hiddenParts]: parts ("layers") of the item that are switched off, e.g. the pompom of a hat or the bangs;
 * - [shownParts]: optional parts that are off by default ([PartSlot.defaultOn] = false) and were switched on,
 *   e.g. a hood's stitched patch;
 * - [hue] / [saturation] / [brightness] / [tint] + [tintAmount]: an optional color filter over the whole item
 *   (API only — the editor recolors per zone instead, which keeps parts like a mask's print independent);
 * - [scale], [offsetX], [offsetY]: size and position, offsets in head radii — applied to effects only.
 */
data class AvatarItemStyle(
    val colors: Map<String, Int> = emptyMap(),
    val hiddenParts: Set<String> = emptySet(),
    val shownParts: Set<String> = emptySet(),
    /** Degrees, −180…180. */
    val hue: Float = 0f,
    /** 0 (grey) … 2. */
    val saturation: Float = 1f,
    /** 0.4 … 1.6. */
    val brightness: Float = 1f,
    val tint: Int = WHITE,
    /** 0 … 1: how much the item is recolored into [tint] (shading is kept). */
    val tintAmount: Float = 0f,
    /** 0.6 … 1.4. */
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f
) {
    val hasColorFilter: Boolean
        get() = hue != 0f || saturation != 1f || brightness != 1f || tintAmount > 0f

    val hasTransform: Boolean
        get() = scale != 1f || offsetX != 0f || offsetY != 0f

    val isDefault: Boolean get() = this == DEFAULT

    fun color(key: String, fallback: Int): Int = colors[key] ?: fallback

    fun shows(part: String): Boolean = part !in hiddenParts

    /** An optional part (off by default) that was switched on. */
    fun showsOptional(part: String): Boolean = part in shownParts

    fun shows(part: PartSlot): Boolean = if (part.defaultOn) shows(part.key) else showsOptional(part.key)

    fun withPart(part: PartSlot, visible: Boolean): AvatarItemStyle =
        if (part.defaultOn) withPart(part.key, visible)
        else copy(shownParts = if (visible) shownParts + part.key else shownParts - part.key)

    fun withColor(key: String, color: Int?): AvatarItemStyle =
        copy(colors = if (color == null) colors - key else colors + (key to color))

    fun withPart(part: String, visible: Boolean): AvatarItemStyle =
        copy(hiddenParts = if (visible) hiddenParts - part else hiddenParts + part)

    /**
     * The 4×5 color matrix (android.graphics.ColorMatrix layout, RGB offsets in 0…255) for the color filter:
     * hue rotation, then saturation, then brightness, then the tint.
     */
    fun colorMatrix(): FloatArray {
        var m = identity()
        if (hue != 0f) m = concat(hueMatrix(hue), m)
        if (saturation != 1f) m = concat(saturationMatrix(saturation), m)
        if (brightness != 1f) m = concat(scaleMatrix(brightness), m)
        if (tintAmount > 0f) m = concat(tintMatrix(tint, tintAmount.coerceIn(0f, 1f)), m)
        return m
    }

    companion object {
        const val WHITE = -0x1
        val DEFAULT = AvatarItemStyle()

        fun identity() = floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )

        /** [a] ∘ [b]: applies [b] first, then [a]. */
        fun concat(a: FloatArray, b: FloatArray): FloatArray {
            val out = FloatArray(20)
            for (row in 0..3) {
                for (col in 0..4) {
                    var v = 0f
                    for (k in 0..3) v += a[row * 5 + k] * b[k * 5 + col]
                    if (col == 4) v += a[row * 5 + 4]
                    out[row * 5 + col] = v
                }
            }
            return out
        }

        fun hueMatrix(degrees: Float): FloatArray {
            val r = Math.toRadians(degrees.toDouble())
            val c = cos(r).toFloat()
            val s = sin(r).toFloat()
            return floatArrayOf(
                0.213f + c * 0.787f - s * 0.213f, 0.715f - c * 0.715f - s * 0.715f, 0.072f - c * 0.072f + s * 0.928f, 0f, 0f,
                0.213f - c * 0.213f + s * 0.143f, 0.715f + c * 0.285f + s * 0.140f, 0.072f - c * 0.072f - s * 0.283f, 0f, 0f,
                0.213f - c * 0.213f - s * 0.787f, 0.715f - c * 0.715f + s * 0.715f, 0.072f + c * 0.928f + s * 0.072f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        }

        fun saturationMatrix(sat: Float): FloatArray {
            val inv = 1f - sat
            val r = 0.213f * inv
            val g = 0.715f * inv
            val b = 0.072f * inv
            return floatArrayOf(
                r + sat, g, b, 0f, 0f,
                r, g + sat, b, 0f, 0f,
                r, g, b + sat, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        }

        fun scaleMatrix(k: Float) = floatArrayOf(
            k, 0f, 0f, 0f, 0f,
            0f, k, 0f, 0f, 0f,
            0f, 0f, k, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )

        /** Mixes the identity with "luminance × tint color" by [amount]: whites become the tint, shading stays. */
        fun tintMatrix(tint: Int, amount: Float): FloatArray {
            val tr = ((tint shr 16) and 0xFF) / 255f * 1.12f
            val tg = ((tint shr 8) and 0xFF) / 255f * 1.12f
            val tb = (tint and 0xFF) / 255f * 1.12f
            val keep = 1f - amount
            val lr = 0.299f
            val lg = 0.587f
            val lb = 0.114f
            return floatArrayOf(
                keep + amount * tr * lr, amount * tr * lg, amount * tr * lb, 0f, 0f,
                amount * tg * lr, keep + amount * tg * lg, amount * tg * lb, 0f, 0f,
                amount * tb * lr, amount * tb * lg, keep + amount * tb * lb, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        }
    }
}

/**
 * A saved custom variant of a base item: the base item's enum name in its [slot] plus a [style].
 * Custom items are what the lab's editor creates; the same data can be bundled as built-in presets
 * (assets/avatar_presets.json) and applied with `CallAvatarView.wear`.
 */
data class AvatarCustomItem(
    val id: String,
    val name: String,
    val slot: AvatarSlot,
    val base: String,
    val style: AvatarItemStyle
)
