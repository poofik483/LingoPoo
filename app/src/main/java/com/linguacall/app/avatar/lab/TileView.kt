package com.linguacall.app.avatar.lab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.TypedValue
import android.view.Gravity
import android.text.TextUtils
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.linguacall.app.R

/**
 * An editor button. Plain, it is the `SettingsSegmentButton` text button. As a preview tile (layouts A–C of the web lab: `.seg.tile`) it is
 * a bordered card with a rounded picture on top, the label under it and a check mark on the chosen one.
 *  - `live` (A): 3 columns, 2dp border, 16dp corners; `item` / `avatar` (B, C): slimmer cards, 4 columns.
 */
internal class TileView(context: Context) : TextView(context, null, 0, R.style.SettingsSegmentButton) {

    enum class Style { PLAIN, WIDE, SLIM }

    /** Set by [AvatarThumbnails] for buttons that have a preview; the others stay text buttons in every layout. */
    var previewCapable = false
    var thumb: Bitmap? = null
        set(value) { field = value; invalidate() }

    private var style = Style.PLAIN
    private var chosen = false
    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.STROKE }
    private val picture = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val box = RectF()
    private val clip = Path()
    private val checkPath = Path()

    init {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setWillNotDraw(false)
        applyLook()
    }

    private fun attr(id: Int): Int {
        val tv = TypedValue()
        context.theme.resolveAttribute(id, tv, true)
        return tv.data
    }

    private fun accent() = attr(R.attr.appAccent)

    fun setStyle(newStyle: Style) {
        style = if (previewCapable) newStyle else Style.PLAIN
        applyLook()
    }

    fun setChosen(value: Boolean) {
        chosen = value
        applyLook()
    }

    private val tiled get() = style != Style.PLAIN
    private val pad get() = ((if (style == Style.SLIM) 4 else 6) * d)
    private val padBottom get() = ((if (style == Style.SLIM) 6 else 8) * d)
    private val gap get() = ((if (style == Style.SLIM) 4 else 6) * d)

    private fun applyLook() {
        if (tiled) {
            background = null
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (style == Style.SLIM) 11f else 12f)
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
        } else {
            setBackgroundResource(if (chosen) R.drawable.bg_segment_selected else R.drawable.bg_segment_unselected)
            setTextColor(ContextCompat.getColor(context, if (chosen) R.color.white else R.color.text_secondary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
        }
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (tiled) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val side = (width - 2 * pad).toInt()
            setPadding(pad.toInt(), (pad + side + gap).toInt(), pad.toInt(), padBottom.toInt())
        } else if (paddingTop != PLAIN_PAD_TOP) {
            setPadding(0, PLAIN_PAD_TOP, 0, PLAIN_PAD_TOP)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private val PLAIN_PAD_TOP get() = (10 * d).toInt()

    override fun onDraw(canvas: Canvas) {
        if (!tiled) { super.onDraw(canvas); return }
        val slim = style == Style.SLIM
        val w = width.toFloat()
        val h = height.toFloat()
        val border = (if (slim) 1.5f else 2f) * d
        val radius = (if (slim) 14f else 16f) * d
        val accent = accent()
        val card = ContextCompat.getColor(context, R.color.surface_card)
        // card: surface, tinted 14% towards the accent when chosen, with a 2dp (1.5dp) border
        fill.color = if (chosen) ColorUtils.blendARGB(card, accent, 0.14f) else card
        box.set(border / 2, border / 2, w - border / 2, h - border / 2)
        canvas.drawRoundRect(box, radius, radius, fill)
        stroke.strokeWidth = border
        stroke.color = if (chosen) accent else ContextCompat.getColor(context, R.color.card_stroke)
        canvas.drawRoundRect(box, radius, radius, stroke)

        // picture: dark canvas square with rounded corners
        val side = w - 2 * pad
        val pr = (if (slim) 10f else 12f) * d
        box.set(pad, pad, pad + side, pad + side)
        fill.color = ContextCompat.getColor(context, R.color.call_canvas)
        canvas.drawRoundRect(box, pr, pr, fill)
        thumb?.let { bmp ->
            canvas.save()
            clip.reset(); clip.addRoundRect(box, pr, pr, Path.Direction.CW)
            canvas.clipPath(clip)
            canvas.drawBitmap(bmp, null, box, picture)
            canvas.restore()
        }
        if (chosen) {
            val size = (if (slim) 18f else 22f) * d
            val inset = (if (slim) 4f else 5f) * d
            val cx = pad + side - inset - size / 2
            val cy = pad + side - inset - size / 2
            fill.shader = android.graphics.LinearGradient(cx - size / 2, cy, cx + size / 2, cy, intArrayOf(attr(R.attr.appFillStart), attr(R.attr.appFillMid), attr(R.attr.appFillEnd)), null, android.graphics.Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, size / 2, fill)
            fill.shader = null
            // check mark: path of the web's icon (24-unit viewbox) scaled into the circle's padded square
            val p = size * (if (slim) 2f / 18f else 3f / 22f)
            val s = (size - 2 * p) / 24f
            checkPath.reset()
            checkPath.moveTo(9f, 16.2f); checkPath.lineTo(4.8f, 12f); checkPath.lineTo(3.4f, 13.4f); checkPath.lineTo(9f, 19f)
            checkPath.lineTo(21f, 7f); checkPath.lineTo(19.6f, 5.6f); checkPath.close()
            canvas.save()
            canvas.translate(cx - size / 2 + p, cy - size / 2 + p)
            canvas.scale(s, s)
            fill.color = ContextCompat.getColor(context, R.color.white)
            canvas.drawPath(checkPath, fill)
            canvas.restore()
        }
        super.onDraw(canvas)
    }
}
