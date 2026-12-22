package io.github.mackdex.browser.ui

import android.content.Context

/** The built-in Meetings start page. It follows the chrome theme (not just the system one) through a class on the root element. */
class HomePage(private val context: Context, private val theme: ChromeTheme) {
    private val raw: String = context.resources.openRawResource(R.raw.home).bufferedReader().use { it.readText() }
    fun html(): String = if (theme.dark) raw.replaceFirst("<html", "<html class=\"dk\"") else raw
}
