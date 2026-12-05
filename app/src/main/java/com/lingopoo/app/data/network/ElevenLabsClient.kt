package com.lingopoo.app.data.network

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder

/**
 * ElevenLabs for the tutor's voice, the counterpart of [FishAudioClient]: real speech synthesis for calls and listening exercises,
 * and the voice-sample preview used by the Profile voice picker. Port of the web app's `js/network/elevenLabsClient.js`; unlike the
 * web it talks to ElevenLabs directly with the learner's own key (there is no server in between).
 */
object ElevenLabsClient {

    /** Multilingual and low-latency (a call waits for every reply); cheaper per character than eleven_multilingual_v2. */
    const val MODEL = "eleven_flash_v2_5"
    private const val MAX_TEXT_CHARS = 5000

    sealed class SynthesisResult {
        data class Ok(val file: File) : SynthesisResult()
        data class Failed(val reason: String, val status: Int? = null) : SynthesisResult()
    }

    sealed class PreviewResult {
        data class Ok(val file: File) : PreviewResult()
        data class Failed(val reason: String) : PreviewResult()
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** [keys] is ApiKeyStore.getAllKeys(ELEVENLABS); a refused key moves on to the next. */
    suspend fun synthesizeSpeech(
        context: Context,
        keys: List<String>,
        voiceId: String,
        text: String,
        outputFileName: String = "call_tts_${System.currentTimeMillis()}.mp3"
    ): SynthesisResult = withContext(Dispatchers.IO) {
        if (keys.none { it.isNotBlank() }) return@withContext SynthesisResult.Failed("No ElevenLabs key configured in Settings")
        if (text.isBlank()) return@withContext SynthesisResult.Failed("Nothing to say")
        KeyRotation.withKeyRotation(
            keys,
            failureOf = { r: SynthesisResult -> (r as? SynthesisResult.Failed)?.let { it.status to it.reason } },
            noKey = { SynthesisResult.Failed("No ElevenLabs key configured in Settings") },
            attempt = { key -> synthesizeChunked(context, key, voiceId, text, outputFileName) }
        )
    }

    /** A full-length listening script is longer than one request may be: it is cut at sentence ends and the mp3 parts are joined. */
    private fun synthesizeChunked(context: Context, key: String, voiceId: String, text: String, outputFileName: String): SynthesisResult {
        if (text.length <= MAX_TEXT_CHARS) return synthesizeOnce(context, key, voiceId, text, outputFileName)
        val chunks = ArrayList<String>()
        val current = StringBuilder()
        for (sentence in text.split(Regex("(?<=[.!?…])\\s+"))) {
            if (current.isNotEmpty() && current.length + sentence.length + 1 > MAX_TEXT_CHARS) { chunks.add(current.toString()); current.clear() }
            if (current.isNotEmpty()) current.append(' ')
            current.append(sentence)
        }
        if (current.isNotEmpty()) chunks.add(current.toString())
        val joined = File(context.cacheDir, outputFileName)
        joined.outputStream().use { out ->
            chunks.forEachIndexed { i, chunk ->
                when (val part = synthesizeOnce(context, key, voiceId, chunk, "$outputFileName.part")) {
                    is SynthesisResult.Failed -> { joined.delete(); return part }
                    is SynthesisResult.Ok -> { part.file.inputStream().use { it.copyTo(out) }; part.file.delete() }
                }
            }
        }
        return SynthesisResult.Ok(joined)
    }

    private fun synthesizeOnce(context: Context, key: String, voiceId: String, text: String, outputFileName: String): SynthesisResult = try {
        val json = JSONObject().put("text", text).put("model_id", MODEL)
        val request = Request.Builder()
            .url("https://api.elevenlabs.io/v1/text-to-speech/${enc(voiceId)}?output_format=mp3_44100_128")
            .addHeader("xi-api-key", key)
            .addHeader("Accept", "audio/mpeg")
            .post(json.toString().toRequestBody("application/json".toMediaType()))
            .build()
        NetworkClients.resilient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val detail = ProviderErrorParser.extractMessage(response.body?.string().orEmpty())
                SynthesisResult.Failed(if (detail != null) "HTTP ${response.code}: $detail" else "HTTP ${response.code}", response.code)
            } else {
                val body = response.body
                if (body == null) {
                    SynthesisResult.Failed("Empty audio response")
                } else {
                    val outFile = File(context.cacheDir, outputFileName)
                    body.byteStream().use { input -> outFile.outputStream().use { output -> input.copyTo(output) } }
                    if (outFile.length() == 0L) SynthesisResult.Failed("Empty audio response") else SynthesisResult.Ok(outFile)
                }
            }
        }
    } catch (e: IOException) {
        SynthesisResult.Failed(e.message ?: "Network error")
    } catch (e: Exception) {
        SynthesisResult.Failed(e.message ?: "Unexpected error")
    }

    /**
     * The voice's preview sample. No key and no credits: a voice from the public Voice Library publishes its sample, and that is
     * all a preview plays. Only a voice that is not in the library (one of the account's own) needs a key, and then the sample
     * comes from the account's voice, or — as a last resort — a few characters of [sampleText] synthesized.
     */
    suspend fun fetchVoiceSample(context: Context, keys: List<String>, voiceId: String, sampleText: String): PreviewResult =
        withContext(Dispatchers.IO) {
            val usable = keys.filter { it.isNotBlank() }
            val record = fetchVoiceRecord(voiceId, usable.firstOrNull())
            record.previewUrl?.let { url ->
                when (val downloaded = downloadSample(context, url)) {
                    is PreviewResult.Ok -> return@withContext downloaded
                    is PreviewResult.Failed -> if (usable.isEmpty()) return@withContext downloaded
                }
            }

            // Some voices expose sample IDs in the voice record without a usable preview_url.
            // The sample audio endpoint is the canonical alternative and accepts an optional key.
            for (sampleId in record.sampleIds) {
                val result = downloadSample(context, sampleAudioUrl(voiceId, sampleId), usable.firstOrNull())
                if (result is PreviewResult.Ok) return@withContext result
            }

            if (usable.isEmpty()) return@withContext PreviewResult.Failed(
                record.error ?: "ElevenLabs returned no playable preview for this voice"
            )

            when (val spoken = synthesizeSpeech(context, usable, voiceId, sampleText, "voice_preview_eleven.mp3")) {
                is SynthesisResult.Ok -> PreviewResult.Ok(spoken.file)
                is SynthesisResult.Failed -> PreviewResult.Failed(spoken.reason)
            }
        }

    private data class VoiceRecord(val previewUrl: String?, val sampleIds: List<String>, val error: String?)

    private fun fetchVoiceRecord(voiceId: String, key: String?): VoiceRecord = try {
        val builder = Request.Builder().url("https://api.elevenlabs.io/v1/voices/${enc(voiceId)}").get()
        if (!key.isNullOrBlank()) builder.addHeader("xi-api-key", key)
        NetworkClients.resilient.newCall(builder.build()).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = ProviderErrorParser.extractMessage(body)
                VoiceRecord(null, emptyList(), if (detail != null) "ElevenLabs HTTP ${response.code}: $detail" else "ElevenLabs HTTP ${response.code}")
            } else {
                val json = JSONObject(body)
                val ids = buildList {
                    val samples = json.optJSONArray("samples")
                    if (samples != null) for (i in 0 until samples.length()) {
                        val sampleId = samples.optJSONObject(i)?.optString("sample_id").orEmpty()
                        if (sampleId.isNotBlank()) add(sampleId)
                    }
                }
                VoiceRecord(json.optString("preview_url").takeIf { it.isNotBlank() }, ids, null)
            }
        }
    } catch (e: Exception) {
        VoiceRecord(null, emptyList(), "ElevenLabs voice lookup failed: ${e.message ?: "Network error"}")
    }

    private fun sampleAudioUrl(voiceId: String, sampleId: String) =
        "https://api.elevenlabs.io/v1/voices/${enc(voiceId)}/samples/${enc(sampleId)}/audio"

    private fun downloadSample(context: Context, url: String, key: String? = null): PreviewResult = try {
        val builder = Request.Builder().url(url).get()
        if (!key.isNullOrBlank()) builder.addHeader("xi-api-key", key)
        NetworkClients.resilient.newCall(builder.build()).execute().use { response ->
            val body = response.body
            if (!response.isSuccessful || body == null) {
                val detail = ProviderErrorParser.extractMessage(body?.string().orEmpty())
                PreviewResult.Failed(if (detail != null) "ElevenLabs HTTP ${response.code}: $detail" else "ElevenLabs HTTP ${response.code} downloading the sample clip")
            } else {
                val outFile = File(context.cacheDir, "voice_preview_eleven.mp3")
                body.byteStream().use { input -> outFile.outputStream().use { output -> input.copyTo(output) } }
                if (outFile.length() == 0L) PreviewResult.Failed("Empty audio response") else PreviewResult.Ok(outFile)
            }
        }
    } catch (e: Exception) {
        PreviewResult.Failed("ElevenLabs sample download failed: ${e.message ?: "Network error"}")
    }
}
