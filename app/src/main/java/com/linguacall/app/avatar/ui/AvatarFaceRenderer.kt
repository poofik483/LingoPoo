package com.linguacall.app.avatar.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import com.linguacall.app.avatar.ui.AvatarPose.Companion as P
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Draws the face (eyes, brows, mouth, cheeks, sunglasses) from an
 * [AvatarPose]. The canvas is expected to be translated to the avatar's
 * center and rotated by the pose tilt already, so everything here is
 * relative to (0, 0).
 *
 * Eyes and mouth are built as outlines sampled from parametric edges
 * rather than stacked primitives, which is what lets one eye morph
 * continuously between a pill, a relaxed "∪", a happy "∩", a droopy sad
 * eye or a big round surprised eye — no cross-fading between
 * unrelated shapes.
 */
internal class AvatarFaceRenderer(private val density: Float) {

    private fun dp(v: Float) = v * density

    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL_AND_STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val pupilPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PUPIL_COLOR }
    private val catchLightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val browPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BROW_COLOR
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val mouthLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = LIP_COLOR
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val mouthFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tonguePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tongueLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.rgb(214, 60, 130)
    }
    private val blushPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hatchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.rgb(255, 170, 214)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val eyePath = Path()
    private val tmpPath = Path()
    private val tmpPath2 = Path()
    private val mouthPath = Path()
    private val mouthXs = FloatArray(MOUTH_SAMPLES + 1)
    private val mouthYs = FloatArray(MOUTH_SAMPLES + 1)
    private val tongueXs = FloatArray(15)
    private val tongueYs = FloatArray(15)
    private val tongueAng = FloatArray(15)
    private val xs = FloatArray(EYE_SAMPLES + 1)
    private val tops = FloatArray(EYE_SAMPLES + 1)
    private val bots = FloatArray(EYE_SAMPLES + 1)

    /**
     * @param eyeOffX/eyeOffY ambient wander/gaze offset in px (owned by the view)
     * @param blink 1 open … ~0.12 mid-blink (owned by the view's blink timer)
     * @param talkBob small px bob tied to the voice level
     */
    fun draw(
        canvas: Canvas,
        pose: AvatarPose,
        u: Float,
        eyeOffX: Float,
        eyeOffY: Float,
        blink: Float,
        amplitude: Float,
        talkBob: Float,
        now: Long,
        wearingGlasses: Boolean = false
    ) {
        val lookX = pose[P.LOOK_X] * u + eyeOffX
        val lookY = pose[P.LOOK_Y] * u + eyeOffY
        val faceY = pose[P.FACE_Y] * u

        val flush = pose[P.FLUSH]
        if (flush > 0.01f) drawFlush(canvas, u, faceY, flush)

        // Rest geometry — identical to the original idle face.
        val restEyeW = u * 0.095f
        val restEyeH = u * (0.17f - amplitude * 0.02f)
        val eyeScale = pose[P.EYE_SCALE]
        val round = pose[P.EYE_ROUND].coerceIn(0f, 1f)
        val eyeW = restEyeW * eyeScale * (1f + round * 0.62f)
        val eyeH = restEyeH * eyeScale * (1f - round * 0.1f)
        val halfGap = u * 0.11f
        val eyeCy = lookY + talkBob + faceY

        val heart = max(pose[P.HEART], 0f)
        val star = max(pose[P.STAR], 0f)
        val special = min(1f, max(heart, star))

        for (side in SIDES) {
            val left = side < 0f
            val ex = side * halfGap + lookX
            val chev = pose[if (left) P.CHEVRON_L else P.CHEVRON_R].coerceIn(0f, 1f)
            val keep = (1f - special) * (1f - chev)
            if (keep > 0.01f) {
                val open = pose[if (left) P.OPEN_L else P.OPEN_R]
                val smile = pose[if (left) P.SMILE_L else P.SMILE_R]
                val w = eyeW * (1f - special * 0.9f)
                val h = eyeH * blink * keep
                buildEye(eyePath, ex, eyeCy, w, h, open, smile, pose[P.SAD_LID], side, restEyeW * eyeScale)
                val morph = max(max(1f - open, smile.coerceIn(0f, 1f)), abs(pose[P.SAD_LID]))
                eyePaint.strokeWidth = dp(1.4f) * min(1f, morph * 3f)
                canvas.drawPath(eyePath, eyePaint)
                val pupil = pose[P.PUPIL]
                if (pupil > 0.01f && open > 0.35f) {
                    drawPupil(canvas, pose, ex, eyeCy, w, h, pupil * min(1f, (open - 0.35f) * 3f), eyeOffX, eyeOffY, now, side)
                }
                val tears = pose[P.TEAR_WELL]
                if (tears > 0.01f && h > dp(6f)) drawTearWell(canvas, ex, eyeCy, w, h, tears, now, side)
            }
            if (chev > 0.01f) drawChevron(canvas, ex, eyeCy, restEyeW * eyeScale, restEyeH * eyeScale, chev, side)
            if (heart > 0.01f) drawHeartEye(canvas, ex, eyeCy, u * 0.074f * heart)
            if (star > 0.01f) drawStarEye(canvas, ex, eyeCy, u * 0.085f * star, now, side)
        }

        val browAlpha = pose[P.BROW_ALPHA]
        if (browAlpha > 0.01f) {
            val browBaseY = (lookY + talkBob) * 0.6f + faceY - restEyeH * eyeScale * (1f - round * 0.1f) / 2f - u * 0.05f
            drawBrow(canvas, -halfGap + lookX * 0.6f, browBaseY - pose[P.BROW_L_Y] * u, -pose[P.BROW_L_ANGLE], u, browAlpha)
            drawBrow(canvas, halfGap + lookX * 0.6f, browBaseY - pose[P.BROW_R_Y] * u, pose[P.BROW_R_ANGLE], u, browAlpha)
        }

        val blush = pose[P.BLUSH]
        if (blush > 0.01f) drawBlush(canvas, u, lookX * 0.3f, lookY * 0.3f + faceY + u * 0.085f, blush)

        val mouthAlpha = pose[P.MOUTH_ALPHA]
        if (mouthAlpha > 0.01f || pose[P.TONGUE] > 0.01f) {
            drawMouth(canvas, pose, u, pose[P.MOUTH_X] * u + lookX * 0.35f, u * 0.158f + lookY * 0.35f + faceY + talkBob * 0.6f, mouthAlpha)
        }

        val nerd = pose[P.NERD_GLASSES]
        if (nerd > 0.01f && !wearingGlasses) drawNerdGlasses(canvas, u, lookX * 0.8f, (lookY + talkBob) * 0.8f + faceY, nerd, pose[P.GLINT])

        val shades = pose[P.SHADES]
        if (shades > 0.01f) drawSunglasses(canvas, u, pose[P.SHADES_Y] * u + lookY * 0.2f, lookX * 0.2f, shades, pose[P.GLINT])
    }

    // ------------------------------------------------------------------ eyes

    private fun buildEye(
        path: Path, ex: Float, ey: Float, w: Float, h: Float,
        open: Float, smile: Float, sadLid: Float, side: Float, arcBaseW: Float
    ) {
        val hw = w / 2f
        val capR = min(hw, h / 2f)
        val c = (1f - open).coerceIn(0f, 1f)
        val cTop = c.pow(0.75f)
        val cBot = c.pow(1.6f)
        val sm = smile.coerceIn(0f, 1f)
        val thick = max(arcBaseW * 0.34f, dp(3f))
        val arcHw = max(hw, arcBaseW / 2f) * 1.22f
        val closedDepth = arcHw * 0.42f
        val happyDepth = arcHw * 0.5f
        val closedY = ey + h * 0.16f
        val happyY = ey - h * 0.04f
        val sad = sadLid.coerceIn(-1f, 1f)

        for (i in 0..EYE_SAMPLES) {
            val s = -cos(PI * i / EYE_SAMPLES).toFloat()
            val env = sqrt(max(0f, 1f - s * s))

            val x = s * hw
            val dx = max(0f, abs(x) - (hw - capR))
            val root = sqrt(max(0f, capR * capR - dx * dx))
            val topOpen = ey - h / 2f + capR - root
            val botOpen = ey + h / 2f - capR + root

            val closedMid = closedY - closedDepth * s * s
            val happyMid = happyY - happyDepth * (1f - s * s) + happyDepth * 0.5f

            var top = Ease.lerp(Ease.lerp(topOpen, closedMid - thick * 0.5f * env, cTop), happyMid - thick * 0.5f * env, sm)
            var bot = Ease.lerp(Ease.lerp(botOpen, closedMid + thick * 0.5f * env, cBot), happyMid + thick * 0.5f * env, sm)

            if (sad != 0f) {
                val outer = (s * side + 1f) / 2f
                val slope = if (sad > 0f) outer else 1f - outer
                val lid = ey - h / 2f + abs(sad) * h * (0.1f + 0.45f * slope) * (1f - sm)
                top = max(top, lid)
            }
            val minT = thick * 0.28f * env
            if (bot - top < minT) {
                val mid = (top + bot) / 2f
                top = mid - minT / 2f
                bot = mid + minT / 2f
            }
            xs[i] = ex + s * Ease.lerp(Ease.lerp(hw, arcHw, c), arcHw, sm)
            tops[i] = top
            bots[i] = bot
        }
        path.reset()
        path.moveTo(xs[0], tops[0])
        for (i in 1..EYE_SAMPLES) path.lineTo(xs[i], tops[i])
        for (i in EYE_SAMPLES downTo 0) path.lineTo(xs[i], bots[i])
        path.close()
    }

    private fun drawPupil(
        canvas: Canvas, pose: AvatarPose, ex: Float, ey: Float, w: Float, h: Float, amount: Float,
        offX: Float, offY: Float, now: Long, side: Float
    ) {
        val maxR = min(w, h) / 2f
        val r = min(maxR * 0.92f, maxR * 0.66f * amount.coerceIn(0f, 1.2f) * pose[P.PUPIL_SIZE])
        if (r < dp(1f)) return
        val room = max(0f, maxR - r)
        val px = ex + (offX * 0.35f + pose[P.PUPIL_X] * room * 0.85f).coerceIn(-room, room)
        val py = ey + h * 0.04f + (offY * 0.35f + pose[P.PUPIL_Y] * room * 0.85f).coerceIn(-room, room)
        tmpPath.reset()
        tmpPath.addCircle(px, py, r, Path.Direction.CW)
        tmpPath.op(eyePath, Path.Op.INTERSECT)
        canvas.drawPath(tmpPath, pupilPaint)
        val shine = pose[P.SHINE].coerceIn(0f, 1f)
        tmpPath.reset()
        tmpPath.addCircle(px - r * 0.34f, py - r * 0.36f, r * (0.33f + 0.1f * shine), Path.Direction.CW)
        tmpPath.addCircle(px + r * 0.36f, py + r * 0.32f, r * (0.14f + 0.06f * shine), Path.Direction.CW)
        if (shine > 0.05f) {
            // a third, twinkling catch-light makes the eyes read as glossy/pleading
            val tw = 0.75f + 0.25f * sin(now / 140f + side).toFloat()
            tmpPath.addCircle(px - r * 0.02f, py + r * 0.46f, r * 0.09f * shine * tw, Path.Direction.CW)
        }
        tmpPath.op(eyePath, Path.Op.INTERSECT)
        canvas.drawPath(tmpPath, catchLightPaint)
        if (shine > 0.05f) {
            val tw = 0.7f + 0.3f * sin(now / 210f + side * 1.3f).toFloat()
            AvatarShapes.sparkle(tmpPath2, px - r * 0.34f, py - r * 0.36f, r * 0.62f * shine * tw, 0.14f)
            tmpPath2.op(eyePath, Path.Op.INTERSECT)
            catchLightPaint.alpha = (200 * shine).toInt().coerceIn(0, 255)
            canvas.drawPath(tmpPath2, catchLightPaint)
            catchLightPaint.alpha = 255
        }
    }

    /** A wobbling watery lens along the bottom of the eye — tears welling up. */
    private fun drawTearWell(canvas: Canvas, ex: Float, ey: Float, w: Float, h: Float, amount: Float, now: Long, side: Float) {
        val a = amount.coerceIn(0f, 1f)
        val wob = sin(now / 180f + side).toFloat() * h * 0.02f
        val top = ey + h * (0.5f - 0.36f * a) + wob
        tmpPath.reset()
        tmpPath.addOval(ex - w * 0.9f, top, ex + w * 0.9f, ey + h * 0.8f, Path.Direction.CW)
        tmpPath.op(eyePath, Path.Op.INTERSECT)
        fillPaint.shader = LinearGradient(ex, top, ex, ey + h / 2f, TEAR_TOP, TEAR_BOTTOM, Shader.TileMode.CLAMP)
        fillPaint.alpha = (a * 235).toInt().coerceIn(0, 255)
        canvas.drawPath(tmpPath, fillPaint)
        fillPaint.shader = null
        strokePaint.shader = null
        strokePaint.color = Color.WHITE
        strokePaint.alpha = (a * 230).toInt().coerceIn(0, 255)
        strokePaint.strokeWidth = dp(1.6f)
        canvas.drawLine(ex - w * 0.22f, top + h * 0.05f, ex + w * 0.12f, top + h * 0.03f, strokePaint)
    }

    private fun drawFlush(canvas: Canvas, u: Float, faceY: Float, amount: Float) {
        val a = amount.coerceIn(0f, 1f)
        val r = u * 0.29f
        fillPaint.shader = RadialGradient(0f, faceY + u * 0.07f, r, intArrayOf(
            ColorUtils.setAlphaComponent(FLUSH_COLOR, (a * 150).toInt().coerceIn(0, 255)),
            ColorUtils.setAlphaComponent(FLUSH_COLOR, (a * 90).toInt().coerceIn(0, 255)),
            Color.TRANSPARENT
        ), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        fillPaint.alpha = 255
        canvas.drawCircle(0f, faceY + u * 0.07f, r, fillPaint)
        fillPaint.shader = null
    }

    private fun drawChevron(canvas: Canvas, ex: Float, ey: Float, w: Float, h: Float, amount: Float, side: Float) {
        val a = w * 0.52f * amount
        val b = h * 0.3f * amount
        // Left eye ">" points inward (+x), right eye "<" points inward (−x).
        val dir = -side
        chevronPaint.strokeWidth = w * 0.34f * (0.6f + 0.4f * amount)
        tmpPath.reset()
        tmpPath.moveTo(ex - dir * a, ey - b)
        tmpPath.lineTo(ex + dir * a, ey)
        tmpPath.lineTo(ex - dir * a, ey + b)
        canvas.drawPath(tmpPath, chevronPaint)
    }

    private fun drawHeartEye(canvas: Canvas, x: Float, y: Float, size: Float) {
        if (size < dp(1f)) return
        AvatarShapes.heart(tmpPath, x, y, size)
        fillPaint.shader = LinearGradient(x, y - size, x, y + size, HEART_TOP, HEART_BOTTOM, Shader.TileMode.CLAMP)
        fillPaint.alpha = 255
        canvas.drawPath(tmpPath, fillPaint)
        fillPaint.shader = null
        fillPaint.color = Color.WHITE
        fillPaint.alpha = 210
        canvas.drawOval(x - size * 0.62f, y - size * 0.62f, x - size * 0.3f, y - size * 0.36f, fillPaint)
    }

    private fun drawStarEye(canvas: Canvas, x: Float, y: Float, size: Float, now: Long, side: Float) {
        if (size < dp(1f)) return
        val spin = sin(now / 900f).toFloat() * 10f * side
        canvas.save()
        canvas.rotate(spin, x, y)
        fillPaint.alpha = 255
        fillPaint.shader = RadialGradient(x, y, size * 1.6f, intArrayOf(ColorUtils.setAlphaComponent(STAR_GLOW, 110), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, size * 1.6f, fillPaint)
        AvatarShapes.sparkle(tmpPath, x, y, size, 0.2f)
        fillPaint.shader = RadialGradient(x, y, size, intArrayOf(Color.WHITE, STAR_CORE, STAR_EDGE), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
        canvas.drawPath(tmpPath, fillPaint)
        fillPaint.shader = null
        canvas.restore()
    }

    // ----------------------------------------------------------------- brows

    private fun drawBrow(canvas: Canvas, bx: Float, by: Float, angle: Float, u: Float, alpha: Float) {
        val half = u * 0.046f
        browPaint.strokeWidth = dp(2.6f)
        browPaint.alpha = (alpha.coerceIn(0f, 1f) * 235).toInt().coerceIn(0, 255)
        canvas.save()
        canvas.rotate(angle, bx, by)
        tmpPath.reset()
        tmpPath.moveTo(bx - half, by + u * 0.004f)
        tmpPath.quadTo(bx, by - u * 0.016f, bx + half, by + u * 0.004f)
        canvas.drawPath(tmpPath, browPaint)
        canvas.restore()
    }

    // ----------------------------------------------------------------- mouth

    private fun drawMouth(canvas: Canvas, pose: AvatarPose, u: Float, mx: Float, my: Float, alpha: Float) {
        val a = alpha.coerceIn(0f, 1f)
        val grimace = pose[P.GRIMACE].coerceIn(0f, 1f)
        val cat = pose[P.MOUTH_CAT].coerceIn(0f, 1f)
        val regular = a * (1f - max(grimace, cat))
        if (regular > 0.01f || pose[P.TONGUE] > 0.01f) drawShapedMouth(canvas, pose, u, mx, my, regular)
        if (grimace > 0.01f) drawGrimace(canvas, pose, u, mx, my, grimace, a)
        if (cat > 0.01f) drawCatMouth(canvas, u, mx, my, cat * a)
    }

    /**
     * A toothy mouth drawn like a real open mouth: dark inside, a row of upper teeth hugging the
     * top lip and a row of lower teeth along the bottom, with only a hint of separation between
     * teeth. [P.MOUTH_OPEN] opens the gap between the rows (0 = clenched 😬 / growl), and
     * [P.MOUTH_SMILE] bends the whole mouth into a grin (+) or a scowl (−).
     */
    private fun drawGrimace(canvas: Canvas, pose: AvatarPose, u: Float, mx: Float, my: Float, amount: Float, alpha: Float) {
        val open = pose[P.MOUTH_OPEN].coerceIn(0f, 1f)
        val gw = u * 0.062f * (0.6f + 0.4f * amount) * pose[P.MOUTH_W]
        val gh = u * 0.05f * amount * (1f + 0.6f * open)
        val bend = pose[P.MOUTH_SMILE] * u * 0.022f
        val topY = my - gh * 0.5f
        val botY = my + gh * 0.5f
        val a255 = (alpha * 255).toInt().coerceIn(0, 255)

        mouthPath.reset()
        mouthPath.moveTo(mx - gw, topY - bend)
        mouthPath.quadTo(mx, topY + bend, mx + gw, topY - bend)
        mouthPath.cubicTo(mx + gw * 1.16f, topY - bend + gh * 0.2f, mx + gw * 1.16f, botY - bend - gh * 0.2f, mx + gw * 0.96f, botY - bend)
        mouthPath.quadTo(mx, botY + bend * 1.6f + gh * 0.12f, mx - gw * 0.96f, botY - bend)
        mouthPath.cubicTo(mx - gw * 1.16f, botY - bend - gh * 0.2f, mx - gw * 1.16f, topY - bend + gh * 0.2f, mx - gw, topY - bend)
        mouthPath.close()
        mouthFillPaint.shader = LinearGradient(mx, topY, mx, botY, MOUTH_TOP, MOUTH_BOTTOM, Shader.TileMode.CLAMP)
        mouthFillPaint.alpha = a255
        canvas.drawPath(mouthPath, mouthFillPaint)

        val wide = gw * 1.3f
        // upper row: everything above a curve parallel to the top lip
        val closed = pose[P.TEETH_CLOSED].coerceIn(0f, 1f)
        val upperH = gh * (Ease.lerp(0.46f, 0.54f, closed) - 0.2f * open)
        tmpPath.reset()
        tmpPath.moveTo(mx - wide, topY - bend - gh)
        tmpPath.lineTo(mx + wide, topY - bend - gh)
        tmpPath.lineTo(mx + wide, topY - bend + upperH)
        tmpPath.quadTo(mx, topY + bend + upperH, mx - wide, topY - bend + upperH)
        tmpPath.close()
        tmpPath.op(mouthPath, Path.Op.INTERSECT)
        fillPaint.shader = LinearGradient(mx, topY - gh * 0.2f, mx, topY + upperH, Color.WHITE, TEETH_SHADE, Shader.TileMode.CLAMP)
        fillPaint.alpha = a255
        canvas.drawPath(tmpPath, fillPaint)
        // lower row: everything below a curve parallel to the bottom lip
        val lowerH = gh * (Ease.lerp(0.36f, 0.48f, closed) - 0.16f * open)
        tmpPath.reset()
        tmpPath.moveTo(mx - wide, botY - bend - lowerH)
        tmpPath.quadTo(mx, botY + bend * 1.6f - lowerH, mx + wide, botY - bend - lowerH)
        tmpPath.lineTo(mx + wide, botY + gh)
        tmpPath.lineTo(mx - wide, botY + gh)
        tmpPath.close()
        tmpPath.op(mouthPath, Path.Op.INTERSECT)
        fillPaint.shader = LinearGradient(mx, botY - lowerH, mx, botY, TEETH_SHADE, Color.WHITE, Shader.TileMode.CLAMP)
        fillPaint.alpha = a255
        canvas.drawPath(tmpPath, fillPaint)
        fillPaint.shader = null

        // just a hint of the teeth gaps
        strokePaint.shader = null
        strokePaint.color = TEETH_LINE
        strokePaint.alpha = (alpha * 110).toInt().coerceIn(0, 255)
        strokePaint.strokeWidth = dp(1.1f)
        for (k in intArrayOf(-1, 1)) {
            val x = mx + k * gw * 0.36f
            val tt = (x - (mx - gw)) / (2f * gw)
            val arch = 2f * tt * (1f - tt)
            val upTop = topY - bend + arch * 2f * bend
            canvas.drawLine(x, upTop + dp(2f), x, upTop + upperH - dp(1f), strokePaint)
            val lowBot = botY - bend + arch * (1.6f * bend + gh * 0.12f + bend) * 2f * 0.5f
            canvas.drawLine(x, lowBot - lowerH + dp(1f), x, lowBot - dp(2f), strokePaint)
        }

        if (closed > 0.01f) {
            // where the clenched rows meet
            strokePaint.alpha = (alpha * 150 * closed * (1f - open)).toInt().coerceIn(0, 255)
            strokePaint.strokeWidth = dp(1.2f)
            tmpPath.reset()
            val midY = topY + upperH - (upperH + lowerH - gh) * 0.5f
            tmpPath.moveTo(mx - gw * 0.98f, midY - bend * 0.4f)
            tmpPath.quadTo(mx, midY + bend * 1.3f, mx + gw * 0.98f, midY - bend * 0.4f)
            canvas.drawPath(tmpPath, strokePaint)
        }

        mouthLinePaint.strokeWidth = dp(2.3f)
        mouthLinePaint.alpha = (alpha * 245).toInt().coerceIn(0, 255)
        canvas.drawPath(mouthPath, mouthLinePaint)
    }

    private fun drawCatMouth(canvas: Canvas, u: Float, mx: Float, my: Float, alpha: Float) {
        val w = u * 0.028f
        val h = u * 0.022f
        mouthLinePaint.strokeWidth = dp(2.5f)
        mouthLinePaint.alpha = (alpha * 245).toInt().coerceIn(0, 255)
        tmpPath.reset()
        tmpPath.moveTo(mx - w * 1.05f, my - h * 0.35f)
        tmpPath.quadTo(mx - w * 0.95f, my + h, mx - w * 0.48f, my + h * 0.72f)
        tmpPath.quadTo(mx - w * 0.08f, my + h * 0.42f, mx, my - h * 0.05f)
        tmpPath.quadTo(mx + w * 0.08f, my + h * 0.42f, mx + w * 0.48f, my + h * 0.72f)
        tmpPath.quadTo(mx + w * 0.95f, my + h, mx + w * 1.05f, my - h * 0.35f)
        canvas.drawPath(tmpPath, mouthLinePaint)
    }

    /** The parametric smile/frown/"O" mouth. Returns the y of the upper lip's middle (where buck teeth hang from). */
    private fun drawShapedMouth(canvas: Canvas, pose: AvatarPose, u: Float, mx: Float, my: Float, alpha: Float): Float {
        val a = alpha.coerceIn(0f, 1f)
        val hw = u * 0.05f * pose[P.MOUTH_W]
        val depth = u * 0.034f
        val smile = pose[P.MOUTH_SMILE]
        val skew = pose[P.MOUTH_SKEW]
        val wave = pose[P.MOUTH_WAVE]
        val open = max(0f, pose[P.MOUTH_OPEN])
        val round = pose[P.MOUTH_ROUND].coerceIn(0f, 1f)
        val openBot = u * Ease.lerp(0.075f, 0.05f, round) * open
        val openTop = Ease.lerp(u * 0.01f * open, openBot * 0.95f, round)
        val exponent = Ease.lerp(1.7f, 1f, round)
        val smileEff = smile * (1f - round)

        mouthPath.reset()
        for (j in 0..MOUTH_SAMPLES) {
            val theta = 2.0 * PI * j / MOUTH_SAMPLES
            val cn = cos(theta).toFloat()
            val sn = sin(theta).toFloat()
            // Corners stay put; the top lip flattens as the mouth opens so an open smile reads as a "D", not a "V".
            val bend = if (sn >= 0f) smileEff else smileEff * (1f - 0.6f * min(1f, open * 1.6f))
            val base = my - smileEff * depth * 0.5f + bend * depth * (1f - cn * cn) - skew * depth * 0.8f * cn +
                wave * u * 0.009f * sin(cn * 3f * PI.toFloat()) * (1f - cn * cn)
            val y = if (sn >= 0f) base + openBot * sn.pow(exponent) else base - openTop * (-sn).pow(exponent)
            val x = mx + hw * cn
            mouthXs[j] = x
            mouthYs[j] = y
            if (j == 0) mouthPath.moveTo(x, y) else mouthPath.lineTo(x, y)
        }
        mouthPath.close()

        val topBend = smileEff * (1f - 0.6f * min(1f, open * 1.6f))
        val lipTop = my - smileEff * depth * 0.5f + topBend * depth - openTop
        if (open > 0.02f) {
            mouthFillPaint.shader = LinearGradient(mx, my - openTop, mx, my + openBot, MOUTH_TOP, MOUTH_BOTTOM, Shader.TileMode.CLAMP)
            mouthFillPaint.alpha = (a * 255).toInt().coerceIn(0, 255)
            canvas.drawPath(mouthPath, mouthFillPaint)
            if (openBot > dp(5f)) {
                tmpPath.reset()
                val tr = hw * Ease.lerp(0.62f, 0.5f, round)
                tmpPath.addOval(mx - tr, my + openBot * 0.45f, mx + tr, my + openBot * 1.5f, Path.Direction.CW)
                tmpPath.op(mouthPath, Path.Op.INTERSECT)
                tonguePaint.shader = null
                tonguePaint.color = TONGUE_COLOR
                tonguePaint.alpha = (a * 255).toInt().coerceIn(0, 255)
                canvas.drawPath(tmpPath, tonguePaint)
            }
            val teeth = pose[P.TEETH].coerceIn(0f, 1f)
            if (teeth > 0.01f) {
                // two front teeth tucked under the upper lip, clipped to the mouth opening
                val tw = u * 0.021f
                val th = min(u * 0.034f, (openTop + openBot) * 0.7f) * teeth
                val gap = dp(1.2f)
                tmpPath.reset()
                tmpPath.addRoundRect(mx - gap / 2f - tw, lipTop - dp(4f), mx - gap / 2f, lipTop + th, tw * 0.35f, tw * 0.35f, Path.Direction.CW)
                tmpPath.addRoundRect(mx + gap / 2f, lipTop - dp(4f), mx + gap / 2f + tw, lipTop + th, tw * 0.35f, tw * 0.35f, Path.Direction.CW)
                tmpPath.op(mouthPath, Path.Op.INTERSECT)
                fillPaint.shader = LinearGradient(mx, lipTop, mx, lipTop + th, Color.WHITE, TEETH_SHADE, Shader.TileMode.CLAMP)
                fillPaint.alpha = (a * 255).toInt().coerceIn(0, 255)
                canvas.drawPath(tmpPath, fillPaint)
                fillPaint.shader = null
            }
        }
        mouthLinePaint.strokeWidth = dp(2.5f)
        mouthLinePaint.alpha = (a * 245).toInt().coerceIn(0, 255)
        canvas.drawPath(mouthPath, mouthLinePaint)

        val tongue = pose[P.TONGUE].coerceIn(0f, 1.2f)
        if (tongue > 0.01f) drawTongueOut(canvas, pose, u, hw, tongue, a.coerceAtLeast(tongue.coerceAtMost(1f)))
        return lipTop
    }

    /**
     * A soft tongue poking out between the lips. It is built along a bendable centerline (so a
     * wiggle or a lick curls it instead of spinning a rigid shape), clipped so it only exists
     * below the upper lip, and the upper lip is re-stroked over its root — it reads as coming
     * out of the mouth and lying over the lower lip.
     */
    private fun drawTongueOut(canvas: Canvas, pose: AvatarPose, u: Float, hw: Float, amount: Float, alpha: Float) {
        val half = MOUTH_SAMPLES / 2
        val sideT = pose[P.TONGUE_SIDE].coerceIn(-1f, 1f)
        val rootX = (mouthXs[0] + mouthXs[half]) / 2f + hw * 0.62f * sideT
        // lower lip is j in 0..half (x from right corner to left), upper lip j in half..MOUTH_SAMPLES (left → right)
        val lowerY = sampleLip(rootX, 0, half)
        val upperY = sampleLip(rootX, half, MOUTH_SAMPLES)
        val rootY = (lowerY + upperY) / 2f

        val length = u * 0.066f * amount
        val width = u * 0.05f * min(1f, amount * 1.6f)
        val baseAngle = sideT * 38f
        val sway = pose[P.TONGUE_ANGLE]
        val n = 14
        var x = rootX
        var y = rootY - dp(3f)
        val step = (length + dp(3f)) / n
        for (k in 0..n) {
            val s = k / n.toFloat()
            val ang = Math.toRadians((baseAngle + sway * s * s).toDouble())
            tongueXs[k] = x; tongueYs[k] = y; tongueAng[k] = ang.toFloat()
            x += sin(ang).toFloat() * step
            y += cos(ang).toFloat() * step
        }
        tmpPath2.reset()
        for (k in 0..n) {
            val s = k / n.toFloat()
            val tip = if (s > 0.62f) sqrt(max(0f, 1f - ((s - 0.62f) / 0.38f).let { it * it })) else 1f
            val hwT = width * 0.5f * (0.8f + 0.28f * sin(s * 2.2f)) * tip
            val px = tongueXs[k] - cos(tongueAng[k]) * hwT
            val py = tongueYs[k] + sin(tongueAng[k]) * hwT
            if (k == 0) tmpPath2.moveTo(px, py) else tmpPath2.lineTo(px, py)
        }
        for (k in n downTo 0) {
            val s = k / n.toFloat()
            val tip = if (s > 0.62f) sqrt(max(0f, 1f - ((s - 0.62f) / 0.38f).let { it * it })) else 1f
            val hwT = width * 0.5f * (0.8f + 0.28f * sin(s * 2.2f)) * tip
            tmpPath2.lineTo(tongueXs[k] + cos(tongueAng[k]) * hwT, tongueYs[k] - sin(tongueAng[k]) * hwT)
        }
        tmpPath2.close()

        // keep only what is below the upper lip
        tmpPath.reset()
        val lx = mouthXs[half]
        val rx = mouthXs[0]
        tmpPath.moveTo(lx - hw, mouthYs[half])
        for (j in half..MOUTH_SAMPLES) tmpPath.lineTo(mouthXs[j], mouthYs[j])
        tmpPath.lineTo(rx + hw, mouthYs[MOUTH_SAMPLES])
        tmpPath.lineTo(rx + hw, rootY + u * 0.2f)
        tmpPath.lineTo(lx - hw, rootY + u * 0.2f)
        tmpPath.close()
        tmpPath2.op(tmpPath, Path.Op.INTERSECT)

        tonguePaint.shader = LinearGradient(rootX, rootY, rootX, rootY + length, TONGUE_COLOR, TONGUE_TIP, Shader.TileMode.CLAMP)
        tonguePaint.alpha = (alpha * 255).toInt().coerceIn(0, 255)
        canvas.drawPath(tmpPath2, tonguePaint)
        tonguePaint.shader = null
        tongueLinePaint.strokeWidth = dp(1.2f)
        tongueLinePaint.alpha = (alpha * 130).toInt().coerceIn(0, 255)
        tongueLinePaint.style = Paint.Style.STROKE
        canvas.drawPath(tmpPath2, tongueLinePaint)
        if (length > width * 0.8f) {
            tongueLinePaint.alpha = (alpha * 120).toInt().coerceIn(0, 255)
            tongueLinePaint.strokeWidth = dp(1.3f)
            val k0 = 3
            val k1 = (n * 0.62f).toInt()
            tmpPath.reset()
            tmpPath.moveTo(tongueXs[k0], tongueYs[k0])
            for (k in k0 + 1..k1) tmpPath.lineTo(tongueXs[k], tongueYs[k])
            canvas.drawPath(tmpPath, tongueLinePaint)
        }
        // the upper lip goes back over the tongue's root
        tmpPath.reset()
        tmpPath.moveTo(mouthXs[half], mouthYs[half])
        for (j in half + 1..MOUTH_SAMPLES) tmpPath.lineTo(mouthXs[j], mouthYs[j])
        canvas.drawPath(tmpPath, mouthLinePaint)
    }

    /** Linear lookup of the lip's y at [x] along mouth samples [from]..[to]. */
    private fun sampleLip(x: Float, from: Int, to: Int): Float {
        var best = mouthYs[from]
        var bestD = Float.MAX_VALUE
        for (j in from until to) {
            val x0 = mouthXs[j]
            val x1 = mouthXs[j + 1]
            val lo = min(x0, x1)
            val hi = max(x0, x1)
            if (x in lo..hi && hi > lo) return mouthYs[j] + (mouthYs[j + 1] - mouthYs[j]) * (x - x0) / (x1 - x0)
            val d = abs(x - x0)
            if (d < bestD) { bestD = d; best = mouthYs[j] }
        }
        return best
    }

    // ----------------------------------------------------------------- cheeks

    private fun drawBlush(canvas: Canvas, u: Float, offX: Float, cyBlush: Float, amount: Float) {
        val a = amount.coerceIn(0f, 1f)
        for (side in SIDES) {
            val bx = side * u * 0.168f + offX
            val r = u * 0.068f
            canvas.save()
            canvas.translate(bx, cyBlush)
            canvas.scale(1f, 0.58f)
            blushPaint.shader = RadialGradient(0f, 0f, r, intArrayOf(ColorUtils.setAlphaComponent(BLUSH_COLOR, (a * 185).toInt()), ColorUtils.setAlphaComponent(BLUSH_COLOR, (a * 70).toInt()), Color.TRANSPARENT), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            canvas.drawCircle(0f, 0f, r, blushPaint)
            canvas.restore()

            val hatch = ((a - 0.35f) / 0.65f).coerceIn(0f, 1f)
            if (hatch > 0f) {
                hatchPaint.strokeWidth = dp(1.7f)
                hatchPaint.alpha = (hatch * 230).toInt().coerceIn(0, 255)
                for (k in -1..1) {
                    val x0 = bx + k * u * 0.024f - u * 0.007f
                    canvas.drawLine(x0, cyBlush + u * 0.013f, x0 + u * 0.014f, cyBlush - u * 0.013f, hatchPaint)
                }
            }
        }
    }

    // ------------------------------------------------------------ sunglasses

    private fun drawSunglasses(canvas: Canvas, u: Float, offY: Float, offX: Float, alpha: Float, glint: Float) {
        val a = alpha.coerceIn(0f, 1f)
        val ly = -u * 0.004f + offY
        // temples first, so the lenses sit over them
        strokePaint.shader = null
        strokePaint.color = SHADES_RIM_DARK
        strokePaint.alpha = (a * 255).toInt().coerceIn(0, 255)
        strokePaint.strokeWidth = dp(3f)
        for (side in SIDES) {
            canvas.drawLine(side * u * 0.21f + offX, ly - u * 0.066f, side * u * 0.262f + offX, ly - u * 0.08f, strokePaint)
        }
        for (side in SIDES) {
            val lx = side * u * 0.108f + offX
            buildShadesLens(tmpPath, lx, ly, u, side)
            fillPaint.shader = LinearGradient(lx, ly - u * 0.08f, lx, ly + u * 0.1f, SHADES_TOP, SHADES_BOTTOM, Shader.TileMode.CLAMP)
            fillPaint.alpha = (a * 250).toInt().coerceIn(0, 255)
            canvas.drawPath(tmpPath, fillPaint)
            fillPaint.shader = null

            // soft static reflection
            tmpPath2.reset()
            tmpPath2.moveTo(lx - u * 0.05f, ly - u * 0.09f)
            tmpPath2.lineTo(lx, ly - u * 0.09f)
            tmpPath2.lineTo(lx - u * 0.09f, ly + u * 0.05f)
            tmpPath2.close()
            tmpPath2.op(tmpPath, Path.Op.INTERSECT)
            fillPaint.color = Color.WHITE
            fillPaint.alpha = (a * 38).toInt().coerceIn(0, 255)
            canvas.drawPath(tmpPath2, fillPaint)

            if (glint > 0f && glint < 1f) {
                val gx = lx + Ease.lerp(-0.16f, 0.16f, Ease.smooth(glint)) * u
                tmpPath2.reset()
                tmpPath2.moveTo(gx - u * 0.01f, ly - u * 0.11f)
                tmpPath2.lineTo(gx + u * 0.04f, ly - u * 0.11f)
                tmpPath2.lineTo(gx - u * 0.02f, ly + u * 0.12f)
                tmpPath2.lineTo(gx - u * 0.07f, ly + u * 0.12f)
                tmpPath2.close()
                tmpPath2.op(tmpPath, Path.Op.INTERSECT)
                fillPaint.alpha = (a * 150 * sin(glint * PI).toFloat()).toInt().coerceIn(0, 255)
                canvas.drawPath(tmpPath2, fillPaint)
            }

            strokePaint.shader = LinearGradient(lx - u * 0.1f, ly - u * 0.08f, lx + u * 0.1f, ly + u * 0.1f, SHADES_RIM_LIGHT, SHADES_RIM_DARK, Shader.TileMode.CLAMP)
            strokePaint.alpha = (a * 255).toInt().coerceIn(0, 255)
            strokePaint.strokeWidth = dp(2.2f)
            canvas.drawPath(tmpPath, strokePaint)
            strokePaint.shader = null
        }
        // bridge
        strokePaint.color = SHADES_RIM_LIGHT
        strokePaint.alpha = (a * 255).toInt().coerceIn(0, 255)
        strokePaint.strokeWidth = dp(2.6f)
        tmpPath.reset()
        tmpPath.moveTo(-u * 0.028f + offX, ly - u * 0.06f)
        tmpPath.quadTo(offX, ly - u * 0.078f, u * 0.028f + offX, ly - u * 0.06f)
        canvas.drawPath(tmpPath, strokePaint)
    }

    private fun drawNerdGlasses(canvas: Canvas, u: Float, offX: Float, offY: Float, amount: Float, glint: Float) {
        val a = amount.coerceIn(0f, 1f)
        val grow = 0.7f + 0.3f * amount
        val hw = u * 0.092f * grow
        val hh = u * 0.1f * grow
        val ly = offY + u * 0.006f
        for (side in SIDES) {
            val cx = side * u * 0.112f + offX
            tmpPath.reset()
            tmpPath.addRoundRect(cx - hw, ly - hh, cx + hw, ly + hh, u * 0.04f, u * 0.04f, Path.Direction.CW)
            fillPaint.shader = null
            fillPaint.color = Color.WHITE
            fillPaint.alpha = (a * 22).toInt().coerceIn(0, 255)
            canvas.drawPath(tmpPath, fillPaint)
            if (glint > 0f && glint < 1f) {
                val gx = cx + Ease.lerp(-1.8f, 1.8f, Ease.smooth(glint)) * hw
                tmpPath2.reset()
                tmpPath2.moveTo(gx, ly - hh * 1.2f)
                tmpPath2.lineTo(gx + hw * 0.45f, ly - hh * 1.2f)
                tmpPath2.lineTo(gx - hw * 0.35f, ly + hh * 1.2f)
                tmpPath2.lineTo(gx - hw * 0.8f, ly + hh * 1.2f)
                tmpPath2.close()
                tmpPath2.op(tmpPath, Path.Op.INTERSECT)
                fillPaint.alpha = (a * 150 * sin(glint * PI).toFloat()).toInt().coerceIn(0, 255)
                canvas.drawPath(tmpPath2, fillPaint)
            }
            strokePaint.shader = null
            strokePaint.color = NERD_FRAME_SHADOW
            strokePaint.alpha = (a * 255).toInt().coerceIn(0, 255)
            strokePaint.strokeWidth = dp(6.5f)
            canvas.drawPath(tmpPath, strokePaint)
            strokePaint.color = NERD_FRAME
            strokePaint.strokeWidth = dp(4f)
            canvas.drawPath(tmpPath, strokePaint)
            strokePaint.color = Color.WHITE
            strokePaint.alpha = (a * 150).toInt().coerceIn(0, 255)
            strokePaint.strokeWidth = dp(1.6f)
            canvas.drawLine(cx - hw * 0.6f, ly - hh * 0.62f, cx - hw * 0.1f, ly - hh * 0.62f, strokePaint)
        }
        strokePaint.color = NERD_FRAME
        strokePaint.alpha = (a * 255).toInt().coerceIn(0, 255)
        strokePaint.strokeWidth = dp(4f)
        canvas.drawLine(-u * 0.02f + offX, ly - hh * 0.35f, u * 0.02f + offX, ly - hh * 0.35f, strokePaint)
    }

    private fun buildShadesLens(path: Path, lx: Float, ly: Float, u: Float, side: Float) {
        // Authored for the right lens; mirrored for the left one via `side`. Big enough to fully hide the eyes.
        fun x(v: Float) = lx + side * v * u
        fun y(v: Float) = ly + v * u
        path.reset()
        path.moveTo(x(-0.086f), y(-0.07f))
        path.quadTo(x(0.0f), y(-0.082f), x(0.1f), y(-0.08f))
        path.cubicTo(x(0.118f), y(-0.02f), x(0.098f), y(0.1f), x(0.014f), y(0.1f))
        path.cubicTo(x(-0.062f), y(0.1f), x(-0.098f), y(0.03f), x(-0.086f), y(-0.07f))
        path.close()
    }

    companion object {
        private const val EYE_SAMPLES = 28
        private const val MOUTH_SAMPLES = 36
        private val SIDES = floatArrayOf(-1f, 1f)

        private val PUPIL_COLOR = Color.rgb(24, 16, 44)
        private val BROW_COLOR = Color.rgb(236, 226, 255)
        private val LIP_COLOR = Color.rgb(246, 240, 255)
        private val MOUTH_TOP = Color.rgb(88, 28, 135)
        private val MOUTH_BOTTOM = Color.rgb(157, 23, 97)
        private val TONGUE_COLOR = Color.rgb(255, 111, 174)
        private val TONGUE_TIP = Color.rgb(255, 150, 196)
        private val BLUSH_COLOR = Color.rgb(255, 79, 160)
        private val HEART_TOP = Color.rgb(255, 128, 205)
        private val HEART_BOTTOM = Color.rgb(236, 38, 132)
        private val STAR_CORE = Color.rgb(255, 232, 140)
        private val STAR_EDGE = Color.rgb(255, 176, 46)
        private val STAR_GLOW = Color.rgb(255, 200, 80)
        private val SHADES_TOP = Color.rgb(46, 42, 120)
        private val SHADES_BOTTOM = Color.rgb(10, 12, 34)
        private val SHADES_RIM_LIGHT = Color.rgb(125, 211, 252)
        private val SHADES_RIM_DARK = Color.rgb(99, 102, 241)
        private val TEAR_TOP = Color.argb(170, 186, 240, 255)
        private val TEAR_BOTTOM = Color.argb(255, 56, 189, 248)
        private val FLUSH_COLOR = Color.rgb(255, 64, 110)
        private val TEETH_SHADE = Color.rgb(214, 204, 240)
        private val TEETH_LINE = Color.rgb(150, 132, 200)
        private val NERD_FRAME = Color.rgb(237, 233, 254)
        private val NERD_FRAME_SHADOW = Color.rgb(46, 30, 90)
    }
}

/** Reusable vector shapes, built straight into a caller-owned [Path] in px (no scaling of unit paths — keeps them crisp on every renderer). */
internal object AvatarShapes {

    fun heart(path: Path, x: Float, y: Float, s: Float) {
        path.reset()
        path.moveTo(x, y + s * 0.92f)
        path.cubicTo(x - s * 0.5f, y + s * 0.56f, x - s * 1.08f, y + s * 0.12f, x - s * 1.02f, y - s * 0.34f)
        path.cubicTo(x - s * 0.96f, y - s * 0.86f, x - s * 0.3f, y - s * 1.02f, x, y - s * 0.56f)
        path.cubicTo(x + s * 0.3f, y - s * 1.02f, x + s * 0.96f, y - s * 0.86f, x + s * 1.02f, y - s * 0.34f)
        path.cubicTo(x + s * 1.08f, y + s * 0.12f, x + s * 0.5f, y + s * 0.56f, x, y + s * 0.92f)
        path.close()
    }

    /** Four-point concave sparkle ✦. [pinch] 0 = very thin rays, 0.5 = chunky. */
    fun sparkle(path: Path, x: Float, y: Float, s: Float, pinch: Float = 0.18f) {
        val p = s * pinch
        path.reset()
        path.moveTo(x, y - s)
        path.quadTo(x + p, y - p, x + s, y)
        path.quadTo(x + p, y + p, x, y + s)
        path.quadTo(x - p, y + p, x - s, y)
        path.quadTo(x - p, y - p, x, y - s)
        path.close()
    }

    fun drop(path: Path, x: Float, y: Float, s: Float) {
        path.reset()
        path.moveTo(x, y - s * 1.1f)
        path.cubicTo(x + s * 0.22f, y - s * 0.62f, x + s * 0.62f, y - s * 0.2f, x + s * 0.62f, y + s * 0.24f)
        path.cubicTo(x + s * 0.62f, y + s * 0.62f, x + s * 0.34f, y + s * 0.86f, x, y + s * 0.86f)
        path.cubicTo(x - s * 0.34f, y + s * 0.86f, x - s * 0.62f, y + s * 0.62f, x - s * 0.62f, y + s * 0.24f)
        path.cubicTo(x - s * 0.62f, y - s * 0.2f, x - s * 0.22f, y - s * 0.62f, x, y - s * 1.1f)
        path.close()
    }
}
