package com.linguacall.app.avatar.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import com.linguacall.app.avatar.model.AvatarHair
import com.linguacall.app.avatar.model.AvatarItemCatalog as K
import com.linguacall.app.avatar.model.AvatarItemStyle
import com.linguacall.app.avatar.ui.AvatarPose.Companion as P
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Long, anime-style hairstyles. Every style is built from the same pieces,
 * layered so the hair sits ON the head:
 *
 * - [drawBehind] — what hangs behind the head: the long back curtain, tails,
 *   the bun. Drawn before the core, so the head covers its roots.
 * - [drawFront] — what lies on the head: a cap clipped to the head outline,
 *   bangs made of separate pointed locks (each with a dark and a lit edge),
 *   a jagged "angel ring" shine, and locks framing the face, with a soft
 *   contact shadow on the forehead.
 *
 * Motion: every hanging lock bends more towards its tip — it lags behind head
 * tilts and hops and sways in a slow breeze; tails and braids are pendulums
 * that fly up with joy and hang down when sad; hair puffs up a little on
 * surprise.
 *
 * Canvas: translated to the avatar center and rotated by the head tilt.
 * Geometry is in core radii (r) so hair follows the breathing head.
 */
internal class AvatarHairRenderer(density: Float) : AccessoryPainter(density) {

    /** Sideways lag of hanging hair, degrees-ish (behind head tilts). */
    private val swing = Spring(55f, 5f, 40f)
    /** Vertical jiggle, fraction of r (+ = down; behind hops). */
    private val bounce = Spring(80f, 6f, 0.3f)
    /** Twin tails / braids, degrees (+ = lifted outward). */
    private val tails = arrayOf(Spring(40f, 4f, 50f), Spring(40f, 4f, 50f))
    private val pony = Spring(36f, 3.6f, 45f)
    private val bunWobble = Spring(120f, 7f, 20f)
    /** The single antenna lock of [AvatarHair.LAYERED], degrees (+ = leans right). */
    private val ahoge = Spring(70f, 3.2f, 70f)

    private val head = Path()
    private val cap = Path()
    private val shade = Path()
    private val lockPath = Path()
    private val edgePath = Path()

    private var now = 0L
    private var lagX = 0f
    private var lagY = 0f
    private var perk = 0f
    private var droop = 0f

    private class Palette(val deep: Int, val dark: Int, val mid: Int, val light: Int, val shine: Int)

    /** Style of the worn hair: [AvatarItemCatalog.HAIR] / [AvatarItemCatalog.ACCENT] colors and the bangs / locks / shine / decor parts. */
    var itemStyle: AvatarItemStyle = AvatarItemStyle.DEFAULT

    override fun onEquip(now: Long) {
        super.onEquip(now)
        bounce.reset(-0.2f)
        swing.reset(14f)
        tails[0].reset(26f); tails[1].reset(26f)
        pony.reset(-20f)
        ahoge.reset(-35f)
    }

    fun onExpression(expression: CallAvatarView.Expression) {
        when (expression) {
            CallAvatarView.Expression.HAPPY, CallAvatarView.Expression.LAUGHING, CallAvatarView.Expression.EXCITED,
            CallAvatarView.Expression.SURPRISED, CallAvatarView.Expression.HOLD_LAUGH, CallAvatarView.Expression.LOVE -> {
                bounce.kick(-1.2f)
                tails[0].kick(150f); tails[1].kick(150f)
                pony.kick(-110f)
                ahoge.kick(260f)
            }
            CallAvatarView.Expression.ANGRY, CallAvatarView.Expression.FLUSTERED -> { swing.kick(120f); pony.kick(90f); bunWobble.kick(110f); ahoge.kick(-220f) }
            CallAvatarView.Expression.CONFUSED, CallAvatarView.Expression.THINKING -> ahoge.kick(-160f)
            else -> Unit
        }
    }

    fun step(m: AccessoryMotion, pose: AvatarPose) {
        swing.step(m.dt, -m.tiltAcc * 0.05f)
        bounce.step(m.dt, -m.bodyAcc * 2.6f)
        val d = max(0f, -pose[P.EARS])
        val pk = max(0f, pose[P.EARS])
        for (i in 0..1) {
            val side = SIDES[i]
            tails[i].step(m.dt, side * -m.tiltAcc * 0.08f + m.bodyAcc * 18f, target = 12f * pk - 12f * d)
        }
        pony.step(m.dt, -m.tiltAcc * 0.08f - m.bodyAcc * 10f, target = -6f * pk + 10f * d)
        bunWobble.step(m.dt, -m.tiltAcc * 0.07f)
        ahoge.step(m.dt, -m.tiltAcc * 0.1f + m.bodyAcc * 30f)
    }

    /**
     * [underHat]: something covers the crown (the bun is hidden);
     * [coversTop]: a hat covers the whole top of the head (twin buns and the ahoge are hidden too).
     */
    fun drawBehind(canvas: Canvas, style: AvatarHair, pose: AvatarPose, u: Float, coreR: Float, now: Long, amplitude: Float, underHat: Boolean = false, coversTop: Boolean = false) {
        prepare(pose, now)
        val ea = equipAlpha(now)
        canvas.save()
        canvas.translate(0f, -(1f - equip(now)) * coreR * 0.3f)
        val r = coreR
        when (style) {
            AvatarHair.LONG -> longBack(canvas, r, tone(LONG), ea, wavy = false)
            AvatarHair.WAVY -> longBack(canvas, r, tone(WAVY), ea, wavy = true)
            AvatarHair.PIGTAILS -> { shortBack(canvas, r, tone(TWIN), ea); twinTails(canvas, r, tone(TWIN), ea) }
            AvatarHair.BRAIDS -> shortBack(canvas, r, tone(BRAID), ea)
            AvatarHair.PONYTAIL -> { ponytail(canvas, r, tone(PONY), ea); shortBack(canvas, r, tone(PONY), ea) }
            AvatarHair.BUN -> { shortBack(canvas, r, tone(BUN), ea); if (!underHat) bunBack(canvas, r, tone(BUN), ea) }
            AvatarHair.TWIN_BUNS -> { if (!coversTop) twinBuns(canvas, r, tone(SAKURA), ea); shortBack(canvas, r, tone(SAKURA), ea) }
            AvatarHair.SIDE_BRAID -> shortBack(canvas, r, tone(MINT), ea)
            AvatarHair.RINGLETS -> longBack(canvas, r, tone(GOLD), ea, wavy = false, RINGLET_BACK, RINGLET_SIDE, RINGLET_BOTTOM)
            AvatarHair.LAYERED -> longBack(canvas, r, tone(SILVER), ea, wavy = false, LAYER_BACK, LAYER_SIDE, LAYER_BOTTOM)
            AvatarHair.BOB -> bobBack(canvas, r, tone(NOIR), ea, bottom = 0.9f, flare = -0.02f)
            AvatarHair.LOB -> bobBack(canvas, r, tone(CARAMEL), ea, bottom = 1.12f, flare = 0.12f)
            AvatarHair.DREADS -> { shortBack(canvas, r, tone(MOCHA), ea); dreadsBack(canvas, r, tone(MOCHA), ea) }
            else -> Unit
        }
        canvas.restore()
    }

    fun drawFront(canvas: Canvas, style: AvatarHair, pose: AvatarPose, u: Float, coreR: Float, now: Long, amplitude: Float, coversTop: Boolean = false) {
        prepare(pose, now)
        val ea = equipAlpha(now)
        canvas.save()
        canvas.translate(0f, -(1f - equip(now)) * coreR * 0.3f)
        val r = coreR
        when (style) {
            AvatarHair.LONG -> longFront(canvas, r, ea)
            AvatarHair.WAVY -> wavyFront(canvas, r, ea)
            AvatarHair.PIGTAILS -> twinFront(canvas, r, ea)
            AvatarHair.BRAIDS -> braidsFront(canvas, r, ea)
            AvatarHair.PONYTAIL -> ponyFront(canvas, r, ea)
            AvatarHair.BUN -> bunFront(canvas, r, ea)
            AvatarHair.TWIN_BUNS -> twinBunsFront(canvas, r, ea)
            AvatarHair.SIDE_BRAID -> sideBraidFront(canvas, r, ea)
            AvatarHair.RINGLETS -> ringletsFront(canvas, r, ea)
            AvatarHair.LAYERED -> layeredFront(canvas, r, ea, coversTop)
            AvatarHair.BOB -> bobFront(canvas, r, ea)
            AvatarHair.LOB -> lobFront(canvas, r, ea)
            AvatarHair.DREADS -> dreadsFront(canvas, r, ea)
            AvatarHair.MOHAWK -> mohawkFront(canvas, r, ea, coversTop)
            else -> Unit
        }
        canvas.restore()
    }

    // ================================================================ shared

    private fun prepare(pose: AvatarPose, now: Long) {
        this.now = now
        lagX = swing.x * 0.012f
        lagY = bounce.x * 0.3f
        perk = max(0f, pose[P.EARS])
        droop = max(0f, -pose[P.EARS])
    }

    /** Horizontal lag of a hanging lock at [s] (0 root … 1 tip), in px. */
    private fun hx(s: Float, phase: Float, r: Float) = r * s * s * (lagX + 0.022f * sin(now / 1900f + phase))

    /** Builds a tapered pointed lock along a cubic whose free end lags/sways by [hang]. Leaves the centerline in lineX/lineY. */
    private fun lock(
        out: Path, x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float,
        width: Float, r: Float, phase: Float, hang: Float = 1f, bulge: Float = 0.6f, tip: Float = 0f, face: Boolean = false
    ) {
        hiddenLock = face && !itemStyle.shows(K.LOCKS)
        val v = lagY * r * hang
        cubicLine(
            x0, y0,
            x1 + hx(0.33f, phase, r) * hang, y1 + v * 0.33f,
            x2 + hx(0.66f, phase, r) * hang, y2 + v * 0.66f,
            x3 + hx(1f, phase, r) * hang, y3 + v, 22
        )
        lastW = width; lastRoot = width * bulge * 0.4f; lastTip = max(tip, dp(0.6f))
        lensOutline(out)
    }

    private var lastW = 0f
    private var lastRoot = 0f
    private var lastTip = 0f

    /** Lock width along its length: narrow root, full in the upper-middle, then down to the tip. */
    private fun lensWidth(s: Float): Float {
        val c = s.coerceIn(0f, 1f)
        return lastRoot + (lastTip - lastRoot) * c + lastW * sin(PI.toFloat() * c.pow(0.8f))
    }

    private fun lensOutline(out: Path) {
        out.reset()
        for (k in 0..lineN) {
            val hw = lensWidth(k / lineN.toFloat()) * 0.5f
            val x = lineX[k] - sin(lineA[k]) * hw
            val y = lineY[k] + cos(lineA[k]) * hw
            if (k == 0) out.moveTo(x, y) else out.lineTo(x, y)
        }
        for (k in lineN downTo 0) {
            val hw = lensWidth(k / lineN.toFloat()) * 0.5f
            out.lineTo(lineX[k] + sin(lineA[k]) * hw, lineY[k] - cos(lineA[k]) * hw)
        }
        out.close()
    }

    private fun lensEdge(out: Path, from: Float, to: Float, side: Float) {
        out.reset()
        val a = (from * lineN).toInt()
        val b = (to * lineN).toInt()
        for (k in a..b) {
            val hw = lensWidth(k / lineN.toFloat()) * 0.5f * side
            val x = lineX[k] - sin(lineA[k]) * hw
            val y = lineY[k] + cos(lineA[k]) * hw
            if (k == a) out.moveTo(x, y) else out.lineTo(x, y)
        }
    }

    /** Outline of the last lock's upper part, from [from] (0 root … 1 tip) — used for two-tone dip-dyed spikes. */
    private fun lensSlice(out: Path, from: Float) {
        out.reset()
        val a = (from * lineN).toInt().coerceIn(0, lineN)
        for (k in a..lineN) {
            val hw = lensWidth(k / lineN.toFloat()) * 0.5f
            val x = lineX[k] - sin(lineA[k]) * hw
            val y = lineY[k] + cos(lineA[k]) * hw
            if (k == a) out.moveTo(x, y) else out.lineTo(x, y)
        }
        for (k in lineN downTo a) {
            val hw = lensWidth(k / lineN.toFloat()) * 0.5f
            out.lineTo(lineX[k] + sin(lineA[k]) * hw, lineY[k] - cos(lineA[k]) * hw)
        }
        out.close()
    }

    /** Width of a knotty rope at [s] (0 root … 1 tip): [w0] → [w1], pinched between [bumps] knots, rounded off at the tip. */
    private fun ropeWidth(s: Float, w0: Float, w1: Float, bumps: Int, depth: Float): Float {
        val c = s.coerceIn(0f, 1f)
        var w = (w0 + (w1 - w0) * c * c) * (1f + depth * sin(c * bumps * 2f * PI.toFloat()))
        if (c > 0.88f) w *= sqrt(max(0f, 1f - ((c - 0.88f) / 0.12f).pow(2)))
        return w
    }

    private fun ropeOutline(out: Path, w0: Float, w1: Float, bumps: Int, depth: Float) {
        out.reset()
        for (k in 0..lineN) {
            val hw = ropeWidth(k / lineN.toFloat(), w0, w1, bumps, depth) * 0.5f
            val x = lineX[k] - sin(lineA[k]) * hw
            val y = lineY[k] + cos(lineA[k]) * hw
            if (k == 0) out.moveTo(x, y) else out.lineTo(x, y)
        }
        for (k in lineN downTo 0) {
            val hw = ropeWidth(k / lineN.toFloat(), w0, w1, bumps, depth) * 0.5f
            out.lineTo(lineX[k] + sin(lineA[k]) * hw, lineY[k] - cos(lineA[k]) * hw)
        }
        out.close()
    }

    /** Dark edge on one flank and a lit edge on the other along the last lock — gives each clump volume. */
    private fun lockEdges(canvas: Canvas, pal: Palette, ea: Float, flip: Float = 1f) {
        if (hiddenLock) return
        lensEdge(edgePath, 0.12f, 0.97f, 0.9f * flip)
        stroke.shader = null
        stroke.color = pal.deep
        stroke.alpha = a255(ea * 0.6f)
        stroke.strokeWidth = dp(1.3f)
        canvas.drawPath(edgePath, stroke)
        lensEdge(edgePath, 0.2f, 0.75f, -0.4f * flip)
        stroke.color = pal.light
        stroke.alpha = a255(ea * 0.5f)
        stroke.strokeWidth = dp(1.2f)
        canvas.drawPath(edgePath, stroke)
    }

    private fun gradient(top: Float, bottom: Float, pal: Palette): Shader =
        LinearGradient(0f, top, 0f, bottom, intArrayOf(pal.light, pal.mid, pal.dark, pal.deep), floatArrayOf(0f, 0.3f, 0.7f, 1f), Shader.TileMode.CLAMP)

    /** Set by [lock] when the lock being built is a face-framing lock the style hides; [paint]/[lockEdges] then skip it. */
    private var hiddenLock = false

    private val accent: Int? get() = itemStyle.colors[K.ACCENT]

    /** A decoration color: the design's [def], or a shade of the style's accent color. */
    private fun acc(def: Int, lighten: Float = 0f, darken: Float = 0f): Int {
        val a = accent ?: return def
        return when {
            lighten > 0f -> Tone.lighten(a, lighten)
            darken > 0f -> Tone.darken(a, darken)
            else -> a
        }
    }

    private val decor: Boolean get() = itemStyle.shows(K.DECOR)

    private var toneFor: AvatarItemStyle? = null
    private var toneBase: Palette? = null
    private var toneOut: Palette? = null

    /** The hairstyle's palette, or one derived from the style's hair color. */
    private fun tone(base: Palette): Palette {
        val c = itemStyle.colors[K.HAIR] ?: return base
        val cached = toneOut
        if (toneFor === itemStyle && toneBase === base && cached != null) return cached
        val out = Palette(Tone.darken(c, 0.74f), Tone.darken(c, 0.45f), c, Tone.lighten(c, 0.38f), Tone.lighten(c, 0.8f))
        toneFor = itemStyle; toneBase = base; toneOut = out
        return out
    }

    private fun paint(canvas: Canvas, p: Path, shader: Shader, ea: Float) {
        if (hiddenLock && p === lockPath) return
        fill.shader = shader
        fill.alpha = a255(ea)
        canvas.drawPath(p, fill)
        fill.shader = null
    }

    private fun clipCap(r: Float) {
        head.reset()
        head.addCircle(0f, 0f, r * 1.035f, Path.Direction.CW)
        cap.op(head, Path.Op.INTERSECT)
    }

    /** Jagged anime "angel ring": a band of light across the crown with teeth pointing down. */
    private fun angelRing(canvas: Canvas, r: Float, cy: Float, rx: Float, ry: Float, thick: Float, teeth: Int, pal: Palette, alpha: Float, shift: Float = 0f) {
        shade.reset()
        val n = teeth * 2
        val a0 = 208f
        val a1 = 332f
        for (k in 0..n) {
            val th = Math.toRadians((a0 + (a1 - a0) * k / n).toDouble())
            val x = cos(th).toFloat() * rx + shift
            val y = cy + sin(th).toFloat() * ry
            if (k == 0) shade.moveTo(x, y) else shade.lineTo(x, y)
        }
        for (k in n downTo 0) {
            val th = Math.toRadians((a0 + (a1 - a0) * k / n).toDouble())
            val d = if (k % 2 == 1) thick else thick * 0.28f
            val x = cos(th).toFloat() * (rx - d * 0.15f) + shift
            val y = cy + sin(th).toFloat() * (ry - d)
            shade.lineTo(x, y)
        }
        shade.close()
        shade.op(head, Path.Op.INTERSECT)
        fill.shader = LinearGradient(-rx + shift, 0f, rx + shift, 0f, intArrayOf(Color.TRANSPARENT, pal.shine, pal.shine, Color.TRANSPARENT), floatArrayOf(0.05f, 0.35f, 0.6f, 0.95f), Shader.TileMode.CLAMP)
        fill.alpha = a255(alpha)
        canvas.drawPath(shade, fill)
        fill.shader = null
    }

    /**
     * The cap on the head plus bangs. [tips]: (x, y, width, curl) per lock, in r;
     * locks start at the crown near [parting] and end in a point at (x, y).
     */
    private fun capAndBangs(canvas: Canvas, r: Float, pal: Palette, tips: FloatArray, parting: Float, baseY: Float, sideDrop: Float, ea: Float, ringShift: Float = 0f, ring: Boolean = true, bluntTip: Float = 0f) {
        val sp = -bounce.x * r * 0.12f + droop * r * 0.02f
        cap.reset()
        cap.moveTo(-1.3f * r, -1.4f * r)
        for (k in 0..16) {
            val xn = -1.1f + 2.2f * k / 16f
            cap.lineTo(xn * r, (baseY + sideDrop * xn * xn * xn * xn) * r)
        }
        cap.lineTo(1.3f * r, -1.4f * r)
        cap.close()
        clipCap(r)

        // contact shadows (cheap: offset copies under a head clip; the hair covers most of them)
        head.reset()
        head.addCircle(0f, 0f, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(head)
        fill.shader = null
        fill.color = Color.BLACK
        shade.set(cap)
        shade.offset(0f, r * 0.08f)
        fill.alpha = a255(ea * 0.24f)
        canvas.drawPath(shade, fill)
        val bangs = itemStyle.shows(K.BANGS)
        var i = 0
        while (bangs && i < tips.size) {
            bangLock(r, tips, i, parting, sp, bluntTip)
            lockPath.offset(0f, r * 0.06f)
            fill.alpha = a255(ea * 0.14f)
            canvas.drawPath(lockPath, fill)
            i += 4
        }
        canvas.restore()

        val sh = gradient(-1.05f * r, baseY * r + 0.35f * r, pal)
        paint(canvas, cap, sh, ea)
        i = 0
        while (bangs && i < tips.size) {
            bangLock(r, tips, i, parting, sp, bluntTip)
            paint(canvas, lockPath, sh, ea)
            lockEdges(canvas, pal, ea, if (tips[i] < parting) -1f else 1f)
            i += 4
        }
        if (ring && itemStyle.shows(K.SHINE)) angelRing(canvas, r, -0.22f * r, 0.8f * r, 0.62f * r, 0.17f * r, 7, pal, ea * 0.8f, ringShift * r)
    }

    /** [bluntTip]: 0 — a pointed lock, 1 — cut straight across at its full width (a blunt fringe). */
    private fun bangLock(r: Float, tips: FloatArray, i: Int, parting: Float, sp: Float, bluntTip: Float = 0f) {
        hiddenLock = false
        val tx = tips[i] * r + lagX * r * 0.25f
        val ty = tips[i + 1] * r + sp
        val w = tips[i + 2] * r
        val curl = tips[i + 3]
        val rx = (parting + (tips[i] - parting) * 0.2f) * r
        val ry = -0.97f * r
        cubicLine(rx, ry, rx + (tx - rx) * 0.45f, -0.92f * r, tx + curl * r * 0.14f, ty - 0.3f * r, tx, ty, 22)
        lastW = w; lastRoot = w * 0.2f; lastTip = max(dp(0.6f), w * bluntTip)
        lensOutline(lockPath)
    }

    /** Short hair behind the head (for styles whose length is gathered into tails/braids/buns). */
    private fun shortBack(canvas: Canvas, r: Float, pal: Palette, ea: Float) {
        val f = 1f + 0.04f * perk
        path.reset()
        path.moveTo(-1.0f * r * f, -0.2f * r)
        path.cubicTo(-1.07f * r * f, -1.33f * r * f, 1.07f * r * f, -1.33f * r * f, 1.0f * r * f, -0.2f * r)
        path.cubicTo(1.08f * r + hx(0.4f, 1f, r), 0.2f * r, 1.04f * r + hx(0.6f, 1f, r), 0.52f * r, 0.84f * r, 0.66f * r)
        path.lineTo(0f, 0.2f * r)
        path.lineTo(-0.84f * r, 0.66f * r)
        path.cubicTo(-1.04f * r + hx(0.6f, 2f, r), 0.52f * r, -1.08f * r + hx(0.4f, 2f, r), 0.2f * r, -1.0f * r * f, -0.2f * r)
        path.close()
        paint(canvas, path, gradient(-1.2f * r, 0.7f * r, pal), ea)
        stroke.shader = null
        stroke.color = pal.light
        stroke.alpha = a255(ea * 0.4f)
        stroke.strokeWidth = dp(1.5f)
        path2.reset()
        path2.moveTo(-1.0f * r * f, -0.2f * r)
        path2.cubicTo(-1.04f * r * f, -1.27f * r * f, 1.04f * r * f, -1.27f * r * f, 1.0f * r * f, -0.2f * r)
        canvas.drawPath(path2, stroke)
    }

    // ============================================================ long / wavy

    private fun longBack(
        canvas: Canvas, r: Float, pal: Palette, ea: Float, wavy: Boolean,
        pts: FloatArray = if (wavy) WAVY_BACK else LONG_BACK,
        side: FloatArray = if (wavy) WAVY_SIDE else LONG_SIDE,
        bottom: FloatArray = if (wavy) WAVY_BOTTOM else LONG_BOTTOM
    ) {
        val f = 1f + 0.05f * perk - 0.03f * droop
        val t = now
        fun sx(x: Float, y: Float, ph: Float): Float {
            val s = ((y + 0.3f) / 2.1f).coerceIn(0f, 1f)
            val wave = if (wavy) 0.03f * sin(t / 1500f + y * 2.2f + ph) * s else 0f
            return (x * f + wave) * r + hx(s, ph, r)
        }
        fun sy(y: Float) = y * r + lagY * r * ((y + 0.3f) / 2.1f).coerceIn(0f, 1f)
        path.reset()
        path.moveTo(sx(pts[0], pts[1], 0f), sy(pts[1]))
        path.cubicTo(-1.07f * r * f, -1.34f * r * f, 1.07f * r * f, -1.34f * r * f, sx(-pts[0], pts[1], 0f), sy(pts[1]))
        // right side down (cubic triples), bottom (quads), left side up (mirrored cubics)
        var i = 0
        while (i < side.size) {
            path.cubicTo(sx(side[i], side[i + 1], 0.3f), sy(side[i + 1]), sx(side[i + 2], side[i + 3], 0.3f), sy(side[i + 3]), sx(side[i + 4], side[i + 5], 0.3f), sy(side[i + 5]))
            i += 6
        }
        i = 0
        while (i < bottom.size) {
            val px = bottom[i]
            val py = bottom[i + 1]
            val qx = bottom[i + 2]
            val qy = bottom[i + 3]
            path.quadTo(sx(px, py, 0.6f), sy(py), sx(qx, qy, 0.6f), sy(qy))
            i += 4
        }
        i = side.size - 6
        while (i >= 0) {
            val endX = if (i == 0) pts[0] else -side[i - 2]
            val endY = if (i == 0) pts[1] else side[i - 1]
            path.cubicTo(sx(-side[i + 2], side[i + 3], 0.9f), sy(side[i + 3]), sx(-side[i], side[i + 1], 0.9f), sy(side[i + 1]), sx(endX, endY, 0.9f), sy(endY))
            i -= 6
        }
        path.close()
        paint(canvas, path, gradient(-1.25f * r, 1.8f * r, pal), ea)
        // the head shades the hair behind it
        fill.shader = RadialGradient(0f, 0.75f * r, 1.25f * r, intArrayOf(Color.argb(120, 0, 0, 20), Color.argb(50, 0, 0, 20), Color.TRANSPARENT), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a255(ea)
        canvas.drawPath(path, fill)
        fill.shader = null
        // strands flowing down to the tips (kept inside the silhouette)
        canvas.save()
        canvas.clipPath(path)
        stroke.shader = null
        for ((k, x) in floatArrayOf(-1.08f, -0.8f, -0.45f, -0.12f, 0.2f, 0.52f, 0.86f, 1.1f).withIndex()) {
            path2.reset()
            path2.moveTo(sx(x * 0.95f, 0.2f, 0.6f), sy(0.2f))
            path2.quadTo(sx(x * 1.08f + (if (wavy) 0.1f else 0f), 0.95f, 0.6f), sy(0.95f), sx(x * 0.98f, 1.55f, 0.6f), sy(1.55f))
            stroke.color = if (k % 2 == 0) pal.deep else pal.light
            stroke.alpha = a255(ea * (if (k % 2 == 0) 0.55f else 0.22f))
            stroke.strokeWidth = dp(if (k % 2 == 0) 1.4f else 1.1f)
            canvas.drawPath(path2, stroke)
        }
        canvas.restore()
        stroke.color = pal.light
        stroke.alpha = a255(ea * 0.45f)
        stroke.strokeWidth = dp(1.6f)
        path2.reset()
        path2.moveTo(-0.98f * r * f, -0.3f * r)
        path2.cubicTo(-1.04f * r * f, -1.28f * r * f, 1.04f * r * f, -1.28f * r * f, 0.98f * r * f, -0.3f * r)
        canvas.drawPath(path2, stroke)
    }

    private fun longFront(canvas: Canvas, r: Float, ea: Float) {
        val pal = tone(LONG)
        val sh = gradient(-1.05f * r, 1.5f * r, pal)
        // long strands falling in front of the shoulders
        for (side in SIDES) {
            lock(lockPath, side * 0.8f * r, -0.25f * r, side * 1.02f * r, 0.25f * r, side * 1.08f * r, 0.85f * r, side * 1.02f * r, 1.4f * r, 0.2f * r, r, side, bulge = 0.3f)
            paint(canvas, lockPath, sh, ea)
            lockEdges(canvas, pal, ea, side)
        }
        capAndBangs(canvas, r, pal, LONG_BANGS, 0f, -0.62f, 0.5f, ea)
        // hime side locks, cut straight at the jaw
        for (side in SIDES) {
            lock(lockPath, side * 0.64f * r, -0.74f * r, side * 0.96f * r, -0.5f * r, side * 1.03f * r, 0.05f * r, side * 0.93f * r, 0.62f * r, 0.18f * r, r, side * 2f, hang = 0.5f, bulge = 0.3f, tip = 0.15f * r, face = true)
            paint(canvas, lockPath, sh, ea)
            lockEdges(canvas, pal, ea, side)
        }
    }

    private fun wavyFront(canvas: Canvas, r: Float, ea: Float) {
        val pal = tone(WAVY)
        val sh = gradient(-1.05f * r, 1.45f * r, pal)
        capAndBangs(canvas, r, pal, WAVY_BANGS, 0.35f, -0.64f, 0.5f, ea, ringShift = 0.08f)
        // wavy face-framing locks
        val wob = sin(now / 1400f) * 0.04f
        for ((i, side) in SIDES.withIndex()) {
            lock(lockPath, side * 0.62f * r, -0.76f * r, side * (1.08f + wob) * r, -0.3f * r, side * (0.7f - wob) * r, 0.5f * r, side * 1.04f * r, 1.25f * r, 0.24f * r, r, i * 1.7f, bulge = 0.3f, face = true)
            paint(canvas, lockPath, sh, ea)
            lockEdges(canvas, pal, ea, side)
        }
        // pink hair clip beside the parting
        if (!decor) return
        canvas.save()
        canvas.translate(0.62f * r, -0.74f * r)
        canvas.rotate(-32f)
        for (k in 0..1) {
            val y = (k - 0.5f) * 0.13f * r
            fill.shader = LinearGradient(0f, y - 0.04f * r, 0f, y + 0.04f * r, acc(CLIP_LIGHT, lighten = 0.35f), acc(CLIP_DARK), Shader.TileMode.CLAMP)
            fill.alpha = a255(ea)
            canvas.drawRoundRect(-0.17f * r, y - 0.035f * r, 0.17f * r, y + 0.035f * r, 0.035f * r, 0.035f * r, fill)
            fill.shader = null
            fill.color = Color.WHITE
            fill.alpha = a255(ea * 0.7f)
            canvas.drawRoundRect(-0.12f * r, y - 0.022f * r, 0.02f * r, y - 0.008f * r, 0.01f * r, 0.01f * r, fill)
        }
        canvas.restore()
    }

    // ============================================================ twin tails

    /** Rotates (dx, dy) around the tail root by [deg] and returns the absolute x / y. */
    private var rotC = 1f
    private var rotS = 0f
    private fun rx(ax: Float, dx: Float, dy: Float) = ax + dx * rotC - dy * rotS
    private fun ry(ay: Float, dx: Float, dy: Float) = ay + dx * rotS + dy * rotC

    private fun twinTails(canvas: Canvas, r: Float, pal: Palette, ea: Float) {
        val sh = gradient(-0.9f * r, 1.5f * r, pal)
        for ((i, side) in SIDES.withIndex()) {
            val ax = side * 0.8f * r
            val ay = -0.66f * r
            val ang = Math.toRadians((-side * tails[i].x).toDouble())
            rotC = cos(ang).toFloat(); rotS = sin(ang).toFloat()
            val w = sin(now / 950f + i * 2f) * 0.07f * r
            for ((k, spec) in TAIL_LOCKS.withIndex()) {
                val x1 = side * spec[0] * r; val y1 = spec[1] * r
                val x2 = side * spec[2] * r + side * w; val y2 = spec[3] * r
                val x3 = side * spec[4] * r - side * w * 0.5f; val y3 = spec[5] * r
                lock(lockPath, ax, ay, rx(ax, x1, y1), ry(ay, x1, y1), rx(ax, x2, y2), ry(ay, x2, y2), rx(ax, x3, y3), ry(ay, x3, y3), spec[6] * r, r, i + k * 0.7f, bulge = 0.35f)
                paint(canvas, lockPath, sh, ea)
                if (k < 2) {
                    fill.color = Color.BLACK
                    fill.alpha = a255(ea * 0.18f)
                    canvas.drawPath(lockPath, fill)
                }
                lockEdges(canvas, pal, ea, side)
            }
        }
    }

    private fun twinFront(canvas: Canvas, r: Float, ea: Float) {
        val pal = tone(TWIN)
        val sh = gradient(-1.05f * r, 0.6f * r, pal)
        capAndBangs(canvas, r, pal, TWIN_BANGS, 0f, -0.62f, 0.5f, ea)
        for (side in SIDES) {
            lock(lockPath, side * 0.64f * r, -0.74f * r, side * 0.98f * r, -0.42f * r, side * 1.03f * r, 0.02f * r, side * 0.9f * r, 0.46f * r, 0.2f * r, r, side, hang = 0.6f, bulge = 0.3f, face = true)
            paint(canvas, lockPath, sh, ea)
            lockEdges(canvas, pal, ea, side)
        }
        // bows on the roots
        if (decor) for ((i, side) in SIDES.withIndex()) {
            drawBow(canvas, side * 0.8f * r, -0.68f * r, r * 0.2f, side * (20f - tails[i].x * 0.2f), ea)
        }
    }

    private fun drawBow(canvas: Canvas, x: Float, y: Float, b: Float, rot: Float, ea: Float) {
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(rot)
        for (side in SIDES) {
            // tails of the ribbon
            path2.reset()
            path2.moveTo(side * b * 0.05f, b * 0.1f)
            path2.quadTo(side * b * 0.3f, b * 0.6f, side * b * 0.55f, b * 1.1f)
            path2.lineTo(side * b * 0.32f, b * 0.98f)
            path2.lineTo(side * b * 0.18f, b * 1.12f)
            path2.quadTo(side * b * 0.08f, b * 0.6f, -side * b * 0.08f, b * 0.12f)
            path2.close()
            fill.shader = LinearGradient(0f, 0f, 0f, b * 1.1f, acc(BOW_MID), acc(BOW_DARK, darken = 0.35f), Shader.TileMode.CLAMP)
            fill.alpha = a255(ea)
            canvas.drawPath(path2, fill)
            // loops
            path2.reset()
            path2.moveTo(0f, 0f)
            path2.cubicTo(side * b * 0.45f, -b * 0.95f, side * b * 1.35f, -b * 0.8f, side * b * 1.3f, -b * 0.06f)
            path2.cubicTo(side * b * 1.26f, b * 0.6f, side * b * 0.42f, b * 0.58f, 0f, 0f)
            path2.close()
            fill.shader = LinearGradient(side * b * 1.3f, -b * 0.8f, 0f, b * 0.5f, acc(BOW_LIGHT, lighten = 0.4f), acc(BOW_DARK, darken = 0.35f), Shader.TileMode.CLAMP)
            canvas.drawPath(path2, fill)
            fill.shader = null
            stroke.shader = null
            stroke.color = acc(BOW_LINE, darken = 0.55f)
            stroke.alpha = a255(ea * 0.5f)
            stroke.strokeWidth = dp(1.2f)
            canvas.drawPath(path2, stroke)
            stroke.color = Color.WHITE
            stroke.alpha = a255(ea * 0.55f)
            stroke.strokeWidth = dp(1.6f)
            canvas.drawArc(side * b * 0.4f - b * 0.35f, -b * 0.7f, side * b * 0.4f + b * 0.55f, -b * 0.1f, if (side < 0) 200f else 280f, 60f, false, stroke)
        }
        fill.shader = LinearGradient(0f, -b * 0.25f, 0f, b * 0.25f, acc(BOW_LIGHT, lighten = 0.4f), acc(BOW_MID), Shader.TileMode.CLAMP)
        fill.alpha = a255(ea)
        canvas.drawRoundRect(-b * 0.22f, -b * 0.25f, b * 0.22f, b * 0.24f, b * 0.12f, b * 0.12f, fill)
        fill.shader = null
        canvas.restore()
    }

    // ================================================================ braids

    private fun braidsFront(canvas: Canvas, r: Float, ea: Float) {
        val pal = tone(BRAID)
        val sh = gradient(-1.05f * r, 1.6f * r, pal)
        capAndBangs(canvas, r, pal, BRAID_BANGS, 0f, -0.62f, 0.55f, ea)
        for ((i, side) in SIDES.withIndex()) {
            // hair swept from the temple into the braid
            lock(lockPath, side * 0.58f * r, -0.8f * r, side * 0.98f * r, -0.56f * r, side * 1.08f * r, -0.1f * r, side * 0.98f * r, 0.3f * r, 0.2f * r, r, side, hang = 0.3f, bulge = 0.4f, tip = 0.2f * r)
            paint(canvas, lockPath, sh, ea)
            lockEdges(canvas, pal, ea, side)
            drawBraid(canvas, r, pal, i, side, ea)
        }
    }

    private fun drawBraid(
        canvas: Canvas, r: Float, pal: Palette, i: Int, side: Float, ea: Float,
        ax: Float = side * 0.98f * r, ay: Float = 0.22f * r, length: Float = 1.3f, widthK: Float = 1f, n: Int = 8
    ) {
        val ang = Math.toRadians((-side * tails[i].x * 0.5f).toDouble())
        rotC = cos(ang).toFloat(); rotS = sin(ang).toFloat()
        val lag = hx(1f, i.toFloat(), r)
        val lk = length / 1.3f
        val d2x = side * 0.04f * r + lag * 0.5f
        val d3x = -side * 0.04f * r + lag
        val d3y = (length - 0.02f) * r + lagY * r
        cubicLine(ax, ay, rx(ax, side * 0.1f * r, 0.4f * r * lk), ry(ay, side * 0.1f * r, 0.4f * r * lk),
            rx(ax, d2x, 0.85f * r * lk), ry(ay, d2x, 0.85f * r * lk),
            rx(ax, d3x, d3y), ry(ay, d3x, d3y), 32)
        val segLen = length * r / n
        for (k in 0 until n) {
            val s = (k + 0.5f) / n
            val idx = (s * lineN).toInt().coerceIn(0, lineN)
            val cx = lineX[idx]
            val cy = lineY[idx]
            val alt = if (k % 2 == 0) 1f else -1f
            val a = lineA[idx] + Math.toRadians((alt * 28f).toDouble()).toFloat()
            val dx = cos(a)
            val dy = sin(a)
            val wid = r * (0.25f - 0.07f * s) * widthK
            val nx = -sin(lineA[idx]) * wid * 0.16f * alt
            val ny = cos(lineA[idx]) * wid * 0.16f * alt
            val len = segLen * (0.78f + 0.22f * (widthK - 1f))
            val sx = cx + nx - dx * len
            val sy = cy + ny - dy * len
            val ex = cx + nx + dx * len
            val ey = cy + ny + dy * len
            path2.reset()
            path2.moveTo(sx, sy)
            path2.quadTo(cx + nx - dy * wid, cy + ny + dx * wid, ex, ey)
            path2.quadTo(cx + nx + dy * wid, cy + ny - dx * wid, sx, sy)
            path2.close()
            fill.shader = RadialGradient(cx - wid * 0.3f, cy - wid * 0.35f, wid * 1.4f, intArrayOf(pal.light, pal.mid, pal.dark), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            fill.alpha = a255(ea)
            canvas.drawPath(path2, fill)
            fill.shader = null
            stroke.shader = null
            stroke.color = pal.deep
            stroke.alpha = a255(ea * 0.55f)
            stroke.strokeWidth = dp(1.2f)
            canvas.drawPath(path2, stroke)
            stroke.color = pal.shine
            stroke.alpha = a255(ea * 0.5f)
            stroke.strokeWidth = dp(1.2f)
            canvas.drawLine(cx + nx - dx * len * 0.35f - dy * wid * 0.35f, cy + ny - dy * len * 0.35f + dx * wid * 0.35f, cx + nx + dx * len * 0.2f - dy * wid * 0.45f, cy + ny + dy * len * 0.2f + dx * wid * 0.45f, stroke)
        }
        // tie + tuft
        val tx = lineX[lineN]
        val ty = lineY[lineN]
        val ta = lineA[lineN]
        cubicLine(tx, ty, tx + cos(ta) * 0.1f * r, ty + sin(ta) * 0.1f * r, tx + cos(ta) * 0.2f * r + hx(1f, 3f, r) * 0.3f, ty + sin(ta) * 0.2f * r, tx + cos(ta) * 0.32f * r + hx(1f, 3f, r) * 0.5f, ty + sin(ta) * 0.32f * r, 14)
        taperOutline(lockPath, 0.14f * r * widthK, dp(0.6f), pow = 1.2f, bulge = 1.2f)
        paint(canvas, lockPath, LinearGradient(tx, ty, tx, ty + 0.32f * r, pal.mid, pal.deep, Shader.TileMode.CLAMP), ea)
        val tr = 0.12f * r * (1f + (widthK - 1f) * 0.4f)
        fill.shader = RadialGradient(tx - 0.25f * tr, ty - 0.25f * tr, tr, acc(TIE_LIGHT, lighten = 0.35f), acc(TIE_DARK), Shader.TileMode.CLAMP)
        fill.alpha = a255(ea)
        if (decor) canvas.drawOval(tx - tr, ty - tr * 0.58f, tx + tr, ty + tr * 0.58f, fill)
        fill.shader = null
    }

    // ============================================================== ponytail

    private fun ponytail(canvas: Canvas, r: Float, pal: Palette, ea: Float) {
        val ax = 0.3f * r
        val ay = -0.96f * r
        val ang = Math.toRadians(pony.x.toDouble())
        rotC = cos(ang).toFloat(); rotS = sin(ang).toFloat()
        val sh = gradient(-1.4f * r, 1.2f * r, pal)
        val w = sin(now / 1000f) * 0.06f * r
        for ((k, spec) in PONY_LOCKS.withIndex()) {
            val x1 = spec[0] * r; val y1 = spec[1] * r
            val x2 = spec[2] * r + w; val y2 = spec[3] * r
            val x3 = spec[4] * r - w; val y3 = spec[5] * r
            lock(lockPath, ax, ay, rx(ax, x1, y1), ry(ay, x1, y1), rx(ax, x2, y2), ry(ay, x2, y2), rx(ax, x3, y3), ry(ay, x3, y3), spec[6] * r, r, k * 0.8f, bulge = 0.35f)
            paint(canvas, lockPath, sh, ea)
            if (k < 2) {
                fill.color = Color.BLACK
                fill.alpha = a255(ea * 0.2f)
                canvas.drawPath(lockPath, fill)
            }
            lockEdges(canvas, pal, ea, 1f)
        }
        // scrunchie
        if (!decor) return
        fill.shader = RadialGradient(ax - 0.04f * r, ay - 0.05f * r, 0.2f * r, intArrayOf(acc(SCRUNCH_LIGHT, lighten = 0.6f), acc(SCRUNCH_MID), acc(SCRUNCH_DARK, darken = 0.3f)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a255(ea)
        canvas.drawOval(ax - 0.17f * r, ay - 0.13f * r, ax + 0.17f * r, ay + 0.13f * r, fill)
        fill.shader = null
        stroke.shader = null
        stroke.color = acc(SCRUNCH_DARK, darken = 0.3f)
        stroke.alpha = a255(ea * 0.6f)
        stroke.strokeWidth = dp(1.1f)
        for (k in -2..2) canvas.drawLine(ax + k * 0.06f * r, ay - 0.11f * r, ax + k * 0.07f * r, ay + 0.11f * r, stroke)
    }

    private fun ponyFront(canvas: Canvas, r: Float, ea: Float) {
        val pal = tone(PONY)
        val sh = gradient(-1.05f * r, 1.1f * r, pal)
        capAndBangs(canvas, r, pal, PONY_BANGS, -0.3f, -0.64f, 0.5f, ea, ringShift = -0.06f)
        lock(lockPath, -0.62f * r, -0.74f * r, -1.02f * r, -0.3f * r, -0.86f * r, 0.45f * r, -1.02f * r, 1.02f * r, 0.2f * r, r, 0.4f, bulge = 0.3f, face = true)
        paint(canvas, lockPath, sh, ea)
        lockEdges(canvas, pal, ea, -1f)
        lock(lockPath, 0.64f * r, -0.74f * r, 0.98f * r, -0.44f * r, 1.02f * r, 0f, 0.9f * r, 0.4f * r, 0.2f * r, r, 1.1f, hang = 0.6f, bulge = 0.3f, face = true)
        paint(canvas, lockPath, sh, ea)
        lockEdges(canvas, pal, ea, 1f)
    }

    // =================================================================== bun

    private fun bunBack(canvas: Canvas, r: Float, pal: Palette, ea: Float) {
        val by = -1.12f * r - bounce.x * r * 0.15f - perk * r * 0.04f
        val br = 0.4f * r
        canvas.save()
        canvas.rotate(bunWobble.x, 0f, -0.8f * r)
        // stick through the bun
        if (decor) {
        canvas.save()
        canvas.rotate(-24f, 0f, by)
        stroke.shader = LinearGradient(-0.66f * r, by, 0.66f * r, by, PIN_LIGHT, PIN_DARK, Shader.TileMode.CLAMP)
        stroke.alpha = a255(ea)
        stroke.strokeWidth = 0.07f * r
        canvas.drawLine(-0.66f * r, by, 0.62f * r, by, stroke)
        stroke.shader = null
        fill.shader = null
        fill.color = acc(PIN_GEM)
        fill.alpha = a255(ea)
        canvas.drawCircle(0.66f * r, by, 0.075f * r, fill)
        fill.color = Color.WHITE
        fill.alpha = a255(ea * 0.8f)
        canvas.drawCircle(0.64f * r, by - 0.025f * r, 0.024f * r, fill)
        canvas.restore()
        }
        bunBall(canvas, 0f, by, br, pal, ea)
        canvas.restore()
    }

    /** A bun made of wrapped locks: a shaded ball with curved strand lines. */
    private fun bunBall(canvas: Canvas, x: Float, by: Float, br: Float, pal: Palette, ea: Float) {
        fill.shader = RadialGradient(x - br * 0.35f, by - br * 0.4f, br * 1.5f, intArrayOf(pal.light, pal.mid, pal.dark), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a255(ea)
        canvas.drawCircle(x, by, br, fill)
        fill.shader = null
        stroke.shader = null
        for (k in 0 until 4) {
            val rr = br * (0.88f - k * 0.17f)
            stroke.color = pal.deep
            stroke.alpha = a255(ea * 0.5f)
            stroke.strokeWidth = dp(1.4f)
            canvas.drawArc(x - rr, by - rr * 0.82f, x + rr, by + rr * 0.82f, 190f + k * 30f, 210f, false, stroke)
            stroke.color = pal.shine
            stroke.alpha = a255(ea * 0.35f)
            stroke.strokeWidth = dp(1.1f)
            canvas.drawArc(x - rr * 0.94f, by - rr * 0.9f, x + rr * 0.94f, by + rr * 0.72f, 205f + k * 30f, 70f, false, stroke)
        }
    }

    private fun bunFront(canvas: Canvas, r: Float, ea: Float) {
        val pal = tone(BUN)
        val sh = gradient(-1.05f * r, 1.0f * r, pal)
        capAndBangs(canvas, r, pal, BUN_BANGS, 0.05f, -0.7f, 0.55f, ea)
        for ((i, side) in SIDES.withIndex()) {
            val wob = sin(now / 1300f + i) * 0.05f
            lock(lockPath, side * 0.66f * r, -0.7f * r, side * (1.0f + wob) * r, -0.25f * r, side * (0.72f - wob) * r, 0.4f * r, side * 0.98f * r, 0.95f * r, 0.12f * r, r, i * 1.3f, bulge = 0.3f, face = true)
            paint(canvas, lockPath, sh, ea)
            lockEdges(canvas, pal, ea, side)
        }
    }

    // ============================================================ twin buns

    private fun twinBuns(canvas: Canvas, r: Float, pal: Palette, ea: Float) {
        for ((i, side) in SIDES.withIndex()) {
            val bx = side * 0.66f * r
            val by = -1.0f * r - bounce.x * r * 0.14f - perk * r * 0.04f
            val br = 0.4f * r
            canvas.save()
            canvas.rotate(side * tails[i].x * 0.12f + bunWobble.x * 0.4f, bx * 0.6f, by + 0.4f * r)
            bunBall(canvas, bx, by, br, pal, ea)
            // a string of pearls wrapped around the outer side of the bun
            if (decor) for (k in 0..5) {
                val a = Math.toRadians((if (side > 0) -150.0 + k * 24.0 else -30.0 - k * 24.0))
                val px = bx + cos(a).toFloat() * br * 0.92f
                val py = by + sin(a).toFloat() * br * 0.92f
                val pr = 0.045f * r
                fill.shader = RadialGradient(px - pr * 0.35f, py - pr * 0.4f, pr * 1.4f, intArrayOf(Color.WHITE, acc(PEARL), acc(PEARL_SHADE, darken = 0.25f)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
                fill.alpha = a255(ea)
                canvas.drawCircle(px, py, pr, fill)
            }
            fill.shader = null
            canvas.restore()
        }
    }

    private fun twinBunsFront(canvas: Canvas, r: Float, ea: Float) {
        val pal = tone(SAKURA)
        val sh = gradient(-1.05f * r, 1.0f * r, pal)
        capAndBangs(canvas, r, pal, BUNS_BANGS, 0f, -0.62f, 0.5f, ea)
        for ((i, side) in SIDES.withIndex()) {
            lock(lockPath, side * 0.64f * r, -0.74f * r, side * 0.98f * r, -0.44f * r, side * 1.03f * r, 0.0f, side * 0.9f * r, 0.4f * r, 0.19f * r, r, side, hang = 0.6f, bulge = 0.3f, face = true)
            paint(canvas, lockPath, sh, ea)
            lockEdges(canvas, pal, ea, side)
            // a long thin wisp falling past the cheek
            lock(lockPath, side * 0.84f * r, -0.3f * r, side * 1.06f * r, 0.15f * r, side * 0.92f * r, 0.6f * r, side * 1.04f * r, 1.02f * r, 0.1f * r, r, i * 2.1f + 0.5f, bulge = 0.2f, face = true)
            paint(canvas, lockPath, sh, ea)
            lockEdges(canvas, pal, ea, side)
        }
    }

    // ============================================================ side braid

    private fun sideBraidFront(canvas: Canvas, r: Float, ea: Float) {
        val pal = tone(MINT)
        val sh = gradient(-1.05f * r, 1.7f * r, pal)
        capAndBangs(canvas, r, pal, WAVY_BANGS, 0.35f, -0.64f, 0.5f, ea, ringShift = 0.08f)
        // right: a soft lock down to the jaw
        lock(lockPath, 0.64f * r, -0.74f * r, 0.98f * r, -0.44f * r, 1.03f * r, 0.02f * r, 0.9f * r, 0.5f * r, 0.2f * r, r, 1.1f, hang = 0.6f, bulge = 0.3f, face = true)
        paint(canvas, lockPath, sh, ea)
        lockEdges(canvas, pal, ea, 1f)
        // left: all the length swept over the shoulder into one thick braid
        lock(lockPath, -0.5f * r, -0.84f * r, -1.02f * r, -0.62f * r, -1.14f * r, -0.1f * r, -0.96f * r, 0.32f * r, 0.3f * r, r, -1f, hang = 0.3f, bulge = 0.45f, tip = 0.26f * r)
        paint(canvas, lockPath, sh, ea)
        lockEdges(canvas, pal, ea, -1f)
        drawBraid(canvas, r, pal, 0, -1f, ea, ax = -0.9f * r, ay = 0.16f * r, length = 1.42f, widthK = 1.7f, n = 7)
        // little flower clip above the ear
        if (decor) flower(canvas, -0.78f * r, -0.56f * r, 0.13f * r, ea)
    }

    private fun flower(canvas: Canvas, x: Float, y: Float, s: Float, ea: Float) {
        val spin = sin(now / 2200f) * 8f
        canvas.save()
        canvas.rotate(spin, x, y)
        for (k in 0 until 5) {
            val a = Math.toRadians(k * 72.0 - 90.0)
            val px = x + cos(a).toFloat() * s * 0.55f
            val py = y + sin(a).toFloat() * s * 0.55f
            fill.shader = RadialGradient(x, y, s * 1.1f, intArrayOf(FLOWER_IN, acc(FLOWER_OUT)), floatArrayOf(0.2f, 1f), Shader.TileMode.CLAMP)
            fill.alpha = a255(ea)
            canvas.drawCircle(px, py, s * 0.46f, fill)
        }
        fill.shader = null
        fill.color = FLOWER_CENTER
        fill.alpha = a255(ea)
        canvas.drawCircle(x, y, s * 0.3f, fill)
        fill.color = Color.WHITE
        fill.alpha = a255(ea * 0.8f)
        canvas.drawCircle(x - s * 0.1f, y - s * 0.1f, s * 0.1f, fill)
        canvas.restore()
    }

    // ============================================================= ringlets

    private fun ringletsFront(canvas: Canvas, r: Float, ea: Float) {
        val pal = tone(GOLD)
        val sh = gradient(-1.05f * r, 1.2f * r, pal)
        capAndBangs(canvas, r, pal, LONG_BANGS, 0f, -0.62f, 0.5f, ea)
        for ((i, side) in SIDES.withIndex()) {
            drill(canvas, r, pal, i, side, ea)
            // the lock that feeds the curl, from the temple
            lock(lockPath, side * 0.62f * r, -0.76f * r, side * 0.98f * r, -0.52f * r, side * 1.08f * r, -0.24f * r, side * 1.02f * r, 0.08f * r, 0.24f * r, r, side, hang = 0.3f, bulge = 0.4f, tip = 0.22f * r)
            paint(canvas, lockPath, sh, ea)
            lockEdges(canvas, pal, ea, side)
        }
    }

    private var drillW = 0f

    private fun drillWidth(s: Float) = drillW * (1f - 0.6f * s.coerceIn(0f, 1f))

    /** Point on the current centerline at [s] (0…1), pushed sideways by [off] × half the drill width. */
    private fun dx(s: Float, off: Float): Float {
        val f = (s.coerceIn(0f, 1f) * lineN)
        val k = f.toInt().coerceIn(0, lineN - 1)
        val t = f - k
        val x = lineX[k] + (lineX[k + 1] - lineX[k]) * t
        return x - sin(lineA[k]) * off * drillWidth(s) * 0.5f
    }
    private fun dy(s: Float, off: Float): Float {
        val f = (s.coerceIn(0f, 1f) * lineN)
        val k = f.toInt().coerceIn(0, lineN - 1)
        val t = f - k
        val y = lineY[k] + (lineY[k + 1] - lineY[k]) * t
        return y + cos(lineA[k]) * off * drillWidth(s) * 0.5f
    }

    /** A springy ringlet: a stack of twisted coils tapering to a point; it stretches on hops and swings like a tail. */
    private fun drill(canvas: Canvas, r: Float, pal: Palette, i: Int, side: Float, ea: Float) {
        val ax = side * 1.0f * r
        val ay = -0.02f * r
        val ang = Math.toRadians((-side * tails[i].x * 0.45f).toDouble())
        rotC = cos(ang).toFloat(); rotS = sin(ang).toFloat()
        val stretch = 1f + bounce.x * 0.4f + droop * 0.08f - perk * 0.03f
        val len = 1.32f * r * stretch
        val lag = hx(1f, i * 1.3f, r) * 0.8f
        val w1 = side * 0.08f * r
        cubicLine(ax, ay, rx(ax, w1, len * 0.33f), ry(ay, w1, len * 0.33f), rx(ax, lag * 0.5f + w1 * 0.5f, len * 0.66f), ry(ay, lag * 0.5f, len * 0.66f), rx(ax, lag, len), ry(ay, lag, len), 32)
        drillW = 0.4f * r
        val o = -side // "outer-left" of the coil twist, mirrored per side
        val coils = 6
        val body = 0.9f
        val d = body / coils
        // pointed tip
        path2.reset()
        path2.moveTo(dx(body - 0.02f, -1f), dy(body - 0.02f, -1f))
        path2.quadTo(dx(0.97f, -0.5f), dy(0.97f, -0.5f), dx(1f, 0f), dy(1f, 0f))
        path2.quadTo(dx(0.97f, 0.5f), dy(0.97f, 0.5f), dx(body - 0.02f, 1f), dy(body - 0.02f, 1f))
        path2.close()
        fill.shader = LinearGradient(dx(body, 0f), dy(body, 0f), dx(1f, 0f), dy(1f, 0f), pal.dark, pal.deep, Shader.TileMode.CLAMP)
        fill.alpha = a255(ea)
        canvas.drawPath(path2, fill)
        fill.shader = null
        for (k in coils - 1 downTo 0) {
            val s0 = k * d
            val s1 = s0 + d
            path2.reset()
            // top edge: from one side, bulging up over the front, down to the other side
            path2.moveTo(dx(s0, o), dy(s0, o))
            path2.quadTo(dx(s0 - 0.12f * d, -0.25f * o), dy(s0 - 0.12f * d, -0.25f * o), dx(s0 + 0.6f * d, -o), dy(s0 + 0.6f * d, -o))
            // rounded far side
            path2.quadTo(dx(s0 + 1.15f * d, -1.3f * o), dy(s0 + 1.15f * d, -1.3f * o), dx(s1 + 0.6f * d, -o), dy(s1 + 0.6f * d, -o))
            // bottom edge (the next coil's top edge, reversed)
            path2.quadTo(dx(s1 - 0.12f * d, -0.25f * o), dy(s1 - 0.12f * d, -0.25f * o), dx(s1, o), dy(s1, o))
            // rounded near side
            path2.quadTo(dx(s0 + 0.45f * d, 1.3f * o), dy(s0 + 0.45f * d, 1.3f * o), dx(s0, o), dy(s0, o))
            path2.close()
            fill.shader = LinearGradient(dx(s0, o), dy(s0, o), dx(s1 + 0.6f * d, -o), dy(s1 + 0.6f * d, -o), intArrayOf(pal.light, pal.mid, pal.dark), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            fill.alpha = a255(ea)
            canvas.drawPath(path2, fill)
            fill.shader = null
            stroke.shader = null
            stroke.color = pal.deep
            stroke.alpha = a255(ea * 0.55f)
            stroke.strokeWidth = dp(1.3f)
            canvas.drawPath(path2, stroke)
            // shine along the top of the coil
            path3.reset()
            path3.moveTo(dx(s0 + 0.08f * d, 0.55f * o), dy(s0 + 0.08f * d, 0.55f * o))
            path3.quadTo(dx(s0 + 0.02f * d, -0.2f * o), dy(s0 + 0.02f * d, -0.2f * o), dx(s0 + 0.45f * d, -0.7f * o), dy(s0 + 0.45f * d, -0.7f * o))
            stroke.color = pal.shine
            stroke.alpha = a255(ea * 0.6f)
            stroke.strokeWidth = dp(1.5f)
            canvas.drawPath(path3, stroke)
        }
    }

    // ============================================================== layered

    private fun layeredFront(canvas: Canvas, r: Float, ea: Float, coversTop: Boolean) {
        val pal = tone(SILVER)
        val sh = gradient(-1.05f * r, 1.2f * r, pal)
        // outer layers flicking outwards at the shoulders
        for ((i, side) in SIDES.withIndex()) {
            lock(lockPath, side * 0.72f * r, -0.62f * r, side * 1.1f * r, -0.1f * r, side * 1.02f * r, 0.42f * r, side * 1.26f * r, 0.8f * r, 0.26f * r, r, i * 1.3f, bulge = 0.35f)
            paint(canvas, lockPath, sh, ea)
            lockEdges(canvas, pal, ea, side)
        }
        if (!coversTop) ahogeLock(canvas, r, pal, ea)
        capAndBangs(canvas, r, pal, LAYER_BANGS, 0.1f, -0.6f, 0.55f, ea)
        // inner layers curving in under the cheeks
        for (side in SIDES) {
            lock(lockPath, side * 0.62f * r, -0.76f * r, side * 0.98f * r, -0.42f * r, side * 1.02f * r, 0.12f * r, side * 0.8f * r, 0.52f * r, 0.18f * r, r, side * 2f, hang = 0.6f, bulge = 0.3f, face = true)
            paint(canvas, lockPath, sh, ea)
            lockEdges(canvas, pal, ea, side)
        }
    }

    /** One stubborn lock sticking up from the crown and curling over; bounces on hops, droops when sad. */
    private fun ahogeLock(canvas: Canvas, r: Float, pal: Palette, ea: Float) {
        val n = 18
        lineN = n
        var x = 0.06f * r
        var y = -0.9f * r
        val len = 0.64f * r * (1f + 0.08f * perk)
        val step = len / n
        val base = -14f + ahoge.x * 0.6f
        for (k in 0..n) {
            val s = k / n.toFloat()
            lineX[k] = x; lineY[k] = y
            val deg = base + (130f + droop * 70f + ahoge.x * 0.9f) * s * s
            val a = Math.toRadians(deg.toDouble())
            x += sin(a).toFloat() * step
            y -= cos(a).toFloat() * step
        }
        recomputeAngles()
        taperOutline(lockPath, 0.15f * r, dp(0.6f), pow = 1f, bulge = 0.3f)
        paint(canvas, lockPath, gradient(-1.5f * r, -0.8f * r, pal), ea)
        centerStroke(edgePath, 0.1f, 0.95f, 0.8f, 0.15f * r, dp(0.6f), bulge = 0.3f)
        stroke.shader = null
        stroke.color = pal.deep
        stroke.alpha = a255(ea * 0.6f)
        stroke.strokeWidth = dp(1.3f)
        canvas.drawPath(edgePath, stroke)
        centerStroke(edgePath, 0.15f, 0.6f, -0.3f, 0.15f * r, dp(0.6f), bulge = 0.3f)
        stroke.color = pal.shine
        stroke.alpha = a255(ea * 0.6f)
        canvas.drawPath(edgePath, stroke)
    }

    // ============================================================= bob / lob

    /**
     * Blunt-cut back curtain: a shell around the head ending in a straight edge
     * at [bottom] (in r), the tips flicking in ([flare] < 0) or out ([flare] > 0).
     */
    private fun bobBack(canvas: Canvas, r: Float, pal: Palette, ea: Float, bottom: Float, flare: Float) {
        val f = 1f + 0.04f * perk - 0.02f * droop
        val hw = 1.1f * f
        val mid = hx(0.6f, 0.4f, r)
        val tipLag = hx(1f, 0.4f, r)
        val drop = lagY * r
        path.reset()
        path.moveTo(-0.98f * r * f, -0.3f * r)
        path.cubicTo(-1.06f * r * f, -1.34f * r * f, 1.06f * r * f, -1.34f * r * f, 0.98f * r * f, -0.3f * r)
        path.cubicTo(1.12f * r + mid * 0.5f, 0.06f * r, (hw + flare * 0.5f) * r + mid, bottom * r * 0.62f, (hw + flare) * r + tipLag, bottom * r + drop)
        path.quadTo(0f, (bottom + 0.05f) * r + drop, -(hw + flare) * r + tipLag, bottom * r + drop)
        path.cubicTo(-(hw + flare * 0.5f) * r + mid, bottom * r * 0.62f, -1.12f * r + mid * 0.5f, 0.06f * r, -0.98f * r * f, -0.3f * r)
        path.close()
        paint(canvas, path, gradient(-1.25f * r, bottom * r, pal), ea)
        // the head shades the hair behind it
        fill.shader = RadialGradient(0f, 0.3f * r, 1.2f * r, intArrayOf(Color.argb(110, 0, 0, 20), Color.argb(44, 0, 0, 20), Color.TRANSPARENT), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a255(ea)
        canvas.drawPath(path, fill)
        fill.shader = null
        // straight strands down to the cut edge
        canvas.save()
        canvas.clipPath(path)
        stroke.shader = null
        for ((k, x) in floatArrayOf(-1.0f, -0.66f, -0.32f, 0.04f, 0.4f, 0.74f, 1.02f).withIndex()) {
            path2.reset()
            path2.moveTo(x * 0.92f * r, -0.2f * r)
            path2.quadTo(x * (1.0f + flare * 0.4f) * r + mid * 0.5f, bottom * r * 0.55f, x * (1.0f + flare) * r + tipLag * 0.8f, (bottom + 0.08f) * r + drop)
            stroke.color = if (k % 2 == 0) pal.deep else pal.light
            stroke.alpha = a255(ea * (if (k % 2 == 0) 0.5f else 0.22f))
            stroke.strokeWidth = dp(if (k % 2 == 0) 1.4f else 1.1f)
            canvas.drawPath(path2, stroke)
        }
        canvas.restore()
        stroke.color = pal.light
        stroke.alpha = a255(ea * 0.45f)
        stroke.strokeWidth = dp(1.6f)
        path2.reset()
        path2.moveTo(-0.98f * r * f, -0.3f * r)
        path2.cubicTo(-1.04f * r * f, -1.28f * r * f, 1.04f * r * f, -1.28f * r * f, 0.98f * r * f, -0.3f * r)
        canvas.drawPath(path2, stroke)
    }

    private fun bobFront(canvas: Canvas, r: Float, ea: Float) {
        val pal = tone(NOIR)
        val sh = gradient(-1.05f * r, 0.95f * r, pal)
        capAndBangs(canvas, r, pal, BOB_BANGS, 0f, -0.66f, 0.42f, ea, bluntTip = 0.62f)
        // heavy side curtains cut at the chin, curving in towards it
        for ((i, side) in SIDES.withIndex()) {
            lock(lockPath, side * 0.6f * r, -0.8f * r, side * 1.08f * r, -0.4f * r, side * 1.12f * r, 0.32f * r, side * 0.82f * r, 0.9f * r, 0.34f * r, r, i * 1.6f, hang = 0.5f, bulge = 0.45f, tip = 0.3f * r, face = true)
            paint(canvas, lockPath, sh, ea)
            lockEdges(canvas, pal, ea, side)
        }
    }

    private fun lobFront(canvas: Canvas, r: Float, ea: Float) {
        val pal = tone(CARAMEL)
        val sh = gradient(-1.05f * r, 1.3f * r, pal)
        capAndBangs(canvas, r, pal, LOB_BANGS, 0.4f, -0.64f, 0.46f, ea, ringShift = 0.1f, bluntTip = 0.34f)
        // longer curtains, flicking outwards past the jaw
        for ((i, side) in SIDES.withIndex()) {
            val wob = sin(now / 1500f + i) * 0.04f
            lock(lockPath, side * 0.62f * r, -0.78f * r, side * (1.04f + wob) * r, -0.34f * r, side * (0.98f - wob) * r, 0.5f * r, side * 1.18f * r, 1.06f * r, 0.28f * r, r, i * 1.4f, bulge = 0.4f, tip = 0.2f * r, face = true)
            paint(canvas, lockPath, sh, ea)
            lockEdges(canvas, pal, ea, side)
        }
        // a slim barrette holding the short side of the parting
        if (!decor) return
        canvas.save()
        canvas.translate(0.66f * r, -0.72f * r)
        canvas.rotate(-26f)
        fill.shader = LinearGradient(0f, -0.04f * r, 0f, 0.04f * r, acc(CLIP_LIGHT, lighten = 0.35f), acc(CLIP_DARK), Shader.TileMode.CLAMP)
        fill.alpha = a255(ea)
        canvas.drawRoundRect(-0.2f * r, -0.04f * r, 0.2f * r, 0.04f * r, 0.04f * r, 0.04f * r, fill)
        fill.shader = null
        fill.color = Color.WHITE
        fill.alpha = a255(ea * 0.65f)
        canvas.drawRoundRect(-0.14f * r, -0.025f * r, 0.03f * r, -0.008f * r, 0.01f * r, 0.01f * r, fill)
        canvas.restore()
    }

    // ================================================================= dreads

    /**
     * One dreadlock: a chunky knotty rope from ([ax], [ay]) running [len] down, its tip drifting sideways
     * by [drift] on top of the style's sway. The knots are pinches in the width with a lit ridge on each
     * one; the tip is rounded off, never pointed. [wrap] (0 root … 1 tip, negative = none) puts a few
     * turns of colored thread around the lock at that point.
     */
    private fun dread(canvas: Canvas, r: Float, pal: Palette, ea: Float, ax: Float, ay: Float, len: Float, drift: Float, phase: Float, w: Float, wrap: Float = -1f) {
        hiddenLock = false
        val sway = hx(1f, phase, r) + sin(now / 1500f + phase) * 0.016f * r
        val end = ay + len + lagY * r
        cubicLine(ax, ay, ax + drift * 0.16f, ay + len * 0.4f, ax + drift * 0.68f + sway * 0.5f, ay + len * 0.76f, ax + drift + sway, end, 30)
        // knots of a roughly constant size, so short and long locks read as the same hair
        val bumps = (len / (0.34f * r)).toInt().coerceIn(2, 7)
        val w1 = w * 0.94f
        ropeOutline(lockPath, w, w1, bumps, DREAD_KNOT)
        paint(canvas, lockPath, LinearGradient(0f, ay - 0.3f * r, 0f, end, intArrayOf(pal.light, pal.mid, pal.dark, pal.deep), floatArrayOf(0f, 0.3f, 0.72f, 1f), Shader.TileMode.CLAMP), ea)
        // an outline all the way round keeps neighbouring locks apart instead of blurring into one mass
        stroke.shader = null
        stroke.color = pal.deep
        stroke.alpha = a255(ea * 0.5f)
        stroke.strokeWidth = dp(1.4f)
        canvas.drawPath(lockPath, stroke)
        for (k in 0 until bumps) {
            // the lit ridge of one knot, broken at the pinch before the next
            centerStroke(edgePath, (k + 0.16f) / bumps, (k + 0.62f) / bumps, -0.44f, w, w1, pow = 2f)
            stroke.color = pal.shine
            stroke.alpha = a255(ea * 0.32f)
            stroke.strokeWidth = dp(1.6f)
            canvas.drawPath(edgePath, stroke)
        }
        if (wrap >= 0f && decor) threadWrap(canvas, wrap, w, w1, bumps, ea)
    }

    /** A few slanted turns of thread wrapped around the current lock at [s] (0 root … 1 tip). */
    private fun threadWrap(canvas: Canvas, s: Float, w0: Float, w1: Float, bumps: Int, ea: Float) {
        stroke.shader = null
        for (k in 0 until 4) {
            val t = (s + k * 0.038f).coerceIn(0f, 0.95f)
            val idx = (t * lineN).toInt().coerceIn(0, lineN)
            val hw = ropeWidth(t, w0, w1, bumps, DREAD_KNOT) * 0.54f
            val a = lineA[idx]
            val nx = -sin(a) * hw
            val ny = cos(a) * hw
            // tilted along the lock, so the turns spiral instead of stacking as rings
            val lx = cos(a) * hw * 0.3f
            val ly = sin(a) * hw * 0.3f
            stroke.color = if (k % 2 == 0) acc(WRAP_MID) else acc(WRAP_LIGHT, lighten = 0.4f)
            stroke.alpha = a255(ea)
            stroke.strokeWidth = dp(2.6f)
            canvas.drawLine(lineX[idx] + nx - lx, lineY[idx] + ny - ly, lineX[idx] - nx + lx, lineY[idx] - ny + ly, stroke)
        }
    }

    /** The fan of locks hanging behind the head: longest in the middle, splaying outwards at the tips. */
    private fun dreadsBack(canvas: Canvas, r: Float, pal: Palette, ea: Float) {
        for ((i, spec) in DREAD_LOCKS.withIndex()) {
            val side = if (spec[0] < 0f) 0 else 1
            val tilt = -SIDES[side] * tails[side].x * 0.004f * r
            dread(canvas, r, pal, ea, spec[0] * r, spec[1] * r, spec[2] * r, spec[3] * r + tilt, i * 0.8f, spec[4] * r, wrap = if (i == 2 || i == 8) 0.44f else -1f)
        }
    }

    private fun dreadsFront(canvas: Canvas, r: Float, ea: Float) {
        val pal = tone(MOCHA)
        // the scalp first: a plain cap, no fringe locks of its own and no angel ring (dreads are matte)
        capAndBangs(canvas, r, pal, NO_BANGS, 0f, -0.66f, 0.46f, ea, ring = false)
        if (itemStyle.shows(K.BANGS)) {
            // locks parted from the crown and combed down over the scalp; [capAndBangs] left the cap clipped
            // to the head in `cap`, so they stop exactly at the hairline
            canvas.save()
            canvas.clipPath(cap)
            hiddenLock = false
            for (k in -4..4) {
                val t = k / 4f
                val x1 = t * 1.02f * r
                cubicLine(t * 0.14f * r, -1.04f * r, t * 0.5f * r, -1.02f * r, x1 * 0.96f, -0.86f * r, x1, -0.5f * r, 20)
                ropeOutline(lockPath, 0.19f * r, 0.21f * r, 3, DREAD_KNOT * 0.8f)
                paint(canvas, lockPath, LinearGradient(0f, -1.1f * r, 0f, -0.4f * r, pal.mid, pal.dark, Shader.TileMode.CLAMP), ea)
                stroke.shader = null
                stroke.color = pal.deep
                stroke.alpha = a255(ea * 0.5f)
                stroke.strokeWidth = dp(1.3f)
                canvas.drawPath(lockPath, stroke)
                centerStroke(edgePath, 0.12f, 0.62f, -0.42f, 0.19f * r, 0.21f * r)
                stroke.color = pal.shine
                stroke.alpha = a255(ea * 0.3f)
                canvas.drawPath(edgePath, stroke)
            }
            canvas.restore()
            // and the fringe: short locks over the forehead, cut at uneven lengths
            for ((k, spec) in DREAD_FRINGE.withIndex()) {
                dread(canvas, r, pal, ea, spec[0] * r, spec[1] * r, spec[2] * r, spec[3] * r, k * 1.3f, spec[4] * r, wrap = if (k == 4) 0.52f else -1f)
            }
        }
        // two strands per side falling in front of the shoulders
        if (!itemStyle.shows(K.LOCKS)) return
        for ((i, side) in SIDES.withIndex()) {
            dread(canvas, r, pal, ea, side * 0.92f * r, -0.5f * r, 1.74f * r, side * 0.22f * r, 3f + i, 0.17f * r, wrap = if (i == 1) 0.4f else -1f)
            dread(canvas, r, pal, ea, side * 1.06f * r, -0.18f * r, 1.4f * r, side * 0.26f * r, 5f + i, 0.15f * r)
        }
    }

    // ================================================================= mohawk

    private fun mohawkFront(canvas: Canvas, r: Float, ea: Float, coversTop: Boolean) {
        val pal = tone(NEON)
        // shaved sides: a stubbly layer hugging the crown that fades out towards the ears
        cap.reset()
        cap.moveTo(-1.3f * r, -1.4f * r)
        for (k in 0..16) {
            val xn = -1.1f + 2.2f * k / 16f
            cap.lineTo(xn * r, (-0.5f + 0.3f * xn * xn * xn * xn) * r)
        }
        cap.lineTo(1.3f * r, -1.4f * r)
        cap.close()
        clipCap(r)
        hiddenLock = false
        fill.shader = LinearGradient(0f, -1.05f * r, 0f, -0.34f * r, intArrayOf(pal.dark, pal.deep, Color.TRANSPARENT), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = a255(ea * 0.9f)
        canvas.drawPath(cap, fill)
        fill.shader = null
        canvas.save()
        canvas.clipPath(cap)
        stroke.shader = null
        stroke.color = pal.mid
        stroke.strokeWidth = dp(1.2f)
        for (k in 0 until 34) {
            val a = Math.toRadians((-178.0 + k * 10.2)).toFloat()
            val rr = (0.6f + 0.32f * ((k * 7) % 5) / 4f) * r
            val cx = cos(a) * rr
            val cy = sin(a) * rr * 0.92f - 0.2f * r
            stroke.alpha = a255(ea * 0.5f * (1f - ((cy + 0.9f * r) / (0.9f * r)).coerceIn(0f, 1f) * 0.75f))
            canvas.drawLine(cx, cy, cx + sin(a) * 0.05f * r, cy - cos(a) * 0.05f * r, stroke)
        }
        canvas.restore()
        if (coversTop) return
        // the crest
        val sh = gradient(-1.6f * r, -0.5f * r, pal)
        val lean = ahoge.x * 0.0025f + lagX * 0.8f
        for ((k, spec) in MOHAWK_SPIKES.withIndex()) {
            val t = spec[0]
            val x0 = t * 0.3f * r
            val y0 = -0.74f * r
            val tipX = (t * 0.6f + lean) * r
            val tipY = spec[1] * r - bounce.x * r * 0.1f
            lock(lockPath, x0, y0, x0 + (tipX - x0) * 0.3f, -1.0f * r, x0 + (tipX - x0) * 0.72f, tipY * 0.72f, tipX, tipY, spec[2] * r, r, k * 0.7f, hang = 0.45f, bulge = 0.12f)
            paint(canvas, lockPath, sh, ea)
            lockEdges(canvas, pal, ea, if (t < 0f) -1f else 1f)
            if (!decor) continue
            lensSlice(path3, 0.74f)
            fill.shader = LinearGradient(0f, tipY * 0.72f, 0f, tipY, acc(TIP_MID), acc(TIP_LIGHT, lighten = 0.45f), Shader.TileMode.CLAMP)
            fill.alpha = a255(ea)
            canvas.drawPath(path3, fill)
            fill.shader = null
        }
    }

    private companion object {
        val LONG = Palette(Color.rgb(30, 24, 66), Color.rgb(60, 46, 124), Color.rgb(100, 80, 194), Color.rgb(154, 136, 240), Color.rgb(228, 218, 255))
        val WAVY = Palette(Color.rgb(140, 62, 80), Color.rgb(202, 106, 114), Color.rgb(240, 148, 142), Color.rgb(255, 198, 178), Color.rgb(255, 240, 230))
        val TWIN = Palette(Color.rgb(10, 80, 102), Color.rgb(20, 130, 150), Color.rgb(50, 186, 196), Color.rgb(130, 228, 226), Color.rgb(222, 255, 250))
        val BRAID = Palette(Color.rgb(110, 60, 24), Color.rgb(166, 102, 42), Color.rgb(214, 150, 70), Color.rgb(246, 200, 122), Color.rgb(255, 244, 208))
        val PONY = Palette(Color.rgb(106, 16, 50), Color.rgb(170, 36, 78), Color.rgb(226, 78, 120), Color.rgb(255, 142, 172), Color.rgb(255, 224, 234))
        val BUN = Palette(Color.rgb(56, 30, 18), Color.rgb(102, 60, 36), Color.rgb(156, 98, 60), Color.rgb(208, 152, 104), Color.rgb(255, 222, 176))
        val SAKURA = Palette(Color.rgb(116, 56, 128), Color.rgb(176, 100, 180), Color.rgb(228, 152, 222), Color.rgb(250, 200, 240), Color.rgb(255, 242, 252))
        val MINT = Palette(Color.rgb(14, 86, 70), Color.rgb(28, 138, 108), Color.rgb(76, 196, 156), Color.rgb(154, 238, 200), Color.rgb(232, 255, 244))
        val GOLD = Palette(Color.rgb(146, 90, 16), Color.rgb(206, 146, 34), Color.rgb(244, 196, 72), Color.rgb(255, 230, 146), Color.rgb(255, 250, 222))
        val SILVER = Palette(Color.rgb(74, 68, 118), Color.rgb(132, 128, 176), Color.rgb(190, 188, 224), Color.rgb(230, 230, 250), Color.rgb(255, 255, 255))
        val NOIR = Palette(Color.rgb(30, 34, 74), Color.rgb(52, 60, 118), Color.rgb(86, 96, 158), Color.rgb(140, 152, 216), Color.rgb(226, 232, 255))
        val CARAMEL = Palette(Color.rgb(90, 52, 26), Color.rgb(140, 86, 44), Color.rgb(196, 134, 74), Color.rgb(238, 188, 130), Color.rgb(255, 238, 210))
        val MOCHA = Palette(Color.rgb(32, 20, 14), Color.rgb(70, 46, 32), Color.rgb(110, 74, 52), Color.rgb(158, 116, 84), Color.rgb(220, 186, 152))
        val NEON = Palette(Color.rgb(92, 10, 58), Color.rgb(160, 24, 96), Color.rgb(226, 52, 138), Color.rgb(255, 120, 190), Color.rgb(255, 212, 240))

        /** Symmetric bottom edge (quad control/end pairs, right → left) with [n] pointed clumps per half. */
        fun clumpedBottom(hw: Float, y: Float, depth: Float, n: Int): FloatArray {
            val right = ArrayList<Float>()
            for (j in 0 until n) {
                val xa = hw * (1f - j / n.toFloat())
                val xb = hw * (1f - (j + 1) / n.toFloat())
                val xm = (xa + xb) / 2f
                val tip = y + depth * (0.7f + 0.3f * ((j * 5 + 1) % 3) / 2f)
                val half = (xa - xb) / 2f
                right += listOf(xm + half * 0.3f, y + depth * 0.55f, xm, tip)
                right += listOf(xm - half * 0.3f, y + depth * 0.55f, xb, y)
            }
            val all = ArrayList<Float>(right)
            val pairs = right.size / 4
            for (k in pairs - 1 downTo 0) {
                val cx = -right[k * 4]
                val cy = right[k * 4 + 1]
                val ex = if (k == 0) -hw else -right[k * 4 - 2]
                val ey = if (k == 0) y else right[k * 4 - 1]
                all += listOf(cx, cy, ex, ey)
            }
            return all.toFloatArray()
        }

        val RINGLET_BACK = floatArrayOf(-0.98f, -0.3f)
        val RINGLET_SIDE = floatArrayOf(1.12f, 0.2f, 1.18f, 0.65f, 1.1f, 1.0f)
        val RINGLET_BOTTOM = clumpedBottom(1.1f, 1.0f, 0.14f, 5)
        val LAYER_BACK = floatArrayOf(-0.98f, -0.3f)
        val LAYER_SIDE = floatArrayOf(1.14f, 0.1f, 1.2f, 0.5f, 1.16f, 0.86f)
        val LAYER_BOTTOM = clumpedBottom(1.16f, 0.86f, 0.24f, 4)

        /** Long back curtain: start point (left, mirrored for the right). */
        val LONG_BACK = floatArrayOf(-0.98f, -0.3f)
        /** Right side of the curtain, top → bottom: cubic (c1, c2, end) triples, in r. */
        val LONG_SIDE = floatArrayOf(1.14f, 0.25f, 1.24f, 0.95f, 1.2f, 1.5f)
        /** Bottom edge, right → left: quad (control, end) pairs; the ends alternate tips and notches. */
        val LONG_BOTTOM = floatArrayOf(
            1.16f, 1.66f, 1.0f, 1.72f, 0.9f, 1.62f, 0.86f, 1.5f, 0.82f, 1.72f, 0.66f, 1.8f, 0.56f, 1.66f, 0.5f, 1.52f,
            0.44f, 1.66f, 0.3f, 1.7f, 0.22f, 1.6f, 0.18f, 1.5f, 0.12f, 1.76f, -0.02f, 1.84f, -0.12f, 1.66f, -0.18f, 1.52f,
            -0.24f, 1.7f, -0.38f, 1.74f, -0.48f, 1.62f, -0.52f, 1.5f, -0.58f, 1.72f, -0.72f, 1.78f, -0.84f, 1.64f, -0.88f, 1.5f,
            -0.94f, 1.66f, -1.04f, 1.7f, -1.14f, 1.62f, -1.2f, 1.5f
        )
        val WAVY_BACK = floatArrayOf(-0.98f, -0.3f)
        val WAVY_SIDE = floatArrayOf(1.2f, 0.0f, 1.26f, 0.35f, 1.12f, 0.62f, 1.0f, 0.85f, 1.3f, 1.0f, 1.32f, 1.3f, 1.34f, 1.55f, 1.16f, 1.72f, 1.0f, 1.62f)
        val WAVY_BOTTOM = floatArrayOf(
            0.9f, 1.52f, 0.84f, 1.42f, 0.7f, 1.52f, 0.62f, 1.76f, 0.52f, 1.56f, 0.38f, 1.46f,
            0.26f, 1.56f, 0.12f, 1.78f, 0f, 1.56f, -0.12f, 1.46f, -0.26f, 1.56f, -0.38f, 1.76f,
            -0.52f, 1.56f, -0.62f, 1.44f, -0.76f, 1.54f, -0.84f, 1.7f, -0.94f, 1.62f, -1.0f, 1.62f
        )

        /** Bangs: (tip x, tip y, width, curl) in r. */
        val LONG_BANGS = floatArrayOf(
            -0.84f, -0.28f, 0.34f, -1.1f, -0.58f, -0.42f, 0.42f, -0.7f, -0.3f, -0.48f, 0.42f, -0.35f, -0.02f, -0.5f, 0.4f, 0f,
            0.27f, -0.48f, 0.42f, 0.35f, 0.56f, -0.43f, 0.42f, 0.7f, 0.83f, -0.28f, 0.34f, 1.1f
        )
        val WAVY_BANGS = floatArrayOf(
            -0.88f, -0.2f, 0.4f, -1.4f, -0.6f, -0.36f, 0.46f, -1.0f, -0.3f, -0.45f, 0.44f, -0.65f, 0.0f, -0.5f, 0.4f, -0.35f,
            0.46f, -0.52f, 0.34f, 0.35f, 0.78f, -0.34f, 0.34f, 0.9f
        )
        val TWIN_BANGS = floatArrayOf(
            -0.84f, -0.28f, 0.34f, -1.1f, -0.58f, -0.43f, 0.42f, -0.7f, -0.3f, -0.49f, 0.4f, -0.4f, -0.08f, -0.44f, 0.3f, -0.1f,
            0.14f, -0.46f, 0.32f, 0.2f, 0.4f, -0.5f, 0.42f, 0.5f, 0.66f, -0.42f, 0.4f, 0.8f, 0.86f, -0.26f, 0.3f, 1.1f
        )
        val BRAID_BANGS = floatArrayOf(
            -0.8f, -0.32f, 0.38f, -1.0f, -0.5f, -0.46f, 0.44f, -0.5f, -0.18f, -0.5f, 0.42f, -0.15f,
            0.14f, -0.5f, 0.42f, 0.15f, 0.46f, -0.46f, 0.44f, 0.5f, 0.78f, -0.32f, 0.38f, 1.0f
        )
        val PONY_BANGS = floatArrayOf(
            0.88f, -0.2f, 0.4f, 1.4f, 0.6f, -0.36f, 0.46f, 1.0f, 0.3f, -0.45f, 0.44f, 0.65f, 0.0f, -0.5f, 0.4f, 0.35f,
            -0.46f, -0.52f, 0.34f, -0.35f, -0.78f, -0.34f, 0.34f, -0.9f
        )
        val BUN_BANGS = floatArrayOf(
            -0.66f, -0.44f, 0.2f, -0.7f, -0.34f, -0.5f, 0.2f, -0.25f, 0.02f, -0.52f, 0.18f, 0.05f, 0.36f, -0.5f, 0.2f, 0.35f, 0.68f, -0.44f, 0.2f, 0.7f
        )

        val BUNS_BANGS = floatArrayOf(
            -0.86f, -0.26f, 0.32f, -1.2f, -0.6f, -0.42f, 0.42f, -0.75f, -0.3f, -0.5f, 0.42f, -0.35f, 0.0f, -0.42f, 0.34f, 0f,
            0.3f, -0.5f, 0.42f, 0.35f, 0.6f, -0.42f, 0.42f, 0.75f, 0.86f, -0.26f, 0.32f, 1.2f
        )
        val LAYER_BANGS = floatArrayOf(
            -0.9f, -0.18f, 0.3f, -1.3f, -0.64f, -0.44f, 0.4f, -0.8f, -0.38f, -0.34f, 0.32f, -0.5f, -0.1f, -0.52f, 0.38f, -0.1f,
            0.18f, -0.4f, 0.32f, 0.3f, 0.44f, -0.5f, 0.4f, 0.6f, 0.7f, -0.32f, 0.36f, 0.9f, 0.92f, -0.16f, 0.28f, 1.3f
        )
        /** Twin tail locks relative to the root, right side (x mirrored): c1, c2, tip, width. Back locks first. */
        val TAIL_LOCKS = arrayOf(
            floatArrayOf(0.48f, -0.02f, 0.9f, 0.95f, 0.78f, 1.78f, 0.3f),
            floatArrayOf(0.34f, 0.06f, 0.52f, 1.0f, 0.28f, 1.74f, 0.28f),
            floatArrayOf(0.42f, -0.12f, 0.78f, 0.9f, 0.52f, 1.98f, 0.44f)
        )
        /** Ponytail locks relative to the root (up and over to the right, then down). */
        val PONY_LOCKS = arrayOf(
            floatArrayOf(0.5f, -0.3f, 1.05f, 0.4f, 0.72f, 1.8f, 0.26f),
            floatArrayOf(0.72f, -0.46f, 1.36f, 0.2f, 1.22f, 1.72f, 0.24f),
            floatArrayOf(0.62f, -0.42f, 1.22f, 0.25f, 0.96f, 2.02f, 0.42f)
        )

        /** Styles whose forehead is drawn with curls or roots instead of pointed bangs. */
        val NO_BANGS = FloatArray(0)
        /** Blunt fringe: every tip cut to nearly the same height. */
        val BOB_BANGS = floatArrayOf(
            -0.86f, -0.3f, 0.36f, -0.9f, -0.58f, -0.36f, 0.44f, -0.45f, -0.28f, -0.38f, 0.44f, -0.2f, 0.02f, -0.38f, 0.44f, 0.1f,
            0.32f, -0.37f, 0.44f, 0.35f, 0.6f, -0.35f, 0.44f, 0.6f, 0.86f, -0.3f, 0.36f, 0.9f
        )
        /** Side-swept fringe of the long bob (parting on the right). */
        val LOB_BANGS = floatArrayOf(
            -0.9f, -0.16f, 0.34f, -1.5f, -0.62f, -0.34f, 0.42f, -1.1f, -0.32f, -0.44f, 0.44f, -0.8f, 0.0f, -0.48f, 0.44f, -0.5f,
            0.36f, -0.44f, 0.4f, -0.1f, 0.68f, -0.34f, 0.36f, 0.6f
        )
        /**
         * Dreadlocks hanging behind: root (x, y), length, tip drift and width, in r. Eleven of them around
         * the crown, longest in the middle and splaying outwards, with the lengths nudged off the symmetry
         * so the ends don't line up in a neat arc.
         */
        val DREAD_LOCKS = arrayOf(
            floatArrayOf(-1.04f, -0.06f, 1.3f, -0.44f, 0.18f),
            floatArrayOf(-0.98f, -0.4f, 1.6f, -0.4f, 0.2f),
            floatArrayOf(-0.84f, -0.68f, 2.06f, -0.34f, 0.19f),
            floatArrayOf(-0.6f, -0.88f, 2.18f, -0.26f, 0.21f),
            floatArrayOf(-0.3f, -1.0f, 2.44f, -0.16f, 0.2f),
            floatArrayOf(0f, -1.04f, 2.3f, 0.02f, 0.19f),
            floatArrayOf(0.3f, -1.0f, 2.46f, 0.18f, 0.21f),
            floatArrayOf(0.6f, -0.88f, 2.12f, 0.26f, 0.19f),
            floatArrayOf(0.84f, -0.68f, 1.98f, 0.34f, 0.2f),
            floatArrayOf(0.98f, -0.4f, 1.68f, 0.4f, 0.19f),
            floatArrayOf(1.04f, -0.06f, 1.24f, 0.44f, 0.18f)
        )
        /** The dreadlock fringe over the forehead, same columns as [DREAD_LOCKS] (roots hide under the cap). */
        val DREAD_FRINGE = arrayOf(
            floatArrayOf(-0.88f, -0.68f, 0.34f, -0.14f, 0.16f),
            floatArrayOf(-0.6f, -0.84f, 0.44f, -0.1f, 0.18f),
            floatArrayOf(-0.3f, -0.94f, 0.6f, -0.05f, 0.17f),
            floatArrayOf(0.02f, -0.96f, 0.5f, 0.02f, 0.18f),
            floatArrayOf(0.34f, -0.92f, 0.56f, 0.07f, 0.17f),
            floatArrayOf(0.64f, -0.82f, 0.4f, 0.13f, 0.18f),
            floatArrayOf(0.9f, -0.66f, 0.3f, 0.18f, 0.16f)
        )
        /** Crest spikes, centre outwards: position across the crest (−1…1), tip height and width, in r. */
        val MOHAWK_SPIKES = arrayOf(
            floatArrayOf(-1f, -1.2f, 0.15f),
            floatArrayOf(1f, -1.16f, 0.15f),
            floatArrayOf(-0.58f, -1.46f, 0.17f),
            floatArrayOf(0.62f, -1.42f, 0.17f),
            floatArrayOf(-0.2f, -1.66f, 0.19f),
            floatArrayOf(0.26f, -1.6f, 0.19f),
            floatArrayOf(0.03f, -1.76f, 0.2f)
        )

        /** How deeply a dreadlock is pinched between its knots. */
        const val DREAD_KNOT = 0.16f
        val WRAP_MID = Color.rgb(236, 110, 150)
        val WRAP_LIGHT = Color.rgb(255, 196, 214)
        val TIP_MID = Color.rgb(52, 232, 180)
        val TIP_LIGHT = Color.rgb(170, 255, 230)
        val CLIP_LIGHT = Color.rgb(255, 170, 210)
        val CLIP_DARK = Color.rgb(226, 70, 140)
        val BOW_LIGHT = Color.rgb(255, 160, 214)
        val BOW_MID = Color.rgb(236, 72, 153)
        val BOW_DARK = Color.rgb(150, 20, 92)
        val BOW_LINE = Color.rgb(110, 10, 70)
        val TIE_LIGHT = Color.rgb(255, 190, 220)
        val TIE_DARK = Color.rgb(214, 80, 146)
        val SCRUNCH_LIGHT = Color.rgb(240, 230, 255)
        val SCRUNCH_MID = Color.rgb(196, 176, 250)
        val SCRUNCH_DARK = Color.rgb(130, 100, 210)
        val PIN_LIGHT = Color.rgb(255, 222, 120)
        val PIN_DARK = Color.rgb(196, 130, 30)
        val PIN_GEM = Color.rgb(34, 211, 238)
        val PEARL = Color.rgb(250, 236, 255)
        val PEARL_SHADE = Color.rgb(196, 160, 222)
        val FLOWER_IN = Color.rgb(255, 255, 255)
        val FLOWER_OUT = Color.rgb(255, 170, 206)
        val FLOWER_CENTER = Color.rgb(255, 204, 80)
    }
}
