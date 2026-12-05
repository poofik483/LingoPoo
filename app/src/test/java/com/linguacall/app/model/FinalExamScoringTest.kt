package com.linguacall.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the Final Exam's own scoring guarantees — the ones that are
 * specifically promised to the learner and would be invisible if broken:
 * that every section's score survives into the result, that a section
 * with no evidence yet contributes nothing rather than a zero, and that a
 * single catastrophic core skill can't be averaged away by four good
 * ones.
 *
 * Deliberately no JSON round-trip tests here: `org.json` is only a stub
 * in local unit tests, so [FinalExamState.toJson]/[FinalExamState.fromJson]
 * can't run off-device. What's tested is the part that decides the
 * learner's level.
 */
class FinalExamScoringTest {

    private fun stateWith(vararg sections: FinalExamSectionState) = FinalExamState(
        examId = "test",
        createdAtEpochMillis = 0L,
        generatedForLevel = CefrLevel.B1,
        sections = FinalExamSection.entries.map { s -> sections.firstOrNull { it.section == s } ?: FinalExamSectionState(s) }
    )

    private fun completed(section: FinalExamSection, correct: Int, total: Int): FinalExamSectionState {
        val score = ExamSectionScore(section.name, correct, total)
        return FinalExamSectionState(
            section = section,
            status = FinalExamSectionStatus.COMPLETED,
            score = score,
            ieltsSignal = FinalExamScoring.signalFor(section, score, null, null)
        )
    }

    @Test
    fun `speaking takes its band from the AI estimate, every other section from accuracy`() {
        assertEquals(7.0, FinalExamScoring.signalFor(FinalExamSection.SPEAKING, null, 7.0, CefrLevel.A1))
        // No band given, only a level — falls back to that level's midpoint rather than inventing precision.
        assertEquals(
            ExamScoring.ieltsMidpointForLevel(CefrLevel.B2),
            FinalExamScoring.signalFor(FinalExamSection.SPEAKING, null, null, CefrLevel.B2)
        )
        assertEquals(
            ExamScoring.ieltsForAccuracy(0.5),
            FinalExamScoring.signalFor(FinalExamSection.READING, ExamSectionScore("Reading", 5, 10), null, null)
        )
    }

    @Test
    fun `a section with nothing scored contributes no signal at all`() {
        // The distinction that matters: "not attempted" must not read as
        // "scored zero", or an unfinished exam would look like a failed one.
        assertNull(FinalExamScoring.signalFor(FinalExamSection.READING, null, null, null))
        assertNull(FinalExamScoring.signalFor(FinalExamSection.LISTENING, ExamSectionScore("Listening", 0, 0), null, null))
    }

    @Test
    fun `one very weak core skill drags the final level down, it is not averaged away`() {
        val state = stateWith(
            completed(FinalExamSection.READING, 38, 40),
            completed(FinalExamSection.WRITING, 85, 100),
            FinalExamSectionState(
                FinalExamSection.SPEAKING,
                status = FinalExamSectionStatus.COMPLETED,
                ieltsSignal = 7.0
            ),
            // Cannot follow spoken language at all.
            completed(FinalExamSection.LISTENING, 0, 40)
        )
        val strongOnly = ExamScoring.blendIelts(listOf(8.5, 7.5, 7.0))!!
        val withWeakListening = FinalExamScoring.blendedIelts(state, CefrLevel.B1)

        assertTrue(
            "a 0% Listening section must pull the result well below the other four ($withWeakListening vs $strongOnly)",
            withWeakListening < strongOnly - 1.0
        )
        assertTrue(
            "expected below C1 when one core skill is at zero, got $withWeakListening",
            ExamScoring.levelForIelts(withWeakListening).ordinal < CefrLevel.C1.ordinal
        )
    }

    @Test
    fun `the result keeps every section score and is derived from one number`() {
        val state = stateWith(
            completed(FinalExamSection.READING, 24, 40),
            completed(FinalExamSection.LISTENING, 18, 40),
            completed(FinalExamSection.WRITING, 60, 100),
            FinalExamSectionState(
                FinalExamSection.SPEAKING,
                status = FinalExamSectionStatus.COMPLETED,
                ieltsSignal = 5.5,
                speakingStrengths = listOf("fluency"),
                speakingWeaknesses = listOf("articles")
            )
        )
        val result = FinalExamScoring.buildResult(state, summary = "s", fallbackLevel = CefrLevel.B1)

        // Listening, Reading and Writing — Speaking has no X/N score of
        // its own, which is why it isn't in this list.
        assertEquals(3, result.sectionScores.size)
        assertEquals(AssessmentMode.FINAL_EXAM, result.mode)
        assertNotNull(result.ieltsEquivalent)
        // The level shown must be the one that number maps to — never an
        // independently computed second opinion.
        assertEquals(ExamScoring.levelForIelts(result.ieltsEquivalent!!), result.level)
        assertTrue("a section below 60% must be named as a weakness", result.weaknesses.contains(FinalExamSection.LISTENING.name))
        assertTrue(result.weaknesses.contains("articles"))
    }

    @Test
    fun `resume always points at the first unfinished section and never at a finished one`() {
        val state = stateWith(
            completed(FinalExamSection.LISTENING, 25, 40),
            completed(FinalExamSection.READING, 22, 40)
        )
        assertEquals(FinalExamSection.WRITING, state.nextIncompleteSection())
        assertEquals(2, state.completedSectionCount)
        assertTrue(!state.allSectionsCompleted)

        // Replacing one section must leave the finished ones byte-identical.
        val updated = state.withSection(state.section(FinalExamSection.WRITING).copy(status = FinalExamSectionStatus.IN_PROGRESS))
        assertEquals(state.section(FinalExamSection.READING), updated.section(FinalExamSection.READING))
        assertEquals(FinalExamSection.WRITING, updated.nextIncompleteSection())
    }

    // ------------------------------------------------------------ structure

    @Test
    fun `the blueprint is a full IELTS Academic paper, not a quiz`() {
        // The whole point of the rewrite: these numbers ARE the exam.
        assertEquals(4, FinalExamBlueprint.partsFor(FinalExamSection.LISTENING).size)
        assertEquals(40, FinalExamBlueprint.questionTotalFor(FinalExamSection.LISTENING))
        assertEquals(3, FinalExamBlueprint.partsFor(FinalExamSection.READING).size)
        assertEquals(40, FinalExamBlueprint.questionTotalFor(FinalExamSection.READING))
        assertEquals(2, FinalExamBlueprint.partsFor(FinalExamSection.WRITING).size)
        // Four sections, and none of them a "Language Use" paper IELTS
        // does not have.
        assertEquals(4, FinalExamSection.entries.size)

        // Question numbering runs continuously across a section's parts.
        assertEquals(1, FinalExamBlueprint.firstQuestionNumberFor(FinalExamSection.LISTENING, 0))
        assertEquals(11, FinalExamBlueprint.firstQuestionNumberFor(FinalExamSection.LISTENING, 1))
        assertEquals(31, FinalExamBlueprint.firstQuestionNumberFor(FinalExamSection.LISTENING, 3))
        assertEquals(27, FinalExamBlueprint.firstQuestionNumberFor(FinalExamSection.READING, 2))
    }

    @Test
    fun `a completion gap that prints its own answer in brackets is repaired, not thrown away`() {
        // Seen live: the model borrowed word_form's "___ (word)" syntax
        // for note completion, and the self-answering check then binned
        // five of a passage's six gaps.
        val json = org.json.JSONObject(
            """
            {"type":"reading_comprehension","passage":"Stone masonry required intensive labor and slow curing.",
             "gaps":[{"promptTemplate":"stone masonry required intensive ___ (labor)","correctAnswers":["labor"]}]}
            """.trimIndent()
        )
        val exercise = json.toExercise("r1") as? Exercise.ReadingComprehension
        assertNotNull("the gap should survive, with the bracket stripped", exercise)
        assertEquals(1, exercise!!.gaps.size)
        assertEquals("stone masonry required intensive ___", exercise.gaps.first().promptTemplate)
        assertEquals(listOf("labor"), exercise.gaps.first().correctAnswers)
    }

    @Test
    fun `a gap whose answer is genuinely loose in the note is still rejected`() {
        // The repair must not become a way for real self-answering items
        // to slip through: here "labor" sits in the note's own prose,
        // not in a bracketed hint, so there is nothing to strip.
        val json = org.json.JSONObject(
            """
            {"type":"reading_comprehension","passage":"Stone masonry required intensive labor.",
             "gaps":[{"promptTemplate":"labor was intensive because ___","correctAnswers":["labor"]}],
             "statements":[{"statement":"Masonry was slow.","answer":"TRUE"}]}
            """.trimIndent()
        )
        val exercise = json.toExercise("r2") as? Exercise.ReadingComprehension
        assertNotNull(exercise)
        assertEquals("the self-answering gap must still go", 0, exercise!!.gaps.size)
    }

    @Test
    fun `YES and NO are accepted as answers on a Yes-No-Not Given task`() {
        // Seen live: a passage built entirely around YES/NO/NOT GIVEN
        // lost five of its six statements, because the parser only knew
        // TRUE/FALSE while the model — correctly — answered YES/NO.
        val json = org.json.JSONObject(
            """
            {"type":"reading_comprehension","passage":"The writer argues that meritocracy is a myth.",
             "statementStyle":"YES_NO_NOT_GIVEN",
             "statements":[{"statement":"The writer thinks merit explains success.","answer":"NO"},
                           {"statement":"The writer accepts that talent matters.","answer":"YES"},
                           {"statement":"The writer discusses tax policy.","answer":"NOT_GIVEN"}]}
            """.trimIndent()
        )
        val exercise = json.toExercise("r3") as? Exercise.ReadingComprehension
        assertNotNull(exercise)
        assertEquals(3, exercise!!.statements.size)
        assertEquals(TrueFalseStyle.YES_NO_NOT_GIVEN, exercise.statementStyle)
        assertEquals(TrueFalseAnswer.FALSE, exercise.statements[0].answer)
        assertEquals(TrueFalseAnswer.TRUE, exercise.statements[1].answer)
        assertEquals(TrueFalseAnswer.NOT_GIVEN, exercise.statements[2].answer)
    }

    @Test
    fun `a single matching group sent as an object instead of an array still parses`() {
        // Another live slip: with only one group the model wrote
        // "matching":{...} rather than "matching":[{...}].
        val json = org.json.JSONObject(
            """
            {"type":"reading_comprehension","passage":"Vance studied wings. Sterling modelled migration.",
             "matching":{"instruction":"Match each finding to the researcher.","optionsUsedOnce":false,
                         "options":["Vance","Sterling","Thorne","Rostova"],
                         "items":[{"prompt":"studied wing mechanics","correctOptionIndex":0}]}}
            """.trimIndent()
        )
        val exercise = json.toExercise("r4") as? Exercise.ReadingComprehension
        assertNotNull(exercise)
        assertEquals(1, exercise!!.matching.size)
        assertEquals(1, exercise.matching.first().items.size)
    }

    @Test
    fun `generating a later part never disturbs an earlier one`() {
        // The requirement this exists to protect: content already shown
        // to the learner is immutable. A part only ever appends.
        val passage1 = Exercise.ReadingComprehension("p1", null, "Passage one text", emptyList(), statements = emptyList())
        val passage2 = Exercise.ReadingComprehension("p2", null, "Passage two text", emptyList(), statements = emptyList())

        val afterPart1 = FinalExamSectionState(FinalExamSection.READING).withGeneratedPart(listOf(passage1))
        val afterPart2 = afterPart1.withGeneratedPart(listOf(passage2))

        assertEquals(listOf(passage1), afterPart2.tasksForPart(0))
        assertEquals(listOf(passage2), afterPart2.tasksForPart(1))
        assertEquals(2, afterPart2.generatedPartCount)
        // An ungenerated part is empty, not an error and not a guess.
        assertTrue(afterPart2.tasksForPart(2).isEmpty())
    }
}
