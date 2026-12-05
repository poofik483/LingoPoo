package com.linguacall.app.ui.exam

import android.media.MediaPlayer
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.linguacall.app.ui.common.appAccentColor
import com.linguacall.app.ui.common.applyAccentThemeOverlay
import com.linguacall.app.R
import com.linguacall.app.data.ApiKeyStore
import com.linguacall.app.data.ApiProvider
import com.linguacall.app.data.SettingsRepository
import com.linguacall.app.data.network.FishAudioClient
import com.linguacall.app.model.AssessmentMode
import com.linguacall.app.model.ExamResult
import com.linguacall.app.ui.practice.ExerciseAdapter
import com.linguacall.app.ui.practice.ListeningPlaybackInfo
import com.linguacall.app.ui.practice.ListeningPlayer
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * "Results" — every completed [ExamResult] from [SettingsRepository.examResults],
 * oldest first ("First Exam", "Second Exam"...), each showing the AI
 * teacher's final decision/summary, CEFR level, IELTS-style score, a
 * simple X/100 per section, and an expandable answer review.
 *
 * The review reuses `ExerciseAdapter` directly — the exact same
 * item layouts/coloring/"correct answer" feedback Practice and the exam
 * itself already show live — via [ExerciseAdapter.submitForReview], which
 * replays a past attempt's already-scored [ExerciseAttempt]s into a fresh
 * adapter instance instead of a second, separate read-only rendering of
 * the same data (previously this screen hand-built plain `TextView` rows,
 * which only showed the correct answer, never what the learner actually
 * answered).
 */
class ExamResultsActivity : AppCompatActivity(R.layout.activity_exam_results) {

    private lateinit var settingsRepository: SettingsRepository
    private lateinit var apiKeyStore: ApiKeyStore

    // ---- a small, in-memory-only listening player, same shape as ExamActivity's — lets a past Listening script still be replayed during review. ----
    private var listeningMediaPlayer: MediaPlayer? = null
    private var loadedExerciseId: String? = null
    private val listeningAudioCache = HashMap<String, File>()

    private val listeningPlayer = object : ListeningPlayer {
        override fun play(exerciseId: String, script: String, onReady: (Int) -> Unit, onError: (String) -> Unit, onFinished: () -> Unit) {
            val cached = listeningAudioCache[exerciseId]
            if (cached != null && cached.exists()) {
                loadAudioFile(exerciseId, cached, onReady, onError, onFinished)
                return
            }
            if (settingsRepository.ttsService == com.linguacall.app.model.TtsService.ELEVENLABS) {
                lifecycleScope.launch {
                    when (val result = com.linguacall.app.data.network.ListeningSpeech.synthesize(this@ExamResultsActivity, settingsRepository, apiKeyStore, script)) {
                        is com.linguacall.app.data.network.ListeningSpeech.Result.Ok -> {
                            listeningAudioCache[exerciseId] = result.file
                            loadAudioFile(exerciseId, result.file, onReady, onError, onFinished)
                        }
                        is com.linguacall.app.data.network.ListeningSpeech.Result.Failed -> onError(getString(R.string.exercise_listening_failed_format, result.reason))
                    }
                }
                return
            }
            val fishKey = apiKeyStore.getAllKeys(ApiProvider.FISH_AUDIO).firstOrNull()
            if (fishKey.isNullOrBlank()) {
                onError(getString(R.string.exercise_listening_failed_format, "No Fish Audio key configured"))
                return
            }
            val voiceId = settingsRepository.resolvedTutorVoice().id
            lifecycleScope.launch {
                when (val result = FishAudioClient.synthesizeSpeech(this@ExamResultsActivity, fishKey, voiceId, script)) {
                    is FishAudioClient.SynthesisResult.Ok -> {
                        listeningAudioCache[exerciseId] = result.file
                        loadAudioFile(exerciseId, result.file, onReady, onError, onFinished)
                    }
                    is FishAudioClient.SynthesisResult.Failed -> onError(getString(R.string.exercise_listening_failed_format, result.reason))
                }
            }
        }

        override fun pause(exerciseId: String) {
            if (loadedExerciseId == exerciseId) listeningMediaPlayer?.let { if (it.isPlaying) it.pause() }
        }

        override fun resume(exerciseId: String) {
            if (loadedExerciseId == exerciseId) listeningMediaPlayer?.start()
        }

        override fun seekTo(exerciseId: String, positionMs: Int) {
            if (loadedExerciseId == exerciseId) listeningMediaPlayer?.seekTo(positionMs)
        }

        override fun playbackInfo(exerciseId: String): ListeningPlaybackInfo? {
            if (loadedExerciseId != exerciseId) return null
            val mp = listeningMediaPlayer ?: return null
            return try {
                ListeningPlaybackInfo(mp.isPlaying, mp.currentPosition, mp.duration)
            } catch (e: IllegalStateException) {
                null
            }
        }
    }

    private fun loadAudioFile(exerciseId: String, file: File, onReady: (Int) -> Unit, onError: (String) -> Unit, onFinished: () -> Unit) {
        listeningMediaPlayer?.release()
        loadedExerciseId = null
        val player = MediaPlayer()
        listeningMediaPlayer = player
        try {
            player.setDataSource(file.absolutePath)
            player.setOnPreparedListener {
                loadedExerciseId = exerciseId
                onReady(it.duration)
                it.start()
            }
            player.setOnCompletionListener { mp -> mp.seekTo(0); onFinished() }
            player.setOnErrorListener { mp, _, _ ->
                mp.release()
                if (listeningMediaPlayer === mp) listeningMediaPlayer = null
                if (loadedExerciseId == exerciseId) loadedExerciseId = null
                onError(getString(R.string.exercise_listening_failed_format, "Playback error"))
                true
            }
            player.prepareAsync()
        } catch (e: Exception) {
            onError(e.message ?: "Playback error")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Before super: this Activity passes its layout to the
        // AppCompatActivity constructor, so super.onCreate inflates it.
        applyAccentThemeOverlay()
        super.onCreate(savedInstanceState)
        settingsRepository = SettingsRepository(this)
        apiKeyStore = ApiKeyStore(this)
        findViewById<View>(R.id.examResultsCloseButton).setOnClickListener { finish() }
        renderResults()
    }

    override fun onDestroy() {
        listeningMediaPlayer?.release()
        listeningMediaPlayer = null
        super.onDestroy()
    }

    private fun renderResults() {
        val results = settingsRepository.examResults
        val emptyState = findViewById<View>(R.id.examResultsEmptyState)
        val scroll = findViewById<View>(R.id.examResultsScroll)
        if (results.isEmpty()) {
            emptyState.visibility = View.VISIBLE
            scroll.visibility = View.GONE
            return
        }
        emptyState.visibility = View.GONE
        scroll.visibility = View.VISIBLE

        val container = findViewById<LinearLayout>(R.id.examResultsContainer)
        container.removeAllViews()
        val ordinals = resources.getStringArray(R.array.exam_ordinal_names)
        results.forEachIndexed { index, result ->
            // A Final Exam is labelled as one rather than taking its place
            // in the "First Exam / Second Exam" sequence: it rests on far
            // more evidence than a regular Exam, and presenting the two as
            // interchangeable entries would hide that difference exactly
            // where it matters most — next to the level each one assigned.
            val title = if (result.mode == AssessmentMode.FINAL_EXAM) {
                getString(R.string.exam_results_mode_final)
            } else {
                ordinals.getOrNull(index) ?: getString(R.string.exam_results_title_format, index + 1)
            }
            container.addView(buildExamCard(title, result))
        }
    }

    /** Deletes exactly [result] and nothing else — see [SettingsRepository.deleteExamResult]'s doc on how it keys the match and re-syncs the current level if needed. */
    private fun confirmDelete(result: ExamResult) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.exam_results_delete_confirm_title)
            .setMessage(R.string.exam_results_delete_confirm_message)
            .setNegativeButton(R.string.exam_results_delete_confirm_cancel, null)
            .setPositiveButton(R.string.exam_results_delete_confirm_delete) { _, _ ->
                settingsRepository.deleteExamResult(result.completedAtEpochMillis)
                renderResults()
            }
            .show()
    }

    private fun buildExamCard(title: String, result: ExamResult): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            val pad = dp(14)
            setPadding(pad, pad, pad, pad)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        headerRow.addView(
            textView(title, sizeSp = 17f, bold = true, color = R.color.text_primary).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        headerRow.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_delete)
                contentDescription = getString(R.string.exam_results_delete_content_description)
                setColorFilter(ContextCompat.getColor(this@ExamResultsActivity, R.color.status_error))
                val size = dp(28)
                layoutParams = LinearLayout.LayoutParams(size, size)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                setBackgroundResource(R.drawable.bg_ripple_rounded_8)
                isClickable = true
                isFocusable = true
                setOnClickListener { confirmDelete(result) }
            }
        )
        card.addView(headerRow)
        card.addView(
            textView(
                getString(R.string.exam_results_date_label, DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(result.completedAtEpochMillis))),
                sizeSp = 12f,
                color = R.color.text_secondary
            ).withTopMargin(2)
        )

        val levelIeltsText = if (result.ieltsEquivalent != null) {
            getString(result.level.displayNameRes) + "  ·  " + getString(R.string.exam_result_ielts_format, result.ieltsEquivalent.toString())
        } else {
            getString(result.level.displayNameRes)
        }
        card.addView(textViewWithColor(levelIeltsText, sizeSp = 16f, bold = true, color = appAccentColor()).withTopMargin(8))
        // Same blended IELTS figure the level/band above are both derived
        // from, just restated as a headline X/100 — see
        // ExamScoring.overallScoreOutOf100's doc.
        if (result.ieltsEquivalent != null) {
            card.addView(
                textView(
                    getString(R.string.exam_result_overall_score_format, com.linguacall.app.model.ExamScoring.overallScoreOutOf100(result.ieltsEquivalent)),
                    sizeSp = 13f,
                    color = R.color.text_secondary
                ).withTopMargin(2)
            )
        }

        card.addView(textView(getString(R.string.exam_results_decision_label), sizeSp = 12f, bold = true, color = R.color.text_primary).withTopMargin(10))
        card.addView(textView(result.summary, sizeSp = 13f, color = R.color.text_primary).withTopMargin(2))

        // Surfaces the actual measured language distribution directly,
        // rather than leaving it implicit in the score or letting a
        // one-line summary claim more/other languages than were actually
        // detected — see ExamResult.speakingLanguageBreakdown's doc.
        result.speakingLanguageBreakdown?.let { breakdown ->
            val targetName = com.linguacall.app.model.SpeechLanguageDetection.whisperNameForLanguageCode(settingsRepository.targetLanguage.code)
            val offTargetTotal = breakdown.filterKeys { it != targetName && it != "uncertain" }.values.sum()
            if (offTargetTotal >= 0.2) {
                val lines = breakdown.entries
                    .sortedByDescending { it.value }
                    .filter { it.value > 0.0 }
                    .joinToString(", ") { (name, fraction) ->
                        val label = if (name == "uncertain") getString(R.string.exam_results_language_uncertain_label) else name.replaceFirstChar(Char::uppercase)
                        "$label ${Math.round(fraction * 100)}%"
                    }
                card.addView(
                    textView(
                        getString(R.string.exam_results_language_breakdown_format, lines),
                        sizeSp = 12f,
                        color = R.color.status_error
                    ).withTopMargin(6)
                )
            }
        }

        if (result.sectionScores.isNotEmpty()) {
            val scoresContainer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
            }
            result.sectionScores.forEach { s ->
                val percent = if (s.total > 0) Math.round(s.correct.toDouble() / s.total * 100).toInt() else 0
                scoresContainer.addView(textView(getString(R.string.exam_results_section_percent_format, s.label, percent), sizeSp = 13f, color = R.color.text_secondary))
            }
            card.addView(scoresContainer)
        }

        addTagList(card, R.string.exam_result_strengths, result.strengths)
        addTagList(card, R.string.exam_result_weaknesses, result.weaknesses)

        val reviewContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
        }
        buildReviewSection(reviewContainer, result)

        val toggle = com.google.android.material.chip.Chip(this).apply {
            setChipBackgroundColorResource(android.R.color.transparent)
            isCheckable = false
            isClickable = true
            isFocusable = true
            text = getString(R.string.exam_results_review_show)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
            setOnClickListener {
                val show = !reviewContainer.isVisible
                reviewContainer.isVisible = show
                text = getString(if (show) R.string.exam_results_review_hide else R.string.exam_results_review_show)
            }
        }
        card.addView(toggle)
        card.addView(reviewContainer)

        return card
    }

    private fun addTagList(card: LinearLayout, @androidx.annotation.StringRes labelRes: Int, tags: List<String>) {
        if (tags.isEmpty()) return
        card.addView(textView(getString(labelRes), sizeSp = 12f, bold = true, color = R.color.text_primary).withTopMargin(10))
        tags.forEach { tag ->
            card.addView(textView("• $tag", sizeSp = 13f, color = R.color.text_secondary))
        }
    }

    /** The exam's full form, section by section — same live rendering Practice/the exam itself use, see the class doc. Writing is its own dedicated block ([buildWritingReviewCard]) rather than the shared recycler — it needs to show the AI's actual score/problems/explanation, not just "correct answer" feedback. */
    private fun buildReviewSection(container: LinearLayout, result: ExamResult) {
        val examSet = result.examSet
        if (examSet.readingAndLanguageUse.isNotEmpty()) {
            container.addView(textView(getString(R.string.exam_results_review_reading_header), sizeSp = 13f, bold = true, color = R.color.text_primary).withTopMargin(8))
            container.addView(buildReviewRecycler(examSet.readingAndLanguageUse, result.attempts))
        }
        if (examSet.listening.isNotEmpty()) {
            container.addView(textView(getString(R.string.exam_results_review_listening_header), sizeSp = 13f, bold = true, color = R.color.text_primary).withTopMargin(8))
            container.addView(buildReviewRecycler(examSet.listening, result.attempts))
        }
        if (result.writingReviews.isNotEmpty()) {
            container.addView(textView(getString(R.string.exam_results_review_writing_header), sizeSp = 13f, bold = true, color = R.color.text_primary).withTopMargin(8))
            result.writingReviews.forEach { review -> container.addView(buildWritingReviewCard(review)) }
        }
        result.speakingTranscript?.takeIf { it.isNotEmpty() }?.let { transcript ->
            container.addView(textView(getString(R.string.exam_results_review_speaking_header), sizeSp = 13f, bold = true, color = R.color.text_primary).withTopMargin(8))
            container.addView(buildSpeakingTranscriptView(transcript))
        }
    }

    /**
     * The Speaking section's full transcript — previously the only exam
     * section with no answer review at all, just a summary. Each user
     * turn is labeled with its own detected language (see
     * [SpeakingTranscriptTurn]'s doc) and highlighted when it wasn't the
     * target language, so it's clear exactly which turns pulled the
     * Speaking score down instead of only seeing an aggregate note.
     */
    private fun buildSpeakingTranscriptView(transcript: List<com.linguacall.app.model.SpeakingTranscriptTurn>): View {
        val targetName = com.linguacall.app.model.SpeechLanguageDetection.whisperNameForLanguageCode(settingsRepository.targetLanguage.code)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        transcript.forEach { turn ->
            val speakerLabel = if (turn.isUser) getString(R.string.exam_results_speaking_you_label) else getString(R.string.exam_results_speaking_teacher_label)
            val languageSuffix = if (turn.isUser && turn.languageName != null && turn.languageName != targetName) {
                " (${if (turn.languageName == "uncertain") getString(R.string.exam_results_language_uncertain_label) else turn.languageName.replaceFirstChar(Char::uppercase)})"
            } else {
                ""
            }
            val color = if (turn.isUser && turn.languageName != null && turn.languageName != targetName && turn.languageName != "uncertain") {
                R.color.status_error
            } else {
                R.color.text_primary
            }
            container.addView(
                textView("$speakerLabel$languageSuffix: ${turn.text}", sizeSp = 13f, color = color).withTopMargin(6)
            )
        }
        return container
    }

    /**
     * One Writing task's full review — the original prompt, the
     * learner's EXACT submitted text (never a paraphrase), the AI's
     * score/problems/explanation of THAT text, and — separately,
     * clearly labeled as a reference, never merged with or substituted
     * for the learner's own answer — a sample/improved answer. See
     * [WritingReview]'s doc for the bug this fixes: this screen used to
     * show only the sample answer, which looked like "here's what you
     * wrote" when it very much wasn't.
     */
    private fun buildWritingReviewCard(review: com.linguacall.app.model.WritingReview): View {
        val block = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            val pad = dp(10)
            setPadding(pad, pad, pad, pad)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
        }
        val taskTypeLabelRes = if (review.taskType == com.linguacall.app.model.WritingTaskType.TASK1_DATA_DESCRIPTION) {
            R.string.exercise_writing_task1_label
        } else {
            R.string.exercise_writing_task2_label
        }
        block.addView(textViewWithColor(getString(taskTypeLabelRes), sizeSp = 11f, bold = true, color = appAccentColor()))
        block.addView(textView(review.prompt, sizeSp = 13f, bold = true, color = R.color.text_primary).withTopMargin(2))

        block.addView(textView(getString(R.string.exam_writing_review_your_answer_label), sizeSp = 11f, bold = true, color = R.color.text_secondary).withTopMargin(8))
        block.addView(
            textView(review.userAnswer.ifBlank { getString(R.string.exam_writing_review_blank) }, sizeSp = 13f, color = R.color.text_primary).withTopMargin(2)
        )

        val scoreColor = if (review.score >= 60) R.color.status_success else R.color.status_error
        block.addView(textView(getString(R.string.exam_writing_review_score_format, review.score), sizeSp = 13f, bold = true, color = scoreColor).withTopMargin(8))
        block.addView(textView(review.explanation, sizeSp = 13f, color = R.color.text_secondary).withTopMargin(2))

        if (review.problems.isNotEmpty()) {
            block.addView(textView(getString(R.string.exam_writing_review_problems_label), sizeSp = 11f, bold = true, color = R.color.text_secondary).withTopMargin(8))
            review.problems.forEach { problem -> block.addView(textView("• $problem", sizeSp = 13f, color = R.color.status_error)) }
        }

        if (!review.sampleAnswer.isNullOrBlank()) {
            block.addView(textView(getString(R.string.exam_writing_review_sample_label), sizeSp = 11f, bold = true, color = R.color.text_secondary).withTopMargin(8))
            block.addView(textView(review.sampleAnswer, sizeSp = 13f, color = R.color.text_secondary).withTopMargin(2))
        }

        return block
    }

    private fun buildReviewRecycler(exercises: List<com.linguacall.app.model.Exercise>, attempts: List<com.linguacall.app.model.ExerciseAttempt>): RecyclerView {
        val adapter = ExerciseAdapter(listeningPlayer)
        adapter.submitForReview(exercises, attempts)
        return RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@ExamResultsActivity)
            this.adapter = adapter
            isNestedScrollingEnabled = false
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) }
        }
    }

    private fun textView(text: String, sizeSp: Float, bold: Boolean = false, @androidx.annotation.ColorRes color: Int): TextView =
        textViewWithColor(text, sizeSp, bold, ContextCompat.getColor(this, color))

    /** The accent comes from a theme attribute, so it arrives already resolved rather than as a @ColorRes. */
    private fun textViewWithColor(text: String, sizeSp: Float, bold: Boolean = false, @androidx.annotation.ColorInt color: Int): TextView =
        TextView(this).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }

    private fun TextView.withTopMargin(dpValue: Int): TextView = apply {
        (layoutParams as LinearLayout.LayoutParams).topMargin = dp(dpValue)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
