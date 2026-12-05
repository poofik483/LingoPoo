package com.linguacall.app.avatar.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import com.linguacall.app.avatar.model.AvatarAccessory
import com.linguacall.app.avatar.model.AvatarItemCatalog as K
import com.linguacall.app.avatar.model.AvatarItemSpec
import com.linguacall.app.avatar.model.AvatarItemStyle
import com.linguacall.app.avatar.model.AvatarSlot
import com.linguacall.app.avatar.ui.AvatarPose.Companion as P
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/**
 * More hats: a knit hat with a pompom and a snowflake, a tilted beret with heart pins and a ribbon, a crooked
 * witch hat with a moon and a dangling star, and a baseball cap with floppy bunny ears. Colors and parts come
 * from the worn [AvatarItemStyle] (see [com.linguacall.app.avatar.model.AvatarItemCatalog]).
 *
 * Motion: the pompom bounces and lags, the ribbon tails and the star charm swing, the witch hat's tip sways
 * behind head tilts, the bunny ears flop on hops and droop when sad; everything squashes a little on landing.
 *
 * Drawn in front of the face and the hair (hats sit on the hairstyle).
 */
internal class AvatarCapRenderer(density: Float) : AccessoryPainter(density) {

    var style: AvatarItemStyle = AvatarItemStyle.DEFAULT

    private val wobble = Spring(110f, 6.5f, 22f)
    private val squash = Spring(160f, 8f, 0.25f)
    private val pompom = Spring(70f, 4f, 40f)
    private val pompomBounce = Spring(220f, 7f, 0.4f)
    private val tails = arrayOf(Spring(40f, 2.6f, 60f), Spring(40f, 2.6f, 60f))
    private val tip = Spring(60f, 4f, 30f)
    private val charm = Spring(45f, 2.4f, 60f)
    private val ears = arrayOf(Spring(55f, 3.6f, 60f), Spring(55f, 3.6f, 60f))

    private var now = 0L
    private var amp = 0f
    private var joy = 0f
    private var droop = 0f

    private var specFor: AvatarAccessory? = null
    private var spec = AvatarItemSpec.EMPTY
    private var colorsFor: AvatarItemStyle? = null
    private var colors = IntArray(3)

    private val shade = Path()
    private val clip = Path()
    private val body = Path()

    override fun onEquip(now: Long) {
        super.onEquip(now)
        wobble.reset(8f)
        pompom.reset(-20f)
        tails[0].reset(30f); tails[1].reset(20f)
        tip.reset(-14f)
        charm.reset(35f)
        ears[0].reset(-40f); ears[1].reset(40f)
    }

    fun onExpression(expression: CallAvatarView.Expression) {
        val flip = if (Random.nextBoolean()) 1f else -1f
        when (expression) {
            CallAvatarView.Expression.HAPPY, CallAvatarView.Expression.LAUGHING, CallAvatarView.Expression.EXCITED,
            CallAvatarView.Expression.HOLD_LAUGH, CallAvatarView.Expression.LOVE, CallAvatarView.Expression.GIGGLE -> {
                wobble.kick(flip * 70f); squash.kick(-1.4f); pompomBounce.kick(-3f); pompom.kick(flip * 160f)
                tails[0].kick(flip * 180f); tails[1].kick(flip * 150f); tip.kick(flip * 90f); charm.kick(flip * 200f)
                ears[0].kick(-240f); ears[1].kick(240f)
            }
            CallAvatarView.Expression.SURPRISED -> {
                squash.kick(-2f); pompomBounce.kick(-4f); tip.kick(flip * 120f); ears[0].kick(-300f); ears[1].kick(300f)
            }
            CallAvatarView.Expression.ANGRY, CallAvatarView.Expression.FLUSTERED, CallAvatarView.Expression.ANNOYED -> {
                wobble.kick(flip * 130f); pompom.kick(flip * 220f)
            }
            else -> Unit
        }
    }

    fun step(m: AccessoryMotion, pose: AvatarPose) {
        now = m.now
        amp = m.amplitude
        droop = max(0f, -pose[P.EARS])
        joy = max(0f, pose[P.EARS])
        wobble.step(m.dt, -m.tiltAcc * 0.05f - m.bodyAcc * 4f)
        squash.step(m.dt, m.bodyAcc * 0.5f)
        pompom.step(m.dt, -m.tiltAcc * 0.1f, target = 2f * sin(now / 1700f))
        pompomBounce.step(m.dt, m.bodyAcc * 1.2f)
        for (i in 0..1) {
            tails[i].step(m.dt, -m.tiltAcc * 0.12f + m.bodyAcc * 14f, target = 3f * sin(now / 1400f + i * 1.3f))
            // floppy ears hang outwards; sadness lets them droop in, joy flings them out
            ears[i].step(m.dt, -m.tiltAcc * 0.1f + SIDES[i] * m.bodyAcc * 24f, target = SIDES[i] * (droop * 12f - joy * 14f))
        }
        tip.step(m.dt, -m.tiltAcc * 0.08f, target = 2.5f * sin(now / 2100f))
        charm.step(m.dt, -m.tiltAcc * 0.14f + m.bodyAcc * 20f)
    }

    fun drawFront(canvas: Canvas, accessory: AvatarAccessory, pose: AvatarPose, u: Float, r: Float) {
        if (specFor != accessory) {
            specFor = accessory
            spec = K.spec(AvatarSlot.HEAD, accessory.name)
            colorsFor = null
        }
        if (colorsFor !== style) {
            colorsFor = style
            colors = spec.resolve(style)
            if (colors.size < 3) colors = IntArray(3) { colors.getOrElse(it) { Color.WHITE } }
        }
        when (accessory) {
            AvatarAccessory.WINTER_HAT -> winterHat(canvas, u, r)
            AvatarAccessory.BERET -> beret(canvas, u, r)
            AvatarAccessory.WITCH_HAT -> witchHat(canvas, u, r)
            AvatarAccessory.BUNNY_CAP -> bunnyCap(canvas, u, r)
            else -> Unit
        }
    }

    private fun a(ea: Float, k: Float = 1f) = a255(ea * k)

    /** Soft shadow the hat casts on the head (clipped to the head circle). */
    private fun contactShadow(canvas: Canvas, shape: Path, r: Float, dy: Float, alpha: Float) {
        clip.reset()
        clip.addCircle(0f, 0f, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        shade.set(shape)
        shade.offset(0f, dy)
        fill.shader = null
        fill.color = Color.BLACK
        fill.alpha = a255(alpha)
        canvas.drawPath(shade, fill)
        canvas.restore()
    }

    private fun outline(canvas: Canvas, p: Path, c: Int, ea: Float, k: Float = 0.45f) {
        stroke.shader = null
        stroke.color = Tone.darken(c, 0.5f)
        stroke.alpha = a(ea, k)
        stroke.strokeWidth = dp(1.3f)
        canvas.drawPath(p, stroke)
    }

    // ============================================================ pompom hat

    private fun winterHat(canvas: Canvas, u: Float, r: Float) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val knit = colors[0]
        val cuff = colors[1]
        val white = colors[2]
        canvas.save()
        canvas.translate(0f, -(1f - e) * u * 0.12f)
        canvas.rotate(3f + wobble.x * 0.4f, 0f, -r * 0.6f)
        canvas.scale(1f - squash.x * 0.25f, 1f + squash.x * 0.8f, 0f, -r * 0.5f)

        // a slouchy knit dome
        val shell = r * 1.06f
        val cornerY = -r * 0.5f
        val a0 = 180f + Math.toDegrees(kotlin.math.asin((-cornerY / shell).toDouble())).toFloat()
        val a1 = 540f - a0
        body.reset()
        for (k in 0..44) {
            val ang = Math.toRadians((a0 + (a1 - a0) * k / 44).toDouble())
            val up = max(0f, -sin(ang).toFloat())
            val rad = shell * (1f + 0.2f * up * up * up)
            val x = cos(ang).toFloat() * rad
            val y = sin(ang).toFloat() * rad
            if (k == 0) body.moveTo(x, y) else body.lineTo(x, y)
        }
        val cx = cos(Math.toRadians(a1.toDouble())).toFloat() * shell
        val bottomY = -r * 0.4f
        body.quadTo(cx, bottomY + r * 0.01f, cx * 0.84f, bottomY)
        body.quadTo(0f, bottomY + r * 0.1f, -cx * 0.84f, bottomY)
        body.quadTo(-cx, bottomY + r * 0.01f, -cx, cornerY)
        body.close()

        // pompom behind the crown's top edge
        if (style.shows(K.POMPOM)) {
            canvas.save()
            canvas.rotate(pompom.x, 0f, -r * 1.18f)
            val py = -r * (1.42f - pompomBounce.x * 0.3f)
            val pr = r * 0.27f
            fill.shader = RadialGradient(-pr * 0.3f, py - pr * 0.35f, pr * 1.4f, intArrayOf(Color.WHITE, white, Tone.darken(white, 0.2f)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            fill.alpha = a(ea)
            path.reset()
            for (k in 0 until 12) {
                val ang = k / 12f * 2f * PI.toFloat()
                val rr = pr * (if (k % 2 == 0) 1.0f else 0.84f)
                val x = cos(ang) * rr
                val y = py + sin(ang) * rr
                if (k == 0) path.moveTo(x, y) else path.quadTo(cos(ang - 0.26f) * pr * 1.08f, py + sin(ang - 0.26f) * pr * 1.08f, x, y)
            }
            path.quadTo(cos(-0.26f) * pr * 1.08f, py + sin(-0.26f) * pr * 1.08f, pr, py)
            path.close()
            canvas.drawPath(path, fill)
            fill.shader = null
            stroke.shader = null
            stroke.color = Tone.darken(white, 0.35f)
            stroke.alpha = a(ea, 0.35f)
            stroke.strokeWidth = dp(1.2f)
            for (k in 0 until 8) {
                val ang = k / 8f * 2f * PI.toFloat() + 0.3f
                canvas.drawLine(cos(ang) * pr * 0.3f, py + sin(ang) * pr * 0.3f, cos(ang) * pr * 0.7f, py + sin(ang) * pr * 0.7f, stroke)
            }
            canvas.restore()
        }

        contactShadow(canvas, body, r, r * 0.08f, ea * 0.28f)
        fill.shader = RadialGradient(-r * 0.35f, -r * 1.05f, r * 1.7f, intArrayOf(Tone.lighten(knit, 0.3f), knit, Tone.darken(knit, 0.28f)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a(ea)
        canvas.drawPath(body, fill)
        fill.shader = null

        // cable knit: pairs of little "v"s in columns
        canvas.save()
        canvas.clipPath(body)
        stroke.shader = null
        stroke.color = Tone.darken(knit, 0.3f)
        stroke.alpha = a(ea, 0.22f)
        stroke.strokeWidth = dp(1.3f)
        for (col in -4..4) {
            val bx = col * r * 0.22f
            var yy = -r * 1.2f
            while (yy < bottomY) {
                val xx = bx * (0.75f + 0.25f * ((yy + r * 1.2f) / (r * 0.8f)).coerceIn(0f, 1f))
                canvas.drawLine(xx - r * 0.05f, yy, xx, yy + r * 0.05f, stroke)
                canvas.drawLine(xx, yy + r * 0.05f, xx + r * 0.05f, yy, stroke)
                yy += r * 0.09f
            }
        }
        canvas.restore()

        // ribbed cuff
        if (style.shows(K.TRIM)) {
            val foldY = -r * 0.72f
            shade.reset()
            shade.moveTo(-r * 1.4f, foldY)
            shade.quadTo(0f, foldY + r * 0.16f, r * 1.4f, foldY)
            shade.lineTo(r * 1.4f, r * 0.2f)
            shade.lineTo(-r * 1.4f, r * 0.2f)
            shade.close()
            shade.op(body, Path.Op.INTERSECT)
            fill.shader = LinearGradient(0f, foldY, 0f, bottomY + r * 0.06f, intArrayOf(Tone.lighten(cuff, 0.25f), cuff, Tone.darken(cuff, 0.2f)), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
            fill.alpha = a(ea)
            canvas.drawPath(shade, fill)
            fill.shader = null
            canvas.save()
            canvas.clipPath(shade)
            stroke.color = Tone.darken(cuff, 0.3f)
            stroke.alpha = a(ea, 0.35f)
            stroke.strokeWidth = dp(1.4f)
            var xx = -r * 1.1f
            while (xx < r * 1.1f) {
                val t = (xx + r * 1.4f) / (r * 2.8f)
                val top = foldY + 4f * t * (1f - t) * r * 0.08f
                canvas.drawLine(xx, top + dp(2f), xx * 1.01f, bottomY + r * 0.1f, stroke)
                xx += r * 0.08f
            }
            canvas.restore()
            path2.reset()
            path2.moveTo(-r * 1.1f, foldY - dp(1f))
            path2.quadTo(0f, foldY + r * 0.16f - dp(1f), r * 1.1f, foldY - dp(1f))
            canvas.save()
            canvas.clipPath(body)
            stroke.color = Tone.darken(knit, 0.5f)
            stroke.alpha = a(ea, 0.28f)
            stroke.strokeWidth = dp(3f)
            canvas.drawPath(path2, stroke)
            canvas.restore()
        }
        outline(canvas, body, knit, ea, 0.35f)

        // snowflake on the front
        if (style.shows(K.BADGE)) {
            val sx = 0f
            val sy = -r * 0.98f
            val s = r * 0.16f
            glow(canvas, sx, sy, s * 1.8f, white, ea * 0.4f)
            stroke.color = white
            stroke.alpha = a(ea)
            stroke.strokeWidth = dp(2f)
            for (k in 0 until 6) {
                val ang = k * PI.toFloat() / 3f - PI.toFloat() / 2f
                val dx = cos(ang)
                val dy = sin(ang)
                canvas.drawLine(sx, sy, sx + dx * s, sy + dy * s, stroke)
                for (b in floatArrayOf(-1f, 1f)) {
                    val ba = ang + b * 0.7f
                    canvas.drawLine(sx + dx * s * 0.55f, sy + dy * s * 0.55f, sx + dx * s * 0.55f + cos(ba) * s * 0.32f, sy + dy * s * 0.55f + sin(ba) * s * 0.32f, stroke)
                }
            }
        }
        canvas.restore()
    }

    // ================================================================= beret

    private fun beret(canvas: Canvas, u: Float, r: Float) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val felt = colors[0]
        val ribbon = colors[1]
        val pin = colors[2]
        canvas.save()
        canvas.translate(0f, -(1f - e) * u * 0.12f)
        canvas.rotate(7f + wobble.x * 0.5f, 0f, -r * 0.7f)
        canvas.scale(1f - squash.x * 0.2f, 1f + squash.x * 0.6f, 0f, -r * 0.7f)
        // the whole beret, ribbon and pins included, drawn a size down around the band that rests on the head
        canvas.scale(BERET_SCALE, BERET_SCALE, 0f, -r * 0.58f)

        // puffy disc leaning to the right, a snug band underneath
        body.reset()
        body.moveTo(-r * 0.78f, -r * 0.62f)
        body.cubicTo(-r * 1.28f, -r * 0.7f, -r * 1.3f, -r * 1.12f, -r * 0.8f, -r * 1.3f)
        body.cubicTo(-r * 0.3f, -r * 1.48f, r * 0.62f, -r * 1.44f, r * 1.08f, -r * 1.12f)
        body.cubicTo(r * 1.36f, -r * 0.92f, r * 1.2f, -r * 0.62f, r * 0.8f, -r * 0.58f)
        body.quadTo(0f, -r * 0.5f, -r * 0.78f, -r * 0.62f)
        body.close()
        contactShadow(canvas, body, r, r * 0.1f, ea * 0.32f)

        // stem on top
        fill.shader = null
        fill.color = Tone.darken(felt, 0.1f)
        fill.alpha = a(ea)
        canvas.drawRoundRect(-r * 0.05f, -r * 1.56f, r * 0.05f, -r * 1.36f, r * 0.04f, r * 0.04f, fill)

        fill.shader = RadialGradient(-r * 0.3f, -r * 1.3f, r * 1.8f, intArrayOf(Tone.lighten(felt, 0.25f), felt, Tone.darken(felt, 0.35f)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a(ea)
        canvas.drawPath(body, fill)
        fill.shader = null
        // soft sheen and the fold towards the band
        canvas.save()
        canvas.clipPath(body)
        stroke.shader = null
        stroke.color = Tone.lighten(felt, 0.35f)
        stroke.alpha = a(ea, 0.35f)
        stroke.strokeWidth = dp(2f)
        canvas.drawArc(-r * 0.9f, -r * 1.42f, r * 0.7f, -r * 0.9f, 200f, 90f, false, stroke)
        stroke.color = Tone.darken(felt, 0.5f)
        stroke.alpha = a(ea, 0.45f)
        stroke.strokeWidth = dp(2.6f)
        path.reset()
        path.moveTo(-r * 0.95f, -r * 0.8f)
        path.quadTo(0f, -r * 0.66f, r * 1.0f, -r * 0.76f)
        canvas.drawPath(path, stroke)
        // band
        fill.color = Tone.darken(felt, 0.25f)
        fill.alpha = a(ea)
        path.reset()
        path.moveTo(-r * 0.86f, -r * 0.72f)
        path.quadTo(0f, -r * 0.6f, r * 0.86f, -r * 0.7f)
        path.lineTo(r * 0.84f, -r * 0.56f)
        path.quadTo(0f, -r * 0.46f, -r * 0.84f, -r * 0.58f)
        path.close()
        canvas.drawPath(path, fill)
        canvas.restore()
        outline(canvas, body, felt, ea, 0.6f)

        // ribbon: a bow on the right with two tails hanging down past the head
        if (style.shows(K.BAND)) {
            val bx = r * 0.86f
            val by = -r * 0.66f
            for ((i, len) in floatArrayOf(0.82f, 0.62f).withIndex()) {
                canvas.save()
                canvas.rotate(tails[i].x + (if (i == 0) -6f else 8f), bx, by)
                val tw = r * 0.07f
                path.reset()
                path.moveTo(bx - tw, by)
                path.quadTo(bx - tw * 1.2f + r * 0.03f, by + r * len * 0.5f, bx - tw * 0.8f + r * 0.05f, by + r * len)
                path.lineTo(bx + r * 0.05f, by + r * len - r * 0.07f)
                path.lineTo(bx + tw * 1.2f + r * 0.05f, by + r * len)
                path.quadTo(bx + tw * 1.3f + r * 0.03f, by + r * len * 0.5f, bx + tw, by)
                path.close()
                fill.shader = LinearGradient(bx - tw, 0f, bx + tw, 0f, Tone.lighten(ribbon, 0.2f), Tone.darken(ribbon, 0.25f), Shader.TileMode.CLAMP)
                fill.alpha = a(ea)
                canvas.drawPath(path, fill)
                fill.shader = null
                outline(canvas, path, ribbon, ea, 0.4f)
                canvas.restore()
            }
            for (side in SIDES) {
                path.reset()
                path.moveTo(bx, by)
                path.cubicTo(bx + side * r * 0.1f, by - r * 0.16f, bx + side * r * 0.24f, by - r * 0.1f, bx + side * r * 0.2f, by + r * 0.02f)
                path.cubicTo(bx + side * r * 0.16f, by + r * 0.1f, bx + side * r * 0.06f, by + r * 0.06f, bx, by)
                path.close()
                fill.shader = LinearGradient(bx, by - r * 0.15f, bx, by + r * 0.1f, Tone.lighten(ribbon, 0.3f), Tone.darken(ribbon, 0.2f), Shader.TileMode.CLAMP)
                fill.alpha = a(ea)
                canvas.drawPath(path, fill)
                fill.shader = null
                outline(canvas, path, ribbon, ea, 0.4f)
            }
            fill.color = Tone.darken(ribbon, 0.15f)
            fill.alpha = a(ea)
            canvas.drawCircle(bx, by, r * 0.05f, fill)
        }

        // heart pins
        if (style.shows(K.DECOR)) {
            val beat = 1f + 0.08f * amp * sin(now / 80f)
            AvatarShapes.heart(path, r * 0.5f, -r * 1.0f, r * 0.1f * beat)
            glow(canvas, r * 0.5f, -r * 1.0f, r * 0.2f, pin, ea * 0.5f)
            fill.shader = LinearGradient(0f, -r * 1.1f, 0f, -r * 0.9f, Tone.lighten(pin, 0.35f), pin, Shader.TileMode.CLAMP)
            fill.alpha = a(ea)
            canvas.drawPath(path, fill)
            fill.shader = null
            fill.color = Color.WHITE
            fill.alpha = a(ea, 0.8f)
            canvas.drawCircle(r * 0.46f, -r * 1.04f, r * 0.018f, fill)
            AvatarShapes.heart(path, r * 0.08f, -r * 1.18f, r * 0.085f)
            stroke.shader = null
            stroke.color = Tone.lighten(Color.rgb(120, 200, 255), 0.1f)
            stroke.alpha = a(ea)
            stroke.strokeWidth = dp(1.8f)
            canvas.drawPath(path, stroke)
        }
        canvas.restore()
    }

    // ============================================================= witch hat

    private fun witchHat(canvas: Canvas, u: Float, r: Float) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val hat = colors[0]
        val band = colors[1]
        val gold = colors[2]
        canvas.save()
        canvas.translate(0f, -(1f - e) * u * 0.16f)
        canvas.rotate(-4f + wobble.x * 0.4f, 0f, -r * 0.7f)
        canvas.scale(1f - squash.x * 0.2f, 1f + squash.x * 0.7f, 0f, -r * 0.72f)

        val brimY = -r * 0.74f
        val brx = r * 1.52f
        val bry = r * 0.3f

        // back half of the brim
        path.reset()
        path.addOval(-brx, brimY - bry, brx, brimY + bry, Path.Direction.CW)
        contactShadow(canvas, path, r, r * 0.12f, ea * 0.4f)
        fill.shader = LinearGradient(0f, brimY - bry, 0f, brimY + bry, Tone.lighten(hat, 0.15f), Tone.darken(hat, 0.3f), Shader.TileMode.CLAMP)
        fill.alpha = a(ea)
        canvas.drawPath(path, fill)
        fill.shader = null
        outline(canvas, path, hat, ea, 0.55f)

        // crooked cone
        val tipX = r * 0.62f + tip.x * r * 0.012f
        val tipY = -r * 2.14f
        cubicLine(0f, brimY - r * 0.04f, 0f, -r * 1.55f, r * 0.12f, -r * 1.95f, tipX, tipY, 30)
        taperOutline(body, r * 1.46f, r * 0.05f, pow = 0.85f, bulge = 0.02f, roundTip = true)
        fill.shader = LinearGradient(-r * 0.7f, -r * 1.6f, r * 0.7f, brimY, intArrayOf(Tone.lighten(hat, 0.28f), hat, Tone.darken(hat, 0.35f)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a(ea)
        canvas.drawPath(body, fill)
        fill.shader = null
        canvas.save()
        canvas.clipPath(body)
        // wrinkles
        stroke.shader = null
        stroke.color = Tone.darken(hat, 0.5f)
        stroke.alpha = a(ea, 0.4f)
        stroke.strokeWidth = dp(1.6f)
        path2.reset()
        path2.moveTo(-r * 0.3f, -r * 1.5f)
        path2.quadTo(-r * 0.05f, -r * 1.46f, r * 0.2f, -r * 1.6f)
        canvas.drawPath(path2, stroke)
        path2.reset()
        path2.moveTo(r * 0.02f, -r * 1.86f)
        path2.quadTo(r * 0.2f, -r * 1.8f, r * 0.34f, -r * 1.92f)
        canvas.drawPath(path2, stroke)
        stroke.color = Tone.lighten(hat, 0.4f)
        stroke.alpha = a(ea, 0.3f)
        stroke.strokeWidth = dp(1.4f)
        path2.reset()
        path2.moveTo(-r * 0.52f, -r * 0.95f)
        path2.quadTo(-r * 0.36f, -r * 1.5f, -r * 0.06f, -r * 1.9f)
        canvas.drawPath(path2, stroke)
        // band around the base
        if (style.shows(K.BAND)) {
            fill.shader = LinearGradient(0f, -r * 1.02f, 0f, -r * 0.8f, Tone.lighten(band, 0.25f), Tone.darken(band, 0.2f), Shader.TileMode.CLAMP)
            fill.alpha = a(ea)
            path2.reset()
            path2.moveTo(-r * 0.9f, -r * 1.0f)
            path2.quadTo(0f, -r * 0.9f, r * 0.9f, -r * 1.02f)
            path2.lineTo(r * 0.9f, -r * 0.8f)
            path2.quadTo(0f, -r * 0.7f, -r * 0.9f, -r * 0.8f)
            path2.close()
            canvas.drawPath(path2, fill)
            fill.shader = null
        }
        canvas.restore()
        outline(canvas, body, hat, ea, 0.55f)

        // front half of the brim over the base of the cone
        path.reset()
        oval.set(-brx, brimY - bry, brx, brimY + bry)
        path.arcTo(oval, 0f, 180f, true)
        path.quadTo(0f, brimY + bry * 0.25f, brx, brimY)
        path.close()
        fill.shader = LinearGradient(0f, brimY, 0f, brimY + bry, Tone.darken(hat, 0.05f), Tone.darken(hat, 0.4f), Shader.TileMode.CLAMP)
        fill.alpha = a(ea)
        canvas.drawPath(path, fill)
        fill.shader = null
        stroke.shader = null
        stroke.color = Tone.lighten(hat, 0.35f)
        stroke.alpha = a(ea, 0.5f)
        stroke.strokeWidth = dp(1.4f)
        canvas.drawArc(-brx + dp(2f), brimY - bry + dp(2f), brx - dp(2f), brimY + bry - dp(2f), 15f, 150f, false, stroke)
        outline(canvas, path, hat, ea, 0.55f)

        if (style.shows(K.BAND)) {
            // bow on the band
            val bx = r * 0.5f
            val by = -r * 0.9f
            for (side in SIDES) {
                path.reset()
                path.moveTo(bx, by)
                path.cubicTo(bx + side * r * 0.1f, by - r * 0.18f, bx + side * r * 0.3f, by - r * 0.12f, bx + side * r * 0.24f, by + r * 0.02f)
                path.cubicTo(bx + side * r * 0.2f, by + r * 0.12f, bx + side * r * 0.06f, by + r * 0.08f, bx, by)
                path.close()
                fill.shader = LinearGradient(bx, by - r * 0.16f, bx, by + r * 0.1f, Tone.lighten(band, 0.3f), Tone.darken(band, 0.2f), Shader.TileMode.CLAMP)
                fill.alpha = a(ea)
                canvas.drawPath(path, fill)
                fill.shader = null
                outline(canvas, path, band, ea, 0.4f)
            }
            fill.color = Tone.darken(band, 0.1f)
            fill.alpha = a(ea)
            canvas.drawCircle(bx, by, r * 0.05f, fill)
        }

        if (style.shows(K.DECOR)) {
            // crescent moon pinned on the band
            val mx = -r * 0.24f
            val my = -r * 0.9f
            val mr = r * 0.12f
            path.reset()
            path.addCircle(mx, my, mr, Path.Direction.CW)
            path2.reset()
            path2.addCircle(mx + mr * 0.45f, my - mr * 0.25f, mr * 0.85f, Path.Direction.CW)
            path.op(path2, Path.Op.DIFFERENCE)
            glow(canvas, mx, my, mr * 2f, gold, ea * 0.5f)
            fill.shader = LinearGradient(mx, my - mr, mx, my + mr, Tone.lighten(gold, 0.4f), Tone.darken(gold, 0.15f), Shader.TileMode.CLAMP)
            fill.alpha = a(ea)
            canvas.drawPath(path, fill)
            fill.shader = null

            // a star dangling from the brim
            val hx = brx * 0.8f
            val hy = brimY + bry * 0.55f
            canvas.save()
            canvas.rotate(charm.x, hx, hy)
            val len = r * 0.42f
            stroke.color = Tone.lighten(gold, 0.3f)
            stroke.alpha = a(ea, 0.8f)
            stroke.strokeWidth = dp(1.1f)
            canvas.drawLine(hx, hy, hx, hy + len, stroke)
            val sy = hy + len + r * 0.1f
            val s = r * 0.12f
            glow(canvas, hx, sy, s * 2.4f, gold, ea * (0.5f + 0.2f * sin(now / 300f)))
            star(path, hx, sy, s)
            fill.shader = RadialGradient(hx - s * 0.3f, sy - s * 0.3f, s * 1.3f, Tone.lighten(gold, 0.5f), gold, Shader.TileMode.CLAMP)
            fill.alpha = a(ea)
            canvas.drawPath(path, fill)
            fill.shader = null
            canvas.restore()

            // twinkles around the hat
            for ((i, p) in arrayOf(floatArrayOf(-1.2f, -1.25f), floatArrayOf(1.05f, -1.72f), floatArrayOf(-0.55f, -2.0f)).withIndex()) {
                val tw = 0.5f + 0.5f * sin(now / 420f + i * 2.1f)
                AvatarShapes.sparkle(path, p[0] * r, p[1] * r, r * 0.06f * (0.5f + 0.5f * tw))
                fill.color = if (i == 1) Tone.lighten(gold, 0.4f) else Tone.lighten(band, 0.5f)
                fill.alpha = a(ea, 0.4f + 0.6f * tw)
                canvas.drawPath(path, fill)
            }
        }
        canvas.restore()
    }

    private val oval = android.graphics.RectF()

    private fun star(out: Path, cx: Float, cy: Float, s: Float) {
        out.reset()
        for (k in 0 until 10) {
            val ang = -PI.toFloat() / 2f + k * PI.toFloat() / 5f
            val rr = if (k % 2 == 0) s else s * 0.48f
            if (k == 0) out.moveTo(cx + cos(ang) * rr, cy + sin(ang) * rr) else out.lineTo(cx + cos(ang) * rr, cy + sin(ang) * rr)
        }
        out.close()
    }

    // ======================================================= cap with ears

    private fun bunnyCap(canvas: Canvas, u: Float, r: Float) {
        val e = equip(now)
        val ea = equipAlpha(now)
        val cap = colors[0]
        val pink = colors[1]
        val visor = colors[2]
        canvas.save()
        canvas.translate(0f, -(1f - e) * u * 0.12f)
        canvas.rotate(-2f + wobble.x * 0.4f, 0f, -r * 0.6f)
        canvas.scale(1f - squash.x * 0.2f, 1f + squash.x * 0.6f, 0f, -r * 0.5f)

        // floppy ears hanging down the sides, under the crown
        if (style.shows(K.EARS)) {
            for ((i, side) in SIDES.withIndex()) {
                canvas.save()
                canvas.rotate(ears[i].x * 0.5f + side * droop * 6f, side * r * 0.66f, -r * 0.95f)
                cubicLine(side * r * 0.62f, -r * 1.02f, side * r * 1.08f, -r * 1.0f, side * r * 1.2f, -r * 0.4f, side * r * 1.12f, r * 0.34f, 24)
                taperOutline(path, r * 0.3f, r * 0.26f, pow = 1f, bulge = 0.28f, roundTip = true)
                fill.shader = LinearGradient(side * r * 0.7f, -r, side * r * 1.2f, r * 0.3f, Tone.lighten(cap, 0.15f), Tone.darken(cap, 0.18f), Shader.TileMode.CLAMP)
                fill.alpha = a(ea)
                canvas.drawPath(path, fill)
                fill.shader = null
                outline(canvas, path, cap, ea, 0.35f)
                taperOutline(path2, r * 0.13f, r * 0.12f, pow = 1f, bulge = 0.3f, roundTip = true, from = 6)
                fill.shader = LinearGradient(side * r * 0.9f, -r * 0.7f, side * r * 1.1f, r * 0.3f, Tone.alpha(pink, 0.5f), pink, Shader.TileMode.CLAMP)
                fill.alpha = a(ea)
                canvas.drawPath(path2, fill)
                fill.shader = null
                canvas.restore()
            }
        }

        // crown
        body.reset()
        body.moveTo(-r * 0.98f, -r * 0.52f)
        body.cubicTo(-r * 1.06f, -r * 1.1f, -r * 0.62f, -r * 1.44f, 0f, -r * 1.44f)
        body.cubicTo(r * 0.62f, -r * 1.44f, r * 1.06f, -r * 1.1f, r * 0.98f, -r * 0.52f)
        body.quadTo(0f, -r * 0.42f, -r * 0.98f, -r * 0.52f)
        body.close()
        contactShadow(canvas, body, r, r * 0.08f, ea * 0.25f)
        fill.shader = RadialGradient(-r * 0.3f, -r * 1.2f, r * 1.6f, intArrayOf(Color.WHITE, cap, Tone.darken(cap, 0.22f)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a(ea)
        canvas.drawPath(body, fill)
        fill.shader = null
        canvas.save()
        canvas.clipPath(body)
        stroke.shader = null
        stroke.color = Tone.darken(cap, 0.3f)
        stroke.alpha = a(ea, 0.35f)
        stroke.strokeWidth = dp(1.3f)
        for (k in -2..2) {
            if (k == 0) continue
            path2.reset()
            path2.moveTo(0f, -r * 1.42f)
            path2.quadTo(k * r * 0.34f, -r * 1.2f, k * r * 0.42f, -r * 0.46f)
            canvas.drawPath(path2, stroke)
        }
        canvas.restore()
        outline(canvas, body, cap, ea, 0.4f)
        fill.color = Tone.darken(cap, 0.08f)
        fill.alpha = a(ea)
        canvas.drawCircle(0f, -r * 1.43f, r * 0.06f, fill)

        // bunny print on the front
        if (style.shows(K.BADGE)) {
            val px = 0f
            val py = -r * 0.86f
            val s = r * 0.14f
            stroke.color = pink
            stroke.alpha = a(ea)
            stroke.strokeWidth = dp(1.8f)
            canvas.drawCircle(px, py, s, stroke)
            for (side in SIDES) {
                canvas.drawOval(px + side * s * 0.62f - s * 0.22f, py - s * 2.0f, px + side * s * 0.62f + s * 0.22f, py - s * 0.85f, stroke)
            }
            fill.color = pink
            fill.alpha = a(ea)
            for (side in SIDES) canvas.drawCircle(px + side * s * 0.38f, py - s * 0.05f, s * 0.11f, fill)
            canvas.drawOval(px - s * 0.12f, py + s * 0.18f, px + s * 0.12f, py + s * 0.34f, fill)
        }

        // visor
        path.reset()
        path.moveTo(-r * 0.92f, -r * 0.56f)
        path.quadTo(0f, -r * 0.44f, r * 0.92f, -r * 0.56f)
        path.quadTo(r * 0.9f, -r * 0.34f, 0f, -r * 0.3f)
        path.quadTo(-r * 0.9f, -r * 0.34f, -r * 0.92f, -r * 0.56f)
        path.close()
        contactShadow(canvas, path, r, r * 0.1f, ea * 0.35f)
        fill.shader = LinearGradient(0f, -r * 0.56f, 0f, -r * 0.3f, Tone.lighten(visor, 0.2f), Tone.darken(visor, 0.2f), Shader.TileMode.CLAMP)
        fill.alpha = a(ea)
        canvas.drawPath(path, fill)
        fill.shader = null
        outline(canvas, path, visor, ea, 0.45f)
        stroke.color = Tone.darken(visor, 0.3f)
        stroke.alpha = a(ea, 0.4f)
        stroke.strokeWidth = dp(1f)
        path2.reset()
        path2.moveTo(-r * 0.78f, -r * 0.45f)
        path2.quadTo(0f, -r * 0.36f, r * 0.78f, -r * 0.45f)
        canvas.drawPath(path2, stroke)
        canvas.restore()
    }

    private companion object {
        /** The beret's felt disc was drawn wider than the head; this trims it to a size that sits on it. */
        const val BERET_SCALE = 0.84f
    }
}
