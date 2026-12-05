package com.linguacall.app.avatar.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import kotlin.math.max
import kotlin.math.sin

/**
 * Little floating symbols around the avatar — question marks, sparkles,
 * hearts, a puff of air, "z"s, thought bubbles… Each primitive takes an
 * alpha and a scale so the expression clips can pop them in/out with
 * the same spring curves they use for the face.
 */
internal class AvatarFxRenderer(private val density: Float) {

    private fun dp(v: Float) = v * density

    private val path = Path()
    private val path2 = Path()

    /** Live core radius and color for this frame — set by the view before any fx are drawn. */
    var coreRadius = 0f
    var coreColor = Color.rgb(26, 32, 42)

    /**
     * The colour the WATER effects are tinted with (custom animations: "color" on water_hit / water_drips / water_drop); null =
     * clear water. A dark tint multiplies the near-white water down to something faint on the dark face, so the opacity is
     * boosted to make up for it.
     */
    var waterTint: Int? = null
        set(value) {
            field = value
            val lum = if (value == null) 1f else (0.299f * Color.red(value) + 0.587f * Color.green(value) + 0.114f * Color.blue(value)) / 255f
            waterBoost = kotlin.math.min(2.2f, 1f / (0.35f + 0.65f * lum))
        }
    private var waterBoost = 1f

    /** Color.argb(a, r, g, b), multiplied by the water tint: the near-white water body becomes the tint, highlights stay separate. */
    private fun wc(a: Int, r: Int, g: Int, b: Int): Int {
        val t = waterTint ?: return Color.argb(a, r, g, b)
        return Color.argb(
            kotlin.math.min(255, (a * waterBoost).toInt()),
            r * Color.red(t) / 255, g * Color.green(t) / 255, b * Color.blue(t) / 255
        )
    }

    /** White for the water's rim lines and sheets: the tint itself when tinted. */
    private fun wWhite(): Int = waterTint?.let { Color.rgb(Color.red(it), Color.green(it), Color.blue(it)) } ?: Color.WHITE
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private fun a255(alpha: Float) = (alpha.coerceIn(0f, 1f) * 255).toInt()

    private fun softGlow(canvas: Canvas, x: Float, y: Float, r: Float, color: Int, alpha: Float) {
        if (r <= 0f) return
        fill.shader = RadialGradient(x, y, r, intArrayOf(ColorUtils.setAlphaComponent(color, a255(alpha * 0.55f)), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        fill.alpha = 255
        canvas.drawCircle(x, y, r, fill)
        fill.shader = null
    }

    fun sparkle(canvas: Canvas, x: Float, y: Float, size: Float, rotation: Float, color: Int, alpha: Float) {
        if (size < dp(0.8f) || alpha <= 0.01f) return
        softGlow(canvas, x, y, size * 1.5f, color, alpha)
        canvas.save()
        canvas.rotate(rotation, x, y)
        AvatarShapes.sparkle(path, x, y, size)
        fill.shader = RadialGradient(x, y, size, intArrayOf(Color.WHITE, color), floatArrayOf(0.12f, 0.7f), Shader.TileMode.CLAMP)
        fill.alpha = a255(alpha)
        canvas.drawPath(path, fill)
        fill.shader = null
        canvas.restore()
    }

    fun heart(canvas: Canvas, x: Float, y: Float, size: Float, rotation: Float, alpha: Float) {
        if (size < dp(0.8f) || alpha <= 0.01f) return
        softGlow(canvas, x, y, size * 1.8f, HEART_BOTTOM, alpha * 0.8f)
        canvas.save()
        canvas.rotate(rotation, x, y)
        AvatarShapes.heart(path, x, y, size)
        fill.shader = LinearGradient(x, y - size, x, y + size, HEART_TOP, HEART_BOTTOM, Shader.TileMode.CLAMP)
        fill.alpha = a255(alpha)
        canvas.drawPath(path, fill)
        fill.shader = null
        fill.color = Color.WHITE
        fill.alpha = a255(alpha * 0.8f)
        canvas.drawOval(x - size * 0.62f, y - size * 0.62f, x - size * 0.28f, y - size * 0.34f, fill)
        canvas.restore()
    }

    fun questionMark(canvas: Canvas, x: Float, y: Float, size: Float, rotation: Float, alpha: Float) {
        if (size < dp(1f) || alpha <= 0.01f) return
        canvas.save()
        canvas.rotate(rotation, x, y)
        path.reset()
        path.moveTo(x - size * 0.42f, y - size * 0.5f)
        path.cubicTo(x - size * 0.42f, y - size * 1.06f, x + size * 0.5f, y - size * 1.12f, x + size * 0.48f, y - size * 0.52f)
        path.cubicTo(x + size * 0.46f, y - size * 0.16f, x, y - size * 0.12f, x, y + size * 0.2f)
        // glow underlay, then crisp stroke
        stroke.shader = null
        stroke.color = QUESTION_GLOW
        stroke.alpha = a255(alpha * 0.28f)
        stroke.strokeWidth = size * 0.46f
        canvas.drawPath(path, stroke)
        stroke.color = QUESTION
        stroke.alpha = a255(alpha)
        stroke.strokeWidth = size * 0.22f
        canvas.drawPath(path, stroke)
        fill.shader = null
        fill.color = QUESTION
        fill.alpha = a255(alpha)
        canvas.drawCircle(x, y + size * 0.56f, size * 0.13f, fill)
        canvas.restore()
    }

    fun sweatDrop(canvas: Canvas, x: Float, y: Float, size: Float, alpha: Float) {
        if (size < dp(1f) || alpha <= 0.01f) return
        AvatarShapes.drop(path, x, y, size)
        fill.shader = LinearGradient(x, y - size, x, y + size, DROP_TOP, DROP_BOTTOM, Shader.TileMode.CLAMP)
        fill.alpha = a255(alpha)
        canvas.drawPath(path, fill)
        fill.shader = null
        fill.color = Color.WHITE
        fill.alpha = a255(alpha * 0.85f)
        canvas.drawOval(x - size * 0.34f, y + size * 0.05f, x - size * 0.12f, y + size * 0.45f, fill)
    }

    /** A soft cloud of breath — several circles merged into one silhouette so overlaps and outlines don't double up. */
    fun puff(canvas: Canvas, x: Float, y: Float, size: Float, alpha: Float, top: Int = PUFF_TOP, bottom: Int = PUFF_BOTTOM) {
        if (size < dp(1f) || alpha <= 0.01f) return
        path.reset()
        path.addCircle(x - size * 0.55f, y + size * 0.12f, size * 0.48f, Path.Direction.CW)
        path2.reset()
        path2.addCircle(x, y - size * 0.22f, size * 0.62f, Path.Direction.CW)
        path.op(path2, Path.Op.UNION)
        path2.reset()
        path2.addCircle(x + size * 0.6f, y + size * 0.05f, size * 0.52f, Path.Direction.CW)
        path.op(path2, Path.Op.UNION)
        path2.reset()
        path2.addCircle(x + size * 0.05f, y + size * 0.3f, size * 0.46f, Path.Direction.CW)
        path.op(path2, Path.Op.UNION)
        softGlow(canvas, x, y, size * 2f, bottom, alpha)
        fill.shader = LinearGradient(x, y - size, x, y + size, top, bottom, Shader.TileMode.CLAMP)
        fill.alpha = a255(alpha)
        canvas.drawPath(path, fill)
        fill.shader = null
        stroke.shader = null
        stroke.color = Color.WHITE
        stroke.alpha = a255(alpha * 0.7f)
        stroke.strokeWidth = dp(1.4f)
        canvas.drawPath(path, stroke)
    }

    fun zLetter(canvas: Canvas, x: Float, y: Float, size: Float, rotation: Float, alpha: Float) {
        if (size < dp(1f) || alpha <= 0.01f) return
        canvas.save()
        canvas.rotate(rotation, x, y)
        path.reset()
        path.moveTo(x - size * 0.45f, y - size * 0.45f)
        path.lineTo(x + size * 0.45f, y - size * 0.45f)
        path.lineTo(x - size * 0.45f, y + size * 0.45f)
        path.lineTo(x + size * 0.45f, y + size * 0.45f)
        stroke.shader = null
        stroke.color = Z_GLOW
        stroke.alpha = a255(alpha * 0.4f)
        stroke.strokeWidth = size * 0.46f
        canvas.drawPath(path, stroke)
        stroke.color = Z_COLOR
        stroke.alpha = a255(alpha)
        stroke.strokeWidth = size * 0.2f
        canvas.drawPath(path, stroke)
        canvas.restore()
    }

    /** Short "!" strokes radiating out of the sides (surprise). */
    fun burstLines(canvas: Canvas, radius: Float, length: Float, u: Float, alpha: Float) {
        if (alpha <= 0.01f || length < dp(1f)) return
        stroke.shader = null
        stroke.strokeWidth = dp(2.6f)
        for (side in intArrayOf(-1, 1)) {
            for (k in -1..1) {
                val angle = Math.toRadians((if (side > 0) 0.0 else 180.0) + k * 26.0 * side - 12.0 * side).toFloat()
                val cx = kotlin.math.cos(angle)
                val cy = kotlin.math.sin(angle)
                val r0 = radius + if (k == 0) u * 0.012f else 0f
                stroke.color = if (k == 0) BURST_MAIN else BURST_SIDE
                stroke.alpha = a255(alpha)
                canvas.drawLine(cx * r0, cy * r0, cx * (r0 + length), cy * (r0 + length), stroke)
            }
        }
    }

    fun bubble(canvas: Canvas, x: Float, y: Float, r: Float, alpha: Float) {
        if (r < dp(0.8f) || alpha <= 0.01f) return
        fill.shader = RadialGradient(x - r * 0.3f, y - r * 0.3f, r * 1.3f, intArrayOf(BUBBLE_FILL_LIGHT, BUBBLE_FILL), null, Shader.TileMode.CLAMP)
        fill.alpha = a255(alpha)
        canvas.drawCircle(x, y, r, fill)
        fill.shader = null
        stroke.shader = null
        stroke.color = BUBBLE_RIM
        stroke.alpha = a255(alpha)
        stroke.strokeWidth = dp(1.6f)
        canvas.drawCircle(x, y, r, stroke)
    }

    fun dot(canvas: Canvas, x: Float, y: Float, r: Float, color: Int, alpha: Float) {
        if (r <= 0f || alpha <= 0.01f) return
        fill.shader = null
        fill.color = color
        fill.alpha = a255(alpha)
        canvas.drawCircle(x, y, r, fill)
    }

    fun tear(canvas: Canvas, x: Float, y: Float, size: Float, alpha: Float) = sweatDrop(canvas, x, y, size, alpha)

    /** Shared with the hands slot, so the expressions' gloves wear the same colors (set by the view). */
    var gloves: AvatarGloves? = null

    /**
     * A soft white cartoon glove. [shape] is [HAND_POINT] (index finger out, pointing along
     * local −y) or [HAND_FIST] (or any [AvatarGloves] shape); [angle] rotates it (90 = pointing right),
     * [mirror] flips it for the other hand. [size] is the palm radius.
     */
    fun hand(canvas: Canvas, x: Float, y: Float, size: Float, angle: Float, shape: Int, mirror: Boolean, alpha: Float) {
        val g = gloves ?: AvatarGloves(density).also { gloves = it }
        g.draw(canvas, x, y, size, angle, shape, mirror, alpha)
    }

    /** A waterfall of tears pouring from an eye, with light streaks sliding down it. */
    fun tearStream(canvas: Canvas, x: Float, y: Float, length: Float, width: Float, side: Float, t: Float, alpha: Float, drift: Float = side * width * 0.7f) {
        if (length < dp(2f) || alpha <= 0.01f) return
        val w0 = width * 0.45f
        val w1 = width
        path.reset()
        path.moveTo(x - w0 / 2f, y)
        path.quadTo(x - w1 / 2f + drift * 0.2f, y + length * 0.55f, x - w1 / 2f + drift, y + length)
        path.quadTo(x + drift, y + length + w1 * 0.45f, x + w1 / 2f + drift, y + length)
        path.quadTo(x + w1 / 2f + drift * 0.2f, y + length * 0.55f, x + w0 / 2f, y)
        path.close()
        fill.shader = LinearGradient(x, y, x, y + length, STREAM_TOP, STREAM_BOTTOM, Shader.TileMode.CLAMP)
        fill.alpha = a255(alpha)
        canvas.drawPath(path, fill)
        fill.shader = null
        stroke.shader = null
        stroke.color = Color.WHITE
        stroke.strokeWidth = dp(1.6f)
        for (k in 0..2) {
            val f = ((t / 520f) + k / 3f) % 1f
            val yy = y + f * length * 0.9f
            val xx = x + drift * f * f * 0.9f - width * 0.12f
            stroke.alpha = a255(alpha * 0.8f * kotlin.math.sin(f * Math.PI.toFloat()))
            canvas.drawLine(xx, yy, xx + drift * 0.05f, yy + width * 0.9f, stroke)
        }
        // splash droplets
        for (k in 0..1) {
            val f = ((t / 380f) + k * 0.5f) % 1f
            val dx = side * (width * 0.6f + f * width * 1.2f) * (if (k == 0) 1f else -0.6f)
            val dy = -kotlin.math.sin(f * Math.PI.toFloat()) * width * 0.9f
            dot(canvas, x + drift + dx, y + length + dy, width * 0.16f, STREAM_BOTTOM, alpha * (1f - f))
        }
    }

    /**
     * A clear water drop: almost transparent body, a bright refraction rim at the bottom, a soft dark edge
     * on the lit side and a white specular highlight. [stretch] > 1 elongates it upwards (a running drop),
     * [angle] rotates it (degrees, 0 = hanging down).
     */
    fun waterDrop(canvas: Canvas, x: Float, y: Float, r: Float, stretch: Float, angle: Float, alpha: Float) {
        if (r < dp(0.8f) || alpha <= 0.01f) return
        canvas.save()
        canvas.rotate(angle, x, y)
        val top = y - r * (1f + 1.25f * (stretch - 1f)) - r * 0.35f
        path.reset()
        path.moveTo(x, top)
        path.cubicTo(x + r * 0.28f, top + (y - top) * 0.45f, x + r, y - r * 0.55f, x + r, y)
        path.cubicTo(x + r, y + r * 0.56f, x + r * 0.55f, y + r, x, y + r)
        path.cubicTo(x - r * 0.55f, y + r, x - r, y + r * 0.56f, x - r, y)
        path.cubicTo(x - r, y - r * 0.55f, x - r * 0.28f, top + (y - top) * 0.45f, x, top)
        path.close()
        // body: a lens that slightly brightens what's behind it, clearer in the middle
        fill.shader = RadialGradient(x - r * 0.15f, y - r * 0.1f, r * 1.25f,
            intArrayOf(wc(a255(alpha * 0.1f), 255, 255, 255), wc(a255(alpha * 0.22f), 225, 238, 255), wc(a255(alpha * 0.5f), 245, 250, 255)),
            floatArrayOf(0f, 0.72f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = 255
        canvas.drawPath(path, fill)
        fill.shader = null
        // dark edge on the upper-left (refraction of the dark face)
        stroke.shader = null
        stroke.color = Color.BLACK
        stroke.alpha = a255(alpha * 0.28f)
        stroke.strokeWidth = max(dp(0.8f), r * 0.14f)
        canvas.drawArc(x - r * 0.86f, y - r * 0.86f, x + r * 0.86f, y + r * 0.86f, 170f, 110f, false, stroke)
        // bright caustic along the bottom
        stroke.color = wWhite()
        stroke.alpha = a255(alpha * 0.75f)
        stroke.strokeWidth = max(dp(0.9f), r * 0.16f)
        canvas.drawArc(x - r * 0.78f, y - r * 0.78f, x + r * 0.78f, y + r * 0.78f, 20f, 120f, false, stroke)
        // specular highlight
        fill.color = Color.WHITE
        fill.alpha = a255(alpha * 0.95f)
        canvas.drawOval(x - r * 0.55f, y - r * 0.62f, x - r * 0.12f, y - r * 0.18f, fill)
        fill.alpha = a255(alpha * 0.8f)
        canvas.drawCircle(x + r * 0.34f, y + r * 0.36f, max(dp(0.7f), r * 0.1f), fill)
        canvas.restore()
    }

    /** A thin wet trail left behind a running drop. */
    fun waterTrail(canvas: Canvas, x: Float, y0: Float, y1: Float, width: Float, alpha: Float) {
        if (y1 - y0 < dp(1f) || alpha <= 0.01f) return
        stroke.shader = LinearGradient(x, y0, x, y1, wc(0, 255, 255, 255), wc(a255(alpha * 0.24f), 235, 245, 255), Shader.TileMode.CLAMP)
        stroke.alpha = 255
        stroke.strokeWidth = width
        canvas.drawLine(x, y0, x, y1, stroke)
        stroke.shader = null
    }

    /**
     * A squirt of water flying from ([x0], [y0]) to ([x1], [y1]) along a slight arc ([arc] = sag of the middle,
     * negative bows it upwards): [head] 0…1 is how far the front has flown, [tail] 0…1 how far the back has
     * followed. A clear body with a bright core and rim light; the front breaks up into beads, and once the
     * stream is cut off its back end breaks up too.
     */
    fun waterJet(canvas: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, arc: Float, head: Float, tail: Float, width: Float, t: Float, alpha: Float) {
        if (head <= tail || alpha <= 0.01f) return
        val n = 22
        val xs = FloatArray(n + 1)
        val ys = FloatArray(n + 1)
        val ws = FloatArray(n + 1)
        val len = kotlin.math.hypot(x1 - x0, y1 - y0)
        if (len < 1f) return
        for (k in 0..n) {
            val f = tail + (head - tail) * k / n.toFloat()
            xs[k] = x0 + (x1 - x0) * f
            ys[k] = y0 + (y1 - y0) * f + arc * 4f * f * (1f - f)
            // thin where it leaves the nozzle, fuller towards the front, ripples travelling along
            val ripple = 1f + 0.2f * sin(f * len / (width * 1.3f) - t / 35f)
            val taperHead = ((head - f) * len / (width * 2.2f)).coerceIn(0.25f, 1f)
            val taperTail = if (tail > 0f) ((f - tail) * len / (width * 3f)).coerceIn(0.2f, 1f) else 1f
            ws[k] = width * (0.55f + 0.45f * f) * ripple * taperHead * taperTail
        }
        fun normal(k: Int): Pair<Float, Float> {
            val a = max(0, k - 1)
            val b = kotlin.math.min(n, k + 1)
            val dx = xs[b] - xs[a]
            val dy = ys[b] - ys[a]
            val l = max(1e-3f, kotlin.math.hypot(dx, dy))
            return Pair(-dy / l, dx / l)
        }
        path.reset()
        for (k in 0..n) {
            val (nx, ny) = normal(k)
            val px = xs[k] + nx * ws[k] / 2f
            val py = ys[k] + ny * ws[k] / 2f
            if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        for (k in n downTo 0) {
            val (nx, ny) = normal(k)
            path.lineTo(xs[k] - nx * ws[k] / 2f, ys[k] - ny * ws[k] / 2f)
        }
        path.close()
        // body: faint in the middle, brighter at the edges (like a glass rod)
        val (mx, my) = normal(n / 2)
        val cxm = xs[n / 2]
        val cym = ys[n / 2]
        fill.shader = LinearGradient(cxm - mx * width, cym - my * width, cxm + mx * width, cym + my * width,
            intArrayOf(wc(a255(alpha * 0.1f), 255, 255, 255), wc(a255(alpha * 0.55f), 245, 250, 255), wc(a255(alpha * 0.2f), 220, 236, 255),
                wc(a255(alpha * 0.45f), 235, 245, 255), wc(a255(alpha * 0.1f), 255, 255, 255)),
            floatArrayOf(0.15f, 0.3f, 0.5f, 0.72f, 0.85f), Shader.TileMode.CLAMP)
        fill.alpha = 255
        canvas.drawPath(path, fill)
        fill.shader = null
        // bright core and a rim highlight on the lit side
        stroke.shader = null
        stroke.color = wWhite()
        for (pass in 0..1) {
            path2.reset()
            for (k in 1 until n) {
                val (nx, ny) = normal(k)
                val off = if (pass == 0) -0.22f else 0.05f
                val px = xs[k] + nx * ws[k] * off
                val py = ys[k] + ny * ws[k] * off
                if (k == 1) path2.moveTo(px, py) else path2.lineTo(px, py)
            }
            stroke.alpha = a255(alpha * (if (pass == 0) 0.9f else 0.35f))
            stroke.strokeWidth = max(dp(0.9f), width * (if (pass == 0) 0.13f else 0.3f))
            canvas.drawPath(path2, stroke)
        }
        // beads breaking off the front…
        for (k in 0..3) {
            val f = head + (0.018f + 0.022f * k) * (1f - 0.15f * k) * (width * 18f / len)
            if (f > 1.0f) continue
            val side = if (k % 2 == 0) 0.35f else -0.3f
            val (nx, ny) = normal(n)
            val bx = x0 + (x1 - x0) * f + nx * width * side
            val by = y0 + (y1 - y0) * f + arc * 4f * f * (1f - f) + ny * width * side
            waterDrop(canvas, bx, by, width * (0.34f - 0.06f * k), 1f, 0f, alpha)
        }
        // …and off the back once the squirt stops
        if (tail > 0f) {
            for (k in 0..3) {
                val f = tail - (0.02f + 0.03f * k) * (width * 18f / len)
                if (f < 0f) continue
                val (nx, ny) = normal(0)
                val side = if (k % 2 == 0) -0.3f else 0.4f
                waterDrop(canvas, x0 + (x1 - x0) * f + nx * width * side, y0 + (y1 - y0) * f + arc * 4f * f * (1f - f) + ny * width * side,
                    width * (0.3f - 0.05f * k), 1f, 0f, alpha * (1f - 0.2f * k))
            }
        }
    }

    /**
     * The splash where a jet hits: a white crown of thin sheets fanning out around [dir] (degrees, the way the
     * water bounces off) plus a short-lived misty flash. [p] 0…1 is the splash's age.
     */
    fun waterSplash(canvas: Canvas, x: Float, y: Float, dir: Float, size: Float, p: Float, alpha: Float) {
        if (p <= 0f || p >= 1f || alpha <= 0.01f || size < dp(1f)) return
        val flash = kotlin.math.sin(Math.PI.toFloat() * kotlin.math.sqrt(p)) * (1f - p)
        fill.shader = RadialGradient(x, y, size * (0.5f + 0.5f * p),
            intArrayOf(wc(a255(alpha * 0.6f * flash), 255, 255, 255), wc(a255(alpha * 0.25f * flash), 225, 238, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = 255
        canvas.drawCircle(x, y, size, fill)
        fill.shader = null
        val out = 1f - (1f - p) * (1f - p) * (1f - p)
        val fade = 1f - p * p
        stroke.shader = null
        stroke.color = wWhite()
        for (k in 0..6) {
            val spread = (k - 3) * 26f + (if (k % 2 == 0) 5f else -4f)
            val a = Math.toRadians((dir + spread).toDouble())
            val ca = kotlin.math.cos(a).toFloat()
            val sa = kotlin.math.sin(a).toFloat()
            val reach = size * (0.75f + 0.35f * ((k * 37) % 5) / 4f) * (1f - kotlin.math.abs(k - 3) * 0.08f)
            val r1 = reach * out
            val r0 = r1 * (0.25f + 0.6f * p)
            // sheets fall a little as they fly
            val g = size * 0.35f * p * p
            stroke.alpha = a255(alpha * 0.55f * fade)
            stroke.strokeWidth = max(dp(0.8f), size * 0.05f * (1f - p))
            canvas.drawLine(x + ca * r0, y + sa * r0 + g * 0.3f, x + ca * r1, y + sa * r1 + g, stroke)
            // each sheet ends in a bead
            waterDrop(canvas, x + ca * r1, y + sa * r1 + g, size * 0.07f * (1f - 0.5f * p), 1.2f,
                Math.toDegrees(kotlin.math.atan2(sa.toDouble(), ca.toDouble())).toFloat() - 90f, alpha * fade)
        }
    }

    /** The 💢 anger mark: four arcs bowing towards the middle. */
    fun angerVein(canvas: Canvas, x: Float, y: Float, size: Float, alpha: Float) {
        if (size < dp(1f) || alpha <= 0.01f) return
        stroke.shader = null
        for (pass in 0..1) {
            stroke.color = if (pass == 0) ANGER_GLOW else ANGER
            stroke.alpha = a255(if (pass == 0) alpha * 0.35f else alpha)
            stroke.strokeWidth = if (pass == 0) size * 0.5f else size * 0.24f
            for (q in 0..3) {
                val sx = if (q == 0 || q == 3) 1f else -1f
                val sy = if (q < 2) -1f else 1f
                path.reset()
                path.moveTo(x + sx * size * 0.24f, y + sy * size)
                path.quadTo(x + sx * size * 0.3f, y + sy * size * 0.3f, x + sx * size, y + sy * size * 0.24f)
                canvas.drawPath(path, stroke)
            }
        }
    }

    /** A glossy drop of drool: a thin stretched strand with a round bead at the end. */
    fun drool(canvas: Canvas, x: Float, y: Float, length: Float, dropR: Float, alpha: Float) {
        if (alpha <= 0.01f) return
        if (length > dp(1f)) {
            path.reset()
            path.moveTo(x - dropR * 0.45f, y)
            path.quadTo(x - dropR * 0.1f, y + length * 0.6f, x - dropR * 0.3f, y + length)
            path.lineTo(x + dropR * 0.3f, y + length)
            path.quadTo(x + dropR * 0.1f, y + length * 0.6f, x + dropR * 0.45f, y)
            path.close()
            fill.shader = LinearGradient(x, y, x, y + length, DROOL_TOP, DROOL, Shader.TileMode.CLAMP)
            fill.alpha = a255(alpha * 0.9f)
            canvas.drawPath(path, fill)
            fill.shader = null
        }
        if (dropR > dp(0.8f)) {
            val cy = y + length + dropR * 0.55f
            softGlow(canvas, x, cy, dropR * 2.2f, DROOL, alpha * 0.6f)
            AvatarShapes.drop(path, x, cy, dropR)
            fill.shader = RadialGradient(x - dropR * 0.25f, cy - dropR * 0.1f, dropR * 1.2f, intArrayOf(Color.WHITE, DROOL, DROOL_EDGE), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            fill.alpha = a255(alpha)
            canvas.drawPath(path, fill)
            fill.shader = null
            fill.color = Color.WHITE
            fill.alpha = a255(alpha * 0.95f)
            canvas.drawCircle(x - dropR * 0.25f, cy + dropR * 0.05f, dropR * 0.2f, fill)
        }
    }

    /** A small splash puddle of tears. */
    fun waterPuddle(canvas: Canvas, cx: Float, y: Float, halfW: Float, halfH: Float, alpha: Float) {
        if (halfW < dp(2f) || alpha <= 0.01f) return
        fill.shader = LinearGradient(cx, y - halfH, cx, y + halfH, STREAM_TOP, STREAM_BOTTOM, Shader.TileMode.CLAMP)
        fill.alpha = a255(alpha * 0.85f)
        canvas.drawOval(cx - halfW, y - halfH, cx + halfW, y + halfH, fill)
        fill.shader = null
        stroke.shader = null
        stroke.color = Color.WHITE
        stroke.alpha = a255(alpha * 0.6f)
        stroke.strokeWidth = dp(1.4f)
        canvas.drawArc(cx - halfW * 0.7f, y - halfH * 0.6f, cx + halfW * 0.7f, y + halfH * 0.6f, 200f, 60f, false, stroke)
    }

    /** A puffed-up cheek: a soft lighter bulge on the dark face. */
    fun cheekPuff(canvas: Canvas, x: Float, y: Float, r: Float, alpha: Float) {
        if (r <= 0f || alpha <= 0.01f) return
        fill.shader = RadialGradient(x - r * 0.25f, y - r * 0.3f, r, intArrayOf(ColorUtils.setAlphaComponent(CHEEK_LIGHT, a255(alpha * 0.7f)), ColorUtils.setAlphaComponent(CHEEK_LIGHT, a255(alpha * 0.3f)), Color.TRANSPARENT), floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = 255
        canvas.drawCircle(x, y, r, fill)
        fill.shader = null
        stroke.shader = null
        stroke.color = Color.WHITE
        stroke.alpha = a255(alpha * 0.65f)
        stroke.strokeWidth = dp(1.8f)
        canvas.drawArc(x - r * 0.6f, y - r * 0.6f, x + r * 0.6f, y + r * 0.6f, 200f, 60f, false, stroke)
    }

    /** Little tension strokes beside the head (awkward / flustered). */
    fun tensionMarks(canvas: Canvas, x: Float, y: Float, size: Float, angle: Float, alpha: Float) {
        if (size < dp(1f) || alpha <= 0.01f) return
        canvas.save()
        canvas.rotate(angle, x, y)
        stroke.shader = null
        stroke.color = LAVENDER
        stroke.alpha = a255(alpha)
        stroke.strokeWidth = dp(2.2f)
        for (k in -1..1) canvas.drawLine(x + k * size * 0.45f, y - size * 0.5f + abs1(k) * size * 0.15f, x + k * size * 0.45f, y + size * 0.5f - abs1(k) * size * 0.15f, stroke)
        canvas.restore()
    }

    private fun abs1(k: Int) = if (k < 0) -k else k

    /** A glossy, see-through sleep bubble (the anime "snot bubble"). */
    fun sleepBubble(canvas: Canvas, x: Float, y: Float, r: Float, alpha: Float) {
        if (r < dp(1f) || alpha <= 0.01f) return
        fill.shader = RadialGradient(x + r * 0.2f, y + r * 0.25f, r, intArrayOf(Color.argb(20, 180, 240, 255), Color.argb(60, 150, 220, 255), Color.argb(130, 190, 235, 255)), floatArrayOf(0f, 0.75f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a255(alpha)
        canvas.drawCircle(x, y, r, fill)
        fill.shader = null
        stroke.shader = null
        stroke.color = Color.rgb(200, 245, 255)
        stroke.alpha = a255(alpha * 0.9f)
        stroke.strokeWidth = dp(1.5f)
        canvas.drawCircle(x, y, r, stroke)
        stroke.color = Color.WHITE
        stroke.alpha = a255(alpha * 0.85f)
        stroke.strokeWidth = max(dp(1.5f), r * 0.12f)
        canvas.drawArc(x - r * 0.68f, y - r * 0.68f, x + r * 0.68f, y + r * 0.68f, 200f, 55f, false, stroke)
        fill.color = Color.WHITE
        fill.alpha = a255(alpha * 0.9f)
        canvas.drawCircle(x + r * 0.42f, y - r * 0.12f, max(dp(1f), r * 0.08f), fill)
    }

    /** A small hand-drawn "~" (mumbling, murmurs). */
    fun squiggle(canvas: Canvas, x: Float, y: Float, width: Float, alpha: Float, color: Int = LAVENDER) {
        if (width < dp(2f) || alpha <= 0.01f) return
        path.reset()
        for (k in 0..12) {
            val f = k / 12f
            val px = x - width / 2f + width * f
            val py = y + kotlin.math.sin(f * 2f * Math.PI.toFloat()) * width * 0.18f
            if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        stroke.shader = null
        stroke.color = color
        stroke.alpha = a255(alpha)
        stroke.strokeWidth = dp(2.2f)
        canvas.drawPath(path, stroke)
    }

    companion object {
        const val HAND_POINT = AvatarGloves.POINT
        const val HAND_FIST = AvatarGloves.FIST
        val GOLD = Color.rgb(255, 204, 92)
        val STEAM_TOP = Color.argb(255, 255, 255, 255)
        val STEAM_BOTTOM = Color.argb(255, 255, 196, 214)
        val ANGRY_STEAM_BOTTOM = Color.argb(255, 255, 150, 160)
        private val STREAM_TOP = Color.argb(200, 186, 240, 255)
        private val STREAM_BOTTOM = Color.rgb(56, 189, 248)
        private val ANGER = Color.rgb(255, 77, 109)
        private val ANGER_GLOW = Color.rgb(255, 40, 80)
        private val DROOL = Color.rgb(165, 243, 252)
        private val DROOL_TOP = Color.argb(170, 220, 250, 255)
        private val DROOL_EDGE = Color.rgb(56, 189, 248)
        private val CHEEK_LIGHT = Color.rgb(196, 160, 255)
        val CYAN = Color.rgb(103, 232, 249)
        val PINK = Color.rgb(249, 138, 212)
        val LAVENDER = Color.rgb(196, 181, 253)
        private val HEART_TOP = Color.rgb(255, 128, 205)
        private val HEART_BOTTOM = Color.rgb(236, 38, 132)
        private val QUESTION = Color.rgb(196, 170, 255)
        private val QUESTION_GLOW = Color.rgb(139, 92, 246)
        private val DROP_TOP = Color.rgb(207, 250, 254)
        private val DROP_BOTTOM = Color.rgb(56, 189, 248)
        private val PUFF_TOP = Color.argb(255, 224, 242, 254)
        private val PUFF_BOTTOM = Color.argb(255, 125, 211, 252)
        private val Z_COLOR = Color.rgb(224, 231, 255)
        private val Z_GLOW = Color.rgb(129, 140, 248)
        private val BURST_MAIN = Color.rgb(103, 232, 249)
        private val BURST_SIDE = Color.rgb(196, 181, 253)
        private val BUBBLE_FILL = Color.rgb(46, 38, 84)
        private val BUBBLE_FILL_LIGHT = Color.rgb(84, 70, 140)
        private val BUBBLE_RIM = Color.rgb(196, 181, 253)
    }
}
