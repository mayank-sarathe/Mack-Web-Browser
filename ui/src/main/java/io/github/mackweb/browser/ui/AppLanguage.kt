package io.github.mackweb.browser.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat

/** The language of Mack's own screens: the phone's, or one chosen in Settings. Android (13+) or AppCompat (older) keeps the choice. */
enum class AppLanguage(val tag: String, @StringRes val label: Int) {
    SYSTEM("", R.string.language_system), ENGLISH("en", R.string.language_english), HINDI("hi", R.string.language_hindi);

    fun apply() = AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))

    companion object {
        /** The choice behind a list of language tags: its first language, whatever the region. */
        fun of(tags: String): AppLanguage {
            val first = tags.substringBefore(',').substringBefore('-')
            return entries.firstOrNull { it != SYSTEM && it.tag == first } ?: SYSTEM
        }

        fun current() = of(AppCompatDelegate.getApplicationLocales().toLanguageTags())
    }
}

/**
 * For words said outside an activity (notifications, services, receivers): before Android 13 the chosen language reaches only
 * activities. From 13 on, and with no choice made, this is the context itself.
 */
internal fun Context.inAppLanguage(): Context = ContextCompat.getContextForLanguage(this)
