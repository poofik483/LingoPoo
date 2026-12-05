package com.linguacall.app.data.pool

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.linguacall.app.data.network.PracticeAiClient
import com.linguacall.app.model.CefrLevel
import com.linguacall.app.model.Exercise
import com.linguacall.app.model.ExerciseSet
import com.linguacall.app.model.skill
import com.linguacall.app.model.toExercise
import com.linguacall.app.model.toJsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID
import kotlin.math.exp
import kotlin.math.pow
import kotlin.random.Random

/**
 * The task pool of the Android app — the local counterpart of the web app's shared pool
 * (`worker/taskPool.js` + `js/taskPool.js`). Every task the AI generates for the Exam, the Final Exam
 * and a single Practice section is stored ONCE, individually, in a local SQLite database
 * ([TaskPoolDb]); later requests are assembled from tasks of earlier ones plus freshly generated ones.
 *
 * What differs from the web: there is no server, so "the pool" is this device's database, which can be
 * pre-filled with the web app's tasks (Settings -> Task pool: import a D1 export or pull straight from
 * Cloudflare D1, see [TaskPoolImporter]). A task is never served twice to the same learner ([TaskPoolDb.LOCAL_USER]).
 *
 * The pool is an optimisation and must NEVER be the reason an exam fails: any problem with it falls back
 * to exactly the generation the app did before ids of pooled tasks carry their provenance:
 *   `tr_<taskId>_<rand>`  reused from the pool        `tg_<taskId>_<rand>`  generated now and stored in it
 */
class TaskPool private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val helper = TaskPoolDb(appContext)
    private val prefs: SharedPreferences = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Reuse schedule — the same knobs and defaults as the web's `DEFAULT_CONFIG` (minus the server-only ones). */
    data class Config(
        /** false: the pool is bypassed completely (nothing stored, nothing reused). */
        val enabled: Boolean = true,
        /** true: never reuse — keep generating only new tasks (they are still stored and checked for duplicates). */
        val uniqueOnly: Boolean = false,
        /** Generations of a slot that are all new. */
        val freshPhase: Int = 10,
        /** The reuse probability never goes above this. */
        val maxReuse: Double = 0.85,
        /** Generations after [freshPhase] for the reuse probability to reach ~63% of [maxReuse]. */
        val ramp: Double = 40.0,
        /** Unseen tasks that must exist for a slot before anything is reused. */
        val minCandidates: Int = 8,
        /** At most this many tasks of one exam may end up in a new exam. */
        val maxSameSource: Int = 2,
        /** Two tasks of the SAME exam sharing this much vocabulary are the same subject: not combined. */
        val topicConflict: Double = 0.4,
        /** How many times a task that turned out to be a duplicate is regenerated. */
        val dupRetries: Int = 1
    )

    data class Totals(val tasks: Int, val active: Int, val uses: Int)

    class Pick(val taskId: String, val body: JSONObject)

    class Plan(val picks: List<Pick>, val avoid: List<String>, val retries: Int)

    class Scope(val level: String, val targetLang: String, val explLang: String, val examId: String)

    // ---- config -------------------------------------------------------------------------------------------------------

    fun config(): Config {
        val d = Config()
        return Config(
            enabled = prefs.getBoolean("enabled", d.enabled),
            uniqueOnly = prefs.getBoolean("unique_only", d.uniqueOnly),
            freshPhase = prefs.getInt("fresh_phase", d.freshPhase),
            maxReuse = prefs.getFloat("max_reuse", d.maxReuse.toFloat()).toDouble(),
            ramp = prefs.getFloat("ramp", d.ramp.toFloat()).toDouble(),
            minCandidates = prefs.getInt("min_candidates", d.minCandidates),
            maxSameSource = prefs.getInt("max_same_source", d.maxSameSource),
            topicConflict = prefs.getFloat("topic_conflict", d.topicConflict.toFloat()).toDouble(),
            dupRetries = prefs.getInt("dup_retries", d.dupRetries)
        )
    }

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(value) = prefs.edit().putBoolean("enabled", value).apply()

    var uniqueOnly: Boolean
        get() = prefs.getBoolean("unique_only", false)
        set(value) = prefs.edit().putBoolean("unique_only", value).apply()

    /** Probability that ONE task of a slot is served from the pool, given [n] earlier generations of that slot. */
    fun reuseProbability(cfg: Config, n: Int): Double {
        if (!cfg.enabled || cfg.uniqueOnly || n < cfg.freshPhase) return 0.0
        return cfg.maxReuse * (1 - exp(-(n - cfg.freshPhase + 1) / cfg.ramp))
    }

    // ---- bookkeeping --------------------------------------------------------------------------------------------------

    fun totals(): Totals {
        helper.readableDatabase.rawQuery("SELECT COUNT(*), COALESCE(SUM(status = 'active'), 0), COALESCE(SUM(uses), 0) FROM tasks", null).use { c ->
            return if (c.moveToFirst()) Totals(c.getInt(0), c.getInt(1), c.getInt(2)) else Totals(0, 0, 0)
        }
    }

    /** Deletes every task and all bookkeeping. */
    fun clear() {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM tasks")
            db.execSQL("DELETE FROM task_seen")
            db.execSQL("DELETE FROM task_compositions")
            db.execSQL("DELETE FROM task_pool_stats")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    internal fun database(): SQLiteDatabase = helper.writableDatabase

    private fun now(): String = java.time.Instant.now().toString()

    private fun bump(db: SQLiteDatabase, slot: String, field: String, by: Int = 1): Int {
        require(field in setOf("requests", "reused_items", "generated_items", "duplicates"))
        // No UPSERT: minSdk 26 ships SQLite 3.18, which predates ON CONFLICT ... DO UPDATE.
        db.execSQL("INSERT OR IGNORE INTO task_pool_stats (slot, updated_at) VALUES (?, ?)", arrayOf(slot, now()))
        db.execSQL("UPDATE task_pool_stats SET $field = $field + ?, updated_at = ? WHERE slot = ?", arrayOf(by, now(), slot))
        db.rawQuery("SELECT $field FROM task_pool_stats WHERE slot = ?", arrayOf(slot)).use { c -> return if (c.moveToFirst()) c.getInt(0) else by }
    }

    private fun placeholders(n: Int) = List(n) { "?" }.joinToString(",")

    private val junk = Regex("[^\\p{L}\\p{N}\\s.,;:'\"()\\-?!%/&]")
    private fun clean(s: String?): String = (s ?: "").replace(junk, " ").replace(Regex("\\s+"), " ").trim().take(90)

    private class Chosen(val id: String, val reused: Boolean)

    private val poolId = Regex("^t([rg])_([0-9a-f]{12})_")

    /** Pool task ids behind the exercise ids an exam already holds. */
    private fun chosenIds(existing: List<Exercise>): List<Chosen> = existing.take(60).mapNotNull { e ->
        poolId.find(e.id)?.let { Chosen(it.groupValues[2], it.groupValues[1] == "r") }
    }

    // ---- plan ---------------------------------------------------------------------------------------------------------

    private class Candidate(val id: String, val skillTag: String?, val keywords: String, val sourceExam: String?, val uses: Int)

    /** Efraimidis–Spirakis weighted order: tasks served less often come first, but not always. */
    private fun weightedOrder(rows: List<Candidate>): List<Candidate> =
        rows.map { it to Random.nextDouble().pow(1.0 + it.uses) }.sortedByDescending { it.second }.map { it.first }

    private fun familyOf(slot: String): String = slot.substringAfter('.').substringBefore('.').uppercase()

    private val longFamilies = setOf("LISTENING", "READING", "WRITING", "TRUE_FALSE")

    private fun planTasks(slot: String, count: Int, scope: Scope, existing: List<Exercise>, expectedItems: Int, focus: List<String>): Plan {
        val cfg = config()
        if (!cfg.enabled) return Plan(emptyList(), emptyList(), 0)
        val db = helper.writableDatabase
        val family = familyOf(slot)
        val earlier = bump(db, slot, "requests") - 1
        val chosen = chosenIds(existing)
        val phase = if (cfg.uniqueOnly) "unique" else if (earlier < cfg.freshPhase) "initial" else "mixed"

        var picks = emptyList<Pick>()
        if (phase == "mixed") {
            var wanted = 0
            val p = reuseProbability(cfg, earlier)
            repeat(count) { if (Random.nextDouble() < p) wanted++ }
            if (count > 1) wanted = minOf(wanted, count - 1)                       // a slot always keeps at least one new task
            val reusedSoFar = chosen.count { it.reused }
            if (!slot.startsWith("practice.")) wanted = maxOf(0, minOf(wanted, expectedItems - 1 - reusedSoFar)) // and so does the whole exam
            if (wanted > 0) picks = pickTasks(db, slot, family, scope, cfg, wanted, chosen, focus.map { it.lowercase().trim().take(60) }.filter { it.isNotEmpty() }.take(5))
        }

        val avoid = avoidList(db, family, picks)
        if (picks.isNotEmpty()) {
            val ts = now()
            db.beginTransaction()
            try {
                for (p in picks) {
                    db.execSQL("INSERT OR IGNORE INTO task_seen (user_id, task_id, ts) VALUES (?,?,?)", arrayOf(TaskPoolDb.LOCAL_USER, p.taskId, ts))
                    db.execSQL("INSERT OR IGNORE INTO task_compositions (exam_id, task_id) VALUES (?,?)", arrayOf(scope.examId, p.taskId))
                    db.execSQL("UPDATE tasks SET uses = uses + 1, last_used_at = ? WHERE id = ?", arrayOf(ts, p.taskId))
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            bump(db, slot, "reused_items", picks.size)
        }
        return Plan(picks, avoid, cfg.dupRetries)
    }

    private fun pickTasks(db: SQLiteDatabase, slot: String, family: String, scope: Scope, cfg: Config, wanted: Int, chosen: List<Chosen>, focus: List<String>): List<Pick> {
        val rows = ArrayList<Candidate>()
        db.rawQuery(
            """SELECT id, skill_tag, keywords, source_exam, uses FROM tasks
               WHERE slot = ? AND cefr = ? AND target_lang = ? AND expl_lang = ? AND status = 'active'
                 AND id NOT IN (SELECT task_id FROM task_seen WHERE user_id = ${TaskPoolDb.LOCAL_USER})
               ORDER BY uses ASC, RANDOM() LIMIT 60""",
            arrayOf(slot, scope.level, scope.targetLang, scope.explLang)
        ).use { c ->
            while (c.moveToNext()) rows.add(Candidate(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4)))
        }
        val taken = chosen.map { it.id }.toSet()
        // Practice drills the learner's weak points: a grammar-type item is only reused when it is about one of them.
        val aimed = slot.startsWith("practice.") && focus.isNotEmpty() && family !in longFamilies
        val candidates = rows.filter { it.id !in taken && (!aimed || (it.skillTag != null && it.skillTag.lowercase() in focus)) }
        if (candidates.size < cfg.minCandidates) return emptyList() // a thin pool would only force repeats: generate instead

        val context = ArrayList<Candidate>()
        if (chosen.isNotEmpty()) {
            db.rawQuery("SELECT id, skill_tag, keywords, source_exam, uses FROM tasks WHERE id IN (${placeholders(chosen.size)})", chosen.map { it.id }.toTypedArray()).use { c ->
                while (c.moveToNext()) context.add(Candidate(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4)))
            }
        }
        val picked = ArrayList<Candidate>()
        var combinationChecks = 0
        for (c in weightedOrder(candidates)) {
            if (picked.size >= wanted) break
            val sameExam = context + picked
            if (sameExam.any { TaskFingerprint.jaccard(it.keywords, c.keywords) >= cfg.topicConflict }) continue                       // same subject twice in one exam
            if (c.sourceExam != null && sameExam.count { it.sourceExam == c.sourceExam } >= cfg.maxSameSource) continue               // too much of one old exam
            if (c.skillTag != null && picked.any { it.skillTag != null && it.skillTag.equals(c.skillTag, ignoreCase = true) }) continue // one drill per grammar point
            val ids = chosen.map { it.id } + picked.map { it.id } + c.id
            if (ids.size >= 3 && combinationChecks++ < 12) {                                                                           // an exam already holds exactly these tasks
                val same = db.rawQuery(
                    // The count is inlined: a bound parameter arrives as TEXT, which never equals the integer COUNT(*).
                    "SELECT 1 FROM task_compositions WHERE task_id IN (${placeholders(ids.size)}) GROUP BY exam_id HAVING COUNT(*) = ${ids.size} LIMIT 1",
                    ids.toTypedArray()
                ).use { it.moveToFirst() }
                if (same) continue
            }
            picked.add(c)
        }
        if (picked.isEmpty()) return emptyList()
        val out = ArrayList<Pick>()
        db.rawQuery("SELECT id, body FROM tasks WHERE id IN (${placeholders(picked.size)})", picked.map { it.id }.toTypedArray()).use { c ->
            while (c.moveToNext()) {
                try { out.add(Pick(c.getString(0), JSONObject(c.getString(1)))) } catch (e: Exception) { /* a corrupt row is skipped, never fatal */ }
            }
        }
        return out
    }

    /** Subjects already covered, for the model to steer away from: recent plus random older ones for long tasks, the reused grammar points for short ones. */
    private fun avoidList(db: SQLiteDatabase, family: String, picks: List<Pick>): List<String> {
        if (family !in longFamilies) {
            if (picks.isEmpty()) return emptyList()
            val out = LinkedHashSet<String>()
            db.rawQuery("SELECT skill_tag FROM tasks WHERE id IN (${placeholders(picks.size)})", picks.map { it.taskId }.toTypedArray()).use { c ->
                while (c.moveToNext()) clean(c.getString(0)).takeIf { it.isNotEmpty() }?.let(out::add)
            }
            return out.take(12)
        }
        val out = LinkedHashSet<String>()
        db.rawQuery("SELECT summary FROM tasks WHERE family = ? ORDER BY created_at DESC LIMIT 8", arrayOf(family)).use { c ->
            while (c.moveToNext()) clean(c.getString(0)).takeIf { it.isNotEmpty() }?.let(out::add)
        }
        db.rawQuery("SELECT summary FROM tasks WHERE family = ? ORDER BY RANDOM() LIMIT 7", arrayOf(family)).use { c ->
            while (c.moveToNext()) clean(c.getString(0)).takeIf { it.isNotEmpty() }?.let(out::add)
        }
        return out.take(15)
    }

    // ---- submit -------------------------------------------------------------------------------------------------------

    private sealed class Filed {
        class Stored(val id: String) : Filed()
        class Duplicate(val summary: String) : Filed()
        object Skipped : Filed()
    }

    private fun submitTask(db: SQLiteDatabase, slot: String, scope: Scope, exercise: Exercise, model: String?): Filed {
        val cfg = config()
        if (!cfg.enabled) return Filed.Skipped
        val obj = exercise.toJsonObject()
        val fp = TaskFingerprint.fingerprint(obj)
        val family = exercise.skill().name

        val near = ArrayList<Pair<TaskFingerprint.Stored, String>>()
        db.rawQuery(
            """SELECT exact_hash, answer_hash, simhash, keywords, summary FROM tasks
               WHERE family = ?1 AND (exact_hash = ?2 OR b0 = ${fp.bands[0]} OR b1 = ${fp.bands[1]} OR b2 = ${fp.bands[2]} OR b3 = ${fp.bands[3]} OR answer_hash = ?3
                 OR id IN (SELECT id FROM tasks WHERE family = ?1 ORDER BY created_at DESC LIMIT $RECENT_SCAN))""",
            arrayOf(family, fp.exact, fp.answer ?: "-")
        ).use { c ->
            while (c.moveToNext()) near.add(TaskFingerprint.Stored(c.getString(0), c.getString(1), c.getString(2), c.getString(3)) to c.getString(4))
        }
        for ((stored, summary) in near) {
            if (TaskFingerprint.duplicateReason(fp, stored) != null) {
                bump(db, slot, "duplicates")
                return Filed.Duplicate(summary)
            }
        }
        val total = db.rawQuery("SELECT COUNT(*) FROM tasks", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        if (total >= MAX_TASKS) return Filed.Skipped

        val id = Random.nextBytes(6).joinToString("") { "%02x".format(it) }
        val ts = now()
        val tag = obj.optString("skillTag").takeIf { it.isNotBlank() && !obj.isNull("skillTag") }?.let { clean(it).take(60) }
        val values = ContentValues().apply {
            put("id", id); put("slot", slot); put("family", family); put("type", obj.optString("type"))
            put("cefr", scope.level); put("target_lang", scope.targetLang); put("expl_lang", scope.explLang)
            put("skill_tag", tag); put("summary", clean(fp.summary).ifEmpty { obj.optString("type") })
            put("body", obj.toString()); put("words", fp.words)
            put("exact_hash", fp.exact); put("answer_hash", fp.answer); put("simhash", fp.simhash)
            put("b0", fp.bands[0]); put("b1", fp.bands[1]); put("b2", fp.bands[2]); put("b3", fp.bands[3])
            put("keywords", fp.keywords); put("source_exam", scope.examId)
            put("created_by", TaskPoolDb.LOCAL_USER); put("created_at", ts); put("model", model)
        }
        db.beginTransaction()
        try {
            db.insertOrThrow("tasks", null, values)
            db.execSQL("INSERT OR IGNORE INTO task_seen (user_id, task_id, ts) VALUES (?,?,?)", arrayOf(TaskPoolDb.LOCAL_USER, id, ts))
            db.execSQL("INSERT OR IGNORE INTO task_compositions (exam_id, task_id) VALUES (?,?)", arrayOf(scope.examId, id))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        bump(db, slot, "generated_items")
        return Filed.Stored(id)
    }

    // ---- the pooled generation ----------------------------------------------------------------------------------------

    private fun rand(): String = UUID.randomUUID().toString().take(6)

    /** The same exercise under a new id (its sub-item ids are derived from it, so they are rebuilt too). */
    private fun withId(exercise: Exercise, id: String): Exercise =
        JSONObject(exercise.toJsonObject().toString()).put("id", id).toExercise(id) ?: exercise

    /**
     * One "generate [count] tasks for this [slot]" request of the Exam / Final Exam / Practice: the pool may hand back tasks
     * to reuse (shuffled into a variation here), the app generates only the rest — told which subjects are already taken — and the new
     * tasks are filed in the pool. A new task the pool recognises as a duplicate is generated again once.
     *
     * @param existing   the exercises this exam already holds (their ids tell the pool what is already in it)
     * @param expectedItems how many tasks the whole exam will have (the pool keeps at least one of them new)
     * @param complementOf optional: extra "already covered" lines derived from the reused tasks
     * @param generate   the app's own generation of n tasks, told the subjects to stay away from
     */
    suspend fun pooledGenerate(
        slot: String,
        count: Int,
        scope: Scope,
        existing: List<Exercise> = emptyList(),
        expectedItems: Int = count,
        fallbackLevel: CefrLevel,
        avoidExtra: List<String> = emptyList(),
        complementOf: ((List<Exercise>) -> List<String>)? = null,
        focus: List<String> = emptyList(),
        generate: suspend (Int, List<String>) -> PracticeAiClient.ExerciseGenerationResult
    ): PracticeAiClient.ExerciseGenerationResult {
        var plan: Plan? = null
        try {
            plan = withContext(Dispatchers.IO) { planTasks(slot, count, scope, existing, expectedItems, focus) }
        } catch (e: Exception) {
            Log.w(TAG, "plan failed, generating without the pool", e)
        }
        if (plan == null) return generate(count, avoidExtra)

        val reused = plan.picks.mapNotNull { p ->
            TaskVariation.variantOf(p.body, "tr_${p.taskId}_${rand()}").toExercise("tr_${p.taskId}")
        }
        val avoid = plan.avoid + avoidExtra + (complementOf?.invoke(reused) ?: emptyList())
        val need = count - reused.size
        var base: PracticeAiClient.ExerciseGenerationResult.Ok? = null
        var fresh: List<Exercise> = emptyList()

        if (need > 0) {
            val generated = generate(need, avoid)
            if (generated !is PracticeAiClient.ExerciseGenerationResult.Ok) return generated
            base = generated
            fresh = file(slot, scope, generated.exerciseSet.exercises, plan.retries, generate, avoid)
        }
        val all = reused + fresh
        return PracticeAiClient.ExerciseGenerationResult.Ok(
            ExerciseSet(
                exercises = if (count > 1) all.shuffled() else all,
                generatedForLevel = base?.exerciseSet?.generatedForLevel ?: fallbackLevel,
                focusAreas = base?.exerciseSet?.focusAreas ?: emptyList()
            )
        )
    }

    /**
     * Files freshly generated tasks in the pool. Those the pool already has (a duplicate or a near-copy) are generated once more with
     * the clashing subject added to the avoid list; if that still clashes, the task is used anyway — an exam never fails over this — but not stored.
     */
    private suspend fun file(
        slot: String,
        scope: Scope,
        exercises: List<Exercise>,
        retries: Int,
        generate: suspend (Int, List<String>) -> PracticeAiClient.ExerciseGenerationResult,
        avoid: List<String>
    ): List<Exercise> {
        val kept = ArrayList<Exercise>()
        var pending = exercises
        var avoiding = avoid
        var attempt = 0
        while (true) {
            val duplicates = ArrayList<Pair<Exercise, String>>()
            for (exercise in pending) {
                val result = try {
                    withContext(Dispatchers.IO) { submitTask(helper.writableDatabase, slot, scope, exercise, null) }
                } catch (e: Exception) {
                    Log.w(TAG, "could not file a task", e)
                    Filed.Skipped
                }
                when (result) {
                    is Filed.Stored -> kept.add(withId(exercise, "tg_${result.id}_${rand()}"))
                    is Filed.Duplicate -> duplicates.add(exercise to result.summary)
                    Filed.Skipped -> kept.add(exercise)
                }
            }
            if (duplicates.isEmpty()) break
            if (attempt >= retries) { kept.addAll(duplicates.map { it.first }); break }
            attempt++
            avoiding = avoiding + duplicates.map { it.second }.filter { it.isNotBlank() }
            val again = generate(duplicates.size, avoiding)
            if (again !is PracticeAiClient.ExerciseGenerationResult.Ok) { kept.addAll(duplicates.map { it.first }); break }
            pending = again.exerciseSet.exercises
        }
        return kept
    }

    companion object {
        private const val TAG = "LinguaCall/TaskPool"
        private const val PREFS = "linguacall_task_pool"
        private const val MAX_TASKS = 20_000
        private const val RECENT_SCAN = 600

        @Volatile private var instance: TaskPool? = null

        fun get(context: Context): TaskPool =
            instance ?: synchronized(this) { instance ?: TaskPool(context).also { instance = it } }
    }
}
