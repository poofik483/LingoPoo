package com.linguacall.app.data.network

import org.json.JSONObject

/**
 * Extracts a real, human-readable error message from a provider's JSON
 * error body instead of showing a raw/truncated body. This matters a
 * lot in practice: OpenRouter/Groq/Gemini all put the actual reason in
 * `error.message`, and it's often the ONLY way to tell two very
 * different failures apart that otherwise look identical from the HTTP
 * code alone — Gemini in particular returns plain HTTP 400 for both
 * "API key not valid" AND "User location is not supported for the API
 * use" (a real region restriction Google enforces on their end,
 * unrelated to the key and not something a client-side fix like a
 * different DNS resolver can work around). Without surfacing the real
 * message, both looked like a generic, unexplained 400.
 */
object ProviderErrorParser {
    private const val MAX_MESSAGE_LENGTH = 300

    /** The provider's own error message, or null if the body didn't parse as the expected shape. */
    fun extractMessage(rawBody: String): String? {
        val extracted = runCatching {
            val root = JSONObject(rawBody)
            val error = root.optJSONObject("error")
            when {
                error != null -> listOf(
                    error.optString("message"),
                    error.optString("status")
                ).firstOrNull { it.isNotBlank() }
                root.optString("message").isNotBlank() -> root.optString("message")
                // ElevenLabs: { detail: { status, message } } (or a plain string)
                root.optJSONObject("detail") != null -> root.optJSONObject("detail")!!.let { d ->
                    listOf(d.optString("message"), d.optString("status")).firstOrNull { it.isNotBlank() }
                }
                root.optString("detail").isNotBlank() -> root.optString("detail")
                else -> null
            }
        }.getOrNull()

        return extracted?.trim()?.takeIf { it.isNotBlank() }?.let { sanitize(it).take(MAX_MESSAGE_LENGTH) }
    }

    // Error payloads should never be echoed back verbatim: some providers
    // include request metadata that could contain the key itself.
    private fun sanitize(value: String): String = value
        .replace(Regex("(?i)(api[-_ ]?key|authorization|bearer)\\s*[:=]\\s*[^,;\\s]+"), "$1=[redacted]")
        .replace(Regex("(?i)key=[^&\\s]+"), "key=[redacted]")
}
