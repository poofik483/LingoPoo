package com.linguacall.app.data.network

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [PracticeAiClient.repairTruncatedJson] exists because a live exam part
 * arrived with its script and every one of its ten questions fully
 * written, and was discarded whole for want of two closing brackets.
 */
class TruncatedJsonRepairTest {

    @Test
    fun `valid json is returned untouched`() {
        val json = """{"exercises":[{"type":"listening","script":"hello"}]}"""
        assertEquals(json, PracticeAiClient.repairTruncatedJson(json))
    }

    @Test
    fun `a response cut off mid-item keeps every completed item`() {
        val truncated = """{"exercises":[{"type":"listening","script":"a","blanks":[""" +
            """{"promptTemplate":"Name: ___","correctAnswers":["Smith"]},""" +
            """{"promptTemplate":"Cost: ___","correctAnswers":["20"]},""" +
            """{"promptTemplate":"Date: ___","correctAns"""
        val repaired = PracticeAiClient.repairTruncatedJson(truncated)
        assertNotNull("a repairable response must not be thrown away", repaired)
        val blanks = JSONObject(repaired!!)
            .getJSONArray("exercises").getJSONObject(0).getJSONArray("blanks")
        // The two finished gaps survive; only the half-written third goes.
        assertEquals(2, blanks.length())
        assertEquals("Smith", blanks.getJSONObject(0).getJSONArray("correctAnswers").getString(0))
    }

    @Test
    fun `brackets inside string values are not mistaken for structure`() {
        // The exact shape that broke a live Listening part: a map
        // preamble whose text contains square brackets.
        val truncated = """{"exercises":[{"type":"listening",""" +
            """"blankPreamble":"MAP\n 1. Gate -> [ Entrance ]\n 2. Cafe -> [ West ]",""" +
            """"blanks":[{"promptTemplate":"Gate: ___","correctAnswers":["north"]},{"promptTem"""
        val repaired = PracticeAiClient.repairTruncatedJson(truncated)
        assertNotNull(repaired)
        val exercise = JSONObject(repaired!!).getJSONArray("exercises").getJSONObject(0)
        assertEquals("MAP\n 1. Gate -> [ Entrance ]\n 2. Cafe -> [ West ]", exercise.getString("blankPreamble"))
        assertEquals(1, exercise.getJSONArray("blanks").length())
    }

    @Test
    fun `a response with nothing complete in it is not salvaged`() {
        assertNull(PracticeAiClient.repairTruncatedJson("""{"exercises":[{"type":"listen"""))
    }
}
