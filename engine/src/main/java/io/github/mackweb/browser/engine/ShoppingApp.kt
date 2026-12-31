package io.github.mackweb.browser.engine

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build

/** Hands a shop's address to its installed app. False when there is none, so the page loads as usual. */
object ShoppingApp {
    fun open(context: Context, url: String): Boolean {
        // Before Android 11 there is no way to ask for "an app, not a browser": the link stays in Mack.
        if (Build.VERSION.SDK_INT < 30) return false
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER)
        return runCatching { context.startActivity(view) }.isSuccess
    }
}
