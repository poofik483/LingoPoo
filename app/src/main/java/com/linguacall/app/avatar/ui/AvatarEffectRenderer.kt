package com.linguacall.app.avatar.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RadialGradient
import android.graphics.Shader
import com.linguacall.app.avatar.model.AvatarEffect
import com.linguacall.app.avatar.model.AvatarItemCatalog as K
import com.linguacall.app.avatar.model.AvatarItemSpec
import com.linguacall.app.avatar.model.AvatarItemStyle
import com.linguacall.app.avatar.model.AvatarSlot
import com.linguacall.app.avatar.ui.AvatarPose.Companion as P
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Particle effects around the avatar (the effect slot, except the sparkle orbit):
 *
 * - hearts float up from around the head — many more when in love / blushing / happy, a few when sad;
 * - snow drifts down and is blown sideways by head tilts;
 * - soap bubbles rise, wobble and pop; talking blows more of them;
 * - fireflies wander around the head and blink — slow and bright while the avatar sleeps;
 * - sakura petals fall, tumbling and flipping, blown by head tilts;
 * - music notes rise and sway — a steady stream while the avatar is speaking.
 *
 * Each particle lives either behind or in front of the avatar ([drawBack] / [drawFront]); the style can hide
 * either layer and recolor them. Positions are in maxDim units around the avatar center, untilted.
 */
internal class AvatarEffectRenderer(density: Float) : AccessoryPainter(density) {

    var style: AvatarItemStyle = AvatarItemStyle.DEFAULT

    private class Particle {
        var alive = false
        var x = 0f
        var y = 0f
        var vx = 0f
        var vy = 0f
        var age = 0f
        var life = 1f
        var size = 1f
        var rot = 0f
        var spin = 0f
        var front = true
        var seed = 0f
        var tone = 0
    }

    private val pool = Array(48) { Particle() }
    private var effect = AvatarEffect.NONE
    private var spawnAcc = 0f
    private var time = 0f
    private val wind = Spring(20f, 3f, 0.15f)

    private var now = 0L
    private var amp = 0f
    private var sleep = 0f
    private var joy = 0f
    private var love = 0f
    private var droop = 0f

    private var specFor: AvatarEffect? = null
    private var spec = AvatarItemSpec.EMPTY
    private var colorsFor: AvatarItemStyle? = null
    private var colors = IntArray(2)

    fun onEffectChanged(effect: AvatarEffect, now: Long) {
        this.effect = effect
        onEquip(now)
        for (p in pool) p.alive = false
        spawnAcc = 0f
        // start with some particles already in the air
        when (effect) {
            AvatarEffect.SNOW -> repeat(24) { spawn(prewarm = true) }
            AvatarEffect.PETALS -> repeat(14) { spawn(prewarm = true) }
            AvatarEffect.FIREFLIES -> repeat(FIREFLY_COUNT) { spawn(prewarm = true) }
            AvatarEffect.HEARTS, AvatarEffect.BUBBLES, AvatarEffect.NOTES -> repeat(3) { spawn(prewarm = true) }
            else -> Unit
        }
    }

    fun onExpression(expression: CallAvatarView.Expression) {
        when (expression) {
            CallAvatarView.Expression.LOVE, CallAvatarView.Expression.SHY_POKE -> if (effect == AvatarEffect.HEARTS) repeat(6) { spawn() }
            CallAvatarView.Expression.LAUGHING, CallAvatarView.Expression.EXCITED, CallAvatarView.Expression.HAPPY ->
                if (effect == AvatarEffect.BUBBLES || effect == AvatarEffect.HEARTS || effect == AvatarEffect.NOTES) repeat(3) { spawn() }
            CallAvatarView.Expression.SURPRISED -> wind.kick(if (Random.nextBoolean()) 0.4f else -0.4f)
            else -> Unit
        }
    }

    fun step(m: AccessoryMotion, pose: AvatarPose) {
        now = m.now
        amp = m.amplitude
        sleep = m.sleep
        joy = max(0f, pose[P.EARS])
        droop = max(0f, -pose[P.EARS])
        love = max(max(pose[P.GLOW_PINK], pose[P.HEART]), pose[P.BLUSH]).coerceIn(0f, 1f)
        wind.step(m.dt, -m.tiltAcc * 0.0006f)
        if (effect.kind != AvatarEffect.Kind.PARTICLES) return
        val dt = m.dt
        time += dt

        val rate = when (effect) {
            AvatarEffect.HEARTS -> (2.2f + 5f * love + 2f * joy + 2f * amp) * (1f - 0.8f * droop) * (1f - 0.7f * sleep)
            AvatarEffect.SNOW -> 8f
            AvatarEffect.BUBBLES -> (1.6f + 4f * amp + 1.5f * joy) * (1f - 0.6f * sleep)
            AvatarEffect.PETALS -> 2.6f + 1.5f * joy + 1.5f * amp
            AvatarEffect.NOTES -> (0.9f + 5.5f * amp + 1.2f * joy) * (1f - 0.85f * sleep)
            else -> 0f
        }
        spawnAcc += rate * dt
        while (spawnAcc >= 1f) {
            spawnAcc -= 1f
            spawn()
        }

        val slow = 1f - 0.55f * sleep
        for (p in pool) {
            if (!p.alive) continue
            p.age += dt
            if (p.age >= p.life) {
                p.alive = false
                continue
            }
            when (effect) {
                AvatarEffect.HEARTS -> {
                    p.x += (p.vx + sin(p.age * 3f + p.seed) * 0.03f) * dt
                    p.y += p.vy * dt * (0.8f + 0.4f * love)
                }
                AvatarEffect.SNOW, AvatarEffect.PETALS -> {
                    p.x += (p.vx + wind.x + sin(p.age * 1.3f + p.seed) * 0.025f) * dt
                    p.y += p.vy * dt
                    p.rot += p.spin * dt
                    if (p.y > 0.55f) p.alive = false
                }
                AvatarEffect.BUBBLES -> {
                    p.x += (p.vx + sin(p.age * 2.2f + p.seed) * 0.02f + wind.x * 0.5f) * dt
                    p.y += p.vy * dt
                }
                AvatarEffect.NOTES -> {
                    p.x += (p.vx + sin(p.age * 2.6f + p.seed) * 0.05f + wind.x * 0.4f) * dt
                    p.y += p.vy * dt
                    p.rot = sin(p.age * 3.2f + p.seed) * 16f
                }
                AvatarEffect.FIREFLIES -> {
                    p.age = p.age % 1000f
                    p.life = 1e9f
                    p.rot += dt * slow * (0.5f + amp)
                }
                else -> Unit
            }
        }
        if (effect == AvatarEffect.FIREFLIES && pool.count { it.alive } < FIREFLY_COUNT) spawn(prewarm = true)
    }

    private fun spawn(prewarm: Boolean = false) {
        val p = pool.firstOrNull { !it.alive } ?: return
        val rnd = Random
        p.alive = true
        p.age = 0f
        p.seed = rnd.nextFloat() * 10f
        p.front = rnd.nextFloat() < 0.6f
        p.tone = rnd.nextInt(2)
        p.rot = rnd.nextFloat() * 360f
        when (effect) {
            AvatarEffect.HEARTS -> {
                val side = if (rnd.nextBoolean()) 1f else -1f
                p.x = side * (0.14f + rnd.nextFloat() * 0.26f)
                p.y = 0.02f + rnd.nextFloat() * 0.2f
                p.vx = side * rnd.nextFloat() * 0.02f
                p.vy = -(0.09f + rnd.nextFloat() * 0.06f)
                p.life = 2f + rnd.nextFloat() * 0.8f
                p.size = 0.024f + rnd.nextFloat() * 0.02f
                p.rot = (rnd.nextFloat() - 0.5f) * 30f
                if (prewarm) p.age = rnd.nextFloat() * p.life * 0.6f
            }
            AvatarEffect.SNOW -> {
                p.x = -0.5f + rnd.nextFloat() * 1f
                p.y = if (prewarm) -0.5f + rnd.nextFloat() * 1f else -0.52f
                p.vx = (rnd.nextFloat() - 0.5f) * 0.02f
                p.size = 0.009f + rnd.nextFloat() * 0.02f
                p.vy = 0.05f + p.size * 2.5f
                p.life = 30f
                p.spin = (rnd.nextFloat() - 0.5f) * 90f
            }
            AvatarEffect.BUBBLES -> {
                p.x = (rnd.nextFloat() - 0.5f) * 0.7f
                p.y = 0.18f + rnd.nextFloat() * 0.18f
                p.vx = (rnd.nextFloat() - 0.5f) * 0.03f
                p.vy = -(0.05f + rnd.nextFloat() * 0.05f)
                p.life = 2.4f + rnd.nextFloat() * 1.8f
                p.size = 0.026f + rnd.nextFloat() * 0.034f
                if (prewarm) p.age = rnd.nextFloat() * p.life * 0.5f
            }
            AvatarEffect.FIREFLIES -> {
                p.life = 1e9f
                p.size = 0.016f + rnd.nextFloat() * 0.01f
                p.x = 0.2f + rnd.nextFloat() * 0.22f   // orbit radius
                p.y = rnd.nextFloat() * 6.28f          // orbit phase
                p.vx = 0.4f + rnd.nextFloat() * 0.6f   // blink speed
                p.vy = (rnd.nextFloat() - 0.5f) * 0.6f // orbit speed
                p.rot = rnd.nextFloat() * 10f
            }
            AvatarEffect.NOTES -> {
                val side = if (rnd.nextBoolean()) 1f else -1f
                p.x = side * (0.2f + rnd.nextFloat() * 0.22f)
                p.y = 0.06f + rnd.nextFloat() * 0.16f
                p.vx = side * (0.01f + rnd.nextFloat() * 0.03f)
                p.vy = -(0.1f + rnd.nextFloat() * 0.07f)
                p.life = 2.1f + rnd.nextFloat() * 0.9f
                p.size = 0.03f + rnd.nextFloat() * 0.018f
                p.spin = if (rnd.nextBoolean()) 1f else 0f   // eighth note or quarter note
                if (prewarm) p.age = rnd.nextFloat() * p.life * 0.6f
            }
            AvatarEffect.PETALS -> {
                p.x = -0.55f + rnd.nextFloat() * 0.95f
                p.y = if (prewarm) -0.5f + rnd.nextFloat() * 1f else -0.52f
                p.vx = 0.015f + rnd.nextFloat() * 0.02f
                p.vy = 0.055f + rnd.nextFloat() * 0.04f
                p.size = 0.016f + rnd.nextFloat() * 0.012f
                p.life = 30f
                p.spin = (rnd.nextFloat() - 0.5f) * 160f
            }
            else -> p.alive = false
        }
    }

    fun draw(canvas: Canvas, effect: AvatarEffect, pose: AvatarPose, u: Float, coreR: Float, front: Boolean) {
        if (effect != this.effect || effect.kind != AvatarEffect.Kind.PARTICLES) return
        if (!style.shows(if (front) K.FRONT else K.BACK)) return
        if (specFor != effect) {
            specFor = effect
            spec = K.spec(AvatarSlot.EFFECT, effect.name)
            colorsFor = null
        }
        if (colorsFor !== style) {
            colorsFor = style
            val c = spec.resolve(style)
            colors = IntArray(2) { c.getOrElse(it) { Color.WHITE } }
        }
        val ea = equipAlpha(now)
        canvas.save()
        canvas.rotate(-pose[P.TILT])
        for (p in pool) {
            if (!p.alive) continue
            if (effect != AvatarEffect.FIREFLIES && p.front != front) continue
            when (effect) {
                AvatarEffect.HEARTS -> heart(canvas, p, u, ea)
                AvatarEffect.SNOW -> flake(canvas, p, u, ea)
                AvatarEffect.BUBBLES -> bubble(canvas, p, u, ea)
                AvatarEffect.FIREFLIES -> firefly(canvas, p, u, coreR, ea, front)
                AvatarEffect.PETALS -> petal(canvas, p, u, ea)
                AvatarEffect.NOTES -> note(canvas, p, u, ea)
                else -> Unit
            }
        }
        canvas.restore()
    }

    private fun depthK(p: Particle) = if (p.front) 1f else 0.7f

    private fun lifeAlpha(p: Particle, fadeIn: Float, fadeOut: Float): Float {
        val a = min(1f, p.age / fadeIn)
        val b = min(1f, (p.life - p.age) / fadeOut)
        return max(0f, min(a, b))
    }

    // ---------------------------------------------------------------- hearts

    private fun heart(canvas: Canvas, p: Particle, u: Float, ea: Float) {
        val pop = Ease.outBack(min(1f, p.age / 0.35f), 2.5f)
        val s = p.size * u * pop * depthK(p)
        if (s < dp(1f)) return
        val alpha = lifeAlpha(p, 0.15f, p.life * 0.35f) * ea * (if (p.front) 1f else 0.6f)
        val x = p.x * u
        val y = p.y * u
        val c = colors[p.tone]
        canvas.save()
        canvas.rotate(p.rot + sin(p.age * 4f + p.seed) * 10f, x, y)
        glow(canvas, x, y, s * 2.2f, c, alpha * 0.6f)
        path.reset()
        path.moveTo(x, y + s * 0.9f)
        path.cubicTo(x - s * 1.35f, y + s * 0.05f, x - s * 0.9f, y - s * 1.05f, x, y - s * 0.38f)
        path.cubicTo(x + s * 0.9f, y - s * 1.05f, x + s * 1.35f, y + s * 0.05f, x, y + s * 0.9f)
        path.close()
        fill.shader = RadialGradient(x - s * 0.35f, y - s * 0.4f, s * 1.6f, intArrayOf(Tone.lighten(c, 0.55f), c, Tone.darken(c, 0.25f)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a255(alpha)
        canvas.drawPath(path, fill)
        fill.shader = null
        fill.color = Color.WHITE
        fill.alpha = a255(alpha * 0.8f)
        canvas.drawOval(x - s * 0.62f, y - s * 0.55f, x - s * 0.3f, y - s * 0.28f, fill)
        canvas.restore()
    }

    // ------------------------------------------------------------------ snow

    private fun flake(canvas: Canvas, p: Particle, u: Float, ea: Float) {
        val s = p.size * u * depthK(p)
        val x = p.x * u
        val y = p.y * u
        val edge = min(1f, (0.55f - p.y) / 0.12f)
        val alpha = min(1f, p.age / 0.6f) * edge * ea * (if (p.front) 1f else 0.55f)
        if (alpha <= 0.01f) return
        glow(canvas, x, y, s * 2.4f, colors[1], alpha * 0.5f)
        if (s < dp(3.5f)) {
            fill.shader = null
            fill.color = colors[0]
            fill.alpha = a255(alpha)
            canvas.drawCircle(x, y, max(dp(1f), s * 0.5f), fill)
            return
        }
        stroke.shader = null
        stroke.color = colors[0]
        stroke.alpha = a255(alpha)
        stroke.strokeWidth = max(dp(1f), s * 0.16f)
        for (k in 0 until 6) {
            val a = Math.toRadians((p.rot + k * 60f).toDouble())
            val dx = cos(a).toFloat()
            val dy = sin(a).toFloat()
            canvas.drawLine(x, y, x + dx * s, y + dy * s, stroke)
            // little branches
            val bx = x + dx * s * 0.55f
            val by = y + dy * s * 0.55f
            for (side in SIDES) {
                val b = Math.toRadians((p.rot + k * 60f + side * 40f).toDouble())
                canvas.drawLine(bx, by, bx + cos(b).toFloat() * s * 0.32f, by + sin(b).toFloat() * s * 0.32f, stroke)
            }
        }
    }

    // --------------------------------------------------------------- bubbles

    private fun bubble(canvas: Canvas, p: Particle, u: Float, ea: Float) {
        val grow = 0.6f + 0.4f * Ease.outCubic(min(1f, p.age / 0.5f))
        val r = p.size * u * grow * depthK(p) * (1f + 0.05f * sin(p.age * 9f + p.seed))
        val x = p.x * u
        val y = p.y * u
        val popT = (p.age - (p.life - 0.22f)) / 0.22f
        val baseA = min(1f, p.age / 0.3f) * ea * (if (p.front) 1f else 0.6f)
        if (popT > 0f) {
            // pop: a ring and a few droplets
            val k = popT.coerceIn(0f, 1f)
            stroke.shader = null
            stroke.color = colors[0]
            stroke.alpha = a255(baseA * (1f - k))
            stroke.strokeWidth = dp(1.4f)
            canvas.drawCircle(x, y, r * (1f + 0.6f * k), stroke)
            fill.shader = null
            fill.color = Color.WHITE
            fill.alpha = a255(baseA * (1f - k))
            for (d in 0 until 6) {
                val a = d * PI.toFloat() / 3f + p.seed
                canvas.drawCircle(x + cos(a) * r * (1f + k), y + sin(a) * r * (1f + k), dp(1.3f), fill)
            }
            return
        }
        fill.shader = RadialGradient(x, y, r, intArrayOf(Color.TRANSPARENT, Tone.alpha(colors[0], 0.1f), Tone.alpha(colors[1], 0.35f)), floatArrayOf(0f, 0.75f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a255(baseA)
        canvas.drawCircle(x, y, r, fill)
        fill.shader = null
        stroke.shader = null
        stroke.strokeWidth = max(dp(1f), r * 0.07f)
        val swirl = p.age * 60f + p.seed * 36f
        stroke.color = colors[0]
        stroke.alpha = a255(baseA * 0.8f)
        canvas.drawArc(x - r, y - r, x + r, y + r, swirl, 140f, false, stroke)
        stroke.color = colors[1]
        stroke.alpha = a255(baseA * 0.7f)
        canvas.drawArc(x - r, y - r, x + r, y + r, swirl + 160f, 120f, false, stroke)
        stroke.color = Color.WHITE
        stroke.alpha = a255(baseA * 0.85f)
        stroke.strokeWidth = max(dp(1f), r * 0.1f)
        canvas.drawArc(x - r * 0.72f, y - r * 0.72f, x + r * 0.72f, y + r * 0.72f, 200f, 50f, false, stroke)
        fill.color = Color.WHITE
        fill.alpha = a255(baseA)
        canvas.drawCircle(x + r * 0.38f, y - r * 0.42f, max(dp(1f), r * 0.1f), fill)
    }

    // ------------------------------------------------------------- fireflies

    private fun firefly(canvas: Canvas, p: Particle, u: Float, coreR: Float, ea: Float, front: Boolean) {
        val t = time * (0.35f + 0.25f * p.vx) * (1f - 0.5f * sleep) + p.y
        val orbit = p.x + 0.05f * sin(t * 1.7f + p.seed)
        val ang = t * (0.6f + p.vy) + p.rot
        val x = cos(ang) * orbit * u + sin(t * 2.3f + p.seed) * u * 0.04f
        val y = sin(ang) * orbit * u * 0.75f + cos(t * 1.9f + p.seed) * u * 0.05f - u * 0.02f
        // in front while passing the lower half of the loop
        val isFront = sin(ang) > -0.2f
        if (isFront != front) return
        val dist = kotlin.math.sqrt(x * x + y * y)
        if (!front && dist < coreR * 0.95f) return
        val blink = 0.5f + 0.5f * (0.5f + 0.5f * sin(time * (1.5f + p.vx * 2f) + p.seed * 3f)).let { it * it }
        val bright = (blink * (0.75f + 0.5f * sleep)).coerceIn(0f, 1f) * ea * min(1f, p.age / 0.8f + 0.3f)
        val s = p.size * u * (if (front) 1f else 0.8f)
        glow(canvas, x, y, s * 5f, colors[1], bright)
        glow(canvas, x, y, s * 2.2f, colors[0], bright)
        glow(canvas, x, y, s * 1.2f, colors[0], bright)
        fill.shader = null
        fill.color = Tone.lighten(colors[0], 0.6f)
        fill.alpha = a255(bright)
        canvas.drawCircle(x, y, s * 0.6f, fill)
    }

    // ---------------------------------------------------------------- petals

    private fun petal(canvas: Canvas, p: Particle, u: Float, ea: Float) {
        val s = p.size * u * depthK(p)
        val x = p.x * u
        val y = p.y * u
        val edge = min(1f, (0.55f - p.y) / 0.12f)
        val alpha = min(1f, p.age / 0.6f) * edge * ea * (if (p.front) 1f else 0.6f)
        if (alpha <= 0.01f) return
        val flip = cos(p.age * (2f + p.seed * 0.3f) + p.seed)
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(p.rot)
        canvas.scale(0.35f + 0.65f * kotlin.math.abs(flip), 1f)
        path.reset()
        path.moveTo(0f, s)
        path.cubicTo(-s * 0.9f, s * 0.5f, -s * 0.75f, -s * 0.7f, -s * 0.18f, -s)
        path.lineTo(0f, -s * 0.72f)
        path.lineTo(s * 0.18f, -s)
        path.cubicTo(s * 0.75f, -s * 0.7f, s * 0.9f, s * 0.5f, 0f, s)
        path.close()
        val c = if (flip > 0f) colors[0] else Tone.darken(colors[0], 0.12f)
        fill.shader = RadialGradient(0f, s * 0.7f, s * 1.8f, intArrayOf(colors[1], c, c), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a255(alpha)
        canvas.drawPath(path, fill)
        fill.shader = null
        canvas.restore()
    }

    // ----------------------------------------------------------- music notes

    /** A quarter or eighth note with a flag, tilting as it drifts up. */
    private fun note(canvas: Canvas, p: Particle, u: Float, ea: Float) {
        val pop = Ease.outBack(min(1f, p.age / 0.3f), 2.2f)
        val s = p.size * u * pop * depthK(p)
        if (s < dp(1.5f)) return
        val alpha = lifeAlpha(p, 0.16f, p.life * 0.4f) * ea * (if (p.front) 1f else 0.6f)
        if (alpha <= 0.01f) return
        val x = p.x * u
        val y = p.y * u
        val c = colors[p.tone]
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(p.rot)
        glow(canvas, 0f, 0f, s * 2f, c, alpha * 0.5f)
        val hw = s * 0.42f
        val hh = s * 0.3f
        fill.shader = null
        fill.color = c
        fill.alpha = a255(alpha)
        canvas.save()
        canvas.rotate(-22f, 0f, s * 0.42f)
        canvas.drawOval(-hw, s * 0.42f - hh, hw, s * 0.42f + hh, fill)
        canvas.restore()
        stroke.shader = null
        stroke.color = c
        stroke.alpha = a255(alpha)
        stroke.strokeWidth = max(dp(1.2f), s * 0.13f)
        canvas.drawLine(hw * 0.86f, s * 0.36f, hw * 0.86f, -s * 0.86f, stroke)
        if (p.spin > 0.5f) {
            // the flag of an eighth note
            path.reset()
            path.moveTo(hw * 0.86f, -s * 0.86f)
            path.quadTo(hw * 2.1f, -s * 0.62f, hw * 1.5f, -s * 0.06f)
            path.quadTo(hw * 1.9f, -s * 0.66f, hw * 0.86f, -s * 0.46f)
            path.close()
            fill.color = c
            canvas.drawPath(path, fill)
        } else {
            // the beam of a pair of quarter notes
            canvas.drawLine(hw * 0.86f, -s * 0.8f, hw * 2.2f, -s * 0.62f, stroke)
        }
        fill.color = Color.WHITE
        fill.alpha = a255(alpha * 0.7f)
        canvas.drawOval(-hw * 0.6f, s * 0.24f, -hw * 0.12f, s * 0.44f, fill)
        canvas.restore()
    }

    private companion object {
        const val FIREFLY_COUNT = 9
    }
}
