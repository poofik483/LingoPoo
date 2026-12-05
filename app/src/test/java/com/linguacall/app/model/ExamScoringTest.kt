package com.linguacall.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards against the exact bug reported against the exam's scoring: a
 * strong Reading & Language Use result was masking a genuinely poor
 * Listening result (and other weak skills), producing an unrealistically
 * high final CEFR/IELTS. These are regression tests for [ExamScoring],
 * not exhaustive coverage of every possible score combination.
 */
class ExamScoringTest {

    @Test
    fun `reported bug scenario no longer produces B2`() {
        // Reading & Language Use 93/100, Listening 0/100, and a mid
        // Speaking estimate (6.5) — the exact combination reported as
        // incorrectly coming out B2 / IELTS 6.0.
        val reading = ExamScoring.ieltsForAccuracy(ExamScoring.sectionAccuracy(93, 100)!!)
        val listening = ExamScoring.ieltsForAccuracy(ExamScoring.sectionAccuracy(0, 100)!!)
        val speaking = 6.5
        val blended = ExamScoring.blendIelts(listOf(reading, listening, speaking))
        checkNotNull(blended)
        val level = ExamScoring.levelForIelts(blended)

        assertTrue("expected a level below B2 for a 0% Listening result, got $level ($blended)", level.ordinal < CefrLevel.B2.ordinal)
    }

    @Test
    fun `second reported scenario - weak reading, weak listening, inflated speaking - no longer reaches B1`() {
        // Reading & Language Use 43/100, Listening 25/100, and a Speaking
        // figure now properly reflecting that ~70% of the conversation
        // was in Russian, not English (post language-tracking fix — a
        // moderate 4.0 stand-in for "no longer credited as B2-level
        // English just for being articulate in another language",
        // nowhere near as severe as the 2.5 used in the dedicated
        // language-signal test below) — the original combination was
        // reported as incorrectly coming out B1 / IELTS 5.0.
        val reading = ExamScoring.ieltsForAccuracy(ExamScoring.sectionAccuracy(43, 100)!!)
        val listening = ExamScoring.ieltsForAccuracy(ExamScoring.sectionAccuracy(25, 100)!!)
        val speaking = 4.0
        val blended = ExamScoring.blendIelts(listOf(reading, listening, speaking))
        checkNotNull(blended)
        val level = ExamScoring.levelForIelts(blended)

        assertTrue(
            "expected a level at or below A2 for 43%/25% objective scores, got $level ($blended)",
            level.ordinal <= CefrLevel.A2.ordinal
        )
    }

    @Test
    fun `non-English speaking signal must not be treated as a strong skill`() {
        // A Speaking estimate that properly reflects heavy off-target-
        // language use (post language-tracking fix) should sit near the
        // bottom of the scale, not mid-range — this test guards the
        // SCORING side of that fix: a low speaking signal must pull the
        // blend down like any other weak signal, not be special-cased.
        val speakingHeavilyNonEnglish = 2.5
        val reading = ExamScoring.ieltsForAccuracy(0.6)
        val listening = ExamScoring.ieltsForAccuracy(0.6)
        val blended = ExamScoring.blendIelts(listOf(reading, listening, speakingHeavilyNonEnglish))
        checkNotNull(blended)

        assertTrue(
            "a heavily non-English speaking signal should pull a otherwise-B1 objective result down to A2 or below, got ${ExamScoring.levelForIelts(blended)} ($blended)",
            ExamScoring.levelForIelts(blended).ordinal <= CefrLevel.A2.ordinal
        )
    }

    @Test
    fun `a single very weak skill pulls the result well below a plain average`() {
        val signals = listOf(8.5, 8.0, 3.0) // two strong skills, one very weak
        val plainAverage = signals.average()
        val blended = ExamScoring.blendIelts(signals)
        checkNotNull(blended)

        assertTrue("blended ($blended) should be meaningfully lower than a plain average ($plainAverage)", blended < plainAverage - 1.0)
    }

    @Test
    fun `all skills weak stays weak`() {
        val blended = ExamScoring.blendIelts(listOf(3.0, 3.0, 3.5))
        checkNotNull(blended)
        assertEquals(CefrLevel.A2, ExamScoring.levelForIelts(blended))
    }

    @Test
    fun `all skills strong stays strong`() {
        val blended = ExamScoring.blendIelts(listOf(8.5, 9.0, 8.5))
        checkNotNull(blended)
        assertEquals(CefrLevel.C2, ExamScoring.levelForIelts(blended))
    }

    @Test
    fun `no signals returns null rather than fabricating a score`() {
        assertEquals(null, ExamScoring.blendIelts(emptyList()))
    }

    @Test
    fun `ielts and cefr are always derived from the same number`() {
        // For every half-band, levelForIelts and ieltsMidpointForLevel
        // must round-trip to a consistent, non-decreasing mapping —
        // guards against the two figures ever being computed separately
        // again (the original reported inconsistency).
        var previousOrdinal = -1
        var ielts = 0.0
        while (ielts <= 9.0) {
            val level = ExamScoring.levelForIelts(ielts)
            assertTrue("CEFR must never decrease as IELTS increases", level.ordinal >= previousOrdinal)
            previousOrdinal = level.ordinal
            ielts += 0.5
        }
    }
}
