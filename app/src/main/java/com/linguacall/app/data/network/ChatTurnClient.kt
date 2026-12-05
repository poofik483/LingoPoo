package com.linguacall.app.data.network

import com.linguacall.app.data.ApiProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** One turn of the call's conversation so far, in the order it happened. */
data class ChatTurn(val isUser: Boolean, val text: String)

/**
 * Gets the tutor's next line during a call from whichever text
 * provider the user configured (OpenAI/OpenRouter/Groq/Gemini) — the actual
 * conversational brain behind the call. Before this existed,
 * CallActivity never called any of these APIs at all: the "tutor" was
 * reading a fixed list of scripted phrases regardless of what the
 * learner said, because nothing in the app ever sent their speech
 * anywhere. This is what makes replies real.
 *
 * Every request rotates: a refused key moves on to the next stored key and an unavailable model to the next model of the
 * learner's rotation list (see [KeyRotation]).
 */
object ChatTurnClient {

    sealed class ChatTurnResult {
        data class Ok(val text: String) : ChatTurnResult()
        /** [status] is the HTTP code when there was one — what key / model rotation reads. */
        data class Failed(val reason: String, val likelyRegionBlock: Boolean = false, val status: Int? = null) : ChatTurnResult()
    }

    /** Plenty of room for a short spoken call reply — the default every call turn already relied on before [maxTokens] existed as a parameter. */
    const val DEFAULT_MAX_TOKENS = 500

    /**
     * Room for the model's hidden reasoning, added to every request. Thinking / reasoning models (Gemini 3.x flash, gpt-oss, Qwen,
     * R1-style) pay their chain of thought out of the SAME token limit as the answer, so a budget sized for the visible answer alone
     * (500 for a spoken reply, 1000 for an assessment) can be used up before the answer starts: the reply comes back empty
     * ("Empty response") or cut off mid-JSON. The limit is only a ceiling, so unused headroom costs nothing.
     */
    const val OUTPUT_HEADROOM_TOKENS = 3072

    private fun failureOf(result: ChatTurnResult): Pair<Int?, String>? =
        (result as? ChatTurnResult.Failed)?.let { it.status to it.reason }

    /**
     * [key] / [model] are the primary pair every call site hands over; the other stored keys and the model rotation are looked up
     * here (see [KeyRotation.keysFor] / [KeyRotation.modelsFor]) unless [keys] / [models] are given explicitly.
     */
    suspend fun send(
        provider: ApiProvider,
        key: String,
        model: String,
        systemPrompt: String,
        history: List<ChatTurn>,
        userText: String,
        maxTokens: Int = DEFAULT_MAX_TOKENS,
        purpose: String? = null,
        keys: List<String>? = null,
        models: List<String>? = null
    ): ChatTurnResult = withContext(Dispatchers.IO) {
        val allKeys = keys ?: KeyRotation.keysFor(provider, key)
        val rotation = models ?: KeyRotation.modelsFor(provider, model)
        val attemptModel: suspend (String) -> ChatTurnResult = { m ->
            val result = KeyRotation.withKeyRotation(
                allKeys,
                failureOf = ::failureOf,
                noKey = { ChatTurnResult.Failed("No key configured") },
                attempt = { k -> sendOne(provider, k, m, systemPrompt, history, userText, maxTokens) }
            )
            val failed = result as? ChatTurnResult.Failed
            ModelLog.log(provider.id, m, failed == null, failed?.status, failed?.reason, purpose)
            result
        }
        if (rotation.size < 2) attemptModel(model) else KeyRotation.withModelRotation(provider.id, rotation, ::failureOf, attemptModel)
    }

    private fun sendOne(
        provider: ApiProvider,
        key: String,
        model: String,
        systemPrompt: String,
        history: List<ChatTurn>,
        userText: String,
        maxTokens: Int
    ): ChatTurnResult = try {
        when (provider) {
            ApiProvider.OPENAI -> sendOpenAiCompatible(
                url = "https://api.openai.com/v1/chat/completions",
                provider = provider,
                client = NetworkClients.default,
                key = key,
                model = model,
                systemPrompt = systemPrompt,
                history = history,
                userText = userText,
                maxTokens = maxTokens
            )
            ApiProvider.OPENROUTER -> sendOpenAiCompatible(
                url = "https://openrouter.ai/api/v1/chat/completions",
                provider = provider,
                client = NetworkClients.default,
                key = key,
                model = model,
                systemPrompt = systemPrompt,
                history = history,
                userText = userText,
                maxTokens = maxTokens,
                extraHeaders = mapOf(
                    "HTTP-Referer" to "https://github.com/linguacall",
                    "X-Title" to "LinguaCall"
                )
            )
            ApiProvider.GROQ -> sendOpenAiCompatible(
                url = "https://api.groq.com/openai/v1/chat/completions",
                provider = provider,
                client = NetworkClients.default,
                key = key,
                model = model,
                systemPrompt = systemPrompt,
                history = history,
                userText = userText,
                maxTokens = maxTokens
            )
            ApiProvider.GEMINI -> sendGemini(key, model, systemPrompt, history, userText, maxTokens)
            ApiProvider.FISH_AUDIO -> ChatTurnResult.Failed("Fish Audio has no chat models")
            ApiProvider.ELEVENLABS -> ChatTurnResult.Failed("ElevenLabs has no chat models")
        }
    } catch (e: IOException) {
        ChatTurnResult.Failed(e.message ?: "Network error")
    } catch (e: Exception) {
        ChatTurnResult.Failed(e.message ?: "Unexpected error")
    }

    /**
     * OpenAI's current chat models differ from the other OpenAI-compatible providers: `max_tokens` is rejected by the gpt-5 /
     * o-series (they want `max_completion_tokens`), a custom `temperature` is rejected by those same reasoning models, and their
     * hidden reasoning should be kept short for a spoken reply. Non-reasoning models (gpt-4.1, gpt-4o) accept the same fields,
     * minus reasoning_effort.
     */
    internal fun openAiChatParams(model: String, limit: Int): JSONObject {
        val reasoning = Regex("^(gpt-5|o\\d)", RegexOption.IGNORE_CASE).containsMatchIn(model)
        return JSONObject().apply {
            put("max_completion_tokens", limit)
            if (reasoning) put("reasoning_effort", "low") else put("temperature", 0.7)
        }
    }

    private fun sendOpenAiCompatible(
        url: String,
        provider: ApiProvider,
        client: okhttp3.OkHttpClient,
        key: String,
        model: String,
        systemPrompt: String,
        history: List<ChatTurn>,
        userText: String,
        maxTokens: Int,
        extraHeaders: Map<String, String> = emptyMap()
    ): ChatTurnResult {
        val messages = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", systemPrompt))
            history.forEach { turn ->
                put(JSONObject().put("role", if (turn.isUser) "user" else "assistant").put("content", turn.text))
            }
            put(JSONObject().put("role", "user").put("content", userText))
        }
        val limit = maxTokens + OUTPUT_HEADROOM_TOKENS
        val bodyJson = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            if (provider == ApiProvider.OPENAI) {
                openAiChatParams(model, limit).let { p -> p.keys().forEach { put(it, p.get(it)) } }
            } else {
                put("temperature", 0.7)
                // A reasoning model's chain-of-thought eats into the token
                // budget before the real answer starts, so the response gets
                // cut off mid-thought with `content` left as JSON null — the
                // headroom above is what keeps a short spoken reply from
                // being starved. [PracticeAiClient]'s structured JSON
                // requests pass a much larger [maxTokens] instead, since a
                // truncated JSON object fails to parse outright.
                put("max_tokens", limit)
            }
        }
        val builder = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $key")
            .addHeader("Content-Type", "application/json")
        extraHeaders.forEach { (name, value) -> builder.addHeader(name, value) }
        val request = builder.post(bodyJson.toString().toRequestBody("application/json".toMediaType())).build()

        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                return ChatTurnResult.Failed(
                    httpFailureReason(response.code, raw),
                    RegionBlockHeuristic.looksLikeRegionBlock(provider, response.code, raw),
                    response.code
                )
            }
            val text = extractOpenAiText(raw)
            return if (text.isNullOrBlank()) ChatTurnResult.Failed("Empty response") else ChatTurnResult.Ok(text.trim())
        }
    }

    /**
     * Deliberately NOT `message?.optString("content")` — org.json's
     * `optString` converts a JSON `null` value to the literal STRING
     * "null" instead of a real Kotlin null (`JSONObject.NULL.toString()
     * == "null"`, and optString just calls toString() on whatever it
     * finds). `message.content` comes back as JSON `null` — not a
     * missing key, an explicit null — for reasoning models (DeepSeek
     * R1-style) whenever `max_tokens` cuts the response off before the
     * model finishes its chain-of-thought and starts the real answer;
     * their content only lands in a separate `reasoning` field until
     * then. Every reply reading "null" verbatim was exactly this: a
     * real string, not blank, sailing straight past the `isBlank()`
     * check below. `isNull(key)` is the correct way to ask.
     */
    private fun extractOpenAiText(raw: String): String? = try {
        val message = JSONObject(raw).optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("message")
        when {
            message == null || message.isNull("content") -> null
            else -> message.optString("content").takeIf { it.isNotBlank() }
        }
    } catch (e: Exception) {
        null
    }

    /**
     * Gemini wants a strict user / model alternation that STARTS with the user. A call's history starts with the tutor's own
     * opening line (the app sent a token to get it, not a message the student wrote) and can hold two tutor lines in a row (a
     * check-in after silence), so the raw history is not valid as it is: consecutive turns by the same speaker are merged, and a
     * leading tutor turn is preceded by the token that actually produced it.
     */
    internal fun geminiContents(history: List<ChatTurn>, userText: String): JSONArray {
        data class Entry(val role: String, val text: StringBuilder)
        val entries = ArrayList<Entry>()
        for (turn in history + ChatTurn(isUser = true, text = userText)) {
            val role = if (turn.isUser) "user" else "model"
            val last = entries.lastOrNull()
            if (last != null && last.role == role) last.text.append('\n').append(turn.text)
            else entries.add(Entry(role, StringBuilder(turn.text)))
        }
        if (entries.first().role != "user") entries.add(0, Entry("user", StringBuilder(OPENING_TOKEN)))
        return JSONArray().apply {
            entries.forEach { e ->
                put(
                    JSONObject().apply {
                        put("role", e.role)
                        put("parts", JSONArray().put(JSONObject().put("text", e.text.toString())))
                    }
                )
            }
        }
    }

    /** The literal "student" message that makes the tutor open the call itself (see CallActivity). */
    const val OPENING_TOKEN = "[CALL_START]"

    private fun sendGemini(
        key: String,
        model: String,
        systemPrompt: String,
        history: List<ChatTurn>,
        userText: String,
        maxTokens: Int
    ): ChatTurnResult {
        val bodyJson = JSONObject().apply {
            put("contents", geminiContents(history, userText))
            put(
                "systemInstruction",
                JSONObject().apply { put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))) }
            )
            // Same reasoning-model truncation risk as sendOpenAiCompatible's token limit above.
            put("generationConfig", JSONObject().apply { put("maxOutputTokens", maxTokens + OUTPUT_HEADROOM_TOKENS) })
        }
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .addHeader("x-goog-api-key", key)
            .addHeader("Content-Type", "application/json")
            .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
            .build()

        NetworkClients.resilient.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                return ChatTurnResult.Failed(
                    httpFailureReason(response.code, raw),
                    RegionBlockHeuristic.looksLikeRegionBlock(ApiProvider.GEMINI, response.code, raw),
                    response.code
                )
            }
            val text = extractGeminiText(raw)
            return if (text.isNullOrBlank()) ChatTurnResult.Failed("Empty response") else ChatTurnResult.Ok(text.trim())
        }
    }

    /**
     * Same `optString`-on-JSON-null gotcha as [extractOpenAiText] — a
     * part whose `text` value is an explicit JSON null would otherwise
     * silently append the literal string "null" into the reply instead
     * of being skipped. Less likely to trigger for Gemini in practice
     * (it doesn't expose the same reasoning/content split OpenAI-style
     * providers do), but the check costs nothing and closes the same
     * class of bug on this path too.
     */
    private fun extractGeminiText(raw: String): String? = try {
        val parts = JSONObject(raw).optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
        val builder = StringBuilder()
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i)
                if (part != null && !part.isNull("text")) {
                    builder.append(part.optString("text"))
                }
            }
        }
        builder.toString().takeIf { it.isNotBlank() }
    } catch (e: Exception) {
        null
    }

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
}
