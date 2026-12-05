package com.linguacall.app.avatar.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import com.linguacall.app.avatar.model.AvatarItemCatalog as K
import com.linguacall.app.avatar.model.AvatarItemStyle
import kotlin.math.cos
import kotlin.math.sin

/**
 * The soft white cartoon gloves — one painter for both the expressions' hands ([AvatarFxRenderer.hand])
 * and the static poses of the hands slot ([AvatarHandsRenderer]), so they always look the same and
 * both follow the colors of the worn hands item.
 *
 * Every shape is built once at unit size in the glove's own frame — fingers up (−y), thumb on +x, wrist
 * and cuff at +y, 1 = palm radius — and drawn scaled, so poses cost no path boolean ops per frame.
 * [draw]'s `angle` rotates the glove (90 = fingers pointing right), `mirror` flips it for the other hand.
 */
internal class AvatarGloves(private val density: Float) {

    private fun dp(v: Float) = v * density
    private fun a255(v: Float) = (v.coerceIn(0f, 1f) * 255).toInt()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    // ------------------------------------------------------------------ palette

    var light = LIGHT; private set
    var shade = SHADE; private set
    var line = LINE; private set
    var glowColor = GLOW; private set
    var cuffTop = SHADE; private set
    var cuffBottom = CUFF; private set
    var pad = PAD; private set
    var showCuffs = true; private set

    private var boundStyle: AvatarItemStyle? = null

    /**
     * Base tone the default (un-styled) glove palette is derived from —
     * see [applyAccent]. Null until a theme is applied, which keeps the
     * original hand-picked violet constants as the fallback.
     */
    private var accentBase: Int? = null

    /**
     * Re-derives the default glove palette from the accent theme's glove
     * tone. Only affects gloves whose colour the learner has NOT picked
     * by hand: a chosen colour always wins, since that was a deliberate
     * choice about this avatar rather than an app-wide preference.
     *
     * Clearing [boundStyle] forces the next [bind] to recompute — without
     * it the early-return would keep serving the old palette.
     */
    fun applyAccent(base: Int) {
        if (accentBase == base) return
        accentBase = base
        boundStyle = null
    }

    /** Colors / cuffs of the worn hands item (null or default = as designed). Cheap to call every frame. */
    fun bind(style: AvatarItemStyle?) {
        val s = style ?: AvatarItemStyle.DEFAULT
        if (s === boundStyle) return
        boundStyle = s
        // a picked glove color is the glove's body tone: highlights go towards white, outlines towards ink,
        // so pale colors stay pale and dark gloves stay dark
        val main = s.colors[K.MAIN]
        val base = accentBase
        if (main == null && base != null) {
            // Factors chosen so the Default theme's glove tone reproduces
            // the original LIGHT/SHADE/LINE/GLOW constants.
            light = LIGHT
            shade = Tone.lighten(base, 0.45f)
            line = Tone.darken(base, 0.35f)
            glowColor = base
        } else if (main == null) {
            light = LIGHT; shade = SHADE; line = LINE; glowColor = GLOW
        } else {
            light = Tone.lighten(main, 0.5f); shade = main; line = Tone.darken(main, 0.55f); glowColor = Tone.lighten(main, 0.2f)
        }
        val cuff = s.colors[K.TRIM]
        cuffTop = if (cuff != null) Tone.lighten(cuff, 0.3f) else shade
        cuffBottom = cuff ?: when {
            main != null -> Tone.darken(main, 0.18f)
            base != null -> Tone.lighten(base, 0.15f)
            else -> CUFF
        }
        pad = s.colors[K.ACCENT] ?: PAD
        showCuffs = s.shows(K.TRIM)
    }

    // ------------------------------------------------------------------ shapes

    private val shapes = arrayOfNulls<Path>(COUNT)
    private val cuffPath = Path().apply { addRoundRect(-0.6f, 0.5f, 0.6f, 1.08f, 0.2f, 0.2f, Path.Direction.CW) }
    private val thumbCuffPath = Path().apply { addRoundRect(-0.62f, 0.72f, 0.58f, 1.26f, 0.2f, 0.2f, Path.Direction.CW) }
    private val tmp = Path()
    private val detail = Path()

    private fun circle(x: Float, y: Float, r: Float) = Path().apply { addCircle(x, y, r, Path.Direction.CW) }

    /** A finger: a capsule from its base ([bx], [by]) along [angle] (0 = up, + = towards +x). */
    private fun finger(bx: Float, by: Float, angle: Float, len: Float, w: Float): Path {
        val a = Math.toRadians(angle.toDouble())
        val dx = sin(a).toFloat()
        val dy = -cos(a).toFloat()
        val r = w / 2f
        val nx = -dy * r
        val ny = dx * r
        val tx = bx + dx * len
        val ty = by + dy * len
        val p = Path()
        p.moveTo(bx + nx, by + ny)
        p.lineTo(tx + nx, ty + ny)
        p.lineTo(tx - nx, ty - ny)
        p.lineTo(bx - nx, by - ny)
        p.close()
        p.op(circle(tx, ty, r), Path.Op.UNION)
        p.op(circle(bx, by, r), Path.Op.UNION)
        return p
    }

    private fun union(base: Path, vararg parts: Path): Path {
        for (p in parts) base.op(p, Path.Op.UNION)
        return base
    }

    private fun palm(l: Float, t: Float, r: Float, b: Float, rad: Float) = Path().apply { addRoundRect(l, t, r, b, rad, rad, Path.Direction.CW) }
    private fun oval(l: Float, t: Float, r: Float, b: Float) = Path().apply { addOval(l, t, r, b, Path.Direction.CW) }

    private fun shape(kind: Int): Path = shapes[kind] ?: build(kind).also { shapes[kind] = it }

    private fun build(kind: Int): Path = when (kind) {
        POINT -> union(
            palm(-0.9f, -0.72f, 0.9f, 0.8f, 0.55f),
            circle(0.02f, -0.68f, 0.29f), circle(0.5f, -0.68f, 0.29f),
            palm(-0.9f, -2.05f, -0.24f, -0.3f, 0.33f),
            oval(0.38f, -0.42f, 1.18f, 0.24f)
        )
        FIST -> union(
            palm(-0.9f, -0.72f, 0.9f, 0.8f, 0.55f),
            circle(-0.56f, -0.68f, 0.29f), circle(-0.02f, -0.68f, 0.29f), circle(0.5f, -0.68f, 0.29f),
            oval(0.38f, -0.42f, 1.18f, 0.24f)
        )
        OPEN -> union(
            palm(-0.86f, -0.62f, 0.86f, 0.8f, 0.64f),
            finger(-0.6f, -0.3f, -26f, 0.86f, 0.44f),
            finger(-0.22f, -0.46f, -9f, 1.08f, 0.47f),
            finger(0.19f, -0.48f, 5f, 1.12f, 0.47f),
            finger(0.56f, -0.36f, 19f, 0.98f, 0.45f),
            finger(0.64f, 0.22f, 60f, 0.7f, 0.5f)
        )
        FLAT -> union(
            palm(-0.8f, -1.45f, 0.76f, 0.8f, 0.62f),
            circle(-0.56f, -1.3f, 0.24f), circle(-0.18f, -1.5f, 0.25f), circle(0.2f, -1.52f, 0.25f), circle(0.54f, -1.38f, 0.23f),
            finger(0.6f, 0.2f, 30f, 0.74f, 0.44f)
        )
        PEACE -> union(
            palm(-0.86f, -0.62f, 0.84f, 0.8f, 0.55f),
            circle(-0.56f, -0.58f, 0.28f), circle(-0.16f, -0.62f, 0.28f),
            finger(0.12f, -0.5f, -12f, 1.3f, 0.46f),
            finger(0.54f, -0.42f, 17f, 1.24f, 0.45f)
        )
        ROCK -> union(
            palm(-0.86f, -0.62f, 0.84f, 0.8f, 0.55f),
            circle(-0.2f, -0.64f, 0.28f), circle(0.18f, -0.64f, 0.28f),
            finger(-0.58f, -0.42f, -15f, 1.02f, 0.42f),
            finger(0.54f, -0.44f, 12f, 1.2f, 0.45f)
        )
        THUMB -> union(
            palm(-0.88f, -0.5f, 0.84f, 0.92f, 0.52f),
            finger(0.26f, -0.26f, -7f, 1.08f, 0.58f)
        )
        PAW -> union(
            palm(-0.92f, -0.72f, 0.92f, 0.86f, 0.72f),
            circle(-0.52f, -0.66f, 0.34f), circle(0f, -0.8f, 0.36f), circle(0.52f, -0.66f, 0.34f)
        )
        else -> Path()
    }

    // ------------------------------------------------------------------ drawing

    /**
     * A glove at ([x], [y]) (its palm center), [size] = palm radius in px, [angle] in degrees, [alpha] 0…1.
     * [glow] scales the soft light around it.
     */
    fun draw(canvas: Canvas, x: Float, y: Float, size: Float, angle: Float, kind: Int, mirror: Boolean, alpha: Float, glow: Float = 1f) {
        if (size < dp(1f) || alpha <= 0.01f) return
        val s = size
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(angle)
        canvas.scale(if (mirror) -s else s, s)
        val px = 1f / s
        if (glow > 0.01f) {
            fill.shader = RadialGradient(0f, -0.2f, 2.4f, intArrayOf(ColorUtils.setAlphaComponent(glowColor, a255(alpha * 0.7f * 0.55f * glow)), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            fill.alpha = 255
            canvas.drawCircle(0f, -0.2f, 2.4f, fill)
            fill.shader = null
        }

        stroke.shader = null
        stroke.color = line
        // cuff first, so the palm overlaps its top edge
        if (showCuffs) {
            val cuff = if (kind == THUMB) thumbCuffPath else cuffPath
            val top = if (kind == THUMB) 0.72f else 0.5f
            fill.shader = LinearGradient(0f, top, 0f, top + 0.58f, cuffTop, cuffBottom, Shader.TileMode.CLAMP)
            fill.alpha = a255(alpha)
            canvas.drawPath(cuff, fill)
            fill.shader = null
            stroke.alpha = a255(alpha * 0.9f)
            stroke.strokeWidth = dp(1.5f) * px
            canvas.drawPath(cuff, stroke)
        }

        val body = shape(kind)
        fill.shader = LinearGradient(-1f, -2f, 1f, 1f, light, shade, Shader.TileMode.CLAMP)
        fill.alpha = a255(alpha)
        canvas.drawPath(body, fill)
        fill.shader = null
        stroke.alpha = a255(alpha * 0.9f)
        stroke.strokeWidth = dp(1.5f) * px
        canvas.drawPath(body, stroke)

        drawDetails(canvas, kind, alpha, px)
        canvas.restore()
    }

    /** Creases, folded thumbs and paw pads on top of the silhouette. */
    private fun drawDetails(canvas: Canvas, kind: Int, alpha: Float, px: Float) {
        stroke.color = line
        stroke.alpha = a255(alpha * 0.6f)
        stroke.strokeWidth = dp(1.3f) * px
        when (kind) {
            POINT -> {
                crease(canvas, 0.26f, -0.62f, 0.26f, -0.36f)
                crease(canvas, 0.42f, -0.06f, 0.86f, -0.12f)
            }
            FIST -> {
                crease(canvas, -0.29f, -0.62f, -0.29f, -0.36f)
                crease(canvas, 0.24f, -0.62f, 0.24f, -0.36f)
                crease(canvas, 0.42f, -0.06f, 0.86f, -0.12f)
            }
            OPEN -> {
                detail.reset()
                detail.moveTo(0.46f, -0.2f)
                detail.quadTo(0.02f, 0.02f, 0.16f, 0.56f)
                canvas.drawPath(detail, stroke)
                crease(canvas, -0.42f, -0.28f, -0.3f, -0.08f)
            }
            FLAT -> {
                crease(canvas, -0.37f, -1.34f, -0.35f, -0.78f)
                crease(canvas, 0.01f, -1.46f, 0.02f, -0.8f)
                crease(canvas, 0.38f, -1.4f, 0.37f, -0.8f)
                crease(canvas, 0.46f, 0.02f, 0.62f, 0.5f)
            }
            PEACE, ROCK -> {
                if (kind == PEACE) crease(canvas, -0.36f, -0.6f, -0.36f, -0.36f)
                else crease(canvas, 0f, -0.66f, 0f, -0.4f)
                foldedThumb(canvas, alpha, px, if (kind == PEACE) -0.42f else -0.3f)
            }
            THUMB -> {
                for (yy in floatArrayOf(-0.08f, 0.26f, 0.58f)) crease(canvas, -0.8f, yy, 0.02f, yy + 0.02f)
                detail.reset()
                detail.moveTo(0.06f, -0.3f)
                detail.quadTo(0.28f, 0.2f, 0.12f, 0.8f)
                canvas.drawPath(detail, stroke)
            }
            PAW -> {
                crease(canvas, -0.26f, -0.86f, -0.26f, -0.62f)
                crease(canvas, 0.26f, -0.86f, 0.26f, -0.62f)
                fill.shader = null
                fill.color = pad
                fill.alpha = a255(alpha * 0.95f)
                canvas.drawOval(-0.64f, -0.66f, -0.34f, -0.3f, fill)
                canvas.drawOval(-0.16f, -0.78f, 0.16f, -0.4f, fill)
                canvas.drawOval(0.34f, -0.66f, 0.64f, -0.3f, fill)
                tmp.reset()
                tmp.moveTo(0f, 0.62f)
                tmp.cubicTo(-0.6f, 0.62f, -0.62f, 0.02f, -0.3f, -0.08f)
                tmp.cubicTo(-0.12f, -0.14f, -0.06f, -0.02f, 0f, -0.02f)
                tmp.cubicTo(0.06f, -0.02f, 0.12f, -0.14f, 0.3f, -0.08f)
                tmp.cubicTo(0.62f, 0.02f, 0.6f, 0.62f, 0f, 0.62f)
                tmp.close()
                canvas.drawPath(tmp, fill)
                fill.color = Color.WHITE
                fill.alpha = a255(alpha * 0.7f)
                canvas.drawOval(-0.28f, 0.04f, -0.08f, 0.18f, fill)
                canvas.drawOval(-0.1f, -0.7f, 0.02f, -0.6f, fill)
            }
        }
    }

    private fun crease(canvas: Canvas, x0: Float, y0: Float, x1: Float, y1: Float) = canvas.drawLine(x0, y0, x1, y1, stroke)

    /** A thumb folded across the curled fingers (peace sign, rock). */
    private val thumbs = HashMap<Float, Path>()

    private fun foldedThumb(canvas: Canvas, alpha: Float, px: Float, tipX: Float) {
        // from the thumb's root on the +x edge across the curled fingers, tip at [tipX]
        val path = thumbs.getOrPut(tipX) { finger(0.72f, 0.12f, -104f, 0.72f - tipX, 0.44f) }
        tmp.set(path)
        fill.shader = LinearGradient(0f, -0.2f, 0f, 0.4f, light, shade, Shader.TileMode.CLAMP)
        fill.alpha = a255(alpha)
        canvas.drawPath(tmp, fill)
        fill.shader = null
        stroke.alpha = a255(alpha * 0.85f)
        stroke.strokeWidth = dp(1.4f) * px
        canvas.drawPath(tmp, stroke)
    }

    companion object {
        const val POINT = 0
        const val FIST = 1
        /** Fingers spread, palm out (waving, shrugging). */
        const val OPEN = 2
        /** Fingers together, straight (mitten): cheeks, crossed hands, covering the mouth. */
        const val FLAT = 3
        /** ✌ */
        const val PEACE = 4
        /** 👍 */
        const val THUMB = 5
        /** 🤘 */
        const val ROCK = 6
        /** A curled paw with pads. */
        const val PAW = 7
        const val COUNT = 8

        val LIGHT = Color.rgb(255, 255, 255)
        val SHADE = Color.rgb(212, 204, 240)
        val LINE = Color.rgb(110, 92, 180)
        val CUFF = Color.rgb(176, 164, 226)
        val GLOW = Color.rgb(167, 139, 250)
        val PAD = Color.rgb(255, 146, 190)
    }
}
