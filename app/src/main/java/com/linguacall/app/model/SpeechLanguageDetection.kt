package com.linguacall.app.model

/**
 * Per-turn, source-of-truth speech-language classification for a call —
 * see the class doc on the bug this exists to fix: the first detected
 * language of a call appeared to "lock in" and contaminate every later
 * turn (an English turn spoken after an initial Russian one kept coming
 * back mis-transcribed/mis-judged as Russian, then Ukrainian, Bulgarian,
 * Latvian...). This object is deliberately 100% stateless and pure —
 * [classify] takes only THIS turn's own Whisper output and returns a
 * verdict for THIS turn alone. It reads and writes nothing about any
 * other turn; there is no shared "current language" anywhere for one
 * turn's result to leak into another's. The fix for "state leaking
 * across turns" is to have no state at all, not more rules trying to
 * override whatever state existed — `CallActivity` calls [classify]
 * fresh, once per turn, passing only that turn's own transcription.
 */
object SpeechLanguageDetection {

    enum class Confidence { HIGH, LOW, UNCERTAIN }

    /**
     * [languageName] is Whisper's own raw detected name for THIS turn,
     * lowercased (null means Whisper gave no signal at all for this
     * turn — treated as [Confidence.UNCERTAIN], never silently assumed to
     * be the target language, the previous turn's language, or anything
     * else). [matchesTarget]/[matchesExplanation] compare that name
     * ONLY against the two languages this exam actually expects, and
     * ONLY for this one turn.
     */
    data class Result(
        val languageName: String?,
        val matchesTarget: Boolean,
        val matchesExplanation: Boolean,
        val confidence: Confidence
    )

    /**
     * @param languageName Whisper's raw verbose_json "language" for this
     *   one clip (see [GroqWhisperClient.TranscriptionResult.Ok]).
     * @param wordCount how many words were transcribed for this turn — a
     *   very short clip (a couple of words) is a well-documented weak
     *   spot for Whisper's own language identification, so it's graded
     *   [Confidence.LOW] even when the name happens to match something,
     *   rather than treated as equally solid evidence as a full sentence.
     * @param targetLanguageName / @param explanationLanguageName the
     *   Whisper-style names (see [whisperNameForLanguageCode]) of the
     *   two languages this specific call expects — passed in fresh every
     *   call, never cached, so a Settings change mid-session can't leave
     *   a stale comparison behind either.
     */
    fun classify(languageName: String?, wordCount: Int, targetLanguageName: String, explanationLanguageName: String?): Result {
        val name = languageName?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        if (name == null) {
            return Result(null, matchesTarget = false, matchesExplanation = false, confidence = Confidence.UNCERTAIN)
        }
        val matchesTarget = name == targetLanguageName.trim().lowercase()
        val matchesExplanation = explanationLanguageName != null && name == explanationLanguageName.trim().lowercase()
        val confidence = when {
            wordCount <= MIN_WORDS_FOR_HIGH_CONFIDENCE -> Confidence.LOW
            matchesTarget || matchesExplanation -> Confidence.HIGH
            else -> Confidence.LOW
        }
        return Result(name, matchesTarget, matchesExplanation, confidence)
    }

    /** Whisper's verbose_json "language" is a full English name, not an ISO code — the one place that mapping lives, for whichever [com.linguacall.app.data.SettingsRepository] language pair a given call is checking against. Null for a code this app doesn't have a known Whisper name for. */
    fun whisperNameForLanguageCode(code: String): String? = when (code) {
        "en" -> "english"
        "es" -> "spanish"
        "fr" -> "french"
        "de" -> "german"
        "ru" -> "russian"
        "th" -> "thai"
        "id" -> "indonesian"
        "ms" -> "malay"
        else -> null
    }

    /** A clip this short is where Whisper's own language identification is least reliable — see [classify]'s doc. */
    private const val MIN_WORDS_FOR_HIGH_CONFIDENCE = 3
}
