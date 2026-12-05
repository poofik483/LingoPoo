package com.linguacall.app.data.pool

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.util.JsonReader
import android.util.JsonToken
import com.linguacall.app.data.network.NetworkClients
import com.linguacall.app.model.toExercise
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader

/**
 * Fills the local [TaskPool] from the web app's D1 `tasks` table. Two ways in, matching the two
 * ways to get at that data:
 *
 *  - [importFile]: a file exported from D1 — either the SQL dump of `wrangler d1 export linguacall-db --remote --table tasks --output tasks.sql`
 *    or the JSON of `wrangler d1 execute linguacall-db --remote --json --command "SELECT * FROM tasks"` (the `results` rows, or a bare array of rows).
 *  - [pullFromD1]: straight from Cloudflare's D1 HTTP API with an API token that may read the database.
 *
 * Every row is validated with the app's own parser ([toExercise]) before it is stored — a row that no
 * longer parses is skipped — and a row whose id is already in the pool is left alone, so importing the
 * same export twice is harmless. Imported rows start as "never served here" (`uses` = 0).
 */
object TaskPoolImporter {

    data class Result(val imported: Int, val skipped: Int)

    /** The `tasks` columns in D1's own order (a positional `INSERT INTO tasks VALUES (...)` follows it). */
    private val COLUMNS = listOf(
        "id", "slot", "family", "type", "cefr", "target_lang", "expl_lang", "skill_tag", "summary", "body", "words",
        "exact_hash", "answer_hash", "simhash", "b0", "b1", "b2", "b3", "keywords", "source_exam", "status", "uses",
        "created_by", "created_at", "last_used_at", "model"
    )
    private val REQUIRED = listOf(
        "id", "slot", "family", "type", "cefr", "target_lang", "expl_lang", "summary", "body", "words",
        "exact_hash", "simhash", "b0", "b1", "b2", "b3", "keywords", "created_at"
    )
    private val SLOT = Regex("^(final|exam|practice)\\.(listening|reading|writing|grammar|word_form|true_false)(\\.p[1-9])?$")
    private val ID = Regex("^[0-9a-f]{12}$")

    private class Counter(var imported: Int = 0, var skipped: Int = 0)

    /** Whether a row carries everything the pool needs and its task still parses with the app's own parser. */
    internal fun isImportable(row: Map<String, Any?>): Boolean {
        fun str(k: String): String? = row[k]?.toString()?.takeIf { it.isNotEmpty() && it != "null" }
        if (REQUIRED.any { row[it] == null }) return false
        return ID.matches(str("id")!!) && SLOT.matches(str("slot")!!) && try {
            JSONObject(str("body")!!).toExercise("check") != null
        } catch (e: Exception) {
            false
        }
    }

    /** Inserts one row; counted as skipped when it is malformed or already present. */
    private fun insertRow(db: SQLiteDatabase, row: Map<String, Any?>, counter: Counter) {
        fun str(k: String): String? = row[k]?.toString()?.takeIf { it.isNotEmpty() && it != "null" }
        fun int(k: String): Int? = (row[k] as? Number)?.toInt() ?: str(k)?.toDoubleOrNull()?.toInt()
        if (!isImportable(row)) { counter.skipped++; return }
        val id = str("id")!!
        val slot = str("slot")!!
        val body = str("body")!!
        val status = if (str("status") == "retired") "retired" else "active"
        val values = ContentValues().apply {
            put("id", id); put("slot", slot); put("family", str("family")); put("type", str("type"))
            put("cefr", str("cefr")); put("target_lang", str("target_lang")); put("expl_lang", str("expl_lang"))
            put("skill_tag", str("skill_tag")); put("summary", str("summary")); put("body", body)
            put("words", int("words") ?: 0); put("exact_hash", str("exact_hash")); put("answer_hash", str("answer_hash"))
            put("simhash", str("simhash"))
            put("b0", int("b0") ?: 0); put("b1", int("b1") ?: 0); put("b2", int("b2") ?: 0); put("b3", int("b3") ?: 0)
            put("keywords", str("keywords") ?: ""); put("source_exam", str("source_exam")); put("status", status)
            put("uses", 0); put("created_by", TaskPoolDb.LOCAL_USER); put("created_at", str("created_at")); put("last_used_at", null as String?)
            put("model", str("model"))
        }
        if (db.insertWithOnConflict("tasks", null, values, SQLiteDatabase.CONFLICT_IGNORE) == -1L) counter.skipped++ else counter.imported++
    }

    // ---- file ---------------------------------------------------------------------------------------------------------

    /** Loads an export file (SQL dump or JSON, detected from its first character). */
    suspend fun importFile(pool: TaskPool, open: () -> InputStream, onProgress: (Int) -> Unit = {}): Result = withContext(Dispatchers.IO) {
        val db = pool.database()
        val counter = Counter()
        val first = open().use { stream ->
            val reader = InputStreamReader(stream, Charsets.UTF_8)
            var c = reader.read()
            if (c == 0xFEFF) c = reader.read()      // byte-order mark
            while (c != -1 && c.toChar().isWhitespace()) c = reader.read()
            c
        }
        db.beginTransaction()
        try {
            open().use { stream ->
                val reader = BufferedReader(InputStreamReader(stream, Charsets.UTF_8), 1 shl 16)
                if (first == '['.code || first == '{'.code) importJson(db, reader, counter, onProgress) else importSql(db, reader, counter, onProgress)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        Result(counter.imported, counter.skipped)
    }

    private fun importJson(db: SQLiteDatabase, reader: BufferedReader, counter: Counter, onProgress: (Int) -> Unit) {
        val json = JsonReader(reader)
        json.isLenient = true
        fun scalar(json: JsonReader): Any? = when (json.peek()) {
            JsonToken.STRING -> json.nextString()
            JsonToken.NUMBER -> json.nextDouble()
            JsonToken.BOOLEAN -> json.nextBoolean()
            JsonToken.NULL -> { json.nextNull(); null }
            else -> { json.skipValue(); null }
        }
        // A row is an object carrying "id" and "body"; a wrapper ([{results: [...]}], {tasks: [...]}) is walked into.
        fun scan(json: JsonReader) {
            when (json.peek()) {
                JsonToken.BEGIN_ARRAY -> { json.beginArray(); while (json.hasNext()) scan(json); json.endArray() }
                JsonToken.BEGIN_OBJECT -> {
                    json.beginObject()
                    val row = HashMap<String, Any?>()
                    while (json.hasNext()) {
                        val name = json.nextName()
                        val next = json.peek()
                        if (next == JsonToken.BEGIN_ARRAY || next == JsonToken.BEGIN_OBJECT) {
                            if (name == "results" || name == "tasks" || name == "result" || name == "rows") scan(json) else json.skipValue()
                        } else {
                            row[name] = scalar(json)
                        }
                    }
                    json.endObject()
                    if (row.containsKey("id") && row.containsKey("body")) {
                        insertRow(db, row, counter)
                        if ((counter.imported + counter.skipped) % 25 == 0) onProgress(counter.imported)
                    }
                }
                else -> json.skipValue()
            }
        }
        scan(json)
    }

    /** Runs through the statements of an SQL dump and loads the INSERTs into `tasks`; everything else (CREATE, other tables) is ignored. */
    private fun importSql(db: SQLiteDatabase, reader: BufferedReader, counter: Counter, onProgress: (Int) -> Unit) {
        val statement = StringBuilder()
        var inString = false
        var pendingQuote = false
        var lineComment = false
        while (true) {
            val code = reader.read()
            if (code == -1) break
            val ch = code.toChar()
            if (lineComment) { if (ch == '\n') lineComment = false; continue }
            if (inString) {
                if (pendingQuote) {
                    if (ch == '\'') { statement.append(ch); pendingQuote = false; continue } // '' is an escaped quote
                    inString = false                                                           // the previous quote closed the string:
                    pendingQuote = false                                                       // handle this character as ordinary SQL
                } else {
                    statement.append(ch)
                    if (ch == '\'') pendingQuote = true
                    continue
                }
            }
            when {
                ch == '\'' -> { inString = true; statement.append(ch) }
                ch == '-' && statement.endsWith("-") -> { statement.setLength(statement.length - 1); lineComment = true }
                ch == ';' -> finishStatement(db, statement, counter, onProgress)
                else -> statement.append(ch)
            }
        }
        if (statement.isNotBlank()) finishStatement(db, statement, counter, onProgress)
    }

    private val INSERT = Regex(
        "^\\s*INSERT\\s+(?:OR\\s+\\w+\\s+)?INTO\\s+[\"`\\[]?tasks[\"`\\]]?\\s*(?:\\(([^)]*)\\))?\\s*VALUES\\s*\\((.*)\\)\\s*;?\\s*$",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    /** One `INSERT INTO tasks ... VALUES (...)` statement as a column -> value map; null when it is not a `tasks` insert or its shape is off. */
    internal fun parseInsert(text: String): Map<String, Any?>? {
        val m = INSERT.find(text) ?: return null
        val names = m.groupValues[1].takeIf { it.isNotBlank() }
            ?.split(',')?.map { it.trim().trim('"', '`', '[', ']') } ?: COLUMNS
        val values = parseValues(m.groupValues[2])
        return if (values.size == names.size) names.zip(values).toMap() else null
    }

    private fun finishStatement(db: SQLiteDatabase, statement: StringBuilder, counter: Counter, onProgress: (Int) -> Unit) {
        val text = statement.toString()
        statement.setLength(0)
        if (!INSERT.containsMatchIn(text)) return
        val row = parseInsert(text)
        if (row == null) { counter.skipped++; return }
        insertRow(db, row, counter)
        if ((counter.imported + counter.skipped) % 25 == 0) onProgress(counter.imported)
    }

    /** The comma-separated SQL literals of a VALUES tuple: 'strings' (with '' escapes), numbers and NULL. */
    internal fun parseValues(text: String): List<Any?> {
        val out = ArrayList<Any?>()
        var i = 0
        val n = text.length
        while (i < n) {
            while (i < n && (text[i] == ',' || text[i].isWhitespace())) i++
            if (i >= n) break
            if (text[i] == '\'') {
                val sb = StringBuilder()
                i++
                while (i < n) {
                    if (text[i] == '\'') {
                        if (i + 1 < n && text[i + 1] == '\'') { sb.append('\''); i += 2 } else { i++; break }
                    } else { sb.append(text[i]); i++ }
                }
                out.add(sb.toString())
            } else {
                val start = i
                while (i < n && text[i] != ',') i++
                val token = text.substring(start, i).trim()
                out.add(if (token.equals("NULL", ignoreCase = true)) null else token.toDoubleOrNull() ?: token)
            }
        }
        return out
    }

    // ---- Cloudflare D1 ------------------------------------------------------------------------------------------------

    private const val PAGE = 40

    /**
     * Reads the `tasks` table through Cloudflare's D1 HTTP API (`POST /accounts/{id}/d1/database/{id}/query`), a page at a time.
     * [token] needs the "D1: Read" permission for that account.
     */
    suspend fun pullFromD1(
        pool: TaskPool,
        accountId: String,
        databaseId: String,
        token: String,
        onProgress: (Int) -> Unit = {}
    ): Result = withContext(Dispatchers.IO) {
        val db = pool.database()
        val counter = Counter()
        val url = "https://api.cloudflare.com/client/v4/accounts/${accountId.trim()}/d1/database/${databaseId.trim()}/query"
        var offset = 0
        while (true) {
            val payload = JSONObject()
                .put("sql", "SELECT ${COLUMNS.joinToString(", ")} FROM tasks ORDER BY created_at, id LIMIT ? OFFSET ?")
                .put("params", JSONArray().put(PAGE).put(offset))
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${token.trim()}")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            val rows = NetworkClients.resilient.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                val parsed = try { JSONObject(text) } catch (e: Exception) { null }
                if (!response.isSuccessful || parsed?.optBoolean("success") == false) {
                    val message = parsed?.optJSONArray("errors")?.optJSONObject(0)?.optString("message")?.takeIf { it.isNotBlank() }
                    throw IllegalStateException("Cloudflare D1: ${message ?: "HTTP ${response.code}"}")
                }
                parsed?.optJSONArray("result")?.optJSONObject(0)?.optJSONArray("results") ?: JSONArray()
            }
            if (rows.length() == 0) break
            db.beginTransaction()
            try {
                for (i in 0 until rows.length()) {
                    val obj = rows.optJSONObject(i) ?: continue
                    val row = HashMap<String, Any?>()
                    obj.keys().forEach { k -> row[k] = if (obj.isNull(k)) null else obj.get(k) }
                    insertRow(db, row, counter)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            onProgress(counter.imported)
            if (rows.length() < PAGE) break
            offset += PAGE
        }
        Result(counter.imported, counter.skipped)
    }
}
