package com.linguacall.app.ui.practice

import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.linguacall.app.R
import com.linguacall.app.data.SettingsRepository
import com.linguacall.app.ui.common.appAccentColor
import com.linguacall.app.ui.common.buildOrbBackground
import com.linguacall.app.model.ComprehensionQuestion
import com.linguacall.app.model.Exercise
import com.linguacall.app.model.ExerciseAttempt
import com.linguacall.app.model.NoteBlank
import com.linguacall.app.model.TrueFalseStatement
import com.linguacall.app.model.TrueFalseAnswer
import com.linguacall.app.model.TrueFalseStyle
import com.linguacall.app.model.WritingTaskType

private const val TYPE_SINGLE_CHOICE = 0
private const val TYPE_MULTIPLE_CHOICE = 1
private const val TYPE_FILL = 2
private const val TYPE_READING = 3
private const val TYPE_TRUE_FALSE = 4
private const val TYPE_WRITING = 5
private const val TYPE_LISTENING = 6

/**
 * Lets [ExerciseAdapter] trigger listening-passage playback without owning
 * any network/coroutine machinery itself — implemented by `PracticeFragment`,
 * which does the actual Fish Audio synthesis (same client/voice the call
 * screen uses) and playback, caching the resulting file per exercise so
 * replaying doesn't re-synthesize.
 */
/** Snapshot of the shared player's state for one exercise — only non-null while that exercise is the one loaded (playing or paused), see [ListeningPlayer.playbackInfo]. */
internal data class ListeningPlaybackInfo(val isPlaying: Boolean, val positionMs: Int, val durationMs: Int)

internal interface ListeningPlayer {
    /** Starts playback from scratch (synthesizing first if not cached, or resuming from a stale/no cache). [onReady] fires once playback actually begins, with the clip's duration — that's the point this ViewHolder switches from a spinner to a pause icon plus a now-usable seek bar. [onFinished] fires when playback runs to completion on its own. */
    fun play(exerciseId: String, script: String, onReady: (durationMs: Int) -> Unit, onError: (String) -> Unit, onFinished: () -> Unit)

    /** Pauses in place (keeps position) if [exerciseId] is the one currently playing — a no-op otherwise. */
    fun pause(exerciseId: String)

    /** Resumes from where it was paused if [exerciseId] is the one currently loaded-but-paused — a no-op otherwise. */
    fun resume(exerciseId: String)

    /** Seeks within the clip currently loaded for [exerciseId] — a no-op otherwise. */
    fun seekTo(exerciseId: String, positionMs: Int)

    /** Null unless [exerciseId] is the exercise currently loaded into the shared player (playing or paused) — lets a ViewHolder rebuild its UI correctly after being recycled back to an exercise whose audio is mid-playback. */
    fun playbackInfo(exerciseId: String): ListeningPlaybackInfo?
}

/**
 * Renders one [Exercise] per row, one `RecyclerView.ViewHolder` subtype per
 * exercise kind — same sealed-class-per-view-type shape as
 * [PracticeAdapter]. Answer state lives here, not in the ViewHolders
 * (RecyclerView recycles those), keyed by [Exercise.id] so scrolling never
 * loses a typed/picked answer.
 *
 * [checkAnswers] locks every input, reveals correct/incorrect feedback in
 * place, and returns one [ExerciseAttempt] per exercise (one per
 * sub-item for [Exercise.ReadingComprehension]/[Exercise.TrueFalseSet]/
 * [Exercise.ListeningTask]) for `PracticeFragment` to hand to
 * `SettingsRepository.recordExerciseAttempts`.
 */
internal class ExerciseAdapter(
    private val listeningPlayer: ListeningPlayer,
    private val onListeningAudioReady: () -> Unit = {}
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var exercises: List<Exercise> = emptyList()
    private var checked = false
    /** First visible question number for the current final-exam part; normal drills use 1. */
    private var questionStartNumber = 1

    private val singleChoiceAnswers = HashMap<String, Int>()
    private val multipleChoiceAnswers = HashMap<String, MutableSet<Int>>()
    private val textAnswers = HashMap<String, String>()
    /** exerciseId -> (questionId -> chosen option index) — shared by reading and listening, both one-passage/script-many-questions. */
    private val comprehensionAnswers = HashMap<String, HashMap<String, Int>>()
    /** exerciseId -> (statementId -> chosen True/False). */
    private val trueFalseAnswers = HashMap<String, HashMap<String, TrueFalseAnswer>>()

    fun submit(newExercises: List<Exercise>) {
        questionStartNumber = 1
        exercises = newExercises
        checked = false
        clearAnswers()
        notifyDataSetChanged()
    }

    /**
     * Shows [newExercises] with [saved] already filled in and still
     * editable — how `FinalExamActivity` resumes a section the learner
     * left part-way through. Distinct from [submitForReview], which
     * restores answers to LOCK and mark them; this one restores them to
     * carry on answering, because a multi-hour exam that silently threw
     * away everything typed before the app was closed would be unusable.
     *
     * [saved] is keyed exactly as [snapshotAnswers] produced it.
     */
    fun submitWithAnswers(
        newExercises: List<Exercise>,
        saved: Map<String, String>,
        questionStartNumber: Int = 1
    ) {
        this.questionStartNumber = questionStartNumber.coerceAtLeast(1)
        exercises = newExercises
        checked = false
        clearAnswers()
        applyGivenAnswers(newExercises, saved)
        notifyDataSetChanged()
    }

    /**
     * Everything currently answered, as answer-id -> display text, in
     * exactly the form [submitWithAnswers] takes back. Derived from
     * [attemptsFor] rather than read out of the state maps directly, so
     * the keys can never drift from the ones [checkAnswers] reports —
     * the saved answers and the scored attempts are the same identifiers
     * by construction.
     */
    fun snapshotAnswers(): Map<String, String> {
        val now = System.currentTimeMillis()
        return exercises
            .flatMap { attemptsFor(it, now) }
            .mapNotNull { attempt -> attempt.givenAnswerText?.takeIf { it.isNotBlank() }?.let { attempt.exerciseId to it } }
            .toMap()
    }

    private fun clearAnswers() {
        singleChoiceAnswers.clear()
        multipleChoiceAnswers.clear()
        textAnswers.clear()
        comprehensionAnswers.clear()
        trueFalseAnswers.clear()
    }

    /**
     * Rebuilds this adapter's answer state from already-scored [attempts]
     * (rather than live user interaction) and renders everything as
     * already checked — used by `ExamResultsActivity` to show a past
     * exam's answers exactly as they looked mid-check (same colors, same
     * "correct answer"/explanation feedback), reusing this adapter's own
     * rendering instead of a second, separate read-only view for the same
     * data. Matches each attempt back to a choice index/boolean by
     * comparing [ExerciseAttempt.givenAnswerText] against the exercise's
     * own option text — see that field's doc for why it's stored as text.
     */
    fun submitForReview(newExercises: List<Exercise>, attempts: List<ExerciseAttempt>) {
        exercises = newExercises
        checked = true
        clearAnswers()
        applyGivenAnswers(
            newExercises,
            attempts.mapNotNull { attempt -> attempt.givenAnswerText?.let { attempt.exerciseId to it } }.toMap()
        )
        notifyDataSetChanged()
    }

    /**
     * Fills this adapter's answer state from plain answer-id -> display
     * text pairs, matching each back to a choice index / True-False value
     * by comparing against the exercise's own option text (see
     * [ExerciseAttempt.givenAnswerText]'s doc for why answers are stored
     * as text in the first place). Shared by [submitForReview] (locked,
     * for past results) and [submitWithAnswers] (editable, for resuming a
     * Final Exam section) — one matching implementation, so a resumed
     * answer and a reviewed answer can never be interpreted differently.
     */
    private fun applyGivenAnswers(newExercises: List<Exercise>, givenById: Map<String, String>) {
        newExercises.forEach { exercise ->
            when (exercise) {
                is Exercise.SingleChoice -> givenById[exercise.id]?.let { text ->
                    exercise.options.indexOf(text).takeIf { it >= 0 }?.let { singleChoiceAnswers[exercise.id] = it }
                }
                is Exercise.MultipleChoice -> givenById[exercise.id]?.let { text ->
                    val chosen = text.split(", ").mapNotNull { part -> exercise.options.indexOf(part).takeIf { it >= 0 } }.toMutableSet()
                    if (chosen.isNotEmpty()) multipleChoiceAnswers[exercise.id] = chosen
                }
                is Exercise.WordForm -> givenById[exercise.id]?.let { textAnswers[exercise.id] = it }
                is Exercise.FillBlank -> givenById[exercise.id]?.let { textAnswers[exercise.id] = it }
                is Exercise.WritingTask -> givenById[exercise.id]?.let { textAnswers[exercise.id] = it }
                is Exercise.ReadingComprehension -> {
                    val map = HashMap<String, Int>()
                    exercise.questions.forEach { q ->
                        givenById[q.id]?.let { text -> q.options.indexOf(text).takeIf { it >= 0 }?.let { map[q.id] = it } }
                    }
                    if (map.isNotEmpty()) comprehensionAnswers[exercise.id] = map
                    // The other two groups a full reading section can
                    // carry — restored the same way as their standalone
                    // equivalents (listening blanks, true_false), since
                    // they're the same sub-item types under one passage.
                    exercise.gaps.forEach { g ->
                        givenById[g.id]?.let { textAnswers[g.id] = it }
                    }
                    val tfMap = HashMap<String, TrueFalseAnswer>()
                    exercise.statements.forEach { s ->
                        givenById[s.id]?.let { text ->
                            runCatching { TrueFalseAnswer.valueOf(text) }.getOrNull()?.let { tfMap[s.id] = it }
                        }
                    }
                    if (tfMap.isNotEmpty()) trueFalseAnswers[exercise.id] = tfMap
                    restoreMatching(exercise.matching, exercise.id, givenById)
                    exercise.shortAnswers.forEach { s -> givenById[s.id]?.let { textAnswers[s.id] = it } }
                }
                is Exercise.ListeningTask -> {
                    val map = HashMap<String, Int>()
                    exercise.questions.forEach { q ->
                        givenById[q.id]?.let { text -> q.options.indexOf(text).takeIf { it >= 0 }?.let { map[q.id] = it } }
                    }
                    if (map.isNotEmpty()) comprehensionAnswers[exercise.id] = map
                    exercise.blanks.forEach { b ->
                        givenById[b.id]?.let { textAnswers[b.id] = it }
                    }
                    restoreMatching(exercise.matching, exercise.id, givenById)
                    exercise.shortAnswers.forEach { s -> givenById[s.id]?.let { textAnswers[s.id] = it } }
                }
                is Exercise.TrueFalseSet -> {
                    val map = HashMap<String, TrueFalseAnswer>()
                    exercise.statements.forEach { s ->
                        givenById[s.id]?.let { text ->
                            runCatching { TrueFalseAnswer.valueOf(text) }.getOrNull()?.let { map[s.id] = it }
                        }
                    }
                    if (map.isNotEmpty()) trueFalseAnswers[exercise.id] = map
                }
            }
        }
    }

    /**
     * Matching answers are stored as the chosen option's text (see
     * [matchingAttempts]), so restoring one means finding that text
     * back in its own group's bank — the same text-to-index matching
     * every other pick-one type uses, and the reason answers survive a
     * round trip through storage at all.
     */
    private fun restoreMatching(
        groups: List<com.linguacall.app.model.MatchingGroup>,
        exerciseId: String,
        givenById: Map<String, String>
    ) {
        if (groups.isEmpty()) return
        val map = comprehensionAnswers.getOrPut(exerciseId) { HashMap() }
        groups.forEach { group ->
            group.items.forEach { item ->
                givenById[item.id]?.let { text ->
                    group.options.indexOf(text).takeIf { it >= 0 }?.let { map[item.id] = it }
                }
            }
        }
    }

    /** Locks inputs, reveals feedback, and scores everything currently shown. Safe to call once per generated set. */
    fun checkAnswers(): List<ExerciseAttempt> {
        checked = true
        val now = System.currentTimeMillis()
        val attempts = exercises.flatMap { exercise -> attemptsFor(exercise, now) }
        notifyDataSetChanged()
        return attempts
    }

    private fun attemptsFor(exercise: Exercise, now: Long): List<ExerciseAttempt> = when (exercise) {
        is Exercise.SingleChoice -> {
            val chosen = singleChoiceAnswers[exercise.id]
            listOf(ExerciseAttempt(exercise.id, exercise.skillTag, chosen == exercise.correctIndex, now, exercise.options.getOrNull(chosen ?: -1)))
        }
        is Exercise.MultipleChoice -> {
            val chosen = multipleChoiceAnswers[exercise.id] ?: emptySet()
            val given = chosen.sorted().mapNotNull { exercise.options.getOrNull(it) }.joinToString(", ").takeIf { it.isNotBlank() }
            listOf(ExerciseAttempt(exercise.id, exercise.skillTag, chosen == exercise.correctIndices, now, given))
        }
        is Exercise.WordForm -> listOf(
            ExerciseAttempt(exercise.id, exercise.skillTag, matchesAny(textAnswers[exercise.id], exercise.correctAnswers), now, textAnswers[exercise.id]?.takeIf { it.isNotBlank() })
        )
        is Exercise.FillBlank -> listOf(
            ExerciseAttempt(exercise.id, exercise.skillTag, matchesAny(textAnswers[exercise.id], exercise.correctAnswers), now, textAnswers[exercise.id]?.takeIf { it.isNotBlank() })
        )
        // In the section's own rendered/numbered order — gaps, then
        // multiple choice, then True/False/Not Given — so a reported
        // attempt list lines up with what the learner saw on screen.
        is Exercise.ReadingComprehension -> exercise.gaps.map { g ->
            ExerciseAttempt(g.id, exercise.skillTag, matchesAny(textAnswers[g.id], g.correctAnswers), now, textAnswers[g.id]?.takeIf { it.isNotBlank() })
        } + matchingAttempts(exercise.matching, exercise.id, exercise.skillTag, now) +
            exercise.questions.map { q ->
                val chosen = comprehensionAnswers[exercise.id]?.get(q.id)
                ExerciseAttempt(q.id, exercise.skillTag, chosen == q.correctIndex, now, q.options.getOrNull(chosen ?: -1))
            } + shortAnswerAttempts(exercise.shortAnswers, exercise.skillTag, now) +
            exercise.statements.map { s ->
                val chosen = trueFalseAnswers[exercise.id]?.get(s.id)
                ExerciseAttempt(s.id, exercise.skillTag, chosen == s.answer, now, chosen?.name)
            }
        is Exercise.TrueFalseSet -> exercise.statements.map { s ->
            val chosen = trueFalseAnswers[exercise.id]?.get(s.id)
            ExerciseAttempt(s.id, exercise.skillTag, chosen == s.answer, now, chosen?.name)
        }
        // Not scored for correctness (see the class doc on WritingTask) —
        // "correct" here means "made a genuine attempt of the requested
        // length", the only thing this app judges automatically for now.
        is Exercise.WritingTask -> listOf(
            ExerciseAttempt(exercise.id, exercise.skillTag, wordCount(textAnswers[exercise.id]) >= exercise.minWords, now, textAnswers[exercise.id]?.takeIf { it.isNotBlank() })
        )
        is Exercise.ListeningTask -> exercise.blanks.map { b ->
            ExerciseAttempt(b.id, exercise.skillTag, matchesAny(textAnswers[b.id], b.correctAnswers), now, textAnswers[b.id]?.takeIf { it.isNotBlank() })
        } + matchingAttempts(exercise.matching, exercise.id, exercise.skillTag, now) +
            exercise.questions.map { q ->
                val chosen = comprehensionAnswers[exercise.id]?.get(q.id)
                ExerciseAttempt(q.id, exercise.skillTag, chosen == q.correctIndex, now, q.options.getOrNull(chosen ?: -1))
            } + shortAnswerAttempts(exercise.shortAnswers, exercise.skillTag, now)
    }

    /** Matching stores the chosen option's TEXT, same as every other pick-one type, so review can restore it by matching against the bank. */
    private fun matchingAttempts(
        groups: List<com.linguacall.app.model.MatchingGroup>,
        exerciseId: String,
        skillTag: String?,
        now: Long
    ): List<ExerciseAttempt> = groups.flatMap { group ->
        group.items.map { item ->
            val chosen = comprehensionAnswers[exerciseId]?.get(item.id)
            ExerciseAttempt(item.id, skillTag, chosen == item.correctOptionIndex, now, group.options.getOrNull(chosen ?: -1))
        }
    }

    private fun shortAnswerAttempts(
        items: List<com.linguacall.app.model.ShortAnswerItem>,
        skillTag: String?,
        now: Long
    ): List<ExerciseAttempt> = items.map { item ->
        ExerciseAttempt(
            item.id,
            skillTag,
            matchesAny(textAnswers[item.id], item.correctAnswers),
            now,
            textAnswers[item.id]?.takeIf { it.isNotBlank() }
        )
    }

    val score: Pair<Int, Int>
        get() {
            if (!checked) return 0 to 0
            val now = System.currentTimeMillis()
            val results = exercises.flatMap { attemptsFor(it, now) }
            return results.count { it.correct } to results.size
        }

    /**
     * Case/whitespace/harmless-punctuation-insensitive match against
     * [accepted] — genuine linguistic alternatives (e.g. "by night" vs.
     * "at night" where context allows either) are handled one level up,
     * by the generation prompt listing every acceptable answer in
     * [accepted] itself (see `PracticeAiClient.requestExercises`'s
     * word_form/fill_blank rules) rather than by guessing equivalence
     * here — this function only normalizes trivial formatting
     * differences a learner shouldn't be marked wrong for, it never
     * tries to judge meaning.
     */
    private fun matchesAny(answer: String?, accepted: List<String>): Boolean {
        val normalized = normalizeAnswer(answer) ?: return false
        if (normalized.isEmpty()) return false
        return accepted.any { normalizeAnswer(it) == normalized }
    }

    private fun normalizeAnswer(text: String?): String? =
        text?.trim()?.lowercase()?.trim { it == '.' || it == '!' || it == '?' || it == ',' }

    private fun wordCount(text: String?): Int =
        text?.trim()?.split(Regex("\\s+"))?.count { it.isNotBlank() } ?: 0

    override fun getItemCount(): Int = exercises.size

    override fun getItemViewType(position: Int): Int = when (exercises[position]) {
        is Exercise.SingleChoice -> TYPE_SINGLE_CHOICE
        is Exercise.MultipleChoice -> TYPE_MULTIPLE_CHOICE
        is Exercise.WordForm, is Exercise.FillBlank -> TYPE_FILL
        is Exercise.ReadingComprehension -> TYPE_READING
        is Exercise.TrueFalseSet -> TYPE_TRUE_FALSE
        is Exercise.WritingTask -> TYPE_WRITING
        is Exercise.ListeningTask -> TYPE_LISTENING
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_SINGLE_CHOICE -> SingleChoiceViewHolder(inflater.inflate(R.layout.item_exercise_single_choice, parent, false))
            TYPE_MULTIPLE_CHOICE -> MultipleChoiceViewHolder(inflater.inflate(R.layout.item_exercise_multiple_choice, parent, false))
            TYPE_FILL -> FillViewHolder(inflater.inflate(R.layout.item_exercise_fill, parent, false))
            TYPE_READING -> ReadingViewHolder(inflater.inflate(R.layout.item_exercise_reading, parent, false))
            TYPE_TRUE_FALSE -> TrueFalseViewHolder(inflater.inflate(R.layout.item_exercise_true_false, parent, false))
            TYPE_WRITING -> WritingViewHolder(inflater.inflate(R.layout.item_exercise_writing, parent, false))
            else -> ListeningViewHolder(inflater.inflate(R.layout.item_exercise_listening, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val exercise = exercises[position]) {
            is Exercise.SingleChoice -> (holder as SingleChoiceViewHolder).bind(exercise)
            is Exercise.MultipleChoice -> (holder as MultipleChoiceViewHolder).bind(exercise)
            is Exercise.WordForm -> (holder as FillViewHolder).bindWordForm(exercise)
            is Exercise.FillBlank -> (holder as FillViewHolder).bindFillBlank(exercise)
            is Exercise.ReadingComprehension -> (holder as ReadingViewHolder).bind(exercise)
            is Exercise.TrueFalseSet -> (holder as TrueFalseViewHolder).bind(exercise)
            is Exercise.WritingTask -> (holder as WritingViewHolder).bind(exercise)
            is Exercise.ListeningTask -> (holder as ListeningViewHolder).bind(exercise)
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is ListeningViewHolder) holder.stopUpdates()
        super.onViewRecycled(holder)
    }

    // ------------------------------------------------------------ shared feedback helpers

    private fun correctColor(view: View) = ContextCompat.getColor(view.context, R.color.status_success)
    private fun incorrectColor(view: View) = ContextCompat.getColor(view.context, R.color.status_error)
    private fun primaryColor(view: View) = ContextCompat.getColor(view.context, R.color.text_primary)

    /**
     * [Exercise.ListeningTask.blanks] — note/form completion, same "___"
     * convention as fill_blank/word_form, and deliberately styled to
     * MATCH [FillViewHolder]'s look (same `bg_card` note block, same
     * `bg_input_field` input, same hint/typography) rather than the bare,
     * unstyled `EditText`/`TextView` this originally shipped with — that
     * looked visibly out of place next to every other input in the app.
     * A small "Complete the notes" label is added above the set so it
     * reads as its own distinct task, not a stray leftover under the
     * multiple-choice questions above it.
     *
     * Unlike [FillViewHolder]'s persistent EditText (one `TextWatcher`
     * added once, in `init`), every EditText here is freshly created on
     * each bind — this container is fully rebuilt every time, same as
     * [renderComprehensionQuestions] — so a fresh listener per EditText
     * is simple and correct, no shared-listener bookkeeping needed.
     */
    private fun renderNoteBlanks(
        container: LinearLayout,
        blanks: List<NoteBlank>,
        /** 1-based number of the first gap, for the "1." prefix on each note — continuous across a reading section's groups. 0 leaves them unnumbered, which is how listening's standalone note task renders. */
        startNumber: Int = 0,
        showLabel: Boolean = true
    ) {
        container.removeAllViews()
        if (blanks.isEmpty()) return

        if (showLabel) {
            container.addView(
                TextView(container.context).apply {
                    text = context.getString(R.string.exercise_listening_blanks_label)
                    setTextColor(context.appAccentColor())
                    textSize = 12f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                }
            )
        }

        blanks.forEachIndexed { bi, blank ->
            val card = LinearLayout(container.context).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                val pad = (14 * resources.displayMetrics.density).toInt()
                setPadding(pad, pad, pad, pad)
                val top = (container.resources.getDimensionPixelSize(if (bi == 0) R.dimen.spacing_s else R.dimen.spacing_m))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = top }
            }
            val promptText = TextView(container.context).apply {
                val note = blank.promptTemplate.replace(BLANK, BLANK_DISPLAY)
                val cleanNote = cleanQuestionText(note)
                text = if (startNumber > 0) {
                    "${context.getString(R.string.exercise_question_number_format, startNumber + bi)} $cleanNote"
                } else {
                    cleanNote
                }
                setTextColor(primaryColor(container))
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            card.addView(promptText)

            val correct = matchesAny(textAnswers[blank.id], blank.correctAnswers)
            val input = EditText(container.context).apply {
                setText(textAnswers[blank.id].orEmpty())
                isEnabled = !checked
                setBackgroundResource(R.drawable.bg_input_field)
                hint = context.getString(R.string.exercise_answer_hint)
                setHintTextColor(ContextCompat.getColor(context, R.color.text_hint))
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                inputType = android.text.InputType.TYPE_CLASS_TEXT
                maxLines = 1
                val paddingH = (14 * resources.displayMetrics.density).toInt()
                val paddingV = (10 * resources.displayMetrics.density).toInt()
                setPadding(paddingH, paddingV, paddingH, paddingV)
                textSize = 14f
                setTextColor(if (!checked) primaryColor(container) else if (correct) correctColor(container) else incorrectColor(container))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = container.resources.getDimensionPixelSize(R.dimen.spacing_s)
                }
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(s: android.text.Editable?) {
                        textAnswers[blank.id] = s?.toString().orEmpty()
                    }
                })
            }
            card.addView(input)

            if (checked) {
                val feedback = TextView(container.context).apply {
                    text = context.getString(R.string.exercise_correct_answer_format, blank.correctAnswers.firstOrNull().orEmpty()) +
                        (blank.explanation?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: "")
                    textSize = 13f
                    setPadding(0, container.resources.getDimensionPixelSize(R.dimen.spacing_s), 0, 0)
                    setTextColor(if (correct) correctColor(container) else incorrectColor(container))
                }
                card.addView(feedback)
            }
            container.addView(card)
        }
    }

    /** Shared by [ReadingViewHolder] and [ListeningViewHolder] — both are one passage/script plus several single-choice questions, rendered identically. [startNumber] is the 1-based number of the first question (0 = unnumbered), so a reading section's groups number continuously. */
    private fun renderComprehensionQuestions(
        container: LinearLayout,
        questions: List<ComprehensionQuestion>,
        exerciseId: String,
        startNumber: Int = 0
    ) {
        container.removeAllViews()
        val answers = comprehensionAnswers.getOrPut(exerciseId) { HashMap() }

        questions.forEachIndexed { qi, question ->
            val block = LinearLayout(container.context).apply {
                orientation = LinearLayout.VERTICAL
                val top = if (qi == 0) 0 else container.resources.getDimensionPixelSize(R.dimen.spacing_m)
                setPadding(0, top, 0, 0)
            }
            val questionText = TextView(container.context).apply {
                val cleanPrompt = cleanQuestionText(question.prompt)
                text = if (startNumber > 0) {
                    "${context.getString(R.string.exercise_question_number_format, startNumber + qi)} $cleanPrompt"
                } else {
                    cleanPrompt
                }
                setTextColor(primaryColor(container))
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            block.addView(questionText)

            val group = RadioGroup(container.context).apply {
                isEnabled = !checked
                setPadding(0, 8, 0, 0)
            }
            question.options.forEachIndexed { index, option ->
                val button = RadioButton(container.context).apply {
                    id = index
                    text = option
                    isEnabled = !checked
                    isChecked = answers[question.id] == index
                    setTextColor(
                        when {
                            !checked -> primaryColor(container)
                            index == question.correctIndex -> correctColor(container)
                            index == answers[question.id] -> incorrectColor(container)
                            else -> primaryColor(container)
                        }
                    )
                }
                group.addView(button)
            }
            group.setOnCheckedChangeListener { _, checkedId ->
                if (checkedId != -1) answers[question.id] = checkedId
            }
            block.addView(group)

            if (checked) {
                val chosen = answers[question.id]
                val correctText = question.options.getOrNull(question.correctIndex).orEmpty()
                val feedback = TextView(container.context).apply {
                    text = context.getString(R.string.exercise_correct_answer_format, correctText) +
                        (question.explanation?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: "")
                    textSize = 12f
                    setPadding(0, 4, 0, 0)
                    setTextColor(if (chosen == question.correctIndex) correctColor(container) else incorrectColor(container))
                }
                block.addView(feedback)
            }

            container.addView(block)
        }
    }

    /**
     * TRUE / FALSE / NOT GIVEN statements — shared by the standalone
     * [TrueFalseViewHolder] drill and the TFNG group inside a full
     * [Exercise.ReadingComprehension] section, so both read and behave
     * identically. [startNumber] numbers the statements continuously with
     * whatever groups came before them (0 = unnumbered).
     */
    private fun renderTrueFalseStatements(
        container: LinearLayout,
        statements: List<TrueFalseStatement>,
        exerciseId: String,
        startNumber: Int = 0,
        style: TrueFalseStyle = TrueFalseStyle.TRUE_FALSE_NOT_GIVEN
    ) {
        container.removeAllViews()
        val answers = trueFalseAnswers.getOrPut(exerciseId) { HashMap() }
        // Options in a fixed, ID-stable order — used as the RadioButton
        // id below so "which option is checked" survives rebinding. The
        // stored VALUE is the same three-way enum either way; only the
        // labels differ, since YES/NO/NOT GIVEN asks about the writer's
        // views where TRUE/FALSE asks about facts (see TrueFalseStyle).
        val yesNo = style == TrueFalseStyle.YES_NO_NOT_GIVEN
        val options = listOf(
            TrueFalseAnswer.TRUE to container.context.getString(
                if (yesNo) R.string.exercise_true_false_yes else R.string.exercise_true_false_true
            ),
            TrueFalseAnswer.FALSE to container.context.getString(
                if (yesNo) R.string.exercise_true_false_no else R.string.exercise_true_false_false
            ),
            TrueFalseAnswer.NOT_GIVEN to container.context.getString(R.string.exercise_true_false_not_given)
        )

        statements.forEachIndexed { si, statement ->
            val block = LinearLayout(container.context).apply {
                orientation = LinearLayout.VERTICAL
                val top = if (si == 0) 0 else container.resources.getDimensionPixelSize(R.dimen.spacing_m)
                setPadding(0, top, 0, 0)
            }
            val statementText = TextView(container.context).apply {
                val cleanStatement = cleanQuestionText(statement.statement)
                text = if (startNumber > 0) {
                    "${context.getString(R.string.exercise_question_number_format, startNumber + si)} $cleanStatement"
                } else {
                    cleanStatement
                }
                setTextColor(primaryColor(container))
                textSize = 14f
            }
            block.addView(statementText)

            val group = RadioGroup(container.context).apply {
                orientation = RadioGroup.VERTICAL
                isEnabled = !checked
                setPadding(0, 4, 0, 0)
            }
            val selected = answers[statement.id]
            options.forEachIndexed { optionIndex, (option, label) ->
                val button = RadioButton(container.context).apply {
                    id = optionIndex
                    text = label
                    isEnabled = !checked
                    isChecked = selected == option
                    setTextColor(
                        when {
                            !checked -> primaryColor(container)
                            option == statement.answer -> correctColor(container)
                            option == selected -> incorrectColor(container)
                            else -> primaryColor(container)
                        }
                    )
                }
                group.addView(button)
            }
            group.setOnCheckedChangeListener { _, checkedId ->
                if (checkedId != -1) answers[statement.id] = options[checkedId].first
            }
            block.addView(group)

            // Why NOT GIVEN isn't FALSE (and vice versa) is the whole
            // skill this type tests, so review shows the reasoning here
            // exactly as every other type does — it was the one type
            // that revealed nothing but a colour.
            if (checked) {
                val correctLabel = options.first { it.first == statement.answer }.second
                val feedback = TextView(container.context).apply {
                    text = context.getString(R.string.exercise_correct_answer_format, correctLabel) +
                        (statement.explanation?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: "")
                    textSize = 12f
                    setPadding(0, 4, 0, 0)
                    setTextColor(if (selected == statement.answer) correctColor(container) else incorrectColor(container))
                }
                block.addView(feedback)
            }

            container.addView(block)
        }
    }

    /**
     * One question group's header inside a reading section — "Questions
     * 8-13" plus that group's own rubric, which for note completion
     * carries the answer-length rule ("ONE WORD ONLY") that is part of
     * the task rather than decoration.
     */
    private fun addGroupHeader(parent: LinearLayout, firstNumber: Int, count: Int, instruction: String, isFirstGroup: Boolean) {
        val header = TextView(parent.context).apply {
            text = if (count == 1) {
                context.getString(R.string.exercise_question_single_format, firstNumber)
            } else {
                context.getString(R.string.exercise_questions_range_format, firstNumber, firstNumber + count - 1)
            }
            setTextColor(context.appAccentColor())
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = if (isFirstGroup) 0 else parent.resources.getDimensionPixelSize(R.dimen.spacing_l)
            }
        }
        parent.addView(header)
        parent.addView(
            TextView(parent.context).apply {
                text = instruction
                setTextColor(primaryColor(parent))
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = parent.resources.getDimensionPixelSize(R.dimen.spacing_xs)
                    bottomMargin = parent.resources.getDimensionPixelSize(R.dimen.spacing_s)
                }
            }
        )
    }

    /**
     * A matching group: the lettered option bank once at the top, then
     * each item with a dropdown of letters.
     *
     * A dropdown rather than a radio list because the bank is shared
     * and long — eight candidate headings against five paragraphs would
     * be forty radio buttons, which is unreadable and nothing like the
     * paper, where the bank is printed once in a box and the candidate
     * writes a letter next to each item.
     *
     * Answers reuse [comprehensionAnswers] (exerciseId -> itemId ->
     * chosen index): matching is "pick one of N by index" exactly as
     * multiple choice is, so it needs no state of its own, and scoring,
     * saving and review all work unchanged.
     */
    private fun renderMatchingGroup(
        container: LinearLayout,
        group: com.linguacall.app.model.MatchingGroup,
        exerciseId: String,
        startNumber: Int
    ) {
        container.removeAllViews()
        val answers = comprehensionAnswers.getOrPut(exerciseId) { HashMap() }

        // The bank, printed once.
        val bank = LinearLayout(container.context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            val pad = (12 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        group.options.forEachIndexed { index, option ->
            bank.addView(
                TextView(container.context).apply {
                    text = "${optionLetter(index)}  $option"
                    setTextColor(primaryColor(container))
                    textSize = 14f
                    setPadding(0, if (index == 0) 0 else 6, 0, 0)
                }
            )
        }
        container.addView(bank)
        container.addView(
            TextView(container.context).apply {
                setText(
                    if (group.optionsUsedOnce) R.string.exercise_matching_use_once else R.string.exercise_matching_may_repeat
                )
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = container.resources.getDimensionPixelSize(R.dimen.spacing_xs)
                }
            }
        )

        group.items.forEachIndexed { index, item ->
            val block = LinearLayout(container.context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = container.resources.getDimensionPixelSize(R.dimen.spacing_m)
                }
            }
            block.addView(
                TextView(container.context).apply {
                    text = "${context.getString(R.string.exercise_question_number_format, startNumber + index)} ${cleanQuestionText(item.prompt)}"
                    setTextColor(primaryColor(container))
                    textSize = 14f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                }
            )

            var chosen = answers[item.id]
            val selector = LinearLayout(container.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_input_field)
                foreground = ContextCompat.getDrawable(context, R.drawable.bg_ripple_rounded_12)
                clipToOutline = true
                isClickable = !checked
                isFocusable = !checked
                alpha = if (checked) 0.75f else 1f
                setPadding(
                    (14 * resources.displayMetrics.density).toInt(),
                    (2 * resources.displayMetrics.density).toInt(),
                    (8 * resources.displayMetrics.density).toInt(),
                    (2 * resources.displayMetrics.density).toInt()
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (52 * resources.displayMetrics.density).toInt()
                ).apply {
                    topMargin = container.resources.getDimensionPixelSize(R.dimen.spacing_xs)
                }
            }
            val selectedText = TextView(container.context).apply {
                text = chosen?.let { i -> "${optionLetter(i)}  ${group.options.getOrNull(i).orEmpty()}" }
                    ?: container.context.getString(R.string.exercise_matching_choose)
                setTextColor(if (chosen == null) ContextCompat.getColor(context, R.color.text_hint) else primaryColor(container))
                textSize = 14f
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val chevron = ImageView(container.context).apply {
                setImageResource(R.drawable.ic_expand_more)
                imageTintList = ContextCompat.getColorStateList(context, R.color.text_secondary)
                layoutParams = LinearLayout.LayoutParams(
                    (24 * resources.displayMetrics.density).toInt(),
                    (24 * resources.displayMetrics.density).toInt()
                )
            }
            selector.addView(selectedText)
            selector.addView(chevron)

            selector.setOnClickListener {
                if (checked) return@setOnClickListener
                val labels = group.options.mapIndexed { i, text ->
                    "${optionLetter(i)}  ${text.take(MATCHING_LABEL_CHARS)}"
                }.toTypedArray()
                val dialog = MaterialAlertDialogBuilder(container.context)
                    .setTitle(R.string.exercise_matching_choose)
                    .setSingleChoiceItems(labels, chosen ?: -1) { _, which ->
                        chosen = which
                        answers[item.id] = which
                        selectedText.text = labels[which]
                        selectedText.setTextColor(primaryColor(container))
                        // Keep the picker open: selection is a state change, not a close action.
                        // The learner closes it with Cancel or the system Back button.
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .create()
                dialog.setOnShowListener {
                    dialog.window?.decorView?.apply {
                        alpha = 0f
                        scaleX = 0.96f
                        scaleY = 0.96f
                        animate()
                            .alpha(1f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(180L)
                            .setInterpolator(android.view.animation.DecelerateInterpolator())
                            .start()
                    }
                }
                dialog.show()
            }
            block.addView(selector)

            if (checked) {
                block.addView(
                    TextView(container.context).apply {
                        val correctText = "${optionLetter(item.correctOptionIndex)}  ${group.options.getOrNull(item.correctOptionIndex).orEmpty()}"
                        text = context.getString(R.string.exercise_correct_answer_format, correctText) +
                            (item.explanation?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: "")
                        textSize = 12f
                        setPadding(0, 4, 0, 0)
                        setTextColor(if (chosen == item.correctOptionIndex) correctColor(container) else incorrectColor(container))
                    }
                )
            }
            container.addView(block)
        }
    }

    /** A, B, C … — the bank's labels, the way a paper prints them. */
    private fun optionLetter(index: Int): String = ('A' + index).toString()

    /**
     * Short-answer questions: a question and a text box, under a stated
     * word limit. Styled like [renderNoteBlanks] so the two typed task
     * types look like one family, but with no "___" — the question is a
     * question, not a sentence with a hole in it.
     */
    private fun renderShortAnswers(
        container: LinearLayout,
        items: List<com.linguacall.app.model.ShortAnswerItem>,
        startNumber: Int
    ) {
        container.removeAllViews()
        items.forEachIndexed { index, item ->
            val card = LinearLayout(container.context).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                val pad = (14 * resources.displayMetrics.density).toInt()
                setPadding(pad, pad, pad, pad)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = container.resources.getDimensionPixelSize(if (index == 0) R.dimen.spacing_s else R.dimen.spacing_m)
                }
            }
            card.addView(
                TextView(container.context).apply {
                    text = "${context.getString(R.string.exercise_question_number_format, startNumber + index)} ${cleanQuestionText(item.prompt)}"
                    setTextColor(primaryColor(container))
                    textSize = 15f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                }
            )
            val correct = matchesAny(textAnswers[item.id], item.correctAnswers)
            card.addView(answerInput(container, item.id, correct))
            if (checked) {
                card.addView(
                    TextView(container.context).apply {
                        text = context.getString(R.string.exercise_correct_answer_format, item.correctAnswers.firstOrNull().orEmpty()) +
                            (item.explanation?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: "")
                        textSize = 13f
                        setPadding(0, container.resources.getDimensionPixelSize(R.dimen.spacing_s), 0, 0)
                        setTextColor(if (correct) correctColor(container) else incorrectColor(container))
                    }
                )
            }
            container.addView(card)
        }
    }

    /**
     * The shared styled text box behind both typed task types (note
     * completion and short answer) — one definition, so a gap and a
     * short answer can never drift apart visually or behaviourally.
     */
    private fun answerInput(container: LinearLayout, answerId: String, correct: Boolean): EditText =
        EditText(container.context).apply {
            setText(textAnswers[answerId].orEmpty())
            isEnabled = !checked
            setBackgroundResource(R.drawable.bg_input_field)
            hint = context.getString(R.string.exercise_answer_hint)
            setHintTextColor(ContextCompat.getColor(context, R.color.text_hint))
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            maxLines = 1
            val paddingH = (14 * resources.displayMetrics.density).toInt()
            val paddingV = (10 * resources.displayMetrics.density).toInt()
            setPadding(paddingH, paddingV, paddingH, paddingV)
            textSize = 14f
            setTextColor(if (!checked) primaryColor(container) else if (correct) correctColor(container) else incorrectColor(container))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = container.resources.getDimensionPixelSize(R.dimen.spacing_s)
            }
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable?) {
                    textAnswers[answerId] = s?.toString().orEmpty()
                }
            })
        }

    /**
     * The table, flow-chart, plan or summary frame a completion task
     * sits inside, rendered as preformatted monospace text — the app
     * draws no grids, so a text layout is how a table keeps its shape.
     */
    private fun addPreamble(container: LinearLayout, text: String?) {
        if (text.isNullOrBlank()) return
        container.addView(
            TextView(container.context).apply {
                this.text = normalizeExamPreamble(text)
                setTextColor(primaryColor(container))
                textSize = 13f
                typeface = android.graphics.Typeface.MONOSPACE
                includeFontPadding = true
                setLineSpacing((2 * resources.displayMetrics.density), 1f)
                setBackgroundResource(R.drawable.bg_card)
                val pad = (12 * resources.displayMetrics.density).toInt()
                setPadding(pad, pad, pad, pad)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = container.resources.getDimensionPixelSize(R.dimen.spacing_s)
                }
            }
        )
    }

    /**
     * One question group inside a section — a heading ("Questions 8-13"),
     * the group's rubric, and its items — as handed to [renderGroups].
     * [instruction] may be null, in which case [defaultInstructionRes] is
     * used: a generated section normally supplies its own rubric, but a
     * section that didn't must still tell the learner what to do.
     */
    private class QuestionGroup(
        val size: Int,
        val instruction: String?,
        val defaultInstructionRes: Int,
        val render: (LinearLayout, Int) -> Unit
    )

    /**
     * Lays out a passage's or script's question groups into [container],
     * numbering them continuously from 1 across the whole section — so
     * the learner sees "Questions 1-7" then "Questions 8-13" over one
     * text, as a real exam paper presents it. Empty groups are skipped
     * without consuming numbers.
     *
     * Each group gets its own sub-container because the individual
     * renderers ([renderNoteBlanks] and friends) each clear the view
     * they're given.
     */
    private fun renderGroups(container: LinearLayout, groups: List<QuestionGroup>, firstQuestionNumber: Int = 1) {
        container.removeAllViews()
        var next = firstQuestionNumber
        groups.forEach { group ->
            if (group.size == 0) return@forEach
            addGroupHeader(
                parent = container,
                firstNumber = next,
                count = group.size,
                instruction = group.instruction?.takeIf { it.isNotBlank() }
                    ?: container.context.getString(group.defaultInstructionRes),
                isFirstGroup = next == firstQuestionNumber
            )
            val body = LinearLayout(container.context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            container.addView(body)
            group.render(body, next)
            next += group.size
        }
    }

    private inner class SingleChoiceViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val prompt: TextView = view.findViewById(R.id.exercisePrompt)
        private val group: RadioGroup = view.findViewById(R.id.exerciseOptionsGroup)
        private val feedback: TextView = view.findViewById(R.id.exerciseFeedbackText)

        fun bind(exercise: Exercise.SingleChoice) {
            prompt.text = exercise.prompt
            // Detach the PREVIOUS bind's listener before touching the group:
            // this holder is recycled, so its listener still points at
            // whatever exercise it showed last, and RadioGroup.addView of an
            // already-checked button fires the attached listener — which
            // would write this exercise's option index into that other
            // exercise's answer. clearCheck() then resets the group's own
            // stale checked id, which removeAllViews() leaves behind.
            group.setOnCheckedChangeListener(null)
            group.removeAllViews()
            group.clearCheck()
            group.isEnabled = !checked
            val selected = singleChoiceAnswers[exercise.id]
            exercise.options.forEachIndexed { index, option ->
                val button = RadioButton(itemView.context).apply {
                    id = index
                    text = option
                    isEnabled = !checked
                    isChecked = selected == index
                    setTextColor(
                        when {
                            !checked -> primaryColor(itemView)
                            index == exercise.correctIndex -> correctColor(itemView)
                            index == selected -> incorrectColor(itemView)
                            else -> primaryColor(itemView)
                        }
                    )
                }
                group.addView(button)
            }
            group.setOnCheckedChangeListener { _, checkedId ->
                if (checkedId != -1) singleChoiceAnswers[exercise.id] = checkedId
            }
            feedback.isVisible = checked
            val correctText = exercise.options.getOrNull(exercise.correctIndex).orEmpty()
            feedback.text = itemView.context.getString(R.string.exercise_correct_answer_format, correctText) +
                (exercise.explanation?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: "")
            feedback.setTextColor(if (selected == exercise.correctIndex) correctColor(itemView) else incorrectColor(itemView))
        }
    }

    private inner class MultipleChoiceViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val prompt: TextView = view.findViewById(R.id.exercisePrompt)
        private val group: LinearLayout = view.findViewById(R.id.exerciseOptionsGroup)
        private val feedback: TextView = view.findViewById(R.id.exerciseFeedbackText)

        fun bind(exercise: Exercise.MultipleChoice) {
            prompt.text = exercise.prompt
            group.removeAllViews()
            val selected = multipleChoiceAnswers.getOrPut(exercise.id) { mutableSetOf() }
            exercise.options.forEachIndexed { index, option ->
                val box = CheckBox(itemView.context).apply {
                    text = option
                    isEnabled = !checked
                    isChecked = selected.contains(index)
                    setTextColor(
                        when {
                            !checked -> primaryColor(itemView)
                            exercise.correctIndices.contains(index) -> correctColor(itemView)
                            selected.contains(index) -> incorrectColor(itemView)
                            else -> primaryColor(itemView)
                        }
                    )
                    setOnCheckedChangeListener { _, isChecked ->
                        if (isChecked) selected.add(index) else selected.remove(index)
                    }
                }
                group.addView(box)
            }
            feedback.isVisible = checked
            val correctText = exercise.correctIndices.sorted().mapNotNull { exercise.options.getOrNull(it) }.joinToString(", ")
            feedback.text = itemView.context.getString(R.string.exercise_correct_answer_format, correctText) +
                (exercise.explanation?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: "")
            feedback.setTextColor(if (selected == exercise.correctIndices) correctColor(itemView) else incorrectColor(itemView))
        }
    }

    private inner class FillViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val prompt: TextView = view.findViewById(R.id.exercisePrompt)
        private val baseWordHint: TextView = view.findViewById(R.id.exerciseBaseWordHint)
        private val input: EditText = view.findViewById(R.id.exerciseAnswerInput)
        private val feedback: TextView = view.findViewById(R.id.exerciseFeedbackText)

        /**
         * Which exercise this recycled row currently shows — the single
         * `TextWatcher` added once below reads this at keystroke time
         * rather than each [bindCommon] adding (and stacking) a new one.
         */
        private var currentId: String? = null

        init {
            input.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable?) {
                    currentId?.let { textAnswers[it] = s?.toString().orEmpty() }
                }
            })
        }

        fun bindWordForm(exercise: Exercise.WordForm) {
            // The base word is now embedded directly in promptTemplate
            // itself, right after the blank — e.g. "___ (child)" — per
            // the generation prompt, so this separate hint would just
            // repeat it a second time.
            baseWordHint.isVisible = false
            bindCommon(exercise.id, exercise.promptTemplate, exercise.correctAnswers, exercise.explanation)
        }

        fun bindFillBlank(exercise: Exercise.FillBlank) {
            baseWordHint.isVisible = false
            bindCommon(exercise.id, exercise.promptTemplate, exercise.correctAnswers, exercise.explanation)
        }

        private fun bindCommon(id: String, template: String, correctAnswers: List<String>, explanation: String?) {
            currentId = id
            prompt.text = template.replace(BLANK, BLANK_DISPLAY)
            input.setText(textAnswers[id].orEmpty())
            input.isEnabled = !checked

            val correct = matchesAny(textAnswers[id], correctAnswers)
            input.setTextColor(if (!checked) primaryColor(itemView) else if (correct) correctColor(itemView) else incorrectColor(itemView))
            feedback.isVisible = checked
            feedback.text = itemView.context.getString(R.string.exercise_correct_answer_format, correctAnswers.firstOrNull().orEmpty()) +
                (explanation?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: "")
            feedback.setTextColor(if (correct) correctColor(itemView) else incorrectColor(itemView))
        }
    }

    /**
     * A whole reading section: title, passage, then each question group
     * the section carries, in the fixed order note completion ->
     * multiple choice -> True/False/Not Given, numbered continuously so
     * the learner sees "Questions 1-7" and "Questions 8-13" over one
     * text, the way a real exam paper presents it.
     *
     * Every group goes into the one container from the layout, each in
     * its own sub-LinearLayout — the existing group renderers each clear
     * the container they're given, so they need a container of their own
     * rather than the shared one.
     */
    private inner class ReadingViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val title: TextView = view.findViewById(R.id.exercisePassageTitle)
        private val passage: TextView = view.findViewById(R.id.exercisePassage)
        private val groupsContainer: LinearLayout = view.findViewById(R.id.exerciseQuestionsContainer)

        fun bind(exercise: Exercise.ReadingComprehension) {
            title.isVisible = !exercise.title.isNullOrBlank()
            title.text = exercise.title.orEmpty()
            passage.text = exercise.passage
            // Completion, then matching, then multiple choice, then
            // short answer, then the True/False judgement — the order a
            // real paper works through a passage, and the order the
            // questions are numbered in.
            renderGroups(
                groupsContainer,
                buildList {
                    add(
                        QuestionGroup(exercise.gaps.size, exercise.gapInstruction, R.string.exercise_reading_gaps_default_instruction) { body, from ->
                            addPreamble(body, exercise.gapPreamble)
                            val gapsBody = LinearLayout(body.context).apply { orientation = LinearLayout.VERTICAL }
                            body.addView(gapsBody)
                            renderNoteBlanks(gapsBody, exercise.gaps, startNumber = from, showLabel = false)
                        }
                    )
                    exercise.matching.forEach { group ->
                        add(
                            QuestionGroup(group.items.size, group.instruction, R.string.exercise_matching_default_instruction) { body, from ->
                                renderMatchingGroup(body, group, exercise.id, from)
                            }
                        )
                    }
                    add(
                        QuestionGroup(exercise.questions.size, exercise.questionInstruction, R.string.exercise_reading_questions_default_instruction) { body, from ->
                            renderComprehensionQuestions(body, exercise.questions, exercise.id, startNumber = from)
                        }
                    )
                    add(
                        QuestionGroup(exercise.shortAnswers.size, exercise.shortAnswerInstruction, R.string.exercise_short_answer_default_instruction) { body, from ->
                            renderShortAnswers(body, exercise.shortAnswers, startNumber = from)
                        }
                    )
                    add(
                        QuestionGroup(
                            exercise.statements.size,
                            exercise.statementInstruction,
                            if (exercise.statementStyle == TrueFalseStyle.YES_NO_NOT_GIVEN) {
                                R.string.exercise_reading_yesno_default_instruction
                            } else {
                                R.string.exercise_reading_statements_default_instruction
                            }
                        ) { body, from ->
                            renderTrueFalseStatements(body, exercise.statements, exercise.id, startNumber = from, style = exercise.statementStyle)
                        }
                    )
                },
                firstQuestionNumber = questionStartNumber
            )
        }
    }

    private inner class TrueFalseViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val passage: TextView = view.findViewById(R.id.exercisePassage)
        private val statementsContainer: LinearLayout = view.findViewById(R.id.exerciseStatementsContainer)

        fun bind(exercise: Exercise.TrueFalseSet) {
            passage.text = exercise.passage
            renderTrueFalseStatements(statementsContainer, exercise.statements, exercise.id)
        }
    }

    private inner class WritingViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val taskTypeLabel: TextView = view.findViewById(R.id.exerciseWritingTaskType)
        private val prompt: TextView = view.findViewById(R.id.exercisePrompt)
        private val hint: TextView = view.findViewById(R.id.exerciseWritingHint)
        private val figureView: WritingFigureView = view.findViewById(R.id.exerciseWritingFigure)
        private val input: EditText = view.findViewById(R.id.exerciseAnswerInput)
        private val feedback: TextView = view.findViewById(R.id.exerciseFeedbackText)

        private var currentId: String? = null

        init {
            input.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable?) {
                    currentId?.let { textAnswers[it] = s?.toString().orEmpty() }
                }
            })
        }

        fun bind(exercise: Exercise.WritingTask) {
            currentId = exercise.id
            taskTypeLabel.setText(
                if (exercise.taskType == WritingTaskType.TASK1_DATA_DESCRIPTION) {
                    R.string.exercise_writing_task1_label
                } else {
                    R.string.exercise_writing_task2_label
                }
            )
            prompt.text = exercise.prompt
            figureView.isVisible = exercise.figure != null
            figureView.figure = exercise.figure
            hint.text = itemView.context.getString(R.string.exercise_writing_min_words_format, exercise.minWords)
            input.setText(textAnswers[exercise.id].orEmpty())
            input.isEnabled = !checked

            val attempted = wordCount(textAnswers[exercise.id]) >= exercise.minWords
            feedback.isVisible = checked
            feedback.text = if (exercise.sampleAnswer.isNullOrBlank()) {
                itemView.context.getString(if (attempted) R.string.exercise_writing_done else R.string.exercise_writing_too_short_format, exercise.minWords)
            } else {
                itemView.context.getString(R.string.exercise_writing_sample_format, exercise.sampleAnswer)
            }
            feedback.setTextColor(if (attempted) correctColor(itemView) else incorrectColor(itemView))
        }
    }

    private inner class ListeningViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val playButton: ImageView = view.findViewById(R.id.exerciseListeningPlayButton)
        private val loading: ProgressBar = view.findViewById(R.id.exerciseListeningLoading)
        private val seekBar: SeekBar = view.findViewById(R.id.exerciseListeningSeekBar)
        private val timeText: TextView = view.findViewById(R.id.exerciseListeningTime)
        private val title: TextView = view.findViewById(R.id.exerciseListeningTitle)
        private val groupsContainer: LinearLayout = view.findViewById(R.id.exerciseQuestionsContainer)
        /** Unused now that both task groups are laid out together in [groupsContainer], and kept hidden so the old layout still inflates. */
        private val legacyBlanksContainer: LinearLayout = view.findViewById(R.id.exerciseBlanksContainer)

        private var exerciseId: String? = null
        private var durationMs = 0
        private var userIsDragging = false
        private val progressHandler = Handler(Looper.getMainLooper())

        init {
            // bg_call_center's baked-in gradient is only the DEFAULT
            // theme's look (see AccentTheme.solidOrb) — every other theme
            // needs its flat colour instead, same as the Call tab's own
            // button (HomeFragment.applyOrbTheme).
            playButton.background = playButton.context.buildOrbBackground(SettingsRepository(playButton.context).accentTheme)
        }
        private val progressRunnable = object : Runnable {
            override fun run() {
                val id = exerciseId ?: return
                val info = listeningPlayer.playbackInfo(id) ?: return
                if (!userIsDragging) renderProgress(info.positionMs, info.durationMs)
                if (info.isPlaying) progressHandler.postDelayed(this, 250L)
            }
        }

        private fun formatMs(ms: Int): String {
            val totalSeconds = ms / 1000
            return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
        }

        private fun renderProgress(positionMs: Int, durationMs: Int) {
            timeText.text = "${formatMs(positionMs)} / ${formatMs(durationMs)}"
            seekBar.progress = if (durationMs > 0) (positionMs * 1000L / durationMs).toInt() else 0
        }

        private fun showPlayIcon() {
            loading.isVisible = false
            playButton.isVisible = true
            playButton.setImageResource(R.drawable.ic_play)
        }

        private fun showPauseIcon() {
            loading.isVisible = false
            playButton.isVisible = true
            playButton.setImageResource(R.drawable.ic_pause)
        }

        private fun showLoading() {
            playButton.isVisible = false
            loading.isVisible = true
        }

        private fun startUpdates() {
            progressHandler.removeCallbacks(progressRunnable)
            progressHandler.post(progressRunnable)
        }

        fun stopUpdates() {
            progressHandler.removeCallbacks(progressRunnable)
        }

        fun bind(exercise: Exercise.ListeningTask) {
            title.isVisible = !exercise.title.isNullOrBlank()
            title.text = exercise.title.orEmpty()
            legacyBlanksContainer.isVisible = false
            // Note completion first, then multiple choice — the order a
            // real Listening part puts them in, numbered continuously as
            // one run of questions across the whole recording.
            renderGroups(
                groupsContainer,
                buildList {
                    add(
                        QuestionGroup(exercise.blanks.size, exercise.blankInstruction, R.string.exercise_listening_blanks_default_instruction) { body, from ->
                            // The form, table, plan or map the gaps belong to.
                            addPreamble(body, exercise.blankPreamble)
                            val blanksBody = LinearLayout(body.context).apply { orientation = LinearLayout.VERTICAL }
                            body.addView(blanksBody)
                            renderNoteBlanks(blanksBody, exercise.blanks, startNumber = from, showLabel = false)
                        }
                    )
                    exercise.matching.forEach { group ->
                        add(
                            QuestionGroup(group.items.size, group.instruction, R.string.exercise_matching_default_instruction) { body, from ->
                                renderMatchingGroup(body, group, exercise.id, from)
                            }
                        )
                    }
                    add(
                        QuestionGroup(exercise.questions.size, exercise.questionInstruction, R.string.exercise_reading_questions_default_instruction) { body, from ->
                            renderComprehensionQuestions(body, exercise.questions, exercise.id, startNumber = from)
                        }
                    )
                    add(
                        QuestionGroup(exercise.shortAnswers.size, exercise.shortAnswerInstruction, R.string.exercise_short_answer_default_instruction) { body, from ->
                            renderShortAnswers(body, exercise.shortAnswers, startNumber = from)
                        }
                    )
                },
                firstQuestionNumber = questionStartNumber
            )
            stopUpdates()
            exerciseId = exercise.id
            seekBar.setOnSeekBarChangeListener(null)
            seekBar.progress = 0

            val info = listeningPlayer.playbackInfo(exercise.id)
            if (info != null) {
                durationMs = info.durationMs
                seekBar.isEnabled = true
                renderProgress(info.positionMs, info.durationMs)
                if (info.isPlaying) {
                    showPauseIcon()
                    startUpdates()
                } else {
                    showPlayIcon()
                }
            } else {
                durationMs = 0
                seekBar.isEnabled = false
                timeText.text = itemView.context.getString(R.string.exercise_listening_time_placeholder)
                showPlayIcon()
            }

            seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser && durationMs > 0) timeText.text = "${formatMs((progress / 1000.0 * durationMs).toInt())} / ${formatMs(durationMs)}"
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) {
                    userIsDragging = true
                }

                override fun onStopTrackingTouch(seekBar: SeekBar) {
                    userIsDragging = false
                    val id = exerciseId ?: return
                    if (durationMs > 0) listeningPlayer.seekTo(id, (seekBar.progress / 1000.0 * durationMs).toInt())
                }
            })

            playButton.setOnClickListener {
                val id = exerciseId ?: return@setOnClickListener
                val current = listeningPlayer.playbackInfo(id)
                when {
                    current == null -> {
                        showLoading()
                        listeningPlayer.play(
                            exerciseId = id,
                            script = exercise.script,
                            onReady = { readyDurationMs ->
                                durationMs = readyDurationMs
                                seekBar.isEnabled = true
                                showPauseIcon()
                                startUpdates()
                                onListeningAudioReady()
                            },
                            onError = {
                                showPlayIcon()
                                seekBar.isEnabled = false
                            },
                            onFinished = {
                                stopUpdates()
                                showPlayIcon()
                                renderProgress(0, durationMs)
                            }
                        )
                    }
                    current.isPlaying -> {
                        listeningPlayer.pause(id)
                        stopUpdates()
                        showPlayIcon()
                    }
                    else -> {
                        listeningPlayer.resume(id)
                        showPauseIcon()
                        startUpdates()
                    }
                }
            }
        }
    }

    /** Removes numbering the generator sometimes embeds in a prompt because the UI supplies it. */
    private fun cleanQuestionText(raw: String): String {
        return raw
            .replace(Regex("^\\s*(?:question\\s*)?(?:\\d+(?:\\.\\d+)*[.)]|\\(\\d+(?:\\.\\d+)*\\))\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(\\d+(?:\\.\\d+)*\\)\\s*$"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /** Makes generated exam note frames readable without changing their meaning. */
    private fun normalizeExamPreamble(raw: String): String = raw
        .lineSequence()
        .map { line ->
            line.trimEnd()
                .replace(Regex("^\\s*-\\s+"), "- ")
                .replace(Regex("^\\s*\\*\\s*"), "* ")
                .replace(Regex("[ \t]+"), " ")
        }
        .joinToString("\n")
        .trim()

    private companion object {
        const val BLANK = "___"
        const val BLANK_DISPLAY = "_____"
        /** A matching dropdown shows the letter plus enough of the option to recognise it; the full bank is printed above, so the row doesn't need to repeat a whole heading. */
        const val MATCHING_LABEL_CHARS = 60
    }
}
