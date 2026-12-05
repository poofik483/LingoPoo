package com.linguacall.app.model

/** A single vocabulary item worth calling out inside a [PracticePhrase]. */
data class NewWord(
    private val byLanguage: Map<TargetLanguage, String>,
    private val translationRu: String,
    private val translationEn: String
) {
    fun word(language: TargetLanguage): String =
        byLanguage[language] ?: byLanguage[TargetLanguage.ENGLISH].orEmpty()

    fun translation(interfaceIsRussian: Boolean): String =
        if (interfaceIsRussian) translationRu else translationEn
}

/**
 * One line the tutor teaches during a call or a practice session,
 * available in every [TargetLanguage] so switching the learning
 * language never breaks a scenario.
 */
data class PracticePhrase(
    private val byLanguage: Map<TargetLanguage, String>,
    private val translationRu: String,
    private val translationEn: String,
    val newWord: NewWord? = null
) {
    fun text(language: TargetLanguage): String =
        byLanguage[language] ?: byLanguage[TargetLanguage.ENGLISH].orEmpty()

    fun translation(interfaceIsRussian: Boolean): String =
        if (interfaceIsRussian) translationRu else translationEn
}
