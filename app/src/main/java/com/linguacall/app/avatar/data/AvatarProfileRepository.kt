package com.linguacall.app.avatar.data

import android.content.Context
import com.linguacall.app.avatar.model.AvatarCustomItem
import com.linguacall.app.avatar.model.AvatarCustomJson
import com.linguacall.app.avatar.model.AvatarFace
import com.linguacall.app.avatar.model.AvatarHandDesign
import com.linguacall.app.avatar.model.AvatarItemStyle
import com.linguacall.app.avatar.model.AvatarSlot
import com.linguacall.app.avatar.ui.CallAvatarView
import com.linguacall.app.data.SettingsRepository

/**
 * Persists the exact avatar assembled in Avatar. The call screen reads the same
 * profile, so the call never creates a separate avatar configuration.
 */
class AvatarProfileRepository(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    data class SlotState(val base: String, val style: AvatarItemStyle, val customId: String?)

    fun loadFace(): AvatarFace = AvatarFace(
        eyes = enumOr(AvatarFace.Eyes.values(), prefs.getString(KEY_EYES, null), AvatarFace.Eyes.PLAIN),
        mouth = enumOr(AvatarFace.Mouth.values(), prefs.getString(KEY_MOUTH, null), AvatarFace.Mouth.NONE),
        brows = enumOr(AvatarFace.Brows.values(), prefs.getString(KEY_BROWS, null), AvatarFace.Brows.NONE),
        cheeks = enumOr(AvatarFace.Cheeks.values(), prefs.getString(KEY_CHEEKS, null), AvatarFace.Cheeks.NONE),
        talk = enumOr(AvatarFace.Talk.values(), prefs.getString(KEY_TALK, null), AvatarFace.Talk.OWN)
    )

    fun saveFace(face: AvatarFace) {
        prefs.edit()
            .putString(KEY_EYES, face.eyes.name)
            .putString(KEY_MOUTH, face.mouth.name)
            .putString(KEY_BROWS, face.brows.name)
            .putString(KEY_CHEEKS, face.cheeks.name)
            .putString(KEY_TALK, face.talk.name)
            .apply()
    }

    /** Stored outside the slot state: it applies to every hands pose, not to one worn item. */
    fun loadHandDesign(): AvatarHandDesign =
        AvatarHandDesign.fromName(prefs.getString(KEY_HAND_DESIGN, null))

    fun saveHandDesign(design: AvatarHandDesign) {
        prefs.edit().putString(KEY_HAND_DESIGN, design.name).apply()
    }

    fun loadSlot(slot: AvatarSlot): SlotState {
        val key = slot.name.lowercase()
        val customId = prefs.getString("$key.custom", null)
        val payload = prefs.getString("$key.state", null)
        val parsed = payload?.let {
            runCatching { AvatarCustomJson.read(it).firstOrNull() }.getOrNull()
        }
        return SlotState(
            base = parsed?.base ?: "NONE",
            style = parsed?.style ?: AvatarItemStyle.DEFAULT,
            customId = customId
        )
    }

    fun saveSlot(slot: AvatarSlot, base: String, style: AvatarItemStyle, customId: String?) {
        val key = slot.name.lowercase()
        val item = AvatarCustomItem("profile_$key", "", slot, base, style)
        prefs.edit()
            .putString("$key.state", AvatarCustomJson.write(listOf(item)))
            .also { e ->
                if (customId == null) e.remove("$key.custom") else e.putString("$key.custom", customId)
            }
            .putInt(KEY_PROFILE_VERSION, 1)
            .apply()
    }

    fun applyTo(view: CallAvatarView, store: com.linguacall.app.avatar.lab.CustomItemStore) {
        view.face = loadFace()
        view.handDesign = loadHandDesign()
        loadColors().let { view.auraBright = it.aura; view.auraSoft = it.auraSoft; view.bodyColor = it.body }
        val hasSavedProfile = prefs.contains(KEY_PROFILE_VERSION)
        AvatarSlot.values().forEach { slot ->
            val state = loadSlot(slot)
            val legacyBase = if (!hasSavedProfile && slot == AvatarSlot.HEAD) {
                SettingsRepository(view.context).avatarAccessory.name
            } else null
            val base = legacyBase ?: state.base
            val custom = state.customId?.let(store::find)
            if (custom != null && view.wear(custom)) return@forEach
            view.setBase(slot, base)
            view.setStyle(slot, state.style)
        }
    }

    /** The avatar's own colours (ARGB ints), each null = the default: the accent theme's aura, the standard body disc. */
    data class Colors(val aura: Int?, val auraSoft: Int?, val body: Int?)

    fun loadColors(): Colors = Colors(
        aura = if (prefs.contains(KEY_AURA)) prefs.getInt(KEY_AURA, 0) else null,
        auraSoft = if (prefs.contains(KEY_AURA_SOFT)) prefs.getInt(KEY_AURA_SOFT, 0) else null,
        body = if (prefs.contains(KEY_BODY)) prefs.getInt(KEY_BODY, 0) else null
    )

    fun saveColors(colors: Colors) {
        prefs.edit().apply {
            listOf(KEY_AURA to colors.aura, KEY_AURA_SOFT to colors.auraSoft, KEY_BODY to colors.body).forEach { (key, value) ->
                if (value != null) putInt(key, value) else remove(key)
            }
        }.apply()
    }

    fun markProfileVersion() {
        prefs.edit().putInt(KEY_PROFILE_VERSION, 1).apply()
    }

    private fun <T : Enum<T>> enumOr(values: Array<T>, name: String?, fallback: T): T =
        values.firstOrNull { it.name == name } ?: fallback

    companion object {
        private const val PREFS = "avatar_profile"
        private const val KEY_HAND_DESIGN = "hands.design"
        private const val KEY_EYES = "face.eyes"
        private const val KEY_MOUTH = "face.mouth"
        private const val KEY_BROWS = "face.brows"
        private const val KEY_CHEEKS = "face.cheeks"
        private const val KEY_TALK = "face.talk"
        private const val KEY_PROFILE_VERSION = "profile_version"
        private const val KEY_AURA = "colors.aura"
        private const val KEY_AURA_SOFT = "colors.aura_soft"
        private const val KEY_BODY = "colors.body"
    }
}
