package com.linguacall.app.data.network

import com.linguacall.app.data.ApiProvider

/**
 * Recognises the "your request was refused because of where it came
 * from" family of failures, which look like completely ordinary auth
 * errors unless you know what to look for.
 *
 * Why this exists: OpenRouter, Groq and Gemini were all failing at the
 * same time with a working set of keys — OpenRouter 403, Groq 403,
 * Gemini HTTP 400 "User location is not supported for the API use" —
 * while the same keys worked from another app on the same phone. Three
 * providers refusing at once is not three coincidences: all three sit
 * behind origin/region filtering (Gemini says so explicitly; OpenRouter
 * and Groq are behind Cloudflare, which answers 403 at the edge before
 * the key is ever looked at). A key that is genuinely wrong gets 401
 * from OpenRouter/Groq and "API key not valid" from Google — different
 * responses entirely.
 *
 * What the app can and cannot do about it: nothing in the request is
 * fixable here. The provider is refusing the IP address the request
 * arrived from, so the only fix is at the network level — which, on
 * Android, usually means the app isn't covered by the VPN/proxy the
 * other app is using (per-app routing is the default in most proxy
 * clients, and a freshly installed app is never on that list). This
 * class exists so the app can SAY that instead of showing a bare
 * "HTTP 403" and leaving the user to guess.
 *
 * Deliberately a heuristic, not a claim of certainty — see
 * [looksLikeRegionBlock]. It only ever adds an explanatory hint; the
 * provider's own error text is always shown as well.
 */
object RegionBlockHeuristic {

    private val MESSAGE_MARKERS = listOf(
        "user location is not supported",
        "location is not supported",
        "not available in your country",
        "not available in your region",
        "unsupported_country",
        "unsupported country",
        "country_not_supported",
        "region is not supported",
        "access denied",
        "error code: 1020",
        "cloudflare"
    )

    /**
     * True when this failure is more likely about WHERE the request came
     * from than about the key itself.
     *
     * - Any provider, HTTP 451: unavailable for legal reasons, by definition.
     * - Gemini: Google states the reason in the body, so match on it.
     * - OpenRouter / Groq: both use 401 for a bad key and 403 at the
     *   Cloudflare edge for a refused origin, so a 403 on a plain GET
     *   of the model list is the signal.
     * - Fish Audio: no region filtering observed, so never flagged —
     *   its failures are genuinely about the key or the account balance.
     */
    fun looksLikeRegionBlock(provider: ApiProvider, code: Int, rawBody: String): Boolean {
        if (code == 451) return true

        val body = rawBody.lowercase()
        if (MESSAGE_MARKERS.any { body.contains(it) }) return true

        return when (provider) {
            ApiProvider.OPENROUTER, ApiProvider.GROQ -> code == 403
            ApiProvider.GEMINI, ApiProvider.OPENAI, ApiProvider.FISH_AUDIO, ApiProvider.ELEVENLABS -> false
        }
    }
}
