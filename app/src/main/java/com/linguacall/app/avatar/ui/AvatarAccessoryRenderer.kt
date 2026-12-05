package com.linguacall.app.avatar.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import com.linguacall.app.avatar.model.AvatarAccessory
import com.linguacall.app.avatar.model.AvatarEffect
import com.linguacall.app.avatar.model.AvatarHair
import com.linguacall.app.avatar.model.AvatarItemCatalog
import com.linguacall.app.avatar.model.AvatarItemCatalog as K
import com.linguacall.app.avatar.model.AvatarItemStyle
import com.linguacall.app.avatar.model.AvatarMask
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
 * Accessories, drawn as part of the avatar instead of stickers on top:
 *
 * - ears and horns are drawn BEHIND the core, so their bases disappear
 *   into the head and they appear to grow out of it;
 * - everything is anchored to the live core radius and lives inside the
 *   body transform, so it breathes, squashes, hops and tilts with it;
 * - each accessory has its own secondary motion and reacts to state
 *   (the bow beats when blushing, the crown wobbles and slips when sad,
 *   bunny ears flop on hops and droop when sad, the sprout sways and blooms,
 *   the beanie's pompom lags behind, the mustache curls up with a smile):
 *   the halo floats and lags behind hops and casts light on the head,
 *   horns/ears droop when sad and perk up when surprised or listening
 *   (ears also twitch now and then), headphone cups pulse and emit sound
 *   waves with the voice and let notes drift up while idle, the cap's
 *   tassel swings on a
 *   pendulum, sparkles orbit in 3D (passing behind and in front of the
 *   head) faster while talking.
 *
 * Canvas contract: translated to the avatar center; for [drawBehind]
 * and [drawFront] also rotated by the pose tilt; [drawFx] is untilted.
 */
internal class AvatarAccessoryRenderer(private val density: Float) {

    private fun dp(v: Float) = v * density

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val path2 = Path()
    private val oval = RectF()

    // --- state -----------------------------------------------------------------
    private var equipStart = Long.MIN_VALUE / 2
    private var listenPerk = 0f

    private val earTwitch = FloatArray(2)
    private val earTwitchVel = FloatArray(2)
    private var nextTwitchAt = 0L

    private var tasselAngle = 0f
    private var tasselVel = 0f
    private var lastTilt = 0f
    private var lastTiltVel = 0f

    private var haloLag = 0f
    private var haloLagVel = 0f
    private var lastBodyY = 0f
    private var lastBodyVel = 0f

    private var orbitPhase = 0f

    private var crownAngle = 0f
    private var crownVel = 0f

    private val bunnyBend = FloatArray(2)
    private val bunnyBendVel = FloatArray(2)
    private var sproutAngle = 0f
    private var sproutVel = 0f
    private var mustacheWiggle = 0f
    private var mustacheWiggleVel = 0f
    private val earXs = FloatArray(17)
    private val earYs = FloatArray(17)
    private val earAng = FloatArray(17)
    private var nextGlintAt = 0L
    private var glintStart = Long.MIN_VALUE / 2

    // accessory families that live in their own renderers
    /** Motion signals of this frame (after [step]) — also read by the hands. */
    internal val motion = AccessoryMotion()
    private val hair = AvatarHairRenderer(density)
    private val masks = AvatarMaskRenderer(density)
    private val horns = AvatarHornRenderer(density)
    private val headwear = AvatarHeadwearRenderer(density)
    private val hats = AvatarHatRenderer(density)
    private val caps = AvatarCapRenderer(density)
    private val effects = AvatarEffectRenderer(density)

    /** Styles of the worn items, set by the view every frame (colors / parts the renderers read). */
    var hairStyle: AvatarItemStyle
        get() = hair.itemStyle
        set(value) { hair.itemStyle = value }
    var headStyle: AvatarItemStyle
        get() = hats.style
        set(value) {
            hats.style = value
            caps.style = value
            horns.itemStyle = value
            headwear.itemStyle = value
        }
    var maskStyle: AvatarItemStyle = AvatarItemStyle.DEFAULT
        set(value) { field = value; masks.itemStyle = value }

    private val headZones = ZoneColors()
    private val faceZones = ZoneColors()
    private fun hk(c: Int, zone: String): Int = headZones.k(c, zone)
    private fun fk(c: Int, zone: String): Int = faceZones.k(c, zone)
    var effectStyle: AvatarItemStyle = AvatarItemStyle.DEFAULT
        set(value) { field = value; effects.style = value}

    fun onAccessoryChanged(accessory: AvatarAccessory, now: Long) {
        equipStart = now
        tasselAngle = 18f
        tasselVel = 0f
        haloLag = 0f
        haloLagVel = 0f
        nextGlintAt = now + 1200
        horns.onEquip(now)
        headwear.onEquip(now)
        hats.onEquip(now)
        caps.onEquip(now)
    }

    fun onExpression(expression: CallAvatarView.Expression, now: Long) {
        hair.onExpression(expression)
        masks.onExpression(expression)
        headwear.onExpression(expression, now)
        hats.onExpression(expression, now)
        caps.onExpression(expression)
        effects.onExpression(expression)
        when (expression) {
            CallAvatarView.Expression.HAPPY, CallAvatarView.Expression.EXCITED,
            CallAvatarView.Expression.LAUGHING, CallAvatarView.Expression.SURPRISED,
            CallAvatarView.Expression.HOLD_LAUGH -> {
                tasselVel += (if (Random.nextBoolean()) 1f else -1f) * 260f
                sproutVel += (if (Random.nextBoolean()) 1f else -1f) * 160f
                mustacheWiggleVel += 260f
            }
            CallAvatarView.Expression.NERD -> glintStart = now + 420
            CallAvatarView.Expression.CURIOUS -> glintStart = now + 150
            CallAvatarView.Expression.ANGRY, CallAvatarView.Expression.FLUSTERED -> { crownVel += 160f; bunnyBendVel[0] -= 300f; bunnyBendVel[1] += 300f }
            else -> Unit
        }
    }

    private fun equip(now: Long): Float = Ease.outBack(((now - equipStart) / 420f).coerceIn(0f, 1f), 2.2f)
    private fun equipAlpha(now: Long): Float = ((now - equipStart) / 160f).coerceIn(0f, 1f)

    fun step(dtMs: Float, now: Long, pose: AvatarPose, mode: CallAvatarView.Mode, amplitude: Float, sleep: Float) {
        val dt = (dtMs / 1000f).coerceIn(0.001f, 0.05f)

        listenPerk += ((if (mode == CallAvatarView.Mode.LISTENING) 1f else 0f) - listenPerk) * min(1f, dt * 6f)

        // ear twitch: a damped spring kicked at random moments
        if (now >= nextTwitchAt) {
            if (nextTwitchAt != 0L && sleep < 0.5f) {
                val side = Random.nextInt(2)
                earTwitchVel[side] += 520f
            }
            nextTwitchAt = now + Random.nextLong(3500, 7500)
        }
        for (i in 0..1) {
            val acc = -900f * earTwitch[i] - 22f * earTwitchVel[i]
            earTwitchVel[i] += acc * dt
            earTwitch[i] += earTwitchVel[i] * dt
        }

        // tassel pendulum (world angle, degrees) driven by head tilt acceleration
        val tilt = pose[P.TILT]
        val tiltVel = (tilt - lastTilt) / dt
        val tiltAcc = ((tiltVel - lastTiltVel) / dt).coerceIn(-6000f, 6000f)
        lastTilt = tilt
        lastTiltVel = tiltVel
        val breeze = 2.5f * sin(now / 1700f * 2f * PI.toFloat())
        val tAcc = -38f * (tasselAngle - breeze) - 2.2f * tasselVel - 1.6f * tiltAcc * 0.1f
        tasselVel += tAcc * dt
        tasselAngle = (tasselAngle + tasselVel * dt).coerceIn(-70f, 70f)

        // halo lag spring (fraction of maxDim) driven by vertical body acceleration
        val bodyY = pose[P.BODY_Y]
        val bodyVel = (bodyY - lastBodyY) / dt
        val bodyAcc = ((bodyVel - lastBodyVel) / dt).coerceIn(-40f, 40f)
        lastBodyY = bodyY
        lastBodyVel = bodyVel
        val hAcc = -160f * haloLag - 9f * haloLagVel - bodyAcc * 0.9f
        haloLagVel += hAcc * dt
        haloLag = (haloLag + haloLagVel * dt).coerceIn(-0.08f, 0.08f)

        orbitPhase = (orbitPhase + dt * (38f + 190f * amplitude) * (1f - 0.7f * sleep)) % 360f

        // crown wobble: kicked by hops and head tilts
        val cAcc = -130f * crownAngle - 7.5f * crownVel - bodyAcc * 9f - tiltAcc * 0.05f
        crownVel += cAcc * dt
        crownAngle = (crownAngle + crownVel * dt).coerceIn(-25f, 25f)

        // bunny ears: floppy tips kicked by hops (outward) and head tilts (same way)
        for (i in 0..1) {
            val side = if (i == 0) -1f else 1f
            val acc = -70f * bunnyBend[i] - 4.5f * bunnyBendVel[i] + bodyAcc * side * 22f - tiltAcc * 0.08f
            bunnyBendVel[i] += acc * dt
            bunnyBend[i] = (bunnyBend[i] + bunnyBendVel[i] * dt).coerceIn(-80f, 80f)
        }
        // sprout sway
        val sAcc = -60f * sproutAngle - 3.5f * sproutVel - tiltAcc * 0.12f
        sproutVel += sAcc * dt
        sproutAngle = (sproutAngle + sproutVel * dt).coerceIn(-50f, 50f)
        // mustache wiggle
        val mAcc = -300f * mustacheWiggle - 9f * mustacheWiggleVel
        mustacheWiggleVel += mAcc * dt
        mustacheWiggle = (mustacheWiggle + mustacheWiggleVel * dt).coerceIn(-25f, 25f)

        motion.dt = dt
        motion.now = now
        motion.tiltAcc = tiltAcc
        motion.bodyAcc = bodyAcc
        motion.amplitude = amplitude
        motion.sleep = sleep
        motion.mode = mode
        hair.step(motion, pose)
        masks.step(motion, pose)
        horns.step(motion, pose)
        headwear.step(motion, pose)
        hats.step(motion, pose)
        caps.step(motion, pose)
        effects.step(motion, pose)

        if (now >= nextGlintAt) {
            if (nextGlintAt != 0L) glintStart = now
            nextGlintAt = now + Random.nextLong(5000, 9000)
        }
    }

    // =============================================================== behind

    /** Set by the view every frame: ears, horns and the sprout grow a bit further out so they clear the hair volume. */
    var hairWorn = false

    fun drawBehind(canvas: Canvas, accessory: AvatarAccessory, pose: AvatarPose, u: Float, headR: Float, now: Long, amplitude: Float, mode: CallAvatarView.Mode) {
        bindHead(accessory)
        val coreR = if (hairWorn && !isHeadphones(accessory)) headR * 1.05f else headR
        if (accessory.group == AvatarAccessory.Group.HORNS && accessory != AvatarAccessory.HORNS) {
            horns.drawBehind(canvas, accessory, pose, u, coreR, now, amplitude)
            return
        }
        when (accessory) {
            AvatarAccessory.HORNS -> drawHorns(canvas, pose, u, coreR, now, amplitude)
            AvatarAccessory.BUNNY_EARS -> drawBunnyEars(canvas, pose, u, coreR, now)
            AvatarAccessory.SPROUT -> drawSprout(canvas, pose, u, coreR, now)
            AvatarAccessory.CAT_EARS -> drawCatEars(canvas, pose, u, coreR, now, amplitude)
            AvatarAccessory.HEADPHONES -> drawHeadband(canvas, u, coreR, now)
            AvatarAccessory.CAT_HEADPHONES -> {
                drawHeadband(canvas, u, coreR, now)
                drawBandEars(canvas, pose, u, coreR, now, amplitude)
            }
            AvatarAccessory.FOX_EARS, AvatarAccessory.BEAR_EARS, AvatarAccessory.FLOWER_CROWN -> headwear.drawBehind(canvas, accessory, pose, u, coreR)
            else -> Unit
        }
    }

    // ============================================================ other slots

    private var faceEquipStart = Long.MIN_VALUE / 2
    private var effectEquipStart = Long.MIN_VALUE / 2

    fun onHairChanged(now: Long) = hair.onEquip(now)

    fun onMaskChanged(now: Long) {
        masks.onEquip(now)
        faceEquipStart = now
    }

    fun onEffectChanged(effect: AvatarEffect, now: Long) {
        effectEquipStart = now
        effects.onEffectChanged(effect, now)
    }

    /** Hair hanging behind the head (drawn before the core and before ears/horns). */
    fun drawHairBehind(canvas: Canvas, style: AvatarHair, accessory: AvatarAccessory, pose: AvatarPose, u: Float, coreR: Float, now: Long, amplitude: Float) {
        // a bun can't stick out of a hat
        val coversTop = coversTop(accessory)
        if (style != AvatarHair.NONE) hair.drawBehind(canvas, style, pose, u, coreR, now, amplitude, coversTop, coversTop)
    }

    private fun coversTop(accessory: AvatarAccessory) = when (accessory) {
        AvatarAccessory.GRAD_CAP, AvatarAccessory.CAT_BEANIE, AvatarAccessory.BUCKET_HAT, AvatarAccessory.USHANKA,
        AvatarAccessory.WINTER_HAT, AvatarAccessory.BERET, AvatarAccessory.WITCH_HAT, AvatarAccessory.BUNNY_CAP -> true
        else -> false
    }

    private fun isHeadphones(accessory: AvatarAccessory) = accessory == AvatarAccessory.HEADPHONES || accessory == AvatarAccessory.CAT_HEADPHONES

    // the cat headphones are the headphones in their own default colors (the user's picks still win)
    private var catStyleFor: AvatarItemStyle? = null
    private var catStyle = AvatarItemStyle.DEFAULT

    private fun bindHead(accessory: AvatarAccessory) {
        if (accessory == AvatarAccessory.CAT_HEADPHONES) {
            if (catStyleFor !== headStyle) {
                catStyleFor = headStyle
                catStyle = headStyle.copy(colors = CAT_PHONES_DEFAULTS + headStyle.colors)
            }
            headZones.bind(AvatarSlot.HEAD, AvatarAccessory.HEADPHONES.name, catStyle)
        } else {
            headZones.bind(AvatarSlot.HEAD, accessory.name, headStyle)
        }
    }

    /** Hair lying on the head: drawn before the face, so eyes and brows stay visible over the bangs (anime-style). */
    fun drawHairFront(canvas: Canvas, style: AvatarHair, accessory: AvatarAccessory, pose: AvatarPose, u: Float, coreR: Float, now: Long, amplitude: Float) {
        val hidesAhoge = coversTop(accessory)
        if (style != AvatarHair.NONE) hair.drawFront(canvas, style, pose, u, coreR, now, amplitude, hidesAhoge)
    }

    /** The face slot (masks or the mustache): drawn right after the face, below any eyewear. */
    fun drawMask(
        canvas: Canvas, mask: AvatarMask, pose: AvatarPose, u: Float, coreR: Float, now: Long,
        amplitude: Float, eyeOffX: Float, eyeOffY: Float, talkBob: Float
    ) {
        faceZones.bind(AvatarSlot.FACE, mask.name, maskStyle)
        when (mask) {
            AvatarMask.NONE -> Unit
            AvatarMask.MUSTACHE -> drawMustache(canvas, pose, u, now, amplitude, eyeOffX, eyeOffY)
            else -> masks.drawFace(canvas, mask, pose, u, coreR, now, amplitude, eyeOffX, eyeOffY, talkBob)
        }
    }

    /** Effects slot: [front] = the layer in front of the avatar (for sparkles, the half of the orbit passing in front of the head). */
    fun drawEffect(canvas: Canvas, effect: AvatarEffect, pose: AvatarPose, u: Float, coreR: Float, now: Long, front: Boolean) {
        when (effect.kind) {
            AvatarEffect.Kind.NONE -> Unit
            AvatarEffect.Kind.ORBIT -> if (effectStyle.shows(if (front) AvatarItemCatalog.FRONT else AvatarItemCatalog.BACK)) drawOrbit(canvas, u, now, front)
            AvatarEffect.Kind.PARTICLES -> effects.draw(canvas, effect, pose, u, coreR, front)
        }
    }

    fun drawFront(
        canvas: Canvas, accessory: AvatarAccessory, pose: AvatarPose, u: Float, coreR: Float, now: Long,
        amplitude: Float, mode: CallAvatarView.Mode, eyeOffX: Float, eyeOffY: Float
    ) {
        bindHead(accessory)
        when (accessory) {
            AvatarAccessory.HALO -> drawHalo(canvas, pose, u, coreR, now)
            AvatarAccessory.HEADPHONES, AvatarAccessory.CAT_HEADPHONES -> drawCups(canvas, u, coreR, now, amplitude, mode)
            AvatarAccessory.GRAD_CAP -> drawGradCap(canvas, pose, u, coreR, now)
            AvatarAccessory.BOW -> drawBow(canvas, pose, u, coreR, now)
            AvatarAccessory.CROWN -> drawCrown(canvas, pose, u, coreR, now)
            AvatarAccessory.CAT_BEANIE, AvatarAccessory.BUCKET_HAT, AvatarAccessory.USHANKA -> hats.drawFront(canvas, accessory, pose, u, coreR)
            AvatarAccessory.WINTER_HAT, AvatarAccessory.BERET, AvatarAccessory.WITCH_HAT, AvatarAccessory.BUNNY_CAP -> caps.drawFront(canvas, accessory, pose, u, coreR)
            AvatarAccessory.FLOWER_CROWN -> headwear.drawFront(canvas, accessory, pose, u, coreR)
            else -> Unit
        }
    }

    fun drawFx(canvas: Canvas, accessory: AvatarAccessory, pose: AvatarPose, u: Float, coreR: Float, now: Long, amplitude: Float, mode: CallAvatarView.Mode) {
        bindHead(accessory)
        if (isHeadphones(accessory) && mode == CallAvatarView.Mode.IDLE) drawNotes(canvas, u, coreR, now)
    }

    // ================================================================= halo

    private fun drawHalo(canvas: Canvas, pose: AvatarPose, u: Float, coreR: Float, now: Long) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val dim = ((1f + min(0f, pose[P.GLOW]) * 0.6f) * ea).coerceIn(0f, 1f)
        val bob = sin(now / 2600f * 2f * PI.toFloat()) * u * 0.011f
        val hy = -coreR - u * 0.078f + bob + haloLag * u - (1f - e) * u * 0.1f
        val rx = u * 0.16f * (0.6f + 0.4f * e)
        val ry = u * 0.038f * (0.6f + 0.4f * e)
        oval.set(-rx, hy - ry, rx, hy + ry)

        // light cast onto the top of the head: a thin crescent fading downwards
        val r = coreR - dp(0.5f)
        path.reset()
        path.addCircle(0f, 0f, r, Path.Direction.CW)
        path2.reset()
        path2.addCircle(0f, u * 0.028f, r, Path.Direction.CW)
        path.op(path2, Path.Op.DIFFERENCE)
        fill.shader = LinearGradient(0f, -r, 0f, -r + u * 0.06f, ColorUtils.setAlphaComponent(hk(HALO_GLOW, K.MAIN), (85 * dim).toInt().coerceIn(0, 255)), ColorUtils.setAlphaComponent(hk(HALO_GLOW, K.MAIN), 0), Shader.TileMode.CLAMP)
        fill.alpha = 255
        canvas.drawPath(path, fill)
        fill.shader = null

        stroke.shader = null
        stroke.color = hk(HALO_GLOW, K.MAIN)
        stroke.alpha = (34 * dim).toInt(); stroke.strokeWidth = u * 0.055f
        canvas.drawOval(oval, stroke)
        stroke.alpha = (70 * dim).toInt(); stroke.strokeWidth = u * 0.03f
        canvas.drawOval(oval, stroke)

        // back half thinner and dimmer, front half bright — reads as a tilted ring
        stroke.color = hk(HALO_BACK, K.MAIN)
        stroke.alpha = (200 * dim).toInt(); stroke.strokeWidth = u * 0.011f
        canvas.drawArc(oval, 180f, 180f, false, stroke)
        stroke.color = hk(HALO_FRONT, K.MAIN)
        stroke.alpha = (255 * dim).toInt(); stroke.strokeWidth = u * 0.017f
        canvas.drawArc(oval, 0f, 180f, false, stroke)
        stroke.color = Color.WHITE
        stroke.alpha = (170 * dim).toInt(); stroke.strokeWidth = u * 0.005f
        canvas.drawArc(oval, 30f, 120f, false, stroke)

        // a glint travelling around the ring
        val theta = (now % 2600L) / 2600f * 2f * PI.toFloat()
        val gx = rx * cos(theta)
        val gy = hy + ry * sin(theta)
        val front = (sin(theta) + 1f) / 2f
        glow(canvas, gx, gy, u * 0.04f, Color.WHITE, (0.35f + 0.65f * front) * dim)
        AvatarShapes.sparkle(path, gx, gy, u * 0.022f * (0.6f + 0.4f * front))
        fill.shader = null
        fill.color = Color.WHITE
        fill.alpha = ((150 + 105 * front) * dim).toInt().coerceIn(0, 255)
        canvas.drawPath(path, fill)
    }

    // ================================================================ horns

    private fun drawHorns(canvas: Canvas, pose: AvatarPose, u: Float, coreR: Float, now: Long, amplitude: Float) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val ears = pose[P.EARS]
        val wiggle = amplitude * 3.5f * sin(now / 95f)
        for (side in SIDES) {
            val angle = side * (36f + max(0f, -ears) * 24f - max(0f, ears) * 7f) + wiggle
            canvas.save()
            canvas.rotate(angle)
            canvas.translate(0f, -coreR * 0.88f)
            canvas.scale(side * e * (1f + 0.1f * max(0f, ears)), e)
            val bw = u * 0.1f
            val len = u * 0.155f
            path.reset()
            path.moveTo(-bw * 0.5f, dp(8f))
            path.cubicTo(-bw * 0.46f, -len * 0.5f, bw * 0.04f, -len * 0.9f, bw * 0.74f, -len)
            path.cubicTo(bw * 0.36f, -len * 0.62f, bw * 0.56f, -len * 0.26f, bw * 0.5f, dp(8f))
            path.close()
            fill.shader = LinearGradient(0f, 0f, bw * 0.74f, -len, intArrayOf(hk(HORN_BASE, K.MAIN), hk(HORN_MID, K.MAIN), hk(HORN_TIP, K.MAIN)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
            canvas.drawPath(path, fill)
            fill.shader = null

            // specular edge
            path2.reset()
            path2.moveTo(-bw * 0.3f, -len * 0.12f)
            path2.cubicTo(-bw * 0.26f, -len * 0.5f, bw * 0.08f, -len * 0.8f, bw * 0.58f, -len * 0.95f)
            stroke.shader = null
            stroke.color = Color.WHITE
            stroke.alpha = (80 * ea).toInt().coerceIn(0, 255)
            stroke.strokeWidth = dp(1.8f)
            canvas.drawPath(path2, stroke)

            glow(canvas, bw * 0.7f, -len * 0.97f, u * 0.045f, hk(HORN_TIP, K.MAIN), 0.55f * ea)
            canvas.restore()
        }
    }

    // ============================================================= cat ears

    private fun drawCatEars(canvas: Canvas, pose: AvatarPose, u: Float, coreR: Float, now: Long, amplitude: Float) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val ears = pose[P.EARS]
        val bounce = amplitude * 2.5f * sin(now / 130f)
        for ((i, side) in SIDES.withIndex()) {
            val angle = side * (40f + max(0f, -ears) * 32f - max(0f, ears) * 6f - listenPerk * 7f - earTwitch[i] * 0.9f) + bounce
            val grow = e * (1f + 0.08f * max(0f, ears) + 0.06f * listenPerk)
            canvas.save()
            canvas.rotate(angle)
            canvas.translate(0f, -coreR * 0.82f)
            canvas.scale(side * grow, grow)
            val bw = u * 0.175f
            val h = u * 0.165f
            path.reset()
            path.moveTo(-bw * 0.5f, dp(6f))
            path.quadTo(-bw * 0.32f, -h * 0.55f, -bw * 0.04f, -h * 0.95f)
            path.quadTo(bw * 0.08f, -h * 1.09f, bw * 0.19f, -h * 0.92f)
            path.quadTo(bw * 0.44f, -h * 0.46f, bw * 0.5f, dp(6f))
            path.close()
            fill.shader = LinearGradient(0f, 0f, 0f, -h, hk(EAR_BASE, K.MAIN), hk(EAR_TOP, K.MAIN), Shader.TileMode.CLAMP)
            fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
            canvas.drawPath(path, fill)
            fill.shader = null
            stroke.shader = LinearGradient(0f, -h, 0f, -h * 0.15f, ColorUtils.setAlphaComponent(hk(EAR_RIM, K.MAIN), (230 * ea).toInt()), ColorUtils.setAlphaComponent(hk(EAR_RIM, K.MAIN), 0), Shader.TileMode.CLAMP)
            stroke.alpha = 255
            stroke.strokeWidth = dp(2.2f)
            canvas.drawPath(path, stroke)
            stroke.shader = null

            path2.reset()
            path2.moveTo(-bw * 0.26f, -h * 0.12f)
            path2.quadTo(-bw * 0.17f, -h * 0.52f, -bw * 0.02f, -h * 0.8f)
            path2.quadTo(bw * 0.05f, -h * 0.9f, bw * 0.11f, -h * 0.78f)
            path2.quadTo(bw * 0.24f, -h * 0.42f, bw * 0.28f, -h * 0.12f)
            path2.close()
            fill.shader = LinearGradient(0f, -h * 0.85f, 0f, -h * 0.1f, hk(EAR_INNER_TOP, K.ACCENT), hk(EAR_INNER_BASE, K.ACCENT), Shader.TileMode.CLAMP)
            fill.alpha = (235 * ea).toInt().coerceIn(0, 255)
            canvas.drawPath(path2, fill)
            fill.shader = null
            canvas.restore()
        }
    }

    // =========================================================== headphones

    /** Cat ears standing on the headphones' band, their insides glowing (twitch and droop like real ears). */
    private fun drawBandEars(canvas: Canvas, pose: AvatarPose, u: Float, coreR: Float, now: Long, amplitude: Float) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val ears = pose[P.EARS]
        val r = coreR + u * 0.04f + (1f - e) * u * 0.06f
        val inner = catStyle.color(K.EXTRA, CAT_EAR_INNER)
        val glowPulse = 0.55f + 0.45f * amplitude
        for ((i, side) in SIDES.withIndex()) {
            val angle = side * (38f + max(0f, -ears) * 14f - earTwitch[i] * 0.6f)
            canvas.save()
            canvas.rotate(angle)
            canvas.translate(0f, -r + u * 0.01f)
            canvas.scale(side * e, e)
            val bw = u * 0.13f
            val h = u * 0.12f * (1f + 0.08f * max(0f, ears))
            path.reset()
            path.moveTo(-bw * 0.5f, dp(4f))
            path.quadTo(-bw * 0.36f, -h * 0.55f, -bw * 0.06f, -h * 0.95f)
            path.quadTo(bw * 0.06f, -h * 1.08f, bw * 0.16f, -h * 0.9f)
            path.quadTo(bw * 0.42f, -h * 0.46f, bw * 0.5f, dp(4f))
            path.close()
            fill.shader = LinearGradient(0f, 0f, 0f, -h, hk(BAND_DARK, K.TRIM), hk(BAND_PAD, K.TRIM), Shader.TileMode.CLAMP)
            fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
            canvas.drawPath(path, fill)
            fill.shader = null
            glow(canvas, 0f, -h * 0.45f, h * 0.9f, inner, ea * glowPulse * 0.7f)
            path2.reset()
            path2.moveTo(-bw * 0.26f, -h * 0.1f)
            path2.quadTo(-bw * 0.18f, -h * 0.5f, -bw * 0.04f, -h * 0.76f)
            path2.quadTo(bw * 0.04f, -h * 0.86f, bw * 0.1f, -h * 0.74f)
            path2.quadTo(bw * 0.22f, -h * 0.4f, bw * 0.26f, -h * 0.1f)
            path2.close()
            fill.shader = LinearGradient(0f, -h * 0.8f, 0f, 0f, Tone.lighten(inner, 0.3f), Tone.alpha(inner, 0.5f), Shader.TileMode.CLAMP)
            fill.alpha = (255 * ea * (0.75f + 0.25f * glowPulse)).toInt().coerceIn(0, 255)
            canvas.drawPath(path2, fill)
            fill.shader = null
            stroke.shader = null
            stroke.color = hk(NEON_CYAN, K.ACCENT)
            stroke.alpha = (200 * ea).toInt().coerceIn(0, 255)
            stroke.strokeWidth = dp(1.6f)
            canvas.drawPath(path, stroke)
            canvas.restore()
        }
    }

    private fun drawHeadband(canvas: Canvas, u: Float, coreR: Float, now: Long) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val r = coreR + u * 0.04f + (1f - e) * u * 0.06f
        oval.set(-r, -r, r, r)
        stroke.shader = null
        stroke.color = hk(BAND_DARK, K.TRIM)
        stroke.alpha = (255 * ea).toInt().coerceIn(0, 255)
        stroke.strokeWidth = u * 0.046f
        stroke.strokeCap = Paint.Cap.BUTT
        canvas.drawArc(oval, 194f, 152f, false, stroke)
        // padded top
        stroke.color = hk(BAND_PAD, K.TRIM)
        stroke.strokeWidth = u * 0.062f
        stroke.strokeCap = Paint.Cap.ROUND
        canvas.drawArc(oval, 246f, 48f, false, stroke)
        // lit top edge
        val rl = r + u * 0.012f
        stroke.color = hk(BAND_LIGHT, K.TRIM)
        stroke.alpha = (170 * ea).toInt().coerceIn(0, 255)
        stroke.strokeWidth = dp(2.2f)
        canvas.drawArc(-rl, -rl, rl, rl, 206f, 128f, false, stroke)
        // neon inner line
        val ri = r - u * 0.012f
        stroke.color = hk(NEON_CYAN, K.ACCENT)
        stroke.alpha = (140 * ea).toInt().coerceIn(0, 255)
        stroke.strokeWidth = dp(1.4f)
        canvas.drawArc(-ri, -ri, ri, ri, 200f, 140f, false, stroke)
    }

    private fun drawCups(canvas: Canvas, u: Float, coreR: Float, now: Long, amplitude: Float, mode: CallAvatarView.Mode) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val beat = 1f + 0.05f * amplitude * (0.5f + 0.5f * sin(now / 70f))
        for (side in SIDES) {
            val cupX = side * (coreR + u * 0.012f)
            canvas.save()
            canvas.translate(cupX, u * 0.01f)
            canvas.scale(e * beat, e * beat)

            // yoke up into the band
            fill.shader = null
            fill.color = hk(BAND_DARK, K.TRIM)
            fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(side * u * 0.004f - u * 0.013f, -u * 0.125f, side * u * 0.004f + u * 0.013f, -u * 0.05f, u * 0.013f, u * 0.013f, fill)

            // cushion against the head
            fill.color = hk(CUSHION, K.TRIM)
            canvas.drawRoundRect(-side * u * 0.02f - u * 0.022f, -u * 0.075f, -side * u * 0.02f + u * 0.022f, u * 0.075f, u * 0.022f, u * 0.022f, fill)

            // shell
            val sx = side * u * 0.014f
            fill.shader = LinearGradient(0f, -u * 0.09f, 0f, u * 0.09f, hk(SHELL_TOP, K.MAIN), hk(SHELL_BOTTOM, K.MAIN), Shader.TileMode.CLAMP)
            fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(sx - u * 0.036f, -u * 0.09f, sx + u * 0.036f, u * 0.09f, u * 0.036f, u * 0.036f, fill)
            fill.shader = null
            stroke.shader = null
            stroke.color = Color.WHITE
            stroke.alpha = (90 * ea).toInt().coerceIn(0, 255)
            stroke.strokeWidth = dp(1.4f)
            canvas.drawArc(sx - u * 0.028f, -u * 0.082f, sx + u * 0.028f, -u * 0.02f, 200f, 70f, false, stroke)

            // cap with an LED ring that follows the voice
            val capX = sx + side * u * 0.006f
            fill.color = hk(CUP_CAP, K.TRIM)
            fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
            canvas.drawOval(capX - u * 0.02f, -u * 0.055f, capX + u * 0.02f, u * 0.055f, fill)
            val led = 0.45f + 0.55f * amplitude
            glow(canvas, capX, 0f, u * 0.05f, hk(NEON_CYAN, K.ACCENT), led * 0.7f * ea)
            stroke.color = hk(NEON_CYAN, K.ACCENT)
            stroke.alpha = (led * 255 * ea).toInt().coerceIn(0, 255)
            stroke.strokeWidth = dp(2f)
            canvas.drawOval(capX - u * 0.014f, -u * 0.04f, capX + u * 0.014f, u * 0.04f, stroke)
            canvas.restore()

            // sound waves while someone is talking
            if (mode != CallAvatarView.Mode.IDLE && amplitude > 0.04f) {
                for (k in 0..1) {
                    val ph = ((now / 700f) + k * 0.5f) % 1f
                    val rr = u * (0.05f + 0.075f * ph)
                    val wx = cupX + side * u * 0.02f
                    stroke.color = hk(NEON_CYAN, K.ACCENT)
                    stroke.alpha = ((1f - ph) * min(1f, amplitude * 1.6f) * 220 * ea).toInt().coerceIn(0, 255)
                    stroke.strokeWidth = dp(2.2f)
                    val start = if (side > 0) -32f else 148f
                    canvas.drawArc(wx - rr, u * 0.01f - rr, wx + rr, u * 0.01f + rr, start, 64f, false, stroke)
                }
            }
        }
    }

    private fun drawNotes(canvas: Canvas, u: Float, coreR: Float, now: Long) {
        val period = 1500L
        for (k in 0..1) {
            val cycle = (now + k * period / 2) / period
            val lt = ((now + k * period / 2) % period).toFloat()
            val f = lt / period
            val side = if ((cycle + k) % 2L == 0L) 1f else -1f
            val x = side * (coreR + u * 0.06f + u * 0.05f * f) + sin(f * 7f) * u * 0.012f
            val y = -u * 0.06f - u * 0.2f * f
            val a = Ease.window(lt, 0f, 250f, 900f, period.toFloat()) * equipAlpha(now)
            drawNote(canvas, x, y, u * 0.028f, side * 12f, if (k == 0) hk(NEON_CYAN, K.ACCENT) else hk(NOTE_LAV, K.ACCENT), a)
        }
    }

    private fun drawNote(canvas: Canvas, x: Float, y: Float, s: Float, rot: Float, color: Int, alpha: Float) {
        if (alpha <= 0.01f) return
        canvas.save()
        canvas.rotate(rot, x, y)
        glow(canvas, x, y, s * 2.4f, color, alpha * 0.6f)
        fill.shader = null
        fill.color = color
        fill.alpha = (alpha * 255).toInt().coerceIn(0, 255)
        canvas.save()
        canvas.rotate(-22f, x, y)
        canvas.drawOval(x - s * 0.62f, y - s * 0.44f, x + s * 0.62f, y + s * 0.44f, fill)
        canvas.restore()
        stroke.shader = null
        stroke.color = color
        stroke.alpha = (alpha * 255).toInt().coerceIn(0, 255)
        stroke.strokeWidth = s * 0.26f
        canvas.drawLine(x + s * 0.5f, y - s * 0.1f, x + s * 0.5f, y - s * 2.1f, stroke)
        path.reset()
        path.moveTo(x + s * 0.5f, y - s * 2.1f)
        path.quadTo(x + s * 1.3f, y - s * 1.8f, x + s * 1.15f, y - s * 1.05f)
        canvas.drawPath(path, stroke)
        canvas.restore()
    }

    // ============================================================ grad cap

    private fun drawGradCap(canvas: Canvas, pose: AvatarPose, u: Float, coreR: Float, now: Long) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val capRot = -7f
        canvas.save()
        canvas.rotate(capRot)
        canvas.translate(0f, -(1f - e) * u * 0.12f)

        // skull cap hugging the top of the head
        val r = coreR + dp(1.5f)
        val a0 = 212f
        val sweep = 116f
        val p0x = r * cos(Math.toRadians(a0.toDouble())).toFloat()
        val p0y = r * sin(Math.toRadians(a0.toDouble())).toFloat()
        path.reset()
        path.moveTo(p0x, p0y)
        oval.set(-r, -r, r, r)
        path.arcTo(oval, a0, sweep, false)
        path.quadTo(0f, p0y + r * 0.2f, p0x, p0y)
        path.close()
        fill.shader = LinearGradient(0f, -r, 0f, p0y + r * 0.1f, hk(CAP_SKULL_TOP, K.MAIN), hk(CAP_SKULL_BOTTOM, K.MAIN), Shader.TileMode.CLAMP)
        fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
        canvas.drawPath(path, fill)
        fill.shader = null
        stroke.shader = null
        stroke.color = hk(CAP_RIM, K.MAIN)
        stroke.alpha = (170 * ea).toInt().coerceIn(0, 255)
        stroke.strokeWidth = dp(1.6f)
        path2.reset()
        path2.moveTo(-p0x, p0y)
        path2.quadTo(0f, p0y + r * 0.2f, p0x, p0y)
        canvas.drawPath(path2, stroke)

        // the board
        val by = -coreR * 0.93f
        val hw = u * 0.25f
        val hd = u * 0.06f
        val thick = u * 0.022f
        path.reset()
        path.moveTo(-hw, by + thick)
        path.lineTo(0f, by + hd + thick)
        path.lineTo(hw, by + thick)
        path.lineTo(hw, by)
        path.lineTo(0f, by + hd)
        path.lineTo(-hw, by)
        path.close()
        fill.color = hk(CAP_EDGE, K.MAIN)
        fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
        canvas.drawPath(path, fill)

        path.reset()
        path.moveTo(-hw, by)
        path.lineTo(0f, by - hd)
        path.lineTo(hw, by)
        path.lineTo(0f, by + hd)
        path.close()
        fill.shader = LinearGradient(-hw, by - hd, hw, by + hd, intArrayOf(hk(CAP_TOP_A, K.MAIN), hk(CAP_TOP_B, K.MAIN), hk(CAP_TOP_C, K.MAIN)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
        canvas.drawPath(path, fill)
        fill.shader = null
        stroke.color = hk(CAP_RIM, K.MAIN)
        stroke.alpha = (200 * ea).toInt().coerceIn(0, 255)
        stroke.strokeWidth = dp(1.5f)
        path2.reset()
        path2.moveTo(-hw, by)
        path2.lineTo(0f, by + hd)
        path2.lineTo(hw, by)
        canvas.drawPath(path2, stroke)
        stroke.color = Color.WHITE
        stroke.alpha = (60 * ea).toInt().coerceIn(0, 255)
        path2.reset()
        path2.moveTo(-hw * 0.92f, by - hd * 0.04f)
        path2.lineTo(0f, by - hd * 0.92f)
        path2.lineTo(hw * 0.92f, by - hd * 0.04f)
        canvas.drawPath(path2, stroke)

        // tassel: cord across the board, then a pendulum hanging off the corner
        val cornerX = hw * 0.97f
        val cornerY = by + dp(1f)
        stroke.color = hk(TASSEL, K.ACCENT)
        stroke.alpha = (255 * ea).toInt().coerceIn(0, 255)
        stroke.strokeWidth = dp(2f)
        path2.reset()
        path2.moveTo(0f, by)
        path2.quadTo(hw * 0.5f, by + hd * 0.25f, cornerX, cornerY)
        canvas.drawPath(path2, stroke)

        val localAngle = tasselAngle - (pose[P.TILT] + capRot)
        val rad = Math.toRadians(localAngle.toDouble())
        val len = u * 0.11f
        val sx = sin(rad).toFloat()
        val cy = cos(rad).toFloat()
        val endX = cornerX - sx * len
        val endY = cornerY + cy * len
        path2.reset()
        path2.moveTo(cornerX, cornerY)
        path2.quadTo(cornerX - sx * len * 0.5f + dp(1.5f), cornerY + cy * len * 0.5f, endX, endY)
        canvas.drawPath(path2, stroke)

        canvas.save()
        canvas.rotate(localAngle, endX, endY)
        val tw = u * 0.016f
        val tl = u * 0.055f
        path.reset()
        path.moveTo(endX - tw * 0.45f, endY)
        path.lineTo(endX + tw * 0.45f, endY)
        path.lineTo(endX + tw, endY + tl)
        path.quadTo(endX, endY + tl * 1.12f, endX - tw, endY + tl)
        path.close()
        fill.shader = LinearGradient(endX, endY, endX, endY + tl, hk(TASSEL, K.ACCENT), hk(TASSEL_DARK, K.ACCENT), Shader.TileMode.CLAMP)
        fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
        canvas.drawPath(path, fill)
        fill.shader = null
        stroke.color = hk(TASSEL_DARK, K.ACCENT)
        stroke.alpha = (140 * ea).toInt().coerceIn(0, 255)
        stroke.strokeWidth = dp(1f)
        for (k in -1..1) canvas.drawLine(endX + k * tw * 0.35f, endY + tl * 0.3f, endX + k * tw * 0.6f, endY + tl * 0.95f, stroke)
        fill.color = hk(TASSEL, K.ACCENT)
        fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
        canvas.drawCircle(endX, endY, tw * 0.55f, fill)
        canvas.restore()

        // button
        fill.shader = RadialGradient(-u * 0.004f, by - u * 0.004f, u * 0.016f, hk(Color.rgb(255, 240, 180), K.ACCENT), hk(TASSEL_DARK, K.ACCENT), Shader.TileMode.CLAMP)
        fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
        canvas.drawOval(-u * 0.016f, by - u * 0.009f, u * 0.016f, by + u * 0.009f, fill)
        fill.shader = null
        canvas.restore()
    }

    // ================================================================== bow

    private fun drawBow(canvas: Canvas, pose: AvatarPose, u: Float, coreR: Float, now: Long) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val angleDeg = 42f
        val rad = Math.toRadians((angleDeg - 90f).toDouble())
        val bx = cos(rad).toFloat() * coreR * 0.9f
        val by = sin(rad).toFloat() * coreR * 0.9f
        val b = u * 0.07f * e
        if (b < dp(1f)) return
        // heartbeat when blushing/in love, squash from hops
        val love = max(pose[P.BLUSH], pose[P.GLOW_PINK]).coerceIn(0f, 1f)
        val beat = 1f + 0.1f * love * max(0f, sin(now / 160f))
        val flapY = (1f + haloLag * 3f).coerceIn(0.8f, 1.2f)

        // soft contact shadow on the head
        glow(canvas, bx - u * 0.01f, by + u * 0.02f, b * 1.3f, Color.BLACK, 0.5f * ea)

        canvas.save()
        canvas.translate(bx, by)
        canvas.rotate(angleDeg - 8f + crownAngle * 0.3f)
        canvas.scale(beat, beat * flapY)

        // tails swing like the tassel pendulum
        val sway = tasselAngle * 0.5f
        for (side in SIDES) {
            canvas.save()
            canvas.rotate(side * 8f + sway, 0f, b * 0.1f)
            path.reset()
            path.moveTo(side * b * 0.06f, b * 0.05f)
            path.quadTo(side * b * 0.26f, b * 0.6f, side * b * 0.5f, b * 1.25f)
            path.lineTo(side * b * 0.3f, b * 1.08f)
            path.lineTo(side * b * 0.14f, b * 1.26f)
            path.quadTo(side * b * 0.04f, b * 0.6f, -side * b * 0.1f, b * 0.12f)
            path.close()
            fill.shader = LinearGradient(0f, 0f, 0f, b * 1.3f, hk(BOW_MID, K.MAIN), hk(BOW_DARK, K.MAIN), Shader.TileMode.CLAMP)
            fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
            canvas.drawPath(path, fill)
            canvas.restore()
        }
        // loops
        for (side in SIDES) {
            path.reset()
            path.moveTo(0f, 0f)
            path.cubicTo(side * b * 0.45f, -b * 0.95f, side * b * 1.38f, -b * 0.82f, side * b * 1.32f, -b * 0.08f)
            path.cubicTo(side * b * 1.28f, b * 0.62f, side * b * 0.42f, b * 0.6f, 0f, 0f)
            path.close()
            fill.shader = LinearGradient(side * b * 1.3f, -b * 0.8f, 0f, b * 0.5f, hk(BOW_LIGHT, K.MAIN), hk(BOW_DARK, K.MAIN), Shader.TileMode.CLAMP)
            fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
            canvas.drawPath(path, fill)
            fill.shader = null
            stroke.shader = null
            stroke.color = hk(BOW_LINE, K.MAIN)
            stroke.alpha = (150 * ea).toInt().coerceIn(0, 255)
            stroke.strokeWidth = dp(1.3f)
            canvas.drawPath(path, stroke)
            // inner fold + shine
            path2.reset()
            path2.moveTo(side * b * 0.3f, -b * 0.12f)
            path2.quadTo(side * b * 0.75f, -b * 0.2f, side * b * 1.02f, -b * 0.05f)
            canvas.drawPath(path2, stroke)
            stroke.color = Color.WHITE
            stroke.alpha = (150 * ea).toInt().coerceIn(0, 255)
            stroke.strokeWidth = dp(1.8f)
            path2.reset()
            path2.moveTo(side * b * 0.55f, -b * 0.62f)
            path2.quadTo(side * b * 0.95f, -b * 0.68f, side * b * 1.12f, -b * 0.42f)
            canvas.drawPath(path2, stroke)
        }
        // knot
        fill.shader = LinearGradient(0f, -b * 0.25f, 0f, b * 0.25f, hk(BOW_LIGHT, K.MAIN), hk(BOW_MID, K.MAIN), Shader.TileMode.CLAMP)
        fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(-b * 0.22f, -b * 0.26f, b * 0.22f, b * 0.24f, b * 0.12f, b * 0.12f, fill)
        fill.shader = null
        stroke.color = hk(BOW_LINE, K.MAIN)
        stroke.alpha = (170 * ea).toInt().coerceIn(0, 255)
        stroke.strokeWidth = dp(1.3f)
        canvas.drawRoundRect(-b * 0.22f, -b * 0.26f, b * 0.22f, b * 0.24f, b * 0.12f, b * 0.12f, stroke)
        canvas.restore()
    }

    // ================================================================ crown

    private fun drawCrown(canvas: Canvas, pose: AvatarPose, u: Float, coreR: Float, now: Long) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val droop = max(0f, -pose[P.EARS])
        val perk = max(0f, pose[P.EARS])
        val rot = -12f + crownAngle + droop * 16f
        val cx = -u * 0.02f + droop * u * 0.05f
        val baseY = -kotlin.math.sqrt(max(0f, coreR * coreR - cx * cx)) * 0.9f - (1f - e) * u * 0.12f - perk * u * 0.012f
        val cw = u * 0.2f
        val ch = u * 0.115f * (0.85f + 0.15f * e)
        val band = u * 0.036f

        glow(canvas, cx, baseY + band * 0.4f, cw * 0.75f, Color.BLACK, 0.45f * ea)

        canvas.save()
        canvas.translate(cx, baseY)
        canvas.rotate(rot)

        // back spikes (inside of the crown), darker and offset — gives it depth
        path.reset()
        path.moveTo(-cw * 0.46f, -band)
        path.lineTo(-cw * 0.36f, -ch * 0.78f)
        path.lineTo(-cw * 0.12f, -band * 1.3f)
        path.lineTo(cw * 0.12f, -ch * 0.8f)
        path.lineTo(cw * 0.36f, -band * 1.3f)
        path.lineTo(cw * 0.46f, -ch * 0.7f)
        path.lineTo(cw * 0.46f, -band)
        path.close()
        fill.shader = null
        fill.color = hk(CROWN_BACK, K.MAIN)
        fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
        canvas.drawPath(path, fill)

        // front: spikes + band as one silhouette
        path.reset()
        path.moveTo(-cw * 0.5f, band * 0.15f)
        path.lineTo(-cw * 0.52f, -ch * 0.95f)
        path.lineTo(-cw * 0.25f, -ch * 0.42f)
        path.lineTo(0f, -ch * 1.05f)
        path.lineTo(cw * 0.25f, -ch * 0.42f)
        path.lineTo(cw * 0.52f, -ch * 0.95f)
        path.lineTo(cw * 0.5f, band * 0.15f)
        path.quadTo(0f, band * 0.75f, -cw * 0.5f, band * 0.15f)
        path.close()
        fill.shader = LinearGradient(0f, -ch, 0f, band, intArrayOf(hk(CROWN_LIGHT, K.MAIN), hk(CROWN_MID, K.MAIN), hk(CROWN_DARK, K.MAIN)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
        canvas.drawPath(path, fill)
        fill.shader = null
        stroke.shader = null
        stroke.color = hk(CROWN_LINE, K.MAIN)
        stroke.alpha = (170 * ea).toInt().coerceIn(0, 255)
        stroke.strokeWidth = dp(1.3f)
        canvas.drawPath(path, stroke)
        // band edge
        path2.reset()
        path2.moveTo(-cw * 0.5f, -band * 0.85f)
        path2.quadTo(0f, -band * 0.25f, cw * 0.5f, -band * 0.85f)
        canvas.drawPath(path2, stroke)
        stroke.color = Color.WHITE
        stroke.alpha = (130 * ea).toInt().coerceIn(0, 255)
        stroke.strokeWidth = dp(1.5f)
        canvas.drawLine(-cw * 0.46f, -ch * 0.8f, -cw * 0.3f, -ch * 0.5f, stroke)

        // pearls on the tips
        for ((px, py) in arrayOf(-0.52f to -0.95f, 0f to -1.05f, 0.52f to -0.95f)) {
            fill.shader = RadialGradient(px * cw - u * 0.004f, py * ch - u * 0.005f, u * 0.016f, Color.WHITE, hk(CROWN_MID, K.MAIN), Shader.TileMode.CLAMP)
            fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
            canvas.drawCircle(px * cw, py * ch, u * 0.013f, fill)
        }
        fill.shader = null
        // gems on the band
        for ((gx, color) in arrayOf(-0.3f to hk(NEON_CYAN, K.ACCENT), 0f to hk(GEM_MAGENTA, K.ACCENT), 0.3f to hk(NEON_CYAN, K.ACCENT))) {
            val r = if (gx == 0f) u * 0.016f else u * 0.01f
            val gy = -band * 0.3f + abs(gx) * band * 0.3f
            fill.shader = RadialGradient(gx * cw - r * 0.3f, gy - r * 0.3f, r * 1.3f, Color.WHITE, color, Shader.TileMode.CLAMP)
            fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
            canvas.drawOval(gx * cw - r, gy - r * 0.85f, gx * cw + r, gy + r * 0.85f, fill)
        }
        fill.shader = null
        val g = (now - glintStart) / 520f
        if (g in 0f..1f) {
            val pop = sin(g * PI.toFloat())
            AvatarShapes.sparkle(path, u * 0.004f, -band * 0.35f - u * 0.004f, u * 0.035f * pop)
            fill.color = Color.WHITE
            fill.alpha = (230 * pop * ea).toInt().coerceIn(0, 255)
            canvas.drawPath(path, fill)
        }
        canvas.restore()
    }

    // ========================================================== bunny ears

    private fun drawBunnyEars(canvas: Canvas, pose: AvatarPose, u: Float, coreR: Float, now: Long) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val ears = pose[P.EARS]
        for ((i, side) in SIDES.withIndex()) {
            val spread = 13f + max(0f, -ears) * 14f - listenPerk * 4f
            val base = side * spread
            // floppy upper half: sad = flops outward, happy/surprised = straight up, plus spring + twitch
            val bend = side * (6f + max(0f, -ears) * 75f - max(0f, ears) * 6f) + bunnyBend[i] + earTwitch[i] * 0.6f * side
            val length = u * 0.3f * e * (1f + 0.06f * max(0f, ears) + 0.04f * listenPerk)
            val width = u * 0.085f * (0.6f + 0.4f * e)
            canvas.save()
            canvas.rotate(base)
            canvas.translate(0f, -coreR * 0.82f)
            buildFloppyEar(path, length, width, bend)
            fill.shader = LinearGradient(0f, 0f, 0f, -length, hk(EAR_BASE, K.MAIN), hk(EAR_TOP, K.MAIN), Shader.TileMode.CLAMP)
            fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
            canvas.drawPath(path, fill)
            fill.shader = null
            stroke.shader = LinearGradient(0f, -length, 0f, -length * 0.15f, ColorUtils.setAlphaComponent(hk(EAR_RIM, K.MAIN), (220 * ea).toInt().coerceIn(0, 255)), ColorUtils.setAlphaComponent(hk(EAR_RIM, K.MAIN), 0), Shader.TileMode.CLAMP)
            stroke.alpha = 255
            stroke.strokeWidth = dp(2.2f)
            canvas.drawPath(path, stroke)
            stroke.shader = null
            buildFloppyEar(path2, length * 0.8f, width * 0.46f, bend, startAt = 0.18f)
            fill.shader = LinearGradient(0f, -length * 0.8f, 0f, -length * 0.1f, hk(EAR_INNER_TOP, K.ACCENT), hk(EAR_INNER_BASE, K.ACCENT), Shader.TileMode.CLAMP)
            fill.alpha = (235 * ea).toInt().coerceIn(0, 255)
            canvas.drawPath(path2, fill)
            fill.shader = null
            canvas.restore()
        }
    }

    /** An ear along a centerline whose upper half bends by [bendDeg]; width swells in the middle and rounds off at the tip. */
    private fun buildFloppyEar(out: Path, length: Float, width: Float, bendDeg: Float, startAt: Float = 0f) {
        val n = 16
        var x = 0f
        var y = dp(6f)
        for (k in 0..n) { earXs[k] = 0f; earYs[k] = 0f }
        val step = length / n
        for (k in 0..n) {
            val s = k / n.toFloat()
            val ang = Math.toRadians((bendDeg * Ease.smooth((s - 0.35f) / 0.65f)).toDouble())
            earXs[k] = x; earYs[k] = y
            earAng[k] = ang.toFloat()
            x += sin(ang).toFloat() * step
            y -= cos(ang).toFloat() * step
        }
        out.reset()
        val first = (startAt * n).toInt()
        for (k in first..n) {
            val s = k / n.toFloat()
            val swell = sin(Math.PI.toFloat() * min(1f, s * 1.15f + 0.1f))
            val tip = if (s > 0.82f) kotlin.math.sqrt(max(0f, 1f - ((s - 0.82f) / 0.18f).let { it * it })) else 1f
            val hw = width * 0.5f * (0.72f + 0.35f * swell) * tip
            val nx = cos(earAng[k]) * hw
            val ny = sin(earAng[k]) * hw
            if (k == first) out.moveTo(earXs[k] - nx, earYs[k] - ny) else out.lineTo(earXs[k] - nx, earYs[k] - ny)
        }
        for (k in n downTo first) {
            val s = k / n.toFloat()
            val swell = sin(Math.PI.toFloat() * min(1f, s * 1.15f + 0.1f))
            val tip = if (s > 0.82f) kotlin.math.sqrt(max(0f, 1f - ((s - 0.82f) / 0.18f).let { it * it })) else 1f
            val hw = width * 0.5f * (0.72f + 0.35f * swell) * tip
            out.lineTo(earXs[k] + cos(earAng[k]) * hw, earYs[k] + sin(earAng[k]) * hw)
        }
        out.close()
    }

    // =============================================================== sprout

    private fun drawSprout(canvas: Canvas, pose: AvatarPose, u: Float, coreR: Float, now: Long) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val droop = max(0f, -pose[P.EARS])
        val joy = max(0f, pose[P.EARS])
        val bloom = max(max(pose[P.GLOW_PINK], pose[P.HEART]), pose[P.STAR]).coerceIn(0f, 1f)
        val sway = sproutAngle + 4f * sin(now / 1300f * 2f * PI.toFloat()) + droop * 38f
        val len = u * 0.11f * e
        canvas.save()
        canvas.translate(u * 0.015f, -coreR * 0.9f)
        canvas.rotate(sway * 0.35f)
        val tipX = sin(Math.toRadians(sway.toDouble())).toFloat() * len
        val tipY = -cos(Math.toRadians(sway.toDouble())).toFloat() * len
        path.reset()
        path.moveTo(0f, dp(8f))
        path.quadTo(-len * 0.25f, -len * 0.45f, tipX, tipY)
        stroke.shader = LinearGradient(0f, 0f, tipX, tipY, hk(STEM_DARK, K.MAIN), hk(STEM_LIGHT, K.MAIN), Shader.TileMode.CLAMP)
        stroke.alpha = (255 * ea).toInt().coerceIn(0, 255)
        stroke.strokeWidth = dp(4.2f)
        canvas.drawPath(path, stroke)
        stroke.shader = null
        // two leaves, flapping a bit with joy
        for (side in SIDES) {
            val flap = side * (38f + 14f * joy + 6f * sin(now / 260f) * joy - droop * 20f) + sway * 0.6f
            drawLeaf(canvas, tipX, tipY, u * 0.115f * e * (1f + 0.1f * joy), flap, ea)
        }
        if (bloom > 0.02f) {
            val r = u * 0.03f * Ease.outBack(bloom, 2f)
            for (k in 0 until 5) {
                val ang = Math.toRadians((k * 72.0 - 90.0 + now / 40.0 % 360))
                fill.shader = null
                fill.color = hk(PETAL, K.ACCENT)
                fill.alpha = (255 * ea * bloom).toInt().coerceIn(0, 255)
                canvas.drawCircle(tipX + cos(ang).toFloat() * r, tipY - u * 0.01f + sin(ang).toFloat() * r, r * 0.75f, fill)
            }
            fill.color = hk(PETAL_CENTER, K.ACCENT)
            canvas.drawCircle(tipX, tipY - u * 0.01f, r * 0.55f, fill)
        }
        canvas.restore()
    }

    private fun drawLeaf(canvas: Canvas, x: Float, y: Float, size: Float, angle: Float, alpha: Float) {
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(angle)
        path2.reset()
        path2.moveTo(0f, 0f)
        path2.quadTo(-size * 0.55f, -size * 0.45f, 0f, -size)
        path2.quadTo(size * 0.55f, -size * 0.45f, 0f, 0f)
        path2.close()
        fill.shader = LinearGradient(0f, 0f, 0f, -size, hk(STEM_DARK, K.MAIN), hk(LEAF_LIGHT, K.MAIN), Shader.TileMode.CLAMP)
        fill.alpha = (255 * alpha).toInt().coerceIn(0, 255)
        canvas.drawPath(path2, fill)
        fill.shader = null
        stroke.shader = null
        stroke.color = hk(STEM_DARK, K.MAIN)
        stroke.alpha = (170 * alpha).toInt().coerceIn(0, 255)
        stroke.strokeWidth = dp(1.1f)
        canvas.drawLine(0f, -size * 0.1f, 0f, -size * 0.85f, stroke)
        stroke.color = Color.WHITE
        stroke.alpha = (90 * alpha).toInt().coerceIn(0, 255)
        canvas.drawLine(-size * 0.12f, -size * 0.3f, -size * 0.18f, -size * 0.6f, stroke)
        canvas.restore()
    }

    // ============================================================= mustache

    private fun drawMustache(canvas: Canvas, pose: AvatarPose, u: Float, now: Long, amplitude: Float, eyeOffX: Float, eyeOffY: Float) {
        val e = Ease.outBack(((now - faceEquipStart) / 420f).coerceIn(0f, 1f), 2.2f)
        val ea = ((now - faceEquipStart) / 160f).coerceIn(0f, 1f)
        val mx = (pose[P.LOOK_X] * u + eyeOffX) * 0.35f + pose[P.MOUTH_X] * u * 0.5f
        val my = (pose[P.LOOK_Y] * u + eyeOffY) * 0.35f + pose[P.FACE_Y] * u + u * 0.13f - pose[P.MOUTH_OPEN].coerceIn(0f, 1f) * u * 0.006f
        val smile = pose[P.MOUTH_SMILE].coerceIn(-1f, 1f)
        val talk = amplitude * 9f * sin(now / 80f)
        val s = u * e * 1.12f
        for (side in SIDES) {
            val tipLift = -12f * smile - 6f * max(0f, pose[P.EARS]) + 10f * max(0f, -pose[P.EARS])
            canvas.save()
            canvas.translate(mx, my)
            canvas.rotate(side * (tipLift + talk + mustacheWiggle))
            canvas.scale(side, 1f)
            path.reset()
            path.moveTo(0f, -s * 0.006f)
            path.cubicTo(s * 0.02f, -s * 0.03f, s * 0.058f, -s * 0.032f, s * 0.076f, -s * 0.014f)
            path.cubicTo(s * 0.088f, -s * 0.002f, s * 0.104f, -s * 0.01f, s * 0.1f, -s * 0.032f)
            path.cubicTo(s * 0.112f, -s * 0.004f, s * 0.086f, s * 0.022f, s * 0.056f, s * 0.013f)
            path.cubicTo(s * 0.034f, s * 0.007f, s * 0.014f, s * 0.016f, 0f, s * 0.011f)
            path.close()
            fill.shader = LinearGradient(0f, -s * 0.03f, 0f, s * 0.02f, fk(STACHE_LIGHT, K.MAIN), fk(STACHE_DARK, K.MAIN), Shader.TileMode.CLAMP)
            fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
            canvas.drawPath(path, fill)
            fill.shader = null
            stroke.shader = null
            stroke.color = fk(STACHE_LINE, K.MAIN)
            stroke.alpha = (170 * ea).toInt().coerceIn(0, 255)
            stroke.strokeWidth = dp(1.3f)
            canvas.drawPath(path, stroke)
            stroke.color = Color.WHITE
            stroke.alpha = (120 * ea).toInt().coerceIn(0, 255)
            stroke.strokeWidth = dp(1.4f)
            path2.reset()
            path2.moveTo(s * 0.012f, -s * 0.012f)
            path2.quadTo(s * 0.04f, -s * 0.026f, s * 0.064f, -s * 0.018f)
            canvas.drawPath(path2, stroke)
            canvas.restore()
        }
        fill.shader = null
        fill.color = fk(STACHE_DARK, K.MAIN)
        fill.alpha = (255 * ea).toInt().coerceIn(0, 255)
        canvas.drawCircle(mx, my, s * 0.011f, fill)
    }

    // ============================================================== sparkles

    private var orbitColorsFor: AvatarItemStyle? = null
    private var orbitColors = ORBIT_COLORS

    private fun drawOrbit(canvas: Canvas, u: Float, now: Long, front: Boolean) {
        val e = Ease.outBack(((now - effectEquipStart) / 420f).coerceIn(0f, 1f), 2.2f)
        val ea = ((now - effectEquipStart) / 160f).coerceIn(0f, 1f)
        // A tilted ring around the head: the near side dips below the chin,
        // the far side passes behind the head, the sides stay outside it.
        val rx = u * 0.43f * (0.5f + 0.5f * e)
        val ry = u * 0.2f * (0.5f + 0.5f * e)
        val centerY = u * 0.05f
        val tiltRad = Math.toRadians(-12.0)
        val ct = cos(tiltRad).toFloat()
        val st = sin(tiltRad).toFloat()
        if (orbitColorsFor !== effectStyle) {
            orbitColorsFor = effectStyle
            val c = AvatarItemCatalog.spec(com.linguacall.app.avatar.model.AvatarSlot.EFFECT, AvatarEffect.SPARKLE.name).resolve(effectStyle)
            val custom = effectStyle.colors.isNotEmpty()
            orbitColors = intArrayOf(c[0], c[1], c[2], c[0], if (custom) ColorUtils.blendARGB(Tone.lighten(c[1], 0.3f), c[2], 0.5f) else AvatarFxRenderer.LAVENDER)
        }
        for (i in orbitColors.indices) {
            val phiDeg = orbitPhase + i * (360f / orbitColors.size)
            for (trail in 4 downTo 0) {
                val phi = Math.toRadians((phiDeg - trail * 7f).toDouble())
                val depth = sin(phi).toFloat()
                if ((depth >= 0f) != front) continue
                val ex = rx * cos(phi).toFloat()
                val ey = ry * depth
                val x = ex * ct - ey * st
                val y = ex * st + ey * ct + centerY
                val near = (depth + 1f) / 2f
                if (trail == 0) {
                    val tw = 0.75f + 0.25f * sin(now / 380f + i * 1.9f)
                    val size = u * ORBIT_SIZES[i] * (0.6f + 0.5f * near) * tw * e
                    starGlowed(canvas, x, y, size, orbitColors[i], (0.5f + 0.5f * near) * ea)
                } else {
                    fill.shader = null
                    fill.color = orbitColors[i]
                    fill.alpha = ((0.55f - trail * 0.11f) * (0.4f + 0.6f * near) * 255 * ea).toInt().coerceIn(0, 255)
                    canvas.drawCircle(x, y, u * 0.0065f * (1.1f - trail * 0.18f) * (0.6f + 0.4f * near), fill)
                }
            }
        }
    }

    private fun starGlowed(canvas: Canvas, x: Float, y: Float, size: Float, color: Int, alpha: Float) {
        if (size < dp(0.8f)) return
        glow(canvas, x, y, size * 1.8f, color, alpha)
        AvatarShapes.sparkle(path, x, y, size)
        fill.shader = RadialGradient(x, y, size, intArrayOf(Color.WHITE, color), floatArrayOf(0.15f, 0.75f), Shader.TileMode.CLAMP)
        fill.alpha = (alpha * 255).toInt().coerceIn(0, 255)
        canvas.drawPath(path, fill)
        fill.shader = null
    }

    private fun glow(canvas: Canvas, x: Float, y: Float, r: Float, color: Int, alpha: Float) {
        if (r <= 0f || alpha <= 0.01f) return
        fill.shader = RadialGradient(x, y, r, intArrayOf(ColorUtils.setAlphaComponent(color, (alpha.coerceIn(0f, 1f) * 150).toInt()), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        fill.alpha = 255
        canvas.drawCircle(x, y, r, fill)
        fill.shader = null
    }

    internal companion object {
        val SIDES = floatArrayOf(-1f, 1f)

        val HALO_GLOW = Color.rgb(255, 196, 84)
        val HALO_BACK = Color.rgb(255, 214, 128)
        val HALO_FRONT = Color.rgb(255, 238, 190)

        val HORN_BASE = Color.rgb(46, 20, 96)
        val HORN_MID = Color.rgb(150, 44, 200)
        val HORN_TIP = Color.rgb(246, 150, 240)

        val EAR_BASE = Color.rgb(26, 32, 42)
        val EAR_TOP = Color.rgb(52, 40, 92)
        val EAR_RIM = Color.rgb(167, 139, 250)
        val EAR_INNER_TOP = Color.rgb(249, 128, 196)
        val EAR_INNER_BASE = Color.argb(40, 124, 58, 237)

        val BAND_DARK = Color.rgb(30, 27, 64)
        val BAND_PAD = Color.rgb(46, 38, 92)
        val BAND_LIGHT = Color.rgb(129, 120, 240)
        val NEON_CYAN = Color.rgb(34, 211, 238)
        val CUSHION = Color.rgb(40, 28, 74)
        val SHELL_TOP = Color.rgb(96, 226, 250)
        val SHELL_BOTTOM = Color.rgb(88, 80, 236)
        val CUP_CAP = Color.rgb(17, 20, 48)
        val NOTE_LAV = Color.rgb(196, 181, 253)

        val FRAME_A = Color.rgb(196, 181, 253)
        val FRAME_B = Color.rgb(34, 211, 238)

        val CAP_SKULL_TOP = Color.rgb(49, 44, 120)
        val CAP_SKULL_BOTTOM = Color.rgb(30, 27, 72)
        val CAP_EDGE = Color.rgb(16, 14, 44)
        val CAP_TOP_A = Color.rgb(76, 70, 200)
        val CAP_TOP_B = Color.rgb(46, 40, 128)
        val CAP_TOP_C = Color.rgb(30, 27, 80)
        val CAP_RIM = Color.rgb(165, 180, 252)
        val TASSEL = Color.rgb(255, 204, 92)
        val TASSEL_DARK = Color.rgb(214, 140, 30)

        val BOW_LIGHT = Color.rgb(255, 170, 220)
        val BOW_MID = Color.rgb(244, 100, 176)
        val BOW_DARK = Color.rgb(190, 36, 118)
        val BOW_LINE = Color.rgb(140, 20, 90)
        val CROWN_LIGHT = Color.rgb(255, 238, 150)
        val CROWN_MID = Color.rgb(250, 190, 50)
        val CROWN_DARK = Color.rgb(200, 120, 16)
        val CROWN_BACK = Color.rgb(150, 88, 12)
        val CROWN_LINE = Color.rgb(120, 66, 0)
        val GEM_MAGENTA = Color.rgb(236, 72, 153)
        val STEM_DARK = Color.rgb(22, 128, 74)
        val STEM_LIGHT = Color.rgb(134, 239, 172)
        val LEAF_LIGHT = Color.rgb(163, 245, 190)
        val PETAL = Color.rgb(249, 168, 212)
        val PETAL_CENTER = Color.rgb(253, 224, 71)
        val STACHE_LIGHT = Color.rgb(248, 245, 255)
        val STACHE_DARK = Color.rgb(196, 181, 253)
        val STACHE_LINE = Color.rgb(109, 80, 190)

        // default look of the cat headphones: violet cups and band, pink backlight and ears
        val CAT_CUPS = Color.rgb(96, 58, 170)
        val CAT_BAND = Color.rgb(52, 36, 88)
        val CAT_NEON = Color.rgb(255, 96, 196)
        val CAT_EAR_INNER = Color.rgb(255, 128, 206)
        val CAT_PHONES_DEFAULTS = mapOf(K.MAIN to CAT_CUPS, K.TRIM to CAT_BAND, K.ACCENT to CAT_NEON)

        val ORBIT_COLORS = intArrayOf(AvatarFxRenderer.GOLD, AvatarFxRenderer.CYAN, AvatarFxRenderer.PINK, AvatarFxRenderer.GOLD, AvatarFxRenderer.LAVENDER)
        val ORBIT_SIZES = floatArrayOf(0.05f, 0.036f, 0.044f, 0.03f, 0.04f)
    }
}
