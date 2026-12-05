package com.linguacall.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the reported bug: a call that started in Russian
 * kept having its LATER English turns mis-detected as Russian (then
 * Ukrainian/Bulgarian/Latvian), as if the first turn's language had
 * "locked in". [SpeechLanguageDetection.classify] is stateless and pure
 * — these tests simulate a whole conversation as a SEQUENCE of
 * independent calls (never passing one call's result into the next) and
 * assert every turn is classified purely from its own input, proving
 * there is no shared/global state for an earlier turn to leak through.
 */
class SpeechLanguageDetectionTest {

    private val english = "english"
    private val russian = "russian"

    private fun classify(name: String?, wordCount: Int = 5) =
        SpeechLanguageDetection.classify(name, wordCount, targetLanguageName = english, explanationLanguageName = russian)

    /** 1. English -> English -> Russian -> English */
    @Test
    fun `english english russian english is detected exactly as spoken`() {
        val sequence = listOf(english, english, russian, english).map { classify(it) }
        assertEquals(listOf(true, true, false, true), sequence.map { it.matchesTarget })
        assertEquals(listOf(false, false, true, false), sequence.map { it.matchesExplanation })
    }

    /** 2. Russian -> English -> English -> Russian -> English */
    @Test
    fun `russian english english russian english is detected exactly as spoken`() {
        val sequence = listOf(russian, english, english, russian, english).map { classify(it) }
        assertEquals(listOf(false, true, true, false, true), sequence.map { it.matchesTarget })
    }

    /** 3. English with a strong accent (still reported as "english" by Whisper) should remain English. */
    @Test
    fun `accented english is still classified as english`() {
        val result = classify(english, wordCount = 8)
        assertTrue(result.matchesTarget)
        assertEquals(SpeechLanguageDetection.Confidence.HIGH, result.confidence)
    }

    /** 4. Garbled/noisy transcription that Whisper still reports as English must not be turned into another language. */
    @Test
    fun `transcription noise does not flip the detected language`() {
        val result = classify(english, wordCount = 6)
        assertTrue(result.matchesTarget)
        assertEquals(english, result.languageName)
    }

    /** 5. Russian -> English -> (much later) English must still be detected as English, not dragged back to Russian by the earlier turn. */
    @Test
    fun `an english turn long after an earlier russian turn is still english`() {
        val early = classify(russian)
        val later = classify(english, wordCount = 6)
        assertEquals(false, early.matchesTarget)
        assertEquals(true, later.matchesTarget)
    }

    /** 6. English -> Russian -> (later) Russian must actually be detected as Russian — switching INTO the explanation language must also work, not just switching out of it. */
    @Test
    fun `an english turn followed by russian correctly detects the russian turn`() {
        val first = classify(english)
        val second = classify(russian)
        assertTrue(first.matchesTarget)
        assertTrue(second.matchesExplanation)
        assertEquals(false, second.matchesTarget)
    }

    /** 7. Multiple switches in one conversation — every turn classified purely on its own input. */
    @Test
    fun `multiple language switches in one conversation are each detected independently`() {
        val spoken = listOf(english, russian, english, english, russian, english, russian)
        val results = spoken.map { classify(it) }
        assertEquals(spoken.map { it == english }, results.map { it.matchesTarget })
    }

    /** 8. No usable signal at all (Whisper omitted "language") must be marked uncertain, never silently assigned an arbitrary language. */
    @Test
    fun `no detected language is uncertain, not assumed to be the target or anything else`() {
        val result = classify(null)
        assertNull(result.languageName)
        assertEquals(SpeechLanguageDetection.Confidence.UNCERTAIN, result.confidence)
        assertEquals(false, result.matchesTarget)
        assertEquals(false, result.matchesExplanation)
    }

    @Test
    fun `a very short clip is low confidence even when the name matches the target`() {
        val result = classify(english, wordCount = 1)
        assertTrue(result.matchesTarget)
        assertEquals(SpeechLanguageDetection.Confidence.LOW, result.confidence)
    }

    @Test
    fun `an unrecognized language name is still reported rather than silently dropped`() {
        // The original bug: an earlier version silently mapped any name
        // outside a hardcoded five-language allowlist to null, hiding a
        // real mismatch (e.g. Ukrainian) from ever being corrected.
        val result = classify("ukrainian", wordCount = 5)
        assertEquals("ukrainian", result.languageName)
        assertEquals(false, result.matchesTarget)
        assertEquals(false, result.matchesExplanation)
    }

    @Test
    fun `whisper name mapping covers this app's supported languages`() {
        assertEquals("english", SpeechLanguageDetection.whisperNameForLanguageCode("en"))
        assertEquals("russian", SpeechLanguageDetection.whisperNameForLanguageCode("ru"))
        assertEquals("spanish", SpeechLanguageDetection.whisperNameForLanguageCode("es"))
        assertEquals("french", SpeechLanguageDetection.whisperNameForLanguageCode("fr"))
        assertEquals("german", SpeechLanguageDetection.whisperNameForLanguageCode("de"))
        assertNull(SpeechLanguageDetection.whisperNameForLanguageCode("xx"))
    }
}
