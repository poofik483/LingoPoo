package com.linguacall.app.model

import com.linguacall.app.R
import org.json.JSONArray
import org.json.JSONObject

/**
 * The Final Exam's sections, in the order they're taken. Unlike
 * [ExamSet]'s three lumps (where Reading and Language Use share one
 * section because the whole thing is one sitting), each of these is a
 * self-contained unit of work: generated on its own, answered on its own,
 * scored on its own, and — the point of the whole design — **persisted the
 * moment it's finished**, so the learner can stop after any one of them
 * and come back days later to exactly the next one.
 *
 * [generatable] is false only for [SPEAKING], which isn't exercises at all:
 * it hands off to the existing `CallActivity` interview, same as
 * `ExamActivity`'s own Speaking section.
 */
/**
 * [timeLimitMinutes] is the real paper's allowance for the whole
 * section, counted across every part of it and across every sitting —
 * closing the app does not pause the clock's meaning, but it does stop
 * it accumulating (see [FinalExamSectionState.elapsedMillis]), because
 * a learner who put the phone down for a day would otherwise return to
 * a section that had already timed out.
 *
 * Speaking has none: its length is governed by the interview itself
 * (see [SpeakingExamPlan.FULL]), not by a clock on this screen.
 */
enum class FinalExamSection(
    val labelRes: Int,
    val generatable: Boolean = true,
    val timeLimitMinutes: Int? = null
) {
    // The four sections of a real IELTS test, in the order they're sat.
    // There is deliberately no LANGUAGE_USE: IELTS has no grammar or
    // vocabulary paper — those are assessed inside Writing and Speaking,
    // through the band descriptors (Lexical Resource, Grammatical Range
    // and Accuracy), not as a section of their own. A separate one made
    // this exam measurably NOT an IELTS simulation, so it's gone.
    // 30 minutes is the recording time plus the 10 minutes a paper-based
    // test gives for transferring answers; here there is nothing to
    // transfer, so the whole 30 is answering time.
    LISTENING(R.string.final_exam_section_listening, timeLimitMinutes = 30),
    READING(R.string.final_exam_section_reading, timeLimitMinutes = 60),
    WRITING(R.string.final_exam_section_writing, timeLimitMinutes = 60),
    SPEAKING(R.string.final_exam_section_speaking, generatable = false);

    companion object {
        fun fromName(name: String?): FinalExamSection? = entries.firstOrNull { it.name == name?.trim() }
    }
}

/**
 * One part of a section — and, at the same time, exactly one generation
 * request and exactly one screen the learner works through before
 * pressing Next. Those three being the same unit is the whole design:
 * see [FinalExamBlueprint].
 *
 * [exerciseCount] is how many [Exercise] objects the request returns,
 * which is almost always 1 — a listening part is one script, a reading
 * passage is one passage, a writing task is one prompt. The questions
 * live INSIDE that one exercise. [questionCount] is the number that
 * matters to the learner: how many separately-marked questions this part
 * contributes to the section's "x / 40".
 *
 * [brief] is this part's own IELTS specification, appended to the
 * generation prompt. It's here rather than in `PracticeAiClient` because
 * it's knowledge about the *exam's* structure (Part 1 is a two-speaker
 * everyday conversation, Part 4 is an academic monologue), not about how
 * to phrase a request — keeping it here is what lets the blueprint stay
 * the single readable description of what this exam actually is.
 */
data class FinalExamPart(
    val skill: PracticeSkill,
    val exerciseCount: Int,
    val questionCount: Int,
    val brief: String,
    /**
     * The floor for this part's passage or script, enforced by
     * regenerating once if the model comes in under it (see
     * [com.linguacall.app.data.network.PracticeAiClient.requestExercises]'s
     * `minBodyWords`). Set below the brief's stated range, not at it:
     * this is the point where the content stops being an exam part at
     * all, not the target.
     */
    val minBodyWords: Int = 0
)

/**
 * The specification of a full IELTS Academic test, as data:
 *
 * | Section   | Parts | Questions | Time       |
 * |-----------|-------|-----------|------------|
 * | Listening | 4     | 40        | ~30 min    |
 * | Reading   | 3     | 40        | 60 min     |
 * | Writing   | 2     | —         | 60 min     |
 * | Speaking  | 3     | —         | 11-14 min  |
 *
 * **Generation size is not exam size.** This is the distinction the
 * whole design turns on. Each [FinalExamPart] below is ONE request to
 * [com.linguacall.app.data.network.PracticeAiClient.requestExercises]
 * and ONE screen: ten listening questions over one script, or one
 * reading passage with its thirteen, or one writing task. The learner
 * nevertheless sits all forty, all three and both — they simply arrive
 * one part at a time, generated only when that part is reached.
 *
 * Two independent reasons it has to work this way, both learned the hard
 * way: a single response large enough to hold a whole forty-question
 * section reliably truncates mid-JSON, and item quality measurably
 * degrades the further into one long batch a model gets. Lazy per-part
 * generation also means a learner who stops after Listening never paid
 * to generate a Reading section they never saw.
 *
 * Whatever a part produced is persisted the moment it arrives (see
 * [FinalExamSectionState.tasks]/[FinalExamSectionState.partSizes]) and
 * is never regenerated — the passage a learner read on Monday is the
 * same passage, word for word, when they come back on Thursday.
 */
object FinalExamBlueprint {

    /**
     * Listening: four parts, ten questions each, forty in total — the
     * real structure, including the progression from an everyday
     * two-speaker transaction to an academic monologue that is what
     * makes the paper discriminate across bands.
     *
     * Each part is one request and one screen. That is the answer to
     * "forty questions is too much for one generation call": the chunk
     * the model produces is ten questions over one script, while the
     * exam the learner sits is forty over four. Those are different
     * numbers and must not be confused — see [partsFor]'s callers, which
     * generate part N only when the learner reaches it.
     */
    private fun listeningParts(): List<FinalExamPart> = listOf(
        listeningPart(
            1,
            "a conversation between two speakers in an everyday social or transactional context — an enquiry, a booking, registering for something, arranging a service. Include the kind of detail this part always turns on: names that get spelled out letter by letter, phone numbers, prices, dates, times, addresses, reference numbers.",
            tasks = "FORM COMPLETION for questions 1-7 — put them in \"blanks\" and set \"blankPreamble\" to the form itself, laid out as plain text with aligned labels, exactly as a booking or registration form looks. Then 3 MULTIPLE CHOICE in \"questions\"."
        ),
        listeningPart(
            2,
            "a monologue in an everyday social context — a guided tour, a radio announcement, a talk about a local facility, instructions to a group. One speaker throughout. This is the part that most often uses a plan, map or route description, so build the script around places and their positions relative to one another.",
            tasks = "A PLAN/MAP LABELLING task for questions 11-15 — put them in \"blanks\" and set \"blankPreamble\" to a simple text plan of the site (a list or sketch of locations with their relationships, laid out with spaces and newlines), so the gaps genuinely label positions on it. Then a MATCHING group of 5 in \"matching\": a bank of statements about facilities, matched to the facilities named in the talk, with \"optionsUsedOnce\":false."
        ),
        listeningPart(
            3,
            "a discussion in an educational or training context between two to four speakers — typically students planning an assignment with each other or with a tutor. Speakers must genuinely disagree, qualify, and change their minds partway through, because distinguishing who thinks what, and what was decided in the end, IS the skill this part tests.",
            tasks = "A MATCHING group of 5 in \"matching\" for questions 21-25 — attributing opinions to the speakers by name, or stages of the project to the decisions reached about them. Then 5 MULTIPLE CHOICE in \"questions\"."
        ),
        listeningPart(
            4,
            "an academic monologue: a lecture extract on a single subject, one speaker, no interruptions. The most demanding part of the paper — abstract ideas, subject-specific vocabulary, signposted structure (background, then two or three developed points, then implications). Questions here should follow the lecture's argument, not just its facts.",
            tasks = "NOTE COMPLETION throughout — all 10 in \"blanks\", set out as a student's lecture notes under two or three headings, with \"blankPreamble\" holding that note frame as plain text. This is what Part 4 almost always is."
        )
    )

    private fun listeningPart(number: Int, situation: String, tasks: String) = FinalExamPart(
        skill = PracticeSkill.LISTENING,
        exerciseCount = 1,
        questionCount = LISTENING_QUESTIONS_PER_PART,
        minBodyWords = MIN_LISTENING_SCRIPT_WORDS,
        brief = """
            This is IELTS Listening PART $number of 4. Generate exactly ONE listening item for it.
            Situation: $situation
            LENGTH — "script" must run to at least $MIN_LISTENING_SCRIPT_WORDS words of continuous speech, which is roughly four minutes when read aloud. Take it through several stages (opening and reason for the exchange, then the details, then a complication or change of plan, then what is agreed) so the length comes from the situation genuinely developing, not from padding. A script of a few exchanges tests nothing and fails this part.
            It must carry exactly $LISTENING_QUESTIONS_PER_PART questions in total. Task types for THIS part: $tasks
            Give the part a short scene-setting "title" that says what the recording is, without giving away any answer.
        """.trimIndent()
    )

    /**
     * Reading: three passages, forty questions, progressively harder —
     * and, taken together, the 2,150-2,750 words of text a real Academic
     * Reading paper puts in front of the candidate. The per-passage word
     * counts below are what add up to that; they are the reason this
     * section takes an hour rather than ten minutes.
     *
     * One passage per request, not one question-group per request. The
     * requirement allows either, and this choice is the one that cannot
     * go wrong: a passage and all of its questions are produced
     * together, in a single call, so the questions cannot drift away
     * from the text they're supposed to be about. Splitting a passage's
     * questions across calls would mean re-sending the passage and
     * trusting the model not to quietly re-imagine it — a risk taken for
     * nothing, since one passage plus its questions already fits
     * comfortably in a single response.
     */
    private fun readingParts(): List<FinalExamPart> = listOf(
        readingPart(
            1,
            questions = 13,
            paragraphs = 7,
            wordsPerParagraph = "110-130",
            minWords = 660,
            difficulty = "The most accessible of the three. A factual, descriptive article of general interest — the natural world, a historical episode, a piece of social or scientific reporting.",
            tasks = "6 NOTE OR TABLE COMPLETION in \"gaps\" (set \"gapPreamble\" if you use a table), then 7 TRUE/FALSE/NOT GIVEN in \"statements\" with \"statementStyle\":\"TRUE_FALSE_NOT_GIVEN\". No multiple choice on this passage."
        ),
        readingPart(
            2,
            questions = 13,
            // Six, matching the six lettered sections the matching-
            // headings task needs — asking for seven paragraphs AND six
            // sections in the same brief is a contradiction, and the
            // model resolved it live by writing six short ones (535
            // words against a 730 floor).
            paragraphs = 6,
            wordsPerParagraph = "120-140",
            minWords = 650,
            difficulty = "Noticeably harder than Passage 1. A work-related or research-based topic with more abstract argument: several named researchers or organisations, competing interpretations of the same evidence, and a conclusion that is qualified rather than flat.",
            tasks = """MATCHING HEADINGS first — label each of the 6 paragraphs in the passage text itself as "A", "B", "C", "D", "E", "F" on their own lines, and give a "matching" group whose bank is 8 candidate headings for those 6 sections, "optionsUsedOnce":true. Then 3 MULTIPLE CHOICE in "questions". Then 4 SHORT-ANSWER questions in "shortAnswers"; set "shortAnswerInstruction" to "Answer the questions below. Write NO MORE THAN THREE WORDS from the passage for each answer." Every accepted answer must fit that limit."""
        ),
        readingPart(
            3,
            questions = 14,
            paragraphs = 8,
            wordsPerParagraph = "105-125",
            minWords = 780,
            difficulty = "The hardest passage in the paper. A discursive, argumentative academic text — psychology, economics, anthropology, philosophy of science — in which the writer takes a position, anticipates objections and concedes some ground. Questions here should require tracking the writer's VIEW, not retrieving facts.",
            tasks = """6 YES/NO/NOT GIVEN in "statements" with "statementStyle":"YES_NO_NOT_GIVEN" — statements about what the WRITER thinks, which is what this passage is built to support. Then a SUMMARY COMPLETION of 4 in "gaps": set "gapPreamble" to a short summary paragraph of one part of the passage with the gaps in it. Then a MATCHING FEATURES group of 4 in "matching": a bank of the named researchers or schools of thought, matched to views attributed to them, "optionsUsedOnce":false."""
        )
    )

    private fun readingPart(
        number: Int,
        questions: Int,
        paragraphs: Int,
        wordsPerParagraph: String,
        minWords: Int,
        difficulty: String,
        tasks: String
    ) = FinalExamPart(
        skill = PracticeSkill.READING,
        exerciseCount = 1,
        questionCount = questions,
        minBodyWords = minWords,
        // The length is stated per paragraph as well as in total, and
        // deliberately so: asked for "750-900 words" a model returns
        // 550 and stops, but asked for seven paragraphs of 110-130 it
        // writes seven paragraphs. Decomposing the target is what makes
        // it achievable; the retry in requestExercises catches the rest.
        brief = """
            This is IELTS Academic Reading PASSAGE $number of 3. Generate exactly ONE reading section for it.
            $difficulty
            LENGTH — "passage" must be $paragraphs full paragraphs, each one $wordsPerParagraph words long, for a total of at least $minWords words. Write all $paragraphs paragraphs. Do not stop early, do not summarise, and do not compress the later paragraphs: the three passages of this paper together must reach roughly 2,400 words, so a short passage fails the whole paper, not just this request.
            It must carry exactly $questions questions in total.
            Task types for THIS passage: $tasks
        """.trimIndent()
    )

    /**
     * Writing: the two tasks of an Academic paper, one request and one
     * screen each — Task 1 (a visual, 150 words, ~20 minutes) then Task 2
     * (an essay, 250 words, ~40 minutes). Their briefs are modelled on
     * the official sample tasks: a Task 1 whose data genuinely supports
     * 150 words of comparison, and a Task 2 that states a position or
     * problem and then asks a specific question about it.
     */
    private fun writingParts(): List<FinalExamPart> = listOf(
        FinalExamPart(
            skill = PracticeSkill.WRITING,
            exerciseCount = 1,
            questionCount = 0,
            brief = """
                This is IELTS Academic Writing TASK 1. Generate exactly ONE writing item, with "taskType":"TASK1_DATA_DESCRIPTION" and "minWords":150.
                THE FIGURE IS DRAWN BY THE APP, so supply it as the structured "figure" object, NOT as numbers written out in the prompt. Vary "figure.type" between attempts — pick ONE of "LINE" (change over time), "BAR" (groups compared across periods), "PIE" (composition; put the slice values in a single series), "TABLE" (several measures across several categories) or "PROCESS" (manufacturing or natural cycle; the stages go in "categories" in order and "series" is empty). Do not default to the same type every time.
                "figure.categories" is the shared x-axis / slice / column labelling; every entry in "figure.series" must have exactly one value per category, in the same order. Set "figure.unit" to what the numbers measure ("thousands of students", "% of households") — candidates are marked on reporting units.
                The data must be rich enough for a real 150-word answer: at least two series over at least three categories (or 4-6 slices for a pie, or 5-7 stages for a process), with at least one crossover, reversal or striking gap worth commenting on. Two bare numbers is not a Task 1.
                The "prompt" itself says only what the figure SHOWS and gives the rubric — it must NOT list the data points, because selecting what matters out of the figure is the task being assessed. End it with the standard wording: "Summarise the information by selecting and reporting the main features, and make comparisons where relevant." (For a process, use the standard variant for those.)
            """.trimIndent()
        ),
        FinalExamPart(
            skill = PracticeSkill.WRITING,
            exerciseCount = 1,
            questionCount = 0,
            brief = """
                This is IELTS Academic Writing TASK 2. Generate exactly ONE writing item, with "taskType":"TASK2_ESSAY" and "minWords":250.
                Structure the "prompt" the way a real Task 2 is written: one or two sentences stating a position, trend or problem, then a specific question about it. Vary the question type between attempts — to what extent do you agree or disagree; discuss both views and give your own opinion; do the advantages outweigh the disadvantages; what are the causes and what solutions; is this a positive or negative development; or a two-part question.
                The topic must be one an educated adult can argue without specialist knowledge — education, work, technology, environment, urban life, health, culture, government spending. End with: "Give reasons for your answer and include any relevant examples from your own knowledge or experience."
            """.trimIndent()
        )
    )

    /** Ten per part, four parts — the real paper's arithmetic, in one place. */
    const val LISTENING_QUESTIONS_PER_PART = 10

    /** Roughly four minutes read aloud. Below this a "part" is a handful of exchanges with ten questions bolted on. */
    const val MIN_LISTENING_SCRIPT_WORDS = 700

    /**
     * How many separately-marked questions a completed section holds —
     * the denominator in "Reading 0 / 40". Derived from [partsFor], never
     * written down twice, so the counter and the exam cannot disagree.
     */
    fun questionTotalFor(section: FinalExamSection): Int = partsFor(section).sumOf { it.questionCount }

    /** 1-based number of this part's first question within its section — the "Questions 11-20" heading. */
    fun firstQuestionNumberFor(section: FinalExamSection, partIndex: Int): Int =
        partsFor(section).take(partIndex).sumOf { it.questionCount } + 1

    fun partsFor(section: FinalExamSection): List<FinalExamPart> = when (section) {
        FinalExamSection.LISTENING -> listeningParts()
        FinalExamSection.READING -> readingParts()
        FinalExamSection.WRITING -> writingParts()
        // Speaking generates nothing here: it hands off to CallActivity's
        // live examiner interview, which runs its own three parts (see
        // SpeakingExamPlan.FULL).
        FinalExamSection.SPEAKING -> emptyList()
    }
}

enum class FinalExamSectionStatus { NOT_STARTED, IN_PROGRESS, COMPLETED }

/**
 * One section's complete, resumable state. Everything the learner has
 * produced or been shown lives here, not in the Activity: the generated
 * [tasks] (so a resumed section is the SAME questions, never regenerated
 * — the explicit requirement), the in-flight [savedAnswers] (so even
 * leaving mid-section doesn't lose typing), and once finished, the frozen
 * [attempts]/[writingReviews]/[score]/[ieltsSignal].
 *
 * [ieltsSignal] is frozen at completion rather than recomputed at the end
 * from [score]: Writing and Speaking don't have an X-of-N accuracy to
 * recompute from, and a section scored weeks ago must not silently change
 * its contribution because the scoring code was tweaked in between.
 */
data class FinalExamSectionState(
    val section: FinalExamSection,
    val status: FinalExamSectionStatus = FinalExamSectionStatus.NOT_STARTED,
    val tasks: List<Exercise> = emptyList(),
    /**
     * How many of [tasks] each already-generated part contributed, in
     * part order — so `partSizes.size` is how many parts exist so far,
     * and part i's exercises are the slice starting at the sum of the
     * sizes before it (see [tasksForPart]).
     *
     * This is what makes incremental generation safe rather than merely
     * possible: [tasks] only ever grows by appending a newly generated
     * part, so nothing already generated can be displaced, reordered or
     * silently replaced by a later call.
     */
    val partSizes: List<Int> = emptyList(),
    /** Which part the learner is working on now. Advances on Next; a resumed section reopens exactly here. */
    val currentPartIndex: Int = 0,
    /**
     * Time actually spent with this section open, totalled across every
     * sitting and every part — the clock behind
     * [FinalExamSection.timeLimitMinutes].
     *
     * Accumulated, not derived from wall-clock start time: the exam is
     * explicitly designed to be left and resumed days later, so
     * "now minus when you started" would time out a section the learner
     * had barely begun. Only time on screen counts.
     */
    val elapsedMillis: Long = 0,
    /** Set when the section was submitted by the clock rather than by the learner, so the result can say so honestly. */
    val timedOut: Boolean = false,
    /** answer-key (exercise/question/blank/statement id) -> the learner's answer as display text, exactly as `ExerciseAdapter` reports it. Spans every part of the section, since ids are unique across them. */
    val savedAnswers: Map<String, String> = emptyMap(),
    val attempts: List<ExerciseAttempt> = emptyList(),
    val writingReviews: List<WritingReview> = emptyList(),
    val score: ExamSectionScore? = null,
    val ieltsSignal: Double? = null,
    val speakingTranscript: List<SpeakingTranscriptTurn>? = null,
    val speakingLanguageBreakdown: Map<String, Double>? = null,
    val speakingSummary: String? = null,
    val speakingStrengths: List<String> = emptyList(),
    val speakingWeaknesses: List<String> = emptyList(),
    /**
     * When this section was opened. Persisted, not held in the Activity,
     * because Speaking needs it after a round trip through a whole
     * separate Activity (and possibly a process death): it's how the
     * spoken interview's result is recognised as belonging to THIS
     * attempt rather than to some call the learner made last week — see
     * `FinalExamActivity.completeSpeakingSection`.
     */
    val startedAtEpochMillis: Long? = null,
    val completedAtEpochMillis: Long? = null
) {
    val isCompleted: Boolean get() = status == FinalExamSectionStatus.COMPLETED

    /** How many parts have been generated and stored so far. */
    val generatedPartCount: Int get() = partSizes.size

    /** The exercises belonging to one part, or empty if that part hasn't been generated yet. */
    fun tasksForPart(partIndex: Int): List<Exercise> {
        if (partIndex !in partSizes.indices) return emptyList()
        val from = partSizes.take(partIndex).sum()
        return tasks.drop(from).take(partSizes[partIndex])
    }

    /** Appends a freshly generated part. Never touches anything already stored — see [partSizes]. */
    fun withGeneratedPart(newTasks: List<Exercise>): FinalExamSectionState =
        copy(tasks = tasks + newTasks, partSizes = partSizes + newTasks.size)

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("section", section.name)
        put("status", status.name)
        put("tasks", JSONArray(tasks.map { it.toJsonObject() }))
        put("partSizes", JSONArray(partSizes))
        put("currentPartIndex", currentPartIndex)
        put("elapsedMillis", elapsedMillis)
        put("timedOut", timedOut)
        put("savedAnswers", JSONObject().apply { savedAnswers.forEach { (k, v) -> put(k, v) } })
        put("attempts", ExerciseAttempt.listToJson(attempts))
        put("writingReviews", JSONArray(writingReviews.map { it.toJsonObject() }))
        put(
            "score",
            score?.let { JSONObject().put("label", it.label).put("correct", it.correct).put("total", it.total) } ?: JSONObject.NULL
        )
        put("ieltsSignal", ieltsSignal ?: JSONObject.NULL)
        put("speakingTranscript", speakingTranscript?.let { turns -> JSONArray(turns.map { it.toJsonObject() }) } ?: JSONObject.NULL)
        put(
            "speakingLanguageBreakdown",
            speakingLanguageBreakdown?.let { b -> JSONObject().apply { b.forEach { (k, v) -> put(k, v) } } } ?: JSONObject.NULL
        )
        put("speakingSummary", speakingSummary ?: JSONObject.NULL)
        put("speakingStrengths", JSONArray(speakingStrengths))
        put("speakingWeaknesses", JSONArray(speakingWeaknesses))
        put("startedAt", startedAtEpochMillis ?: JSONObject.NULL)
        put("completedAt", completedAtEpochMillis ?: JSONObject.NULL)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): FinalExamSectionState? {
            val section = FinalExamSection.fromName(obj.optString("section")) ?: return null
            val tasksArray = obj.optJSONArray("tasks")
            val tasks = if (tasksArray == null) emptyList() else (0 until tasksArray.length()).mapIndexedNotNull { i, _ ->
                tasksArray.optJSONObject(i)?.toExercise("fe_${section.name.lowercase()}_$i")
            }
            val sizesArray = obj.optJSONArray("partSizes")
            val partSizes = if (sizesArray == null) emptyList() else (0 until sizesArray.length()).map { sizesArray.optInt(it) }
            val savedObj = obj.optJSONObject("savedAnswers")
            val saved = savedObj?.keys()?.asSequence()?.associateWith { savedObj.optString(it) }.orEmpty()
            val reviewsArray = obj.optJSONArray("writingReviews")
            val reviews = if (reviewsArray == null) emptyList() else (0 until reviewsArray.length()).mapNotNull { i ->
                reviewsArray.optJSONObject(i)?.let(WritingReview::fromJsonObject)
            }
            val scoreObj = if (obj.isNull("score")) null else obj.optJSONObject("score")
            val breakdownObj = if (obj.isNull("speakingLanguageBreakdown")) null else obj.optJSONObject("speakingLanguageBreakdown")
            val transcriptArray = if (obj.isNull("speakingTranscript")) null else obj.optJSONArray("speakingTranscript")
            fun JSONArray?.strings(): List<String> {
                if (this == null) return emptyList()
                return (0 until length()).mapNotNull { if (isNull(it)) null else optString(it).takeIf { s -> s.isNotBlank() } }
            }
            return FinalExamSectionState(
                section = section,
                status = runCatching { FinalExamSectionStatus.valueOf(obj.optString("status")) }.getOrDefault(FinalExamSectionStatus.NOT_STARTED),
                tasks = tasks,
                // A stored section always has explicit part sizes; the
                // fallback treats the whole thing as one part so a
                // partially-written record still opens rather than
                // showing an empty screen.
                partSizes = partSizes.takeIf { it.isNotEmpty() && it.sum() == tasks.size }
                    ?: listOf(tasks.size).filter { it > 0 },
                currentPartIndex = obj.optInt("currentPartIndex", 0),
                elapsedMillis = obj.optLong("elapsedMillis", 0L),
                timedOut = obj.optBoolean("timedOut", false),
                savedAnswers = saved.filterValues { it.isNotBlank() },
                attempts = ExerciseAttempt.listFromJson(obj.optString("attempts")),
                writingReviews = reviews,
                score = scoreObj?.let { ExamSectionScore(it.optString("label"), it.optInt("correct"), it.optInt("total")) },
                ieltsSignal = if (obj.isNull("ieltsSignal")) null else obj.optDouble("ieltsSignal").takeUnless { it.isNaN() },
                speakingTranscript = transcriptArray?.let { a ->
                    (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(SpeakingTranscriptTurn::fromJsonObject) }
                },
                speakingLanguageBreakdown = breakdownObj?.keys()?.asSequence()?.associateWith { breakdownObj.getDouble(it) },
                speakingSummary = if (obj.isNull("speakingSummary")) null else obj.optString("speakingSummary").takeIf { it.isNotBlank() },
                speakingStrengths = obj.optJSONArray("speakingStrengths").strings(),
                speakingWeaknesses = obj.optJSONArray("speakingWeaknesses").strings(),
                startedAtEpochMillis = if (obj.isNull("startedAt")) null else obj.optLong("startedAt").takeIf { it > 0 },
                completedAtEpochMillis = if (obj.isNull("completedAt")) null else obj.optLong("completedAt").takeIf { it > 0 }
            )
        }
    }
}

/**
 * One Final Exam attempt, in full — the single persisted object behind
 * `FinalExamActivity`, written to
 * [com.linguacall.app.data.SettingsRepository.finalExamState] after every
 * state change (a section generated, an answer typed, a section scored),
 * never only at the end. That write-through is the whole persistence
 * story: a process death, a force-quit, a dead network or simply closing
 * the app between sections all resume from the last write, and a section
 * already marked [FinalExamSectionStatus.COMPLETED] is never regenerated
 * or re-answered — [FinalExamActivity] only ever advances to the first
 * section that isn't complete.
 *
 * [version] is checked on load ([fromJson] returns null on a mismatch):
 * if the exam's shape ever changes, an attempt half-taken under the old
 * shape is discarded cleanly rather than restored into a UI that no
 * longer matches it. [examId] identifies this attempt in logs and in the
 * finished [ExamResult] it eventually produces.
 */
data class FinalExamState(
    val examId: String,
    val version: Int = CURRENT_VERSION,
    val createdAtEpochMillis: Long,
    val generatedForLevel: CefrLevel,
    val sections: List<FinalExamSectionState>,
    val completed: Boolean = false
) {
    fun section(which: FinalExamSection): FinalExamSectionState =
        sections.firstOrNull { it.section == which } ?: FinalExamSectionState(which)

    /** Replaces one section's state, leaving every other section — including every already-completed one — byte-identical. */
    fun withSection(updated: FinalExamSectionState): FinalExamState =
        copy(sections = sections.map { if (it.section == updated.section) updated else it })

    /** The section the learner should be taken to on resume: the first one that isn't finished. Null once everything is done. */
    fun nextIncompleteSection(): FinalExamSection? =
        FinalExamSection.entries.firstOrNull { !section(it).isCompleted }

    val completedSectionCount: Int get() = FinalExamSection.entries.count { section(it).isCompleted }

    /**
     * True once every section that can still be finished has been. The
     * final result is only produced at this point — a partial Final Exam
     * deliberately has no CEFR estimate, since the whole reason it's long
     * is that a level assigned from one or two sections isn't the thing
     * it promises.
     */
    val allSectionsCompleted: Boolean get() = FinalExamSection.entries.all { section(it).isCompleted }

    fun toJson(): String = JSONObject().apply {
        put("examId", examId)
        put("version", version)
        put("createdAt", createdAtEpochMillis)
        put("generatedForLevel", generatedForLevel.name)
        put("sections", JSONArray(sections.map { it.toJsonObject() }))
        put("completed", completed)
    }.toString()

    companion object {
        /** Bump whenever the persisted shape or the section list changes — see [version]. */
        // 3: the exam is now a full IELTS Academic paper — four sections
        // instead of five (Language Use removed), sat in IELTS order,
        // 40 Listening and 40 Reading questions delivered part by part.
        // An attempt half-taken under any earlier shape is discarded
        // rather than resumed into a structure it doesn't match.
        const val CURRENT_VERSION = 4

        /** A brand new attempt: every section present, all empty, nothing generated yet. */
        fun start(level: CefrLevel, nowMillis: Long = System.currentTimeMillis()): FinalExamState = FinalExamState(
            examId = java.util.UUID.randomUUID().toString().take(8),
            createdAtEpochMillis = nowMillis,
            generatedForLevel = level,
            sections = FinalExamSection.entries.map { FinalExamSectionState(it) }
        )

        fun fromJson(json: String): FinalExamState? = try {
            val obj = JSONObject(json)
            if (obj.optInt("version") != CURRENT_VERSION) {
                null
            } else {
                val array = obj.optJSONArray("sections")
                val parsed = if (array == null) emptyList() else (0 until array.length()).mapNotNull { i ->
                    array.optJSONObject(i)?.let(FinalExamSectionState::fromJsonObject)
                }
                // Any section missing from storage is restored as empty
                // rather than dropped, so a state written by an older
                // build that simply didn't have it yet still resumes.
                val sections = FinalExamSection.entries.map { s -> parsed.firstOrNull { it.section == s } ?: FinalExamSectionState(s) }
                FinalExamState(
                    examId = obj.optString("examId").takeIf { it.isNotBlank() } ?: "unknown",
                    version = obj.optInt("version"),
                    createdAtEpochMillis = obj.optLong("createdAt", System.currentTimeMillis()),
                    generatedForLevel = CefrLevel.fromName(obj.optString("generatedForLevel")),
                    sections = sections,
                    completed = obj.optBoolean("completed")
                )
            }
        } catch (e: Exception) {
            null
        }
    }
}
