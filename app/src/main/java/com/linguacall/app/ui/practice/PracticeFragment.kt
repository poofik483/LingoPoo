package com.linguacall.app.ui.practice

import android.content.Intent
import android.media.MediaPlayer
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.linguacall.app.MainActivity
import com.linguacall.app.R
import com.linguacall.app.data.ApiKeyStore
import com.linguacall.app.data.ApiProvider
import com.linguacall.app.data.SettingsRepository
import com.linguacall.app.data.network.ListeningSpeech
import com.linguacall.app.data.network.PracticeAiClient
import com.linguacall.app.data.pool.TaskPool
import com.linguacall.app.model.AssessmentMode
import com.linguacall.app.model.Exercise
import com.linguacall.app.model.ExerciseSet
import com.linguacall.app.model.PracticeSkill
import com.linguacall.app.model.skill
import com.linguacall.app.ui.common.applyTopInsetOnly
import com.linguacall.app.ui.exam.ExamActivity
import com.linguacall.app.ui.exam.ExamResultsActivity
import com.linguacall.app.ui.exam.FinalExamActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * The "Practice" tab: AI-generated exercises only, organized into skill
 * sections ([PracticeSkill]) — Grammar/Tests, Correct Form, Reading,
 * Writing/Spelling, True/False, Listening — built from
 * [SettingsRepository.level] (the learner's own self-reported guess),
 * [SettingsRepository.currentCefrEstimate] (the AI's own latest estimate,
 * set from `CallActivity` after a call — takes over from the self-report
 * once it exists) and [SettingsRepository.topWeaknessTags] (what's been
 * missed before).
 *
 * The old scripted, topic-based chat ([PracticeAdapter]/
 * [com.linguacall.app.data.PracticeContentRepository]) is no longer
 * presented here — Practice is AI-generated practice only. Those classes
 * are left in place (unused) rather than deleted, in case a future screen
 * wants them.
 *
 * States, entirely driven by [refreshPersonalizedState]:
 * - **locked** — no [SettingsRepository.currentCefrEstimate] yet, no
 *   generation in flight: have a first call.
 * - **generating** — [SettingsRepository.isGeneratingExercises] is true,
 *   whether that's `CallActivity` finishing a call in the background or
 *   this fragment's own [generateExercises] — a real loading state.
 *   [pollJob] (started whenever this state is entered) is what lets this
 *   screen notice a background generation finishing without the learner
 *   navigating away and back.
 * - **empty** — an estimate exists, nothing is generating, no set exists
 *   yet (e.g. a first generation failed) — manual "Generate" fallback.
 * - **skill grid** — [currentExerciseSet] has something; one row per
 *   [PracticeSkill] showing how many of the current set's exercises
 *   belong to it (can be zero — a set doesn't have to cover every skill
 *   every time, see `PracticeAiClient`'s "don't always generate the same
 *   amount of every type" guidance).
 * - **skill detail** ([selectedSkill] non-null) — that skill's exercises
 *   from the current set, or, if there are none yet, an inline "Generate"
 *   scoped to just that skill (see [generateExercises]'s `skill` param) —
 *   the result is merged into the existing set ([mergeSkillResult]),
 *   never discarding other skills' already-generated content.
 */
class PracticeFragment : Fragment(R.layout.fragment_practice) {

    private lateinit var settingsRepository: SettingsRepository
    private lateinit var apiKeyStore: ApiKeyStore
    private lateinit var exerciseAdapter: ExerciseAdapter

    private var currentExerciseSet: ExerciseSet? = null
    private var answersChecked = false
    private var generationJob: Job? = null

    /** Which Practice section is currently open — null means "showing the skill grid", see the class doc. */
    private var selectedSkill: PracticeSkill? = null

    /** What's currently loaded into [exerciseAdapter] — resubmitting on every refresh (e.g. onResume) would wipe in-progress answers, so this only resubmits when the skill or the underlying set actually changed. */
    private var recyclerBoundSkill: PracticeSkill? = null
    private var recyclerBoundSet: ExerciseSet? = null

    /** Polls [SettingsRepository.isGeneratingExercises] while it's true — see the class doc's "generating" state. */
    private var pollJob: Job? = null

    private var listeningMediaPlayer: MediaPlayer? = null

    /**
     * One cached listening synthesis. [voiceTag] is what it was actually
     * recorded with — engine AND voice, see
     * [ListeningSpeech.currentVoiceTag] — so both a voice change and a
     * switch between SonicTTS and Fish Audio can be told apart from
     * "still current".
     */
    private data class CachedListeningAudio(val voiceTag: String, val file: File)

    /**
     * exerciseId -> its synthesized audio. Loaded from
     * [SettingsRepository.cachedListeningAudioPaths] in [onViewCreated] and
     * kept in sync with it on every change, so leaving the Practice tab —
     * which can recreate this fragment — doesn't throw away audio that's
     * still sitting on disk and force a needless re-synthesis on return.
     * Entries are only ever removed by [pruneListeningAudioCache] (an
     * exercise no longer exists) or by finding a stale voice at play time
     * (see [listeningPlayer]) — never proactively/aggressively.
     */
    private val listeningAudioCache = HashMap<String, CachedListeningAudio>()

    private fun persistListeningAudioCache() {
        settingsRepository.setCachedListeningAudioPaths(
            listeningAudioCache.mapValues { (_, cached) -> cached.voiceTag to cached.file.absolutePath }
        )
    }

    /** The only providers that can generate exercises — same list `HomeFragment` uses for a call's conversation. */
    private val chatProviders = ApiProvider.CHAT_PROVIDERS
    private fun resolveAutoProvider(): ApiProvider? =
        chatProviders.firstOrNull { apiKeyStore.getAllKeys(it).isNotEmpty() }

    /** Which exercise's audio the shared [listeningMediaPlayer] currently has loaded (playing or paused), if any. */
    private var loadedExerciseId: String? = null

    private val listeningPlayer = object : ListeningPlayer {
        override fun play(exerciseId: String, script: String, onReady: (Int) -> Unit, onError: (String) -> Unit, onFinished: () -> Unit) {
            val voiceTag = ListeningSpeech.currentVoiceTag(settingsRepository)
            val cached = listeningAudioCache[exerciseId]
            // Still valid only if it was actually recorded with the
            // engine and voice currently selected — changing either in
            // Settings makes every cached clip stale, since it would
            // otherwise keep playing back in the OLD voice forever.
            // Re-synthesized lazily, the next time this particular
            // passage is opened, rather than all at once the moment the
            // setting changes.
            if (cached != null && cached.voiceTag == voiceTag && cached.file.exists()) {
                loadAudioFile(exerciseId, cached.file, autoStart = true, onReady, onError, onFinished)
                return
            }
            if (cached != null) {
                cached.file.delete()
                listeningAudioCache.remove(exerciseId)
                persistListeningAudioCache()
            }
            viewLifecycleOwner.lifecycleScope.launch {
                when (val result = ListeningSpeech.synthesize(requireContext(), settingsRepository, apiKeyStore, script)) {
                    is ListeningSpeech.Result.Ok -> {
                        listeningAudioCache[exerciseId] = CachedListeningAudio(result.voiceTag, result.file)
                        persistListeningAudioCache()
                        if (view != null) loadAudioFile(exerciseId, result.file, autoStart = true, onReady, onError, onFinished)
                    }
                    is ListeningSpeech.Result.Failed -> onError(getString(R.string.exercise_listening_failed_format, result.reason))
                }
            }
        }

        override fun pause(exerciseId: String) {
            if (loadedExerciseId != exerciseId) return
            listeningMediaPlayer?.let { mp -> if (mp.isPlaying) mp.pause() }
        }

        override fun resume(exerciseId: String) {
            if (loadedExerciseId != exerciseId) return
            listeningMediaPlayer?.start()
        }

        override fun seekTo(exerciseId: String, positionMs: Int) {
            if (loadedExerciseId != exerciseId) return
            listeningMediaPlayer?.seekTo(positionMs)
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

    /** Deletes any cached listening audio whose exercise is no longer in [currentExerciseSet] — see [listeningAudioCache]'s doc. Called from every place that assigns a new set. */
    private fun pruneListeningAudioCache(validExerciseIds: Set<String>) {
        val stale = listeningAudioCache.keys.filter { it !in validExerciseIds }
        if (stale.isEmpty()) return
        for (id in stale) {
            listeningAudioCache.remove(id)?.file?.delete()
        }
        persistListeningAudioCache()
    }

    /** The one place [currentExerciseSet] is ever reassigned — keeps [listeningAudioCache] pruned to match, see its doc. */
    private fun applyExerciseSet(newSet: ExerciseSet?) {
        currentExerciseSet = newSet
        pruneListeningAudioCache(newSet?.exercises?.map { it.id }?.toSet().orEmpty())
    }

    /**
     * A plain [MediaPlayer], not `CallAudioPlayer` — that one carries
     * call-specific amplitude/Visualizer wiring this simple player doesn't
     * need. [autoStart] plays immediately once prepared (fresh playback);
     * pause/resume/seek afterwards reuse this same loaded player instead of
     * reloading, so pausing never restarts from the beginning.
     */
    private fun loadAudioFile(exerciseId: String, file: File, autoStart: Boolean, onReady: (Int) -> Unit, onError: (String) -> Unit, onFinished: () -> Unit) {
        listeningMediaPlayer?.release()
        loadedExerciseId = null
        val player = MediaPlayer()
        listeningMediaPlayer = player
        try {
            player.setDataSource(file.absolutePath)
            player.setOnPreparedListener {
                loadedExerciseId = exerciseId
                onReady(it.duration)
                if (autoStart) it.start()
            }
            player.setOnCompletionListener { mp ->
                mp.seekTo(0)
                onFinished()
            }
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

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        settingsRepository = SettingsRepository(requireContext())
        apiKeyStore = ApiKeyStore(requireContext())

        listeningAudioCache.clear()
        settingsRepository.cachedListeningAudioPaths().forEach { (exerciseId, voiceIdAndPath) ->
            val file = File(voiceIdAndPath.second)
            if (file.exists()) listeningAudioCache[exerciseId] = CachedListeningAudio(voiceIdAndPath.first, file)
        }

        // Only the top inset belongs to this fragment: like Home/Settings,
        // it lives inside MainActivity's fragmentContainer, which is
        // already constrained above bottomNavRoot — and that root already
        // pads bottomNavCard for the system nav bar (see MainActivity).
        applyTopInsetOnly(view.findViewById(R.id.practiceRoot))

        bindPersonalizedMode(view)
    }

    override fun onResume() {
        super.onResume()
        // A call may have finished (or a background generation may still
        // be running) while this tab was hidden — pick that up, and start
        // polling again if generation is still in flight, without
        // requiring the learner to do anything.
        view?.let(::refreshPersonalizedState)
    }

    override fun onDestroyView() {
        pollJob?.cancel()
        pollJob = null
        listeningMediaPlayer?.release()
        listeningMediaPlayer = null
        loadedExerciseId = null
        super.onDestroyView()
    }

    private fun bindPersonalizedMode(view: View) {
        exerciseAdapter = ExerciseAdapter(listeningPlayer)
        view.findViewById<RecyclerView>(R.id.personalizedRecyclerView).apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = exerciseAdapter
        }
        // The fresh adapter above starts empty regardless of what
        // currentExerciseSet/selectedSkill already hold (view recreated
        // on a tab switch) — force a resubmit on the next refresh.
        recyclerBoundSkill = null
        recyclerBoundSet = null

        view.findViewById<View>(R.id.practiceSkillBackButton).setOnClickListener {
            selectedSkill = null
            refreshPersonalizedState(view)
        }
        view.findViewById<Chip>(R.id.personalizedGenerateChip).setOnClickListener { generateExercises(skill = null) }
        view.findViewById<Chip>(R.id.practiceExamStartChip).setOnClickListener {
            startActivity(Intent(requireContext(), ExamActivity::class.java))
        }
        view.findViewById<Chip>(R.id.practiceFinalExamStartChip).setOnClickListener {
            startActivity(Intent(requireContext(), FinalExamActivity::class.java))
        }
        view.findViewById<Chip>(R.id.practiceResultsOpenChip).setOnClickListener {
            startActivity(Intent(requireContext(), ExamResultsActivity::class.java))
        }
        refreshPersonalizedState(view)
    }

    /**
     * Adopts whatever's in [SettingsRepository.currentExerciseSet] if it's
     * newer than what this fragment's own instance already has — the
     * repository is the source of truth, since a set can now appear there
     * from `CallActivity` generating one in the background right after an
     * assessment, not only from this fragment's own [generateExercises].
     */
    private fun syncExerciseSetFromRepository() {
        val persisted = settingsRepository.currentExerciseSet
        if (persisted == currentExerciseSet) return
        // A set can APPEAR here (a call generating one in the background) and it can DISAPPEAR (Reset progress); this fragment is
        // kept alive between tab visits, so without the second half the old exercises stayed on screen after a reset.
        applyExerciseSet(persisted)
        if (persisted == null) selectedSkill = null // no set -> back to the section list
    }

    private fun refreshPersonalizedState(view: View) {
        syncExerciseSetFromRepository()
        val generating = settingsRepository.isGeneratingExercises
        val set = currentExerciseSet ?: EMPTY_SET
        // Unlocked by a completed first call, an estimate, an existing set or any exam result — but not by nothing (fresh install,
        // Reset progress). Once unlocked every section is listed and can be generated by hand, even with no set yet.
        val unlocked = settingsRepository.firstCallCompleted || settingsRepository.currentCefrEstimate != null ||
            currentExerciseSet != null || settingsRepository.examResults.isNotEmpty()

        val messageState = view.findViewById<View>(R.id.personalizedMessageState)
        val loading = view.findViewById<View>(R.id.personalizedLoading)
        val skillGridScroll = view.findViewById<View>(R.id.practiceSkillGridScroll)
        val recycler = view.findViewById<RecyclerView>(R.id.personalizedRecyclerView)
        val detailHeader = view.findViewById<View>(R.id.practiceSkillDetailHeader)
        val title = view.findViewById<TextView>(R.id.personalizedStateTitle)
        val message = view.findViewById<TextView>(R.id.personalizedStateMessage)
        val generateChip = view.findViewById<Chip>(R.id.personalizedGenerateChip)

        messageState.visibility = View.GONE
        loading.visibility = View.GONE
        skillGridScroll.visibility = View.GONE
        recycler.visibility = View.GONE
        detailHeader.visibility = View.GONE

        val skill = selectedSkill
        when {
            generating -> {
                loading.visibility = View.VISIBLE
            }
            !unlocked -> {
                messageState.visibility = View.VISIBLE
                title.text = getString(R.string.practice_personalized_locked_title)
                message.text = getString(R.string.practice_personalized_locked_message)
                generateChip.visibility = View.GONE
            }
            skill == null -> {
                skillGridScroll.visibility = View.VISIBLE
                // Why the automatic generation after a call did not give a set (kept until something succeeds).
                val noteView = view.findViewById<TextView>(R.id.practiceNote)
                val note = settingsRepository.practiceNote
                noteView.text = note.orEmpty()
                noteView.visibility = if (note != null) View.VISIBLE else View.GONE
                view.findViewById<View>(R.id.practiceResultsCard).visibility =
                    if (settingsRepository.examResults.isNotEmpty()) View.VISIBLE else View.GONE
                // An unfinished Final Exam is the one thing on this tab
                // that's waiting for the learner rather than the other way
                // round — say so on the button instead of making them open
                // the screen to find out they left one half-done.
                view.findViewById<Chip>(R.id.practiceFinalExamStartChip).setText(
                    if (settingsRepository.finalExamState != null) R.string.final_exam_entry_resume else R.string.final_exam_entry_start
                )
                populateSkillGrid(view, set)
            }
            else -> {
                detailHeader.visibility = View.VISIBLE
                view.findViewById<TextView>(R.id.practiceSkillDetailTitle).text = getString(skill.labelRes)
                val filtered = set.exercises.filter { it.skill() == skill }
                if (filtered.isEmpty()) {
                    messageState.visibility = View.VISIBLE
                    title.text = getString(skill.labelRes)
                    message.text = getString(R.string.practice_skill_empty_message, getString(skill.labelRes))
                    generateChip.visibility = View.VISIBLE
                    generateChip.text = getString(R.string.practice_skill_generate)
                    generateChip.setOnClickListener { generateExercises(skill = skill) }
                } else {
                    recycler.visibility = View.VISIBLE
                    bindSkillDetailRecycler(set, skill, filtered)
                }
            }
        }
        updateBottomBar(view)
        if (generating) startPolling() else pollJob?.cancel()
    }

    /** Only resubmits the adapter when the skill or the underlying set actually changed — see the field doc on [recyclerBoundSkill]. */
    private fun bindSkillDetailRecycler(set: ExerciseSet, skill: PracticeSkill, filtered: List<Exercise>) {
        if (recyclerBoundSkill == skill && recyclerBoundSet == set) return
        recyclerBoundSkill = skill
        recyclerBoundSet = set
        answersChecked = false
        exerciseAdapter.submit(filtered)
    }

    private fun populateSkillGrid(view: View, set: ExerciseSet) {
        val grid = view.findViewById<android.widget.LinearLayout>(R.id.practiceSkillGrid)
        grid.removeAllViews()
        val inflater = LayoutInflater.from(requireContext())
        val counts = set.exercises.groupingBy { it.skill() }.eachCount()

        PracticeSkill.entries.forEachIndexed { index, skill ->
            // No standalone "divider" layout exists to inflate — SettingsDivider
            // is applied via a style attribute in Settings' own XML, not a
            // reusable file, so it's built directly here instead.
            if (index > 0) {
                grid.addView(
                    View(requireContext()).apply {
                        val heightPx = (1 * resources.displayMetrics.density).toInt().coerceAtLeast(1)
                        layoutParams = android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.MATCH_PARENT, heightPx)
                        setBackgroundColor(androidx.core.content.ContextCompat.getColor(requireContext(), R.color.surface_stroke))
                    }
                )
            }
            val row = inflater.inflate(R.layout.item_practice_skill_row, grid, false)
            // PracticeSkill rows form one rounded card. The first and last rows
            // must use matching corner masks; a middle-row ripple is square
            // and otherwise paints outside the card at the outer corners.
            row.setBackgroundResource(
                when (index) {
                    0 -> R.drawable.bg_settings_row_top
                    PracticeSkill.entries.lastIndex -> R.drawable.bg_settings_row_bottom
                    else -> R.drawable.bg_settings_row_middle
                }
            )
            row.findViewById<TextView>(R.id.skillRowTitle).text = getString(skill.labelRes)
            val count = counts[skill] ?: 0
            row.findViewById<TextView>(R.id.skillRowValue).text =
                if (count > 0) getString(R.string.practice_skill_count_format, count) else getString(R.string.practice_skill_count_empty)
            row.setOnClickListener {
                selectedSkill = skill
                refreshPersonalizedState(view)
            }
            grid.addView(row)
        }
    }

    private fun showGenerating(view: View) {
        view.findViewById<View>(R.id.personalizedMessageState).visibility = View.GONE
        view.findViewById<View>(R.id.practiceSkillGridScroll).visibility = View.GONE
        view.findViewById<View>(R.id.personalizedRecyclerView).visibility = View.GONE
        view.findViewById<View>(R.id.practiceSkillDetailHeader).visibility = View.GONE
        view.findViewById<View>(R.id.personalizedLoading).visibility = View.VISIBLE
        view.findViewById<View>(R.id.personalizedBottomBar).visibility = View.GONE
    }

    /**
     * While [SettingsRepository.isGeneratingExercises] is true, checks
     * back every [POLL_INTERVAL_MS] until it clears (see
     * `CallActivity.launchAssessment`'s `finally`, which guarantees it
     * always does, success or failure), then refreshes — this is what
     * shows generated exercises automatically if the learner is already
     * sitting on this screen while a background generation finishes,
     * without them navigating away and back. A no-op if already polling.
     */
    private fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = viewLifecycleOwner.lifecycleScope.launch {
            while (settingsRepository.isGeneratingExercises) {
                delay(POLL_INTERVAL_MS)
            }
            if (isAdded) view?.let(::refreshPersonalizedState)
        }
    }

    private fun updateBottomBar(view: View) {
        val bar = view.findViewById<View>(R.id.personalizedBottomBar)
        val scoreText = view.findViewById<TextView>(R.id.personalizedScoreText)
        val actionChip = view.findViewById<Chip>(R.id.personalizedActionChip)
        val skill = selectedSkill

        // Only meaningful inside a skill's detail view, with something actually shown — not while generating, on the grid, or on an empty skill (that state uses generateChip instead).
        if (skill == null || currentExerciseSet == null || settingsRepository.isGeneratingExercises || recyclerBoundSkill != skill) {
            bar.visibility = View.GONE
            return
        }
        bar.visibility = View.VISIBLE
        if (!answersChecked) {
            scoreText.visibility = View.GONE
            actionChip.text = getString(R.string.practice_personalized_check_answers)
            actionChip.setOnClickListener { checkAnswers(view) }
        } else {
            val (correct, total) = exerciseAdapter.score
            scoreText.visibility = View.VISIBLE
            scoreText.text = getString(R.string.practice_personalized_score_format, correct, total) +
                "\n" + getString(R.string.practice_personalized_cta)
            actionChip.text = getString(R.string.practice_personalized_regenerate)
            actionChip.setOnClickListener { generateExercises(skill = skill) }
        }
    }

    private fun checkAnswers(view: View) {
        val attempts = exerciseAdapter.checkAnswers()
        settingsRepository.recordExerciseAttempts(attempts)
        answersChecked = true
        updateBottomBar(view)
    }

    /**
     * Generates a fresh set via [PracticeAiClient.requestExercises], using
     * [SettingsRepository.level], the AI's own
     * [SettingsRepository.currentCefrEstimate] when one exists, and
     * [SettingsRepository.topWeaknessTags] from everything checked so
     * far — the "evolves over time" loop.
     *
     * @param skill `null` generates a small broad mix and REPLACES the
     *   whole current set (the "start from scratch" / initial-empty-state
     *   action). A specific [PracticeSkill] generates only that skill's
     *   exercises and MERGES them into the current set ([mergeSkillResult]),
     *   replacing only that skill's previous items — every other
     *   section's already-generated exercises are left exactly as they
     *   were.
     */
    private fun generateExercises(skill: PracticeSkill?) {
        val v = view ?: return
        val provider = settingsRepository.preferredChatProvider ?: resolveAutoProvider()
        val key = provider?.let { apiKeyStore.getAllKeys(it).firstOrNull() }
        val model = provider?.let { apiKeyStore.getModel(it) }
        if (provider == null || key.isNullOrBlank() || model.isNullOrBlank()) {
            showNoKeyDialog()
            return
        }

        generationJob?.cancel()
        settingsRepository.practiceNote = null
        settingsRepository.isGeneratingExercises = true
        showGenerating(v)

        val selfReportedLevel = settingsRepository.level
        val estimate = settingsRepository.currentCefrEstimate
        val targetLanguageDisplayName = getString(settingsRepository.targetLanguage.displayNameRes)
        val explanationLanguageDisplayName = getString(settingsRepository.explanationLanguage.displayNameRes)
        val selfReportedLevelDisplayName = getString(selfReportedLevel.displayNameRes)
        val currentLevelDisplayName = estimate?.let { getString(it.level.displayNameRes) }
        val focusAreas = settingsRepository.topWeaknessTags(3)
        val existingSet = currentExerciseSet

        generationJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val generateOnce: suspend (Int, List<String>) -> PracticeAiClient.ExerciseGenerationResult = { n, avoid ->
                    PracticeAiClient.requestExercises(
                        provider = provider,
                        key = key,
                        model = model,
                        targetLanguageDisplayName = targetLanguageDisplayName,
                        explanationLanguageDisplayName = explanationLanguageDisplayName,
                        selfReportedLevel = selfReportedLevel,
                        selfReportedLevelDisplayName = selfReportedLevelDisplayName,
                        currentLevelDisplayName = currentLevelDisplayName,
                        focusAreas = focusAreas,
                        skill = skill,
                        count = n,
                        avoid = avoid
                    )
                }
                // A single skill can be served from the task pool (tasks stored earlier); the broad mix is always generated.
                val result = if (skill == null) {
                    generateOnce(PracticeAiClient.countFor(null, AssessmentMode.PRACTICE), emptyList())
                } else {
                    TaskPool.get(requireContext()).pooledGenerate(
                        slot = "practice.${skill.name.lowercase()}",
                        count = PracticeAiClient.countFor(skill, AssessmentMode.PRACTICE),
                        scope = TaskPool.Scope(
                            level = (estimate?.level ?: selfReportedLevel).name,
                            targetLang = settingsRepository.targetLanguage.code,
                            explLang = settingsRepository.explanationLanguage.code,
                            examId = java.util.UUID.randomUUID().toString().replace("-", "").take(12)
                        ),
                        focus = focusAreas,
                        fallbackLevel = selfReportedLevel,
                        generate = generateOnce
                    )
                }
                if (view == null) return@launch
                when (result) {
                    is PracticeAiClient.ExerciseGenerationResult.Ok -> {
                        val newSet = if (skill == null) result.exerciseSet else mergeSkillResult(existingSet, skill, result.exerciseSet)
                        applyExerciseSet(newSet)
                        settingsRepository.currentExerciseSet = newSet
                        selectedSkill = skill
                    }
                    is PracticeAiClient.ExerciseGenerationResult.Failed -> {
                        // Reason is already logged in PracticeAiClient — this toast is the
                        // user-visible half, since this specific attempt was hand-triggered.
                        Toast.makeText(
                            requireContext(),
                            getString(R.string.practice_personalized_generate_failed_format, result.reason),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } finally {
                settingsRepository.isGeneratingExercises = false
                if (view != null) refreshPersonalizedState(requireView())
            }
        }
    }

    /** Replaces only [skill]'s exercises within [existing] with [generated]'s — every other section's exercises are kept untouched. */
    private fun mergeSkillResult(existing: ExerciseSet?, skill: PracticeSkill, generated: ExerciseSet): ExerciseSet {
        val keep = existing?.exercises?.filter { it.skill() != skill }.orEmpty()
        return ExerciseSet(
            exercises = keep + generated.exercises,
            generatedForLevel = generated.generatedForLevel,
            focusAreas = (existing?.focusAreas.orEmpty() + generated.focusAreas).distinct()
        )
    }

    private fun showNoKeyDialog() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.home_call_no_key_title)
            .setMessage(R.string.practice_personalized_no_key_message)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.home_call_open_settings) { _, _ ->
                (activity as? MainActivity)?.openSettingsTab()
            }
            .show()
    }

    private companion object {
        val EMPTY_SET = ExerciseSet(emptyList(), com.linguacall.app.model.CefrLevel.A1, emptyList())
        const val POLL_INTERVAL_MS = 2000L
    }
}
