package com.linguacall.app.avatar.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Motion signals every accessory's secondary animation reads, computed once
 * per frame by [AvatarAccessoryRenderer.step] so hair, masks and horns all
 * react to exactly the same hops and head tilts.
 */
internal class AccessoryMotion {
    /** Seconds since the last frame (clamped). */
    var dt = 0.016f
    var now = 0L
    /** Head tilt acceleration, deg/s² (clamped). */
    var tiltAcc = 0f
    /** Vertical body acceleration, maxDim/s² (clamped; + = accelerating down). */
    var bodyAcc = 0f
    var amplitude = 0f
    var sleep = 0f
    var mode = CallAvatarView.Mode.IDLE
}

/** A critically-ish damped 1D spring: `x'' = -k (x - target) - d x' + force`. */
internal class Spring(private val k: Float, private val d: Float, private val limit: Float) {
    var x = 0f
    var v = 0f
    fun step(dt: Float, force: Float, target: Float = 0f) {
        v += (-k * (x - target) - d * v + force) * dt
        x = (x + v * dt).coerceIn(-limit, limit)
    }
    fun kick(dv: Float) { v += dv }
    fun reset(value: Float = 0f) { x = value; v = 0f }
}

/**
 * Shared toolbox for the accessory families (hair, masks, horns): paints,
 * the equip pop-in, soft glows and tapered "strokes along a curve", which is
 * what every horn, lock of hair, ribbon and flame is built from.
 */
internal abstract class AccessoryPainter(protected val density: Float) {

    protected fun dp(v: Float) = v * density
    protected fun a255(v: Float) = (v.coerceIn(0f, 1f) * 255).toInt()

    protected val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    /** Recolors the designed palette by the worn item's color zones (see [AvatarColorZones]); bind it before drawing. */
    protected val zones = ZoneColors()
    protected fun k(c: Int, zone: String): Int = zones.k(c, zone)

    protected val path = Path()
    protected val path2 = Path()
    protected val path3 = Path()

    private var equipStart = Long.MIN_VALUE / 2

    open fun onEquip(now: Long) { equipStart = now }

    /** 0 → 1 with a springy overshoot when the accessory is put on. */
    protected fun equip(now: Long): Float = Ease.outBack(((now - equipStart) / 420f).coerceIn(0f, 1f), 2.2f)
    protected fun equipAlpha(now: Long): Float = ((now - equipStart) / 160f).coerceIn(0f, 1f)

    protected fun glow(canvas: Canvas, x: Float, y: Float, r: Float, color: Int, alpha: Float) {
        if (r <= 0f || alpha <= 0.01f) return
        fill.shader = RadialGradient(x, y, r, intArrayOf(ColorUtils.setAlphaComponent(color, (alpha.coerceIn(0f, 1f) * 150).toInt()), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        fill.alpha = 255
        canvas.drawCircle(x, y, r, fill)
        fill.shader = null
    }

    // ------------------------------------------------------------ centerlines

    /** Samples of the last centerline built by [cubicLine]/[spiralLine]: position and direction. */
    protected val lineX = FloatArray(MAX_SAMPLES + 1)
    protected val lineY = FloatArray(MAX_SAMPLES + 1)
    protected val lineA = FloatArray(MAX_SAMPLES + 1)
    protected var lineN = 0

    protected fun cubicLine(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, n: Int) {
        lineN = n.coerceAtMost(MAX_SAMPLES)
        for (k in 0..lineN) {
            val t = k / lineN.toFloat()
            val mt = 1f - t
            lineX[k] = mt * mt * mt * x0 + 3f * mt * mt * t * x1 + 3f * mt * t * t * x2 + t * t * t * x3
            lineY[k] = mt * mt * mt * y0 + 3f * mt * mt * t * y1 + 3f * mt * t * t * y2 + t * t * t * y3
            val dx = 3f * mt * mt * (x1 - x0) + 6f * mt * t * (x2 - x1) + 3f * t * t * (x3 - x2)
            val dy = 3f * mt * mt * (y1 - y0) + 6f * mt * t * (y2 - y1) + 3f * t * t * (y3 - y2)
            lineA[k] = atan2(dy, dx)
        }
    }

    /** A planar spiral around (cx, cy): angle a0 → a0 + sweep (radians), radius r0 → r1. */
    protected fun spiralLine(cx: Float, cy: Float, a0: Float, sweep: Float, r0: Float, r1: Float, n: Int) {
        lineN = n.coerceAtMost(MAX_SAMPLES)
        for (k in 0..lineN) {
            val t = k / lineN.toFloat()
            val a = a0 + sweep * t
            val r = r0 + (r1 - r0) * t
            lineX[k] = cx + cos(a) * r
            lineY[k] = cy + sin(a) * r
        }
        for (k in 0..lineN) {
            val k0 = max(0, k - 1)
            val k1 = (k + 1).coerceAtMost(lineN)
            lineA[k] = atan2(lineY[k1] - lineY[k0], lineX[k1] - lineX[k0])
        }
    }

    /** Recomputes the sample directions after the samples were edited by hand. */
    protected fun recomputeAngles() {
        for (k in 0..lineN) {
            val k0 = max(0, k - 1)
            val k1 = (k + 1).coerceAtMost(lineN)
            lineA[k] = atan2(lineY[k1] - lineY[k0], lineX[k1] - lineX[k0])
        }
    }

    /** Offsets the current centerline sideways by [by] × half-width (for ridges, highlights). */
    protected fun offsetX(k: Float, halfWidth: Float, by: Float): Float {
        val i = k.toInt().coerceIn(0, lineN)
        return lineX[i] - sin(lineA[i]) * halfWidth * by
    }
    protected fun offsetY(k: Float, halfWidth: Float, by: Float): Float {
        val i = k.toInt().coerceIn(0, lineN)
        return lineY[i] + cos(lineA[i]) * halfWidth * by
    }

    /**
     * Width at position s (0 base … 1 tip): [w0] → [w1] with [pow] easing, a
     * [bulge] swelling in the middle, and a rounded (or pointed) end.
     */
    protected fun taperWidth(s: Float, w0: Float, w1: Float, pow: Float, bulge: Float, roundTip: Boolean): Float {
        var w = w0 + (w1 - w0) * s.coerceIn(0f, 1f).pow(pow)
        w *= 1f + bulge * sin(PI.toFloat() * s)
        if (roundTip && s > 0.86f) w *= sqrt(max(0f, 1f - ((s - 0.86f) / 0.14f).let { it * it }))
        return w
    }

    /** Fills [out] with the outline of the current centerline at the given width profile. */
    protected fun taperOutline(out: Path, w0: Float, w1: Float, pow: Float = 1f, bulge: Float = 0f, roundTip: Boolean = false, from: Int = 0) {
        out.reset()
        for (k in from..lineN) {
            val s = k / lineN.toFloat()
            val hw = taperWidth(s, w0, w1, pow, bulge, roundTip) * 0.5f
            val nx = -sin(lineA[k]) * hw
            val ny = cos(lineA[k]) * hw
            if (k == from) out.moveTo(lineX[k] + nx, lineY[k] + ny) else out.lineTo(lineX[k] + nx, lineY[k] + ny)
        }
        for (k in lineN downTo from) {
            val s = k / lineN.toFloat()
            val hw = taperWidth(s, w0, w1, pow, bulge, roundTip) * 0.5f
            out.lineTo(lineX[k] + sin(lineA[k]) * hw, lineY[k] - cos(lineA[k]) * hw)
        }
        out.close()
    }

    /** Strokes a sub-range of the current centerline shifted sideways by [side] (−1…1) of the local half-width. */
    protected fun centerStroke(out: Path, fromS: Float, toS: Float, side: Float, w0: Float, w1: Float, pow: Float = 1f, bulge: Float = 0f) {
        out.reset()
        val a = (fromS * lineN).toInt().coerceIn(0, lineN)
        val b = (toS * lineN).toInt().coerceIn(0, lineN)
        for (k in a..b) {
            val s = k / lineN.toFloat()
            val hw = taperWidth(s, w0, w1, pow, bulge, false) * 0.5f * side
            val x = lineX[k] - sin(lineA[k]) * hw
            val y = lineY[k] + cos(lineA[k]) * hw
            if (k == a) out.moveTo(x, y) else out.lineTo(x, y)
        }
    }

    companion object {
        const val MAX_SAMPLES = 48
        val SIDES = floatArrayOf(-1f, 1f)
    }
}
