package com.linguacall.app.data.network

import android.content.Context
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Direct, in-process Supertonic 3 TTS.
 *
 * This intentionally does NOT use Android TextToSpeech. The Supertonic model
 * is downloaded on first use by [SupertonicModelManager], stored in the app's
 * private files directory, and then executed locally through sherpa-onnx.
 */
object SystemTtsClient {
    sealed class SynthesisResult {
        data class Ok(val file: File) : SynthesisResult()
        data class Failed(val reason: String) : SynthesisResult()
    }

    data class SonicVoice(
        val id: String,
        val label: String,
        val gender: String,
        val sid: Int
    )

    // Names are metadata for the current Supertonic 3 voice catalog. The actual
    // number of voices is read from the installed voice.bin so a future model
    // with a different speaker count does not silently keep a stale list.
    private val knownVoices = mapOf(
        0 to SonicVoice("F1", "Sarah", "Female", 0),
        1 to SonicVoice("F2", "Lily", "Female", 1),
        2 to SonicVoice("F3", "Jessica", "Female", 2),
        3 to SonicVoice("F4", "Olivia", "Female", 3),
        4 to SonicVoice("F5", "Emily", "Female", 4),
        5 to SonicVoice("M1", "Alex", "Male", 5),
        6 to SonicVoice("M2", "James", "Male", 6),
        7 to SonicVoice("M3", "Robert", "Male", 7),
        8 to SonicVoice("M4", "Sam", "Male", 8),
        9 to SonicVoice("M5", "Daniel", "Male", 9),
    )

    private fun fallbackVoice(sid: Int): SonicVoice =
        SonicVoice("S${sid + 1}", "Sonic voice ${sid + 1}", "Speaker", sid)

    private fun buildConfig(modelDir: File): OfflineTtsConfig = OfflineTtsConfig(
        model = OfflineTtsModelConfig(
            supertonic = OfflineTtsSupertonicModelConfig(
                durationPredictor = File(modelDir, "duration_predictor.int8.onnx").path,
                textEncoder = File(modelDir, "text_encoder.int8.onnx").path,
                vectorEstimator = File(modelDir, "vector_estimator.int8.onnx").path,
                vocoder = File(modelDir, "vocoder.int8.onnx").path,
                ttsJson = File(modelDir, "tts.json").path,
                unicodeIndexer = File(modelDir, "unicode_indexer.bin").path,
                voiceStyle = File(modelDir, "voice.bin").path,
            ),
            numThreads = 2,
            debug = false,
            provider = "cpu"
        ),
        maxNumSentences = 1,
        silenceScale = SILENCE_SCALE
    )

    /**
     * Multiplier sherpa-onnx applies to the pause it inserts at punctuation and
     * between sentences. The library default is 0.2, which compresses every
     * comma and full stop to almost nothing and makes the tutor sound like it
     * is reading one endless line. 1.0 is the model's natural phrasing.
     */
    private const val SILENCE_SCALE = 1.0f

    /**
     * Returns the Supertonic 3 voice catalog without creating the native TTS
     * engine. This keeps the first voice-list open safe immediately after the
     * model is installed; the native engine is only created when audio is
     * actually previewed/generated.
     */
    suspend fun getSonicVoices(context: Context): List<SonicVoice> =
        withContext(Dispatchers.Default) {
            if (!SupertonicModelManager.isInstalled(context)) emptyList()
            else knownVoices.values.sortedBy { it.sid }
        }

    suspend fun synthesizeSpeech(
        context: Context,
        languageCode: String,
        text: String,
        voiceName: String? = null
    ): SynthesisResult = withContext(Dispatchers.Default) {
        if (text.isBlank()) return@withContext SynthesisResult.Failed("Nothing to say")
        val modelDir = SupertonicModelManager.modelDirectory(context)
        if (!SupertonicModelManager.isInstalled(context)) {
            return@withContext SynthesisResult.Failed("SonicTTS model is not downloaded yet")
        }

        val config = buildConfig(modelDir)

        val outFile = File(
            context.cacheDir,
            "call_sonic_tts_${System.currentTimeMillis()}_${UUID.randomUUID()}.wav"
        )

        var tts: OfflineTts? = null
        try {
            tts = OfflineTts(config = config)
            val voice = knownVoices.values.firstOrNull { it.id == voiceName }
                ?: knownVoices[0]
                ?: return@withContext SynthesisResult.Failed("SonicTTS has no speakers")
            val generation = GenerationConfig(
                sid = voice.sid,
                speed = 1.0f,
                // Without this the sherpa default (0.2) applies and overrides
                // whatever OfflineTtsConfig says, because generateWithConfig
                // reads the silence scale off the generation config.
                silenceScale = SILENCE_SCALE,
                numSteps = 8,
                extra = mapOf("lang" to languageCode)
            )
            val audio = tts.generateWithConfig(text = prepareForSpeech(text), config = generation)
            audio.save(outFile.path)
            if (!outFile.exists() || outFile.length() <= 44L) {
                return@withContext SynthesisResult.Failed("SonicTTS produced no audio")
            }
            SynthesisResult.Ok(outFile)
        } catch (e: Exception) {
            outFile.delete()
            SynthesisResult.Failed(e.message ?: "SonicTTS synthesis failed")
        } finally {
            try { tts?.release() } catch (_: Exception) {}
        }
    }

    /**
     * Normalizes punctuation into the small set Supertonic actually phrases on.
     *
     * The model pauses on `, . ? ! ; :` and on nothing else, so typographic
     * quotes, em dashes, ellipses and markdown emphasis either read as silence
     * or get spelled out. Rewriting them to a plain equivalent is what turns a
     * tutor reply into something with breaths in it. A line with no terminal
     * punctuation also gets a full stop, otherwise the last clause runs off the
     * end without settling.
     */
    private fun prepareForSpeech(raw: String): String {
        var t = raw.trim()

        // Markdown the LLM sometimes emits — never meant to be heard.
        t = t.replace(Regex("""\*\*|\*|__|_|`"""), "")

        // Typographic punctuation -> ASCII the frontend recognizes.
        t = t.replace('’', '\'').replace('‘', '\'')
            .replace('“', '"').replace('”', '"')
            .replace('…', '.')              // ellipsis -> a single stop
            .replace(Regex("""\s*[—–]\s*"""), ", ")  // em/en dash -> comma pause
            .replace('，', ',').replace('、', ',')     // CJK commas
            .replace('。', '.')                             // CJK full stop
            .replace('？', '?').replace('！', '!')

        // Paragraph breaks are sentence breaks; plain newlines are pauses.
        t = t.replace(Regex("""\n{2,}"""), ". ").replace('\n', ' ')

        // Collapse runs like "?!" or ",," that would double the silence, and
        // tighten spacing so the pause comes from the mark, not from the gaps.
        t = t.replace(Regex("""([,.;:?!])[\s,.;:?!]*([,.;:?!])"""), "$2")
            .replace(Regex("""\s+([,.;:?!])"""), "$1")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()

        // A line made only of markup would normalize to nothing — say the
        // original rather than generating silence.
        if (t.isBlank()) return raw.trim()

        if (t.last() !in ".?!;:,") t += "."
        return t
    }

    fun isAvailable(context: Context): Boolean = SupertonicModelManager.isInstalled(context)
}
