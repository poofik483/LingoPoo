package com.linguacall.app.model

/**
 * Turns a finished [FinalExamState] into one [ExamResult]. Framework-free
 * (no Context, no resources — every display string is passed in already
 * resolved) for exactly the reason [ExamScoring] is: this is the part
 * that decides what level someone is told they are, so it has to be unit
 * testable on its own.
 *
 * Deliberately built ON TOP of [ExamScoring] rather than beside it: the
 * accuracy->IELTS curve, the weakest-signal blending and the IELTS->CEFR
 * table are the same ones the regular Exam uses, so a Final Exam and an
 * Exam can never disagree about what 70% Reading means. What the Final
 * Exam adds is only that it has far more, and more independent, signals
 * to blend — five sections instead of three-ish — which is the entire
 * reason its estimate is worth more than the Exam's.
 */
object FinalExamScoring {

    /**
     * The one IELTS-equivalent number a section contributes, computed at
     * the moment that section is completed and then frozen into
     * [FinalExamSectionState.ieltsSignal] (see its doc for why it isn't
     * recomputed later).
     *
     * Speaking is the only section with an AI band of its own; every
     * other section — including Writing, whose AI grade is already an
     * X/100 — goes through [ExamScoring.ieltsForAccuracy], so a "score"
     * means the same thing in every section.
     */
    fun signalFor(section: FinalExamSection, score: ExamSectionScore?, speakingIelts: Double?, speakingLevel: CefrLevel?): Double? {
        if (section == FinalExamSection.SPEAKING) {
            return speakingIelts ?: speakingLevel?.let(ExamScoring::ieltsMidpointForLevel)
        }
        val accuracy = score?.let { ExamScoring.sectionAccuracy(it.correct, it.total) } ?: return null
        return ExamScoring.ieltsForAccuracy(accuracy)
    }

    /**
     * Blends every section's frozen signal into the final figure, then
     * derives CEFR from that single number — same one-number-then-derive
     * discipline as `ExamActivity.buildExamResult`, so the level and the
     * band shown side by side can never contradict each other.
     *
     * [ExamScoring.blendIelts] anchors 55% of the weight on the WEAKEST
     * section, which is what satisfies "don't hand out a high final level
     * just because one section went well": with five sections, a learner
     * who reads well but cannot follow speech at all lands far below
     * their Reading band, not at the average of the two.
     */
    fun blendedIelts(state: FinalExamState, fallbackLevel: CefrLevel): Double {
        val signals = FinalExamSection.entries.mapNotNull { state.section(it).ieltsSignal }
        return ExamScoring.blendIelts(signals) ?: ExamScoring.ieltsMidpointForLevel(fallbackLevel)
    }

    /**
     * The finished verdict. [examSet] rebuilds the attempt's questions
     * into the shape `ExamResultsActivity` already knows how to review
     * (reading+language use, listening, writing) — the Final Exam gets
     * full answer review for free rather than a second review screen.
     *
     * [weakSectionLabels] are appended to the Speaking assessment's own
     * weaknesses rather than replacing them: a section the learner
     * objectively did badly in must be named even when the spoken
     * interview didn't happen to expose it.
     */
    fun buildResult(
        state: FinalExamState,
        summary: String,
        fallbackLevel: CefrLevel,
        completedAtEpochMillis: Long = System.currentTimeMillis()
    ): ExamResult {
        val ielts = blendedIelts(state, fallbackLevel)
        val level = ExamScoring.levelForIelts(ielts)
        val speaking = state.section(FinalExamSection.SPEAKING)

        val sectionScores = FinalExamSection.entries.mapNotNull { state.section(it).score }
        val weakSectionLabels = sectionScores
            .filter { it.total > 0 && it.correct.toDouble() / it.total < WEAK_SECTION_THRESHOLD }
            .map { it.label }

        val reading = state.section(FinalExamSection.READING).tasks
        val listening = state.section(FinalExamSection.LISTENING).tasks.filterIsInstance<Exercise.ListeningTask>()
        val writing = state.section(FinalExamSection.WRITING).tasks.filterIsInstance<Exercise.WritingTask>()

        return ExamResult(
            level = level,
            ieltsEquivalent = ielts,
            summary = summary,
            strengths = speaking.speakingStrengths,
            weaknesses = (speaking.speakingWeaknesses + weakSectionLabels).distinct(),
            sectionScores = sectionScores,
            examSet = ExamSet(
                // The review screen's first bucket is named for the
                // regular Exam's combined section; a Final Exam has no
                // Language Use to add to it, so Reading fills it alone.
                readingAndLanguageUse = reading,
                listening = listening,
                writing = writing,
                generatedForLevel = state.generatedForLevel,
                createdAtEpochMillis = state.createdAtEpochMillis
            ),
            attempts = FinalExamSection.entries.flatMap { state.section(it).attempts },
            writingReviews = state.section(FinalExamSection.WRITING).writingReviews,
            speakingLanguageBreakdown = speaking.speakingLanguageBreakdown,
            speakingTranscript = speaking.speakingTranscript,
            completedAtEpochMillis = completedAtEpochMillis,
            mode = AssessmentMode.FINAL_EXAM
        )
    }

    /** Below 60% of a section is "an area to work on", same bar `ExamActivity` uses — one definition of weak, not two. */
    private const val WEAK_SECTION_THRESHOLD = 0.6
}
