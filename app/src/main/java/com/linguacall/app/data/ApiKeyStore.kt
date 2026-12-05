package com.linguacall.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.linguacall.app.R
import com.linguacall.app.data.network.RemoteModel
import org.json.JSONArray

/**
 * A real-AI backend the user can plug their own key into from Settings.
 * There is deliberately NO hardcoded model list here anymore — an
 * earlier version shipped an invented, static id/label list per
 * provider, which the user correctly called out as fictional and
 * quickly out of date. The actual, current models are fetched live per
 * key by [com.linguacall.app.data.network.ModelCatalogClient] and only
 * cached here (see [ApiKeyStore.getCachedModels]) for display when
 * offline. Fish Audio has no text-generation model concept at all —
 * it's driven by [com.linguacall.app.model.TutorVoiceCatalog] instead.
 */
enum class ApiProvider(val id: String, val labelRes: Int) {
    OPENROUTER("openrouter", R.string.provider_openrouter),
    GROQ("groq", R.string.provider_groq),
    GEMINI("gemini", R.string.provider_gemini),
    OPENAI("openai", R.string.provider_openai),
    FISH_AUDIO("fish_audio", R.string.provider_fish_audio),
    ELEVENLABS("elevenlabs", R.string.provider_elevenlabs);

    val supportsTextModels: Boolean get() = this != FISH_AUDIO && this != ELEVENLABS

    companion object {
        /**
         * The chat providers in the order "Auto" tries them: the first one that has a key (and a model) wins. Gemini leads because its
         * replies stay natural on a call; OpenAI (paid only) sits right after it; OpenRouter's free models come last (their answers
         * were the least reliable). Every screen that resolves "Auto" (Call, Practice, Exam, Final exam) reads THIS list, and the
         * AI-service picker lists providers in this order.
         */
        val CHAT_PROVIDERS: List<ApiProvider> = listOf(GEMINI, OPENAI, GROQ, OPENROUTER)
    }
}

/**
 * Encrypted, on-device only storage for provider API keys, the chosen
 * model per provider, and an ordered list of backup keys tried in turn
 * if the primary one fails (see [com.linguacall.app.data.network.AiHealthChecker] /
 * [com.linguacall.app.data.network.FishAudioClient], which both walk
 * [getAllKeys] in order). Everything here stays local — only the
 * user's own configured provider ever sees a key, when the app calls
 * out to it.
 *
 * Every per-row EditText in the Settings UI is backed by ONE of these
 * keys, and — separately from this store — has
 * `android:saveEnabled="false"` in its layout. That second part matters:
 * four sibling rows (OpenRouter/Groq/Gemini/Fish Audio) share the same
 * `android:id` because they're the same inflated layout repeated, and
 * Android's default view-hierarchy state save/restore keys entries by
 * id in a single `SparseArray` — without `saveEnabled="false"`, simply
 * leaving and returning to the Settings screen (which saves/restores
 * fragment view state) makes all four EditTexts collide on that one id
 * and restore to whichever one last wrote its state, i.e. every field
 * appears to "become" the last-saved key. This class is not involved in
 * that bug at all — the fields were reading/writing the right storage
 * keys the whole time — but it's the reason [getKey]/[setKey] alone
 * weren't enough to fix it.
 */
class ApiKeyStore(context: Context) {

    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        EncryptedSharedPreferences.create(
            context,
            "linguacall_api_keys",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun getKey(provider: ApiProvider): String? = prefs.getString(provider.id, null)

    /**
     * Trims before storing: a key pasted from a browser or a messenger
     * very often carries a trailing space or newline, and neither is
     * visible in a password-masked field. Sent as-is it produces an
     * auth failure that looks exactly like a wrong key.
     */
    fun setKey(provider: ApiProvider, value: String) = prefs.edit { putString(provider.id, value.trim()) }

    fun clearKey(provider: ApiProvider) = prefs.edit { remove(provider.id) }

    /**
     * Backup keys, in the order they're tried after the primary one.
     * Stored as a JSON array (not a delimited string) specifically so a
     * freshly-added, still-empty slot can exist in the list — see
     * [addEmptyFallbackSlot]. Includes blank entries; callers that need
     * only usable keys should filter (see [getAllKeys]).
     */
    fun getFallbackKeys(provider: ApiProvider): List<String> = decodeList(prefs.getString(fallbackKey(provider), null))

    fun setFallbackKeys(provider: ApiProvider, keys: List<String>) {
        // Trimmed for the same reason as setKey — but blank entries are
        // preserved, since an empty slot is a real state here.
        val cleaned = keys.map { it.trim() }
        prefs.edit {
            if (cleaned.isEmpty()) remove(fallbackKey(provider))
            else putString(fallbackKey(provider), encodeList(cleaned))
        }
    }

    /**
     * Appends a new, empty backup-key row for the user to type into.
     * Deliberately does NOT reject the blank value the way [addFallbackKey]
     * does — that rejection is exactly why the "Add backup key" button
     * used to do nothing at all: it always called this with an empty
     * string as the placeholder for a not-yet-typed key.
     */
    fun addEmptyFallbackSlot(provider: ApiProvider) {
        setFallbackKeys(provider, getFallbackKeys(provider) + "")
    }

    /** Appends an already-typed key; kept for callers that have a real value in hand (unlike the "Add" button, which doesn't). */
    fun addFallbackKey(provider: ApiProvider, value: String) {
        if (value.isBlank()) return
        setFallbackKeys(provider, getFallbackKeys(provider) + value)
    }

    fun removeFallbackKeyAt(provider: ApiProvider, index: Int) {
        val keys = getFallbackKeys(provider).toMutableList()
        if (index in keys.indices) {
            keys.removeAt(index)
            setFallbackKeys(provider, keys)
        }
    }

    /** Primary key first, then non-blank backups in order — the order health checks and Fish Audio preview should try them in. */
    fun getAllKeys(provider: ApiProvider): List<String> =
        listOfNotNull(getKey(provider)?.takeIf { it.isNotBlank() }) + getFallbackKeys(provider).filter { it.isNotBlank() }

    /**
     * The chosen model id for a text-generation provider, or null if the user hasn't picked one yet — there is no invented default any more.
     * With a model rotation switched on, the top of the rotation IS the model (the single-model pick is not used then).
     */
    fun getModel(provider: ApiProvider): String? {
        val rotation = getModelRotation(provider)
        if (rotation.enabled) return rotation.models.first()
        return prefs.getString(modelKey(provider), null)
    }

    /** The single model picked in Settings, ignoring any rotation. */
    fun getSingleModel(provider: ApiProvider): String? = prefs.getString(modelKey(provider), null)

    /**
     * An ordered list of models for one provider. [enabled] false = keep using the single model picked in Settings; true = try the
     * list in order, moving to the next model when one is unavailable / overloaded / out of quota. [enabled] is only true when the
     * list is not empty.
     */
    data class ModelRotation(val enabled: Boolean, val models: List<String>)

    fun getModelRotation(provider: ApiProvider): ModelRotation {
        val raw = prefs.getString(rotationKey(provider), null) ?: return ModelRotation(false, emptyList())
        return try {
            val obj = org.json.JSONObject(raw)
            val array = obj.optJSONArray("models")
            val models = (0 until (array?.length() ?: 0)).map { array!!.optString(it).trim() }.filter { it.isNotEmpty() }.distinct()
            ModelRotation(obj.optBoolean("enabled") && models.isNotEmpty(), models)
        } catch (e: Exception) {
            ModelRotation(false, emptyList())
        }
    }

    fun setModelRotation(provider: ApiProvider, enabled: Boolean, models: List<String>) {
        val clean = models.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        prefs.edit {
            if (clean.isEmpty()) remove(rotationKey(provider))
            else putString(rotationKey(provider), org.json.JSONObject().put("enabled", enabled).put("models", JSONArray(clean)).toString())
        }
    }

    /** The models a request may use, best first: the rotation when it is on, else just the one picked model. */
    fun getModels(provider: ApiProvider): List<String> {
        val rotation = getModelRotation(provider)
        if (rotation.enabled) return rotation.models
        return listOfNotNull(getModel(provider))
    }

    /** Removes every key, backup key and key-related setting from this device. */
    fun clearAll() {
        prefs.edit { clear() }
    }

    fun setModel(provider: ApiProvider, modelId: String, displayLabel: String?) {
        prefs.edit {
            putString(modelKey(provider), modelId)
            if (displayLabel.isNullOrBlank()) remove(modelLabelKey(provider)) else putString(modelLabelKey(provider), displayLabel)
        }
    }

    /** Display label (with the price/free annotation) cached for the currently-chosen model, so Settings doesn't need a network round-trip just to show it. */
    fun getModelLabel(provider: ApiProvider): String? = prefs.getString(modelLabelKey(provider), null)

    /** Last successfully fetched catalog for [provider] — shown immediately while a fresh fetch is in flight, and as the fallback if that fetch fails (e.g. offline). */
    fun getCachedModels(provider: ApiProvider): List<RemoteModel> {
        val raw = prefs.getString(modelsCacheKey(provider), null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val obj = array.getJSONObject(i)
                RemoteModel(
                    id = obj.getString("id"),
                    priceLabel = if (obj.has("priceLabel") && !obj.isNull("priceLabel")) obj.getString("priceLabel") else null,
                    isFree = obj.optBoolean("isFree", false)
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun setCachedModels(provider: ApiProvider, models: List<RemoteModel>) {
        val array = JSONArray()
        models.forEach { model ->
            val obj = org.json.JSONObject()
            obj.put("id", model.id)
            if (model.priceLabel != null) obj.put("priceLabel", model.priceLabel)
            obj.put("isFree", model.isFree)
            array.put(obj)
        }
        prefs.edit { putString(modelsCacheKey(provider), array.toString()) }
    }

    /**
     * Small named secrets that aren't a provider key — currently the Cloudflare D1 account id, database id and API token used
     * to download the web version's task pool (see `TaskPoolImporter`). Same encrypted storage as the provider keys.
     */
    fun getSecret(name: String): String? = prefs.getString("secret_$name", null)

    fun setSecret(name: String, value: String) = prefs.edit { putString("secret_$name", value.trim()) }

    private fun encodeList(keys: List<String>): String {
        val array = JSONArray()
        keys.forEach { array.put(it) }
        return array.toString()
    }

    private fun decodeList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).map { array.optString(it, "") }
        } catch (e: Exception) {
            // Falls back to the legacy newline-separated format from
            // before backup keys could contain blank placeholder slots,
            // so upgrading from an older build doesn't silently drop
            // previously-saved backup keys.
            raw.split(LEGACY_FALLBACK_SEPARATOR).filter { it.isNotBlank() }
        }
    }

    private fun fallbackKey(provider: ApiProvider) = "${provider.id}_fallbacks"
    private fun modelKey(provider: ApiProvider) = "${provider.id}_model"
    private fun rotationKey(provider: ApiProvider) = "${provider.id}_model_rotation"
    private fun modelLabelKey(provider: ApiProvider) = "${provider.id}_model_label"
    private fun modelsCacheKey(provider: ApiProvider) = "${provider.id}_models_cache"

    companion object {
        private const val LEGACY_FALLBACK_SEPARATOR = "\n"
    }
}
