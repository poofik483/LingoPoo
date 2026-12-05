package com.linguacall.app.model

import org.json.JSONArray
import org.json.JSONObject

/**
 * One line of the Speaking section's transcript, kept for Results review
 * — previously Speaking was the only exam section with no answer review
 * at all, just a summary. [languageName] is the Whisper-detected language
 * for a user turn (see [SpeechLanguageDetection]; always null for the
 * tutor's own turns) so a reviewer can see exactly which turns were
 * off-target, not just an aggregate percentage.
 */
data class SpeakingTranscriptTurn(val isUser: Boolean, val text: String, val languageName: String?) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("isUser", isUser)
        put("text", text)
        put("languageName", languageName ?: JSONObject.NULL)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): SpeakingTranscriptTurn = SpeakingTranscriptTurn(
            isUser = obj.optBoolean("isUser"),
            text = obj.optString("text"),
            languageName = if (obj.isNull("languageName")) null else obj.optString("languageName").takeIf { it.isNotBlank() }
        )
    }
}

/**
 * The comprehensive, IELTS-inspired counterpart to [ExerciseSet]/Practice —
 * see `ExamActivity`'s class doc for the full flow. Unlike Practice
 * (repeatable, per-skill, small, teaching-feedback-first), an [ExamSet] is
 * generated once per attempt, covers Reading+language-use, Listening and
 * Writing in one go (each its own [PracticeAiClient.requestExercises] call
 * — never one giant request, see `ExamActivity.generateExamSet`), and the
 * fourth section (Speaking) isn't exercises at all: it reuses the existing
 * call flow (`CallActivity`), not represented here.
 *
 * Deliberately reuses [Exercise] rather than inventing exam-specific
 * types — an exam reading passage IS an [Exercise.ReadingComprehension],
 * scored and rendered by the exact same `ExerciseAdapter` Practice already
 * uses; only the *quantity/difficulty* requested and the surrounding flow
 * differ.
 */
data class ExamSet(
    val readingAndLanguageUse: List<Exercise>,
    val listening: List<Exercise.ListeningTask>,
    val writing: List<Exercise.WritingTask>,
    val generatedForLevel: CefrLevel,
    val createdAtEpochMillis: Long
) {
    fun toJson(): String = JSONObject().apply {
        put("readingAndLanguageUse", JSONArray(readingAndLanguageUse.map { it.toJsonObject() }))
        put("listening", JSONArray(listening.map { it.toJsonObject() }))
        put("writing", JSONArray(writing.map { it.toJsonObject() }))
        put("generatedForLevel", generatedForLevel.name)
        put("createdAtEpochMillis", createdAtEpochMillis)
    }.toString()

    companion object {
        fun fromJson(json: String): ExamSet? {
            return try {
                val obj = JSONObject(json)
                fun JSONArray?.exercises(prefix: String): List<Exercise> {
                    if (this == null) return emptyList()
                    return (0 until length()).mapIndexedNotNull { i, _ -> optJSONObject(i)?.toExercise("${prefix}_$i") }
                }
                val reading = obj.optJSONArray("readingAndLanguageUse").exercises("exam_rlu")
                val listening = obj.optJSONArray("listening").exercises("exam_listen").filterIsInstance<Exercise.ListeningTask>()
                val writing = obj.optJSONArray("writing").exercises("exam_write").filterIsInstance<Exercise.WritingTask>()
                if (reading.isEmpty() && listening.isEmpty() && writing.isEmpty()) {
                    null
                } else {
                    ExamSet(
                        reading, listening, writing,
                        CefrLevel.fromName(obj.optString("generatedForLevel")),
                        obj.optLong("createdAtEpochMillis", System.currentTimeMillis())
                    )
                }
            } catch (e: Exception) {
                null
            }
        }
    }
}

/**
 * One section's objective score, e.g. "Reading" 7/9 correct —
 * [ExamResult.sectionScores]. Writing/Speaking aren't objectively scored
 * (see [Exercise.WritingTask]'s own doc, and the CEFR estimate already
 * covers speaking) so they're omitted rather than faked. [label] is
 * already resolved to a display string at creation time (not a
 * `@StringRes` id) — a persisted resource id could point at nothing after
 * an app update, a persisted string can't.
 */
data class ExamSectionScore(val label: String, val correct: Int, val total: Int)

/**
 * One Writing task's AI-graded review — see the "writing assessment is
 * not actually evaluating the user's writing" fix: previously a
 * [Exercise.WritingTask] was only checked for word count, never for
 * whether it actually answered the prompt, so pasting random unrelated
 * words still "passed". [score] (0-100) and [problems]/[explanation] come
 * from [com.linguacall.app.data.network.PracticeAiClient.requestWritingEvaluation],
 * which is explicitly told to grade the SUBMITTED TEXT, not the topic in
 * general — a blank/near-blank or off-topic response scores low
 * regardless of whether the few words it does contain are grammatical.
 * [sampleAnswer] is kept separately and must always be shown clearly
 * labeled as a reference, never as if it were what the learner wrote.
 */
data class WritingReview(
    val exerciseId: String,
    val prompt: String,
    val userAnswer: String,
    val score: Int,
    val onTopic: Boolean,
    val problems: List<String>,
    val explanation: String,
    val sampleAnswer: String?,
    val taskType: WritingTaskType = WritingTaskType.TASK2_ESSAY
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("exerciseId", exerciseId)
        put("prompt", prompt)
        put("userAnswer", userAnswer)
        put("score", score)
        put("onTopic", onTopic)
        put("problems", JSONArray(problems))
        put("explanation", explanation)
        put("sampleAnswer", sampleAnswer ?: JSONObject.NULL)
        put("taskType", taskType.name)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): WritingReview? {
            val exerciseId = obj.optString("exerciseId").takeIf { it.isNotBlank() } ?: return null
            val problemsArray = obj.optJSONArray("problems")
            val problems = if (problemsArray == null) emptyList() else (0 until problemsArray.length()).mapNotNull {
                if (problemsArray.isNull(it)) null else problemsArray.optString(it).takeIf { s -> s.isNotBlank() }
            }
            return WritingReview(
                exerciseId = exerciseId,
                prompt = obj.optString("prompt"),
                userAnswer = obj.optString("userAnswer"),
                score = obj.optInt("score").coerceIn(0, 100),
                onTopic = obj.optBoolean("onTopic", true),
                problems = problems,
                explanation = obj.optString("explanation"),
                sampleAnswer = if (obj.isNull("sampleAnswer")) null else obj.optString("sampleAnswer").takeIf { it.isNotBlank() },
                taskType = when (obj.optString("taskType").trim().uppercase()) {
                    "TASK1_DATA_DESCRIPTION" -> WritingTaskType.TASK1_DATA_DESCRIPTION
                    else -> WritingTaskType.TASK2_ESSAY
                }
            )
        }
    }
}

/**
 * The finished exam's overall outcome — CEFR estimate, IELTS-style score,
 * per-section performance and strengths/weaknesses, always clearly an AI
 * estimate (see [summary]'s wording requirement in `ExamActivity`), never
 * an official score. [level] and [ieltsEquivalent] are always derived from
 * the SAME blended computation ([ExamActivity.buildExamResult] — no
 * separate/independent math for the two, so they can never disagree with
 * each other), and this exact object is what's written into
 * [com.linguacall.app.data.SettingsRepository.currentCefrEstimate] as well
 * as appended to [com.linguacall.app.data.SettingsRepository.examResults]
 * — one source of truth for both the Results list and Settings/Home's
 * "Current estimated level", never two independently-updated copies.
 *
 * [examSet] and [attempts] are the frozen questions and per-question
 * correctness from this specific attempt — kept so the Results screen can
 * show "review the correct answers" for an exam taken long ago, not just
 * its final numbers.
 */
data class ExamResult(
    val level: CefrLevel,
    val ieltsEquivalent: Double?,
    val summary: String,
    val strengths: List<String>,
    val weaknesses: List<String>,
    val sectionScores: List<ExamSectionScore>,
    val examSet: ExamSet,
    val attempts: List<ExerciseAttempt>,
    val completedAtEpochMillis: Long,
    val writingReviews: List<WritingReview> = emptyList(),
    /** How much of the Speaking section (character-length weighted) wasn't in the target language — see `SettingsRepository.lastSpeakingLanguageBreakdown`'s doc. Null when Speaking didn't produce a fresh result for this attempt. */
    val speakingLanguageBreakdown: Map<String, Double>? = null,
    /** The Speaking section's full transcript, for Results review — see [SpeakingTranscriptTurn]'s doc. Null when Speaking didn't produce a fresh result for this attempt. */
    val speakingTranscript: List<SpeakingTranscriptTurn>? = null,
    /**
     * Which assessment produced this result — see [AssessmentMode]. Both
     * the Exam and the Final Exam write into the same
     * [com.linguacall.app.data.SettingsRepository.examResults] list on
     * purpose (one history, one review screen, one "current level"), so
     * this is what lets the Results screen still label them honestly:
     * a Final Exam's estimate rests on far more evidence than an Exam's
     * and shouldn't be presented as the same kind of number. Defaults to
     * [AssessmentMode.EXAM] so results stored before this existed read
     * back as what they actually were.
     */
    val mode: AssessmentMode = AssessmentMode.EXAM
) {
    fun toJson(): String = JSONObject().apply {
        put("level", level.name)
        put("ielts", ieltsEquivalent ?: JSONObject.NULL)
        put("summary", summary)
        put("strengths", JSONArray(strengths))
        put("weaknesses", JSONArray(weaknesses))
        put(
            "sectionScores",
            JSONArray(
                sectionScores.map { s ->
                    JSONObject().apply {
                        put("label", s.label)
                        put("correct", s.correct)
                        put("total", s.total)
                    }
                }
            )
        )
        put("examSet", examSet.toJson())
        put("attempts", ExerciseAttempt.listToJson(attempts))
        put("writingReviews", JSONArray(writingReviews.map { it.toJsonObject() }))
        put(
            "speakingLanguageBreakdown",
            speakingLanguageBreakdown?.let { breakdown ->
                JSONObject().apply { breakdown.forEach { (name, fraction) -> put(name, fraction) } }
            } ?: JSONObject.NULL
        )
        put(
            "speakingTranscript",
            speakingTranscript?.let { turns -> JSONArray(turns.map { it.toJsonObject() }) } ?: JSONObject.NULL
        )
        put("completedAtEpochMillis", completedAtEpochMillis)
        put("mode", mode.name)
    }.toString()

    companion object {
        fun fromJson(json: String): ExamResult? = try {
            val obj = JSONObject(json)
            val scoresArray = obj.optJSONArray("sectionScores")
            val scores = if (scoresArray == null) emptyList() else (0 until scoresArray.length()).mapNotNull { i ->
                val s = scoresArray.optJSONObject(i) ?: return@mapNotNull null
                ExamSectionScore(s.optString("label"), s.optInt("correct"), s.optInt("total"))
            }
            fun JSONArray?.strings(): List<String> {
                if (this == null) return emptyList()
                return (0 until length()).mapNotNull { if (isNull(it)) null else optString(it).takeIf { s -> s.isNotBlank() } }
            }
            val examSet = ExamSet.fromJson(obj.optString("examSet")) ?: return null
            val attempts = ExerciseAttempt.listFromJson(obj.optString("attempts"))
            val writingReviewsArray = obj.optJSONArray("writingReviews")
            val writingReviews = if (writingReviewsArray == null) emptyList() else (0 until writingReviewsArray.length()).mapNotNull { i ->
                writingReviewsArray.optJSONObject(i)?.let(WritingReview::fromJsonObject)
            }
            ExamResult(
                level = CefrLevel.fromName(obj.optString("level")),
                ieltsEquivalent = if (obj.isNull("ielts")) null else obj.optDouble("ielts").takeUnless { it.isNaN() },
                summary = obj.optString("summary"),
                strengths = obj.optJSONArray("strengths").strings(),
                weaknesses = obj.optJSONArray("weaknesses").strings(),
                sectionScores = scores,
                examSet = examSet,
                attempts = attempts,
                writingReviews = writingReviews,
                speakingLanguageBreakdown = if (obj.isNull("speakingLanguageBreakdown")) {
                    null
                } else {
                    val breakdownObj = obj.optJSONObject("speakingLanguageBreakdown")
                    breakdownObj?.keys()?.asSequence()?.associateWith { breakdownObj.getDouble(it) }
                },
                speakingTranscript = if (obj.isNull("speakingTranscript")) {
                    null
                } else {
                    val array = obj.optJSONArray("speakingTranscript")
                    array?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(SpeakingTranscriptTurn::fromJsonObject) } }
                },
                completedAtEpochMillis = obj.optLong("completedAtEpochMillis", System.currentTimeMillis()),
                mode = AssessmentMode.fromName(obj.optString("mode"))
            )
        } catch (e: Exception) {
            null
        }
    }
}

/** Which screen of `ExamActivity`'s linear flow is showing — see its class doc. */
enum class ExamStage {
    INTRO, GENERATING, READING, GENERATING_LISTENING, LISTENING, GENERATING_WRITING, WRITING, EVALUATING_WRITING, SPEAKING_INTRO, WAITING_FOR_SPEAKING_RESULT, RESULT
}
