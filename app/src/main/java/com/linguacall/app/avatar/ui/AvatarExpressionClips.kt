package com.linguacall.app.avatar.ui

import android.graphics.Canvas
import com.linguacall.app.avatar.ui.AvatarPose.Companion as P
import com.linguacall.app.avatar.ui.Ease.lerp
import com.linguacall.app.avatar.ui.Ease.popWindow
import com.linguacall.app.avatar.ui.Ease.wave
import com.linguacall.app.avatar.ui.Ease.window
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * One authored expression: [pose] writes absolute rig values for local
 * time `t` (ms since start) on top of a neutral pose, [drawFx] draws the
 * floating extras (canvas at the avatar center, not tilted). Every clip
 * is choreographed as anticipation → action with overshoot → a living
 * hold (sway/bob, never frozen) → a soft return to neutral by
 * [durationMs], so the view can simply drop it once time runs out.
 */
internal abstract class ExpressionClip(val durationMs: Float) {
    /** Sleep clips run on top of the sleep layer (they nudge the sleeping pose instead of writing absolute values). */
    open val duringSleep: Boolean = false
    abstract fun pose(t: Float, p: AvatarPose)
    open fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) = Unit
    /** Extras that must sit BEHIND the head (canvas at the center, tilted) — the head then hides whatever overlaps it. */
    open fun drawFxBehind(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) = Unit
    /**
     * How much this clip shows its own glove on each side at [t] ([out] 0 = viewer's left, 1 = right; 0…1),
     * so a static hand of the hands slot on that side steps aside instead of doubling up.
     */
    open fun handsIn(t: Float, out: FloatArray) = out.fill(0f)
}

internal object ExpressionClips {

    /** Animations made from JSON (see [AvatarClipJson]), by their "custom:<id>" name — lab only: calls keep choosing among the built-in expressions. */
    private val custom = java.util.concurrent.ConcurrentHashMap<String, ExpressionClip>()

    fun registerCustom(name: String, clip: ExpressionClip) { custom[name] = clip }

    fun unregisterCustom(name: String) { custom.remove(name) }

    fun customClip(name: String): ExpressionClip? = custom[name]

    fun forExpression(e: CallAvatarView.Expression): ExpressionClip = when (e) {
        CallAvatarView.Expression.HAPPY -> Happy
        CallAvatarView.Expression.LAUGHING -> Laughing
        CallAvatarView.Expression.EXCITED -> Excited
        CallAvatarView.Expression.LOVE -> Love
        CallAvatarView.Expression.WINK -> Wink
        CallAvatarView.Expression.PLAYFUL -> Playful
        CallAvatarView.Expression.COOL -> Cool
        CallAvatarView.Expression.CURIOUS -> Curious
        CallAvatarView.Expression.THINKING -> Thinking
        CallAvatarView.Expression.CONFUSED -> Confused
        CallAvatarView.Expression.SURPRISED -> Surprised
        CallAvatarView.Expression.SHY -> Shy
        CallAvatarView.Expression.SAD -> Sad
        CallAvatarView.Expression.RELIEVED -> Relieved
        CallAvatarView.Expression.SHY_POKE -> ShyPoke
        CallAvatarView.Expression.FLUSTERED -> Flustered
        CallAvatarView.Expression.SHY_SMUG -> ShySmug
        CallAvatarView.Expression.AWKWARD -> Awkward
        CallAvatarView.Expression.CRYING -> Crying
        CallAvatarView.Expression.PLEADING -> Pleading
        CallAvatarView.Expression.ANGRY -> Angry
        CallAvatarView.Expression.NERD -> Nerd
        CallAvatarView.Expression.SMIRK -> Smirk
        CallAvatarView.Expression.EVIL -> Evil
        CallAvatarView.Expression.DROOLING -> Drooling
        CallAvatarView.Expression.HOLD_LAUGH -> HoldLaugh
        CallAvatarView.Expression.HIDE -> Hide
        CallAvatarView.Expression.GIGGLE -> Giggle
        CallAvatarView.Expression.HINT -> Hint
        CallAvatarView.Expression.SIDE_EYE -> SideEye
        CallAvatarView.Expression.POUT -> Pout
        CallAvatarView.Expression.ANNOYED -> Annoyed
        CallAvatarView.Expression.SPLASH -> Splash
        CallAvatarView.Expression.SLEEP_BUBBLE -> SleepBubble
        CallAvatarView.Expression.SLEEP_DREAM -> SleepDream
        CallAvatarView.Expression.SLEEP_STIR -> SleepStir
    }

    private fun both(p: AvatarPose, l: Int, r: Int, v: Float) { p[l] = v; p[r] = v }

    // ------------------------------------------------------------------ joy

    /** A bouncy double hop with "^ ^" eyes and an open smile. */
    private object Happy : ExpressionClip(1500f) {
        val sy = Track(0f, 1f, 90f, 0.9f, 230f, 1.08f, 360f, 0.94f, 480f, 1.03f, 600f, 0.98f, 720f, 1f)
        val sx = Track(0f, 1f, 90f, 1.08f, 230f, 0.95f, 360f, 1.05f, 480f, 0.98f, 600f, 1.01f, 720f, 1f)
        val y = Track(0f, 0f, 90f, 0.012f, 240f, -0.06f, 370f, 0.004f, 500f, -0.02f, 620f, 0f)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 60f, 220f, 1150f, 1460f)
            p[P.SCALE_Y] = sy(t); p[P.SCALE_X] = sx(t); p[P.BODY_Y] = y(t)
            both(p, P.SMILE_L, P.SMILE_R, w)
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_SMILE] = w; p[P.MOUTH_OPEN] = 0.55f * w; p[P.MOUTH_W] = 1f + 0.18f * w
            p[P.TILT] = w * 3.5f * wave(t - 560f, 900f) * window(t, 560f, 700f, 1150f, 1400f)
            p[P.GLOW] = 0.25f * w
            p[P.EARS] = 0.5f * w
        }
    }

    /** Squeezed "> <" eyes, wide mouth and rhythmic "ha-ha-ha" bounces. */
    private object Laughing : ExpressionClip(1800f) {
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 160f, 1400f, 1760f)
            val squeeze = popWindow(t, 0f, 180f, 1400f, 1680f)
            both(p, P.CHEVRON_L, P.CHEVRON_R, squeeze)
            val ha = max(0f, sin((t - 140f) / 190f * Math.PI.toFloat())) * window(t, 140f, 200f, 1250f, 1450f)
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_SMILE] = w
            p[P.MOUTH_OPEN] = w * (0.62f + 0.38f * ha); p[P.MOUTH_W] = 1f + 0.22f * w
            p[P.BODY_Y] = -0.022f * ha
            p[P.SCALE_Y] = 1f + 0.035f * ha - 0.02f * w * (1f - ha)
            p[P.SCALE_X] = 1f - 0.02f * ha + 0.015f * w * (1f - ha)
            p[P.TILT] = w * (-4f + 2.5f * wave(t, 760f))
            p[P.GLOW] = 0.2f * w + 0.15f * ha
            p[P.EARS] = 0.3f * w
        }
    }

    /** Star-struck: anticipation squat, big pop, star eyes and a burst of sparkles. */
    private object Excited : ExpressionClip(1750f) {
        val sy = Track(0f, 1f, 110f, 0.87f, 260f, 1.13f, 400f, 0.95f, 520f, 1.03f, 650f, 1f)
        val sx = Track(0f, 1f, 110f, 1.1f, 260f, 0.92f, 400f, 1.04f, 520f, 0.99f, 650f, 1f)
        val y = Track(0f, 0f, 110f, 0.015f, 280f, -0.07f, 440f, 0f)
        val star = Track(0f, 0f, 150f, 0f, 300f, 1.3f, 420f, 0.92f, 520f, 1.05f, 620f, 1f, 1380f, 1f, 1640f, 0f)
        private val burstAngles = floatArrayOf(-150f, -112f, -68f, -30f, 12f, 168f)
        private val burstColors = intArrayOf(AvatarFxRenderer.GOLD, AvatarFxRenderer.CYAN, AvatarFxRenderer.PINK, AvatarFxRenderer.GOLD, AvatarFxRenderer.CYAN, AvatarFxRenderer.PINK)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 120f, 300f, 1380f, 1700f)
            p[P.SCALE_Y] = sy(t); p[P.SCALE_X] = sx(t); p[P.BODY_Y] = y(t)
            p[P.STAR] = star(t) * (1f + 0.07f * wave(t, 460f) * w)
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_OPEN] = 0.7f * w; p[P.MOUTH_SMILE] = w; p[P.MOUTH_W] = 1.1f
            p[P.BROW_ALPHA] = 0.8f * w; both(p, P.BROW_L_Y, P.BROW_R_Y, 0.03f * w)
            p[P.GLOW] = 0.6f * w
            p[P.EARS] = w
            p[P.TILT] = 2.5f * w * wave(t, 700f)
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            for (i in burstAngles.indices) {
                val lt = t - (220f + i * 55f)
                if (lt <= 0f || lt > 900f) continue
                val a = Math.toRadians(burstAngles[i].toDouble())
                val r = u * (0.3f + 0.13f * Ease.outCubic(lt / 520f))
                val s = u * (if (i % 2 == 0) 0.05f else 0.036f) * popWindow(lt, 0f, 200f, 480f, 900f)
                fx.sparkle(canvas, cos(a).toFloat() * r, sin(a).toFloat() * r, s, lt * 0.18f, burstColors[i], 1f)
            }
        }
    }

    /** Heart eyes that beat twice, pink glow, little hearts drifting up. */
    private object Love : ExpressionClip(1950f) {
        val heart = Track(0f, 0f, 120f, 0f, 300f, 1.2f, 420f, 0.92f, 520f, 1f, 700f, 1f, 780f, 1.2f, 880f, 1f, 980f, 1.2f, 1100f, 1f, 1550f, 1f, 1800f, 0f)
        private val startX = floatArrayOf(-0.27f, 0.29f, -0.17f, 0.2f)
        private val starts = floatArrayOf(330f, 620f, 900f, 1150f)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 260f, 1550f, 1900f)
            val h = heart(t)
            p[P.HEART] = h
            val beat = max(0f, h - 1f)
            p[P.SCALE_X] = 1f + beat * 0.18f; p[P.SCALE_Y] = 1f + beat * 0.18f
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_SMILE] = 0.75f * w; p[P.MOUTH_OPEN] = 0.14f * w; p[P.MOUTH_W] = 0.8f
            p[P.BLUSH] = 0.75f * w
            p[P.GLOW_PINK] = w; p[P.GLOW] = 0.3f * w + beat
            p[P.TILT] = 4f * w * wave(t, 1500f)
            p[P.BODY_Y] = -0.008f * w
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            for (i in starts.indices) {
                val lt = t - starts[i]
                if (lt <= 0f || lt > 1000f) continue
                val f = lt / 1000f
                val x = startX[i] * u + sin(f * 6f + i) * u * 0.025f
                val y = (-0.18f - 0.36f * f) * u
                val s = u * (0.03f + 0.022f * f) * popWindow(lt, 0f, 180f, 600f, 1000f)
                fx.heart(canvas, x, y, s, 12f * sin(f * 5f + i), 1f)
            }
        }
    }

    // ---------------------------------------------------------------- cheeky

    /** One eye closes into "∩", smirk, head tip, and a glint pops by the eye. */
    private object Wink : ExpressionClip(1200f) {
        val lid = Track(0f, 0f, 130f, 1f, 760f, 1f, 1000f, 0f)
        val tilt = Track(0f, 0f, 160f, 8f, 300f, 5.5f, 760f, 5.5f, 1120f, 0f)
        val sy = Track(0f, 1f, 110f, 0.95f, 250f, 1.04f, 380f, 1f)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 160f, 760f, 1120f)
            p[P.SMILE_R] = lid(t)
            p[P.OPEN_R] = 1f - 0.25f * lid(t)
            p[P.BROW_ALPHA] = 0.9f * w; p[P.BROW_L_Y] = 0.028f * w; p[P.BROW_R_Y] = -0.008f * w; p[P.BROW_R_ANGLE] = -7f * w
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_SMILE] = 0.7f * w; p[P.MOUTH_SKEW] = 0.6f * w; p[P.MOUTH_X] = 0.012f * w; p[P.MOUTH_W] = 0.9f
            p[P.TILT] = tilt(t)
            p[P.SCALE_Y] = sy(t); p[P.SCALE_X] = 2f - sy(t)
            p[P.LOOK_X] = 0.01f * w
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val a = popWindow(t, 150f, 330f, 430f, 680f)
            if (a > 0f) fx.sparkle(canvas, u * 0.235f, -u * 0.16f, u * 0.062f * a, t * 0.25f, AvatarFxRenderer.GOLD, min(1f, a))
        }
    }

    /** Teasing: one "<" eye, a soft tongue poking out between the lips and wiggling, head wobble. */
    private object Playful : ExpressionClip(1500f) {
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 180f, 1100f, 1450f)
            p[P.CHEVRON_R] = popWindow(t, 0f, 180f, 1100f, 1360f)
            p[P.TONGUE] = popWindow(t, 90f, 300f, 1100f, 1380f)
            p[P.TONGUE_ANGLE] = 26f * wave(t, 380f) * w
            p[P.TONGUE_SIDE] = 0.1f * wave(t, 760f) * w
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_SMILE] = 0.55f * w; p[P.MOUTH_W] = 0.95f; p[P.MOUTH_OPEN] = 0.08f * w
            p[P.TILT] = w * 7f * wave(t, 760f)
            p[P.BODY_X] = w * 0.012f * wave(t, 760f)
            p[P.SCALE_Y] = 1f + 0.025f * wave(t, 380f) * w
            p[P.SCALE_X] = 1f - 0.015f * wave(t, 380f) * w
            p[P.BROW_ALPHA] = 0.7f * w; p[P.BROW_L_Y] = 0.02f * w
        }
    }

    /** Sunglasses drop in from above, land with a squash, smirk + lens glint. */
    private object Cool : ExpressionClip(2250f) {
        val shadesY = Track(0f, -0.42f, 330f, 0.014f, 430f, -0.01f, 520f, 0f, 1750f, 0f, 2080f, -0.38f)
        val sy = Track(0f, 1f, 310f, 1f, 390f, 0.92f, 500f, 1.04f, 600f, 1f)
        val lookUp = Track(0f, 0f, 150f, -0.03f, 330f, 0f)
        val tilt = Track(0f, 0f, 360f, 0f, 560f, -6f, 1750f, -6f, 2100f, 0f)
        override fun pose(t: Float, p: AvatarPose) {
            p[P.SHADES] = window(t, 0f, 140f, 1850f, 2100f)
            p[P.SHADES_Y] = shadesY(t)
            p[P.EYE_SCALE] = 1f - 0.12f * p[P.SHADES]
            p[P.SCALE_Y] = sy(t); p[P.SCALE_X] = 2f - sy(t)
            p[P.LOOK_Y] = lookUp(t)
            val w = window(t, 320f, 520f, 1750f, 2100f)
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_SMILE] = 0.45f * w; p[P.MOUTH_SKEW] = 0.75f * w; p[P.MOUTH_X] = 0.016f * w; p[P.MOUTH_W] = 0.85f
            p[P.BROW_ALPHA] = 0.9f * w; p[P.BROW_R_Y] = 0.03f * w; p[P.BROW_R_ANGLE] = -8f * w; p[P.BROW_L_Y] = -0.005f * w
            p[P.TILT] = tilt(t)
            p[P.GLINT] = if (t in 700f..1150f) (t - 700f) / 450f else 0f
            p[P.GLOW] = 0.15f * w
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val a = popWindow(t, 1080f, 1220f, 1300f, 1520f)
            if (a > 0f) fx.sparkle(canvas, -u * 0.2f, -u * 0.075f, u * 0.05f * a, 45f + t * 0.2f, AvatarFxRenderer.CYAN, min(1f, a))
        }
    }

    // ------------------------------------------------------------- attention

    /** Wired to a real call moment: leans in, tilts, eyes widen, brows up, tiny "o". */
    private object Curious : ExpressionClip(1450f) {
        val tilt = Track(0f, 0f, 230f, -10f, 380f, -7f, 980f, -7f, 1400f, 0f)
        val lean = Track(0f, 0f, 230f, 0.075f, 380f, 0.05f, 980f, 0.05f, 1400f, 0f)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 260f, 980f, 1400f)
            p[P.TILT] = tilt(t)
            val l = lean(t)
            p[P.SCALE_X] = 1f + l; p[P.SCALE_Y] = 1f + l
            p[P.BODY_Y] = -0.012f * w
            p[P.EYE_SCALE] = 1f + 0.13f * popWindow(t, 0f, 280f, 980f, 1400f)
            p[P.BROW_ALPHA] = w; p[P.BROW_L_Y] = 0.03f * w; p[P.BROW_R_Y] = 0.05f * w
            p[P.BROW_L_ANGLE] = 4f * w; p[P.BROW_R_ANGLE] = 4f * w
            p[P.LOOK_X] = -0.016f * w; p[P.LOOK_Y] = -0.012f * w
            val blink = window(t, 560f, 610f, 630f, 700f)
            both(p, P.OPEN_L, P.OPEN_R, 1f - 0.92f * blink)
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_ROUND] = 1f; p[P.MOUTH_OPEN] = 0.24f * w; p[P.MOUTH_W] = 0.5f
            p[P.EARS] = 0.9f * w
        }
    }

    /** Looks up and aside, one brow raised, "hmm" mouth, thought bubbles with typing dots. */
    private object Thinking : ExpressionClip(2700f) {
        val lookX = Track(0f, 0.045f, 1250f, 0.045f, 1450f, -0.025f, 1750f, -0.025f, 1950f, 0.045f)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 380f, 2200f, 2650f)
            p[P.LOOK_X] = lookX(t) * w; p[P.LOOK_Y] = -0.042f * w
            p[P.TILT] = 6f * w
            p[P.BROW_ALPHA] = w; p[P.BROW_R_Y] = 0.048f * w; p[P.BROW_L_Y] = -0.004f * w; p[P.BROW_L_ANGLE] = -9f * w
            both(p, P.OPEN_L, P.OPEN_R, 1f - 0.12f * w)
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_W] = 0.6f; p[P.MOUTH_SMILE] = -0.15f * w; p[P.MOUTH_SKEW] = -0.5f * w; p[P.MOUTH_X] = -0.02f * w
            val blink = window(t, 1080f, 1130f, 1150f, 1230f)
            both(p, P.OPEN_L, P.OPEN_R, (1f - 0.12f * w) * (1f - 0.92f * blink))
            p[P.SCALE_Y] = 1f + 0.012f * wave(t, 1300f) * w
            p[P.GLINT] = if (t in 450f..950f) (t - 450f) / 500f else 0f
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val out = 1f - Ease.smooth((t - 2150f) / 300f)
            if (out <= 0f) return
            val grow = 1f + 0.35f * Ease.smooth((t - 2150f) / 300f)
            val b1 = popWindow(t, 250f, 420f, 9999f, 10000f)
            val b2 = popWindow(t, 400f, 570f, 9999f, 10000f)
            val b3 = popWindow(t, 560f, 780f, 9999f, 10000f)
            val bob = wave(t, 1400f) * u * 0.006f
            fx.bubble(canvas, u * 0.25f, -u * 0.25f + bob, u * 0.018f * b1 * grow, out)
            fx.bubble(canvas, u * 0.3f, -u * 0.33f - bob, u * 0.03f * b2 * grow, out)
            val bx = u * 0.37f
            val by = -u * 0.45f + bob
            fx.bubble(canvas, bx, by, u * 0.068f * b3 * grow, out)
            if (b3 > 0.6f) {
                for (k in 0..2) {
                    val hop = max(0f, sin(((t - 800f) / 900f - k * 0.18f) * 2f * Math.PI.toFloat()))
                    fx.dot(canvas, bx + (k - 1) * u * 0.028f, by - hop * u * 0.012f, u * 0.0095f * grow, AvatarFxRenderer.LAVENDER, out * (0.55f + 0.45f * hop))
                }
            }
        }
    }

    /** Wired to a real call moment: tilt, searching glance, lopsided brows, wobbly mouth, "??" and a sweat drop. */
    private object Confused : ExpressionClip(2000f) {
        val tilt = Track(0f, 0f, 220f, 13f, 360f, 9f, 1560f, 9f, 1960f, 0f)
        val look = Track(0f, 0f, 400f, 0f, 560f, -0.032f, 800f, -0.032f, 960f, 0.03f, 1200f, 0.03f, 1360f, 0f)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 250f, 1560f, 1960f)
            p[P.TILT] = tilt(t)
            p[P.LOOK_X] = look(t)
            p[P.OPEN_L] = 1f - 0.3f * w
            p[P.EYE_SCALE] = 1f + 0.05f * w
            p[P.BROW_ALPHA] = w; p[P.BROW_L_Y] = -0.006f * w; p[P.BROW_L_ANGLE] = -11f * w
            p[P.BROW_R_Y] = 0.055f * w; p[P.BROW_R_ANGLE] = 7f * w
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_W] = 0.78f; p[P.MOUTH_WAVE] = w; p[P.MOUTH_SMILE] = -0.1f * w; p[P.MOUTH_SKEW] = -0.25f * w
            val shrug = window(t, 150f, 300f, 450f, 650f)
            p[P.SCALE_Y] = 1f - 0.03f * shrug; p[P.SCALE_X] = 1f + 0.02f * shrug
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val q1 = popWindow(t, 150f, 340f, 1560f, 1820f)
            val q2 = popWindow(t, 380f, 560f, 1500f, 1760f)
            fx.questionMark(canvas, u * 0.31f, -u * 0.32f, u * 0.075f * q1, 12f + 9f * wave(t, 760f), min(1f, q1))
            fx.questionMark(canvas, u * 0.43f, -u * 0.18f, u * 0.05f * q2, 22f + 9f * wave(t, 760f, 0.3f), min(1f, q2))
            val d = window(t, 620f, 760f, 1300f, 1650f)
            if (d > 0f) {
                val slide = Ease.smooth((t - 620f) / 1000f) * u * 0.035f
                fx.sweatDrop(canvas, -u * 0.215f, -u * 0.12f + slide, u * 0.045f * (0.7f + 0.3f * d), d)
            }
        }
    }

    /** Jump pop, big round eyes with pupils, brows shoot up, "O" mouth, burst lines. */
    private object Surprised : ExpressionClip(1400f) {
        val sy = Track(0f, 1f, 70f, 0.94f, 200f, 1.13f, 320f, 0.95f, 430f, 1.02f, 540f, 1f)
        val sx = Track(0f, 1f, 70f, 1.05f, 200f, 0.92f, 320f, 1.04f, 430f, 0.99f, 540f, 1f)
        val y = Track(0f, 0f, 70f, 0.008f, 210f, -0.048f, 360f, 0f)
        override fun pose(t: Float, p: AvatarPose) {
            val pop = popWindow(t, 60f, 240f, 1000f, 1360f)
            p[P.SCALE_Y] = sy(t); p[P.SCALE_X] = sx(t); p[P.BODY_Y] = y(t)
            p[P.EYE_SCALE] = 1f + 0.18f * pop
            p[P.EYE_ROUND] = min(1f, pop)
            p[P.PUPIL] = popWindow(t, 120f, 300f, 1000f, 1300f)
            p[P.BROW_ALPHA] = min(1f, pop); both(p, P.BROW_L_Y, P.BROW_R_Y, 0.06f * pop)
            both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, 5f * pop)
            p[P.MOUTH_ALPHA] = min(1f, pop); p[P.MOUTH_ROUND] = 1f; p[P.MOUTH_OPEN] = 0.8f * pop; p[P.MOUTH_W] = 0.62f
            p[P.EARS] = pop
            p[P.BODY_X] = 0.004f * wave(t, 70f) * window(t, 260f, 300f, 560f, 700f)
            p[P.GLOW] = 0.3f * min(1f, pop)
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val grow = Ease.outCubic((t - 120f) / 260f)
            val a = window(t, 120f, 180f, 420f, 650f)
            if (a > 0f) fx.burstLines(canvas, u * (0.3f + 0.05f * grow), u * 0.06f * grow, u, a)
        }
    }

    // --------------------------------------------------------------- tender

    /** Shrinks a little, bashful "^ ^" looking down, worried brows, blush with hatch marks, peeks up once. */
    private object Shy : ExpressionClip(2000f) {
        val look = Track(0f, -0.03f, 820f, -0.03f, 960f, 0.012f, 1160f, 0.012f, 1320f, -0.03f)
        val blush = Track(0f, 0f, 220f, 0f, 640f, 1f, 1600f, 1f, 1950f, 0f)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 360f, 1560f, 1960f)
            val peek = window(t, 820f, 960f, 1160f, 1320f)
            p[P.SCALE_X] = 1f - 0.04f * w; p[P.SCALE_Y] = 1f - 0.045f * w
            p[P.BODY_Y] = 0.012f * w
            both(p, P.SMILE_L, P.SMILE_R, 0.72f * w * (1f - 0.6f * peek))
            p[P.LOOK_X] = look(t) * w; p[P.LOOK_Y] = 0.026f * w * (1f - peek)
            p[P.BROW_ALPHA] = 0.85f * w; both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, 12f * w); both(p, P.BROW_L_Y, P.BROW_R_Y, 0.008f * w)
            p[P.BLUSH] = blush(t)
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_W] = 0.55f; p[P.MOUTH_SMILE] = 0.45f * w; p[P.MOUTH_WAVE] = 0.35f * w
            p[P.TILT] = w * (-5f + 2.5f * wave(t, 1100f))
            p[P.EARS] = -0.35f * w
        }
    }

    /** Sinks and dims, droopy glossy eyes, worried brows, frown, a single tear. */
    private object Sad : ExpressionClip(2300f) {
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 520f, 1760f, 2250f)
            p[P.BODY_Y] = 0.028f * w; p[P.SCALE_Y] = 1f - 0.045f * w; p[P.SCALE_X] = 1f + 0.02f * w
            p[P.GLOW] = -0.55f * w
            p[P.SAD_LID] = 0.72f * w
            p[P.PUPIL] = 0.9f * w
            p[P.LOOK_Y] = 0.028f * w; p[P.LOOK_X] = -0.008f * w
            p[P.BROW_ALPHA] = w; both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, 17f * w); both(p, P.BROW_L_Y, P.BROW_R_Y, 0.012f * w)
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_SMILE] = -0.8f * w; p[P.MOUTH_W] = 0.72f; p[P.MOUTH_WAVE] = 0.12f * w
            p[P.TILT] = 4f * w + 1.2f * wave(t, 1800f) * w
            val blink = window(t, 1050f, 1180f, 1230f, 1380f)
            both(p, P.OPEN_L, P.OPEN_R, 1f - 0.85f * blink)
            p[P.EARS] = -w
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val a = window(t, 700f, 900f, 1500f, 1850f)
            if (a <= 0f) return
            val fall = Ease.inCubic(((t - 1150f) / 650f).coerceIn(0f, 1f)) * u * 0.1f
            fx.tear(canvas, u * 0.155f, u * 0.075f + fall, u * 0.022f * min(1f, a * 1.4f), a)
        }
    }

    /** Big inhale, long exhale into peaceful "∪" eyes and a smile, puff of breath. */
    private object Relieved : ExpressionClip(2000f) {
        val sy = Track(0f, 1f, 420f, 1.06f, 720f, 0.94f, 920f, 1.01f, 1060f, 1f)
        val sx = Track(0f, 1f, 420f, 0.97f, 720f, 1.04f, 920f, 1f)
        val y = Track(0f, 0f, 420f, -0.016f, 760f, 0.01f, 1000f, 0f)
        val open = Track(0f, 1f, 430f, 1f, 720f, 0f, 1560f, 0f, 1900f, 1f)
        val eyeScale = Track(0f, 1f, 400f, 1.08f, 700f, 1f)
        val round = Track(0f, 1f, 700f, 1f, 900f, 0f)
        val mouthOpen = Track(0f, 0f, 380f, 0.2f, 700f, 0.36f, 920f, 0f)
        val smile = Track(0f, 0f, 720f, 0f, 960f, 0.65f, 1600f, 0.65f, 1920f, 0f)
        val mouthW = Track(0f, 0.5f, 720f, 0.5f, 960f, 0.9f)
        val glow = Track(0f, 0f, 420f, 0.2f, 900f, -0.15f, 1560f, -0.15f, 1950f, 0f)
        val tilt = Track(0f, 0f, 720f, 0f, 1000f, -3.5f, 1600f, -3.5f, 1950f, 0f)
        override fun pose(t: Float, p: AvatarPose) {
            p[P.SCALE_Y] = sy(t); p[P.SCALE_X] = sx(t); p[P.BODY_Y] = y(t)
            p[P.BROW_ALPHA] = 0.8f * window(t, 0f, 300f, 600f, 950f); both(p, P.BROW_L_Y, P.BROW_R_Y, 0.03f); both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, 6f)
            both(p, P.OPEN_L, P.OPEN_R, open(t)); p[P.EYE_SCALE] = eyeScale(t)
            p[P.MOUTH_ALPHA] = window(t, 0f, 200f, 1620f, 1960f)
            p[P.MOUTH_ROUND] = round(t); p[P.MOUTH_OPEN] = mouthOpen(t); p[P.MOUTH_SMILE] = smile(t); p[P.MOUTH_W] = mouthW(t)
            p[P.GLOW] = glow(t); p[P.TILT] = tilt(t)
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            puffAt(canvas, t - 480f, u, fx, 1f)
            puffAt(canvas, t - 640f, u, fx, 0.6f)
        }
        private fun puffAt(canvas: Canvas, lt: Float, u: Float, fx: AvatarFxRenderer, scale: Float) {
            if (lt <= 0f || lt > 900f) return
            val f = Ease.outCubic(lt / 900f)
            val a = popWindow(lt, 0f, 160f, 380f, 900f)
            fx.puff(canvas, u * (0.07f + 0.26f * f), u * (0.19f + 0.03f * f), u * (0.024f + 0.04f * f) * scale, min(1f, a) * 0.9f)
        }
    }


    // ======================================================= second batch

    // ------------------------------------------------------ shy variations

    /** 👉👈 Big glossy eyes looking down, blush, two little gloves tapping index fingers together. */
    private object ShyPoke : ExpressionClip(2600f) {
        val blush = Track(0f, 0f, 200f, 0f, 600f, 1f, 2100f, 1f, 2500f, 0f)
        val lookSide = Track(0f, -0.3f, 1150f, -0.3f, 1300f, 0.2f, 1550f, 0.2f, 1700f, -0.3f)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 350f, 2100f, 2550f)
            p[P.SCALE_X] = 1f - 0.035f * w; p[P.SCALE_Y] = 1f - 0.035f * w; p[P.BODY_Y] = 0.012f * w
            p[P.EYE_SCALE] = 1f + 0.1f * w; p[P.EYE_ROUND] = 0.55f * w
            p[P.PUPIL] = w; p[P.PUPIL_SIZE] = 1.25f; p[P.SHINE] = w
            p[P.PUPIL_Y] = 0.4f * w; p[P.PUPIL_X] = lookSide(t) * w
            p[P.LOOK_Y] = 0.018f * w; p[P.LOOK_X] = -0.01f * w
            p[P.BROW_ALPHA] = 0.85f * w; both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, 14f * w); both(p, P.BROW_L_Y, P.BROW_R_Y, 0.01f * w)
            p[P.BLUSH] = blush(t)
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_W] = 0.45f; p[P.MOUTH_SMILE] = 0.25f * w; p[P.MOUTH_WAVE] = 0.5f * w
            p[P.TILT] = w * (-4f + 2f * wave(t, 1300f))
            p[P.EARS] = -0.4f * w
        }
        override fun handsIn(t: Float, out: FloatArray) {
            val a = min(1f, popWindow(t, 150f, 420f, 2050f, 2420f))
            out[0] = a; out[1] = a
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val a = popWindow(t, 150f, 420f, 2050f, 2420f)
            if (a <= 0f) return
            val tap = abs(sin(((t - 500f) / 280f) * Math.PI.toFloat())) * window(t, 500f, 560f, 1950f, 2050f)
            val s = u * 0.05f * min(1f, a)
            val y = u * (0.37f - 0.06f * min(1f, a))
            val x = u * (0.125f + 0.03f * tap)
            fx.hand(canvas, -x, y, s, 90f, AvatarFxRenderer.HAND_POINT, false, min(1f, a))
            fx.hand(canvas, x, y, s, -90f, AvatarFxRenderer.HAND_POINT, true, min(1f, a))
            val h = popWindow(t, 1150f, 1320f, 1500f, 1900f)
            if (h > 0f) fx.heart(canvas, u * 0.26f, -u * (0.25f + 0.06f * Ease.smooth((t - 1150f) / 750f)), u * 0.032f * h, 12f, min(1f, h))
        }
    }

    /** 😳 Jolt, tiny trembling pupils, the whole face flushes red, glow heats up, steam puffs off the head. */
    private object Flustered : ExpressionClip(2400f) {
        val sy = Track(0f, 1f, 80f, 1.09f, 200f, 0.95f, 320f, 1.02f, 430f, 1f)
        val flush = Track(0f, 0f, 150f, 0f, 700f, 1f, 1900f, 1f, 2350f, 0f)
        private val puffStarts = floatArrayOf(620f, 900f, 1200f, 1500f)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 40f, 200f, 1900f, 2350f)
            val f = flush(t)
            p[P.SCALE_Y] = sy(t); p[P.SCALE_X] = 2f - sy(t)
            p[P.EYE_SCALE] = 1f + 0.16f * popWindow(t, 40f, 220f, 1900f, 2350f); p[P.EYE_ROUND] = w
            p[P.PUPIL] = w; p[P.PUPIL_SIZE] = 0.45f; p[P.PUPIL_X] = 0.3f * wave(t, 420f) * w
            p[P.BROW_ALPHA] = w; both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, 12f * w); both(p, P.BROW_L_Y, P.BROW_R_Y, 0.045f * w)
            p[P.FLUSH] = f; p[P.BLUSH] = f
            p[P.GLOW_RED] = 0.55f * f; p[P.GLOW] = 0.25f * f
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_W] = 0.5f; p[P.MOUTH_WAVE] = w; p[P.MOUTH_SMILE] = -0.1f * w; p[P.MOUTH_OPEN] = 0.1f * w
            p[P.BODY_X] = 0.004f * wave(t, 60f) * window(t, 300f, 400f, 1700f, 1900f)
            p[P.EARS] = 0.8f * w
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            for (i in puffStarts.indices) {
                val lt = t - puffStarts[i]
                if (lt <= 0f || lt > 800f) continue
                val side = if (i % 2 == 0) 1f else -1f
                val k = Ease.outCubic(lt / 800f)
                fx.puff(canvas, side * u * (0.19f + 0.1f * k), -u * (0.22f + 0.22f * k), u * (0.026f + 0.035f * k),
                    min(1f, popWindow(lt, 0f, 150f, 350f, 800f)) * 0.9f, AvatarFxRenderer.STEAM_TOP, AvatarFxRenderer.STEAM_BOTTOM)
            }
            val d = window(t, 220f, 300f, 650f, 900f)
            if (d > 0f) {
                val k = Ease.outCubic((t - 220f) / 600f)
                for (side in floatArrayOf(-1f, 1f)) fx.sweatDrop(canvas, side * u * (0.26f + 0.08f * k), -u * (0.12f + 0.05f * k), u * 0.024f, d)
            }
        }
    }

    /** "Hehe…" Half-lidded eyes looking away, blush, crooked little smile, scratching the back of the head. */
    private object ShySmug : ExpressionClip(2500f) {
        val blush = Track(0f, 0f, 250f, 0f, 700f, 0.9f, 2000f, 0.9f, 2400f, 0f)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 400f, 2000f, 2450f)
            both(p, P.OPEN_L, P.OPEN_R, 1f - 0.5f * w)
            p[P.SAD_LID] = 0.3f * w
            both(p, P.SMILE_L, P.SMILE_R, 0.2f * w)
            p[P.LOOK_X] = 0.032f * w; p[P.LOOK_Y] = 0.02f * w
            p[P.BROW_ALPHA] = w; both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, 14f * w)
            p[P.BLUSH] = blush(t)
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_W] = 0.62f; p[P.MOUTH_SMILE] = 0.55f * w; p[P.MOUTH_SKEW] = 0.35f * w; p[P.MOUTH_WAVE] = 0.35f * w
            p[P.TILT] = tilt(t)
            val hehe = max(0f, sin((t - 500f) / 170f * Math.PI.toFloat())) * window(t, 500f, 600f, 1300f, 1500f)
            p[P.SCALE_Y] = 1f + 0.018f * hehe
            p[P.EARS] = -0.3f * w
        }
        fun tilt(t: Float) = window(t, 0f, 400f, 2000f, 2450f) * (6f + 2f * wave(t, 1400f))
        override fun handsIn(t: Float, out: FloatArray) {
            val a = min(1f, popWindow(t, 200f, 460f, 1950f, 2300f))
            out[0] = 0f; out[1] = a
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val a = popWindow(t, 200f, 460f, 1950f, 2300f)
            if (a > 0f) {
                val scratch = sin(t / 110f * Math.PI.toFloat()) * u * 0.012f * window(t, 450f, 520f, 1800f, 1950f)
                canvas.save()
                canvas.rotate(tilt(t))
                fx.hand(canvas, u * 0.26f, -u * 0.2f + scratch, u * 0.05f * min(1f, a), -35f, AvatarFxRenderer.HAND_FIST, true, min(1f, a))
                canvas.restore()
            }
            val d = window(t, 650f, 800f, 1700f, 2100f)
            if (d > 0f) fx.sweatDrop(canvas, -u * 0.21f, -u * 0.14f + Ease.smooth((t - 650f) / 1300f) * u * 0.035f, u * 0.036f, d)
        }
    }

    /** 😬→😅 Freezes wide-eyed with darting pupils and a tight wobbly mouth, then puts on a sheepish smile — "heh-heh" — while a big drop of sweat slides down. */
    private object Awkward : ExpressionClip(2700f) {
        val dart = Track(0f, 0f, 250f, 0f, 340f, -0.9f, 560f, -0.9f, 650f, 0.9f, 850f, 0.9f, 950f, 0f)
        private fun freeze(t: Float) = window(t, 0f, 200f, 900f, 1100f)
        private fun sheepish(t: Float) = window(t, 950f, 1150f, 2300f, 2650f)
        override fun pose(t: Float, p: AvatarPose) {
            val a = freeze(t)
            val b = sheepish(t)
            p[P.EYE_ROUND] = a; p[P.EYE_SCALE] = 1f + 0.06f * a
            p[P.PUPIL] = a; p[P.PUPIL_SIZE] = 0.55f; p[P.PUPIL_X] = dart(t) * a
            both(p, P.SMILE_L, P.SMILE_R, 0.85f * b)
            p[P.BROW_ALPHA] = max(a, b); both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, 12f * a + 16f * b); both(p, P.BROW_L_Y, P.BROW_R_Y, 0.03f * a + 0.01f * b)
            p[P.MOUTH_ALPHA] = max(a, b)
            p[P.MOUTH_W] = lerp(1.1f, 1.02f, b)
            p[P.MOUTH_SMILE] = lerp(0.05f, 0.8f, b)
            p[P.MOUTH_WAVE] = 0.35f * a
            p[P.MOUTH_SKEW] = 0.2f * a
            p[P.MOUTH_OPEN] = 0.12f * b
            val heh = max(0f, sin((t - 1300f) / 160f * Math.PI.toFloat())) * window(t, 1300f, 1350f, 1900f, 2000f)
            p[P.SCALE_X] = 1f - 0.03f * a - 0.015f * b
            p[P.SCALE_Y] = 1f - 0.04f * a - 0.02f * b + 0.02f * heh
            p[P.BODY_Y] = 0.008f * a - 0.012f * heh
            p[P.TILT] = 5f * b
            p[P.EARS] = -0.3f * max(a, b)
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val m = popWindow(t, 250f, 400f, 850f, 1050f)
            if (m > 0f) fx.tensionMarks(canvas, u * 0.34f, -u * 0.06f, u * 0.05f * m, 20f, min(1f, m))
            val d = window(t, 1050f, 1250f, 2250f, 2600f)
            if (d > 0f) {
                val slide = Ease.smooth((t - 1100f) / 1300f) * u * 0.06f
                fx.sweatDrop(canvas, u * 0.235f, -u * 0.17f + slide, u * 0.05f * (0.8f + 0.2f * d), d)
            }
        }
    }

    // ------------------------------------------------------------- feelings

    /** 😭 Eyes fill up and the lip trembles… then it squeezes shut and wails, tears gushing into little puddles. */
    private object Crying : ExpressionClip(3000f) {
        private fun welling(t: Float) = window(t, 0f, 250f, 600f, 800f)
        private fun wail(t: Float) = window(t, 650f, 800f, 2500f, 2950f)
        override fun pose(t: Float, p: AvatarPose) {
            val pl = welling(t)
            val wl = wail(t)
            p[P.EYE_ROUND] = 0.75f * pl; p[P.EYE_SCALE] = 1f + 0.12f * pl
            p[P.PUPIL] = pl; p[P.PUPIL_SIZE] = 1.2f; p[P.SHINE] = pl; p[P.PUPIL_Y] = -0.2f * pl
            p[P.TEAR_WELL] = window(t, 100f, 550f, 650f, 800f)
            both(p, P.SMILE_L, P.SMILE_R, wl)
            p[P.BROW_ALPHA] = max(pl, wl)
            both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, 22f * pl * (1f - wl) + 26f * wl)
            both(p, P.BROW_L_Y, P.BROW_R_Y, 0.02f * pl - 0.004f * wl)
            p[P.MOUTH_ALPHA] = max(pl, wl)
            p[P.MOUTH_WAVE] = 0.5f * pl * (1f - wl) + 0.18f * wl * wave(t, 90f)
            p[P.MOUTH_SMILE] = -0.55f * pl * (1f - wl) - 0.85f * wl
            p[P.MOUTH_OPEN] = wl * (1.2f + 0.15f * wave(t, 300f))
            p[P.MOUTH_ROUND] = 0.3f * wl
            p[P.MOUTH_W] = lerp(0.5f, 1.55f, wl)
            val hic = max(0f, sin((t - 800f) / 250f * Math.PI.toFloat())) * wl
            p[P.SCALE_Y] = 1f - 0.04f * pl + 0.05f * hic; p[P.SCALE_X] = 1f - 0.02f * hic
            p[P.BODY_Y] = 0.01f * pl - 0.012f * hic
            p[P.BODY_X] = 0.003f * wave(t, 70f) * wl
            p[P.GLOW] = -0.35f * wl
            p[P.EARS] = -max(pl, wl)
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val a = window(t, 820f, 900f, 2450f, 2900f)
            if (a <= 0f) return
            val gush = Ease.smooth((t - 840f) / 380f)
            val len = u * 0.36f * gush
            val width = u * 0.06f * (1f + 0.12f * sin(t / 80f))
            for (side in floatArrayOf(-1f, 1f)) {
                // starts right under the outer end of the closed "∩" eye and falls almost straight
                val x = side * u * 0.152f
                val top = u * 0.012f
                val drift = side * width * 0.18f
                fx.waterPuddle(canvas, x + drift, top + len + width * 0.25f, u * 0.07f * Ease.smooth((t - 1100f) / 900f), u * 0.018f, a)
                fx.tearStream(canvas, x, top, len, width, side, t, a, drift)
            }
        }
    }

    /** 🥺 Huge glossy eyes looking up with tears welling, trembling lip, tiny shiver. */
    private object Pleading : ExpressionClip(2500f) {
        val tears = Track(0f, 0f, 400f, 0f, 1000f, 0.9f, 2000f, 0.9f, 2400f, 0f)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 450f, 2000f, 2450f)
            p[P.SCALE_X] = 1f - 0.04f * w; p[P.SCALE_Y] = 1f - 0.04f * w; p[P.BODY_Y] = 0.01f * w
            p[P.EYE_SCALE] = 1f + 0.16f * w; p[P.EYE_ROUND] = 0.85f * w
            p[P.PUPIL] = w; p[P.PUPIL_SIZE] = 1.3f; p[P.SHINE] = w; p[P.TEAR_WELL] = tears(t)
            p[P.PUPIL_Y] = -0.3f * w; p[P.LOOK_Y] = -0.012f * w
            p[P.BROW_ALPHA] = w; both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, 22f * w); both(p, P.BROW_L_Y, P.BROW_R_Y, 0.025f * w)
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_W] = 0.5f; p[P.MOUTH_SMILE] = -0.55f * w; p[P.MOUTH_WAVE] = (0.35f + 0.35f * wave(t, 160f)) * w
            p[P.BODY_X] = 0.0025f * wave(t, 90f) * w
            p[P.TILT] = 3f * w
            p[P.EARS] = -0.6f * w
        }
    }

    /** 💢 Puffs up, V-brows over narrowed eyes, clenched teeth, red-hot glow, shakes, anger mark and steam. */
    private object Angry : ExpressionClip(2300f) {
        val sx = Track(0f, 1f, 120f, 0.94f, 300f, 1.08f, 450f, 1.04f, 1900f, 1.04f, 2250f, 1f)
        val sy = Track(0f, 1f, 120f, 1.05f, 300f, 0.95f, 450f, 0.98f, 1900f, 0.98f, 2250f, 1f)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 60f, 280f, 1850f, 2250f)
            p[P.SCALE_X] = sx(t); p[P.SCALE_Y] = sy(t)
            p[P.SAD_LID] = -0.55f * w; p[P.PUPIL] = 0.9f * w; p[P.PUPIL_SIZE] = 0.75f; p[P.EYE_SCALE] = 1f - 0.05f * w
            p[P.BROW_ALPHA] = w; both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, -24f * w); both(p, P.BROW_L_Y, P.BROW_R_Y, -0.012f * w)
            p[P.MOUTH_ALPHA] = w; p[P.GRIMACE] = 0.9f * w; p[P.MOUTH_SMILE] = -0.5f; p[P.MOUTH_W] = 0.85f; p[P.MOUTH_OPEN] = 0f
            p[P.GLOW_RED] = 0.85f * w; p[P.FLUSH] = 0.35f * w; p[P.GLOW] = 0.2f * w
            p[P.BODY_X] = 0.006f * wave(t, 55f) * window(t, 250f, 300f, 700f, 800f) + 0.004f * wave(t, 55f) * window(t, 1300f, 1350f, 1600f, 1700f)
            p[P.TILT] = -3f * w
            p[P.EARS] = -0.5f * w
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val v = popWindow(t, 200f, 380f, 1850f, 2150f)
            if (v > 0f) {
                val pulse = 1f + 0.14f * max(0f, sin(t / 180f * Math.PI.toFloat()))
                fx.angerVein(canvas, u * 0.24f, -u * 0.24f, u * 0.05f * v * pulse, min(1f, v))
            }
            for ((i, start) in floatArrayOf(850f, 1350f).withIndex()) {
                val lt = t - start
                if (lt <= 0f || lt > 700f) continue
                val k = Ease.outCubic(lt / 700f)
                for (side in floatArrayOf(-1f, 1f)) {
                    fx.puff(canvas, side * u * (0.29f + 0.1f * k), -u * (0.02f + 0.1f * k + i * 0.02f), u * (0.024f + 0.03f * k),
                        min(1f, popWindow(lt, 0f, 120f, 280f, 700f)) * 0.85f, AvatarFxRenderer.STEAM_TOP, AvatarFxRenderer.ANGRY_STEAM_BOTTOM)
                }
            }
        }
    }

    // -------------------------------------------------------------- cheeky

    /** ☝️🤓 Nerd glasses pop on, a glove pushes them up (glint), then raises a finger — "actually…". */
    private object Nerd : ExpressionClip(2800f) {
        val glasses = Track(0f, 0f, 120f, 0f, 300f, 1f, 2350f, 1f, 2700f, 0f)
        val moveToSide = Track(0f, 0f, 650f, 0f, 950f, 1f)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 300f, 2300f, 2750f)
            val smug = window(t, 800f, 1000f, 2250f, 2650f)
            p[P.NERD_GLASSES] = glasses(t)
            p[P.GLINT] = if (t in 420f..820f) (t - 420f) / 400f else 0f
            both(p, P.SMILE_L, P.SMILE_R, 0.75f * smug)
            p[P.TILT] = -6f * smug
            p[P.BODY_Y] = -0.012f * smug + 0.01f * window(t, 300f, 420f, 520f, 650f)
            p[P.BROW_ALPHA] = w; both(p, P.BROW_L_Y, P.BROW_R_Y, 0.04f * smug + 0.015f * w)
            p[P.MOUTH_ALPHA] = w; p[P.TEETH] = w; p[P.MOUTH_SMILE] = 0.55f * w; p[P.MOUTH_W] = 0.8f
            val talk = max(0f, sin((t - 1100f) / 120f * Math.PI.toFloat())) * window(t, 1100f, 1150f, 1900f, 2000f)
            p[P.MOUTH_OPEN] = (0.3f + 0.2f * talk) * w
            p[P.SCALE_Y] = 1f + 0.03f * window(t, 820f, 900f, 950f, 1100f)
        }
        override fun handsIn(t: Float, out: FloatArray) {
            val a = min(1f, popWindow(t, 180f, 400f, 2250f, 2600f))
            out[0] = 0f; out[1] = a
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val a = popWindow(t, 180f, 400f, 2250f, 2600f)
            if (a <= 0f) return
            val m = moveToSide(t)
            val push = window(t, 380f, 480f, 560f, 650f)
            val s = u * 0.05f
            // at the bridge of the glasses → out to the side
            val x = Ease.lerp(u * 0.03f, u * 0.32f, m)
            val y = Ease.lerp(u * 0.1f - push * u * 0.02f, u * 0.06f, m) + (1f - min(1f, a)) * u * 0.12f
            val bounce = Ease.outBack(((t - 900f) / 260f).coerceIn(0f, 1f), 3f)
            val wag = if (t > 1100f) 8f * sin((t - 1100f) / 200f * Math.PI.toFloat()) * window(t, 1100f, 1150f, 1800f, 1950f) else 0f
            fx.hand(canvas, x, y, s * (0.9f + 0.1f * bounce), wag - 12f * m, AvatarFxRenderer.HAND_POINT, false, min(1f, a))
            val ding = popWindow(t, 950f, 1080f, 1180f, 1450f)
            if (ding > 0f) fx.sparkle(canvas, x - s * 0.9f, y - s * 2.4f, u * 0.045f * ding, t * 0.3f, AvatarFxRenderer.GOLD, min(1f, ding))
        }
    }

    /** ":3" Sly squint, eyebrow waggle, cat mouth, a touch of blush, head cocked. */
    private object Smirk : ExpressionClip(2300f) {
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 300f, 1850f, 2250f)
            p[P.SAD_LID] = -0.4f * w
            both(p, P.SMILE_L, P.SMILE_R, 0.3f * w)
            val waggle = max(0f, sin((t - 450f) / 150f * Math.PI.toFloat())) * window(t, 450f, 500f, 1350f, 1450f)
            p[P.BROW_ALPHA] = w; both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, -6f * w)
            both(p, P.BROW_L_Y, P.BROW_R_Y, 0.008f * w + 0.03f * waggle)
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_CAT] = w
            p[P.BLUSH] = 0.55f * w
            p[P.TILT] = -7f * w
            p[P.LOOK_X] = -0.018f * w
            p[P.SCALE_Y] = 1f + 0.012f * waggle
            p[P.EARS] = 0.3f * w
        }
    }

    /** 😈 Leans in with narrowed sideways eyes, V-brows, a wide toothy grin, chuckles and rubs its hands. */
    private object Evil : ExpressionClip(2700f) {
        val glance = Track(0f, 0f, 300f, 0.7f, 1500f, 0.7f, 1700f, 0.1f, 2100f, 0.1f)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 350f, 2200f, 2650f)
            p[P.TILT] = -7f * w; p[P.BODY_Y] = 0.01f * w
            val chuckle = max(0f, sin((t - 700f) / 150f * Math.PI.toFloat())) * window(t, 700f, 760f, 1500f, 1600f)
            p[P.SCALE_Y] = 1f - 0.03f * w + 0.025f * chuckle
            p[P.SAD_LID] = -0.5f * w; p[P.PUPIL] = 0.9f * w; p[P.PUPIL_SIZE] = 0.62f; p[P.PUPIL_X] = glance(t) * w
            p[P.LOOK_X] = 0.02f * w
            p[P.BROW_ALPHA] = w; both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, -20f * w); p[P.BROW_R_Y] = 0.02f * w
            p[P.MOUTH_ALPHA] = w; p[P.GRIMACE] = w; p[P.MOUTH_SMILE] = 0.8f; p[P.MOUTH_W] = 1.1f; p[P.MOUTH_OPEN] = 0.25f + 0.25f * chuckle
            p[P.GLOW_RED] = 0.45f * w; p[P.GLOW] = -0.25f * w
            p[P.EARS] = 0.4f * w
        }
        override fun handsIn(t: Float, out: FloatArray) {
            val a = min(1f, popWindow(t, 150f, 420f, 2150f, 2500f))
            out[0] = a; out[1] = a
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val a = popWindow(t, 150f, 420f, 2150f, 2500f)
            if (a <= 0f) return
            val s = u * 0.05f * min(1f, a)
            val ph = t / 170f
            val y = u * (0.35f - 0.05f * min(1f, a))
            fx.hand(canvas, -u * 0.045f + cos(ph) * u * 0.014f, y + sin(ph) * u * 0.009f, s, 55f, AvatarFxRenderer.HAND_FIST, false, min(1f, a))
            fx.hand(canvas, u * 0.045f - cos(ph) * u * 0.014f, y - sin(ph) * u * 0.009f, s, -55f, AvatarFxRenderer.HAND_FIST, true, min(1f, a))
        }
    }

    // ------------------------------------------------------------------ fun

    /** 😋 Blissful "^ ^", the tongue slips out of the corner of a big smile and licks, "mmm" bobbing, and a glossy drop of drool swells on the other corner and falls. */
    private object Drooling : ExpressionClip(2900f) {
        private fun w(t: Float) = window(t, 0f, 400f, 2400f, 2850f)
        fun tilt(t: Float) = w(t) * (4f + 3f * wave(t, 1700f))
        override fun pose(t: Float, p: AvatarPose) {
            val w = w(t)
            both(p, P.SMILE_L, P.SMILE_R, w)
            p[P.LOOK_Y] = -0.02f * w
            p[P.BROW_ALPHA] = 0.6f * w; both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, 6f * w); both(p, P.BROW_L_Y, P.BROW_R_Y, 0.025f * w)
            p[P.BLUSH] = 0.9f * w; p[P.GLOW_PINK] = 0.35f * w
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_OPEN] = 0.14f * w; p[P.MOUTH_SMILE] = 0.95f * w; p[P.MOUTH_W] = 1.05f
            val lick = popWindow(t, 450f, 650f, 1450f, 1700f)
            p[P.TONGUE] = 0.78f * lick
            p[P.TONGUE_SIDE] = 0.78f
            p[P.TONGUE_ANGLE] = -40f * max(0f, sin(((t - 600f) / 420f) * Math.PI.toFloat())) * lick
            p[P.SCALE_Y] = 1f + 0.02f * wave(t, 620f) * w; p[P.SCALE_X] = 1f - 0.01f * wave(t, 620f) * w
            p[P.TILT] = tilt(t)
            p[P.EARS] = 0.3f * w
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val w = w(t)
            if (w <= 0f) return
            for ((i, start) in floatArrayOf(350f, 950f, 1600f).withIndex()) {
                val sp = popWindow(t, start, start + 140f, start + 220f, start + 520f)
                if (sp > 0f) fx.sparkle(canvas, (if (i % 2 == 0) 1f else -1f) * u * 0.27f, u * (0.02f - 0.05f * i), u * 0.034f * sp, t * 0.2f, if (i == 1) AvatarFxRenderer.GOLD else AvatarFxRenderer.PINK, min(1f, sp))
            }
            canvas.save()
            canvas.rotate(tilt(t))
            // left corner of the mouth (matches MOUTH_W / MOUTH_SMILE / LOOK_Y above)
            val cx = -u * 0.05f * 1.05f + u * 0.006f
            val cy = u * (0.158f - 0.02f * w * 0.35f) - u * 0.034f * 0.95f * w * 0.5f
            val grow = Ease.smooth((t - 1500f) / 650f)
            val fall = ((t - 2250f) / 450f).coerceIn(0f, 1f)
            val wobble = 1f + 0.1f * sin(t / 85f) * grow * (1f - fall)
            fx.drool(canvas, cx, cy, u * 0.08f * grow * (1f - fall), u * (0.011f + 0.013f * grow) * wobble, w * (1f - fall) * Ease.smooth((t - 1450f) / 200f))
            if (fall > 0f) fx.drool(canvas, cx, cy + u * 0.085f + fall * fall * u * 0.22f, 0f, u * 0.024f, 1f - fall)
            canvas.restore()
        }
    }

    /** 😖→😆 Trying not to laugh: eyes squeezed, lips pressed into a trembling line, cheeks puffing up and going red, tears in the corners… then "PFFT" — it bursts out laughing. */
    private object HoldLaugh : ExpressionClip(2900f) {
        val burst = Track(0f, 0f, 1430f, 0f, 1510f, 0.12f, 1630f, -0.05f, 1760f, 0.02f, 1880f, 0f)
        private fun hold(t: Float) = window(t, 0f, 250f, 1400f, 1500f)
        private fun laugh(t: Float) = window(t, 1430f, 1540f, 2450f, 2850f)
        private fun ramp(t: Float) = Ease.smooth((t - 150f) / 1250f)
        override fun pose(t: Float, p: AvatarPose) {
            val h = hold(t)
            val l = laugh(t)
            val hr = h * ramp(t) * (1f - l)
            val ha = max(0f, sin((t - 1480f) / 165f * Math.PI.toFloat())) * l
            both(p, P.CHEVRON_L, P.CHEVRON_R, window(t, 0f, 250f, 2450f, 2850f))
            p[P.EYE_SCALE] = 1f - 0.12f * hr + 0.15f * popWindow(t, 1420f, 1520f, 1560f, 1760f)
            p[P.BROW_ALPHA] = 0.9f * h * (1f - l); both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, 16f * h); both(p, P.BROW_L_Y, P.BROW_R_Y, 0.01f * h)
            p[P.MOUTH_ALPHA] = max(h, l)
            p[P.MOUTH_W] = lerp(0.42f, 1.15f, l)
            p[P.MOUTH_SMILE] = lerp(0.1f, 1f, l)
            p[P.MOUTH_WAVE] = 0.5f * hr + 0.3f * hr * wave(t, 70f)
            p[P.MOUTH_OPEN] = l * (0.62f + 0.35f * ha)
            p[P.SCALE_X] = 1f + 0.07f * hr - 0.02f * ha
            p[P.SCALE_Y] = 1f - 0.03f * hr + burst(t) + 0.035f * ha
            p[P.BODY_X] = 0.005f * wave(t, 46f) * hr
            p[P.BODY_Y] = -0.022f * ha
            p[P.BLUSH] = 0.85f * hr + 0.35f * l
            p[P.FLUSH] = 0.35f * hr; p[P.GLOW_RED] = 0.25f * hr; p[P.GLOW] = 0.25f * l
            p[P.TILT] = l * (-5f + 2.5f * wave(t, 700f))
            p[P.EARS] = 0.4f * l
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val h = hold(t)
            val l = laugh(t)
            val hr = h * ramp(t) * (1f - l)
            if (hr > 0.01f) {
                val shake = u * 0.004f * wave(t, 46f) * hr
                for (side in floatArrayOf(-1f, 1f)) {
                    fx.cheekPuff(canvas, side * u * 0.125f + shake, u * 0.145f, u * 0.06f * (0.6f + 0.4f * hr), hr)
                    fx.tear(canvas, side * u * 0.175f + shake, u * 0.012f + sin(t / 120f + side) * u * 0.003f, u * 0.016f * hr, hr)
                }
            }
            val pf = popWindow(t, 1430f, 1540f, 1640f, 2000f)
            if (pf > 0f) {
                val k = Ease.outCubic((t - 1430f) / 570f)
                fx.puff(canvas, u * (0.06f + 0.2f * k), u * (0.17f + 0.02f * k), u * (0.028f + 0.035f * k), min(1f, pf) * 0.9f)
            }
            if (l > 0f && t > 1500f) {
                for (side in floatArrayOf(-1f, 1f)) for (k in 0..1) {
                    val ph = (((t - 1500f) / 430f) + k * 0.5f) % 1f
                    val x = side * u * (0.2f + 0.14f * ph)
                    val y = -u * 0.01f - sin(ph * Math.PI.toFloat()) * u * 0.08f + ph * u * 0.06f
                    fx.tear(canvas, x, y, u * 0.02f * (1f - ph * 0.4f), l * (1f - ph))
                }
            }
            val b = window(t, 1420f, 1480f, 1600f, 1820f)
            if (b > 0f) fx.burstLines(canvas, u * (0.3f + 0.06f * Ease.outCubic((t - 1420f) / 300f)), u * 0.06f, u, b)
        }
    }

    // ------------------------------------------------------------ overlays

    /** Additive "felt that" jelly wobble for a tap on the body. */
    fun applyBodyTap(p: AvatarPose, t: Float, dirX: Float) {
        if (t < 0f || t > 700f) return
        val wob = Ease.wobble(t, 240f, 170f)
        p[P.SCALE_X] += 0.07f * wob
        p[P.SCALE_Y] -= 0.07f * wob
        p[P.BODY_X] += -dirX * 0.014f * Ease.wobble(t, 300f, 160f)
    }

    /** Additive "ouch" for a poke right on the face: "> <" squeeze, recoil jelly, wobbly mouth. */
    fun applyFacePoke(p: AvatarPose, t: Float) {
        if (t < 0f || t > 800f) return
        val squeeze = popWindow(t, 0f, 70f, 250f, 430f)
        p[P.CHEVRON_L] = min(1f, p[P.CHEVRON_L] + squeeze)
        p[P.CHEVRON_R] = min(1f, p[P.CHEVRON_R] + squeeze)
        val wob = Ease.wobble(t, 260f, 170f)
        p[P.SCALE_Y] -= 0.09f * wob
        p[P.SCALE_X] += 0.07f * wob
        val w = window(t, 0f, 80f, 260f, 460f)
        p[P.BROW_ALPHA] = max(p[P.BROW_ALPHA], w)
        p[P.BROW_L_ANGLE] = lerp(p[P.BROW_L_ANGLE], -10f, w)
        p[P.BROW_R_ANGLE] = lerp(p[P.BROW_R_ANGLE], -10f, w)
        p[P.MOUTH_ALPHA] = max(p[P.MOUTH_ALPHA], w)
        p[P.MOUTH_W] = lerp(p[P.MOUTH_W], 0.55f, w)
        p[P.MOUTH_WAVE] = lerp(p[P.MOUTH_WAVE], 0.8f, w)
        p[P.MOUTH_SMILE] = lerp(p[P.MOUTH_SMILE], -0.2f, w)
        p[P.EARS] = lerp(p[P.EARS], -0.5f, w)
    }

    /** Additive "yay!" for a high five with one of the hands: happy "^ ^" eyes, a smile, a little hop. */
    fun applyHighFive(p: AvatarPose, t: Float) {
        if (t < 0f || t > 800f) return
        val w = window(t, 40f, 140f, 420f, 700f)
        p[P.SMILE_L] = max(p[P.SMILE_L], w)
        p[P.SMILE_R] = max(p[P.SMILE_R], w)
        p[P.MOUTH_ALPHA] = max(p[P.MOUTH_ALPHA], w)
        p[P.MOUTH_SMILE] = lerp(p[P.MOUTH_SMILE], 1f, w)
        p[P.MOUTH_OPEN] = lerp(p[P.MOUTH_OPEN], 0.4f, w)
        p[P.BODY_Y] -= 0.022f * popWindow(t, 60f, 180f, 240f, 520f)
        p[P.EARS] = lerp(p[P.EARS], 0.6f, w)
        p[P.GLOW] += 0.2f * w
    }

    /** Additive curiosity while one of the hands is held and dragged around: bigger eyes, raised brows. */
    fun applyHandHeld(p: AvatarPose, a: Float) {
        if (a <= 0.001f) return
        p[P.EYE_SCALE] += 0.08f * a
        p[P.BROW_ALPHA] = max(p[P.BROW_ALPHA], 0.7f * a)
        p[P.BROW_L_Y] += 0.016f * a
        p[P.BROW_R_Y] += 0.016f * a
        p[P.MOUTH_ALPHA] = max(p[P.MOUTH_ALPHA], a)
        p[P.MOUTH_ROUND] = lerp(p[P.MOUTH_ROUND], 1f, a)
        p[P.MOUTH_OPEN] = lerp(p[P.MOUTH_OPEN], 0.22f, a)
        p[P.MOUTH_W] = lerp(p[P.MOUTH_W], 0.5f, a)
    }

    /** Additive stretch-pop when waking up from [CallAvatarView.sleepy]. */
    fun applyWake(p: AvatarPose, t: Float) {
        if (t < 0f || t > 600f) return
        p[P.SCALE_Y] += wakeStretch(t)
        p[P.SCALE_X] -= wakeStretch(t) * 0.6f
        p[P.EYE_SCALE] += 0.2f * popWindow(t, 0f, 160f, 240f, 520f)
    }
    private val wakeStretch = Track(0f, 0f, 130f, 0.12f, 280f, -0.05f, 420f, 0.015f, 560f, 0f)

    // ---------------------------------------------------------- new batch

    /** 🙈 So embarrassed it hides behind its hands, blushing — then one hand slides away for a quick peek and covers up again. */
    private object Hide : ExpressionClip(2900f) {
        val flush = Track(0f, 0f, 250f, 0f, 700f, 1f, 2300f, 1f, 2800f, 0f)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 250f, 2400f, 2850f)
            val peek = window(t, 1150f, 1350f, 1750f, 1950f)
            p[P.OPEN_L] = 1f - w * (1f - 0.75f * peek)
            p[P.OPEN_R] = 1f - w
            p[P.PUPIL] = peek; p[P.PUPIL_X] = 0.35f * peek; p[P.PUPIL_SIZE] = 0.8f
            p[P.BROW_ALPHA] = 0.9f * w; both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, 14f * w); both(p, P.BROW_L_Y, P.BROW_R_Y, 0.012f * w)
            p[P.BLUSH] = flush(t); p[P.FLUSH] = 0.5f * flush(t)
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_W] = 0.5f; p[P.MOUTH_WAVE] = 0.9f * w; p[P.MOUTH_SMILE] = 0.05f
            p[P.SCALE_Y] = 1f - 0.05f * w; p[P.SCALE_X] = 1f + 0.02f * w; p[P.BODY_Y] = 0.012f * w
            p[P.TILT] = w * (-3f + 1.5f * wave(t, 700f))
            p[P.EARS] = -0.55f * w
        }
        override fun handsIn(t: Float, out: FloatArray) {
            val a = min(1f, popWindow(t, 60f, 320f, 2400f, 2800f))
            out[0] = a; out[1] = a
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val a = popWindow(t, 60f, 320f, 2400f, 2800f)
            if (a <= 0f) return
            val rise = (1f - min(1f, a)) * u * 0.25f
            val peek = window(t, 1150f, 1350f, 1750f, 1950f)
            val shiver = sin(t / 70f) * u * 0.003f
            // left hand slides down and out for the peek
            fx.hand(canvas, -u * 0.11f - peek * u * 0.07f + shiver, u * 0.012f + rise + peek * u * 0.1f, u * 0.08f, 8f - 22f * peek, AvatarFxRenderer.HAND_FIST, false, min(1f, a))
            fx.hand(canvas, u * 0.11f - shiver, u * 0.012f + rise, u * 0.08f, -8f, AvatarFxRenderer.HAND_FIST, true, min(1f, a))
            val d = window(t, 500f, 650f, 2100f, 2500f)
            if (d > 0f) fx.sweatDrop(canvas, u * 0.25f, -u * 0.16f + Ease.smooth((t - 500f) / 1800f) * u * 0.04f, u * 0.03f, d)
        }
    }

    /** 🤭 Giggles behind a hand: happy "^ ^" eyes, blush, shoulders bouncing with each "hehe". */
    private object Giggle : ExpressionClip(2400f) {
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 300f, 1950f, 2350f)
            val hehe = max(0f, sin((t - 400f) / 115f * Math.PI.toFloat())) * window(t, 400f, 460f, 1750f, 1950f)
            both(p, P.SMILE_L, P.SMILE_R, w)
            p[P.BROW_ALPHA] = 0.7f * w; both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, 8f * w); both(p, P.BROW_L_Y, P.BROW_R_Y, 0.01f * w)
            p[P.BLUSH] = 0.8f * w
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_W] = 0.6f; p[P.MOUTH_SMILE] = 0.7f * w; p[P.MOUTH_OPEN] = 0.15f * hehe
            p[P.SCALE_Y] = 1f + 0.022f * hehe; p[P.SCALE_X] = 1f - 0.012f * hehe
            p[P.BODY_Y] = -0.007f * hehe
            p[P.TILT] = w * -5f + 2f * hehe
            p[P.EARS] = 0.3f * w
        }
        override fun handsIn(t: Float, out: FloatArray) {
            val a = min(1f, popWindow(t, 100f, 360f, 1950f, 2300f))
            out[0] = 0f; out[1] = a
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val a = popWindow(t, 100f, 360f, 1950f, 2300f)
            if (a > 0f) {
                val hehe = max(0f, sin((t - 400f) / 115f * Math.PI.toFloat())) * window(t, 400f, 460f, 1750f, 1950f)
                canvas.save()
                canvas.rotate(-5f)
                fx.hand(canvas, u * 0.03f, u * 0.19f - u * 0.008f * hehe + (1f - min(1f, a)) * u * 0.15f, u * 0.056f, -18f, AvatarFxRenderer.HAND_FIST, false, min(1f, a))
                canvas.restore()
            }
            for ((i, start) in floatArrayOf(650f, 1150f).withIndex()) {
                val s = popWindow(t, start, start + 180f, start + 350f, start + 650f)
                if (s > 0f) fx.sparkle(canvas, (if (i == 0) -1f else 1f) * u * 0.27f, -u * (0.2f + 0.04f * i), u * 0.03f * s, t * 0.2f, AvatarFxRenderer.PINK, min(1f, s))
            }
        }
    }

    /** 😏 "Get it?" — sly squint and a side glance, eyebrows waggle twice, a crooked smirk and a nudge-nudge bump. */
    private object Hint : ExpressionClip(2600f) {
        val glance = Track(0f, 0f, 250f, 0.75f, 1100f, 0.75f, 1300f, 0f, 2000f, 0f, 2200f, 0.4f)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 300f, 2150f, 2550f)
            val waggle = max(0f, sin((t - 450f) / 140f * Math.PI.toFloat())) * window(t, 450f, 500f, 1000f, 1060f)
            val nudge = popWindow(t, 1350f, 1430f, 1470f, 1600f) + popWindow(t, 1620f, 1700f, 1740f, 1880f)
            p[P.SAD_LID] = -0.35f * w
            both(p, P.OPEN_L, P.OPEN_R, 1f - 0.15f * w)
            p[P.PUPIL] = 0.9f * w; p[P.PUPIL_SIZE] = 0.72f; p[P.PUPIL_X] = glance(t) * w
            p[P.LOOK_X] = 0.02f * w
            p[P.BROW_ALPHA] = w; both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, -4f * w)
            both(p, P.BROW_L_Y, P.BROW_R_Y, 0.01f * w + 0.036f * waggle)
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_W] = 0.75f; p[P.MOUTH_SMILE] = 0.5f * w; p[P.MOUTH_SKEW] = 0.6f * w
            p[P.BLUSH] = 0.3f * w
            p[P.BODY_X] = -0.012f * nudge
            p[P.TILT] = -6f * w + 5f * nudge
            p[P.SCALE_Y] = 1f + 0.012f * waggle
            p[P.EARS] = 0.3f * w
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val g = popWindow(t, 520f, 640f, 700f, 900f)
            if (g > 0f) fx.sparkle(canvas, u * 0.19f, -u * 0.09f, u * 0.028f * g, 20f, AvatarFxRenderer.GOLD, min(1f, g))
            // "nudge nudge" motion strokes beside the head
            for ((k, start) in floatArrayOf(1350f, 1620f).withIndex()) {
                val m = window(t, start, start + 60f, start + 160f, start + 320f)
                if (m > 0f) fx.tensionMarks(canvas, -u * (0.33f + 0.02f * k), u * 0.02f, u * 0.05f, -70f, m)
            }
        }
    }

    /** 🤨 Suspicious side-eye: eyes narrow and slide to the side, one brow climbs, a skewed flat mouth, "…" */
    private object SideEye : ExpressionClip(2600f) {
        val slide = Track(0f, 0f, 250f, 0f, 700f, 0.9f, 1500f, 0.9f, 1700f, 0.55f, 1900f, 0.9f)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 300f, 2150f, 2550f)
            both(p, P.OPEN_L, P.OPEN_R, 1f - 0.42f * w)
            p[P.SAD_LID] = -0.18f * w
            p[P.PUPIL] = w; p[P.PUPIL_SIZE] = 0.62f; p[P.PUPIL_X] = slide(t) * w
            p[P.LOOK_X] = -0.014f * w
            p[P.BROW_ALPHA] = w
            p[P.BROW_L_Y] = 0.036f * w; p[P.BROW_L_ANGLE] = -6f * w
            p[P.BROW_R_Y] = -0.01f * w; p[P.BROW_R_ANGLE] = -18f * w
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_W] = 0.55f; p[P.MOUTH_SMILE] = -0.12f * w; p[P.MOUTH_SKEW] = -0.45f * w
            p[P.TILT] = w * (4f + wave(t, 2200f))
            p[P.SCALE_X] = 1f - 0.015f * w
            p[P.EARS] = 0.1f * w
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            for (k in 0..2) {
                val a = window(t, 800f + k * 220f, 950f + k * 220f, 2000f, 2300f)
                if (a > 0f) fx.dot(canvas, u * (0.25f + 0.045f * k), -u * 0.25f, u * 0.011f, AvatarFxRenderer.LAVENDER, a)
            }
        }
    }

    /** 😤 Pouting: puffs its cheeks, turns its nose up and away with a "hmph" puff of steam, glances back once to check — and turns away again. */
    private object Pout : ExpressionClip(3000f) {
        val turn = Track(0f, 0f, 250f, 0f, 520f, -0.04f, 1650f, -0.04f, 1800f, -0.02f, 2050f, -0.02f, 2250f, -0.04f)
        val glanceBack = Track(0f, -0.6f, 1600f, -0.6f, 1760f, 0.7f, 2050f, 0.7f, 2200f, -0.6f)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 300f, 2550f, 2950f)
            val hmph = popWindow(t, 420f, 520f, 600f, 820f)
            p[P.SCALE_X] = 1f + 0.06f * w; p[P.SCALE_Y] = 1f - 0.03f * w + 0.03f * hmph
            p[P.LOOK_X] = turn(t) * w; p[P.LOOK_Y] = -0.01f * w
            both(p, P.OPEN_L, P.OPEN_R, 1f - 0.35f * w)
            p[P.SAD_LID] = -0.3f * w
            p[P.PUPIL] = w; p[P.PUPIL_SIZE] = 0.72f; p[P.PUPIL_X] = glanceBack(t) * w
            p[P.BROW_ALPHA] = w; both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, -16f * w)
            p[P.MOUTH_ALPHA] = w; p[P.MOUTH_ROUND] = 0.75f * w; p[P.MOUTH_W] = 0.5f; p[P.MOUTH_OPEN] = 0.18f * w; p[P.MOUTH_X] = -0.018f * w
            p[P.BLUSH] = 0.85f * w; p[P.GLOW_RED] = 0.22f * w
            p[P.TILT] = -8f * w
            p[P.BODY_Y] = -0.006f * w
            p[P.EARS] = 0.2f * w
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val w = window(t, 0f, 300f, 2550f, 2950f)
            val look = turn(t) * w * u
            for ((i, start) in floatArrayOf(480f, 2250f).withIndex()) {
                val lt = t - start
                if (lt <= 0f || lt > 700f) continue
                val k = Ease.outCubic(lt / 700f)
                fx.puff(canvas, -u * (0.12f + 0.16f * k) + look, u * (0.16f - 0.04f * k), u * (0.02f + 0.028f * k),
                    min(1f, popWindow(lt, 0f, 120f, 280f, 700f)) * 0.9f, AvatarFxRenderer.STEAM_TOP, AvatarFxRenderer.STEAM_BOTTOM)
            }
            val v = popWindow(t, 700f, 880f, 2500f, 2850f)
            if (v > 0f) fx.angerVein(canvas, u * 0.22f, -u * 0.22f, u * 0.035f * v, min(1f, v))
        }
    }

    /** 😠 "It's fine." A forced toothy smile while one eye twitches, a vein throbs and tension marks flicker. */
    private object Annoyed : ExpressionClip(2800f) {
        private fun twitch(t: Float): Float {
            val burst = window(t, 850f, 870f, 1120f, 1140f) + window(t, 1600f, 1620f, 1900f, 1920f)
            return if (burst > 0f && sin(t / 38f) > 0.2f) burst else 0f
        }
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 320f, 2300f, 2750f)
            val tw = twitch(t)
            both(p, P.SMILE_L, P.SMILE_R, 0.5f * w)
            p[P.OPEN_R] = 1f - 0.55f * tw
            p[P.SAD_LID] = -0.22f * w
            p[P.BROW_ALPHA] = w; both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, -12f * w)
            p[P.BROW_R_Y] = -0.006f * w + 0.014f * tw
            p[P.MOUTH_ALPHA] = w; p[P.GRIMACE] = 0.85f * w; p[P.MOUTH_SMILE] = 0.75f; p[P.MOUTH_W] = 1f; p[P.MOUTH_OPEN] = 0f
            p[P.GLOW_RED] = 0.4f * w; p[P.FLUSH] = 0.15f * w
            p[P.BODY_X] = 0.003f * wave(t, 48f) * (window(t, 850f, 870f, 1120f, 1140f) + window(t, 1600f, 1620f, 1900f, 1920f))
            p[P.TILT] = 3f * w
            p[P.EARS] = -0.2f * w
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val v = popWindow(t, 300f, 520f, 2300f, 2650f)
            if (v > 0f) {
                val grow = 0.75f + 0.35f * Ease.smooth((t - 500f) / 1500f)
                val pulse = 1f + 0.18f * max(0f, sin(t / 160f * Math.PI.toFloat()))
                fx.angerVein(canvas, u * 0.25f, -u * 0.25f, u * 0.045f * v * grow * pulse, min(1f, v))
            }
            val tw = twitch(t)
            if (tw > 0f) fx.tensionMarks(canvas, u * 0.25f, -u * 0.03f, u * 0.05f, 20f, tw)
        }
    }

    // ---------------------------------------------------------- asleep

    /** Sleep clips nudge the sleeping face (the sleep layer has already been applied). */
    // ------------------------------------------------------------ reactions

    /**
     * 💦 Two squirts of water in the face: a curious glance, then the avatar flinches away with eyes squeezed
     * shut and a spluttering mouth while the water splashes off; clear drops stay on the face and slowly run
     * down (dripping off the chin), a little shake of the head, then it carefully opens its eyes — squinting,
     * one blink — and settles back while the last drops fade.
     */
    private object Splash : ExpressionClip(3900f) {
        const val HIT1 = 320f
        const val HIT2 = 900f
        const val HOLD1 = 240f
        const val HOLD2 = 300f
        val bodyX = Track(0f, 0f, 150f, 0.006f, HIT1, 0.004f, HIT1 + 90f, -0.042f, 650f, -0.02f, HIT2, -0.018f, HIT2 + 90f, -0.052f, 1300f, -0.024f, 2500f, 0f)
        val tilt = Track(0f, 0f, 150f, 3f, HIT1, 2f, HIT1 + 90f, -10f, 650f, -5f, HIT2, -5f, HIT2 + 90f, -13f, 1300f, -6f, 2700f, 0f)
        val sy = Track(0f, 1f, HIT1, 1f, HIT1 + 70f, 0.92f, HIT1 + 200f, 1.02f, HIT1 + 320f, 1f, HIT2, 1f, HIT2 + 70f, 0.9f, HIT2 + 210f, 1.03f, HIT2 + 360f, 1f)
        private fun squeeze(t: Float) = Ease.popWindow(t, HIT1, HIT1 + 60f, 1750f, 2050f)
        private fun opening(t: Float) = Ease.smooth((t - 1950f) / 1250f)
        private fun shake(t: Float) = wave(t, 150f) * window(t, 1350f, 1430f, 1700f, 1880f)
        private fun blink(t: Float) = window(t, 2520f, 2580f, 2640f, 2760f)

        override fun pose(t: Float, p: AvatarPose) {
            val sq = squeeze(t)
            val live = window(t, HIT1, HIT1 + 80f, 3050f, 3700f)
            p[P.BODY_X] = bodyX(t) + 0.008f * shake(t)
            p[P.TILT] = tilt(t) + 5f * shake(t)
            p[P.SCALE_Y] = sy(t)
            p[P.SCALE_X] = 2f - sy(t)
            // "hm?" — a glance towards the water gun right before the first squirt
            val glance = window(t, 60f, 200f, HIT1, HIT1 + 60f)
            p[P.LOOK_X] = 0.02f * glance
            p[P.EYE_ROUND] = 0.4f * glance
            // eyes: squeezed "> <" on impact, then a careful squint that opens up (with one blink to clear the water)
            both(p, P.CHEVRON_L, P.CHEVRON_R, min(1f, sq))
            val open = lerp(0.3f, 1f, opening(t)) * (1f - 0.85f * blink(t))
            both(p, P.OPEN_L, P.OPEN_R, lerp(1f, open, Ease.smooth((t - HIT1) / 70f)))
            p[P.SAD_LID] = 0.12f * window(t, 1800f, 2000f, 2500f, 3150f)
            p[P.PUPIL] = window(t, 2550f, 2850f, 3350f, 3800f) * 0.7f; p[P.PUPIL_SIZE] = 0.9f
            // scrunched brows relaxing back
            p[P.BROW_ALPHA] = live
            both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, -14f * sq + 7f * window(t, 1900f, 2200f, 2700f, 3400f))
            both(p, P.BROW_L_Y, P.BROW_R_Y, -0.012f * sq)
            // spluttering "pfft" mouth, then a small unimpressed line
            val splutter = window(t, HIT1, HIT1 + 60f, 1650f, 2050f)
            p[P.MOUTH_ALPHA] = live
            p[P.MOUTH_WAVE] = splutter * (0.45f + 0.2f * wave(t, 110f))
            p[P.MOUTH_OPEN] = splutter * (0.1f + 0.08f * max(0f, wave(t, 180f)))
            p[P.MOUTH_W] = lerp(1f, 0.7f, splutter)
            p[P.MOUTH_SMILE] = -0.35f * splutter - 0.12f * window(t, 1900f, 2200f, 2800f, 3450f)
            p[P.EARS] = -0.5f * sq
            p[P.GLOW] = -0.12f * live
        }

        // squirts (in core radii): from, to, arc (sag of the middle, negative = bows up)
        private val jets = arrayOf(
            floatArrayOf(3.4f, 0.55f, 0.42f, -0.22f, -0.45f),
            floatArrayOf(3.4f, 0.95f, -0.12f, 0.2f, -0.4f)
        )

        // drops that stay on the face (core radii): x, y, radius, run speed, start delay after its hit, which hit (0/1)
        private val drops = floatArrayOf(
            0.52f, -0.42f, 0.11f, 0.34f, 300f, 0f,
            0.86f, 0.02f, 0.085f, 0.5f, 160f, 0f,
            0.3f, 0.48f, 0.07f, 0.22f, 520f, 0f,
            1.02f, -0.5f, 0.055f, 0f, 0f, 0f,
            0.7f, 0.55f, 0.06f, 0.4f, 360f, 0f,
            0.18f, -0.74f, 0.05f, 0f, 0f, 0f,
            -0.22f, 0.1f, 0.12f, 0.42f, 230f, 1f,
            -0.68f, -0.46f, 0.08f, 0.3f, 430f, 1f,
            -0.08f, 0.76f, 0.075f, 0.25f, 620f, 1f,
            -0.98f, 0.3f, 0.065f, 0.34f, 280f, 1f,
            0.1f, -0.9f, 0.055f, 0.26f, 900f, 1f,
            -0.52f, 0.9f, 0.05f, 0f, 0f, 1f,
            0.46f, 0.92f, 0.045f, 0f, 0f, 1f,
            -0.4f, -0.12f, 0.04f, 0f, 0f, 1f
        )

        private fun hash(k: Int, salt: Int): Float {
            var x = k * 374761393 + salt * 668265263
            x = (x xor (x ushr 13)) * 1274126177
            return ((x xor (x ushr 16)) and 0xFFFF) / 65535f
        }

        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val r = if (fx.coreRadius > 0f) fx.coreRadius else u * 0.17f
            val headTilt = tilt(t) + 5f * shake(t)
            val hits = floatArrayOf(HIT1, HIT2)
            val holds = floatArrayOf(HOLD1, HOLD2)
            for (j in 0..1) {
                val hit = hits[j]
                val hold = holds[j]
                val c = jets[j]
                // the face moves while the stream hits — aim at where the face is now
                val ang = Math.toRadians(headTilt.toDouble())
                val tx = (c[2] * cos(ang) - c[3] * sin(ang)).toFloat() * r
                val ty = (c[2] * sin(ang) + c[3] * cos(ang)).toFloat() * r
                val start = hit - 230f
                val head = Ease.outCubic(((t - start) / 230f).coerceIn(0f, 1f))
                val tail = Ease.smooth(((t - hit - hold) / 200f).coerceIn(0f, 1f))
                if (t > start && tail < 1f) {
                    fx.waterJet(canvas, c[0] * r, c[1] * r, tx, ty, c[4] * r, head, tail, r * 0.2f, t, 1f)
                }
                // splash crown while it hits, bouncing back towards the gun
                val lt = t - hit
                if (lt > 0f && lt < hold + 420f) {
                    for (k in 0..1) {
                        val age = (lt - k * hold * 0.6f) / 460f
                        if (age <= 0f || age >= 1f) continue
                        fx.waterSplash(canvas, tx, ty, -20f + 25f * k, r * (0.8f - 0.15f * k), age, if (k == 0) 1f else 0.6f)
                    }
                }
                // spray: droplets keep flying off while the stream hits
                val count = (hold / 18f).toInt() + 10
                for (k in 0 until count) {
                    val born = hit + (if (k < 10) 0f else (k - 10) * 18f)
                    val age = (t - born) / 1000f
                    if (age <= 0f || age > 0.62f) continue
                    val angle = Math.toRadians((-100f + 150f * hash(k, 7 + j)).toDouble())
                    val speed = r * (1.6f + 2.2f * hash(k, 11 + j)) * (if (k < 10) 1.25f else 1f)
                    val vx = cos(angle).toFloat() * speed
                    val vy = sin(angle).toFloat() * speed
                    val g = r * 7f
                    val x = tx + vx * age
                    val y = ty + vy * age + 0.5f * g * age * age
                    val dir = Math.toDegrees(kotlin.math.atan2((vy + g * age).toDouble(), vx.toDouble())).toFloat() - 90f
                    val size = r * (0.03f + 0.05f * hash(k, 3 + j))
                    fx.waterDrop(canvas, x, y, size, 1.35f, dir, 1f - Ease.smooth(age / 0.62f))
                }
            }

            // drops left on the face follow the head and run down, dripping off the chin
            val fade = window(t, HIT1, HIT1 + 40f, 3050f, 3850f)
            if (fade <= 0f) return
            canvas.save()
            canvas.rotate(headTilt)
            val edge = r * 0.9f
            var i = 0
            while (i < drops.size) {
                val hit = hits[drops[i + 5].toInt()]
                val lt = t - hit - 40f * kotlin.math.abs(drops[i + 1])
                if (lt > 0f) {
                    val grow = Ease.outBack((lt / 170f).coerceIn(0f, 1f), 2f)
                    val run = ((lt - drops[i + 4]) / 1000f).coerceAtLeast(0f)
                    val sp = drops[i + 3]
                    // slow at first, then faster as it gathers water; a small meander on the way
                    val dist = sp * (0.9f * run * run + 0.3f * run) * r
                    val x0 = (drops[i] + 0.012f * shake(t)) * r
                    val x = x0 + 0.04f * r * sin(dist / r * 5f + i) * min(1f, dist / (r * 0.2f))
                    val y0 = drops[i + 1] * r
                    var y = y0 + dist
                    val floor = kotlin.math.sqrt(max(0f, edge * edge - x * x))
                    var a = fade
                    if (y > floor) {
                        // reached the chin: it lets go and falls
                        val extra = y - floor
                        y = floor + extra * 2.6f
                        a *= 1f - ((extra * 2.6f) / (r * 0.7f)).coerceIn(0f, 1f)
                    }
                    val size = drops[i + 2] * r * grow
                    val speed = sp * (0.3f + 1.8f * run)
                    val stretch = 1f + (speed * 0.9f).coerceAtMost(0.8f)
                    if (sp > 0f) fx.waterTrail(canvas, x0, y0, min(y, floor) - size, size * 0.6f, fade * min(1f, run * 2f))
                    fx.waterDrop(canvas, x, y, size, stretch, 0f, a)
                }
                i += 6
            }
            canvas.restore()
        }
    }

    private fun toward(p: AvatarPose, i: Int, v: Float, w: Float) { p[i] = lerp(p[i], v, w) }

    /** 💤 A glossy bubble swells and shrinks with each breath… grows too big, pops — a tiny startled twitch — and it settles back to sleep. */
    private object SleepBubble : ExpressionClip(3800f) {
        override val duringSleep = true
        val grow = Track(0f, 0f, 300f, 0.1f, 1000f, 0.55f, 1500f, 0.35f, 2300f, 0.85f, 2950f, 1.1f)
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 300f, 3300f, 3750f)
            val startle = popWindow(t, 3000f, 3070f, 3200f, 3550f)
            toward(p, P.MOUTH_OPEN, 0.2f, w)
            toward(p, P.OPEN_L, 0.3f, startle * 0.8f)
            toward(p, P.OPEN_R, 0.2f, startle * 0.8f)
            p[P.BODY_Y] -= 0.012f * startle
            p[P.SCALE_Y] += 0.03f * startle
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            canvas.save()
            canvas.rotate(6f)
            val ax = u * 0.02f
            val ay = u * 0.13f
            if (t < 3000f) {
                val g = grow(t)
                val r = u * (0.012f + 0.06f * g) * (1f + 0.08f * sin(t / 520f * Math.PI.toFloat()))
                fx.sleepBubble(canvas, ax + r * 0.75f, ay + r * 0.15f, r, window(t, 0f, 250f, 2950f, 3000f))
            } else {
                val k = Ease.outCubic((t - 3000f) / 350f)
                val a = 1f - Ease.smooth((t - 3000f) / 400f)
                val cx = ax + u * 0.055f
                for (i in 0 until 6) {
                    val ang = i * 60f * Math.PI.toFloat() / 180f
                    fx.dot(canvas, cx + cos(ang) * u * 0.07f * k, ay + sin(ang) * u * 0.07f * k, u * 0.006f, AvatarFxRenderer.CYAN, a)
                }
            }
            canvas.restore()
        }
    }

    /** 💭 Sweet dream: a sleepy smile and blush, a thought cloud floats up with a beating heart and little stars in it. */
    private object SleepDream : ExpressionClip(3600f) {
        override val duringSleep = true
        override fun pose(t: Float, p: AvatarPose) {
            val w = window(t, 0f, 500f, 3000f, 3550f)
            toward(p, P.SMILE_L, 0.85f, w); toward(p, P.SMILE_R, 0.85f, w)
            toward(p, P.MOUTH_ROUND, 0f, w); toward(p, P.MOUTH_SMILE, 0.65f, w); toward(p, P.MOUTH_W, 0.55f, w); toward(p, P.MOUTH_OPEN, 0.04f, w)
            toward(p, P.BLUSH, 0.7f, w)
            toward(p, P.GLOW_PINK, 0.35f, w)
            p[P.TILT] += 2f * wave(t, 1800f) * w
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            for (k in 0..1) {
                val a = window(t, 300f + k * 180f, 450f + k * 180f, 2950f, 3350f)
                if (a > 0f) fx.bubble(canvas, -u * (0.2f + 0.05f * k), -u * (0.19f + 0.06f * k), u * (0.012f + 0.008f * k), a)
            }
            val c = popWindow(t, 650f, 900f, 2950f, 3400f)
            if (c <= 0f) return
            val cx = -u * 0.33f
            val cy = -u * 0.37f + sin(t / 900f) * u * 0.008f
            val s = min(1f, c)
            fx.bubble(canvas, cx - u * 0.05f, cy + u * 0.01f, u * 0.05f * c, s)
            fx.bubble(canvas, cx + u * 0.05f, cy + u * 0.012f, u * 0.048f * c, s)
            fx.bubble(canvas, cx, cy - u * 0.02f, u * 0.062f * c, s)
            fx.bubble(canvas, cx, cy + u * 0.03f, u * 0.045f * c, s)
            val beat = 1f + 0.15f * max(0f, sin(t / 260f * Math.PI.toFloat()))
            val h = popWindow(t, 950f, 1150f, 2900f, 3300f)
            if (h > 0f) fx.heart(canvas, cx, cy, u * 0.028f * h * beat, 0f, min(1f, h))
            for ((i, start) in floatArrayOf(1300f, 1900f, 2400f).withIndex()) {
                val sp = popWindow(t, start, start + 160f, start + 300f, start + 600f)
                if (sp > 0f) fx.sparkle(canvas, cx + (i - 1) * u * 0.045f, cy - u * 0.045f + (i % 2) * u * 0.08f, u * 0.014f * sp, 0f, AvatarFxRenderer.GOLD, min(1f, sp))
            }
        }
    }

    /** Tosses in its sleep: rolls to the other side with a jelly squish, frowns, mumbles "mm-mm…", then settles back. */
    private object SleepStir : ExpressionClip(3200f) {
        override val duringSleep = true
        val roll = Track(0f, 0f, 250f, 0f, 650f, -22f, 800f, -18f, 1900f, -18f, 2600f, 0f)
        val squish = Track(0f, 0f, 550f, 0f, 680f, 1f, 820f, -0.5f, 960f, 0.2f, 1100f, 0f, 2450f, 0f, 2600f, 0.6f, 2750f, -0.2f, 2900f, 0f)
        override fun pose(t: Float, p: AvatarPose) {
            val frown = window(t, 300f, 600f, 1300f, 1700f)
            val mumble = window(t, 1200f, 1350f, 2100f, 2350f)
            val sq = squish(t)
            p[P.TILT] += roll(t)
            p[P.SCALE_Y] -= 0.05f * sq; p[P.SCALE_X] += 0.04f * sq
            toward(p, P.BROW_ALPHA, 0.55f, frown); p[P.BROW_L_ANGLE] += -10f * frown; p[P.BROW_R_ANGLE] += -10f * frown
            toward(p, P.MOUTH_ROUND, 0.2f, mumble); toward(p, P.MOUTH_W, 0.45f, mumble); toward(p, P.MOUTH_WAVE, 1f, mumble)
            toward(p, P.MOUTH_OPEN, 0.06f + 0.1f * max(0f, sin(t / 130f * Math.PI.toFloat())), mumble)
        }
        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            for (k in 0..1) {
                val start = 1300f + k * 380f
                val lt = t - start
                if (lt <= 0f || lt > 900f) continue
                val f = lt / 900f
                fx.squiggle(canvas, -u * (0.22f + 0.1f * f), u * (0.12f - 0.12f * f) - k * u * 0.03f, u * 0.07f, window(lt, 0f, 150f, 600f, 900f))
            }
        }
    }

    /** Sleep layer: pose values the face drifts towards while [CallAvatarView.sleepy], breathing with [breath] (−1..1). */
    fun applySleep(p: AvatarPose, amount: Float, breath: Float) {
        if (amount <= 0.001f) return
        val a = amount.coerceIn(0f, 1f)
        fun to(i: Int, v: Float) { p[i] = lerp(p[i], v, a) }
        to(P.OPEN_L, 0f); to(P.OPEN_R, 0f)
        to(P.GLOW, -0.35f)
        to(P.SCALE_Y, 1f + 0.03f * breath); to(P.SCALE_X, 1f - 0.012f * breath)
        to(P.TILT, 6f + 1.5f * breath)
        to(P.BODY_Y, 0.014f)
        to(P.LOOK_Y, 0.012f)
        to(P.MOUTH_ALPHA, 0.85f); to(P.MOUTH_ROUND, 1f); to(P.MOUTH_W, 0.32f); to(P.MOUTH_OPEN, 0.1f + 0.08f * breath)
        to(P.EARS, -0.45f)
        // whatever the resting face shows eases back to a plain sleeping face
        to(P.SMILE_L, 0f); to(P.SMILE_R, 0f); to(P.SAD_LID, 0f); to(P.EYE_ROUND, 0f); to(P.EYE_SCALE, 1f)
        to(P.HEART, 0f); to(P.STAR, 0f); to(P.CHEVRON_L, 0f); to(P.CHEVRON_R, 0f); to(P.TEAR_WELL, 0f)
        to(P.PUPIL_X, 0f); to(P.PUPIL_Y, 0f); to(P.LOOK_X, 0f); to(P.SHINE, 0f)
        to(P.BROW_ALPHA, 0f); to(P.BROW_L_ANGLE, 0f); to(P.BROW_R_ANGLE, 0f); to(P.BROW_L_Y, 0f); to(P.BROW_R_Y, 0f)
        to(P.MOUTH_SMILE, 0f); to(P.MOUTH_SKEW, 0f); to(P.MOUTH_WAVE, 0f); to(P.MOUTH_X, 0f)
        to(P.TONGUE, 0f); to(P.TEETH, 0f); to(P.GRIMACE, 0f); to(P.MOUTH_CAT, 0f); to(P.FLUSH, 0f); to(P.TEETH_CLOSED, 0f)
    }

    fun drawSleepFx(canvas: Canvas, now: Long, u: Float, amount: Float, fx: AvatarFxRenderer) {
        if (amount <= 0.02f) return
        val period = 2400f
        for (k in 0..2) {
            val lt = ((now + k * 800L) % period.toLong()).toFloat()
            val f = lt / period
            val x = u * (0.2f + 0.2f * f + 0.02f * sin(f * 6.28f))
            val y = -u * (0.2f + 0.3f * f)
            val s = u * (0.032f + 0.03f * f)
            fx.zLetter(canvas, x, y, s, -18f + 28f * f, window(lt, 0f, 380f, 1500f, period) * amount)
        }
    }
}
