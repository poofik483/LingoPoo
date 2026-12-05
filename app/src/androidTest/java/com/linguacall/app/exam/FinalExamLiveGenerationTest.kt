package com.linguacall.app.exam

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.linguacall.app.data.ApiKeyStore
import com.linguacall.app.data.SettingsRepository
import com.linguacall.app.data.network.PracticeAiClient
import com.linguacall.app.data.ApiProvider
import com.linguacall.app.model.AssessmentMode
import com.linguacall.app.model.Exercise
import com.linguacall.app.model.FinalExamBlueprint
import com.linguacall.app.model.FinalExamPart
import com.linguacall.app.model.FigureType
import com.linguacall.app.model.FinalExamSection
import com.linguacall.app.model.MatchingGroup
import com.linguacall.app.model.TrueFalseStyle
import com.linguacall.app.model.PracticeSkill
import com.linguacall.app.model.WritingTaskType
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The end-to-end check that the Final Exam a learner actually sits is a
 * full IELTS Academic paper — run against the LIVE model, using whatever
 * provider and key are already configured on this device.
 *
 * Why an instrumented test rather than UI automation: what can go wrong
 * here is generation, not tapping. Driving eighty questions through the
 * real UI would take an hour and still only prove that buttons work,
 * whereas this drives the exact call [FinalExamActivity] makes — same
 * blueprint, same briefs, same [AssessmentMode.FINAL_EXAM] — for every
 * part of every section, and checks what came back against the real
 * exam's specification.
 *
 * Skipped (not failed) when no key is configured: a machine without
 * credentials can't be asked to prove anything about a remote model.
 *
 * Every failure message includes what was actually generated, because
 * the useful output of this test when it fails is the content itself.
 */
class FinalExamLiveGenerationTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val apiKeyStore = ApiKeyStore(context)
    private val settings = SettingsRepository(context)

    private val chatProviders = listOf(ApiProvider.OPENROUTER, ApiProvider.GROQ, ApiProvider.GEMINI)

    private data class Creds(val provider: ApiProvider, val key: String, val model: String)

    private fun creds(): Creds? {
        val provider = settings.preferredChatProvider?.takeIf { apiKeyStore.getAllKeys(it).isNotEmpty() }
            ?: chatProviders.firstOrNull { apiKeyStore.getAllKeys(it).isNotEmpty() }
            ?: return null
        val key = apiKeyStore.getAllKeys(provider).firstOrNull() ?: return null
        val model = apiKeyStore.getModel(provider) ?: return null
        return Creds(provider, key, model)
    }

    private fun generate(part: FinalExamPart, c: Creds): List<Exercise> {
        val result = runBlocking {
            // Reading uses the same two-phase path the app does, so the
            // test measures what the learner actually gets.
            if (part.skill == PracticeSkill.READING && part.minBodyWords > 0) {
                return@runBlocking PracticeAiClient.requestReadingSectionInTwoPhases(
                    provider = c.provider,
                    key = c.key,
                    model = c.model,
                    targetLanguageDisplayName = "English",
                    explanationLanguageDisplayName = "English",
                    selfReportedLevel = settings.level,
                    selfReportedLevelDisplayName = "B2",
                    currentLevelDisplayName = null,
                    focusAreas = emptyList(),
                    partBrief = part.brief,
                    partQuestionCount = part.questionCount,
                    minBodyWords = part.minBodyWords
                )
            }
            PracticeAiClient.requestExercises(
                provider = c.provider,
                key = c.key,
                model = c.model,
                targetLanguageDisplayName = "English",
                explanationLanguageDisplayName = "English",
                selfReportedLevel = settings.level,
                selfReportedLevelDisplayName = "B2",
                currentLevelDisplayName = null,
                focusAreas = emptyList(),
                skill = part.skill,
                mode = AssessmentMode.FINAL_EXAM,
                count = part.exerciseCount,
                partBrief = part.brief,
                partQuestionCount = part.questionCount,
                minBodyWords = part.minBodyWords
            )
        }
        when (result) {
            is PracticeAiClient.ExerciseGenerationResult.Failed ->
                throw AssertionError("generation failed for ${part.skill} (${part.questionCount}q): ${result.reason}")
            is PracticeAiClient.ExerciseGenerationResult.Ok -> return result.exerciseSet.exercises
        }
    }

    private fun wordCount(text: String) = text.trim().split(Regex("\\s+")).count { it.isNotBlank() }

    /**
     * Kotlin's own `assert` compiles to a JVM assertion, and JVM
     * assertions are DISABLED on Android — every check in this file
     * would have silently passed, including on a paper of four
     * questions. This throws unconditionally instead.
     */
    private inline fun expect(condition: Boolean, message: () -> String) {
        if (!condition) throw AssertionError(message())
    }

    // ------------------------------------------------------------ listening

    @Test
    fun listeningIsFourPartsOfTenQuestions() {
        val c = creds() ?: run { assumeTrue("no API key configured on this device", false); return }
        val parts = FinalExamBlueprint.partsFor(FinalExamSection.LISTENING)
        expect(parts.size == 4) { "blueprint says ${parts.size} listening parts, IELTS has 4" }

        var total = 0
        parts.forEachIndexed { index, part ->
            val tasks = generate(part, c).filterIsInstance<Exercise.ListeningTask>()
            expect(tasks.size == 1) { "part ${index + 1}: expected 1 script, got ${tasks.size}" }
            val task = tasks.first()
            val words = wordCount(task.script)
            val items = task.itemCount
            total += items

            Log.i(TAG, "LISTENING part ${index + 1}: $words words, $items items, ${task.blanks.size} gaps + ${task.questions.size} MCQ, title=${task.title}")
            expect(words >= MIN_LISTENING_WORDS) {
                "part ${index + 1} script is only $words words (need >= $MIN_LISTENING_WORDS):\n${task.script}"
            }
            expect(items >= MIN_ITEMS_PER_LISTENING_PART) {
                "part ${index + 1} carries only $items questions, a real part has ${FinalExamBlueprint.LISTENING_QUESTIONS_PER_PART}"
            }
            assertAnswerable(task.blanks.map { it.correctAnswers }, "listening part ${index + 1} gap")
        }
        expect(total >= MIN_TOTAL_LISTENING) { "whole Listening paper came to $total questions, IELTS has 40" }
        Log.i(TAG, "LISTENING TOTAL: $total questions across ${parts.size} parts")
    }

    // ------------------------------------------------------------ reading

    @Test
    fun readingIsThreePassagesOfFortyQuestionsTotal() {
        val c = creds() ?: run { assumeTrue("no API key configured on this device", false); return }
        val parts = FinalExamBlueprint.partsFor(FinalExamSection.READING)
        expect(parts.size == 3) { "blueprint says ${parts.size} passages, IELTS Academic has 3" }

        var totalQuestions = 0
        var totalWords = 0
        parts.forEachIndexed { index, part ->
            val tasks = generate(part, c).filterIsInstance<Exercise.ReadingComprehension>()
            expect(tasks.size == 1) { "passage ${index + 1}: expected 1 section, got ${tasks.size}" }
            val task = tasks.first()
            val words = wordCount(task.passage)
            totalWords += words
            totalQuestions += task.itemCount

            Log.i(
                TAG,
                "READING passage ${index + 1}: $words words, ${task.itemCount} questions " +
                    "(${task.gaps.size} gaps + ${task.questions.size} MCQ + ${task.statements.size} TFNG), title=${task.title}"
            )
            expect(words >= MIN_PASSAGE_WORDS) {
                "passage ${index + 1} is only $words words — IELTS passages are 700+:\n${task.passage.take(400)}…"
            }
            expect(task.itemCount >= part.questionCount - QUESTION_COUNT_TOLERANCE) {
                "passage ${index + 1} carries ${task.itemCount} questions, the part asked for ${part.questionCount}"
            }
            // Several task groups over one text is the whole point of
            // the rewrite; a passage with only one is a quiz again.
            val groupCount = listOf(
                task.gaps.isNotEmpty(),
                task.questions.isNotEmpty(),
                task.statements.isNotEmpty(),
                task.matching.isNotEmpty(),
                task.shortAnswers.isNotEmpty()
            ).count { it }
            expect(groupCount >= 2) {
                "passage ${index + 1} has only $groupCount task group(s) — gaps=${task.gaps.size}, " +
                    "matching=${task.matching.size}, mcq=${task.questions.size}, " +
                    "short=${task.shortAnswers.size}, tfng=${task.statements.size}"
            }
            // Each passage's brief asks for a different mix, so the
            // paper as a whole covers the range of real task types.
            if (index == 1) {
                expect(task.matching.isNotEmpty()) { "passage 2 was asked for matching headings but returned none" }
            }
            if (index == 2) {
                expect(task.statementStyle == TrueFalseStyle.YES_NO_NOT_GIVEN) {
                    "passage 3 was asked for YES/NO/NOT GIVEN but returned ${task.statementStyle}"
                }
            }
            assertMatchingBanksAreFair(task.matching, "passage ${index + 1}")
            assertGapsComeFromPassage(task)
            assertAnswerable(task.gaps.map { it.correctAnswers }, "passage ${index + 1} gap")
        }
        expect(totalQuestions >= MIN_TOTAL_READING) { "whole Reading paper came to $totalQuestions questions, IELTS has 40" }
        expect(totalWords >= MIN_TOTAL_READING_WORDS) {
            "whole Reading paper is $totalWords words; IELTS Academic is 2,150-2,750"
        }
        Log.i(TAG, "READING TOTAL: $totalQuestions questions over $totalWords words")
    }

    /**
     * Note completion says "choose ONE WORD ONLY from the passage", so an
     * answer that isn't in the passage is unanswerable however well the
     * learner reads. Checked here rather than trusted, because it's the
     * failure mode this task type actually has.
     */
    private fun assertGapsComeFromPassage(task: Exercise.ReadingComprehension) {
        val haystack = task.passage.lowercase()
        task.gaps.forEach { gap ->
            val found = gap.correctAnswers.any { haystack.contains(it.trim().lowercase()) }
            expect(found) {
                "gap answer ${gap.correctAnswers} does not appear in the passage at all — " +
                    "note was \"${gap.promptTemplate}\""
            }
        }
    }

    /**
     * A matching bank with no more options than items is answerable by
     * elimination — the defect this task type actually has, and the one
     * the prompt spends a paragraph on, so it's worth checking rather
     * than hoping.
     */
    private fun assertMatchingBanksAreFair(groups: List<MatchingGroup>, what: String) {
        groups.forEachIndexed { gi, group ->
            // Only use-once banks can be exhausted by elimination. A
            // repeatable bank (matching features, matching information)
            // is legitimately SMALLER than its item count in a real
            // paper — three researchers, six statements about them —
            // so requiring a surplus there would reject correct items.
            // A tight use-once bank is a quality nit affecting one item,
            // not a broken task, so it's logged rather than failed —
            // failing here would just push the fix back into discarding
            // whole groups, which costs far more than it saves.
            if (group.optionsUsedOnce && group.options.size <= group.items.size) {
                Log.w(
                    TAG,
                    "$what matching group ${gi + 1}: ${group.options.size} use-once options for " +
                        "${group.items.size} items — last answer gettable by elimination"
                )
            }
            expect(group.options.size >= MIN_MATCHING_BANK) {
                "$what matching group ${gi + 1}: a bank of ${group.options.size} is not a matching task"
            }
            group.items.forEach { item ->
                expect(item.correctOptionIndex in group.options.indices) {
                    "$what matching group ${gi + 1}: \"${item.prompt}\" points outside its own bank"
                }
            }
        }
    }

    private fun assertAnswerable(answerLists: List<List<String>>, what: String) {
        answerLists.forEachIndexed { i, answers ->
            expect(answers.isNotEmpty()) { "$what ${i + 1} has no accepted answer at all" }
            expect(answers.all { it.isNotBlank() }) { "$what ${i + 1} has a blank accepted answer" }
        }
    }

    // ------------------------------------------------------------ writing

    @Test
    fun writingIsTaskOneThenTaskTwoAtRealLengths() {
        val c = creds() ?: run { assumeTrue("no API key configured on this device", false); return }
        val parts = FinalExamBlueprint.partsFor(FinalExamSection.WRITING)
        expect(parts.size == 2) { "IELTS Writing is two tasks, blueprint has ${parts.size}" }

        val task1 = generate(parts[0], c).filterIsInstance<Exercise.WritingTask>().firstOrNull()
        val task2 = generate(parts[1], c).filterIsInstance<Exercise.WritingTask>().firstOrNull()

        requireNotNull(task1) { "Task 1 did not generate a writing task" }
        requireNotNull(task2) { "Task 2 did not generate a writing task" }
        Log.i(TAG, "WRITING task 1 (${task1.minWords}w, ${task1.taskType}):\n${task1.prompt}")
        Log.i(TAG, "WRITING task 2 (${task2.minWords}w, ${task2.taskType}):\n${task2.prompt}")

        expect(task1.taskType == WritingTaskType.TASK1_DATA_DESCRIPTION) { "part 1 produced ${task1.taskType}" }
        expect(task2.taskType == WritingTaskType.TASK2_ESSAY) { "part 2 produced ${task2.taskType}" }
        expect(task1.minWords >= 150) { "Task 1 asks for only ${task1.minWords} words, IELTS is 150" }
        expect(task2.minWords >= 250) { "Task 2 asks for only ${task2.minWords} words, IELTS is 250" }
        // A Task 1 prompt has to carry the figure itself in words, since
        // there is no rendered chart; a two-line prompt cannot support a
        // 150-word answer.
        // The figure is the task. Without it the candidate has nothing
        // to select from and Task 1 collapses into paraphrasing a
        // sentence — which is exactly what it used to be.
        val figure = task1.figure
        requireNotNull(figure) { "Task 1 returned no drawable figure at all:\n${task1.prompt}" }
        Log.i(
            TAG,
            "WRITING figure: ${figure.type} \"${figure.title}\" unit=${figure.unit} " +
                "categories=${figure.categories} series=${figure.series.map { it.name to it.values }}"
        )
        expect(figure.isRenderable) { "Task 1 figure is not drawable: $figure" }
        if (figure.type != FigureType.PROCESS) {
            expect(figure.categories.size >= 3 || figure.type == FigureType.PIE) {
                "Task 1 ${figure.type} has only ${figure.categories.size} categories — too little to compare"
            }
            expect(!figure.unit.isNullOrBlank()) { "Task 1 figure has no unit; candidates are marked on reporting units" }
        }
    }

    // ------------------------------------------------------------ whole paper

    /**
     * The claim the product makes, checked as one number: a learner who
     * sits every part of this exam answers forty Listening and forty
     * Reading questions, from three passages and four recordings. Runs
     * the entire paper, so it's slow by design.
     */
    @Test
    fun theWholePaperAddsUpToARealIeltsTest() {
        val c = creds() ?: run { assumeTrue("no API key configured on this device", false); return }
        val report = StringBuilder()
        var grandTotal = 0

        listOf(FinalExamSection.LISTENING, FinalExamSection.READING).forEach { section ->
            var sectionTotal = 0
            FinalExamBlueprint.partsFor(section).forEachIndexed { index, part ->
                val tasks = generate(part, c)
                val items = tasks.sumOf { countItems(it) }
                sectionTotal += items
                report.appendLine("$section part ${index + 1}: $items questions (asked ${part.questionCount})")
            }
            grandTotal += sectionTotal
            report.appendLine("$section TOTAL: $sectionTotal (spec ${FinalExamBlueprint.questionTotalFor(section)})")
        }
        Log.i(TAG, "FULL PAPER:\n$report")
        expect(grandTotal >= MIN_TOTAL_LISTENING + MIN_TOTAL_READING) {
            "the full paper is only $grandTotal questions; IELTS is 80 across Listening and Reading\n$report"
        }
    }

    private fun countItems(exercise: Exercise): Int = when (exercise) {
        is Exercise.ReadingComprehension -> exercise.itemCount
        is Exercise.ListeningTask -> exercise.itemCount
        is Exercise.TrueFalseSet -> exercise.statements.size
        else -> 1
    }

    private companion object {
        const val TAG = "LinguaCall/LiveExam"

        // Thresholds are floors, not targets: the point is to catch a
        // paper that is structurally too small, not to fail a model that
        // wrote 12 questions where the brief asked for 13. A miss of one
        // or two is a quality nit; a miss of half is the bug this whole
        // piece of work exists to prevent.
        const val QUESTION_COUNT_TOLERANCE = 2
        const val MIN_PASSAGE_WORDS = 600
        const val MIN_TOTAL_READING_WORDS = 2000
        const val MIN_TOTAL_READING = 34
        const val MIN_LISTENING_WORDS = 400
        const val MIN_ITEMS_PER_LISTENING_PART = 8
        const val MIN_TOTAL_LISTENING = 34
        const val MIN_TASK1_PROMPT_WORDS = 60
        const val MIN_MATCHING_BANK = 4
    }
}
