package com.lingopoo.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.lingopoo.app.model.AccentTheme
import com.lingopoo.app.model.AppBackground
import com.lingopoo.app.model.AvatarAccessory
import com.lingopoo.app.model.CefrEstimate
import com.lingopoo.app.model.CefrLevel
import com.lingopoo.app.model.CorrectionStyle
import com.lingopoo.app.model.ExamResult
import com.lingopoo.app.model.ExamSet
import com.lingopoo.app.model.ExerciseAttempt
import com.lingopoo.app.model.ExerciseSet
import com.lingopoo.app.model.ExplanationLanguage
import com.lingopoo.app.model.FinalExamState
import com.lingopoo.app.model.Scenario
import com.lingopoo.app.model.SpeakingTranscriptTurn
import com.lingopoo.app.model.TargetLanguage
import com.lingopoo.app.model.TutorPersonality
import com.lingopoo.app.model.TutorVoice
import com.lingopoo.app.model.TutorVoiceCatalog
import com.lingopoo.app.model.TtsService
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Small SharedPreferences-backed store for everything the learner can
 * tweak in Settings, plus the lightweight progress counters shown on
 * the Call tab. Deliberately simple (no Room/DataStore) since this is
 * a handful of scalars, not structured data.
 */
class SettingsRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("lingopoo_settings", Context.MODE_PRIVATE)

    var appLanguage: AppLanguage
        get() = AppLanguage.fromName(prefs.getString(KEY_APP_LANGUAGE, null))
        set(value) = prefs.edit { putString(KEY_APP_LANGUAGE, value.name) }

    var targetLanguage: TargetLanguage
        get() = TargetLanguage.fromCode(prefs.getString(KEY_TARGET_LANGUAGE, null))
        set(value) = prefs.edit { putString(KEY_TARGET_LANGUAGE, value.code) }

    /**
     * The language explanations/translations are shown in — separate
     * from both [appLanguage] (the app's own menus) and [targetLanguage]
     * (what's being learned). Defaults to whichever of Russian/English
     * matches the device's own language, but from then on is its own
     * independent choice.
     */
    var explanationLanguage: ExplanationLanguage
        get() = ExplanationLanguage.fromCode(prefs.getString(KEY_EXPLANATION_LANGUAGE, null) ?: defaultExplanationCode())
        set(value) = prefs.edit { putString(KEY_EXPLANATION_LANGUAGE, value.code) }

    /** Whichever of Russian / Thai / Indonesian / Malay matches the device's own language, else English. */
    private fun defaultExplanationCode(): String {
        val code = Locale.getDefault().language.let { if (it == "in") "id" else it }
        return if (code in setOf("ru", "th", "id", "ms")) code else "en"
    }

    /** The learner's own self-assessed **current** CEFR level — see [CefrLevel]'s doc. */
    var level: CefrLevel
        get() = CefrLevel.fromName(prefs.getString(KEY_LEVEL, null))
        set(value) = prefs.edit { putString(KEY_LEVEL, value.name) }

    /** Speech synthesis backend used for the tutor's replies. */
    var ttsService: TtsService
        get() = TtsService.fromName(prefs.getString(KEY_TTS_SERVICE, null))
        set(value) = prefs.edit { putString(KEY_TTS_SERVICE, value.name) }

    /** Whether ordinary calls should behave as language-teaching calls by default. */
    var teacherModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_TEACHER_MODE, true)
        set(value) = prefs.edit { putBoolean(KEY_TEACHER_MODE, value) }

    /** How aggressively the tutor corrects mistakes during a call — see [CorrectionStyle]. */
    var correctionStyle: CorrectionStyle
        get() = CorrectionStyle.fromName(prefs.getString(KEY_CORRECTION_STYLE, null))
        set(value) = prefs.edit { putString(KEY_CORRECTION_STYLE, value.name) }

    /** The persona the tutor adopts on a call — see [TutorPersonality]. */
    var tutorPersonality: TutorPersonality
        get() = TutorPersonality.fromName(prefs.getString(KEY_TUTOR_PERSONALITY, null))
        set(value) = prefs.edit { putString(KEY_TUTOR_PERSONALITY, value.name) }

    /**
     * The learner's own description of the tutor persona, used only when
     * [tutorPersonality] is [TutorPersonality.CUSTOM]. Kept even while a
     * preset is selected, so switching to a preset and back doesn't throw
     * away something they wrote.
     *
     * Stored already normalized — collapsed to a single line and capped
     * at [MAX_CUSTOM_PERSONALITY_CHARS] — because this text is pasted
     * straight into the call's system prompt: an unbounded blob would
     * crowd out the rules that follow it, and stray newlines would run
     * into the prompt's own line structure.
     */
    var customTutorPersonality: String
        get() = prefs.getString(KEY_CUSTOM_TUTOR_PERSONALITY, "").orEmpty()
        set(value) = prefs.edit {
            putString(KEY_CUSTOM_TUTOR_PERSONALITY, normalizeCustomText(value))
        }

    /**
     * Every custom persona the learner has written and kept, oldest
     * first — a library to pick from, not a single slot that the next
     * one overwrites. [customTutorPersonality] holds whichever of these
     * is currently in use.
     *
     * Bounded to [MAX_SAVED_CUSTOM_PERSONALITIES]: this is a
     * hand-written list, so the cap only exists to stop an
     * unbounded-growth path existing at all, not because anyone is
     * expected to reach it.
     */
    var savedCustomPersonalities: List<String>
        get() {
            val raw = prefs.getString(KEY_SAVED_CUSTOM_PERSONALITIES, null) ?: return emptyList()
            return try {
                val array = JSONArray(raw)
                (0 until array.length()).map { array.optString(it) }.filter { it.isNotBlank() }
            } catch (e: Exception) {
                emptyList()
            }
        }
        private set(value) = prefs.edit {
            putString(KEY_SAVED_CUSTOM_PERSONALITIES, JSONArray(value).toString())
        }

    /**
     * Saves [raw] to the library and returns the normalized text that
     * was actually stored, so the caller can select exactly that string
     * rather than guessing what normalization did to it. Re-saving
     * something already in the library is a no-op rather than a
     * duplicate row.
     */
    fun addCustomPersonality(raw: String): String {
        val normalized = normalizeCustomText(raw)
        if (normalized.isBlank()) return normalized
        val existing = savedCustomPersonalities
        if (normalized !in existing) {
            savedCustomPersonalities = (existing + normalized).takeLast(MAX_SAVED_CUSTOM_PERSONALITIES)
        }
        return normalized
    }

    /**
     * Removes [text] from the library, and — if it happened to be the
     * persona currently in use — falls the call back to a preset rather
     * than leaving [tutorPersonality] pointing at text that no longer
     * exists. Done here, not at the call site, so no caller can forget
     * it and strand the next call with an empty custom persona.
     */
    fun removeCustomPersonality(text: String) {
        savedCustomPersonalities = savedCustomPersonalities.filterNot { it == text }
        if (tutorPersonality == TutorPersonality.CUSTOM && customTutorPersonality == text) {
            tutorPersonality = TutorPersonality.FRIENDLY
            customTutorPersonality = ""
        }
    }

    private fun normalizeCustomText(raw: String): String =
        raw.replace(Regex("\\s+"), " ").trim().take(MAX_CUSTOM_PERSONALITY_CHARS)

    /**
     * When on, a tutor call offers the learner a concrete example of
     * something they could say whenever they visibly stall — see
     * `CallActivity.liveHintsInstruction`. Off by default: unprompted
     * suggestions are genuinely unwanted by anyone who can carry the
     * conversation themselves, and they change what the call measures.
     * Never applies to an assessment call, where feeding the student
     * lines would corrupt the very evidence being collected.
     */
    var liveHintsEnabled: Boolean
        get() = prefs.getBoolean(KEY_LIVE_HINTS, false)
        set(value) = prefs.edit { putBoolean(KEY_LIVE_HINTS, value) }

    /**
     * The AI's own latest estimate of the learner's **current** ability —
     * separate from, and never overwritten by, [level] (the learner's own
     * self-reported guess). Null until the first call has been assessed
     * (see [com.lingopoo.app.data.network.PracticeAiClient.requestAssessment],
     * called from `CallActivity.endCall`). Only the latest estimate is
     * kept, not a history of them.
     */
    var currentCefrEstimate: CefrEstimate?
        get() = prefs.getString(KEY_CURRENT_CEFR_ESTIMATE, null)?.let(CefrEstimate::fromJson)
        set(value) = prefs.edit {
            if (value == null) remove(KEY_CURRENT_CEFR_ESTIMATE) else putString(KEY_CURRENT_CEFR_ESTIMATE, value.toJson())
        }

    /**
     * The most recent call's actual speech-language distribution —
     * Whisper-style language name (e.g. "english", "russian", or
     * `CallActivity`'s "uncertain" bucket) -> fraction of total speech
     * characters, e.g. `{"english": 0.9, "russian": 0.1}` — see
     * `CallActivity.speechLanguageBreakdownChars`'s doc for how this is
     * measured turn by independently-classified turn, never assumed from
     * an earlier turn. Written alongside [currentCefrEstimate] by every
     * call, null before any call has run. `ExamActivity` reads this when
     * [currentCefrEstimate] is fresh (i.e. came from THIS attempt's own
     * Speaking section) to show the real distribution in Results, rather
     * than a single vague "% off-target" figure.
     */
    var lastSpeakingLanguageBreakdown: Map<String, Double>?
        get() {
            val raw = prefs.getString(KEY_OFF_TARGET_LANGUAGE_RATIO, null) ?: return null
            return try {
                val obj = JSONObject(raw)
                obj.keys().asSequence().associateWith { obj.getDouble(it) }
            } catch (e: Exception) {
                null
            }
        }
        set(value) = prefs.edit {
            if (value == null) {
                remove(KEY_OFF_TARGET_LANGUAGE_RATIO)
            } else {
                val obj = JSONObject()
                value.forEach { (name, fraction) -> obj.put(name, fraction) }
                putString(KEY_OFF_TARGET_LANGUAGE_RATIO, obj.toString())
            }
        }

    /**
     * The most recent EXAM speaking call's full transcript, for
     * `ExamActivity`/Results to show a real answer review for Speaking —
     * previously it was the only exam section with no review at all,
     * just a summary. Only ever written for `examMode` calls (see
     * `CallActivity.launchAssessment`) — an ordinary tutor call has
     * nothing to attach this to, so it isn't persisted for those, to
     * avoid growing storage for data nothing would ever read.
     */
    var lastSpeakingTranscript: List<SpeakingTranscriptTurn>?
        get() {
            val raw = prefs.getString(KEY_SPEAKING_TRANSCRIPT, null) ?: return null
            return try {
                val array = JSONArray(raw)
                (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.let(SpeakingTranscriptTurn::fromJsonObject) }
            } catch (e: Exception) {
                null
            }
        }
        set(value) = prefs.edit {
            if (value == null) {
                remove(KEY_SPEAKING_TRANSCRIPT)
            } else {
                putString(KEY_SPEAKING_TRANSCRIPT, JSONArray(value.map { it.toJsonObject() }).toString())
            }
        }

    /**
     * The most recently generated Practice exercise set, whether the
     * learner generated it by hand from the Practice tab or it was built
     * automatically right after a call's assessment landed (see
     * `CallActivity.endCall`) — persisted so it's there to open
     * immediately, not only if Practice happened to still be showing the
     * in-memory set from before the app was backgrounded. Null before any
     * set has ever been generated.
     */
    var currentExerciseSet: ExerciseSet?
        get() = prefs.getString(KEY_CURRENT_EXERCISE_SET, null)?.let(ExerciseSet::fromJson)
        set(value) = prefs.edit {
            if (value == null) remove(KEY_CURRENT_EXERCISE_SET) else putString(KEY_CURRENT_EXERCISE_SET, value.toJson())
        }

    /**
     * The exam currently in progress (or just finished, until it's
     * appended to [examResults] and this is cleared) — see `ExamActivity`.
     * Generated once per attempt, not regenerated on every open, so
     * leaving and returning to `ExamActivity` mid-exam resumes the same
     * set of questions rather than a fresh one.
     */
    var currentExamSet: ExamSet?
        get() = prefs.getString(KEY_CURRENT_EXAM_SET, null)?.let(ExamSet::fromJson)
        set(value) = prefs.edit {
            if (value == null) remove(KEY_CURRENT_EXAM_SET) else putString(KEY_CURRENT_EXAM_SET, value.toJson())
        }

    /**
     * The Final Exam attempt in progress, or null when there isn't one —
     * see [FinalExamState], which is the whole persisted object (sections,
     * generated tasks, answers, per-section scores, completion status).
     *
     * Written through on EVERY state change, not just at section
     * boundaries: that's what makes the Final Exam survive a force-quit,
     * a process death or a dead network mid-section, which is the one
     * hard requirement a multi-hour assessment has and a single-sitting
     * one doesn't. Reading it back is deliberately all-or-nothing — a
     * state whose [FinalExamState.version] doesn't match the current
     * shape comes back null rather than half-restored (see
     * [FinalExamState.fromJson]).
     *
     * Unlike [currentExamSet] this is NOT cleared when the learner leaves
     * the screen; only finishing the exam (or explicitly abandoning it)
     * clears it, since "leave and come back later" is the feature.
     */
    var finalExamState: FinalExamState?
        get() = prefs.getString(KEY_FINAL_EXAM_STATE, null)?.let(FinalExamState::fromJson)
        set(value) = prefs.edit {
            if (value == null) remove(KEY_FINAL_EXAM_STATE) else putString(KEY_FINAL_EXAM_STATE, value.toJson())
        }

    /** True while `ExamActivity` is generating its Reading/Listening/Writing sections — same "real loading state" role [isGeneratingExercises] plays for Practice. */
    var isGeneratingExam: Boolean
        get() = prefs.getBoolean(KEY_GENERATING_EXAM, false)
        set(value) = prefs.edit { putBoolean(KEY_GENERATING_EXAM, value) }

    /**
     * Every completed exam attempt, oldest first — the Results tab groups
     * these as "First Exam", "Second Exam"... by list position, so
     * nothing beyond insertion order needs to be stored. The most recent
     * entry's level/IELTS is always what [currentCefrEstimate] holds too
     * — see `ExamActivity.finalizeExam`'s doc for why both are written
     * from the exact same [ExamResult], never recomputed separately.
     * Bounded to [MAX_STORED_EXAM_RESULTS] to keep this from growing
     * forever — each entry carries its own full question set for review,
     * so unlike [ExerciseAttempt]'s log this is not cheap to keep
     * unbounded.
     */
    var examResults: List<ExamResult>
        get() {
            val raw = prefs.getString(KEY_EXAM_RESULTS, null) ?: return emptyList()
            return try {
                val array = JSONArray(raw)
                (0 until array.length()).mapNotNull { i -> ExamResult.fromJson(array.optString(i)) }
            } catch (e: Exception) {
                emptyList()
            }
        }
        set(value) = prefs.edit {
            val array = JSONArray()
            value.takeLast(MAX_STORED_EXAM_RESULTS).forEach { array.put(it.toJson()) }
            putString(KEY_EXAM_RESULTS, array.toString())
        }

    fun addExamResult(result: ExamResult) {
        examResults = examResults + result
    }

    /**
     * Deletes one exam attempt by its (effectively unique — two exams
     * can't finish in the same millisecond) [completedAtEpochMillis], and
     * — the "no longer used as the user's current level" requirement —
     * if that was the exam [currentCefrEstimate] currently reflects,
     * recomputes it from whatever exam is now the most recent, or clears
     * it entirely if none remain. Never touches any other stored result;
     * matching by this one attempt's own timestamp is what keeps deleting
     * one exam from ever affecting another.
     */
    fun deleteExamResult(completedAtEpochMillis: Long) {
        val remaining = examResults.filterNot { it.completedAtEpochMillis == completedAtEpochMillis }
        examResults = remaining
        val current = currentCefrEstimate
        if (current != null && current.assessedAtEpochMillis == completedAtEpochMillis) {
            currentCefrEstimate = remaining.lastOrNull()?.let {
                CefrEstimate(
                    level = it.level,
                    ieltsEquivalent = it.ieltsEquivalent,
                    summary = it.summary,
                    strengths = it.strengths,
                    weaknesses = it.weaknesses,
                    assessedAtEpochMillis = it.completedAtEpochMillis
                )
            }
        }
    }

    /**
     * exerciseId -> (voiceId it was synthesized with, absolute file path)
     * for already-synthesized Listening passages. Persisted (not just kept
     * in `PracticeFragment`'s own memory) so leaving the Practice tab —
     * which can recreate the fragment — doesn't throw away audio that's
     * still sitting on disk and still valid for the current tutor voice,
     * forcing a needless, wasteful re-synthesis. `PracticeFragment` treats
     * an entry stale (and re-synthesizes) if its voiceId no longer matches
     * [tutorVoiceId] or its file no longer exists, and prunes entries whose
     * exercise is no longer in [currentExerciseSet].
     */
    fun cachedListeningAudioPaths(): Map<String, Pair<String, String>> {
        val raw = prefs.getString(KEY_LISTENING_AUDIO_CACHE, null) ?: return emptyMap()
        return try {
            val obj = JSONObject(raw)
            obj.keys().asSequence().associateWith { id ->
                val entry = obj.getJSONObject(id)
                entry.getString("voiceId") to entry.getString("path")
            }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    fun setCachedListeningAudioPaths(entries: Map<String, Pair<String, String>>) {
        val obj = JSONObject()
        entries.forEach { (id, voiceIdAndPath) ->
            obj.put(id, JSONObject().put("voiceId", voiceIdAndPath.first).put("path", voiceIdAndPath.second))
        }
        prefs.edit { putString(KEY_LISTENING_AUDIO_CACHE, obj.toString()) }
    }

    /**
     * True for the whole window between a call ending and its
     * assessment+exercise generation finishing (success OR failure) —
     * see `CallActivity.launchAssessment`, which sets this `true` right
     * before launching that background work and clears it in a `finally`
     * no matter how it ends, so this can never get stuck `true` forever.
     * Practice polls this (see `PracticeFragment.pollWhileGenerating`) to
     * show a loading state instead of either the "have your first call"
     * or the old "tap to generate" message while this is in flight.
     */
    var isGeneratingExercises: Boolean
        // Stored as the moment the generation started: one that has been "running" longer than GENERATING_STALE_MS is dead (the
        // process was killed mid-way) and must not keep Practice on its loading state forever.
        get() {
            val startedAt = prefs.getLong(KEY_GENERATING_EXERCISES_AT, 0L)
            return startedAt > 0 && System.currentTimeMillis() - startedAt < GENERATING_STALE_MS
        }
        set(value) = prefs.edit { putLong(KEY_GENERATING_EXERCISES_AT, if (value) System.currentTimeMillis() else 0L) }

    /**
     * True once a first Teacher call has been brought to its proper end by the tutor. This — not the level estimate — is what unlocks
     * Practice: the estimate can fail to be made (a provider error) and Practice must not stay locked for someone who did have the
     * call. Reset progress clears it, so Practice asks for a first call again.
     */
    var firstCallCompleted: Boolean
        get() = prefs.getBoolean(KEY_FIRST_CALL_COMPLETED, false)
        set(value) = prefs.edit { if (value) putBoolean(KEY_FIRST_CALL_COMPLETED, true) else remove(KEY_FIRST_CALL_COMPLETED) }

    /** Why the last AUTOMATIC exercise generation (after a call) did not produce a set — shown on Practice until something succeeds. */
    var practiceNote: String?
        get() = prefs.getString(KEY_PRACTICE_NOTE, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit { if (value.isNullOrBlank()) remove(KEY_PRACTICE_NOTE) else putString(KEY_PRACTICE_NOTE, value) }

    /** Persistent, purely cosmetic avatar appearance — see [AvatarAccessory]. */
    var avatarAccessory: AvatarAccessory
        get() = AvatarAccessory.fromName(prefs.getString(KEY_AVATAR_ACCESSORY, null))
        set(value) = prefs.edit { putString(KEY_AVATAR_ACCESSORY, value.name) }

    /** The scenario last picked on the Home tab's scenario row, remembered across sessions. */
    /**
     * The learner's own roleplay situations, alongside the built-in
     * [Scenario] list — "ordering coffee at a busy airport café" is a
     * perfectly good scenario that no fixed enum will ever contain.
     *
     * Normalized and bounded on save for the same reason as
     * [savedCustomPersonalities]: this text goes straight into the call's
     * system prompt.
     */
    var savedCustomScenarios: List<String>
        get() {
            val raw = prefs.getString(KEY_SAVED_CUSTOM_SCENARIOS, null) ?: return emptyList()
            return try {
                val array = JSONArray(raw)
                (0 until array.length()).map { array.optString(it) }.filter { it.isNotBlank() }
            } catch (e: Exception) {
                emptyList()
            }
        }
        private set(value) = prefs.edit {
            putString(KEY_SAVED_CUSTOM_SCENARIOS, JSONArray(value).toString())
        }

    /**
     * The custom scenario currently in use, or blank when a built-in
     * [lastScenario] is selected instead. These two are the mutually
     * exclusive halves of one choice — see `HomeFragment.selectedScenarioLabel`.
     */
    var activeCustomScenario: String
        get() = prefs.getString(KEY_ACTIVE_CUSTOM_SCENARIO, "").orEmpty()
        set(value) = prefs.edit {
            putString(KEY_ACTIVE_CUSTOM_SCENARIO, normalizeCustomText(value))
        }

    /** Saves a scenario and returns the normalized text actually stored — see [addCustomPersonality]. */
    fun addCustomScenario(raw: String): String {
        val normalized = normalizeCustomText(raw)
        if (normalized.isBlank()) return normalized
        val existing = savedCustomScenarios
        if (normalized !in existing) {
            savedCustomScenarios = (existing + normalized).takeLast(MAX_SAVED_CUSTOM_SCENARIOS)
        }
        return normalized
    }

    /** Removes a scenario, falling back to the built-in selection if that one was in use. */
    fun removeCustomScenario(text: String) {
        savedCustomScenarios = savedCustomScenarios.filterNot { it == text }
        if (activeCustomScenario == text) activeCustomScenario = ""
    }

    var lastScenario: Scenario
        get() = Scenario.fromId(prefs.getString(KEY_SCENARIO, null))
        set(value) = prefs.edit { putString(KEY_SCENARIO, value.id) }

    /**
     * Which provider's key/model actually powers the call's
     * conversation — null means "pick automatically" (the first of
     * OpenRouter/Groq/Gemini that has a key). Explicit by design: with
     * several providers configured at once there was no way to tell
     * which one was actually being talked to, or to force a specific
     * one — this is that choice, made on the Home tab.
     */
    var preferredChatProvider: ApiProvider?
        get() = ApiProvider.entries.firstOrNull { it.name == prefs.getString(KEY_PREFERRED_CHAT_PROVIDER, null) }
        set(value) = prefs.edit {
            if (value == null) remove(KEY_PREFERRED_CHAT_PROVIDER) else putString(KEY_PREFERRED_CHAT_PROVIDER, value.name)
        }

    /**
     * One speech service's tutor voice list, fully owned by the learner: every entry can be renamed, re-tagged, repointed at a
     * different voice id (a Fish Audio `reference_id` / an ElevenLabs `voice_id`), or deleted, and new ones can be added by
     * pasting an id from the service.
     *
     * The catalog ([TutorVoiceCatalog]) is only the **seed** for the list, written out on first read and never consulted again
     * afterwards. That's what makes the built-in voices editable: once seeded they are ordinary entries with no special status.
     *
     * The distinction between "never seeded" (key absent) and "seeded, then emptied" (key present, empty array) is load-bearing —
     * without it, deleting voices down to none would silently resurrect the whole catalog on the next read.
     */
    inner class VoiceBook(
        private val selectedKey: String,
        private val listKey: String,
        private val seed: List<TutorVoice>,
        private val fallback: TutorVoice,
        private val legacyIds: Set<String> = emptySet()
    ) {
        var selectedId: String
            get() = prefs.getString(selectedKey, fallback.id) ?: fallback.id
            set(value) = prefs.edit { putString(selectedKey, value) }

        var voices: List<TutorVoice>
            get() {
                val raw = prefs.getString(listKey, null)
                if (raw == null) {
                    voices = seed
                    return seed
                }
                return try {
                    val array = JSONArray(raw)
                    val saved = (0 until array.length()).mapNotNull { i ->
                        val obj = array.optJSONObject(i) ?: return@mapNotNull null
                        val id = obj.optString("id").orEmpty()
                        val name = obj.optString("name").orEmpty()
                        if (id.isBlank() || name.isBlank()) null else TutorVoice(id, name, obj.optString("language").orEmpty())
                    }
                    if (saved.isNotEmpty() && legacyIds.isNotEmpty() && saved.all { it.id in legacyIds }) {
                        voices = seed
                        if (selectedId in legacyIds) selectedId = fallback.id
                        seed
                    } else saved
                } catch (e: Exception) {
                    emptyList()
                }
            }
            private set(value) = prefs.edit {
                val array = JSONArray()
                value.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name).put("language", it.language)) }
                putString(listKey, array.toString())
            }

        /**
         * Adds a voice, returning it, or null when [id]/[name] are blank or that id is already in the list — the picker
         * identifies the selected row by id, so two rows sharing one would be indistinguishable.
         */
        fun add(id: String, name: String, language: String): TutorVoice? {
            val voice = clean(id, name, language) ?: return null
            if (voices.any { it.id == voice.id }) return null
            voices = voices + voice
            return voice
        }

        /**
         * Edits the voice currently stored under [originalId] in place, keeping its position in the list. Returns null for blank
         * fields, or when the new id collides with a *different* voice. Follows the selection across an id change, so editing the
         * voice you're currently using doesn't quietly switch you to another one.
         */
        fun update(originalId: String, id: String, name: String, language: String): TutorVoice? {
            val voice = clean(id, name, language) ?: return null
            val current = voices
            if (current.none { it.id == originalId }) return null
            if (voice.id != originalId && current.any { it.id == voice.id }) return null
            voices = current.map { if (it.id == originalId) voice else it }
            if (selectedId == originalId) selectedId = voice.id
            return voice
        }

        /**
         * Deletes a voice, refusing (returning false) if it's the last one — a call has to synthesize with something, and an
         * empty picker is a dead end the UI would have no way out of. If the deleted voice was the one in use, selection moves
         * to the first remaining voice.
         */
        fun remove(id: String): Boolean {
            val remaining = voices.filterNot { it.id == id }
            if (remaining.isEmpty()) return false
            voices = remaining
            if (selectedId == id) selectedId = remaining.first().id
            return true
        }

        private fun clean(id: String, name: String, language: String): TutorVoice? {
            val cleanId = id.trim()
            val cleanName = name.trim().take(MAX_VOICE_NAME_CHARS)
            if (cleanId.isBlank() || cleanName.isBlank()) return null
            return TutorVoice(cleanId, cleanName, language.trim().take(MAX_VOICE_LANGUAGE_CHARS))
        }

        /** The voice to actually synthesize with (falls back to the first, then the catalog default). */
        fun resolved(): TutorVoice {
            val available = voices
            return available.firstOrNull { it.id == selectedId } ?: available.firstOrNull() ?: fallback
        }
    }

    /** The Fish Audio voice list / selection (the original tutor voices). */
    val fishVoices: VoiceBook by lazy {
        VoiceBook(KEY_VOICE, KEY_VOICES, TutorVoiceCatalog.voices, TutorVoiceCatalog.default, TutorVoiceCatalog.legacyFishVoiceIds)
    }

    /** The ElevenLabs voice list / selection: same shape, its own list, own selection. */
    val elevenLabsVoices: VoiceBook by lazy {
        VoiceBook(
            KEY_ELEVENLABS_VOICE, KEY_ELEVENLABS_VOICES,
            TutorVoiceCatalog.elevenLabsVoices, TutorVoiceCatalog.elevenLabsDefault,
            TutorVoiceCatalog.legacyElevenLabsVoiceIds
        )
    }

    var tutorVoiceId: String
        get() = fishVoices.selectedId
        set(value) { fishVoices.selectedId = value }

    /** Selected Supertonic voice used by the embedded SonicTTS runtime. */
    var sonicTtsVoiceId: String?
        get() = prefs.getString(KEY_SONIC_TTS_VOICE, null)
        set(value) = prefs.edit {
            if (value.isNullOrBlank()) remove(KEY_SONIC_TTS_VOICE) else putString(KEY_SONIC_TTS_VOICE, value)
        }

    /** The Fish Audio voice list (see [VoiceBook]). */
    val voices: List<TutorVoice> get() = fishVoices.voices
    fun addVoice(id: String, name: String, language: String): TutorVoice? = fishVoices.add(id, name, language)
    fun updateVoice(originalId: String, id: String, name: String, language: String): TutorVoice? = fishVoices.update(originalId, id, name, language)
    fun removeVoice(id: String): Boolean = fishVoices.remove(id)

    /** The Fish voice to actually synthesize with. */
    fun resolvedTutorVoice(): TutorVoice = fishVoices.resolved()

    /**
     * Which colour family the call button, its orb and the avatar glow
     * use — see [AccentTheme]. Read directly by the two custom views
     * that draw those surfaces, so every screen showing them picks up a
     * change without each call site having to pass it down.
     */
    var accentTheme: AccentTheme
        get() = AccentTheme.fromName(prefs.getString(KEY_ACCENT_THEME, null))
        set(value) = prefs.edit { putString(KEY_ACCENT_THEME, value.name) }

    /**
     * Light or dark surfaces — see [AppBackground]. Defaults to DARK,
     * which is how the app looked before this existed.
     */
    var appBackground: AppBackground
        get() = AppBackground.fromName(prefs.getString(KEY_APP_BACKGROUND, null))
        set(value) = prefs.edit { putString(KEY_APP_BACKGROUND, value.name) }

    var captionsEnabled: Boolean
        get() = prefs.getBoolean(KEY_CAPTIONS, true)
        set(value) = prefs.edit { putBoolean(KEY_CAPTIONS, value) }

    var hapticsEnabled: Boolean
        get() = prefs.getBoolean(KEY_HAPTICS, true)
        set(value) = prefs.edit { putBoolean(KEY_HAPTICS, value) }

    // Defaults are 0 — not "3 days / 12 minutes / 8 words" the way this
    // used to read on a completely fresh install. Those numbers looked
    // exactly like real, tracked progress and were never earned; the
    // permanently-stuck-at-3 streak that got reported is this default
    // never actually incrementing past a first call (see
    // recordSessionCompleted: dayDelta is null on day one, so it left
    // streakDays exactly as it found it instead of ever setting 1).
    var streakDays: Int
        get() = prefs.getInt(KEY_STREAK, 0)
        private set(value) = prefs.edit { putInt(KEY_STREAK, value) }

    var minutesPracticed: Int
        get() = prefs.getInt(KEY_MINUTES, 0)
        private set(value) = prefs.edit { putInt(KEY_MINUTES, value) }

    var wordsLearned: Int
        get() = prefs.getInt(KEY_WORDS, 0)
        private set(value) = prefs.edit { putInt(KEY_WORDS, value) }

    /**
     * Words the tutor has actually said to this learner in [language],
     * ever — the real source for [wordsLearned] now that a call
     * generates real speech instead of reading from a fixed script.
     * [registerWordsHeard] returns only the ones that were genuinely
     * new so callers can report an honest count for a single session.
     */
    fun registerWordsHeard(language: TargetLanguage, words: Collection<String>): Int {
        if (words.isEmpty()) return 0
        val key = seenWordsKey(language)
        val seen = prefs.getStringSet(key, emptySet())?.toMutableSet() ?: mutableSetOf()
        val newly = words.filter { seen.add(it) }
        if (newly.isNotEmpty()) prefs.edit { putStringSet(key, seen) }
        return newly.size
    }

    /** Called when a call or a practice topic finishes; updates the streak and counters. */
    fun recordSessionCompleted(minutes: Int, newWords: Int) {
        val today = LocalDate.now().toEpochDay()
        val lastDay = prefs.getLong(KEY_LAST_SESSION_DAY, Long.MIN_VALUE)
        val dayDelta = if (lastDay == Long.MIN_VALUE) null else ChronoUnit.DAYS.between(
            LocalDate.ofEpochDay(lastDay), LocalDate.ofEpochDay(today)
        )
        val newStreak = when (dayDelta) {
            // First session ever (or first since a reset) starts the
            // streak at 1 — it used to fall through to "leave streakDays
            // alone", which on a fresh install meant "leave the fake
            // default of 3 alone", i.e. a streak that never moved.
            null -> 1
            0L -> streakDays.coerceAtLeast(1)
            1L -> streakDays + 1
            else -> 1
        }
        streakDays = newStreak
        minutesPracticed += minutes
        wordsLearned += newWords
        prefs.edit { putLong(KEY_LAST_SESSION_DAY, today) }
    }

    fun resetProgress() {
        prefs.edit {
            putInt(KEY_STREAK, 0)
            putInt(KEY_MINUTES, 0)
            putInt(KEY_WORDS, 0)
            remove(KEY_LAST_SESSION_DAY)
            remove(KEY_CURRENT_CEFR_ESTIMATE)
            remove(KEY_OFF_TARGET_LANGUAGE_RATIO)
            remove(KEY_SPEAKING_TRANSCRIPT)
            remove(KEY_CURRENT_EXERCISE_SET)
            remove(KEY_LISTENING_AUDIO_CACHE)
            remove(KEY_GENERATING_EXERCISES_AT)
            remove(KEY_FIRST_CALL_COMPLETED)
            remove(KEY_PRACTICE_NOTE)
            remove(KEY_EXERCISE_ATTEMPTS)
            remove(KEY_CURRENT_EXAM_SET)
            remove(KEY_FINAL_EXAM_STATE)
            remove(KEY_GENERATING_EXAM)
            remove(KEY_EXAM_RESULTS)
            TargetLanguage.entries.forEach { remove(seenWordsKey(it)) }
        }
    }

    private fun seenWordsKey(language: TargetLanguage) = "words_seen_${language.code}"

    // ---- Practice exercise attempts -----------------------------------

    /**
     * Every exercise the learner has checked an answer for, oldest first —
     * this IS the "evolves over time" mechanism: [topWeaknessTags] counts
     * how often each [ExerciseAttempt.skillTag] came back wrong, and
     * `PracticeFragment` feeds that back into
     * [com.lingopoo.app.data.network.PracticeAiClient.requestExercises]'s
     * `focusAreas` on the next generation. Bounded to [MAX_ATTEMPTS_KEPT]
     * so this never grows unbounded on a long-lived install.
     */
    private var exerciseAttempts: List<ExerciseAttempt>
        get() = prefs.getString(KEY_EXERCISE_ATTEMPTS, null)?.let(ExerciseAttempt::listFromJson) ?: emptyList()
        set(value) = prefs.edit { putString(KEY_EXERCISE_ATTEMPTS, ExerciseAttempt.listToJson(value)) }

    fun recordExerciseAttempts(attempts: List<ExerciseAttempt>) {
        if (attempts.isEmpty()) return
        exerciseAttempts = (exerciseAttempts + attempts).takeLast(MAX_ATTEMPTS_KEPT)
    }

    /** The [n] most frequently missed [ExerciseAttempt.skillTag]s, most-missed first. */
    fun topWeaknessTags(n: Int): List<String> =
        exerciseAttempts
            .filter { !it.correct && it.skillTag != null }
            .groupingBy { it.skillTag!! }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(n)
            .map { it.key }

    companion object {
        private const val KEY_APP_LANGUAGE = "app_language"
        private const val KEY_TARGET_LANGUAGE = "target_language"
        private const val KEY_EXPLANATION_LANGUAGE = "explanation_language"
        private const val KEY_LEVEL = "level"
        private const val KEY_CORRECTION_STYLE = "correction_style"
        private const val KEY_TTS_SERVICE = "tts_service"
        private const val KEY_TEACHER_MODE = "teacher_mode"
        private const val KEY_TUTOR_PERSONALITY = "tutor_personality"
        private const val KEY_CUSTOM_TUTOR_PERSONALITY = "custom_tutor_personality"
        private const val KEY_SAVED_CUSTOM_PERSONALITIES = "saved_custom_personalities"
        private const val KEY_SAVED_CUSTOM_SCENARIOS = "saved_custom_scenarios"
        private const val KEY_ACTIVE_CUSTOM_SCENARIO = "active_custom_scenario"
        const val MAX_SAVED_CUSTOM_SCENARIOS = 20

        /** Long enough for a couple of descriptive sentences, short enough not to dominate the call's system prompt. */
        const val MAX_CUSTOM_PERSONALITY_CHARS = 2000

        const val MAX_SAVED_CUSTOM_PERSONALITIES = 20
        private const val KEY_LIVE_HINTS = "live_hints_enabled"
        private const val KEY_AVATAR_ACCESSORY = "avatar_accessory"
        private const val KEY_SCENARIO = "last_scenario"
        private const val KEY_PREFERRED_CHAT_PROVIDER = "preferred_chat_provider"
        private const val KEY_VOICE = "tutor_voice"
        private const val KEY_SONIC_TTS_VOICE = "sonic_tts_voice"
        private const val KEY_VOICES = "voice_list"
        private const val KEY_ELEVENLABS_VOICE = "elevenlabs_tutor_voice"
        private const val KEY_ELEVENLABS_VOICES = "elevenlabs_voice_list"
        private const val MAX_VOICE_NAME_CHARS = 40
        /** Room for a short tag like "EN", "RU", "KR" — not a sentence; it renders as a badge. */
        private const val MAX_VOICE_LANGUAGE_CHARS = 8
        private const val KEY_ACCENT_THEME = "accent_theme"
        private const val KEY_APP_BACKGROUND = "app_background"
        private const val KEY_CAPTIONS = "captions_enabled"
        private const val KEY_HAPTICS = "haptics_enabled"
        private const val KEY_STREAK = "streak_days"
        private const val KEY_MINUTES = "minutes_practiced"
        private const val KEY_WORDS = "words_learned"
        private const val KEY_LAST_SESSION_DAY = "last_session_day"
        private const val KEY_CURRENT_CEFR_ESTIMATE = "current_cefr_estimate"
        private const val KEY_OFF_TARGET_LANGUAGE_RATIO = "off_target_language_ratio"
        private const val KEY_SPEAKING_TRANSCRIPT = "last_speaking_transcript"
        private const val KEY_CURRENT_EXERCISE_SET = "current_exercise_set"
        private const val KEY_LISTENING_AUDIO_CACHE = "listening_audio_cache"
        private const val KEY_CURRENT_EXAM_SET = "current_exam_set"
        private const val KEY_FINAL_EXAM_STATE = "final_exam_state"
        private const val KEY_GENERATING_EXAM = "generating_exam"
        private const val KEY_EXAM_RESULTS = "exam_results"
        private const val MAX_STORED_EXAM_RESULTS = 20
        private const val KEY_GENERATING_EXERCISES_AT = "generating_exercises_at"
        private const val KEY_FIRST_CALL_COMPLETED = "first_call_completed"
        private const val KEY_PRACTICE_NOTE = "practice_note"

        /** A generation that has been "running" longer than this is dead (the app was closed mid-way). */
        private const val GENERATING_STALE_MS = 5 * 60 * 1000L
        private const val KEY_EXERCISE_ATTEMPTS = "exercise_attempts"
        private const val MAX_ATTEMPTS_KEPT = 200
    }
}
