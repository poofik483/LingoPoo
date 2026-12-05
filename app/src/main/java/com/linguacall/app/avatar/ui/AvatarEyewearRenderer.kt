package com.linguacall.app.avatar.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import com.linguacall.app.avatar.model.AvatarEyewear
import com.linguacall.app.avatar.model.AvatarItemCatalog as K
import com.linguacall.app.avatar.model.AvatarItemStyle
import com.linguacall.app.avatar.model.AvatarSlot
import com.linguacall.app.avatar.ui.AvatarPose.Companion as P
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Glasses of every kind — a separate slot from accessories so they can be
 * combined with hats/ears/crowns.
 *
 * All styles share one pipeline: they follow the eyes (not rigidly the head),
 * pop in when put on, hide while the COOL expression's sunglasses are on,
 * catch a light glint now and then (and on cue from expressions), and have a
 * tinted lens you can still see the eyes through. Each style then adds its
 * own touch. Everyday frames are superellipse lenses in real materials
 * (gold/silver wire, gunmetal, black or tortoise acetate, crystal, rimless)
 * with hinges, nose pads and proper bridges — the teacher's half-moons even
 * have a swinging reading chain. Fun ones: heart lenses beat when blushing,
 * star frames twinkle, dark aviators show a mirror gradient, the visor runs a
 * scanning light that speeds up with the voice, and the monocle dangles on a
 * swinging chain — and pops out of the eye when the avatar is surprised.
 *
 * Canvas contract: translated to the avatar center and rotated by the tilt.
 */
internal class AvatarEyewearRenderer(private val density: Float) {

    private fun dp(v: Float) = v * density

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val lens = Path()
    private val band = Path()

    private var equipStart = Long.MIN_VALUE / 2
    private var glintStart = Long.MIN_VALUE / 2
    private var nextGlintAt = 0L

    private var chainAngle = 0f
    private var chainVel = 0f
    private var lastTilt = 0f
    private var lastTiltVel = 0f

    fun onEyewearChanged(now: Long) {
        equipStart = now
        glintStart = now + 380
        chainAngle = 25f
        chainVel = 0f
    }

    fun onExpression(expression: CallAvatarView.Expression, now: Long) {
        when (expression) {
            CallAvatarView.Expression.CURIOUS, CallAvatarView.Expression.THINKING, CallAvatarView.Expression.SMIRK -> glintStart = now + 200
            CallAvatarView.Expression.SURPRISED, CallAvatarView.Expression.EXCITED, CallAvatarView.Expression.HAPPY -> chainVel += 220f
            else -> Unit
        }
    }

    fun step(dtMs: Float, now: Long, pose: AvatarPose) {
        val dt = (dtMs / 1000f).coerceIn(0.001f, 0.05f)
        val tilt = pose[P.TILT]
        val tiltVel = (tilt - lastTilt) / dt
        val tiltAcc = ((tiltVel - lastTiltVel) / dt).coerceIn(-6000f, 6000f)
        lastTilt = tilt
        lastTiltVel = tiltVel
        val acc = -42f * chainAngle - 2.6f * chainVel - tiltAcc * 0.18f
        chainVel += acc * dt
        chainAngle = (chainAngle + chainVel * dt).coerceIn(-60f, 60f)
        if (now >= nextGlintAt) {
            if (nextGlintAt != 0L) glintStart = now
            nextGlintAt = now + Random.nextLong(5000, 9000)
        }
    }

    private fun equip(now: Long) = Ease.outBack(((now - equipStart) / 420f).coerceIn(0f, 1f), 2.2f)
    private fun equipAlpha(now: Long) = ((now - equipStart) / 160f).coerceIn(0f, 1f)
    private fun a255(v: Float) = (v.coerceIn(0f, 1f) * 255).toInt()

    /** [AvatarPose.EYE_ROUND] of the resting face (set by the view each frame). */
    var restEyeRound = 0f

    /** Style of the worn glasses (color zones: frame, lenses, chain). */
    var itemStyle: AvatarItemStyle = AvatarItemStyle.DEFAULT
    private val zones = ZoneColors()
    private fun k(c: Int, zone: String): Int = zones.k(c, zone)

    fun draw(
        canvas: Canvas, style: AvatarEyewear, pose: AvatarPose, u: Float, coreR: Float, now: Long,
        amplitude: Float, eyeOffX: Float, eyeOffY: Float, takenOff: Float = 0f
    ) {
        if (style == AvatarEyewear.NONE) return
        zones.bind(AvatarSlot.EYEWEAR, style.name, itemStyle)
        val off = takenOff.coerceIn(0f, 1f)
        val a = equipAlpha(now) * (1f - pose[P.SHADES].coerceIn(0f, 1f)) * (1f - off)
        if (a <= 0.01f) return
        val e = equip(now)
        val ox = (pose[P.LOOK_X] * u + eyeOffX) * 0.8f
        // taken off: lifted up and away from the face while fading
        val oy = (pose[P.LOOK_Y] * u + eyeOffY) * 0.8f + pose[P.FACE_Y] * u - (1f - e) * u * 0.08f - off * u * 0.12f
        val lx = u * 0.112f
        val ly = oy + u * 0.004f
        var glint = pose[P.GLINT]
        if (glint <= 0f) {
            val g = (now - glintStart) / 560f
            if (g in 0f..1f) glint = g
        }
        val grow = 0.75f + 0.25f * e

        frameFor(style)?.let { drawEveryday(canvas, style, it, u, coreR, now, ox, oy, grow, a, glint); return }

        when (style) {
            AvatarEyewear.MONOCLE -> { drawMonocle(canvas, pose, u, coreR, ox, ly, grow, a, glint); return }
            else -> Unit
        }

        val spec = specFor(style)
        // temples first so the frames sit over them
        stroke.shader = null
        stroke.color = k(spec.frameB, K.MAIN)
        stroke.alpha = a255(a * 0.85f)
        stroke.strokeWidth = dp(2.6f)
        for (side in SIDES) {
            canvas.drawLine(side * (lx + spec.halfWidth * u * grow) + ox, ly - u * spec.templeY, side * coreR * 0.97f, -u * 0.05f, stroke)
        }

        val love = max(pose[P.BLUSH], max(pose[P.HEART], pose[P.GLOW_PINK])).coerceIn(0f, 1f)
        for (side in SIDES) {
            val cx = side * lx + ox
            buildLens(lens, style, cx, ly, u * grow, side, now, love)

            // tint — you can still see the eyes through it
            fill.shader = LinearGradient(cx, ly - u * 0.1f, cx, ly + u * 0.1f, k(spec.tintTop, K.ACCENT), k(spec.tintBottom, K.ACCENT), Shader.TileMode.CLAMP)
            fill.alpha = a255(a)
            canvas.drawPath(lens, fill)
            fill.shader = null

            if (style == AvatarEyewear.SHADES) {
                // mirror reflection band
                band.reset()
                band.moveTo(cx - u * 0.12f, ly - u * 0.02f)
                band.lineTo(cx + u * 0.12f, ly - u * 0.06f)
                band.lineTo(cx + u * 0.12f, ly - u * 0.02f)
                band.lineTo(cx - u * 0.12f, ly + u * 0.02f)
                band.close()
                band.op(lens, Path.Op.INTERSECT)
                fill.shader = LinearGradient(cx - u * 0.1f, ly, cx + u * 0.1f, ly, k(MIRROR_A, K.ACCENT), k(MIRROR_B, K.ACCENT), Shader.TileMode.CLAMP)
                fill.alpha = a255(a * 0.55f)
                canvas.drawPath(band, fill)
                fill.shader = null
            }

            // static glare
            band.reset()
            band.moveTo(cx - u * 0.02f, ly - u * 0.12f)
            band.lineTo(cx + u * 0.02f, ly - u * 0.12f)
            band.lineTo(cx - u * 0.08f, ly + u * 0.12f)
            band.lineTo(cx - u * 0.12f, ly + u * 0.12f)
            band.close()
            band.op(lens, Path.Op.INTERSECT)
            fill.color = Color.WHITE
            fill.alpha = a255(a * 0.14f)
            canvas.drawPath(band, fill)

            if (glint > 0f && glint < 1f) {
                val gx = cx + Ease.lerp(-0.17f, 0.17f, Ease.smooth(glint)) * u
                band.reset()
                band.moveTo(gx, ly - u * 0.12f)
                band.lineTo(gx + u * 0.04f, ly - u * 0.12f)
                band.lineTo(gx - u * 0.03f, ly + u * 0.12f)
                band.lineTo(gx - u * 0.07f, ly + u * 0.12f)
                band.close()
                band.op(lens, Path.Op.INTERSECT)
                fill.color = Color.WHITE
                fill.alpha = a255(a * 0.6f * sin(glint * PI.toFloat()))
                canvas.drawPath(band, fill)
            }

            stroke.shader = null
            stroke.color = k(spec.glow, K.MAIN)
            stroke.alpha = a255(a * 0.22f)
            stroke.strokeWidth = dp(7f)
            canvas.drawPath(lens, stroke)
            stroke.shader = LinearGradient(cx - u * 0.1f, ly - u * 0.1f, cx + u * 0.1f, ly + u * 0.1f, k(spec.frameA, K.MAIN), k(spec.frameB, K.MAIN), Shader.TileMode.CLAMP)
            stroke.alpha = a255(a)
            stroke.strokeWidth = dp(spec.frameWidth)
            canvas.drawPath(lens, stroke)
            stroke.shader = null

            when (style) {
                AvatarEyewear.STAR -> {
                    val k = ((now / 700f) + (if (side > 0) 0.5f else 0f)) % 1f
                    val tipAngle = Math.toRadians((-90.0 + 72.0 * ((now / 700).toInt() % 5)))
                    val r = u * 0.138f * grow
                    sparkle(canvas, cx + cos(tipAngle).toFloat() * r, ly + sin(tipAngle).toFloat() * r, u * 0.024f * sin(k * PI.toFloat()), k(GOLD_LIGHT, K.MAIN), a)
                }
                else -> Unit
            }
        }

        // bridge
        stroke.shader = null
        stroke.color = k(spec.frameA, K.MAIN)
        stroke.alpha = a255(a)
        stroke.strokeWidth = dp(2.8f)
        val inner = lx - spec.halfWidth * u * grow
        band.reset()
        band.moveTo(-inner + ox - dp(1f), ly - u * spec.bridgeY)
        band.quadTo(ox, ly - u * (spec.bridgeY + 0.022f), inner + ox + dp(1f), ly - u * spec.bridgeY)
        canvas.drawPath(band, stroke)
        if (style == AvatarEyewear.SHADES) {
            band.reset()
            band.moveTo(-inner + ox - dp(2f), ly - u * 0.07f)
            band.lineTo(inner + ox + dp(2f), ly - u * 0.07f)
            canvas.drawPath(band, stroke)
        }
    }

    internal class Spec(
        val tintTop: Int, val tintBottom: Int, val frameA: Int, val frameB: Int, val glow: Int,
        val frameWidth: Float, val halfWidth: Float, val bridgeY: Float, val templeY: Float
    )

    private fun specFor(style: AvatarEyewear): Spec = when (style) {
        AvatarEyewear.ROUND -> SPEC_ROUND
        AvatarEyewear.HEART -> SPEC_HEART
        AvatarEyewear.STAR -> SPEC_STAR
        AvatarEyewear.SHADES -> SPEC_SHADES
        else -> SPEC_ROUND
    }

    private fun buildLens(path: Path, style: AvatarEyewear, cx: Float, cy: Float, u: Float, side: Float, now: Long, love: Float) {
        path.reset()
        when (style) {
            AvatarEyewear.ROUND -> path.addCircle(cx, cy, u * 0.098f, Path.Direction.CW)
            AvatarEyewear.HEART -> {
                val beat = 1f + 0.09f * love * max(0f, sin(now / 150f))
                AvatarShapes.heart(path, cx, cy + u * 0.012f, u * 0.102f * beat)
            }
            AvatarEyewear.STAR -> {
                val rot = Math.toRadians((-90.0 + 5.0 * sin(now / 900.0)))
                val outer = u * 0.138f
                val innerR = outer * 0.58f
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) outer else innerR
                    val ang = rot + i * PI / 5.0
                    val x = cx + cos(ang).toFloat() * r
                    val y = cy + u * 0.01f + sin(ang).toFloat() * r
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
            }
            AvatarEyewear.SHADES -> {
                fun x(v: Float) = cx + side * v * u
                fun y(v: Float) = cy + v * u
                path.moveTo(x(-0.086f), y(-0.07f))
                path.quadTo(x(0.0f), y(-0.082f), x(0.1f), y(-0.08f))
                path.cubicTo(x(0.118f), y(-0.02f), x(0.098f), y(0.1f), x(0.014f), y(0.1f))
                path.cubicTo(x(-0.062f), y(0.1f), x(-0.098f), y(0.03f), x(-0.086f), y(-0.07f))
                path.close()
            }
            else -> Unit
        }
    }

    // ============================================================ everyday glasses

    private enum class Material { GOLD_WIRE, SILVER_WIRE, GUNMETAL, ROSE_WIRE, BLACK, CRYSTAL, RIMLESS }
    private enum class Bridge { KEYHOLE, STRAIGHT, THIN_ARC }

    /** Geometry + material of one everyday frame. Sizes are fractions of maxDim. */
    private class Frame(
        val halfW: Float, val halfH: Float, val nTop: Float, val nBottom: Float,
        val material: Material, val width: Float, val bridge: Bridge,
        val lensX: Float = 0.112f, val offsetY: Float = 0.004f,
        val pads: Boolean = false, val flatTop: Boolean = false, val browBar: Boolean = false
    )

    private fun frameFor(style: AvatarEyewear): Frame? = when (style) {
        AvatarEyewear.ROUND_WIRE -> Frame(0.088f, 0.088f, 2f, 2f, Material.GOLD_WIRE, 1.9f, Bridge.KEYHOLE, pads = true)
        AvatarEyewear.RECTANGLE -> Frame(0.1f, 0.068f, 5f, 5f, Material.GUNMETAL, 2.3f, Bridge.THIN_ARC, offsetY = 0.012f, pads = true)
        AvatarEyewear.BIG_ROUND -> Frame(0.123f, 0.12f, 2.1f, 2.1f, Material.ROSE_WIRE, 2.4f, Bridge.THIN_ARC, lensX = 0.13f, pads = true)
        AvatarEyewear.SMALL_OVAL -> Frame(0.068f, 0.052f, 2f, 2f, Material.SILVER_WIRE, 1.8f, Bridge.THIN_ARC, lensX = 0.106f, offsetY = 0.024f, pads = true)
        AvatarEyewear.HALF_MOON -> Frame(0.084f, 0.062f, 2f, 2f, Material.GOLD_WIRE, 1.9f, Bridge.STRAIGHT, offsetY = 0.056f, pads = true, flatTop = true)
        AvatarEyewear.RIMLESS -> Frame(0.094f, 0.074f, 3f, 3f, Material.RIMLESS, 1.4f, Bridge.THIN_ARC, pads = true)
        AvatarEyewear.BROWLINE -> Frame(0.093f, 0.08f, 4f, 2.6f, Material.SILVER_WIRE, 1.6f, Bridge.STRAIGHT, pads = true, browBar = true)
        else -> null
    }

    private val polyX = FloatArray(LENS_SAMPLES + 1)
    private val polyY = FloatArray(LENS_SAMPLES + 1)

    /** Superellipse lens (separate exponents above/below the middle), optional flat top (half-moon) and upswept outer corner (cat-eye). */
    private fun buildEverydayLens(path: Path, f: Frame, cx: Float, cy: Float, u: Float, side: Float) {
        val a = f.halfW * u
        val b = f.halfH * u
        path.reset()
        for (k in 0..LENS_SAMPLES) {
            val th = 2.0 * PI * k / LENS_SAMPLES
            val c = cos(th).toFloat()
            val s = sin(th).toFloat()
            val n = if (s < 0f) f.nTop else f.nBottom
            var x = a * kotlin.math.sign(c) * kotlin.math.abs(c).pow(2f / n)
            var y = b * kotlin.math.sign(s) * kotlin.math.abs(s).pow(2f / n)
            if (f.flatTop && y < -b * 0.06f) y = -b * 0.06f
            polyX[k] = cx + x
            polyY[k] = cy + y
            if (k == 0) path.moveTo(polyX[k], polyY[k]) else path.lineTo(polyX[k], polyY[k])
        }
        path.close()
    }

    private fun drawEveryday(canvas: Canvas, style: AvatarEyewear, f: Frame, u: Float, coreR: Float, now: Long, ox: Float, oy: Float, grow: Float, a: Float, glint: Float) {
        val gu = u * grow
        val lx = f.lensX * u
        val ly = oy + f.offsetY * u
        val top = if (f.flatTop) ly - f.halfH * gu * 0.06f else ly - f.halfH * gu * 0.35f

        // temples + hinges
        for (side in SIDES) {
            val tx = side * (lx + f.halfW * gu * 0.97f) + ox
            materialStroke(f.material, dp(if (f.material == Material.BLACK) 3f else 1.8f), a * 0.9f, tx, top, side * coreR, -u * 0.05f)
            canvas.drawLine(tx, top, side * coreR * 0.97f, -u * 0.05f, stroke)
            fill.shader = null
            fill.color = hingeColor(f.material)
            fill.alpha = a255(a)
            canvas.drawRoundRect(tx - dp(2.4f), top - dp(1.8f), tx + dp(2.4f), top + dp(1.8f), dp(1f), dp(1f), fill)
        }

        for (side in SIDES) {
            val cx = side * lx + ox
            buildEverydayLens(lens, f, cx, ly, gu, side)

            // clear glass: barely there, just a glare and the occasional glint
            fill.shader = null
            fill.color = Color.WHITE
            fill.alpha = a255(a * 0.07f)
            canvas.drawPath(lens, fill)
            band.reset()
            band.moveTo(cx - u * 0.01f, ly - u * 0.14f)
            band.lineTo(cx + u * 0.03f, ly - u * 0.14f)
            band.lineTo(cx - u * 0.07f, ly + u * 0.14f)
            band.lineTo(cx - u * 0.11f, ly + u * 0.14f)
            band.close()
            band.op(lens, Path.Op.INTERSECT)
            fill.alpha = a255(a * 0.1f)
            canvas.drawPath(band, fill)
            if (glint > 0f && glint < 1f) {
                val gx = cx + Ease.lerp(-0.18f, 0.18f, Ease.smooth(glint)) * u
                band.reset()
                band.moveTo(gx, ly - u * 0.14f)
                band.lineTo(gx + u * 0.035f, ly - u * 0.14f)
                band.lineTo(gx - u * 0.035f, ly + u * 0.14f)
                band.lineTo(gx - u * 0.07f, ly + u * 0.14f)
                band.close()
                band.op(lens, Path.Op.INTERSECT)
                fill.alpha = a255(a * 0.5f * sin(glint * PI.toFloat()))
                canvas.drawPath(band, fill)
            }

            drawRim(canvas, lens, f.material, dp(f.width), a, cx, ly, f.halfW * gu)
            if (f.browBar) {
                band.reset()
                var started = false
                for (k in 0..LENS_SAMPLES) {
                    if (polyY[k] <= ly - f.halfH * gu * 0.2f) {
                        if (!started) { band.moveTo(polyX[k], polyY[k]); started = true } else band.lineTo(polyX[k], polyY[k])
                    }
                }
                stroke.shader = null
                stroke.color = k(BLACK_RIM_LIGHT, K.TRIM)
                stroke.alpha = a255(a * 0.4f)
                stroke.strokeWidth = dp(8.4f)
                canvas.drawPath(band, stroke)
                stroke.color = k(BLACK_FRAME, K.TRIM)
                stroke.alpha = a255(a)
                stroke.strokeWidth = dp(6.2f)
                canvas.drawPath(band, stroke)
                stroke.color = k(BLACK_SHEEN, K.TRIM)
                stroke.alpha = a255(a * 0.7f)
                stroke.strokeWidth = dp(1.2f)
                canvas.drawPath(band, stroke)
            }
            if (f.pads) {
                val px = cx - side * f.halfW * gu * 0.62f
                val py = ly + f.halfH * gu * (if (f.flatTop) 0.25f else 0.45f)
                fill.shader = null
                fill.color = Color.WHITE
                fill.alpha = a255(a * 0.3f)
                canvas.drawOval(px - dp(1.8f), py - dp(2.8f), px + dp(1.8f), py + dp(2.8f), fill)
                stroke.shader = null
                stroke.color = k(SILVER_DARK, K.MAIN)
                stroke.alpha = a255(a * 0.6f)
                stroke.strokeWidth = dp(1f)
                canvas.drawOval(px - dp(1.8f), py - dp(2.8f), px + dp(1.8f), py + dp(2.8f), stroke)
            }
        }

        // bridge
        val inner = lx - f.halfW * gu
        val by = if (f.flatTop) top else ly - f.halfH * gu * 0.45f
        band.reset()
        when (f.bridge) {
            Bridge.KEYHOLE -> {
                band.moveTo(-inner + ox - dp(1f), by + dp(2f))
                band.cubicTo(-inner * 0.4f + ox, by - u * 0.03f, inner * 0.4f + ox, by - u * 0.03f, inner + ox + dp(1f), by + dp(2f))
            }
            Bridge.STRAIGHT -> {
                band.moveTo(-inner + ox - dp(1f), by)
                band.quadTo(ox, by - u * 0.008f, inner + ox + dp(1f), by)
            }
            Bridge.THIN_ARC -> {
                band.moveTo(-inner + ox - dp(1f), by)
                band.quadTo(ox, by - u * 0.022f, inner + ox + dp(1f), by)
            }
        }
        val bridgeWidth = when (f.material) {
            Material.BLACK, Material.CRYSTAL -> dp(f.width * 0.9f)
            else -> dp(1.8f)
        }
        drawRim(canvas, band, if (f.material == Material.RIMLESS) Material.GOLD_WIRE else f.material, bridgeWidth, a, 0f, by, inner)

        if (style == AvatarEyewear.HALF_MOON) drawReadingChain(canvas, u, coreR, lx + f.halfW * gu * 0.97f, top, ox, a)
    }

    /** Frame rim in a given material: metal wire, black or tortoise acetate, crystal plastic, or just the lens edge (rimless). */
    private fun drawRim(canvas: Canvas, path: Path, m: Material, w: Float, a: Float, cx: Float, cy: Float, r: Float) {
        stroke.shader = null
        when (m) {
            Material.GOLD_WIRE, Material.SILVER_WIRE, Material.GUNMETAL, Material.ROSE_WIRE -> {
                val (light, dark) = when (m) {
                    Material.GOLD_WIRE -> k(GOLD_LIGHT, K.MAIN) to k(GOLD_DARK, K.MAIN)
                    Material.SILVER_WIRE -> k(SILVER_LIGHT, K.MAIN) to k(SILVER_DARK, K.MAIN)
                    Material.ROSE_WIRE -> k(ROSE_LIGHT, K.MAIN) to k(ROSE_DARK, K.MAIN)
                    else -> k(GUN_LIGHT, K.MAIN) to k(GUN_DARK, K.MAIN)
                }
                stroke.color = Color.BLACK
                stroke.alpha = a255(a * 0.35f)
                stroke.strokeWidth = w + dp(1.2f)
                canvas.drawPath(path, stroke)
                stroke.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r, light, dark, Shader.TileMode.CLAMP)
                stroke.alpha = a255(a)
                stroke.strokeWidth = w
                canvas.drawPath(path, stroke)
                stroke.shader = null
            }
            Material.BLACK -> {
                // solid acetate: a hairline of rim light so it separates from the dark face, then the body
                stroke.color = k(BLACK_RIM_LIGHT, K.MAIN)
                stroke.alpha = a255(a * 0.55f)
                stroke.strokeWidth = w + dp(1.3f)
                canvas.drawPath(path, stroke)
                stroke.shader = LinearGradient(cx, cy - r, cx, cy + r, k(BLACK_TOP, K.MAIN), k(BLACK_FRAME, K.MAIN), Shader.TileMode.CLAMP)
                stroke.alpha = a255(a)
                stroke.strokeWidth = w
                canvas.drawPath(path, stroke)
                stroke.shader = null
                stroke.color = Color.WHITE
                stroke.alpha = a255(a * 0.14f)
                stroke.strokeWidth = dp(1f)
                canvas.drawPath(path, stroke)
            }
            Material.CRYSTAL -> {
                stroke.color = k(CRYSTAL_EDGE, K.MAIN)
                stroke.alpha = a255(a * 0.25f)
                stroke.strokeWidth = w + dp(2f)
                canvas.drawPath(path, stroke)
                stroke.color = Color.WHITE
                stroke.alpha = a255(a * 0.3f)
                stroke.strokeWidth = w
                canvas.drawPath(path, stroke)
                stroke.alpha = a255(a * 0.8f)
                stroke.strokeWidth = dp(1.2f)
                canvas.drawPath(path, stroke)
            }
            Material.RIMLESS -> {
                stroke.color = Color.WHITE
                stroke.alpha = a255(a * 0.5f)
                stroke.strokeWidth = w
                canvas.drawPath(path, stroke)
            }
        }
    }

    private fun materialStroke(m: Material, w: Float, a: Float, x0: Float, y0: Float, x1: Float, y1: Float) {
        stroke.shader = null
        stroke.strokeWidth = w
        stroke.color = when (m) {
            Material.GOLD_WIRE -> k(GOLD_DARK, K.MAIN)
            Material.SILVER_WIRE, Material.RIMLESS -> k(SILVER_DARK, K.MAIN)
            Material.GUNMETAL -> k(GUN_DARK, K.MAIN)
            Material.ROSE_WIRE -> k(ROSE_DARK, K.MAIN)
            Material.BLACK -> k(BLACK_TEMPLE, K.MAIN)
            Material.CRYSTAL -> k(CRYSTAL_EDGE, K.MAIN)
        }
        stroke.alpha = a255(a)
    }

    private fun hingeColor(m: Material) = when (m) {
        Material.BLACK, Material.CRYSTAL -> k(SILVER_LIGHT, K.MAIN)
        Material.GOLD_WIRE, Material.RIMLESS -> k(GOLD_LIGHT, K.MAIN)
        Material.ROSE_WIRE -> k(ROSE_LIGHT, K.MAIN)
        else -> k(SILVER_LIGHT, K.MAIN)
    }

    /** A reading-glasses cord hanging from the temples and swinging with the head. */
    private fun drawReadingChain(canvas: Canvas, u: Float, coreR: Float, halfSpan: Float, top: Float, ox: Float, a: Float) {
        val swing = sin(Math.toRadians(chainAngle.toDouble())).toFloat() * u * 0.05f
        for (side in SIDES) {
            val ax = side * halfSpan + ox
            val ay = top
            val ex = side * coreR * 0.98f
            val ey = coreR * 0.62f
            val cx = side * (coreR * 1.05f) + swing
            val cy = ay + u * 0.16f
            for (i in 0..18) {
                val t = i / 18f
                val bx = (1 - t) * (1 - t) * ax + 2 * t * (1 - t) * cx + t * t * ex
                val by = (1 - t) * (1 - t) * ay + 2 * t * (1 - t) * cy + t * t * ey
                fill.shader = null
                fill.color = if (i % 2 == 0) k(GOLD_LIGHT, K.TRIM) else k(GOLD_DARK, K.TRIM)
                fill.alpha = a255(a * (1f - 0.5f * t))
                canvas.drawCircle(bx, by, dp(1.3f), fill)
            }
        }
    }

    private fun drawMonocle(canvas: Canvas, pose: AvatarPose, u: Float, coreR: Float, ox: Float, ly: Float, grow: Float, a: Float, glint: Float) {
        // pops out of the eye when surprised and dangles on its chain
        // only an expression's surprise pops it — not a resting face that already has round eyes
        val pop = Ease.smooth(((pose[P.EYE_ROUND] - restEyeRound) / (1f - restEyeRound).coerceAtLeast(0.001f)).coerceIn(0f, 1f))
        val r = u * 0.098f * grow
        val cx = u * 0.112f + ox + pop * u * 0.03f
        val cy = ly + pop * u * 0.1f

        // chain from the rim down to the side of the head, swinging
        val ax = cx + r * 0.6f
        val ay = cy + r * 0.8f
        val endX = coreR * 0.92f
        val endY = u * 0.14f
        val sag = u * (0.08f + 0.02f * pop)
        val swing = sin(Math.toRadians(chainAngle.toDouble())).toFloat() * u * 0.06f
        val ctrlX = (ax + endX) / 2f + swing
        val ctrlY = max(ay, endY) + sag
        fill.shader = null
        for (i in 0..14) {
            val t = i / 14f
            val bx = (1 - t) * (1 - t) * ax + 2 * t * (1 - t) * ctrlX + t * t * endX
            val by = (1 - t) * (1 - t) * ay + 2 * t * (1 - t) * ctrlY + t * t * endY
            fill.color = if (i % 2 == 0) k(GOLD_LIGHT, K.TRIM) else k(GOLD_DARK, K.TRIM)
            fill.alpha = a255(a)
            canvas.drawCircle(bx, by, dp(1.5f), fill)
        }

        lens.reset()
        lens.addCircle(cx, cy, r, Path.Direction.CW)
        fill.shader = RadialGradient(cx - r * 0.3f, cy - r * 0.3f, r * 1.3f, intArrayOf(k(Color.argb(46, 255, 250, 230), K.ACCENT), k(Color.argb(14, 255, 220, 150), K.ACCENT)), null, Shader.TileMode.CLAMP)
        fill.alpha = a255(a)
        canvas.drawPath(lens, fill)
        fill.shader = null
        if (glint > 0f && glint < 1f) {
            val gx = cx + Ease.lerp(-1.7f, 1.7f, Ease.smooth(glint)) * r
            band.reset()
            band.moveTo(gx, cy - r * 1.2f)
            band.lineTo(gx + r * 0.42f, cy - r * 1.2f)
            band.lineTo(gx - r * 0.3f, cy + r * 1.2f)
            band.lineTo(gx - r * 0.72f, cy + r * 1.2f)
            band.close()
            band.op(lens, Path.Op.INTERSECT)
            fill.color = Color.WHITE
            fill.alpha = a255(a * 0.6f * sin(glint * PI.toFloat()))
            canvas.drawPath(band, fill)
        }
        stroke.shader = null
        stroke.color = k(GOLD_DARK, K.MAIN)
        stroke.alpha = a255(a * 0.35f)
        stroke.strokeWidth = dp(7f)
        canvas.drawPath(lens, stroke)
        stroke.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r, k(GOLD_LIGHT, K.MAIN), k(GOLD_DARK, K.MAIN), Shader.TileMode.CLAMP)
        stroke.alpha = a255(a)
        stroke.strokeWidth = dp(3.4f)
        canvas.drawPath(lens, stroke)
        stroke.shader = null
        stroke.color = Color.WHITE
        stroke.alpha = a255(a * 0.6f)
        stroke.strokeWidth = dp(1.6f)
        val hr = r * 0.8f
        canvas.drawArc(cx - hr, cy - hr, cx + hr, cy + hr, 205f, 50f, false, stroke)
    }

    private fun sparkle(canvas: Canvas, x: Float, y: Float, size: Float, color: Int, alpha: Float) {
        if (size < dp(0.8f) || alpha <= 0.01f) return
        fill.shader = RadialGradient(x, y, size * 1.8f, intArrayOf(ColorUtils.setAlphaComponent(color, a255(alpha * 0.5f)), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        fill.alpha = 255
        canvas.drawCircle(x, y, size * 1.8f, fill)
        fill.shader = null
        AvatarShapes.sparkle(band, x, y, size)
        fill.color = color
        fill.alpha = a255(alpha)
        canvas.drawPath(band, fill)
    }

    internal companion object {
        val SIDES = floatArrayOf(-1f, 1f)
        val GOLD_LIGHT = Color.rgb(255, 226, 140)
        val GOLD_DARK = Color.rgb(214, 150, 40)
        val MIRROR_A = Color.rgb(244, 114, 182)
        val MIRROR_B = Color.rgb(34, 211, 238)
        const val LENS_SAMPLES = 48
        val SILVER_LIGHT = Color.rgb(241, 245, 249)
        val SILVER_DARK = Color.rgb(148, 163, 184)
        val GUN_LIGHT = Color.rgb(165, 180, 200)
        val GUN_DARK = Color.rgb(71, 85, 105)
        val BLACK_FRAME = Color.rgb(15, 12, 24)
        val BLACK_TOP = Color.rgb(62, 54, 88)
        val ROSE_LIGHT = Color.rgb(252, 214, 200)
        val ROSE_DARK = Color.rgb(190, 118, 96)
        val BLACK_TEMPLE = Color.rgb(34, 29, 52)
        val BLACK_RIM_LIGHT = Color.rgb(184, 169, 240)
        val BLACK_SHEEN = Color.rgb(122, 111, 181)
        val CRYSTAL_EDGE = Color.rgb(196, 181, 253)

        val SPEC_ROUND = Spec(
            Color.argb(34, 200, 230, 255), Color.argb(12, 160, 140, 255),
            Color.rgb(196, 181, 253), Color.rgb(34, 211, 238), Color.rgb(196, 181, 253),
            3.2f, 0.098f, 0.028f, 0.02f
        )
        val SPEC_HEART = Spec(
            Color.argb(95, 255, 140, 200), Color.argb(70, 236, 72, 153),
            Color.rgb(255, 170, 215), Color.rgb(236, 72, 153), Color.rgb(244, 114, 182),
            3.2f, 0.104f, 0.045f, 0.03f
        )
        val SPEC_STAR = Spec(
            Color.argb(80, 255, 230, 140), Color.argb(45, 255, 190, 60),
            Color.rgb(255, 232, 150), Color.rgb(230, 160, 30), Color.rgb(255, 204, 92),
            3.2f, 0.12f, 0.03f, 0.03f
        )
        val SPEC_SHADES = Spec(
            Color.argb(215, 40, 30, 80), Color.argb(225, 12, 10, 30),
            Color.rgb(255, 226, 140), Color.rgb(214, 150, 40), Color.rgb(255, 204, 92),
            2f, 0.1f, 0.06f, 0.07f
        )
    }
}
