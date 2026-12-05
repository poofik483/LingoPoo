package com.linguacall.app.model

/**
 * How long and how deep a spoken assessment interview runs — the
 * Speaking counterpart to [AssessmentMode], and the only thing that
 * differs between the app's two examiner-call shapes. Both run the same
 * three-part structure (see `CallActivity.buildAssessmentSystemPrompt`):
 *
 * - **Part 1** — familiar, personal questions (home, work, study, free
 *   time). Warm-up, and the floor of the estimate: someone who struggles
 *   here is not a strong speaker whatever happens later.
 * - **Part 2** — the "long turn": one cue-card topic, 1-2 minutes of
 *   mostly uninterrupted speech. The app automatically enables the existing
 *   monologue/long-answer recording mode for this turn, so ordinary 1.3-second
 *   silence detection cannot cut the learner off. It ends only when the learner
 *   taps to finish or the 150-second safety ceiling is reached, then there is
 *   a short follow-up. The only part
 *   that shows whether the learner can sustain extended speech rather
 *   than answer questions.
 * - **Part 3** — abstract discussion tied to the Part 2 topic: opinions,
 *   causes, comparisons, speculation about the future. This is where
 *   B2/C1/C2 actually separate — a learner can answer every Part 1
 *   question comfortably and still have nothing to say here, which is
 *   exactly the evidence a level estimate needs and the previous
 *   single-stage interview never collected.
 *
 * [STANDARD] is the everyday shape: a first-assessment call, or the
 * regular Exam's Speaking section — all three parts, but briefly.
 * [FULL] is the Final Exam's: the same three parts at something much
 * closer to a real IELTS Speaking test's length, because that exam's
 * whole promise is that its estimate rests on enough evidence to mean
 * something.
 *
 * Every field is a turn count or a duration rather than a prompt string:
 * the model is told the structure, but the app — not the model's
 * restraint — decides when each part starts and when the interview must
 * end (see `CallActivity.runCallFlowBody`).
 */
enum class SpeakingExamPlan(
    /** Which user turn the Part 2 cue card is handed over on. */
    val cueCardTurn: Int,
    /** How many further user turns are spent on Part 3's abstract discussion before wrapping up becomes possible. */
    val part3Turns: Int,
    val minUserTurns: Int,
    val maxUserTurns: Int,
    /** Earliest elapsed time at which the examiner may conclude automatically. */
    val minDurationSeconds: Int,
    val maxDurationSeconds: Int
) {
    STANDARD(cueCardTurn = 2, part3Turns = 3, minUserTurns = 6, maxUserTurns = 12, minDurationSeconds = 4 * 60, maxDurationSeconds = 7 * 60),

    // Part 1 runs for the FIVE turns before the cue card, not three. A
    // real IELTS Part 1 is four to five minutes across several familiar
    // topics — home, work or study, then one or two everyday subjects —
    // and three questions is an introduction, not a part of the test.
    // The duration cap is 15 minutes rather than 14 so a full-length
    // interview isn't cut off mid-Part-3 just as it reaches the
    // questions that actually separate the upper bands; IELTS itself
    // runs 11-14, and this is a ceiling, not a target.
    FULL(cueCardTurn = 6, part3Turns = 6, minUserTurns = 13, maxUserTurns = 22, minDurationSeconds = 10 * 60, maxDurationSeconds = 15 * 60);

    /**
     * The turn on which Part 3 begins: right after the cue-card turn and
     * its one follow-up turn. Derived rather than configured, so the
     * three parts can never be given overlapping or impossible bounds.
     */
    val part3StartTurn: Int get() = cueCardTurn + 2

    companion object {
        fun fromName(name: String?): SpeakingExamPlan =
            entries.firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) } ?: STANDARD
    }
}
