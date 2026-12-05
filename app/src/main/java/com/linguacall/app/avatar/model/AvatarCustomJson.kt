package com.linguacall.app.avatar.model

/**
 * JSON for custom items — the format of the lab's export/import and of the bundled
 * `assets/avatar_presets.json`:
 *
 * ```
 * { "version": 1, "items": [
 *   { "id": "c1", "name": "Синяя шапка", "slot": "HEAD", "base": "CAT_BEANIE",
 *     "style": { "colors": { "main": "#FF3050E0" }, "hidden": ["pompom"], "shown": [], "hue": 0, "saturation": 1,
 *                "brightness": 1, "tint": "#FFFFFFFF", "tintAmount": 0, "scale": 1, "offsetX": 0, "offsetY": 0 } } ] }
 * ```
 *
 * Only non-default style fields are written. Reading is tolerant: unknown fields are ignored, missing ones
 * take defaults, and items with an unknown slot are skipped. No Android dependency, so the main app can use it too.
 */
object AvatarCustomJson {

    fun write(items: List<AvatarCustomItem>): String {
        val sb = StringBuilder()
        sb.append("{\n  \"version\": 1,\n  \"items\": [")
        items.forEachIndexed { i, item ->
            if (i > 0) sb.append(',')
            sb.append("\n    {")
            sb.append("\"id\": ").append(quote(item.id))
            sb.append(", \"name\": ").append(quote(item.name))
            sb.append(", \"slot\": ").append(quote(item.slot.name))
            sb.append(", \"base\": ").append(quote(item.base))
            sb.append(", \"style\": ").append(styleJson(item.style))
            sb.append('}')
        }
        sb.append("\n  ]\n}\n")
        return sb.toString()
    }

    fun styleJson(style: AvatarItemStyle): String {
        val d = AvatarItemStyle.DEFAULT
        val parts = ArrayList<String>()
        if (style.colors.isNotEmpty()) {
            parts += "\"colors\": {" + style.colors.entries.sortedBy { it.key }.joinToString(", ") { quote(it.key) + ": " + quote(colorHex(it.value)) } + "}"
        }
        if (style.hiddenParts.isNotEmpty()) parts += "\"hidden\": [" + style.hiddenParts.sorted().joinToString(", ") { quote(it) } + "]"
        if (style.shownParts.isNotEmpty()) parts += "\"shown\": [" + style.shownParts.sorted().joinToString(", ") { quote(it) } + "]"
        if (style.hue != d.hue) parts += "\"hue\": " + num(style.hue)
        if (style.saturation != d.saturation) parts += "\"saturation\": " + num(style.saturation)
        if (style.brightness != d.brightness) parts += "\"brightness\": " + num(style.brightness)
        if (style.tintAmount != d.tintAmount) {
            parts += "\"tint\": " + quote(colorHex(style.tint))
            parts += "\"tintAmount\": " + num(style.tintAmount)
        }
        if (style.scale != d.scale) parts += "\"scale\": " + num(style.scale)
        if (style.offsetX != d.offsetX) parts += "\"offsetX\": " + num(style.offsetX)
        if (style.offsetY != d.offsetY) parts += "\"offsetY\": " + num(style.offsetY)
        return "{" + parts.joinToString(", ") + "}"
    }

    /** Parses an export (object with "items", a bare array of items, or a single item). Throws [IllegalArgumentException] on broken JSON. */
    fun read(json: String): List<AvatarCustomItem> {
        val root = Parser(json).parseDocument()
        val list = when (root) {
            is Map<*, *> -> (root["items"] as? List<*>) ?: listOf(root)
            is List<*> -> root
            else -> emptyList<Any?>()
        }
        return list.mapNotNull { itemFrom(it as? Map<*, *> ?: return@mapNotNull null) }
    }

    private fun itemFrom(m: Map<*, *>): AvatarCustomItem? {
        val slot = AvatarSlot.values().firstOrNull { it.name == m["slot"] } ?: return null
        val base = m["base"] as? String ?: return null
        val id = (m["id"] as? String)?.takeIf { it.isNotBlank() } ?: newId()
        val name = (m["name"] as? String)?.takeIf { it.isNotBlank() } ?: AvatarItemCatalog.label(slot, base)
        val style = (m["style"] as? Map<*, *>)?.let { styleFrom(it) } ?: AvatarItemStyle.DEFAULT
        return AvatarCustomItem(id, name, slot, base, style)
    }

    fun styleFrom(m: Map<*, *>): AvatarItemStyle {
        val d = AvatarItemStyle.DEFAULT
        val colors = LinkedHashMap<String, Int>()
        (m["colors"] as? Map<*, *>)?.forEach { (k, v) ->
            val key = k as? String ?: return@forEach
            parseColor(v)?.let { colors[key] = it }
        }
        val hidden = (m["hidden"] as? List<*>)?.mapNotNull { it as? String }?.toSet() ?: emptySet()
        val shown = (m["shown"] as? List<*>)?.mapNotNull { it as? String }?.toSet() ?: emptySet()
        fun f(key: String, def: Float, min: Float, max: Float) = ((m[key] as? Number)?.toFloat() ?: def).coerceIn(min, max)
        return AvatarItemStyle(
            colors = colors,
            hiddenParts = hidden,
            shownParts = shown,
            hue = f("hue", d.hue, -180f, 180f),
            saturation = f("saturation", d.saturation, 0f, 2f),
            brightness = f("brightness", d.brightness, 0.4f, 1.6f),
            tint = parseColor(m["tint"]) ?: d.tint,
            tintAmount = f("tintAmount", d.tintAmount, 0f, 1f),
            scale = f("scale", d.scale, 0.6f, 1.4f),
            offsetX = f("offsetX", d.offsetX, -0.5f, 0.5f),
            offsetY = f("offsetY", d.offsetY, -0.5f, 0.5f)
        )
    }

    fun newId(): String = "c" + System.currentTimeMillis().toString(36) + (0..0xFFFF).random().toString(36)

    fun colorHex(c: Int): String = "#" + String.format(java.util.Locale.US, "%08X", c)

    /** "#RRGGBB" or "#AARRGGBB" (or a number). */
    fun parseColor(v: Any?): Int? = when (v) {
        is Number -> v.toLong().toInt()
        is String -> {
            val h = v.trim().removePrefix("#")
            when (h.length) {
                6 -> h.toLongOrNull(16)?.let { (0xFF000000L or it).toInt() }
                8 -> h.toLongOrNull(16)?.toInt()
                else -> null
            }
        }
        else -> null
    }

    private fun num(v: Float): String {
        val r = Math.round(v * 1000f) / 1000f
        return if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString()
    }

    private fun quote(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c < ' ') sb.append(String.format(java.util.Locale.US, "\\u%04x", c.code)) else sb.append(c)
            }
        }
        return sb.append('"').toString()
    }

    /** Minimal JSON reader: objects → LinkedHashMap, arrays → List, numbers → Double, plus String/Boolean/null. */
    private class Parser(private val s: String) {
        private var i = 0

        fun parseDocument(): Any? {
            val v = value()
            ws()
            if (i != s.length) fail("trailing characters")
            return v
        }

        private fun fail(msg: String): Nothing = throw IllegalArgumentException("JSON: $msg at $i")

        private fun ws() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        private fun value(): Any? {
            ws()
            if (i >= s.length) fail("unexpected end")
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (c == '-' || c.isDigit()) number() else fail("unexpected '$c'")
            }
        }

        private fun word(w: String, v: Any?): Any? {
            if (!s.startsWith(w, i)) fail("expected $w")
            i += w.length
            return v
        }

        private fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            i++
            ws()
            if (i < s.length && s[i] == '}') { i++; return m }
            while (true) {
                ws()
                if (i >= s.length || s[i] != '"') fail("expected key")
                val k = str()
                ws()
                if (i >= s.length || s[i] != ':') fail("expected ':'")
                i++
                m[k] = value()
                ws()
                if (i >= s.length) fail("unexpected end")
                when (s[i]) {
                    ',' -> i++
                    '}' -> { i++; return m }
                    else -> fail("expected ',' or '}'")
                }
            }
        }

        private fun arr(): List<Any?> {
            val l = ArrayList<Any?>()
            i++
            ws()
            if (i < s.length && s[i] == ']') { i++; return l }
            while (true) {
                l += value()
                ws()
                if (i >= s.length) fail("unexpected end")
                when (s[i]) {
                    ',' -> i++
                    ']' -> { i++; return l }
                    else -> fail("expected ',' or ']'")
                }
            }
        }

        private fun str(): String {
            val sb = StringBuilder()
            i++
            while (true) {
                if (i >= s.length) fail("unterminated string")
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (i >= s.length) fail("bad escape")
                        when (val e = s[i++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('')
                            'u' -> {
                                if (i + 4 > s.length) fail("bad unicode escape")
                                sb.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> fail("bad escape")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun number(): Double {
            val start = i
            if (s[i] == '-') i++
            while (i < s.length && (s[i].isDigit() || s[i] in ".eE+-")) i++
            return s.substring(start, i).toDoubleOrNull() ?: fail("bad number")
        }
    }
}
