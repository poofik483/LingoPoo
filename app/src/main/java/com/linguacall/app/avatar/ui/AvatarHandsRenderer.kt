package com.linguacall.app.avatar.ui

import android.graphics.Canvas
import android.graphics.Color
import com.linguacall.app.avatar.model.AvatarHandDesign
import com.linguacall.app.avatar.model.AvatarHands
import com.linguacall.app.avatar.ui.AvatarGloves.Companion.FIST
import com.linguacall.app.avatar.ui.AvatarGloves.Companion.FLAT
import com.linguacall.app.avatar.ui.AvatarGloves.Companion.OPEN
import com.linguacall.app.avatar.ui.AvatarGloves.Companion.PAW
import com.linguacall.app.avatar.ui.AvatarGloves.Companion.PEACE
import com.linguacall.app.avatar.ui.AvatarGloves.Companion.POINT
import com.linguacall.app.avatar.ui.AvatarGloves.Companion.ROCK
import com.linguacall.app.avatar.ui.AvatarGloves.Companion.THUMB
import com.linguacall.app.avatar.ui.AvatarPose.Companion as P
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The hands slot ([AvatarHands]): two gloves held in a static pose. Layout is in head radii around the head
 * center (+y down, the chin at y ≈ 1), converted with the live core radius, so the hands breathe and scale
 * with the head.
 *
 * Living details, all additive on top of the pose:
 * - hands on the face (cheeks, chin…) follow the head tilt and the face shift; hands at the chest or hanging
 *   at the sides only follow a third of the tilt, like a body under a nodding head;
 * - they lag behind hops on a spring, get kicked up by joy / surprise, shake with anger, droop with sadness
 *   (the rig's EARS value) and gesture on syllables while the avatar speaks;
 * - some poses have an idle loop (waving, tapping index fingers, kneading paws, arms swaying as they hang…);
 * - asleep, the hands sink into a relaxed rest; changing the pose morphs the hands over to the new one;
 * - an expression that draws its own gloves ([ExpressionClip.handsIn]) makes the static hand on that side
 *   step out of the way and come back after it.
 *
 * Touch (driven by [CallAvatarView]'s touch handling, coordinates in px around the head center): a glove squashes
 * under the finger; a quick tap on it is a high five; holding and dragging a glove pulls it along and it springs
 * back on release; holding anywhere else makes the nearest hand reach for the finger and point at it (the other
 * one leans along); a poke on the face brings a hand over to rub the spot. Two fingers move both hands at
 * once. Asleep, a touched hand only twitches.
 *
 * Canvas contract: translated to the avatar center, inside the body transform, NOT tilted (tilt is applied
 * per hand). [drawHands] runs after everything on the face.
 */
internal class AvatarHandsRenderer(density: Float, private val gloves: AvatarGloves) : AccessoryPainter(density) {

    /**
     * Which shape every pose is drawn with — see [AvatarHandDesign].
     * Applied last, after the pose and all the touch/reach overrides have
     * picked a kind, so choosing paws really does mean paws everywhere
     * rather than only where the pose happened to allow it.
     */
    var design: AvatarHandDesign = AvatarHandDesign.GLOVES

    /** One glove of the layout, in head radii (see class doc). */
    private class Hand {
        var x = 0f
        var y = 0f
        var angle = 0f
        var size = 1f
        var kind = FIST
        var mirror = false
        /** 0 hangs with the body … 1 follows the head (hands touching the face). */
        var face = 0f
        var alpha = 1f

        fun set(x: Float, y: Float, angle: Float, kind: Int, mirror: Boolean, size: Float = 1f, face: Float = 0f) {
            this.x = x; this.y = y; this.angle = angle; this.kind = kind; this.mirror = mirror; this.size = size; this.face = face; alpha = 1f
        }

        fun copy(o: Hand) {
            x = o.x; y = o.y; angle = o.angle; size = o.size; kind = o.kind; mirror = o.mirror; face = o.face; alpha = o.alpha
        }
    }

    /** [0] = on the viewer's left, [1] = on the right. */
    private val hands = arrayOf(Hand(), Hand())
    private val from = arrayOf(Hand(), Hand())
    private val next = arrayOf(Hand(), Hand())

    private var worn = AvatarHands.NONE
    private var previous = AvatarHands.NONE
    private var changedAt = Long.MIN_VALUE / 2

    // secondary motion
    private val lag = Spring(150f, 10f, 0.12f)
    private val hop = arrayOf(Spring(120f, 7f, 0.5f), Spring(120f, 7f, 0.5f))
    private val shake = Spring(420f, 9f, 0.2f)
    private val spread = Spring(90f, 8f, 0.4f)
    private var now = 0L
    /** [now] folded to an hour, so float phases stay precise however long the device has been up. */
    private val tms: Float get() = (now % 3_600_000L).toFloat()
    private var amp = 0f
    private var sleep = 0f
    private var talking = 0f

    /** Per side (see [hands]): how much the playing expression uses its own glove there, 0…1. */
    val clipHands = FloatArray(2)

    // ================================================================= touch

    /** Where each glove was drawn last frame (px around the head center, inside the body transform) — for hit tests. */
    private val drawnX = FloatArray(2)
    private val drawnY = FloatArray(2)
    private val drawnSize = FloatArray(2)
    private val drawnAngle = FloatArray(2)
    private val drawnAlpha = FloatArray(2)
    private var lastR = 0f
    private var dt = 0.016f

    // touch offsets of each glove: springs in px / degrees, stiff while something holds them, bouncy on the way back
    private val offX = FloatArray(2)
    private val velX = FloatArray(2)
    private val offY = FloatArray(2)
    private val velY = FloatArray(2)
    private val offA = FloatArray(2)
    private val velA = FloatArray(2)
    private val press = FloatArray(2)
    private val pressVel = FloatArray(2)
    private val pressTarget = FloatArray(2)

    // each glove is held independently, so two fingers can pull both hands at once
    private val grabbed = BooleanArray(2)
    private val grabX = FloatArray(2)
    private val grabY = FloatArray(2)
    private val grabDragged = BooleanArray(2)
    private var reachOn = false
    private var reachHand = -1
    private var reachX = 0f
    private var reachY = 0f
    private var reachAmt = 0f
    private var leanX = 0f
    private var leanY = 0f
    private val highFiveAt = LongArray(2) { Long.MIN_VALUE / 2 }
    private val highFiveX = FloatArray(2)
    private val highFiveY = FloatArray(2)
    private val rubAt = LongArray(2) { Long.MIN_VALUE / 2 }
    private val rubX = FloatArray(2)
    private val rubY = FloatArray(2)
    private val twitchAt = LongArray(2) { Long.MIN_VALUE / 2 }

    private val awake: Boolean get() = sleep < 0.5f

    /** 0…1: a glove is being held and dragged right now (the view reads it for the face). */
    val holding: Float get() = if ((grabbed[0] && grabDragged[0]) || (grabbed[1] && grabDragged[1])) 1f else 0f

    /** Whether glove [i] is being held by a finger. */
    fun isHeld(i: Int): Boolean = i in 0..1 && grabbed[i]

    /** The glove under ([x], [y]) (px around the head center, see [drawHands]), ignoring [skip], or −1. */
    fun handAt(x: Float, y: Float, skip: Int = -1): Int {
        if (worn == AvatarHands.NONE) return -1
        var best = -1
        var bestD = Float.MAX_VALUE
        for (i in 0..1) {
            if (i == skip || drawnAlpha[i] < 0.35f) continue
            val s = drawnSize[i]
            // the glove's middle sits a little towards its fingers
            val a = Math.toRadians(drawnAngle[i].toDouble())
            val cx = drawnX[i] + sin(a).toFloat() * s * 0.45f
            val cy = drawnY[i] - cos(a).toFloat() * s * 0.45f
            val d = hypot(x - cx, y - cy)
            if (d < s * 1.9f && d < bestD) {
                best = i
                bestD = d
            }
        }
        return best
    }

    /** A finger went down on glove [i]: it squashes and gets held (asleep it only twitches). */
    fun press(i: Int, x: Float, y: Float) {
        if (i !in 0..1) return
        if (!awake) {
            twitchAt[i] = now
            return
        }
        grabbed[i] = true
        grabX[i] = x
        grabY[i] = y
        grabDragged[i] = false
        pressTarget[i] = 1f
        pressVel[i] += 10f
    }

    /** The finger holding glove [i] moved: the glove follows it. */
    fun drag(i: Int, x: Float, y: Float) {
        if (i !in 0..1 || !grabbed[i]) return
        grabX[i] = x
        grabY[i] = y
        grabDragged[i] = true
        pressTarget[i] = 0.35f
    }

    /** The finger holding glove [i] lifted: a tap without dragging is a high five, otherwise the glove springs back. */
    fun release(i: Int, tap: Boolean, x: Float, y: Float) {
        if (i !in 0..1 || !grabbed[i]) return
        grabbed[i] = false
        pressTarget[i] = 0f
        if (tap) {
            highFiveAt[i] = now
            highFiveX[i] = x
            highFiveY[i] = y
        } else {
            // let go: a little wobble on the way back
            velA[i] += (if (i == 0) -1f else 1f) * 220f
        }
    }

    /** A finger held somewhere else on the avatar: the nearest hand reaches for it. */
    fun reach(x: Float, y: Float) {
        if (worn == AvatarHands.NONE) return
        val side = if (x < 0f) 0 else 1
        // switch hands only once the finger is well over on the other side
        if (!reachOn || reachHand < 0 || (side != reachHand && abs(x) > 0.3f * lastR)) reachHand = side
        if (drawnAlpha[reachHand] < 0.35f) reachHand = 1 - reachHand
        reachOn = true
        reachX = x
        reachY = y
    }

    fun endReach() {
        reachOn = false
    }

    /** The face got poked at ([x], [y]): the hand on that side comes over and rubs the spot. */
    fun onFacePoke(x: Float, y: Float) {
        if (worn == AvatarHands.NONE || !awake) return
        var i = if (x < 0f) 0 else 1
        if (drawnAlpha[i] < 0.35f || grabbed[i]) i = 1 - i
        if (drawnAlpha[i] < 0.35f || grabbed[i]) return
        rubAt[i] = now
        rubX[i] = x
        rubY[i] = y
    }

    /** A tap on the body that missed the face and the hands: the hands flinch. */
    fun onBodyTap(x: Float, y: Float) {
        if (worn == AvatarHands.NONE) return
        spread.kick(if (awake) 2.2f else 0.8f)
        hop[0].kick(-1.2f); hop[1].kick(-1.2f)
    }

    /** Shortest turn from one angle to another, degrees. */
    private fun turn(d: Float): Float = ((d % 360f) + 540f) % 360f - 180f

    fun onHandsChanged(old: AvatarHands, new: AvatarHands, now: Long) {
        // morph from wherever the hands are drawn right now
        for (i in 0..1) from[i].copy(hands[i])
        previous = old
        worn = new
        changedAt = now
        if (old == AvatarHands.NONE) onEquip(now)
    }

    fun onExpression(expression: CallAvatarView.Expression) {
        when (expression) {
            CallAvatarView.Expression.HAPPY, CallAvatarView.Expression.EXCITED, CallAvatarView.Expression.LAUGHING,
            CallAvatarView.Expression.HOLD_LAUGH, CallAvatarView.Expression.LOVE -> { hop[0].kick(-2.6f); hop[1].kick(-2.2f) }
            CallAvatarView.Expression.SURPRISED -> { hop[0].kick(-2.8f); hop[1].kick(-2.8f); spread.kick(2.4f) }
            CallAvatarView.Expression.ANGRY, CallAvatarView.Expression.ANNOYED, CallAvatarView.Expression.POUT -> shake.kick(4f)
            CallAvatarView.Expression.SHY, CallAvatarView.Expression.FLUSTERED, CallAvatarView.Expression.AWKWARD -> spread.kick(-2f)
            else -> Unit
        }
    }

    fun step(m: AccessoryMotion, pose: AvatarPose) {
        now = m.now
        dt = m.dt
        val wantReach = if (reachOn && !grabbed[0] && !grabbed[1] && awake && worn != AvatarHands.NONE) 1f else 0f
        reachAmt += (wantReach - reachAmt) * min(1f, m.dt * 7f)
        for (i in 0..1) {
            pressVel[i] += (-420f * (press[i] - pressTarget[i]) - 20f * pressVel[i]) * m.dt
            press[i] = (press[i] + pressVel[i] * m.dt).coerceIn(-0.6f, 1.4f)
        }
        amp = m.amplitude
        sleep = m.sleep
        val speaking = if (m.mode == CallAvatarView.Mode.SPEAKING && m.amplitude > 0.06f) 1f else 0f
        talking += (speaking - talking) * min(1f, m.dt * 5f)
        lag.step(m.dt, -m.bodyAcc * 0.8f)
        for (h in hop) h.step(m.dt, 0f)
        shake.step(m.dt, 0f)
        spread.step(m.dt, 0f)
    }

    // ================================================================= layout

    private fun rest(h: Hand, side: Float) = h.set(side * 0.34f, 1.14f, -side * 38f, FIST, side > 0f)

    /** Both hands mirrored: the left one at −[x] with [angle] (+ leans towards the middle). */
    private fun sym(out: Array<Hand>, x: Float, y: Float, angle: Float, kind: Int, size: Float = 1f, face: Float = 0f) {
        out[0].set(-x, y, angle, kind, false, size, face)
        out[1].set(x, y, -angle, kind, true, size, face)
    }

    /** The pose's hands at time [t] (ms), with its idle loop. */
    private fun layout(pose: AvatarHands, t: Float, out: Array<Hand>) {
        val ph = t / 1000f * 2f * PI.toFloat()
        when (pose) {
            AvatarHands.NONE -> { sym(out, 0.34f, 1.6f, 38f, FIST); out[0].alpha = 0f; out[1].alpha = 0f }
            AvatarHands.DOWN -> {
                // arms simply hanging at the sides, wrists up, knuckles out, swaying a touch
                val sway = 2.6f * sin(ph * 0.4f)
                sym(out, 0.82f, 1.4f, 187f, FIST, 0.95f)
                out[0].angle += sway; out[1].angle += sway
                out[0].y += 0.012f * sin(ph * 0.4f); out[1].y -= 0.012f * sin(ph * 0.4f)
            }
            AvatarHands.UP -> {
                // the same hanging arms, but wrists rolled the other way so the fingers point up
                val sway = 2.6f * sin(ph * 0.4f)
                sym(out, 0.82f, 1.4f, 7f, FIST, 0.95f)
                out[0].angle += sway; out[1].angle += sway
                out[0].y += 0.012f * sin(ph * 0.4f); out[1].y -= 0.012f * sin(ph * 0.4f)
            }
            AvatarHands.IN -> {
                // wrists turned diagonally, fingers aimed up and inward at the face — halfway between
                // straight up and pointing flat sideways, so it reads as "towards you", not across the body
                val sway = 2.6f * sin(ph * 0.4f)
                sym(out, 0.82f, 1.4f, 48f, FIST, 0.95f)
                out[0].angle += sway; out[1].angle += sway
                out[0].y += 0.012f * sin(ph * 0.4f); out[1].y -= 0.012f * sin(ph * 0.4f)
            }
            AvatarHands.RELAXED -> {
                // loosely in front of the body, not quite touching — the everyday resting stance
                val drift = 0.014f * sin(ph * 0.45f)
                out[0].set(-0.5f, 1.3f + drift, 154f, FIST, false, 0.95f)
                out[1].set(0.52f, 1.33f - drift, -149f, FIST, true, 0.95f)
            }
            AvatarHands.RELAXED_UP -> {
                // the same loose resting stance, fingers turned up instead of down
                val drift = 0.014f * sin(ph * 0.45f)
                out[0].set(-0.5f, 1.3f + drift, -26f, FIST, false, 0.95f)
                out[1].set(0.52f, 1.33f - drift, 31f, FIST, true, 0.95f)
            }
            AvatarHands.RELAXED_IN -> {
                // the same loose resting stance, fingers angled up and inward towards the face
                val drift = 0.014f * sin(ph * 0.45f)
                out[0].set(-0.5f, 1.3f + drift, 58f, FIST, false, 0.95f)
                out[1].set(0.52f, 1.33f - drift, -63f, FIST, true, 0.95f)
            }
            AvatarHands.ONE_DOWN -> {
                // one hand hanging, the other resting at the chest
                val drift = 0.012f * sin(ph * 0.5f)
                out[0].set(-0.84f, 1.38f + drift, 184f + 2.4f * sin(ph * 0.4f), FIST, false, 0.95f)
                out[1].set(0.38f, 1.2f - drift, -64f, FIST, true, 0.95f)
            }
            AvatarHands.CLASSIC -> {
                val nod = 0.02f * sin(ph * 0.55f)
                sym(out, 0.44f, 1.2f + nod, 58f, POINT)
            }
            AvatarHands.CALM -> {
                out[0].set(-0.18f, 1.22f, 74f, FLAT, false, 0.95f)
                out[1].set(0.18f, 1.27f, -74f, FLAT, true, 0.95f)
            }
            AvatarHands.HIPS -> {
                // palms on the waist, elbows out
                val lean = 0.015f * sin(ph * 0.45f)
                sym(out, 0.74f - lean, 1.2f, 116f, FLAT, 0.95f)
            }
            AvatarHands.CROSSED -> {
                out[0].set(-0.15f, 1.02f, -42f, FLAT, false, 0.95f)
                out[1].set(0.15f, 1.02f, 42f, FLAT, true, 0.95f)
            }
            AvatarHands.CHIN -> {
                val sway = 3f * sin(ph * 0.4f)
                sym(out, 0.2f, 0.98f, 24f, FIST, 1f, 1f)
                out[0].angle += sway; out[1].angle += sway
            }
            AvatarHands.CHEEKS -> {
                val squish = 0.025f * max(0f, sin(ph * 0.5f))
                sym(out, 0.93f - squish, 0.6f, 10f, FLAT, 1f, 1f)
            }
            AvatarHands.PAWS -> {
                val knead = sin(ph * 0.9f)
                sym(out, 0.3f, 1.03f, 12f, PAW, 0.95f, 0.2f)
                out[0].y -= 0.03f * max(0f, knead); out[1].y -= 0.03f * max(0f, -knead)
            }
            AvatarHands.POKE -> {
                // index fingers tapping together, like 👉👈
                val tap = abs(sin(ph * 0.9f)).let { it * it } * 0.05f
                sym(out, 0.58f + tap, 1.12f, 90f, POINT)
            }
            AvatarHands.COVER_MOUTH -> {
                val giggle = 0.012f * sin(ph * 2.2f) * max(0f, sin(ph * 0.35f))
                out[0].set(-0.22f, 0.88f + giggle, 9f, FLAT, false, 1f, 1f)
                out[1].set(0.22f, 0.9f + giggle, -9f, FLAT, true, 1f, 1f)
            }
            AvatarHands.WAVE -> {
                val w = 14f * sin(ph * 1.6f)
                out[0].set(-1.18f, 0.2f, -14f + w, OPEN, false, 1f, 0.4f)
                out[1].set(1.18f, 0.2f, 14f + w, OPEN, true, 1f, 0.4f)
            }
            AvatarHands.BYE -> {
                out[1].set(1.12f, 0.28f, 12f + 16f * sin(ph * 1.7f), OPEN, true, 1f, 0.4f)
                rest(out[0], -1f)
            }
            AvatarHands.PEACE -> {
                val b = 0.02f * sin(ph * 0.8f)
                out[0].set(-1.1f, 0.56f + b, -12f, PEACE, false, 1f, 0.7f)
                out[1].set(1.1f, 0.56f - b, 12f, PEACE, true, 1f, 0.7f)
            }
            AvatarHands.THUMBS_UP -> {
                val pump = 0.035f * max(0f, sin(ph * 0.8f)).let { it * it }
                sym(out, 0.44f, 1.06f - pump, -6f, THUMB)
            }
            AvatarHands.ROCK -> {
                val bang = 0.03f * abs(sin(ph * 0.9f))
                sym(out, 0.96f, 0.76f - bang, -14f, ROCK, 1f, 0.3f)
            }
            AvatarHands.IDEA -> {
                out[1].set(1.04f, 0.3f, 6f + 4f * sin(ph * 0.8f), POINT, true, 1f, 0.4f)
                rest(out[0], -1f)
            }
            AvatarHands.POINT_YOU -> {
                val poke = 0.025f * max(0f, sin(ph * 0.7f))
                out[1].set(0.56f - poke, 1.02f + poke, -146f, POINT, true, 1.12f)
                rest(out[0], -1f)
            }
            AvatarHands.SURPRISE -> {
                val tremble = 0.006f * sin(ph * 7f)
                out[0].set(-0.46f + tremble, 0.84f, 12f, OPEN, false, 0.85f, 1f)
                out[1].set(0.46f - tremble, 0.84f, -12f, OPEN, true, 0.85f, 1f)
            }
            AvatarHands.SHRUG -> {
                val lift = 0.07f * Ease.smooth(max(0f, sin(ph * 0.42f)))
                sym(out, 1.1f, 0.95f - lift, -72f, OPEN)
            }
            AvatarHands.HUG -> {
                val come = 7f * sin(ph * 0.6f)
                sym(out, 1.14f, 0.66f, -40f + come, OPEN, 1f, 0.2f)
            }
            AvatarHands.YAY -> {
                val jazz = 6f * sin(ph * 3f)
                out[0].set(-1.06f, -0.32f, -20f + jazz, OPEN, false, 1f, 0.3f)
                out[1].set(1.06f, -0.32f, 20f + jazz, OPEN, true, 1f, 0.3f)
            }
        }
    }

    // ================================================================= hands

    fun drawHands(canvas: Canvas, pose: AvatarPose, u: Float, coreR: Float) {
        if (worn == AvatarHands.NONE && now - changedAt > MORPH_MS) return
        val t = (now - changedAt).toFloat()
        layout(worn, tms, next)
        val f = Ease.smooth(t / MORPH_MS)
        if (f < 1f) {
            for (i in 0..1) {
                val h = hands[i]
                val a = from[i]
                val b = next[i]
                val appear = previous == AvatarHands.NONE
                h.copy(b)
                if (appear) {
                    val e = Ease.outBack((t / EQUIP_MS).coerceIn(0f, 1f), 2f)
                    h.y = b.y + (1f - e) * 0.5f
                    h.size = b.size * (0.5f + 0.5f * e)
                    h.alpha = b.alpha * (t / 160f).coerceIn(0f, 1f)
                } else {
                    h.x = Ease.lerp(a.x, b.x, f)
                    h.y = Ease.lerp(a.y, b.y, f) - 0.12f * sin(f * PI.toFloat())
                    h.angle = Ease.lerp(a.angle, b.angle, f)
                    h.face = Ease.lerp(a.face, b.face, f)
                    h.alpha = Ease.lerp(a.alpha, b.alpha, f)
                    // the shape changes halfway, hidden in a quick squeeze (hands leaving keep theirs)
                    val keep = f < 0.5f || worn == AvatarHands.NONE
                    h.kind = if (keep) a.kind else b.kind
                    h.mirror = if (keep) a.mirror else b.mirror
                    h.size = Ease.lerp(a.size, b.size, f) * (1f - 0.22f * sin(f * PI.toFloat()))
                }
            }
        } else {
            for (i in 0..1) hands[i].copy(next[i])
        }
        val r = coreR
        lastR = r
        // leaning towards a held finger
        run {
            val lx = reachX * 0.08f * reachAmt
            val ly = (reachY - 0.6f * r) * 0.08f * reachAmt
            val l = hypot(lx, ly)
            val cap = 0.14f * r
            val k = if (l > cap) cap / l else 1f
            leanX = lx * k
            leanY = ly * k
        }
        val tilt = pose[P.TILT]
        val faceY = pose[P.FACE_Y] * u
        val ears = pose[P.EARS].coerceIn(-1f, 1f)
        val breath = sin(now % 3200 / 3200f * 2f * PI.toFloat())
        val relax = Ease.smooth(sleep)
        val syll = tms / 1000f * 2f * PI.toFloat() * 3.4f

        for (i in 0..1) {
            val h = hands[i]
            val side = if (i == 0) -1f else 1f
            val clip = clipHands[i].coerceIn(0f, 1f)
            val alpha = h.alpha * (1f - clip)
            drawnAlpha[i] = alpha
            if (alpha <= 0.01f) continue
            var x = h.x * (1f + 0.3f * spread.x) + shake.x * 0.4f * sin(tms / 26f + i)
            var y = h.y
            var angle = h.angle
            var kind = h.kind
            var squeeze = 1f
            // asleep: sink into a relaxed rest in front of the chest, gestures curl into soft fists
            if (relax > 0f) {
                x = Ease.lerp(x, side * 0.3f, relax * 0.85f)
                y = Ease.lerp(y, 1.2f, relax * 0.85f)
                angle = Ease.lerp(angle, -side * 58f, relax * 0.7f)
                if (kind != FLAT && kind != PAW && kind != FIST) {
                    if (relax > 0.5f) kind = FIST
                    squeeze = 1f - 0.25f * sin(relax * PI.toFloat())
                }
            }
            val bodyish = 1f - h.face
            y += bodyish * (0.014f * breath + lag.x * u / r) + hop[i].x * 0.45f * (0.3f + 0.7f * bodyish)
            // sad droops a lot, joy lifts a little (so raised hands don't cover the mouth)
            y -= ears * (if (ears < 0f) 0.1f else 0.035f) * bodyish
            angle -= side * ears * 6f * bodyish
            // gesturing while talking
            if (talking > 0.01f) {
                val g = talking * amp.coerceIn(0f, 1f)
                y -= g * 0.06f * max(0f, sin(syll + i * 1.9f)) * bodyish
                angle += g * 5f * sin(syll * 0.5f + i)
            }
            // the expression's own glove takes over on this side
            y += clip * 0.45f
            var px = x * r
            var py = y * r + h.face * faceY
            val handTilt = tilt * (0.33f + 0.67f * h.face)
            if (handTilt != 0f) {
                // chest hands turn around the neck, hands on the face around the head's center
                val pivot = (1f - h.face) * NECK * r
                val rad = Math.toRadians(handTilt.toDouble())
                val c = cos(rad).toFloat()
                val s = sin(rad).toFloat()
                val dy = py - pivot
                val rx = px * c - dy * s
                val ry = px * s + dy * c + pivot
                px = rx; py = ry
            }
            val size = GLOVE * r * h.size * (1f - 0.25f * clip) * squeeze
            var fa = angle + handTilt
            var drawKind = kind
            var scale = 1f

            // --- touch: targets for this glove's offset springs
            var tx = leanX
            var ty = leanY
            var ta = 0f
            var held = reachAmt > 0.01f
            if (grabbed[i]) {
                // pulled along by the finger (a leash of ~1.5 head radii), swinging with the motion
                val dx = grabX[i] - px
                val dy = grabY[i] - py
                val len = hypot(dx, dy)
                val k = if (len > 1.5f * r) 1.5f * r / len else 1f
                tx = dx * k
                ty = dy * k
                ta = (velX[i] * 0.04f).coerceIn(-28f, 28f)
                if (grabDragged[i] && drawKind != PAW) drawKind = FIST
                held = true
            } else if (reachAmt > 0.01f && i == reachHand) {
                // reaching for the finger and pointing at it
                val dx = reachX - px
                val dy = reachY - py
                val len = hypot(dx, dy)
                if (len > 1f) {
                    val move = min(len * 0.4f, 0.6f * r) * reachAmt
                    tx += dx / len * move
                    ty += dy / len * move
                    val point = Math.toDegrees(atan2(dx, -dy).toDouble()).toFloat()
                    ta += turn(point - fa) * 0.8f * reachAmt
                    if (reachAmt > 0.4f && drawKind != PAW) drawKind = POINT
                }
            }
            val hf = (now - highFiveAt[i]).toFloat()
            if (hf in 0f..HIGH_FIVE_MS) {
                // open palm, up, towards the finger — pop!
                val w = Ease.window(hf, 0f, 90f, 330f, HIGH_FIVE_MS)
                val dx = highFiveX[i] - px
                val dy = highFiveY[i] - py
                val len = hypot(dx, dy)
                val k = if (len * 0.35f > 0.4f * r) 0.4f * r / len else 0.35f
                tx += dx * k * w
                ty += dy * k * w
                ta += turn(-fa) * w
                if (w > 0.25f) drawKind = OPEN
                scale *= 1f + 0.28f * Ease.popWindow(hf, 0f, 150f, 260f, HIGH_FIVE_MS)
                held = true
            }
            val rb = (now - rubAt[i]).toFloat()
            if (rb in 0f..RUB_MS) {
                // palm over the poked spot, rubbing in little circles
                val w = Ease.window(rb, 0f, 160f, 720f, RUB_MS)
                val c = rb / 1000f * 2f * PI.toFloat() * 3.2f
                val gx = rubX[i] + cos(c) * 0.06f * r
                val gy = rubY[i] + 0.16f * r + sin(c) * 0.04f * r
                tx = Ease.lerp(tx, gx - px, w)
                ty = Ease.lerp(ty, gy - py, w)
                ta = Ease.lerp(ta, turn(-side * 18f - fa), w)
                if (w > 0.3f) drawKind = FLAT
                held = true
            }
            val tw = (now - twitchAt[i]).toFloat()
            if (tw in 0f..450f) ta += 12f * sin(tw / 38f) * (1f - tw / 450f)

            val kk = if (held) 320f else 150f
            val dd = if (held) 30f else 10f
            velX[i] += (-kk * (offX[i] - tx) - dd * velX[i]) * dt
            velY[i] += (-kk * (offY[i] - ty) - dd * velY[i]) * dt
            velA[i] += (-kk * 0.8f * (offA[i] - ta) - dd * velA[i]) * dt
            offX[i] = (offX[i] + velX[i] * dt).coerceIn(-3f * r, 3f * r)
            offY[i] = (offY[i] + velY[i] * dt).coerceIn(-3f * r, 3f * r)
            offA[i] = (offA[i] + velA[i] * dt).coerceIn(-200f, 200f)
            px += offX[i]
            py += offY[i]
            fa += offA[i]
            val drawSize = size * scale * (1f - 0.16f * press[i])
            drawnX[i] = px
            drawnY[i] = py
            drawnSize[i] = drawSize
            drawnAngle[i] = fa
            // Last word on the shape: after the pose and every touch/reach
            // override have had theirs, so "paws" means paws in every pose.
            if (design == AvatarHandDesign.PAWS) drawKind = PAW
            gloves.draw(canvas, px, py, drawSize, fa, drawKind, h.mirror, alpha)
            if (hf in 60f..480f) highFiveBurst(canvas, px, py, drawSize, fa, (hf - 60f) / 420f, alpha)
        }
    }

    // ================================================================= sparks

    /** "Clap!" lines fanning out over the palm of a high five; [p] 0…1. */
    private fun highFiveBurst(canvas: Canvas, x: Float, y: Float, s: Float, angle: Float, p: Float, alpha: Float) {
        val a = alpha * (1f - p) * (1f - p)
        if (a <= 0.01f) return
        val grow = Ease.outCubic(p)
        val c = Tone.lighten(gloves.glowColor, 0.45f)
        stroke.shader = null
        stroke.color = c
        stroke.strokeWidth = dp(2.4f)
        for (k in -2..2) {
            val ang = Math.toRadians((angle + k * 32f).toDouble())
            val dx = sin(ang).toFloat()
            val dy = -cos(ang).toFloat()
            val r0 = s * (2.1f + 0.5f * grow)
            val r1 = r0 + s * 0.7f * (1f - 0.5f * p)
            stroke.alpha = a255(a)
            canvas.drawLine(x + dx * r0, y + dy * r0, x + dx * r1, y + dy * r1, stroke)
        }
        val ang = Math.toRadians(angle.toDouble())
        val sx = x + sin(ang).toFloat() * s * (2.2f + 1.2f * grow) + s * 0.9f
        val sy = y - cos(ang).toFloat() * s * (2.2f + 1.2f * grow)
        glow(canvas, sx, sy, s * 0.9f, AvatarFxRenderer.GOLD, a)
        AvatarShapes.sparkle(path, sx, sy, s * 0.42f * (0.6f + 0.4f * grow))
        fill.shader = null
        fill.color = Color.WHITE
        fill.alpha = a255(a)
        canvas.drawPath(path, fill)
    }

    private companion object {
        /** Glove palm radius in head radii. */
        const val GLOVE = 0.27f
        /** Where the neck would be (head radii below the head's center): hands held at the chest turn around it. */
        const val NECK = 0.9f
        const val MORPH_MS = 380f
        const val HIGH_FIVE_MS = 650f
        const val RUB_MS = 1000f
        const val EQUIP_MS = 420f
    }
}
