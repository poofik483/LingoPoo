package com.linguacall.app.model

/**
 * Which of the app's three assessments a generation/scoring request
 * belongs to. Deliberately ONE axis shared by all three rather than three
 * parallel implementations — every mode goes through the same
 * [com.linguacall.app.data.network.PracticeAiClient.requestExercises],
 * the same [Exercise] shapes, the same `ExerciseAdapter`, the same
 * [ExamScoring] math; what differs is *purpose*, and therefore the
 * difficulty band asked for, how much evidence is collected, and how
 * strictly item quality is policed:
 *
 * - [PRACTICE] — short, repeatable training. Learning-first: items may be
 *   single-pattern drills at the learner's own level, with teaching
 *   feedback shown immediately. Not a measurement.
 * - [EXAM] — an advanced, graded assessment in one sitting. What makes it
 *   an assessment rather than a longer drill is NOT that the language is
 *   pitched harder: it's more tasks, wider skill coverage, genuine exam
 *   task formats (True/False/Not Given, the two-task Writing split,
 *   note completion, a three-part spoken interview) and stricter item
 *   quality — no give-away answers, real distractors, questions that need
 *   understanding rather than keyword-matching. Explicitly NOT a full
 *   IELTS simulation: it has to stay finishable in a normal session.
 * - [FINAL_EXAM] — the full, long-form, IELTS-like assessment: every
 *   skill, section by section, generated and scored one section at a time
 *   and persisted between them (see [FinalExamState]), so the whole thing
 *   can span hours/days without ever regenerating a finished section.
 *   This is the one that models a real exam's *calibration* as well as
 *   its format — a real IELTS isn't pitched at the candidate's assumed
 *   level at all, it spans bands and lets the result place them.
 *
 * No difficulty "offset" field lives here on purpose: the calibration
 * differences are entirely prompt-level (see
 * `PracticeAiClient.difficultyNoteFor`), and a constant here that merely
 * restated them in numbers — while controlling nothing — would be a
 * second, silently-drifting source of truth for the same decision.
 */
enum class AssessmentMode {
    PRACTICE,
    EXAM,
    FINAL_EXAM;

    /** True for the two graded modes — the ones where an item that hands the learner its own answer is a real defect, not just a weak drill. */
    val isGraded: Boolean get() = this != PRACTICE

    companion object {
        fun fromName(name: String?): AssessmentMode =
            entries.firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) } ?: EXAM
    }
}
