package com.linguacall.app.avatar.model

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Recoloring that keeps an item's shading: a color zone is designed around a base color, and every color
 * of that zone (its highlights, shadows, rims, glows) is moved in HSL the same way the base moves to the
 * chosen target — hue rotates by the same angle, saturation and lightness are rescaled piecewise so the base
 * lands exactly on the target while darker tones stay darker and lighter ones lighter (black and white stay put).
 *
 * So a crimson horn recolored to blue becomes blue everywhere (no red left over) and keeps its dark root,
 * bright tip and glow; a white mask recolored to dark grey keeps its folds.
 */
object AvatarColorMath {

    /** [c] moved the way [base] → [target]. Alpha of [c] is kept. */
    fun shift(c: Int, base: Int, target: Int): Int {
        if (base == target) return c
        val hc = FloatArray(3).also { toHsl(c, it) }
        val hb = FloatArray(3).also { toHsl(base, it) }
        val ht = FloatArray(3).also { toHsl(target, it) }

        // hue: follow the base's rotation; colors that had no hue (greys, white) take the target's hue
        val h = when {
            hb[1] < 0.06f -> ht[0]
            hc[1] < 0.06f -> ht[0]
            else -> ((hc[0] + (ht[0] - hb[0])) % 360f + 360f) % 360f
        }
        // greys inside a colored zone (white highlights, dark outlines) stay grey
        val s = if (hb[1] >= 0.06f && hc[1] < 0.06f) hc[1] else rescale(hc[1], hb[1], ht[1])
        val l = rescale(hc[2], hb[2], ht[2])
        val alpha = (c ushr 24) and 0xFF
        return (alpha shl 24) or (fromHsl(h, s, l) and 0xFFFFFF)
    }

    /** Piecewise-linear map through (0,0), ([from],[to]) and (1,1): the base lands on the target, darker and lighter tones keep their distance. */
    private fun rescale(v: Float, from: Float, to: Float): Float {
        val r = when {
            v <= from -> if (from <= 0.001f) to else v * to / from
            else -> if (from >= 0.999f) to else to + (v - from) * (1f - to) / (1f - from)
        }
        return r.coerceIn(0f, 1f)
    }

    fun toHsl(c: Int, out: FloatArray) {
        val r = ((c shr 16) and 0xFF) / 255f
        val g = ((c shr 8) and 0xFF) / 255f
        val b = (c and 0xFF) / 255f
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val l = (mx + mn) / 2f
        val d = mx - mn
        if (d < 1e-5f) {
            out[0] = 0f; out[1] = 0f; out[2] = l
            return
        }
        val s = d / (1f - abs(2f * l - 1f))
        val h = when (mx) {
            r -> 60f * (((g - b) / d) % 6f)
            g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }
        out[0] = (h + 360f) % 360f
        out[1] = s.coerceIn(0f, 1f)
        out[2] = l
    }

    fun fromHsl(h: Float, s: Float, l: Float): Int {
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = l - c / 2f
        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        fun ch(v: Float) = ((v + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(r1) shl 16) or (ch(g1) shl 8) or ch(b1)
    }
}
