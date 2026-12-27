package io.github.mackweb.browser

import android.app.Activity
import android.app.SearchManager
import android.content.Intent
import android.os.Bundle
import io.github.mackweb.browser.engine.IncomingIntent

/**
 * Share, "Search with Mack" and web search from other apps. It shows nothing: it hands only the text to [MainActivity], in
 * Mack's own task (so no second browser starts inside the app that sent it), and closes. The selected text is never changed.
 */
class EntryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Extras come from another app: reading them must never bring Mack down.
        val request = runCatching {
            IncomingIntent.read(intent.action, intent.getCharSequenceExtra(Intent.EXTRA_TEXT),
                intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT), intent.getCharSequenceExtra(SearchManager.QUERY))
        }.getOrNull()
        if (request != null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            startActivity(Intent(this, MainActivity::class.java).setAction(IncomingIntent.ACTION_OPEN_TEXT)
                .putExtra(IncomingIntent.EXTRA_TEXT, request.text).putExtra(IncomingIntent.EXTRA_SOURCE, request.source.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }
}
