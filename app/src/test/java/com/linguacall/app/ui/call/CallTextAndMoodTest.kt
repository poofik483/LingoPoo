package com.linguacall.app.ui.call

import com.linguacall.app.avatar.ui.AvatarMood
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The expected values come from the web app's own `js/avatarMood.js` / `js/callText.js` run on the same inputs: this code is a
 * port, and a reply that parses differently here than there would speak or animate differently.
 */
class CallTextAndMoodTest {

    private val raw = "[happy] Nice to hear that! Hello again. [curious] What did you do there? [eyes:small] [mouth:none] [sighs] Tell me more about it."

    @Test
    fun emotionTagsAreRemovedAndHoldUntilTheNextTag() {
        val r = AvatarMood.extractEmotionTags(raw)
        assertEquals("Nice to hear that! Hello again. What did you do there? Tell me more about it.", r.text)
        assertEquals(
            listOf(
                Triple("nicetohearth", "happy", true),
                Triple("helloagain", "happy", false),
                Triple("whatdidyoudo", "curious", true),
                Triple("tellmemoreab", "curious", false)
            ),
            r.tagged.map { Triple(it.key, it.tag, it.fresh) }
        )
        assertEquals(listOf("eyes:SMALL", "mouth:NONE"), r.commands.map { "${it.part}:${it.value}" })
    }

    @Test
    fun sentencesShareTheSpeakingTimeAndUntaggedOnesInheritTheMood() {
        val r = AvatarMood.extractEmotionTags(raw)
        val s = AvatarMood.splitSentences(r.text, r.tagged)
        assertEquals(listOf("happy", "inherit", "curious", "inherit"), s.map { it.mood })
        assertEquals(listOf(true, false, true, false), s.map { it.explicit })
        assertEquals(0.2432, s[0].end, 0.0001)
        assertEquals(0.4054, s[1].end, 0.0001)
        assertEquals(0.7027, s[2].end, 0.0001)
        assertEquals(1.0, s[3].end, 0.0001)
    }

    @Test
    fun historyKeepsTheTagsAndFaceCommands() {
        val r = AvatarMood.extractEmotionTags(raw)
        assertEquals(
            "[eyes:SMALL] [mouth:NONE] [happy] Nice to hear that! Hello again. [curious] What did you do there? Tell me more about it.",
            AvatarMood.withEmotionTags(r.text, r.tagged, r.commands)
        )
    }

    @Test
    fun aliasesMapToTheCanonicalTags() {
        val r = AvatarMood.extractEmotionTags("[wink] Hi. [sad] Oh no. [joy] Yay")
        assertEquals("Hi. Oh no. Yay", r.text)
        assertEquals(listOf("playful", "sad", "happy"), r.tagged.map { it.tag })
    }

    @Test
    fun untaggedRepliesGuessOnlyTheSafeMoodsFromTheWords() {
        val guesses = listOf("Hello there!", "See you later", "That is great, well done", "Thanks a lot", "Do you like it?", "Wow", "Привет!", "I am sorry about that", "Just a plain statement.")
            .map { AvatarMood.classifySentence(it) }
        assertEquals(listOf("greet", "bye", "praise", "thanks", "question", "surprise", "greet", "sorry", "neutral"), guesses)
        val plain = AvatarMood.splitSentences("Hello there! Can you tell me your name? Let me think about this.")
        assertEquals(listOf("greet", "question", "think"), plain.map { it.mood })
        assertNull(plain[0].tag)
    }

    @Test
    fun aSpokenReplyAsksOneRealQuestion() {
        assertEquals("Great answer. Where do you live?", CallText.limitToOneQuestion("Great answer. Where do you live? What do you study? Why?"))
        // a short "Really?" is a reaction, not a question: both sentences stay
        assertEquals("Really? Where do you live now?", CallText.limitToOneQuestion("Really? Where do you live now?"))
    }

    @Test
    fun aClosingLineHoldsNoQuestion() {
        assertEquals("Thank you for talking. Goodbye.", CallText.withoutQuestions("Thank you for talking. What else do you want to say? Goodbye."))
    }
}
