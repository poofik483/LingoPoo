package com.linguacall.app.data.pool

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `d1_tasks_sample.sql` is a handful of real rows of the web app's D1 `tasks` table (written by its Worker), in the form
 * `wrangler d1 export` produces. Loading them here proves two things: the importer reads that format, and the fingerprint code
 * reproduces the hashes the Worker stored — so an imported pool recognises duplicates of what the app generates later.
 */
class TaskPoolImportTest {

    private val rows: List<Map<String, Any?>> by lazy {
        val text = javaClass.classLoader!!.getResourceAsStream("d1_tasks_sample.sql")!!.bufferedReader(Charsets.UTF_8).readText()
        text.lines().filter { it.startsWith("INSERT INTO") }.mapNotNull { TaskPoolImporter.parseInsert(it) }
    }

    @Test
    fun everyExportedRowIsReadAndAccepted() {
        assertTrue("sample should hold several rows", rows.size >= 4)
        for (row in rows) {
            assertEquals(26, row.size)
            assertTrue("row ${row["id"]} should be importable", TaskPoolImporter.isImportable(row))
        }
    }

    @Test
    fun fingerprintsMatchWhatTheWorkerStored() {
        for (row in rows) {
            val body = JSONObject(row["body"] as String)
            val fp = TaskFingerprint.fingerprint(body)
            val id = row["id"]
            assertEquals("exact_hash of $id", row["exact_hash"], fp.exact)
            assertEquals("simhash of $id", row["simhash"], fp.simhash)
            assertEquals("answer_hash of $id", row["answer_hash"], fp.answer)
            assertEquals("keywords of $id", row["keywords"], fp.keywords)
            assertEquals("bands of $id", listOf(row["b0"], row["b1"], row["b2"], row["b3"]).map { (it as Number).toInt() }, fp.bands.toList())
            assertEquals("words of $id", (row["words"] as Number).toInt(), fp.words)
        }
    }

    @Test
    fun aStoredTaskIsItsOwnDuplicate() {
        val row = rows.first()
        val fp = TaskFingerprint.fingerprint(JSONObject(row["body"] as String))
        val stored = TaskFingerprint.Stored(row["exact_hash"] as String, row["answer_hash"] as String?, row["simhash"] as String, row["keywords"] as String)
        assertNotNull(TaskFingerprint.duplicateReason(fp, stored))
    }
}
