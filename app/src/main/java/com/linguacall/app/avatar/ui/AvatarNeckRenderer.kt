package com.linguacall.app.avatar.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.linguacall.app.avatar.model.AvatarItemCatalog as K
import com.linguacall.app.avatar.model.AvatarItemSpec
import com.linguacall.app.avatar.model.AvatarItemStyle
import com.linguacall.app.avatar.model.AvatarNeck
import com.linguacall.app.avatar.model.AvatarSlot
import com.linguacall.app.avatar.ui.AvatarPose.Companion as P
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * The neck slot ([AvatarNeck]): a knit scarf wrapped up to the nose and a snood. Colors and parts come
 * from the worn [AvatarItemStyle] (see [com.linguacall.app.avatar.model.AvatarItemCatalog]).
 *
 * Motion: everything breathes with the body and puffs a little with the voice; the scarf's hanging end
 * swings on a spring kicked by hops and head tilts.
 *
 * Canvas contract: translated to the avatar center and tilted with the head, drawn after everything worn on
 * the face and head (a scarf goes over a hood's collar and over the mask).
 */
internal class AvatarNeckRenderer(density: Float) : AccessoryPainter(density) {

    var itemStyle: AvatarItemStyle = AvatarItemStyle.DEFAULT

    private val tail = Spring(38f, 2.6f, 70f)
    private val squash = Spring(160f, 8f, 0.25f)

    private var now = 0L
    private var amp = 0f
    private var sleep = 0f

    private var specFor: AvatarNeck? = null
    private var spec = AvatarItemSpec.EMPTY
    private var colorsFor: AvatarItemStyle? = null
    private var colors = IntArray(3)

    private val band = Path()
    private val clip = Path()
    private val oval = RectF()

    override fun onEquip(now: Long) {
        super.onEquip(now)
        tail.reset(28f)
    }

    fun onExpression(expression: CallAvatarView.Expression) {
        val flip = if (Random.nextBoolean()) 1f else -1f
        when (expression) {
            CallAvatarView.Expression.HAPPY, CallAvatarView.Expression.EXCITED, CallAvatarView.Expression.LAUGHING,
            CallAvatarView.Expression.HOLD_LAUGH, CallAvatarView.Expression.SURPRISED -> {
                tail.kick(flip * 160f); squash.kick(-1.2f)
            }
            CallAvatarView.Expression.ANGRY, CallAvatarView.Expression.FLUSTERED -> tail.kick(flip * 120f)
            else -> Unit
        }
    }

    fun step(m: AccessoryMotion, pose: AvatarPose) {
        now = m.now
        amp = m.amplitude
        sleep = m.sleep
        tail.step(m.dt, -m.tiltAcc * 0.1f + m.bodyAcc * 16f, target = 2f * sin(now / 1900f))
        squash.step(m.dt, m.bodyAcc * 0.4f)
    }

    fun draw(canvas: Canvas, neck: AvatarNeck, pose: AvatarPose, u: Float, r: Float) {
        if (neck == AvatarNeck.NONE) return
        if (specFor != neck) {
            specFor = neck
            spec = K.spec(AvatarSlot.NECK, neck.name)
            colorsFor = null
        }
        if (colorsFor !== itemStyle) {
            colorsFor = itemStyle
            colors = spec.resolve(itemStyle)
            if (colors.size < 3) colors = IntArray(3) { colors.getOrElse(it) { Color.WHITE } }
        }
        val e = equip(now)
        val ea = equipAlpha(now)
        val breath = sin(now % 3200 / 3200f * 2f * PI.toFloat())
        canvas.save()
        // slides up into place when put on, breathes, squashes on hops, follows the face down (hiding, melting)
        canvas.translate(0f, (1f - e) * r * 0.25f + pose[P.FACE_Y] * u * 0.5f)
        val sy = 1f + 0.012f * breath + squash.x * 0.5f
        canvas.scale(1f - squash.x * 0.2f, sy, 0f, r * 0.8f)
        when (neck) {
            AvatarNeck.SCARF -> scarf(canvas, r, ea)
            AvatarNeck.SNOOD -> snood(canvas, r, ea)
            AvatarNeck.NONE -> Unit
        }
        canvas.restore()
    }

    private fun a(ea: Float, k: Float = 1f) = a255(ea * k)

    /** Voice puff for the knitted pieces covering the mouth. */
    private fun talkPuff(): Float = amp * (0.6f + 0.4f * abs(sin(now / 95f)))

    /** A wrap around the lower head: between two curves bending up towards the sides, rounded ends. */
    private fun wrap(out: Path, halfW: Float, top: Float, topBend: Float, bottom: Float, bottomBend: Float, endBulge: Float) {
        out.reset()
        val n = 16
        for (k in 0..n) {
            val x = -halfW + 2f * halfW * k / n
            val f = x / halfW
            val y = top - topBend * f * f
            if (k == 0) out.moveTo(x, y) else out.lineTo(x, y)
        }
        out.quadTo(halfW + endBulge, (top - topBend + bottom - bottomBend) / 2f, halfW, bottom - bottomBend)
        for (k in n downTo 0) {
            val x = -halfW + 2f * halfW * k / n
            val f = x / halfW
            out.lineTo(x, bottom - bottomBend * f * f)
        }
        out.quadTo(-halfW - endBulge, (top - topBend + bottom - bottomBend) / 2f, -halfW, top - topBend)
        out.close()
    }

    /** Soft shade the piece casts onto the head just above it. */
    private fun occlusion(canvas: Canvas, shape: Path, r: Float, alpha: Float) {
        clip.reset()
        clip.addCircle(0f, 0f, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        path3.set(shape)
        path3.offset(0f, -r * 0.05f)
        fill.shader = null
        fill.color = Color.BLACK
        fill.alpha = a255(alpha)
        canvas.drawPath(path3, fill)
        canvas.restore()
    }

    // ================================================================= scarf

    private fun scarf(canvas: Canvas, r: Float, ea: Float) {
        val knit = colors[0]
        val stripe = colors[1]
        val puff = talkPuff()
        canvas.save()
        canvas.scale(1f + 0.025f * puff, 1f + 0.05f * puff, 0f, r * 0.75f)
        val halfW = r * 1.02f
        val top = r * 0.5f
        val bottom = r * 1.04f
        val mid = r * 0.78f

        // the hanging end, under the wrap
        if (itemStyle.shows(K.TAIL)) {
            canvas.save()
            canvas.rotate(10f + tail.x, r * 0.5f, r * 0.86f)
            val tw = r * 0.2f
            val tl = r * 0.92f
            path.reset()
            path.moveTo(r * 0.5f - tw, r * 0.8f)
            path.lineTo(r * 0.5f + tw, r * 0.8f)
            path.quadTo(r * 0.5f + tw * 1.12f, r * 0.8f + tl * 0.6f, r * 0.5f + tw * 1.2f, r * 0.8f + tl)
            path.lineTo(r * 0.5f - tw * 1.1f, r * 0.8f + tl)
            path.quadTo(r * 0.5f - tw * 1.05f, r * 0.8f + tl * 0.6f, r * 0.5f - tw, r * 0.8f)
            path.close()
            fill.shader = LinearGradient(r * 0.5f - tw, 0f, r * 0.5f + tw, 0f, Tone.lighten(knit, 0.1f), Tone.darken(knit, 0.28f), Shader.TileMode.CLAMP)
            fill.alpha = a(ea)
            canvas.drawPath(path, fill)
            fill.shader = null
            canvas.save()
            canvas.clipPath(path)
            stroke.shader = null
            stroke.color = Tone.darken(knit, 0.35f)
            stroke.alpha = a(ea, 0.28f)
            stroke.strokeWidth = dp(1.3f)
            var yy = r * 0.95f
            while (yy < r * 0.8f + tl) {
                canvas.drawLine(r * 0.5f - tw * 1.3f, yy, r * 0.5f + tw * 1.3f, yy + r * 0.03f, stroke)
                yy += r * 0.075f
            }
            if (itemStyle.showsOptional(K.STRIPES)) {
                fill.color = stripe
                fill.alpha = a(ea, 0.9f)
                canvas.drawRect(r * 0.5f - tw * 1.3f, r * 0.8f + tl * 0.62f, r * 0.5f + tw * 1.3f, r * 0.8f + tl * 0.72f, fill)
                canvas.drawRect(r * 0.5f - tw * 1.3f, r * 0.8f + tl * 0.78f, r * 0.5f + tw * 1.3f, r * 0.8f + tl * 0.84f, fill)
            }
            canvas.restore()
            stroke.color = Tone.darken(knit, 0.5f)
            stroke.alpha = a(ea, 0.45f)
            stroke.strokeWidth = dp(1.3f)
            canvas.drawPath(path, stroke)
            // fringe
            stroke.color = Tone.darken(knit, 0.15f)
            stroke.alpha = a(ea)
            stroke.strokeWidth = dp(2.2f)
            for (k in 0..5) {
                val fx = r * 0.5f - tw * 1.05f + k * tw * 2.25f / 5f
                val sway = sin(now / 300f + k) * r * 0.012f
                canvas.drawLine(fx, r * 0.8f + tl, fx + sway, r * 0.8f + tl + r * 0.1f, stroke)
            }
            canvas.restore()
        }

        wrap(band, halfW, top, r * 0.22f, bottom, r * 0.26f, r * 0.16f)
        occlusion(canvas, band, r, ea * 0.3f)
        fill.shader = LinearGradient(0f, top - r * 0.2f, 0f, bottom, intArrayOf(Tone.lighten(knit, 0.25f), knit, Tone.darken(knit, 0.3f)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a(ea)
        canvas.drawPath(band, fill)
        fill.shader = null

        canvas.save()
        canvas.clipPath(band)
        // two rolls of the wrap: a shadowed fold between them, knit ribs on each
        path2.reset()
        for (k in 0..16) {
            val x = -halfW * 1.1f + 2.2f * halfW * k / 16
            val f = x / halfW
            val y = mid - r * 0.24f * f * f
            if (k == 0) path2.moveTo(x, y) else path2.lineTo(x, y)
        }
        stroke.shader = null
        stroke.color = Tone.darken(knit, 0.5f)
        stroke.alpha = a(ea, 0.45f)
        stroke.strokeWidth = dp(3.2f)
        canvas.drawPath(path2, stroke)
        stroke.color = Tone.lighten(knit, 0.45f)
        stroke.alpha = a(ea, 0.55f)
        stroke.strokeWidth = dp(1.3f)
        path2.offset(0f, dp(2.6f))
        canvas.drawPath(path2, stroke)
        stroke.color = Tone.darken(knit, 0.3f)
        stroke.alpha = a(ea, 0.25f)
        stroke.strokeWidth = dp(1.3f)
        var x = -halfW
        while (x <= halfW) {
            val f = x / halfW
            val y0 = top - r * 0.22f * f * f
            val ym = mid - r * 0.24f * f * f
            val y1 = bottom - r * 0.26f * f * f
            val lean = f * r * 0.03f
            canvas.drawLine(x, y0 + dp(3f), x + lean, ym - dp(2f), stroke)
            canvas.drawLine(x + lean, ym + dp(4f), x + lean * 2f, y1 - dp(2f), stroke)
            x += r * 0.085f
        }
        if (itemStyle.showsOptional(K.STRIPES)) {
            stroke.color = stripe
            stroke.alpha = a(ea, 0.9f)
            stroke.strokeWidth = r * 0.05f
            for (level in floatArrayOf(0.62f, 0.91f)) {
                path2.reset()
                for (k in 0..16) {
                    val xx = -halfW * 1.1f + 2.2f * halfW * k / 16
                    val f = xx / halfW
                    val y = r * level - r * 0.24f * f * f
                    if (k == 0) path2.moveTo(xx, y) else path2.lineTo(xx, y)
                }
                canvas.drawPath(path2, stroke)
            }
        }
        canvas.restore()
        stroke.color = Tone.darken(knit, 0.5f)
        stroke.alpha = a(ea, 0.45f)
        stroke.strokeWidth = dp(1.3f)
        canvas.drawPath(band, stroke)

        // the knot where the end tucks in
        if (itemStyle.shows(K.TAIL)) {
            val kx = r * 0.5f
            val ky = r * 0.84f
            path.reset()
            path.addOval(kx - r * 0.19f, ky - r * 0.13f, kx + r * 0.19f, ky + r * 0.15f, Path.Direction.CW)
            fill.shader = RadialGradient(kx - r * 0.06f, ky - r * 0.07f, r * 0.24f, Tone.lighten(knit, 0.25f), Tone.darken(knit, 0.2f), Shader.TileMode.CLAMP)
            fill.alpha = a(ea)
            canvas.drawPath(path, fill)
            fill.shader = null
            stroke.color = Tone.darken(knit, 0.5f)
            stroke.alpha = a(ea, 0.45f)
            canvas.drawPath(path, stroke)
            stroke.alpha = a(ea, 0.3f)
            canvas.drawArc(kx - r * 0.12f, ky - r * 0.08f, kx + r * 0.12f, ky + r * 0.1f, 200f, 120f, false, stroke)
        }
        canvas.restore()
    }

    // ================================================================= snood

    private fun snood(canvas: Canvas, r: Float, ea: Float) {
        val knit = colors[0]
        val patch = colors[1]
        val puff = talkPuff()
        canvas.save()
        canvas.scale(1f + 0.02f * puff, 1f + 0.035f * puff, 0f, r * 0.9f)
        val halfW = r * 0.95f
        val top = r * 0.66f
        val bottom = r * 1.14f
        wrap(band, halfW, top, r * 0.2f, bottom, r * 0.22f, r * 0.12f)
        occlusion(canvas, band, r, ea * 0.3f)
        fill.shader = LinearGradient(0f, top - r * 0.2f, 0f, bottom, intArrayOf(Tone.lighten(knit, 0.3f), knit, Tone.darken(knit, 0.28f)), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a(ea)
        canvas.drawPath(band, fill)
        fill.shader = null

        canvas.save()
        canvas.clipPath(band)
        // vertical ribs bowing around the tube, a rolled edge at the top
        stroke.shader = null
        stroke.color = Tone.darken(knit, 0.32f)
        stroke.alpha = a(ea, 0.3f)
        stroke.strokeWidth = dp(1.6f)
        var x = -halfW
        while (x <= halfW) {
            val f = x / halfW
            val y0 = top - r * 0.2f * f * f + r * 0.1f
            val y1 = bottom - r * 0.22f * f * f
            path2.reset()
            path2.moveTo(x, y0)
            path2.quadTo(x * 1.06f, (y0 + y1) / 2f, x, y1)
            canvas.drawPath(path2, stroke)
            x += r * 0.1f
        }
        path2.reset()
        for (k in 0..16) {
            val xx = -halfW * 1.1f + 2.2f * halfW * k / 16
            val f = xx / halfW
            val y = top + r * 0.1f - r * 0.2f * f * f
            if (k == 0) path2.moveTo(xx, y) else path2.lineTo(xx, y)
        }
        stroke.color = Tone.darken(knit, 0.45f)
        stroke.alpha = a(ea, 0.4f)
        stroke.strokeWidth = dp(2.6f)
        canvas.drawPath(path2, stroke)
        stroke.color = Tone.lighten(knit, 0.5f)
        stroke.alpha = a(ea, 0.6f)
        stroke.strokeWidth = dp(1.2f)
        path2.offset(0f, -r * 0.05f)
        canvas.drawPath(path2, stroke)
        canvas.restore()
        stroke.color = Tone.darken(knit, 0.5f)
        stroke.alpha = a(ea, 0.4f)
        stroke.strokeWidth = dp(1.3f)
        canvas.drawPath(band, stroke)

        if (itemStyle.shows(K.BADGE)) {
            // a little cat patch, stitched on
            val px = r * 0.48f
            val py = r * 0.9f
            val s = r * 0.13f
            path.reset()
            path.addCircle(px, py, s, Path.Direction.CW)
            path2.reset()
            path2.moveTo(px - s * 0.95f, py - s * 0.2f)
            path2.lineTo(px - s * 0.78f, py - s * 1.25f)
            path2.lineTo(px - s * 0.2f, py - s * 0.85f)
            path2.close()
            path.op(path2, Path.Op.UNION)
            path2.reset()
            path2.moveTo(px + s * 0.95f, py - s * 0.2f)
            path2.lineTo(px + s * 0.78f, py - s * 1.25f)
            path2.lineTo(px + s * 0.2f, py - s * 0.85f)
            path2.close()
            path.op(path2, Path.Op.UNION)
            fill.shader = LinearGradient(px, py - s, px, py + s, Tone.lighten(patch, 0.15f), Tone.darken(patch, 0.15f), Shader.TileMode.CLAMP)
            fill.alpha = a(ea)
            canvas.drawPath(path, fill)
            fill.shader = null
            stroke.color = Tone.lighten(patch, 0.55f)
            stroke.alpha = a(ea, 0.8f)
            stroke.strokeWidth = dp(1f)
            canvas.drawPath(path, stroke)
            fill.color = Tone.lighten(patch, 0.75f)
            fill.alpha = a(ea)
            val blink = if ((now % 4100L) < 150L) 0.25f else 1f
            for (side in SIDES) canvas.drawOval(px + side * s * 0.38f - s * 0.13f, py - s * 0.18f * blink, px + side * s * 0.38f + s * 0.13f, py + s * 0.14f * blink, fill)
            stroke.color = Tone.lighten(patch, 0.75f)
            stroke.alpha = a(ea)
            stroke.strokeWidth = dp(1.1f)
            path2.reset()
            path2.moveTo(px - s * 0.25f, py + s * 0.38f)
            path2.quadTo(px - s * 0.12f, py + s * 0.55f, px, py + s * 0.4f)
            path2.quadTo(px + s * 0.12f, py + s * 0.55f, px + s * 0.25f, py + s * 0.38f)
            canvas.drawPath(path2, stroke)
        }
        canvas.restore()
    }

}
