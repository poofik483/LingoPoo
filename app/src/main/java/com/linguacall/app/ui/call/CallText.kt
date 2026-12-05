package com.linguacall.app.ui.call

/** Text rules applied to a tutor reply before it is spoken — ports of the web app's `js/callText.js` helpers. */
object CallText {

    private val SENTENCE = Regex("[^.!?\\n]+[.!?]*[\\s]*")
    private val QUESTION_END = Regex("\\?\\s*$")

    /**
     * A spoken reply asks ONE question. The prompt says so, but a model can ignore it and read out a whole questionnaire ("Where do
     * you live? What do you like? What do you study?"), so this is the enforcement: when a reply holds two or more real questions,
     * everything after the first real one is dropped. A "real" question is a question sentence of 4+ words — "Really?" or "Oh yes?"
     * are reactions and are kept. Whatever came before the first real question (greeting, reaction) stays.
     */
    fun limitToOneQuestion(text: String): String {
        val sentences = SENTENCE.findAll(text).map { it.value }.toList()
        val isRealQuestion = { s: String -> QUESTION_END.containsMatchIn(s) && s.trim().split(Regex("\\s+")).size >= 4 }
        val real = sentences.filter(isRealQuestion)
        if (real.size < 2) return text
        val cutAt = sentences.indexOf(real[0]) + 1
        return sentences.subList(0, cutAt).joinToString("").trim()
    }

    /**
     * The closing line of a call must not be a question. Drops every question sentence from [text] (a model that "wraps up" with
     * "…so, what else would you like to talk about?" has not ended anything) and returns what is left, possibly "".
     */
    fun withoutQuestions(text: String): String =
        SENTENCE.findAll(text).map { it.value }.filter { !QUESTION_END.containsMatchIn(it) }.joinToString("").trim()
}
