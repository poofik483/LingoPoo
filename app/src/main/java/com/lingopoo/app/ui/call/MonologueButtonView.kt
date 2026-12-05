package com.lingopoo.app.ui.call

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import androidx.core.content.ContextCompat
import com.lingopoo.app.R
import com.lingopoo.app.data.SettingsRepository
import com.lingopoo.app.model.AccentTheme
import kotlin.math.PI
import kotlin.math.cos

/** The long-answer control, matching the web call's rounded square and animated five-bar wave. */
class MonologueButtonView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val accentTheme = SettingsRepository(context).accentTheme
    private val accent = ContextCompat.getColor(context, accentTheme.brightRes)
    private val accentStops = if (accentTheme == AccentTheme.DEFAULT) intArrayOf(
        ContextCompat.getColor(context, R.color.fill_default_start),
        ContextCompat.getColor(context, R.color.fill_default_mid),
        ContextCompat.getColor(context, R.color.fill_default_end)
    ) else intArrayOf(accent)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var phase = 0f
    private var glowPhase = 0f
    private var active = false

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 900L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    private val glowAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1600L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            glowPhase = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        isClickable = true
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun setActive(value: Boolean) {
        if (active == value) return
        active = value
        isSelected = value
        if (value) {
            animator.start()
            glowAnimator.start()
        } else {
            animator.cancel()
            glowAnimator.cancel()
            phase = 0f
            glowPhase = 0f
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // Web control is 48dp with a 3–7px pulse outside its outline. The parent
        // view reserves 72dp and clips children nowhere so the halo stays round.
        val size = 48f * density
        val left = (width - size) / 2f
        val top = (height - size) / 2f
        rect.set(left, top, left + size, top + size)

        // Match the web control's box-shadow pulse: a soft rounded fill
        // behind the button grows from 3dp to 7dp and fades from 30% to
        // 12%. Keep it behind the button so it never tints the face or bars.
        if (active) {
            val pulse = ((1f - cos(glowPhase * 2f * PI).toFloat()) / 2f)
            val outset = (3f + pulse * 4f) * density
            val alpha = (77f - pulse * 46f).toInt().coerceIn(0, 255)
            val glowRect = RectF(rect).apply { inset(-outset, -outset) }
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.color = ColorUtils.setAlphaComponent(accent, alpha)
            canvas.drawRoundRect(glowRect, 18f * density + outset, 18f * density + outset, paint)
        }

        paint.style = Paint.Style.FILL
        paint.color = if (active) accent else 0x0FFFFFFF
        paint.shader = if (active && accentTheme == AccentTheme.DEFAULT) {
            LinearGradient(rect.left, rect.top, rect.right, rect.bottom, accentStops, null, Shader.TileMode.CLAMP)
        } else null
        canvas.drawRoundRect(rect, 18f * density, 18f * density, paint)
        paint.shader = null

        if (!active) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.5f * density
            paint.color = 0x4DFFFFFF
            canvas.drawRoundRect(rect, 18f * density, 18f * density, paint)
        }

        // Match the web SVG's 24×24 viewBox and 22dp content box exactly.
        val scale = 22f * density / 24f
        val startX = (width - 22f * density) / 2f
        val centerY = height / 2f
        val widths = floatArrayOf(2.6f, 2.6f, 2.6f, 2.6f, 2.6f)
        val heights = floatArrayOf(6f, 12f, 18f, 12f, 6f)
        val xs = floatArrayOf(2.5f, 6.75f, 11f, 15.25f, 19.5f)
        val delays = floatArrayOf(0.333f, 0.167f, 0f, 0.167f, 0.333f)
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFFFFFF.toInt()
        for (i in heights.indices) {
            val waveScale = if (active) {
                val cycle = (phase + delays[i]) % 1f
                0.725f - 0.275f * cos(cycle * 2f * PI).toFloat()
            } else 1f
            val h = heights[i] * scale * waveScale
            val w = widths[i] * scale
            val x = startX + xs[i] * scale
            rect.set(x, centerY - h / 2f, x + w, centerY + h / 2f)
            canvas.drawRoundRect(rect, w / 2f, w / 2f, paint)
        }
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        glowAnimator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (active && !animator.isStarted) {
            animator.start()
            glowAnimator.start()
        }
    }
}
