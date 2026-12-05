package com.linguacall.app.avatar.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import com.linguacall.app.avatar.model.AvatarAccessory
import com.linguacall.app.avatar.model.AvatarItemCatalog as K
import com.linguacall.app.avatar.model.AvatarItemStyle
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
 * Head-slot accessories of the second batch: fox and bear ears and the flower crown
 * (hats live in [AvatarHatRenderer]).
 *
 * Same contract as the rest of [AvatarAccessoryRenderer]: canvas at the avatar
 * center, rotated by the head tilt; [drawBehind] runs before the core (so ear
 * bases disappear into the head), [drawFront] after the face.
 *
 * Motion:
 * - fox ears twitch, flick with the voice, perk while listening and fold back when sad;
 * - bear ears squash on hops and wiggle while talking;
 * - the flower crown sways, blooms with joy and closes a little when sad or asleep.
 */
internal class AvatarHeadwearRenderer(density: Float) : AccessoryPainter(density) {

    private val twitch = arrayOf(Spring(900f, 22f, 60f), Spring(900f, 22f, 60f))
    private val earFlop = arrayOf(Spring(70f, 5f, 40f), Spring(70f, 5f, 40f))
    private val bearSquash = Spring(170f, 8f, 0.35f)
    private val sway = Spring(60f, 4f, 30f)

    private var now = 0L
    private var amp = 0f
    private var sleep = 0f
    private var listen = 0f
    private var nextTwitchAt = 0L

    fun onExpression(expression: CallAvatarView.Expression, now: Long) {
        val flip = if (Random.nextBoolean()) 1f else -1f
        when (expression) {
            CallAvatarView.Expression.HAPPY, CallAvatarView.Expression.LAUGHING, CallAvatarView.Expression.EXCITED,
            CallAvatarView.Expression.HOLD_LAUGH, CallAvatarView.Expression.LOVE, CallAvatarView.Expression.GIGGLE -> {
                sway.kick(flip * 110f)
                bearSquash.kick(-2.2f)
            }
            CallAvatarView.Expression.SURPRISED -> {
                twitch[0].kick(450f); twitch[1].kick(450f)
                bearSquash.kick(-2.6f)
            }
            CallAvatarView.Expression.CURIOUS, CallAvatarView.Expression.THINKING, CallAvatarView.Expression.CONFUSED -> {
                twitch[if (flip > 0) 0 else 1].kick(500f)
            }
            else -> Unit
        }
    }

    fun step(m: AccessoryMotion, pose: AvatarPose) {
        now = m.now
        amp = m.amplitude
        sleep = m.sleep
        listen += ((if (m.mode == CallAvatarView.Mode.LISTENING) 1f else 0f) - listen) * min(1f, m.dt * 6f)
        if (now >= nextTwitchAt) {
            if (nextTwitchAt != 0L && m.sleep < 0.5f) twitch[Random.nextInt(2)].kick(520f)
            nextTwitchAt = now + Random.nextLong(3000, 7000)
        }
        val droop = max(0f, -pose[P.EARS])
        for (i in 0..1) {
            twitch[i].step(m.dt, 0f)
            earFlop[i].step(m.dt, SIDES[i] * m.bodyAcc * 16f - m.tiltAcc * 0.05f)
        }
        bearSquash.step(m.dt, m.bodyAcc * 0.9f)
        sway.step(m.dt, -m.tiltAcc * 0.08f)
    }

    /** Style of the worn item (color zones). */
    var itemStyle: AvatarItemStyle = AvatarItemStyle.DEFAULT

    fun drawBehind(canvas: Canvas, accessory: AvatarAccessory, pose: AvatarPose, u: Float, coreR: Float) {
        zones.bind(AvatarSlot.HEAD, accessory.name, itemStyle)
        when (accessory) {
            AvatarAccessory.FOX_EARS -> foxEars(canvas, pose, u, coreR)
            AvatarAccessory.BEAR_EARS -> bearEars(canvas, pose, u, coreR)
            AvatarAccessory.FLOWER_CROWN -> flowerCrown(canvas, pose, u, coreR, front = false)
            else -> Unit
        }
    }

    fun drawFront(canvas: Canvas, accessory: AvatarAccessory, pose: AvatarPose, u: Float, coreR: Float) {
        zones.bind(AvatarSlot.HEAD, accessory.name, itemStyle)
        when (accessory) {
            AvatarAccessory.FLOWER_CROWN -> flowerCrown(canvas, pose, u, coreR, front = true)
            else -> Unit
        }
    }

    // ============================================================= fox ears

    private fun foxEars(canvas: Canvas, pose: AvatarPose, u: Float, r: Float) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val ears = pose[P.EARS]
        val flick = amp * 3f * sin(now / 110f)
        for ((i, side) in SIDES.withIndex()) {
            val angle = side * (33f + max(0f, -ears) * 38f - max(0f, ears) * 6f - listen * 7f - twitch[i].x * 0.8f) + flick
            val grow = e * (1f + 0.08f * max(0f, ears) + 0.05f * listen)
            canvas.save()
            canvas.rotate(angle)
            canvas.translate(0f, -r * 0.8f)
            canvas.scale(side * grow, grow)
            val bw = u * 0.16f
            val h = u * 0.24f
            val tipX = bw * 0.1f + earFlop[i].x * 0.0022f * h * side
            path.reset()
            path.moveTo(-bw * 0.5f, dp(6f))
            path.cubicTo(-bw * 0.52f, -h * 0.42f, -bw * 0.18f, -h * 0.82f, tipX, -h)
            path.cubicTo(bw * 0.26f, -h * 0.8f, bw * 0.58f, -h * 0.4f, bw * 0.5f, dp(6f))
            path.close()
            fill.shader = LinearGradient(0f, dp(6f), 0f, -h, intArrayOf(k(FOX_BASE, K.MAIN), k(FOX_MID, K.MAIN), k(FOX_LIGHT, K.MAIN), k(FOX_TIP, K.TRIM), k(FOX_TIP, K.TRIM)), floatArrayOf(0f, 0.4f, 0.7f, 0.84f, 1f), Shader.TileMode.CLAMP)
            fill.alpha = a255(ea)
            canvas.drawPath(path, fill)
            fill.shader = null
            // lit outer rim
            path2.reset()
            path2.moveTo(bw * 0.5f, -h * 0.05f)
            path2.cubicTo(bw * 0.56f, -h * 0.4f, bw * 0.26f, -h * 0.78f, tipX, -h * 0.98f)
            stroke.shader = null
            stroke.color = k(FOX_RIM, K.MAIN)
            stroke.alpha = a255(ea * 0.7f)
            stroke.strokeWidth = dp(1.8f)
            canvas.drawPath(path2, stroke)

            // inner ear
            path2.reset()
            path2.moveTo(-bw * 0.32f, dp(2f))
            path2.cubicTo(-bw * 0.3f, -h * 0.36f, -bw * 0.1f, -h * 0.64f, tipX * 0.8f, -h * 0.76f)
            path2.cubicTo(bw * 0.16f, -h * 0.62f, bw * 0.34f, -h * 0.34f, bw * 0.32f, dp(2f))
            path2.close()
            fill.shader = LinearGradient(0f, -h * 0.76f, 0f, 0f, k(FOX_INNER_TOP, K.ACCENT), k(FOX_INNER_BASE, K.ACCENT), Shader.TileMode.CLAMP)
            fill.alpha = a255(ea)
            canvas.drawPath(path2, fill)
            fill.shader = null
            // fluffy tufts growing out of the ear
            for (k in 0..4) {
                val t = k / 4f
                val x0 = (-0.24f + 0.48f * t) * bw
                val sway = sin(now / 700f + k * 1.3f) * bw * 0.03f + amp * sin(now / 90f + k) * bw * 0.02f
                val len = h * (0.26f + 0.14f * sin(PI.toFloat() * t))
                cubicLine(x0, dp(4f), x0 * 0.9f, -len * 0.35f, x0 * 0.5f + sway, -len * 0.7f, x0 * 0.35f + sway * 1.6f + (t - 0.5f) * bw * 0.1f, -len, 12)
                taperOutline(path3, bw * 0.16f, dp(0.6f), pow = 0.9f, bulge = 0.2f)
                fill.color = k(FOX_FUR, K.ACCENT)
                fill.alpha = a255(ea * (0.8f + 0.2f * sin(PI.toFloat() * t)))
                canvas.drawPath(path3, fill)
            }
            canvas.restore()
        }
    }

    // ============================================================ bear ears

    private fun bearEars(canvas: Canvas, pose: AvatarPose, u: Float, r: Float) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val ears = pose[P.EARS]
        val talk = amp * 0.05f * sin(now / 85f)
        for ((i, side) in SIDES.withIndex()) {
            val angle = side * (44f + max(0f, -ears) * 18f - max(0f, ears) * 4f - listen * 4f + twitch[i].x * 0.18f)
            val sq = bearSquash.x
            canvas.save()
            canvas.rotate(angle)
            canvas.translate(0f, -r * 0.92f)
            canvas.scale(e * (1f - sq * 0.5f + talk), e * (1f + sq + (if (i == 0) talk else -talk)))
            val er = u * 0.092f
            val cy = -er * 0.62f
            fill.shader = RadialGradient(-er * 0.35f, cy - er * 0.45f, er * 1.5f, intArrayOf(k(BEAR_LIGHT, K.MAIN), k(BEAR_MID, K.MAIN), k(BEAR_DARK, K.MAIN)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            fill.alpha = a255(ea)
            canvas.drawCircle(0f, cy, er, fill)
            fill.shader = RadialGradient(0f, cy + er * 0.1f, er * 0.62f, intArrayOf(k(BEAR_INNER_LIGHT, K.ACCENT), k(BEAR_INNER, K.ACCENT)), floatArrayOf(0.2f, 1f), Shader.TileMode.CLAMP)
            canvas.drawCircle(0f, cy + er * 0.12f, er * 0.56f, fill)
            fill.shader = null
            stroke.shader = null
            stroke.color = k(BEAR_RIM, K.MAIN)
            stroke.alpha = a255(ea * 0.6f)
            stroke.strokeWidth = dp(1.8f)
            canvas.drawArc(-er * 0.86f, cy - er * 0.86f, er * 0.86f, cy + er * 0.86f, 200f, 90f, false, stroke)
            canvas.restore()
        }
    }

    // ========================================================= flower crown

    private fun flowerCrown(canvas: Canvas, pose: AvatarPose, u: Float, r: Float, front: Boolean) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val joy = max(max(pose[P.EARS], pose[P.GLOW_PINK]), pose[P.HEART]).coerceIn(0f, 1f)
        val droop = max(0f, -pose[P.EARS])
        val open = (1f - 0.3f * droop - 0.35f * sleep).coerceIn(0.5f, 1f)
        canvas.save()
        canvas.rotate(-5f + sway.x * 0.2f, 0f, -r * 0.7f)
        val cy = -r * 0.64f - (1f - e) * u * 0.08f
        val rx = r * 0.96f
        val ry = r * 0.17f
        // vine
        stroke.shader = null
        stroke.color = k(VINE, K.TRIM)
        stroke.alpha = a255(ea)
        stroke.strokeWidth = u * 0.014f
        if (front) canvas.drawArc(-rx, cy - ry, rx, cy + ry, -8f, 196f, false, stroke)
        else canvas.drawArc(-rx, cy - ry, rx, cy + ry, 180f, 180f, false, stroke)
        // leaves along the vine
        for (k in 0 until 24) {
            val deg = k * 15f + 7f
            val isFront = sin(Math.toRadians(deg.toDouble())) >= 0.0
            if (isFront != front) continue
            val a = Math.toRadians(deg.toDouble())
            val px = cos(a).toFloat() * rx
            val py = cy + sin(a).toFloat() * ry
            val depth = (sin(a).toFloat() + 1f) / 2f
            val tangent = Math.toDegrees(kotlin.math.atan2(cos(a) * ry, -sin(a) * rx)).toFloat()
            val flip = if (k % 2 == 0) 1f else -1f
            leaf(canvas, px, py, u * 0.055f * e * (0.7f + 0.3f * depth), tangent + flip * 55f + sin(now / 900f + k) * 6f, ea * (0.75f + 0.25f * depth))
        }
        // flowers, far ones first
        val order = if (front) FRONT_FLOWERS else BACK_FLOWERS
        for ((k, deg) in order.withIndex()) {
            val a = Math.toRadians(deg.toDouble())
            val depth = (sin(a).toFloat() + 1f) / 2f
            val px = cos(a).toFloat() * rx
            val py = cy + sin(a).toFloat() * ry
            val beat = 1f + 0.12f * joy * max(0f, sin(now / 170f + k)) + amp * 0.06f * sin(now / 95f + k * 2f)
            val size = u * FLOWER_SIZES[(k + if (front) 0 else 3) % FLOWER_SIZES.size] * e * (0.75f + 0.35f * depth) * beat * (1f + 0.1f * joy)
            val spin = sway.x * 0.8f + sin(now / 1500f + k * 1.7f) * 7f + deg
            val color = k(FLOWER_COLORS[(k + if (front) 0 else 2) % FLOWER_COLORS.size], K.MAIN)
            blossom(canvas, px, py, size, spin, open, color, ea * (0.8f + 0.2f * depth))
        }
        canvas.restore()
    }

    private fun leaf(canvas: Canvas, x: Float, y: Float, size: Float, angle: Float, alpha: Float) {
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(angle)
        path2.reset()
        path2.moveTo(0f, 0f)
        path2.quadTo(size * 0.45f, -size * 0.35f, 0f, -size)
        path2.quadTo(-size * 0.45f, -size * 0.35f, 0f, 0f)
        path2.close()
        fill.shader = LinearGradient(0f, 0f, 0f, -size, k(VINE, K.TRIM), k(LEAF_LIGHT, K.TRIM), Shader.TileMode.CLAMP)
        fill.alpha = a255(alpha)
        canvas.drawPath(path2, fill)
        fill.shader = null
        canvas.restore()
    }

    private fun blossom(canvas: Canvas, x: Float, y: Float, s: Float, spinDeg: Float, open: Float, color: Int, alpha: Float) {
        if (s < dp(1f)) return
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(spinDeg)
        val dist = s * 0.52f * open
        for (k in 0 until 5) {
            val a = Math.toRadians(k * 72.0 - 90.0)
            val px = cos(a).toFloat() * dist
            val py = sin(a).toFloat() * dist
            canvas.save()
            canvas.rotate(k * 72f, px, py)
            fill.shader = RadialGradient(0f, 0f, s * 1.05f, intArrayOf(Color.WHITE, color, color), floatArrayOf(0.1f, 0.55f, 1f), Shader.TileMode.CLAMP)
            fill.alpha = a255(alpha)
            canvas.drawOval(px - s * 0.4f, py - s * 0.5f, px + s * 0.4f, py + s * 0.5f, fill)
            canvas.restore()
        }
        fill.shader = null
        stroke.shader = null
        stroke.color = k(PETAL_LINE, K.MAIN)
        stroke.alpha = a255(alpha * 0.25f)
        stroke.strokeWidth = dp(1f)
        for (k in 0 until 5) {
            val a = Math.toRadians(k * 72.0 - 90.0)
            canvas.drawLine(cos(a).toFloat() * s * 0.2f, sin(a).toFloat() * s * 0.2f, cos(a).toFloat() * dist * 1.4f, sin(a).toFloat() * dist * 1.4f, stroke)
        }
        fill.shader = RadialGradient(-s * 0.08f, -s * 0.08f, s * 0.32f, k(CENTER_LIGHT, K.ACCENT), k(CENTER_DARK, K.ACCENT), Shader.TileMode.CLAMP)
        fill.alpha = a255(alpha)
        canvas.drawCircle(0f, 0f, s * 0.26f, fill)
        fill.shader = null
        canvas.restore()
    }

    internal companion object {
        val FOX_BASE = Color.rgb(196, 70, 24)
        val FOX_MID = Color.rgb(240, 120, 40)
        val FOX_LIGHT = Color.rgb(255, 170, 84)
        val FOX_TIP = Color.rgb(70, 34, 40)
        val FOX_RIM = Color.rgb(255, 210, 150)
        val FOX_INNER_TOP = Color.rgb(120, 46, 40)
        val FOX_INNER_BASE = Color.rgb(250, 150, 150)
        val FOX_FUR = Color.rgb(255, 244, 232)

        val BEAR_LIGHT = Color.rgb(212, 160, 116)
        val BEAR_MID = Color.rgb(156, 104, 68)
        val BEAR_DARK = Color.rgb(92, 58, 38)
        val BEAR_INNER = Color.rgb(226, 146, 136)
        val BEAR_INNER_LIGHT = Color.rgb(255, 204, 190)
        val BEAR_RIM = Color.rgb(255, 220, 180)

        val VINE = Color.rgb(34, 140, 84)
        val LEAF_LIGHT = Color.rgb(150, 240, 170)
        val PETAL_LINE = Color.rgb(120, 40, 90)
        val CENTER_LIGHT = Color.rgb(255, 240, 150)
        val CENTER_DARK = Color.rgb(240, 150, 30)
        val FLOWER_COLORS = intArrayOf(Color.rgb(255, 140, 190), Color.rgb(196, 170, 255), Color.rgb(255, 200, 120), Color.rgb(255, 170, 200), Color.rgb(140, 220, 255))
        val FLOWER_SIZES = floatArrayOf(0.056f, 0.044f, 0.062f, 0.046f, 0.052f, 0.04f, 0.058f)
        /** Angles on the wreath ellipse (degrees, 90 = nearest); far → near so near ones overlap. */
        val FRONT_FLOWERS = floatArrayOf(2f, 178f, 30f, 150f, 58f, 122f, 90f)
        val BACK_FLOWERS = floatArrayOf(215f, 325f, 250f, 290f)

    }
}
