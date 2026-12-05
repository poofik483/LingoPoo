package com.linguacall.app.data

import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat

/**
 * The app's own interface language — independent from the language the
 * learner is practicing. Only Russian and English ship today; more can
 * be added the same way a new [com.linguacall.app.model.TargetLanguage]
 * is added, without touching this enum's callers.
 */
enum class AppLanguage(val tag: String?) {
    SYSTEM(null),
    RUSSIAN("ru"),
    ENGLISH("en"),
    THAI("th"),
    INDONESIAN("id"),
    MALAY("ms");

    companion object {
        fun fromName(name: String?): AppLanguage =
            entries.firstOrNull { it.name == name } ?: SYSTEM
    }
}

/** Applies the chosen interface language app-wide via the per-app locale API. */
fun applyAppLanguage(language: AppLanguage) {
    val locales = if (language.tag == null) {
        LocaleListCompat.getEmptyLocaleList()
    } else {
        LocaleListCompat.forLanguageTags(language.tag)
    }
    AppCompatDelegate.setApplicationLocales(locales)
}
