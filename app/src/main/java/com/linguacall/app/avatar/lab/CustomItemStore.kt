package com.linguacall.app.avatar.lab

import android.content.Context
import com.linguacall.app.avatar.model.AvatarCustomItem
import com.linguacall.app.avatar.model.AvatarCustomJson
import com.linguacall.app.avatar.model.AvatarItemCatalog
import com.linguacall.app.avatar.model.AvatarSlot

/**
 * Custom items made in the lab's editor (kept in SharedPreferences) plus the built-in presets bundled in
 * `assets/avatar_presets.json`.
 *
 * "Adding to the base": export your items as JSON in the editor and paste them into
 * `app/src/main/assets/avatar_presets.json` — after a rebuild they ship with the app as ready-made
 * variants for everyone (they can't be deleted in the app, only copied and changed).
 */
class CustomItemStore(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The user's own items, in creation order. */
    var items: List<AvatarCustomItem> = load()
        private set

    /** Built-in presets from assets (read-only). */
    val presets: List<AvatarCustomItem> = loadPresets()

    private fun load(): List<AvatarCustomItem> = try {
        prefs.getString(KEY, null)?.let { AvatarCustomJson.read(it) } ?: emptyList()
    } catch (e: IllegalArgumentException) {
        emptyList()
    }

    private fun loadPresets(): List<AvatarCustomItem> = try {
        context.assets.open(PRESETS_ASSET).bufferedReader().use { AvatarCustomJson.read(it.readText()) }
    } catch (e: Exception) {
        emptyList()
    }

    /** Items whose base item still exists (a base can disappear between versions). */
    private fun valid(item: AvatarCustomItem) = AvatarItemCatalog.items(item.slot).any { it.first == item.base }

    fun presetsFor(slot: AvatarSlot) = presets.filter { it.slot == slot && valid(it) }

    fun itemsFor(slot: AvatarSlot) = items.filter { it.slot == slot && valid(it) }

    fun find(id: String?): AvatarCustomItem? = if (id == null) null else items.firstOrNull { it.id == id } ?: presets.firstOrNull { it.id == id }

    fun isPreset(id: String?) = id != null && presets.any { it.id == id } && items.none { it.id == id }

    fun add(item: AvatarCustomItem): AvatarCustomItem {
        val unique = if (find(item.id) == null) item else item.copy(id = AvatarCustomJson.newId())
        items = items + unique
        persist()
        return unique
    }

    fun update(item: AvatarCustomItem) {
        items = items.map { if (it.id == item.id) item else it }
        persist()
    }

    fun delete(id: String) {
        items = items.filterNot { it.id == id }
        persist()
    }

    /** Adds every item from [json]; returns how many were added. Throws [IllegalArgumentException] on broken JSON. */
    fun importJson(json: String): Int {
        val incoming = AvatarCustomJson.read(json).filter { valid(it) }
        incoming.forEach { add(it) }
        return incoming.size
    }

    fun exportJson(): String = AvatarCustomJson.write(items)

    private fun persist() {
        prefs.edit().putString(KEY, AvatarCustomJson.write(items)).apply()
    }

    companion object {
        private const val PREFS = "avatar_custom_items"
        private const val KEY = "items_json"
        const val PRESETS_ASSET = "avatar_presets.json"
    }
}
