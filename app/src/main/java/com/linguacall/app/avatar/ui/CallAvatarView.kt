package com.linguacall.app.avatar.ui

// Standalone copy of com.linguacall.app.ui.call.CallAvatarView from the
// main LinguaCall project, for tuning animations in isolation. The
// surrounding call-screen replica and control panel live in
// MainActivity. This view is now split across a few files in the same
// package so each part stays readable — copy all of them back together:
//   CallAvatarView.kt            public API, modes, touch, glow/core, frame loop
//   AvatarPose.kt                the rig (pose parameters) + easing/keyframe helpers
//   AvatarExpressionClips.kt     every expression's choreography, sleep & tap layers
//   AvatarFaceRenderer.kt        eyes / brows / mouth / cheeks / sunglasses
//   AvatarFaceLooks.kt           resting faces (model/AvatarFace.kt) → rig values — see [face]
//   AvatarFxRenderer.kt          floating symbols (?, sparkles, hearts, z, puff…)
//   AvatarAccessoryRenderer.kt   accessories (delegates to the family renderers below)
//   AvatarHairRenderer.kt / AvatarHatRenderer.kt / AvatarHornRenderer.kt /
//   AvatarHeadwearRenderer.kt / AvatarMaskRenderer.kt / AvatarEffectRenderer.kt
//   AvatarEyewearRenderer.kt     glasses (separate slot)
//   AvatarHandsRenderer.kt       hands slot: static glove poses
//   AvatarGloves.kt              the glove shapes, shared by the hands slot and the expressions
//   AvatarNeckRenderer.kt        neck slot: scarf, snood, collars
//   AvatarCapRenderer.kt         pompom hat, beret, witch hat, bunny-ear cap
//   model/AvatarItemStyle.kt     per-item customization (colors, parts, filter, size) — see styleOf/setStyle/wear
// Doc comments below still mention CallActivity/AvatarPreviewActivity/
// SettingsRepository from that project on purpose — they explain WHY
// each piece exists there.

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.linguacall.app.R
import com.linguacall.app.avatar.model.AvatarAccessory
import com.linguacall.app.avatar.model.AvatarCustomItem
import com.linguacall.app.avatar.model.AvatarEffect
import com.linguacall.app.avatar.model.AvatarEyewear
import com.linguacall.app.avatar.model.AvatarFace
import com.linguacall.app.avatar.model.AvatarHair
import com.linguacall.app.avatar.model.AvatarHandDesign
import com.linguacall.app.avatar.model.AvatarHands
import com.linguacall.app.avatar.model.AvatarItemStyle
import com.linguacall.app.avatar.model.AvatarMask
import com.linguacall.app.avatar.model.AvatarNeck
import com.linguacall.app.avatar.model.AvatarSlot
import com.linguacall.app.avatar.ui.AvatarPose.Companion as P
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * The living "face" shown during a call: a soft glowing blob with two
 * eyes that wander and blink on their own, inside a glow that widens
 * with the tutor's ACTUAL voice level.
 *
 * The pulse is driven by [setVoiceLevel], fed from real audio in both
 * directions: [com.linguacall.app.ui.call.CallAudioPlayer]'s
 * [android.media.audiofx.Visualizer] readout while the tutor is
 * speaking, and the microphone's own `MediaRecorder.getMaxAmplitude()`
 * while listening (see [CallActivity]). [Mode.IDLE] keeps a small
 * constant ambient breath, which is cosmetic and never claims to track
 * real sound. The idle/listening/speaking look, the wander, the blink
 * and the voice pulse are unchanged from the previous version.
 *
 * This view also owns tap feedback: [onTapToInterrupt] fires once per
 * confirmed touch that actually lands on the avatar itself —
 * [onTouchEvent] hit-tests against the drawn circle (with a
 * [tapHitMargin] margin), not this View's own bounds (which are much
 * bigger purely so the tap ripple never gets clipped). A plain tap gets
 * a ripple plus a jelly wobble of the whole body; a tap right on the
 * face additionally gets an "ouch" — eyes squeeze into "> <", brows
 * furrow and the body recoils.
 *
 * Holding and dragging a finger makes the eyes track it (see
 * [beginGaze]/[updateGazeTarget]/[endGaze]); lifting still fires the tap
 * reaction at the position where the finger FIRST landed.
 *
 * With [hands] worn the gloves join in: a tap on a glove is a high five,
 * holding a glove and dragging pulls it along, holding anywhere else makes
 * the nearest hand reach for the finger, a face poke brings a hand over to
 * rub the spot — see [AvatarHandsRenderer]. Two fingers move both hands at once.
 *
 * Expressions ([playExpression]) are authored as keyframed clips over a
 * shared rig ([AvatarPose]): body squash/stretch/hop/tilt, eyes that
 * morph between pill / "∪" / "∩" / droopy / round-with-pupils / hearts /
 * stars / "> <", curved brows, a shaped mouth with tongue, blush and
 * floating extras. A new expression blends in from wherever the face
 * currently is, so rapid re-triggering never snaps.
 *
 * [accessory] is a persistent, purely cosmetic appearance choice (see
 * [AvatarAccessory]) that shows up during a real call too, set from
 * [com.linguacall.app.data.SettingsRepository.avatarAccessory].
 *
 * [hands] keeps the two gloves on screen in a static pose (optionally on a
 * see [AvatarHands] and [AvatarHandsRenderer].
 */
class CallAvatarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class Mode { IDLE, LISTENING, SPEAKING }

    var mode: Mode = Mode.IDLE
        set(value) {
            field = value
        }

    /**
     * Real, externally-supplied 0f..1f voice level for the current
     * [mode] — see the class doc. @Volatile because it's written from a
     * background coroutine and read from the main-thread ticker.
     */
    @Volatile
    private var externalLevel = 0f

    fun setVoiceLevel(level: Float) {
        externalLevel = level.coerceIn(0f, 1f)
    }

    /**
     * Fires once per confirmed touch that landed on the avatar itself
     * (see [onTouchEvent]'s hit-test), on release — [CallActivity]
     * decides what that means right now, this view only decides which
     * VISUAL reaction to play (see [handleTap]).
     */
    var onTapToInterrupt: (() -> Unit)? = null

    /** How far past the drawn circle's own edge a touch still counts as "on the avatar" — see [onTouchEvent]. */
    var tapHitMargin: Float = AVATAR_HIT_MARGIN

    /**
     * A situational reaction, distinct from the constant [mode]-driven
     * animation. [CURIOUS] and [CONFUSED] are the two wired into real
     * moments in [CallActivity]; the rest exist for
     * [AvatarPreviewActivity] and future triggers (praise → [HAPPY]/
     * [EXCITED], waiting for the model → [THINKING], a joke → [LAUGHING]
     * /[PLAYFUL]/[HOLD_LAUGH], a mistake → [AWKWARD]/[SHY_SMUG], etc.).
     *
     * DROWSY was removed (it duplicated [sleepy]). ANGRY is back as a
     * cartoonish, puffed-up grump rather than a hostile look.
     *
     * [duringSleep] splits them in two sets: awake expressions only play
     * while not [sleepy], sleep ones (SLEEP_*) only while [sleepy] — see
     * [playExpression], which ignores the wrong set.
     */
    enum class Expression(val duringSleep: Boolean = false) {
        // joy
        HAPPY, LAUGHING, EXCITED, LOVE, HOLD_LAUGH, DROOLING,
        // shy
        SHY, SHY_POKE, FLUSTERED, SHY_SMUG, AWKWARD, HIDE, GIGGLE,
        // cheeky
        WINK, PLAYFUL, COOL, SMIRK, NERD, EVIL, HINT, SIDE_EYE,
        // attention
        CURIOUS, THINKING, CONFUSED, SURPRISED,
        // feelings
        SAD, CRYING, PLEADING, ANGRY, POUT, ANNOYED, RELIEVED,
        // reactions
        SPLASH,
        // asleep only
        SLEEP_BUBBLE(true), SLEEP_DREAM(true), SLEEP_STIR(true)
    }

    /**
     * The resting face ("статичный вид") — eyes, mouth, brows and cheeks shown when no expression is playing.
     * Expressions play over it and ease back into it; the eyes keep wandering and blinking, the mouth talks in
     * [Mode.SPEAKING]. Changing it morphs smoothly. [AvatarFace.DEFAULT] is the original plain face.
     */
    var face: AvatarFace = AvatarFace.DEFAULT
        set(value) {
            if (field == value) return
            field = value
            applyFace()
        }

    /** A situational resting face laid over the chosen one (see [setMoodFace]), and the face the rig is actually heading to. */
    private var moodFace: AvatarFace? = null
    private var shownFace: AvatarFace = AvatarFace.DEFAULT

    /**
     * A situational resting face ("an expression without an animation"): shown instead of the chosen one until it is cleared
     * with null, morphing in and out like any face change. The chosen face itself ([face]) is left alone.
     */
    fun setMoodFace(mood: AvatarFace?) {
        if (mood == moodFace) return
        moodFace = mood
        applyFace()
    }

    private fun applyFace() {
        val shown = moodFace ?: face
        if (shown == shownFace) return
        shownFace = shown
        restFrom.copyFrom(restPose)
        AvatarFaceLooks.apply(shown, restTarget)
        faceChangedAt = SystemClock.uptimeMillis()
        invalidate()
    }

    /** Drives reactions during a call ([AvatarDirector]); null elsewhere, so the lab and the previews stay still. */
    var director: AvatarDirector? = null

    /** Hairstyle — its own slot, worn together with [accessory], [mask], [eyewear] and [effect]. See [AvatarHair]. */
    var hair: AvatarHair = AvatarHair.NONE
        set(value) {
            if (field == value) return
            field = value
            accessoryRenderer.onHairChanged(SystemClock.uptimeMillis())
            invalidate()
        }

    /** Sparkles etc. around the avatar — its own slot. See [AvatarEffect]. */
    var effect: AvatarEffect = AvatarEffect.NONE
        set(value) {
            if (field == value) return
            field = value
            accessoryRenderer.onEffectChanged(value, SystemClock.uptimeMillis())
            invalidate()
        }

    /** What's worn on the head (ears, horns, hats…; one at a time) — see [AvatarAccessory]. */
    var accessory: AvatarAccessory = AvatarAccessory.NONE
        set(value) {
            if (field == value) return
            field = value
            accessoryRenderer.onAccessoryChanged(value, SystemClock.uptimeMillis())
            invalidate()
        }

    /** Glasses — a separate cosmetic slot so they combine with any [accessory]. See [AvatarEyewear]. */
    var eyewear: AvatarEyewear = AvatarEyewear.NONE
        set(value) {
            if (field == value) return
            field = value
            eyewearRenderer.onEyewearChanged(SystemClock.uptimeMillis())
            invalidate()
        }

    /**
     * Hands slot: a static pose of the two gloves, always visible — see
     * [AvatarHands]. Expressions that need their own hands borrow them for a moment.
     */
    var hands: AvatarHands = AvatarHands.NONE
        set(value) {
            if (field == value) return
            field = value
            gesture = null
            applyHands()
        }

    /** A hands pose borrowed for a moment (see [playGesture]) with the time it ends, and the pose the hands renderer is actually in. */
    private var gesture: AvatarHands? = null
    private var gestureUntil = 0L
    private var shownHands: AvatarHands = AvatarHands.NONE

    /**
     * Holds the hands in another pose of the same slot for [holdMs] — a gesture — then they go back to the chosen one. Drawn
     * with the chosen hand design, so paws gesture as paws. Does nothing without hands or while asleep.
     */
    fun playGesture(pose: AvatarHands, holdMs: Long): Boolean {
        if (hands == AvatarHands.NONE || sleepy || pose == AvatarHands.NONE) return false
        gesture = pose
        gestureUntil = SystemClock.uptimeMillis() + holdMs
        applyHands()
        return true
    }

    /** Ends a gesture early: the hands go back to the chosen pose. */
    fun clearGesture() {
        if (gesture == null) return
        gesture = null
        applyHands()
    }

    private fun applyHands() {
        val shown = gesture?.takeIf { hands != AvatarHands.NONE } ?: hands
        if (shown == shownHands) return
        val old = shownHands
        shownHands = shown
        handsRenderer.onHandsChanged(old, shown, SystemClock.uptimeMillis())
        invalidate()
    }

    /** Whether an expression clip is playing right now (the director avoids starting one over another). */
    val hasActiveClip: Boolean get() = activeClip != null

    /** The current smoothed voice level, 0..1 (what the talking mouth and the director read). */
    val speakAmplitudeNow: Float get() = speakAmplitude

    /** Neck slot: scarf, snood or a collar — combines with everything. See [AvatarNeck]. */
    var neck: AvatarNeck = AvatarNeck.NONE
        set(value) {
            if (field == value) return
            field = value
            neckRenderer.onEquip(SystemClock.uptimeMillis())
            invalidate()
        }

    /** Face slot (a mask or the mustache) — combines with [hair], [accessory] and [eyewear]. See [AvatarMask]. */
    var mask: AvatarMask = AvatarMask.NONE
        set(value) {
            if (field == value) return
            field = value
            accessoryRenderer.onMaskChanged(SystemClock.uptimeMillis())
            invalidate()
        }

    // --- Customization ----------------------------------------------------
    //
    // Every slot has a style: named colors and parts the item's renderer reads, a color filter
    // (hue / saturation / brightness / recolor) and size / position. Defaults draw items as designed.

    var hairStyle: AvatarItemStyle = AvatarItemStyle.DEFAULT
        set(value) { field = value; invalidate() }
    var accessoryStyle: AvatarItemStyle = AvatarItemStyle.DEFAULT
        set(value) { field = value; invalidate() }
    var maskStyle: AvatarItemStyle = AvatarItemStyle.DEFAULT
        set(value) { field = value; invalidate() }
    var eyewearStyle: AvatarItemStyle = AvatarItemStyle.DEFAULT
        set(value) { field = value; invalidate() }
    var effectStyle: AvatarItemStyle = AvatarItemStyle.DEFAULT
        set(value) { field = value; invalidate() }
    /** Shape the hands are drawn with, independent of their pose — see [AvatarHandDesign]. */
    var handDesign: AvatarHandDesign = AvatarHandDesign.GLOVES
        set(value) {
            if (field == value) return
            field = value
            handsRenderer.design = value
            invalidate()
        }

    var handsStyle: AvatarItemStyle = AvatarItemStyle.DEFAULT
        set(value) { field = value; invalidate() }
    var neckStyle: AvatarItemStyle = AvatarItemStyle.DEFAULT
        set(value) { field = value; invalidate() }

    fun styleOf(slot: AvatarSlot): AvatarItemStyle = when (slot) {
        AvatarSlot.HAIR -> hairStyle
        AvatarSlot.HEAD -> accessoryStyle
        AvatarSlot.FACE -> maskStyle
        AvatarSlot.EYEWEAR -> eyewearStyle
        AvatarSlot.EFFECT -> effectStyle
        AvatarSlot.HANDS -> handsStyle
        AvatarSlot.NECK -> neckStyle
    }

    fun setStyle(slot: AvatarSlot, style: AvatarItemStyle) {
        when (slot) {
            AvatarSlot.HAIR -> hairStyle = style
            AvatarSlot.HEAD -> accessoryStyle = style
            AvatarSlot.FACE -> maskStyle = style
            AvatarSlot.EYEWEAR -> eyewearStyle = style
            AvatarSlot.EFFECT -> effectStyle = style
            AvatarSlot.HANDS -> handsStyle = style
            AvatarSlot.NECK -> neckStyle = style
        }
    }

    /** Enum name of what's worn in [slot] ("NONE" when empty). */
    fun baseOf(slot: AvatarSlot): String = when (slot) {
        AvatarSlot.HAIR -> hair.name
        AvatarSlot.HEAD -> accessory.name
        AvatarSlot.FACE -> mask.name
        AvatarSlot.EYEWEAR -> eyewear.name
        AvatarSlot.EFFECT -> effect.name
        AvatarSlot.HANDS -> hands.name
        AvatarSlot.NECK -> neck.name
    }

    /** Puts the base item [name] into [slot]; false if there is no such item. Doesn't touch the style. */
    fun setBase(slot: AvatarSlot, name: String): Boolean {
        when (slot) {
            AvatarSlot.HAIR -> hair = AvatarHair.values().firstOrNull { it.name == name } ?: return false
            AvatarSlot.HEAD -> accessory = AvatarAccessory.values().firstOrNull { it.name == name } ?: return false
            AvatarSlot.FACE -> mask = AvatarMask.values().firstOrNull { it.name == name } ?: return false
            AvatarSlot.EYEWEAR -> eyewear = AvatarEyewear.values().firstOrNull { it.name == name } ?: return false
            AvatarSlot.EFFECT -> effect = AvatarEffect.values().firstOrNull { it.name == name } ?: return false
            AvatarSlot.HANDS -> hands = AvatarHands.values().firstOrNull { it.name == name } ?: return false
            AvatarSlot.NECK -> neck = AvatarNeck.values().firstOrNull { it.name == name } ?: return false
        }
        return true
    }

    /** Wears a custom item: its base item plus its style. False if the base item no longer exists. */
    fun wear(item: AvatarCustomItem): Boolean {
        if (!setBase(item.slot, item.base)) return false
        setStyle(item.slot, item.style)
        return true
    }

    private val layerPaints = HashMap<AvatarSlot, Pair<AvatarItemStyle, Paint>>()

    /** Opens the slot's style layer (color filter and/or transform); returns the save count for [endStyled], or −1. */
    private fun beginStyled(canvas: Canvas, slot: AvatarSlot, style: AvatarItemStyle, coreRadius: Float): Int {
        // size / position only apply to effects: clothing always sits exactly on the head
        val transform = slot == AvatarSlot.EFFECT && style.hasTransform
        if (!style.hasColorFilter && !transform) return -1
        val count = if (style.hasColorFilter) {
            val cached = layerPaints[slot]
            val paint = if (cached != null && cached.first == style) cached.second else Paint().also {
                it.colorFilter = ColorMatrixColorFilter(style.colorMatrix())
                layerPaints[slot] = style to it
            }
            canvas.saveLayer(null as RectF?, paint)
        } else {
            canvas.save()
        }
        if (transform) {
            canvas.translate(style.offsetX * coreRadius, style.offsetY * coreRadius)
            canvas.scale(style.scale, style.scale)
        }
        return count
    }

    private fun endStyled(canvas: Canvas, count: Int) {
        if (count >= 0) canvas.restoreToCount(count)
    }

    /**
     * True while the avatar should look dormant: eyes eased shut into
     * relaxed arcs, slow deep breathing, dimmer glow and drifting "z"s;
     * random blinking/wandering paused. [CallActivity] sets this for the
     * dead time between the call screen opening and the tutor having its
     * first line ready. Setting it back to `false` plays a stretch-pop
     * "waking up" and a [Expression.CURIOUS] look right after.
     */
    var sleepy: Boolean = false
        set(value) {
            if (field == value) return
            val now = SystemClock.uptimeMillis()
            sleepFrom = sleepLevel(now)
            sleepChangedAt = now
            field = value
            if (value) {
                removeCallbacks(lookAroundRunnable)
                removeCallbacks(blinkRunnable)
                gesture = null
                applyHands()
                // an awake expression must not keep running on a sleeping face
                if (activeClip?.duringSleep == false) stopExpression()
            } else {
                if (activeClip?.duringSleep == true) activeClip = null
                postDelayed(lookAroundRunnable, Random.nextLong(300, 700))
                postDelayed(blinkRunnable, Random.nextLong(1800, 3200))
                wakeStart = now
                playExpression(Expression.CURIOUS)
            }
        }

    // Re-read on every attach (see applyAccentTheme) rather than fixed at
    // construction: this view is used by the call screen, the avatar
    // editor and the preview, and reading settings here themes all of
    // them without each one having to pass the choice down.
    private var glowColorBright = ContextCompat.getColor(context, R.color.accent_magenta)
    private var glowColorSoft = ContextCompat.getColor(context, R.color.accent_violet)
    private val defaultCoreColor = ContextCompat.getColor(context, R.color.call_surface)

    /**
     * The avatar's own colours, chosen in the lab (the profile): the aura's bright and soft tones and the body disc. null =
     * the accent theme's aura / the standard body disc.
     */
    var auraBright: Int? = null
        set(value) { if (field != value) { field = value; invalidate() } }
    var auraSoft: Int? = null
        set(value) { if (field != value) { field = value; invalidate() } }
    var bodyColor: Int? = null
        set(value) { if (field != value) { field = value; invalidate() } }

    /** The body disc actually drawn: the avatar's own colour or the standard one. */
    val coreColor: Int get() = bodyColor ?: defaultCoreColor

    /** The standard body disc, for the lab's "default" swatch. */
    val standardCoreColor: Int get() = defaultCoreColor

    /** The accent theme's own aura tones, for the lab's "default" swatches. */
    val themeAuraBright: Int get() = glowColorBright
    val themeAuraSoft: Int get() = glowColorSoft

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private val density = resources.displayMetrics.density
    private val faceRenderer = AvatarFaceRenderer(density)
    private val fxRenderer = AvatarFxRenderer(density)
    private val accessoryRenderer = AvatarAccessoryRenderer(density)
    private val eyewearRenderer = AvatarEyewearRenderer(density)
    private val gloves = AvatarGloves(density).also { fxRenderer.gloves = it }
    private val handsRenderer = AvatarHandsRenderer(density, gloves)
    private val neckRenderer = AvatarNeckRenderer(density)

    // --- Ambient state (unchanged idle behaviour) -------------------------
    private var eyeOffsetX = 0f
    private var eyeOffsetY = 0f
    /** Blink squash, 1 = open. Owned by [blink] only. */
    private var eyeScaleY = 1f
    private var speakAmplitude = 0f

    // --- Rig ------------------------------------------------------------------
    /** Final pose used for drawing this frame. */
    private val pose = AvatarPose()
    /** Expression layer only (before sleep/tap layers) — what a new expression blends in from. */
    private val basePose = AvatarPose()
    private val blendFromPose = AvatarPose()
    /** The resting face as drawn this frame, the one it morphs from, and the one it morphs to (see [face]). */
    private val restPose = AvatarPose()
    private val restFrom = AvatarPose()
    private val restTarget = AvatarPose()
    private var faceChangedAt = Long.MIN_VALUE / 2
    private val clipPose = AvatarPose()
    /** Mouth of the talking face this frame, and how much the face is talking (eased, see updatePose). */
    private val talkPose = AvatarPose()
    private var talkOn = 0f
    /** Per clip: which rig values it ever moves — the rest keep showing the resting face while it plays. */
    private val clipTouches = HashMap<ExpressionClip, BooleanArray>()

    private var activeClip: ExpressionClip? = null
    private var clipStart = 0L
    private var blendFromValid = false

    /** 0 awake … 1 asleep, derived from time (not integrated per frame) so it stays correct even if frames are skipped. */
    private var sleepAmount = 0f
    private var sleepFrom = 0f
    private var sleepChangedAt = Long.MIN_VALUE / 2
    private var wakeStart = Long.MIN_VALUE / 2
    private var bodyTapStart = Long.MIN_VALUE / 2
    private var bodyTapDirX = 0f
    private var facePokeStart = Long.MIN_VALUE / 2
    private var lastFrameTime = 0L

    // --- Tap reaction state -------------------------------------------------
    /** A generic "felt that" pulse on the glow itself. */
    private var tapPulse = 0f

    private data class TapRipple(val x: Float, val y: Float, val startTime: Long)
    private val tapRipples = mutableListOf<TapRipple>()

    private var touchDownX = 0f
    private var touchDownY = 0f
    private var touchDownAt = 0L
    /** The glove the current touch started on (−1 = none) and whether the finger has moved past the slop since. */
    private var touchMoved = false

    /** Pointer id holding each glove, or −1 — one per hand, so two fingers can move both at once. */
    private val handPointer = intArrayOf(-1, -1)
    private val handDownX = FloatArray(2)
    private val handDownY = FloatArray(2)
    private val handDownAt = LongArray(2)
    private val handMoved = BooleanArray(2)
    /** Pointer id doing the hold-and-look / reach gesture (the one that did not land on a glove), or −1. */
    private var gazePointer = -1
    private var highFiveStart = Long.MIN_VALUE / 2
    private var handHeld = 0f

    // the body transform of the last frame, to map touches into the space the hands are drawn in
    private var lastBodyDx = 0f
    private var lastBodyDy = 0f
    private var lastScaleX = 1f
    private var lastScaleY = 1f
    private var lastCoreRadius = 0f
    private val local = FloatArray(2)

    /** View coordinates → px around the head center inside the body transform (where the hands are drawn). */
    private fun toLocal(x: Float, y: Float): FloatArray {
        val (cx, cy, _) = visualGeometry()
        val sx = if (abs(lastScaleX) < 0.05f) 1f else lastScaleX
        val sy = if (abs(lastScaleY) < 0.05f) 1f else lastScaleY
        local[0] = (x - lastBodyDx - cx) / sx
        local[1] = (y - lastBodyDy - cy - lastCoreRadius) / sy + lastCoreRadius
        return local
    }

    // --- Gaze-tracking state ------------------------------------------------
    private var gazeActive = false
    private var gazeTargetX = 0f
    private var gazeTargetY = 0f

    private val ticker = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 16
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            updateSpeakAmplitude()
            if (gazeActive) {
                eyeOffsetX += (gazeTargetX - eyeOffsetX) * GAZE_EASE_FACTOR
                eyeOffsetY += (gazeTargetY - eyeOffsetY) * GAZE_EASE_FACTOR
            }
            invalidate()
        }
    }

    // While idle/listening the eyes wander freely on a slow random timer.
    // While speaking, smaller, faster hops scaled by the voice level.
    // Paused entirely while [gazeActive].
    private val lookAroundRunnable = object : Runnable {
        override fun run() {
            animateEyesToRandomOffset()
            val nextDelay = if (mode == Mode.SPEAKING) {
                Random.nextLong(220, 420)
            } else {
                Random.nextLong(1400, 3200)
            }
            postDelayed(this, nextDelay)
        }
    }

    private val blinkRunnable = object : Runnable {
        override fun run() {
            blink()
            postDelayed(this, Random.nextLong(2600, 5600))
        }
    }

    init {
        isClickable = true
    }

    /** The learner's [com.linguacall.app.model.AccentTheme] decides this avatar's glow. */
    private fun applyAccentTheme() {
        val theme = com.linguacall.app.data.SettingsRepository(context).accentTheme
        glowColorBright = ContextCompat.getColor(context, theme.avatarGlowBrightRes)
        glowColorSoft = ContextCompat.getColor(context, theme.avatarGlowSoftRes)
        gloves.applyAccent(ContextCompat.getColor(context, theme.gloveRes))
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applyAccentTheme()
        ticker.start()
        lastFrameTime = 0L
        postDelayed(lookAroundRunnable, 600)
        postDelayed(blinkRunnable, 1800)
    }

    override fun onDetachedFromWindow() {
        ticker.cancel()
        removeCallbacks(lookAroundRunnable)
        removeCallbacks(blinkRunnable)
        super.onDetachedFromWindow()
    }

    // --- Touch handling -------------------------------------------------------
    // Rolled by hand because the reaction needs the tap coordinates (face
    // poke vs. body tap), a hold/drag needs MOVE/UP after DOWN, and each
    // glove is dragged by its own finger — two fingers move both hands at
    // the same time, a third keeps the eyes following.
    // The FIRST ACTION_DOWN is rejected (returning false) unless it landed
    // on the circle itself within [tapHitMargin] or on a glove; once the
    // gesture is accepted, further fingers are ours to route.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                val id = event.getPointerId(index)
                val x = event.getX(index)
                val y = event.getY(index)
                val p = toLocal(x, y)
                // the glove nearest the finger, unless another finger already holds it
                var hand = handsRenderer.handAt(p[0], p[1])
                if (hand >= 0 && handPointer[hand] >= 0) hand = handsRenderer.handAt(p[0], p[1], skip = hand)
                if (hand >= 0 && handPointer[hand] >= 0) hand = -1
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    val (cx, cy, maxDim) = visualGeometry()
                    val hitRadius = (maxDim / 2f) * tapHitMargin
                    // a glove raised past the circle still counts as the avatar
                    if (hypot((x - cx).toDouble(), (y - cy).toDouble()) > hitRadius && hand < 0) return false
                }
                when {
                    hand >= 0 -> {
                        handPointer[hand] = id
                        handDownX[hand] = x
                        handDownY[hand] = y
                        handDownAt[hand] = SystemClock.uptimeMillis()
                        handMoved[hand] = false
                        handsRenderer.press(hand, p[0], p[1])
                    }
                    gazePointer < 0 -> {
                        gazePointer = id
                        touchDownX = x
                        touchDownY = y
                        touchDownAt = SystemClock.uptimeMillis()
                        touchMoved = false
                        handsRenderer.reach(p[0], p[1])
                    }
                    // a third finger on an avatar that is already fully held: ignored, but still ours
                    else -> return true
                }
                beginGaze(x, y)
            }
            MotionEvent.ACTION_MOVE -> {
                for (index in 0 until event.pointerCount) {
                    val id = event.getPointerId(index)
                    val x = event.getX(index)
                    val y = event.getY(index)
                    val p = toLocal(x, y)
                    val hand = if (handPointer[0] == id) 0 else if (handPointer[1] == id) 1 else -1
                    if (hand >= 0) {
                        if (!handMoved[hand] && hypot(x - handDownX[hand], y - handDownY[hand]) > dp(TOUCH_SLOP_DP)) handMoved[hand] = true
                        if (handMoved[hand]) handsRenderer.drag(hand, p[0], p[1])
                        // with no free finger, the eyes follow the hand being dragged
                        if (gazePointer < 0 && gazeActive) updateGazeTarget(x, y)
                    } else if (id == gazePointer) {
                        if (!touchMoved && hypot(x - touchDownX, y - touchDownY) > dp(TOUCH_SLOP_DP)) touchMoved = true
                        if (gazeActive) updateGazeTarget(x, y)
                        handsRenderer.reach(p[0], p[1])
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val id = event.getPointerId(event.actionIndex)
                val hand = if (handPointer[0] == id) 0 else if (handPointer[1] == id) 1 else -1
                if (hand >= 0) {
                    handPointer[hand] = -1
                    // a glove was touched: a quick tap is a high five, a hold just lets go
                    val tap = !handMoved[hand] && SystemClock.uptimeMillis() - handDownAt[hand] < HIGH_FIVE_TAP_MS
                    val p = toLocal(handDownX[hand], handDownY[hand])
                    handsRenderer.release(hand, tap, p[0], p[1])
                    if (tap && !sleepy) highFiveStart = SystemClock.uptimeMillis()
                    spawnTapRipple(handDownX[hand], handDownY[hand])
                    onTapToInterrupt?.invoke()
                } else if (id == gazePointer) {
                    gazePointer = -1
                    handsRenderer.endReach()
                    handleTap(touchDownX, touchDownY)
                }
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    if (gazeActive) endGaze()
                    performClick()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                if (gazeActive) endGaze()
                handsRenderer.endReach()
                for (i in 0..1) if (handPointer[i] >= 0) {
                    handPointer[i] = -1
                    handsRenderer.release(i, false, 0f, 0f)
                }
                gazePointer = -1
            }
            else -> Unit
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun beginGaze(x: Float, y: Float) {
        gazeActive = true
        removeCallbacks(lookAroundRunnable)
        updateGazeTarget(x, y)
    }

    private fun updateGazeTarget(x: Float, y: Float) {
        val (cx, cy, maxDim) = visualGeometry()
        val maxX = maxDim * GAZE_RANGE_X_FACTOR
        val maxY = maxDim * GAZE_RANGE_Y_FACTOR
        gazeTargetX = (x - cx).coerceIn(-maxX, maxX)
        gazeTargetY = (y - cy).coerceIn(-maxY, maxY)
    }

    private fun endGaze() {
        gazeActive = false
        val startX = eyeOffsetX
        val startY = eyeOffsetY
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260
            addUpdateListener {
                val f = it.animatedValue as Float
                eyeOffsetX = startX + (0f - startX) * f
                eyeOffsetY = startY + (0f - startY) * f
            }
        }.start()
        if (!sleepy) postDelayed(lookAroundRunnable, Random.nextLong(400, 900))
    }

    private fun handleTap(x: Float, y: Float) {
        spawnTapRipple(x, y)
        val now = SystemClock.uptimeMillis()
        val p = toLocal(x, y)
        if (isFaceRegion(x, y)) {
            facePokeStart = now
            handsRenderer.onFacePoke(p[0], p[1])
        } else {
            handsRenderer.onBodyTap(p[0], p[1])
            val (cx, _, maxDim) = visualGeometry()
            bodyTapDirX = ((x - cx) / (maxDim / 2f)).coerceIn(-1f, 1f)
            bodyTapStart = now
            ValueAnimator.ofFloat(0f, 1f, 0f).apply {
                duration = 260
                addUpdateListener { tapPulse = it.animatedValue as Float }
            }.start()
        }
        onTapToInterrupt?.invoke()
    }

    /**
     * The circle's on-screen center and size, shared by drawing,
     * [isFaceRegion] and [animateEyesToRandomOffset].
     *
     * What has to fit is not the circle but everything drawn around it:
     * a witch hat over a mohawk reaches [AVATAR_EXTENT_UP] of the avatar's
     * size above its center, long hair [AVATAR_EXTENT_DOWN] below
     * it, horns, tails and hands [AVATAR_EXTENT_SIDE] to the sides. So the
     * size is chosen so that this whole envelope fits inside the View with
     * [AVATAR_EDGE_MARGIN_DP] to spare, capped at [AVATAR_VISUAL_SIZE_DP],
     * and the center sits low enough to leave that headroom — the avatar is
     * never cut off at the top, whatever it is wearing.
     */
    private fun visualGeometry(): Triple<Float, Float, Float> {
        val margin = dp(AVATAR_EDGE_MARGIN_DP)
        val availW = max(1f, width - 2f * margin)
        val availH = max(1f, height - 2f * margin)
        val maxDim = min(
            dp(AVATAR_VISUAL_SIZE_DP),
            min(availW / (2f * AVATAR_EXTENT_SIDE), availH / (AVATAR_EXTENT_UP + AVATAR_EXTENT_DOWN))
        )
        val cx = width / 2f
        val cy = margin + maxDim * AVATAR_EXTENT_UP
        return Triple(cx, cy, maxDim)
    }

    private fun isFaceRegion(x: Float, y: Float): Boolean {
        if (width == 0 || height == 0) return false
        val (cx, cy, maxDim) = visualGeometry()
        val eyeGap = maxDim * 0.22f
        val eyeWidth = maxDim * 0.095f
        val eyeHeight = maxDim * 0.17f
        val faceHalfWidth = eyeGap / 2f + eyeWidth * 1.4f
        val faceHalfHeight = eyeHeight * 1.8f
        return abs(x - cx) <= faceHalfWidth && abs(y - cy) <= faceHalfHeight
    }

    private fun spawnTapRipple(x: Float, y: Float) {
        tapRipples.add(TapRipple(x, y, SystemClock.uptimeMillis()))
        while (tapRipples.size > 4) tapRipples.removeAt(0)
    }

    /**
     * Plays one of the [Expression] clips. Calling it again (same or
     * different expression) restarts cleanly: the new clip blends in
     * from the face's current pose over [BLEND_IN_MS].
     */
    /**
     * Plays [expression]. Returns false (and does nothing) when it doesn't fit
     * the current state: awake expressions are ignored while [sleepy], and
     * SLEEP_* ones are ignored while awake.
     */
    fun playExpression(expression: Expression): Boolean {
        if (expression.duringSleep != sleepy) return false
        blendFromPose.copyFrom(basePose)
        blendFromValid = true
        activeClip = ExpressionClips.forExpression(expression)
        clipStart = SystemClock.uptimeMillis()
        accessoryRenderer.onExpression(expression, clipStart)
        eyewearRenderer.onExpression(expression, clipStart)
        handsRenderer.onExpression(expression)
        neckRenderer.onExpression(expression)
        invalidate()
        return true
    }

    /**
     * Plays an animation made from JSON ([AvatarClipJson]) registered as [name] ("custom:<id>"). Like [playExpression] it blends in
     * from the face's current pose, but the worn items' own expression reactions are left out (they only know the built-in ones).
     * Returns false when there is no such animation or the avatar is asleep.
     */
    fun playCustom(name: String): Boolean {
        val clip = ExpressionClips.customClip(name) ?: return false
        if (clip.duringSleep != sleepy) return false
        blendFromPose.copyFrom(basePose)
        blendFromValid = true
        activeClip = clip
        clipStart = SystemClock.uptimeMillis()
        invalidate()
        return true
    }

    /** Eases whatever expression is playing back to the neutral face. */
    fun stopExpression() {
        if (activeClip == null) return
        blendFromPose.copyFrom(basePose)
        blendFromValid = true
        activeClip = null
        clipStart = SystemClock.uptimeMillis()
    }

    private fun animateEyesToRandomOffset() {
        if (gazeActive) return
        val (_, _, visualDim) = visualGeometry()
        val baseRange = visualDim * 0.045f
        val range = if (mode == Mode.SPEAKING) {
            baseRange * (0.25f + speakAmplitude * 0.6f)
        } else {
            baseRange
        }
        val targetX = Random.nextDouble(-1.0, 1.0).toFloat() * range
        val targetY = Random.nextDouble(-0.6, 0.6).toFloat() * range
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 450
            val startX = eyeOffsetX
            val startY = eyeOffsetY
            addUpdateListener {
                if (gazeActive) return@addUpdateListener
                val f = it.animatedValue as Float
                eyeOffsetX = startX + (targetX - startX) * f
                eyeOffsetY = startY + (targetY - startY) * f
            }
        }.start()
    }

    private fun blink() {
        ValueAnimator.ofFloat(1f, 0.12f, 1f).apply {
            duration = 180
            addUpdateListener { eyeScaleY = it.animatedValue as Float }
        }.start()
    }

    private fun updateSpeakAmplitude() {
        val target = when (mode) {
            Mode.SPEAKING, Mode.LISTENING -> externalLevel
            Mode.IDLE -> 0.06f
        }
        speakAmplitude += (target - speakAmplitude) * 0.35f
    }

    // --- Frame update -----------------------------------------------------------

    private fun updatePose(now: Long) {
        val dtMs = if (lastFrameTime == 0L) 16f else (now - lastFrameTime).coerceIn(0L, 64L).toFloat()
        lastFrameTime = now

        director?.update(now, dtMs)
        if (gesture != null && now >= gestureUntil) { gesture = null; applyHands() }

        // 0) resting face (morphing after a change)
        restPose.copyFrom(restTarget)
        val faceF = (now - faceChangedAt) / FACE_MORPH_MS
        if (faceF < 1f) restPose.lerpFrom(restFrom, Ease.smooth(faceF))

        // 1) expression layer, authored over the neutral face and laid over the resting one
        basePose.copyFrom(restPose)
        val clip = activeClip
        val t = (now - clipStart).toFloat()
        var clipWeight = 0f
        if (clip != null) {
            if (t >= clip.durationMs) {
                activeClip = null
            } else if (!clip.duringSleep) {
                clipPose.reset()
                clip.pose(t, clipPose)
                // the resting face fades out as the clip starts and back in as it settles: values the clip
                // moves get the resting face's offset from neutral scaled by (1 − w); the others keep it
                clipWeight = min(Ease.smooth(t / REST_FADE_IN_MS), Ease.smooth((clip.durationMs - t) / REST_FADE_OUT_MS))
                val touches = touchesOf(clip)
                val neutral = AvatarPose.NEUTRAL
                for (i in 0 until P.COUNT) {
                    if (touches[i]) basePose.v[i] = clipPose.v[i] + (restPose.v[i] - neutral[i]) * (1f - clipWeight)
                }
            }
        }
        if ((accessory == AvatarAccessory.HEADPHONES || accessory == AvatarAccessory.CAT_HEADPHONES) && mode == Mode.IDLE && sleepAmount < 0.5f) {
            // grooving to the music: a gentle nod that fades out under any expression
            val groove = if (activeClip == null) 1f else 0f
            basePose[P.TILT] += 2.2f * groove * sin(now / 700f * PI.toFloat())
            basePose[P.BODY_Y] += 0.004f * groove * abs(sin(now / 700f * PI.toFloat()))
        }
        if (blendFromValid) {
            val f = t / BLEND_IN_MS
            if (f >= 1f) blendFromValid = false else basePose.lerpFrom(blendFromPose, Ease.outCubic(f))
        }
        pose.copyFrom(basePose)

        // 2) sleep layer
        sleepAmount = sleepLevel(now)
        ExpressionClips.applySleep(pose, Ease.smooth(sleepAmount), glowBreathWave(now))
        // sleep expressions (snore bubble, dreams…) are authored on top of the sleeping face
        activeClip?.let { if (it.duringSleep) it.pose(t, pose) }

        // 3) additive tap/wake layers
        ExpressionClips.applyWake(pose, (now - wakeStart).toFloat())
        ExpressionClips.applyBodyTap(pose, (now - bodyTapStart).toFloat(), bodyTapDirX)
        ExpressionClips.applyFacePoke(pose, (now - facePokeStart).toFloat())
        ExpressionClips.applyHighFive(pose, (now - highFiveStart).toFloat())
        handHeld += (handsRenderer.holding - handHeld) * min(1f, dtMs / 120f)
        ExpressionClips.applyHandHeld(pose, handHeld * (1f - sleepAmount))

        // 4) a resting face with a mouth talks while speaking
        val presence = max(restPose[P.MOUTH_ALPHA], max(restPose[P.MOUTH_CAT], restPose[P.GRIMACE])).coerceIn(0f, 1f)
        val speaking = mode == Mode.SPEAKING && speakAmplitude > 0.06f
        // quick to start talking, slower to let go, so short pauses between words don't flip the mouth back
        talkOn += ((if (speaking) 1f else 0f) - talkOn) * (1f - kotlin.math.exp(-dtMs / if (speaking) 90f else 380f))
        if (presence > 0.01f && talkOn > 0.001f) {
            val open = syllableOpen(now) * (0.35f + 0.65f * speakAmplitude.coerceIn(0f, 1f))
            val openMouth = AvatarFaceLooks.talkMouth(shownFace, restPose, talkPose, open, syllableVowel(now))
            val w = talkOn * presence * (1f - clipWeight) * (1f - sleepAmount)
            if (openMouth) {
                // mouths that are open at rest switch to a normal talking mouth that closes between syllables
                for (i in MOUTH_PARAMS) pose.v[i] += (talkPose.v[i] - pose.v[i]) * w
            } else {
                // closed mouths open their own shape a little per syllable and close in between; wide mouths open
                // less, so a big smile talks instead of turning into a laugh
                val range = 0.46f / max(1f, restPose[P.MOUTH_W] * 1.15f)
                pose[P.MOUTH_OPEN] += range * open * w
                pose[P.MOUTH_WAVE] *= 1f - 0.8f * w
                val shut = 1f - min(1f, w * 1.5f)
                pose[P.MOUTH_CAT] *= shut
                pose[P.TONGUE] *= shut
                pose[P.MOUTH_ALPHA] = max(pose[P.MOUTH_ALPHA], presence * w)
            }
        }
        eyewearRenderer.restEyeRound = restPose[P.EYE_ROUND]

        accessoryRenderer.step(dtMs, now, pose, mode, speakAmplitude, sleepAmount)
        eyewearRenderer.step(dtMs, now, pose)
        // an expression drawing its own gloves borrows the static hand on that side
        val handClip = activeClip
        if (handClip != null && !handClip.duringSleep) handClip.handsIn(t, handsRenderer.clipHands) else handsRenderer.clipHands.fill(0f)
        handsRenderer.step(accessoryRenderer.motion, pose)
        neckRenderer.itemStyle = neckStyle
        neckRenderer.step(accessoryRenderer.motion, pose)
    }

    /** 0…1 opening of a talking mouth: syllables of ~130–210 ms that open and close, some louder, a few barely open. */
    private fun syllableOpen(now: Long): Float {
        val ms = now.toFloat()
        val len = 170f
        val index = kotlin.math.floor(ms / len).toInt()
        val f = ms / len - index
        val peak = if (hash01(index, 3) < 0.15f) 0.15f else 0.5f + 0.5f * hash01(index, 1)
        // a syllable's shape varies a little in length: some open late, some close early
        val skew = 0.35f + 0.3f * hash01(index, 2)
        val x = if (f < skew) f / skew * 0.5f else 0.5f + (f - skew) / (1f - skew) * 0.5f
        return sin(x * PI.toFloat()).coerceAtLeast(0f) * peak
    }

    /** −1 (wide vowel) … 1 (round vowel), changing per syllable. */
    private fun syllableVowel(now: Long): Float {
        val ph = now / 170f
        val i = kotlin.math.floor(ph).toInt()
        return Ease.lerp(hash01(i, 7), hash01(i + 1, 7), Ease.smooth(ph - i)) * 2f - 1f
    }

    private fun hash01(i: Int, salt: Int): Float {
        var x = i * 374761393 + salt * 668265263
        x = (x xor (x ushr 13)) * 1274126177
        return ((x xor (x ushr 16)) and 0xFFFF) / 65535f
    }

    private fun touchesOf(clip: ExpressionClip): BooleanArray = clipTouches.getOrPut(clip) {
        val out = BooleanArray(P.COUNT)
        val probe = AvatarPose()
        var t = 0f
        while (t < clip.durationMs) {
            probe.reset()
            clip.pose(t, probe)
            for (i in 0 until P.COUNT) if (abs(probe.v[i] - AvatarPose.NEUTRAL[i]) > 1e-4f) out[i] = true
            t += 20f
        }
        // a clip that shapes the eyes / brows / mouth / cheeks at all owns that whole feature, so a resting
        // face's hearts or grin never mix into, say, a surprised "O"
        for (group in FEATURE_GROUPS) if (group.any { out[it] }) group.forEach { out[it] = true }
        out
    }

    private fun sleepLevel(now: Long): Float {
        val duration = if (sleepy) SLEEP_IN_MS else SLEEP_OUT_MS
        val f = ((now - sleepChangedAt) / duration).coerceIn(0f, 1f)
        return Ease.lerp(sleepFrom, if (sleepy) 1f else 0f, f)
    }

    /** −1..1, same 3.2s phase as the glow breath so sleeping breaths line up with it. */
    private fun glowBreathWave(now: Long): Float = sin(now % 3200 / 3200f * 2 * PI).toFloat()

    // --- Still previews (the editor's tiles): a detached copy of this view is drawn on demand, see AvatarPreviewRenderer ---

    /** Added to the clock this view draws with, so a still is taken after everything (face morphs, item pop-ins) has settled. */
    var clockOffsetMs: Long = 0L

    /** Previews leave out the glow (the tile's own flat background is all that is behind the avatar). */
    var previewNoGlow: Boolean = false

    /** Previews of a single item leave out the body and the face, so only what is worn shows. */
    var previewIsolated: Boolean = false

    /** Applies the accent theme's glow and glove colours (normally done when the view is attached). */
    fun refreshAccentTheme() = applyAccentTheme()

    /** Plays [expression] and rewinds its clock to [fraction] of the clip, so a still shows its most expressive moment. */
    fun playExpressionAtPeak(expression: Expression, fraction: Float): Boolean {
        if (!playExpression(expression)) return false
        activeClip?.let { clipStart = SystemClock.uptimeMillis() + clockOffsetMs - (it.durationMs * fraction).toLong() }
        return true
    }

    /** One frame on demand (twice, so one-frame-behind smoothing such as hair sway and hands catches up). */
    fun drawStill(canvas: Canvas) {
        draw(canvas)
        draw(canvas)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis() + clockOffsetMs
        updatePose(now)
        val (cx, cy, maxDim) = visualGeometry()

        val glowBreath = (glowBreathWave(now) + 1f) / 2f
        val glowBoost = pose[P.GLOW]
        val breath = 0.10f * glowBreath + 0.06f * speakAmplitude + 0.05f * tapPulse
        // speaking widens the glow itself instead of drawing a ring around the avatar: a ring cut straight
        // across whatever the avatar is wearing, the glow just grows behind it
        val glowRadius = maxDim * 0.5f * (0.86f + breath) * (1f + 0.06f * glowBoost) * (1f + SPEAK_GLOW_GROWTH * speakAmplitude)
        // the body itself only takes a fraction of that breath: at full strength the hair,
        // hats and hands worn on it would visibly pump in and out with every breath
        val coreRadius = maxDim * 0.5f * 0.6f * (0.86f + breath * CORE_BREATH) * (1f + 0.06f * glowBoost)
        // hats, ears and horns sit on top of the hair volume
        val headwearRadius = if (hair != AvatarHair.NONE) coreRadius * HAIR_HEADWEAR_SCALE else coreRadius

        canvas.save()
        canvas.translate(pose[P.BODY_X] * maxDim, pose[P.BODY_Y] * maxDim)
        canvas.scale(pose[P.SCALE_X], pose[P.SCALE_Y], cx, cy + coreRadius)
        lastBodyDx = pose[P.BODY_X] * maxDim
        lastBodyDy = pose[P.BODY_Y] * maxDim
        lastScaleX = pose[P.SCALE_X]
        lastScaleY = pose[P.SCALE_Y]
        lastCoreRadius = coreRadius

        val pink = pose[P.GLOW_PINK].coerceIn(0f, 1f)
        val red = pose[P.GLOW_RED].coerceIn(0f, 1f)
        val auraBase = auraBright ?: glowColorBright
        val auraSoftBase = auraSoft ?: glowColorSoft
        var bright = if (pink > 0f) ColorUtils.blendARGB(auraBase, LOVE_PINK, pink) else auraBase
        var soft = if (pink > 0f) ColorUtils.blendARGB(auraSoftBase, LOVE_PINK_SOFT, pink * 0.7f) else auraSoftBase
        if (red > 0f) {
            bright = ColorUtils.blendARGB(bright, HOT_RED, red)
            soft = ColorUtils.blendARGB(soft, HOT_RED_SOFT, red * 0.8f)
        }
        val glowAlphaScale = (1f + glowBoost * if (glowBoost < 0f) 0.6f else 0.3f).coerceIn(0.2f, 1.5f)
        glowPaint.shader = RadialGradient(
            cx, cy, glowRadius,
            intArrayOf(
                ColorUtils.setAlphaComponent(bright, ((200 + speakAmplitude * 55) * glowAlphaScale).toInt().coerceIn(0, 255)),
                ColorUtils.setAlphaComponent(soft, (90 * glowAlphaScale).toInt().coerceIn(0, 255)),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        if (!previewNoGlow) canvas.drawCircle(cx, cy, glowRadius, glowPaint)

        val tilt = pose[P.TILT]
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(tilt)
        accessoryRenderer.hairWorn = hair != AvatarHair.NONE
        accessoryRenderer.hairStyle = hairStyle
        accessoryRenderer.headStyle = accessoryStyle
        accessoryRenderer.effectStyle = effectStyle
        accessoryRenderer.maskStyle = maskStyle
        eyewearRenderer.itemStyle = eyewearStyle
        var layer = beginStyled(canvas, AvatarSlot.HAIR, hairStyle, coreRadius)
        accessoryRenderer.drawHairBehind(canvas, hair, accessory, pose, maxDim, coreRadius, now, speakAmplitude)
        endStyled(canvas, layer)
        layer = beginStyled(canvas, AvatarSlot.EFFECT, effectStyle, coreRadius)
        accessoryRenderer.drawEffect(canvas, effect, pose, maxDim, coreRadius, now, front = false)
        endStyled(canvas, layer)
        layer = beginStyled(canvas, AvatarSlot.HEAD, accessoryStyle, coreRadius)
        accessoryRenderer.drawBehind(canvas, accessory, pose, maxDim, headwearRadius, now, speakAmplitude, mode)
        endStyled(canvas, layer)
        fxRenderer.coreRadius = coreRadius
        fxRenderer.coreColor = coreColor
        activeClip?.drawFxBehind(canvas, (now - clipStart).toFloat(), maxDim, fxRenderer)
        canvas.restore()

        // the hands item's colors also dress the gloves the expressions use
        gloves.bind(handsStyle)

        corePaint.shader = RadialGradient(
            cx, cy, coreRadius,
            intArrayOf(ColorUtils.blendARGB(coreColor, bright, 0.35f), coreColor),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        if (!previewIsolated) canvas.drawCircle(cx, cy, coreRadius, corePaint)


        // A small continuous bob tied directly to speakAmplitude.
        val talkBob = if (speakAmplitude > 0.05f) {
            val tb = now % 260L / 260f
            sin(tb * 2 * PI).toFloat() * speakAmplitude * maxDim * 0.012f
        } else {
            0f
        }

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(tilt)
        layer = beginStyled(canvas, AvatarSlot.HAIR, hairStyle, coreRadius)
        accessoryRenderer.drawHairFront(canvas, hair, accessory, pose, maxDim, coreRadius, now, speakAmplitude)
        endStyled(canvas, layer)
        if (!previewIsolated) faceRenderer.draw(canvas, pose, maxDim, eyeOffsetX, eyeOffsetY, eyeScaleY, speakAmplitude, talkBob, now, eyewear != AvatarEyewear.NONE)
        layer = beginStyled(canvas, AvatarSlot.FACE, maskStyle, coreRadius)
        accessoryRenderer.drawMask(canvas, mask, pose, maxDim, coreRadius, now, speakAmplitude, eyeOffsetX, eyeOffsetY, talkBob)
        endStyled(canvas, layer)
        // with the sleep mask on, glasses come off before the mask slides over the eyes (and go back on after waking)
        val glassesOff = if (mask == AvatarMask.SLEEP) Ease.smooth(sleepAmount / 0.45f) else 0f
        layer = beginStyled(canvas, AvatarSlot.EYEWEAR, eyewearStyle, coreRadius)
        eyewearRenderer.draw(canvas, eyewear, pose, maxDim, coreRadius, now, speakAmplitude, eyeOffsetX, eyeOffsetY, glassesOff)
        endStyled(canvas, layer)
        layer = beginStyled(canvas, AvatarSlot.HEAD, accessoryStyle, coreRadius)
        accessoryRenderer.drawFront(canvas, accessory, pose, maxDim, headwearRadius, now, speakAmplitude, mode, eyeOffsetX, eyeOffsetY)
        endStyled(canvas, layer)
        layer = beginStyled(canvas, AvatarSlot.NECK, neckStyle, coreRadius)
        neckRenderer.draw(canvas, neck, pose, maxDim, coreRadius)
        endStyled(canvas, layer)
        layer = beginStyled(canvas, AvatarSlot.EFFECT, effectStyle, coreRadius)
        accessoryRenderer.drawEffect(canvas, effect, pose, maxDim, coreRadius, now, front = true)
        endStyled(canvas, layer)
        canvas.restore()

        // static hands: in front of the face and everything worn on it (they tilt per hand)
        canvas.save()
        canvas.translate(cx, cy)
        layer = beginStyled(canvas, AvatarSlot.HANDS, handsStyle, coreRadius)
        handsRenderer.drawHands(canvas, pose, maxDim, coreRadius)
        endStyled(canvas, layer)
        canvas.restore()

        canvas.save()
        canvas.translate(cx, cy)
        fxRenderer.coreRadius = coreRadius
        fxRenderer.coreColor = coreColor
        activeClip?.drawFx(canvas, (now - clipStart).toFloat(), maxDim, fxRenderer)
        ExpressionClips.drawSleepFx(canvas, now, maxDim, Ease.smooth(sleepAmount), fxRenderer)
        layer = beginStyled(canvas, AvatarSlot.HEAD, accessoryStyle, coreRadius)
        accessoryRenderer.drawFx(canvas, accessory, pose, maxDim, headwearRadius, now, speakAmplitude, mode)
        endStyled(canvas, layer)
        canvas.restore()

        canvas.restore()

        if (tapRipples.isNotEmpty()) {
            drawTapRipples(canvas, maxDim, now)
        }
    }

    private fun drawTapRipples(canvas: Canvas, maxDim: Float, now: Long) {
        val iterator = tapRipples.iterator()
        while (iterator.hasNext()) {
            val ripple = iterator.next()
            val elapsed = now - ripple.startTime
            if (elapsed > RIPPLE_DURATION_MS) {
                iterator.remove()
                continue
            }
            val progress = elapsed / RIPPLE_DURATION_MS.toFloat()
            val eased = Ease.outCubic(progress)
            val radius = dp(5f) + maxDim * 0.1f * eased
            ripplePaint.color = Color.WHITE
            ripplePaint.alpha = ((1f - progress) * 170).toInt().coerceIn(0, 255)
            ripplePaint.strokeWidth = dp(2.5f) * (1f - progress * 0.5f)
            canvas.drawCircle(ripple.x, ripple.y, radius, ripplePaint)
        }
    }

    private fun dp(value: Float): Float = value * density

    private companion object {
        private const val RIPPLE_DURATION_MS = 420L

        /** How much bigger the head is for headwear when hair is worn. */
        private const val HAIR_HEADWEAR_SCALE = 1.07f

        /** How long a newly started (or stopped) expression takes to blend in from the current face. */
        private const val BLEND_IN_MS = 180f
        private const val FACE_MORPH_MS = 320f
        private const val REST_FADE_IN_MS = 220f
        private const val REST_FADE_OUT_MS = 520f
        private val MOUTH_PARAMS = intArrayOf(P.MOUTH_ALPHA, P.MOUTH_W, P.MOUTH_SMILE, P.MOUTH_OPEN, P.MOUTH_ROUND, P.MOUTH_SKEW,
            P.MOUTH_WAVE, P.GRIMACE, P.MOUTH_CAT, P.TONGUE, P.TEETH, P.TEETH_CLOSED)
        private val FEATURE_GROUPS = arrayOf(
            intArrayOf(P.OPEN_L, P.OPEN_R, P.SMILE_L, P.SMILE_R, P.SAD_LID, P.EYE_SCALE, P.EYE_ROUND, P.PUPIL, P.HEART, P.STAR,
                P.CHEVRON_L, P.CHEVRON_R, P.PUPIL_SIZE, P.PUPIL_X, P.PUPIL_Y, P.SHINE, P.TEAR_WELL),
            intArrayOf(P.BROW_ALPHA, P.BROW_L_Y, P.BROW_R_Y, P.BROW_L_ANGLE, P.BROW_R_ANGLE),
            intArrayOf(P.MOUTH_ALPHA, P.MOUTH_W, P.MOUTH_SMILE, P.MOUTH_OPEN, P.MOUTH_ROUND, P.MOUTH_X, P.MOUTH_SKEW, P.MOUTH_WAVE,
                P.TONGUE, P.TONGUE_ANGLE, P.TONGUE_SIDE, P.TEETH, P.GRIMACE, P.MOUTH_CAT, P.TEETH_CLOSED),
            intArrayOf(P.BLUSH, P.FLUSH),
            intArrayOf(P.LOOK_X, P.LOOK_Y)
        )

        /** How long falling asleep / waking up takes. */
        private const val SLEEP_IN_MS = 1100f
        private const val SLEEP_OUT_MS = 320f

        private val LOVE_PINK = Color.rgb(255, 72, 170)
        private val LOVE_PINK_SOFT = Color.rgb(244, 114, 182)
        private val HOT_RED = Color.rgb(255, 60, 90)
        private val HOT_RED_SOFT = Color.rgb(240, 70, 120)

        /** The circle's largest on-screen size. See [visualGeometry]. */
        private const val AVATAR_VISUAL_SIZE_DP = 220f

        /** How much of the ambient breath the body takes: the glow breathes, the avatar barely moves. */
        private const val CORE_BREATH = 0.22f

        /** How far the glow behind the avatar widens at full voice level — the "speaking" signal. */
        private const val SPEAK_GLOW_GROWTH = 0.16f

        /** Empty margin kept between everything the avatar draws and the View's edges. */
        private const val AVATAR_EDGE_MARGIN_DP = 14f

        /**
         * How far the drawing reaches from the avatar's center, as a fraction of its size:
         * up — the tallest headwear (a witch hat over a mohawk crest); down — the longest
         * hair; sideways — horns, twin tails, headphones and the hands.
         * Drifting particles (snow, petals) are free to leave the box and fade out there.
         */
        private const val AVATAR_EXTENT_UP = 0.66f
        private const val AVATAR_EXTENT_DOWN = 0.54f
        private const val AVATAR_EXTENT_SIDE = 0.52f

        /** Movement (dp) after which a touch on a glove counts as dragging it rather than a tap. */
        private const val TOUCH_SLOP_DP = 8f
        /** A touch on a glove lifted within this long without dragging is a high five. */
        private const val HIGH_FIVE_TAP_MS = 450L

        /** Default for [tapHitMargin]. */
        private const val AVATAR_HIT_MARGIN = 1.15f

        /** How much of the remaining distance to the gaze target is closed every 16ms tick. */
        private const val GAZE_EASE_FACTOR = 0.35f

        /** Gaze range as a fraction of the avatar's own size (larger than the ambient wander's). */
        private const val GAZE_RANGE_X_FACTOR = 0.09f
        private const val GAZE_RANGE_Y_FACTOR = 0.06f
    }
}
