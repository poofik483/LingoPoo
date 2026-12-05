package com.linguacall.app.model

import android.util.Log
import com.linguacall.app.R
import org.json.JSONArray
import org.json.JSONObject

private fun JSONObject.cleanString(name: String): String? {
    if (!has(name) || isNull(name)) return null
    val value = optString(name).trim()
    return value.takeIf {
        it.isNotEmpty() && !it.equals("null", ignoreCase = true) && !it.equals("undefined", ignoreCase = true)
    }
}

private fun cleanGeneratedText(value: String?): String? {
    val text = value?.trim() ?: return null
    return text.takeIf {
        it.isNotEmpty() && !it.equals("null", ignoreCase = true) && !it.equals("undefined", ignoreCase = true)
    }
}

/** Removes numbering the model sometimes bakes into a prompt when the UI already numbers it. */
private fun stripLeadingQuestionNumbering(value: String): String =
    value.trimStart().replace(
        Regex("^(?:(?:question|q)\\s*)?\\d{1,2}(?:\\.\\d{1,2})*(?:\\s*[.)])?\\s*", RegexOption.IGNORE_CASE),
        ""
    ).trimStart()

private fun answerWordLimit(instruction: String?): Int? {
    val text = instruction.orEmpty()
    val digit = Regex("\\bNO\\s+MORE\\s+THAN\\s+(\\d+)\\s+WORDS?\\b", RegexOption.IGNORE_CASE)
        .find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
    if (digit != null) return digit
    val words = mapOf("ONE" to 1, "TWO" to 2, "THREE" to 3, "FOUR" to 4, "FIVE" to 5)
    Regex("\\bONE\\s+WORD\\s+ONLY\\b", RegexOption.IGNORE_CASE).find(text)?.let { return 1 }
    Regex("\\b(?:NO\\s+MORE\\s+THAN\\s+)?(ONE|TWO|THREE|FOUR|FIVE)\\s+WORDS?\\b", RegexOption.IGNORE_CASE)
        .find(text)?.groupValues?.getOrNull(1)?.uppercase()?.let { words[it]?.let { n -> return n } }
    return null
}

private fun withinAnswerLimit(answer: String, maxWords: Int?): Boolean {
    if (maxWords == null) return true
    return answer.trim().split(Regex("\\s+")).count { it.isNotBlank() } <= maxWords
}


/**
 * One AI-generated Practice exercise. Every subtype's *content* — [prompt]s,
 * options, passages, sentence templates, answers — is written in the
 * learner's [TargetLanguage] (the language being learned); only
 * [explanation] (why an answer was right/wrong) is written in the
 * learner's [ExplanationLanguage]. See
 * [com.linguacall.app.data.network.PracticeAiClient.requestExercises] for
 * where that split is enforced in the generation prompt.
 *
 * [skillTag] is a short, free-form label the model assigns (e.g.
 * "past simple", "prepositions of place") — it's what lets a missed
 * exercise feed back into which weaknesses future exercise sets focus on,
 * see [com.linguacall.app.data.SettingsRepository.topWeaknessTags].
 *
 * New types can be added here without touching anything that already
 * renders the existing ones (`ExerciseAdapter` dispatches on the sealed
 * subtype) — this is the "extensible foundation" the exercise system was
 * asked to be, not one hardcoded test shape.
 */
sealed class Exercise {
    abstract val id: String
    abstract val skillTag: String?

    /** Radio-button single choice: "Choose the correct answer." */
    data class SingleChoice(
        override val id: String,
        override val skillTag: String?,
        val prompt: String,
        val options: List<String>,
        val correctIndex: Int,
        val explanation: String?
    ) : Exercise()

    /** Checkbox multiple choice — any number of [correctIndices] may be right. */
    data class MultipleChoice(
        override val id: String,
        override val skillTag: String?,
        val prompt: String,
        val options: List<String>,
        val correctIndices: Set<Int>,
        val explanation: String?
    ) : Exercise()

    /**
     * "Fill in the correct form" — [promptTemplate] contains one `___` blank,
     * [baseWord] is the word to conjugate/inflect (shown under the blank,
     * e.g. "(go)" for "She ___ to work every day."). [correctAnswers] holds
     * every accepted form (case-insensitive match at check time).
     */
    data class WordForm(
        override val id: String,
        override val skillTag: String?,
        val promptTemplate: String,
        val baseWord: String,
        val correctAnswers: List<String>,
        val explanation: String?
    ) : Exercise()

    /** Plain "fill in the blank" — same shape as [WordForm] minus the base-word hint. */
    data class FillBlank(
        override val id: String,
        override val skillTag: String?,
        val promptTemplate: String,
        val correctAnswers: List<String>,
        val explanation: String?
    ) : Exercise()

    /**
     * One complete reading section, in the real IELTS shape: a single
     * long [passage] (a titled, multi-paragraph text — see
     * `PracticeAiClient.passageSpecFor` for the word counts asked for per
     * mode) carrying SEVERAL question groups of genuinely different task
     * types, numbered continuously across the whole section.
     *
     * The three groups are exactly the three task types a real Reading
     * Passage 1 mixes, and each is optional — a Practice-mode section
     * typically has only [questions], while a graded one has all three:
     *
     *  - [gaps] — note/summary completion, answered by typing a word
     *    taken from the passage. [gapInstruction] carries the task's own
     *    rubric, including the answer-length rule ("Choose ONE WORD ONLY
     *    from the passage for each answer"), which is part of the task:
     *    a learner who writes three words has got it wrong.
     *  - [questions] — multiple choice.
     *  - [statements] — TRUE / FALSE / NOT GIVEN (see [TrueFalseAnswer]).
     *
     * Rendered in that order by `ExerciseAdapter.ReadingViewHolder`, each
     * group under its own instruction line. Keeping them on ONE exercise
     * rather than emitting a separate exercise per task type is the whole
     * point: in a real exam all thirteen questions interrogate the same
     * text, so the learner reads once and works across it, instead of
     * being handed three unrelated paragraphs.
     */
    data class ReadingComprehension(
        override val id: String,
        override val skillTag: String?,
        val passage: String,
        val questions: List<ComprehensionQuestion>,
        val title: String? = null,
        val gaps: List<NoteBlank> = emptyList(),
        val statements: List<TrueFalseStatement> = emptyList(),
        val gapInstruction: String? = null,
        val questionInstruction: String? = null,
        val statementInstruction: String? = null,
        /**
         * Matching groups over this passage — headings, information,
         * features, sentence endings (see [MatchingGroup]). A list of
         * groups rather than one, because a real passage often carries
         * two different matching tasks.
         */
        val matching: List<MatchingGroup> = emptyList(),
        val shortAnswers: List<ShortAnswerItem> = emptyList(),
        val shortAnswerInstruction: String? = null,
        /**
         * The frame the [gaps] sit inside, when the completion task is a
         * table, flow-chart, summary or labelled diagram rather than
         * loose notes — laid out as preformatted text and shown above
         * them. Null for plain note completion.
         */
        val gapPreamble: String? = null,
        val statementStyle: TrueFalseStyle = TrueFalseStyle.TRUE_FALSE_NOT_GIVEN
    ) : Exercise() {
        /** Every sub-item, in the order they're rendered and numbered — the section's own "Questions 1-N". */
        val itemCount: Int
            get() = gaps.size + matching.sumOf { it.items.size } + questions.size + shortAnswers.size + statements.size

        /**
         * Pins these questions onto the passage that was actually
         * generated for them, replacing whatever text came back
         * alongside them. Used by the two-phase reading generation (see
         * `PracticeAiClient.requestReadingSectionInTwoPhases`): the
         * questions are asked about a passage supplied in the prompt,
         * and echoing it back is the model's least reliable job — it
         * truncates, re-wraps or lightly rewrites it. Keeping the
         * original is what makes splitting the two phases safe.
         */
        fun withPassage(newPassage: String, newTitle: String?): ReadingComprehension =
            copy(passage = newPassage, title = newTitle ?: title)
    }

    /**
     * A standalone passage plus True/False/Not Given statements, with no
     * other task type alongside it — the Practice tab's own TFNG drill
     * (`PracticeSkill.TRUE_FALSE`). Graded modes don't use this: there,
     * TFNG is one group inside a full [ReadingComprehension] section, the
     * way a real exam presents it.
     */
    data class TrueFalseSet(
        override val id: String,
        override val skillTag: String?,
        val passage: String,
        val statements: List<TrueFalseStatement>
    ) : Exercise()

    /**
     * A free-text writing prompt. [minWords] is only ever used as one
     * input into whether a genuine attempt was made at all (see
     * `ExerciseAdapter.attemptsFor`'s `WritingTask` branch) — the real
     * quality verdict comes from `PracticeAiClient.requestWritingEvaluation`
     * grading the actual submitted text afterward (see `WritingReview`),
     * not from word count alone. [sampleAnswer] is a model answer shown
     * for comparison, always clearly labeled as a reference, never as if
     * it were the learner's own answer.
     */
    data class WritingTask(
        override val id: String,
        override val skillTag: String?,
        val prompt: String,
        val minWords: Int,
        val sampleAnswer: String?,
        val explanation: String?,
        val taskType: WritingTaskType = WritingTaskType.TASK2_ESSAY,
        /** The chart, table, process or map this task describes — Task 1 only, and null when the model returned no usable figure. */
        val figure: WritingFigure? = null
    ) : Exercise()

    /**
     * One complete listening part: a single spoken [script] carrying its
     * question groups, numbered continuously — the same shape as
     * [ReadingComprehension], for the same reason. A real IELTS Listening
     * part is ten questions over one recording, typically split between
     * note/form completion and multiple choice; a script with one task
     * type and four questions is not a part, it's a fragment.
     *
     * [blanks] and [questions] were once mutually exclusive here, on the
     * grounds that a note's visible text plus visible multiple-choice
     * options leak so much of the script in writing that the exercise
     * stops testing listening. That concern was real but the remedy was
     * wrong: what leaks a script is a note written as a near-verbatim
     * SENTENCE, not the presence of two task types. The rule that
     * actually fixes it — notes must be short condensed fragments
     * ("Cost: ___ per night"), never lifted sentences — is enforced in
     * the generation prompt and by [validateFillBlank], and with that in
     * place both groups can sit over one script exactly as the real exam
     * puts them.
     *
     * The audio itself isn't generated up front (that would mean
     * synthesizing speech for exercises the learner may never open);
     * [script] is synthesized on demand the first time the learner taps
     * play, reusing the same [com.linguacall.app.data.network.FishAudioClient]
     * the call screen already uses, and cached from then on — see
     * `ExerciseAdapter.ListeningViewHolder`.
     */
    data class ListeningTask(
        override val id: String,
        override val skillTag: String?,
        val script: String,
        val questions: List<ComprehensionQuestion>,
        val blanks: List<NoteBlank> = emptyList(),
        /** The part's setting, shown before playback ("Part 1 — a phone call about a holiday rental"), never revealing an answer. */
        val title: String? = null,
        val blankInstruction: String? = null,
        val questionInstruction: String? = null,
        /** Matching tasks over the recording — matching speakers to opinions, or options to items on a list. */
        val matching: List<MatchingGroup> = emptyList(),
        val shortAnswers: List<ShortAnswerItem> = emptyList(),
        val shortAnswerInstruction: String? = null,
        /**
         * The form, table, flow-chart, plan or map the [blanks] belong
         * to, as preformatted text. Listening's Part 2 in particular is
         * usually a plan or route description, and a bare list of gaps
         * can't represent one.
         */
        val blankPreamble: String? = null
    ) : Exercise() {
        val itemCount: Int get() = blanks.size + matching.sumOf { it.items.size } + questions.size + shortAnswers.size
    }
}

/**
 * A matching task: one lettered bank of [options] that several [items]
 * each draw one answer from. This single shape covers four of the real
 * paper's task types, which differ only in what the bank holds:
 *
 *  - **Matching headings** — the bank is a list of candidate headings,
 *    the items are the passage's sections ("Paragraph C").
 *  - **Matching information** — the bank is the paragraph letters, the
 *    items are pieces of information to locate.
 *  - **Matching features** — the bank is a list of people, studies,
 *    places or periods; the items are statements to attribute.
 *  - **Matching sentence endings** — the bank is the endings, the items
 *    are sentence beginnings.
 *
 * Unlike multiple choice, the bank is SHARED across the whole group and
 * usually longer than the number of items, so elimination doesn't give
 * the last answer away. [optionsUsedOnce] records whether each option
 * may be used only once (headings, endings) or can repeat (features,
 * information) — the rubric says so, and the learner needs to know.
 */
data class MatchingGroup(
    val id: String,
    val instruction: String?,
    val options: List<String>,
    val items: List<MatchingItem>,
    val optionsUsedOnce: Boolean = true
)

data class MatchingItem(
    val id: String,
    val prompt: String,
    /** 0-based into the group's own [MatchingGroup.options]. */
    val correctOptionIndex: Int,
    val explanation: String? = null
)

/**
 * A short-answer question: answered by typing a few words taken from
 * the text, under a stated word limit. Distinct from a completion gap
 * ([NoteBlank]) in that it's a genuine question rather than a sentence
 * with a hole in it, so there's no "___" and no surrounding frame to
 * guess the grammar from.
 */
data class ShortAnswerItem(
    val id: String,
    val prompt: String,
    val correctAnswers: List<String>,
    val explanation: String? = null
)

/**
 * TRUE/FALSE/NOT GIVEN and YES/NO/NOT GIVEN are the same three-way
 * judgement with different labels, and IELTS uses them for genuinely
 * different things: TRUE/FALSE for statements of FACT against the
 * passage, YES/NO for whether a claim matches the WRITER'S VIEWS. The
 * labels are the only thing that tells the learner which is being
 * asked, so they aren't cosmetic.
 */
enum class TrueFalseStyle { TRUE_FALSE_NOT_GIVEN, YES_NO_NOT_GIVEN }

data class ComprehensionQuestion(
    val id: String,
    val prompt: String,
    val options: List<String>,
    val correctIndex: Int,
    val explanation: String? = null
)

/**
 * One note/form/summary-completion gap. [promptTemplate] contains exactly
 * one blank, written as "___", same convention as [Exercise.FillBlank].
 *
 * Shared by both comprehension skills, because it's the same task in both:
 * [Exercise.ListeningTask.blanks] fills it from what was heard,
 * [Exercise.ReadingComprehension.gaps] from words found in the passage.
 */
data class NoteBlank(
    val id: String,
    val promptTemplate: String,
    val correctAnswers: List<String>,
    val explanation: String? = null
)

/**
 * The genuine IELTS-style third option — a statement whose truth simply
 * isn't addressed by the passage at all, distinct from being actively
 * contradicted ([FALSE]). Distinguishing "the passage says this is
 * wrong" from "the passage never says" is the actual skill this task
 * type tests; a plain True/False pair let the answer be found by
 * elimination rather than genuine reading comprehension.
 */
enum class TrueFalseAnswer { TRUE, FALSE, NOT_GIVEN }

/**
 * The genuine IELTS two-task Writing distinction — [TASK1_DATA_DESCRIPTION]
 * is objective data description/summarization (numbers, trends,
 * comparisons — everything the prompt needs is given in words, since
 * this app has no chart-rendering pipeline to show an actual graph);
 * [TASK2_ESSAY] is the argumentative/opinion essay every Writing prompt
 * was, until now. Genuinely different skills — summarizing given facts
 * accurately vs. constructing and defending an argument — so testing
 * only one of them was only ever testing half of Writing ability.
 */
enum class WritingTaskType { TASK1_DATA_DESCRIPTION, TASK2_ESSAY }

/**
 * The visual an Academic Task 1 asks the candidate to describe, as
 * structured data rather than prose — so the app can actually DRAW it
 * (see `WritingFigureView`) instead of spelling every number out in the
 * prompt, which is what it used to do for want of a chart renderer.
 *
 * That mattered more than it sounds: Task 1 is an information-transfer
 * task assessed on reading a figure and selecting what matters from it.
 * A prompt that has already listed the figures in sentences has done
 * the selecting, and turns the task into paraphrase.
 *
 * [categories] is the shared x-axis / slice / row labelling; each
 * [series] supplies one value per category, in the same order. A
 * [FigureType.PROCESS] has no series at all — its stages are the
 * categories, in order.
 */
data class WritingFigure(
    val type: FigureType,
    val title: String,
    /** What the numbers are measured in ("% of households", "millions of tonnes") — the axis label, and the thing candidates most often omit. */
    val unit: String?,
    val categories: List<String>,
    val series: List<FigureSeries>,
    /** A footnote the real paper sometimes carries, e.g. glossing a technical term. */
    val note: String? = null
) {
    /** A figure nobody could write 150 words about isn't a Task 1 figure — see `WritingFigureView`, which refuses to draw one. */
    val isRenderable: Boolean
        get() = when (type) {
            FigureType.PROCESS -> categories.size >= 3
            FigureType.PIE -> series.isNotEmpty() && categories.size >= 2
            else -> series.isNotEmpty() && categories.size >= 2 && series.all { it.values.size == categories.size }
        }
}

data class FigureSeries(val name: String, val values: List<Double>)

enum class FigureType {
    BAR, LINE, PIE, TABLE, PROCESS;

    companion object {
        fun fromName(name: String?): FigureType =
            entries.firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) } ?: BAR
    }
}

data class TrueFalseStatement(
    val id: String,
    val statement: String,
    val answer: TrueFalseAnswer,
    /** Why that's the answer — in particular why a NOT_GIVEN isn't quietly a FALSE, which is the distinction learners get wrong most. Shown in review, same as every other type's explanation. */
    val explanation: String? = null
)

/**
 * Which section of Practice an [Exercise] belongs to — see
 * `PracticeFragment`'s skill picker. Derived purely from the exercise's
 * own type ([Exercise.skill]), not a separate AI-assigned field: the
 * type already implies the skill unambiguously, so there's nothing extra
 * to generate, parse or validate.
 */
enum class PracticeSkill(val labelRes: Int) {
    GRAMMAR(R.string.practice_skill_grammar),
    WORD_FORM(R.string.practice_skill_word_form),
    READING(R.string.practice_skill_reading),
    WRITING(R.string.practice_skill_writing),
    TRUE_FALSE(R.string.practice_skill_true_false),
    LISTENING(R.string.practice_skill_listening)
}

fun Exercise.skill(): PracticeSkill = when (this) {
    is Exercise.SingleChoice, is Exercise.MultipleChoice, is Exercise.FillBlank -> PracticeSkill.GRAMMAR
    is Exercise.WordForm -> PracticeSkill.WORD_FORM
    is Exercise.ReadingComprehension -> PracticeSkill.READING
    is Exercise.WritingTask -> PracticeSkill.WRITING
    is Exercise.TrueFalseSet -> PracticeSkill.TRUE_FALSE
    is Exercise.ListeningTask -> PracticeSkill.LISTENING
}

/**
 * The "type"-discriminated JSON shape shared by three call sites: the AI is
 * asked to generate exercises in exactly this shape
 * ([com.linguacall.app.data.network.PracticeAiClient.requestExercises]'s
 * prompt), that response is parsed with [toExercise], and the same
 * function pair persists whatever set is currently active
 * ([ExerciseSet.toJson]/[ExerciseSet.fromJson], read/written by
 * `SettingsRepository.currentExerciseSet`) — one shape, one parser, no
 * drift between "what the AI returns" and "what gets saved".
 */
/** Shared by reading and listening — see [MatchingGroup]. */
private fun matchingToJson(groups: List<MatchingGroup>): JSONArray = JSONArray(
    groups.map { g ->
        JSONObject().apply {
            put("instruction", g.instruction ?: JSONObject.NULL)
            put("optionsUsedOnce", g.optionsUsedOnce)
            put("options", JSONArray(g.options))
            put(
                "items",
                JSONArray(
                    g.items.map { i ->
                        JSONObject().apply {
                            put("prompt", i.prompt)
                            put("correctOptionIndex", i.correctOptionIndex)
                            put("explanation", i.explanation ?: JSONObject.NULL)
                        }
                    }
                )
            )
        }
    }
)

private fun shortAnswersToJson(items: List<ShortAnswerItem>): JSONArray = JSONArray(
    items.map { s ->
        JSONObject().apply {
            put("prompt", s.prompt)
            put("correctAnswers", JSONArray(s.correctAnswers))
            put("explanation", s.explanation ?: JSONObject.NULL)
        }
    }
)

fun Exercise.toJsonObject(): JSONObject = JSONObject().apply {
    // Persisted so an exercise's id survives a JSON round-trip
    // (currentExerciseSet/ExamSet reload, or an ExamResult reload in
    // Results) unchanged — [toExercise] below prefers this over its
    // caller-supplied fallback id whenever it's present. Without this, a
    // reloaded exercise got a brand new position-based id every time,
    // which silently orphaned every already-persisted ExerciseAttempt
    // that referenced the original one — exactly why Results' answer
    // review was showing every input as unanswered.
    put("id", id)
    put("skillTag", skillTag ?: JSONObject.NULL)
    when (this@toJsonObject) {
        is Exercise.SingleChoice -> {
            put("type", "single_choice")
            put("prompt", prompt)
            put("options", JSONArray(options))
            put("correctIndex", correctIndex)
            put("explanation", explanation ?: JSONObject.NULL)
        }
        is Exercise.MultipleChoice -> {
            put("type", "multiple_choice")
            put("prompt", prompt)
            put("options", JSONArray(options))
            put("correctIndices", JSONArray(correctIndices.sorted()))
            put("explanation", explanation ?: JSONObject.NULL)
        }
        is Exercise.WordForm -> {
            put("type", "word_form")
            put("promptTemplate", promptTemplate)
            put("baseWord", baseWord)
            put("correctAnswers", JSONArray(correctAnswers))
            put("explanation", explanation ?: JSONObject.NULL)
        }
        is Exercise.FillBlank -> {
            put("type", "fill_blank")
            put("promptTemplate", promptTemplate)
            put("correctAnswers", JSONArray(correctAnswers))
            put("explanation", explanation ?: JSONObject.NULL)
        }
        is Exercise.ReadingComprehension -> {
            put("type", "reading_comprehension")
            put("title", title ?: JSONObject.NULL)
            put("passage", passage)
            put("gapInstruction", gapInstruction ?: JSONObject.NULL)
            put("questionInstruction", questionInstruction ?: JSONObject.NULL)
            put("statementInstruction", statementInstruction ?: JSONObject.NULL)
            put("shortAnswerInstruction", shortAnswerInstruction ?: JSONObject.NULL)
            put("gapPreamble", gapPreamble ?: JSONObject.NULL)
            put("statementStyle", statementStyle.name)
            put("matching", matchingToJson(matching))
            put("shortAnswers", shortAnswersToJson(shortAnswers))
            put(
                "gaps",
                JSONArray(
                    gaps.map { g ->
                        JSONObject().apply {
                            put("promptTemplate", g.promptTemplate)
                            put("correctAnswers", JSONArray(g.correctAnswers))
                            put("explanation", g.explanation ?: JSONObject.NULL)
                        }
                    }
                )
            )
            put(
                "questions",
                JSONArray(
                    questions.map { q ->
                        JSONObject().apply {
                            put("prompt", q.prompt)
                            put("options", JSONArray(q.options))
                            put("correctIndex", q.correctIndex)
                            put("explanation", q.explanation ?: JSONObject.NULL)
                        }
                    }
                )
            )
            put(
                "statements",
                JSONArray(
                    statements.map { s ->
                        JSONObject().apply {
                            put("statement", s.statement)
                            put("answer", s.answer.name)
                            put("explanation", s.explanation ?: JSONObject.NULL)
                        }
                    }
                )
            )
        }
        is Exercise.TrueFalseSet -> {
            put("type", "true_false")
            put("passage", passage)
            put(
                "statements",
                JSONArray(
                    statements.map { s ->
                        JSONObject().apply {
                            put("statement", s.statement)
                            put("answer", s.answer.name)
                            put("explanation", s.explanation ?: JSONObject.NULL)
                        }
                    }
                )
            )
        }
        is Exercise.WritingTask -> {
            put("type", "writing")
            put("prompt", prompt)
            put("minWords", minWords)
            put("sampleAnswer", sampleAnswer ?: JSONObject.NULL)
            put("explanation", explanation ?: JSONObject.NULL)
            put("taskType", taskType.name)
            put(
                "figure",
                figure?.let { f ->
                    JSONObject().apply {
                        put("type", f.type.name)
                        put("title", f.title)
                        put("unit", f.unit ?: JSONObject.NULL)
                        put("note", f.note ?: JSONObject.NULL)
                        put("categories", JSONArray(f.categories))
                        put(
                            "series",
                            JSONArray(
                                f.series.map { s ->
                                    JSONObject().apply {
                                        put("name", s.name)
                                        put("values", JSONArray(s.values))
                                    }
                                }
                            )
                        )
                    }
                } ?: JSONObject.NULL
            )
        }
        is Exercise.ListeningTask -> {
            put("type", "listening")
            put("script", script)
            put("title", title ?: JSONObject.NULL)
            put("blankInstruction", blankInstruction ?: JSONObject.NULL)
            put("questionInstruction", questionInstruction ?: JSONObject.NULL)
            put("shortAnswerInstruction", shortAnswerInstruction ?: JSONObject.NULL)
            put("blankPreamble", blankPreamble ?: JSONObject.NULL)
            put("matching", matchingToJson(matching))
            put("shortAnswers", shortAnswersToJson(shortAnswers))
            put(
                "questions",
                JSONArray(
                    questions.map { q ->
                        JSONObject().apply {
                            put("prompt", q.prompt)
                            put("options", JSONArray(q.options))
                            put("correctIndex", q.correctIndex)
                            put("explanation", q.explanation ?: JSONObject.NULL)
                        }
                    }
                )
            )
            put(
                "blanks",
                JSONArray(
                    blanks.map { b ->
                        JSONObject().apply {
                            put("promptTemplate", b.promptTemplate)
                            put("correctAnswers", JSONArray(b.correctAnswers))
                            put("explanation", b.explanation ?: JSONObject.NULL)
                        }
                    }
                )
            )
        }
    }
}

/**
 * Rejects the exact bug reported against word_form generation: the base
 * word must actually be parenthesized right in [Exercise.WordForm.promptTemplate]
 * (e.g. "___ (child)"), matching [Exercise.WordForm.baseWord] — and,
 * separately, none of [Exercise.WordForm.correctAnswers] (the inflected
 * form, e.g. "children") may appear anywhere else in the sentence, which
 * would hand the answer to the learner for free. Discarded rather than
 * "fixed": there's no reliable way to repair a sentence that already
 * contains its own answer without another AI round trip, and dropping one
 * bad item from a set is cheap — [ExerciseGenerationResult] already
 * tolerates coming back with fewer items than [PracticeAiClient]'s
 * requested `count`.
 */
private fun validateWordForm(exercise: Exercise.WordForm): Exercise.WordForm? {
    if (!exercise.promptTemplate.contains("___") || exercise.correctAnswers.isEmpty() || exercise.baseWord.isBlank()) {
        return null
    }
    val hintPattern = Regex("\\(\\s*" + Regex.escape(exercise.baseWord) + "\\s*\\)", RegexOption.IGNORE_CASE)
    if (!hintPattern.containsMatchIn(exercise.promptTemplate)) {
        Log.w(TAG, "[Practice] discarded word_form \"${exercise.promptTemplate}\" — base word \"${exercise.baseWord}\" not parenthesized in the sentence")
        return null
    }
    // The exact bug reported: the "(baseWord)" hint IS the correct
    // answer, unchanged — e.g. "(species)" -> "species", "(get)" -> "get",
    // "(born)" -> "born". That's not a word-form exercise at all (nothing
    // to inflect), it's a copy-paste task that only looks like one — a
    // genuine word_form item always requires the base word to actually
    // CHANGE form (tense, number, comparative, part of speech, ...).
    val trivialAnswer = exercise.correctAnswers.firstOrNull { answer ->
        answer.trim().equals(exercise.baseWord.trim(), ignoreCase = true)
    }
    if (trivialAnswer != null) {
        Log.w(TAG, "[Practice] discarded word_form \"${exercise.promptTemplate}\" — answer \"$trivialAnswer\" is identical to the base word, nothing to inflect")
        return null
    }
    // Everything except the "(baseWord)" hint itself — checked separately
    // so the base word legitimately appearing inside its own parentheses
    // never counts as "the answer is already in the sentence".
    val sentenceOutsideHint = exercise.promptTemplate.replace(hintPattern, "")
    val leakedAnswer = exercise.correctAnswers.firstOrNull { answer ->
        answer.isNotBlank() && Regex("\\b" + Regex.escape(answer) + "\\b", RegexOption.IGNORE_CASE).containsMatchIn(sentenceOutsideHint)
    }
    if (leakedAnswer != null) {
        Log.w(TAG, "[Practice] discarded word_form \"${exercise.promptTemplate}\" — answer \"$leakedAnswer\" already present in the sentence")
        return null
    }
    return exercise
}

/**
 * The same "the item contains its own answer" defect [validateWordForm]
 * rejects, for the type where it's just as common and just as fatal: a
 * fill_blank whose missing word is already sitting elsewhere in the very
 * sentence the learner is completing ("She likes tea and he ___ tea too"
 * with answer "likes") is answered by copying, not by knowing anything.
 *
 * Only whole-word matches count, so a genuine morphological change
 * ("swim" present, answer "swimming") is correctly left alone — that IS
 * the exercise. Multi-word answers are checked as a whole phrase for the
 * same reason.
 */
private fun validateFillBlank(exercise: Exercise.FillBlank): Exercise.FillBlank? {
    if (!exercise.promptTemplate.contains("___") || exercise.correctAnswers.isEmpty()) return null
    // Everything except the blank itself — a "___" can't leak anything.
    val sentence = exercise.promptTemplate.replace("___", " ")
    val leaked = exercise.correctAnswers.firstOrNull { answer ->
        answer.isNotBlank() && Regex("\\b" + Regex.escape(answer.trim()) + "\\b", RegexOption.IGNORE_CASE).containsMatchIn(sentence)
    }
    if (leaked != null) {
        Log.w(TAG, "[Practice] discarded fill_blank \"${exercise.promptTemplate}\" — answer \"$leaked\" already present in the sentence")
        return null
    }
    return exercise
}

/**
 * Rejects a choice item that gives itself away: the correct option's text
 * appears verbatim in the prompt while none of the distractors do, so the
 * answer can be found by matching against the question without
 * understanding either. Deliberately requires the "and no distractor
 * does" half — a prompt that legitimately quotes vocabulary (and
 * therefore contains several of the options) isn't leaking anything, it's
 * just a quoted context, and discarding those would throw away perfectly
 * good items.
 *
 * [correctOptions] is a set so this covers multiple_choice too, where
 * exactly the same defect is possible across the marked-correct options.
 */
private fun leaksAnswerInPrompt(prompt: String, options: List<String>, correctIndices: Set<Int>): Boolean {
    fun appearsInPrompt(option: String): Boolean {
        val trimmed = option.trim()
        // One- and two-character options ("a", "an", "in", "to") appear
        // inside ordinary sentences constantly — matching those would
        // reject almost every article/preposition item, which are among
        // the most legitimate things to test.
        if (trimmed.length < MIN_LEAK_CHECK_CHARS) return false
        return Regex("\\b" + Regex.escape(trimmed) + "\\b", RegexOption.IGNORE_CASE).containsMatchIn(prompt)
    }
    val correctLeaks = correctIndices.mapNotNull { options.getOrNull(it) }.any(::appearsInPrompt)
    if (!correctLeaks) return false
    val distractorLeaks = options.filterIndexed { i, _ -> i !in correctIndices }.any(::appearsInPrompt)
    return !distractorLeaks
}

/** Below this, an option is a function word that appears in ordinary prose by coincidence, not a leaked answer — see [leaksAnswerInPrompt]. */
private const val MIN_LEAK_CHECK_CHARS = 3

/**
 * Removes a parenthesised hint that simply IS the answer, e.g.
 * `"stone masonry required intensive ___ (labor)"` with answer "labor"
 * becomes `"stone masonry required intensive ___"`.
 *
 * Models bleed this in from the `word_form` task type, where
 * `"___ (child)"` is the REQUIRED syntax (the base word to inflect). On
 * a completion gap the same shape prints the answer next to the hole,
 * and [validateFillBlank] then rightly rejected the item as
 * self-answering — which in one live run silently reduced a passage's
 * six-gap task to one.
 *
 * Repaired rather than discarded because nothing is actually wrong with
 * the item: the note, the answer and the passage are all fine, only the
 * formatting leaked. Stripping the parenthetical yields exactly the gap
 * that was intended.
 */
private fun stripAnswerHint(template: String, answers: List<String>): String {
    var cleaned = template
    answers.forEach { answer ->
        val trimmed = answer.trim()
        if (trimmed.isEmpty()) return@forEach
        cleaned = cleaned.replace(
            Regex("\\s*\\(\\s*" + Regex.escape(trimmed) + "\\s*\\)", RegexOption.IGNORE_CASE),
            ""
        )
    }
    // Only accept the repair if it kept a usable gap; otherwise leave
    // the original for the normal validation to judge.
    return if (cleaned.contains("___")) cleaned.trim() else template
}

/**
 * A matching bank smaller than this isn't a matching task — with three
 * options and three items it's elimination, and with two it's a coin
 * toss. Real papers always over-supply the bank.
 */
private const val MIN_MATCHING_OPTIONS = 4

/** At least two options, all genuinely distinct (case/whitespace-insensitive) — a repeated option is a real generation failure, not a valid choice. */
private fun List<String>.hasNoDuplicates(): Boolean {
    if (size < 2) return false
    val normalized = map { it.trim().lowercase() }
    return normalized.toSet().size == normalized.size
}

private const val TAG = "LinguaCall/Exercise"

/**
 * The inverse of [toJsonObject]; null for an unknown/malformed "type"
 * rather than throwing. [fallbackId] is used when the JSON has no "id" of
 * its own — true for a fresh AI response (the AI doesn't reliably produce
 * unique ones, so the caller always assigns one there) — but a
 * previously-[toJsonObject]'d exercise (a reloaded [ExerciseSet]/`ExamSet`)
 * DOES carry its own real id, which is always preferred: this is what
 * keeps an exercise's id stable across a JSON round-trip, so a separately
 * persisted [ExerciseAttempt.exerciseId] (Results' answer review, or
 * Practice's own weakness log) still matches it after a reload instead of
 * silently pointing at nothing.
 */
fun JSONObject.toExercise(fallbackId: String): Exercise? {
    val id = cleanString("id") ?: fallbackId
    val skillTag = cleanString("skillTag")
    val explanation = cleanString("explanation")
    fun JSONArray?.strings(): List<String> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { if (isNull(it)) null else cleanGeneratedText(optString(it)) }
    }
    fun JSONArray?.ints(): Set<Int> {
        if (this == null) return emptySet()
        return (0 until length()).mapNotNull { if (isNull(it)) null else optInt(it, -1).takeIf { v -> v >= 0 } }.toSet()
    }
    /** Shared by reading_comprehension and listening — both are one passage/script plus several single-choice questions. */
    fun JSONArray?.comprehensionQuestions(ownerId: String): List<ComprehensionQuestion> {
        if (this == null) return emptyList()
        return (0 until length()).mapIndexedNotNull { qi, _ ->
            val q = optJSONObject(qi) ?: return@mapIndexedNotNull null
            val options = q.optJSONArray("options").strings()
            val correctIndex = q.optInt("correctIndex", -1)
            val prompt = q.cleanString("prompt")?.let(::stripLeadingQuestionNumbering)
            if (prompt.isNullOrBlank() || !options.hasNoDuplicates() || correctIndex !in options.indices) return@mapIndexedNotNull null
            ComprehensionQuestion("${ownerId}_q$qi", prompt, options, correctIndex, q.cleanString("explanation"))
        }
    }
    /** Note/summary-completion gaps — same "___" convention and validation as [Exercise.FillBlank]. Shared by listening's "blanks" and reading's "gaps"; [idPrefix] keeps the two apart within one owner. */
    fun JSONArray?.noteBlanks(ownerId: String, idPrefix: String = "b", maxWords: Int? = null): List<NoteBlank> {
        if (this == null) return emptyList()
        return (0 until length()).mapIndexedNotNull { bi, _ ->
            val b = optJSONObject(bi) ?: return@mapIndexedNotNull null
            val rawTemplate = b.cleanString("promptTemplate") ?: return@mapIndexedNotNull null
            val answers = b.optJSONArray("correctAnswers").strings().filter { withinAnswerLimit(it, maxWords) }
            if (!rawTemplate.contains("___") || answers.isEmpty()) return@mapIndexedNotNull null
            val template = stripAnswerHint(rawTemplate, answers)
            val cleanedTemplate = stripLeadingQuestionNumbering(template)
            if (validateFillBlank(Exercise.FillBlank("${ownerId}_$idPrefix$bi", null, cleanedTemplate, answers, null)) == null) {
                return@mapIndexedNotNull null
            }
            NoteBlank("${ownerId}_$idPrefix$bi", cleanedTemplate, answers, b.cleanString("explanation"))
        }
    }
    /**
     * Matching groups. A group is discarded (not repaired) if its bank
     * is too small to be a matching task or if an item points outside
     * the bank — an unanswerable item is worse than a missing one, and
     * [ExerciseGenerationResult] already tolerates coming back with
     * fewer items than asked for.
     */
    fun JSONObject.toMatchingGroup(groupId: String, itemIdPrefix: String): MatchingGroup? {
        val options = optJSONArray("options").strings()
        if (options.size < MIN_MATCHING_OPTIONS || !options.hasNoDuplicates()) {
            Log.w(TAG, "[Practice] discarded matching group — bank of ${options.size} is not a matching task")
            return null
        }
        val itemsArray = optJSONArray("items")
        val items = if (itemsArray == null) emptyList() else (0 until itemsArray.length()).mapIndexedNotNull { ii, _ ->
            val item = itemsArray.optJSONObject(ii) ?: return@mapIndexedNotNull null
            val prompt = item.cleanString("prompt")?.let(::stripLeadingQuestionNumbering)
            val correct = item.optInt("correctOptionIndex", -1)
            if (prompt.isNullOrBlank() || correct !in options.indices) return@mapIndexedNotNull null
            MatchingItem(
                "${itemIdPrefix}_$ii",
                prompt,
                correct,
                item.cleanString("explanation")
            )
        }
        if (items.isEmpty()) return null
        val usedOnce = optBoolean("optionsUsedOnce", true)
        // A use-once bank with no spare options hands the LAST answer
        // over for free — pick the others and the remainder is forced.
        // Worth warning about, and the prompt asks for a surplus, but
        // NOT worth discarding over: dropping the group costs the
        // learner six real questions to repair one item's guessability,
        // and a first attempt at this rule did exactly that, silently
        // reducing a 13-question passage to 3. Everything here is still
        // correctly answerable.
        if (usedOnce && options.size <= items.size) {
            Log.w(TAG, "[Practice] matching group has ${options.size} use-once options for ${items.size} items — last answer is gettable by elimination")
        }
        return MatchingGroup(
            id = groupId,
            instruction = optString("instruction").takeIf { it.isNotBlank() },
            options = options,
            items = items,
            optionsUsedOnce = usedOnce
        )
    }

    fun JSONArray?.matchingGroups(ownerId: String): List<MatchingGroup> {
        if (this == null) return emptyList()
        return (0 until length()).flatMapIndexed { gi, _ ->
            val raw = optJSONObject(gi) ?: return@flatMapIndexed emptyList()
            // Seen live: the model wrapped its second matching group in
            // another {"matching":[...]} object instead of appending it
            // to the array. The group inside is perfectly good, so it's
            // unwrapped rather than dropped.
            raw.optJSONArray("matching")?.let { nested ->
                return@flatMapIndexed nested.matchingGroups("${ownerId}_n$gi")
            }
            listOfNotNull(raw.toMatchingGroup("${ownerId}_mg$gi", "${ownerId}_m$gi"))
        }
    }

    fun JSONArray?.shortAnswerItems(ownerId: String, maxWords: Int? = null): List<ShortAnswerItem> {
        if (this == null) return emptyList()
        return (0 until length()).mapIndexedNotNull { si, _ ->
            val item = optJSONObject(si) ?: return@mapIndexedNotNull null
            val prompt = item.cleanString("prompt")?.let(::stripLeadingQuestionNumbering)
            val answers = item.optJSONArray("correctAnswers").strings().filter { withinAnswerLimit(it, maxWords) }
            if (prompt.isNullOrBlank() || answers.isEmpty()) return@mapIndexedNotNull null
            val leaked = answers.firstOrNull { answer ->
                answer.length >= MIN_LEAK_CHECK_CHARS &&
                    Regex("\b" + Regex.escape(answer.trim()) + "\b", RegexOption.IGNORE_CASE).containsMatchIn(prompt)
            }
            if (leaked != null) {
                Log.w(TAG, "[Practice] discarded short_answer \"$prompt\" — answer \"$leaked\" is in the question")
                return@mapIndexedNotNull null
            }
            ShortAnswerItem("${ownerId}_sa$si", prompt, answers, item.cleanString("explanation"))
        }
    }
    /**
     * "matching" is specified as an array of groups, but when there is
     * only one group models routinely emit the group object on its own
     * instead. Both shapes are accepted: the content is identical and
     * rejecting the object form would throw away a whole task group
     * over a bracket.
     */
    fun JSONObject.matchingGroupsFlexible(field: String, ownerId: String): List<MatchingGroup> {
        optJSONArray(field)?.let { return it.matchingGroups(ownerId) }
        val single = optJSONObject(field) ?: return emptyList()
        return listOfNotNull(single.toMatchingGroup("${ownerId}_mg0", "${ownerId}_m0"))
    }

    /** TRUE/FALSE/NOT GIVEN statements — shared by the standalone true_false drill and the TFNG group inside a reading section. */
    fun JSONArray?.trueFalseStatements(ownerId: String): List<TrueFalseStatement> {
        if (this == null) return emptyList()
        return (0 until length()).mapIndexedNotNull { si, _ ->
            val s = optJSONObject(si) ?: return@mapIndexedNotNull null
            val statementText = s.cleanString("statement")?.let(::stripLeadingQuestionNumbering).orEmpty()
            // YES/NO are the same two values under the labels a
            // YES/NO/NOT GIVEN task uses (see [TrueFalseStyle]) — and a
            // model asked for that task type naturally answers "YES",
            // not "TRUE". Not accepting them silently dropped five of
            // six statements on the one passage built around the type.
            val answer = when (s.optString("answer").trim().uppercase()) {
                "TRUE", "YES" -> TrueFalseAnswer.TRUE
                "FALSE", "NO" -> TrueFalseAnswer.FALSE
                "NOT_GIVEN", "NOT GIVEN", "NOTGIVEN" -> TrueFalseAnswer.NOT_GIVEN
                else -> null
            }
            if (statementText.isBlank() || answer == null) return@mapIndexedNotNull null
            TrueFalseStatement("${ownerId}_s$si", statementText, answer, s.cleanString("explanation"))
        }
    }
    return when (optString("type")) {
        "single_choice" -> Exercise.SingleChoice(
            id, skillTag,
            prompt = optString("prompt"),
            options = optJSONArray("options").strings(),
            correctIndex = optInt("correctIndex", -1),
            explanation = explanation
        ).takeIf { it.prompt.isNotBlank() && it.options.hasNoDuplicates() && it.correctIndex in it.options.indices }
            ?.takeUnless { candidate ->
                leaksAnswerInPrompt(candidate.prompt, candidate.options, setOf(candidate.correctIndex)).also { leaked ->
                    if (leaked) Log.w(TAG, "[Practice] discarded single_choice \"${candidate.prompt}\" — the correct option is spelled out in the prompt")
                }
            }
        "multiple_choice" -> Exercise.MultipleChoice(
            id, skillTag,
            prompt = optString("prompt"),
            options = optJSONArray("options").strings(),
            correctIndices = optJSONArray("correctIndices").ints(),
            explanation = explanation
        ).takeIf { it.prompt.isNotBlank() && it.options.hasNoDuplicates() && it.correctIndices.isNotEmpty() && it.correctIndices.all { idx -> idx in it.options.indices } }
            ?.takeUnless { candidate ->
                leaksAnswerInPrompt(candidate.prompt, candidate.options, candidate.correctIndices).also { leaked ->
                    if (leaked) Log.w(TAG, "[Practice] discarded multiple_choice \"${candidate.prompt}\" — the correct option(s) are spelled out in the prompt")
                }
            }
        "word_form" -> {
            val candidate = Exercise.WordForm(
                id, skillTag,
                promptTemplate = optString("promptTemplate"),
                baseWord = optString("baseWord"),
                correctAnswers = optJSONArray("correctAnswers").strings(),
                explanation = explanation
            )
            validateWordForm(candidate)
        }
        "fill_blank" -> validateFillBlank(
            Exercise.FillBlank(
                id, skillTag,
                promptTemplate = optString("promptTemplate"),
                correctAnswers = optJSONArray("correctAnswers").strings(),
                explanation = explanation
            )
        )
        "reading_comprehension" -> {
            val passage = cleanString("passage").orEmpty()
            val gapInstruction = cleanString("gapInstruction")
            val shortAnswerInstruction = cleanString("shortAnswerInstruction")
            val parsedGaps = optJSONArray("gaps").noteBlanks(id, idPrefix = "g", maxWords = answerWordLimit(gapInstruction))
            val parsedQuestions = optJSONArray("questions").comprehensionQuestions(id)
            val parsedStatements = optJSONArray("statements").trueFalseStatements(id)
            val parsedMatching = matchingGroupsFlexible("matching", id)
            val parsedShortAnswers = optJSONArray("shortAnswers").shortAnswerItems(id, maxWords = answerWordLimit(shortAnswerInstruction))
            // Any ONE group is enough: Practice asks for questions only,
            // a graded section asks for several, and a section that
            // came back with one group malformed is still a usable
            // section rather than a whole passage thrown away.
            val anyGroup = parsedGaps.isNotEmpty() || parsedQuestions.isNotEmpty() ||
                parsedStatements.isNotEmpty() || parsedMatching.isNotEmpty() || parsedShortAnswers.isNotEmpty()
            if (passage.isBlank() || !anyGroup) {
                null
            } else {
                Exercise.ReadingComprehension(
                    id = id,
                    skillTag = skillTag,
                    passage = passage,
                    questions = parsedQuestions,
                    title = cleanString("title"),
                    gaps = parsedGaps,
                    statements = parsedStatements,
                    gapInstruction = gapInstruction,
                    questionInstruction = cleanString("questionInstruction"),
                    statementInstruction = cleanString("statementInstruction"),
                    matching = parsedMatching,
                    shortAnswers = parsedShortAnswers,
                    shortAnswerInstruction = shortAnswerInstruction,
                    gapPreamble = cleanString("gapPreamble"),
                    statementStyle = when (optString("statementStyle").trim().uppercase()) {
                        "YES_NO_NOT_GIVEN", "YES_NO", "YESNO" -> TrueFalseStyle.YES_NO_NOT_GIVEN
                        else -> TrueFalseStyle.TRUE_FALSE_NOT_GIVEN
                    }
                )
            }
        }
        "true_false" -> {
            val passage = cleanString("passage").orEmpty()
            val parsedStatements = optJSONArray("statements").trueFalseStatements(id)
            if (passage.isBlank() || parsedStatements.isEmpty()) null
            else Exercise.TrueFalseSet(id, skillTag, passage, parsedStatements)
        }
        "writing" -> Exercise.WritingTask(
            id, skillTag,
            prompt = cleanString("prompt").orEmpty(),
            minWords = optInt("minWords", DEFAULT_MIN_WRITING_WORDS).coerceAtLeast(1),
            sampleAnswer = cleanString("sampleAnswer"),
            explanation = explanation,
            taskType = when (optString("taskType").trim().uppercase()) {
                "TASK1_DATA_DESCRIPTION" -> WritingTaskType.TASK1_DATA_DESCRIPTION
                else -> WritingTaskType.TASK2_ESSAY
            },
            figure = optJSONObject("figure")?.toWritingFigure()
        ).takeIf { it.prompt.isNotBlank() }
        "listening" -> {
            val script = cleanString("script").orEmpty()
            val blankInstruction = cleanString("blankInstruction")
            val shortAnswerInstruction = cleanString("shortAnswerInstruction")
            val parsedQuestions = optJSONArray("questions").comprehensionQuestions(id)
            val parsedBlanks = optJSONArray("blanks").noteBlanks(id, maxWords = answerWordLimit(blankInstruction))
            // Either group alone is valid, and so is both together — see
            // Exercise.ListeningTask's doc for why the old "never both"
            // rule was dropped. Only a script with NO answerable item at
            // all is discarded.
            val parsedMatching = matchingGroupsFlexible("matching", id)
            val parsedShortAnswers = optJSONArray("shortAnswers").shortAnswerItems(id, maxWords = answerWordLimit(shortAnswerInstruction))
            val anyGroup = parsedQuestions.isNotEmpty() || parsedBlanks.isNotEmpty() ||
                parsedMatching.isNotEmpty() || parsedShortAnswers.isNotEmpty()
            if (script.isBlank() || !anyGroup) {
                null
            } else {
                Exercise.ListeningTask(
                    id = id,
                    skillTag = skillTag,
                    script = script,
                    questions = parsedQuestions,
                    blanks = parsedBlanks,
                    title = cleanString("title"),
                    blankInstruction = blankInstruction,
                    questionInstruction = cleanString("questionInstruction"),
                    matching = parsedMatching,
                    shortAnswers = parsedShortAnswers,
                    shortAnswerInstruction = shortAnswerInstruction,
                    blankPreamble = cleanString("blankPreamble")
                )
            }
        }
        else -> null
    }
}

/**
 * Null rather than a half-drawn chart whenever the figure doesn't hold
 * together — a series with the wrong number of values, or too few
 * categories to compare. The Writing task still works without it (the
 * prompt describes the data in words as a fallback), so a broken figure
 * is worth dropping; a misdrawn one would be worse than none, because
 * the candidate would describe numbers that aren't the ones being
 * marked.
 */
private fun JSONObject.toWritingFigure(): WritingFigure? {
    val categories = optJSONArray("categories")?.let { arr ->
        (0 until arr.length()).mapNotNull { if (arr.isNull(it)) null else cleanGeneratedText(arr.optString(it)) }
    }.orEmpty()
    val seriesArray = optJSONArray("series")
    val series = if (seriesArray == null) emptyList() else (0 until seriesArray.length()).mapNotNull { i ->
        val s = seriesArray.optJSONObject(i) ?: return@mapNotNull null
        val valuesArray = s.optJSONArray("values") ?: return@mapNotNull null
        val values = (0 until valuesArray.length()).map { valuesArray.optDouble(it, Double.NaN) }
        if (values.any { it.isNaN() }) return@mapNotNull null
        FigureSeries(s.cleanString("name") ?: "Series ${i + 1}", values)
    }
    val figure = WritingFigure(
        type = FigureType.fromName(cleanString("type").orEmpty()),
        title = cleanString("title").orEmpty(),
        unit = cleanString("unit"),
        categories = categories,
        series = series,
        note = cleanString("note")
    )
    if (!figure.isRenderable) {
        Log.w(TAG, "[Practice] discarded Task 1 figure \"${figure.title}\" — ${categories.size} categories, ${series.size} series don't form a drawable chart")
        return null
    }
    return figure
}

private const val DEFAULT_MIN_WRITING_WORDS = 40

/** One AI-generated batch, as returned by [com.linguacall.app.data.network.PracticeAiClient.requestExercises]. */
data class ExerciseSet(
    val exercises: List<Exercise>,
    val generatedForLevel: CefrLevel,
    val focusAreas: List<String>
) {
    fun toJson(): String = JSONObject().apply {
        put("exercises", JSONArray(exercises.map { it.toJsonObject() }))
        put("generatedForLevel", generatedForLevel.name)
        put("focusAreas", JSONArray(focusAreas))
    }.toString()

    companion object {
        /** Parses a previously-[toJson]'d set back; null on any malformed/legacy data rather than crashing. */
        fun fromJson(json: String): ExerciseSet? {
            return try {
                val obj = JSONObject(json)
                val array = obj.optJSONArray("exercises") ?: return null
                val exercises = (0 until array.length()).mapIndexedNotNull { i, _ ->
                    array.optJSONObject(i)?.toExercise("ex_$i")
                }
                if (exercises.isEmpty()) return null
                val focusAreasArray = obj.optJSONArray("focusAreas")
                val focusAreas = if (focusAreasArray == null) emptyList() else (0 until focusAreasArray.length()).mapNotNull {
                    if (focusAreasArray.isNull(it)) null else focusAreasArray.optString(it)
                }
                ExerciseSet(exercises, CefrLevel.fromName(obj.optString("generatedForLevel")), focusAreas)
            } catch (e: Exception) {
                null
            }
        }
    }
}

/**
 * One checked answer, kept in [com.linguacall.app.data.SettingsRepository]
 * across exercise sets — the record [SettingsRepository.topWeaknessTags]
 * mines to decide what the next generated set should focus on.
 *
 * [givenAnswerText] is the learner's own answer, already resolved to a
 * plain display string (the picked option's text, the raw typed text,
 * "True"/"False", ...) rather than an internal index — kept so a later
 * screen (`ExamResultsActivity`'s answer review) can show exactly what was
 * answered without needing the live `ExerciseAdapter` instance that
 * originally captured it. Null for exercise types where "what was
 * answered" isn't well-formed as a single string, or when nothing was
 * answered at all.
 */
data class ExerciseAttempt(
    val exerciseId: String,
    val skillTag: String?,
    val correct: Boolean,
    val atEpochMillis: Long,
    val givenAnswerText: String? = null
) {
    companion object {
        private const val KEY_EXERCISE_ID = "exerciseId"
        private const val KEY_SKILL_TAG = "skillTag"
        private const val KEY_CORRECT = "correct"
        private const val KEY_AT = "at"
        private const val KEY_GIVEN_ANSWER = "given"

        fun listToJson(attempts: List<ExerciseAttempt>): String {
            val array = JSONArray()
            attempts.forEach { attempt ->
                array.put(
                    JSONObject().apply {
                        put(KEY_EXERCISE_ID, attempt.exerciseId)
                        put(KEY_SKILL_TAG, attempt.skillTag ?: JSONObject.NULL)
                        put(KEY_CORRECT, attempt.correct)
                        put(KEY_AT, attempt.atEpochMillis)
                        put(KEY_GIVEN_ANSWER, attempt.givenAnswerText ?: JSONObject.NULL)
                    }
                )
            }
            return array.toString()
        }

        /** Parses a previously-[listToJson]'d log back; empty on any malformed/legacy data rather than crashing. */
        fun listFromJson(json: String): List<ExerciseAttempt> = try {
            val array = JSONArray(json)
            (0 until array.length()).mapNotNull { i ->
                val obj = array.optJSONObject(i) ?: return@mapNotNull null
                ExerciseAttempt(
                    exerciseId = obj.optString(KEY_EXERCISE_ID),
                    skillTag = if (obj.isNull(KEY_SKILL_TAG)) null else obj.optString(KEY_SKILL_TAG),
                    correct = obj.optBoolean(KEY_CORRECT),
                    atEpochMillis = obj.optLong(KEY_AT),
                    givenAnswerText = if (obj.isNull(KEY_GIVEN_ANSWER)) null else obj.optString(KEY_GIVEN_ANSWER).takeIf { it.isNotBlank() }
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
}
