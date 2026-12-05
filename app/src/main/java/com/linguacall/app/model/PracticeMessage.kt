package com.linguacall.app.model

/** One row in the practice feed. Kept intentionally small — this is a
 * scripted local flow, not a general chat transcript. */
sealed class PracticeMessage {
    data class Tutor(val phrase: PracticePhrase) : PracticeMessage()
    data class UserReply(val text: String) : PracticeMessage()
    data class Correction(val suggestion: String) : PracticeMessage()
    data class SystemNote(val text: String) : PracticeMessage()
}
