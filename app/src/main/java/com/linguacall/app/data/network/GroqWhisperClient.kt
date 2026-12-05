package com.linguacall.app.data.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Speech-to-text for the call screen, via Groq's Whisper endpoint
 * (OpenAI-compatible `/audio/transcriptions`, `whisper-large-v3`) — the
 * same provider and model the reference voicetts project uses for its
 * own voice input. Reuses whatever Groq key the user already has
 * configured for text models; Groq is the only provider this app talks
 * to that offers speech-to-text at all, so a call needs a Groq key for
 * transcription even when a different provider (OpenRouter/Gemini) is
 * configured for the conversation itself — see the call pre-flight
 * check in HomeFragment.
 */
object GroqWhisperClient {

    sealed class TranscriptionResult {
        /**
         * [detectedLanguageName] is Whisper's OWN language-ID guess for
         * THIS clip, and only this clip — a fresh, independent HTTP
         * request every call, carrying no memory of any earlier turn — as
         * the raw lowercase name it returns ("english", "russian",
         * "ukrainian", ...), null only if the response omitted it
         * entirely. Deliberately NOT narrowed down to this app's own
         * five supported languages here: an earlier version of this
         * client silently mapped any unrecognized name to null ("no
         * signal"), which meant a misdetection into some language this
         * app doesn't otherwise support (e.g. "ukrainian") was invisible
         * and therefore never corrected — see
         * [com.linguacall.app.ui.call.CallActivity.transcribeUserTurn]
         * and `SpeechLanguageDetection`, which do that classification
         * from the raw name instead, per-call, with nothing carried over
         * between turns.
         */
        data class Ok(val text: String, val detectedLanguageName: String?) : TranscriptionResult()

        /** Valid audio with no recognizable speech — normal during a call (silence/background noise), not an error. */
        data object NoSpeech : TranscriptionResult()
        data class Failed(val reason: String) : TranscriptionResult()
    }

    private const val URL = "https://api.groq.com/openai/v1/audio/transcriptions"
    private const val MODEL = "whisper-large-v3"

    /** @param languageCode ISO-639-1 hint (e.g. "en") for the language being SPOKEN — null lets Whisper detect it itself. */
    suspend fun transcribe(key: String, audioFile: File, languageCode: String?): TranscriptionResult =
        withContext(Dispatchers.IO) {
            if (key.isBlank()) return@withContext TranscriptionResult.Failed("No Groq key configured in Settings")
            if (!audioFile.exists() || audioFile.length() == 0L) {
                return@withContext TranscriptionResult.Failed("Empty recording")
            }

            val multipart = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("model", MODEL)
                // verbose_json (rather than the default plain-text/json
                // shape) is what surfaces Whisper's own detected
                // "language" — previously this client had zero visibility
                // into what language Whisper believed it heard, so a
                // misdetection (e.g. accented English mis-identified as
                // Spanish/French) could never even be noticed, let alone
                // corrected — see CallActivity's retry-on-mismatch logic,
                // which depends on this.
                .addFormDataPart("response_format", "verbose_json")
                .addFormDataPart("file", audioFile.name, audioFile.asRequestBody("audio/mp4".toMediaType()))
            if (!languageCode.isNullOrBlank()) multipart.addFormDataPart("language", languageCode)

            val request = Request.Builder()
                .url(URL)
                .addHeader("Authorization", "Bearer $key")
                .post(multipart.build())
                .build()

            try {
                NetworkClients.default.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val detail = ProviderErrorParser.extractMessage(raw)
                        return@withContext TranscriptionResult.Failed(
                            if (detail != null) "HTTP ${response.code}: $detail" else "HTTP ${response.code}"
                        )
                    }
                    val json = JSONObject(raw)
                    val text = json.optString("text").trim()
                    if (text.isBlank()) {
                        TranscriptionResult.NoSpeech
                    } else {
                        val language = json.optString("language").trim().lowercase().takeIf { it.isNotBlank() }
                        TranscriptionResult.Ok(text, language)
                    }
                }
            } catch (e: IOException) {
                TranscriptionResult.Failed(e.message ?: "Network error")
            } catch (e: Exception) {
                TranscriptionResult.Failed(e.message ?: "Unexpected error")
            }
        }
}
