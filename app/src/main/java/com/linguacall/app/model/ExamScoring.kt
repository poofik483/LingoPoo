package com.linguacall.app.model

import kotlin.math.round

/**
 * The exam's CEFR/IELTS math — pulled out of `ExamActivity` into a plain,
 * Android-framework-free object specifically so it's independently unit
 * testable (see `ExamScoringTest`) without an Activity/Context, and so
 * there is exactly one place this math lives — never a second, slightly
 * different copy.
 *
 * The whole point of [blendIelts] is the fix for a reported bug: a
 * genuinely poor Listening result (e.g. 0/100) was getting averaged away
 * by a strong Reading & Language Use result (e.g. 93/100) into an
 * unrealistically high final IELTS/CEFR — a student who can barely
 * understand spoken language at all was coming out as a solid B2. A plain
 * mean across signals lets any one very strong skill hide a very weak
 * one; [blendIelts] weights the WEAKEST signal directly into the result
 * instead, so a real gap in one required skill (Speaking, Listening,
 * Reading & Language Use) meaningfully pulls the final figure down,
 * matching how a genuine assessment can't declare someone competent
 * overall if they demonstrably can't do one of the core skills at all.
 */
object ExamScoring {

    /** correct/total, or null if there were no questions to score (e.g. a section was never reached). */
    fun sectionAccuracy(correct: Int, total: Int): Double? = if (total > 0) correct.toDouble() / total else null

    /**
     * 0% accuracy -> near the bottom of the band (1.5 — a genuinely
     * catastrophic result, not "did fine but got unlucky"; even random
     * guessing on 4-option multiple choice clears ~25%, so scoring at or
     * near 0% is a real, low signal, not noise), 100% -> the top (9.0),
     * linear in between, rounded to the nearest half-band like a real
     * IELTS score. Only ever one signal fed into [blendIelts] — objective
     * multiple-choice/fill-blank accuracy alone is cruder than a real
     * assessed conversation, which is why it is never used alone for the
     * final figure when a Speaking signal exists.
     */
    fun ieltsForAccuracy(accuracy: Double): Double = roundToHalf((1.5 + accuracy.coerceIn(0.0, 1.0) * 7.5).coerceIn(0.0, 9.0))

    /** Standard approximate CEFR<->IELTS correspondence, used only as a last-resort fallback when no real signal (accuracy or an AI estimate) exists at all to derive a figure from. */
    fun ieltsMidpointForLevel(level: CefrLevel): Double = when (level) {
        CefrLevel.A1 -> 2.5
        CefrLevel.A2 -> 3.5
        CefrLevel.B1 -> 4.5
        CefrLevel.B2 -> 6.0
        CefrLevel.C1 -> 7.5
        CefrLevel.C2 -> 8.5
    }

    /** The inverse of [ieltsMidpointForLevel]'s table — the ONLY function that turns a final IELTS number into the CEFR level shown anywhere, so the two figures can never independently disagree (see `ExamResult`'s class doc). */
    fun levelForIelts(ielts: Double): CefrLevel = when {
        ielts < 3.0 -> CefrLevel.A1
        ielts < 4.0 -> CefrLevel.A2
        ielts < 5.5 -> CefrLevel.B1
        ielts < 7.0 -> CefrLevel.B2
        ielts < 8.5 -> CefrLevel.C1
        else -> CefrLevel.C2
    }

    /**
     * Blends independent per-skill IELTS-equivalent [signals] (typically:
     * Speaking's own AI estimate, Reading & Language Use accuracy,
     * Listening accuracy — one number per skill, never a pool of raw
     * question counts, which would let a skill with more questions
     * dilute one with fewer) into a single final figure.
     *
     * Deliberately NOT a plain average: half the weight goes to the mean,
     * half goes to the single WEAKEST signal. A student who is strong in
     * two skills and genuinely unable to do a third should NOT come out
     * looking like a solid all-round mid-level student — the weak skill
     * needs to visibly drag the result down, not disappear into an
     * average. Returns null only when there are no signals at all to
     * blend (nothing was ever scored).
     */
    fun blendIelts(signals: List<Double>): Double? {
        if (signals.isEmpty()) return null
        val mean = signals.average()
        val weakest = signals.min()
        return roundToHalf(WEAKEST_SIGNAL_WEIGHT * weakest + (1 - WEAKEST_SIGNAL_WEIGHT) * mean)
    }

    fun roundToHalf(value: Double): Double = round(value * 2) / 2.0

    /**
     * The final blended IELTS figure, restated as an overall X/100 —
     * the inverse of [ieltsForAccuracy]'s own scale (1.5 -> 0, 9.0 -> 100),
     * so the headline number on the Results screen is derived from
     * exactly the same figure as the CEFR level and the IELTS band, never
     * a fourth independent computation.
     */
    fun overallScoreOutOf100(ielts: Double): Int =
        Math.round(((ielts - 1.5) / 7.5).coerceIn(0.0, 1.0) * 100).toInt()

    /**
     * How much of [blendIelts]'s result is anchored to the weakest signal
     * rather than the plain mean. Reported as still too generous at 0.5
     * (e.g. Reading 43%, Listening 25%, and a Speaking estimate inflated
     * by crediting non-target-language fluency — see the language-tracking
     * fix — still landed on B1/5.0); raised to 0.55 so multiple weak
     * skills compound more visibly, on top of (not instead of) the
     * Speaking-language and Writing-quality fixes that address the two
     * biggest single sources of the original overestimate directly.
     */
    private const val WEAKEST_SIGNAL_WEIGHT = 0.55
}
