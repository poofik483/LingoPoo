package com.linguacall.app.avatar.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import com.linguacall.app.avatar.model.AvatarAccessory
import com.linguacall.app.avatar.model.AvatarItemCatalog as K
import com.linguacall.app.avatar.model.AvatarItemSpec
import com.linguacall.app.avatar.model.AvatarItemStyle
import com.linguacall.app.avatar.model.AvatarSlot
import com.linguacall.app.avatar.ui.AvatarPose.Companion as P
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Color helpers for items whose shades are derived from one editable color. */
internal object Tone {
    private val INK = Color.rgb(12, 8, 28)
    fun lighten(c: Int, t: Float): Int = ColorUtils.blendARGB(c, Color.WHITE, t.coerceIn(0f, 1f))
    fun darken(c: Int, t: Float): Int = ColorUtils.blendARGB(c, INK, t.coerceIn(0f, 1f))
    fun alpha(c: Int, a: Float): Int = ColorUtils.setAlphaComponent(c, (a.coerceIn(0f, 1f) * 255).toInt())
}

/**
 * Hats: knit hat with cat ears, bucket hat and ushanka. Colors and parts come from
 * [AvatarItemCatalog] through the worn [AvatarItemStyle], so every hat can be recolored piece by piece.
 *
 * Motion:
 * - the cat-ear hat's ears perk up with joy and fold when sad;
 * - the bucket hat's brim flaps on hops;
 * - the ushanka's ear flaps fly up with joy and swing, their ties dangle.
 *
 * Everything is drawn in front of the face (after the hair), so hats sit on the hairstyle.
 */
internal class AvatarHatRenderer(density: Float) : AccessoryPainter(density) {

    var style: AvatarItemStyle = AvatarItemStyle.DEFAULT

    private val wobble = Spring(110f, 6.5f, 22f)
    private val squash = Spring(160f, 8f, 0.25f)
    private val ears = arrayOf(Spring(80f, 5f, 50f), Spring(80f, 5f, 50f))
    private val flaps = arrayOf(Spring(45f, 3.2f, 70f), Spring(45f, 3.2f, 70f))
    private val ties = arrayOf(Spring(40f, 2.5f, 60f), Spring(40f, 2.5f, 60f))

    private var now = 0L
    private var amp = 0f
    private var joy = 0f
    private var droop = 0f

    private var specFor: AvatarAccessory? = null
    private var spec = AvatarItemSpec.EMPTY
    private var colorsFor: AvatarItemStyle? = null
    private var colors = IntArray(3)

    private val shade = Path()
    private val clip = Path()

    override fun onEquip(now: Long) {
        super.onEquip(now)
        wobble.reset(8f)
        flaps[0].reset(40f); flaps[1].reset(40f)
        ears[0].reset(-30f); ears[1].reset(-30f)
    }

    fun onExpression(expression: CallAvatarView.Expression, now: Long) {
        val flip = if (Random.nextBoolean()) 1f else -1f
        when (expression) {
            CallAvatarView.Expression.HAPPY, CallAvatarView.Expression.LAUGHING, CallAvatarView.Expression.EXCITED,
            CallAvatarView.Expression.HOLD_LAUGH, CallAvatarView.Expression.LOVE, CallAvatarView.Expression.GIGGLE -> {
                wobble.kick(flip * 80f); squash.kick(-1.6f)
                ears[0].kick(-260f); ears[1].kick(-260f)
                flaps[0].kick(320f); flaps[1].kick(320f)
            }
            CallAvatarView.Expression.SURPRISED -> {
                squash.kick(-2f); ears[0].kick(-320f); ears[1].kick(-320f)
                flaps[0].kick(260f); flaps[1].kick(260f)
            }
            CallAvatarView.Expression.ANGRY, CallAvatarView.Expression.FLUSTERED, CallAvatarView.Expression.ANNOYED -> {
                wobble.kick(flip * 140f)
            }
            else -> Unit
        }
    }

    fun step(m: AccessoryMotion, pose: AvatarPose) {
        now = m.now
        amp = m.amplitude
        droop = max(0f, -pose[P.EARS])
        joy = max(0f, pose[P.EARS])
        wobble.step(m.dt, -m.tiltAcc * 0.05f - m.bodyAcc * 4f)
        squash.step(m.dt, m.bodyAcc * 0.5f)
        for (i in 0..1) {
            ears[i].step(m.dt, -m.tiltAcc * 0.05f * SIDES[i], target = droop * 40f - joy * 6f)
            flaps[i].step(m.dt, m.bodyAcc * 20f + SIDES[i] * -m.tiltAcc * 0.08f, target = joy * 18f - droop * 4f)
            ties[i].step(m.dt, -m.tiltAcc * 0.12f + flaps[i].v * 0.3f * SIDES[i])
        }
    }

    fun drawFront(canvas: Canvas, accessory: AvatarAccessory, pose: AvatarPose, u: Float, r: Float) {
        if (specFor != accessory) {
            specFor = accessory
            spec = K.spec(AvatarSlot.HEAD, accessory.name)
            colorsFor = null
        }
        if (colorsFor !== style) {
            colorsFor = style
            colors = spec.resolve(style)
            if (colors.size < 3) colors = IntArray(3) { colors.getOrElse(it) { Color.WHITE } }
        }
        when (accessory) {
            AvatarAccessory.CAT_BEANIE -> catBeanie(canvas, u, r)
            AvatarAccessory.BUCKET_HAT -> bucket(canvas, u, r)
            AvatarAccessory.USHANKA -> ushanka(canvas, u, r)
            else -> Unit
        }
    }

    private fun a(ea: Float, k: Float = 1f) = a255(ea * k)

    /** Soft shadow the hat casts on the head (drawn clipped to the head circle). */
    private fun contactShadow(canvas: Canvas, shape: Path, r: Float, dy: Float, alpha: Float) {
        clip.reset()
        clip.addCircle(0f, 0f, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        shade.set(shape)
        shade.offset(0f, dy)
        fill.shader = null
        fill.color = Color.BLACK
        fill.alpha = a255(alpha)
        canvas.drawPath(shade, fill)
        canvas.restore()
    }

    /** A band hugging the head: between two sagging curves, rounded at the ends by a circle of radius [rr]. */
    private fun band(out: Path, top: Float, bottom: Float, sag: Float, rr: Float) {
        out.reset()
        out.moveTo(-rr * 1.3f, top - sag)
        out.quadTo(0f, top + sag * 1.4f, rr * 1.3f, top - sag)
        out.lineTo(rr * 1.3f, bottom - sag)
        out.quadTo(0f, bottom + sag * 1.4f, -rr * 1.3f, bottom - sag)
        out.close()
        clip.reset()
        clip.addCircle(0f, 0f, rr, Path.Direction.CW)
        out.op(clip, Path.Op.INTERSECT)
    }

    /** y of a band curve (as built by [band]) at x. */
    private fun bandY(x: Float, y: Float, sag: Float, rr: Float): Float {
        val t = (x + rr * 1.3f) / (rr * 2.6f)
        return y - sag + 2f * t * (1f - t) * sag * 2.4f
    }

    // ========================================================== cat beanie

    private fun catBeanie(canvas: Canvas, u: Float, r: Float) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val knit = colors[0]
        val rib = colors[1]
        val inner = colors[2]
        canvas.save()
        canvas.translate(0f, -(1f - e) * u * 0.12f)
        canvas.rotate(-3f + wobble.x * 0.4f, 0f, -r * 0.6f)
        canvas.scale(1f - squash.x * 0.25f, 1f + squash.x * 0.8f, 0f, -r * 0.5f)

        // one smooth silhouette: a knit dome hugging the head, a little slouchy on top, rounded at the bottom corners
        val shell = r * 1.06f
        val cornerY = -r * 0.5f
        val a0 = 180f + Math.toDegrees(kotlin.math.asin((-cornerY / shell).toDouble())).toFloat()
        val a1 = 540f - a0
        path.reset()
        val n = 44
        for (k in 0..n) {
            val ang = Math.toRadians((a0 + (a1 - a0) * k / n).toDouble())
            val up = max(0f, -sin(ang).toFloat())
            val rad = shell * (1f + 0.16f * up * up * up)
            val x = cos(ang).toFloat() * rad
            val y = sin(ang).toFloat() * rad
            if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val cx = cos(Math.toRadians(a1.toDouble())).toFloat() * shell
        val bottomY = -r * 0.43f
        path.quadTo(cx * 1.0f, bottomY + r * 0.01f, cx * 0.84f, bottomY)
        path.quadTo(0f, bottomY + r * 0.09f, -cx * 0.84f, bottomY)
        path.quadTo(-cx * 1.0f, bottomY + r * 0.01f, -cx, cornerY)
        path.close()

        // ears with rounded tips, their bases tucked under the dome
        if (style.shows(K.EARS)) {
            for ((i, side) in SIDES.withIndex()) {
                canvas.save()
                val ex = side * r * 0.56f
                val ey = -r * 1.02f
                canvas.rotate(side * (24f + ears[i].x * 0.6f), ex, ey)
                val bw = r * 0.52f
                val h = r * 0.5f * (1f + 0.08f * joy)
                roundEar(path2, ex, ey + r * 0.1f, bw, h + r * 0.1f, r * 0.09f)
                fill.shader = LinearGradient(ex, ey - h, ex, ey + r * 0.1f, Tone.lighten(knit, 0.2f), Tone.darken(knit, 0.12f), Shader.TileMode.CLAMP)
                fill.alpha = a(ea)
                canvas.drawPath(path2, fill)
                fill.shader = null
                stroke.shader = null
                stroke.color = Tone.darken(knit, 0.45f)
                stroke.alpha = a(ea, 0.3f)
                stroke.strokeWidth = dp(1.3f)
                canvas.drawPath(path2, stroke)
                roundEar(path3, ex, ey + r * 0.06f, bw * 0.5f, h * 0.78f, r * 0.06f)
                fill.shader = LinearGradient(ex, ey - h * 0.7f, ex, ey + r * 0.06f, inner, Tone.alpha(inner, 0.3f), Shader.TileMode.CLAMP)
                fill.alpha = a(ea)
                canvas.drawPath(path3, fill)
                fill.shader = null
                canvas.restore()
            }
        }

        contactShadow(canvas, path, r, r * 0.08f, ea * 0.28f)
        fill.shader = RadialGradient(-r * 0.35f, -r * 1.05f, r * 1.7f, intArrayOf(Tone.lighten(knit, 0.28f), knit, Tone.darken(knit, 0.26f)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a(ea)
        canvas.drawPath(path, fill)
        fill.shader = null

        // soft knit ribs running from the crown down the dome
        canvas.save()
        canvas.clipPath(path)
        stroke.shader = null
        stroke.color = Tone.darken(knit, 0.3f)
        stroke.alpha = a(ea, 0.2f)
        stroke.strokeWidth = dp(1.4f)
        for (k in -4..4) {
            if (k == 0) continue
            val bx = k * r * 0.24f
            path2.reset()
            path2.moveTo(bx * 0.25f, -r * 1.22f)
            path2.quadTo(bx * 1.08f, -r * 0.95f, bx, bottomY)
            canvas.drawPath(path2, stroke)
        }
        canvas.restore()

        if (style.shows(K.TRIM)) {
            // folded cuff: the lower part of the same silhouette, with a soft shadow under the fold
            val foldY = -r * 0.7f
            shade.reset()
            shade.moveTo(-r * 1.4f, foldY)
            shade.quadTo(0f, foldY + r * 0.16f, r * 1.4f, foldY)
            shade.lineTo(r * 1.4f, r * 0.2f)
            shade.lineTo(-r * 1.4f, r * 0.2f)
            shade.close()
            shade.op(path, Path.Op.INTERSECT)
            fill.shader = LinearGradient(0f, foldY, 0f, bottomY + r * 0.06f, intArrayOf(Tone.lighten(rib, 0.22f), rib, Tone.darken(rib, 0.18f)), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
            fill.alpha = a(ea)
            canvas.drawPath(shade, fill)
            fill.shader = null
            canvas.save()
            canvas.clipPath(shade)
            stroke.color = Tone.darken(rib, 0.3f)
            stroke.alpha = a(ea, 0.35f)
            stroke.strokeWidth = dp(1.4f)
            var xx = -r * 1.1f
            while (xx < r * 1.1f) {
                val t = (xx + r * 1.4f) / (r * 2.8f)
                val top = foldY + 4f * t * (1f - t) * r * 0.08f
                canvas.drawLine(xx, top + dp(2f), xx * 1.01f, bottomY + r * 0.1f, stroke)
                xx += r * 0.08f
            }
            canvas.restore()
            // the fold casts a soft shadow onto the dome
            path2.reset()
            path2.moveTo(-r * 1.1f, foldY - dp(1f))
            path2.quadTo(0f, foldY + r * 0.16f - dp(1f), r * 1.1f, foldY - dp(1f))
            canvas.save()
            canvas.clipPath(path)
            stroke.color = Tone.darken(knit, 0.5f)
            stroke.alpha = a(ea, 0.28f)
            stroke.strokeWidth = dp(3f)
            canvas.drawPath(path2, stroke)
            stroke.color = Tone.lighten(rib, 0.5f)
            stroke.alpha = a(ea, 0.5f)
            stroke.strokeWidth = dp(1.4f)
            path2.offset(0f, dp(2.5f))
            canvas.drawPath(path2, stroke)
            canvas.restore()
        }
        stroke.shader = null
        stroke.color = Tone.darken(knit, 0.45f)
        stroke.alpha = a(ea, 0.35f)
        stroke.strokeWidth = dp(1.3f)
        canvas.drawPath(path, stroke)

        if (style.shows(K.BADGE)) {
            // tiny embroidered cat face on the cuff
            val fx0 = r * 0.02f
            val fy0 = (-r * 0.62f + bottomY) / 2f + r * 0.04f
            val ink = Tone.darken(rib, 0.7f)
            fill.shader = null
            fill.color = ink
            fill.alpha = a(ea)
            val blink = if ((now % 3600L) < 140L) 0.25f else 1f
            for (side in SIDES) canvas.drawOval(fx0 + side * r * 0.09f - r * 0.022f, fy0 - r * 0.045f * blink, fx0 + side * r * 0.09f + r * 0.022f, fy0 + r * 0.02f * blink, fill)
            stroke.color = ink
            stroke.alpha = a(ea)
            stroke.strokeWidth = dp(1.5f)
            path2.reset()
            path2.moveTo(fx0 - r * 0.05f, fy0 + r * 0.04f)
            path2.quadTo(fx0 - r * 0.025f, fy0 + r * 0.075f, fx0, fy0 + r * 0.045f)
            path2.quadTo(fx0 + r * 0.025f, fy0 + r * 0.075f, fx0 + r * 0.05f, fy0 + r * 0.04f)
            canvas.drawPath(path2, stroke)
        }
        canvas.restore()
    }

    /** A soft triangular ear: base centered at (cx, baseY), slightly convex sides and a rounded tip of radius [round]. */
    private fun roundEar(out: Path, cx: Float, baseY: Float, bw: Float, h: Float, round: Float) {
        val tipY = baseY - h
        out.reset()
        out.moveTo(cx - bw * 0.5f, baseY)
        out.cubicTo(cx - bw * 0.46f, baseY - h * 0.45f, cx - round * 1.6f, tipY + round * 2.4f, cx - round, tipY + round * 0.9f)
        out.quadTo(cx, tipY - round * 0.5f, cx + round, tipY + round * 0.9f)
        out.cubicTo(cx + round * 1.6f, tipY + round * 2.4f, cx + bw * 0.46f, baseY - h * 0.45f, cx + bw * 0.5f, baseY)
        out.close()
    }

    // =========================================================== bucket hat

    private fun bucket(canvas: Canvas, u: Float, r: Float) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val cloth = colors[0]
        val ribbon = colors[1]
        val stitch = colors[2]
        canvas.save()
        canvas.translate(0f, -(1f - e) * u * 0.12f)
        canvas.rotate(-4f + wobble.x * 0.5f, 0f, -r * 0.6f)
        val flap = squash.x
        val brimY = -r * 0.74f
        val brx = r * 1.3f
        val bry = r * (0.27f + flap * 0.5f)
        val brimC = brimY + r * 0.07f

        // brim sloping down and out (underside dark, top lighter)
        path.reset()
        path.addOval(-brx, brimC - bry, brx, brimC + bry, Path.Direction.CW)
        contactShadow(canvas, path, r, r * 0.12f, ea * 0.35f)
        fill.shader = LinearGradient(0f, brimC - bry, 0f, brimC + bry, Tone.lighten(cloth, 0.1f), Tone.darken(cloth, 0.35f), Shader.TileMode.CLAMP)
        fill.alpha = a(ea)
        canvas.drawPath(path, fill)
        fill.shader = null
        stroke.shader = null
        stroke.color = Tone.darken(cloth, 0.5f)
        stroke.alpha = a(ea, 0.5f)
        stroke.strokeWidth = dp(1.3f)
        canvas.drawPath(path, stroke)
        if (style.shows(K.DECOR)) {
            stroke.color = stitch
            stroke.alpha = a(ea, 0.8f)
            stroke.strokeWidth = dp(1.2f)
            for (ring in 0..1) {
                val k = 0.9f - ring * 0.1f
                var ang = 10f
                while (ang < 170f) {
                    canvas.drawArc(-brx * k, brimC - bry * k, brx * k, brimC + bry * k, ang, 5f, false, stroke)
                    ang += 9f
                }
            }
        }

        // crown
        val topY = -r * 1.42f
        val baseHalf = r * 0.84f
        val topHalf = r * 0.62f
        path2.reset()
        path2.moveTo(-baseHalf, brimY)
        path2.cubicTo(-baseHalf * 0.98f, brimY - r * 0.3f, -topHalf * 1.08f, topY + r * 0.2f, -topHalf, topY + r * 0.1f)
        path2.cubicTo(-topHalf * 0.8f, topY - r * 0.06f, topHalf * 0.8f, topY - r * 0.06f, topHalf, topY + r * 0.1f)
        path2.cubicTo(topHalf * 1.08f, topY + r * 0.2f, baseHalf * 0.98f, brimY - r * 0.3f, baseHalf, brimY)
        path2.quadTo(0f, brimY + r * 0.16f, -baseHalf, brimY)
        path2.close()
        fill.shader = LinearGradient(-baseHalf, topY, baseHalf, brimY, intArrayOf(Tone.lighten(cloth, 0.3f), cloth, Tone.darken(cloth, 0.3f)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a(ea)
        canvas.drawPath(path2, fill)
        fill.shader = null
        stroke.color = Tone.darken(cloth, 0.5f)
        stroke.alpha = a(ea, 0.5f)
        stroke.strokeWidth = dp(1.3f)
        canvas.drawPath(path2, stroke)
        // top seam
        path3.reset()
        path3.moveTo(-topHalf * 0.98f, topY + r * 0.12f)
        path3.quadTo(0f, topY + r * 0.24f, topHalf * 0.98f, topY + r * 0.12f)
        canvas.drawPath(path3, stroke)
        if (style.shows(K.DECOR)) {
            stroke.color = stitch
            stroke.alpha = a(ea, 0.7f)
            stroke.strokeWidth = dp(1.1f)
            canvas.save()
            canvas.clipPath(path2)
            for (k in 1..3) {
                val yy = topY + r * 0.16f + k * r * 0.14f
                var xx = -r
                while (xx < r) {
                    val cy2 = yy + (1f - (xx / r).let { it * it }) * r * 0.08f
                    canvas.drawLine(xx, cy2, xx + r * 0.05f, cy2 + r * 0.004f, stroke)
                    xx += r * 0.09f
                }
            }
            canvas.restore()
        }
        // ribbon band around the crown base
        if (style.shows(K.BAND)) {
            shade.reset()
            shade.moveTo(-baseHalf * 1.2f, brimY - r * 0.2f)
            shade.quadTo(0f, brimY - r * 0.04f, baseHalf * 1.2f, brimY - r * 0.2f)
            shade.lineTo(baseHalf * 1.2f, brimY + r * 0.02f)
            shade.quadTo(0f, brimY + r * 0.2f, -baseHalf * 1.2f, brimY + r * 0.02f)
            shade.close()
            shade.op(path2, Path.Op.INTERSECT)
            fill.shader = LinearGradient(0f, brimY - r * 0.2f, 0f, brimY + r * 0.1f, Tone.lighten(ribbon, 0.2f), Tone.darken(ribbon, 0.25f), Shader.TileMode.CLAMP)
            fill.alpha = a(ea)
            canvas.drawPath(shade, fill)
            fill.shader = null
            // little bow on the side
            val bx = -baseHalf * 0.72f
            val by = brimY - r * 0.06f
            for (side in SIDES) {
                path3.reset()
                path3.moveTo(bx, by)
                path3.quadTo(bx + side * r * 0.14f, by - r * 0.14f, bx + side * r * 0.17f, by - r * 0.01f)
                path3.quadTo(bx + side * r * 0.13f, by + r * 0.1f, bx, by)
                path3.close()
                fill.color = Tone.lighten(ribbon, 0.1f)
                fill.alpha = a(ea)
                canvas.drawPath(path3, fill)
            }
            fill.color = Tone.darken(ribbon, 0.2f)
            canvas.drawCircle(bx, by, r * 0.035f, fill)
        }
        // front lip of the brim
        stroke.color = Color.WHITE
        stroke.alpha = a(ea, 0.25f)
        stroke.strokeWidth = dp(1.6f)
        canvas.drawArc(-brx * 0.97f, brimC - bry * 0.85f, brx * 0.97f, brimC + bry * 0.85f, 25f, 130f, false, stroke)
        canvas.restore()
    }

    // ============================================================== ushanka

    private val fx = FloatArray(160)
    private val fy = FloatArray(160)
    private var fn = 0

    private fun ptsReset() { fn = 0 }
    private fun pt(x: Float, y: Float) { if (fn < fx.size) { fx[fn] = x; fy[fn] = y; fn++ } }

    /** Closes the sampled polygon into [out] as a chain of soft rounded tufts bulging outwards by up to [bump]. */
    private fun fuzzOutline(out: Path, bump: Float, seed: Int) {
        out.reset()
        if (fn < 4) return
        if (fn % 2 == 1) fn--
        var area = 0f
        for (i in 0 until fn) {
            val j = (i + 1) % fn
            area += fx[i] * fy[j] - fx[j] * fy[i]
        }
        val dir = if (area > 0f) 1f else -1f
        out.moveTo(fx[0], fy[0])
        var i = 1
        while (i < fn) {
            val p = i - 1
            val n = (i + 1) % fn
            var nx = fy[n] - fy[p]
            var ny = -(fx[n] - fx[p])
            val l = sqrt(nx * nx + ny * ny).coerceAtLeast(1e-3f)
            nx = nx / l * dir
            ny = ny / l * dir
            val tuft = 0.65f + 0.35f * (((i * 7 + seed) % 5) / 4f)
            out.quadTo(fx[i] - nx * bump * tuft * 2f, fy[i] - ny * bump * tuft * 2f, fx[n], fy[n])
            i += 2
        }
        out.close()
    }

    /** Samples a polyline from (x0, y0) to (x1, y1) into the point buffer, [n] steps, skipping the first point. */
    private fun ptLine(x0: Float, y0: Float, x1: Float, y1: Float, n: Int, first: Boolean = false) {
        for (k in (if (first) 0 else 1)..n) {
            val t = k / n.toFloat()
            pt(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t)
        }
    }

    private fun ushanka(canvas: Canvas, u: Float, r: Float) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val fur = colors[0]
        val top = colors[1]
        val badge = colors[2]
        canvas.save()
        canvas.translate(0f, -(1f - e) * u * 0.12f)
        canvas.rotate(-3f + wobble.x * 0.4f, 0f, -r * 0.6f)
        canvas.scale(1f - squash.x * 0.2f, 1f + squash.x * 0.6f, 0f, -r * 0.5f)
        val bump = r * 0.035f
        val furLight = Tone.lighten(fur, 0.3f)
        val furDark = Tone.darken(fur, 0.35f)

        // ear flaps hanging at the sides, with ties
        if (style.shows(K.FLAPS)) {
            for ((i, side) in SIDES.withIndex()) {
                val hx = side * r * 1.0f
                val hy = -r * 0.6f
                canvas.save()
                canvas.rotate(-side * (4f + flaps[i].x), hx, hy)
                val fw = r * 0.34f
                val fh = r * 0.76f
                // tie
                val tx = hx
                val ty = hy + fh * 0.95f
                val tieA = Math.toRadians((ties[i].x * 0.6f).toDouble())
                val ex = tx - sin(tieA).toFloat() * r * 0.3f
                val ey = ty + cos(tieA).toFloat() * r * 0.34f
                path2.reset()
                path2.moveTo(tx, ty)
                path2.quadTo(tx - sin(tieA).toFloat() * r * 0.12f + side * r * 0.04f, ty + r * 0.18f, ex, ey)
                stroke.shader = null
                stroke.color = Tone.darken(top, 0.1f)
                stroke.alpha = a(ea)
                stroke.strokeWidth = dp(2.2f)
                canvas.drawPath(path2, stroke)
                fill.shader = null
                fill.color = Tone.lighten(top, 0.2f)
                fill.alpha = a(ea)
                canvas.drawCircle(ex, ey, r * 0.045f, fill)
                // flap: a rounded tongue of fur
                val l = hx - fw * 0.5f
                val rgt = hx + fw * 0.5f
                val bottomC = hy + fh - fw * 0.5f
                ptsReset()
                ptLine(l, hy, l, bottomC, 8, first = true)
                for (k in 1..12) {
                    val ang = PI.toFloat() * (1f - k / 12f)
                    pt(hx + cos(ang) * fw * 0.5f, bottomC + sin(ang) * fw * 0.5f)
                }
                ptLine(rgt, bottomC, rgt, hy, 8)
                ptLine(rgt, hy, l, hy, 5)
                fn-- // last point equals the first
                fuzzOutline(path2, bump, i * 3)
                fill.shader = LinearGradient(hx, hy, hx, hy + fh, fur, furDark, Shader.TileMode.CLAMP)
                fill.alpha = a(ea)
                canvas.drawPath(path2, fill)
                fill.shader = null
                stroke.color = Tone.darken(fur, 0.55f)
                stroke.alpha = a(ea, 0.3f)
                stroke.strokeWidth = dp(1.1f)
                canvas.drawPath(path2, stroke)
                furStrokes(canvas, hx - fw * 0.32f, hy + fh * 0.15f, fw * 0.64f, fh * 0.7f, fur, ea, 7)
                canvas.restore()
            }
        }

        // fur dome over the head
        val rr = r * 1.1f
        val bottomY = -r * 0.44f
        val sag = r * 0.1f
        ptsReset()
        val a0 = 180f + Math.toDegrees(kotlin.math.asin((-bottomY / rr).toDouble())).toFloat()
        val a1 = 540f - a0
        val arcN = 34
        for (k in 0..arcN) {
            val ang = Math.toRadians((a0 + (a1 - a0) * k / arcN).toDouble())
            val sy = sin(ang).toFloat()
            pt(cos(ang).toFloat() * rr, sy * rr * (if (sy < 0f) 1.12f else 1f))
        }
        val xr = fx[fn - 1]
        for (k in 1 until 16) {
            val t = k / 16f
            val xx = xr - xr * 2f * t
            pt(xx, bottomY - sag + 4f * t * (1f - t) * sag * 1.6f)
        }
        fuzzOutline(path, bump * 1.1f, 1)
        contactShadow(canvas, path, r, r * 0.08f, ea * 0.35f)
        fill.shader = RadialGradient(-r * 0.3f, -r * 1.05f, r * 1.5f, intArrayOf(furLight, fur, furDark), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a(ea)
        canvas.drawPath(path, fill)
        fill.shader = null
        stroke.color = Tone.darken(fur, 0.55f)
        stroke.alpha = a(ea, 0.3f)
        stroke.strokeWidth = dp(1.2f)
        canvas.drawPath(path, stroke)

        // small leather patch on the crown with a seam
        path2.reset()
        path2.addOval(-r * 0.42f, -r * 1.2f, r * 0.42f, -r * 1.0f, Path.Direction.CW)
        fill.shader = RadialGradient(-r * 0.12f, -r * 1.16f, r * 0.5f, Tone.lighten(top, 0.25f), Tone.darken(top, 0.25f), Shader.TileMode.CLAMP)
        fill.alpha = a(ea)
        canvas.drawPath(path2, fill)
        fill.shader = null
        stroke.color = Tone.darken(top, 0.5f)
        stroke.alpha = a(ea, 0.5f)
        stroke.strokeWidth = dp(1.2f)
        canvas.drawLine(0f, -r * 1.19f, 0f, -r * 1.01f, stroke)
        furStrokes(canvas, -rr * 0.75f, -r * 0.98f, rr * 1.5f, r * 0.2f, fur, ea, 12)

        // folded-up front: a lighter band of fur with a tufted top edge
        val foldTop = -r * 0.76f
        ptsReset()
        val bandHalf = sqrt(max(0f, rr * rr - foldTop * foldTop)) * 0.98f
        for (k in 0..16) {
            val t = k / 16f
            val xx = -bandHalf + bandHalf * 2f * t
            pt(xx, foldTop - sag * 0.6f + 4f * t * (1f - t) * sag * 1.4f)
        }
        val xBottom = sqrt(max(0f, rr * rr - bottomY * bottomY)) * 0.98f
        ptLine(bandHalf, fy[fn - 1], xBottom, bottomY - sag, 4)
        for (k in 1..16) {
            val t = k / 16f
            val xx = xBottom - xBottom * 2f * t
            pt(xx, bottomY - sag + 4f * t * (1f - t) * sag * 1.6f)
        }
        ptLine(-xBottom, bottomY - sag, -bandHalf, foldTop - sag * 0.6f, 4)
        fn--
        fuzzOutline(path2, bump, 5)
        fill.shader = LinearGradient(0f, foldTop - sag, 0f, bottomY + sag, intArrayOf(Tone.lighten(fur, 0.45f), Tone.lighten(fur, 0.15f), Tone.darken(fur, 0.2f)), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a(ea)
        canvas.drawPath(path2, fill)
        fill.shader = null
        stroke.color = Tone.darken(fur, 0.45f)
        stroke.alpha = a(ea, 0.35f)
        stroke.strokeWidth = dp(1.2f)
        canvas.drawPath(path2, stroke)
        furStrokes(canvas, -bandHalf * 0.85f, foldTop, bandHalf * 1.7f, (bottomY - foldTop) * 0.85f, fur, ea, 16)

        if (style.shows(K.BADGE)) {
            val bx = 0f
            val by = (foldTop + bottomY) / 2f + sag * 0.3f
            val br = r * 0.12f
            fill.shader = RadialGradient(bx - br * 0.3f, by - br * 0.3f, br * 1.4f, intArrayOf(Color.WHITE, Tone.lighten(badge, 0.3f), Tone.darken(badge, 0.25f)), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
            fill.alpha = a(ea)
            canvas.drawCircle(bx, by, br, fill)
            fill.shader = null
            stroke.color = Tone.darken(badge, 0.6f)
            stroke.alpha = a(ea)
            stroke.strokeWidth = dp(1.3f)
            for (k in 0 until 3) {
                val an = Math.toRadians(k * 60.0 + 90.0)
                val dx = cos(an).toFloat() * br * 0.62f
                val dy = sin(an).toFloat() * br * 0.62f
                canvas.drawLine(bx - dx, by - dy, bx + dx, by + dy, stroke)
            }
            val g = ((now % 4200L) / 600f)
            if (g < 1f) {
                val pop = sin(g * PI.toFloat())
                AvatarShapes.sparkle(path2, bx + br * 0.5f, by - br * 0.5f, br * 0.8f * pop)
                fill.color = Color.WHITE
                fill.alpha = a(ea, pop)
                canvas.drawPath(path2, fill)
            }
        }
        canvas.restore()
    }

    private fun furStrokes(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, fur: Int, ea: Float, count: Int) {
        stroke.shader = null
        for (i in 0 until count) {
            val fx = x + w * (((i * 37) % count) / count.toFloat())
            val fy = y + h * (((i * 17) % 7) / 7f)
            val dark = i % 3 == 0
            stroke.color = if (dark) Tone.darken(fur, 0.45f) else Tone.lighten(fur, 0.4f)
            stroke.alpha = a(ea, if (dark) 0.3f else 0.25f)
            stroke.strokeWidth = dp(1.2f)
            val lean = ((i * 11) % 5 - 2) * w * 0.006f
            canvas.drawLine(fx, fy, fx + lean, fy + h * 0.12f, stroke)
        }
    }
}
