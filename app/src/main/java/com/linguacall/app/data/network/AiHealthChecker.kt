package com.linguacall.app.data.network

import com.linguacall.app.data.ApiProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/**
 * "Does this key actually work?" — a lightweight, low-cost request per
 * provider (list-models / auth-check style endpoints, never a full
 * generation call) so Settings can show a real pass/fail instead of
 * just trusting that a pasted string is a valid key.
 *
 * These are the standard endpoints documented by each provider at the
 * time this was written; provider APIs can change shape, which is
 * exactly the failure this check is meant to surface rather than hide.
 *
 * Gemini and Fish Audio use [NetworkClients.resilient] — on some
 * networks, plain DNS resolution for those two domains specifically is
 * blocked, which otherwise surfaces here as a timeout even for a
 * perfectly valid key. See [NetworkClients].
 */
object AiHealthChecker {

    sealed class CheckResult {
        data class Ok(val detail: String) : CheckResult()
        /**
         * [likelyRegionBlock] means the provider refused the request
         * because of where it came from rather than because of the key
         * — see [RegionBlockHeuristic].
         */
        data class Failed(val reason: String, val likelyRegionBlock: Boolean = false) : CheckResult()
    }

    /** Tries [keys] in order (primary, then backups) and stops at the first one that works. */
    suspend fun checkAnyKey(provider: ApiProvider, keys: List<String>, model: String?): CheckResult {
        if (keys.isEmpty()) return CheckResult.Failed("No key configured")
        var lastFailure: CheckResult.Failed? = null
        for ((index, key) in keys.withIndex()) {
            when (val result = check(provider, key, model)) {
                is CheckResult.Ok -> return if (index == 0) {
                    result
                } else {
                    CheckResult.Ok("${result.detail} (via backup key #${index})")
                }
                is CheckResult.Failed -> lastFailure = result
            }
        }
        return lastFailure ?: CheckResult.Failed("Unknown error")
    }

    suspend fun check(provider: ApiProvider, key: String, model: String?): CheckResult = withContext(Dispatchers.IO) {
        if (key.isBlank()) return@withContext CheckResult.Failed("Empty key")
        try {
            when (provider) {
                ApiProvider.OPENROUTER -> checkBearerGet(
                    NetworkClients.default,
                    "https://openrouter.ai/api/v1/auth/key",
                    key,
                    provider,
                    // OpenRouter asks clients to identify themselves;
                    // same two headers the model-list call sends.
                    mapOf(
                        "HTTP-Referer" to "https://github.com/linguacall",
                        "X-Title" to "LinguaCall"
                    )
                )
                ApiProvider.GROQ -> checkBearerGet(
                    NetworkClients.default,
                    "https://api.groq.com/openai/v1/models",
                    key,
                    provider
                )
                ApiProvider.OPENAI -> checkBearerGet(
                    NetworkClients.default,
                    "https://api.openai.com/v1/models",
                    key,
                    provider
                )
                ApiProvider.GEMINI -> checkGemini(key)
                ApiProvider.FISH_AUDIO -> checkFishAudio(key)
                ApiProvider.ELEVENLABS -> checkElevenLabs(key)
            }
        } catch (e: IOException) {
            CheckResult.Failed(e.message ?: "Network error")
        } catch (e: Exception) {
            CheckResult.Failed(e.message ?: "Unexpected error")
        }
    }

    private fun checkBearerGet(
        client: okhttp3.OkHttpClient,
        urlString: String,
        key: String,
        provider: ApiProvider,
        extraHeaders: Map<String, String> = emptyMap()
    ): CheckResult {
        val builder = Request.Builder()
            .url(urlString)
            .addHeader("Authorization", "Bearer $key")
        extraHeaders.forEach { (name, value) -> builder.addHeader(name, value) }
        return client.newCall(builder.get().build()).execute().evaluate(provider)
    }

    private fun checkGemini(key: String): CheckResult {
        // Auth via the x-goog-api-key header, not a ?key= query param —
        // matches every other Gemini call in this app (ModelCatalogClient)
        // and voicetts's own GeminiClient. Both forms are accepted by
        // Google, but a stray ?key= in a URL can end up logged by an
        // intermediate proxy, and keeping every Gemini request on the same
        // auth path removes one variable when comparing behavior.
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models")
            .addHeader("x-goog-api-key", key)
            .get()
            .build()
        return NetworkClients.resilient.newCall(request).execute().evaluate(ApiProvider.GEMINI)
    }

    private fun checkFishAudio(key: String): CheckResult {
        // Fish Audio doesn't expose a dedicated "verify key" endpoint;
        // listing the account's voice models is the lightest
        // authenticated call that still proves the key works.
        val request = Request.Builder()
            .url("https://api.fish.audio/model?self=true&page_size=1")
            .addHeader("Authorization", "Bearer $key")
            .get()
            .build()
        return NetworkClients.resilient.newCall(request).execute().evaluate(ApiProvider.FISH_AUDIO)
    }

    private fun checkElevenLabs(key: String): CheckResult {
        // /v1/models is the lightest authenticated call. A key restricted to
        // text-to-speech answers 401 "missing_permissions": the key itself is fine.
        val request = Request.Builder()
            .url("https://api.elevenlabs.io/v1/models")
            .addHeader("xi-api-key", key)
            .get()
            .build()
        NetworkClients.resilient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (response.code == 401 && Regex("missing_permissions", RegexOption.IGNORE_CASE).containsMatchIn(body)) {
                return CheckResult.Ok("Key accepted (limited permissions)")
            }
            return evaluateCode(ApiProvider.ELEVENLABS, response.code, body)
        }
    }

    private fun Response.evaluate(provider: ApiProvider): CheckResult =
        use { response -> evaluateCode(provider, response.code, response.body?.string().orEmpty()) }

    private fun evaluateCode(provider: ApiProvider, code: Int, errorBody: String): CheckResult {
        if (code in 200..299) return CheckResult.Ok("Connected (HTTP $code)")
        val detail = ProviderErrorParser.extractMessage(errorBody)
        val reason = when (code) {
            401, 403 -> if (detail != null) "Key rejected (HTTP $code): $detail" else "Key rejected (HTTP $code)"
            404 -> "Endpoint not found (HTTP $code) — the provider may have changed its API"
            429 -> if (detail != null) "Rate limited (HTTP $code): $detail" else "Rate limited (HTTP $code)"
            else -> if (detail != null) "HTTP $code: $detail" else "HTTP $code"
        }
        return CheckResult.Failed(reason, RegionBlockHeuristic.looksLikeRegionBlock(provider, code, errorBody))
    }

}
