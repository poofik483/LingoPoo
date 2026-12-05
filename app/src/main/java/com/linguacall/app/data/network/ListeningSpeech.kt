package com.linguacall.app.data.network

import android.content.Context
import com.linguacall.app.data.ApiKeyStore
import com.linguacall.app.data.ApiProvider
import com.linguacall.app.data.SettingsRepository
import com.linguacall.app.model.TtsService
import java.io.File

/**
 * Speaks a listening script using the TTS backend the learner actually
 * chose, for every screen that plays one — Practice, Exam and Final
 * Exam.
 *
 * This exists because all three of them used to call [FishAudioClient]
 * directly, hardcoded. [SettingsRepository.ttsService] defaults to
 * [TtsService.SONIC_TTS], so the common case was a learner who had never
 * touched the setting (or had deliberately switched to SonicTTS) still
 * having every listening exercise synthesized by Fish Audio — and, with
 * no Fish key configured, failing outright with "No Fish Audio key
 * configured" on a device that was perfectly able to speak. Only
 * `CallActivity` honoured the setting, so the tutor's voice on a call
 * and the voice reading an exercise could come from different engines.
 *
 * One entry point, one decision. Anything that plays a script goes
 * through here.
 */
object ListeningSpeech {

    sealed class Result {
        /**
         * [voiceTag] identifies the engine AND voice this clip was
         * actually recorded with, for cache invalidation — see
         * [currentVoiceTag]. Callers cache on it rather than on the
         * voice id alone, so switching engine invalidates old audio too.
         */
        data class Ok(val file: File, val voiceTag: String) : Result()
        data class Failed(val reason: String) : Result()
    }

    /**
     * What a clip synthesized right now would be tagged with. A cached
     * clip whose tag differs from this is stale: the learner has since
     * changed engine or voice, and replaying it would keep speaking in
     * the old one forever.
     */
    fun currentVoiceTag(settings: SettingsRepository): String = when (settings.ttsService) {
        TtsService.FISH_AUDIO -> "fish:${settings.resolvedTutorVoice().id}"
        TtsService.ELEVENLABS -> "eleven:${settings.elevenLabsVoices.resolved().id}"
        TtsService.SONIC_TTS -> "sonic:${settings.sonicTtsVoiceId.orEmpty()}:${settings.targetLanguage.code}"
    }

    suspend fun synthesize(
        context: Context,
        settings: SettingsRepository,
        apiKeyStore: ApiKeyStore,
        script: String
    ): Result {
        val tag = currentVoiceTag(settings)
        return when (settings.ttsService) {
            TtsService.FISH_AUDIO -> {
                val key = apiKeyStore.getAllKeys(ApiProvider.FISH_AUDIO).firstOrNull()
                if (key.isNullOrBlank()) {
                    Result.Failed("No Fish Audio key configured")
                } else {
                    when (val r = FishAudioClient.synthesizeSpeech(context, key, settings.resolvedTutorVoice().id, script)) {
                        is FishAudioClient.SynthesisResult.Ok -> Result.Ok(r.file, tag)
                        is FishAudioClient.SynthesisResult.Failed -> Result.Failed(r.reason)
                    }
                }
            }
            TtsService.ELEVENLABS -> {
                val keys = apiKeyStore.getAllKeys(ApiProvider.ELEVENLABS)
                if (keys.isEmpty()) {
                    Result.Failed("No ElevenLabs key configured")
                } else {
                    when (val r = ElevenLabsClient.synthesizeSpeech(context, keys, settings.elevenLabsVoices.resolved().id, script)) {
                        is ElevenLabsClient.SynthesisResult.Ok -> Result.Ok(r.file, tag)
                        is ElevenLabsClient.SynthesisResult.Failed -> Result.Failed(r.reason)
                    }
                }
            }
            // A listening script is written entirely in the language
            // being learned (the generation prompt's hard rule), so
            // unlike a call turn — which can mix in an explanation-
            // language aside and has to sniff the script per segment —
            // the language here is simply the target language.
            TtsService.SONIC_TTS -> when (
                val r = SystemTtsClient.synthesizeSpeech(
                    context,
                    settings.targetLanguage.code,
                    script,
                    settings.sonicTtsVoiceId
                )
            ) {
                is SystemTtsClient.SynthesisResult.Ok -> Result.Ok(r.file, tag)
                is SystemTtsClient.SynthesisResult.Failed -> Result.Failed(r.reason)
            }
        }
    }
}
