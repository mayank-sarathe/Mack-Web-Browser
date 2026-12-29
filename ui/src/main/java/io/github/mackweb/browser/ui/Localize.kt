package io.github.mackweb.browser.ui

import android.view.View
import android.view.ViewGroup

/**
 * Words on a view that is kept while the app runs: set now, and set again when the language changes. The activity is not rebuilt
 * for a new language (see the manifest's configChanges), so a view made once would otherwise keep its old words.
 * A view that is made again each time it is shown (a menu, a dialog, a toast) does not need this.
 */
internal fun <T : View> T.localized(words: T.() -> Unit): T {
    words()
    @Suppress("UNCHECKED_CAST")
    val kept = getTag(R.id.mack_words) as? MutableList<() -> Unit> ?: ArrayList<() -> Unit>().also { setTag(R.id.mack_words, it) }
    kept += { words() }
    return this
}

/** Sets the words of [v] and everything in it again, in the language of its context now. */
internal fun relocalize(v: View) {
    (v.getTag(R.id.mack_words) as? List<*>)?.toList()?.forEach { (it as? Function0<*>)?.invoke() }
    if (v is ViewGroup) for (i in 0 until v.childCount) relocalize(v.getChildAt(i))
}
