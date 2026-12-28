package io.github.mackweb.browser

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import io.github.mackweb.browser.engine.LaunchAction

/**
 * Where a launcher shortcut arrives. Android starts a static shortcut with "clear the task": aimed at [MainActivity] that would
 * destroy the running browser, private tabs and all. This activity has a task of its own for that, shows nothing and only passes
 * the action on. It is not exported, so only Mack, and the launcher acting for Mack, can start it.
 */
class LaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val action = LaunchAction.parse(intent.action)
        if (action != null && savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            startActivity(toBrowser(this, action))
        }
        finish()
    }

    companion object {
        /** The non-exported alias of [MainActivity]; only an intent naming it may carry a [LaunchAction]. */
        const val ENTRY = "io.github.mackweb.browser.LaunchEntry"

        /** An intent carrying [action] and nothing else to the running browser, or starting it. */
        fun toBrowser(context: Context, action: LaunchAction): Intent =
            Intent(action.action).setComponent(ComponentName(context.packageName, ENTRY)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
