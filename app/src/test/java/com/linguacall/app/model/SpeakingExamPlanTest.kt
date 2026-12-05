package com.linguacall.app.model

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The spoken exam's structure is enforced by turn counts, not by the
 * model's cooperation (see `CallActivity.runCallFlowBody`) — so these
 * numbers have to be mutually consistent or a phase silently never
 * happens. That failure mode is invisible at runtime: the interview just
 * quietly ends before its most informative part, and the level estimate
 * is built on weaker evidence without anything looking wrong.
 */
class SpeakingExamPlanTest {

    @Test
    fun `every plan leaves room for all three phases before it is allowed to wrap up`() {
        SpeakingExamPlan.entries.forEach { plan ->
            assertTrue("${plan.name}: the cue card must come after some warm-up questions", plan.cueCardTurn >= 2)
            // The long turn is offered, the student answers, one follow-up
            // — only then can Part 3 start.
            assertTrue("${plan.name}: Part 3 must start after the long turn and its follow-up", plan.part3StartTurn > plan.cueCardTurn + 1)
            assertTrue(
                "${plan.name}: wrapping up must not become possible before Part 3 has had ${plan.part3Turns} turns",
                plan.minUserTurns >= plan.part3StartTurn + plan.part3Turns - 1
            )
            assertTrue("${plan.name}: the hard ceiling must be above the earliest allowed wrap-up", plan.maxUserTurns > plan.minUserTurns)
            assertTrue("${plan.name}: needs enough wall-clock time for its turns", plan.maxDurationSeconds >= plan.minUserTurns * 30)
        }
    }

    @Test
    fun `the final exam interview is substantially longer than the standard one`() {
        val standard = SpeakingExamPlan.STANDARD
        val full = SpeakingExamPlan.FULL
        assertTrue("the Final Exam must collect more speaking evidence", full.minUserTurns > standard.minUserTurns)
        assertTrue(full.part3Turns > standard.part3Turns)
        assertTrue(full.maxDurationSeconds > standard.maxDurationSeconds)
    }

    @Test
    fun `an unknown or missing plan name falls back to the short interview`() {
        // The safe direction: an intent extra that's absent or from an
        // older build must not silently commit someone to a 14-minute call.
        assertTrue(SpeakingExamPlan.fromName(null) == SpeakingExamPlan.STANDARD)
        assertTrue(SpeakingExamPlan.fromName("nonsense") == SpeakingExamPlan.STANDARD)
        assertTrue(SpeakingExamPlan.fromName("full") == SpeakingExamPlan.FULL)
    }
}
