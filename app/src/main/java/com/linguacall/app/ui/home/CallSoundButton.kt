package com.linguacall.app.ui.home

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import com.linguacall.app.R
import com.linguacall.app.data.SettingsRepository
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * The halo drawn behind the round "start a call" control.
 *
 * Three layers, each doing something the others can't:
 *  - **sonar pulses** — rings that grow outward and fade, so the control
 *    reads as "calling out" even while idle;
 *  - **a comet ring** — one sweep-gradient arc orbiting the button, with
 *    a bright head riding its leading edge, for the neon look;
 *  - **a breathing glow** — a soft radial wash that swells and settles,
 *    which is what stops the whole thing from looking mechanical.
 *
 * [setActive] speeds every layer up and brightens the glow while a call
 * is being dialed.
 *
 * All three are driven by continuously-accumulating angles integrated
 * from real elapsed frame time, never by a repeating [ValueAnimator]'s
 * fraction. A repeating animator's fraction snaps from ~1 back to 0 on
 * every cycle, and any non-integer multiple of it then jumps visibly at
 * the wrap. Wrapping our own accumulators with `% 360f` (or `% 1f` for
 * the pulse phase) is safe precisely because everything downstream of
 * them is periodic over that span, so there is no discontinuity — and
 * easing the active/idle speed every frame, rather than retargeting a
 * running animator's duration, means speeding up for a call never pops
 * either.
 */
class CallSoundButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val cometPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val headPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    // Re-read from the learner's AccentTheme on every attach (see
    // applyAccentTheme) rather than fixed at construction, so returning to
    // this screen after changing the theme redraws in the new colours.
    private var deep = 0
    private var mid = 0
    private var bright = 0
    private var light = 0

    /**
     * Transparent at both ends so the arc reads as a comet with a tail
     * that fades out behind it, rather than a closed ring that merely
     * changes colour as it spins.
     */
    private var cometColors = intArrayOf(Color.TRANSPARENT, 0, 0, 0, 0, Color.TRANSPARENT)
    private val cometStops = floatArrayOf(0f, 0.30f, 0.50f, 0.68f, 0.84f, 1f)

    private val cometMatrix = Matrix()
    private var cometShader: SweepGradient? = null

    private var cometDeg = 0f
    private var pulsePhase = 0f
    private var breathDeg = 0f
    private var lastFrameNanos = 0L

    private var activeLevel = 0f
    private var targetActiveLevel = 0f

    private val ticker = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 16
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { onFrame() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applyAccentTheme()
        lastFrameNanos = 0L
        ticker.start()
    }

    /**
     * Pulls the current [AccentTheme] straight from settings. Done here
     * rather than passed in by each screen because this view appears on
     * the Call tab only — but the same self-reading approach keeps it in
     * step with CallAvatarView, which has many more call sites.
     */
    private fun applyAccentTheme() {
        val theme = SettingsRepository(context).accentTheme
        deep = ContextCompat.getColor(context, theme.deepRes)
        mid = ContextCompat.getColor(context, theme.midRes)
        bright = ContextCompat.getColor(context, theme.brightRes)
        light = ContextCompat.getColor(context, theme.lightRes)
        cometColors = intArrayOf(Color.TRANSPARENT, deep, mid, bright, light, Color.TRANSPARENT)
        rebuildShaders()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        ticker.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShaders()
    }

    /** Both shaders depend on size *and* palette, so a change to either rebuilds them. */
    private fun rebuildShaders() {
        if (width == 0 || height == 0) return
        val cx = width / 2f
        val cy = height / 2f
        cometShader = SweepGradient(cx, cy, cometColors, cometStops)
        val maxRadius = minOf(width, height) / 2f
        glowPaint.shader = RadialGradient(
            cx, cy, maxRadius * GLOW_RADIUS_FRACTION,
            intArrayOf(withAlpha(bright, 90), withAlpha(deep, 45), Color.TRANSPARENT),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    /** Call while dialing/connecting to make the halo spin faster, pulse harder and glow brighter. */
    fun setActive(active: Boolean) {
        targetActiveLevel = if (active) 1f else 0f
    }

    private fun onFrame() {
        val now = System.nanoTime()
        val deltaMs = if (lastFrameNanos == 0L) {
            16f
        } else {
            ((now - lastFrameNanos) / 1_000_000f).coerceIn(0f, 64f)
        }
        lastFrameNanos = now

        // Ease towards the dialing/idle speed rather than retargeting a
        // running animator, so activating mid-spin is seamless.
        activeLevel += (targetActiveLevel - activeLevel) * (deltaMs / 180f).coerceIn(0f, 1f)

        val cometTurnMs = 5200f - 2600f * activeLevel
        val pulseCycleMs = 2600f - 900f * activeLevel
        val breathCycleMs = 3400f - 1000f * activeLevel

        cometDeg = (cometDeg + 360f * (deltaMs / cometTurnMs)) % 360f
        pulsePhase = (pulsePhase + deltaMs / pulseCycleMs) % 1f
        breathDeg = (breathDeg + 360f * (deltaMs / breathCycleMs)) % 360f

        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val maxRadius = minOf(width, height) / 2f
        if (maxRadius <= 0f) return

        drawGlow(canvas, cx, cy)
        drawPulses(canvas, cx, cy, maxRadius)
        drawComet(canvas, cx, cy, maxRadius)
    }

    /**
     * Scaled rather than re-created per frame — a [RadialGradient] is
     * comparatively expensive to build, and breathing is a pure scale.
     */
    private fun drawGlow(canvas: Canvas, cx: Float, cy: Float) {
        val breath = (sin(Math.toRadians(breathDeg.toDouble())).toFloat() + 1f) / 2f
        val scale = 0.92f + breath * 0.12f + activeLevel * 0.06f
        glowPaint.alpha = (110 + breath * 60 + activeLevel * 60).toInt().coerceIn(0, 255)
        canvas.save()
        canvas.scale(scale, scale, cx, cy)
        canvas.drawCircle(cx, cy, cx.coerceAtMost(cy), glowPaint)
        canvas.restore()
    }

    /**
     * [PULSE_COUNT] rings sharing one phase accumulator, each offset by
     * an even fraction of a cycle, so they leave in a steady procession
     * from a single counter instead of needing an animator each.
     */
    private fun drawPulses(canvas: Canvas, cx: Float, cy: Float, maxRadius: Float) {
        val startRadius = maxRadius * PULSE_START_FRACTION
        val endRadius = maxRadius * PULSE_END_FRACTION

        for (i in 0 until PULSE_COUNT) {
            val phase = (pulsePhase + i.toFloat() / PULSE_COUNT) % 1f
            val radius = startRadius + (endRadius - startRadius) * phase
            // Squared falloff: rings stay readable early in their travel
            // and disappear well before the edge, instead of clipping.
            val fade = (1f - phase).pow(2f)
            pulsePaint.color = if (i % 2 == 0) bright else deep
            pulsePaint.alpha = (fade * (120 + activeLevel * 85)).toInt().coerceIn(0, 255)
            pulsePaint.strokeWidth = dp(2.5f) * (1f - phase * 0.55f)
            canvas.drawCircle(cx, cy, radius, pulsePaint)
        }
    }

    private fun drawComet(canvas: Canvas, cx: Float, cy: Float, maxRadius: Float) {
        val shader = cometShader ?: return
        val radius = maxRadius * COMET_RADIUS_FRACTION

        cometMatrix.setRotate(cometDeg, cx, cy)
        shader.setLocalMatrix(cometMatrix)
        cometPaint.shader = shader
        cometPaint.strokeWidth = dp(3f) + dp(1.5f) * activeLevel
        cometPaint.alpha = (200 + activeLevel * 55).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, radius, cometPaint)

        // The bright head sits where the gradient is at its last colour
        // stop before fading out — i.e. the leading edge of the tail.
        val headAngle = Math.toRadians((cometDeg + cometStops[HEAD_STOP_INDEX] * 360f).toDouble())
        val headX = cx + radius * cos(headAngle).toFloat()
        val headY = cy + radius * sin(headAngle).toFloat()
        headPaint.color = light
        headPaint.alpha = (210 + activeLevel * 45).toInt().coerceIn(0, 255)
        canvas.drawCircle(headX, headY, dp(3.5f) + dp(1.5f) * activeLevel, headPaint)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    companion object {
        private const val PULSE_COUNT = 3

        // All as a fraction of the view's half-size. The centre button
        // drawn on top of this view covers roughly the inner half, so
        // every layer here starts outside that to avoid sitting under it.
        private const val PULSE_START_FRACTION = 0.56f
        private const val PULSE_END_FRACTION = 0.97f
        private const val COMET_RADIUS_FRACTION = 0.68f
        private const val GLOW_RADIUS_FRACTION = 0.72f

        /** Index into `cometStops` of the arc's brightest, leading colour. */
        private const val HEAD_STOP_INDEX = 4
    }
}
