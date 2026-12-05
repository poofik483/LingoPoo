package com.linguacall.app.avatar.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import com.linguacall.app.avatar.model.AvatarAccessory
import com.linguacall.app.avatar.model.AvatarItemCatalog as K
import com.linguacall.app.avatar.model.AvatarItemStyle
import com.linguacall.app.avatar.model.AvatarSlot
import com.linguacall.app.avatar.ui.AvatarPose.Companion as P
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Red / demonic horn variants. All of them grow from behind the head (their
 * bases disappear into the core), heat up with anger ([P.GLOW_RED]: magma
 * cracks glow, embers rise, flames flare), tilt out when sad and stand up
 * when surprised.
 *
 * Canvas: translated to the avatar center and rotated by the head tilt.
 */
internal class AvatarHornRenderer(density: Float) : AccessoryPainter(density) {

    private val flameLean = Spring(60f, 7f, 30f)
    private val shapeTmp = Path()
    private var sleep = 0f

    fun step(m: AccessoryMotion, pose: AvatarPose) {
        // flames trail behind head turns and hops
        flameLean.step(m.dt, -m.tiltAcc * 0.05f, 0f)
        sleep = m.sleep
    }

    /** Style of the worn horns (color zones). */
    var itemStyle: AvatarItemStyle = AvatarItemStyle.DEFAULT

    fun drawBehind(canvas: Canvas, style: AvatarAccessory, pose: AvatarPose, u: Float, coreR: Float, now: Long, amplitude: Float) {
        zones.bind(AvatarSlot.HEAD, style.name, itemStyle)
        when (style) {
            AvatarAccessory.DEVIL_HORNS -> drawDevil(canvas, pose, u, coreR, now)
            AvatarAccessory.DEMON_HORNS -> drawDemon(canvas, pose, u, coreR, now, amplitude)
            AvatarAccessory.RAM_HORNS -> drawRam(canvas, pose, u, coreR, now)
            AvatarAccessory.FLAME_HORNS -> drawFlame(canvas, pose, u, coreR, now, amplitude)
            else -> Unit
        }
    }

    private fun heat(pose: AvatarPose) = pose[P.GLOW_RED].coerceIn(0f, 1f)

    // ============================================================== devil

    /** 😈 Short glossy red horns with a claw-like inward hook. */
    private fun drawDevil(canvas: Canvas, pose: AvatarPose, u: Float, coreR: Float, now: Long) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val ears = pose[P.EARS]
        val droop = max(0f, -ears)
        val perk = max(0f, ears)
        val hot = heat(pose)
        for (side in SIDES) {
            canvas.save()
            canvas.rotate(side * (30f + droop * 22f - perk * 6f))
            canvas.translate(0f, -coreR * 0.86f)
            val g = e * (1f + 0.1f * perk)
            canvas.scale(side * g, g)

            cubicLine(-u * 0.004f, u * 0.03f, 0f, -u * 0.06f, u * 0.062f, -u * 0.1f, u * 0.036f, -u * 0.172f, 22)
            taperOutline(path, u * 0.108f, u * 0.004f, pow = 0.85f, bulge = 0.06f)
            glow(canvas, u * 0.025f, -u * 0.08f, u * 0.12f, k(DEVIL_GLOW, K.ACCENT), (0.3f + 0.5f * hot) * ea)
            fill.shader = LinearGradient(0f, u * 0.01f, u * 0.04f, -u * 0.172f, intArrayOf(k(DEVIL_DARK, K.MAIN), k(DEVIL_MID, K.MAIN), k(DEVIL_TIP, K.MAIN)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            fill.alpha = a255(ea)
            canvas.drawPath(path, fill)
            fill.shader = null

            // shade the outer flank, light the inner one — reads as a round, glossy cone
            centerStroke(path2, 0.05f, 0.85f, 0.62f, u * 0.108f, u * 0.004f, 0.85f, 0.06f)
            stroke.shader = null
            stroke.color = k(DEVIL_SHADE, K.MAIN)
            stroke.alpha = a255(ea * 0.55f)
            stroke.strokeWidth = u * 0.02f
            canvas.drawPath(path2, stroke)
            centerStroke(path2, 0.12f, 0.78f, -0.45f, u * 0.108f, u * 0.004f, 0.85f, 0.06f)
            stroke.color = Color.WHITE
            stroke.alpha = a255(ea * 0.6f)
            stroke.strokeWidth = dp(2f)
            canvas.drawPath(path2, stroke)
            glow(canvas, lineX[lineN], lineY[lineN], u * 0.035f, k(DEVIL_TIP, K.MAIN), (0.4f + 0.6f * hot) * ea)
            canvas.restore()
        }
    }

    // ============================================================== demon

    /** Big swept-back horns: obsidian at the root, crimson to the tip, ridged, with magma cracks that glow hotter with anger. */
    private fun drawDemon(canvas: Canvas, pose: AvatarPose, u: Float, coreR: Float, now: Long, amplitude: Float) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val ears = pose[P.EARS]
        val droop = max(0f, -ears)
        val perk = max(0f, ears)
        val hot = heat(pose)
        val pulse = 0.5f + 0.5f * sin(now / 420f)
        val r = coreR
        for (side in SIDES) {
            canvas.save()
            canvas.scale(side, 1f)
            // rigid horns: pivot at the root instead of bending
            canvas.rotate(droop * 14f - perk * 5f + amplitude * 1.5f * sin(now / 90f), r * 0.74f, -r * 0.46f)
            canvas.scale(e, e, r * 0.74f, -r * 0.46f)

            cubicLine(r * 0.72f, -r * 0.44f, r * 1.3f, -r * 0.62f, r * 1.44f, -r * 1.2f, r * 1.04f, -r * 1.56f, 36)
            val w0 = u * 0.112f
            val w1 = u * 0.005f
            taperOutline(path, w0, w1, pow = 0.8f, bulge = 0.1f)

            glow(canvas, r * 1.2f, -r * 1.0f, u * 0.13f, k(DEMON_GLOW, K.ACCENT), (0.15f + 0.4f * hot) * ea)
            fill.shader = LinearGradient(r * 0.9f, -r * 0.5f, r * 1.05f, -r * 1.66f, intArrayOf(k(DEMON_BASE, K.MAIN), k(DEMON_MID, K.MAIN), k(DEMON_TIP, K.MAIN)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            fill.alpha = a255(ea)
            canvas.drawPath(path, fill)
            fill.shader = null

            // ridges: dark groove + lit bevel right above it
            var k = (lineN * 0.14f).toInt()
            while (k < lineN * 0.8f) {
                val s = k / lineN.toFloat()
                val hw = taperWidth(s, w0, w1, 0.8f, 0.1f, false) * 0.5f
                val nx = -sin(lineA[k]) * hw
                val ny = cos(lineA[k]) * hw
                val bx = cos(lineA[k]) * hw * 0.22f
                val by = sin(lineA[k]) * hw * 0.22f
                path2.reset()
                path2.moveTo(lineX[k] + nx * 0.92f, lineY[k] + ny * 0.92f)
                path2.quadTo(lineX[k] + bx, lineY[k] + by, lineX[k] - nx * 0.92f, lineY[k] - ny * 0.92f)
                stroke.shader = null
                stroke.color = k(DEMON_GROOVE, K.MAIN)
                stroke.alpha = a255(ea * 0.5f)
                stroke.strokeWidth = dp(2f) * (1f - s * 0.6f)
                canvas.drawPath(path2, stroke)
                k += 4 + (k / 10)
            }

            // lit inner edge
            centerStroke(path2, 0.08f, 0.92f, -0.55f, w0, w1, 0.8f, 0.1f)
            stroke.color = k(DEMON_EDGE, K.MAIN)
            stroke.alpha = a255(ea * 0.5f)
            stroke.strokeWidth = dp(2.2f)
            canvas.drawPath(path2, stroke)

            // magma crack zig-zagging along the horn
            val magma = ((0.06f + 0.08f * pulse) * (1f - hot) + hot).coerceIn(0f, 1f) * ea
            path2.reset()
            var first = true
            var i = (lineN * 0.1f).toInt()
            while (i <= lineN * 0.72f) {
                val s = i / lineN.toFloat()
                val hw = taperWidth(s, w0, w1, 0.8f, 0.1f, false) * 0.5f
                val zig = 0.2f * sin(s * 26f) - 0.08f
                val x = lineX[i] - sin(lineA[i]) * hw * zig
                val y = lineY[i] + cos(lineA[i]) * hw * zig
                if (first) { path2.moveTo(x, y); first = false } else path2.lineTo(x, y)
                i += 1
            }
            stroke.color = k(MAGMA_GLOW, K.ACCENT)
            stroke.alpha = a255(magma * 0.45f)
            stroke.strokeWidth = dp(4f)
            canvas.drawPath(path2, stroke)
            stroke.color = k(MAGMA, K.ACCENT)
            stroke.alpha = a255(magma)
            stroke.strokeWidth = dp(1.3f)
            canvas.drawPath(path2, stroke)
            stroke.color = k(MAGMA_CORE, K.ACCENT)
            stroke.alpha = a255(magma * hot)
            stroke.strokeWidth = dp(0.8f)
            canvas.drawPath(path2, stroke)

            glow(canvas, lineX[lineN], lineY[lineN], u * 0.05f, k(MAGMA, K.ACCENT), (0.35f + 0.65f * hot) * ea)

            // embers drifting up off the horn when angry
            if (hot > 0.05f) {
                for (n in 0 until 4) {
                    val period = 900f + n * 170f
                    val ph = ((now + n * 260L + (if (side > 0) 400L else 0L)) % period.toLong()) / period
                    val src = (lineN * (0.35f + 0.15f * n)).toInt().coerceAtMost(lineN)
                    val x = lineX[src] + sin(ph * 7f + n) * u * 0.012f
                    val y = lineY[src] - ph * u * 0.16f
                    val a = hot * ea * (1f - ph) * min(1f, ph * 6f)
                    glow(canvas, x, y, dp(7f), k(MAGMA, K.ACCENT), a)
                    fill.shader = null
                    fill.color = k(MAGMA_CORE, K.ACCENT)
                    fill.alpha = a255(a)
                    canvas.drawCircle(x, y, dp(1.6f) * (1f - ph * 0.5f), fill)
                }
            }
            canvas.restore()
        }
    }

    // ================================================================ ram

    /** Heavy spiral ram horns curling beside the head, dark burgundy with dense growth ridges. */
    private fun drawRam(canvas: Canvas, pose: AvatarPose, u: Float, coreR: Float, now: Long) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val ears = pose[P.EARS]
        val droop = max(0f, -ears)
        val perk = max(0f, ears)
        val hot = heat(pose)
        val r = coreR
        for (side in SIDES) {
            canvas.save()
            canvas.scale(side, 1f)
            canvas.rotate(droop * 10f - perk * 4f, r * 0.7f, -r * 0.55f)
            canvas.scale(e, e, r * 0.7f, -r * 0.55f)

            val cx = r * 1.14f
            val cy = -r * 0.08f
            // from the root (up-left of the spiral center) around clockwise, curling in to a point beside the cheek
            spiralLine(cx, cy, (-108f).toRad(), (284f).toRad(), r * 0.56f, r * 0.11f, 44)
            // root: ease the first stretch of the coil into the head so it grows out of it
            val rootX = r * 0.66f
            val rootY = -r * 0.5f
            for (k in 0..8) {
                val f = 1f - Ease.smooth(k / 8f)
                lineX[k] += (rootX - lineX[k]) * f * 0.9f
                lineY[k] += (rootY - lineY[k]) * f * 0.9f
            }
            recomputeAngles()
            val w0 = u * 0.102f
            val w1 = u * 0.016f
            taperOutline(path, w0, w1, pow = 0.8f)

            glow(canvas, cx, cy, u * 0.14f, k(DEVIL_GLOW, K.MAIN), (0.08f + 0.35f * hot) * ea)
            fill.shader = RadialGradient(cx, cy, r * 0.75f, intArrayOf(k(RAM_TIP, K.MAIN), k(RAM_MID, K.MAIN), k(RAM_BASE, K.MAIN)), floatArrayOf(0.15f, 0.55f, 1f), Shader.TileMode.CLAMP)
            fill.alpha = a255(ea)
            canvas.drawPath(path, fill)
            fill.shader = null

            // growth ridges across the horn
            stroke.shader = null
            for (k in 3 until lineN - 2 step 3) {
                val s = k / lineN.toFloat()
                val hw = taperWidth(s, w0, w1, 0.8f, 0f, false) * 0.5f
                val nx = -sin(lineA[k]) * hw
                val ny = cos(lineA[k]) * hw
                val bx = cos(lineA[k]) * hw * 0.25f
                val by = sin(lineA[k]) * hw * 0.25f
                path2.reset()
                path2.moveTo(lineX[k] + nx * 0.9f, lineY[k] + ny * 0.9f)
                path2.quadTo(lineX[k] - bx, lineY[k] - by, lineX[k] - nx * 0.9f, lineY[k] - ny * 0.9f)
                stroke.color = k(RAM_GROOVE, K.MAIN)
                stroke.alpha = a255(ea * 0.55f)
                stroke.strokeWidth = dp(1.6f) * (1f - 0.5f * s)
                canvas.drawPath(path2, stroke)
            }
            // outer rim light + inner shadow of the coil
            centerStroke(path2, 0.1f, 0.95f, 0.8f, w0, w1, 0.8f)
            stroke.color = k(RAM_EDGE, K.MAIN)
            stroke.alpha = a255(ea * 0.3f)
            stroke.strokeWidth = dp(1.4f)
            canvas.drawPath(path2, stroke)
            centerStroke(path2, 0.04f, 0.95f, -0.78f, w0, w1, 0.8f)
            stroke.color = k(RAM_GROOVE, K.MAIN)
            stroke.alpha = a255(ea * 0.7f)
            stroke.strokeWidth = dp(2.4f)
            canvas.drawPath(path2, stroke)
            canvas.restore()
        }
    }

    // ============================================================== flame

    /** Ringed crimson horns with a living flame on each tip: flares with the voice and anger, gutters when sad or sleepy, trails behind head turns. */
    private fun drawFlame(canvas: Canvas, pose: AvatarPose, u: Float, coreR: Float, now: Long, amplitude: Float) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val ears = pose[P.EARS]
        val droop = max(0f, -ears)
        val perk = max(0f, ears)
        val hot = heat(pose)
        val tilt = pose[P.TILT]
        for ((i, side) in SIDES.withIndex()) {
            val baseAngle = side * (30f + droop * 16f - perk * 5f)
            canvas.save()
            canvas.rotate(baseAngle)
            canvas.translate(0f, -coreR * 0.86f)
            canvas.scale(side * e, e)

            cubicLine(0f, u * 0.03f, 0f, -u * 0.05f, u * 0.022f, -u * 0.105f, u * 0.02f, -u * 0.152f, 22)
            val w0 = u * 0.092f
            val w1 = u * 0.026f
            taperOutline(path, w0, w1, pow = 0.85f)
            fill.shader = LinearGradient(0f, u * 0.02f, 0f, -u * 0.152f, intArrayOf(k(FLAME_HORN_DARK, K.MAIN), k(FLAME_HORN_MID, K.MAIN), k(FLAME_HORN_LIGHT, K.MAIN)), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
            fill.alpha = a255(ea)
            canvas.drawPath(path, fill)
            fill.shader = null
            // soot-dark rings
            for (s in floatArrayOf(0.3f, 0.5f, 0.68f)) {
                val k = (s * lineN).toInt()
                val hw = taperWidth(s, w0, w1, 0.85f, 0f, false) * 0.5f
                val nx = -sin(lineA[k]) * hw
                val ny = cos(lineA[k]) * hw
                path2.reset()
                path2.moveTo(lineX[k] + nx * 0.95f, lineY[k] + ny * 0.95f)
                path2.quadTo(lineX[k] + cos(lineA[k]) * hw * 0.3f, lineY[k] + sin(lineA[k]) * hw * 0.3f, lineX[k] - nx * 0.95f, lineY[k] - ny * 0.95f)
                stroke.shader = null
                stroke.color = k(FLAME_HORN_RING, K.MAIN)
                stroke.alpha = a255(ea * 0.7f)
                stroke.strokeWidth = dp(2.4f)
                canvas.drawPath(path2, stroke)
            }
            centerStroke(path2, 0.1f, 0.9f, -0.5f, w0, w1, 0.85f)
            stroke.color = Color.WHITE
            stroke.alpha = a255(ea * 0.4f)
            stroke.strokeWidth = dp(1.6f)
            canvas.drawPath(path2, stroke)

            // flame, drawn upright in screen space whatever the head/horn angle
            val tx = lineX[lineN]
            val ty = lineY[lineN] + u * 0.004f
            canvas.save()
            canvas.translate(tx, ty)
            canvas.scale(side, 1f) // undo the mirror so the flicker isn't symmetric
            canvas.rotate(-(baseAngle + tilt) + flameLean.x)
            val size = (0.8f + 0.35f * amplitude + 0.55f * hot + 0.2f * perk) * (1f - 0.6f * droop) * (1f - 0.7f * pose[P.OPEN_L].let { 0f })
            drawFlameShape(canvas, u * 0.072f * size, now, i, ea)
            canvas.restore()
            canvas.restore()
        }
    }

    private fun drawFlameShape(canvas: Canvas, h: Float, now: Long, seed: Int, alpha: Float) {
        if (h < dp(2f)) return
        val t = now + seed * 377L
        glow(canvas, 0f, -h * 0.6f, h * 2.4f, k(FLAME_OUTER, K.ACCENT), alpha * 0.9f)
        for (layer in 0..2) {
            val scale = floatArrayOf(1f, 0.7f, 0.42f)[layer]
            val color = intArrayOf(k(FLAME_OUTER, K.ACCENT), k(FLAME_MID, K.ACCENT), k(FLAME_CORE, K.ACCENT))[layer]
            val flick = 1f + 0.16f * sin(t / (70f + layer * 13f)) + 0.09f * sin(t / 37f + layer)
            val hh = h * scale * flick
            val ww = h * 0.42f * scale * (1f + 0.08f * sin(t / 55f + layer * 2f))
            val sway = h * 0.18f * sin(t / 120f + layer * 0.7f) * scale
            val baseY = h * 0.1f * (1f - scale)
            shapeTmp.reset()
            shapeTmp.moveTo(0f, baseY + ww * 0.9f)
            shapeTmp.cubicTo(-ww * 1.25f, baseY + ww * 0.8f, -ww * 0.9f, baseY - hh * 0.45f, sway, baseY - hh * 1.35f)
            shapeTmp.cubicTo(ww * 0.25f + sway * 0.4f, baseY - hh * 0.8f, ww * 1.35f, baseY - hh * 0.3f, ww * 0.9f, baseY + ww * 0.3f)
            shapeTmp.quadTo(ww * 0.6f, baseY + ww * 1f, 0f, baseY + ww * 0.9f)
            shapeTmp.close()
            fill.shader = null
            fill.color = color
            fill.alpha = a255(alpha * (if (layer == 0) 0.92f else 1f))
            canvas.drawPath(shapeTmp, fill)
        }
        // sparks
        for (n in 0 until 3) {
            val period = 700L + n * 160L
            val ph = ((t + n * 230L) % period) / period.toFloat()
            val x = sin(ph * 6f + n * 2f) * h * 0.35f
            val y = -h * 1.1f - ph * h * 1.8f
            fill.color = k(FLAME_CORE, K.ACCENT)
            fill.alpha = a255(alpha * (1f - ph) * min(1f, ph * 5f))
            canvas.drawCircle(x, y, dp(1.4f) * (1f - ph * 0.6f), fill)
        }
    }

    private fun Float.toRad() = (this * PI / 180.0).toFloat()

    internal companion object {
        val DEVIL_DARK = Color.rgb(96, 6, 26)
        val DEVIL_MID = Color.rgb(220, 30, 52)
        val DEVIL_TIP = Color.rgb(255, 112, 96)
        val DEVIL_SHADE = Color.rgb(90, 0, 24)
        val DEVIL_GLOW = Color.rgb(255, 40, 70)

        val DEMON_BASE = Color.rgb(22, 8, 16)
        val DEMON_MID = Color.rgb(112, 12, 32)
        val DEMON_TIP = Color.rgb(232, 48, 50)
        val DEMON_GROOVE = Color.rgb(12, 2, 8)
        val DEMON_EDGE = Color.rgb(255, 110, 110)
        val DEMON_GLOW = Color.rgb(220, 20, 50)
        val MAGMA = Color.rgb(255, 122, 36)
        val MAGMA_GLOW = Color.rgb(255, 60, 20)
        val MAGMA_CORE = Color.rgb(255, 230, 150)

        val RAM_BASE = Color.rgb(58, 14, 28)
        val RAM_MID = Color.rgb(132, 36, 50)
        val RAM_TIP = Color.rgb(200, 96, 90)
        val RAM_GROOVE = Color.rgb(34, 6, 16)
        val RAM_EDGE = Color.rgb(255, 150, 140)

        val FLAME_HORN_DARK = Color.rgb(70, 6, 20)
        val FLAME_HORN_MID = Color.rgb(190, 26, 44)
        val FLAME_HORN_LIGHT = Color.rgb(240, 80, 60)
        val FLAME_HORN_RING = Color.rgb(40, 4, 12)
        val FLAME_OUTER = Color.rgb(255, 70, 40)
        val FLAME_MID = Color.rgb(255, 156, 40)
        val FLAME_CORE = Color.rgb(255, 238, 160)
    }
}
