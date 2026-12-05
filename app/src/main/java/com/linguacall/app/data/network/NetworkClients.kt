package com.linguacall.app.data.network

import android.util.Log
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * System DNS first, falling back to Cloudflare DNS-over-HTTPS ONLY when
 * the system resolver itself throws [UnknownHostException] for that
 * specific host. Ports the reference voicetts project's `DohDns`.
 *
 * The symptom that led here: voice preview (Fish Audio) and Gemini's
 * model list both timed out even with a working key, while OpenRouter
 * and Groq worked fine — on some networks, DNS resolution is blocked
 * for specific domains only (api.fish.audio, generativelanguage.googleapis.com
 * in this case), so a plain lookup hangs/fails before the request ever
 * reaches the provider. DoH goes out over HTTPS on port 443, which
 * normally isn't blocked even where plain DNS resolution for the same
 * host is — that's why this is scoped to the two domains that actually
 * need it (see [NetworkClients.resilient]) rather than applied
 * everywhere; OpenRouter/Groq already resolve fine with the system
 * resolver and don't need the extra round-trip.
 *
 * This does NOT help if the block is by IP/traffic rather than DNS —
 * that needs a VPN/proxy, which is outside what a resolver swap can fix.
 */
private class FallbackDns : Dns {

    private val dohBootstrapClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    override fun lookup(hostname: String): List<InetAddress> {
        return try {
            Dns.SYSTEM.lookup(hostname)
        } catch (e: UnknownHostException) {
            Log.w(TAG, "System DNS failed for $hostname, trying Cloudflare DoH", e)
            resolveViaCloudflareDoh(hostname) ?: throw e
        }
    }

    private fun resolveViaCloudflareDoh(hostname: String): List<InetAddress>? {
        return try {
            val request = Request.Builder()
                .url("https://cloudflare-dns.com/dns-query?name=$hostname&type=A")
                .addHeader("Accept", "application/dns-json")
                .build()

            dohBootstrapClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                val answers = JSONObject(body).optJSONArray("Answer") ?: return null

                val addresses = mutableListOf<InetAddress>()
                for (i in 0 until answers.length()) {
                    val answer = answers.getJSONObject(i)
                    // type 1 = A record (IPv4) — enough for this fallback, and simpler than also requesting AAAA.
                    if (answer.optInt("type") == 1) {
                        val ip = answer.optString("data")
                        if (ip.isNotBlank()) addresses += InetAddress.getByName(ip)
                    }
                }
                addresses.ifEmpty { null }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Cloudflare DoH resolution also failed for $hostname", e)
            null
        }
    }

    companion object {
        private const val TAG = "FallbackDns"
    }
}

/**
 * Shared OkHttp clients for every provider network call in the app.
 * [resilient] is only for hosts known to sometimes have their plain DNS
 * resolution blocked (Fish Audio, Gemini) — see [FallbackDns]; every
 * other client call uses [default].
 */
object NetworkClients {
    val default: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        // Was 45s — too tight once exam/reading/listening generation
        // started asking for up to ~8000 output tokens (see
        // PracticeAiClient.tokenBudgetFor): a slower model can
        // legitimately take longer than 45s just to finish generating
        // and transmitting that much text, so this client was cutting
        // the response off mid-generation before the model was even
        // done — indistinguishable from an "empty response" or truncated
        // JSON on the receiving end, but really just this timeout firing
        // too early for a genuinely large, in-progress completion. Call
        // turns (short replies) are unaffected in the normal case — this
        // only matters for how long a call is allowed to wait before
        // giving up, not how long an ordinary reply actually takes.
        //
        // Raised again, 90s -> 180s, for the same reason one step
        // further along: a single graded reading request now produces a
        // complete exam section — a 750-950 word passage PLUS thirteen
        // questions with explanations, several thousand output tokens of
        // dense prose in one non-streamed response. At the token rates
        // slower models actually manage, that legitimately lands near
        // 90s, so the old ceiling would have turned "this took a while"
        // into a spurious failure on exactly the requests that matter
        // most. Nothing here makes an ordinary call turn any slower:
        // this bounds how long a request may WAIT, not how long a normal
        // one takes.
        .callTimeout(180, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    val resilient: OkHttpClient = default.newBuilder()
        .dns(FallbackDns())
        .build()
}
