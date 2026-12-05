package com.linguacall.app.avatar.ui

import android.graphics.Canvas
import android.graphics.Color
import com.linguacall.app.avatar.ui.AvatarPose.Companion as P
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Custom animations as JSON: an expression clip described as keyframes over the avatar's pose parameters plus a few timed effects
 * (sparkles, hearts, tears…). An AI (or a person) writes the JSON, the lab imports it, and it plays like a built-in expression.
 * Port of the web app's `js/avatarClipJson.js` — the two apply the same rules, so an animation that imports there imports here.
 *
 * No new drawing happens here: a clip only moves what the avatar already has (eyes, brows, mouth, tilt, squash…) and places effects
 * from the fixed effect library. That is what makes it something an AI can get right.
 *
 *   { "version": 1, "animations": [ {
 *       "id": "sulk", "name": "Sulking", "durationMs": 2400,
 *       "pose": { "TILT": [[300, -6], [1900, -6]], "MOUTH_ALPHA": [[200, 1], [2000, 1]],
 *                 "SCALE_Y": { "keys": [[0, 1], [300, 0.96]], "wave": { "amp": 0.01, "period": 800 } } },
 *       "fx": [ { "type": "sweat", "start": 600, "end": 1800, "from": { "x": -0.8, "y": -0.3, "size": 0.15 }, "to": { "y": 0.1 } } ]
 *   } ] }
 *
 * Pose units: positions/sizes are fractions of the avatar's visual size, angles degrees ([POSE_SPEC]). Effect positions/sizes are in
 * HEAD RADII (the head is a circle of radius 1 centred on (0,0); x right, y DOWN).
 *
 * A parsed animation is a clean [JSONObject] (only known fields, clamped values) that round-trips through JSON, so it can be stored
 * as text and parsed again.
 */
internal object AvatarClipJson {

    const val MIN_MS = 600
    const val MAX_MS = 8000
    const val MAX_KEYS = 32
    const val MAX_TRACKS = 48
    const val MAX_FX = 24
    const val MAX_REPEAT = 8
    const val MAX_NAME = 40

    /** Every parameter a clip may move: allowed range (a little wider than the built-in clips use) and what it does. */
    class PoseParam(val index: Int, val lo: Double, val hi: Double, val doc: String)

    val POSE_SPEC: LinkedHashMap<String, PoseParam> = linkedMapOf(
        "BODY_X" to PoseParam(P.BODY_X, -0.08, 0.08, "shift the whole avatar sideways (fraction of avatar size; + = right). Built-in clips use ±0.05"),
        "BODY_Y" to PoseParam(P.BODY_Y, -0.1, 0.06, "shift the whole avatar vertically (- = UP, a jump is about -0.07, a slump +0.03)"),
        "SCALE_X" to PoseParam(P.SCALE_X, 0.85, 1.2, "body width; squash & stretch. 1 = normal"),
        "SCALE_Y" to PoseParam(P.SCALE_Y, 0.8, 1.2, "body height; 0.87 = squashed, 1.13 = stretched. 1 = normal"),
        "TILT" to PoseParam(P.TILT, -20.0, 20.0, "head tilt in degrees (+ = clockwise, to the right). Built-in clips use ±13"),
        "GLOW" to PoseParam(P.GLOW, -0.7, 0.8, "brightness of the aura behind the avatar (- dims it, + brightens)"),
        "GLOW_PINK" to PoseParam(P.GLOW_PINK, 0.0, 1.0, "tints the aura pink (love)"),
        "GLOW_RED" to PoseParam(P.GLOW_RED, 0.0, 1.0, "tints the aura red (anger)"),
        "LOOK_X" to PoseParam(P.LOOK_X, -0.06, 0.06, "moves the whole face (eyes, brows, mouth) sideways, a little: ±0.045 is a clear glance"),
        "LOOK_Y" to PoseParam(P.LOOK_Y, -0.06, 0.06, "moves the whole face vertically (- = up)"),
        "OPEN_L" to PoseParam(P.OPEN_L, 0.0, 1.0, "left eye openness: 1 open, 0 closed (a blink is a quick 1→0→1)"),
        "OPEN_R" to PoseParam(P.OPEN_R, 0.0, 1.0, "right eye openness (the avatar's right)"),
        "SMILE_L" to PoseParam(P.SMILE_L, 0.0, 1.0, "left eye turns into a happy arc ^"),
        "SMILE_R" to PoseParam(P.SMILE_R, 0.0, 1.0, "right eye turns into a happy arc ^ (wink = only one of them)"),
        "CHEVRON_L" to PoseParam(P.CHEVRON_L, 0.0, 1.3, "left eye becomes a > laughing chevron"),
        "CHEVRON_R" to PoseParam(P.CHEVRON_R, 0.0, 1.3, "right eye becomes a < laughing chevron"),
        "SAD_LID" to PoseParam(P.SAD_LID, -0.7, 0.8, "eyelid slant: + = sad/droopy lids, - = angry/narrowed lids"),
        "EYE_SCALE" to PoseParam(P.EYE_SCALE, 0.8, 1.3, "eye size (1 = normal; 1.2 = wide, 0.88 = narrowed)"),
        "EYE_ROUND" to PoseParam(P.EYE_ROUND, 0.0, 1.0, "eyes morph from tall pills (0) to round (1)"),
        "PUPIL" to PoseParam(P.PUPIL, 0.0, 1.3, "show pupils inside the eyes (0 = plain white pills)"),
        "PUPIL_SIZE" to PoseParam(P.PUPIL_SIZE, 0.4, 1.4, "pupil size, rest 1 (needs PUPIL>0)"),
        "PUPIL_X" to PoseParam(P.PUPIL_X, -1.0, 1.0, "pupils look sideways inside the eyes (needs PUPIL>0)"),
        "PUPIL_Y" to PoseParam(P.PUPIL_Y, -0.4, 0.5, "pupils look up (-) / down (+) (needs PUPIL>0)"),
        "SHINE" to PoseParam(P.SHINE, 0.0, 1.0, "sparkly highlight in the eyes (needs PUPIL>0)"),
        "HEART" to PoseParam(P.HEART, 0.0, 1.3, "eyes become hearts (1 = full hearts)"),
        "STAR" to PoseParam(P.STAR, 0.0, 1.3, "eyes become stars"),
        "TEAR_WELL" to PoseParam(P.TEAR_WELL, 0.0, 1.0, "tears welling at the bottom of the eyes"),
        "BROW_ALPHA" to PoseParam(P.BROW_ALPHA, 0.0, 1.0, "brows visible? (they are hidden at rest: set 1 to show any brow)"),
        "BROW_L_Y" to PoseParam(P.BROW_L_Y, -0.03, 0.09, "left brow height (+ = raised)"),
        "BROW_R_Y" to PoseParam(P.BROW_R_Y, -0.03, 0.09, "right brow height (+ = raised)"),
        "BROW_L_ANGLE" to PoseParam(P.BROW_L_ANGLE, -30.0, 32.0, "left brow angle in degrees (- = angry, inner end down; + = worried/sad)"),
        "BROW_R_ANGLE" to PoseParam(P.BROW_R_ANGLE, -30.0, 32.0, "right brow angle in degrees (- = angry; + = worried)"),
        "MOUTH_ALPHA" to PoseParam(P.MOUTH_ALPHA, 0.0, 1.0, "mouth visible? (hidden at rest: set 1 to show ANY mouth; the other MOUTH_* do nothing without it)"),
        "MOUTH_W" to PoseParam(P.MOUTH_W, 0.35, 1.7, "mouth width, rest 1"),
        "MOUTH_SMILE" to PoseParam(P.MOUTH_SMILE, -1.0, 1.1, "mouth curve: + smile, - frown"),
        "MOUTH_OPEN" to PoseParam(P.MOUTH_OPEN, 0.0, 1.5, "how open the mouth is (0.3 small, 0.7 open, 1.2 wide laugh)"),
        "MOUTH_ROUND" to PoseParam(P.MOUTH_ROUND, 0.0, 1.0, "mouth becomes an \"o\" (surprise)"),
        "MOUTH_X" to PoseParam(P.MOUTH_X, -0.03, 0.03, "mouth shifted sideways"),
        "MOUTH_SKEW" to PoseParam(P.MOUTH_SKEW, -0.7, 0.9, "one mouth corner higher (smirk); the sign picks the side"),
        "MOUTH_WAVE" to PoseParam(P.MOUTH_WAVE, -0.3, 1.1, "wobbly nervous mouth line"),
        "MOUTH_CAT" to PoseParam(P.MOUTH_CAT, 0.0, 1.0, "cat mouth :3"),
        "TEETH" to PoseParam(P.TEETH, 0.0, 1.0, "show teeth in an open mouth"),
        "GRIMACE" to PoseParam(P.GRIMACE, 0.0, 1.0, "clenched-teeth mouth"),
        "TONGUE" to PoseParam(P.TONGUE, 0.0, 1.3, "tongue sticks out (needs MOUTH_ALPHA)"),
        "TONGUE_ANGLE" to PoseParam(P.TONGUE_ANGLE, -45.0, 45.0, "tongue angle in degrees"),
        "TONGUE_SIDE" to PoseParam(P.TONGUE_SIDE, -0.2, 0.9, "tongue pokes out towards a corner"),
        "BLUSH" to PoseParam(P.BLUSH, 0.0, 1.0, "pink cheeks"),
        "FLUSH" to PoseParam(P.FLUSH, 0.0, 1.0, "the whole face reddens (embarrassed or angry)"),
        "SHADES" to PoseParam(P.SHADES, 0.0, 1.0, "sunglasses visible (drop them in with SHADES_Y)"),
        "SHADES_Y" to PoseParam(P.SHADES_Y, -0.45, 0.05, "sunglasses height: -0.42 above the head, 0 on the eyes"),
        "GLINT" to PoseParam(P.GLINT, 0.0, 1.0, "a shine sweeps across the glasses as this goes 0→1"),
        "NERD_GLASSES" to PoseParam(P.NERD_GLASSES, 0.0, 1.0, "round nerd glasses fade in"),
        "EARS" to PoseParam(P.EARS, -1.1, 1.3, "ears perk (+1) or droop (-1). Only moves when the avatar wears ears/horns/animal headwear")
    )

    private const val WATER_HIT_LEAD_MS = 230
    private const val WATER_HIT_TAIL_MS = 640

    /** A numeric extra field / interpolated value: default, range, whole numbers only. */
    private class F(val def: Double, val min: Double, val max: Double, val int: Boolean = false)

    /** An extra field that takes one of a fixed list of values (numbers or strings). */
    private class E(val values: List<Any>, val def: Any)

    private class FxSpec(
        val rot: Boolean = false,
        val color: Boolean = false,
        val kind: String = "symbol",
        val interp: Map<String, F> = emptyMap(),
        val fields: Map<String, Any> = emptyMap(), // F or E
        val doc: String
    )

    private val FX_TYPES: LinkedHashMap<String, FxSpec> = linkedMapOf(
        "sparkle" to FxSpec(rot = true, color = true, doc = "a four-point twinkle star"),
        "heart" to FxSpec(rot = true, doc = "a floating heart"),
        "question" to FxSpec(rot = true, doc = "a \"?\" mark"),
        "sweat" to FxSpec(doc = "a sweat drop"),
        "tear" to FxSpec(doc = "a tear drop"),
        "puff" to FxSpec(doc = "a white steam/dust puff"),
        "zzz" to FxSpec(rot = true, doc = "a \"Z\" sleep letter"),
        "bubble" to FxSpec(doc = "a thought/soap bubble (size = radius)"),
        "dot" to FxSpec(color = true, doc = "a small filled dot (size = radius)"),
        "anger" to FxSpec(doc = "an anger vein mark"),
        "tension" to FxSpec(rot = true, doc = "nervous tension lines"),
        "squiggle" to FxSpec(color = true, doc = "a wavy line (size = width)"),
        "burst" to FxSpec(interp = mapOf("length" to F(0.2, 0.02, 1.0)), doc = "radial speed lines around the head, as in surprise (size = radius ~1.0-1.2, length = line length; x and y are ignored)"),
        "water_drop" to FxSpec(rot = true, color = true, interp = mapOf("stretch" to F(1.35, 1.0, 3.0)), doc = "ONE clear, realistic water drop (size = radius, stretch elongates it upwards, rot 0 = hanging down). For lots of water use water_hit / water_drips instead"),
        "puddle" to FxSpec(interp = mapOf("flat" to F(0.3, 0.1, 1.0)), doc = "a small puddle (size = half width, flat = height / width)"),
        "tear_stream" to FxSpec(interp = mapOf("length" to F(1.0, 0.0, 3.0)), fields = mapOf("side" to E(listOf(-1, 1), 1)), doc = "a waterfall of tears pouring from an eye (size = width; grow \"length\" from 0; side -1 = left eye, 1 = right eye)"),
        "drool" to FxSpec(interp = mapOf("length" to F(0.0, 0.0, 1.0)), doc = "a strand of drool ending in a bead (size = bead radius, grow \"length\")"),
        "cheek_puff" to FxSpec(doc = "a puffed-up cheek bulge (size = radius)"),
        "sleep_bubble" to FxSpec(doc = "a glossy snot / sleep bubble (size = radius)"),
        "hand" to FxSpec(rot = true, fields = mapOf("shape" to E(listOf("point", "fist"), "point"), "side" to E(listOf("left", "right"), "left")), doc = "a glove hand that appears (size = palm radius; the avatar's own hand on that side hides meanwhile)"),
        "water_hit" to FxSpec(
            kind = "water_hit", color = true,
            fields = mapOf("hold" to F(240.0, 0.0, 1500.0, true), "arc" to F(-0.4, -2.0, 2.0), "power" to F(1.0, 0.4, 2.0), "spray" to F(1.0, 0.0, 2.0), "seed" to F(0.0, 0.0, 99.0, true)),
            doc = "A JET OF WATER hits the face: the app's own Splash. A stream flies from \"from\" to \"to\", then bursts into a white splash crown and a physics spray of droplets. from/to are {x,y} (from may be far off-screen like x 3.4; \"to\" is the impact point on the face and follows the head tilt). start = when the jet is launched; it hits 230 ms later, keeps hitting for \"hold\" ms, and everything is over ~640 ms after that (end is computed). Vary: from/to (side, height), hold, arc (negative bows the jet upward), power (size), spray (amount of droplets), seed (droplet pattern)"
        ),
        "water_drips" to FxSpec(
            kind = "water_drips", color = true,
            fields = mapOf("drops" to F(12.0, 1.0, 24.0, true), "speed" to F(1.0, 0.0, 2.0), "size" to F(1.0, 0.4, 2.0), "seed" to F(0.0, 0.0, 99.0, true)),
            doc = "WET DROPS on the face: clear drops grow, then some run down leaving wet trails and fall off the chin (the app's own Splash). Lives from start to end (fades in 40 ms, out 800 ms by default). \"area\" = { x0, x1, y0, y1 } in head radii where drops may appear (default: the whole face); drops = how many; speed = how fast they run (0 = they just sit); size; seed"
        )
    )

    val FX_COLORS: Map<String, String> = linkedMapOf(
        "gold" to "#ffcc5c", "cyan" to "#67e8f9", "pink" to "#f98ad4", "lavender" to "#c4b5fd", "white" to "#ffffff",
        "red" to "#ef4444", "orange" to "#fb923c", "green" to "#34d399", "blue" to "#38bdf8", "purple" to "#a855f7"
    )

    private val HEX = Regex("^#([0-9a-fA-F]{3}|[0-9a-fA-F]{6})$")
    private val FX_FIELDS = setOf("type", "start", "end", "from", "to", "color", "ease", "fadeIn", "fadeOut", "count", "every", "layer", "note", "area")
    private val ANIM_FIELDS = setOf("id", "name", "durationMs", "pose", "fx", "note")
    private val EASES = listOf("smooth", "linear", "out", "in")

    private fun num(v: Any?): Double? = (v as? Number)?.toDouble()?.takeIf { it.isFinite() }
    private fun obj(v: Any?): JSONObject? = v as? JSONObject
    private fun round4(v: Double) = Math.round(v * 1e4) / 1e4

    class ParseResult(val animation: JSONObject?, val errors: List<String>, val warnings: List<String>)

    private fun restOf(name: String): Float = AvatarPose.NEUTRAL[POSE_SPEC.getValue(name).index]

    /** Validates and normalizes ONE animation: a clean copy (only known fields, clamped values), or null with the errors. */
    fun parseAnimation(raw: Any?): ParseResult {
        val errors = ArrayList<String>()
        val warnings = ArrayList<String>()
        val where0 = (raw as? JSONObject)?.optString("name")?.takeIf { raw.has("name") && raw.opt("name") is String }?.let { "\"$it\"" }.orEmpty()
        fun msg(where: String, m: String) = listOf(where0, if (where.isNotEmpty()) "$where:" else "", m).filter { it.isNotEmpty() }.joinToString(" ").trim()
        val err = { w: String, m: String -> errors.add(msg(w, m)); Unit }
        val warn = { w: String, m: String -> warnings.add(msg(w, m)); Unit }
        if (raw !is JSONObject) return ParseResult(null, listOf("an animation must be an object"), warnings)
        val unknown = raw.keys().asSequence().filter { it !in ANIM_FIELDS }.toList()
        if (unknown.isNotEmpty()) warn("", "unknown field(s) ignored: ${unknown.joinToString(", ")}")

        val idRaw = raw.opt("id")
        val id = (idRaw as? String)?.takeIf { Regex("^[a-z0-9_]{1,32}$").matches(it) }
        if (raw.has("id") && id == null) err("id", "must be 1-32 characters of a-z 0-9 _")
        val name = (raw.opt("name") as? String)?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_NAME)
        if (name == null) err("name", "is required (a short human-friendly title)")

        var durationMs = num(raw.opt("durationMs"))
        if (durationMs == null) {
            err("durationMs", "is required, in milliseconds")
            durationMs = MIN_MS.toDouble()
        } else if (durationMs < MIN_MS || durationMs > MAX_MS) {
            warn("durationMs", "${fmt(durationMs)} is outside $MIN_MS..$MAX_MS; clamped")
            durationMs = durationMs.coerceIn(MIN_MS.toDouble(), MAX_MS.toDouble())
        }
        val duration = Math.round(durationMs).toInt()

        // ---- pose tracks
        val pose = JSONObject()
        val poseRaw = raw.opt("pose")
        if (raw.has("pose") && !raw.isNull("pose") && poseRaw !is JSONObject) err("pose", "must be an object { PARAM: [[timeMs, value], …] }")
        val entries = (poseRaw as? JSONObject)?.keys()?.asSequence()?.toList().orEmpty()
        if (entries.size > MAX_TRACKS) err("pose", "at most $MAX_TRACKS parameters")
        for (param in entries.take(MAX_TRACKS)) {
            val where = "pose.$param"
            val spec = POSE_SPEC[param]
            if (spec == null) {
                err(where, "unknown parameter. Valid: ${POSE_SPEC.keys.joinToString(", ")}")
                continue
            }
            parseTrack((poseRaw as JSONObject).opt(param), where, duration, spec.lo, spec.hi, err, warn)?.let { pose.put(param, it) }
        }

        // ---- effects
        val fx = JSONArray()
        val fxRaw = raw.opt("fx")
        if (raw.has("fx") && !raw.isNull("fx") && fxRaw !is JSONArray) err("fx", "must be an array")
        val list = (fxRaw as? JSONArray)
        if (list != null && list.length() > MAX_FX) err("fx", "at most $MAX_FX effects")
        if (list != null) for (i in 0 until min(list.length(), MAX_FX)) parseFx(list.opt(i), "fx[$i]", duration, err, warn)?.let { fx.put(it) }

        if (pose.length() == 0 && fx.length() == 0 && errors.isEmpty()) err("", "has no \"pose\" tracks and no \"fx\": nothing would move")
        // things that silently do nothing are the classic AI mistake
        fun moved(vararg names: String) = names.any { n -> pose.optJSONObject(n)?.let { trackMoves(it, restOf(n).toDouble()) } == true }
        if (moved("MOUTH_SMILE", "MOUTH_OPEN", "MOUTH_W", "MOUTH_ROUND", "MOUTH_WAVE", "MOUTH_SKEW", "MOUTH_X", "TONGUE", "TEETH") && !moved("MOUTH_ALPHA", "MOUTH_CAT", "GRIMACE")) {
            warn("pose", "MOUTH_* parameters are used but MOUTH_ALPHA is not: the mouth is hidden at rest, so nothing will show. Animate MOUTH_ALPHA 0→1.")
        }
        if (moved("BROW_L_Y", "BROW_R_Y", "BROW_L_ANGLE", "BROW_R_ANGLE") && !moved("BROW_ALPHA")) {
            warn("pose", "BROW_* parameters are used but BROW_ALPHA is not: brows are hidden at rest. Animate BROW_ALPHA 0→1.")
        }
        if (moved("PUPIL_SIZE", "PUPIL_X", "PUPIL_Y", "SHINE") && !moved("PUPIL")) warn("pose", "PUPIL_* / SHINE need PUPIL>0 to be visible.")
        if (errors.isNotEmpty()) return ParseResult(null, errors, warnings)
        val out = JSONObject()
        if (id != null) out.put("id", id)
        out.put("name", name).put("durationMs", duration).put("pose", pose).put("fx", fx)
        return ParseResult(out, errors, warnings)
    }

    private fun fmt(d: Double): String = if (d == Math.floor(d) && abs(d) < 1e15) d.toLong().toString() else d.toString()

    /** A track is [[t, v], …] or { keys: [[t, v], …], wave?: { amp, period, phase?, from?, to? } }. */
    private fun parseTrack(spec: Any?, where: String, duration: Int, lo: Double, hi: Double, err: (String, String) -> Unit, warn: (String, String) -> Unit): JSONObject? {
        val o: JSONObject = when (spec) {
            is JSONArray -> JSONObject().put("keys", spec)
            is JSONObject -> spec
            else -> { err(where, "must be [[timeMs, value], …] or { \"keys\": […], \"wave\": {…} }"); return null }
        }
        val extra = o.keys().asSequence().filter { it != "keys" && it != "wave" }.toList()
        if (extra.isNotEmpty()) warn(where, "unknown field(s) ignored: ${extra.joinToString(", ")}")
        val out = JSONObject()
        var bad = false
        // a track may be a wave alone (no keys): its normalized form is { keys: [], wave } and must parse again
        val waveOnly = o.has("wave") && (!o.has("keys") || (o.opt("keys") as? JSONArray)?.length() == 0)
        if (!waveOnly) {
            val keys = o.opt("keys") as? JSONArray
            if (keys == null || keys.length() == 0) { err(where, "\"keys\" must be a non-empty array of [timeMs, value]"); return null }
            if (keys.length() > MAX_KEYS) { err(where, "at most $MAX_KEYS keyframes"); return null }
            var last = Double.NEGATIVE_INFINITY
            val clean = JSONArray()
            for (i in 0 until keys.length()) {
                val k = keys.opt(i) as? JSONArray
                val kt = if (k != null && k.length() == 2) num(k.opt(0)) else null
                val kv = if (k != null && k.length() == 2) num(k.opt(1)) else null
                if (kt == null || kv == null) { err(where, "keys[$i] must be [timeMs, value] (two numbers)"); bad = true; continue }
                if (kt < 0 || kt > duration) { err(where, "keys[$i] time ${fmt(kt)} is outside 0..$duration"); bad = true; continue }
                if (kt <= last) { err(where, "keys[$i] time ${fmt(kt)} must be greater than the previous key's time (${fmt(last)})"); bad = true; continue }
                last = kt
                var v = kv
                if (v < lo || v > hi) { warn(where, "value ${fmt(v)} at ${fmt(kt)}ms is outside ${fmt(lo)}..${fmt(hi)}; clamped"); v = v.coerceIn(lo, hi) }
                clean.put(JSONArray().put(Math.round(kt).toInt()).put(round4(v)))
            }
            out.put("keys", clean)
        } else {
            out.put("keys", JSONArray())
        }
        if (o.has("wave")) {
            val w = o.opt("wave") as? JSONObject
            val amp = w?.let { num(it.opt("amp")) }
            val period = w?.let { num(it.opt("period")) }
            if (w == null || amp == null || period == null || period < 60 || period > 8000) {
                err(where, "\"wave\" must be { amp, period (60-8000 ms), phase?, from?, to? }"); bad = true
            } else {
                val span = hi - lo
                val from = num(w.opt("from"))?.let { max(0.0, it) } ?: 0.0
                val to = num(w.opt("to"))?.let { min(duration.toDouble(), it) } ?: duration.toDouble()
                if (!(to > from)) {
                    err(where, "\"wave\": \"to\" must be after \"from\""); bad = true
                } else {
                    var a = amp
                    if (abs(a) > span) { warn(where, "wave amp ${fmt(a)} is larger than the parameter's whole range (${fmt(span)}); clamped"); a = Math.signum(a) * span }
                    out.put(
                        "wave",
                        JSONObject().put("amp", round4(a)).put("period", Math.round(period).toInt())
                            .put("phase", num(w.opt("phase"))?.let { it % 1.0 } ?: 0.0).put("from", Math.round(from).toInt()).put("to", Math.round(to).toInt())
                    )
                }
            }
        }
        return if (bad) null else out
    }

    private fun trackMoves(track: JSONObject, rest: Double): Boolean {
        val keys = track.optJSONArray("keys")
        if (keys != null) for (i in 0 until keys.length()) if (abs(keys.getJSONArray(i).getDouble(1) - rest) > 1e-4) return true
        return track.optJSONObject("wave")?.let { it.optDouble("amp", 0.0) != 0.0 } == true
    }

    private fun parseFx(f: Any?, where: String, duration: Int, err: (String, String) -> Unit, warn: (String, String) -> Unit): JSONObject? {
        if (f !is JSONObject) { err(where, "must be an object"); return null }
        var bad = false
        val fail = { m: String -> err(where, m); bad = true }
        val type = f.opt("type") as? String
        val spec = type?.let { FX_TYPES[it] }
        if (spec == null || type == null) { fail("unknown type ${if (f.has("type")) f.opt("type").let { if (it is String) "\"$it\"" else it.toString() } else "undefined"}. Valid: ${FX_TYPES.keys.joinToString(", ")}"); return null }
        val kind = spec.kind
        val extraFields = spec.fields.keys
        val unknown = f.keys().asSequence().filter { it !in FX_FIELDS && it !in extraFields }.toList()
        if (unknown.isNotEmpty()) warn(where, "unknown field(s) ignored: ${unknown.joinToString(", ")}")
        val out = JSONObject().put("type", type)

        // timing: water_hit is timed by itself (start only); everything else has start…end
        val startRaw = num(f.opt("start"))
        var start: Int? = null
        if (startRaw == null || startRaw < 0) fail("\"start\" must be a number of milliseconds (0 <= start < durationMs)") else { start = Math.round(startRaw).toInt(); out.put("start", start) }
        var end: Int? = null
        val endRaw = num(f.opt("end"))
        if (kind == "water_hit") {
            if (f.has("end")) warn(where, "\"end\" is ignored for water_hit: it ends by itself (launch + 230 ms + hold + ~640 ms)")
        } else if (endRaw == null || endRaw > duration || (start != null && endRaw <= start)) {
            fail("\"start\" and \"end\" must satisfy 0 <= start < end <= durationMs ($duration)")
        } else { end = Math.round(endRaw).toInt(); out.put("end", end) }

        // extra numeric / enum fields
        for ((key, def) in spec.fields) {
            val v = f.opt(key)
            if (def is E) {
                if (f.has(key) && !f.isNull(key) && !def.values.any { sameValue(it, v) }) fail("\"$key\" must be one of ${def.values.joinToString(", ") { if (it is String) "\"$it\"" else it.toString() }}")
                out.put(key, def.values.firstOrNull { sameValue(it, v) } ?: def.def)
            } else if (def is F) {
                if (f.has(key) && !f.isNull(key) && num(v) == null) { fail("\"$key\" must be a number"); continue }
                var x = num(v) ?: def.def
                if (x < def.min || x > def.max) { warn(where, "\"$key\"=${fmt(x)} is outside ${fmt(def.min)}..${fmt(def.max)}; clamped"); x = x.coerceIn(def.min, def.max) }
                if (def.int) out.put(key, Math.round(x).toInt()) else out.put(key, x)
            }
        }
        if (kind == "water_hit" && start != null && out.has("hold")) {
            val e = start + WATER_HIT_LEAD_MS + out.getInt("hold") + WATER_HIT_TAIL_MS
            end = e
            out.put("end", e)
            if (e > duration) fail("the water hit would end at $e ms (launch + $WATER_HIT_LEAD_MS + hold ${out.getInt("hold")} + $WATER_HIT_TAIL_MS), after durationMs $duration: start it earlier, shorten \"hold\", or lengthen the animation")
        }

        // positions
        val interp = spec.interp
        val keys = listOf(Triple("x", -4.0, 4.0), Triple("y", -4.0, 4.0), Triple("size", 0.01, 1.5), Triple("rot", -720.0, 720.0)) + interp.map { (k, d) -> Triple(k, d.min, d.max) }
        fun pt(p: Any?, field: String, required: Boolean): Map<String, Double>? {
            if (p == null || (p == JSONObject.NULL)) { if (required) fail("\"$field\" is required"); return null }
            if (p !is JSONObject) { fail("\"$field\" must be an object { x, y, size, rot? }"); return null }
            val r = LinkedHashMap<String, Double>()
            for ((k, lo, hi) in keys) {
                if (!p.has(k)) continue
                val v = num(p.opt(k))
                if (v == null) { fail("\"$field.$k\" must be a number"); continue }
                if (v < lo || v > hi) warn(where, "\"$field.$k\"=${fmt(v)} is outside ${fmt(lo)}..${fmt(hi)}; clamped")
                r[k] = v.coerceIn(lo, hi)
            }
            return r
        }
        if (kind == "water_hit") {
            val from = pt(f.opt("from"), "from", true)
            val to = pt(f.opt("to"), "to", true)
            if (from != null && (from["x"] == null || from["y"] == null)) fail("\"from\" needs x and y (where the jet comes from)")
            if (to != null && (to["x"] == null || to["y"] == null)) fail("\"to\" needs x and y (where the jet hits)")
            if (from != null && to != null && !bad) {
                out.put("from", JSONObject().put("x", from["x"]).put("y", from["y"]))
                out.put("to", JSONObject().put("x", to["x"]).put("y", to["y"]))
            }
        } else if (kind == "water_drips") {
            if (f.has("from") || f.has("to")) warn(where, "\"from\"/\"to\" are ignored for water_drips: use \"area\"")
            val a = if (f.has("area") && !f.isNull("area")) f.opt("area") else JSONObject()
            if (a !is JSONObject) fail("\"area\" must be { x0, x1, y0, y1 } in head radii") else {
                val area = JSONObject()
                for ((k, def) in listOf("x0" to -0.85, "x1" to 0.85, "y0" to -0.85, "y1" to 0.8)) {
                    if (a.has(k) && num(a.opt(k)) == null) fail("\"area.$k\" must be a number")
                    area.put(k, num(a.opt(k))?.coerceIn(-1.2, 1.2) ?: def)
                }
                out.put("area", area)
                if (area.getDouble("x1") < area.getDouble("x0") || area.getDouble("y1") < area.getDouble("y0")) fail("\"area\" needs x0 <= x1 and y0 <= y1")
            }
        } else {
            val from = pt(f.opt("from"), "from", true)
            val to = pt(f.opt("to"), "to", false)
            if (from != null && !bad && (from["x"] == null || from["y"] == null || from["size"] == null)) fail("\"from\" needs x, y and size")
            if (from != null) {
                val merged = JSONObject().put("rot", 0)
                interp.forEach { (k, d) -> merged.put(k, d.def) }
                from.forEach { (k, v) -> merged.put(k, v) }
                out.put("from", merged)
            }
            if (to != null) out.put("to", JSONObject().also { j -> to.forEach { (k, v) -> j.put(k, v) } })
        }

        if (f.has("color") && !f.isNull("color")) {
            val c = f.opt("color")
            if (!spec.color) warn(where, "\"color\" has no effect on $type")
            else if (c is String && FX_COLORS.containsKey(c)) out.put("color", c)
            else if (c is String && HEX.matches(c)) out.put("color", c.lowercase())
            else fail("\"color\" must be one of ${FX_COLORS.keys.joinToString(", ")} or \"#rrggbb\"")
        }
        val easeRaw = f.opt("ease")
        if (f.has("ease") && !f.isNull("ease") && easeRaw !in EASES) fail("\"ease\" must be one of ${EASES.joinToString(", ")}")
        out.put("ease", if (easeRaw in EASES) easeRaw else "smooth")
        val dur = if (end != null && start != null) end - start else 0
        for ((k, def) in listOf("fadeIn" to (if (kind == "water_drips") 40.0 else 150.0), "fadeOut" to (if (kind == "water_drips") 800.0 else 200.0))) {
            if (f.has(k) && !f.isNull(k) && num(f.opt(k)) == null) fail("\"$k\" must be a number of milliseconds")
            out.put(k, min(dur / 2.0, max(0.0, num(f.opt(k)) ?: def)))
        }
        if (f.has("count") || f.has("every")) {
            val count = num(f.opt("count"))
            val every = num(f.opt("every"))
            if (kind != "symbol") warn(where, "\"count\"/\"every\" are ignored for $type")
            else if (count == null || count < 1 || count > MAX_REPEAT || count != Math.floor(count)) fail("\"count\" must be an integer 1-$MAX_REPEAT")
            else if (every == null || every < 50) fail("\"every\" (ms between repeats) is required with \"count\" and must be >= 50")
            else if (start != null && start + (count - 1) * every + dur > duration) fail("the last repeat would end after durationMs; shorten \"every\"/\"end\" or lower \"count\"")
            else { out.put("count", count.toInt()); out.put("every", Math.round(every).toInt()) }
        }
        val layer = f.opt("layer")
        if (f.has("layer") && !f.isNull("layer") && layer != "front" && layer != "behind") fail("\"layer\" must be \"front\" or \"behind\"")
        out.put("layer", if (layer == "behind") "behind" else "front")
        return if (bad) null else out
    }

    private fun sameValue(a: Any, b: Any?): Boolean =
        if (a is Number && b is Number) a.toDouble() == b.toDouble() else a == b

    class AnimationsResult(val animations: List<JSONObject>, val errors: List<String>, val warnings: List<String>)

    /** Parses an export: { animations: […] }, a bare array, or one animation. Throws [IllegalArgumentException] ("JSON: …") on broken JSON. */
    fun parseAnimations(json: String): AnimationsResult {
        val root: Any = try {
            org.json.JSONTokener(json).nextValue()
        } catch (e: JSONException) {
            throw IllegalArgumentException("JSON: " + (e.message ?: "invalid"))
        }
        val items = ArrayList<Any?>()
        when (root) {
            is JSONObject -> {
                val arr = root.optJSONArray("animations")
                if (arr != null) for (i in 0 until arr.length()) items.add(arr.opt(i)) else items.add(root)
            }
            is JSONArray -> for (i in 0 until root.length()) items.add(root.opt(i))
        }
        val animations = ArrayList<JSONObject>()
        val errors = ArrayList<String>()
        val warnings = ArrayList<String>()
        if (items.isEmpty()) errors.add("no animations found — expected {\"version\": 1, \"animations\": [ … ]}")
        items.forEachIndexed { i, a ->
            val r = parseAnimation(a)
            r.errors.forEach { errors.add("animations[$i] $it") }
            r.warnings.forEach { warnings.add("animations[$i] $it") }
            r.animation?.let { animations.add(it) }
        }
        return AnimationsResult(animations, errors, warnings)
    }

    // ------------------------------------------------------------------------------------------------ playback

    private const val EDGE_EASE_MS = 500 // a track eases in from rest / back to rest over at most this long around its first / last key
    private const val HEAD_RADIUS_IN_U = 0.3f // the head core is 0.3 of the avatar's visual size (u): effect coordinates are head radii

    private fun clamp01(v: Float) = v.coerceIn(0f, 1f)

    private fun easeOf(name: String): (Float) -> Float = when (name) {
        "linear" -> { f -> clamp01(f) }
        "out" -> { f -> Ease.outCubic(f) }
        "in" -> { f -> Ease.inCubic(f) }
        else -> { f -> Ease.smooth(f) }
    }

    /** The same integer hash the built-in Splash uses for its droplet pattern (deterministic, so a clip looks identical every play). */
    private fun hash(k: Int, salt: Int): Float {
        var x = k * 374761393 + salt * 668265263
        x = (x xor (x ushr 13)) * 1274126177
        return ((x xor (x ushr 16)) and 0xffff) / 65535f
    }

    private fun cssColor(c: String): Int = Color.parseColor(FX_COLORS[c] ?: c)

    /** A jet of water hits the face (ported from the built-in Splash): stream, splash crown, physics spray. [r] = head radius in pixels. */
    private fun drawWaterHit(canvas: Canvas, t: Float, r: Float, fx: AvatarFxRenderer, f: JSONObject, headTilt: Float) {
        val start = f.getInt("start").toFloat()
        val hit = start + WATER_HIT_LEAD_MS
        val hold = f.getInt("hold").toFloat()
        val seed = f.getInt("seed")
        val power = f.getDouble("power").toFloat()
        val arcField = f.getDouble("arc").toFloat()
        val spray = f.getDouble("spray").toFloat()
        val to = f.getJSONObject("to")
        val from = f.getJSONObject("from")
        val ang = headTilt * PI.toFloat() / 180f
        val tox = to.getDouble("x").toFloat()
        val toy = to.getDouble("y").toFloat()
        val tx = (tox * cos(ang) - toy * sin(ang)) * r
        val ty = (tox * sin(ang) + toy * cos(ang)) * r
        val head = Ease.outCubic(clamp01((t - start) / WATER_HIT_LEAD_MS))
        val tail = Ease.smooth(clamp01((t - hit - hold) / 200f))
        if (t > start && tail < 1f) {
            fx.waterJet(canvas, from.getDouble("x").toFloat() * r, from.getDouble("y").toFloat() * r, tx, ty, arcField * r, head, tail, r * 0.2f * power, t, 1f)
        }
        val lt = t - hit
        if (lt > 0 && lt < hold + 420) {
            for (k in 0..1) {
                val age = (lt - k * hold * 0.6f) / 460f
                if (age <= 0f || age >= 1f) continue
                fx.waterSplash(canvas, tx, ty, -20f + 25f * k, r * (0.8f - 0.15f * k) * power, age, if (k == 0) 1f else 0.6f)
            }
        }
        val count = Math.round((Math.floor((hold / 18f).toDouble()) + 10) * spray).toInt()
        for (k in 0 until count) {
            val born = hit + (if (k < 10) 0 else (k - 10) * 18)
            val age = (t - born) / 1000f
            if (age <= 0f || age > 0.62f) continue
            val angle = (-100f + 150f * hash(k, 7 + seed)) * PI.toFloat() / 180f
            val speed = r * (1.6f + 2.2f * hash(k, 11 + seed)) * (if (k < 10) 1.25f else 1f)
            val vx = cos(angle) * speed
            val vy = sin(angle) * speed
            val g = r * 7f
            val x = tx + vx * age
            val y = ty + vy * age + 0.5f * g * age * age
            val dir = atan2(vy + g * age, vx) * 180f / PI.toFloat() - 90f
            val size = r * (0.03f + 0.05f * hash(k, 3 + seed)) * power
            fx.waterDrop(canvas, x, y, size, 1.35f, dir, 1f - Ease.smooth(age / 0.62f))
        }
    }

    /** Wet drops on the face that grow, run down leaving trails and fall off the chin (ported from the built-in Splash). */
    private fun drawWaterDrips(canvas: Canvas, t: Float, r: Float, fx: AvatarFxRenderer, f: JSONObject, headTilt: Float) {
        val start = f.getInt("start").toFloat()
        val end = f.getInt("end").toFloat()
        val fadeIn = f.getDouble("fadeIn").toFloat()
        val fadeOut = f.getDouble("fadeOut").toFloat()
        val fade = Ease.window(t, start, start + fadeIn, end - fadeOut, end)
        if (fade <= 0f) return
        val area = f.getJSONObject("area")
        val ax0 = area.getDouble("x0").toFloat(); val ax1 = area.getDouble("x1").toFloat()
        val ay0 = area.getDouble("y0").toFloat(); val ay1 = area.getDouble("y1").toFloat()
        val drops = f.getInt("drops"); val seed = f.getInt("seed")
        val size = f.getDouble("size").toFloat(); val speed = f.getDouble("speed").toFloat()
        canvas.save()
        canvas.rotate(headTilt)
        val edge = r * 0.9f
        for (k in 0 until drops) {
            val dx = ax0 + (ax1 - ax0) * hash(k, 21 + seed)
            val dy = ay0 + (ay1 - ay0) * hash(k, 22 + seed)
            val size0 = (0.045f + 0.075f * hash(k, 23 + seed)) * size
            val sp = if (hash(k, 24 + seed) < 0.3f) 0f else (0.22f + 0.3f * hash(k, 25 + seed)) * speed
            val delay = 160f + 700f * hash(k, 26 + seed)
            val lt = t - start - 40f * abs(dy)
            if (lt <= 0f) continue
            val grow = Ease.outBack(clamp01(lt / 170f), 2f)
            val run = max(0f, (lt - delay) / 1000f)
            val dist = sp * (0.9f * run * run + 0.3f * run) * r
            val x0 = dx * r
            val x = x0 + 0.04f * r * sin(dist / r * 5f + k) * min(1f, dist / (r * 0.2f))
            val y0 = dy * r
            var y = y0 + dist
            val floorY = sqrt(max(0f, edge * edge - x * x))
            var a = fade
            if (y > floorY) {
                val extra = y - floorY
                y = floorY + extra * 2.6f
                a *= 1f - min(1f, extra * 2.6f / (r * 0.7f))
            }
            val s = size0 * r * grow
            val spd = sp * (0.3f + 1.8f * run)
            val stretch = 1f + min(0.8f, spd * 0.9f)
            if (sp > 0f) fx.waterTrail(canvas, x0, y0, min(y, floorY) - s, s * 0.6f, fade * min(1f, run * 2f))
            fx.waterDrop(canvas, x, y, s, stretch, 0f, a)
        }
        canvas.restore()
    }

    /** Compiles a parsed animation into the clip the avatar view plays. */
    fun compile(anim: JSONObject): ExpressionClip = CustomClip(anim)

    private class CTrack(val index: Int, val rest: Float, val curve: Track?, val wave: JSONObject?)

    private class CustomClip(private val anim: JSONObject) : ExpressionClip(anim.getInt("durationMs").toFloat()) {
        private val duration = anim.getInt("durationMs")
        private val fxList: List<JSONObject> = anim.getJSONArray("fx").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        private val tracks: List<CTrack>
        private val scratch = AvatarPose()

        init {
            val pose = anim.getJSONObject("pose")
            tracks = pose.keys().asSequence().map { name ->
                val spec = POSE_SPEC.getValue(name)
                val rest = AvatarPose.NEUTRAL[spec.index]
                val track = pose.getJSONObject(name)
                val keys = track.getJSONArray("keys")
                val kv = ArrayList<Float>()
                if (keys.length() > 0) {
                    // authored over the neutral face: ease in from rest (over at most EDGE_EASE_MS before the first key) and back out after the last
                    val first = keys.getJSONArray(0).getInt(0)
                    val last = keys.getJSONArray(keys.length() - 1).getInt(0)
                    if (first > 0) { kv.add(max(0, first - EDGE_EASE_MS).toFloat()); kv.add(rest) }
                    for (i in 0 until keys.length()) { val k = keys.getJSONArray(i); kv.add(k.getInt(0).toFloat()); kv.add(k.getDouble(1).toFloat()) }
                    if (last < duration) { kv.add(min(duration, last + EDGE_EASE_MS).toFloat()); kv.add(rest) }
                }
                CTrack(spec.index, rest, if (kv.isNotEmpty()) Track(*kv.toFloatArray()) else null, track.optJSONObject("wave"))
            }.toList()
        }

        override fun pose(t: Float, p: AvatarPose) {
            for (tr in tracks) {
                var v = tr.curve?.invoke(t) ?: tr.rest
                val w = tr.wave
                if (w != null) {
                    val from = w.getInt("from"); val to = w.getInt("to")
                    if (t > from && t < to) {
                        val ramp = min(150f, (to - from) / 3f)
                        v += w.getDouble("amp").toFloat() * sin((t / w.getInt("period") + w.getDouble("phase").toFloat()) * 2f * PI.toFloat()) *
                            Ease.window(t, from.toFloat(), from + ramp, to - ramp, to.toFloat())
                    }
                }
                p.v[tr.index] = v
            }
        }

        private fun tiltAt(t: Float): Float {
            scratch.reset()
            pose(t, scratch)
            return scratch.v[P.TILT]
        }

        private class Placement(val values: JSONObject, val toValues: JSONObject?, val k: Float, val alpha: Float) {
            fun value(key: String): Float {
                val a = values.optDouble(key, 0.0).toFloat()
                val b = if (toValues != null && toValues.has(key)) toValues.getDouble(key).toFloat() else a
                return a + (b - a) * k
            }
        }

        /** Where a symbol effect is at time t (alpha 0 = not alive), for the effect at repeat i. */
        private fun placement(f: JSONObject, t: Float, i: Int): Placement? {
            val start = f.getInt("start"); val end = f.getInt("end")
            val dur = (end - start).toFloat()
            val lt = t - (start + i * f.optInt("every", 0))
            if (lt <= 0f || lt >= dur) return null
            val k = easeOf(f.getString("ease"))(lt / dur)
            // a fade of 0 means "none": one millisecond, like the web's `fadeIn || 1`
            val fadeIn = f.getDouble("fadeIn").toFloat().takeIf { it != 0f } ?: 1f
            val fadeOut = f.getDouble("fadeOut").toFloat().takeIf { it != 0f } ?: 1f
            val alpha = Ease.window(lt, 0f, fadeIn, dur - fadeOut, dur)
            return if (alpha > 0f) Placement(f.getJSONObject("from"), f.optJSONObject("to"), k, alpha) else null
        }

        private fun draw(layer: String, canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) {
            val r = if (fx.coreRadius > 0f) fx.coreRadius else u * HEAD_RADIUS_IN_U
            var tilt: Float? = null
            val headTilt = { tilt ?: tiltAt(t).also { tilt = it } }
            for (f in fxList) {
                if (f.getString("layer") != layer) continue
                val type = f.getString("type")
                val color = if (f.has("color")) cssColor(f.getString("color")) else null
                if (type == "water_hit" || type == "water_drips") {
                    if (type == "water_hit" && !(t > f.getInt("start") && t < f.getInt("end"))) continue
                    fx.waterTint = color // "color" tints the water (red water, white water…)
                    try {
                        if (type == "water_hit") drawWaterHit(canvas, t, r, fx, f, headTilt()) else drawWaterDrips(canvas, t, r, fx, f, headTilt())
                    } finally {
                        fx.waterTint = null
                    }
                    continue
                }
                val n = f.optInt("count", 1)
                for (i in 0 until n) {
                    val pl = placement(f, t, i) ?: continue
                    val x = pl.value("x") * r
                    val y = pl.value("y") * r
                    val size = pl.value("size") * r
                    val rot = pl.value("rot")
                    val alpha = pl.alpha
                    when (type) {
                        "sparkle" -> fx.sparkle(canvas, x, y, size, rot, color ?: AvatarFxRenderer.GOLD, alpha)
                        "heart" -> fx.heart(canvas, x, y, size, rot, alpha)
                        "question" -> fx.questionMark(canvas, x, y, size, rot, alpha)
                        "sweat" -> fx.sweatDrop(canvas, x, y, size, alpha)
                        "tear" -> fx.tear(canvas, x, y, size, alpha)
                        "puff" -> fx.puff(canvas, x, y, size, alpha)
                        "zzz" -> fx.zLetter(canvas, x, y, size, rot, alpha)
                        "bubble" -> fx.bubble(canvas, x, y, size, alpha)
                        "dot" -> fx.dot(canvas, x, y, size, color ?: AvatarFxRenderer.LAVENDER, alpha)
                        "anger" -> fx.angerVein(canvas, x, y, size, alpha)
                        "tension" -> fx.tensionMarks(canvas, x, y, size, rot, alpha)
                        "squiggle" -> fx.squiggle(canvas, x, y, size, alpha, color ?: AvatarFxRenderer.LAVENDER)
                        "burst" -> fx.burstLines(canvas, size, pl.value("length") * r, u, alpha)
                        "water_drop" -> { fx.waterTint = color; fx.waterDrop(canvas, x, y, size, pl.value("stretch"), rot, alpha); fx.waterTint = null }
                        "puddle" -> fx.waterPuddle(canvas, x, y, size, size * pl.value("flat"), alpha)
                        "tear_stream" -> fx.tearStream(canvas, x, y, pl.value("length") * r, size, f.getInt("side").toFloat(), t, alpha)
                        "drool" -> fx.drool(canvas, x, y, pl.value("length") * r, size, alpha)
                        "cheek_puff" -> fx.cheekPuff(canvas, x, y, size, alpha)
                        "sleep_bubble" -> fx.sleepBubble(canvas, x, y, size, alpha)
                        "hand" -> fx.hand(
                            canvas, x, y, size, rot,
                            if (f.getString("shape") == "fist") AvatarFxRenderer.HAND_FIST else AvatarFxRenderer.HAND_POINT,
                            f.getString("side") == "right", min(1f, alpha)
                        )
                    }
                }
            }
        }

        override fun drawFx(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) = draw("front", canvas, t, u, fx)

        override fun drawFxBehind(canvas: Canvas, t: Float, u: Float, fx: AvatarFxRenderer) = draw("behind", canvas, t, u, fx)

        /** While a hand effect is alive, the avatar's own hand on that side steps aside (out[0] = left, out[1] = right). */
        override fun handsIn(t: Float, out: FloatArray) {
            out[0] = 0f; out[1] = 0f
            for (f in fxList) {
                if (f.getString("type") != "hand") continue
                val pl = placement(f, t, 0) ?: continue
                val i = if (f.getString("side") == "right") 1 else 0
                out[i] = max(out[i], min(1f, pl.alpha))
            }
        }
    }
}
