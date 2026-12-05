package com.linguacall.app.ui.exam

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.linguacall.app.ui.common.applyAccentThemeOverlay
import com.linguacall.app.ui.common.applyImeResize
import com.linguacall.app.ui.common.applySystemBarInsets
import com.linguacall.app.R
import com.linguacall.app.data.ApiKeyStore
import com.linguacall.app.data.ApiProvider
import com.linguacall.app.data.SettingsRepository
import com.linguacall.app.data.pool.TaskPool
import com.linguacall.app.data.network.AiHealthChecker
import com.linguacall.app.data.network.PracticeAiClient
import com.linguacall.app.model.AssessmentMode
import com.linguacall.app.model.CefrEstimate
import com.linguacall.app.model.CefrLevel
import com.linguacall.app.model.ExamResult
import com.linguacall.app.model.ExamScoring
import com.linguacall.app.model.ExamSectionScore
import com.linguacall.app.model.ExamSet
import com.linguacall.app.model.ExamStage
import com.linguacall.app.model.Exercise
import com.linguacall.app.model.ExerciseAttempt
import com.linguacall.app.model.PracticeSkill
import com.linguacall.app.model.SpeakingExamPlan
import com.linguacall.app.model.WritingReview
import com.linguacall.app.model.WritingTaskType
import com.linguacall.app.ui.call.CallActivity
import com.linguacall.app.ui.practice.ExerciseAdapter
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The comprehensive, IELTS-inspired counterpart to Practice — see
 * `ExamSet`'s class doc for what it's built from. A linear flow driven by
 * [stage] ([ExamStage]):
 *
 * INTRO -> GENERATING (three separate [PracticeAiClient.requestExercises]
 * calls, never one giant request — Reading, Language-use, Listening,
 * Writing) -> READING -> LISTENING -> WRITING -> SPEAKING_INTRO -> (hands
 * off to the existing [CallActivity] for a real spoken interview, exactly
 * like every other call) -> WAITING_FOR_SPEAKING_RESULT (polling for that
 * call's own background assessment to land, same mechanism
 * `PracticeFragment` already polls) -> RESULT.
 *
 * Reuses as much of Practice's machinery as possible rather than building
 * an exam-specific stack: the same [ExerciseAdapter] renders and scores
 * every section (Reading/Listening/Writing exercises ARE [Exercise]
 * instances, nothing exam-specific about their shape), and each section's
 * [ExerciseAdapter.checkAnswers] result is fed straight into
 * [SettingsRepository.recordExerciseAttempts] — the exact mechanism that
 * already biases future Practice generation towards missed skills, so an
 * exam attempt feeds Practice for free, no separate wiring needed.
 *
 * The final [ExamResult] blends the Speaking section's own [com.linguacall.app.model.CefrEstimate]
 * (the richest single signal — a real conversation, produced by
 * `CallActivity`'s already-existing assessment pipeline) with the
 * objective Reading/Listening accuracy, rather than a fourth AI call just
 * to re-derive what's already been assessed — see [buildExamResult].
 */
class ExamActivity : AppCompatActivity(R.layout.activity_exam) {

    private lateinit var settingsRepository: SettingsRepository
    private lateinit var apiKeyStore: ApiKeyStore
    private lateinit var exerciseAdapter: ExerciseAdapter

    private var stage: ExamStage = ExamStage.INTRO
    private var examSet: ExamSet? = null
    private var generationJob: Job? = null
    private var speakingPollJob: Job? = null
    private var speakingStartedAtMillis: Long = 0L

    private val sectionScores = mutableListOf<ExamSectionScore>()
    /** Every section's [ExerciseAttempt]s from this attempt, kept for [ExamResult.attempts] (Results review) in addition to the running [sectionScores] tally. */
    private val allAttempts = mutableListOf<ExerciseAttempt>()
    /** AI-graded review of each Writing task's actual submitted text — see [evaluateWriting]. */
    private val writingReviews = mutableListOf<WritingReview>()

    private val chatProviders = ApiProvider.CHAT_PROVIDERS
    private fun resolveAutoProvider(): ApiProvider? = chatProviders.firstOrNull { apiKeyStore.getAllKeys(it).isNotEmpty() }

    /** In-memory only — this exam attempt's own audio never needs to survive the Activity, unlike Practice's persisted cache. See [ExamListeningPlayer]. */
    private lateinit var listeningPlayer: ExamListeningPlayer

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        // Before super: this Activity passes its layout to the
        // AppCompatActivity constructor, so super.onCreate inflates it.
        applyAccentThemeOverlay()
        super.onCreate(savedInstanceState)
        settingsRepository = SettingsRepository(this)
        apiKeyStore = ApiKeyStore(this)
        listeningPlayer = ExamListeningPlayer(this, lifecycleScope, apiKeyStore, settingsRepository)
        exerciseAdapter = ExerciseAdapter(listeningPlayer)

        findViewById<RecyclerView>(R.id.examRecyclerView).apply {
            layoutManager = LinearLayoutManager(this@ExamActivity)
            adapter = exerciseAdapter
        }

        // Writing/Listening sections take typed answers, so the screen has
        // to make room for the keyboard itself — see applyImeResize.
        applySystemBarInsets(findViewById(R.id.examRoot))
        applyImeResize()

        findViewById<View>(R.id.examCloseButton).setOnClickListener { confirmExitIfNeeded() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = confirmExitIfNeeded()
        })

        findViewById<Chip>(R.id.examIntroStartChip).setOnClickListener { checkKeysThen { generateReadingSection() } }
        findViewById<Chip>(R.id.examNextChip).setOnClickListener { advanceFromCurrentSection() }
        findViewById<Chip>(R.id.examSpeakingStartChip).setOnClickListener { checkKeysThen { launchSpeakingSection() } }
        findViewById<Chip>(R.id.examResultDoneChip).setOnClickListener { finish() }

        // A set already generated (Activity recreated mid-attempt, e.g.
        // rotation or process restore) resumes for review rather than
        // regenerating — the exam's stage-within-a-set isn't itself
        // persisted, so it resumes at the top of the sections rather than
        // exactly where the learner left off; a small, deliberate
        // simplification rather than a full stage-resume mechanism.
        examSet = settingsRepository.currentExamSet
        stage = if (examSet != null) ExamStage.READING else ExamStage.INTRO
        render()
    }

    override fun onResume() {
        super.onResume()
        if (stage == ExamStage.WAITING_FOR_SPEAKING_RESULT) pollForSpeakingResult()
    }

    override fun onDestroy() {
        generationJob?.cancel()
        speakingPollJob?.cancel()
        listeningPlayer.release()
        super.onDestroy()
    }

    private fun confirmExitIfNeeded() {
        if (stage == ExamStage.INTRO || stage == ExamStage.RESULT) {
            finish()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.exam_exit_confirm_title)
            .setMessage(R.string.exam_exit_confirm_message)
            .setNegativeButton(R.string.exam_exit_confirm_stay, null)
            .setPositiveButton(R.string.exam_exit_confirm_leave) { _, _ ->
                settingsRepository.currentExamSet = null
                settingsRepository.isGeneratingExam = false
                finish()
            }
            .show()
    }

    // ---------------------------------------------------------------- key checks (mirrors HomeFragment.startCallAfterKeyCheck)

    private fun checkKeysThen(onOk: () -> Unit) {
        val preferred = settingsRepository.preferredChatProvider
        val candidate = preferred ?: resolveAutoProvider()
        if (candidate == null) {
            showNoKeyDialog(getString(R.string.home_call_no_key_message))
            return
        }
        if (preferred != null && apiKeyStore.getAllKeys(preferred).isEmpty()) {
            showNoKeyDialog(getString(R.string.home_call_provider_no_key_format, getString(preferred.labelRes)))
            return
        }
        val missing = buildList {
            if (apiKeyStore.getAllKeys(ApiProvider.GROQ).isEmpty()) add(getString(R.string.provider_groq))
            // The Speaking section is voiced by the learner's chosen cloud voice: ElevenLabs when picked, otherwise Fish Audio.
            val voice = if (settingsRepository.ttsService == com.linguacall.app.model.TtsService.ELEVENLABS) ApiProvider.ELEVENLABS else ApiProvider.FISH_AUDIO
            if (apiKeyStore.getAllKeys(voice).isEmpty()) add(getString(voice.labelRes))
        }
        if (missing.isNotEmpty()) {
            showNoKeyDialog(getString(R.string.home_call_missing_voice_keys_format, missing.joinToString(", ")))
            return
        }
        if (apiKeyStore.getModel(candidate) == null) {
            showNoKeyDialog(getString(R.string.home_call_missing_model_format, getString(candidate.labelRes)))
            return
        }
        val progress = Toast.makeText(this, R.string.home_call_checking_key, Toast.LENGTH_SHORT)
        progress.show()
        lifecycleScope.launch {
            val result = AiHealthChecker.checkAnyKey(candidate, apiKeyStore.getAllKeys(candidate), apiKeyStore.getModel(candidate))
            progress.cancel()
            when (result) {
                is AiHealthChecker.CheckResult.Ok -> onOk()
                is AiHealthChecker.CheckResult.Failed -> showNoKeyDialog(
                    getString(R.string.home_call_key_failed_message_format, getString(candidate.labelRes), result.reason)
                )
            }
        }
    }

    private fun showNoKeyDialog(message: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.home_call_no_key_title)
            .setMessage(message)
            .setPositiveButton(R.string.action_cancel, null)
            .show()
    }

    // ---------------------------------------------------------------- generation

    /**
     * Generates ONLY the Reading & Language Use section (Reading passages
     * + Grammar/language-use items + True/False/Not Given, still fired
     * concurrently since together they form the one section the learner
     * is about to see) up front. Listening and Writing are deliberately
     * NOT requested here — see [generateListeningSection]/[generateWritingSection],
     * fired only when the learner actually reaches that section. This
     * was reported as a real problem when all five were generated
     * upfront: real, wasted cost if the learner never reaches later
     * sections, and — the sharper complaint — noticeably worse item
     * quality the further into one giant batch the model got. One
     * section's worth of content per request keeps each generation
     * focused, matching how Practice already generates one skill at a
     * time rather than everything at once.
     */
    private fun generateReadingSection() {
        stage = ExamStage.GENERATING
        render()
        settingsRepository.isGeneratingExam = true

        val selfReportedLevel = settingsRepository.level

        generationJob = lifecycleScope.launch {
            setGeneratingMessage(R.string.exam_generating_reading)
            val readingDeferred = async { requestExamSkill(PracticeSkill.READING, EXAM_READING_COUNT) }
            val languageUseDeferred = async { requestExamSkill(PracticeSkill.GRAMMAR, EXAM_LANGUAGE_USE_COUNT) }
            // True/False/Not Given no longer has a request of its own.
            // It's still here — and still the genuine IELTS three-way
            // distinction (see TrueFalseAnswer's doc) — but as one task
            // group INSIDE the reading passage above, which is where a
            // real paper puts it: the same text is interrogated by note
            // completion, multiple choice and TFNG in turn. A separate
            // request meant a second, unrelated passage and a second
            // read, which is not what the exam being imitated does.
            // Word form is its own request, not folded into the grammar
            // one: it's the type with the strictest validation (see
            // validateWordForm) and asking for it mixed in with
            // single/multiple choice reliably produced fewer, weaker
            // items than asking for it on its own — and Exam is supposed
            // to cover more skills than Practice, not the same ones in
            // greater quantity.
            val wordFormDeferred = async { requestExamSkill(PracticeSkill.WORD_FORM, EXAM_WORD_FORM_COUNT) }

            val readingResult = readingDeferred.await()
            val languageUseResult = languageUseDeferred.await()
            val wordFormResult = wordFormDeferred.await()
            settingsRepository.isGeneratingExam = false

            val failure = listOf(readingResult, languageUseResult, wordFormResult)
                .filterIsInstance<PracticeAiClient.ExerciseGenerationResult.Failed>()
                .firstOrNull()
            if (failure != null) {
                Toast.makeText(this@ExamActivity, getString(R.string.exam_generate_failed_format, failure.reason), Toast.LENGTH_LONG).show()
                stage = ExamStage.INTRO
                render()
                return@launch
            }

            val reading = (readingResult as PracticeAiClient.ExerciseGenerationResult.Ok).exerciseSet.exercises
            val languageUse = (languageUseResult as PracticeAiClient.ExerciseGenerationResult.Ok).exerciseSet.exercises
            val wordForm = (wordFormResult as PracticeAiClient.ExerciseGenerationResult.Ok).exerciseSet.exercises

            val set = ExamSet(
                readingAndLanguageUse = reading + languageUse + wordForm,
                listening = emptyList(),
                writing = emptyList(),
                generatedForLevel = settingsRepository.currentCefrEstimate?.level ?: selfReportedLevel,
                createdAtEpochMillis = System.currentTimeMillis()
            )
            examSet = set
            settingsRepository.currentExamSet = set
            sectionScores.clear()
            allAttempts.clear()
            writingReviews.clear()
            stage = ExamStage.READING
            render()
        }
    }

    /** See [generateReadingSection]'s doc — fired only once the learner actually advances past Reading. */
    private fun generateListeningSection() {
        val currentSet = examSet ?: return
        stage = ExamStage.GENERATING_LISTENING
        render()
        generationJob = lifecycleScope.launch {
            setGeneratingMessage(R.string.exam_generating_listening)
            val result = requestExamSkill(PracticeSkill.LISTENING, EXAM_LISTENING_COUNT)
            if (result is PracticeAiClient.ExerciseGenerationResult.Failed) {
                Toast.makeText(this@ExamActivity, getString(R.string.exam_generate_failed_format, result.reason), Toast.LENGTH_LONG).show()
                stage = ExamStage.READING
                render()
                return@launch
            }
            // Only recorded now that Listening actually generated
            // successfully — checkAnswers() locks the Reading inputs, so
            // this shouldn't happen until we're sure the learner is
            // actually moving on, not stuck retrying a failed advance.
            recordSectionAttempts(getString(R.string.exam_section_reading))
            val listening = (result as PracticeAiClient.ExerciseGenerationResult.Ok).exerciseSet.exercises.filterIsInstance<Exercise.ListeningTask>()
            val updated = currentSet.copy(listening = listening)
            examSet = updated
            settingsRepository.currentExamSet = updated
            stage = ExamStage.LISTENING
            render()
        }
    }

    /** See [generateReadingSection]'s doc — fired only once the learner actually advances past Listening. */
    private fun generateWritingSection() {
        val currentSet = examSet ?: return
        stage = ExamStage.GENERATING_WRITING
        render()
        generationJob = lifecycleScope.launch {
            setGeneratingMessage(R.string.exam_generating_writing)
            val result = requestExamSkill(PracticeSkill.WRITING, EXAM_WRITING_COUNT)
            if (result is PracticeAiClient.ExerciseGenerationResult.Failed) {
                Toast.makeText(this@ExamActivity, getString(R.string.exam_generate_failed_format, result.reason), Toast.LENGTH_LONG).show()
                stage = ExamStage.LISTENING
                render()
                return@launch
            }
            recordSectionAttempts(getString(R.string.exam_section_listening))
            val writing = (result as PracticeAiClient.ExerciseGenerationResult.Ok).exerciseSet.exercises.filterIsInstance<Exercise.WritingTask>()
            val updated = currentSet.copy(writing = writing)
            examSet = updated
            settingsRepository.currentExamSet = updated
            stage = ExamStage.WRITING
            render()
        }
    }

    /**
     * One skill's worth of exam content — shared by [generateReadingSection]/
     * [generateListeningSection]/[generateWritingSection] so each only
     * has to say WHICH skill/count it needs, not re-resolve the
     * provider/key/level/focus-area context every time.
     *
     * withTimeoutOrNull is a hard, coroutine-level ceiling — deliberately
     * on top of (not instead of) NetworkClients' own OkHttp callTimeout,
     * as a safety net: a reported "exam generation hangs indefinitely"
     * bug turned out to be exactly this class of risk — requests awaited
     * one after another meant one stall blocked everything behind it,
     * with no visible error, forever.
     */
    private suspend fun requestExamSkill(skill: PracticeSkill, count: Int): PracticeAiClient.ExerciseGenerationResult {
        val provider = settingsRepository.preferredChatProvider ?: resolveAutoProvider()
            ?: return PracticeAiClient.ExerciseGenerationResult.Failed("No AI provider configured")
        val key = apiKeyStore.getAllKeys(provider).firstOrNull()
        val model = apiKeyStore.getModel(provider)
        if (key.isNullOrBlank() || model.isNullOrBlank()) {
            return PracticeAiClient.ExerciseGenerationResult.Failed("No key/model configured for ${provider.id}")
        }
        val targetName = getString(settingsRepository.targetLanguage.displayNameRes)
        val explanationName = getString(settingsRepository.explanationLanguage.displayNameRes)
        val selfReportedLevel = settingsRepository.level
        val selfReportedLevelName = getString(selfReportedLevel.displayNameRes)
        val currentLevelName = settingsRepository.currentCefrEstimate?.level?.let { getString(it.displayNameRes) }
        val focusAreas = settingsRepository.topWeaknessTags(3)

        val generateOnce: suspend (Int, List<String>) -> PracticeAiClient.ExerciseGenerationResult = { n, avoid ->
            withTimeoutOrNull(GENERATION_REQUEST_TIMEOUT_MS) {
                PracticeAiClient.requestExercises(
                    provider = provider, key = key, model = model,
                    targetLanguageDisplayName = targetName,
                    explanationLanguageDisplayName = explanationName,
                    selfReportedLevel = selfReportedLevel,
                    selfReportedLevelDisplayName = selfReportedLevelName,
                    currentLevelDisplayName = currentLevelName,
                    focusAreas = focusAreas,
                    skill = skill,
                    mode = AssessmentMode.EXAM,
                    count = n,
                    avoid = avoid
                )
            } ?: PracticeAiClient.ExerciseGenerationResult.Failed("Request timed out")
        }

        // The task pool decides which of these are tasks stored earlier and which are new (see TaskPool).
        val set = examSet
        return TaskPool.get(this).pooledGenerate(
            slot = "exam.${skill.name.lowercase()}",
            count = count,
            scope = TaskPool.Scope(
                level = (settingsRepository.currentCefrEstimate?.level ?: selfReportedLevel).name,
                targetLang = settingsRepository.targetLanguage.code,
                explLang = settingsRepository.explanationLanguage.code,
                examId = poolExamId
            ),
            existing = set?.let { it.readingAndLanguageUse + it.listening + it.writing }.orEmpty(),
            expectedItems = EXAM_READING_COUNT + EXAM_LANGUAGE_USE_COUNT + EXAM_WORD_FORM_COUNT + EXAM_LISTENING_COUNT + EXAM_WRITING_COUNT,
            fallbackLevel = selfReportedLevel,
            // The Writing section is one Task 1 and one Task 2: whatever was reused, the new one is the other kind.
            complementOf = if (skill == PracticeSkill.WRITING) { reused ->
                val kinds = reused.filterIsInstance<Exercise.WritingTask>().map { it.taskType }.toSet()
                when {
                    kinds.isEmpty() -> emptyList()
                    WritingTaskType.TASK1_DATA_DESCRIPTION in kinds -> listOf("the writing section already has a Task 1 data description: this one must be a TASK2_ESSAY")
                    else -> listOf("the writing section already has a Task 2 essay: this one must be a TASK1_DATA_DESCRIPTION")
                }
            } else null,
            generate = generateOnce
        )
    }

    /** Identifies this exam attempt in the pool until its [ExamSet] exists (Reading is generated before the set is created). */
    private val poolExamId: String = "e" + System.currentTimeMillis()

    private fun setGeneratingMessage(@androidx.annotation.StringRes res: Int) {
        findViewById<TextView>(R.id.examGeneratingMessage).setText(res)
    }

    // ---------------------------------------------------------------- section flow

    private fun advanceFromCurrentSection() {
        when (stage) {
            ExamStage.READING -> generateListeningSection()
            ExamStage.LISTENING -> generateWritingSection()
            ExamStage.WRITING -> {
                val set = examSet ?: return
                // Word-count-only attempts are still recorded (feeds
                // Practice's weakness log same as every other section),
                // but the actual quality verdict now comes from
                // evaluateWriting's real AI grading of what was typed —
                // see WritingReview's doc for why word count alone isn't
                // trusted as "correct" anymore.
                val attempts = exerciseAdapter.checkAnswers()
                settingsRepository.recordExerciseAttempts(attempts)
                allAttempts.addAll(attempts)
                evaluateWriting(set.writing, attempts)
            }
            else -> return
        }
    }

    /**
     * Grades every Writing task's ACTUAL submitted text via
     * [PracticeAiClient.requestWritingEvaluation] — see [WritingReview]'s
     * doc for the bug this fixes (word-count-only scoring let random
     * pasted text "pass"). An empty/blank submission skips the network
     * call entirely and is scored 0 locally — there's nothing to grade,
     * and no reason to spend a request on it.
     */
    private fun evaluateWriting(tasks: List<Exercise.WritingTask>, attempts: List<ExerciseAttempt>) {
        stage = ExamStage.EVALUATING_WRITING
        render()
        val provider = settingsRepository.preferredChatProvider ?: resolveAutoProvider()
        val key = provider?.let { apiKeyStore.getAllKeys(it).firstOrNull() }
        val model = provider?.let { apiKeyStore.getModel(it) }
        val attemptById = attempts.associateBy { it.exerciseId }
        val targetName = getString(settingsRepository.targetLanguage.displayNameRes)
        val explanationName = getString(settingsRepository.explanationLanguage.displayNameRes)

        lifecycleScope.launch {
            for (task in tasks) {
                val userAnswer = attemptById[task.id]?.givenAnswerText.orEmpty()
                val review = if (userAnswer.isBlank()) {
                    WritingReview(
                        exerciseId = task.id,
                        prompt = task.prompt,
                        userAnswer = "",
                        score = 0,
                        onTopic = false,
                        problems = listOf(getString(R.string.exam_writing_review_blank)),
                        explanation = getString(R.string.exam_writing_review_blank),
                        sampleAnswer = task.sampleAnswer,
                        taskType = task.taskType
                    )
                } else if (provider == null || key.isNullOrBlank() || model.isNullOrBlank()) {
                    // No usable provider — fall back to the word-count
                    // signal alone rather than blocking the exam on a
                    // missing key here (already validated before Reading
                    // even started, this should be rare/transient).
                    val attempted = attemptById[task.id]?.correct == true
                    WritingReview(task.id, task.prompt, userAnswer, if (attempted) 60 else 20, attempted, emptyList(), getString(R.string.exam_writing_review_unscored), task.sampleAnswer, task.taskType)
                } else {
                    when (val result = PracticeAiClient.requestWritingEvaluation(provider, key, model, targetName, explanationName, task.prompt, task.minWords, userAnswer, task.taskType)) {
                        is PracticeAiClient.WritingEvaluationResult.Ok -> WritingReview(
                            task.id, task.prompt, userAnswer, result.score, result.onTopic, result.problems, result.explanation, task.sampleAnswer, task.taskType
                        )
                        is PracticeAiClient.WritingEvaluationResult.Failed -> {
                            val attempted = attemptById[task.id]?.correct == true
                            WritingReview(task.id, task.prompt, userAnswer, if (attempted) 60 else 20, attempted, emptyList(), getString(R.string.exam_writing_review_unscored), task.sampleAnswer, task.taskType)
                        }
                    }
                }
                writingReviews.add(review)
            }
            stage = ExamStage.SPEAKING_INTRO
            render()
        }
    }

    private fun recordSectionAttempts(label: String) {
        val attempts = exerciseAdapter.checkAnswers()
        settingsRepository.recordExerciseAttempts(attempts)
        allAttempts.addAll(attempts)
        val correct = attempts.count { it.correct }
        sectionScores.add(ExamSectionScore(label, correct, attempts.size))
    }

    private fun launchSpeakingSection() {
        speakingStartedAtMillis = System.currentTimeMillis()
        stage = ExamStage.WAITING_FOR_SPEAKING_RESULT
        render()
        val provider = settingsRepository.preferredChatProvider ?: resolveAutoProvider() ?: return
        val intent = Intent(this, CallActivity::class.java)
            .putExtra(CallActivity.EXTRA_SCENARIO_ID, settingsRepository.lastScenario.id)
            .putExtra(CallActivity.EXTRA_CHAT_PROVIDER, provider.name)
            .putExtra(CallActivity.EXTRA_EXAM_MODE, true)
            // The short three-part interview: Exam has to stay finishable
            // in one sitting, so its Speaking section is the standard
            // length rather than the Final Exam's full-length one.
            .putExtra(CallActivity.EXTRA_SPEAKING_PLAN, SpeakingExamPlan.STANDARD.name)
        startActivity(intent)
    }

    private fun pollForSpeakingResult() {
        speakingPollJob?.cancel()
        speakingPollJob = lifecycleScope.launch {
            while (settingsRepository.isGeneratingExercises) delay(SPEAKING_POLL_INTERVAL_MS)
            finalizeExam()
        }
    }

    // ---------------------------------------------------------------- result

    /**
     * The one place an exam attempt's outcome is decided — see the class
     * doc's "single source of truth" note. [buildExamResult] computes the
     * result once; this then writes THAT SAME [ExamResult] into both
     * [SettingsRepository.examResults] (Results tab, appended so past
     * attempts are never lost) and [SettingsRepository.currentCefrEstimate]
     * (Home/Settings' "Current estimated level") as one atomic step, so
     * the two screens can never show different CEFR/IELTS numbers for the
     * same completed exam — previously `currentCefrEstimate` kept
     * whatever the Speaking section's OWN call had already written (a
     * raw, un-blended, speaking-only number), while the exam result shown
     * here was a separately blended figure — two independent computations
     * that were free to disagree. Now there is only one computation.
     */
    private fun finalizeExam() {
        val finishedSet = examSet
        if (finishedSet == null) {
            // Nothing to score against — the set was somehow already
            // cleared (e.g. the exam was exited/reset from elsewhere
            // while the Speaking call was in flight). Nothing to finalize.
            stage = ExamStage.INTRO
            render()
            return
        }
        val result = buildExamResult(finishedSet, allAttempts.toList())
        settingsRepository.addExamResult(result)
        settingsRepository.currentCefrEstimate = CefrEstimate(
            level = result.level,
            ieltsEquivalent = result.ieltsEquivalent,
            summary = result.summary,
            strengths = result.strengths,
            weaknesses = result.weaknesses,
            assessedAtEpochMillis = result.completedAtEpochMillis
        )
        settingsRepository.currentExamSet = null
        examSet = null
        stage = ExamStage.RESULT
        render(result)
    }

    /**
     * Builds the exam's final verdict from a SINGLE blended IELTS number,
     * then derives the CEFR level FROM that same number — never the other
     * way, and never two independent computations for the two figures.
     * Previously the CEFR level was averaged separately (by ordinal
     * position) from the IELTS figure (carried over raw from the Speaking
     * section alone), so the two could point at inconsistent bands (e.g.
     * a blended CEFR of B2 next to an IELTS figure that on its own maps
     * to B1). Deriving one from the other makes that impossible.
     *
     * No fourth AI call — see the class doc: the Speaking section's own
     * [CefrEstimate.ieltsEquivalent] and each OTHER section's own
     * accuracy are each turned into one IELTS-equivalent signal (never
     * pooled by raw question count — see the per-section loop below,
     * which is itself a fix for a reported bug: pooling let Listening's
     * far smaller question count get diluted by Reading & Language Use's
     * much larger one, e.g. a 93% Reading result sitting next to a
     * genuine 0% Listening result still pooled to a deceptively decent
     * combined accuracy), then [ExamScoring.blendIelts] combines every
     * available signal — never a plain average of just two numbers.
     */
    private fun buildExamResult(finishedSet: ExamSet, attempts: List<ExerciseAttempt>): ExamResult {
        val freshEstimate = settingsRepository.currentCefrEstimate
            ?.takeIf { it.assessedAtEpochMillis >= speakingStartedAtMillis }

        // Writing now carries a real AI-graded score (see WritingReview's
        // doc) instead of being left out of scoring entirely — represented
        // as an X/100 section like every other one (score directly as
        // "correct" out of a "total" of 100), so it shows in Results next
        // to Reading/Listening AND counts as its own signal below.
        val writingReviewsSnapshot = writingReviews.toList()
        val writingSectionScore = writingReviewsSnapshot.takeIf { it.isNotEmpty() }?.let { reviews ->
            ExamSectionScore(getString(R.string.exam_section_writing), Math.round(reviews.map { it.score }.average()).toInt(), 100)
        }
        val objectiveScores = sectionScores.toList() + listOfNotNull(writingSectionScore)

        // One IELTS-equivalent signal PER SECTION, not one pooled across
        // all sections' raw question counts — see this function's doc.
        val sectionSignals = objectiveScores.mapNotNull { s ->
            ExamScoring.sectionAccuracy(s.correct, s.total)?.let(ExamScoring::ieltsForAccuracy)
        }
        val signals = sectionSignals + listOfNotNull(freshEstimate?.ieltsEquivalent)
        val blendedIelts = ExamScoring.blendIelts(signals)
            ?: freshEstimate?.let { ExamScoring.ieltsMidpointForLevel(it.level) }
            ?: ExamScoring.ieltsMidpointForLevel(settingsRepository.level)
        val level = ExamScoring.levelForIelts(blendedIelts)

        val weakSectionLabels = objectiveScores.filter { it.total > 0 && it.correct.toDouble() / it.total < 0.6 }.map { it.label }
        val offTopicWritingNote = if (writingReviewsSnapshot.any { !it.onTopic }) listOf(getString(R.string.exam_section_writing)) else emptyList()
        // Only meaningful when it's THIS attempt's own Speaking result —
        // see SettingsRepository's doc.
        val speakingLanguageBreakdown = if (freshEstimate != null) settingsRepository.lastSpeakingLanguageBreakdown else null
        val speakingTranscript = if (freshEstimate != null) settingsRepository.lastSpeakingTranscript else null

        return if (freshEstimate != null) {
            ExamResult(
                level = level,
                ieltsEquivalent = blendedIelts,
                summary = freshEstimate.summary,
                strengths = freshEstimate.strengths,
                // Merged rather than replaced: the Speaking assessment's
                // own weaknesses plus any objectively-weak section here —
                // a poor Listening/Writing score should show up as a
                // named weakness even if the Speaking conversation alone
                // didn't happen to reveal it.
                weaknesses = (freshEstimate.weaknesses + weakSectionLabels + offTopicWritingNote).distinct(),
                sectionScores = objectiveScores,
                examSet = finishedSet,
                attempts = attempts,
                writingReviews = writingReviewsSnapshot,
                speakingLanguageBreakdown = speakingLanguageBreakdown,
                speakingTranscript = speakingTranscript,
                completedAtEpochMillis = System.currentTimeMillis()
            )
        } else {
            ExamResult(
                level = level,
                ieltsEquivalent = blendedIelts,
                summary = getString(R.string.exam_speaking_skipped_note),
                strengths = emptyList(),
                weaknesses = (weakSectionLabels + offTopicWritingNote).distinct(),
                sectionScores = objectiveScores,
                examSet = finishedSet,
                attempts = attempts,
                writingReviews = writingReviewsSnapshot,
                completedAtEpochMillis = System.currentTimeMillis()
            )
        }
    }

    // ---------------------------------------------------------------- rendering

    private fun render(result: ExamResult? = null) {
        val intro = findViewById<View>(R.id.examIntroState)
        val generating = findViewById<View>(R.id.examGeneratingState)
        val sectionState = findViewById<View>(R.id.examSectionState)
        val speakingIntro = findViewById<View>(R.id.examSpeakingIntroState)
        val waiting = findViewById<View>(R.id.examWaitingState)
        val resultState = findViewById<View>(R.id.examResultState)

        for (v in listOf(intro, generating, sectionState, speakingIntro, waiting, resultState)) v.visibility = View.GONE

        when (stage) {
            ExamStage.INTRO -> intro.visibility = View.VISIBLE
            ExamStage.GENERATING, ExamStage.GENERATING_LISTENING, ExamStage.GENERATING_WRITING -> generating.visibility = View.VISIBLE
            ExamStage.EVALUATING_WRITING -> {
                generating.visibility = View.VISIBLE
                findViewById<TextView>(R.id.examGeneratingMessage).setText(R.string.exam_evaluating_writing)
            }
            ExamStage.READING, ExamStage.LISTENING, ExamStage.WRITING -> {
                sectionState.visibility = View.VISIBLE
                renderSection()
            }
            ExamStage.SPEAKING_INTRO -> speakingIntro.visibility = View.VISIBLE
            ExamStage.WAITING_FOR_SPEAKING_RESULT -> waiting.visibility = View.VISIBLE
            ExamStage.RESULT -> {
                resultState.visibility = View.VISIBLE
                result?.let(::renderResult) ?: settingsRepository.examResults.lastOrNull()?.let(::renderResult)
            }
        }
    }

    private fun renderSection() {
        val set = examSet ?: return
        val (titleRes, items) = when (stage) {
            ExamStage.READING -> R.string.exam_section_reading to set.readingAndLanguageUse
            ExamStage.LISTENING -> R.string.exam_section_listening to set.listening
            ExamStage.WRITING -> R.string.exam_section_writing to set.writing
            else -> return
        }
        findViewById<TextView>(R.id.examSectionTitle).setText(titleRes)
        exerciseAdapter.submit(items)
    }

    private fun renderResult(result: ExamResult) {
        findViewById<TextView>(R.id.examResultLevel).text = getString(result.level.displayNameRes)
        val ieltsView = findViewById<TextView>(R.id.examResultIelts)
        if (result.ieltsEquivalent != null) {
            ieltsView.visibility = View.VISIBLE
            ieltsView.text = getString(R.string.exam_result_ielts_format, result.ieltsEquivalent.toString())
        } else {
            ieltsView.visibility = View.GONE
        }
        val scoreView = findViewById<TextView>(R.id.examResultScore)
        if (result.ieltsEquivalent != null) {
            scoreView.visibility = View.VISIBLE
            scoreView.text = getString(R.string.exam_result_overall_score_format, ExamScoring.overallScoreOutOf100(result.ieltsEquivalent))
        } else {
            scoreView.visibility = View.GONE
        }
        findViewById<TextView>(R.id.examResultSummary).text = result.summary

        val sectionsContainer = findViewById<android.widget.LinearLayout>(R.id.examResultSectionsContainer)
        sectionsContainer.removeAllViews()
        result.sectionScores.forEach { s ->
            val row = TextView(this)
            row.text = getString(R.string.exam_result_section_score_format, s.label, s.correct, s.total)
            row.setTextColor(getColorCompat(R.color.text_secondary))
            row.textSize = 13f
            sectionsContainer.addView(row)
        }

        renderTagList(R.id.examResultStrengthsContainer, R.id.examResultStrengthsLabel, R.string.exam_result_strengths, result.strengths)
        renderTagList(R.id.examResultWeaknessesContainer, R.id.examResultWeaknessesLabel, R.string.exam_result_weaknesses, result.weaknesses)
    }

    private fun renderTagList(containerId: Int, labelId: Int, @androidx.annotation.StringRes labelRes: Int, tags: List<String>) {
        val label = findViewById<TextView>(labelId)
        val container = findViewById<android.widget.LinearLayout>(containerId)
        container.removeAllViews()
        if (tags.isEmpty()) {
            label.visibility = View.GONE
            return
        }
        label.visibility = View.VISIBLE
        label.setText(labelRes)
        tags.forEach { tag ->
            val row = TextView(this)
            row.text = "• $tag"
            row.setTextColor(getColorCompat(R.color.text_secondary))
            row.textSize = 13f
            container.addView(row)
        }
    }

    private fun getColorCompat(@androidx.annotation.ColorRes res: Int) = androidx.core.content.ContextCompat.getColor(this, res)

    private companion object {
        // Exam is deliberately the MIDDLE size, and these counts only
        // make sense read together with PracticeAiClient.taskFormatFor,
        // which sets how big each of these items actually is. The three
        // sizes are: Practice a short drill, Exam one real exam section
        // per skill at roughly half the real length (~45-60 minutes, one
        // sitting), Final Exam the genuine full-length paper (hours,
        // resumable across days). So "1 reading" here is not a cut from
        // the old 2 — it's ONE complete 450-600 word passage carrying 8
        // questions across three task types, where the old 2 were short
        // paragraphs with 3-5 multiple-choice questions each.
        //
        // Difficulty is NOT done here: see AssessmentMode/
        // difficultyNoteFor, since simply asking for more of the same
        // easy items wouldn't make Exam a harder assessment, only a
        // longer one.
        const val EXAM_READING_COUNT = 1
        const val EXAM_LANGUAGE_USE_COUNT = 10
        const val EXAM_WORD_FORM_COUNT = 4
        // 2, not 4: each listening item is now a full exam part (280-380
        // words of speech carrying 5-6 items), and two of those is what
        // it takes to cover both listening formats — multiple choice and
        // note completion, which a single item can never do at once (see
        // Exercise.ListeningTask's doc).
        const val EXAM_LISTENING_COUNT = 2
        // 2, not 1: real IELTS Writing has two genuinely different tasks
        // (data description, then an argumentative essay — see
        // WritingTaskType's doc); one item alone could only ever be one
        // of the two.
        const val EXAM_WRITING_COUNT = 2
        const val SPEAKING_POLL_INTERVAL_MS = 1500L
        /** Hard per-request ceiling for exam generation — see [generateExamSet]'s doc. Deliberately ABOVE NetworkClients' own 90s OkHttp callTimeout, so that one fires first with a real "Failed: <reason>" — this is a true last-resort backstop for anything that could somehow bypass OkHttp's own timeout, not a competing one. */
        const val GENERATION_REQUEST_TIMEOUT_MS = 200_000L
    }
}
