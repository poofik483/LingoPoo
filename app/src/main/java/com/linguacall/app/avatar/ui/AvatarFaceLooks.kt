package com.linguacall.app.avatar.ui

import com.linguacall.app.avatar.model.AvatarFace
import com.linguacall.app.avatar.ui.AvatarPose.Companion as P

/**
 * Turns an [AvatarFace] (the resting face) into rig values. Everything is expressed with the same pose
 * parameters the expression clips use, so the face renderer needs no special cases and a clip can morph
 * continuously out of any resting face and back into it (see CallAvatarView.updatePose).
 */
internal object AvatarFaceLooks {

    /** Writes [face] into [p] (starting from the neutral pose). */
    fun apply(face: AvatarFace, p: AvatarPose) {
        p.reset()
        eyes(face.eyes, p)
        mouth(face.mouth, p)
        brows(face.brows, p)
        cheeks(face.cheeks, p)
    }

    private fun both(p: AvatarPose, l: Int, r: Int, v: Float) { p[l] = v; p[r] = v }

    private fun eyes(eyes: AvatarFace.Eyes, p: AvatarPose) {
        when (eyes) {
            AvatarFace.Eyes.PLAIN -> Unit
            AvatarFace.Eyes.PUPILS -> { p[P.EYE_ROUND] = 0.4f; p[P.PUPIL] = 1f }
            AvatarFace.Eyes.BIG_PUPILS -> { p[P.EYE_ROUND] = 0.55f; p[P.PUPIL] = 1f; p[P.PUPIL_SIZE] = 1.35f }
            AvatarFace.Eyes.GLOSSY -> { p[P.EYE_ROUND] = 0.6f; p[P.PUPIL] = 1f; p[P.PUPIL_SIZE] = 1.4f; p[P.SHINE] = 1f }
            AvatarFace.Eyes.TINY_PUPILS -> { p[P.EYE_ROUND] = 0.75f; p[P.PUPIL] = 1f; p[P.PUPIL_SIZE] = 0.42f }
            AvatarFace.Eyes.ROUND -> { p[P.EYE_ROUND] = 1f; p[P.EYE_SCALE] = 1.06f; p[P.PUPIL] = 1f; p[P.PUPIL_SIZE] = 0.8f }
            AvatarFace.Eyes.SMALL -> { p[P.EYE_ROUND] = 1f; p[P.EYE_SCALE] = 0.55f }
            AvatarFace.Eyes.HAPPY -> both(p, P.SMILE_L, P.SMILE_R, 1f)
            AvatarFace.Eyes.CALM -> both(p, P.OPEN_L, P.OPEN_R, 0f)
            AvatarFace.Eyes.SLEEPY -> {
                both(p, P.OPEN_L, P.OPEN_R, 0.6f); p[P.SAD_LID] = 0.5f
                p[P.EYE_ROUND] = 0.35f; p[P.PUPIL] = 1f; p[P.PUPIL_SIZE] = 0.9f; p[P.PUPIL_Y] = 0.5f
            }
            AvatarFace.Eyes.SQUINT -> {
                both(p, P.OPEN_L, P.OPEN_R, 0.8f); both(p, P.SMILE_L, P.SMILE_R, 0.3f); p[P.SAD_LID] = -0.3f
                p[P.EYE_ROUND] = 0.45f; p[P.PUPIL] = 1f; p[P.PUPIL_SIZE] = 0.85f; p[P.PUPIL_X] = 0.3f
            }
            AvatarFace.Eyes.DETERMINED -> { p[P.SAD_LID] = -0.6f; p[P.EYE_ROUND] = 0.35f; p[P.PUPIL] = 1f }
            AvatarFace.Eyes.SAD -> {
                p[P.SAD_LID] = 0.6f; p[P.EYE_ROUND] = 0.4f; p[P.PUPIL] = 1f
                p[P.PUPIL_Y] = 0.35f; p[P.SHINE] = 0.3f
            }
            AvatarFace.Eyes.TEARY -> {
                p[P.SAD_LID] = 0.35f; p[P.EYE_ROUND] = 0.55f; p[P.PUPIL] = 1f; p[P.PUPIL_SIZE] = 1.3f
                p[P.SHINE] = 0.8f; p[P.TEAR_WELL] = 0.75f
            }
            AvatarFace.Eyes.WINK -> {
                p[P.OPEN_L] = 0f; p[P.SMILE_L] = 1f
                p[P.EYE_ROUND] = 0.35f; p[P.PUPIL] = 1f
            }
            AvatarFace.Eyes.SIDE -> {
                both(p, P.OPEN_L, P.OPEN_R, 0.8f); p[P.SAD_LID] = -0.2f
                p[P.EYE_ROUND] = 0.65f; p[P.PUPIL] = 1f; p[P.PUPIL_SIZE] = 0.7f; p[P.PUPIL_X] = 1f; p[P.LOOK_X] = 0.015f
            }
            AvatarFace.Eyes.LOOK_UP -> {
                p[P.EYE_ROUND] = 0.6f; p[P.PUPIL] = 1f; p[P.PUPIL_SIZE] = 0.75f; p[P.PUPIL_Y] = -1f; p[P.PUPIL_X] = 0.45f
                p[P.LOOK_Y] = -0.006f; p[P.LOOK_X] = 0.006f
            }
            AvatarFace.Eyes.SQUEEZED -> both(p, P.CHEVRON_L, P.CHEVRON_R, 1f)
            AvatarFace.Eyes.HEARTS -> p[P.HEART] = 1f
            AvatarFace.Eyes.STARS -> p[P.STAR] = 1f
        }
    }

    private fun mouth(mouth: AvatarFace.Mouth, p: AvatarPose) {
        if (mouth == AvatarFace.Mouth.NONE) return
        p[P.MOUTH_ALPHA] = 1f
        when (mouth) {
            AvatarFace.Mouth.NONE -> Unit
            AvatarFace.Mouth.SMALL_SMILE -> { p[P.MOUTH_W] = 0.5f; p[P.MOUTH_SMILE] = 0.45f }
            AvatarFace.Mouth.SMILE -> { p[P.MOUTH_W] = 0.8f; p[P.MOUTH_SMILE] = 0.6f }
            AvatarFace.Mouth.BIG_SMILE -> { p[P.MOUTH_W] = 1.1f; p[P.MOUTH_SMILE] = 0.95f }
            AvatarFace.Mouth.OPEN_SMILE -> { p[P.MOUTH_W] = 0.95f; p[P.MOUTH_SMILE] = 0.8f; p[P.MOUTH_OPEN] = 0.45f }
            AvatarFace.Mouth.LAUGH -> { p[P.MOUTH_W] = 1.1f; p[P.MOUTH_SMILE] = 1f; p[P.MOUTH_OPEN] = 0.95f }
            AvatarFace.Mouth.GRIN -> { p[P.GRIMACE] = 1f; p[P.MOUTH_SMILE] = 0.85f; p[P.MOUTH_W] = 1.05f; p[P.MOUTH_OPEN] = 0.2f }
            AvatarFace.Mouth.TEETH -> { p[P.MOUTH_W] = 0.8f; p[P.MOUTH_SMILE] = 0.55f; p[P.MOUTH_OPEN] = 0.6f; p[P.TEETH] = 1f }
            AvatarFace.Mouth.CAT -> p[P.MOUTH_CAT] = 1f
            AvatarFace.Mouth.TONGUE -> { p[P.MOUTH_W] = 0.7f; p[P.MOUTH_SMILE] = 0.55f; p[P.MOUTH_OPEN] = 0.06f; p[P.TONGUE] = 0.85f }
            AvatarFace.Mouth.YUMMY -> { p[P.MOUTH_W] = 0.8f; p[P.MOUTH_SMILE] = 0.8f; p[P.TONGUE] = 0.65f; p[P.TONGUE_SIDE] = 0.85f }
            AvatarFace.Mouth.SMIRK -> { p[P.MOUTH_W] = 0.7f; p[P.MOUTH_SMILE] = 0.15f; p[P.MOUTH_SKEW] = 0.7f; p[P.MOUTH_X] = 0.01f }
            AvatarFace.Mouth.FLAT -> { p[P.MOUTH_W] = 0.55f; p[P.MOUTH_SMILE] = 0f }
            AvatarFace.Mouth.WAVY -> { p[P.MOUTH_W] = 0.62f; p[P.MOUTH_WAVE] = 0.85f; p[P.MOUTH_SMILE] = -0.05f }
            AvatarFace.Mouth.FROWN -> { p[P.MOUTH_W] = 0.62f; p[P.MOUTH_SMILE] = -0.6f }
            AvatarFace.Mouth.OPEN -> { p[P.MOUTH_W] = 0.62f; p[P.MOUTH_OPEN] = 0.35f; p[P.MOUTH_ROUND] = 0.35f; p[P.MOUTH_SMILE] = 0.15f }
            AvatarFace.Mouth.SMALL_O -> { p[P.MOUTH_W] = 0.34f; p[P.MOUTH_OPEN] = 0.42f; p[P.MOUTH_ROUND] = 1f }
            AvatarFace.Mouth.O -> { p[P.MOUTH_W] = 0.5f; p[P.MOUTH_OPEN] = 0.6f; p[P.MOUTH_ROUND] = 1f }
            AvatarFace.Mouth.SCREAM -> { p[P.MOUTH_W] = 0.8f; p[P.MOUTH_OPEN] = 1f; p[P.MOUTH_ROUND] = 0.65f; p[P.MOUTH_SMILE] = -0.4f }
            // teeth together, and the same size it talks with — no jump when it starts speaking
            AvatarFace.Mouth.CLENCHED -> { p[P.GRIMACE] = 0.62f; p[P.MOUTH_SMILE] = -0.12f; p[P.MOUTH_W] = 0.8f; p[P.TEETH_CLOSED] = 1f }
        }
    }

    /**
     * While speaking, mouths that are already open at rest (a laugh, "O", a scream…) would only get bigger and
     * read as laughing. They switch to a normal talking mouth of their own character instead — it closes between
     * syllables; clenched teeth only part a little, ":3" talks with a small soft mouth, and a face with
     * [AvatarFace.Talk.NORMAL] always talks with an ordinary mouth. Returns false
     * for mouths that talk by opening their own shape a little (smiles, tongue, smirk, flat, wavy, frown).
     *
     * [open] 0…1 is how open the talking mouth is this frame, [vowel] −1…1 shifts it between a wide and a round
     * vowel. Writes the mouth values into [p].
     */
    fun talkMouth(face: AvatarFace, rest: AvatarPose, p: AvatarPose, open: Float, vowel: Float): Boolean {
        fun set(w: Float, smile: Float, round: Float, base: Float, range: Float) {
            p[P.MOUTH_ALPHA] = 1f
            p[P.MOUTH_W] = w * (1f + 0.1f * vowel)
            p[P.MOUTH_SMILE] = smile
            p[P.MOUTH_ROUND] = (round - 0.2f * vowel).coerceIn(0f, 1f)
            p[P.MOUTH_OPEN] = base + range * open
            p[P.MOUTH_SKEW] = 0f; p[P.MOUTH_WAVE] = 0f
            p[P.GRIMACE] = 0f; p[P.MOUTH_CAT] = 0f; p[P.TONGUE] = 0f; p[P.TEETH] = 0f; p[P.TEETH_CLOSED] = 0f
        }
        if (face.talk == AvatarFace.Talk.NORMAL && face.mouth != AvatarFace.Mouth.NONE) {
            // an ordinary talking mouth that only keeps the mood of the resting one
            set(0.62f, (rest[P.MOUTH_SMILE] * 0.6f).coerceIn(-0.3f, 0.45f), 0.2f, 0.04f, 0.38f)
            return true
        }
        when (face.mouth) {
            AvatarFace.Mouth.OPEN_SMILE -> set(0.8f, 0.6f, 0f, 0.04f, 0.42f)
            AvatarFace.Mouth.LAUGH -> set(0.85f, 0.65f, 0f, 0.05f, 0.45f)
            AvatarFace.Mouth.TEETH -> { set(0.7f, 0.45f, 0f, 0.14f, 0.36f); p[P.TEETH] = 1f }
            AvatarFace.Mouth.OPEN -> set(0.6f, 0.15f, 0.3f, 0.04f, 0.4f)
            AvatarFace.Mouth.SMALL_O -> set(0.4f, 0f, 0.9f, 0.12f, 0.36f)
            AvatarFace.Mouth.O -> set(0.5f, 0f, 0.85f, 0.14f, 0.42f)
            // clenched teeth keep their teeth and only part a little
            AvatarFace.Mouth.GRIN -> set(0.72f, 0.5f, 0f, 0.04f, 0.4f)
            AvatarFace.Mouth.CLENCHED -> { set(0.78f, -0.1f, 0f, 0f, 0.26f); p[P.GRIMACE] = 0.6f }
            // ":3" has no width of its own — it talks with a small soft mouth
            AvatarFace.Mouth.CAT -> set(0.5f, 0.35f, 0.15f, 0.03f, 0.34f)
            AvatarFace.Mouth.SCREAM -> set(0.56f, -0.2f, 0.7f, 0.14f, 0.46f)
            else -> return false
        }
        return true
    }

    private fun brows(brows: AvatarFace.Brows, p: AvatarPose) {
        if (brows == AvatarFace.Brows.NONE) return
        p[P.BROW_ALPHA] = 1f
        when (brows) {
            AvatarFace.Brows.NONE, AvatarFace.Brows.CALM -> Unit
            AvatarFace.Brows.RAISED -> { both(p, P.BROW_L_Y, P.BROW_R_Y, 0.016f); both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, 5f) }
            AvatarFace.Brows.WORRIED -> { both(p, P.BROW_L_Y, P.BROW_R_Y, 0.006f); both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, 16f) }
            AvatarFace.Brows.ANGRY -> { both(p, P.BROW_L_Y, P.BROW_R_Y, -0.01f); both(p, P.BROW_L_ANGLE, P.BROW_R_ANGLE, -18f) }
            AvatarFace.Brows.SKEPTIC -> {
                p[P.BROW_L_Y] = 0.02f; p[P.BROW_L_ANGLE] = 8f
                p[P.BROW_R_Y] = -0.006f; p[P.BROW_R_ANGLE] = -10f
            }
        }
    }

    private fun cheeks(cheeks: AvatarFace.Cheeks, p: AvatarPose) {
        when (cheeks) {
            AvatarFace.Cheeks.NONE -> Unit
            AvatarFace.Cheeks.BLUSH -> p[P.BLUSH] = 0.32f
            AvatarFace.Cheeks.SHY -> p[P.BLUSH] = 1f
            AvatarFace.Cheeks.FLUSH -> { p[P.BLUSH] = 0.6f; p[P.FLUSH] = 0.45f }
        }
    }
}
