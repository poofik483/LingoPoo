package com.linguacall.app.avatar.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import com.linguacall.app.avatar.model.AvatarItemCatalog as K
import com.linguacall.app.avatar.model.AvatarItemStyle
import com.linguacall.app.avatar.model.AvatarMask
import com.linguacall.app.avatar.model.AvatarSlot
import com.linguacall.app.avatar.ui.AvatarPose.Companion as P
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Masks — their own slot ([AvatarMask]), so they combine with hair, horns,
 * any other accessory and glasses.
 *
 * - The sleep mask rests on the forehead and slides down over the eyes when
 *   the avatar falls asleep.
 * - Face masks (classic pleated + Japanese-style fashion masks with a printed
 *   cat mouth, fang smile, bear snout, hearts, blushing "///" faces) wrap the
 *   lower half of the head and are clipped to its outline. Their prints are
 *   static — the mouth is covered, so it shows no expressions; only the fabric
 *   itself breathes gently and puffs with the voice while talking. Ear loops
 *   hug the head's edge and disappear behind it.
 *
 * Drawn right after the face and before eyewear.
 * Canvas: translated to the avatar center and rotated by the head tilt.
 */
internal class AvatarMaskRenderer(density: Float) : AccessoryPainter(density) {

    private val pop = Spring(110f, 8f, 0.3f)

    private val head = Path()
    private val body = Path()
    private val outline = Path()
    private val shade = Path()
    private var sleep = 0f

    fun onExpression(expression: CallAvatarView.Expression) {
        when (expression) {
            CallAvatarView.Expression.SURPRISED, CallAvatarView.Expression.EXCITED, CallAvatarView.Expression.LAUGHING,
            CallAvatarView.Expression.HAPPY, CallAvatarView.Expression.HOLD_LAUGH -> pop.kick(-1.1f)
            else -> Unit
        }
    }

    fun step(m: AccessoryMotion, pose: AvatarPose) {
        pop.step(m.dt, -m.bodyAcc * 2f)
        // fabric follows the voice smoothly (no per-syllable flapping)
        talkPuff += (m.amplitude - talkPuff) * min(1f, m.dt * 7f)
        sleep = m.sleep
    }

    private var talkPuff = 0f

    /** Style of the worn mask (color zones: fabric, straps, print). */
    var itemStyle: AvatarItemStyle = AvatarItemStyle.DEFAULT

    fun drawFace(
        canvas: Canvas, style: AvatarMask, pose: AvatarPose, u: Float, coreR: Float, now: Long,
        amplitude: Float, eyeOffX: Float, eyeOffY: Float, talkBob: Float
    ) {
        zones.bind(AvatarSlot.FACE, style.name, itemStyle)
        face.update(pose, u, eyeOffX, eyeOffY, talkBob, amplitude)
        val e = equip(now)
        val ea = equipAlpha(now)
        head.reset()
        head.addCircle(0f, 0f, coreR, Path.Direction.CW)
        canvas.save()
        if (style == AvatarMask.NONE) return
        if (style == AvatarMask.SLEEP) {
            canvas.scale(0.85f + 0.15f * e, 0.85f + 0.15f * e, face.x, face.eyeY)
            sleepMask(canvas, pose, u, coreR, now, ea)
        } else {
            canvas.translate(0f, (1f - e) * u * 0.05f)
            faceMask(canvas, style, pose, u, coreR, now, amplitude, ea)
        }
        canvas.restore()
    }

    // ------------------------------------------------------------- face probe

    /** The same eye / brow / mouth geometry [AvatarFaceRenderer] draws, recomputed from the pose. */
    private class Face {
        var x = 0f
        var eyeY = 0f
        var mouthX = 0f
        var mouthY = 0f
        var eyeBottom = 0f

        fun update(pose: AvatarPose, u: Float, eyeOffX: Float, eyeOffY: Float, talkBob: Float, amplitude: Float) {
            val lookX = pose[P.LOOK_X] * u + eyeOffX
            val lookY = pose[P.LOOK_Y] * u + eyeOffY
            val faceY = pose[P.FACE_Y] * u
            x = lookX
            eyeY = lookY + talkBob + faceY
            val eyeScale = pose[P.EYE_SCALE]
            val round = pose[P.EYE_ROUND].coerceIn(0f, 1f)
            eyeBottom = eyeY + u * (0.17f - amplitude * 0.02f) * eyeScale * (1f - round * 0.1f) / 2f
            mouthX = pose[P.MOUTH_X] * u + lookX * 0.35f
            mouthY = u * 0.158f + lookY * 0.35f + faceY + talkBob * 0.6f
        }
    }

    private val face = Face()

    /** Soft shadow of [body] on the head. */
    private fun faceShadow(canvas: Canvas, dx: Float, dy: Float, alpha: Float) {
        shade.set(body)
        shade.offset(dx, dy)
        shade.op(head, Path.Op.INTERSECT)
        fill.shader = null
        fill.color = Color.BLACK
        fill.alpha = a255(alpha)
        canvas.drawPath(shade, fill)
    }

    // ============================================================ face masks

    internal class Look(
        val pleated: Boolean,
        val top: Int, val bottom: Int, val fold: Int, val edge: Int, val loop: Int, val seam: Int
    )

    private fun lookFor(style: AvatarMask): Look = when (style) {
        AvatarMask.CAT -> LOOK_CAT
        AvatarMask.FANG -> LOOK_FANG
        AvatarMask.BEAR -> LOOK_BEAR
        AvatarMask.HEARTS -> LOOK_HEARTS
        AvatarMask.SHY_W -> LOOK_SHY_W
        else -> LOOK_MEDICAL
    }

    private fun faceMask(canvas: Canvas, style: AvatarMask, pose: AvatarPose, u: Float, coreR: Float, now: Long, amplitude: Float, ea: Float) {
        val look = lookFor(style)
        val breathe = sin(now / 1700f * 6.283f)
        // the only motion: a slow breath, and the fabric puffing out while talking
        val inflate = (talkPuff * 0.9f + 0.04f * breathe).coerceIn(-0.1f, 1f)

        val cx = face.mouthX * 0.7f + face.x * 0.2f
        // stays below the eyes even when they grow wide
        val top = max(face.mouthY - u * 0.046f, face.eyeBottom + u * 0.004f)
        val peak = (if (look.pleated) u * 0.022f else u * 0.042f) + max(0f, inflate) * u * 0.006f
        val cheek = 0f
        val hw = coreR * 1.1f
        val chinY = coreR * 1.2f

        // top edge (kept separately: it gets the binding / rim light)
        outline.reset()
        outline.moveTo(cx - hw, top + u * 0.034f - cheek)
        outline.cubicTo(cx - hw * 0.5f, top + u * 0.014f - cheek * 0.6f, cx - u * 0.07f, top - peak, cx, top - peak)
        outline.cubicTo(cx + u * 0.07f, top - peak, cx + hw * 0.5f, top + u * 0.014f - cheek * 0.6f, cx + hw, top + u * 0.034f - cheek)
        body.set(outline)
        body.lineTo(cx + hw, chinY)
        body.lineTo(cx - hw, chinY)
        body.close()
        body.op(head, Path.Op.INTERSECT)

        // ambient occlusion on the face right above the edge
        shade.set(body)
        shade.offset(0f, -dp(3.5f))
        shade.op(body, Path.Op.DIFFERENCE)
        shade.op(head, Path.Op.INTERSECT)
        fill.shader = null
        fill.color = Color.BLACK
        fill.alpha = a255(ea * 0.28f)
        canvas.drawPath(shade, fill)

        // base fabric
        fill.shader = LinearGradient(0f, top - peak, 0f, coreR, k(look.top, K.MAIN), k(look.bottom, K.MAIN), Shader.TileMode.CLAMP)
        fill.alpha = a255(ea)
        canvas.drawPath(body, fill)
        // wrapping round the head: darker towards the silhouette
        fill.shader = RadialGradient(cx * 0.5f - u * 0.02f, face.mouthY - u * 0.03f, coreR * 1.02f,
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(95, 10, 10, 40)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        canvas.drawPath(body, fill)
        // soft highlight where the fabric bulges over the mouth
        val hr = u * (0.13f + 0.05f * max(0f, inflate))
        fill.shader = RadialGradient(cx - u * 0.05f, top + u * 0.03f, hr,
            Color.argb((55 + 80 * max(0f, inflate)).toInt().coerceIn(0, 255), 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawPath(body, fill)
        fill.shader = null

        canvas.save()
        canvas.clipPath(body)
        if (look.pleated) pleats(canvas, look, cx, top, coreR, inflate, u, ea) else seam(canvas, look, cx, top - peak, coreR, inflate, u, ea)
        // prints are fixed to the mask (the mouth under it is hidden)
        val px = cx
        val py = top + u * 0.05f
        when (style) {
            AvatarMask.CAT -> catPrint(canvas, px, py, u, ea)
            AvatarMask.FANG -> fangPrint(canvas, px, py, u, ea)
            AvatarMask.BEAR -> bearPrint(canvas, px, py - u * 0.008f, u, ea)
            AvatarMask.HEARTS -> heartPrint(canvas, cx, top, u, ea)
            AvatarMask.SHY_W -> shyPrint(canvas, px, py, u, ea)
            else -> Unit
        }
        canvas.restore()

        // binding along the top edge + ear loops, all kept inside the head's outline
        canvas.save()
        canvas.clipPath(head)
        stroke.shader = null
        stroke.color = k(look.edge, K.TRIM)
        stroke.alpha = a255(ea * (if (look.pleated) 0.9f else 0.55f))
        stroke.strokeWidth = if (look.pleated) dp(3f) else dp(1.8f)
        canvas.drawPath(outline, stroke)
        if (look.pleated) {
            path2.reset()
            path2.moveTo(cx - u * 0.075f, top - peak * 0.55f)
            path2.quadTo(cx, top - peak * 1.45f, cx + u * 0.075f, top - peak * 0.55f)
            stroke.color = Color.WHITE
            stroke.alpha = a255(ea * 0.95f)
            stroke.strokeWidth = dp(2.4f)
            canvas.drawPath(path2, stroke)
        }
        for (side in SIDES) {
            // from the mask's upper corner up along the head's edge to "ear" level, then behind the head
            val y0 = top + u * 0.03f - cheek
            val x0 = side * sqrt(max(0f, coreR * coreR - y0 * y0))
            val y1 = face.eyeY * 0.4f - u * 0.01f
            val x1 = side * sqrt(max(0f, coreR * coreR - y1 * y1)) * 1.04f
            val midY = (y0 + y1) / 2f
            val midX = side * sqrt(max(0f, coreR * coreR - midY * midY)) * 0.9f
            path2.reset()
            path2.moveTo(x0 * 0.94f, y0 + u * 0.004f)
            path2.quadTo(midX, midY, x1, y1)
            stroke.color = Color.BLACK
            stroke.alpha = a255(ea * 0.22f)
            stroke.strokeWidth = dp(3f)
            canvas.drawPath(path2, stroke)
            stroke.color = k(look.loop, K.TRIM)
            stroke.alpha = a255(ea * 0.95f)
            stroke.strokeWidth = dp(1.7f)
            canvas.drawPath(path2, stroke)
        }
        canvas.restore()
    }

    private fun pleats(canvas: Canvas, look: Look, cx: Float, top: Float, coreR: Float, inflate: Float, u: Float, ea: Float) {
        val bottom = coreR * 0.95f
        for ((k, t) in PLEATS.withIndex()) {
            val y = top + (bottom - top) * t + (k - 1) * max(0f, inflate) * u * 0.014f
            val bend = u * 0.016f * (1f - abs(k - 1) * 0.25f) + max(0f, inflate) * u * 0.01f
            path2.reset()
            path2.moveTo(cx - coreR * 1.05f, y - u * 0.012f)
            path2.quadTo(cx, y + bend, cx + coreR * 1.05f, y - u * 0.012f)
            stroke.shader = null
            stroke.color = k(look.fold, K.MAIN)
            stroke.alpha = a255(ea * 0.16f)
            stroke.strokeWidth = dp(6f)
            canvas.drawPath(path2, stroke)
            stroke.alpha = a255(ea * 0.5f)
            stroke.strokeWidth = dp(1.3f)
            canvas.drawPath(path2, stroke)
            path2.offset(0f, dp(1.8f))
            stroke.color = Color.WHITE
            stroke.alpha = a255(ea * 0.7f)
            stroke.strokeWidth = dp(1.2f)
            canvas.drawPath(path2, stroke)
        }
    }

    private fun seam(canvas: Canvas, look: Look, cx: Float, topY: Float, coreR: Float, inflate: Float, u: Float, ea: Float) {
        path2.reset()
        path2.moveTo(cx, topY)
        path2.cubicTo(cx + u * 0.012f * (1f + max(0f, inflate)), topY + u * 0.08f, cx + u * 0.006f, coreR * 0.7f, cx, coreR * 1.02f)
        stroke.shader = null
        stroke.color = k(look.seam, K.MAIN)
        stroke.alpha = a255(ea * 0.35f)
        stroke.strokeWidth = dp(1.4f)
        canvas.drawPath(path2, stroke)
        path2.offset(-dp(1.6f), 0f)
        stroke.color = Color.WHITE
        stroke.alpha = a255(ea * 0.18f)
        stroke.strokeWidth = dp(1.2f)
        canvas.drawPath(path2, stroke)
    }

    // --------------------------------------------------------------- prints

    private fun ink(color: Int, a: Float, w: Float) {
        stroke.shader = null
        stroke.color = color
        stroke.alpha = a255(a)
        stroke.strokeWidth = w
    }

    private fun catPrint(canvas: Canvas, x: Float, y: Float, u: Float, ea: Float) {
        for (side in SIDES) {
            fill.shader = RadialGradient(x + side * u * 0.125f, y - u * 0.03f, u * 0.04f, Tone.alpha(k(Color.rgb(255, 140, 190), K.EXTRA), 0.59f * ea), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            fill.alpha = 255
            canvas.drawOval(x + side * u * 0.125f - u * 0.04f, y - u * 0.055f, x + side * u * 0.125f + u * 0.04f, y - u * 0.005f, fill)
        }
        fill.shader = null
        // whiskers
        ink(k(CAT_INK, K.ACCENT), ea * 0.8f, dp(1.6f))
        for (side in SIDES) {
            for (k in -1..1) {
                val wy = y - u * 0.012f + k * u * 0.018f
                canvas.drawLine(x + side * u * 0.085f, wy, x + side * u * 0.155f, wy + k * u * 0.012f - u * 0.003f, stroke)
            }
        }
        // nose
        path2.reset()
        path2.moveTo(x - u * 0.011f, y - u * 0.04f)
        path2.quadTo(x, y - u * 0.046f, x + u * 0.011f, y - u * 0.04f)
        path2.quadTo(x + u * 0.004f, y - u * 0.027f, x, y - u * 0.025f)
        path2.quadTo(x - u * 0.004f, y - u * 0.027f, x - u * 0.011f, y - u * 0.04f)
        path2.close()
        fill.color = k(CAT_NOSE, K.EXTRA)
        fill.alpha = a255(ea)
        canvas.drawPath(path2, fill)
        // ω
        val w = u * 0.032f
        val h = u * 0.022f
        path2.reset()
        path2.moveTo(x - w * 2f, y - h * 0.3f)
        path2.quadTo(x - w, y + h * 1.4f, x, y - h * 0.1f)
        path2.quadTo(x + w, y + h * 1.4f, x + w * 2f, y - h * 0.3f)
        path2.moveTo(x, y - u * 0.025f)
        path2.lineTo(x, y - h * 0.1f)
        ink(k(CAT_INK, K.ACCENT), ea, dp(2.2f))
        canvas.drawPath(path2, stroke)
    }

    private fun fangPrint(canvas: Canvas, x: Float, y: Float, u: Float, ea: Float) {
        val curve = u * 0.04f
        val w = u * 0.078f
        path2.reset()
        path2.moveTo(x - w, y - curve * 0.35f)
        path2.quadTo(x, y + curve, x + w, y - curve * 0.35f)
        ink(k(FANG_INK, K.ACCENT), ea, dp(2.6f))
        canvas.drawPath(path2, stroke)
        // little fang hanging off the smile
        val fx = x + w * 0.42f
        val t = 0.71f
        val fy = (1 - t) * (1 - t) * (y - curve * 0.35f) + 2 * t * (1 - t) * (y + curve) + t * t * (y - curve * 0.35f)
        path.reset()
        path.moveTo(fx - u * 0.011f, fy - u * 0.002f)
        path.lineTo(fx + u * 0.011f, fy - u * 0.004f)
        path.quadTo(fx + u * 0.004f, fy + u * 0.012f, fx - u * 0.002f, fy + u * 0.024f)
        path.close()
        fill.shader = null
        fill.color = k(FANG_INK, K.ACCENT)
        fill.alpha = a255(ea)
        canvas.drawPath(path, fill)
        AvatarShapes.sparkle(path, x - u * 0.13f, y - u * 0.04f, u * 0.016f)
        fill.color = k(FANG_ACCENT, K.ACCENT)
        fill.alpha = a255(ea * 0.9f)
        canvas.drawPath(path, fill)
    }

    private fun bearPrint(canvas: Canvas, x: Float, y: Float, u: Float, ea: Float) {
        fill.shader = RadialGradient(x, y - u * 0.01f, u * 0.09f, intArrayOf(k(BEAR_SNOUT, K.EXTRA), k(BEAR_SNOUT, K.EXTRA), k(Color.argb(0, 255, 236, 214), K.EXTRA)), floatArrayOf(0f, 0.72f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a255(ea)
        canvas.drawOval(x - u * 0.1f, y - u * 0.075f, x + u * 0.1f, y + u * 0.065f, fill)
        fill.shader = null
        fill.color = k(BEAR_BLUSH, K.COLOR_2)
        for (side in SIDES) {
            fill.alpha = a255(ea * 0.6f)
            canvas.drawOval(x + side * u * 0.15f - u * 0.028f, y - u * 0.035f, x + side * u * 0.15f + u * 0.028f, y - u * 0.012f, fill)
        }
        path2.reset()
        path2.moveTo(x - u * 0.026f, y - u * 0.042f)
        path2.quadTo(x, y - u * 0.056f, x + u * 0.026f, y - u * 0.042f)
        path2.quadTo(x + u * 0.024f, y - u * 0.02f, x, y - u * 0.012f)
        path2.quadTo(x - u * 0.024f, y - u * 0.02f, x - u * 0.026f, y - u * 0.042f)
        path2.close()
        fill.shader = LinearGradient(0f, y - u * 0.056f, 0f, y - u * 0.012f, k(BEAR_NOSE_LIGHT, K.ACCENT), k(BEAR_NOSE, K.ACCENT), Shader.TileMode.CLAMP)
        fill.alpha = a255(ea)
        canvas.drawPath(path2, fill)
        fill.shader = null
        fill.color = Color.WHITE
        fill.alpha = a255(ea * 0.8f)
        canvas.drawOval(x - u * 0.013f, y - u * 0.047f, x - u * 0.002f, y - u * 0.04f, fill)
        val h = u * 0.016f
        path2.reset()
        path2.moveTo(x, y - u * 0.013f)
        path2.lineTo(x, y + u * 0.004f)
        path2.moveTo(x - u * 0.034f, y - h * 0.2f)
        path2.quadTo(x - u * 0.017f, y + h * 1.5f, x, y + u * 0.004f)
        path2.quadTo(x + u * 0.017f, y + h * 1.5f, x + u * 0.034f, y - h * 0.2f)
        ink(k(BEAR_INK, K.ACCENT), ea, dp(2.2f))
        canvas.drawPath(path2, stroke)
    }

    private fun heartPrint(canvas: Canvas, cx: Float, top: Float, u: Float, ea: Float) {
        for (i in HEARTS.indices step 3) {
            AvatarShapes.heart(path2, cx + HEARTS[i] * u, top + HEARTS[i + 1] * u, HEARTS[i + 2] * u)
            fill.shader = null
            fill.color = if (i % 2 == 0) k(HEART_A, K.EXTRA) else k(HEART_B, K.ACCENT)
            fill.alpha = a255(ea * 0.92f)
            canvas.drawPath(path2, fill)
        }
    }

    /** Flustered print: red cheeks with "///" marks and a "w" mouth. */
    private fun shyPrint(canvas: Canvas, x: Float, y: Float, u: Float, ea: Float) {
        for (side in SIDES) {
            val bx = x + side * u * 0.12f
            val by = y - u * 0.025f
            fill.shader = RadialGradient(bx, by, u * 0.065f, intArrayOf(Tone.alpha(k(Color.rgb(255, 96, 130), K.ACCENT), 0.78f * ea), Tone.alpha(k(Color.rgb(255, 120, 150), K.ACCENT), 0.35f * ea), Color.TRANSPARENT), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            fill.alpha = 255
            canvas.drawOval(bx - u * 0.07f, by - u * 0.042f, bx + u * 0.07f, by + u * 0.042f, fill)
            fill.shader = null
            ink(k(SHY_HATCH, K.ACCENT), ea, dp(2.2f))
            for (k in -1..1) {
                val hx = bx + k * u * 0.022f
                canvas.drawLine(hx - u * 0.009f, by + u * 0.02f, hx + u * 0.009f, by - u * 0.02f, stroke)
            }
        }
        path2.reset()
        val w = u * 0.017f
        val h = u * 0.014f
        path2.moveTo(x - w * 2f, y - h)
        path2.quadTo(x - w * 1.55f, y + h * 1.1f, x - w, y + h)
        path2.quadTo(x - w * 0.45f, y + h * 0.9f, x, y - h * 0.35f)
        path2.quadTo(x + w * 0.45f, y + h * 0.9f, x + w, y + h)
        path2.quadTo(x + w * 1.55f, y + h * 1.1f, x + w * 2f, y - h)
        ink(k(SHY_INK, K.EXTRA), ea, dp(2.2f))
        canvas.drawPath(path2, stroke)
    }

    // ================================================================ sleep

    private fun sleepMask(canvas: Canvas, pose: AvatarPose, u: Float, coreR: Float, now: Long, ea: Float) {
        val slide = Ease.smooth(sleep)
        val fx = face.x * (0.6f + 0.4f * slide)
        val browRaise = max(0f, max(pose[P.BROW_L_Y], pose[P.BROW_R_Y])) * u
        val foreheadY = face.eyeY - u * 0.205f - browRaise * 0.8f + pop.x * u * 0.1f
        val cy = Ease.lerp(foreheadY, face.eyeY + u * 0.005f, slide)
        val h = u * Ease.lerp(0.055f, 0.1f, slide)
        val w = u * 0.265f

        body.reset()
        body.moveTo(fx, cy - h * 0.82f)
        body.cubicTo(fx + w * 0.3f, cy - h * 1.08f, fx + w * 0.78f, cy - h * 1.12f, fx + w * 0.96f, cy - h * 0.5f)
        body.cubicTo(fx + w * 1.08f, cy + h * 0.15f, fx + w * 0.92f, cy + h * 1.02f, fx + w * 0.55f, cy + h * 1.02f)
        body.cubicTo(fx + w * 0.3f, cy + h * 1.02f, fx + w * 0.18f, cy + h * 0.55f, fx, cy + h * 0.5f)
        body.cubicTo(fx - w * 0.18f, cy + h * 0.55f, fx - w * 0.3f, cy + h * 1.02f, fx - w * 0.55f, cy + h * 1.02f)
        body.cubicTo(fx - w * 0.92f, cy + h * 1.02f, fx - w * 1.08f, cy + h * 0.15f, fx - w * 0.96f, cy - h * 0.5f)
        body.cubicTo(fx - w * 0.78f, cy - h * 1.12f, fx - w * 0.3f, cy - h * 1.08f, fx, cy - h * 0.82f)
        body.close()
        head.reset()
        head.addCircle(0f, 0f, coreR * 1.02f, Path.Direction.CW)
        body.op(head, Path.Op.INTERSECT)

        // elastic strap around the head
        stroke.shader = null
        stroke.color = k(SLEEP_TRIM, K.TRIM)
        stroke.alpha = a255(ea)
        stroke.strokeWidth = h * 0.35f
        stroke.strokeCap = android.graphics.Paint.Cap.BUTT
        for (side in SIDES) {
            val edge = kotlin.math.sqrt(max(0f, coreR * coreR - cy * cy))
            if (edge > w * 0.8f + side * fx + dp(2f)) canvas.drawLine(fx + side * w * 0.8f, cy - h * 0.1f, side * edge, cy - h * 0.25f, stroke)
        }
        stroke.strokeCap = android.graphics.Paint.Cap.ROUND

        faceShadow(canvas, 0f, u * 0.012f, ea * 0.35f)
        fill.shader = LinearGradient(0f, cy - h, 0f, cy + h, k(SLEEP_TOP, K.MAIN), k(SLEEP_BOTTOM, K.MAIN), Shader.TileMode.CLAMP)
        fill.alpha = a255(ea)
        canvas.drawPath(body, fill)
        // satin sheen
        fill.shader = LinearGradient(fx - w, cy - h, fx + w * 0.2f, cy + h, intArrayOf(Color.TRANSPARENT, Color.argb(110, 255, 255, 255), Color.TRANSPARENT), floatArrayOf(0.25f, 0.45f, 0.65f), Shader.TileMode.CLAMP)
        canvas.drawPath(body, fill)
        fill.shader = null
        // ruffled trim
        stroke.color = k(SLEEP_TRIM, K.TRIM)
        stroke.alpha = a255(ea)
        stroke.strokeWidth = dp(3.4f)
        canvas.drawPath(body, stroke)
        stroke.color = Color.WHITE
        stroke.alpha = a255(ea * 0.5f)
        stroke.strokeWidth = dp(1f)
        canvas.drawPath(body, stroke)

        // embroidered sleepy eyes with lashes, and blush
        val es = h / (u * 0.1f)
        for (side in SIDES) {
            val ex = fx + side * u * 0.115f
            val ey = cy + h * 0.02f
            val ew = u * 0.05f
            path2.reset()
            path2.moveTo(ex - ew, ey - ew * 0.2f * es)
            path2.quadTo(ex, ey + ew * 0.75f * es, ex + ew, ey - ew * 0.2f * es)
            stroke.color = k(SLEEP_STITCH, K.ACCENT)
            stroke.alpha = a255(ea)
            stroke.strokeWidth = dp(2.4f)
            canvas.drawPath(path2, stroke)
            stroke.strokeWidth = dp(1.8f)
            for (k in -1..1) {
                val lx = ex + k * ew * 0.55f
                val ly = ey + ew * (0.46f - abs(k) * 0.14f) * es
                canvas.drawLine(lx, ly, lx + k * ew * 0.22f, ly + ew * 0.32f * es, stroke)
            }
            fill.color = k(SLEEP_BLUSH, K.EXTRA)
            fill.alpha = a255(ea * 0.8f)
            canvas.drawOval(ex + side * ew * 0.55f - ew * 0.38f, ey + ew * 0.9f * es - ew * 0.18f * es, ex + side * ew * 0.55f + ew * 0.38f, ey + ew * 0.9f * es + ew * 0.18f * es, fill)
        }
    }

    internal companion object {
        val PLEATS = floatArrayOf(0.26f, 0.48f, 0.7f)

        val LOOK_MEDICAL = Look(true, Color.rgb(250, 252, 255), Color.rgb(200, 220, 242), Color.rgb(96, 130, 180), Color.rgb(255, 255, 255), Color.rgb(250, 252, 255), 0)
        val LOOK_HEARTS = Look(true, Color.rgb(255, 222, 236), Color.rgb(242, 168, 204), Color.rgb(190, 80, 130), Color.rgb(255, 240, 247), Color.rgb(255, 240, 247), 0)
        val LOOK_CAT = Look(false, Color.rgb(255, 255, 255), Color.rgb(222, 218, 238), 0, Color.rgb(255, 255, 255), Color.rgb(250, 250, 255), Color.rgb(150, 140, 180))
        val LOOK_FANG = Look(false, Color.rgb(58, 56, 72), Color.rgb(20, 20, 28), 0, Color.rgb(170, 160, 220), Color.rgb(46, 44, 58), Color.rgb(0, 0, 0))
        val LOOK_BEAR = Look(false, Color.rgb(226, 186, 146), Color.rgb(176, 128, 92), 0, Color.rgb(255, 226, 190), Color.rgb(160, 112, 80), Color.rgb(110, 70, 44))

        val CAT_INK = Color.rgb(64, 44, 80)
        val CAT_NOSE = Color.rgb(255, 130, 176)
        val FANG_INK = Color.rgb(255, 255, 255)
        val FANG_ACCENT = Color.rgb(196, 181, 253)
        val BEAR_SNOUT = Color.rgb(255, 236, 214)
        val BEAR_NOSE = Color.rgb(70, 40, 26)
        val BEAR_NOSE_LIGHT = Color.rgb(120, 76, 50)
        val BEAR_INK = Color.rgb(84, 50, 32)
        val BEAR_BLUSH = Color.rgb(255, 150, 160)
        val LOOK_SHY_W = Look(false, Color.rgb(255, 255, 255), Color.rgb(220, 220, 236), 0, Color.rgb(255, 255, 255), Color.rgb(250, 250, 255), Color.rgb(150, 150, 180))
        val SHY_HATCH = Color.rgb(226, 34, 80)
        val SHY_INK = Color.rgb(84, 40, 70)
        const val PI_F = 3.1415927f
        val HEART_A = Color.rgb(255, 255, 255)
        val HEART_B = Color.rgb(236, 72, 153)
        /** Heart pattern: x offset from the mask center, y below its top edge, size (all in maxDim). */
        val HEARTS = floatArrayOf(
            -0.17f, 0.05f, 0.016f, -0.09f, 0.035f, 0.012f, 0.0f, 0.07f, 0.02f, 0.1f, 0.03f, 0.013f, 0.18f, 0.06f, 0.016f,
            -0.13f, 0.13f, 0.018f, -0.04f, 0.16f, 0.013f, 0.06f, 0.14f, 0.016f, 0.15f, 0.15f, 0.012f, -0.2f, 0.2f, 0.013f,
            0.0f, 0.22f, 0.016f, 0.2f, 0.22f, 0.014f
        )

        val SLEEP_TOP = Color.rgb(200, 186, 255)
        val SLEEP_BOTTOM = Color.rgb(140, 112, 232)
        val SLEEP_TRIM = Color.rgb(249, 168, 212)
        val SLEEP_STITCH = Color.rgb(60, 30, 120)
        val SLEEP_BLUSH = Color.rgb(249, 128, 196)
    }
}
