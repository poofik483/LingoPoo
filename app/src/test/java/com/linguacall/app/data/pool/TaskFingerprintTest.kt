package com.linguacall.app.data.pool

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * The expected values below were produced by the web app's own `worker/taskFingerprint.js`
 * (`fingerprint()` of the same two exercises). A pool imported from the web's D1 database stores
 * those hashes, so this port has to reproduce them bit for bit — otherwise imported tasks would
 * never be recognised as duplicates of freshly generated ones.
 */
class TaskFingerprintTest {

    private val reading = JSONObject(
        """{"type":"reading_comprehension","title":"The Café Résumé of Zürich",
        "passage":"Over the past decade, the cafés of Zürich have changed dramatically. Prices rose by 12 percent while visitors numbers fell; many owners blamed rents.",
        "gapPreamble":null,
        "questions":[{"prompt":"What happened to prices?","options":["They fell","They rose","Stayed","Doubled"],"correctIndex":1}],
        "gaps":[{"promptTemplate":"Prices: up ___ percent","correctAnswers":["12","twelve"]}],
        "statements":[{"statement":"Visitors increased.","answer":"FALSE"}],"matching":[]}"""
    )

    private val single = JSONObject(
        """{"type":"single_choice","prompt":"She ___ to work every day.","options":["go","goes","going","gone"],"correctIndex":1}"""
    )

    @Test
    fun longTaskMatchesTheWebFingerprint() {
        val fp = TaskFingerprint.fingerprint(reading)
        assertEquals("620e83f8ead255d7", fp.exact)
        assertEquals("332edd711ea2595a", fp.answer)
        assertEquals("552979f044423e0b", fp.simhash)
        assertEquals(listOf(21801, 31216, 17474, 15883), fp.bands.toList())
        assertEquals("changed doubled dramatically fell happened increased numbers percent prices rose visitors zurich", fp.keywords)
        assertEquals(44, fp.words)
        assertEquals("The Café Résumé of Zürich", fp.summary)
        assertTrue(fp.long)
    }

    @Test
    fun shortTaskMatchesTheWebFingerprint() {
        val fp = TaskFingerprint.fingerprint(single)
        assertEquals("6636b30f47e9eb0a", fp.exact)
        assertEquals("09784e5b6bbef85a", fp.answer)
        assertEquals("342b917510000c4c", fp.simhash)
        assertEquals(listOf(13355, 37237, 4096, 3148), fp.bands.toList())
        assertEquals("every goes going gone work", fp.keywords)
        assertEquals(9, fp.words)
        assertEquals("She  to work every day.", fp.summary)
    }

    @Test
    fun identicalTaskIsAnExactDuplicateAndADifferentOneIsNot() {
        val a = TaskFingerprint.fingerprint(single)
        val same = TaskFingerprint.Stored(a.exact, a.answer, a.simhash, a.keywords)
        assertEquals("exact", TaskFingerprint.duplicateReason(a, same))
        val other = TaskFingerprint.fingerprint(reading)
        assertNull(TaskFingerprint.duplicateReason(a, TaskFingerprint.Stored(other.exact, other.answer, other.simhash, other.keywords)))
    }

    @Test
    fun variationShufflesOptionsAndKeepsTheCorrectAnswer() {
        repeat(20) { seed ->
            val v = TaskVariation.variantOf(single, "tr_x", Random(seed))
            val options = (0 until 4).map { v.getJSONArray("options").getString(it) }
            assertEquals(setOf("go", "goes", "going", "gone"), options.toSet())
            assertEquals("goes", options[v.getInt("correctIndex")])
            assertEquals("tr_x", v.getString("id"))
        }
        assertNotNull(TaskVariation.variantOf(reading, "tr_y").getJSONArray("questions"))
    }

    @Test
    fun sqlValuesTupleParsesEscapedQuotesNullsAndNumbers() {
        val values = TaskPoolImporter.parseValues("'ab12','it''s, fine',NULL,42,''")
        assertEquals(listOf("ab12", "it's, fine", null, 42.0, ""), values)
    }
}
