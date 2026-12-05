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
        data class Ok(val file: File? = null, val url: String? = null) : PreviewResult()
        data class Failed(val reason: String, val status: Int? = null) : PreviewResult()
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

    /** Mirrors LinguaCall's sampleOnce: fetch the key-authorized voice record, stream its preview URL, then synthesize a short sample. */
    suspend fun fetchVoiceSample(context: Context, keys: List<String>, voiceId: String, sampleText: String): PreviewResult =
        withContext(Dispatchers.IO) {
            val usable = keys.filter { it.isNotBlank() }
            if (usable.isEmpty()) return@withContext PreviewResult.Failed("No ElevenLabs key configured in Settings")
            KeyRotation.withKeyRotation(
                usable,
                failureOf = { result: PreviewResult -> (result as? PreviewResult.Failed)?.let { it.status to it.reason } },
                noKey = { PreviewResult.Failed("No ElevenLabs key configured in Settings") },
                attempt = { key -> sampleOnce(context, key, voiceId, sampleText) }
            )
        }

    private suspend fun sampleOnce(context: Context, key: String, voiceId: String, sampleText: String): PreviewResult = try {
        val request = Request.Builder()
            .url("https://api.elevenlabs.io/v1/voices/${enc(voiceId)}")
            .addHeader("xi-api-key", key)
            .get()
            .build()
        NetworkClients.resilient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = ProviderErrorParser.extractMessage(body)
                val reason = if (detail != null) "ElevenLabs HTTP ${response.code}: $detail" else "ElevenLabs HTTP ${response.code}"
                if (KeyRotation.isKeyFailure(response.code, reason)) return@use PreviewResult.Failed(reason, response.code)
                return@use synthesizePreview(context, listOf(key), voiceId, sampleText)
            }
            val url = JSONObject(body).optString("preview_url").takeIf { it.isNotBlank() }
            if (url != null) PreviewResult.Ok(url = url)
            else synthesizePreview(context, listOf(key), voiceId, sampleText)
        }
    } catch (e: Exception) {
        PreviewResult.Failed("ElevenLabs voice lookup failed: ${e.message ?: "Network error"}")
    }

    private suspend fun synthesizePreview(context: Context, keys: List<String>, voiceId: String, sampleText: String): PreviewResult =
        when (val spoken = synthesizeSpeech(context, keys, voiceId, sampleText, "voice_preview_eleven.mp3")) {
            is SynthesisResult.Ok -> PreviewResult.Ok(file = spoken.file)
            is SynthesisResult.Failed -> PreviewResult.Failed(spoken.reason, spoken.status)
        }
}
