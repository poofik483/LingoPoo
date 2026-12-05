package com.linguacall.app.avatar.ui

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * The avatar's "rig": every knob an expression, the sleep layer or a tap
 * reaction can turn, stored as one flat [FloatArray] so whole poses can
 * be blended ([lerpFrom]) and snapshotted cheaply every frame.
 *
 * Units: positions/sizes are fractions of the avatar's visual size
 * (`maxDim`, see [CallAvatarView]), angles are degrees. Every value at
 * its [NEUTRAL] default renders exactly the plain idle face, so the
 * idle/listening/speaking look is untouched when nothing is playing.
 */
internal class AvatarPose {
    val v = FloatArray(COUNT)

    init { reset() }

    operator fun get(i: Int) = v[i]
    operator fun set(i: Int, value: Float) { v[i] = value }

    fun reset() { NEUTRAL.copyInto(v) }
    fun copyFrom(other: AvatarPose) { other.v.copyInto(v) }

    /** this = lerp(from, this, f) — used to fade a new expression in from wherever the face currently is. */
    fun lerpFrom(from: AvatarPose, f: Float) {
        for (i in 0 until COUNT) v[i] = from.v[i] + (v[i] - from.v[i]) * f
    }

    companion object {
        // --- Body (whole avatar: glow, core, face, accessories) ---
        const val BODY_X = 0
        const val BODY_Y = 1
        const val SCALE_X = 2
        const val SCALE_Y = 3
        const val TILT = 4
        /** -1 dim … 0 normal … +1 extra bright. */
        const val GLOW = 5
        /** 0..1 blend of the glow towards hot pink (love). */
        const val GLOW_PINK = 6

        // --- Gaze ---
        const val LOOK_X = 7
        const val LOOK_Y = 8

        // --- Eyes ---
        /** 1 open … 0 closed into a relaxed "∪" arc. */
        const val OPEN_L = 9
        const val OPEN_R = 10
        /** 0 … 1 lower lid pushed up into a happy "∩" arc. */
        const val SMILE_L = 11
        const val SMILE_R = 12
        /** + droopy outer lids (sad/tired), − inner lids down (determined). */
        const val SAD_LID = 13
        const val EYE_SCALE = 14
        /** 0 pill … 1 big round eye. */
        const val EYE_ROUND = 15
        /** 0 … 1 dark pupil with catch-lights. */
        const val PUPIL = 16
        const val HEART = 17
        const val STAR = 18
        /** 0 … 1 squeezed "> <" eye. */
        const val CHEVRON_L = 19
        const val CHEVRON_R = 20

        // --- Brows ---
        const val BROW_ALPHA = 21
        const val BROW_L_Y = 22
        const val BROW_R_Y = 23
        /** + inner end up (worried), − inner end down (frown). */
        const val BROW_L_ANGLE = 24
        const val BROW_R_ANGLE = 25

        // --- Mouth ---
        const val MOUTH_ALPHA = 26
        const val MOUTH_W = 27
        /** −1 frown … +1 smile. */
        const val MOUTH_SMILE = 28
        const val MOUTH_OPEN = 29
        /** 0 "D" shaped open smile … 1 round "O". */
        const val MOUTH_ROUND = 30
        const val MOUTH_X = 31
        /** + right corner up (smirk). */
        const val MOUTH_SKEW = 32
        /** 0 … 1 wobbly "~" mouth. */
        const val MOUTH_WAVE = 33
        const val TONGUE = 34
        const val TONGUE_ANGLE = 35

        // --- Cheeks & props ---
        const val BLUSH = 36
        /** 0 … 1 sunglasses visible (Expression.COOL). */
        const val SHADES = 37
        const val SHADES_Y = 38
        /** 0 … 1 progress of a light glint sweeping across lenses (sunglasses and any eyewear). */
        const val GLINT = 39
        /** −1 ears/horns droop … +1 perk up. */
        const val EARS = 40

        // --- Added for the second batch of expressions ---
        /** Pupil radius multiplier (tiny flustered pupils … huge pleading ones). */
        const val PUPIL_SIZE = 41
        /** Pupil offset inside the eye, −1 … 1 of the free room (eyes darting). */
        const val PUPIL_X = 42
        const val PUPIL_Y = 43
        /** 0 … 1 extra sparkly catch-lights. */
        const val SHINE = 44
        /** 0 … 1 watery line of tears welling at the bottom of the eyes. */
        const val TEAR_WELL = 45
        /** Whole-face vertical offset (eyes, brows, mouth, cheeks) — melting, hiding. */
        const val FACE_Y = 46
        /** 0 … 1 two front teeth under the upper lip (nerd / biting lip). */
        const val TEETH = 47
        /** 0 … 1 wide toothy mouth; bends with [MOUTH_SMILE] (awkward 😬, clenched, evil grin). */
        const val GRIMACE = 48
        /** 0 … 1 ":3" cat mouth. */
        const val MOUTH_CAT = 49
        /** 0 … 1 red flush over the whole face. */
        const val FLUSH = 50
        /** 0 … 1 blend of the glow towards red (anger, overheating). */
        const val GLOW_RED = 51
        /** 0 … 1 thick nerd glasses (skipped when eyewear is already worn). */
        const val NERD_GLASSES = 52
        /** −1 … 1 where along the lower lip the tongue comes out (0 = middle, ±1 = a corner, like 😋). */
        const val TONGUE_SIDE = 53
        /** 0 … 1 the rows of a [GRIMACE] mouth meet (teeth clenched together) instead of leaving a gap. */
        const val TEETH_CLOSED = 54

        const val COUNT = 55

        val NEUTRAL = FloatArray(COUNT).apply {
            this[SCALE_X] = 1f; this[SCALE_Y] = 1f
            this[OPEN_L] = 1f; this[OPEN_R] = 1f
            this[EYE_SCALE] = 1f
            this[MOUTH_W] = 1f
            this[PUPIL_SIZE] = 1f
        }
    }
}

/** Small easing toolbox shared by the clips/renderers. */
internal object Ease {
    fun smooth(f: Float): Float { val x = f.coerceIn(0f, 1f); return x * x * (3f - 2f * x) }
    fun outCubic(f: Float): Float { val x = 1f - f.coerceIn(0f, 1f); return 1f - x * x * x }
    fun inCubic(f: Float): Float { val x = f.coerceIn(0f, 1f); return x * x * x }
    fun outBack(f: Float, s: Float = 1.70158f): Float {
        val x = f.coerceIn(0f, 1f) - 1f
        return x * x * ((s + 1f) * x + s) + 1f
    }

    /** 0 → 1 → 0 window: rises over [a]..[b], holds, falls over [c]..[d] (all in ms). */
    fun window(t: Float, a: Float, b: Float, c: Float, d: Float): Float = when {
        t <= a || t >= d -> 0f
        t < b -> smooth((t - a) / (b - a))
        t <= c -> 1f
        else -> 1f - smooth((t - c) / (d - c))
    }

    /** Same as [window] but the rise overshoots like a spring pop. */
    fun popWindow(t: Float, a: Float, b: Float, c: Float, d: Float): Float = when {
        t <= a || t >= d -> 0f
        t < b -> outBack((t - a) / (b - a), 2.4f)
        t <= c -> 1f
        else -> 1f - smooth((t - c) / (d - c))
    }

    fun wave(t: Float, periodMs: Float, phase: Float = 0f): Float = sin((t / periodMs + phase) * 2f * PI.toFloat())

    /** Damped oscillation starting at 0 with velocity, for jelly wobbles. */
    fun wobble(t: Float, periodMs: Float, decayMs: Float): Float =
        if (t < 0f) 0f else exp(-t / decayMs) * sin(t / periodMs * 2f * PI.toFloat())

    fun lerp(a: Float, b: Float, f: Float) = a + (b - a) * f
}

/**
 * Keyframed curve: `Track(t0, v0, t1, v1, …)` (times in ms), smooth
 * in/out between keys. Overshoot/anticipation is authored explicitly as
 * extra keys (e.g. 0 → 1.15 → 1), which reads far livelier than a single
 * eased 0 → 1 ramp. Tracks are built once per clip, so evaluating them
 * every frame allocates nothing.
 */
internal class Track(private vararg val kv: Float) {
    init { require(kv.size >= 2 && kv.size % 2 == 0) }

    operator fun invoke(t: Float): Float {
        if (t <= kv[0]) return kv[1]
        var i = 0
        while (i + 3 < kv.size) {
            val t1 = kv[i + 2]
            if (t <= t1) {
                val t0 = kv[i]
                val f = if (t1 > t0) (t - t0) / (t1 - t0) else 1f
                return kv[i + 1] + (kv[i + 3] - kv[i + 1]) * Ease.smooth(f)
            }
            i += 2
        }
        return kv[kv.size - 1]
    }
}
