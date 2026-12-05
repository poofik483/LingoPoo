package com.linguacall.app.data.network

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Fish Audio: a free-preview download for the Settings voice picker,
 * and the real, billed TTS synthesis actually used to voice the tutor
 * during a call (see [synthesizeSpeech] — CallActivity is the only
 * caller, since a call genuinely needs newly-generated speech and
 * there is no way around that).
 *
 * Uses [NetworkClients.resilient] (OkHttp + a DNS fallback) — on some
 * networks, DNS resolution for api.fish.audio specifically is blocked/
 * times out with the system resolver.
 */
object FishAudioClient {

    sealed class PreviewResult {
        data class Ok(val file: File) : PreviewResult()
        data class Failed(val reason: String) : PreviewResult()
    }

    sealed class SynthesisResult {
        data class Ok(val file: File) : SynthesisResult()
        data class Failed(val reason: String, val status: Int? = null) : SynthesisResult()
    }

    /**
     * Real speech synthesis (`POST /v1/tts`) — this is the one place in
     * the app that's supposed to spend TTS credits, because a call
     * needs the tutor to actually say something new every turn. The
     * `model` header selects the free-tier model; without it Fish Audio
     * silently falls back to a paid tier (see the HTTP 402 this app used
     * to hit before that header was added).
     */
    suspend fun synthesizeSpeech(
        context: Context,
        key: String,
        voiceReferenceId: String,
        text: String,
        outputFileName: String = "call_tts_${System.currentTimeMillis()}.mp3"
    ): SynthesisResult = withContext(Dispatchers.IO) {
        if (key.isBlank()) return@withContext SynthesisResult.Failed("No Fish Audio key configured in Settings")
        if (text.isBlank()) return@withContext SynthesisResult.Failed("Nothing to say")
        // A refused key (401/402/403/429) moves on to the next stored key — see KeyRotation.
        KeyRotation.withKeyRotation(
            KeyRotation.keysFor(com.linguacall.app.data.ApiProvider.FISH_AUDIO, key),
            failureOf = { r: SynthesisResult -> (r as? SynthesisResult.Failed)?.let { it.status to it.reason } },
            noKey = { SynthesisResult.Failed("No Fish Audio key configured in Settings") },
            attempt = { k -> synthesizeOnce(context, k, voiceReferenceId, text, outputFileName) }
        )
    }

    private fun synthesizeOnce(context: Context, key: String, voiceReferenceId: String, text: String, outputFileName: String): SynthesisResult {

        try {
            val json = JSONObject().apply {
                put("text", text)
                put("reference_id", voiceReferenceId)
                put("format", "mp3")
            }
            val request = Request.Builder()
                .url("https://api.fish.audio/v1/tts")
                .addHeader("Authorization", "Bearer $key")
                .addHeader("Content-Type", "application/json")
                .addHeader("model", "s2.1-pro-free")
                .post(json.toString().toRequestBody("application/json".toMediaType()))
                .build()

            return NetworkClients.resilient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val errorBody = response.body?.string().orEmpty()
                    val detail = ProviderErrorParser.extractMessage(errorBody)
                    return@use SynthesisResult.Failed(
                        if (detail != null) "HTTP ${response.code}: $detail" else "HTTP ${response.code}",
                        response.code
                    )
                }
                val responseBody = response.body ?: return@use SynthesisResult.Failed("Empty audio response")
                val outFile = File(context.cacheDir, outputFileName)
                responseBody.byteStream().use { input ->
                    outFile.outputStream().use { output -> input.copyTo(output) }
                }
                if (outFile.length() == 0L) SynthesisResult.Failed("Empty audio response") else SynthesisResult.Ok(outFile)
            }
        } catch (e: IOException) {
            return SynthesisResult.Failed(e.message ?: "Network error")
        } catch (e: Exception) {
            return SynthesisResult.Failed(e.message ?: "Unexpected error")
        }
    }

    /**
     * A public voice's record (and its sample) needs no key at all; only a private voice does — so the key is used only when the
     * public lookup finds nothing. [key] may be null/blank for a keyless preview.
     */
    suspend fun fetchVoiceSample(
        context: Context,
        key: String?,
        voiceReferenceId: String
    ): PreviewResult = withContext(Dispatchers.IO) {
        val publicLookup = fetchVoiceSampleOnce(context, null, voiceReferenceId)
        if (publicLookup is PreviewResult.Ok) return@withContext publicLookup
        if (key.isNullOrBlank()) return@withContext publicLookup
        fetchVoiceSampleOnce(context, key, voiceReferenceId)
    }

    private fun fetchVoiceSampleOnce(
        context: Context,
        key: String?,
        voiceReferenceId: String
    ): PreviewResult {
        try {
            val metadataRequest = Request.Builder()
                .url("https://api.fish.audio/model/$voiceReferenceId")
                .apply { if (!key.isNullOrBlank()) addHeader("Authorization", "Bearer $key") }
                .get()
                .build()

            val sampleUrl = NetworkClients.resilient.newCall(metadataRequest).execute().use { response ->
                if (!response.isSuccessful) {
                    val errorBody = response.body?.string().orEmpty()
                    return PreviewResult.Failed(
                        "HTTP ${response.code}${if (errorBody.isNotBlank()) ": ${errorBody.take(160)}" else ""}"
                    )
                }
                val body = response.body?.string().orEmpty()
                val samples = JSONObject(body).optJSONArray("samples")
                if (samples == null || samples.length() == 0) {
                    return PreviewResult.Failed("This voice has no preview sample on Fish Audio")
                }
                samples.getJSONObject(0).optString("audio").takeIf { it.isNotBlank() }
                    ?: return PreviewResult.Failed("This voice has no preview sample on Fish Audio")
            }

            val audioRequest = Request.Builder().url(sampleUrl).get().build()
            return NetworkClients.resilient.newCall(audioRequest).execute().use { response ->
                if (!response.isSuccessful) {
                    return PreviewResult.Failed("HTTP ${response.code} downloading the sample clip")
                }
                val responseBody = response.body ?: return PreviewResult.Failed("Empty audio response")
                val outFile = File(context.cacheDir, "voice_preview.mp3")
                responseBody.byteStream().use { input ->
                    outFile.outputStream().use { output -> input.copyTo(output) }
                }

                if (outFile.length() == 0L) {
                    PreviewResult.Failed("Empty audio response")
                } else {
                    PreviewResult.Ok(outFile)
                }
            }
        } catch (e: IOException) {
            return PreviewResult.Failed(e.message ?: "Network error")
        } catch (e: Exception) {
            return PreviewResult.Failed(e.message ?: "Unexpected error")
        }
    }
}
