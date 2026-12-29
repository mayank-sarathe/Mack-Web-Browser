package io.github.mackweb.browser.ui

import android.content.Context
import io.github.mackweb.browser.engine.ClearRange
import io.github.mackweb.browser.engine.ClearSelection
import io.github.mackweb.browser.engine.TabBarPosition
import io.github.mackweb.browser.engine.TabLayoutPolicy

// Sentences the engine composes in English, said here in the user's language. The rules for what to say stay in the engine.

/** [io.github.mackweb.browser.engine.ClearDataText.scope] in the user's language. */
internal fun Context.clearScope(profileName: String, guest: Boolean, sharedSiteData: Boolean): String {
    val who = if (guest) getString(R.string.clear_scope_guest) else getString(R.string.clear_scope_profile, profileName)
    return if (!sharedSiteData) who else who + " " + getString(R.string.clear_scope_shared)
}

/** [io.github.mackweb.browser.engine.ClearDataText.summary] in the user's language. */
internal fun Context.clearSummary(s: ClearSelection): String {
    if (!s.any) return getString(R.string.clear_choose)
    val range = getString(when (s.range) {
        ClearRange.HOUR -> R.string.range_phrase_hour
        ClearRange.DAY -> R.string.range_phrase_day
        ClearRange.WEEK -> R.string.range_phrase_week
        ClearRange.FOUR_WEEKS -> R.string.range_phrase_four_weeks
        ClearRange.ALL -> R.string.range_phrase_all
    })
    val parts = listOfNotNull(
        getString(R.string.clear_part_history, range).takeIf { s.history },
        getString(R.string.clear_part_site_data).takeIf { s.siteData },
        getString(R.string.clear_part_downloads, range).takeIf { s.downloads },
    )
    return listOfNotNull(
        getString(R.string.clear_deletes, parts.joinToString("; ")),
        getString(R.string.clear_also_shields).takeIf { s.shieldsRecord },
        getString(R.string.clear_signed_out).takeIf { s.siteData },
        getString(R.string.clear_keeps),
    ).joinToString(" ")
}

/** [TabBarPosition.sentence] in the user's language. */
internal fun TabBarPosition.sentenceWords(context: Context, rtl: Boolean): String = context.getString(when (this) {
    TabBarPosition.TOP -> R.string.tabs_on_top
    TabBarPosition.SIDE_START -> if (rtl) R.string.tabs_on_right else R.string.tabs_on_left
    TabBarPosition.SIDE_END -> if (rtl) R.string.tabs_on_left else R.string.tabs_on_right
})

/** Why the window differs from the tab layout that was chosen, or null when it does not. */
internal fun TabLayoutPolicy.Reason.words(context: Context): String? = when (this) {
    TabLayoutPolicy.Reason.NONE -> null
    TabLayoutPolicy.Reason.PHONE_LAYOUT -> context.getString(R.string.layout_reason_phone)
    TabLayoutPolicy.Reason.WINDOW_TOO_NARROW -> context.getString(R.string.layout_reason_narrow)
    TabLayoutPolicy.Reason.COMPACTED_FOR_PAGE -> context.getString(R.string.layout_reason_compacted)
    TabLayoutPolicy.Reason.HIDDEN_FOR_PAGE -> context.getString(R.string.layout_reason_hidden)
    TabLayoutPolicy.Reason.COMPACTED_FOR_LIBRARY -> context.getString(R.string.layout_reason_library)
}
