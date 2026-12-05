package com.linguacall.app.avatar.lab

import android.content.Context
import com.linguacall.app.avatar.ui.AvatarClipJson
import com.linguacall.app.avatar.ui.ExpressionClips
import org.json.JSONArray
import org.json.JSONObject

/**
 * Animations made from JSON ([AvatarClipJson]), kept on this device and registered with the clip library so they play like the
 * built-in expressions (as "custom:<id>"). Lab only: calls keep choosing among the built-in expressions. Port of the web app's
 * `js/customClipStore.js`.
 */
internal class CustomClipStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Validated animations ([AvatarClipJson.parseAnimation] output, each with an id), in creation order. */
    var items: List<JSONObject> = emptyList()
        private set

    /** Saved animations this app version could not read (shown instead of vanishing silently). */
    var dropped: List<String> = emptyList()
        private set

    init {
        items = load()
        items.forEach(::register)
    }

    private fun load(): List<JSONObject> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return try {
            val r = AvatarClipJson.parseAnimations(raw)
            dropped = r.errors
            r.animations.filter { it.has("id") }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun register(anim: JSONObject) {
        ExpressionClips.registerCustom(nameOf(anim.getString("id")), AvatarClipJson.compile(anim))
    }

    private fun persist() {
        prefs.edit().putString(KEY, JSONObject().put("version", 1).put("animations", JSONArray(items)).toString()).apply()
    }

    private fun uniqueId(wanted: String?, name: String): String {
        val base = wanted ?: slug(name)
        var id = base
        var n = 2
        while (items.any { it.getString("id") == id }) id = "${base}_${n++}".take(32)
        return id
    }

    fun find(id: String): JSONObject? = items.firstOrNull { it.getString("id") == id }

    /** Adds a validated animation (replacing nothing: a clashing id gets a suffix). Returns the stored one. */
    fun add(anim: JSONObject): JSONObject {
        val stored = JSONObject(anim.toString()).put("id", uniqueId(anim.optString("id").takeIf { it.isNotEmpty() }, anim.getString("name")))
        items = items + stored
        register(stored)
        persist()
        return stored
    }

    fun delete(id: String) {
        ExpressionClips.unregisterCustom(nameOf(id))
        items = items.filter { it.getString("id") != id }
        persist()
    }

    class ImportResult(val added: List<JSONObject>, val errors: List<String>, val warnings: List<String>)

    /** Adds every valid animation of [json]. Throws [IllegalArgumentException] ("JSON: …") on broken JSON. */
    fun importJson(json: String): ImportResult {
        val r = AvatarClipJson.parseAnimations(json)
        return ImportResult(r.animations.map(::add), r.errors, r.warnings)
    }

    fun exportJson(): String = JSONObject().put("version", 1).put("animations", JSONArray(items)).toString(2)

    companion object {
        private const val PREFS = "avatar_custom_anims"
        private const val KEY = "list_json"

        fun nameOf(id: String) = "custom:$id"

        private fun slug(s: String): String =
            s.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(24).ifEmpty { "anim" }

        /** Pulls the JSON out of text copied from a chat: ```json fences and any prose around the outermost { } / [ ]. */
        fun extractJson(text: String): String {
            var t = text.trim()
            Regex("```(?:json|JSON)?\\s*([\\s\\S]*?)```").find(t)?.let { t = it.groupValues[1].trim() }
            if (runCatching { org.json.JSONTokener(t).nextValue() }.isSuccess) return t
            val open = t.indexOfFirst { it == '{' || it == '[' }
            val close = maxOf(t.lastIndexOf('}'), t.lastIndexOf(']'))
            return if (open >= 0 && close > open) t.substring(open, close + 1) else t
        }
    }
}
