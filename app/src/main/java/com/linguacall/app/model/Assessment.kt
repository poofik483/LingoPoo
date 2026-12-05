package com.linguacall.app.model

import org.json.JSONArray
import org.json.JSONObject

/**
 * The AI's own estimate of the learner's **current** ability, built from a
 * finished call's transcript — see
 * [com.linguacall.app.data.network.PracticeAiClient.requestAssessment].
 * Deliberately separate from [CefrLevel] as used by
 * [com.linguacall.app.data.SettingsRepository.level] (the learner's own
 * hand-picked **target**): this one is never set by the user, only ever
 * overwritten by a fresh assessment.
 *
 * An estimate, not a certification — [summary]/[strengths]/[weaknesses]
 * are written by the model in the learner's [ExplanationLanguage], never
 * the language being learned; nothing here should be presented as an
 * official exam result.
 */
data class CefrEstimate(
    val level: CefrLevel,
    /** Approximate IELTS band, only when the model actually gave one — never invented client-side. */
    val ieltsEquivalent: Double?,
    val summary: String,
    val strengths: List<String>,
    val weaknesses: List<String>,
    val assessedAtEpochMillis: Long
) {
    fun toJson(): String = JSONObject().apply {
        put(KEY_LEVEL, level.name)
        put(KEY_IELTS, ieltsEquivalent ?: JSONObject.NULL)
        put(KEY_SUMMARY, summary)
        put(KEY_STRENGTHS, JSONArray(strengths))
        put(KEY_WEAKNESSES, JSONArray(weaknesses))
        put(KEY_ASSESSED_AT, assessedAtEpochMillis)
    }.toString()

    companion object {
        private const val KEY_LEVEL = "level"
        private const val KEY_IELTS = "ielts"
        private const val KEY_SUMMARY = "summary"
        private const val KEY_STRENGTHS = "strengths"
        private const val KEY_WEAKNESSES = "weaknesses"
        private const val KEY_ASSESSED_AT = "assessedAt"

        /** Parses a previously-[toJson]'d estimate back; null on any malformed/legacy data rather than crashing. */
        fun fromJson(json: String): CefrEstimate? = try {
            val obj = JSONObject(json)
            CefrEstimate(
                level = CefrLevel.fromName(if (obj.isNull(KEY_LEVEL)) null else obj.optString(KEY_LEVEL)),
                ieltsEquivalent = if (obj.isNull(KEY_IELTS)) null else obj.optDouble(KEY_IELTS).takeUnless { it.isNaN() },
                summary = obj.optString(KEY_SUMMARY, ""),
                strengths = obj.optJSONArray(KEY_STRENGTHS).toStringList(),
                weaknesses = obj.optJSONArray(KEY_WEAKNESSES).toStringList(),
                assessedAtEpochMillis = obj.optLong(KEY_ASSESSED_AT, 0L)
            )
        } catch (e: Exception) {
            null
        }

        private fun JSONArray?.toStringList(): List<String> {
            if (this == null) return emptyList()
            return (0 until length()).mapNotNull { if (isNull(it)) null else optString(it) }
        }
    }
}
