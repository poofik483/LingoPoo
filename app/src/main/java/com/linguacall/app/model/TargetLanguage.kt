package com.linguacall.app.model

import com.linguacall.app.R

/**
 * A language the user can practice. Kept separate from the app's own
 * interface language (see [com.linguacall.app.data.AppLanguage]) — you
 * can run the whole UI in Russian while practicing German, or in
 * English while practicing Russian, and so on.
 */
enum class TargetLanguage(val code: String, val flag: String, val displayNameRes: Int) {
    ENGLISH("en", "🇬🇧", R.string.language_english),
    SPANISH("es", "🇪🇸", R.string.language_spanish),
    FRENCH("fr", "🇫🇷", R.string.language_french),
    GERMAN("de", "🇩🇪", R.string.language_german),
    RUSSIAN("ru", "🇷🇺", R.string.language_russian);

    companion object {
        fun fromCode(code: String?): TargetLanguage =
            entries.firstOrNull { it.code == code } ?: ENGLISH
    }
}

/**
 * The learner's own **self-assessed current** CEFR level — "I'd say I'm
 * about a B1 right now" — picked by hand in Settings and used to
 * calibrate both the call's tutor and generated Practice exercises
 * *until the AI has evidence of its own*. NOT a goal or a future level to
 * work towards — picking B1 means "give me B1-appropriate material now",
 * not "help me get to B1 eventually".
 *
 * Deliberately not the same concept as [com.linguacall.app.model.CefrEstimate.level]
 * (`Assessment.kt`), the AI's own estimate from actually listening to the
 * learner: this one only ever changes when the learner picks a new value
 * in the Settings dialog, it never moves on its own — it's a starting
 * guess, superseded the moment a real estimate exists (see
 * `PracticeAiClient.requestExercises`'s `currentLevelDisplayName`
 * parameter, which takes over from this one once set).
 *
 * A CEFR row existed here once before as a plain three-tier
 * Beginner/Intermediate/Advanced pick and was reverted — six levels felt
 * like more granularity than a single, purposeless difficulty knob
 * needed. It's back because it isn't purposeless anymore: it now also
 * drives what [com.linguacall.app.data.network.PracticeAiClient]
 * generates before any AI assessment exists, not just worded into the
 * call's system prompt.
 */
enum class CefrLevel(val displayNameRes: Int) {
    A1(R.string.cefr_a1),
    A2(R.string.cefr_a2),
    B1(R.string.cefr_b1),
    B2(R.string.cefr_b2),
    C1(R.string.cefr_c1),
    C2(R.string.cefr_c2);

    companion object {
        fun fromName(name: String?): CefrLevel =
            entries.firstOrNull { it.name == name } ?: A1
    }
}


/** Which speech-synthesis backend voices the tutor during a call. */
enum class TtsService {
    /** Used by the embedded SonicTTS/Supertonic runtime. */
    SONIC_TTS,
    /** Uses the existing Fish Audio cloud synthesis path. */
    FISH_AUDIO,
    /** ElevenLabs cloud synthesis (the learner's own key). */
    ELEVENLABS;

    companion object {
        fun fromName(name: String?): TtsService =
            entries.firstOrNull { it.name == name } ?: SONIC_TTS
    }
}

/**
 * How aggressively the tutor should correct mistakes during a call —
 * the "additional setting" alongside [CefrLevel] letting a
 * learner tune the experience beyond a single level pick: someone who
 * wants to just keep talking picks [LIGHT], someone drilling for an
 * exam picks [STRICT].
 */
enum class CorrectionStyle(val shortLabelRes: Int, val descriptionRes: Int) {
    LIGHT(R.string.correction_style_light_label, R.string.correction_style_light_description),
    BALANCED(R.string.correction_style_balanced_label, R.string.correction_style_balanced_description),
    STRICT(R.string.correction_style_strict_label, R.string.correction_style_strict_description);

    companion object {
        fun fromName(name: String?): CorrectionStyle =
            entries.firstOrNull { it.name == name } ?: BALANCED
    }
}

/**
 * Who the tutor is being on a call — deliberately a separate axis from
 * [CorrectionStyle], which only governs how mistakes get handled. A
 * learner can want a playful partner who still corrects everything, or
 * a businesslike one who lets slips go; collapsing the two into a
 * single "strictness" slider would make those combinations unreachable.
 * Only affects an ordinary tutor call — an assessment call is an
 * examiner interview and deliberately ignores this (see
 * `CallActivity.buildAssessmentSystemPrompt`).
 */
enum class TutorPersonality(val shortLabelRes: Int) {
    FRIENDLY(R.string.personality_friendly_label),
    NEUTRAL(R.string.personality_neutral_label),
    PLAYFUL(R.string.personality_playful_label),
    PROFESSIONAL(R.string.personality_professional_label),

    /**
     * The learner describes the persona themselves, in their own words —
     * see [com.linguacall.app.data.SettingsRepository.customTutorPersonality],
     * which holds that text. The four presets above cover the common
     * asks; this exists because "who should the tutor be" has no
     * meaningful fixed list, and a preset can't express e.g. "a busy
     * Berlin barista who never repeats himself".
     */
    CUSTOM(R.string.personality_custom_label);

    companion object {
        fun fromName(name: String?): TutorPersonality =
            entries.firstOrNull { it.name == name } ?: FRIENDLY
    }
}

/**
 * The language explanations/translations are shown in during a call or
 * a practice session — deliberately independent from both
 * [com.linguacall.app.data.AppLanguage] (the app's own menus/buttons)
 * and [TargetLanguage] (the language being learned). A learner running
 * the app's UI in English could still want grammar explanations in
 * Russian, or vice versa, so this is its own setting rather than being
 * inferred from either of the other two. Content only ships Russian
 * and English translation slots today (see [PracticePhrase]), so this
 * only offers those two for now.
 */
enum class ExplanationLanguage(val code: String, val flag: String, val displayNameRes: Int) {
    RUSSIAN("ru", "🇷🇺", R.string.language_russian),
    ENGLISH("en", "🇬🇧", R.string.language_english),
    THAI("th", "🇹🇭", R.string.language_thai),
    INDONESIAN("id", "🇮🇩", R.string.language_indonesian),
    MALAY("ms", "🇲🇾", R.string.language_malay);

    companion object {
        fun fromCode(code: String?): ExplanationLanguage =
            entries.firstOrNull { it.code == code } ?: ENGLISH
    }
}

/**
 * A purely cosmetic, persistent appearance choice for
 * [com.linguacall.app.ui.call.CallAvatarView] — unlike a situational
 * [com.linguacall.app.ui.call.CallAvatarView.Expression], this doesn't
 * react to anything, it's just how the avatar always looks once picked.
 * That's also why, unlike the new preview-only expressions added
 * alongside it, this DOES show up during a real call: see
 * [com.linguacall.app.ui.call.CallActivity]'s call-start wiring in
 * `bindViews`. Rendered in plain white only, matching the rest of the
 * avatar's line art — no colored accessories.
 */
enum class AvatarAccessory(val labelRes: Int) {
    NONE(R.string.avatar_accessory_none),
    GLASSES(R.string.avatar_accessory_glasses),
    HALO(R.string.avatar_accessory_halo);

    companion object {
        fun fromName(name: String?): AvatarAccessory =
            entries.firstOrNull { it.name == name } ?: NONE
    }
}
