package com.linguacall.app.data.network

import com.linguacall.app.data.ApiProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException

/** One model as actually reported by the provider — never invented locally. */
data class RemoteModel(
    val id: String,
    /** What the model dialog shows next to the id — e.g. "Free" or a per-token price. Null when the provider exposes no pricing (Groq, Gemini). */
    val priceLabel: String?,
    val isFree: Boolean
)

/**
 * Fetches each provider's REAL, current model catalog with the user's
 * own key — a previous hardcoded list went stale immediately and was
 * (correctly) reported as invented. Mirrors the reference voicetts
 * project: always ask the provider, sort free models first (then paid
 * ones cheapest-first), and only fall back to a cached list (see
 * ApiKeyStore.getCachedModels) when the network call itself fails.
 *
 * Gemini uses [NetworkClients.resilient] — on some networks, plain DNS
 * resolution for generativelanguage.googleapis.com specifically is
 * blocked, which otherwise surfaces here as every fetch timing out even
 * with a working key (OpenRouter/Groq are unaffected, hence
 * [NetworkClients.default] for them). See [NetworkClients].
 */
object ModelCatalogClient {

    sealed class ModelListResult {
        data class Ok(val models: List<RemoteModel>) : ModelListResult()
        /**
         * [likelyRegionBlock] means the provider refused the request
         * because of where it came from rather than because of the key
         * — see [RegionBlockHeuristic]. The UI adds an explanation for
         * that case, since "HTTP 403" on its own sends people off
         * replacing keys that were never the problem.
         */
        data class Failed(val reason: String, val likelyRegionBlock: Boolean = false) : ModelListResult()
    }

    suspend fun listModels(provider: ApiProvider, key: String): ModelListResult = withContext(Dispatchers.IO) {
        if (key.isBlank()) return@withContext ModelListResult.Failed("No key configured")
        try {
            when (provider) {
                ApiProvider.OPENROUTER -> listOpenRouterModels(key)
                ApiProvider.GROQ -> listGroqModels(key)
                ApiProvider.GEMINI -> listGeminiModels(key)
                ApiProvider.OPENAI -> listOpenAiModels(key)
                ApiProvider.FISH_AUDIO -> ModelListResult.Failed("Fish Audio has no text-generation models")
                ApiProvider.ELEVENLABS -> ModelListResult.Failed("ElevenLabs has no text-generation models")
            }
        } catch (e: IOException) {
            ModelListResult.Failed(e.message ?: "Network error")
        } catch (e: Exception) {
            ModelListResult.Failed(e.message ?: "Unexpected error")
        }
    }

    /**
     * OpenRouter reports real per-token pricing (USD) for every model in
     * `pricing.prompt`/`pricing.completion`. Free ones (both exactly 0)
     * sort first; paid ones sort cheapest-first by prompt price, shown
     * as an approximate $ / 1M tokens figure.
     */
    private fun listOpenRouterModels(key: String): ModelListResult {
        val request = Request.Builder()
            .url("https://openrouter.ai/api/v1/models")
            .addHeader("Authorization", "Bearer $key")
            // OpenRouter asks clients to identify themselves with these
            // two; they don't affect whether a request is allowed, but
            // the reference voicetts project sends them and there's no
            // reason for this app to be the anonymous one.
            .addHeader("HTTP-Referer", "https://github.com/linguacall")
            .addHeader("X-Title", "LinguaCall")
            .get()
            .build()
        val (code, text) = NetworkClients.default.execute(request)
        if (code !in 200..299) {
            return ModelListResult.Failed(
                httpFailureReason(code, text),
                RegionBlockHeuristic.looksLikeRegionBlock(ApiProvider.OPENROUTER, code, text)
            )
        }

        val dataArray = JSONObject(text).optJSONArray("data") ?: return ModelListResult.Ok(emptyList())
        data class Entry(val id: String, val promptPrice: Double?)
        val entries = mutableListOf<Entry>()
        for (i in 0 until dataArray.length()) {
            val model = dataArray.getJSONObject(i)
            val id = model.optString("id")
            if (id.isBlank()) continue
            val pricing = model.optJSONObject("pricing")
            val promptPrice = pricing?.optString("prompt")?.toDoubleOrNull()
            val completionPrice = pricing?.optString("completion")?.toDoubleOrNull()
            val effectivePrice = if (promptPrice != null && completionPrice != null) {
                maxOf(promptPrice, completionPrice)
            } else {
                null
            }
            entries += Entry(id, effectivePrice)
        }

        val (free, paid) = entries.partition { it.promptPrice == 0.0 }
        val sortedFree = free.sortedBy { it.id }
        val sortedPaid = paid.sortedWith(compareBy({ it.promptPrice ?: Double.MAX_VALUE }, { it.id }))

        val result = (sortedFree.map { RemoteModel(it.id, "Free", true) }) +
            sortedPaid.map { entry ->
                val perMillion = (entry.promptPrice ?: 0.0) * 1_000_000
                val priceLabel = "$" + formatPrice(perMillion) + "/1M tok"
                RemoteModel(entry.id, priceLabel, false)
            }
        return ModelListResult.Ok(result)
    }

    /** Groq's /models endpoint carries no pricing — every model on a given key is reachable under that key's own rate limits, so there's nothing free/paid to sort by beyond the id itself. */
    private fun listGroqModels(key: String): ModelListResult {
        val request = Request.Builder()
            .url("https://api.groq.com/openai/v1/models")
            .addHeader("Authorization", "Bearer $key")
            .get()
            .build()
        val (code, text) = NetworkClients.default.execute(request)
        if (code !in 200..299) {
            return ModelListResult.Failed(
                httpFailureReason(code, text),
                RegionBlockHeuristic.looksLikeRegionBlock(ApiProvider.GROQ, code, text)
            )
        }

        val dataArray = JSONObject(text).optJSONArray("data") ?: return ModelListResult.Ok(emptyList())
        val ids = mutableListOf<String>()
        for (i in 0 until dataArray.length()) {
            val id = dataArray.getJSONObject(i).optString("id")
            // The same /models list also carries Whisper (speech-to-text),
            // TTS and prompt-guard classifier models — none of them answer
            // chat/completions, so they don't belong in a chat model picker.
            if (id.isNotBlank() &&
                !id.contains("whisper", ignoreCase = true) &&
                !id.contains("tts", ignoreCase = true) &&
                !id.contains("guard", ignoreCase = true) &&
                !id.contains("canopylabs", ignoreCase = true) &&
                !id.contains("orpheus", ignoreCase = true)
            ) {
                ids += id
            }
        }
        return ModelListResult.Ok(ids.sorted().map { RemoteModel(it, null, false) })
    }

    /** OpenAI's /models carries no pricing and lists every model family; keep the ones that answer chat/completions. */
    private fun listOpenAiModels(key: String): ModelListResult {
        val request = Request.Builder()
            .url("https://api.openai.com/v1/models")
            .addHeader("Authorization", "Bearer $key")
            .get()
            .build()
        val (code, text) = NetworkClients.default.execute(request)
        if (code !in 200..299) {
            return ModelListResult.Failed(
                httpFailureReason(code, text),
                RegionBlockHeuristic.looksLikeRegionBlock(ApiProvider.OPENAI, code, text)
            )
        }

        val dataArray = JSONObject(text).optJSONArray("data") ?: return ModelListResult.Ok(emptyList())
        val include = Regex("^(gpt-|o\\d|chatgpt-)", RegexOption.IGNORE_CASE)
        val exclude = Regex("audio|realtime|transcribe|tts|image|embed|moderat|search|instruct|codex|deep-research", RegexOption.IGNORE_CASE)
        val ids = mutableListOf<String>()
        for (i in 0 until dataArray.length()) {
            val id = dataArray.optJSONObject(i)?.optString("id").orEmpty()
            if (include.containsMatchIn(id) && !exclude.containsMatchIn(id)) ids += id
        }
        return ModelListResult.Ok(ids.sorted().map { RemoteModel(it, null, false) })
    }

    /** Gemini's ListModels endpoint carries no pricing either — filtered to models that actually support generateContent (the same endpoint also lists embedding/TTS/image models). */
    private fun listGeminiModels(key: String): ModelListResult {
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200")
            .addHeader("x-goog-api-key", key)
            .get()
            .build()
        val (code, text) = NetworkClients.resilient.execute(request)
        if (code !in 200..299) {
            return ModelListResult.Failed(
                httpFailureReason(code, text),
                RegionBlockHeuristic.looksLikeRegionBlock(ApiProvider.GEMINI, code, text)
            )
        }

        val modelsArray = JSONObject(text).optJSONArray("models") ?: return ModelListResult.Ok(emptyList())
        val ids = mutableListOf<String>()
        for (i in 0 until modelsArray.length()) {
            val model = modelsArray.getJSONObject(i)
            val methods = model.optJSONArray("supportedGenerationMethods")
            val supportsGenerateContent = methods != null && (0 until methods.length()).any {
                methods.getString(it) == "generateContent"
            }
            if (supportsGenerateContent) {
                ids += model.optString("name").substringAfterLast("/")
            }
        }
        return ModelListResult.Ok(ids.sorted().map { RemoteModel(it, null, false) })
    }

    private fun formatPrice(value: Double): String =
        if (value < 10) String.format("%.2f", value) else String.format("%.1f", value)

    /**
     * Builds the failure reason shown to the user. Always tries to
     * surface the provider's OWN error message (see [ProviderErrorParser])
     * rather than a raw/truncated body — a bare "HTTP 400" can mean
     * completely different things (an invalid key vs. Gemini's real,
     * non-key-related "User location is not supported for the API use"
     * region restriction) that look identical without it.
     */
    private fun httpFailureReason(code: Int, body: String): String {
        val detail = ProviderErrorParser.extractMessage(body)
        val label = when (code) {
            401, 403 -> "Key rejected"
            404 -> "Endpoint not found"
            429 -> "Rate limited"
            else -> null
        }
        return when {
            label != null && detail != null -> "$label (HTTP $code): $detail"
            label != null -> "$label (HTTP $code)"
            detail != null -> "HTTP $code: $detail"
            else -> "HTTP $code"
        }
    }

    /** Executes [request] and returns (status code, body text) — success body from [Response.body], error body from the same place since OkHttp doesn't split them like HttpURLConnection did. */
    private fun OkHttpClient.execute(request: Request): Pair<Int, String> {
        newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            return response.code to text
        }
    }
}
